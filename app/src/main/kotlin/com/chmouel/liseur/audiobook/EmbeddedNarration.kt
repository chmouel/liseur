package com.chmouel.liseur.audiobook

import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.library.BookFingerprintStore
import com.chmouel.liseur.data.library.openableUri
import com.chmouel.liseur.data.remote.Recording
import com.chmouel.liseur.data.remote.RecordingSource
import com.chmouel.liseur.reader.OpenBookHandle
import com.chmouel.liseur.reader.ResourceAddress
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.isRestricted
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.resource.Resource
import org.readium.r2.shared.util.use

internal data class AudioEdition(val id: Long, val uri: String?, val modified: Long?, val downloaded: Long?)

internal fun Book.audioEdition() = AudioEdition(id, openableUri(), fileModifiedAt, downloadedAt)

private fun Link.archivePath() = url().takeUnless { it is AbsoluteUrl }?.let {
    ResourceAddress.canonicalPath(it.toString())
}

private suspend fun Resource.xmlBytes(): ByteArray {
    val size = length().getOrNull() ?: throw IOException("Unknown document length")
    if (size !in 1..16L * 1024 * 1024) throw IOException("Invalid document length")
    return read(0 until size).getOrNull() ?: throw IOException("Cannot read document")
}

internal fun overlayKey(bookUrl: String, edition: String, digest: String): String =
    audioKey("epub-overlay-v3", bookUrl, edition, digest)

/**
 * A failed resource probe can remove a clip and shift every subsequent
 * timestamp, so the key covers every cue. The fields are buffered, since
 * each digest update is a call into native code.
 */
internal fun overlayDigest(cues: List<OverlayCue>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val sink = object : OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }
    BufferedOutputStream(DigestOutputStream(sink, digest), 64 * 1024).use { out ->
        fun field(value: String) {
            out.write(value.toByteArray())
            out.write(0)
        }
        for (cue in cues) {
            field(cue.clip.path)
            field(cue.clip.fromUs.toString())
            field(cue.clip.untilUs.toString())
            field(cue.target?.path.orEmpty())
            field(cue.target?.fragment.orEmpty())
        }
    }
    return digest.digest().toHexString()
}

/**
 * Maps [cues] onto the text of the spine documents in [overlays]. Narration
 * is partial when more than a tenth of the letters from the first to the
 * last narrated document go unspoken. Front and back matter, notes and
 * unreadable documents stay out of that count.
 */
