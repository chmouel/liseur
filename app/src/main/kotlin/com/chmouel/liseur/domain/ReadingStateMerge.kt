package com.chmouel.liseur.domain

enum class ReadingStatus {
    READY_TO_READ,
    READING,
    FINISHED,
    WANT_TO_READ,
    PAUSED,
    DID_NOT_FINISH,
    ;

    /** The spelling the Kobo protocol uses on the wire. */
    val wireName: String
        get() = when (this) {
            READY_TO_READ -> "ReadyToRead"
            READING -> "Reading"
            FINISHED -> "Finished"
            WANT_TO_READ -> "ReadyToRead"
            PAUSED, DID_NOT_FINISH -> "Reading"
        }

    companion object {
        fun fromWire(value: String?): ReadingStatus = when (value) {
            "Finished" -> FINISHED
            "Reading" -> READING
            else -> READY_TO_READ
        }

        /**
         * What a given progression means on its own, before anyone has
         * said otherwise. [FINISHED_PROGRESSION] is the one threshold —
         * the same number decides whether a book is worth resuming, so
         * two answers to "is this finished?" cannot drift apart.
         *
         * A recording that covers part of the narrative never finishes
         * the book, however far into that part it goes.
         */
        fun forProgression(
            progression: Double?,
            partialCoverage: Boolean = false,
        ): ReadingStatus = when {
            progression == null || progression <= 0.0 -> READY_TO_READ
            partialCoverage -> READING
            progression >= FINISHED_PROGRESSION -> FINISHED
            else -> READING
        }
    }
}

/**
 * What someone has said about a book, as opposed to what its position
 * implies.
 *
 * A book marked unread by hand sits at the last page, so anything that
 * derives the status from the position alone re-marks it finished the
 * moment it is looked at. `finishedAt = null` cannot tell that apart from
 * a book nobody has ever finished, so the intent is stored outright.
 */
enum class FinishedOverride {
    /** Nobody has said; the position decides. */
    NONE,

    /** Marked read by hand, wherever the position happens to be. */
    FINISHED,

    /** Put back on the pile by hand, even though the position is at the end. */
    UNREAD,
    WANT_TO_READ,
    READING,
    PAUSED,
    DID_NOT_FINISH,
    ;

    companion object {
        fun fromStored(value: Int?): FinishedOverride =
            entries.getOrNull(value ?: 0) ?: NONE
    }
}

/**
 * The one place a reading status is decided.
 *
 * The reader, the library and sync all ask this, so a book cannot be
 * finished in one part of the app and unfinished in another.
 */
fun readingStatusFor(
    progression: Double?,
    override: FinishedOverride = FinishedOverride.NONE,
    partialCoverage: Boolean = false,
): ReadingStatus = when (override) {
    FinishedOverride.FINISHED -> ReadingStatus.FINISHED
    FinishedOverride.UNREAD -> ReadingStatus.READY_TO_READ
    FinishedOverride.WANT_TO_READ -> ReadingStatus.WANT_TO_READ
    FinishedOverride.READING -> ReadingStatus.READING
    FinishedOverride.PAUSED -> ReadingStatus.PAUSED
    FinishedOverride.DID_NOT_FINISH -> ReadingStatus.DID_NOT_FINISH
    FinishedOverride.NONE -> ReadingStatus.forProgression(progression, partialCoverage)
}

/**
 * What someone said about a book, as a liseur-sync status act says it.
 *
 * [AUTOMATIC] withdraws the explicit choice so the position decides again.
 */
enum class ReadingStatusChoice {
    FINISHED,
    UNREAD,
    AUTOMATIC,
    WANT_TO_READ,
    READING,
    PAUSED,
    DID_NOT_FINISH,
    ;

    val wireName: String
        get() = when (this) {
            FINISHED -> "finished"
            UNREAD -> "unread"
            AUTOMATIC -> "automatic"
            WANT_TO_READ -> "want_to_read"
            READING -> "reading"
            PAUSED -> "paused"
            DID_NOT_FINISH -> "did_not_finish"
        }

    val override: FinishedOverride
        get() = when (this) {
            FINISHED -> FinishedOverride.FINISHED
            UNREAD -> FinishedOverride.UNREAD
            AUTOMATIC -> FinishedOverride.NONE
            WANT_TO_READ -> FinishedOverride.WANT_TO_READ
            READING -> FinishedOverride.READING
            PAUSED -> FinishedOverride.PAUSED
            DID_NOT_FINISH -> FinishedOverride.DID_NOT_FINISH
        }

    companion object {
        fun fromWire(value: String?): ReadingStatusChoice? =
            entries.firstOrNull { it.wireName == value }

        fun forOverride(override: FinishedOverride): ReadingStatusChoice = when (override) {
            FinishedOverride.FINISHED -> FINISHED
            FinishedOverride.UNREAD -> UNREAD
            FinishedOverride.NONE -> AUTOMATIC
            FinishedOverride.WANT_TO_READ -> WANT_TO_READ
            FinishedOverride.READING -> READING
            FinishedOverride.PAUSED -> PAUSED
            FinishedOverride.DID_NOT_FINISH -> DID_NOT_FINISH
        }
    }
}

