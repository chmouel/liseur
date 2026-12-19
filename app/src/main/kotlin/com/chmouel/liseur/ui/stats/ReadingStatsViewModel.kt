package com.chmouel.liseur.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.chmouel.liseur.container
import com.chmouel.liseur.data.db.Book
import com.chmouel.liseur.data.db.BookDao
import com.chmouel.liseur.data.db.ReadingProgressDao
import com.chmouel.liseur.data.db.ReadingSessionDao
import com.chmouel.liseur.data.db.ReadingSession
import com.chmouel.liseur.data.remote.LiveIdentity
import com.chmouel.liseur.data.remote.ServerKind
import com.chmouel.liseur.data.liseursync.InsightDay
import com.chmouel.liseur.data.db.RemoteServer
import com.chmouel.liseur.data.liseursync.LiseurSyncSnapshots
import com.chmouel.liseur.data.liseursync.CompleteStatsSnapshot
import com.chmouel.liseur.data.liseursync.RemoteStatsRefresh
import com.chmouel.liseur.data.liseursync.WorkInsights
import com.chmouel.liseur.data.liseursync.WorkTotals
import com.chmouel.liseur.data.settings.AppSettings
import com.chmouel.liseur.data.settings.AppSettingsRepository
import com.chmouel.liseur.domain.BookReadingStats
import com.chmouel.liseur.domain.ComparisonSpans
import com.chmouel.liseur.domain.ComparisonScope
import com.chmouel.liseur.domain.DateSpan
import com.chmouel.liseur.domain.ReadingComparison
import com.chmouel.liseur.domain.ReadingDay
import com.chmouel.liseur.domain.ReadingStats
import com.chmouel.liseur.domain.ReadingStatus
import com.chmouel.liseur.domain.SessionSpan
import com.chmouel.liseur.domain.StatsBook
import com.chmouel.liseur.domain.StatsRange
import com.chmouel.liseur.domain.compareReading
import com.chmouel.liseur.domain.dailySeries
import com.chmouel.liseur.domain.dailyWindowSeries
import com.chmouel.liseur.domain.day
import com.chmouel.liseur.domain.displayAuthor
import com.chmouel.liseur.domain.displayTitle
import com.chmouel.liseur.domain.localeWeekStart
import com.chmouel.liseur.domain.progressionPerHour
import com.chmouel.liseur.domain.readingStats
import com.chmouel.liseur.domain.readingStatusFor
import com.chmouel.liseur.domain.readingTotals
import com.chmouel.liseur.domain.unionMinutes
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.roundToLong
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ReadingStatsUiState {
    data object Loading : ReadingStatsUiState

    /**
     * liseur-sync is set up and did not answer, so there is nothing to show (ADR-0060).
     *
     * Carries the span asked about so the reader can still pick another:
     * one the server cannot answer, such as all time, would otherwise
     * leave Retry asking the same question forever.
     */
    data class Unavailable(val range: StatsRange) : ReadingStatsUiState
    data class Ready(
        val stats: ReadingStats,
        val headline: StatsHeadline,
        val range: StatsRange,
        val provenance: StatsProvenance = StatsProvenance.THIS_DEVICE,
        val today: LocalDate = stats.recent.lastOrNull()?.date ?: LocalDate.now(),
        val snapshotId: String? = null,
        val weeklyGoalMinutes: Int = 180,
        /**
         * This calendar week's reading time, whichever span is shown, or
         * null when every device was asked about the span but the week's
         * own answer, needed for days before the span began, is missing.
         */
        val weekReadingMs: Long? = 0L,
        /**
         * Up to 4 weeks (28 days) of daily reading ending on [today], used
         * for the compact consistency heatmap when the selected span is
         * narrower or wider.
         */
        val consistencyDays: List<ReadingDay> = stats.recent,
    ) : ReadingStatsUiState
}

/**
 * Which devices the figures on screen counted (ADR-0021).
 *
 * A statement, never a warning. The screen has always been one or the
 * other and never said which, so the same blank meant "you are offline",
 * "your token cannot ask" and "the server agreed with this device" — and
 * a reader had no way to tell them apart. It must not become an error or
 * anything to dismiss: reading on one phone is not a fault.
 */
enum class StatsProvenance {
    /** No server answered for this window, so these are local sums. */
    THIS_DEVICE,

    /** liseur-sync answered for the span on screen. */
    ALL_DEVICES,
}

/**
 * The one set of figures the screen leads with, merged across devices.
 *
 * A complete snapshot contributes server + captured local - actual
 * server overlap. Without that proof, these figures count this device.
 *
 * [comparison] is null for a span with no previous period to measure
 * against, which is only "all time".
 */
data class StatsHeadline(
    val totalMs: Long,
    val sessions: Int,
    val streakDays: Int,
    /** Fraction of a book per hour, or null with nothing to divide by. */
    val progressionPerHour: Double?,
    /** True when [progressionPerHour] comes from the server snapshot only. */
    val serverOnlyPace: Boolean = false,
    val comparison: ReadingComparison? = null,
)

sealed interface BookReadingStatsUiState {
    data object Loading : BookReadingStatsUiState
    data object Empty : BookReadingStatsUiState
    data object Unavailable : BookReadingStatsUiState
    data class Ready(
        val stats: BookReadingStats,
        val recent: List<ReadingDay> = emptyList(),
        val progressionPerHour: Double? = null,
    ) : BookReadingStatsUiState
}