internal suspend fun overlayPassages(
    overlays: Map<String, String?>,
    cues: List<OverlayCue>,
    language: Locale,
    href: (String) -> String,
    read: suspend (String) -> ByteArray,
): Pair<List<AudioPassage>, Boolean> {
    val targeted = cues.groupBy { it.target?.path }
    val budget = OverlayQuoteBudget()
    var letters = 0L
    var unspoken = 0L
    val span = overlays.keys.dropWhile { overlays[it] == null }.dropLastWhile { overlays[it] == null }
    val passages = span.flatMap { path ->
        val documentCues = targeted[path].orEmpty()
        try {
            val text = OverlayText(read(path), budget, language)
            val link = href(path)
            val mapped = documentCues.mapNotNull { text.passage(it, link) }
            val total = text.letters()
            letters += total
            unspoken += when {
                documentCues.isEmpty() -> total
                // Cues that match no text (whole-document or image targets, a spent
                // quote budget) still narrate the document.
                mapped.isEmpty() || budget.spent -> 0
                else -> text.unspoken(mapped)
            }
            text.groupWords(mapped)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }.sortedBy { it.begin }
    return passages to (unspoken * 10 > letters)
}

/** An edition's compiled narration. It holds nothing from an open publication. */
internal class CompiledNarration(val schedule: OverlaySchedule, val timeline: Timeline, val partial: Boolean) {
    val digest = overlayDigest(schedule.cues)
}

/**
 * Compiling reads every overlay and narrated document, so the latest
 * edition stays compiled for the reader's next resume or reopening.
 *
 * A provider can reuse a URI and modification time, so a content:// EPUB
 * is identified by reading all of it rather than by its stored
 * fingerprint. That read is kept for this process only, while [stamp],
 * what the provider reports without a read, stays the same. A null stamp
 * is never trusted.
 */
internal class CompiledNarrations(private val stamp: (uri: String) -> Any?) {
    private class Compiled(val generation: AudioEdition, val edition: String, val narration: CompiledNarration)

    private val lock = Mutex()
    private val editions = ConcurrentHashMap<String, Pair<Any, String>>()

    @Volatile
    private var latest: Compiled? = null

    suspend fun edition(uri: String, read: suspend () -> String): String {
        val before = stamp(uri)
        editions[uri]?.takeIf { before != null && it.first == before }?.let { return it.second }
        val edition = read()
        // A read that raced a write says nothing about the bytes.
        if (before != null && stamp(uri) == before) editions[uri] = before to edition else editions.remove(uri)
        return edition
    }

    /**
     * The edition [identify] names for [generation], with its narration.
     * Unless [generation] is the one compiled, compiling runs while it is
     * identified, since either can take a full read of the EPUB. Only
     * [preparing] and [identify] run in the caller's coroutine.
     */
    suspend fun of(
        generation: AudioEdition,
        preparing: suspend () -> Unit,
        identify: suspend () -> String,
        compile: suspend () -> CompiledNarration,
    ): Pair<String, CompiledNarration> {
        val announced = latest?.generation != generation
        // Announced before waiting too, since another edition may be compiling.
        if (announced) preparing()
        return lock.withLock {
            val held = latest
            val current = if (held != null && held.generation == generation) {
                val edition = identify()
                val narration = if (held.edition == edition) {
                    held.narration
                } else {
                    if (!announced) preparing()
                    compile()
                }
                Compiled(generation, edition, narration)
            } else {
                if (!announced) preparing()
                coroutineScope {
                    val fresh = async { compile() }
                    val edition = identify()
                    val narration = if (held != null && held.edition == edition) {
                        fresh.cancel()
                        held.narration
                    } else {
                        fresh.await()
                    }
                    Compiled(generation, edition, narration)
                }
            }
            latest = current
            current.edition to current.narration
        }
    }
}

/** Announces [preparing] only before work that takes a while: identifying the EPUB or compiling it. */
internal suspend fun Publication.embeddedNarration(
    book: Book,
    rows: Flow<Book?>,
    fingerprints: BookFingerprintStore,
    handle: OpenBookHandle?,
    playback: Boolean,
    compiled: CompiledNarrations,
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
    val uri = book.openableUri() ?: throw IOException("No local EPUB")
    val generation = book.audioEdition()
    suspend fun fingerprint(): String {
        preparing()
        val cached = if (book.fileModifiedAt != null && !uri.startsWith("content:")) fingerprints.of(book) else null
        return (cached ?: fingerprints.compute(uri))?.sha256 ?: throw IOException("Cannot identify EPUB")
    }
    suspend fun identify() = if (uri.startsWith("content:")) compiled.edition(uri, ::fingerprint) else fingerprint()
    val links = (resources + readingOrder + readingOrder.flatMap { it.alternates })
        .mapNotNull { link -> link.archivePath()?.let { it to link } }.toMap()
    fun resource(path: String): Resource = links[path]?.let { get(it.url()) }
        ?: throw IOException("Unknown EPUB resource")
    suspend fun compile(): CompiledNarration {
        val schedule = compileOverlays(overlays,
            read = { resource(it).use { xml -> xml.xmlBytes() } },
            exists = { path -> links[path]?.let { get(it.url()) }?.use { true } ?: false },
            durationUs = { resource(it).use { audio -> audio.audioDurationUs() } },
        ) ?: throw IOException("No playable narration")
        val (passages, partial) = overlayPassages(overlays, schedule.cues, metadata.language?.locale ?: Locale.ROOT,
            href = { spine.getValue(it).url().toString() },
            read = { resource(it).use { xml -> xml.xmlBytes() } },
        )
        return CompiledNarration(schedule, Timeline.overlay(passages, spine.values.map { it.url().toString() }), partial)
    }
    val (edition, narration) =
        compiled.of(generation, preparing, { handle?.overlayFingerprint(generation, ::identify) ?: identify() }, ::compile)
    val schedule = narration.schedule
    val key = overlayKey(book.url, edition, narration.digest)
    val valid = rows.map { it?.audioEdition() == generation }
    return Recording(
        title = book.title,
        sourceLabel = label,
        tracks = schedule.tracks,
        chapters = schedule.chapters,
        checkpointKey = key,
        snapshot = key,
        aligned = narration.timeline.passages.isNotEmpty(),
        load = { narration.timeline },
        // A book opened just to look is closed again at once, so only a reader's recording plays.
        media = if (playback && handle != null) {
            { schedule.media(cache, edition, ::resource) }
        } else {
            { error("Embedded narration plays only from an open book") }
        },
        valid = valid,
        revalidate = { valid.first() },
        source = RecordingSource.EMBEDDED,
        partial = narration.partial,
    )
}
