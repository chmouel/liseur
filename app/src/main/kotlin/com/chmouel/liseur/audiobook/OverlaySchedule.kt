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
    val partial: Boolean,
)

// Limit both object count and variable-length metadata across all SMIL documents.
private const val MAX_CUES = 150_000
private const val MAX_REFERENCE_CHARS = 16 * 1024 * 1024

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

// Paths in the compiler are decoded archive names. Resolve references exactly once.
private fun resolve(base: String, ref: String): OverlayTarget {
    val url = URI(ref.trim().replace(" ", "%20"))
    require(!url.isAbsolute && url.rawAuthority == null && !url.rawPath.isNullOrEmpty() && !url.rawPath.startsWith('/'))
    val resolved = URI(null, null, "/$base", null).resolve(url).normalize()
    val path = resolved.path.removePrefix("/")
    require(path.isNotBlank() && '\\' !in path && path.split('/').none { it == ".." || it == "." })
    return OverlayTarget(path, resolved.fragment?.takeIf { it.isNotBlank() })
}

internal suspend fun compileOverlays(
    associations: Map<String, String?>,
    read: suspend (String) -> ByteArray,
    durationUs: suspend (String) -> Long,
): OverlaySchedule? {
    val cues = mutableListOf<OverlayCue>()
    val sources = mutableListOf<OverlayClip>()
    val starts = mutableListOf<Long>()
    val chapters = mutableListOf<Long>()
    val durations = mutableMapOf<String, Long>()
    var lastChapter: String? = null
    var partial = false
    var elapsedUs = 0L
    var referenceChars = 0
    fun millis() = elapsedUs / 1000
    for (overlay in associations.values.filterNotNull().distinct()) {
        val xml = try {
            Jsoup.parse(read(overlay).inputStream(), null, "", Parser.xmlParser())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            partial = true
            continue
        }
        val body = xml.getAllElements().firstOrNull { it.tagName().substringAfter(':') == "body" }
        if (body == null) {
            partial = true
            continue
        }
        // Document order flattens nested sequential containers without reordering par siblings.
        for (par in body.getAllElements()) {
            if (par.tagName().substringAfter(':') != "par") continue
            fun src(name: String) = par.children().firstOrNull { it.tagName().substringAfter(':') == name }
            val audio = src("audio")
            if (audio == null) {
                partial = true
                continue
            }
            val target = runCatching { resolve(overlay, requireNotNull(src("text")).attr("src")) }
                .getOrNull()?.takeIf { associations[it.path] == overlay }
            if (target == null) partial = true
            val path = runCatching { resolve(overlay, audio.attr("src").also { require(it.isNotBlank()) }).path }
                .getOrNull()
            if (path == null) {
                partial = true
                continue
            }
            val duration = durations.getOrPut(path) {
                try {
                    durationUs(path).coerceAtLeast(0)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    0L
                }
            }
            val clip = runCatching {
                val from = audio.attr("clipBegin").ifBlank { "0" }.let(::overlayTimeUs)
                val until = audio.attr("clipEnd").takeIf { it.isNotBlank() }?.let(::overlayTimeUs) ?: duration
                OverlayClip(path, from, minOf(until, duration))
            }.getOrNull()
            if (clip == null || clip.untilUs - clip.fromUs < 1000) {
                partial = true
                continue
            }
            referenceChars += path.length + (target?.path?.length ?: 0) + (target?.fragment?.length ?: 0)
            if (cues.size >= MAX_CUES || referenceChars > MAX_REFERENCE_CHARS) return null
            val begin = millis()
            elapsedUs = Math.addExact(elapsedUs, clip.untilUs - clip.fromUs)
            val previous = sources.lastOrNull()
            if (previous != null && previous.path == path && previous.untilUs == clip.fromUs) {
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
    val covered = cues.mapNotNullTo(mutableSetOf()) { it.target?.path }
    return OverlaySchedule(cues, sources, AudioTracks(starts, millis()), chapters, partial || !covered.containsAll(associations.keys))
}
