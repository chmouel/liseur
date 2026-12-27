package com.chmouel.liseur.data.liseursync

import android.util.Log
import com.chmouel.liseur.data.remote.CatalogChanges
import com.chmouel.liseur.data.remote.EditionSource
import com.chmouel.liseur.data.remote.EditionStatus
import com.chmouel.liseur.data.remote.RemoteHttp
import com.chmouel.liseur.data.remote.RemoteHttpFailure
import com.chmouel.liseur.data.remote.failureForCode
import com.chmouel.liseur.data.db.RemoteServer
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.chmouel.liseur.data.remote.CatalogSource
import com.chmouel.liseur.data.remote.CatalogWalk
import com.chmouel.liseur.data.remote.RemoteBook
import com.chmouel.liseur.data.remote.RemoteCredentials
import com.chmouel.liseur.data.remote.BrowseCategory
import com.chmouel.liseur.data.remote.RemoteSeriesMembership
import com.chmouel.liseur.data.remote.SpotifyAction
import com.chmouel.liseur.data.remote.SpotifyPosition
import com.chmouel.liseur.data.remote.SpotifySource
import com.chmouel.liseur.domain.Contributor
import com.chmouel.liseur.domain.ContributorRoles
import com.chmouel.liseur.domain.MetadataSnapshot
import com.chmouel.liseur.domain.identifierOf
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fetches book lists from a liseur-sync server.
 *
 * The native API walks one watched folder at a time, so the catalog is
 * every folder's pages back to back. A page carries the book's
 * contributors, series and file inline (ADR-0015), which is what lets a
 * shelf row be drawn without a second request per book.
 */
