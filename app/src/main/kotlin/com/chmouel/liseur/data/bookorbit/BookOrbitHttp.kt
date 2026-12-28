package com.chmouel.liseur.data.bookorbit

import com.chmouel.liseur.data.remote.RemoteCredentials
import com.chmouel.liseur.data.remote.RemoteHttp
import com.chmouel.liseur.data.remote.RemoteHttpFailure
import com.chmouel.liseur.data.remote.SyncFailure
import com.chmouel.liseur.data.remote.failureForCode
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The few HTTP shapes every BookOrbit call needs.
 *
 * BookOrbit speaks JSON everywhere and answers 201 to a POST that
 * created nothing, so the awkward parts are the same each time: get a
 * live token from the session, refuse anything that is not a success,
 * and cope with an answer that is deliberately empty.
 *
 * Repeatable calls use [BookOrbitSession.authorized] to renew a refused
 * token. Progress and status mutations are one-shot because a response
 * lost after delivery must not cause an automatic replay.
 */
class BookOrbitHttp(
    private val session: BookOrbitSession,
    http: RemoteHttp = RemoteHttp(),
) {
    /**
     * Never follows a redirect: the bearer and any request body would go
     * wherever the server pointed, without [BookOrbitRequestContext.covers]
     * seeing the new address.
     */
    private val client = http.client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /**
     * The same client, allowed to take its time over a book's bytes.
     *
     * A chunk is up to 16 MiB going out over a phone's uplink, and a
     * whole EPUB can be read back to prove it is ours. The ordinary read
     * timeout is sized for JSON.
     */
    private val transfers = client.newBuilder()
        .readTimeout(TRANSFER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(TRANSFER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    /** A status and a bounded JSON body, for routes whose refusals carry a code. */
    internal data class Answer(val code: Int, val body: JSONObject?) {
        val isSuccessful: Boolean get() = code in 200..299
    }

    /**
     * A call whose answer matters whatever its status.
     *
     * The upload routes say why they refused in the body, and the reason
     * decides whether to try again, start afresh or give up; a bare
     * failure would lose it. Only 401 is treated as a failure here, so
     * [BookOrbitSession.authorized] can renew the token and ask once
     * more. [body] is called for each attempt, because a streamed body
     * can only be written once.
     */
    internal suspend fun exchange(
        context: BookOrbitRequestContext,
        url: String,
        method: String,
        body: (() -> RequestBody)? = null,
        headers: Map<String, String> = emptyMap(),
        transfer: Boolean = false,
    ): Answer = withContext(Dispatchers.IO) {
        session.authorized(context) { bearer ->
            val builder = signed(context, url, bearer)
            headers.forEach { (name, value) -> builder.header(name, value) }
            val payload = body?.invoke() ?: if (method == "GET" || method == "DELETE") null else EMPTY
            builder.method(method, payload)
            (if (transfer) transfers else client).newCall(builder.build()).execute().use { response ->
                if (response.code == 401) throw RemoteHttpFailure(SyncFailure.Unauthorised)
                val text = response.peekBody(MAX_ANSWER_BYTES).string()
                val json = if (text.isBlank()) {
                    null
                } else {
                    try {
                        JSONObject(text)
                    } catch (_: JSONException) {
                        null
                    }
                }
                Answer(response.code, json)
            }
        }
    }

    /** Reads a successful GET's bytes through [read], without holding them. */
    internal suspend fun <T> stream(
        context: BookOrbitRequestContext,
        url: String,
        read: (java.io.InputStream) -> T,
    ): T = withContext(Dispatchers.IO) {
        session.authorized(context) { bearer ->
            val request = signed(context, url, bearer).header("Accept", "*/*").build()
            transfers.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw RemoteHttpFailure(failureForCode(response.code))
                val body = response.body ?: throw RemoteHttpFailure(SyncFailure.Malformed)
                body.byteStream().use(read)
            }
        }
    }

    /** A mutation must not be replayed merely because its response was lost. */
    sealed interface MutationResult {
        data object ReadBackRequired : MutationResult
        data class Rejected(val status: Int) : MutationResult
        data object Uncertain : MutationResult
    }

    internal suspend fun postProgress(
        context: BookOrbitRequestContext,
        url: String,
        bytes: ByteArray,
    ): MutationResult = mutate(context, url, "POST", bytes)

    internal suspend fun patchStatus(
        context: BookOrbitRequestContext,
        url: String,
        bytes: ByteArray,
    ): MutationResult = mutate(context, url, "PATCH", bytes)

    /** A delete is sent once; an uncertain result is settled by a later listing. */
    internal suspend fun deleteOnce(
        context: BookOrbitRequestContext,
        url: String,
    ): MutationResult {
        val answer = oneShot(context, url, "DELETE", null) ?: return MutationResult.Uncertain
        return when {
            answer.code in 200..299 || answer.code == 404 -> MutationResult.ReadBackRequired
            answer.code == 401 || answer.code == 403 -> MutationResult.Rejected(answer.code)
            else -> MutationResult.Uncertain
        }
    }

    /** The answer to a create that must not be replayed merely because its response was lost. */
    sealed interface CreateResult {
        data class Created(val body: JSONObject) : CreateResult
        data class Rejected(val status: Int) : CreateResult
        data object Uncertain : CreateResult
    }

    /**
     * Sends a create exactly once.
     *
     * A refusal the server makes before touching its tables (4xx) is
     * [CreateResult.Rejected]. A transport failure, a 5xx, or a success
     * whose body cannot be read is [CreateResult.Uncertain]: the row may
     * exist, and only a later read can say.
     */
    internal suspend fun createOnce(
        context: BookOrbitRequestContext,
        url: String,
        bytes: ByteArray,
    ): CreateResult {
        val answer = oneShot(context, url, "POST", bytes) ?: return CreateResult.Uncertain
        return when {
            answer.code in 200..299 -> answer.text?.let { text ->
                try {
                    CreateResult.Created(JSONObject(text))
                } catch (_: JSONException) {
                    null
                }
            } ?: CreateResult.Uncertain
            answer.code in 400..499 && answer.code != 408 -> CreateResult.Rejected(answer.code)
            else -> CreateResult.Uncertain
        }
    }

    private suspend fun mutate(
        context: BookOrbitRequestContext,
        url: String,
        method: String,
        bytes: ByteArray,
    ): MutationResult {
        val answer = oneShot(context, url, method, bytes) ?: return MutationResult.Uncertain
        return when {
            answer.code in 200..299 -> MutationResult.ReadBackRequired
            answer.code == 401 || answer.code == 403 -> MutationResult.Rejected(answer.code)
            else -> MutationResult.Uncertain
        }
    }

    private class OneShot(val code: Int, val text: String?)

    /** Null when the transport failed and the server may or may not have acted. */
    private suspend fun oneShot(
        context: BookOrbitRequestContext,
        url: String,
        method: String,
        bytes: ByteArray?,
    ): OneShot? = withContext(Dispatchers.IO) {
        val token = session.token(context)
        val bearer = RemoteCredentials.Bearer(token)
        val body = bytes?.let { payload ->
            object : RequestBody() {
                override fun contentType() = JSON
                override fun contentLength() = payload.size.toLong()
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) {
                    sink.write(payload)
                }
            }
        }
        val request = signed(context, url, bearer)
            .method(method, body).build()
        try {
            client.newBuilder()
                .retryOnConnectionFailure(false)
                .build().newCall(request).execute().use { response ->
                if (response.code == 401) session.noteRejection(token)
                val text = if (response.isSuccessful) response.peekBody(MAX_ANSWER_BYTES).string() else null
                OneShot(response.code, text)
            }
        } catch (_: IOException) {
            null
        }
    }

    suspend fun getObject(
        context: BookOrbitRequestContext,
        url: String,
    ): JSONObject = asObject(get(context, url))

    /**
     * A GET whose answer may legitimately be nothing at all.
     *
     * BookOrbit answers a file the reader has never opened with a
     * default body rather than a 404, so an empty body here is not the
     * "nothing" case; it is a malformed answer, because a route that
     * exists always says something. Kept for the routes that really do
     * answer 204.
     */
    suspend fun getObjectOrNull(
        context: BookOrbitRequestContext,
        url: String,
    ): JSONObject? = withContext(Dispatchers.IO) {
        session.authorized(context) { bearer ->
            client.newCall(signed(context, url, bearer).build()).execute().use { response ->
                if (!response.isSuccessful) throw RemoteHttpFailure(failureForCode(response.code))
                val text = response.body?.string().orEmpty()
                if (text.isBlank()) null else asObject(text)
            }
    }
        }

    suspend fun postObject(
        context: BookOrbitRequestContext,
        url: String,
        json: JSONObject,
        rejected: Set<Int> = emptySet(),
    ): JSONObject? = withContext(Dispatchers.IO) {
        session.authorized(context) { bearer ->
            val request = signed(context, url, bearer).post(json.toString().toRequestBody(JSON)).build()
            client.newCall(request).execute().use { response ->
                if (response.code in rejected) return@authorized null
                asObject(body(response))
            }
        }
    }

    /**
     * A write whose answer we do not need, only its verdict.
     *
     * [rejected] is how a refusal that is not really an error gets back
     * out, the way Komga's 400 and 409 do; BookOrbit has fewer of them,
     * but a rate limit or a validation failure still deserves a caller
     * that can tell it apart from a transport failure.
     */
    suspend fun send(
        context: BookOrbitRequestContext,
        url: String,
        method: String,
        json: JSONObject? = null,
        rejected: Set<Int> = emptySet(),
    ): Int = withContext(Dispatchers.IO) {
        session.authorized(context) { bearer ->
            val body = json?.toString()?.toRequestBody(JSON) ?: EMPTY
            val request = signed(context, url, bearer)
                .method(method, if (method == "DELETE" && json == null) null else body)
                .build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful || response.code in rejected) return@authorized response.code
                throw RemoteHttpFailure(failureForCode(response.code))
            }
        }
    }

    suspend fun getArray(
        context: BookOrbitRequestContext,
        url: String,
    ): JSONArray {
        val text = get(context, url)
        return try {
            JSONArray(text)
        } catch (_: JSONException) {
            throw RemoteHttpFailure(SyncFailure.Malformed)
        }
    }

    private suspend fun get(
        context: BookOrbitRequestContext,
        url: String,
    ): String = withContext(Dispatchers.IO) {
        session.authorized(context) { bearer ->
            body(client.newCall(signed(context, url, bearer).build()).execute())
        }
    }

    private fun signed(
        context: BookOrbitRequestContext,
        url: String,
        bearer: RemoteCredentials.Bearer,
    ): Request.Builder {
        if (!context.covers(url)) throw RemoteHttpFailure(SyncFailure.Unauthorised)
        return bearer.signInto(Request.Builder().url(url).header("Accept", "application/json"))
    }

    private fun body(response: Response): String = response.use {
        if (!it.isSuccessful) throw RemoteHttpFailure(failureForCode(it.code))
        val text = it.body?.string().orEmpty()
        if (text.isBlank()) throw RemoteHttpFailure(SyncFailure.Malformed)
        text
    }

    /**
     * Something that answered, but not with JSON.
     *
     * A `JSONException` is unchecked and is not an `IOException`, so left
     * alone it goes past every catch between here and the screen. That is
     * how a proxy's HTML error page ends up killing a catalog refresh
     * instead of being reported as a bad answer.
     */
    private fun asObject(text: String): JSONObject = try {
        JSONObject(text)
    } catch (_: JSONException) {
        throw RemoteHttpFailure(SyncFailure.Malformed)
    }

    private companion object {
        const val TRANSFER_TIMEOUT_SECONDS = 120L
        const val MAX_ANSWER_BYTES = 64L * 1024
        val JSON = "application/json; charset=utf-8".toMediaType()
        val EMPTY = ByteArray(0).toRequestBody(null)
    }
}

