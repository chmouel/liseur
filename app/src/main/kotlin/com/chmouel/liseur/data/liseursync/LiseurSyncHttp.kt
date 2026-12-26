package com.chmouel.liseur.data.liseursync

import android.util.Log
import com.chmouel.liseur.data.remote.AnsweredFailure
import com.chmouel.liseur.data.remote.RemoteCredentials
import com.chmouel.liseur.data.remote.RemoteHttp
import com.chmouel.liseur.data.remote.RemoteHttpFailure
import com.chmouel.liseur.data.remote.SyncFailure
import com.chmouel.liseur.data.remote.failureForCode
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * An answer from liseur-sync that said no in a way the caller has a move
 * for.
 *
 * The protocol has a few of these, and they are ordinary parts of
 * syncing rather than errors: a cursor that has fallen behind the
 * server's compaction horizon, identifiers that name two different
 * books. They carry their body because that body *is* the answer — the
 * works to choose between, the seq to resync from.
 */
class LiseurSyncRejection(
    val code: Int,
    val body: JSONObject?,
    /** The exact response body distinguishes an empty 404 from malformed proxy output. */
    val rawBody: String = "",
) : java.io.IOException("liseur-sync refused with $code"), AnsweredFailure {

    /** The server's own word for what was wrong, if it gave one. */
    val error: String? get() = body?.optString("error")?.takeIf { it.isNotEmpty() }

    /** The machine-readable refusal kind, when the server gave one. */
    val errorCode: String? get() = body?.optString("code")?.takeIf { it.isNotEmpty() }

    /** The work the server no longer holds, on an [UNKNOWN_WORK] refusal. */
    val workId: String? get() = body?.optString("work_id")?.takeIf { it.isNotEmpty() }

    /** The op that named the unknown work. */
    val opId: String? get() = body?.optString("op_id")?.takeIf { it.isNotEmpty() }

    /** The session that named the unknown work. */
    val sessionId: String? get() = body?.optString("session_id")?.takeIf { it.isNotEmpty() }

    /**
     * Which item of the batch the refusal is about, by position, when
     * the server said. The id may be missing — a `missing_field` about
     * the id itself has none to give — and the same id may appear twice
     * in one batch, so the position is what settles it.
     */
    val itemIndex: Int?
        get() = body?.takeIf { it.has("item_index") }?.optInt("item_index", -1)?.takeIf { it >= 0 }

    /** The byte or item bound a size refusal was measured against, if named. */
    val limit: Int? get() = body?.takeIf { it.has("limit") }?.optInt("limit", 0)?.takeIf { it > 0 }

    /**
     * The one refusal a client recovers from: the server no longer
     * holds a work this device had a cached name for.
     *
     * Only this exact shape enters stale-identity recovery — a missing
     * or malformed code is an ordinary 400 and invalidates nothing.
     */
    val isUnknownWork: Boolean
        get() = code == LiseurSyncHttp.BAD_REQUEST && errorCode == UNKNOWN_WORK

    /**
     * The server rejected an op or session because its `edition_sha` does not
     * belong to the named `work_id`. Like [isUnknownWork], re-resolving the
     * book repairs the cached `(workId, editionSha)` pair.
     */
    val isUnknownEdition: Boolean
        get() = code == LiseurSyncHttp.BAD_REQUEST && errorCode == UNKNOWN_EDITION

    val isStaleIdentity: Boolean
        get() = isUnknownWork || isUnknownEdition

    companion object {
        /** A batch item named a work the server no longer holds. */
        const val UNKNOWN_WORK = "unknown_work"

        /** A batch item named an edition_sha that does not belong to its work. */
        const val UNKNOWN_EDITION = "unknown_edition"

        /** A mint asked to keep a device id no token of the account carries. */
        const val UNKNOWN_DEVICE = "unknown_device"

        /** More items than one request may carry; the body names the bound. */
        const val BATCH_TOO_LARGE = "batch_too_large"

        /** An op's locator over the server's byte bound; the body names it. */
        const val LOCATOR_TOO_LARGE = "locator_too_large"
    }
}