/**
 * What the reading dashboard shows.
 *
 * Local sums are recomputed from the sessions each time rather than kept
 * as a running total anywhere. A supported liseur-sync snapshot supplies
 * one coherent set of aggregates and actual overlap with captured local
 * sessions. All dashboard figures use that generation or fall back
 * together. A supported snapshot also supplies the comparison in the
 * account timezone; without one, the server's figures carry no
 * comparison rather than one this device made alone.
 *
 * Snapshots are only shown with [StatsAccount.serverOnly]
 * set — a liseur-sync account whose token can read statistics — and then
 * the local figures are never shown on their own: the screen waits for
 * the server, and says so when it cannot get an answer (ADR-0060).
 *
 * Both sources are asked about the same [StatsRange], which is the whole
 * point of the range living in one place: while the server was pinned to
 * thirty days and the book list to a lifetime, the headline and the rows
 * under it could not be added up, and connecting a server made a
 * reader's total shrink.
 */
class ReadingStatsViewModel(
    private val sessionDao: ReadingSessionDao,
    bookDao: BookDao,
    progressDao: ReadingProgressDao,
    private val settings: AppSettingsRepository? = null,
    initialRange: StatsRange = StatsRange.Default,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val now: (ZoneId) -> ZonedDateTime = ZonedDateTime::now,
    initialWeekStart: DayOfWeek = localeWeekStart(Locale.getDefault()),
    private val liveInvalidations: Flow<Long> = flowOf(0L),
    accounts: Flow<StatsAccount> = flowOf(StatsAccount.NONE),
    private val snapshotSource: LiseurSyncSnapshots? = null,
    private val remoteStats: RemoteStatsRefresh? = null,
    books: Flow<List<Book>> = bookDao.observeAll(),
) : ViewModel() {

    private val accounts = accounts.distinctUntilChanged()
    private val liveAccounts = this.accounts.map { it.identity }.distinctUntilChanged()


    /** Collected only by the visible route, and refreshed again on entry. */
    suspend fun observeLiveInsights() {
        try {
            coroutineScope {
                launch {
                    var elapsed = 0L
                    while (isActive) {
                        delay(CLOCK_SAMPLE_MS)
                        if (resampleClock()) refreshServerInsights()
                        elapsed += CLOCK_SAMPLE_MS
                        if (elapsed >= COMPARISON_REFRESH_MS) {
                            elapsed = 0L
                            refreshServerInsights()
                        }
                    }
                }
                combine(liveInvalidations, liveAccounts) { tick, account ->
                    tick to account
                }.collect { (_, account) ->
                    if (account != shownAccount) {
                        shownAccount = account
                        forgetServerAnswers()
                    }
                    refreshServerInsights()
                }
            }
        } finally {
            generation++
            refresh?.cancel()
        }
    }

    private var shownAccount: LiveIdentity? = null

    /**
     * Everything that decides which question the screen is asking.
     *
     * One value rather than five, because all of them have to move
     * together. The span, the day it ends on, the time of day it has
     * reached, the day the reader's week begins and the zone the sums
     * are done in are a single question, and the answers to it — this
     * device's and the server's — are only comparable if they were asked
     * the same one. While the day and the zone were sampled from the
     * clock wherever they happened to be needed, "this week" could be
     * resolved twice in one emission and come out differently either
     * side of midnight.
     *
     * It also makes an answer refusable. A `combine` does not
     * synchronise its inputs, so a server reply can arrive between a
     * range change and the local recomputation it triggers; tagging each
     * reply with the window it was asked about is what stops a month's
     * total being merged into a week's.
     */
    private data class StatsWindow(
        val range: StatsRange,
        val weekStart: DayOfWeek,
        val zone: ZoneId,
        val today: LocalDate,
        /**
         * How far into [today] the clock had got when this was sampled.
         *
         * Taken from the same reading as [today], never from a second
         * one: a date read at a minute to midnight and a time read a
         * moment later would put the cutoff at the top of a day the date
         * says is already over, and empty the baseline's last day.
         */
        val timeOfDay: LocalTime,
    ) {
        /**
         * The part of this that a server answer is an answer to.
         *
         * [timeOfDay] is left out on purpose. It decides where *this
         * device* stops counting the baseline's last day, and the server
         * is not asked about that day at all — so a reply fetched at
         * four o'clock is still a reply to the question asked at five.
         * Were it in, every visit to the screen would sample a new time,
         * refuse the answers already on hand, and drop the headline back
         * to local figures until the network answered again.
         */
        fun asked(): StatsWindow = copy(timeOfDay = LocalTime.MIDNIGHT)
    }

    /** A server answer, and the question it was the answer to. */
    /**
     * [week] is this calendar week across every device, asked for
     * separately when the span on screen began after the week did: the
     * span's own answer cannot carry those earlier days, since its
     * calendar must add up to its total. [consistency] is the 28-day
     * window used by the consistency heatmap when the span on screen is
     * narrower than four weeks. Both travel with [value] so they are
     * never shown from different refreshes.
     */
    private data class Answered<T>(
        val window: StatsWindow,
        val value: T,
        val week: T? = null,
        val consistency: T? = null,
    )

    private fun <T> Answered<T>?.forWindow(window: StatsWindow): T? =
        this?.takeIf { it.window.asked() == window.asked() }?.value

    private val _window = MutableStateFlow(
        zone().let { zone ->
            val at = now(zone)
            StatsWindow(initialRange, initialWeekStart, zone, at.toLocalDate(), at.toLocalTime())
        },
    )

    val range: StateFlow<StatsRange> =
        _window.map { it.range }.stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            _window.value.range,
        )

    /** Set once the reader has picked a span for themselves. */
    private var rangeChosen = false
    private val _weeklyGoalMinutes = MutableStateFlow(180)

    /** Which refresh the answers now arriving are allowed to be from. */
    private var generation = 0L

    private var refresh: Job? = null

    private val _snapshot = MutableStateFlow<Answered<CompleteStatsSnapshot>?>(null)

    /** The question the latest refresh gave up on, as [StatsWindow.asked]. */
    private val _failed = MutableStateFlow<StatsWindow?>(null)

    init {
        settings?.let { store ->
            viewModelScope.launch {
                val current = store.current()
                val saved = current.statsRange
                _weeklyGoalMinutes.value = current.weeklyGoalMinutes
                // A reader who reached the menu before the store answered
                // has already said what they want; the stored value is
                // then a stale answer to a question they have re-asked.
                if (!rangeChosen) _window.update { it.copy(range = saved) }
                refreshServerInsights()
            }
            viewModelScope.launch {
                store.settings.map { it.weeklyGoalMinutes }.distinctUntilChanged().collect {
                    _weeklyGoalMinutes.value = it
                }
            }
        }
    }

    fun setWeeklyGoalMinutes(minutes: Int) {
        val clamped = AppSettings.weeklyGoalMinutes(minutes)
        _weeklyGoalMinutes.value = clamped
        viewModelScope.launch { settings?.setWeeklyGoalMinutes(clamped) }
    }

    /**
     * Looks at a different span.
     *
     * The server answers are dropped rather than kept while the new ones
     * are in flight: a thirty-day total sitting under a caption that now
     * says seven is a wrong number. Without a liseur-sync account able to
     * answer, the local figures for the new span show meanwhile; with
     * one, the screen waits.
     */
    fun selectRange(range: StatsRange) {
        rangeChosen = true
        // Persisted even when nothing changed. The menu can be opened
        // before the store has answered, in which case tapping what is
        // already shown is still the reader saying they want it — and
        // `rangeChosen` is about to stop the stored value from being
        // applied over the top of it.
        viewModelScope.launch { settings?.setStatsRange(range) }
        if (_window.value.range == range) return
        _window.update { it.copy(range = range) }
        forgetServerAnswers()
        refreshServerInsights()
    }

    /**
     * Follows the reader's language to a different first day of week.
     *
     * Called from the screen, which reads the locale as Compose state,
     * because a view model outlives the configuration change that moved
     * it: `Locale.getDefault()` is right when this is constructed and
     * stale from then on.
     */
    fun setWeekStart(day: DayOfWeek) {
        if (_window.value.weekStart == day) return
        _window.update { it.copy(weekStart = day) }
        // The server was asked for a span that began on the old week's
        // first day. Its answer is about days this screen no longer
        // claims to be showing.
        forgetServerAnswers()
        refreshServerInsights()
    }

    private fun forgetServerAnswers() {
        _snapshot.value = null
    }

    /**
     * Refreshes the server decoration whenever a statistics screen opens.
     *
     * The window moves to the present first, and before the check for a
     * server. Nothing here observes the clock, so this visit is the
     * moment the screen learns what day it is and how far into it the
     * reader has got; doing it after the early return would leave the one
     * reader with no server — for whom the local figures are the entire
     * screen — looking at yesterday's week for as long as the app stayed
     * open.
     *
     * Each refresh then replaces the last outright: the previous one is
     * cancelled and its answers are refused by generation, not by which
     * span they were for. Comparing spans is not enough — a reader who
     * looks at a week, then a month, then the week again would otherwise
     * let the first request's answer land on top of the third's, and
     * both requests are for the same window, so nothing about the reply
     * would look wrong.
     *
     * The answer already on screen stays there until the new one lands,
     * when it answers the same question. Dropping it first is what made
     * the screen fall back to this device's figures for the length of
     * every refresh and then jump back again.
     *
     * A reply that went stale while it was being read — an upload
     * finished in the meantime — is asked for again a few times before
     * giving up, since nothing else would ask.
     */
    fun refreshServerInsights() {
        resampleClock()
        val token = ++generation
        refresh?.cancel()
        _failed.value = null
        val window = _window.value
        val source = snapshotSource ?: return fail(token, window)
        refresh = viewModelScope.launch {
            repeat(STALE_ATTEMPTS) {
                val context = source.discover() ?: return@launch fail(token, window)
                val at = now(context.capabilities.timezone)
                val sessions = sessionDao.allOnce()
                val result = source.read(
                    context, sessions, window.range, at.toLocalDate(), window.weekStart,
                    at.toLocalTime(), requireCurrent = false,
                ) ?: return@launch fail(token, window)
                if (resampleClock()) {
                    refreshServerInsights()
                    return@launch
                }
                if (token != generation || _window.value.asked() != window.asked()) return@launch
                if (source.isCurrent(result) && now(result.zone).toLocalDate() == result.today) {
                    val week = if (needsOwnWeek(window.range, result.today, window.weekStart)) {
                        source.read(
                            context, sessions, StatsRange.THIS_WEEK, result.today, window.weekStart,
                            compare = false, requireCurrent = false,
                        )?.takeIf { it.revision == result.revision && source.isCurrent(it) }
                    } else {
                        null
                    }
                    if (token != generation || _window.value.asked() != window.asked()) return@launch
                    if (resampleClock() || now(result.zone).toLocalDate() != result.today) {
                        refreshServerInsights()
                        return@launch
                    }
                    if (token != generation || _window.value.asked() != window.asked()) return@launch
                    if (!source.isCurrent(result)) return@repeat
                    val publish = if (result.totals.comparison != null &&
                        !source.isComparisonCurrent(result)
                    ) {
                        result.copy(totals = result.totals.copy(comparison = null))
                    } else {
                        result
                    }
                    if (token != generation || _window.value.asked() != window.asked()) return@launch
                    _snapshot.value = Answered(window, publish, week)
                    viewModelScope.launch {
                        remoteStats?.accept(publish, window.range, window.weekStart)
                    }
                    val consistencyFrom = result.today.minusDays(CONSISTENCY_WINDOW_DAYS - 1L)
                    val spanStart = window.range.startDate(result.today, window.weekStart)
                    if (spanStart != null && spanStart > consistencyFrom) {
                        val consistency = source.read(
                            context, sessions, window.range, result.today, window.weekStart,
                            compare = false, from = consistencyFrom, requireCurrent = false,
                        )?.takeIf { it.revision == result.revision && source.isCurrent(it) }
                        if (resampleClock() || now(result.zone).toLocalDate() != result.today) {
                            refreshServerInsights()
                            return@launch
                        }
                        if (consistency != null && token == generation &&
                            _window.value.asked() == window.asked() &&
                            source.isCurrent(result)
                        ) {
                            _snapshot.value = Answered(window, publish, week, consistency)
                        }
                    }
                    return@launch
                }
            }
            source.movedOn<Unit>()
            fail(token, window)
        }
    }

    /** Records that [window] went unanswered, unless a newer question has replaced it. */
    private fun fail(token: Long, window: StatsWindow) {
        if (token == generation && _window.value.asked() == window.asked()) {
            _failed.value = window.asked()
        }
    }

    fun clockChanged() {
        if (resampleClock()) refreshServerInsights()
    }

    /** Moves the window to the present; true when the server answers no longer apply. */
    private fun resampleClock(): Boolean {
        val zone = zone()
        val at = now(zone)
        val old = _window.value
        _window.update {
            it.copy(zone = zone, today = at.toLocalDate(), timeOfDay = at.toLocalTime())
        }
        val remoteDayChanged = _snapshot.value?.value?.let {
            now(it.zone).toLocalDate() != it.today
        } == true
        if (old.asked() != _window.value.asked() || remoteDayChanged) {
            generation++
            refresh?.cancel()
            forgetServerAnswers()
            return true
        }
        return false
    }

    /**
     * How much longer this book has, according to every device.
     *
     * This is the same aggregate used by the dashboard row, so its total
     * and estimate are fetched together and cannot describe different
     * snapshots of the server.
     *
     * The window is combined in rather than read from underneath. Most
     * of what moves it also drops the server answers, but a refresh that
     * finds the date has changed does not, and reading the window inside
     * a `map` over the answers alone would leave this estimate serving a
     * superseded day until the next reply arrived.
     */
    fun serverEstimateFor(bookUrl: String): StateFlow<WorkInsights?> =
        combine(_snapshot, state) { answered, ready ->
            answered?.value?.takeIf {
                ready is ReadingStatsUiState.Ready && ready.snapshotId == it.snapshotId
            }?.totals?.books?.byBookUrl?.get(bookUrl)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS, replayExpirationMillis = 0),
            null,
        )

    private data class LocalStats(
        val sessionSpans: List<SessionSpan>,
        val stats: ReadingStats,
        val books: Map<String, StatsBook>,
        /**
         * When each URL's first sitting began, over everything on record.
         *
         * Kept beside the ranged stats because a row only exists for a
         * URL with reading inside the window: a moved file whose old URL
         * was last read before the span would otherwise lose the date it
         * was begun to the range the reader happens to be looking at.
         */
        val firstReadAtByUrl: Map<String, Long>,
        /**
         * The question [stats] answers.
         *
         * Carried with the figures rather than read again from `_window`
         * downstream: `combine` does not synchronise its inputs, so a
         * freshly selected span could otherwise be paired with sums
         * still describing the previous one — a caption over numbers
         * that do not answer it. It is also what every server answer is
         * checked against before being merged.
         */
        val window: StatsWindow,
        /** The two spans being compared, or null for a span with none. */
        val spans: ComparisonSpans?,
        /**
         * This period and the one before it, from this device alone.
         *
         * Both reduced from the same session list, in the same zone, by
         * the same day rule as [stats], and both stopped at the same
         * time of day. Anything less and the two halves could disagree
         * about which side of midnight an evening fell on, and report a
         * difference the reader never made.
         *
         * Not the headline's figure for this period, which runs to the
         * end of today across every device: there is no baseline that
         * can be built that way, and a comparison whose halves counted
         * different machines is arithmetic pretending to be a habit.
         */
        val currentMs: Long,
        val previousMs: Long,
        /** This calendar week so far, from this device alone. */
        val weekMs: Long,
        /** The last 28 days of reading, from this device alone. */
        val consistencyDays: List<ReadingDay>,
    )

    // Shared so the dashboard and an open book page read one answer: as
    // a cold flow every extra consumer walked the three DAO observations
    // and the whole library again for a single book's spans.
    private val local = combine(
        sessionDao.observeAll(),
        books,
        progressDao.observeProgressions(),
        _window,
    ) { sessions, books, progressions, window ->
        val progressionByUrl = progressions.associateBy({ it.bookUrl }, { it.totalProgression })
        val statsBooks = books.associate { book ->
            book.url to StatsBook(
                bookUrl = book.url,
                title = book.displayTitle,
                author = book.displayAuthor,
                progression = progressionByUrl[book.url],
                finished = book.finished,
                coverPath = book.effectiveCoverPath,
                coverUrl = book.effectiveCoverUrl,
                browseServerId = book.browseServerId,
            )
        }
        val spans = sessionSpans(sessions)
        val comparison = window.range
            .comparison(window.today, window.weekStart, window.timeOfDay)
        LocalStats(
            sessionSpans = spans,
            stats = readingStats(
                sessions = spans,
                books = statsBooks,
                zone = window.zone,
                today = window.today,
                range = window.range,
                weekStart = window.weekStart,
            ),
            books = statsBooks,
            firstReadAtByUrl = spans
                .filter { it.durationMs > 0 }
                .groupBy { it.bookUrl }
                .mapValues { (_, sittings) -> sittings.minOf { it.startedAt } },
            window = window,
            spans = comparison,
            currentMs = comparison
                ?.let { readingTotals(spans, window.zone, it.current, it.through).totalMs }
                ?: 0L,
            previousMs = comparison
                ?.let { readingTotals(spans, window.zone, it.previous, it.through).totalMs }
                ?: 0L,
            weekMs = StatsRange.THIS_WEEK.startDate(window.today, window.weekStart)
                ?.let { readingTotals(spans, window.zone, DateSpan(it, window.today)).totalMs }
                ?: 0L,
            consistencyDays = dailyWindowSeries(
                sessions = spans,
                zone = window.zone,
                start = window.today.minusDays(CONSISTENCY_WINDOW_DAYS - 1L),
                today = window.today,
            ),
        )
    }.flowOn(Dispatchers.Default)
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), replay = 1)

    val state: StateFlow<ReadingStatsUiState> = combine(
        local,
        _snapshot,
        _failed,
        accounts,
        _weeklyGoalMinutes,
    ) { local, answer, failed, account, weeklyGoalMinutes ->

        val window = local.window
        val serverOnly = account.serverOnly
        // Only an account that may still read statistics gets its answer
        // shown: one that has just been refused falls back to this
        // device rather than keeping the last figures it was allowed.
        val snapshot = answer.forWindow(window)?.takeIf {
            serverOnly && account.identity == LiveIdentity.from(it.context.account)
        }
        // The server's figures are added to the sessions they were proved
        // against, not to whatever this device holds now. Those were
        // checked after the response and before publication, so the
        // answer stays whole until the next refresh replaces it, rather
        // than giving way to this device's figures whenever an upload or
        // a new sitting lands in between.
        val capturedSpans = snapshot?.let { sessionSpans(it.captured.sessions) }
        val united = snapshot?.let {
            val inAccountZone = readingStats(
                capturedSpans.orEmpty(), local.books, it.zone, it.today, window.range, window.weekStart,
            )
            uniteSnapshot(
                inAccountZone, local.books, local.firstReadAtByUrl, it.totals, it.zone,
                startsAtFirstReading = window.range == StatsRange.ALL_TIME,
            )
        }
        if (serverOnly && united == null) {
            return@combine if (snapshot != null || failed == window.asked()) {
                ReadingStatsUiState.Unavailable(window.range)
            } else {
                ReadingStatsUiState.Loading
            }
        }
        val localComparison = local.spans?.let {
            compareReading(it.period, local.currentMs, local.previousMs)
        }
        val comparison = if (united != null) {
            snapshot?.totals?.comparison?.let { remote ->
                val localCurrent = readingTotals(
                    capturedSpans.orEmpty(), snapshot.zone, remote.current, remote.through,
                ).totalMs
                val localPrevious = readingTotals(
                    capturedSpans.orEmpty(), snapshot.zone, remote.previous, remote.through,
                ).totalMs
                val current = unionMinutes(
                    remote.currentMinutes, localCurrent, remote.overlapCurrentMinutes,
                )
                val previous = unionMinutes(
                    remote.previousMinutes, localPrevious, remote.overlapPreviousMinutes,
                )
                if (current != null && previous != null) {
                    compareReading(remote.period, current, previous)
                        .copy(scope = ComparisonScope.ALL_DEVICES)
                } else {
                    null
                }
            }
        } else {
            localComparison
        }
        val headline = united?.headline?.copy(comparison = comparison) ?: StatsHeadline(
            totalMs = local.stats.totalMs,
            sessions = local.stats.sessions,
            streakDays = local.stats.streakDays,
            progressionPerHour = local.stats.progressionPerHour,
            comparison = comparison,
        )
        val week = answer?.week?.takeIf {
            snapshot != null && it.today == snapshot.today && it.context == snapshot.context
        }
        val weekUnited = week?.let {
            val inAccountZone = readingStats(
                sessionSpans(it.captured.sessions), local.books, it.zone, it.today,
                StatsRange.THIS_WEEK, window.weekStart,
            )
            uniteSnapshot(inAccountZone, local.books, local.firstReadAtByUrl, it.totals, it.zone)
        }
        val weekReadingMs = when {
            united == null || snapshot == null -> local.weekMs
            window.range == StatsRange.THIS_WEEK -> united.headline.totalMs
            weekUnited != null -> weekUnited.headline.totalMs
            // Only this device could fill the days before the span, and a
            // partial figure would pass for every device's week.
            needsOwnWeek(window.range, snapshot.today, window.weekStart) -> null
            else -> StatsRange.THIS_WEEK.startDate(snapshot.today, window.weekStart)?.let { start ->
                united.stats.recent.filter { it.date in start..snapshot.today }.sumOf { it.totalMs }
            } ?: 0L
        }
        val mergedStats = united?.stats ?: local.stats
        val consistencySnapshot = answer?.consistency?.takeIf {
            snapshot != null && it.today == snapshot.today && it.context == snapshot.context
        }
        val consistencyUnited = consistencySnapshot?.let {
            val consistencyStart = it.today.minusDays(CONSISTENCY_WINDOW_DAYS - 1L)
            val localSeries = dailyWindowSeries(
                sessions = sessionSpans(it.captured.sessions),
                zone = it.zone,
                start = consistencyStart,
                today = it.today,
            )
            val inAccountZone = readingStats(
                sessionSpans(it.captured.sessions), local.books, it.zone, it.today,
                window.range, window.weekStart,
            ).copy(recent = localSeries)
            uniteSnapshot(inAccountZone, local.books, local.firstReadAtByUrl, it.totals, it.zone)
        }
        val consistencyDays = when {
            united == null || snapshot == null -> local.consistencyDays
            consistencyUnited != null -> padConsistencyWindow(
                consistencyUnited.stats.recent,
                snapshot.today,
            )
            else -> {
                val spanStart = window.range.startDate(snapshot.today, window.weekStart)
                val consistencyStart = snapshot.today.minusDays(CONSISTENCY_WINDOW_DAYS - 1L)
                if (spanStart != null && spanStart > consistencyStart) {
                    emptyList()
                } else {
                    padConsistencyWindow(mergedStats.recent, snapshot.today)
                }
            }
        }
        ReadingStatsUiState.Ready(
            stats = mergedStats,
            headline = headline,
            range = window.range,
            provenance = if (united != null) StatsProvenance.ALL_DEVICES else StatsProvenance.THIS_DEVICE,
            today = if (united != null) snapshot?.today ?: window.today else window.today,
            snapshotId = if (united != null) snapshot?.snapshotId else null,
            weeklyGoalMinutes = weeklyGoalMinutes,
            weekReadingMs = weekReadingMs,
            consistencyDays = consistencyDays,
        )
    }.flowOn(Dispatchers.Default).stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS, replayExpirationMillis = 0),
        ReadingStatsUiState.Loading,
    )

    /**
     * One book's line, taken from the same figures as the dashboard so
     * that the two can never disagree about the same book.
     */
    fun forBook(bookUrl: String): StateFlow<BookReadingStatsUiState> =
        combine(state, local) { current, localStats ->
            when (current) {
                ReadingStatsUiState.Loading -> BookReadingStatsUiState.Loading
                is ReadingStatsUiState.Unavailable -> BookReadingStatsUiState.Unavailable
                is ReadingStatsUiState.Ready -> {
                    val row = current.stats.books.firstOrNull { it.bookUrl == bookUrl }
                        ?: return@combine BookReadingStatsUiState.Empty
                    val window = localStats.window
                    val start = window.range.startDate(window.today, window.weekStart)
                    val bookSpans = localStats.sessionSpans.filter { span ->
                        if (span.bookUrl != bookUrl || span.durationMs <= 0) return@filter false
                        val d = span.day(window.zone)
                        !d.isAfter(window.today) && (start == null || !d.isBefore(start))
                    }
                    // The pace stays this device's either way: the server
                    // sends totals, not hours per hour, so a book without
                    // an estimate from it is still paced by what was read
                    // here.
                    val pace = progressionPerHour(bookSpans)
                    if (current.provenance == StatsProvenance.THIS_DEVICE) {
                        BookReadingStatsUiState.Ready(
                            stats = row,
                            recent = dailySeries(
                                bookSpans,
                                window.zone,
                                window.today,
                                window.range,
                                window.weekStart,
                            ),
                            progressionPerHour = pace,
                        )
                    } else {
                        BookReadingStatsUiState.Ready(stats = row, progressionPerHour = pace)
                    }
                }
            }
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS, replayExpirationMillis = 0),
            BookReadingStatsUiState.Loading,
        )

    companion object {
        /** Long enough to survive a rotation without recomputing. */
        private const val STOP_TIMEOUT_MS = 5_000L
        private const val CLOCK_SAMPLE_MS = 60_000L
        private const val COMPARISON_REFRESH_MS = 5 * 60_000L
        private const val STALE_ATTEMPTS = 3
        private const val CONSISTENCY_WINDOW_DAYS = 28

        private fun padConsistencyWindow(days: List<ReadingDay>, today: LocalDate): List<ReadingDay> {
            val byDate = days.associateBy { it.date }
            val start = today.minusDays(CONSISTENCY_WINDOW_DAYS - 1L)
            return (0 until CONSISTENCY_WINDOW_DAYS).map { offset ->
                val date = start.plusDays(offset.toLong())
                byDate[date] ?: ReadingDay(date, 0L)
            }
        }

        /**
         * Folds the server's aggregates into the local ones, never
         * downwards.
         *
         * Both sides were asked about the same days, so the two figures
         * for one book are the same span counted on different numbers of
         * devices — but neither is reliably the larger. The server sees
         * reading done on a laptop that this device knows nothing about;
         * this device has the last twenty minutes, which are still
         * queued to upload.
         *
         * Taking the larger of the two would lose whichever part the
         * other lacks, so the server's total is offered the local time
         * it cannot have heard about yet — the sittings not yet uploaded
         * — and the larger of *that* and the local total is kept. The
         * outer maximum still matters: after a server switch, rows
         * uploaded to a previous one count as neither pending nor known
         * here, and the local total is then the only complete figure.
         *
         * One work with more than one local URL — the same file, moved —
         * becomes one row rather than two. The server counts it once, so
         * showing it twice would both charge the reader twice in the
         * total and present one book as two.
         *
         * A work the server knows and this library does not becomes a
         * row of its own (ADR-0021). Its time is in the headline whether
         * it is listed or not, so leaving it out is what made the list
         * smaller than the total above it and gave no reason for the
         * difference. It carries the server's name and the server's
         * place in the book, and nothing else: there is no file here to
         * open and no cover to draw, and nothing downstream may assume
         * otherwise. The place is read because the server is the only
         * one who has it, and it is what lets a book finished on the
         * laptop be counted as finished here rather than left forever
         * unread in the figure above the list.
         */
        internal fun mergeDashboard(
            local: ReadingStats,
            knownBooks: Map<String, StatsBook>,
            serverRecent: List<InsightDay>?,
            serverBooks: WorkTotals?,
            firstReadAtByUrl: Map<String, Long> = emptyMap(),
            serverFirstReadDays: Map<String, LocalDate> = emptyMap(),
            zone: ZoneId = ZoneOffset.UTC,
            startsAtFirstReading: Boolean = false,
        ): ReadingStats {
            val mergedBooks = local.books
                .mapNotNull { row -> row.bookUrl?.let { it to row } }
                .toMap()
                .toMutableMap()
            // A URL this device can put a row against: a book on the
            // shelf, or one with sittings recorded here even though it
            // never had a library row (opened straight from Android).
            // The second matters as much as the first — a server figure
            // for such a URL has a local row to merge into, and listing
            // it a second time as read elsewhere would charge the
            // reader twice.
            fun here(url: String) = knownBooks.containsKey(url) || mergedBooks.containsKey(url)
            // An alias can outlive the book it named — a file removed
            // from the library leaves one behind. Such a work is one
            // this device has no book for, whatever the alias says, and
            // it belongs with the rest of them rather than in the gap
            // between the two.
            val (aliased, orphaned) = serverBooks?.byBookUrl.orEmpty().entries
                .groupBy { it.value.workId }
                .entries
                .partition { (_, entries) -> entries.any { here(it.key) } }
            aliased.forEach { (_, allEntries) ->
                val entries = allEntries.filter { here(it.key) }
                val urls = entries.map { it.key }
                val insight = entries.first().value
                val rows = urls.mapNotNull { mergedBooks[it] }
                // Prefer a book still in the library over an old URL that
                // only has sessions, so its current status and file survive.
                val libraryUrls = urls.filter { knownBooks.containsKey(it) }
                val candidates = libraryUrls.ifEmpty { urls }
                val canonical = rows.filter { it.bookUrl in candidates }.maxWithOrNull(
                    compareBy<BookReadingStats> { it.totalMs }
                        .thenByDescending { it.bookUrl.orEmpty() },
                )?.bookUrl ?: candidates.min()
                // A row with no library entry keeps what its sittings
                // already said about it, which is all this device knows.
                val metadata = knownBooks[canonical]
                    ?: mergedBooks[canonical]?.let { row ->
                        StatsBook(
                            bookUrl = canonical,
                            title = row.title,
                            author = row.author,
                            progression = row.progression,
                            finished = row.finished,
                            coverPath = row.coverPath,
                            coverUrl = row.coverUrl,
                            browseServerId = row.browseServerId,
                        )
                    }
                    ?: return@forEach
                val serverMs = insight.activeMinutes.minutesAsMillis()
                val localMs = rows.sumOf { it.totalMs }
                val pendingMs = rows.sumOf { it.pendingMs }
                val lastReadAt = listOfNotNull(
                    insight.lastReadAt, rows.maxOfOrNull { it.lastReadAt },
                ).maxOrNull() ?: return@forEach
                if (serverMs <= 0L && rows.isEmpty()) return@forEach
                urls.forEach { mergedBooks.remove(it) }
                mergedBooks[canonical] = BookReadingStats(
                    bookUrl = canonical,
                    title = metadata.title,
                    author = metadata.author,
                    totalMs = maxOf(localMs, serverMs + pendingMs),
                    pendingMs = pendingMs,
                    lastReadAt = lastReadAt,
                    // The earliest local start across the work's URLs,
                    // read from the all-time map first: a URL whose
                    // reading all predates the window has no row to carry
                    // its date. The server's own first day is laid over
                    // every row below.
                    firstReadAt = urls.mapNotNull { firstReadAtByUrl[it] }.minOrNull()
                        ?: rows.mapNotNull { it.firstReadAt }.minOrNull(),
                    progression = metadata.progression,
                    finished = metadata.finished,
                    sessions = maxOf(
                        rows.sumOf { it.sessions },
                        insight.sessions + rows.sumOf { it.pendingSessions },
                    ),
                    pendingSessions = rows.sumOf { it.pendingSessions },
                    coverPath = metadata.coverPath,
                    coverUrl = metadata.coverUrl,
                    browseServerId = metadata.browseServerId,
                )
            }
            val elsewhere = (
                serverBooks?.elsewhere.orEmpty() +
                    orphaned.map { (_, entries) -> entries.first().value }
                )
                .filter { it.title.isNotEmpty() }
                // A work whose whole span is nought minutes is a work
                // with nothing to say for this window; the server sends
                // one when the reading it has is all outside the span.
                .filter { it.activeMinutes > 0 || it.sessions > 0 }
                .map { insight ->
                    val finished = insight.status?.let { it == ReadingStatus.FINISHED }
                        ?: (
                            readingStatusFor(
                                insight.currentProgression,
                                partialCoverage = insight.coversNarrative == false,
                            ) == ReadingStatus.FINISHED
                            )
                    BookReadingStats(
                        bookUrl = null,
                        workId = insight.workId,
                        title = insight.title,
                        author = insight.author,
                        totalMs = insight.activeMinutes.minutesAsMillis(),
                        lastReadAt = insight.lastReadAt ?: 0L,
                        // Nothing local to draw on: no file, no cover and
                        // no first sitting on record here. The place in
                        // the book is the server's, because nobody else
                        // has one, and whether that place is the end is
                        // the server's own resolution of it (ADR-0066),
                        // or for an older server the same rule position
                        // sync applies when that reading arrives as a
                        // peer's position.
                        progression = insight.currentProgression,
                        finished = finished,
                        sessions = insight.sessions,
                    )
                }
            // A reinstalled phone's history starts at the reinstall, so the
            // day the server says a book was first read anywhere wins when
            // it is earlier. It applies to a book the server has nothing
            // on in this window too: read here this week, begun months
            // ago. The server keeps only a day, by the day a sitting
            // ended, so it is placed at noon in the account's zone to stay
            // the same date when shown nearby; a sitting across midnight
            // can make it a day later than this device would have said.
            mergedBooks.replaceAll { url, row ->
                val serverStart = serverFirstReadDays[url]
                    ?.atTime(LocalTime.NOON)?.atZone(zone)?.toInstant()?.toEpochMilli()
                    ?: return@replaceAll row
                row.copy(firstReadAt = listOfNotNull(row.firstReadAt, serverStart).min())
            }
            val books = (mergedBooks.values + elsewhere).sortedWith(
                compareByDescending<BookReadingStats> { it.totalMs }.thenBy { it.title },
            )
            val recent = if (serverRecent == null) {
                local.recent
            } else {
                val minutesByDate = serverRecent.associateBy({ it.date }, { it.activeMinutes })
                val localByDate = local.recent.associateBy { it.date }
                // A day this device has nothing for is not an empty day.
                // A reader who did a year on a laptop and installed the
                // app yesterday has a whole year the server can describe
                // and this device cannot, and a series built only from
                // local days would draw it blank.
                val supplied = localByDate.keys + minutesByDate.keys
                // A range with no beginning pads an empty local series
                // with a week; only days with reading can start it.
                val first = if (startsAtFirstReading) {
                    (
                        local.recent.filter { it.totalMs > 0 || it.pendingMs > 0 }.map { it.date } +
                            minutesByDate.keys
                        ).minOrNull() ?: supplied.minOrNull()
                } else {
                    supplied.minOrNull()
                }
                val last = local.recent.lastOrNull()?.date ?: supplied.maxOrNull()
                val dates = if (first == null || last == null) emptyList() else
                    generateSequence(first) { it.plusDays(1).takeUnless { day -> day > last } }.toList()
                dates.map { date ->
                    val day = localByDate[date] ?: ReadingDay(date, 0)
                    // A day the server has not heard about yet is a day
                    // this device read on and has not uploaded, not an
                    // empty one.
                    day.copy(
                        totalMs = maxOf(
                            day.totalMs,
                            minutesByDate[date].orZero().minutesAsMillis() + day.pendingMs,
                        ),
                    )
                }
            }
            return local.copy(
                totalMs = books.sumOf { it.totalMs },
                pendingMs = books.sumOf { it.pendingMs },
                pendingSessions = books.sumOf { it.pendingSessions },
                longestSessionMs = 0L,
                booksRead = books.size,
                booksFinished = books.count { it.finished },
                books = books,
                recent = recent,
                booksByDay = emptyMap(),
            )
        }

        private fun Double?.orZero(): Double = this ?: 0.0

        fun factory(): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val container = checkNotNull(this[APPLICATION_KEY]).container
                ReadingStatsViewModel(
                    sessionDao = container.database.readingSessionDao(),
                    bookDao = container.database.bookDao(),
                    progressDao = container.database.readingProgressDao(),
                    snapshotSource = container.syncSnapshots,
                    liveInvalidations = container.insightInvalidations,
                    accounts = container.remoteAccount.server.map(StatsAccount::from),
                    settings = container.appSettings,
                    remoteStats = container.remoteStatsRefresh,
                    books = container.libraryRepository.books,
                )
            }
        }
    }
}

