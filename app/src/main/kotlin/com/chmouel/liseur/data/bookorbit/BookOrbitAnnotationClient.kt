package com.chmouel.liseur.data.bookorbit

import com.chmouel.liseur.data.remote.RemoteHttpFailure
import com.chmouel.liseur.data.remote.SyncFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * A personal EPUB annotation as BookOrbit lists it.
 *
 * [style] and [color] are kept verbatim even when Liseur cannot draw
 * them, so a note edit can leave them alone.
 */
data class BookOrbitRemoteAnnotation(
    val id: Long,
    val cfi: String?,
    val fileId: Long?,
    val text: String,
    val color: String,
    val style: String,
    val note: String?,
    val chapterTitle: String?,
    val origin: String?,
    val positionStatus: String?,
    val updatedAt: String?,
) {
    companion object {
        fun parse(json: JSONObject): BookOrbitRemoteAnnotation {
            val id = json.longOrNull("id")?.takeIf { it > 0 } ?: malformed()
            if (!json.has("text") || !json.has("color") || !json.has("style")) malformed()
            return BookOrbitRemoteAnnotation(
                id = id,
                cfi = json.stringOrNull("cfi"),
                fileId = json.longOrNull("jumpFileId"),
                text = json.optString("text"),
                color = json.optString("color"),
                style = json.optString("style"),
                note = json.stringOrNull("note"),
                chapterTitle = json.stringOrNull("chapterTitle"),
                origin = json.stringOrNull("origin"),
                positionStatus = json.stringOrNull("positionStatus"),
                updatedAt = json.stringOrNull("updatedAt"),
            )
        }
    }
}

/** A personal EPUB bookmark. BookOrbit dedupes a create on its exact CFI. */
data class BookOrbitRemoteBookmark(
    val id: Long,
    val cfi: String?,
    val title: String,
    val note: String?,
    val clientId: String?,
    val origin: String?,
    val updatedAt: String?,
) {
    companion object {
        fun parse(json: JSONObject): BookOrbitRemoteBookmark = BookOrbitRemoteBookmark(
            id = json.longOrNull("id")?.takeIf { it > 0 } ?: malformed(),
            cfi = json.stringOrNull("cfi"),
            title = json.optString("title"),
            note = json.stringOrNull("note"),
            clientId = json.stringOrNull("clientId"),
            origin = json.stringOrNull("origin"),
            updatedAt = json.stringOrNull("updatedAt"),
        )
    }
}

/**
 * The personal annotation and bookmark routes, scoped to one bound file.
 *
 * Every call rechecks the binding before and after the network, so an
 * answer that arrives after the reader switched account or file is
 * thrown away rather than applied to the wrong edition.
 *
 * An annotation create is sent once and never replayed: BookOrbit has no
 * client identity for annotations and inserts a second row on a replay.
 * An uncertain create is settled by [BookOrbitAnnotationRecovery].
 */
