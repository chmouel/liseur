package com.chmouel.liseur.tts

import android.util.Log
import com.chmouel.liseur.BuildConfig
import com.chmouel.liseur.translate.TranslationError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.readium.r2.shared.publication.Locator

/**
 * Speech for the sentences about to be read, fetched ahead of the voice.
 *
 * Readium hands the engine one sentence at a time and says nothing about
 * what comes next, so [UtterancePrefetcher] walks the book alongside it and
 * fills this cache; the engine only ever [claim]s from it. A miss is just a
 * request made then. Used from the main thread; only the requests
 * themselves run elsewhere.
 */
class SpeechCache(
    private val scope: CoroutineScope,
    private var synthesize: suspend (String, String?) -> SpeechAudio,
    private val maxConcurrent: Int = MAX_CONCURRENT,
    private val maxBytes: Long = MAX_BYTES,
    /**
     * What a request says, in pieces each within a request's bounds, given
     * the source text before it when known; null to say the key's text.
     * Read translated, this is where the sentence is translated, before
     * its audio is asked for: a translation that fails fails the request.
     */
    private val prepare: (suspend (SpeechKey, String?) -> List<String>)? = null,
    private val nowMillis: () -> Long = android.os.SystemClock::elapsedRealtime,
    private var configurationIdentity: String? = null,
    /** Non-spoken reference context resolved for a request before synthesis. */
    private val context: (suspend (SpeechKey, String?) -> String?)? = null,
) {
    constructor(
        scope: CoroutineScope,
        synthesize: suspend (String) -> SpeechAudio,
        maxConcurrent: Int = MAX_CONCURRENT,
        maxBytes: Long = MAX_BYTES,
        prepare: (suspend (SpeechKey, String?) -> List<String>)? = null,
        nowMillis: () -> Long = android.os.SystemClock::elapsedRealtime,
        configurationIdentity: String? = null,
        context: (suspend (SpeechKey, String?) -> String?)? = null,
    ) : this(
        scope = scope,
        synthesize = { text, _ -> synthesize(text) },
        maxConcurrent = maxConcurrent,
        maxBytes = maxBytes,
        prepare = prepare,
        nowMillis = nowMillis,
        configurationIdentity = configurationIdentity,
        context = context,
    )

    private class Entry(val audio: Deferred<SpeechAudio>, var bytes: Long = 0, var frames: Int = 0)
    internal var stats: NarrationStats? = null
    internal var stream: (suspend (String, DeviceFeed) -> SpeechAudio)? = null
    private var deviation = 0L
    private var averageFrames = 0L
    private val foreground = mutableSetOf<Deferred<SpeechAudio>>()
    private var voiceEpoch = 0L
    private val history = linkedMapOf<SpeechKey, SpeechAudio>()

    private val replayable = mutableSetOf<SpeechKey>()

    internal fun moved() {
        replayable.clear()
        replayable.addAll(history.keys)
    }

    private fun replay(key: SpeechKey) = history[key]?.takeIf { key in replayable }

    internal fun remember(key: SpeechKey, audio: SpeechAudio) {
        if (audio.voiceEpoch != voiceEpoch) return
        replayable.remove(key)
        history.remove(key)
        history[key] = audio
        val budget = minOf(60 * SpeechAudio.SAMPLE_RATE * 2, 4 * 1024 * 1024)
        while (history.values.sumOf { it.pcm.size.toLong() } > budget) history.remove(history.keys.first())
        stats?.record("Replay (ms)", history.values.sumOf { it.frames.toLong() } / 24)
    }

    internal fun discard(keys: Collection<SpeechKey>) {
        for (key in keys) {
            val entry = entries.remove(configurationIdentity to key) ?: continue
            stats?.count("Discarded")
            entry.audio.cancel()
        }
    }

    internal fun clearHistory() {
        voiceEpoch++
        history.clear()
        replayable.clear()
    }

    private var latencyMillis = 0L
    private val requests = Semaphore(maxConcurrent)
    private val entries = LinkedHashMap<Pair<String?, SpeechKey>, Entry>()
    private var currentTranslationIdentity: String? = null
    private var hasTranslationIdentity = false
    private var currentContextIdentity: String? = null
    private var hasContextIdentity = false

    /** Bumped on every restart; speculative work from an older generation is dropped. */
    var generation = 0L
        private set

    /** Set by an invalid key or voice, or a quota error: speculative requests stop until the next restart. */
    var halted = false
        private set

    /** Requests made, for the tests. */
    var requestsMade = 0
        private set

    val cachedBytes: Long get() = entries.values.sumOf { it.bytes }

    val hasRoom: Boolean get() = !halted && cachedBytes < maxBytes

    private fun missingFrames(speed: Float, timeLeft: Long): Float {
        val fastDevice = stream != null && latencyMillis in 1..500 && averageFrames > latencyMillis * 48 * speed
        val floor = if (fastDevice) 10_000L else 15_000L
        val slowSupply = averageFrames > 0 && latencyMillis * 24 * speed > averageFrames
        stats?.record("Supply below playback speed", if (slowSupply) 1 else 0)
        val estimate = (if (slowSupply) 5 else 3) * latencyMillis + 2 * deviation
        val target = minOf(timeLeft, estimate.coerceIn(floor, 30_000L))
        val ready = entries.values.takeWhile { it.bytes > 0 }.sumOf { it.frames.toLong() }
        stats?.record("Ready (ms)", (ready / (24 * speed)).toLong())
        stats?.record("Target (ms)", target)
        return target * 24 * speed - ready
    }

    /** Recheck reservations when a request finishes. A long estimate can hide a short reply. */
    internal suspend fun waitForSlot(speed: () -> Float, timeLeft: () -> Long): Boolean {
        while (hasRoom) {
            val missing = missingFrames(speed(), timeLeft())
            if (missing <= 0) return false
            foreground.removeAll { it.isCompleted }
            val pending = entries.values.map { it.audio }.filterNot { it.isCompleted }
            val estimate = pending.size * averageFrames
            if (pending.size + foreground.size < maxConcurrent && estimate < missing &&
                cachedBytes + estimate * 2 < maxBytes
            ) return true
            select<Unit> { for (audio in pending + foreground) audio.onJoin {} }
        }
        return false
    }

    private fun selectIdentity(key: SpeechKey) {
        if ((hasTranslationIdentity && currentTranslationIdentity != key.translationIdentity) ||
            (hasContextIdentity && currentContextIdentity != key.contextIdentity)
        ) {
            clearHistory()
            restart()
        }
        currentTranslationIdentity = key.translationIdentity
        hasTranslationIdentity = true
        currentContextIdentity = key.contextIdentity
        hasContextIdentity = true
    }

    /** Starts fetching [text] unless it is already here or on its way. */
    fun prefetch(text: String) = prefetch(SpeechKey(text))

    /** Starts fetching [key], with [previous] the source text before it, unless it is already here or on its way. */
    fun prefetch(key: SpeechKey, previous: String? = null) {
        if (key.silent) return
        selectIdentity(key)
        val cacheKey = configurationIdentity to key
        if (!hasRoom || entries.containsKey(cacheKey)) return
        replay(key)?.let {
            if (it.pcm.size + cachedBytes <= maxBytes) {
                entries[cacheKey] = Entry(CompletableDeferred(it), it.pcm.size.toLong(), it.playableFrames)
            }
            return
        }
        val generation = generation
        lateinit var entry: Entry
        // Started only once stored: audio that comes back at once is looked up by its entry.
        entry = Entry(
            request(key, previous, CoroutineStart.LAZY) { audio ->
                if (generation == this.generation && entries[cacheKey] === entry) {
                    val bytes = audio.pcm.size.toLong()
                    // Requests in flight weigh nothing until they arrive, so
                    // the budget is held here; [claim] asks again if needed.
                    if (cachedBytes + bytes > maxBytes) {
                        entries.remove(cacheKey)
                    } else {
                        entry.bytes = bytes
                        entry.frames = audio.playableFrames
                    }
                }
            },
        )
        entries[cacheKey] = entry
        entry.audio.start()
    }

    /**
     * The audio for [text]: a request already on its way, or one made now.
     * A claimed entry leaves the cache: a sentence is spoken once, and a
     * restart cannot cancel what is being waited for. The caller owns the
     * request and cancels it once it no longer wants it.
     */
    fun claim(text: String): Deferred<SpeechAudio> = claim(SpeechKey(text))

    /** As [claim] for [key]; [previous] is the source text before it, when known, for a request made now. */
    fun claim(key: SpeechKey, previous: String? = null): Deferred<SpeechAudio> = claim(key, previous, null)

    internal fun claim(key: SpeechKey, previous: String?, feed: DeviceFeed?): Deferred<SpeechAudio> {
        selectIdentity(key)
        val cached = entries.remove(configurationIdentity to key)?.audio?.takeUnless { it.isCancelled }
            ?: replay(key)?.let { CompletableDeferred(it) }
        stats?.count(if (cached == null) "Misses" else "Hits")
        val audio = cached ?: request(key, previous, CoroutineStart.UNDISPATCHED, feed) {}
        if (feed != null) audio.invokeOnCompletion { feed.prefixes.close() }
        foreground.removeAll { it.isCompleted }
        if (!audio.isCompleted) foreground.add(audio)
        return audio
    }

    /** Forgets everything speculative: the reading jumped somewhere else. */
    fun restart() {
        generation++
        halted = false
        val stale = entries.values.toList()
        entries.clear()
        stale.forEach { it.audio.cancel() }
    }

    /** Speaks with [synthesize] from now on, forgetting what the old voice fetched. */
    fun swap(synthesize: suspend (String) -> SpeechAudio) = swap(synthesize, null)

    fun swap(synthesize: suspend (String) -> SpeechAudio, configurationIdentity: String?) =
        swap({ text, _ -> synthesize(text) }, configurationIdentity)

    fun swap(synthesize: suspend (String, String?) -> SpeechAudio, configurationIdentity: String? = null) {
        clearHistory()
        deviation = 0L
        averageFrames = 0L
        latencyMillis = 0L
        this.synthesize = synthesize
        this.configurationIdentity = configurationIdentity
        restart()
    }

    private fun request(
        key: SpeechKey,
        previous: String?,
        start: CoroutineStart,
        feed: DeviceFeed? = null,
        onArrived: (SpeechAudio) -> Unit,
    ): Deferred<SpeechAudio> {
        requestsMade++
        val synthesizer = synthesize
        val epoch = voiceEpoch
        val progressive = stream
        val generation = generation
        return scope.async(start = start) {
            try {
                // Translated and placed outside the permits: those bound the speech service alone.
                val began = nowMillis()
                val pieces = prepare?.invoke(key, previous) ?: listOf(key.text)
                if (prepare != null) stats?.record("Translation (ms)", nowMillis() - began)
                val instructions = context?.invoke(key, previous)
                val audio = ArrayList<SpeechAudio>(pieces.size)
                var totalBytes = 0L
                for (piece in pieces) {
                    val next = if (feed != null && progressive != null && pieces.size == 1) {
                        synthesizeWithRetry(piece, instructions, synthesizer) { progressive(piece, feed) }
                    } else {
                        synthesizeWithRetry(piece, instructions, synthesizer)
                    }
                    val bytes = next.pcm.size.toLong()
                    if (bytes > MAX_BYTES - totalBytes) {
                        throw SpeechError.InvalidResponse("utterance audio too long")
                    }
                    totalBytes += bytes
                    audio += next
                }
                val result = audio.singleOrNull() ?: joined(audio, pieces)
                result.voiceEpoch = epoch
                result.spoken = pieces.last()
                val clip = speechClip(result.pcm, 0, result.spoken)
                result.playableFrames = clip.frames + clip.pause
                if (synthesizer === synthesize) {
                    averageFrames = if (averageFrames == 0L) result.frames.toLong() else (3 * averageFrames + result.frames) / 4
                }
                result.also(onArrived)
            } catch (e: SpeechError.RateLimited) {
                if (generation == this@SpeechCache.generation) halted = true
                throw e
            } catch (e: SpeechError.InvalidKey) {
                if (generation == this@SpeechCache.generation) halted = true
                throw e
            } catch (e: SpeechError.InvalidVoice) {
                if (generation == this@SpeechCache.generation) halted = true
                throw e
            } catch (e: SpeechError.TermsRequired) {
                if (generation == this@SpeechCache.generation) halted = true
                throw e
            } catch (e: SpeechError.NoSpeech) {
                if (generation == this@SpeechCache.generation) halted = true
                throw e
            }
        }
    }

    private suspend fun synthesizeWithRetry(
        piece: String,
        instructions: String?,
        synthesizer: suspend (String, String?) -> SpeechAudio,
        generate: suspend () -> SpeechAudio = { synthesizer(piece, instructions) },
    ): SpeechAudio {
        var firstAttempt: Long? = null
        var failure: SpeechError? = null
        for (attempt in 0..2) {
            if (attempt > 0) delay(if (attempt == 1) 1_000L else 3_000L)
            try {
                return requests.withPermit {
                    val request = kotlinx.coroutines.currentCoroutineContext()[Job]
                    if (halted && entries.values.any { it.audio === request }) {
                        throw CancellationException("Read ahead halted")
                    }
                    val now = nowMillis()
                    if (firstAttempt?.let { now - it >= 30_000L } == true) throw failure!!
                    if (firstAttempt == null) firstAttempt = now
                    generate().also {
                        if (synthesizer === synthesize) {
                            val elapsed = (nowMillis() - now).coerceIn(1L, 30_000L)
                            stats?.record("Synthesis (ms)", elapsed)
                            if (latencyMillis > 0) deviation = (3 * deviation + kotlin.math.abs(latencyMillis - elapsed)) / 4
                            latencyMillis = if (latencyMillis == 0L) elapsed else (3 * latencyMillis + elapsed) / 4
                        }
                    }
                }
            } catch (error: SpeechError) {
                val retryable = error is SpeechError.Network ||
                    (error is SpeechError.Service && error.code in setOf(408, 500, 502, 503, 504))
                if (!retryable || attempt == 2 || nowMillis() - firstAttempt!! >= 30_000L) throw error
                failure = error
                if (BuildConfig.DEBUG) Log.d("SpeechCache", "Retrying synthesis, attempt ${attempt + 2}")
            }
        }
        throw checkNotNull(failure)
    }

    /** Pieces of one request played as one: one place in the book, one stretch of audio. */
    private fun joined(pieces: List<SpeechAudio>, words: List<String>): SpeechAudio {
        val clips = pieces.mapIndexed { i, audio -> speechClip(audio.pcm, 0, words[i]) }
        fun pause(i: Int) = if (i == clips.lastIndex) 0 else clips[i].pause
        val size = clips.indices.sumOf { (clips[it].frames + pause(it)) * 2 }
        if (size > MAX_BYTES) throw SpeechError.InvalidResponse("utterance audio too long")
        val pcm = ByteArray(size)
        var at = 0
        clips.forEachIndexed { i, clip ->
            pieces[i].pcm.copyInto(pcm, at, clip.from * 2, clip.end * 2)
            at += (clip.frames + pause(i)) * 2
        }
        return SpeechAudio(pcm)
    }

    companion object {
        const val MAX_CONCURRENT = 2
        const val MAX_BYTES = 16L * 1024 * 1024
    }
}

