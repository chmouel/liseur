package com.chmouel.liseur.data.remote

import com.chmouel.liseur.domain.EPSILON
import com.chmouel.liseur.domain.NarrativeCoverage

/** How the last attempt to sync reading positions went. */
sealed interface PositionSyncStatus {
    data object Idle : PositionSyncStatus
    data object Syncing : PositionSyncStatus
    data class Synced(val at: Long) : PositionSyncStatus

    /** It did not work, and this is why. */
    data class Failed(val reason: SyncFailure) : PositionSyncStatus

    /** The server cannot sync positions, so they stay on this device. */
    data object Unavailable : PositionSyncStatus
}

/**
 * What came of asking to sync.
 *
 * Worth keeping apart, because only some of these are worth trying
 * again: a phone with no account will still have none in ten minutes,
 * and scheduling a backed-off retry for it just burns battery.
 */
sealed interface SyncOutcome {
    /** More bounded work is ready, independently of the accumulated failure report. */
    val continuation: Boolean get() = false

    /** Positions were exchanged, or both sides already agreed. */
    data object Success : SyncOutcome

    /**
     * Everything the run asked for worked, and there is more to fetch.
     *
     * A device connecting to an account for the first time has to give
     * every book in the library a name on the server before it can be
     * synced, and a run will only do so many at a time. Saying so is
     * what lets another run be scheduled straight away, so the shelf
     * settles by itself instead of arriving in batches for as long as
     * the reader keeps pulling to refresh.
     *
     * Nothing went wrong, so this is not a failure and must not be
     * reported as one.
     */
    data object Incomplete : SyncOutcome {
        override val continuation: Boolean get() = true
    }

    /**
     * Some books settled and some did not. The ones that did not are
     * still marked as having reading the server has not seen, so the next
     * run picks them up. Reported apart from success so a retry is
     * scheduled and the settings screen does not claim all is well. The
     * reason is the first thing that went wrong.
     */
    data class Partial(val reason: SyncFailure, override val continuation: Boolean = false) : SyncOutcome

    /** Nothing to do and nothing wrong: no account, no sync, nothing to send. */
    data object NotApplicable : SyncOutcome

    /**
     * It did not work. The reason is kept because it decides what happens
     * next: being offline is worth trying again, an account that is not
     * allowed to sync is not.
     */
    data class Failure(val reason: SyncFailure, override val continuation: Boolean = false) : SyncOutcome
}

/** Which way a single book's position went during a run. */
enum class SyncMove { PULLED, PUSHED, UNRESOLVED }

/**
 * What the last exchange actually did, so "synced" can be more than a
 * timestamp. Counts are of books, and [unresolved] is read from disk
 * rather than remembered, so it stays true after a restart.
 */
data class SyncReport(
    val at: Long? = null,
    val pulled: Int = 0,
    val pushed: Int = 0,
    val unresolved: Int = 0,
)

/** Who the reading positions on this device belong to. */
data class SyncIdentity(
    /** The login positions are exchanged as. */
    val login: String,
    /**
     * Books holding reading done while signed in as somebody else. Those
     * positions stay on this device and are never sent anywhere, so
     * saying how many there are is the only way to explain the silence.
     */
    val strandedBooks: Int,
)

