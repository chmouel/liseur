package com.chmouel.liseur.audiobook

import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.library.BookFingerprintStore
import com.chmouel.liseur.data.library.openableUri
import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.data.remote.RecordingSource
import com.chmouel.liseur.reader.ResourceAddress
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.readium.r2.shared.publication.services.isRestricted
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.use

internal fun Book.audioEdition() = listOf(id, openableUri(), fileModifiedAt, downloadedAt)

private fun Link.archivePath() = url().takeUnless { it is AbsoluteUrl }?.let {
    ResourceAddress.canonicalPath(it.toString())
}

private suspend fun Resource.xmlBytes(): ByteArray {
    val size = length().getOrNull() ?: throw IOException("Unknown document length")
    if (size !in 1..16L * 1024 * 1024) throw IOException("Invalid document length")
    return read(0 until size).getOrNull() ?: throw IOException("Cannot read document")
}

internal fun overlayKey(bookUrl: String, edition: String) = audioKey("epub-overlay-v1", bookUrl, edition)

internal suspend fun Publication.embeddedNarration(
    book: Book,
    rows: Flow<Book?>,
    fingerprints: BookFingerprintStore,
    cache: OverlayCache,
    label: String,
    preparing: suspend () -> Unit,
): Recording? {
    if (isRestricted || metadata.layout == Layout.FIXED) return null
    val spine = readingOrder.mapNotNull { link -> link.archivePath()?.let { it to link } }.toMap()
    val overlays = spine.mapValues { (_, link) ->
        link.alternates.firstOrNull { it.mediaType.toString().substringBefore(";").trim().equals("application/smil+xml", true) }?.archivePath()
    }
    if (overlays.values.all { it == null }) return null
    preparing()
    val uri = book.openableUri() ?: throw IOException("No local EPUB")
    val cached = if (book.fileModifiedAt != null && !uri.startsWith("content:")) fingerprints.of(book) else null
    val edition = (cached ?: fingerprints.compute(uri))?.sha256 ?: throw IOException("Cannot identify EPUB")
    val links = (resources + readingOrder + readingOrder.flatMap { it.alternates })
        .mapNotNull { link -> link.archivePath()?.let { it to link } }.toMap()
    fun resource(path: String): Resource = links[path]?.let { get(it.url()) }
        ?: throw IOException("Unknown EPUB resource")
    val schedule = compileOverlays(overlays,
        read = { resource(it).use { xml -> xml.xmlBytes() } },
        durationUs = { resource(it).use { audio -> audio.audioDurationUs() } },
    ) ?: throw IOException("No playable narration")
    var partial = schedule.partial
    val passages = schedule.cues.groupBy { it.target?.path }.flatMap { (path, cues) ->
        val link = spine[path] ?: return@flatMap emptyList()
        try {
            val text = OverlayText(resource(link.archivePath()!!).use { it.xmlBytes() })
            cues.mapNotNull { text.passage(it, link.url().toString()) }.also {
                if (text.hasGaps(it)) partial = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }.sortedBy { it.begin }
    val timeline = Timeline.overlay(passages, spine.values.map { it.url().toString() })
    val key = overlayKey(book.url, edition)
    val generation = book.audioEdition()
    val valid = rows.map { it?.audioEdition() == generation }
    return Recording(
        title = book.title,
        sourceLabel = label,
        tracks = schedule.tracks,
        chapters = schedule.chapters,
        checkpointKey = key,
        snapshot = key,
        aligned = passages.isNotEmpty(),
        load = { timeline },
        media = { schedule.media(cache, edition, ::resource) },
        valid = valid,
        revalidate = { valid.first() },
        source = RecordingSource.EMBEDDED,
        partial = partial || passages.size != schedule.cues.size,
    )
}
