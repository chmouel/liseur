package com.chmouel.liseur.data.calibre

import com.chmouel.liseur.data.remote.BOOK_HEADER_BYTES
import com.chmouel.liseur.data.remote.RemoteHttp
import com.chmouel.liseur.data.remote.RemoteHttpFailure
import com.chmouel.liseur.data.remote.SyncFailure
import com.chmouel.liseur.data.remote.isEpub
import com.chmouel.liseur.data.remote.isHtmlBookResponse
import com.chmouel.liseur.domain.BookFingerprints
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.Request
import okio.buffer
import okio.source

/** Why a download did not finish, in terms the library can explain. */
sealed interface DownloadFailure {
    /** The account session could not be renewed; its permission is unknown. */
    data object Authentication : DownloadFailure

    /** The account is not allowed to download books from this server. */
    data object NotAllowed : DownloadFailure

    /** The book is no longer downloadable from the catalog. */
    data object Gone : DownloadFailure

    /** There is no room left on the device for the rest of the file. */
    data object OutOfSpace : DownloadFailure

    data object InvalidEpub : DownloadFailure

    data class BrowserRequired(val url: String) : DownloadFailure

    data class Network(val message: String) : DownloadFailure
}

sealed interface DownloadOutcome {
    data class Done(val file: File) : DownloadOutcome
    data class Failed(val reason: DownloadFailure) : DownloadOutcome
}

/**
 * Fetches a book file from a server.
 *
 * The bytes go to a `.part` file first and are only moved into place once
 * the server says the transfer is complete, so a download killed halfway
 * can never leave something that looks like a readable book. A partial
 * file is kept and resumed with a `Range` request, guarded by the ETag
 * so a book edited on the server is fetched again rather than stitched
 * together from two different versions.
 */