/** Where each side thinks the reader is, fetched but not yet acted on. */
data class SyncPreview(
    val local: Double?,
    val remote: Double?,
    /** The server's own timestamp for its position, for display only. */
    val remoteAt: Long?,
    /** A short quote around the remote anchor, when one travelled with it. */
    val excerpt: String? = null,
    val confidence: ResumeConfidence = ResumeConfidence.APPROXIMATE,
    /** Exact anchor equality, or null when this partner only supplied a percentage. */
    val exactPositionAgreement: Boolean? = null,
    /**
     * Which partner answered. Filled by [CompositePositionSync] alone: a
     * peer has no reason to name itself, and the reason to know is that a
     * choice made about one partner's position must not be applied to
     * another's.
     */
    val peerId: String? = null,
    /**
     * The key this partner files its agreements under — not a login, since
     * the same username on two servers is two different people's reading.
     * What makes an account switch visible to anything holding this
     * preview.
     */
    val accountKey: String? = null,
    /** The status that would be applied along with the position, on the wire. */
    val remoteStatus: String? = null,
    /**
     * The anchor the server sent, where it sent one. Percentage-only
     * partners leave it null, as does a locator that is not eligible —
     * one recorded against a different edition, say.
     */
    val remoteLocatorJson: String? = null,
    /**
     * The revision of the very row [local] was read from.
     *
     * Reading the position here and the revision from a second query
     * leaves room for a queued page turn to commit in between, which
     * would guard a decision about revision N with revision N+1 and quietly
     * overwrite the newer page. Adopting the remote position uses this.
     */
    val localRevision: Long? = null,
    /**
     * Whether the server's answer was written down, so that choosing it
     * later actually does something.
     *
     * False where the newest thing the server knows is this device's own
     * push. That is not another device's reading and is deliberately not
     * preserved as one, so there is nothing to adopt: the server is
     * simply behind on what this device already owes it, and the only
     * true answer is to send it.
     */
    val resolvable: Boolean = true,
    val furthest: FurthestDestination? = null,
    val localLocatorJson: String? = null,
    /**
     * The newest server record this preview saw, so forgetting the
     * furthest never swallows a page another device sent after it.
     */
    val furthestUptoSeq: Long = 0,
    val localUnreadResetPending: Boolean = false,
) {
    /** True when there is nothing to choose between. */
    val agrees: Boolean
        get() {
            exactPositionAgreement?.let { return it }
            val here = local ?: return remote == null
            val there = remote ?: return false
            return kotlin.math.abs(here - there) < EPSILON
        }

    /**
     * What the server's side *is*, as far as anything can tell it apart
     * from another answer.
     *
     * A progression alone will not do. Two anchors can share a percentage
     * — that is an ordinary reread of the same page from another device —
     * a status can move without the position moving, and an account can be
     * switched while a question sits on screen. Anything that acts on a
     * preview after letting go of the sync turn compares this against what
     * it finds when it takes the turn back, and refuses if they differ.
     *
     * A percentage-only partner is left with peer, account, progression,
     * status and timestamp, which is everything it knows about its own
     * answer.
     */
    fun fingerprint(): SyncFingerprint = SyncFingerprint(
        peerId = peerId,
        accountKey = accountKey,
        progression = remote,
        status = remoteStatus,
        remoteAt = remoteAt,
        locatorJson = remoteLocatorJson,
    )
}

/** An explicit historical destination, bound to the account and file previewed. */
data class FurthestDestination(
    val accountKey: String,
    val workId: String,
    val localEdition: String?,
    val candidateId: String,
    val progression: Double,
    val locatorJson: String?,
    val at: Long,
    val confidence: ResumeConfidence,
    /** Null for pre-upgrade observations whose author is unknown. */
    val locallyAuthored: Boolean? = false,
    /** Whether the recording the candidate came from covers the narrative. */
    val coverage: NarrativeCoverage? = null,
)

/** The identity of one server-side answer; see [SyncPreview.fingerprint]. */
data class SyncFingerprint(
    val peerId: String?,
    val accountKey: String?,
    val progression: Double?,
    val status: String?,
    val remoteAt: Long?,
    val locatorJson: String?,
) {
    /**
     * Whether [other] is the same answer.
     *
     * Progressions are compared with the same tolerance the rest of sync
     * uses, since a percentage that survived a round trip through a server
     * may come back a hair different without anybody having read anything.
     * Everything else must match outright.
     */
    fun matches(other: SyncFingerprint): Boolean {
        if (peerId != other.peerId) return false
        if (accountKey != other.accountKey) return false
        if (status != other.status) return false
        if (remoteAt != other.remoteAt) return false
        if (locatorJson != other.locatorJson) return false
        val here = progression ?: return other.progression == null
        val there = other.progression ?: return false
        return kotlin.math.abs(here - there) < EPSILON
    }
}

enum class ResumeConfidence { EXACT, APPROXIMATE }

/** What came of acting on a choice between two positions. */
sealed interface ResolveOutcome {
    data object Done : ResolveOutcome

    /**
     * Something moved while the question was sitting on screen — a page
     * turned here, or a background run landing a different answer from
     * the server — so the choice is about a position that is no longer
     * the one it was made about. Nothing was applied; the question is
     * worth asking again.
     */
    data object Superseded : ResolveOutcome
    data class Failed(val reason: SyncFailure) : ResolveOutcome
}

/** What came of asking about one book on purpose. */
sealed interface PreviewOutcome {
    data class Ready(val preview: SyncPreview) : PreviewOutcome

    /** This book does not sync: no account, no position sync, or not a server book. */
    data object NotSynced : PreviewOutcome
    data class Failed(val reason: SyncFailure) : PreviewOutcome
}

/** Ordered by how much work a queued request must cover. */
enum class BookSyncMode {
    /** Saved reading position, without polling unrelated book data. */
    PROGRESS,
    /** Edits, downloads and background retries may reuse cached lookups. */
    AUTOMATIC,
    /** Opening a book requires a fresh lookup. */
    LOOKUP,
}

/**
 * Keeping reading positions in step with a server.
 *
 * Named separately from any one implementation so that
 * `PositionSyncCoordinator`'s ordering rules — the trickiest concurrency
 * in the app — can be tested without a database, a server, or a device,
 * and so a second kind of server is a second implementation rather than
 * a second set of rules.
 */