class LiseurSyncCatalogClient(
    private val http: LiseurSyncHttp = LiseurSyncHttp(),
) : CatalogSource, SpotifySource, EditionSource {
    private val submissions by lazy { http.forSubmission(120_000L) }
    private val downloads by lazy { RemoteHttp(RemoteHttp.forDownloads()) }

    private fun editions(server: RemoteServer, id: String) =
        LiseurSyncApi.book(server.baseUrl, android.net.Uri.encode(id)) + "/translations"

    override suspend fun edition(server: RemoteServer, id: String): EditionStatus {
        val json = http.get(editions(server, id), server.credentials)
        fun field(name: String) = json.optString(name).takeIf { !json.isNull(name) && it.isNotBlank() }
        val languages = json.optJSONArray("languages") ?: JSONArray()
        val queue = json.optJSONArray("queue") ?: JSONArray()
        return EditionStatus(
            json.optBoolean("available"), json.getString("source"), field("revision"),
            field("job"), field("target"), field("state"), json.optInt("progress", -1).takeIf { it >= 0 },
            List(languages.length()) { languages.getString(it) },
            List(queue.length()) { queue.getJSONObject(it).getString("language") },
            field("reading_language"),
        )
    }

    override suspend fun setReadingLanguage(server: RemoteServer, id: String, language: String) {
        http.putNoContent(
            LiseurSyncApi.book(server.baseUrl, android.net.Uri.encode(id)) + "/reading-language",
            server.credentials,
            JSONObject().put("language", language),
        )
    }

    override suspend fun translate(server: RemoteServer, id: String, source: String, language: String, quality: String) {
        val body = JSONObject().put("source", source).put("language", language).put("quality", quality)
        try {
            submissions.post(editions(server, id), server.credentials, body)
        } catch (failure: IOException) {
            coroutineContext.ensureActive()
            val status = edition(server, id)
            if (status.source != source || !status.includes(language)) throw failure
        }
    }

    override suspend fun cancelEdition(server: RemoteServer, id: String, job: String) {
        http.delete(editions(server, id) + "/jobs/" + android.net.Uri.encode(job), server.credentials)
    }

    override suspend fun downloadEdition(server: RemoteServer, id: String, dest: File) {
        withContext(Dispatchers.IO) {
            downloads.get(editions(server, id) + "/download", server.credentials).use { response ->
                val body = response.body
                if (!response.isSuccessful) throw RemoteHttpFailure(failureForCode(response.code))
                body.byteStream().use { input ->
                    dest.outputStream().use { output ->
                        val buffer = ByteArray(65536)
                        var size = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            size += count
                            if (size > 512L * 1024 * 1024) throw IOException("Edition too large")
                            output.write(buffer, 0, count)
                        }
                    }
                }
            }
        }
    }

    override suspend fun spotify(
        baseUrl: String,
        credentials: RemoteCredentials,
        bookId: String,
        action: SpotifyAction,
        proposal: SpotifyPosition?,
    ): SpotifyPosition {
        val url = LiseurSyncApi.spotify(baseUrl, bookId)
        val reply = if (action == SpotifyAction.STATUS) {
            http.get(url, credentials)
        } else {
            val request = JSONObject().put("action", action.name.lowercase())
            if (action == SpotifyAction.ALIGN) {
                requireNotNull(proposal)
                request.put("checked", proposal.checked).put("reading", proposal.reading)
            }
            http.post(url, credentials, request)
        }
        val fallback = action == SpotifyAction.RESUME && !reply.optBoolean("played")
        val place = reply.optJSONObject(if (fallback) "target" else "listening")
        return SpotifyPosition(
            reading = reply.getDouble("reading"),
            checked = reply.optString("checked"),
            chapter = place?.optString("name"),
            offsetMs = place?.optLong("offset_ms") ?: 0,
            openUrl = if (fallback) requireNotNull(place).getString("url") else null,
        )
    }


    override suspend fun changes(baseUrl: String, credentials: RemoteCredentials, cursor: String?): CatalogChanges? {
        val path = "/v1/catalog/changes" + (cursor?.let { "?cursor=" + android.net.Uri.encode(it) } ?: "")
        val reply = try {
            http.get(LiseurSyncApi.url(baseUrl, path), credentials, expected = setOf(404, 405))
        } catch (e: LiseurSyncRejection) {
            if (e.code == 404 || e.code == 405) return null
            throw e
        }
        try {
            val removed = reply.getJSONArray("removed")
            val rows = reply.getJSONArray("books")
            val mapped = books(rows)
            if (rows.length() != mapped.size) throw java.io.IOException("Invalid catalog change")
            return CatalogChanges(reply.getString("cursor"), reply.getBoolean("full"), mapped,
                (0 until removed.length()).map { removed.getString(it) })
        } catch (e: org.json.JSONException) {
            throw java.io.IOException("Invalid catalog changes", e)
        }
    }

    /** Folder names for a browser; the ordinary catalog walk only needs ids. */
    suspend fun browseFolders(baseUrl: String, credentials: RemoteCredentials): List<BrowseCategory> {
        val found = mutableListOf<BrowseCategory>()
        var after: String? = null
        var guard = MAX_PAGES
        while (guard-- > 0) {
            coroutineContext.ensureActive()
            val answer = http.get(LiseurSyncApi.folders(baseUrl, after, FOLDER_PAGE), credentials)
            val array = answer.optJSONArray("folders") ?: break
            for (index in 0 until array.length()) {
                val folder = array.optJSONObject(index) ?: continue
                val id = folder.optString("folder_id").takeIf { it.isNotEmpty() } ?: continue
                found += BrowseCategory("folder:$id", folder.optString("name").ifEmpty { id })
            }
            after = answer.optString("next_after").takeIf { it.isNotEmpty() } ?: break
        }
        return found
    }

    override suspend fun allBooks(
        baseUrl: String,
        credentials: RemoteCredentials,
        onPage: suspend (List<RemoteBook>) -> Unit,
    ): CatalogWalk {
        val folders = folders(baseUrl, credentials)
        for (folder in folders) {
            var cursor: String? = null
            var guard = MAX_PAGES
            while (guard-- > 0) {
                coroutineContext.ensureActive()
                val page = http.get(
                    LiseurSyncApi.folderBooks(baseUrl, folder, cursor, PAGE),
                    credentials,
                )
                val books = books(page.optJSONArray("books"))
                onPage(books)
                cursor = page.optString("next_cursor").takeIf { it.isNotEmpty() }
                    ?: break
                if (books.isEmpty()) break
            }
            if (guard <= 0) {
                // A server that always says there is more would
                // otherwise keep this walk going forever, and a walk
                // that stopped short has not seen the whole folder.
                Log.i(TAG, "Stopped after $MAX_PAGES pages of catalog")
                return CatalogWalk(complete = false)
            }
        }
        return CatalogWalk(complete = true)
    }

    override suspend fun search(
        baseUrl: String,
        credentials: RemoteCredentials,
        query: String,
    ): List<RemoteBook> =
        folders(baseUrl, credentials).flatMap { folder ->
            val answer = http.get(
                LiseurSyncApi.folderSearch(baseUrl, folder, query),
                credentials,
            )
            books(answer.optJSONArray("books"), answer.optJSONObject("display_overrides"))
        }

    /**
     * The folders this server watches, as ids.
     *
     * Every signed-in reader sees every folder — the catalog is shared,
     * and only reading state is per person (ADR-0017) — so this is the
     * whole shelf rather than a slice of it. The listing pages, and a
     * walk that stopped short would silently hide a folder's books.
     */
    private suspend fun folders(
        baseUrl: String,
        credentials: RemoteCredentials,
    ): List<String> {
        val ids = mutableListOf<String>()
        var after: String? = null
        var guard = MAX_PAGES
        while (guard-- > 0) {
            coroutineContext.ensureActive()
            val answer = http.get(
                LiseurSyncApi.folders(baseUrl, after, FOLDER_PAGE),
                credentials,
            )
            val array = answer.optJSONArray("folders") ?: break
            for (index in 0 until array.length()) {
                array.optJSONObject(index)
                    ?.optString("folder_id")
                    ?.takeIf { it.isNotEmpty() }
                    ?.let(ids::add)
            }
            after = answer.optString("next_after").takeIf { it.isNotEmpty() } ?: break
        }
        return ids
    }

    internal companion object {
        const val TAG = "LiseurSyncCatalog"
        const val PAGE = 200

        /**
         * A page of folders. The catalog routes share one page-size
         * cap, so asking for more is a `400` rather than a bigger page.
         */
        const val FOLDER_PAGE = 200

        /** A guard against a server that never says it is finished. */
        const val MAX_PAGES = 200
    }
}