/**
 * Whether the recording a position came from covers the whole narrative.
 *
 * A missing value is "unknown", which is every position from an ebook
 * and every one recorded before coverage travelled at all.
 */
enum class NarrativeCoverage {
    FULL,
    PARTIAL,
    ;

    val wireName: String get() = name.lowercase()

    companion object {
        fun fromWire(value: String?): NarrativeCoverage? =
            entries.firstOrNull { it.wireName == value }
    }
}

/** Where a book was left, on this device or on the server. */
data class ReadingState(
    val progression: Double?,
    val status: ReadingStatus,
    /** When this position was recorded, in epoch milliseconds. */
    val updatedAt: Long,
)

/**
 * The last state both sides agreed on.
 *
 * The whole reason this is stored. Comparing two positions to each other
 * tells you they differ, not who moved — so going back to reread chapter
 * one looks exactly like the other device being at the end. Comparing
 * each side to what they last agreed on tells you which of them actually
 * moved, which is the only sound question to ask. The two clocks
 * involved are not comparable: calibre-web stamps its own time and
 * ignores ours.
 */
data class ReadingBaseline(
    val progression: Double?,
    val status: ReadingStatus,
)

/** What to do once the two sides have been compared. */
sealed interface SyncDecision {
    /** The two sides agree closely enough to leave alone. */
    data object InSync : SyncDecision

    data class Pull(val state: ReadingState) : SyncDecision

    data class Push(val state: ReadingState) : SyncDecision

    /**
     * The server reported a status without a position — someone marking a
     * book read elsewhere without opening it. Worth keeping, but a missing
     * progression is not a progression of zero, so the local position
     * stands.
     */
    data class AdoptStatus(val status: ReadingStatus) : SyncDecision
}

/**
 * Works out what should happen to one book.
 *
 * [localDirty] comes from the revision counters rather than a timestamp,
 * so it survives a clock that jumps backwards and cannot be confused by
 * the server stamping its own time on what it sends back.
 *
 * [localUnreadOverride] is set when the reader deliberately marked the
 * book unread here. That is an act, not an absence, and it outranks a
 * stale `Finished` still sitting on the server.
 *
 * [unreadResetUndelivered] is set while this device's unread reset has
 * not been acknowledged by the server. It survives reading on, so a place
 * from before the reset cannot come back before the reset is delivered.
 */
fun reconcileReadingState(
    local: ReadingState?,
    remote: ReadingState?,
    baseline: ReadingBaseline?,
    localDirty: Boolean,
    localUnreadOverride: Boolean = false,
    unreadResetUndelivered: Boolean = false,
    exactPositionAgreement: Boolean? = null,
    localAtAgreedAnchor: Boolean? = null,
    remoteAtAgreedAnchor: Boolean? = null,
): SyncDecision {
    if (local == null && remote == null) return SyncDecision.InSync
    if (local == null) return SyncDecision.Pull(checkNotNull(remote))
    if (remote == null) {
        return if (localDirty) SyncDecision.Push(local) else SyncDecision.InSync
    }

    if (sameSpot(local, remote, exactPositionAgreement)) return SyncDecision.InSync

    // A pending unread reset must reach the server before it can restore an old place
    if (unreadResetUndelivered ||
        localUnreadOverride &&
        (remote.status == ReadingStatus.FINISHED ||
            localDirty && local.progression == 0.0 && local.status == ReadingStatus.READY_TO_READ)
    ) {
        return SyncDecision.Push(local)
    }

    // Status alone travelled; the position it came with is simply absent.
    if (remote.progression == null) {
        return when {
            remote.status != local.status -> SyncDecision.AdoptStatus(remote.status)
            // Agreeing about the status is not agreeing about the place.
            // A position this device has not sent is still owed, and
            // calling this settled would drop it for good.
            localDirty && local.progression != null -> SyncDecision.Push(local)
            else -> SyncDecision.InSync
        }
    }

    // Percentage-only partners need a tolerance for rounding and layout.
    // An exact same-edition anchor does not: if it differs, silently calling
    // the two places equal is precisely the position loss exact sync avoids.
    // Competing moves keep the furthest position without comparing clocks
    if (exactPositionAgreement == false) {
        // Older agreements have only a percentage. Use it when exactly one side moved.
        val percentageOnly = baseline?.progression != null && localAtAgreedAnchor == null && remoteAtAgreedAnchor == null
        return when {
            !localDirty || localAtAgreedAnchor == true -> SyncDecision.Pull(remote)
            remoteAtAgreedAnchor == true -> SyncDecision.Push(local)
            percentageOnly && local.progression != remote.progression -> when (baseline?.progression) {
                remote.progression -> SyncDecision.Push(local)
                local.progression -> SyncDecision.Pull(remote)
                else -> furthestPosition(local, remote)
            }
            else -> furthestPosition(local, remote)
        }
    }

    // A revision is durable evidence that the reader moved here, even by
    // less than the cross-device tolerance (one page in a long book can
    // be much smaller than EPSILON). The remote side has no revision we
    // can trust, so it still needs the tolerance to absorb rounding and
    // layout differences.
    val localMoved = localDirty && movedFrom(baseline, local, LOCAL_MOVE_EPSILON)
    val remoteMoved = movedFrom(baseline, remote, EPSILON)

    return when {
        !localMoved && remoteMoved -> SyncDecision.Pull(remote)
        localMoved && !remoteMoved -> SyncDecision.Push(local)
        localMoved && remoteMoved -> furthestPosition(local, remote)
        else -> SyncDecision.InSync
    }
}