/**
 * Minutes as milliseconds, for figures a server reports in minutes.
 *
 * Rounded rather than truncated, and used for every such figure, so that
 * a headline and the rows under it cannot differ by the seconds one of
 * them threw away.
 */
/**
 * The account behind the stats screens, and whether its figures are the
 * only ones shown (ADR-0060).
 *
 * Both are read off the same server row, so a screen can never see a new
 * account paired with the old one's answer to whether it can be asked.
 */
data class StatsAccount(val identity: LiveIdentity?, val serverOnly: Boolean) {
    companion object {
        val NONE = StatsAccount(null, serverOnly = false)

        fun from(server: RemoteServer?): StatsAccount = StatsAccount(
            identity = server?.let(LiveIdentity::from),
            serverOnly = server != null && server.kind == ServerKind.LISEUR_SYNC &&
                server.credentials != null && server.canReadInsights,
        )
    }
}

/** Whether [range] began after this calendar week did, so misses some of it. */
internal fun needsOwnWeek(range: StatsRange, today: LocalDate, weekStart: DayOfWeek): Boolean {
    val start = range.startDate(today, weekStart) ?: return false
    val week = StatsRange.THIS_WEEK.startDate(today, weekStart) ?: return false
    return start > week
}

private fun sessionSpans(sessions: List<ReadingSession>): List<SessionSpan> = sessions.map {
    SessionSpan(
        bookUrl = it.bookUrl,
        startedAt = it.startedAt,
        durationMs = it.durationMs,
        lastReadAt = it.endedAt ?: it.lastCheckpointAt,
        uploaded = it.uploadedAt != null || it.importedAt != null,
        startProgression = it.startProgression,
        endProgression = it.endProgression,
    )
}

internal fun Double.minutesAsMillis(): Long =
    if (!isFinite() || this < 0) 0 else (this * 60_000).roundToLong()

// Apply after the local/server union so short contributions can qualify together.
internal fun ReadingStats.hideBrieflyReadBooks(): ReadingStats {
    val visible = books.filter { it.totalMs >= 2 * 60_000L }
    return copy(
        books = visible,
        booksRead = visible.size,
        booksFinished = visible.count { it.finished },
    )
}