/**
 * The few HTTP shapes every liseur-sync call needs.
 *
 * The server answers JSON everywhere and states its errors as
 * `{"error": ...}` with a precise 4xx, so the awkward parts are the same
 * each time: sign the request, tell a refusal that means something apart
 * from one that does not, and never let a proxy's HTML error page reach
 * a JSON parser unannounced.
 *
 * Both calls suspend and move to the IO dispatcher here rather than
 * leaving it to each caller. One of them forgot, and since a `suspend`
 * signature reads like a promise that the thread is safe, the mistake
 * was invisible until a statistics screen brought the app down from
 * `viewModelScope`. Blocking where the blocking happens costs nothing
 * and removes the way to get it wrong.
 */
class LiseurSyncHttp(private val http: RemoteHttp = RemoteHttp()) {

    suspend fun get(
        url: String,
        credentials: RemoteCredentials?,
        expected: Set<Int> = emptySet(),
        timeoutMillis: Long? = null,
    ): JSONObject = send(Request.Builder().url(url).get(), credentials, expected, timeoutMillis)

    /** A paid request can outlive its connection. Only its status is safe to retry. */
    internal fun forSubmission(timeoutMillis: Long): LiseurSyncHttp = LiseurSyncHttp(
        RemoteHttp(http.client.newBuilder()
            .readTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .build()),
    )

    suspend fun post(
        url: String,
        credentials: RemoteCredentials?,
        json: JSONObject,
        expected: Set<Int> = emptySet(),
        timeoutMillis: Long? = null,
    ): JSONObject = send(
        Request.Builder().url(url).post(json.toString().toRequestBody(JSON)),
        credentials,
        expected,
        timeoutMillis,
    )

    private val unscopedReadRoutes = mutableSetOf<String>()

    suspend fun readForWorks(
        url: String,
        credentials: RemoteCredentials,
        workIds: Set<String>,
        expected: Set<Int> = emptySet(),
        stillCurrent: suspend () -> Boolean,
    ): JSONObject? {
        val route = url.substringBefore('?')
        if (route !in unscopedReadRoutes && workIds.size <= 20_000) {
            if (!stillCurrent()) return null
            try {
                return post(
                    url, credentials, JSONObject().put("work_ids", JSONArray(workIds)),
                    expected = setOf(NOT_FOUND, METHOD_NOT_ALLOWED, TOO_LARGE),
                )
            } catch (e: LiseurSyncRejection) {
                when {
                    e.code == METHOD_NOT_ALLOWED ||
                        (e.code == NOT_FOUND && e.rawBody.trim() == "404 page not found") ->
                        unscopedReadRoutes += route
                    e.code == TOO_LARGE -> Unit
                    else -> throw e
                }
            }
        }
        if (!stillCurrent()) return null
        return get(url, credentials, expected)
    }

    suspend fun put(
        url: String,
        credentials: RemoteCredentials?,
        json: JSONObject,
        expected: Set<Int> = emptySet(),
    ): JSONObject = send(
        Request.Builder().url(url).put(json.toString().toRequestBody(JSON)),
        credentials,
        expected,
    )

    /**
     * Posts a body exactly as given, without parsing it.
     *
     * Annotation pushes need this. The server answers a repeat only when
     * the payload matches to the byte, and going through [JSONObject]
     * would not survive that: its keys come out of a hash map, so
     * reserialising the same request can order them differently. So the
     * bytes are settled once, stored, and sent from storage — first
     * attempt and retry alike, since a retry that goes down a different
     * path is only a retry by intention.
     */
    suspend fun postRaw(
        url: String,
        credentials: RemoteCredentials?,
        body: String,
        expected: Set<Int> = emptySet(),
    ): JSONObject = send(
        Request.Builder().url(url).post(body.toRequestBody(JSON)),
        credentials,
        expected,
    )

    suspend fun delete(
        url: String,
        credentials: RemoteCredentials?,
        expected: Set<Int> = emptySet(),
    ): JSONObject = send(Request.Builder().url(url).delete(), credentials, expected)

    suspend fun putBytes(
        url: String,
        credentials: RemoteCredentials?,
        bytes: ByteArray,
        contentType: String = "image/jpeg",
        expected: Set<Int> = emptySet(),
    ): JSONObject = send(
        Request.Builder().url(url).put(bytes.toRequestBody(contentType.toMediaType())),
        credentials,
        expected,
    )