class BookOrbitAnnotationClient(
    private val http: BookOrbitHttp,
    private val cfis: BookOrbitCfiRepository,
) {
    /** The complete set, with CFIs projected onto the bound file. */
    suspend fun annotations(context: BookOrbitCfiContext): List<BookOrbitRemoteAnnotation> =
        checked(context) {
            val url = BookOrbitUrl.api(
                context.request.baseUrl,
                "/books/${context.bookId}/annotations?readerFileId=${context.fileId}",
            )
            http.getArray(context.request, url).objects().map(BookOrbitRemoteAnnotation::parse)
        }

    suspend fun bookmarks(context: BookOrbitCfiContext): List<BookOrbitRemoteBookmark> =
        checked(context) {
            val url = BookOrbitUrl.api(
                context.request.baseUrl,
                "/books/${context.bookId}/bookmarks?readerFileId=${context.fileId}",
            )
            http.getArray(context.request, url).objects().map(BookOrbitRemoteBookmark::parse)
        }

    /** The exact bytes sent, so a recovery can compare against them. */
    fun createPayload(cfi: String, text: String, color: String?, note: String?, chapterTitle: String?, fileId: Long): ByteArray =
        JSONObject()
            .put("cfi", cfi)
            .put("bookFileId", fileId)
            .put("text", text)
            .apply {
                color?.let { put("color", it) }
                note?.let { put("note", it) }
                chapterTitle?.let { put("chapterTitle", it) }
            }
            .toString().toByteArray(Charsets.UTF_8)

    suspend fun createAnnotation(context: BookOrbitCfiContext, payload: ByteArray): CreateOutcome =
        checked(context) {
            val url = BookOrbitUrl.api(context.request.baseUrl, "/books/${context.bookId}/annotations")
            when (val result = http.createOnce(context.request, url, payload)) {
                is BookOrbitHttp.CreateResult.Created -> try {
                    CreateOutcome.Created(BookOrbitRemoteAnnotation.parse(result.body))
                } catch (_: RemoteHttpFailure) {
                    CreateOutcome.Uncertain
                }
                is BookOrbitHttp.CreateResult.Rejected -> CreateOutcome.Rejected(result.status)
                BookOrbitHttp.CreateResult.Uncertain -> CreateOutcome.Uncertain
            }
        }

    sealed interface CreateOutcome {
        data class Created(val annotation: BookOrbitRemoteAnnotation) : CreateOutcome
        data class Rejected(val status: Int) : CreateOutcome
        data object Uncertain : CreateOutcome
    }

    /**
     * Patches only the fields given. A null [note] with [clearNote] set
     * clears the note and leaves the highlight.
     */
    suspend fun updateAnnotation(
        context: BookOrbitCfiContext,
        id: Long,
        note: String? = null,
        clearNote: Boolean = false,
        color: String? = null,
    ): BookOrbitHttp.MutationResult = checked(context) {
        val body = JSONObject().apply {
            if (clearNote) put("note", JSONObject.NULL) else note?.let { put("note", it) }
            color?.let { put("color", it) }
        }
        val url = BookOrbitUrl.api(context.request.baseUrl, "/books/${context.bookId}/annotations/$id")
        http.patchStatus(context.request, url, body.toString().toByteArray(Charsets.UTF_8))
    }

    /** 404 means it is already gone, which is what was asked for. */
    suspend fun deleteAnnotation(context: BookOrbitCfiContext, id: Long): Boolean = checked(context) {
        val url = BookOrbitUrl.api(context.request.baseUrl, "/books/${context.bookId}/annotations/$id")
        http.send(context.request, url, "DELETE", rejected = setOf(404)).let { it in 200..299 || it == 404 }
    }

    /**
     * Safe to repeat while the bookmark is live: BookOrbit returns the
     * existing row for the same CFI. A late repeat after a delete brings
     * the bookmark back, so callers reconcile before retrying.
     */
    suspend fun createBookmark(context: BookOrbitCfiContext, cfi: String, title: String): CreateBookmarkOutcome =
        checked(context) {
            val url = BookOrbitUrl.api(context.request.baseUrl, "/books/${context.bookId}/bookmarks")
            val body = JSONObject().put("cfi", cfi).put("bookFileId", context.fileId).put("title", title)
            when (val result = http.createOnce(context.request, url, body.toString().toByteArray(Charsets.UTF_8))) {
                is BookOrbitHttp.CreateResult.Created -> try {
                    CreateBookmarkOutcome.Created(BookOrbitRemoteBookmark.parse(result.body))
                } catch (_: RemoteHttpFailure) {
                    CreateBookmarkOutcome.Uncertain
                }
                is BookOrbitHttp.CreateResult.Rejected -> CreateBookmarkOutcome.Rejected(result.status)
                BookOrbitHttp.CreateResult.Uncertain -> CreateBookmarkOutcome.Uncertain
            }
        }

    sealed interface CreateBookmarkOutcome {
        data class Created(val bookmark: BookOrbitRemoteBookmark) : CreateBookmarkOutcome
        data class Rejected(val status: Int) : CreateBookmarkOutcome
        data object Uncertain : CreateBookmarkOutcome
    }

    suspend fun deleteBookmark(context: BookOrbitCfiContext, id: Long): Boolean = checked(context) {
        val url = BookOrbitUrl.api(context.request.baseUrl, "/books/${context.bookId}/bookmarks/$id")
        http.send(context.request, url, "DELETE", rejected = setOf(404)).let { it in 200..299 || it == 404 }
    }

    private suspend fun <T> checked(context: BookOrbitCfiContext, block: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            cfis.check(context)
            val result = block()
            cfis.check(context)
            result
        }
}

private fun JSONArray.objects(): List<JSONObject> =
    (0 until length()).map { optJSONObject(it) ?: malformed() }

private fun malformed(): Nothing = throw RemoteHttpFailure(SyncFailure.Malformed)