interface PositionSync {
    /** Group rapid page turns within this interval. Zero sends every turn. */
    val pageTurnWindowMs: Long get() = 0L

    /** Whether this provider also synchronizes Vocabulary Builder data. */
    val supportsVocabularySync: Boolean get() = false

    suspend fun takeFurthestPosition(
        bookUrl: String, atRevision: Long, destination: FurthestDestination, peerId: String? = null,
    ): ResolveOutcome = ResolveOutcome.Superseded

    /**
     * Forgets the furthest position, on the server and here, so no device
     * offers it again. Every peak up to [uptoSeq] goes; reading recorded
     * after it counts again. Refused as [ResolveOutcome.Superseded] when
     * [destination] is no longer what this book would offer.
     */
    suspend fun forgetFurthestPosition(
        bookUrl: String, destination: FurthestDestination, uptoSeq: Long, peerId: String? = null,
    ): ResolveOutcome = ResolveOutcome.Superseded

    /**
     * The address a run started now would dial, or null when it would
     * not dial at all.
     *
     * Null is the whole of "this partner has nothing to do": no server
     * connected, a kind that does not sync positions, a pairing
     * stranded on an account that no longer uses it, a token or a
     * credential that cannot be read back. Every implementation answers
     * from the state its own run opens with, because the two
     * disagreeing is how a partner that was going to answer "not
     * applicable" is made to fail instead.
     *
     * It exists for [LocalNetworkGuardedSync], which has to know
     * whether a run was going to touch the network *before* it decides
     * that the network is out of reach.
     */
    suspend fun dialledAddress(): String?

    /**
     * Reconciles every book that has a position on either side.
     *
     * [snapshot] is a catalog walk that has just been done, offered so a
     * provider whose catalog already carries reading progress need not
     * fetch the same listing twice for one gesture. It is a shortcut and
     * never a requirement: without one, or with one from another
     * account, the run asks the server itself.
     */
    suspend fun syncAll(snapshot: SyncSnapshot? = null): SyncOutcome

    /** A follow-up may resume a traversal, but must not restart a completed one. */
    suspend fun syncAll(snapshot: SyncSnapshot?, carryingOn: Boolean): SyncOutcome = syncAll(snapshot)

    suspend fun syncManually(snapshot: SyncSnapshot?): SyncOutcome = syncAll(snapshot, carryingOn = false)

    suspend fun automaticSyncMaySkipBooks(): Boolean = false

    /** Reconciles one book, for the moments someone is waiting on it. */
    suspend fun syncBook(bookUrl: String): SyncOutcome

    suspend fun syncBook(bookUrl: String, mode: BookSyncMode): SyncOutcome = syncBook(bookUrl)

    /** Whether this book has anywhere to sync to, so the action can stay hidden. */
    suspend fun canSync(bookUrl: String): Boolean

    /** Asks the server where it thinks the reader is, without acting on it. */
    suspend fun previewBook(bookUrl: String): PreviewOutcome

    suspend fun previewBook(bookUrl: String, forceLookup: Boolean): PreviewOutcome = previewBook(bookUrl)

    /** Historical destinations already on disk; never opens a connection. */
    suspend fun previewKnownBook(bookUrl: String): PreviewOutcome = PreviewOutcome.NotSynced

    /**
     * A disagreement an earlier run preserved rather than resolved.
     *
     * [peerId] narrows it to one partner. Without it the answer is
     * whichever partner has something preserved, which is right for the
     * automatic paths and wrong for anything acting on a particular
     * answer it was given earlier.
     */
    suspend fun preservedConflict(bookUrl: String, peerId: String? = null): SyncPreview?

    /**
     * Takes the server's position, because somebody said to.
     *
     * [peerId], where given, is the partner the decision was made about;
     * every other partner is left alone. A single-partner implementation
     * has nothing to narrow and ignores it.
     */
    suspend fun takeRemotePosition(
        bookUrl: String,
        atRevision: Long,
        peerId: String? = null,
        expectedAccountKey: String? = null,
    ): ResolveOutcome

    /** Keeps what is on this device, for the partner named by [peerId]. */
    suspend fun keepLocalPosition(bookUrl: String, peerId: String? = null): ResolveOutcome

    /**
     * Re-counts unsettled disagreements from disk, for when the report is
     * shown by a process that has not run a sync itself.
     */
    suspend fun refreshUnresolved()

    /**
     * Who positions on this device belong to, so a book that will not
     * sync can say why rather than simply doing nothing.
     *
     * Positions are bound to the login that produced them. Signing in as
     * somebody else therefore strands the reading done as the old
     * account — deliberately, since uploading it would put one person's
     * reading in another's — but nothing else says so out loud.
     */
    suspend fun identity(): SyncIdentity?
}