    suspend fun getBytes(
        url: String,
        credentials: RemoteCredentials?,
        ifNoneMatch: String? = null,
        expected: Set<Int> = emptySet(),
    ): ByteArray? = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url).get()
        if (!ifNoneMatch.isNullOrBlank()) {
            builder.header("If-None-Match", "\"$ifNoneMatch\"")
        }
        val request = builder.also { credentials?.signInto(it) }.build()
        http.client.newCall(request).execute().use { response ->
            if (response.code == 304) return@withContext null
            if (response.code in expected) {
                val text = response.body?.string().orEmpty()
                throw LiseurSyncRejection(response.code, parseOrNull(text), text)
            }
            if (!response.isSuccessful) {
                val text = response.body?.string().orEmpty()
                throw failureFor(response, text)
            }
            response.body?.bytes() ?: ByteArray(0)
        }
    }

    suspend fun putNoContent(
        url: String,
        credentials: RemoteCredentials?,
        json: JSONObject,
        expected: Set<Int> = emptySet(),
    ) {
        sendMaybeEmpty(
            Request.Builder().url(url).put(json.toString().toRequestBody(JSON)),
            credentials,
            expected,
        )
    }

    /**
     * Runs a request and insists on JSON back.
     *
     * [expected] names the refusals the caller has a move for; they come
     * back as [LiseurSyncRejection] with their body intact. Everything
     * else becomes the same [RemoteHttpFailure] the rest of the app
     * already knows how to phrase.
     */
    private suspend fun send(
        builder: Request.Builder,
        credentials: RemoteCredentials?,
        expected: Set<Int>,
        timeoutMillis: Long? = null,
    ): JSONObject = withContext(Dispatchers.IO) {
        val request = builder.also { credentials?.signInto(it) }.build()
        val call = http.client.newCall(request)
        if (timeoutMillis != null) call.timeout().timeout(timeoutMillis, TimeUnit.MILLISECONDS)
        call.execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (response.code in expected) {
                throw LiseurSyncRejection(response.code, parseOrNull(text), text)
            }
            if (!response.isSuccessful) throw failureFor(response, text)
            parseOrNull(text) ?: throw RemoteHttpFailure(SyncFailure.Malformed)
        }
    }

    private suspend fun sendMaybeEmpty(
        builder: Request.Builder,
        credentials: RemoteCredentials?,
        expected: Set<Int>,
    ) = withContext(Dispatchers.IO) {
        val request = builder.also { credentials?.signInto(it) }.build()
        http.client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (response.code in expected) {
                throw LiseurSyncRejection(response.code, parseOrNull(text), text)
            }
            if (!response.isSuccessful) throw failureFor(response, text)
        }
    }

    /**
     * Why a refusal happened, in the app's own vocabulary.
     *
     * The one worth separating out is an instance that will not take
     * credentials over plain HTTP: it says so with a 403, which
     * otherwise reads as "this account may not", and sends the reader
     * looking for a permission when what is wrong is the address.
     */
    private fun failureFor(response: Response, body: String): RemoteHttpFailure {
        val reason = parseOrNull(body)?.optString("error").orEmpty()
        if (response.code == 403 && reason.contains("http", ignoreCase = true)) {
            return RemoteHttpFailure(SyncFailure.InsecureTransport)
        }
        return RemoteHttpFailure(failureForCode(response.code))
    }

    /**
     * JSON, or nothing.
     *
     * A `JSONException` is unchecked and is not an `IOException`, so left
     * alone it goes straight past every catch between here and the
     * screen — which is how an address that reaches something other than
     * liseur-sync kills a run outright instead of being reported as a bad
     * answer.
     */
    private fun parseOrNull(text: String): JSONObject? = try {
        if (text.isBlank()) null else JSONObject(text)
    } catch (e: JSONException) {
        Log.i(TAG, "The server did not answer with JSON", e)
        null
    }

    companion object {
        private const val TAG = "liseur-sync-http"
        private val JSON = "application/json; charset=utf-8".toMediaType()

        /** A malformed batch — or, with a `code`, a recoverable refusal. */
        const val BAD_REQUEST = 400

        /** Identifiers that name two different books. */
        const val CONFLICT = 409

        /** A request bigger than the server was configured to take. */
        const val TOO_LARGE = 413

        /** A batch the server parsed and would not have, with no better word for why. */
        const val UNPROCESSABLE = 422

        /** An annotation this server has no record of, swept or never made. */
        const val NOT_FOUND = 404

        /** A cursor that fell behind the server's compaction horizon. */
        const val GONE = 410

        /** A path the server knows, under a method it does not. */
        const val METHOD_NOT_ALLOWED = 405
    }
}