/** The objects in [name], or none when the field is absent or null. */
internal fun JSONObject.objects(name: String): List<JSONObject> {
    val array = optJSONArray(name) ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
}

/** A string field, or null when it is absent, null, or JSON's `"null"`. */
internal fun JSONObject.stringOrNull(name: String): String? =
    if (isNull(name)) null else optString(name).takeIf { it.isNotEmpty() }

/** A whole-number field, or null when it is absent, null, or not one. */
internal fun JSONObject.longOrNull(name: String): Long? = when (val value = opt(name)) {
    is Int -> value.toLong()
    is Long -> value
    is String -> value.toLongOrNull()
    else -> null
}

/** As [longOrNull], for a field that has to fit an `Int`. */
internal fun JSONObject.intOrNull(name: String): Int? =
    longOrNull(name)?.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()

/** A double field, or null when it is absent, null, or not a number. */
internal fun JSONObject.doubleOrNull(name: String): Double? = when (val value = opt(name)) {
    is Number -> value.toDouble().takeIf { it.isFinite() }
    is String -> value.toDoubleOrNull()?.takeIf { it.isFinite() }
    else -> null
}

/** A boolean field, or null when it is absent, null, or something else. */
internal fun JSONObject.booleanOrNull(name: String): Boolean? = when (val value = opt(name)) {
    is Boolean -> value
    is String -> value.lowercase().let { if (it == "true") true else if (it == "false") false else null }
    else -> null
}

internal fun jsonArrayOf(strings: Collection<String>): JSONArray =
    JSONArray().apply { strings.forEach { put(it) } }