private fun furthestPosition(local: ReadingState, remote: ReadingState): SyncDecision =
    if (local.progression == null || checkNotNull(remote.progression) > local.progression) {
        SyncDecision.Pull(remote)
    } else {
        SyncDecision.Push(local)
    }

/** Whether a side has genuinely left the place both sides agreed on. */
private fun movedFrom(
    baseline: ReadingBaseline?,
    state: ReadingState,
    tolerance: Double,
): Boolean {
    if (baseline == null) return true
    if (baseline.status != state.status) return true
    val agreed = baseline.progression ?: return state.progression != null
    val now = state.progression ?: return true
    return kotlin.math.abs(agreed - now) >= tolerance
}

private fun sameSpot(
    local: ReadingState,
    remote: ReadingState,
    exactPositionAgreement: Boolean?,
): Boolean {
    if (local.status != remote.status) return false
    if (exactPositionAgreement != null) return exactPositionAgreement
    val here = local.progression ?: return remote.progression == null
    val there = remote.progression ?: return false
    return kotlin.math.abs(here - there) < EPSILON
}

/**
 * Roughly a page in a novel: small enough that a real move is noticed,
 * wide enough to absorb calibre-web rounding the position to a whole
 * percentage point.
 */
const val EPSILON = 0.005

/** Only floating-point noise is ignored once a local revision proves movement. */
private const val LOCAL_MOVE_EPSILON = 0.000000001

/** BookOrbit's exact position is independent of reading status and percentage rounding. */
enum class ExactPositionDecision { Settled, Push, Pull, Conflict, Unresolved }

/**
 * A percentage-only BookOrbit place (no CFI) is never pulled or overwritten
 * blind. Once this device has opened at it and recorded it as the agreed
 * remote, the unchanged percentage is the remote's identity: reading on
 * from there pushes an exact place, and any other percentage stays
 * unresolved.
 */
fun reconcileExactPosition(
    agreedRevision: Long?,
    agreedLocator: String?,
    agreedRemoteSaved: Boolean?,
    agreedRemoteCfi: String?,
    agreedRemotePercentage: Double?,
    localRevision: Long?,
    localLocator: String?,
    localCfi: String?,
    remoteSaved: Boolean,
    remoteCfi: String?,
    remotePercentage: Double?,
    remoteVerified: Boolean,
): ExactPositionDecision {
    val localMoved = localRevision != agreedRevision || localLocator != agreedLocator
    val remoteMoved = agreedRemoteSaved != null && (
        remoteSaved != agreedRemoteSaved || remoteSaved && (
            remoteCfi != agreedRemoteCfi ||
                remoteCfi == null && remotePercentage != agreedRemotePercentage
            )
        )
    val percentageOnly = remoteSaved && remoteCfi == null
    if (localMoved && localCfi == null) return ExactPositionDecision.Unresolved
    if (percentageOnly && (agreedRemoteSaved == null || remoteMoved)) return ExactPositionDecision.Unresolved
    if (localCfi != null && remoteSaved && localCfi == remoteCfi) return ExactPositionDecision.Settled
    if (agreedRemoteSaved == null && remoteSaved) return ExactPositionDecision.Unresolved
    if (localMoved && !remoteMoved) return ExactPositionDecision.Push
    if (!localMoved && remoteMoved) {
        return if (remoteVerified) ExactPositionDecision.Pull else ExactPositionDecision.Unresolved
    }
    if (localMoved && remoteMoved) return ExactPositionDecision.Conflict
    if (percentageOnly) return ExactPositionDecision.Settled
    return if (agreedRemoteSaved == null && !remoteSaved && localCfi == null)
        ExactPositionDecision.Settled else ExactPositionDecision.Unresolved
}

/**
 * Whether a sync has any reason to touch this book at all.
 *
 * The Kobo sync feed is incremental: with a token in hand, the server
 * sends only what changed since last time. Silence about a book therefore
 * means "nothing new here", not "no position on the server" — so the only
 * reasons to speak up are that the server just said something, that it
 * said something earlier which was never settled, or that this device has
 * read on since the two last agreed.
 */
fun needsReconciling(
    reported: Boolean,
    hasPending: Boolean,
    localDirty: Boolean,
): Boolean = reported || hasPending || localDirty