/**
 * A sentence as Readium will speak it, with the text leading up to it in
 * its element, and the [locator] Readium gave it when the walk knows it.
 */
data class UtteranceText(val text: String, val before: String?, val locator: Locator? = null) {
    /** Whether this is [text] with [before] leading up to it; a missing context matches any. */
    fun isSentence(text: String, before: String?): Boolean =
        this.text == text && (before == null || this.before == null || this.before == before)
}

/** Reads the book's sentences forward from a place, the way Readium's own iterator does. */
fun interface UtteranceCursor {
    /** The next sentence, or null at the end of the book. */
    suspend fun next(): UtteranceText?
}

/**
 * Keeps the next few sentences fetched.
 *
 * Told by the session where the voice is ([onUtterance]): a sentence in the
 * window slides it on, anything else restarts it from the new place and
 * drops the speculative work for the old one.
 */
class UtterancePrefetcher<L>(
    private val scope: CoroutineScope,
    private val cache: SpeechCache,
    private val cursorAt: suspend (L) -> UtteranceCursor,
    private val ahead: Int = AHEAD,
    private val speed: () -> Float = { 1f },
    /** What the cache files a sentence under; its text alone unless read translated. */
    private val keyOf: suspend (UtteranceText) -> SpeechKey = { SpeechKey(it.text) },
) {
    private var cursor: UtteranceCursor? = null

    // The last sentence the walk read, the one before the next it fetches.
    private var lastRead: UtteranceText? = null
    // A pause during key lookup must not consume a sentence from the cursor.
    private var pending: UtteranceText? = null
    private val window = ArrayDeque<UtteranceText>()
    private val keys = ArrayDeque<SpeechKey>()
    internal var timeLeft: () -> Long = { Long.MAX_VALUE }
    internal var allowed: (UtteranceText) -> Boolean = { true }
    private var current: Pair<UtteranceText, L>? = null
    private var suspended = false
    private var job: Job? = null

    /** Times the window was rebuilt from a new place rather than slid on. */
    var restarts = 0
        private set

    /** The voice moved on to [text], found in the element at [locator] with [before] leading up to it. */
    fun onUtterance(text: String, before: String?, locator: L) {
        if (suspended) return
        // Playing on after a pause: the window still runs from here. Its
        // element tells it from the same sentence somewhere else.
        val resuming = current?.let { (sentence, at) -> sentence.isSentence(text, before) && at == locator } == true
        if (resuming && (cursor != null || job?.isActive == true)) {
            refill()
            return
        }
        // The text before a sentence tells a repeated one apart, so a skip
        // back to an earlier occurrence is not taken for reading on.
        val index = window.indexOfFirst { it.isSentence(text, before) }
        if (index >= 0 && cursor != null) {
            val skipped = keys.take(index)
            repeat(index + 1) {
                window.removeFirst()
                keys.removeFirst()
            }
            cache.discard(skipped.filterNot { it in keys })
            refill()
        } else {
            restartFrom(text, before, locator)
        }
        current = UtteranceText(text, before) to locator
    }

    /** Stops reading ahead while the voice is paused, keeping what was fetched for when it plays on. */
    fun pause() {
        suspended = true
    }

    /** Stops reading ahead while the session settles a jump, dropping what was fetched. */
    fun suspend() {
        cache.moved()
        suspended = true
        reset()
    }

    internal fun boundaryMillis(): Int {
        val (here, at) = current ?: return 0
        val next = window.firstOrNull() ?: pending ?: return 0
        val locator = at as? Locator ?: return 0
        val following = next.locator ?: return 0
        if (locator.href != following.href) return 1000
        if (!next.before.isNullOrBlank()) return 0
        val line = here.text.trim()
        if (line.firstOrNull() in listOf('—', '–', '«', '“', '"') &&
            next.text.trimStart().firstOrNull() in listOf('—', '–', '«', '“', '"')
        ) return 350
        val selector = locator.locations.otherLocations["cssSelector"]?.toString()?.substringAfterLast(' ').orEmpty()
        if (Regex("h[1-6]\\b", RegexOption.IGNORE_CASE).containsMatchIn(selector)) return 700
        return 450
    }

    internal fun moved() = cache.moved()

    fun resume() {
        suspended = false
    }

    fun close() {
        suspend()
        cache.clearHistory()
    }

    private fun reset() {
        job?.cancel()
        job = null
        cursor = null
        current = null
        lastRead = null
        pending = null
        window.clear()
        keys.clear()
        cache.restart()
    }

    private fun restartFrom(text: String, before: String?, locator: L) {
        restarts++
        // On first play the foreground request already belongs to this generation.
        if (current != null) reset()
        job = scope.launch {
            val cursor = try {
                cursorAt(locator)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            }
            // The cursor starts at the element; find this sentence in it,
            // using the text before it to tell a repeated sentence apart.
            repeat(MAX_SEEK) {
                val candidate = try {
                    cursor.next()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    return@launch
                } ?: return@launch
                if (candidate.isSentence(text, before)) {
                    this@UtterancePrefetcher.cursor = cursor
                    lastRead = candidate
                    fill(cursor)
                    return@launch
                }
                lastRead = candidate
            }
        }
    }

    internal fun refill() {
        val cursor = cursor ?: return
        if (job?.isActive == true) return
        job = scope.launch { fill(cursor) }
    }

    private suspend fun fill(cursor: UtteranceCursor) {
        fun active() = !suspended && this.cursor === cursor && cache.hasRoom

        while (window.size < ahead && active()) {
            val next = pending ?: try {
                cursor.next()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: return
            if (this.cursor !== cursor) return
            pending = next
            if (!active() || !allowed(next)) return
            if (!cache.waitForSlot(speed, timeLeft) || !active() || !allowed(next)) return
            val key = try {
                keyOf(next)
            } catch (_: TranslationError) {
                return
            }
            if (!active() || !allowed(next)) return
            if (!cache.waitForSlot(speed, timeLeft) || !active() || !allowed(next)) return
            pending = null
            keys.addLast(key)
            window.addLast(next)
            cache.prefetch(key, lastRead?.text)
            lastRead = next
        }
    }

    companion object {
        const val AHEAD = 8
        private const val MAX_SEEK = 200
    }
}
