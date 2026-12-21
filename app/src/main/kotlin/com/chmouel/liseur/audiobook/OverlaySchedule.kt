package com.chmouel.liseur.audiobook

import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URI
import kotlinx.coroutines.CancellationException
import org.jsoup.Jsoup
import org.jsoup.parser.Parser

internal data class OverlayTarget(val path: String, val fragment: String?)
internal data class OverlayClip(val path: String, val fromUs: Long, val untilUs: Long)
internal data class OverlayCue(
    val occurrence: Int,
    val target: OverlayTarget?,
    val clip: OverlayClip,
    val begin: Long,
    val finish: Long,
)

internal data class OverlaySchedule(
    val cues: List<OverlayCue>,
    val sources: List<OverlayClip>,
    val tracks: AudioTracks,
    val chapters: List<Long>,
)

// Limit both object count and variable-length metadata across all SMIL documents.
private const val MAX_CUES = 150_000
private const val MAX_REFERENCE_CHARS = 16 * 1024 * 1024
private const val MAX_JOINED_GAP_US = 500_000L

private val clock = Regex("""(\d+(?:\.\d+)?)(h|min|s|ms)?""")

internal fun overlayTimeUs(raw: String): Long {
    val parts = raw.trim().split(':')
    val seconds = if (parts.size == 1) {
        val (number, unit) = requireNotNull(clock.matchEntire(parts.single())).destructured
        number.toBigDecimal() * when (unit) {
            "h" -> BigDecimal(3600)
            "min" -> BigDecimal(60)
            "ms" -> BigDecimal("0.001")
            else -> BigDecimal.ONE
        }
    } else {
        require(parts.size in 2..3 && parts.dropLast(1).all { it.matches(Regex("[0-9]+")) })
        require(parts.last().matches(Regex("""\d+(?:\.\d+)?""")))
        parts.foldIndexed(BigDecimal.ZERO) { i, total, value ->
            val field = value.toBigDecimal()
            require((parts.size == 3 && i == 0) || field < BigDecimal(60))
            total * BigDecimal(60) + field
        }
    }
    return seconds.movePointRight(6).setScale(0, RoundingMode.HALF_UP).longValueExact()
}

/**
 * Resolves one overlay's references. Paths in the compiler are decoded
 * archive names, so each reference is resolved exactly once. The clips point
 * into a few audio files and documents: each document is resolved once and
 * only the fragment is decoded per clip, as java.net.URI would decode it.
 */
private class OverlayReferences(private val base: String) {
    private val documents = HashMap<String, String?>()

    fun resolve(raw: String): OverlayTarget? {
        val ref = raw.trim().replace(" ", "%20")
        val hash = ref.indexOf('#')
        val document = if (hash < 0) ref else ref.substring(0, hash)
        val path = if (document in documents) {
            documents[document]
        } else {
            runCatching { path(document) }.getOrNull().also { documents[document] = it }
        } ?: return null
        if (hash < 0) return OverlayTarget(path, null)
        val fragment = ref.substring(hash + 1)
        val decoded = if (fragment.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "-._~" }) {
            fragment
        } else {
            runCatching { URI("#$fragment").fragment }.getOrElse { return null }
        }
        return OverlayTarget(path, decoded?.takeIf { it.isNotBlank() })
    }

    private fun path(document: String): String {
        val url = URI(document)
        require(!url.isAbsolute && url.rawAuthority == null && !url.rawPath.isNullOrEmpty() && !url.rawPath.startsWith('/'))
        val path = URI(null, null, "/$base", null).resolve(url).normalize().path.removePrefix("/")
        require(path.isNotBlank() && '\\' !in path && path.split('/').none { it == ".." || it == "." })
        return path
    }
}

internal suspend fun compileOverlays(
    associations: Map<String, String?>,
    read: suspend (String) -> ByteArray,
    exists: suspend (String) -> Boolean,
    durationUs: suspend (String) -> Long,
): OverlaySchedule? {
    val cues = mutableListOf<OverlayCue>()
    val sources = mutableListOf<OverlayClip>()
    val starts = mutableListOf<Long>()
    val chapters = mutableListOf<Long>()
    val present = mutableMapOf<String, Boolean>()
    val durations = mutableMapOf<String, Long>()
    var lastChapter: String? = null
    var elapsedUs = 0L
    var referenceChars = 0
    fun millis() = elapsedUs / 1000
    for (overlay in associations.values.filterNotNull().distinct()) {
        val xml = try {
            Jsoup.parse(read(overlay).inputStream(), null, "", Parser.xmlParser())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            continue
        }
        val body = xml.getAllElements().firstOrNull { it.tagName().substringAfter(':') == "body" } ?: continue
        val references = OverlayReferences(overlay)
        // Document order flattens nested sequential containers without reordering par siblings.
        for (par in body.getAllElements()) {
            if (par.tagName().substringAfter(':') != "par") continue
            fun src(name: String) = par.children().firstOrNull { it.tagName().substringAfter(':') == name }
            val audio = src("audio") ?: continue
            val target = src("text")?.let { references.resolve(it.attr("src")) }?.takeIf { associations[it.path] == overlay }
            val path = references.resolve(audio.attr("src"))?.path ?: continue
            if (!present.getOrPut(path) { exists(path) }) continue
            val clipEnd = audio.attr("clipEnd")
            // A written end stands as is: the length probe can come up short, and playback
            // stops at the real end of the file anyway. Only an open-ended clip needs it.
            val fileEnd = if (clipEnd.isBlank()) {
                durations.getOrPut(path) {
                    try {
                        durationUs(path).coerceAtLeast(0)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        0L
                    }
                }
            } else null
            val clip = runCatching {
                val from = audio.attr("clipBegin").ifBlank { "0" }.let(::overlayTimeUs)
                OverlayClip(path, from, fileEnd ?: overlayTimeUs(clipEnd))
            }.getOrNull()
            if (clip == null || clip.untilUs - clip.fromUs < 1000) continue
            referenceChars += path.length + (target?.path?.length ?: 0) + (target?.fragment?.length ?: 0)
            if (cues.size >= MAX_CUES || referenceChars > MAX_REFERENCE_CHARS) return null
            // A short pause between clips of one file plays through instead of starting another
            // source, which scans the file again. The cue before the pause holds until the next.
            val previous = sources.lastOrNull()
                ?.takeIf { it.path == path && clip.fromUs - it.untilUs in 0..MAX_JOINED_GAP_US }
            if (previous != null && clip.fromUs > previous.untilUs) {
                elapsedUs = Math.addExact(elapsedUs, clip.fromUs - previous.untilUs)
                cues[cues.lastIndex] = cues.last().copy(finish = millis())
            }
            val begin = millis()
            elapsedUs = Math.addExact(elapsedUs, clip.untilUs - clip.fromUs)
            if (previous != null) {
                sources[sources.lastIndex] = previous.copy(untilUs = clip.untilUs)
            } else {
                starts += begin
                sources += clip
            }
            if (target != null && target.path != lastChapter) {
                chapters += begin
                lastChapter = target.path
            }
            cues += OverlayCue(cues.size, target, clip, begin, millis())
        }
    }
    if (cues.isEmpty()) return null
    return OverlaySchedule(cues, sources, AudioTracks(starts, millis()), chapters)
}