/**
 * One catalog book as the server sends it, mapped to what the library
 * shows.
 *
 * The shape is the same on every route (ADR-0015): contributors carry a
 * normalized role, so the author is picked rather than guessed; a book
 * may claim several series, and the shelf shows the first, which is the
 * order the catalog stored them in. A book is one file in one watched
 * folder, so its file fields are flat rather than a list.
 */
internal fun books(array: JSONArray?, overrides: JSONObject? = null): List<RemoteBook> =
    (0 until (array?.length() ?: 0)).mapNotNull { index ->
        array?.optJSONObject(index)?.let { book(it, overrides) }
    }

private fun book(json: JSONObject, overrides: JSONObject?): RemoteBook? {
    val id = json.optString("book_id").takeIf { it.isNotEmpty() } ?: return null
    val display = overrides?.optJSONObject(id)
    val title = display?.stringOrNull("title") ?: json.stringOrNull("title") ?: return null
    val memberships = series(json.optJSONArray("series"))
    val series = memberships.firstOrNull()
    // A book the last complete pass did not find keeps its place and its
    // reading history — a disconnected disk is not a deleted book — but
    // there are no bytes to fetch, so it is offered without a download.
    val present = json.optString("status") != "missing"
    return RemoteBook(
        remoteId = id,
        title = title,
        author = if (display?.has("author") == true) {
            display.stringOrNull("author")
        } else {
            authors(json.optJSONArray("contributors"))
        },
        coverHref = json.optString("cover_url").takeIf { it.isNotEmpty() },
        downloadHref = if (present) "/v1/books/$id/download" else null,
        sizeBytes = json.optLong("size_bytes").takeIf { it > 0 },
        updatedAt = SyncOps.parseTime(json.optString("updated_at")),
        seriesName = series?.name,
        seriesIndex = series?.position,
        seriesId = series?.id,
        series = memberships,
        seriesSource = json.optString("series_source").takeIf { it.isNotEmpty() },
        seriesClaimUpdatedAt = SyncOps.parseTime(json.optString("series_claim_updated_at")),
        folderId = json.optString("folder_id").takeIf { it.isNotEmpty() },
        sha256 = json.optString("sha256").takeIf { it.isNotEmpty() },
        hasAudiobook = present && json.optBoolean("has_audiobook"),
        metadata = details(json),
    )
}

/**
 * The descriptive fields, for the details screen. The description is
 * whatever the book's OPF held, so it may be HTML and is left to be
 * checked.
 */
private fun details(json: JSONObject): MetadataSnapshot = MetadataSnapshot(
    subtitle = json.stringOrNull("subtitle"),
    description = json.stringOrNull("description"),
    publishers = listOfNotNull(json.stringOrNull("publisher")),
    published = json.stringOrNull("published_date"),
    languages = strings(json.optJSONArray("languages")),
    subjects = strings(json.optJSONArray("subjects")),
    contributors = objects(json.optJSONArray("contributors")).mapNotNull { contributor ->
        contributor.stringOrNull("name")
            ?.let { Contributor(ContributorRoles.of(contributor.stringOrNull("role").orEmpty()), it) }
    },
    identifiers = objects(json.optJSONArray("identifiers")).mapNotNull { id ->
        identifierOf(id.stringOrNull("value"), id.stringOrNull("scheme"))
    },
)

/** Android's `optString` turns a JSON null into the text "null"; this does not. */
private fun JSONObject.stringOrNull(name: String): String? =
    if (isNull(name)) null else optString(name).takeIf { it.isNotEmpty() }

private fun strings(array: JSONArray?): List<String> =
    (0 until (array?.length() ?: 0)).mapNotNull { index ->
        array?.takeUnless { it.isNull(index) }?.optString(index)?.takeIf { it.isNotEmpty() }
    }

private fun objects(array: JSONArray?): List<JSONObject> =
    (0 until (array?.length() ?: 0)).mapNotNull { index -> array?.optJSONObject(index) }

internal fun series(array: JSONArray?): List<RemoteSeriesMembership> =
    (0 until (array?.length() ?: 0)).mapNotNull { index ->
        array?.optJSONObject(index)?.let { json ->
            val name = json.optString("name").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            RemoteSeriesMembership(
                id = json.optString("id").takeIf { it.isNotEmpty() },
                name = name,
                position = json.takeIf { it.has("position") && !it.isNull("position") }
                    ?.optDouble("position"),
                source = json.optString("source").takeIf { it.isNotEmpty() },
            )
        }
    }

private fun authors(contributors: JSONArray?): String? {
    val names = (0 until (contributors?.length() ?: 0)).mapNotNull { index ->
        contributors?.optJSONObject(index)
            ?.takeIf { it.optString("role") == "author" }
            ?.optString("name")
            ?.takeIf { it.isNotEmpty() }
    }
    return names.joinToString(", ").ifBlank { null }
}