class BookDownloader(
    private val http: RemoteHttp = RemoteHttp(),
    /**
     * How many bytes are still free where the file is being written, or
     * null to write without looking.
     *
     * Checked as the bytes go down rather than once before they start,
     * because several downloads can run at once and a check made before
     * writing is exactly the check they all pass together. Nothing needs
     * to be coordinated between them: this is not a prediction but a
     * reading, and every sibling's part-file has already been taken out
     * of it by the time it is read.
     */
    private val freeSpace: (() -> Long)? = null,
    private val validateOpdsEpub: Boolean = false,
) {

    suspend fun download(
        request: Request.Builder,
        target: File,
        onProgress: suspend (downloaded: Long, total: Long?) -> Unit = { _, _ -> },
    ): DownloadOutcome = withContext(Dispatchers.IO) {
        val partial = File(target.parentFile, target.name + ".part")
        val etagFile = File(target.parentFile, target.name + ".etag")
        target.parentFile?.mkdirs()

        fun rejectDownload(website: HttpUrl? = null): DownloadOutcome.Failed {
            partial.delete()
            etagFile.delete()
            val browserUrl = website?.forBrowser()?.toString()
            return DownloadOutcome.Failed(
                if (browserUrl != null && browserUrl.length <= 2048) DownloadFailure.BrowserRequired(browserUrl)
                else DownloadFailure.InvalidEpub,
            )
        }

        // The validator is kept with the address it came from: an ETag
        // only names a version of one resource, so a partial file from
        // another format of the book must not be continued with this one.
        val source = sourceOf(request.build().url.toString())
        val etag = etagFile.takeIf { partial.exists() && it.exists() }
            ?.readLines()
            ?.takeIf { it.size == 2 && it[0] == source }
            ?.get(1)
        val resumeFrom = if (etag != null) partial.length() else 0L
        if (resumeFrom == 0L) {
            partial.delete()
            etagFile.delete()
        }

        // A weak validator cannot be sent in If-Range. A content digest
        // can instead be verified against the complete file after appending.
        val digest = etag?.let { WEAK_SHA256.matchEntire(it)?.groupValues?.get(1) }
        val call = request.build().newBuilder()
            .header("Accept-Encoding", "identity")
            .apply {
                if (resumeFrom > 0 && etag != null) {
                    header("Range", "bytes=$resumeFrom-")
                    if (digest == null) header("If-Range", etag)
                }
            }
            .build()

        val transfer = http.client.newCall(call)
        // Unblock execute/read immediately on pause, including a stalled server.
        val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                transfer.cancel()
            }
        }
        try {
            transfer.execute().use { response ->
                fun restart(): DownloadOutcome.Failed {
                    partial.delete()
                    etagFile.delete()
                    return DownloadOutcome.Failed(DownloadFailure.Network("Invalid download range"))
                }
                when (response.code) {
                    416 -> return@withContext restart()
                    401 -> return@withContext DownloadOutcome.Failed(DownloadFailure.Authentication)
                    403 -> return@withContext DownloadOutcome.Failed(DownloadFailure.NotAllowed)
                    404, 410 -> return@withContext DownloadOutcome.Failed(DownloadFailure.Gone)
                    // The book's bytes changed on the server since they
                    // were catalogued (liseur-sync in-place storage): the
                    // file this row describes is gone, not unreachable.
                    409 -> return@withContext DownloadOutcome.Failed(DownloadFailure.Gone)
                }
                if (!response.isSuccessful) {
                    return@withContext DownloadOutcome.Failed(
                        DownloadFailure.Network("Server answered ${response.code}"),
                    )
                }

                // 206 continues the partial file; 200 means the server sent
                // the whole book again, so anything kept must be thrown away.
                val appending = response.code == 206
                val range = response.header("Content-Range")?.let(CONTENT_RANGE::matchEntire)
                val rangeEnd = range?.groupValues?.get(2)?.toLongOrNull()
                val rangeTotal = range?.groupValues?.get(3)?.toLongOrNull()
                val validator = response.header("ETag")?.takeIf { !it.startsWith("W/") || WEAK_SHA256.matches(it) }
                    ?: response.header("Last-Modified")
                if (appending) {
                    if (resumeFrom == 0L || (validator != null && validator != etag) ||
                        range?.groupValues?.get(1)?.toLongOrNull() != resumeFrom ||
                        rangeEnd == null || rangeEnd < resumeFrom || rangeTotal == null || rangeEnd >= rangeTotal
                    ) return@withContext restart()
                } else {
                    partial.delete()
                    etagFile.delete()
                    validator?.let { etagFile.writeText("$source\n$it") }
                }

                val body = response.body
                if (validateOpdsEpub && !appending) {
                    val header = response.peekBody(BOOK_HEADER_BYTES.toLong()).bytes()
                    if (isHtmlBookResponse(header) ||
                        (body.contentType()?.subtype in listOf("html", "xhtml+xml") &&
                            !header.hasZipHeader())
                    ) {
                        return@withContext rejectDownload(response.request.url)
                    }
                }
                val alreadyHave = if (appending) resumeFrom else 0L
                val total = if (appending) rangeTotal else body.contentLength().takeIf { it > 0 }
                onProgress(alreadyHave, total)

                body.byteStream().use { input ->
                    java.io.FileOutputStream(partial, appending).use { output ->
                        val buffer = ByteArray(BUFFER)
                        var written = alreadyHave
                        var sinceReport = 0L
                        var sinceSpaceCheck = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            written += read
                            sinceReport += read
                            sinceSpaceCheck += read
                            if (sinceSpaceCheck >= CHECK_SPACE_EVERY) {
                                sinceSpaceCheck = 0
                                if (outOfSpace()) {
                                    return@withContext DownloadOutcome.Failed(
                                        DownloadFailure.OutOfSpace,
                                    )
                                }
                            }
                            if (sinceReport >= REPORT_EVERY) {
                                onProgress(written, total)
                                sinceReport = 0
                            }
                        }
                        output.flush()
                        onProgress(written, total)
                    }
                }
                coroutineContext.ensureActive()
                if (appending && partial.length() - 1 != rangeEnd) return@withContext restart()
                if (total != null && partial.length() != total) {
                    return@withContext DownloadOutcome.Failed(DownloadFailure.Network("Incomplete download"))
                }
                if (appending && digest != null && partial.inputStream().use { BookFingerprints.of(it).sha256 } != digest) {
                    return@withContext restart()
                }
                if (validateOpdsEpub && !isEpub(partial)) {
                    val resumedHtml = appending && partial.source().buffer().use { file ->
                        file.request(BOOK_HEADER_BYTES.toLong())
                        isHtmlBookResponse(file.readByteArray(minOf(file.buffer.size, BOOK_HEADER_BYTES.toLong())))
                    }
                    return@withContext rejectDownload(response.request.url.takeIf { resumedHtml })
                }
            }

            coroutineContext.ensureActive()
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) {
                return@withContext DownloadOutcome.Failed(
                    DownloadFailure.Network("Could not save the book"),
                )
            }
            etagFile.delete()
            DownloadOutcome.Done(target)
        } catch (e: RemoteHttpFailure) {
            coroutineContext.ensureActive()
            // Raised before the request left, when the interceptor could
            // not renew the session. Retrying would only fail again.
            if (e.reason == SyncFailure.Unauthorised) {
                DownloadOutcome.Failed(DownloadFailure.Authentication)
            } else if (e.reason == SyncFailure.InsecureTransport) {
                // A redirect the catalog's rules refuse will be refused
                // again, so the book fails instead of being retried.
                DownloadOutcome.Failed(DownloadFailure.Gone)
            } else {
                DownloadOutcome.Failed(DownloadFailure.Network(e.message ?: "The download stopped"))
            }
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            // A periodic check can be overtaken between two readings,
            // and the filesystem gets the last word either way. Telling
            // this apart from a dropped connection matters: one is worth
            // retrying and the other is worth stopping for.
            if (isOutOfSpace(e)) {
                DownloadOutcome.Failed(DownloadFailure.OutOfSpace)
            } else {
                DownloadOutcome.Failed(DownloadFailure.Network(e.message ?: "The download stopped"))
            }
        } finally {
            cancellation.cancel()
        }
    }

    private fun HttpUrl.forBrowser(): HttpUrl =
        newBuilder().username("").password("").query(null).fragment(null).apply {
            for (name in queryParameterNames) {
                if (name.lowercase() !in BOOK_QUERY_PARAMETERS) continue
                for (value in queryParameterValues(name)) {
                    if (value != null && BOOK_QUERY_VALUE.matches(value)) addQueryParameter(name, value)
                }
            }
        }.build()

    private fun ByteArray.hasZipHeader(): Boolean =
        size >= 4 && this[0] == 'P'.code.toByte() && this[1] == 'K'.code.toByte() && this[2] == 3.toByte() && this[3] == 4.toByte()

    private fun outOfSpace(): Boolean {
        val free = freeSpace?.invoke() ?: return false
        return free < BULK_DOWNLOAD_RESERVE_BYTES
    }

    private companion object {
        val CONTENT_RANGE = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)", RegexOption.IGNORE_CASE)
        val WEAK_SHA256 = Regex("W/\"([a-f0-9]{64})\"")
        val BOOK_QUERY_PARAMETERS = setOf("id", "book", "book_id", "bookid")
        val BOOK_QUERY_VALUE = Regex("[0-9]{1,18}")
        const val BUFFER = 64 * 1024
        const val REPORT_EVERY = 32 * 1024
        const val CHECK_SPACE_EVERY = 4L * 1024 * 1024
    }
}

/** What a resumable download came from: a digest, since a URL can carry a key. */
internal fun sourceOf(url: String): String =
    java.security.MessageDigest.getInstance("SHA-256")
        .digest(url.toByteArray())
        .joinToString("") { "%02x".format(it) }

/**
 * Whether the filesystem, rather than the network, is what stopped a
 * write.
 *
 * There is no typed exception for it: `ENOSPC` surfaces as a plain
 * [IOException] whose message the C library wrote, so the message is all
 * there is to go on. Matched loosely and case-insensitively, and read as
 * a hint — a miss falls back to treating it as a network failure, which
 * is retried, and a device that is genuinely full will simply say so
 * again.
 */
internal fun isOutOfSpace(e: IOException): Boolean {
    val message = generateSequence(e as Throwable) { it.cause }
        .mapNotNull { it.message }
        .joinToString(" ")
        .lowercase()
    return "enospc" in message ||
        "no space left" in message ||
        "not enough space" in message ||
        "disk full" in message
}
