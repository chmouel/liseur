package com.chmouel.liseur.reader

import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url

/**
 * A temporary visit to a character source or a pinned bookmark.
 *
 * Looking at a source is not reading there. While a peek lasts, the page
 * shown is not saved, synced, timed or taken as the furthest place: the
 * saved place stays [origin], where the reader asked. A peek ends when
 * the reader genuinely reads on from the source (a page turn or scroll of
 * their own, followed by a move, or a deliberate jump), or when a Return
 * is seen to arrive back at [origin].
 *
 * @param returning the navigation a Return is waiting on, so an answer
 *   for an older one is not taken for this one's.
 * @param userTurned whether the reader has turned a page or scrolled
 *   since the source was shown: the next move after that is reading.
 */
data class SourcePeek(
    val origin: Locator,
    val phase: Phase = Phase.PEEKING,
    val returning: Int = 0,
    val returnOutstanding: Boolean = false,
    val userTurned: Boolean = false,
    val bookmark: BookmarkVisit? = null,
) {
    data class BookmarkVisit(val page: Int?, val target: Locator? = null) {
        private var targetPending = false

        fun navigationAccepted() {
            targetPending = target != null
        }

        fun navigationArrived() {
            targetPending = false
        }

        fun pendingTarget(): Locator? = target.takeIf { targetPending }
    }

    fun followingSource(): SourcePeek = copy(phase = Phase.PEEKING, userTurned = false, bookmark = null)

    enum class Phase { PEEKING, RETURNING }

    /**
     * Whether a position emission of [event] ends the peek. Only one the
     * reader caused by reading does: arrivals, reflows, the chrome
     * coming up and anything during a Return only show the page.
     * [moved] is whether the place differs from the one last shown.
     */
    fun endedBy(event: NavigatorPositionEvent, moved: Boolean): Boolean =
        phase == Phase.PEEKING && userTurned && moved && event == NavigatorPositionEvent.READER_MOVEMENT

    /** The reader turned a page or scrolled; a pending Return owns the page meanwhile. */
    fun turned(): SourcePeek =
        if (phase == Phase.PEEKING && !returnOutstanding) copy(userTurned = true) else this

    /** A reader move confirmed after a stalled Return takes over the page. */
    fun movementConfirmed(): SourcePeek =
        if (phase == Phase.PEEKING) copy(returnOutstanding = false, userTurned = true) else this

    /** A Return set off; the answer must name the same [returning]. */
    fun returningNow(generation: Int = returning + 1): SourcePeek =
        copy(phase = Phase.RETURNING, returning = generation, userTurned = false)

    /** A Return accepted by Readium can still arrive after verification times out. */
    fun returnAccepted(generation: Int): SourcePeek =
        if (phase == Phase.RETURNING && returning == generation) copy(returnOutstanding = true) else this

    /** A Return that did not arrive: still a peek, and still recoverable. */
    fun returnFailed(generation: Int): SourcePeek =
        if (phase == Phase.RETURNING && returning == generation) copy(phase = Phase.PEEKING) else this

    /** Whether a Return answered as arrived ends this peek. */
    fun returnedBy(generation: Int): Boolean =
        returning == generation && (phase == Phase.RETURNING || returnOutstanding)
}

internal fun sourceReturnBlocksReaderInput(peek: SourcePeek?): Boolean =
    peek?.phase == SourcePeek.Phase.RETURNING

/** A chapter can report its page start after the returned word is already visible. */
internal class PeekReturnWindow {
    var origin: Locator? = null
        private set
    var supersededOrigin: Locator? = null
        private set
    private var pendingOutboundTarget: Locator? = null
    private var settlingGeneration: Int? = null
    private var until = 0L

    fun arrived(origin: Locator, now: Long, navigationGeneration: Int? = null) {
        this.origin = origin
        settlingGeneration = navigationGeneration
        until = now + 1_500L
    }

    fun clear() {
        origin = null
        settlingGeneration = null
    }

    fun clearAll() {
        clear()
        clearSuperseded()
        clearOutbound()
    }

    fun navigationStarted(event: NavigatorPositionEvent) {
        if (event.localJump || event.remoteMove) {
            clearSuperseded()
            clearOutbound()
        }
    }

    /** Keep a timed-out Return non-persisting after the reader moves on. */
    fun supersede(origin: Locator) {
        supersededOrigin = origin
    }

    fun clearSuperseded() {
        supersededOrigin = null
    }

    fun currentSupersededOrigin(): Locator? = supersededOrigin

    fun suppressesSuperseded(here: Locator): Boolean {
        val superseded = supersededOrigin ?: return false
        return ResourceAddress.canonicalPath(superseded.href.toString()) ==
            ResourceAddress.canonicalPath(here.href.toString())
    }

    fun outboundAccepted(target: Locator) {
        pendingOutboundTarget = target
    }

    fun currentOutboundTarget(): Locator? = pendingOutboundTarget

    fun suppressesOutbound(here: Locator): Boolean {
        val target = pendingOutboundTarget ?: return false
        return ResourceAddress.canonicalPath(target.href.toString()) ==
            ResourceAddress.canonicalPath(here.href.toString())
    }

    fun clearOutbound() {
        pendingOutboundTarget = null
    }

    fun settling(
        now: Long,
        here: Locator? = null,
        navigationGeneration: Int? = null,
    ): Boolean {
        if (now >= until || (
                here != null &&
                    ResourceAddress.canonicalPath(here.href.toString()) !=
                    ResourceAddress.canonicalPath(origin?.href?.toString())
                ) || (settlingGeneration != null && navigationGeneration != null &&
                settlingGeneration != navigationGeneration)
        ) clear()
        return origin != null
    }
}
