package com.chmouel.liseur.reader

import com.chmouel.liseur.data.remote.RecordingSource
import com.chmouel.liseur.vocabulary.MAX_VOCABULARY_WORD_LENGTH
import com.chmouel.liseur.vocabulary.VocabularyBook
import com.chmouel.liseur.vocabulary.VocabularyLookup
import androidx.compose.runtime.saveable.rememberSaveable
import com.chmouel.liseur.vocabulary.VocabularyLookupAction
import com.chmouel.liseur.vocabulary.VocabularyOccurrence
import com.chmouel.liseur.vocabulary.vocabularyLanguage
import com.chmouel.liseur.vocabulary.vocabularyLocationKey
import com.chmouel.liseur.vocabulary.vocabularySentence
import android.app.Activity
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.compose.AndroidFragment
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.View
import com.chmouel.liseur.data.bookorbit.BookOrbitAnnotationCfi
import com.chmouel.liseur.data.bookorbit.BookOrbitCfiContext
import com.chmouel.liseur.data.bookorbit.BookOrbitEpubPackage
import com.chmouel.liseur.data.bookorbit.BookOrbitLocalCandidate
import com.chmouel.liseur.data.bookorbit.BookOrbitOpenedEpub
import com.chmouel.liseur.reader.progress.BookOrbitViewportCfi
import com.chmouel.liseur.reader.progress.BookOrbitSelectionCfi
import android.content.Context
import android.os.SystemClock
import android.webkit.WebView
import android.widget.Toast
import androidx.core.content.ContextCompat
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.use
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.IntOffset
import com.chmouel.liseur.R
import com.chmouel.liseur.audiobook.AudioPlayback
import com.chmouel.liseur.reader.ReaderViewModel.PositionMove
import com.chmouel.liseur.container
import com.chmouel.liseur.translate.ML_KIT_PROVIDER
import com.chmouel.liseur.translate.ServiceTranslate
import com.chmouel.liseur.translate.pageIdentityService
import com.chmouel.liseur.translate.PageSwap
import com.chmouel.liseur.translate.PageTranslation
import com.chmouel.liseur.translate.PageSentence
import com.chmouel.liseur.translate.SentenceTranslations
import com.chmouel.liseur.tts.SpeechKey
import com.chmouel.liseur.translate.MemoryPageTranslationCache
import com.chmouel.liseur.translate.MemoryPageTranslationModes
import com.chmouel.liseur.translate.PageTranslationCache
import com.chmouel.liseur.translate.PageTranslationModes
import com.chmouel.liseur.translate.TranslateFeature
import com.chmouel.liseur.translate.startPageTranslation
import com.chmouel.liseur.readaloud.PlayerSize
import com.chmouel.liseur.readaloud.READ_ALOUD_SCRUBBER_MIN_HEIGHT
import com.chmouel.liseur.readaloud.ReadAloudFeature
import com.chmouel.liseur.readaloud.ReadAloudUi
import com.chmouel.liseur.data.db.AnnotationKind
import com.chmouel.liseur.data.db.BookAnnotation
import com.chmouel.liseur.data.settings.BrightnessSlot
import com.chmouel.liseur.data.settings.BrightnessTimeout
import com.chmouel.liseur.data.settings.DefinitionTarget
import com.chmouel.liseur.data.settings.brightnessSlotFor
import com.chmouel.liseur.readaloud.withoutListeningMetadata
import com.chmouel.liseur.reader.annotations.BookmarkRibbon
import com.chmouel.liseur.reader.annotations.DECORATION_GROUP
import com.chmouel.liseur.reader.annotations.HighlightPalette
import com.chmouel.liseur.reader.annotations.HighlightTint
import com.chmouel.liseur.reader.annotations.NoteEditor
import com.chmouel.liseur.reader.annotations.NoteSheet
import com.chmouel.liseur.reader.annotations.NoteSheetActions
import com.chmouel.liseur.reader.annotations.NoteText
import com.chmouel.liseur.reader.annotations.SelectionActionLayout
import com.chmouel.liseur.reader.annotations.citationText
import com.chmouel.liseur.reader.annotations.copySelection
import com.chmouel.liseur.reader.annotations.canHandleSelectionIntent
import com.chmouel.liseur.reader.annotations.launchSelectionIntent
import com.chmouel.liseur.reader.annotations.processTextIntent
import com.chmouel.liseur.reader.annotations.webSearchIntent
import com.chmouel.liseur.reader.annotations.selectionWebsiteIntent
import com.chmouel.liseur.reader.annotations.askAiPrompt
import com.chmouel.liseur.reader.annotations.asksAi
import com.chmouel.liseur.reader.annotations.SelectionBookContext
import com.chmouel.liseur.reader.annotations.isbnOf
import com.chmouel.liseur.reader.progress.footerPages
import com.chmouel.liseur.reader.annotations.selectionSearchLanguage
import com.chmouel.liseur.reader.annotations.SelectionActions
import com.chmouel.liseur.reader.annotations.SelectionPopup
import com.chmouel.liseur.reader.annotations.SheetSelectionActionBar
import com.chmouel.liseur.reader.annotations.SmartSelectionAction
import com.chmouel.liseur.reader.annotations.rememberSmartSelectionActions
import com.chmouel.liseur.reader.annotations.highlightDestination
import com.chmouel.liseur.reader.annotations.highlightTranslation
import com.chmouel.liseur.reader.annotations.inTranslation
import com.chmouel.liseur.reader.annotations.locator
import com.chmouel.liseur.reader.annotations.noteLocator
import com.chmouel.liseur.reader.annotations.lookUpExternally
import com.chmouel.liseur.reader.annotations.openDictionaryEntry
import com.chmouel.liseur.reader.annotations.shareText
import com.chmouel.liseur.reader.annotations.toDecorations
import com.chmouel.liseur.reader.dictionary.DefinitionQuery
import com.chmouel.liseur.reader.dictionary.DefinitionSheet
import com.chmouel.liseur.reader.dictionary.altLanguageFor
import com.chmouel.liseur.reader.dictionary.definitionLookupLanguages
import com.chmouel.liseur.reader.dictionary.definitionQuery
import com.chmouel.liseur.reader.dictionary.resolveSelectedDefinitionLanguage
import com.chmouel.liseur.reader.footnotes.FootnoteLayout
import com.chmouel.liseur.reader.footnotes.SameDocumentClicks
import com.chmouel.liseur.reader.footnotes.SameDocumentLinks
import com.chmouel.liseur.data.settings.FooterField
import com.chmouel.liseur.data.settings.FooterMode
import com.chmouel.liseur.data.settings.ReaderAction
import com.chmouel.liseur.data.settings.PageCorner
import com.chmouel.liseur.reader.progress.PendingChapterStep
import com.chmouel.liseur.reader.progress.chapterStep
import com.chmouel.liseur.reader.shortcuts.ActionPicker
import com.chmouel.liseur.reader.shortcuts.info
import com.chmouel.liseur.data.settings.FooterSlot
import com.chmouel.liseur.data.settings.footerHasAnythingToSay
import com.chmouel.liseur.data.settings.ColumnMode
import com.chmouel.liseur.data.settings.PageTurnStyle
import com.chmouel.liseur.data.settings.pageTurnStyleOnScreen
import com.chmouel.liseur.reader.progress.ResourceAnchor
import com.chmouel.liseur.data.settings.ReadingFont
import com.chmouel.liseur.data.settings.ReaderPrefs
import com.chmouel.liseur.data.settings.readingCssFor
import com.chmouel.liseur.ui.reading.FineTypographyActions
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.data.settings.ReaderThemeChoice
import com.chmouel.liseur.data.settings.EdgeBrightness
import com.chmouel.liseur.data.settings.ReaderOrientation
import com.chmouel.liseur.data.settings.ScreenHandling
import com.chmouel.liseur.data.settings.TapLayout
import com.chmouel.liseur.data.settings.verticalPageMargins
import com.chmouel.liseur.reader.chrome.CatchUpPill
import com.chmouel.liseur.reader.chrome.SelectionToolbarSheet
import com.chmouel.liseur.reader.chrome.AdvancedSection
import com.chmouel.liseur.reader.chrome.AdvancedSheet
import com.chmouel.liseur.reader.chrome.AUTO_SCROLL_CONTROLS_LINGER_MS
import com.chmouel.liseur.reader.chrome.AutoScrollControls
import com.chmouel.liseur.reader.chrome.AutoScrollSpeed
import com.chmouel.liseur.reader.chrome.AutoScrollTicker
import com.chmouel.liseur.reader.chrome.FocusReadingOverlay
import com.chmouel.liseur.reader.chrome.autoScrollControlsShown
import com.chmouel.liseur.reader.focus.FocusReadingHud
import com.chmouel.liseur.reader.focus.FocusReadingState
import com.chmouel.liseur.ui.reading.previewFontWeight
import com.chmouel.liseur.ui.reading.readingFamily
import com.chmouel.liseur.ui.reading.rememberActiveBrightness
import com.chmouel.liseur.reader.chrome.ExtendSelectionPill
import com.chmouel.liseur.reader.chrome.JumpBackPill
import com.chmouel.liseur.reader.chrome.PageCurl
import com.chmouel.liseur.reader.chrome.isPageCurlSupportedOnDevice
import com.chmouel.liseur.reader.chrome.PageCurlOverlay
import com.chmouel.liseur.reader.chrome.PageCurlState
import com.chmouel.liseur.reader.chrome.PageTurnDrag
import com.chmouel.liseur.reader.chrome.PageTurnEffectState
import com.chmouel.liseur.reader.chrome.PageTurnOverlay
import com.chmouel.liseur.reader.chrome.PageTurnMoveType
import com.chmouel.liseur.reader.chrome.PageTurner
import com.chmouel.liseur.reader.chrome.ReaderTapZones
import com.chmouel.liseur.reader.chrome.ReaderLiveFooterOverlay
import com.chmouel.liseur.reader.chrome.TranslatedPageMark
import com.chmouel.liseur.reader.chrome.ContentsTab
import com.chmouel.liseur.reader.chrome.FooterMetrics
import com.chmouel.liseur.reader.chrome.FooterPickTarget
import com.chmouel.liseur.reader.chrome.FooterSlotSheet
import com.chmouel.liseur.reader.chrome.HeldPlace
import com.chmouel.liseur.reader.chrome.ScrollEdgeTurner
import com.chmouel.liseur.reader.chrome.ScrollMovement
import com.chmouel.liseur.reader.chrome.shownResource
import com.chmouel.liseur.reader.chrome.visibleWebView
import com.chmouel.liseur.reader.chrome.visibleWebViewCache
import com.chmouel.liseur.reader.chrome.CachedLookup
import com.chmouel.liseur.reader.chrome.attachedWebViews
import com.chmouel.liseur.reader.chrome.layoutPasses
import com.chmouel.liseur.reader.chrome.ChromeEdgeFade
import com.chmouel.liseur.reader.chrome.ReadingScrubber
import com.chmouel.liseur.reader.chrome.ReaderContents
import com.chmouel.liseur.reader.chrome.Endpaper
import com.chmouel.liseur.reader.chrome.FixedLayoutPinchHud
import com.chmouel.liseur.reader.chrome.FontSizeHud
import com.chmouel.liseur.reader.chrome.BrightnessHud
import com.chmouel.liseur.reader.chrome.BrightnessSwipe
import com.chmouel.liseur.reader.chrome.ReaderGestureHudOverlay
import com.chmouel.liseur.reader.chrome.UltraDimOverlay
import com.chmouel.liseur.reader.chrome.desiredHdrHeadroom
import com.chmouel.liseur.reader.chrome.findActivity
import com.chmouel.liseur.reader.chrome.readerBrightnessForWindow
import com.chmouel.liseur.reader.chrome.resolveScreenBrightness
import com.chmouel.liseur.reader.chrome.FootnoteCard
import com.chmouel.liseur.reader.chrome.ReaderFoldPosture
import com.chmouel.liseur.reader.chrome.ReaderAdaptivePane
import com.chmouel.liseur.reader.chrome.ReaderSidePaneBounds
import com.chmouel.liseur.reader.chrome.effectiveFor
import com.chmouel.liseur.reader.chrome.resolveReaderSidePane
import com.chmouel.liseur.reader.chrome.GestureClaim
import com.chmouel.liseur.reader.chrome.ImageViewer
import com.chmouel.liseur.reader.chrome.ViewedImage
import com.chmouel.liseur.reader.chrome.PinchResize
import com.chmouel.liseur.reader.chrome.PinchStart
import com.chmouel.liseur.reader.chrome.ReaderHaptic
import com.chmouel.liseur.reader.chrome.performReaderHaptic
import com.chmouel.liseur.reader.chrome.pinchResizeStepHaptic
import com.chmouel.liseur.reader.chrome.GoToOpening
import com.chmouel.liseur.reader.chrome.GoToSheet
import com.chmouel.liseur.reader.chrome.ReaderBookInfoSheet
import com.chmouel.liseur.reader.chrome.ReaderMoreSheet
import com.chmouel.liseur.reader.chrome.TypographySheet
import com.chmouel.liseur.reader.progress.BookChapter
import com.chmouel.liseur.reader.progress.GoToQuestions
import com.chmouel.liseur.reader.progress.BookScreenEstimate
import com.chmouel.liseur.reader.progress.ReaderProgress
import com.chmouel.liseur.reader.progress.SectionScreenProgress
import com.chmouel.liseur.reader.progress.SectionScreens
import com.chmouel.liseur.companion.CharacterPane
import com.chmouel.liseur.companion.CompanionPeekBar
import com.chmouel.liseur.companion.NoteTarget
import com.chmouel.liseur.reader.progress.ExactLocatorAnchor
import com.chmouel.liseur.reader.progress.OpeningRestoration
import com.chmouel.liseur.reader.progress.OpeningRestorationVerdict
import com.chmouel.liseur.reader.progress.RestorePoint
import com.chmouel.liseur.reader.progress.samePage
import com.chmouel.liseur.reader.progress.ScrollProgression
import com.chmouel.liseur.reader.search.SearchScreen
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.rememberMotionRemoved
import com.chmouel.liseur.ui.eink.EInkDisplay
import com.chmouel.liseur.ui.BusyIndicator
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.widthClass
import com.chmouel.liseur.ui.windowHeight
import com.chmouel.liseur.ui.windowWidth
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import java.io.IOException
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger
import org.w3c.dom.Document
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.readium.r2.navigator.DecorableNavigator
import org.readium.r2.navigator.Decoration
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.input.DragEvent
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Layout
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.ReadingProgression as PublicationReadingProgression

/** Duration of the gentle chrome show/hide animation. */
private const val CHROME_ANIM_MS = 300

// A reflow wait is measured in settleLayout() steps of two frames each.
// The first bound is how long a preference gets to start reflowing the
// page before it is taken not to reflow at all (a colour change never
// does); the second is how long a reflow gets to come to rest.
private const val REFLOW_START_POLLS = 8
private const val REFLOW_SETTLE_POLLS = 30
private const val VERIFY_ATTEMPTS = 3
private const val CFI_CAPTURE_ATTEMPTS = 4
private const val CFI_CAPTURE_RETRY_MS = 200L

// How long a run of selection reports has to go quiet before the passage
// is read back. Long enough to swallow the second report every action
// mode makes on the way up, and the stream of them a handle drag sends;
// short enough that the bar still feels like it answers the gesture.
private const val SELECTION_SETTLE_MS = 90L

// How long auto-scroll waits for the next chapter to actually arrive
// after asking for it. Generous, because a large chapter on a slow
// device takes a moment, and bounded, because a page that cannot be
// stopped is worse than a page that stops early.
private const val CHAPTER_ARRIVAL_MS = 5_000L

// How long the wide-content fit waits for the navigator to publish a
// position naming the resource it is about to fit. Readium reports
// having moved a moment after the page is on screen, so this is
// normally over in a frame or two; it is bounded because a fit is worth
// applying even when the position it would restore never arrives.
private const val ANCHOR_ARRIVAL_MS = 2_000L

// How long read aloud waits for a translated page to show the book's
// words again; past it, it says it cannot start and does not read.
private const val RESTORE_WAIT_MS = 2_000L

// A pinned place is worth waiting for, but never long enough to keep
// saves paused after a page that did not finish loading.
private const val PINNED_BOOKMARK_WAIT_MS = 8_000L
private const val POSITION_CAPTURE_WAIT_MS = 5_000L
private const val RETURN_VIEWPORT_CHECK_MS = 1_000L

// The look the last lines of a chapter get before the page moves on,
// however fast or slow the reader has it set.
private const val MIN_CHAPTER_DWELL_MS = 400L
private const val MAX_CHAPTER_DWELL_MS = 8_000L

// How often a self-scrolling page writes down where it has got to. It
// is what stands between a reader who backgrounds the app mid-scroll
// and a place a paragraph or two behind them; short enough that the
// loss is a line, long enough that a document round trip every so often
// costs nothing.
private const val AUTO_SCROLL_SAVE_NANOS = 2_000_000_000L

/**
 * How long after a touch lands its meaning is still open to the
 * document's answer about what is under it.
 *
 * The question goes out when the first finger lands, so the answer is
 * normally back before a second one arrives and this is never reached.
 * It bounds the case where it is not: past it the gesture is whatever it
 * has become, because changing what fingers mean while they are already
 * moving is worse than getting it wrong.
 */
private const val DECIDE_BUDGET_MS = 250L

/**
 * How long the brightness preview waits for the saved value to reach
 * the screen after the store has taken it. A write that changes nothing
 * is never seen again, so the wait is bounded.
 */
private const val BRIGHTNESS_SETTLE_MS = 250L

/** How often the long press looks to see whether the answer has landed. */
private const val ANSWER_POLL_MS = 20L

/**
 * The most of a book a picture is allowed to be, before it is refused.
 *
 * A reader opens whatever file it is handed, and an archive entry's
 * declared size is the file's word for it. Without a ceiling a book can
 * name an illustration large enough to take the heap with it, and a
 * two-finger touch on a page is all it would take to set that off. The
 * figure matches the one covers are read under; no illustration a
 * publisher meant anybody to look at is anywhere near it.
 */
private const val MAX_IMAGE_BYTES = 16L * 1024 * 1024

// How often a book scrolled by hand is looked in on, and so the most a
// place kept for the pause can be behind the reader. The same interval
// auto-scroll writes at, for the same reason: it is a line or two of
// loss against a document round trip, and only a page that moved since
// the last look is worth one.
private const val SCROLL_PLACE_POLL_MS = 2_000L

// How many two-frame waits a screen measurement gets to hold still.
// The common case exits on the second reading; the bound is only
// reached by a page that never comes to rest, which is told apart
// from a slow one by reporting nothing rather than a guess.
private const val SCREEN_SETTLE_POLLS = 12

internal data class PendingReaderTurn(
    val token: Int,
    val from: Locator?,
    val type: PageTurnMoveType,
    val markerAt: Long?,
    val navigationGeneration: Int,
) {
    // Adjacent screens can share the same whole-book progression.
    fun arrived(native: Locator, arrivedMove: Int?): Boolean =
        arrivedMove == token || from != null && !samePage(from, native)
}

private class ReaderShortcuts(
    val execute: (ReaderAction) -> Unit,
    val report: (ReaderAction, String) -> Unit,
    val unavailable: (ReaderAction) -> Int?,
)

/**
 * Which sheet is open over the page, if any.
 *
 * One value rather than a flag each, because they are not independent:
 * Advanced is reached *from* typography and closes back to it, and two
 * modal sheets composed at once is a state the reader can neither see
 * nor get out of cleanly.
 */
private enum class ReaderSheet { NONE, TYPOGRAPHY, ADVANCED, SELECTION_TOOLBAR, MORE, BOOK_INFO, ACTIONS }

@OptIn(
    androidx.compose.ui.ExperimentalComposeUiApi::class,
    ExperimentalMaterial3Api::class,
    ExperimentalReadiumApi::class,
    ExperimentalLayoutApi::class,
)
@Composable
internal fun ReaderScreen(
    editionLanguage: String?,
    googleCredit: Boolean,
    publication: Publication,
    displayAuthors: List<String>,
    /**
     * Where this navigator is being reopened to, snapshotted when it was
     * built. Null for a book with no saved position.
     */
    restoreTarget: Locator?,
    /**
     * The imported fonts, as an ordered list of ids.
     *
     * Only ever a key. The activity builds the declarations; this is how
     * the fragment holding the old ones gets torn down.
     */
    fontKey: String,
    /**
     * The preferences the navigator in hand was actually built with.
     *
     * Not the same thing as "the current preferences": the factory
     * captures them when it is rebuilt, and a font import changes the
     * declarations and the selected font as two separate updates. Land
     * the rebuild between them and the fragment is built with the font
     * the reader has just replaced. This is what tells the collector
     * below which value is already on the page and which one still has
     * to be submitted.
     */
    initialPreferences: EpubPreferences,
    /**
     * The moves the reader is sent on, counted as they are asked for.
     * Owned above this screen because a link tapped in the book is
     * followed by the activity's own navigator listener. See
     * [IssuedMoves].
     */
    moves: IssuedMoves,
    // Where a tapped link becomes its effect; armed below with this
    // screen's capture machinery, because what the pill offers back has
    // to be the passage on screen when the tap landed.
    linkTaps: LinkTaps,
    // Shared with the page script's bridge; the decoration listeners
    // below mark the current click's token when they consume one.
    linkClicks: SameDocumentClicks,
    prefsFlow: StateFlow<ReaderPrefs>,
    readingTheme: ReaderTheme,
    typographyIsOwnFlow: StateFlow<Boolean>,
    progressFlow: StateFlow<ReaderProgress?>,
    jumpBackFlow: StateFlow<ReaderViewModel.JumpBack?>,
    catchUpFlow: StateFlow<ReaderViewModel.CatchUp?>,
    continuationFlow: StateFlow<EndpaperContinuation?>,
    currentBookFlow: StateFlow<com.chmouel.liseur.data.db.Book?>,
    storedDescription: String? = null,
    onContinueNext: () -> Unit,
    onReachedEndpaper: () -> Unit,
    onLeftEndpaper: () -> Unit,
    onLocatorChanged: (Locator, NavigatorPositionEvent) -> Unit,
    onVerifiedLocatorChanged: (Locator, NavigatorPositionEvent, BookOrbitLocalCandidate) -> Unit,
    openedBookOrbit: BookOrbitOpenedEpub?,
    bookOrbitFallback: Locator?,
    onBookOrbitOpeningVerified: (Locator) -> Unit,
    onBookOrbitOpeningFailed: () -> Unit,
    checkBookOrbitContext: suspend (BookOrbitCfiContext) -> Unit,
    originalBookOrbitDocument: suspend (BookOrbitOpenedEpub, String) -> Document?,
    onNavigatorChanged: (EpubNavigatorFragment?) -> Unit,
    onPageTurnerChanged: (PageTurner?) -> Unit,
    onChromeVisibleChanged: (Boolean) -> Unit = {},
    onFocusReadingActiveChanged: (Boolean) -> Unit = {},
    focusReadingStateFlow: StateFlow<FocusReadingState?> = MutableStateFlow(null),
    onFocusReadingAction: ReaderFocusReadingActions = ReaderFocusReadingActions(),
    onPrefsAction: ReaderPrefsActions,
    onProgressAction: ReaderProgressActions,
    annotationsFlow: StateFlow<List<BookAnnotation>>,
    searchFlow: StateFlow<ReaderViewModel.SearchState>,
    bookmarkedFlow: StateFlow<Boolean>,
    selectionEvents: SharedFlow<SelectionEvent>,
    onSelectionDismissed: () -> Unit,
    eInkDisplay: EInkDisplay,
    vendorRefresh: Boolean,
    onAnnotationAction: ReaderAnnotationActions,
    onSearchAction: ReaderSearchActions,
    syncableFlow: StateFlow<Boolean>,
    dictionaryFlow: StateFlow<ReaderViewModel.DictionarySettings>,
    onEnableDictionary: () -> Unit,
    footnoteFlow: StateFlow<ReaderViewModel.Footnote?>,
    onDismissFootnote: () -> Unit,
    keepScreenOnFlow: StateFlow<Boolean>,
    footerTapFlow: StateFlow<ReaderAction>,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    scrollModeFlow: StateFlow<Boolean>,
    onScrollModeChanged: (Boolean) -> Unit,
    onScrollingChanged: (Boolean) -> Unit = {},
    tapLayoutFlow: StateFlow<TapLayout>,
    pinchToResizeFlow: StateFlow<Boolean>,
    screenHandlingFlow: StateFlow<ScreenHandling>,
    onEdgeBrightnessChanged: (EdgeBrightness) -> Unit,
    selectionActionLayoutFlow: StateFlow<SelectionActionLayout>,
    onSelectionActionLayoutChanged: ((SelectionActionLayout) -> SelectionActionLayout) -> Unit,
    highlightPaletteFlow: StateFlow<HighlightPalette>,
    onHighlightTintToggled: (HighlightTint) -> Unit,
    onHighlightDefaultTintChanged: (HighlightTint) -> Unit,
    // The activity draws dialogs of its own over this screen — a link
    // out of the book, a sync, an offer to send the book up — and a tap
    // on a link never reaches the tap zones, so the screen would
    // otherwise carry on scrolling behind one.
    blockedByDialog: Boolean = false,
    onBookSyncAction: ReaderBookSyncActions,
    onBack: () -> Unit,
    readAloud: ReaderReadAloud? = null,
    listening: ReadAloudUi? = null,
    translate: TranslateFeature = TranslateFeature.None,
    // Where page translation keeps what it translated: this book's saved ones, or for this screen only.
    pageTranslations: PageTranslationCache = remember { MemoryPageTranslationCache() },
    // Whether the book is left translated, so it opens translated again until the reader stops it.
    pageTranslationModes: PageTranslationModes = remember { MemoryPageTranslationModes() },
    // Clears the local page translation cache for this book.
    onClearTranslations: (() -> Unit)? = null,
    // The book URL scopes saved page and word translations.
    bookUrl: String? = null,
    // Who a selected name is, from the chapters before; null leaves the action out.
    companion: ReaderCompanion? = null,
    foldPosture: ReaderFoldPosture = ReaderFoldPosture.Flat,
    initialEditAnnotationId: String? = null,
    onInitialEditAnnotationHandled: () -> Unit = {},
) {
    val alternateLanguage = editionLanguage != null
    val builtNavigator = remember { mutableStateOf<EpubNavigatorFragment?>(null) }
    val navigator by rememberViewedFragment(builtNavigator, ::consumeInsetsForReadium)
    val navigatorNow by rememberUpdatedState(navigator)
    val bookOrbitFallbackNow by rememberUpdatedState(bookOrbitFallback)
    val readingThemeNow by rememberUpdatedState(readingTheme)
    var boxInWindow by remember { mutableStateOf(Offset.Zero) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var chromeVisible by remember { mutableStateOf(false) }
    val chromeTransition = remember { MutableTransitionState(false) }
    val chromeDrawn = { chromeTransition.currentState || chromeTransition.targetState || !chromeTransition.isIdle }
    var contentsTab by rememberSaveable { mutableStateOf<ContentsTab?>(null) }
    var contentsPaneBounds by remember { mutableStateOf<ReaderSidePaneBounds?>(null) }
    var searchFor by remember { mutableStateOf<String?>(null) }
    var goToOpening by remember { mutableStateOf<GoToOpening?>(null) }
    var clearingTranslations by remember { mutableStateOf(false) }
    var translationSettingsOpen by remember { mutableStateOf(false) }
    // The voice sheet, opened from the menu when nothing is set up to read
    // with: it saves a voice or the settings, and reading starts from the
    // menu afterwards.
    var readAloudSetup by remember { mutableStateOf(false) }
    var searchHit by remember { mutableStateOf<Locator?>(null) }
    var sheet by remember { mutableStateOf(ReaderSheet.NONE) }
    var advancedOpenedFromMore by remember { mutableStateOf(false) }
    var advancedSelectedSection by rememberSaveable { mutableStateOf(AdvancedSection.TYPOGRAPHY) }
    var advancedOpenNonce by rememberSaveable { mutableIntStateOf(0) }
    val advancedScrollState = rememberScrollState()
    // Which footer slot a long press opened a picker for. Its own state
    // rather than a ReaderSheet: the footer is only ever drawn with the
    // chrome away, so a picker reached from it is not the chrome's
    // sheet and closing it must not bring the chrome back.
    var footerPick by remember { mutableStateOf<FooterPickTarget?>(null) }
    val chromeVisibleNow by rememberUpdatedState(chromeVisible)
    val prefs by prefsFlow.collectAsStateWithLifecycle()
    val keepScreenOn by keepScreenOnFlow.collectAsStateWithLifecycle()
    val scrollMode by scrollModeFlow.collectAsStateWithLifecycle()
    val tapLayout by tapLayoutFlow.collectAsStateWithLifecycle()
    val footerTap by footerTapFlow.collectAsStateWithLifecycle()
    val tapLayoutNow by rememberUpdatedState(tapLayout)
    val pinchToResize by pinchToResizeFlow.collectAsStateWithLifecycle()
    val screenHandling by screenHandlingFlow.collectAsStateWithLifecycle()
    val highlightPalette by highlightPaletteFlow.collectAsStateWithLifecycle()
    val selectionActionLayout by selectionActionLayoutFlow.collectAsStateWithLifecycle()
    // Readium reads vertical text off the book rather than off the
    // reader: it cannot paginate lines that run down the page, so such a
    // book is scrolled whatever the setting says. Everything that asks
    // "is this book scrolled" has to ask it this way, or a vertical book
    // gets tap zones that turn pages it has not got.
    var verticalText by remember { mutableStateOf(false) }
    // A fixed-layout book places everything by absolute coordinates:
    // nothing reflows, so measuring what "fits" means nothing, and the
    // document does not move under the viewport, so a fraction of its
    // length says nothing about where the reader is either. Readium
    // paginates it whatever the scrolling preference says, too.
    val reflowableText = remember(publication) {
        publication.metadata.layout != Layout.FIXED
    }
    val reflowableTextNow by rememberUpdatedState(reflowableText)
    // What an AI translator or speech service is told of where a passage is in the book.
    val bookFacts = remember(publication) { PublicationContext.bookFacts(publication) }
    // The chrome's answer, and the container's, which are not the same
    // one and must not be merged: see [chromeScrolls]/[containerScrolls].
    val effectiveScrolling = chromeScrolls(reflowableText, scrollMode, verticalText)
    val effectiveScrollingNow by rememberUpdatedState(effectiveScrolling)
    // The model asks the same question about the bookmark ribbon, and
    // has to get the same answer: the setting on its own would give a
    // vertical book the paginated test and a fixed-layout one the
    // scrolled test.
    LaunchedEffect(effectiveScrolling) { onScrollingChanged(effectiveScrolling) }
    val pageContainerScrolls = containerScrolls(reflowableText, scrollMode)
    var autoScrollArmed by remember { mutableStateOf(false) }
    var pinnedBookmarkCapturing by remember { mutableStateOf(false) }
    // Paused from the on-page controls. Unlike the chrome, which pauses
    // only while it is up, this holds until the reader presses play.
    var autoScrollPaused by remember { mutableStateOf(false) }
    // Bumped whenever the on-page controls are used, which is what keeps
    // them up for a moment before they fade.
    var autoScrollControlsPoke by remember { mutableIntStateOf(0) }
    var autoScrollControlsLinger by remember { mutableStateOf(false) }
    val columnMode = prefs.columnMode.effectiveFor(widthClass(), foldPosture)

    // This book being read aloud, if it is. The session outlives the
    // screen, so everything here is read back from it rather than kept.
    val readAloudFeature = readAloud?.feature ?: ReadAloudFeature.None
    val audioDocument = rememberAudioDocument(navigator)
    val audio = listening?.audiobook
    val presentation = listening?.player?.presentation
    val audioOnly = presentation?.fullScreen == true
    val listeningNow by rememberUpdatedState(listening != null)
    // Read in translation: the voice says the translated page, which stays translated while it plays.
    val listeningTranslatedNow by rememberUpdatedState(listening?.translated == true)
    val listeningPlaying = listening?.playing == true
    val listeningPlayingNow by rememberUpdatedState(listeningPlaying)
    val focusReadingState by focusReadingStateFlow.collectAsStateWithLifecycle()
    val focusReadingActive = focusReadingState != null
    val focusReadingActiveNow by rememberUpdatedState(focusReadingActive)
    var focusHudVisible by remember { mutableStateOf(false) }
    val onFocusReadingActionNow by rememberUpdatedState(onFocusReadingAction)
    val publicationView = navigator?.publicationViewOrNull
    DisposableEffect(publicationView, focusReadingActive) {
        if (publicationView == null || !focusReadingActive) return@DisposableEffect onDispose {}
        val previous = publicationView.importantForAccessibility
        publicationView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        onDispose { publicationView.importantForAccessibility = previous }
    }
    LaunchedEffect(focusReadingActive) {
        if (!focusReadingActive) focusHudVisible = false
        onFocusReadingActiveChanged(focusReadingActive)
    }
    val readAloudConfigured by readAloudFeature.configured.collectAsStateWithLifecycle()
    val translateReady by translate.ready.collectAsStateWithLifecycle()
    val translateLabel by translate.action.collectAsStateWithLifecycle()
    // When the page last went after the voice. Readium can report a move
    // more than once, and only the first report carries the marker, so
    // the rest are recognised by arriving just after it: taken for the
    // reader's own, they would stop the page following the voice.
    var followedAt by remember { mutableLongStateOf(Long.MIN_VALUE) }
    // The reader moved away while the voice plays on. The page stays
    // where they took it until the sentence being read is on screen
    // again, the voice is paused and played again, the reader comes back
    // to the book from elsewhere (the screen woken, say), or they ask for
    // the voice's page from the player.
    var followDetached by remember { mutableStateOf(false) }
    // The reader asked for the voice's page while a move was still in the
    // air. Kept until the page can go there, rather than dropped with the
    // wait that the move forced.
    var returnRequested by remember { mutableStateOf(false) }
    // The move count when the ask was made, so a late arrival for a move
    // issued earlier is not mistaken for a new reader action.
    var returnRequestedGeneration by remember { mutableIntStateOf(IssuedMoves.NONE) }
    // Moves the app issues on its own: a restore, a reflow put back, the
    // page following the voice. Anything else issued is the reader's.
    var appMoves by remember { mutableIntStateOf(0) }
    var returnRequestedAppMoves by remember { mutableIntStateOf(0) }
    // Whether the voice's sentence is on the page in front while the
    // session is paused: nothing follows then, so the page is the only
    // witness of the reader being away. Null until the page has been asked.
    var pausedShowing by remember { mutableStateOf<Boolean?>(null) }

    // Whether the reader has sent the page anywhere since asking for the
    // voice's page. Counted as the move is issued, because its arrival
    // can be handled after the page queries that would go back over it.
    fun readerMovedSinceAsk(): Boolean =
        moves.generation() - returnRequestedGeneration != appMoves - returnRequestedAppMoves
    fun returnStillWanted(): Boolean = returnRequested && !readerMovedSinceAsk()

    // When the reader's finger last moved the page, so reattaching waits
    // for the gesture to end rather than looking at a page about to move.
    var lastDragAt by remember { mutableLongStateOf(Long.MIN_VALUE) }
    var wasListeningPlaying by remember { mutableStateOf(false) }

    // The activity decides what a keyboard's arrows mean, and the
    // answer depends on whether there is any chrome to move focus
    // around in.
    LaunchedEffect(chromeVisible, focusReadingActive, focusHudVisible, contentsTab) {
        onChromeVisibleChanged(contentsTab != null || (if (focusReadingActive) focusHudVisible else chromeVisible))
    }
    val typographyIsOwn by typographyIsOwnFlow.collectAsStateWithLifecycle()
    val progress by progressFlow.collectAsStateWithLifecycle()
    // How many screenfuls the resource on screen has, and which one is
    // being read. Measured from the laid-out page rather than derived
    // from the book, so it is display only: nothing here is saved,
    // synced, or counted as reading. See [SectionScreenProgress].
    var sectionScreens by remember { mutableStateOf<SectionScreens?>(null) }
    // Which resource the figure above belongs to, so that moving into
    // another one takes it off rather than letting it stand.
    var measuredHref by remember { mutableStateOf<String?>(null) }
    // What the measured resources so far say about the length of the
    // whole book. See [BookScreenEstimate].
    var bookScreens by remember { mutableStateOf(BookScreenEstimate()) }
    // Which shape those measurements were taken at. Anything that
    // rebuilds the page — a typography change, a rotation, a resize —
    // moves it on, and the samples taken at the old shape are about a
    // book with different pages. It is carried through the measurement
    // rather than used to clear the estimate outright, so a reading
    // that was already in the air when the page was rebuilt is refused
    // instead of filed against the new shape.
    var layoutGeneration by remember { mutableIntStateOf(0) }
    val jumpBack by jumpBackFlow.collectAsStateWithLifecycle()
    var openingAudioPending by rememberSyncedAudioOpening(
        restoreTarget?.takeIf { it == onBookSyncAction.syncedOpening || bookOrbitFallback != null },
        audio, moves.generation() - appMoves,
    )
    // A live full-screen player normally replaces the navigator. Keep the page until
    // the opening (including any BookOrbit decision) has had a chance to seek.
    val liveOpening = openingAudioPending?.takeIf {
        (onBookSyncAction.syncedOpening != null || bookOrbitFallback != null) &&
            it.waitsForLivePlayback(audio, readAloud?.listeningRequest)
    }
    val catchUp by catchUpFlow.collectAsStateWithLifecycle()
    val continuation by continuationFlow.collectAsStateWithLifecycle()
    val annotations by annotationsFlow.collectAsStateWithLifecycle()
    val searchState by searchFlow.collectAsStateWithLifecycle()
    val bookmarked by bookmarkedFlow.collectAsStateWithLifecycle()
    val dictionary by dictionaryFlow.collectAsStateWithLifecycle()
    val footnote by footnoteFlow.collectAsStateWithLifecycle()
    val syncable by syncableFlow.collectAsStateWithLifecycle()

    /*
     * Where the last touch landed, so a note can be shown beside the marker
     * that raised it.
     *
     * Readium reports no point for a tap on a footnote: the moment it
     * recognises a link it stops forwarding the gesture and starts resolving
     * the note. The touch is therefore caught here on the way down, on the
     * initial pass and without consuming anything, which leaves the web view
     * and the tap zones seeing exactly what they saw before.
     */
    var lastTouchX by remember { mutableStateOf<Float?>(null) }
    var lastTouchY by remember { mutableStateOf<Float?>(null) }
    var fingerDown by remember { mutableStateOf(false) }
    /*
     * The pinch on the page, and what it is landing on.
     *
     * Nothing here is committed while the fingers move. The size the
     * gesture is heading for is drawn over the page as a preview and
     * written once, on the lift, because every intermediate value would
     * be a reflow and an anchor-and-restore of a book the reader is
     * holding still — the same reason the Size slider commits on
     * `onValueChangeFinished` and not on every notch. See
     * `docs/adr/0022-pinch-on-the-page.md`.
     *
     * [pinchStart] and [pinchSettledAt] are held as state objects rather
     * than through `by`, because the tap zones read them from a lambda
     * that outlives every recomposition.
     */
    val pinchStart = remember { mutableStateOf<PinchStart?>(null) }
    val pinchSettledAt = remember { mutableLongStateOf(0L) }
    var pinchTarget by remember { mutableStateOf<Double?>(null) }
    var pinchRefused by remember { mutableStateOf(false) }
    // Two fingers down on a page the document has not answered for yet.
    // Consumed, so nothing else acts on the touch, but committing
    // nothing, because what the gesture means is not settled (ADR 22).
    var pinchHeld by remember { mutableStateOf(false) }
    // Off on electronic paper, whatever the setting says. The size
    // itself commits once on lift, but the way a reader lands on one is
    // by watching the preview pill grow as the fingers move, and a small
    // region redrawn many times a second is what such a panel is worst
    // at. A pinch without a usable preview is aiming blind, and every
    // attempt costs a full-page reflow to see. Read from [LocalEInk] and
    // not from `isEInkDevice()`, so that the reader who is on a panel we
    // failed to recognise, or not on one we wrongly did, gets the
    // gesture back by setting E-ink mode themselves. That is the only
    // reason the mode keeps a manual override (ADR 22).
    val eInk = LocalEInk.current
    val eInkNow by rememberUpdatedState(eInk)
    val pinchToResizeNow by rememberUpdatedState(pinchToResize && !eInk && contentsTab == null)
    val fontSizeNow by rememberUpdatedState(prefs.fontSize)
    val setFontSizeNow by rememberUpdatedState(onPrefsAction.setFontSize)
    val touch = remember { TouchProbe() }
    val activeBrightnessSlot = brightnessSlotFor(readingTheme)
    var brightnessPreview by remember { mutableStateOf<BrightnessPreview?>(null) }
    var brightnessSwiping by remember { mutableStateOf(false) }
    val activeBrightness = rememberActiveBrightness(
        prefs = prefs,
        readingTheme = readingTheme,
        eInk = eInk,
        brightnessSwiping = brightnessSwiping,
        onExpireBrightnessIfNeeded = onPrefsAction.expireBrightnessIfNeeded,
    )
    LaunchedEffect(activeBrightnessSlot) { brightnessPreview = null }
    val edgeBrightnessNow by rememberUpdatedState(screenHandling.edgeBrightness)
    val brightnessNow by rememberUpdatedState(activeBrightness)
    val brightnessSlotNow by rememberUpdatedState(activeBrightnessSlot)
    val commitBrightnessNow by rememberUpdatedState(onPrefsAction.commitBrightness)
    // The pointer loop runs in a restricted suspension scope, so taking
    // the brightness from the finger to the screen happens here.
    suspend fun settleBrightness(slot: BrightnessSlot, target: Float) {
        commitBrightnessNow(slot, target)
        withTimeoutOrNull(BRIGHTNESS_SETTLE_MS) {
            snapshotFlow { brightnessSlotNow != slot || brightnessNow == target }.first { it }
        }
        if (brightnessPreview == BrightnessPreview(slot, target)) brightnessPreview = null
    }
    val systemGestures = WindowInsets.systemGestures
    var viewedImage by remember { mutableStateOf<ViewedImage?>(null) }
    // True from the moment a picture is claimed to the moment it is on
    // screen. The bytes take a read of an archive entry to arrive, and
    // the fingers have usually left by then: without this the book turns
    // or scrolls on in the gap before the overlay covers it.
    var openingImage by remember { mutableStateOf(false) }
    // The tracker below outlives every recomposition, so it cannot read
    // `footnote` directly — it would keep seeing whatever was true when it
    // started. This gives it a window onto the current value.
    val noteShowing by rememberUpdatedState(footnote != null)
    var selection by remember { mutableStateOf<ActiveSelection?>(null) }
    var extending by remember { mutableStateOf<SelectionExtension?>(null) }
    var extensionAtTop by remember(extending) { mutableStateOf(false) }
    var anchorVisible by remember { mutableStateOf(true) }
    var extensionEnd by remember { mutableStateOf<RectF?>(null) }
    var automaticSelection by remember { mutableStateOf<ActiveSelection?>(null) }
    var retainedDictionarySelection by remember { mutableStateOf<DictionarySelection?>(null) }
    val lookupGesture = remember(navigator) { SelectionLookupGesture() }
    // A long press waiting for its finger to lift before it looks up, so
    // the reader can drag the selection over a phrase first.
    var pendingLookup by remember { mutableStateOf<PendingLookup?>(null) }
    // The settled selection drives the action bar, but it intentionally
    // waits for the WebView's reports to quiet down. Gesture arbitration
    // cannot wait: a handle can start moving during that window.
    var selectionActive by remember { mutableStateOf(false) }
    // A tapped mark has no platform selection. A late CLEARED from the
    // web view must not dismiss the controls we just opened for it.
    var tappedSelection by remember { mutableStateOf<ActiveSelection?>(null) }
    // When the popup for it opened, so the locator collector below can
    // tell Readium's trailing scroll debounce (ADR 6: up to a hundred
    // milliseconds of stillness before it lands) from the reader
    // scrolling again with the popup already open.
    var tappedAt by remember { mutableStateOf(0L) }
    val annotationsNow by rememberUpdatedState(annotations)
    var noteFor by remember { mutableStateOf<ActiveSelection?>(null) }
    var bookNoteEditor by remember { mutableStateOf<BookNoteEditor?>(null) }
    var defineWord by remember { mutableStateOf<DefinitionQuery?>(null) }
    var vocabularySource by remember { mutableStateOf<Pair<DefinitionQuery, VocabularyOccurrence>?>(null) }
    var dictionaryTranslation by remember { mutableStateOf<DefinitionQuery?>(null) }
    var translatePassage by remember { mutableStateOf<ActiveSelection?>(null) }
    // The page translated sentence by sentence, while it is; see [TranslatedPages].
    var pageTranslation by remember { mutableStateOf<PageTranslation<Locator>?>(null) }
    // A stopped run, until the book's words are back: a selection made meanwhile still shows its translations.
    var restoringPageTranslation by remember { mutableStateOf<PageTranslation<Locator>?>(null) }
    // Up on every start and stop, so a start that waited across another gives way to it.
    val pageTranslationStarts = remember { AtomicInteger() }
    // Up from the start of a run until the page shows the book's own
    // words again: positions saved meanwhile carry none of the page's.
    var pageTranslated by remember { mutableStateOf(false) }
    // Counts the times [pageTranslated] turned, so a place measured across a turn is known.
    var pageTranslatedTurns by remember { mutableIntStateOf(0) }
    // Read again when a selection action runs: it was built for one rendition and must not act in another.
    fun translationNow() = highlightTranslation(editionLanguage, (pageTranslation ?: restoringPageTranslation)?.translator?.target)
    val translation = translationNow()
    val decorations = remember(annotations, translation) { annotations.toDecorations(translation) }
    val translatedRewrites = remember { MutableStateFlow(0) }
    val translatedViews = remember { Collections.newSetFromMap(WeakHashMap<WebView, Boolean>()) }
    val view = LocalView.current
    val context = LocalContext.current
    val vocabulary = context.container.vocabulary
    val vocabularyBookId = bookUrl ?: readAloud?.bookId.orEmpty()
    val vocabularyPrefs = context.container.appSettings
    val autoSaveVocabularyNow by remember(vocabularyPrefs) {
        vocabularyPrefs.settings.map { it.vocabularyAutoSave }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    val saveVocabularyContextNow by remember(vocabularyPrefs) {
        vocabularyPrefs.settings.map { it.vocabularySaveContext }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = true)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // The device's languages may have been downloaded while the reader was away.
    LaunchedEffect(translate, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { translate.refresh() }
    }
    val effectScope = rememberCoroutineScope()
    var pendingPositionEvent by remember { mutableStateOf<NavigatorPositionEvent?>(null) }
    var pendingPositionEventAt by remember { mutableLongStateOf(0L) }
    var capturedPosition by remember(navigator) { mutableStateOf<Locator?>(null) }
    var observedPosition by remember(navigator) { mutableStateOf<Locator?>(null) }
    var captureInFlight by remember(navigator) { mutableIntStateOf(0) }
    var pendingReaderTurn by remember { mutableStateOf<PendingReaderTurn?>(null) }
    var pendingCurlTurn by remember { mutableStateOf<TentativeReaderTurn?>(null) }
    // A scroll the poll has held but nobody has reported to the view
    // model yet. Only this, not any held place, makes the toolbar's
    // refresh the reader's movement: a held jump is not reading on.
    var scrollHeldUnreported by remember { mutableStateOf(false) }

    val peekReturn = remember { PeekReturnWindow() }

    fun markPendingPositionEvent(event: NavigatorPositionEvent) {
        peekReturn.clear()
        peekReturn.navigationStarted(event)
        // The returning phase and its settling window cover zero or more emissions.
        pendingPositionEvent = event.takeUnless { it == NavigatorPositionEvent.PEEK_RETURN }
        pendingPositionEventAt = SystemClock.elapsedRealtime()
    }

    suspend fun awaitPositionCapture(nav: EpubNavigatorFragment): Boolean {
        val captured = withTimeoutOrNull(POSITION_CAPTURE_WAIT_MS) {
            snapshotFlow {
                capturedPosition.takeIf { it != null && it == observedPosition && captureInFlight == 0 }
            }.first { it != null }
        } ?: return false
        return navigatorNow === nav && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            nav.currentLocator.value == captured && observedPosition == captured
    }

    fun scrollOffset(nav: EpubNavigatorFragment, web: WebView?): Int? =
        web?.let { if (nav.settings.value.verticalText) it.scrollX else it.scrollY }

    fun pinnedBookmarkOriginSnapshot(nav: EpubNavigatorFragment): PinnedBookmarkOriginSnapshot {
        val web = nav.publicationViewOrNull?.let(::visibleWebView)
        return PinnedBookmarkOriginSnapshot(
            nativeLocator = nav.currentLocator.value,
            observedLocator = observedPosition,
            layoutGeneration = layoutGeneration,
            moveGeneration = moves.readerNavigationGeneration(),
            dragAt = lastDragAt,
            webView = web,
            webUrl = web?.url,
            scrollOffset = scrollOffset(nav, web),
        )
    }

    // A move to the place already on screen is never reported, so its
    // marker can outlive it: past the time a move gets to land, the
    // page scrolling is the reader again.
    fun pageMovingForReader(): Boolean {
        val now = SystemClock.elapsedRealtime()
        return companion?.peek?.value?.let {
            it.phase == SourcePeek.Phase.RETURNING || it.returnOutstanding
        } == true || peekReturn.settling(now, navigationGeneration = moves.readerNavigationGeneration()) ||
            (pendingPositionEvent?.persists == false && now - pendingPositionEventAt < IssuedMoves.SETTLE_TIMEOUT_MS)
    }

    // Closed while the book is still being reopened. One per navigator,
    // because a column or scroll mode change builds a new one and it
    // restores again. See OpeningRestoration.
    val gate = remember(navigator) {
        OpeningRestoration(
            target = restoreTarget?.restorePoint(exact = ExactLocatorAnchor.isExact(restoreTarget)),
            timeoutMs = OpeningRestoration.DEFAULT_TIMEOUT_MS,
        )
    }
    val gateOpenedAt = remember(navigator) { SystemClock.elapsedRealtime() }

    // The Readium locator behind the gate's current target. The gate
    // speaks in RestorePoints, which carry no text anchor, so confirming
    // arrival at an exact target needs the locator itself — and once a
    // navigation has retargeted the gate that is the destination, not
    // the one the book opened on.
    var gateAnchor by remember(navigator) { mutableStateOf(restoreTarget) }

    suspend fun verifyOpeningTarget(nav: EpubNavigatorFragment, locator: Locator): Boolean {
        if (bookOrbitFallback == null) return ExactLocatorAnchor.verify(nav, locator)
        return showsExactPlace(nav, locator)
    }

    // Point the gate at somewhere the reader is being sent, without
    // releasing it and without moving its deadline. One function so the
    // anchor and the gate's target cannot drift apart.
    fun retargetGate(locator: Locator) {
        gateAnchor = locator
        gate.onNavigationIssued(locator.restorePoint(exact = ExactLocatorAnchor.isExact(locator)))
    }

    // The deadline runs on a clock rather than on emissions: a navigator
    // that falls silent while gated would otherwise never be released,
    // and a reading session would quietly stop being saved.
    LaunchedEffect(navigator) {
        delay(OpeningRestoration.DEFAULT_TIMEOUT_MS)
        gate.onDeadline()
    }

    // Open for as long as the page is being rebuilt underneath the reader.
    // See ReflowScope: a locator nobody has claimed while this is open is the
    // layout moving, not the reader.
    // A WebView query on a discarded navigator may never return. It must
    // not hold the next navigator's reflow lock after leaving Listen only.
    val reflow = remember(navigator) { ReflowScope() }

    // Which of Readium's four stylesheets this book will be rendered
    // with, and so which of the fine typography settings it can honour.
    //
    // Worked out from the publication rather than from the navigator's
    // resolved settings, which is what lets it exist before the
    // navigator does: the preferences below need it to decide whether
    // advanced styles have to go on, and classifying late would mean
    // opening the book one way and correcting it a moment later — a
    // reflow, and the reading position moving while the reader watches.
    // It also means there is no window, while a fragment is being built
    // or replaced, in which the answer is unknown.
    val readingCss = remember(publication) {
        readingCssFor(
            reflowable = reflowableText,
            language = publication.metadata.language?.code,
            metadataRtl = when (publication.metadata.readingProgression) {
                PublicationReadingProgression.RTL -> true
                PublicationReadingProgression.LTR -> false
                null -> null
            },
        )
    }

    // The place the reader was at when a run of preference changes began.
    // A restore that lands slightly off must not become the anchor of the
    // next change, or each nudge of a slider walks the position a little
    // further from the page being read; the anchor is held until the
    // reader actually moves, and every reflow restores to the same spot.
    var reflowAnchor by remember(navigator) { mutableStateOf<Locator?>(null) }

    // The place a scrolled book was last measured at, kept for the
    // moment the reader leaves. Everything that measures one and
    // everything that supersedes one goes through here; see [HeldPlace].
    val heldPlace = remember { HeldPlace() }
    val scrollMovement = remember { ScrollMovement() }
    var cachedBookOrbitCfi by remember(openedBookOrbit) {
        mutableStateOf<BookOrbitLocalCandidate?>(null)
    }

    suspend fun capture(nav: EpubNavigatorFragment, locator: Locator): Locator {
        val turns = pageTranslatedTurns
        val translated = pageTranslated
        val captured = onProgressAction.prepareLocator(ExactLocatorAnchor.capture(nav, locator))
        // Taken on a translated page, or across a switch: its words may be the translation's (ADR 45).
        return settleCapture(captured, turns, translated, pageTranslatedTurns, pageTranslated)
    }

    /**
     * [locator] carrying the first visible words, or null when the capture
     * itself failed — the answer a tapped link needs, where a stale
     * locator must never be passed off as the passage the reader tapped.
     * A page that is translated, or that switched translation under the
     * capture, is coarsened rather than failed: the place is real, only
     * its words are not the book's (ADR 45).
     */
    suspend fun captureExactly(nav: EpubNavigatorFragment, locator: Locator): Locator? {
        val turns = pageTranslatedTurns
        val translated = pageTranslated
        val captured = ExactLocatorAnchor.captureExactly(nav, locator) ?: return null
        return settleCapture(
            onProgressAction.prepareLocator(captured),
            turns,
            translated,
            pageTranslatedTurns,
            pageTranslated,
        )
    }

    fun publishUnverified(locator: Locator, event: NavigatorPositionEvent) {
        cachedBookOrbitCfi = null
        // The words on a translated page are not the book's (ADR 45).
        onLocatorChanged(if (pageTranslated) ExactLocatorAnchor.coarse(locator) else locator, event)
    }

    suspend fun candidateFor(
        nav: EpubNavigatorFragment,
        locator: Locator,
        expectedNative: Locator? = null,
    ): BookOrbitLocalCandidate? {
        // BookOrbit is only told a place it can find in the book's own text.
        if (pageTranslated || alternateLanguage) return null
        val turns = pageTranslatedTurns
        // Asked again while the page may be turning to its translation, and taken only if it never did.
        fun untranslated() = !pageTranslated && turns == pageTranslatedTurns
        val opened = openedBookOrbit ?: return null
        suspend fun attempt(): BookOrbitViewportCfi.Candidate? = try {
            BookOrbitViewportCfi.capture(
                navigator = nav,
                opened = opened,
                layoutGeneration = { layoutGeneration },
                isReflowing = { reflow.active },
                isCurrent = { navigatorNow === nav },
                checkContext = checkBookOrbitContext,
                originalDocument = originalBookOrbitDocument,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: IOException) {
            Log.w("bookorbit-position", "Could not verify the current viewport CFI", error)
            null
        } catch (error: BookOrbitEpubPackage.ParseException) {
            Log.w("bookorbit-position", "Could not resolve the original EPUB resource", error)
            null
        }
        val anchor = ExactLocatorAnchor.anchorIn(locator) ?: return null
        // A turn into the next chapter is published while the pager is
        // still sliding to its WebView: the first page of a chapter can
        // answer with nothing, or with the page being left. It is asked
        // again once the page has had a moment to arrive, for as long as
        // the navigator is still on the place that was published.
        val candidate = BookOrbitViewportCfi.firstMatching(
            attempts = if (expectedNative == null) 1 else CFI_CAPTURE_ATTEMPTS,
            retryDelayMs = CFI_CAPTURE_RETRY_MS,
            stillWanted = { untranslated() && (expectedNative == null || nav.currentLocator.value == expectedNative) },
            capture = { attempt() },
            matches = { it.href == locator.href.toString() && BookOrbitViewportCfi.startsAt(it, anchor) },
        )
        return candidate?.takeIf { untranslated() }?.let {
            BookOrbitLocalCandidate(
                opened.context, it.href, locator.toJSON().toString(), it.raw,
            )
        }
    }

    fun currentAudio() = readAloudFeature.session.value?.takeIf { it.bookId == readAloud?.bookId }?.audiobook

    fun prepareSyncedMove() {
        returnRequested = false
        if (listeningPlayingNow) followDetached = true
    }

    fun syncedLocator(nav: EpubNavigatorFragment) = moves.syncedLocator({ lastDragAt }) {
        nav.currentLocator.value.takeIf { navigatorNow === nav }
    }

    suspend fun AudioPlayback.followArrival(nav: EpubNavigatorFragment, target: Locator) {
        followSyncedViewport(
            target = target,
            currentLocator = syncedLocator(nav),
            pageTranslated = { pageTranslated },
            currentAudio = ::currentAudio,
            showsTarget = { showsSyncedPlace(nav, target, effectiveScrollingNow) },
            measure = { audioDocument?.viewport(false) },
        )
    }

    suspend fun publishCaptured(
        nav: EpubNavigatorFragment,
        locator: Locator,
        event: NavigatorPositionEvent,
        expectedNative: Locator? = null,
        stillWanted: () -> Boolean = { true },
    ): Boolean {
        val paused = readAloudFeature.session.value?.takeIf {
            it.bookId == readAloud?.bookId && !it.playing && event.retargetsNarration
        }?.audiobook?.takeIf { it.recording.source == RecordingSource.EMBEDDED }
        val revision = paused?.pausedMoveRevision
        val candidate = if (event.persists) candidateFor(nav, locator, expectedNative) else null
        val viewport = if (paused != null && !pageTranslated) audioDocument?.viewport(false) else null
        if (!stillWanted()) return false
        val current = readAloudFeature.session.value
        if (paused != null && paused.pausedMoveRevision == revision && current?.audiobook === paused && !current.playing) {
            when {
                pageTranslated -> paused.clearPausedTarget()
                viewport != null -> paused.movedWhilePaused(viewport.href, viewport.rawFirst, viewport.rawLast)
                // A page without text, an illustration say, places itself only as its chapter's first page.
                locator.locations.progression == 0.0 -> paused.movedWhilePaused(locator.href.toString(), -1, -1)
            }
        }
        if (candidate != null) {
            cachedBookOrbitCfi = candidate
            onVerifiedLocatorChanged(
                locator,
                event,
                candidate,
            )
        } else {
            publishUnverified(locator, event)
        }
        return true
    }

    /**
     * Where a scrolled chapter has got to, as a locator worth saving.
     *
     * Readium's own answer names a place — a selector and the words at
     * the top of the screen — but no distance: `findFirstVisibleLocator`
     * carries neither a progression nor a position, and everything
     * downstream reads a locator without one as the start of its
     * resource. So the distance is measured here, in the terms
     * `ScrollProgression` explains, and a place that cannot be given one
     * is not saved at all: a tick's delay costs the reader a line, a
     * number that is wrong costs them the chapter.
     *
     * The distance and the anchor are asked for back to back, because
     * those are the two that have to agree; the answer Readium gives
     * first is only used for the resource it names, which is the one
     * actually on screen and may be ahead of the one it has published.
     * Everything the navigator last published is dropped rather than
     * carried: its position and its words belong to wherever it last
     * stopped, and the capture is about to supply the ones true now.
     *
     * Every step is a question put to the document, and the reader may
     * have left the chapter while it was answering. A place dropped
     * costs a tick and no more; a place kept would file the old
     * chapter's as the reader's place in the new one. A page being
     * rebuilt is not a page the reader has moved through at all, so the
     * question is not put to it while a reflow is open.
     */
    suspend fun scrolledPlace(nav: EpubNavigatorFragment): Locator? {
        if (!reflowableText || reflow.active) return null
        val native = nav.currentLocator.value
        val asking = native.href
        val displayed = try {
            nav.firstVisibleElementLocator()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return null
        val progression = ScrollProgression
            .of(nav, vertical = nav.settings.value.verticalText)
            ?: return null
        val measured = scrolledLocator(displayed, progression)
        val captured = capture(nav, measured)
        if (captured.href != asking || nav.currentLocator.value.href != asking) return null
        // The capture reaches into the document too, and swallows its
        // own failures to do it. Cancellation is not a failure to
        // swallow: a place written down after the loop that asked for it
        // has gone is a place nobody is standing in.
        currentCoroutineContext().ensureActive()
        return captured
    }

    /*
     * The place a scrolled page has reached, published only when the
     * reader is known to have scrolled there. The chrome asks as it
     * arrives, and the chapter steps and Go to ask before counting.
     */
    val holdReaderScrolledPlace: suspend () -> Unit = hold@{
        if (!effectiveScrollingNow) return@hold
        val nav = navigatorNow ?: return@hold
        // A page nobody has scrolled since it was last placed is
        // already where the view model thinks: answering it as
        // movement would read on past a place the reader was
        // only sent to, and accept a BookOrbit opening unread.
        val offset = scrollOffset(nav, nav.publicationViewOrNull?.let(::visibleWebView))
        // Nor while the page is still being moved for them.
        fun movingForReader() = gate.isGated || pageMovingForReader()
        if (movingForReader()) return@hold
        if (!scrollHeldUnreported && !scrollMovement.readerScrolledTo(offset)) return@hold
        // Held and published through the one path the scroll
        // loop uses, or a measurement the loop is still carrying
        // would come back at pause and walk the reader
        // backwards over the place this just published.
        val since = heldPlace.mark()
        val captured = scrolledPlace(nav)
        if (movingForReader()) return@hold
        // The loop may have held its own capture while this one was
        // being answered, refusing this one without reporting its own.
        // That place is just as fresh, so it is the one to publish.
        val place = when {
            captured != null && heldPlace.hold(captured, since) -> captured
            scrollHeldUnreported -> heldPlace.current()
            else -> null
        } ?: return@hold
        scrollHeldUnreported = false
        publishCaptured(nav, place, NavigatorPositionEvent.READER_MOVEMENT)
    }

    onProgressAction.prepareCatchUp = {
        if (!effectiveScrolling) {
            true
        } else {
            navigatorNow?.let { nav ->
                val since = heldPlace.mark()
                scrolledPlace(nav)?.let {
                    if (!heldPlace.hold(it, since)) return@let false
                    publishCaptured(nav, it, NavigatorPositionEvent.LOCAL_JUMP)
                    true
                } ?: false
            } ?: false
        }
    }

    onBookSyncAction.registerCapture(onProgressAction.prepareCatchUp)

    suspend fun settleLayout() {
        withFrameNanos { }
        withFrameNanos { }
    }

    // Returns once the reader's finger has been still for a moment, no
    // issued move is in the air, and the page has stopped: the same web
    // view, scrolled the same, in the same place on screen, on two looks
    // in a row. A fling and a swipe animation both keep it waiting.
    suspend fun awaitPageAtRest(
        nav: EpubNavigatorFragment,
        shouldContinue: () -> Boolean = { true },
    ): Boolean {
        val origin = IntArray(2)
        var last: List<Int>? = null
        while (shouldContinue()) {
            delay(PAGE_REST_POLL_MS)
            if (!shouldContinue()) return false
            val now = SystemClock.elapsedRealtime()
            val web = nav.publicationViewOrNull?.let(::visibleWebView)
            val here = web?.let {
                it.getLocationOnScreen(origin)
                listOf(System.identityHashCode(it), it.scrollX, it.scrollY, origin[0], origin[1])
            }
            val fingerStill = lastDragAt == Long.MIN_VALUE || now - lastDragAt >= DRAG_QUIET_MS
            if (fingerStill && moves.mark(now) != IssuedMoves.NONE && here != null && here == last) return true
            last = here
        }
        return false
    }

    // Waits for the WebView to finish reflowing after a preference lands.
    // Readium applies preferences as CSS inside the WebView on its own
    // schedule, so counting frames of the Compose clock says nothing
    // about it: the page keeps changing size while text is still moving.
    // Wait first for the layout to differ from what it was — bounded,
    // because a colour-only change never reflows at all — and then for
    // two consecutive readings to agree.
    suspend fun awaitReflowSettled(nav: EpubNavigatorFragment, before: String?) {
        var last = before
        var changed = before == null
        repeat(REFLOW_SETTLE_POLLS) { poll ->
            settleLayout()
            val now = ExactLocatorAnchor.layoutSignature(nav) ?: return
            if (!changed && now == last) {
                if (poll >= REFLOW_START_POLLS) return
            } else if (changed && now == last) {
                return
            } else {
                changed = true
                last = now
            }
        }
    }

    // A move of the app's own, marked so its arrival is told apart from
    // the reader's; false when the navigator would not go.
    suspend fun go(nav: EpubNavigatorFragment, locator: Locator, event: NavigatorPositionEvent): Boolean {
        retargetGate(locator)
        markPendingPositionEvent(event)
        if (!event.localJump) appMoves++
        val token = moves.issue(
            from = nav.currentLocator.value.restorePoint(),
            to = locator.destination(),
            nowMs = SystemClock.elapsedRealtime(),
        )
        val went = nav.goIfShown(locator)
        if (!went) {
            moves.cancel(token)
            pendingPositionEvent = null
        } else {
            moves.readerNavigated()
        }
        return went
    }

    suspend fun navigate(
        nav: EpubNavigatorFragment,
        locator: Locator,
        event: NavigatorPositionEvent,
        verify: Boolean = false,
    ): Locator? {
        // If the book is still opening, this supersedes the restoration
        // — but only once the reader is actually there. The go below is
        // asynchronous and the marker set with it is single use, so an
        // emission still in flight from the pre-restore position would
        // otherwise take that marker and be saved as the move.
        val went = go(nav, locator, event)
        if (!verify || !ExactLocatorAnchor.isExact(locator)) return locator.takeIf { went }
        val generation = moves.generation()
        // The go above is carried out by a script the WebView runs when
        // it gets to it; asking too early answers for the page it is
        // still leaving. Look a few times before declaring it missed.
        repeat(VERIFY_ATTEMPTS) {
            settleLayout()
            val verified = ExactLocatorAnchor.verify(nav, locator)
            if (moves.generation() != generation) return null
            if (verified) return locator
        }
        // The quote did not land. The chapter it named is still the best
        // thing known about where the reader was: falling straight to a
        // whole-book fraction can move them to a different chapter
        // entirely, because that fraction may have been computed by the
        // other client, which does not compute it the same way.
        if (bookOrbitFallbackNow != null) onBookOrbitOpeningFailed()
        val fallback = onProgressAction.resourceTargetFor(locator)
            ?: locator.locations.totalProgression
                ?.takeIf(ResourceAnchor::isFraction)
                ?.let(onProgressAction.locatorAtOrBeforeProgression)
            ?: return null
        retargetGate(fallback)
        markPendingPositionEvent(event)
        appMoves++
        val fallbackToken = moves.issue(
            from = nav.currentLocator.value.restorePoint(),
            to = fallback.destination(),
            nowMs = SystemClock.elapsedRealtime(),
        )
        val sent = nav.goIfShown(fallback)
        if (!sent) {
            moves.cancel(fallbackToken)
            pendingPositionEvent = null
        } else {
            moves.readerNavigated()
        }
        onProgressAction.onApproximateResume()
        return fallback.takeIf { sent }
    }

    // Puts the reader back where a reflow found them. A restore to the
    // place already on screen is never reported, so the marker it arms
    // would be left for the reader's next page turn, which would then
    // be taken for the reflow and not saved. Anything reported before
    // the scope closes is a reflow whether or not it claims the marker.
    suspend fun restoreAfterReflow(nav: EpubNavigatorFragment, anchor: Locator) {
        navigate(nav, anchor, NavigatorPositionEvent.PREFERENCE_REFLOW, verify = true)
        settleLayout()
        if (pendingPositionEvent == NavigatorPositionEvent.PREFERENCE_REFLOW) pendingPositionEvent = null
    }

    suspend fun openingExactAnchorArrived(nav: EpubNavigatorFragment, locator: Locator): Boolean {
        val elapsedMs = SystemClock.elapsedRealtime() - gateOpenedAt
        val budgetMs = OpeningRestoration.exactOpenVerifyBudgetMs(elapsedMs)
        // A budget already spent still buys one look. Two frames cost
        // nothing against the gate's remaining second, and degrading the
        // reader to an approximate page without ever asking whether the
        // exact one was there would be worse than the single attempt
        // this replaced.
        if (budgetMs <= 0L) {
            settleLayout()
            return verifyOpeningTarget(nav, locator)
        }
        // This is the same asynchronous WebView race as navigate(), but
        // a cold open is the slowest layout the reader asks for. Poll
        // for a bounded stretch before degrading to the approximate
        // locator. The budget helper keeps this below the opening
        // gate's fail-open deadline: with the current constants it caps
        // polling at 3000ms and never past 4000ms from gate creation,
        // leaving at least 1000ms of the 5000ms gate for the fallback
        // navigation to be issued while the gate is still closed.
        return withTimeoutOrNull(budgetMs) {
            do {
                settleLayout()
            } while (!verifyOpeningTarget(nav, locator))
            true
        } == true
    }

    fun navigateLater(
        locator: Locator,
        event: NavigatorPositionEvent,
        verify: Boolean = false,
    ) {
        val nav = navigatorNow ?: return
        effectScope.launch { navigate(nav, locator, event, verify) }
    }

    val pageCurlSupportedOnDevice = remember {
        isPageCurlSupportedOnDevice(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            brand = Build.BRAND.orEmpty(),
            model = Build.MODEL.orEmpty(),
            device = Build.DEVICE.orEmpty(),
        )
    }
    var showingEnd by remember { mutableStateOf(false) }
    chromeTransition.targetState = chromeVisible && !showingEnd && !focusReadingActive
    val showingEndNow by rememberUpdatedState(showingEnd)
    var endpaperRtl by remember { mutableStateOf(false) }
    val pageTurnEffect = remember { PageTurnEffectState(effectScope) }
    val viewedImageNow by rememberUpdatedState(viewedImage)
    val openingImageNow by rememberUpdatedState(openingImage)
    // Two things overrule the reader's choice here, and only here, so
    // that every motion a turn can make reads one answer: the tap, the
    // volume key, the drag claim, the glide a scrolled book makes and
    // the endpaper all ask this lambda. Taps and drags reading the same
    // style is what stops the two ways of turning a page disagreeing
    // about which drags are Readium's.
    //
    // Electronic paper is the first: a snapshot dragged across such a
    // screen arrives as a trail of half-erased pages, so the instant
    // jump is what the panel wants anyway. The second is a reader who
    // turned animations off in Android, which Liseur should not make
    // them say a second time in its own settings (#201).
    //
    // The curl a drag draws is refused on e-paper separately, since NONE
    // cannot say why it is set, and the two reasons want different
    // answers: a page following a thumb is the thumb moving, which a
    // reader who removed animations never asked to stop.
    val motionRemoved = rememberMotionRemoved()
    val motionRemovedNow by rememberUpdatedState(motionRemoved)
    val contentsPaneOpenNow by rememberUpdatedState(contentsTab != null)
    val sidePaneMetrics = resolveReaderSidePane(windowWidth().value, foldPosture, LocalDensity.current.density)
    val contentsPaneBoundsNow by rememberUpdatedState(contentsPaneBounds)
    fun onUserTurn() {
        if (sourceReturnBlocksReaderInput(companion?.peek?.value)) return
        companion?.onUserTurn?.invoke()
    }

    val turnStyle: () -> PageTurnStyle = {
        pageTurnStyleOnScreen(
            chosen = prefsFlow.value.pageTurnStyle,
            eInk = eInkNow,
            motionRemoved = motionRemovedNow,
        )
    }
    val pageTurner = remember {
        PageTurner(
            effect = pageTurnEffect,
            style = turnStyle,
            isEffectSuppressed = chromeDrawn,
            // Vertical text is scrolled whatever the setting says, so
            // this is the derived answer and not the preference: a
            // sideways-scrolled book asked to turn a page would be asked
            // for a page it has not got.
            isScrolling = { effectiveScrollingNow },
            isVerticalText = { navigatorNow?.settings?.value?.verticalText == true },
            showingEnd = { showingEndNow },
            // A picture over the page takes the book out of reach of
            // every way of turning it, keys and volume included.
            isSuspended = {
                viewedImageNow != null || openingImageNow || contentsPaneOpenNow ||
                    sourceReturnBlocksReaderInput(companion?.peek?.value)
            },
            onReachedEnd = {
                endpaperRtl = navigatorNow?.overflow?.value?.readingProgression ==
                    ReadingProgression.RTL
                showingEnd = true
                chromeVisible = false
                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            },
            onLeaveEnd = {
                showingEnd = false
                onLeftEndpaper()
            },
            onMoveIssued = { from, to, type ->
                // A turn of the reader's own, even one just after the
                // page followed the voice, is theirs: its arrival must
                // not be taken for following, so that the page stops
                // following the voice and the move is saved once the
                // voice is paused.
                followedAt = Long.MIN_VALUE
                if (type == PageTurnMoveType.READER) moves.readerNavigated()
                val markerAt = if (type == PageTurnMoveType.READER) {
                    pendingPositionEvent = positionEventAfterReaderMovement(pendingPositionEvent)
                    SystemClock.elapsedRealtime().also { pendingPositionEventAt = it }
                } else {
                    null
                }
                val token = moves.issue(
                    from = from?.restorePoint(),
                    to = to?.destination(),
                    nowMs = SystemClock.elapsedRealtime(),
                )
                pendingReaderTurn = PendingReaderTurn(
                    token = token,
                    from = from,
                    type = type,
                    markerAt = markerAt,
                    navigationGeneration = moves.readerNavigationGeneration(),
                )
                token
            },
            readerNavigationGeneration = moves::readerNavigationGeneration,
            onMoveTentative = { token ->
                pendingCurlTurn = TentativeReaderTurn(token)
            },
            onMoveCommitted = { token ->
                pendingCurlTurn?.takeIf { it.token == token }?.let { curl ->
                    moves.readerNavigated()
                    pendingReaderTurn?.takeIf { it.token == token }?.let { turn ->
                        pendingPositionEvent = positionEventAfterReaderMovement(pendingPositionEvent)
                        val markerAt = SystemClock.elapsedRealtime().also { pendingPositionEventAt = it }
                        pendingReaderTurn = turn.copy(
                            markerAt = markerAt,
                            navigationGeneration = moves.readerNavigationGeneration(),
                        )
                    }
                    curl.commit()
                }
            },
            onMoveDropped = { token ->
                val turn = pendingReaderTurn?.takeIf { it.token == token }
                if (turn != null) pendingReaderTurn = null
                pendingCurlTurn?.takeIf { it.token == token }?.let { curl ->
                    curl.drop()
                    pendingCurlTurn = null
                }
                if (turn?.markerAt != null && turn.markerAt == pendingPositionEventAt &&
                    turn.navigationGeneration == moves.readerNavigationGeneration()
                ) {
                    pendingPositionEvent = null
                }
                moves.cancel(token)
            },
        )
    }

    // Two fingers on the page are never a page turn, and lifting out of
    // a pinch leaves one of them behind for a moment. Shared with the
    // tap zones, which refuse a tap for the same reason (ADR 22).
    val isPinching = {
        pinchStart.value != null || pinchHeld ||
            SystemClock.uptimeMillis() - pinchSettledAt.longValue < PinchResize.GUARD_MS
    }
    // Whether a one-finger drag on the page may be taken for a page
    // turn or a brightness swipe. A scrolled book has no page to turn
    // and a fixed-layout one is dragged to look around, not to turn. A
    // picture over the page takes the book out of reach, as it does for
    // every other way of turning it. Chrome up means the scrubber is on
    // the page, and a drag across it is a seek, not a turn.
    val pageGesturesFree = {
        !contentsPaneOpenNow && !focusReadingActiveNow && !chromeDrawn() && !effectiveScrollingNow && reflowableTextNow &&
            !isPinching() && !selectionActive && selection == null &&
            tappedSelection == null &&
            viewedImageNow == null && !openingImageNow
    }
    val pageCurl = remember { PageCurlState(effectScope) }
    val pageTurnDrag = remember {
        PageTurnDrag(
            style = turnStyle,
            canTurn = pageGesturesFree,
            interactive = { !eInkNow && pageCurlSupportedOnDevice },
            isRtl = {
                navigatorNow?.overflow?.value?.readingProgression == ReadingProgression.RTL
            },
            density = { view.resources.displayMetrics.density },
            width = { navigatorNow?.publicationViewOrNull?.width?.toFloat() ?: view.width.toFloat() },
            onTurnPage = pageTurner::turn,
            onHaptic = view::performReaderHaptic,
            curl = object : PageTurnDrag.Curl {
                // The turn in hand. Set when the navigator has jumped and
                // the snapshot is up, cleared when the page has left or
                // lain back down; nothing here leaves the main thread.
                var turn: PageTurner.DraggedTurn? = null

                override fun begin(forward: Boolean, grabY: Float, onReady: (Boolean?) -> Unit) {
                    pageTurner.beginDraggedTurn(forward) { started, canFallBackToSwipe ->
                        if (started == null) {
                            onReady(false.takeIf { canFallBackToSwipe })
                            return@beginDraggedTurn
                        }
                        turn = started
                        val pageLocation = IntArray(2)
                        navigatorNow?.publicationViewOrNull?.getLocationInWindow(pageLocation)
                        pageCurl.begin(
                            bitmap = started.page,
                            grabY = grabY - (pageLocation[1] - boxInWindow.y),
                            movesLeft = started.forward != started.rtl,
                            paper = readingThemeNow.background.toArgb(),
                        )
                        onReady(true)
                    }
                }

                override fun follow(travel: Float, dy: Float) {
                    pageCurl.follow(travel, dy, pageCurl.page?.height?.toFloat() ?: view.height.toFloat())
                }

                override fun finish(velocity: Float) {
                    val done = turn ?: return
                    turn = null
                    // Committed the moment the finger says so, not when
                    // the snapshot has finished leaving: a turn still
                    // recorded as in hand would be put back by the
                    // reader leaving or the page changing size.
                    pageTurner.finishDraggedTurn(done)
                    pageCurl.finish(
                        width = done.page.width.toFloat(),
                        height = done.page.height.toFloat(),
                        radius = PageCurl.RADIUS_DP * view.resources.displayMetrics.density,
                        velocity = velocity,
                    ) { pageTurner.draggedTurnSettled() }
                }

                override fun restore(velocity: Float) {
                    val undone = turn ?: return
                    turn = null
                    pageCurl.restore(velocity) {
                        // The book goes back under a page that is already
                        // flat, so the moment it jumps is the moment the
                        // snapshot can go: the two look the same.
                        pageTurner.cancelDraggedTurn(undone)
                        pageCurl.drop()
                    }
                }

                override fun abandon() {
                    turn = null
                    pageCurl.drop()
                    // Covers a photograph still being taken as well, so
                    // it is asked even when there is no turn in hand.
                    pageTurner.abandonDraggedTurn()
                }
            },
        )
    }

    // A snapshot is a photograph of a page that was this size. Rotating
    // the phone or resizing the window leaves it a picture of somewhere
    // else, and the finger is no longer over what it took hold of, so
    // the turn is given up rather than drawn stretched. The activity
    // handles these changes itself, so nothing else would notice.
    LaunchedEffect(boxSize) {
        if (pageCurl.isRunning) pageTurnDrag.abandon()
        // The page is a different shape, so every screen counted at the
        // old one is a count of something else.
        layoutGeneration++
    }

    // Top and bottom padding repaginates the book without changing what
    // is handed to Readium, so the reflow collector below takes it as
    // part of what it compares.
    var playerHeight by remember { mutableStateOf(0.dp) }
    LaunchedEffect(listening == null) {
        if (listening == null) playerHeight = 0.dp
    }
    val footerLineHeight = MaterialTheme.typography.labelSmall.lineHeight
    val footerShowing =
        footerHasAnythingToSay(prefs.footerMode, prefs.footerLeft, prefs.footerRight)
    val footerReserve = FooterMetrics.reservedHeightDp(
        lineHeightDp = with(LocalDensity.current) {
            if (footerLineHeight.isSp) {
                footerLineHeight.toDp().value
            } else {
                FooterMetrics.FALLBACK_LINE_HEIGHT_SP.sp.toDp().value
            }
        },
    ).dp
    // Scrolling normally uses the full viewport. An opted-in shortcut needs
    // a band outside the text, resized under the same reflow guard as audio.
    val shortcut = footerTap != ReaderAction.DISABLED && footerTap != ReaderAction.CYCLE
    val scrollFooter = pageContainerScrolls && footerShowing && shortcut
    val bottomReserve = when {
        listening?.player != null && playerHeight > 0.dp -> playerHeight
        scrollFooter -> footerReserve
        else -> 0.dp
    }
    val bottomReserveNow by rememberUpdatedState(bottomReserve)
    var appliedBottomReserve by remember(columnMode, scrollMode, fontKey) { mutableStateOf(bottomReserve) }
    fun bottomReserveApplied() = appliedBottomReserve == bottomReserveNow
    val verticalMargins = verticalPageMargins(
        pageContainerScrolls,
        readingCss,
        prefs.topMargin,
        prefs.bottomMargin,
    )

    // What the padding actually uses. The live value moves as soon as the
    // reader drags the slider, and resizing the navigator before the
    // reflow collector has taken its anchor would repaginate the book
    // away from the place it means to keep. The collector sets this once
    // the anchor and the layout signature are taken. A rebuilt fragment
    // starts from the live value, having no place to anchor against yet.
    var appliedVerticalMargins by remember(columnMode, scrollMode, fontKey) {
        mutableStateOf(verticalMargins)
    }
    // A scrolled page adds no padding, so there is nothing to lag.
    val paddingMargins = if (verticalMargins == null) null else appliedVerticalMargins

    // With no navigator nothing is anchored and the collector below is
    // not running, so the padding follows the live value.
    LaunchedEffect(navigator, verticalMargins, bottomReserve) {
        if (navigator == null) {
            appliedVerticalMargins = verticalMargins
            appliedBottomReserve = bottomReserve
        }
    }

    // The samples move to the new shape as soon as it is known, so a
    // reading still in the air from the old one is refused rather than
    // wiping the estimate a moment after it started again.
    LaunchedEffect(layoutGeneration) {
        bookScreens = bookScreens.forLayout(layoutGeneration)
    }

    LaunchedEffect(showingEnd) {
        if (showingEnd) onReachedEndpaper()
    }

    LaunchedEffect(navigator, lifecycle) {
        peekReturn.clearAll()
        pendingReaderTurn?.let { moves.cancel(it.token) }
        pendingReaderTurn = null
        pendingCurlTurn?.drop()
        pendingCurlTurn = null
        onNavigatorChanged(navigator)
        val nav = navigator ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // The navigator replays its current locator on subscription.
            // Record that baseline without treating it as movement; later
            // arrivals are marked captured only after they have been saved.
            var firstEmission = true
            var nextCaptureSequence = 0
            nav.currentLocator.collect { native ->
                if (firstEmission) {
                    firstEmission = false
                    captureInFlight = 0
                    observedPosition = native
                    capturedPosition = native
                    return@collect
                }
                observedPosition = native
                val captureSequence = ++nextCaptureSequence
                captureInFlight = captureSequence
                val turn = pendingReaderTurn
                val arrivedMove = moves.onPosition(native.restorePoint(), SystemClock.elapsedRealtime())
                var readerTurnArrived = false
                var restorationTurnArrived = false
                if (turn != null && turn.arrived(native, arrivedMove)) {
                    val curl = pendingCurlTurn?.takeIf { it.token == turn.token }
                    val committed = curl?.committed() != false
                    // Release updates the turn's marker and generation while we await it.
                    val released = pendingReaderTurn?.takeIf { it.token == turn.token }
                    if (released != null) pendingReaderTurn = null
                    if (pendingCurlTurn?.token == turn.token) pendingCurlTurn = null
                    if (committed && released?.navigationGeneration == moves.readerNavigationGeneration()) {
                        restorationTurnArrived = turn.type == PageTurnMoveType.RESTORATION
                        readerTurnArrived = !restorationTurnArrived
                    } else if (!committed && companion?.peek?.value?.returnOutstanding != true) {
                        capturedPosition = native
                        captureInFlight = 0
                        return@collect
                    }
                }
                val dragAt = lastDragAt
                val dragCandidate = turn == null && dragAt != Long.MIN_VALUE &&
                    native.restorePoint() != capturedPosition?.restorePoint() &&
                    (fingerDown || SystemClock.elapsedRealtime() - dragAt < DRAG_QUIET_MS + TAPPED_SETTLE_GRACE_MS)
                if (dragCandidate && fingerDown) snapshotFlow { fingerDown }.first { !it }
                var navigationGeneration = moves.readerNavigationGeneration()
                val supersededOrigin = peekReturn.currentSupersededOrigin()
                val supersededReturnLocator = peekReturn.suppressesSuperseded(native)
                var supersededReturnArrived = false
                supersededOrigin?.let { origin ->
                    val returnCompanion = companion
                    if (returnCompanion != null && returnCompanion.showsSameOccurrence(origin, native)) {
                        val viewportShown = withTimeoutOrNull(RETURN_VIEWPORT_CHECK_MS) {
                            showsSyncedPlace(nav, origin, effectiveScrollingNow, returnCompanion.showsSameOccurrence)
                        } == true
                        supersededReturnArrived = returnPlaceShown(
                            origin = origin,
                            here = native,
                            viewportShown = viewportShown,
                            sameOccurrence = returnCompanion.showsSameOccurrence,
                            showsPlace = returnCompanion.showsPlace,
                        )
                    }
                }
                val outboundTarget = peekReturn.currentOutboundTarget()
                val supersededOutboundLocator = peekReturn.suppressesOutbound(native)
                var supersededOutboundArrived = false
                outboundTarget?.takeIf { supersededOutboundLocator }?.let { target ->
                    val returnCompanion = companion
                    if (returnCompanion != null && returnCompanion.showsSameOccurrence(target, native)) {
                        val viewportShown = withTimeoutOrNull(RETURN_VIEWPORT_CHECK_MS) {
                            showsSyncedPlace(nav, target, effectiveScrollingNow, returnCompanion.showsSameOccurrence)
                        } == true
                        supersededOutboundArrived = returnPlaceShown(
                            origin = target,
                            here = native,
                            viewportShown = viewportShown,
                            sameOccurrence = returnCompanion.showsSameOccurrence,
                            showsPlace = returnCompanion.showsPlace,
                        )
                    }
                }
                // Capturing the page can finish after the return has been verified.
                val returning = companion?.peek?.value?.let {
                    it.phase == SourcePeek.Phase.RETURNING || it.returnOutstanding
                } == true || peekReturn.settling(
                    SystemClock.elapsedRealtime(),
                    native,
                    navigationGeneration,
                )
                val requested = NavigatorPositionEvent.PEEK_RETURN.takeIf {
                    restorationTurnArrived || supersededReturnLocator || supersededReturnArrived ||
                        supersededOutboundLocator || supersededOutboundArrived
                }
                    ?: pendingPositionEvent?.takeIf { it.localJump || it.remoteMove }
                    ?: NavigatorPositionEvent.PEEK_RETURN.takeIf { returning }
                    ?: pendingPositionEvent
                    ?: NavigatorPositionEvent.TTS_FOLLOW.takeIf {
                        listeningPlayingNow && followedAt != Long.MIN_VALUE &&
                            SystemClock.elapsedRealtime() - followedAt < FOLLOW_SETTLE_MS
                    }
                // Only paid for while the gate is closed, which is a
                // handful of emissions at the start of a session.
                val wasGated = gate.isGated
                val suppressed = wasGated && gate.onEmission(
                    here = native.restorePoint(),
                    anchorVerified = gateAnchor.let {
                        it != null && (bookOrbitFallback == null || native.href == it.href) &&
                            ExactLocatorAnchor.isExact(it) && verifyOpeningTarget(nav, it)
                    },
                    elapsedMs = SystemClock.elapsedRealtime() - gateOpenedAt,
                ) == OpeningRestorationVerdict.SUPPRESS
                // Whether this emission is the one that ended the
                // restoration, rather than more of the opening noise.
                val landed = wasGated && !gate.isGated
                val emission = classifyNavigatorEmission(
                    requested = requested,
                    suppressed = suppressed,
                    landed = landed,
                    reflowActive = reflow.active,
                )
                if (dragCandidate && emission.confirmsDrag(
                        sameDrag = lastDragAt == dragAt,
                        stillHere = nav.currentLocator.value.restorePoint() == native.restorePoint(),
                    ) && moves.readerNavigationGeneration() == navigationGeneration
                ) {
                    readerTurnArrived = true
                    if (!effectiveScrollingNow) {
                        moves.readerNavigated()
                        navigationGeneration = moves.readerNavigationGeneration()
                    }
                }
                if (!emission.markerSurvives) pendingPositionEvent = null
                // OPENING_RESTORATION here is the navigator reporting
                // where it was before it finished being told where to
                // go. Persisting that sends the reader's other devices
                // to the top of the chapter.
                var event = emission.event
                // Anywhere the reader actually goes ends the run of
                // preference changes the held anchor was covering.
                if (event != NavigatorPositionEvent.PREFERENCE_REFLOW) reflowAnchor = null
                if (listeningPlayingNow && (
                        event == NavigatorPositionEvent.READER_MOVEMENT ||
                            event.localJump
                        )
                ) {
                    // A locator emission can be a move issued before the
                    // ask arriving now, not a new reader action: cancel
                    // only when the reader issued something after the ask.
                    if (readerMovedSinceAsk()) returnRequested = false
                    followDetached = true
                }
                // This is fresher than anything a scroll watcher had in
                // flight, so those answers are refused from here on. The
                // place already held stands until this one is taken:
                // the capture below suspends, and a reader who leaves
                // while it is being answered would otherwise be left
                // with neither.
                val since = heldPlace.invalidate()
                // Any move the app made, a jump included, is where the
                // next scroll is measured from, not a scroll itself.
                val suppressScrollMovement = !emission.holdForPause || requested != null ||
                    companion?.peek?.value != null
                val retireHeldPlace = requested?.remoteMove == true ||
                    (!event.persists && event != NavigatorPositionEvent.OPENING_RESTORATION) ||
                    companion?.peek?.value != null
                if (retireHeldPlace) heldPlace.retire()
                val automaticMove = scrollMovement.takeIf { suppressScrollMovement }?.beginAutomaticMove()
                // Read before the capture suspends, so a drag made while it is answered still counts.
                val landing = automaticMove?.let { scrollOffset(nav, nav.publicationViewOrNull?.let(::visibleWebView)) }
                val bookmarkVisitCapture = bookmarkVisitForCapture(companion?.peek?.value)
                val captured = try {
                    capture(nav, native)
                } finally {
                    automaticMove?.let {
                        scrollMovement.endAutomaticMove(it, landing.takeIf { currentCoroutineContext().isActive })
                    }
                }
                // The capture reaches into the document and swallows its
                // own failures, cancellation included, so an answer can
                // arrive after this collector has been stood down — a
                // navigator replaced underneath it, or the reader gone.
                // Neither a place held nor a position saved from that is
                // anyone's.
                currentCoroutineContext().ensureActive()
                if (moves.readerNavigationGeneration() != navigationGeneration) {
                    capturedPosition = native
                    captureInFlight = 0
                    return@collect
                }
                var returnedToOrigin = false
                companion?.peek?.value?.takeIf { it.returnOutstanding }?.let { pendingReturn ->
                    val viewportShown = showsSyncedPlace(
                        nav,
                        pendingReturn.origin,
                        effectiveScrollingNow,
                        companion.showsSameOccurrence,
                    )
                    if (
                        returnPlaceShown(
                            origin = pendingReturn.origin,
                            here = native,
                            viewportShown = viewportShown,
                            sameOccurrence = companion.showsSameOccurrence,
                            showsPlace = companion.showsPlace,
                        )
                    ) {
                        finishVerifiedReturn(
                            peekReturn,
                            companion,
                            pendingReturn.origin,
                            pendingReturn.returning,
                            navigationGeneration,
                            SystemClock.elapsedRealtime(),
                        )
                        returnedToOrigin = true
                    }
                }
                if (returnedToOrigin) event = NavigatorPositionEvent.PEEK_RETURN
                if (readerTurnArrived && !returnedToOrigin) {
                    event = NavigatorPositionEvent.READER_MOVEMENT
                    peekReturn.clearOutbound()
                    companion?.peek?.value?.takeIf { it.returnOutstanding }?.let { pendingReturn ->
                        peekReturn.supersede(pendingReturn.origin)
                        companion.onUserMovementConfirmed()
                    } ?: companion?.onUserTurn?.invoke()
                }
                if (!bookmarkVisitCaptureIsCurrent(bookmarkVisitCapture, companion?.peek?.value)) {
                    capturedPosition = native
                    captureInFlight = 0
                    return@collect
                }
                // An emission that persists nothing retires what was
                // held, except a plain restoration: landing while the
                // opening is still settling, it leaves the previous hold
                // standing, and that hold names the place being restored
                // to. A deliberate landing during the opening — a jump,
                // or an adopted remote place — instead takes the hold,
                // replacing whatever was held before it, so a stale
                // pre-adoption place cannot be saved over the adoption
                // when the reader leaves.
                // A reflow locator is the layout moving, not the reader,
                // and it is not a jump anyone should be sent back to on
                // the way out. Its arrival still retires what was held,
                // which was measured against a page that no longer
                // exists in that shape.
                // Following the voice is not the reader's place either:
                // listening saves the place it reached itself. Nor is a
                // source peek, whose place is never saved.
                if (requested?.remoteMove == true ||
                    (!event.persists && event != NavigatorPositionEvent.OPENING_RESTORATION) ||
                    companion?.peek?.value != null
                ) {
                    heldPlace.retire()
                } else if (emission.holdForPause) {
                    heldPlace.hold(captured, since)
                }
                scrollHeldUnreported = false
                val published = publishCaptured(
                    nav,
                    captured,
                    event,
                    expectedNative = native,
                    stillWanted = {
                        moves.readerNavigationGeneration() == navigationGeneration &&
                            bookmarkVisitCaptureIsCurrent(bookmarkVisitCapture, companion?.peek?.value)
                    },
                )
                if (supersededReturnArrived) {
                    supersededOrigin?.let {
                        peekReturn.arrived(it, SystemClock.elapsedRealtime(), navigationGeneration)
                    }
                    peekReturn.clearSuperseded()
                }
                if (supersededOutboundArrived) {
                    outboundTarget?.let {
                        peekReturn.arrived(it, SystemClock.elapsedRealtime(), navigationGeneration)
                    }
                    peekReturn.clearOutbound()
                }
                if (!published && bookmarkVisitCapture != null) heldPlace.retire()
                capturedPosition = native
                captureInFlight = 0
            }
        }
    }

    DisposableEffect(extending) {
        val anchor = extending
        onDispose { anchor?.discard() }
    }
    LaunchedEffect(navigator, layoutGeneration, pageTranslatedTurns) {
        if (extending != null) {
            extending = null
            Toast.makeText(context, R.string.selection_text_unavailable, Toast.LENGTH_SHORT).show()
        }
        extensionEnd = null
    }
    LaunchedEffect(extending) {
        val anchor = extending ?: return@LaunchedEffect
        val nav = navigator ?: return@LaunchedEffect
        nav.currentLocator.collectLatest { here ->
            if (here.href != anchor.start.href || !anchor.current(nav)) {
                extending = null
                Toast.makeText(context, R.string.selection_section_changed, Toast.LENGTH_SHORT).show()
            } else {
                anchorVisible = anchor.visible() ?: run {
                    extending = null
                    true
                }
            }
        }
    }

    // Where the navigator says it is, told to the record of moves so a
    // move can be seen to have landed.
    //
    // Its own subscription rather than a line in the collector above:
    // that one drops its first emission and is torn down with every
    // pause, and the emission a restore is waiting on is exactly the
    // one it would drop.
    LaunchedEffect(navigator) {
        val nav = navigator ?: return@LaunchedEffect
        nav.currentLocator.collect { locator ->
            val automatic = automaticSelection
            if (pendingLookup?.let { locator.href != it.href } == true) {
                pendingLookup = null
                lookupGesture.clear()
            }
            if (automatic != null && locator.href != automatic.locator.href) {
                retainedDictionarySelection?.discard()
                retainedDictionarySelection = null
                automaticSelection = null
                defineWord = null
                lookupGesture.clear()
            }
            val tapped = tappedSelection
            if (tapped != null) {
                // A scroll that had already stopped before the tap can
                // still land its debounced report just after: within
                // the grace window that is the same stillness ADR 6
                // describes, not the reader moving on, so it is not
                // mistaken for one. Past it, this is exactly what
                // paginated movement already does: any emission ends
                // the tap, because the rect it was drawn at is never
                // re-measured and a real scroll would leave it behind.
                val settling = effectiveScrollingNow &&
                    locator.href == tapped.locator.href &&
                    SystemClock.elapsedRealtime() - tappedAt < TAPPED_SETTLE_GRACE_MS
                if (!settling) tappedSelection = null
            }
        }
    }

    /**
     * Asks the page on screen how many screenfuls its resource has and
     * which one is showing, keeps [sectionScreens] in step with the
     * answer, and only believes an answer that holds still.
     *
     * A resource arrives, reflows and comes to rest over several
     * frames, and a width read partway through that is the width of a
     * page nobody will ever see. So two readings have to agree before
     * either is shown, and a page that never comes to rest within the
     * bound shows nothing rather than a number that is wrong.
     *
     * What is already on the footer comes off the moment a reading
     * proves it wrong, rather than at the end of the settling. A
     * reading that disagrees about the *total* is a page rebuilt under
     * the reader — a larger font, a rotation, a new resource — and the
     * old figure describes a page that no longer exists. A reading that
     * only disagrees about which screen is showing is an ordinary turn,
     * and there the old figure is left alone for the frame or two the
     * answer takes, because clearing it would blink the footer on every
     * single turn.
     *
     * [generation] names the shape the page had when the question was
     * asked. An answer that comes back after the page has been rebuilt
     * is about screens that no longer exist, and is refused for the
     * countdown as well as for the book's length.
     */
    suspend fun measureSectionScreens(
        nav: EpubNavigatorFragment,
        webViews: CachedLookup<WebView>,
        generation: Int,
    ) {
        var previous: SectionScreens? = null
        repeat(SCREEN_SETTLE_POLLS) {
            val href = nav.currentLocator.value.href.toString()
            val web = webViews.current()
            // The view has to be showing the resource the navigator
            // names, before the question and again after it. Readium
            // puts a resource on screen before it publishes having
            // arrived there, and draws the next chapter in the view
            // the last one used, so a width measured across that swap
            // belongs to neither.
            if (web == null || !ResourceAddress.shows(web.url, href)) {
                sectionScreens = null
                return
            }
            val measured = SectionScreenProgress.of(web)
            // A turn came into the reader's hand while the question was
            // out. The page they are looking at is the photograph, so
            // the figure under it is left exactly as it was; the drag
            // ending asks again.
            if (pageCurl.isRunning) return
            // The page was rebuilt while the question was out, so the
            // answer counts screens of a page that is gone. It is
            // refused for the countdown exactly as it is for the
            // book's length, and nothing stale is left standing: the
            // generation moving on is itself a trigger, and the next
            // pass asks the page it actually has.
            if (generation != layoutGeneration) {
                sectionScreens = null
                return
            }
            if (web !== webViews.current() ||
                !ResourceAddress.shows(web.url, href) ||
                nav.currentLocator.value.href.toString() != href
            ) {
                sectionScreens = null
                return
            }
            val showing = sectionScreens
            if (showing != null && measured != null && measured.screens != showing.screens) {
                sectionScreens = null
            }
            if (measured != null && measured == previous) {
                sectionScreens = measured
                // The book's length follows from the resources that
                // have been measured, and this is one of them. A
                // resource that measures differently from last time
                // throws the older samples away inside `recording`,
                // because they describe a page that no longer exists.
                //
                // The reading is only filed against a stretch of the
                // book that is this resource's. The progress and the
                // navigator are published on separate paths, so on a
                // move the progress may still describe the file the
                // reader has just left, and filing one file's screens
                // under another's share of the book would skew the
                // estimate badly. It is left unrecorded instead; the
                // progress arriving asks again.
                val here = progressFlow.value?.resource
                if (here != null && here.href == href) {
                    bookScreens = bookScreens
                        .recording(
                            generation = generation,
                            index = here.index,
                            start = here.start,
                            end = here.end,
                            screens = measured.screens,
                        )
                }
                return
            }
            previous = measured
            settleLayout()
        }
        sectionScreens = null
    }

    // The footer's screen count, for a reflowable book being
    // paginated and for nothing else: a scrolled book has no screens
    // to turn, and a fixed-layout one is already counted in real
    // pages.
    //
    // It takes both triggers, as everything on this screen that asks
    // the document a question does. A move alone misses the reflow
    // that rebuilds the page under a reader who is standing still, and
    // a layout pass alone misses a turn that moved the page without
    // changing its shape.
    LaunchedEffect(navigator, reflowableText, effectiveScrolling, lifecycle) {
        val nav = navigator
        if (nav == null || !reflowableText || effectiveScrolling) {
            sectionScreens = null
            return@LaunchedEffect
        }
        val root = nav.publicationViewOrNull ?: return@LaunchedEffect
        val webViews = visibleWebViewCache(root)
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            merge(
                nav.currentLocator.map { },
                layoutPasses(root),
                snapshotFlow { pageCurl.isRunning }.map { },
                // The progress is published on its own path, a little
                // behind the navigator, and it is what says which
                // stretch of the book the resource on screen is. A
                // reading taken before it caught up was measured but
                // not filed; this is what asks again.
                progressFlow.map { it?.resource }.distinctUntilChanged().map { },
                // The page rebuilt at a new type size or a new shape is
                // a different number of screens, and nothing measured
                // before it counts.
                snapshotFlow { layoutGeneration }.map { },
            ).collect {
                webViews.invalidate()
                // A turn held in the hand has already moved the
                // navigator, while what the reader is looking at is a
                // photograph of the page they are leaving. The number
                // under it goes on describing that page until the turn
                // is either made or put back.
                if (pageCurl.isRunning) return@collect
                // A resource the reader has just moved into shares
                // nothing with the one they left, not even by
                // coincidence of length, so its figure goes at once
                // rather than surviving into the new section.
                val href = nav.currentLocator.value.href.toString()
                if (href != measuredHref) {
                    sectionScreens = null
                    measuredHref = href
                }
                measureSectionScreens(nav, webViews, layoutGeneration)
            }
        }
    }

    val focusBlur = FocusPageBlur.shouldBlur(focusReadingActive, eInk)
    val blurredWebViews = remember(navigator) { java.util.Collections.newSetFromMap(WeakHashMap<WebView, Boolean>()) }
    LaunchedEffect(navigator, focusBlur, LocalConfiguration.current.orientation) {
        if (!focusBlur && blurredWebViews.isEmpty()) return@LaunchedEffect
        val nav = navigator ?: return@LaunchedEffect
        val root = nav.publicationViewOrNull ?: return@LaunchedEffect
        val script = FocusPageBlur.scriptFor(focusBlur)
        suspend fun applyToAll(): Boolean {
            var needsRetry = false
            for (web in attachedWebViews(root)) {
                if (!focusBlur && web !in blurredWebViews) continue
                val url = web.url
                if (url.isNullOrBlank() || url == "about:blank") {
                    needsRetry = true
                    continue
                }
                // A rotation can reload the same URL in the same WebView with a fresh document.
                if (focusBlur) blurredWebViews.add(web)
                if (web.evaluateJsResult(script).getOrNull() == "\"ok\"") {
                    if (!focusBlur) blurredWebViews.remove(web)
                } else {
                    needsRetry = true
                }
            }
            return needsRetry
        }
        suspend fun applyWithRetry() {
            var attempt = 0
            while (applyToAll() && attempt < NIGHT_IMAGE_DIM_MAX_RETRIES) {
                attempt++
                delay(NIGHT_IMAGE_DIM_RETRY_MS)
            }
        }
        applyWithRetry()
        merge(nav.currentLocator.map { }, layoutPasses(root)).conflate().collect {
            applyWithRetry()
        }
    }

    val imageDimFactor = imageDimFactor(readingTheme, prefs.dimImagesInDark, eInk)
    val dimmedWebViews = remember(navigator) { WeakHashMap<WebView, Pair<String?, Float?>?>() }
    var everDimmed by remember(navigator) { mutableStateOf(false) }
    LaunchedEffect(navigator, imageDimFactor) {
        val dimming = imageDimFactor < NightImageDim.FULL_BRIGHTNESS_EPSILON
        if (!dimming && !everDimmed) return@LaunchedEffect
        if (dimming) everDimmed = true
        val nav = navigator ?: return@LaunchedEffect
        val root = nav.publicationViewOrNull ?: return@LaunchedEffect
        val script = NightImageDim.scriptFor(imageDimFactor)
        suspend fun applyToAll(): Boolean {
            var needsRetry = false
            for (web in attachedWebViews(root)) {
                val url = web.url
                if (url.isNullOrBlank() || url == "about:blank") {
                    if (dimming) needsRetry = true
                    continue
                }
                val target = url to imageDimFactor
                val cached = dimmedWebViews[web]
                if (cached == target) continue
                val before = cached
                dimmedWebViews[web] = url to null
                val result = web.evaluateJsResult(script)
                val value = result.getOrNull()
                when {
                    value == "\"ok\"" -> dimmedWebViews[web] = target
                    // Keep cancelled/in-flight inserts eligible for an immediate retry.
                    value == "\"loading\"" || result.isFailure || value == null -> {
                        if (dimming || before != null) needsRetry = true
                    }
                }
            }
            return needsRetry
        }
        suspend fun applyWithRetry() {
            var attempt = 0
            while (applyToAll() && attempt < NIGHT_IMAGE_DIM_MAX_RETRIES) {
                attempt++
                delay(NIGHT_IMAGE_DIM_RETRY_MS)
            }
        }
        applyWithRetry()
        merge(nav.currentLocator.map { }, layoutPasses(root)).collectLatest {
            applyWithRetry()
        }
    }

    // Asking the maker's screen controller to repaint the page the way
    // it repaints text.
    //
    // Both calls are made against the web view the book is actually
    // drawn in, because Onyx's are per view and the fragment root is not
    // the view that holds the prose. Readium builds a fresh web view for
    // each resource and swaps it in, so this cannot be said once at the
    // start; it is said again whenever the view on screen is not the one
    // spoken to last.
    //
    // Positions and layout passes are both only prompts to go and look.
    // Positions alone would miss the page the book opens at, which is
    // laid out after the position announcing it and may be the only page
    // a reader visits; layout alone would be at the mercy of a resource
    // swapped in without one. Neither costs anything it should not: the
    // common case is finding the same view again and stopping at a
    // reference comparison.
    LaunchedEffect(navigator, eInkDisplay, vendorRefresh) {
        val nav = navigator ?: return@LaunchedEffect
        if (!vendorRefresh || eInkDisplay.vendor == null) return@LaunchedEffect
        val root = nav.publicationViewOrNull ?: return@LaunchedEffect
        var spokenTo: WebView? = null
        merge(nav.currentLocator.map { }, layoutPasses(root)).collect {
            val web = visibleWebView(root) ?: return@collect
            if (web === spokenTo) return@collect
            spokenTo = web
            eInkDisplay.readingMode(web)
            eInkDisplay.optimizeWebView(web)
        }
    }

    LaunchedEffect(navigator) {
        val nav = navigator ?: return@LaunchedEffect
        // The snapshot this navigator was built with, not
        // viewModel.lastLocator: onLocatorChanged assigns that before it
        // decides whether a position persists, so the navigator's own
        // opening emissions move it out from under this check.
        val requested = restoreTarget ?: return@LaunchedEffect
        if (!ExactLocatorAnchor.isExact(requested)) return@LaunchedEffect
        if (openingExactAnchorArrived(nav, requested)) {
            if (bookOrbitFallback != null) onBookOrbitOpeningVerified(requested)
            return@LaunchedEffect
        }
        if (bookOrbitFallback != null) onBookOrbitOpeningFailed()
        // The chapter before the percentage, for the reason given in
        // navigate(): the whole-book fraction is the only rung that can
        // land in the wrong chapter.
        val fallback = bookOrbitFallback
            ?: onProgressAction.resourceTargetFor(requested)
            ?: requested.locations.totalProgression
                ?.takeIf(ResourceAnchor::isFraction)
                ?.let(onProgressAction.locatorAtOrBeforeProgression)
            ?: return@LaunchedEffect
        openingAudioPending?.takeIf { it.target == requested }?.target = fallback
        markPendingPositionEvent(NavigatorPositionEvent.FRAGMENT_RECREATION)
        // Retarget rather than release. This navigation is asynchronous
        // and pendingPositionEvent is single-use, so an emission landing
        // in between takes the marker and the real arrival is left
        // looking like a page turn. Telling the gate where the reader is
        // now being sent keeps it closed until they get there.
        retargetGate(fallback)
        appMoves++
        val fallbackToken = moves.issue(
            from = nav.currentLocator.value.restorePoint(),
            to = fallback.destination(),
            nowMs = SystemClock.elapsedRealtime(),
        )
        if (!nav.goIfShown(fallback)) {
            moves.cancel(fallbackToken)
            pendingPositionEvent = null
        } else {
            moves.readerNavigated()
        }
        onProgressAction.onApproximateResume()
    }

    // Apply preference changes to the rendered book as they happen.
    // The column mode is filtered through the window width for the same
    // reason it is in ReaderActivity: a narrow window cannot carry a
    // choice made on a wide one, and the control to undo it is hidden.
    LaunchedEffect(navigator) {
        val nav = navigator ?: return@LaunchedEffect
        // The factory already built this navigator with some value, and
        // submitting that same value once more reflows the freshly
        // opened book and emits a second restoration locator, which must
        // not be recorded as a page the reader turned.
        //
        // Which value, though, is not "whichever arrives first". A font
        // import publishes the new declarations and writes the new
        // selection as two updates, and a rebuild landing between them
        // builds the fragment with the font the reader has just left. So
        // the leading emission is dropped for *being* the one already
        // rendered, not for being first — otherwise the newly imported
        // font is skipped and the page keeps the old one.
        //
        // The theme is combined in rather than read once because it can
        // change without the preferences changing at all: a reader on
        // the app's theme who leaves their phone to turn itself dark at
        // dusk has chosen nothing, and the open book should still follow.
        combine(
            prefsFlow,
            // The reader's raw scrolling preference, not [containerScrolls]
            // or [effectiveScrolling]. What is sent to Readium has to be
            // byte-identical to the initialPreferences the activity built,
            // or `dropWhile` below lets a value through on open and the
            // book reflows for nothing. Readium renders a fixed-layout
            // book paginated whatever this says.
            snapshotFlow { Triple(readingThemeNow, columnMode, scrollMode) },
            snapshotFlow { bottomReserveNow },
        ) { p, (theme, columns, scrolling), player ->
            Triple(
                p.toEpubPreferences(theme, columns, scrolling, readingCss),
                verticalPageMargins(
                    containerScrolls(reflowableText, scrolling),
                    readingCss,
                    p.topMargin,
                    p.bottomMargin,
                ),
                player,
            )
        }
            // Scrolling and columns are keys of the fragment: changing
            // either builds a new navigator with them as its initial
            // preferences, and this collector hears the change before
            // [navigator] is swapped. Reflowing the outgoing navigator
            // asks its torn-down page for JavaScript that never answers,
            // and Readium waits for that answer without honouring
            // cancellation, so the reflow scope would stay open for the
            // rest of the session and every scrolled-place question
            // (narrate from here among them) would get no answer.
            .filter { (preferences, _) ->
                preferences.scroll == initialPreferences.scroll &&
                    preferences.columnCount == initialPreferences.columnCount
            }
            // What the book is rendered with, not what the reader
            // happens to be holding. Reading preferences carry answers
            // the page cannot see — the auto-scroll speed is one — and a
            // slider dragged through its notches would otherwise reflow
            // the whole book at every notch, each time capturing an
            // anchor and restoring it, for a setting that changes not one
            // line of the text.
            //
            // The page's top and bottom padding rides along: it is
            // applied by Compose rather than by Readium, but it resizes
            // the navigator and breaks the book into other screens just
            // as a margin preference does, so it takes the same capture
            // and restore.
            .distinctUntilChanged()
            .dropWhile { it == Triple(initialPreferences, paddingMargins, appliedBottomReserve) }
            .collect { (preferences, margins, player) ->
                reflow.within {
                    // Taken before the anchor rather than with the
                    // restore. The capture below reads the document,
                    // and a move still in the air has not reached it
                    // either, so an anchor taken then names a page the
                    // reader is already leaving — restoring it later is
                    // only the second half of the same mistake.
                    //
                    // A held anchor is dropped along with it. It was
                    // measured against a page a move has since been
                    // asked for, and keeping it would hand the next
                    // change in the run the very position this one
                    // refused.
                    val since = moves.mark(SystemClock.elapsedRealtime())
                    val anchor = if (since == IssuedMoves.NONE) {
                        reflowAnchor = null
                        null
                    } else {
                        (reflowAnchor ?: capture(nav, nav.currentLocator.value)).also {
                            reflowAnchor = it
                            publishUnverified(it, NavigatorPositionEvent.PREFERENCE_REFLOW)
                        }
                    }
                    val before = ExactLocatorAnchor.layoutSignature(nav)
                    // After the anchor and the signature, so the resize
                    // the padding causes is part of what the settle
                    // below watches for rather than something it races.
                    if (margins != appliedVerticalMargins) appliedVerticalMargins = margins
                    appliedBottomReserve = player
                    nav.submitPreferences(preferences)
                    // Type size, margins, columns: the book is about to
                    // be broken into different screens, so the ones
                    // counted so far stop being about this book.
                    layoutGeneration++
                    awaitReflowSettled(nav, before)
                    // A table can be comfortable at 100% and too wide at 175%,
                    // so what fits has to be asked again once the new size has
                    // landed — and before the anchor is restored, since fitting
                    // it moves the text once more. A note marker is sized in
                    // `em` and so moves with the text for the same reason.
                    if (reflowableText && repairPage(nav)) {
                        awaitReflowSettled(nav, before)
                    }
                    // A reader who tapped a contents entry while the
                    // text was still moving has chosen a page; putting
                    // the settings back over it would take it away
                    // again. The preferences are still submitted — they
                    // are what the reader asked for — and only the
                    // reader's place is left where they put it.
                    if (anchor != null && moves.unchangedSince(since)) {
                        restoreAfterReflow(nav, anchor)
                    }
                }
            }
    }

    // Content wider than the page paints over the page after it rather than
    // being clipped, because in paginated mode the columns Readium sets
    // `overflow: visible` on are the pages themselves. Measure and constrain
    // what actually overflows, once per resource that gets laid out — and in
    // the same pass, put the book's notes back where a reading system is
    // supposed to keep them, which is out of the page until they are asked
    // for. See `repairPage`.
    //
    // Positions and layout passes are both only prompts to go and look, for
    // the same reasons the e-ink block above gives: a position alone misses
    // the page the book opens at, a layout pass alone can miss a resource
    // swapped in without one, and finding the same web view again costs a
    // reference comparison.
    LaunchedEffect(navigator, reflowableText) {
        val nav = navigator ?: return@LaunchedEffect
        if (!reflowableText) return@LaunchedEffect
        val root = nav.publicationViewOrNull ?: return@LaunchedEffect
        var fitted: Pair<WebView, String>? = null
        merge(nav.currentLocator.map { }, layoutPasses(root)).collect {
            val web = visibleWebView(root) ?: return@collect
            // Keyed by the resource as well as by the view, for the same
            // reason the image probe below is: the pager recycles a web
            // view from one chapter into another, and the same instance
            // is then a different document with its own notes to hide
            // and its own pictures to fit.
            val key = web to nav.currentLocator.value.href.toString()
            if (key == fitted) return@collect
            fitted = key
            // Which position to come back to, decided before the reflow
            // scope opens: the wait below is not a reflow, and holding
            // the scope through it would read a page the reader turned
            // in the meantime as text moving under them.
            //
            // The anchor is taken from the navigator rather than from
            // reflowAnchor: that one belongs to a run of preference
            // changes in the resource being left, and restoring to it
            // would carry the reader back out of the one they just
            // turned into.
            //
            // For the same reason it is taken only once the navigator's
            // position names the resource this web view is showing.
            // Readium puts a resource on screen before it publishes
            // having moved to it, so the position on hand can still be
            // the one the reader left — and restoring to that sends
            // them back to it, which makes the resource they came from
            // the newly visible one and starts the whole thing over.
            // The saved position says nothing about that ping-pong,
            // because a reflow does not persist, until the next page
            // turn publishes wherever it came to rest.
            val here = withTimeoutOrNull(ANCHOR_ARRIVAL_MS) {
                nav.currentLocator.first {
                    ResourceAddress.shows(web.url, it.href.toString())
                }
            }
            // Taken here rather than at the top of the run, because
            // the wait above is itself the arrival of whatever move
            // brought this resource in: marking before it would refuse
            // the restore after every chapter turn, which is most of
            // the times a resource is laid out at all.
            //
            // It is still [IssuedMoves.NONE] when the reader is being
            // sent somewhere within this resource — a contents entry
            // pointing at a fragment of it — because the position the
            // wait settled for is the one published as the resource
            // loaded, not the one they asked for.
            val since = moves.mark(SystemClock.elapsedRealtime())
            // Whether the resource this run is for is still the one on
            // screen, the one the navigator names, and the one the
            // reader has not since been sent away from. Waiting above
            // and taking the scope below are both places the reader can
            // turn a page, and everything after them speaks to the
            // document in front of them: a capture takes its words from
            // it, a restore puts the reader back into it. Asked again
            // rather than assumed, at each point where the answer could
            // have changed — and asked of the moves issued as well,
            // because a jump the reader has just made shows in neither
            // the position nor the views for a moment yet.
            fun stillFitting(): Boolean =
                web === visibleWebView(root) &&
                    ResourceAddress.shows(web.url, nav.currentLocator.value.href.toString()) &&
                    moves.unchangedSince(since)
            // While an approximate opening is still landing, Readium has
            // named the resource but may not have scrolled to the place
            // yet, so a capture reads the chapter's first screen and the
            // restore below would send the reader there. Come back to
            // where the opening is heading instead. An exact opening
            // scrolls by its quote before this runs and is checked on
            // its own, so it keeps the capture.
            val opening = gateAnchor?.takeIf {
                gate.isGated && !ExactLocatorAnchor.isExact(it) &&
                    ResourceAddress.shows(web.url, it.href.toString())
            }
            reflow.within {
                val anchor = here?.takeIf { stillFitting() }?.let { opening ?: capture(nav, it) }
                val before = ExactLocatorAnchor.layoutSignature(nav)
                if (repairPage(nav)) {
                    // Settled before the scope closes whether or not
                    // there is an anchor: the text the fit moved
                    // reports where it came to rest either way, and
                    // outside the scope that reads as a page the reader
                    // turned.
                    awaitReflowSettled(nav, before)
                    // A position that never arrived, or one the reader
                    // has since left, leaves the fit applied without a
                    // restore. Fitting moves the text a little;
                    // restoring the wrong chapter moves the reader out
                    // of the chapter they are in.
                    if (anchor != null && stillFitting()) {
                        restoreAfterReflow(nav, anchor)
                    }
                }
            }
        }
    }

    // Whether this page has a picture on it at all, asked once per
    // resource that gets laid out — the same prompts, and for the same
    // reasons, as the fit above.
    //
    // Most pages of most books have no image, and this is what keeps a
    // touch on one of them from running any script at all: the answer is
    // already no when the finger lands, so the pinch goes straight to
    // resizing the text.
    LaunchedEffect(navigator) {
        val nav = navigator ?: return@LaunchedEffect
        val root = nav.publicationViewOrNull ?: return@LaunchedEffect
        var withImages: Pair<WebView, String>? = null
        merge(nav.currentLocator.map { }, layoutPasses(root)).collect {
            val web = visibleWebView(root) ?: return@collect
            // Keyed by the resource as well as by the view, because the
            // pager recycles a web view from one chapter into another and
            // the same instance is then a different document.
            val key = web to nav.currentLocator.value.href.toString()
            if (key == withImages) return@collect
            // Willing to ask until told otherwise. A wrong yes costs one
            // script evaluation on a touch; a wrong no is the feature
            // quietly not working, and the gap between a page turn and
            // this answer is exactly where a reader lands on a plate.
            touch.resourceHasImages = true
            val has = ImageAtPoint.hasImages(web)
            touch.resourceHasImages = has
            // Only a yes is remembered. A no is either the truth about a
            // page of plain text or a document that had not finished
            // loading when it was asked, and from here the two look the
            // same — so a no is asked again the next time the page moves.
            // That costs one trivial script per turn, off the touch path,
            // which is where the cost mattered; a remembered no costs the
            // whole feature on the chapter it was wrong about.
            withImages = if (has) key else null
        }
    }

    // Picking the selection up from the navigator when it tells us the
    // reader made one, and turning it into a place to put the action bar.
    //
    // The web view reports a selection several times per gesture and
    // reading one back is not cheap, so a run of reports settles before it
    // is asked; see collectSettledSelection. That saves work the reader was
    // waiting on, which matters most on electronic paper — it does nothing
    // about the platform's own magnifier and selection handles, which an
    // app hosting a web view has no say over at all.
    val selectionDrag = remember(navigator) {
        navigator?.publicationViewOrNull?.let { root ->
            SelectionEdgeDrag(
                root = root,
                enabled = {
                    extending == null && reflowableTextNow && !verticalText && !focusReadingActiveNow &&
                        !showingEndNow && !isPinching() && !touch.claimed && touch.edgeSwipe == null &&
                        sheet == ReaderSheet.NONE && contentsTab == null && searchFor == null &&
                        viewedImageNow == null && !openingImageNow && footnote == null &&
                        automaticSelection == null && defineWord == null &&
                        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                },
                scrolling = { effectiveScrollingNow },
                eInk = { eInkNow },
                onEndpoint = { rect ->
                    rect.offset(-boxInWindow.x, -boxInWindow.y)
                    extensionEnd = rect
                    lookupGesture.selectText()
                },
            )
        }
    }
    DisposableEffect(selectionDrag, lifecycle, layoutGeneration) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) selectionDrag?.cancel()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            selectionDrag?.selectionChanged(false)
        }
    }
    LaunchedEffect(navigator, selectionEvents) {
        tappedSelection = null
        // Cleared for the page being left, not only for the absence of
        // one. The flow does not replay, so a page swapped for another
        // one raises its CLEARED with nobody collecting, and a flag left
        // standing from the old page would hold the new page's drag
        // turns off for as long as the reader went without selecting
        // anything else. collectSettledSelection starts the settled
        // selection from nothing for the same reason.
        selectionActive = false
        val nav = navigator ?: run {
            selection = null
            return@LaunchedEffect
        }
        selectionEvents.onEach {
            selectionDrag?.selectionChanged(it == SelectionEvent.CHANGED)
            when (it) {
                SelectionEvent.CHANGED -> {
                    selectionActive = true
                    tappedSelection = null
                }
                SelectionEvent.CLEARED -> selectionActive = false
            }
        }.collectSettledSelection(
            settleMs = SELECTION_SETTLE_MS,
            read = { nav.currentSelection() },
            onSelection = { current ->
                if (current == null) extensionEnd = null
                if (current == null && automaticSelection == null) {
                    pendingLookup = null
                    lookupGesture.clear()
                }
                selection = current?.let {
                    ActiveSelection(
                        locator = it.locator,
                        rect = it.rect,
                    )
                }
            },
        )
    }
    LaunchedEffect(navigator, selection, extensionEnd != null) {
        val active = selection ?: return@LaunchedEffect
        if (extensionEnd == null) return@LaunchedEffect
        val nav = navigator ?: return@LaunchedEffect
        val web = nav.view?.let(::visibleWebView) ?: return@LaunchedEffect
        val serial = touch.serial
        val endpoint = SelectionExtension.visibleEndpoint(web)
        if (nav === navigatorNow && selection === active && serial == touch.serial && extensionEnd != null) {
            endpoint?.offset(-boxInWindow.x, -boxInWindow.y)
            extensionEnd = endpoint
        }
    }

    // The sentence being read aloud, marked for as long as the session
    // lasts, paused or not, so the listener can find where the voice is.
    val spoken = listening?.utterance?.takeUnless { presentation?.listenOnly == true }
    val audioNow by rememberUpdatedState(audio?.takeIf { presentation?.followsText == true })
    fun activeAudioPassage() =
        audioNow?.takeUnless { pageTranslated || focusReadingActiveNow }?.passage?.value
    fun requestReturn() {
        returnRequestedGeneration = moves.generation()
        returnRequestedAppMoves = appMoves
        returnRequested = true
    }
    AudioHighlights(
        audioDocument, audio?.takeUnless { pageTranslated || focusReadingActive }, layoutGeneration, eInk,
        onOffscreen = { landing ->
            if ((listeningPlaying || landing) && !followDetached && !returnRequested) requestReturn()
        },
    ) {
        followDetached = false
        requestReturn()
    }
    // The words a translated page could not mark itself, on a WebView too old for it.
    val spokenUnmarked = remember { MutableStateFlow<Pair<PageSentence, Locator.Text>?>(null) }
    ReaderHighlights(navigator, searchHit, spoken, spokenUnmarked, pageTranslated, focusReadingActive || audio != null)

    // The voice's sentence as a translated page names it, for the page to mark over its translation.
    val spokenOnPage = remember { MutableStateFlow<PageSentence?>(null) }
    SideEffect {
        spokenOnPage.value = spoken?.takeIf { listening.translated && !focusReadingActive }
            ?.let { SpeechKey.sentenceAt(it.text.highlight.orEmpty(), it) }
    }

    // Whether a Readium decoration owns the mark on the voice's sentence
    // rather than the page itself: a WebView too old to paint one left
    // the words to it. The decoration's own listener then takes the tap,
    // so the page's own must not, or the chrome would toggle twice.
    fun decorationOwnsSpokenMark(): Boolean {
        val left = spokenUnmarked.value ?: return false
        return left.first == spokenOnPage.value
    }

    // Whether the voice's sentence is on screen: found by the book's words,
    // or on a translated page where its translation stands.
    suspend fun spokenShowing(nav: EpubNavigatorFragment, utterance: Locator): Boolean {
        val cue = audio?.passage?.value
        if (cue != null && audioDocument != null) return audioDocument.visible(cue, audio.word.value.takeUnless { eInk })
        return if (pageTranslated) TranslatedPages.isShowing(nav, utterance) else SpokenPassage.isShowing(nav, utterance)
    }

    suspend fun spokenTarget(utterance: Locator): Locator? {
        val cue = audio?.passage?.value ?: return utterance
        return audioDocument?.anchor(cue, audio.word.value.takeUnless { eInk }, utterance)
    }

    // Whether [utterance] is still the sentence the voice is on. Read from
    // the session itself rather than the collected value, which lags a
    // resume by a recomposition: see the follow effect below.
    fun voiceOn(utterance: Locator): Boolean {
        val now = readAloudFeature.session.value ?: return false
        return now.bookId == readAloud?.bookId && now.playing && now.utterance == utterance
    }

    // The page follows the voice, but only once it has read past what
    // is on screen. A reader selecting text, or a page being rebuilt,
    // is left alone until they are done, and a reader who moved away
    // until the voice reaches the page they are on.
    val followBlocked = liveOpening != null || selection != null || tappedSelection != null

    // Away from the voice, playing or paused: the player then offers the
    // way back to it, and reading on from the page in front.
    val awayFromVoice = readAloudAway(
        voice = spoken != null,
        playing = listeningPlaying,
        followDetached = followDetached,
        pausedShowing = pausedShowing,
    )
    LaunchedEffect(
        navigator,
        spoken,
        listeningPlaying,
        followBlocked,
        followDetached,
        lifecycle,
    ) {
        val nav = navigator ?: return@LaunchedEffect
        val utterance = spoken ?: return@LaunchedEffect
        if (!listeningPlaying || followBlocked) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // The collected session can lag a resume: this effect may be
            // relaunched on the pre-sleep sentence before the flow
            // re-emits. Acting on it would take the page back to where
            // it stood when the screen went off, so the voice's own
            // state has the last word.
            if (!voiceOn(utterance)) return@repeatOnLifecycle
            if (followDetached) {
                // Detaching is noticed as the move begins, while the
                // sentence is still on screen; looking now would undo it.
                awaitPageAtRest(nav)
                currentCoroutineContext().ensureActive()
                if (!voiceOn(utterance)) return@repeatOnLifecycle
                // The answer is stale if the reader moved while it was
                // being worked out, and reattaching would pull the page
                // back to the voice on its next sentence.
                val generation = moves.generation()
                val dragAt = lastDragAt
                val showing = spokenShowing(nav, utterance)
                currentCoroutineContext().ensureActive()
                if (!voiceOn(utterance)) return@repeatOnLifecycle
                if (showing && moves.generation() == generation && lastDragAt == dragAt) {
                    followDetached = false
                }
                // Otherwise the page stays where the reader took it: going
                // after the voice is the ask below, not the follow.
                return@repeatOnLifecycle
            }
            // A move still in the air is the reader's, or the last
            // follow: going after the voice now would undo the one or
            // repeat the other. Neither the gate nor a reflow is an
            // effect key to come back on, so the sentence after this one
            // asks again.
            val since = if (gate.isGated || reflow.active) {
                IssuedMoves.NONE
            } else {
                moves.mark(SystemClock.elapsedRealtime())
            }
            if (since == IssuedMoves.NONE) return@repeatOnLifecycle
            if (spokenShowing(nav, utterance)) {
                currentCoroutineContext().ensureActive()
                if (!voiceOn(utterance)) return@repeatOnLifecycle
                // The sentence is on the page in front: nothing to follow.
                return@repeatOnLifecycle
            }
            // The book's words are not on a translated page to go to: the
            // translation shown in their place is, else their element.
            val target = if (pageTranslated) {
                TranslatedPages.shownLocator(nav, utterance) ?: utterance.copy(text = Locator.Text())
            } else {
                spokenTarget(utterance) ?: return@repeatOnLifecycle
            }
            // The page queries above ignore cancellation. On waking, the
            // run for the sentence heard before the screen went off is
            // replaced by the current one, and acting on its answer would
            // take the page back there; loaded slowly, that move is taken
            // for the reader's and the page stops following.
            currentCoroutineContext().ensureActive()
            if (!voiceOn(utterance)) return@repeatOnLifecycle
            // The reader may have dragged or turned the page while the
            // queries ran, and the effect is only relaunched for it on
            // the next frame: their state is read live instead.
            if (followDetached) return@repeatOnLifecycle
            // A move the app issued meanwhile may not have landed yet.
            // Going after the voice now would race it; the sentence after
            // this one asks again.
            if (!moves.unchangedSince(since)) return@repeatOnLifecycle
            followDetached = false
            followedAt = SystemClock.elapsedRealtime()
            navigate(nav, target, NavigatorPositionEvent.TTS_FOLLOW)
        }
    }

    // The reader asked for the voice's page, from the player or the menu.
    // Served apart from the follow above, which runs only while the voice
    // plays: a paused session comes back to its sentence too, and asking
    // never starts the voice again. A move the reader makes meanwhile
    // wins, so their page is not pulled away under them.
    LaunchedEffect(
        navigator,
        spoken,
        returnRequested,
        // A second ask after one a reader move left standing changes
        // only this.
        returnRequestedGeneration,
        followBlocked,
        lifecycle,
    ) {
        val nav = navigator ?: return@LaunchedEffect
        val utterance = spoken
        if (utterance == null) {
            // The session the ask was made for is gone.
            returnRequested = false
            return@LaunchedEffect
        }
        if (!returnRequested || followBlocked) return@LaunchedEffect
        // Paused, the voice's own state says nothing: the ask stands on the
        // session keeping this book and this sentence.
        fun stillOn(): Boolean {
            val now = readAloudFeature.session.value ?: return false
            return now.bookId == readAloud?.bookId && now.utterance == utterance
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var target: Locator
            while (true) {
                // The gate and a reflow are not effect keys to come back on:
                // the ask waits them out rather than dying on the guard.
                val since = if (gate.isGated || reflow.active) {
                    IssuedMoves.NONE
                } else {
                    moves.mark(SystemClock.elapsedRealtime())
                }
                if (since == IssuedMoves.NONE) {
                    if (!returnStillWanted()) return@repeatOnLifecycle
                    delay(READ_ALOUD_CAPTURE_WAIT_MS)
                    currentCoroutineContext().ensureActive()
                    if (!stillOn()) return@repeatOnLifecycle
                    continue
                }
                if (spokenShowing(nav, utterance)) {
                    // The page queries above ignore cancellation, and the
                    // reader may have moved while they ran: their move wins.
                    currentCoroutineContext().ensureActive()
                    if (!stillOn()) return@repeatOnLifecycle
                    if (!returnStillWanted()) return@repeatOnLifecycle
                    // A move the app issued meanwhile may not have landed
                    // yet, and would take the sentence off this page: look
                    // again rather than settle the ask over it.
                    if (!moves.unchangedSince(since)) continue
                    // The sentence is on the page in front: nothing to move.
                    returnRequested = false
                    followDetached = false
                    return@repeatOnLifecycle
                }
                // The book's words are not on a translated page to go to: the
                // translation shown in their place is, else their element.
                target = if (pageTranslated) {
                    TranslatedPages.shownLocator(nav, utterance) ?: utterance.copy(text = Locator.Text())
                } else {
                    spokenTarget(utterance) ?: return@repeatOnLifecycle
                }
                currentCoroutineContext().ensureActive()
                if (!stillOn()) return@repeatOnLifecycle
                // The page queries above ignore cancellation, and the reader
                // may have moved while they ran: their move wins.
                if (!returnStillWanted()) return@repeatOnLifecycle
                // A move the app issued meanwhile may not have landed yet.
                // Going to the voice now would race it, so look again once
                // the guard above has waited it out.
                if (moves.unchangedSince(since)) break
            }
            returnRequested = false
            followDetached = false
            followedAt = SystemClock.elapsedRealtime()
            navigate(nav, target, NavigatorPositionEvent.TTS_FOLLOW)
        }
    }

    // Paused, nothing follows the voice, so whether the reader is away from
    // its sentence is read off the page in front, once that page is at
    // rest: Readium reports a scroll a tick behind it, and the words are
    // found by what the view shows rather than by any page number.
    LaunchedEffect(navigator, spoken, listeningPlaying, pageTranslated, lifecycle) {
        val nav = navigator ?: return@LaunchedEffect
        if (listeningPlaying) {
            pausedShowing = null
            return@LaunchedEffect
        }
        val utterance = spoken ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val root = nav.publicationViewOrNull
            // A rebuilt page moves the words on screen without the locator
            // changing, where its layout can be watched at all.
            val changes = if (root != null) {
                merge(nav.currentLocator.map { }, layoutPasses(root))
            } else {
                nav.currentLocator.map { }
            }
            changes.collectLatest {
                awaitPageAtRest(nav)
                currentCoroutineContext().ensureActive()
                pausedShowing = spokenShowing(nav, utterance)
            }
        }
    }

    // While the voice plays its place is listening's, so a place held
    // from before, or one the reader browsed to while it played, would
    // be saved over it when the reader leaves. Two things moving the
    // page at once is one too many: the voice stops the page carrying
    // itself, and the page carrying itself stops the voice.
    LaunchedEffect(listeningPlaying) {
        if (listeningPlaying) {
            heldPlace.retire()
            autoScrollArmed = false
            followDetached = false
            returnRequested = false
        } else if (wasListeningPlaying) {
            heldPlace.retire()
        }
        wasListeningPlaying = listeningPlaying
    }
    var pendingFocusExitLocator by remember { mutableStateOf<Locator?>(null) }
    var pendingFocusExitGeneration by remember { mutableIntStateOf(IssuedMoves.NONE) }
    var pendingFocusExitAppMoves by remember { mutableIntStateOf(appMoves) }
    val currentAppMoves by rememberUpdatedState(appMoves)
    var lastFocusLocator by remember { mutableStateOf<Locator?>(null) }
    var wasFocusReadingActive by remember { mutableStateOf(false) }
    var focusExitCaptured by remember { mutableStateOf(false) }
    fun focusExitStillWanted(utterance: Locator): Boolean =
        pendingFocusExitLocator == utterance &&
            moves.generation() - pendingFocusExitGeneration == currentAppMoves - pendingFocusExitAppMoves

    val currentFocusLocator = focusReadingState?.locator
    LaunchedEffect(focusReadingActive, currentFocusLocator) {
        if (focusReadingActive) {
            if (!wasFocusReadingActive) {
                pendingFocusExitLocator = null
                pendingFocusExitGeneration = IssuedMoves.NONE
                pendingFocusExitAppMoves = appMoves
                focusExitCaptured = false
            }
            if (currentFocusLocator != null) lastFocusLocator = currentFocusLocator
        } else if (wasFocusReadingActive) {
            if (!focusExitCaptured) {
                val exitTarget = currentFocusLocator ?: lastFocusLocator
                pendingFocusExitLocator = exitTarget
                pendingFocusExitGeneration = moves.generation()
                pendingFocusExitAppMoves = appMoves
            }
            lastFocusLocator = null
            focusExitCaptured = false
        }
        wasFocusReadingActive = focusReadingActive
    }

    // Keep the underlying Readium navigator in sync while stepping through sentences in Focus Reading.
    LaunchedEffect(navigator, currentFocusLocator, followBlocked, pageTranslated, lifecycle) {
        val nav = navigator ?: return@LaunchedEffect
        val utterance = currentFocusLocator ?: return@LaunchedEffect
        if (!focusReadingActive || followBlocked) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (gate.isGated || reflow.active) {
                delay(READ_ALOUD_CAPTURE_WAIT_MS)
                currentCoroutineContext().ensureActive()
            }
            if (focusReadingStateFlow.value?.locator != utterance) return@repeatOnLifecycle
            val showing = spokenShowing(nav, utterance)
            currentCoroutineContext().ensureActive()
            if (focusReadingStateFlow.value?.locator != utterance) return@repeatOnLifecycle
            if (!showing) {
                val target = if (pageTranslated) {
                    TranslatedPages.shownLocator(nav, utterance) ?: utterance.copy(text = Locator.Text())
                } else {
                    utterance
                }
                currentCoroutineContext().ensureActive()
                if (focusReadingStateFlow.value?.locator != utterance) return@repeatOnLifecycle
                navigate(nav, target, NavigatorPositionEvent.READER_MOVEMENT)
            }
        }
    }

    LaunchedEffect(navigator, pendingFocusExitLocator, followBlocked, pageTranslated, lifecycle) {
        val nav = navigator ?: return@LaunchedEffect
        val utterance = pendingFocusExitLocator ?: return@LaunchedEffect
        if (followBlocked) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (gate.isGated || reflow.active) {
                delay(READ_ALOUD_CAPTURE_WAIT_MS)
                currentCoroutineContext().ensureActive()
            }
            if (!focusExitStillWanted(utterance)) {
                pendingFocusExitLocator = null
                return@repeatOnLifecycle
            }
            val showing = spokenShowing(nav, utterance)
            currentCoroutineContext().ensureActive()
            if (!focusExitStillWanted(utterance)) {
                pendingFocusExitLocator = null
                return@repeatOnLifecycle
            }
            val target = if (pageTranslated) {
                TranslatedPages.shownLocator(nav, utterance) ?: utterance.copy(text = Locator.Text())
            } else {
                utterance
            }
            if (!showing) {
                currentCoroutineContext().ensureActive()
                if (!focusExitStillWanted(utterance)) {
                    pendingFocusExitLocator = null
                    return@repeatOnLifecycle
                }
                followDetached = false
                followedAt = SystemClock.elapsedRealtime()
                navigate(nav, target, NavigatorPositionEvent.LOCAL_JUMP)
                // Count this self-issued LOCAL_JUMP so focusExitStillWanted stays true
                // unless the user moves again while waiting for layout to settle.
                pendingFocusExitGeneration = moves.generation()
                pendingFocusExitAppMoves = currentAppMoves
                delay(READ_ALOUD_CAPTURE_WAIT_MS)
                settleLayout()
            } else {
                followDetached = false
            }
            if (focusExitStillWanted(utterance)) {
                val native = nav.currentLocator.value
                val captured = if (effectiveScrollingNow) scrolledPlace(nav) else capture(nav, native)
                val saved = focusExitLocatorToSave(
                    exitLocator = utterance,
                    pageLocator = captured,
                    pageTranslated = pageTranslated,
                ).let(onProgressAction.prepareLocator)
                if (focusExitStillWanted(utterance)) {
                    publishCaptured(
                        nav,
                        saved,
                        NavigatorPositionEvent.LOCAL_JUMP,
                        expectedNative = native.takeUnless { effectiveScrollingNow },
                    )
                }
            }
            pendingFocusExitLocator = null
        }
    }
    LaunchedEffect(autoScrollArmed) {
        if (autoScrollArmed && listeningPlayingNow) readAloudFeature.pause()
        if (autoScrollArmed && focusReadingActiveNow) onFocusReadingActionNow.stop()
    }
    // Coming back to a book whose voice played on while it was out of
    // sight (the screen off, another app) finds the page where the voice
    // is, wherever the reader had left it. Focus Reading pauses when
    // backgrounded.
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> followDetached = false
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    onFocusReadingActionNow.pauseForBackground()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    // Listening saves the sentence it reached, measured off no page: its
    // progression counts paragraphs rather than screens, so reopening
    // lands near it but not on it, and it carries no BookOrbit CFI. Once
    // the voice has stopped and that page is in front of the reader, it
    // is shown and saved again as an exact anchor.
    suspend fun capturePausedPage(nav: EpubNavigatorFragment, reading: ReaderReadAloud) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // A move still in the air lands first: the reader's own is
            // saved over the place heard, and showing the heard page
            // now would undo it.
            suspend fun settledMark(): Int {
                while (true) {
                    reflow.awaitPlayerLayout(::bottomReserveApplied)
                    val mark = moves.mark(SystemClock.elapsedRealtime())
                    if (mark != IssuedMoves.NONE) return mark
                    delay(READ_ALOUD_CAPTURE_WAIT_MS)
                }
            }
            while (gate.isGated) delay(READ_ALOUD_CAPTURE_WAIT_MS)
            val before = settledMark()
            // A translated page holds no exact anchor in the book's words:
            // the place stays the sentence listening saved (ADR 45) until
            // the book's words are back, when this runs again.
            if (pageTranslated) return@repeatOnLifecycle
            val heard = reading.awaitingCapture() ?: return@repeatOnLifecycle
            fun stillPending(mark: Int) = reading.awaitingCapture() === heard &&
                moves.unchangedSince(mark) && bottomReserveApplied() && !reflow.active
            if (!spokenShowing(nav, heard)) {
                val target = spokenTarget(heard) ?: return@repeatOnLifecycle
                currentCoroutineContext().ensureActive()
                if (!stillPending(before)) return@repeatOnLifecycle
                navigate(nav, target, NavigatorPositionEvent.TTS_FOLLOW)
                delay(READ_ALOUD_CAPTURE_WAIT_MS)
                settleLayout()
            }
            // Taken after this effect's own move, so only a later one,
            // the reader's, stops the capture.
            val since = settledMark()
            if (!stillPending(since) || !spokenShowing(nav, heard)) {
                return@repeatOnLifecycle
            }
            val native = nav.currentLocator.value
            val captured = if (effectiveScrollingNow) scrolledPlace(nav) else capture(nav, native)
            captured ?: return@repeatOnLifecycle
            currentCoroutineContext().ensureActive()
            if (!stillPending(since)) return@repeatOnLifecycle
            val saved = publishCaptured(
                nav,
                captured,
                NavigatorPositionEvent.LISTENING_CAPTURE,
                expectedNative = native.takeUnless { effectiveScrollingNow },
                stillWanted = { stillPending(since) },
            )
            if (saved) reading.captured(captured)
        }
    }

    // The book's words go back on the page in the effect below.
    fun stopTranslatingPage() {
        pageTranslationStarts.incrementAndGet()
        pageTranslation?.let {
            it.stop()
            restoringPageTranslation = it
        }
        pageTranslation = null
    }

    // Shown for a moment when a book reopens translated, so the reader sees why.
    var translationResumedCue by remember { mutableStateOf(false) }

    // The book is saved as translated, whether or not this opening has put a translation on the page yet.
    var translationMarked by remember { mutableStateOf(false) }

    // The reader turned translation off for this book: it opens in its own words from now on.
    fun stopTranslatingBook() {
        // The voice reads the translation: it goes quiet before the book's words come back,
        // and a start still on its way for this book, which may read it translated, is given up.
        if (listeningTranslatedNow) readAloudFeature.stop()
        readAloud?.bookId?.let(readAloudFeature::cancelChoice)
        stopTranslatingPage()
        translationResumedCue = false
        translationMarked = false
        val appContext = context.applicationContext
        pageTranslationModes.forget {
            ContextCompat.getMainExecutor(appContext).execute {
                Toast.makeText(appContext, R.string.translation_page_forget_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    suspend fun startReadAloudFromHere(
        reading: ReaderReadAloud,
        startingPoint: suspend () -> Locator,
    ) {
        // A session opening full page disposes the navigator, as Listen only does.
        if (readAloudFeature.playerSize.filterNotNull().first() == PlayerSize.FULL) holdReaderScrolledPlace()
        var attempt = pageTranslationStarts.get()
        val run = pageTranslation
        if (
            run != null &&
            handoffPageTranslationToReadAloud(
                start = reading.start,
                translations = run.translations,
                source = run.translator.source,
                target = run.translator.target,
                startingPoint = startingPoint,
                isCurrent = { pageTranslation === run && pageTranslated },
            )
        ) {
            return
        }
        if (pageTranslationStarts.get() != attempt) return
        if (pageTranslated) {
            stopTranslatingBook()
            attempt = pageTranslationStarts.get()
            val restored = withTimeoutOrNull(RESTORE_WAIT_MS) {
                snapshotFlow { pageTranslated }.first { !it }
            }
            if (restored == null) {
                Toast.makeText(context, R.string.read_aloud_notice_unavailable, Toast.LENGTH_SHORT).show()
                return
            }
        }
        startReadAloudIfCurrent(
            startingPoint = startingPoint,
            isCurrent = { pageTranslationStarts.get() == attempt },
            start = { reading.start(it, null) },
        )
    }

    // The first sentence on screen, measured on the words shown now.
    suspend fun placeOnScreen(nav: EpubNavigatorFragment): Locator? =
        if (effectiveScrollingNow) scrolledPlace(nav) else capture(nav, nav.currentLocator.value)

    suspend fun readPageAloud(reading: ReaderReadAloud, opening: Boolean) {
        returnRequested = false
        val nav = navigatorNow ?: return
        val attempt = pageTranslationStarts.get()
        fun current() = navigatorNow === nav && pageTranslationStarts.get() == attempt
        val captured = if (opening) {
            awaitOpeningPlace(
                awaitRest = { awaitPageAtRest(nav) },
                wanted = ::current,
                capture = { if (reflow.active) null else placeOnScreen(nav) },
                settle = { settleLayout() },
            )
        } else {
            placeOnScreen(nav)
        }
        if (!current()) return
        if (captured == null) {
            if (opening) Toast.makeText(context, R.string.read_aloud_notice_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        startReadAloudFromHere(reading) { SpokenPassage.startingPoint(nav, captured) }
    }

    val pageReader = readAloud?.takeIf { readAloudFeature.isAvailable && reflowableText }
    val readAloudFromHere: (() -> Unit)? = pageReader?.let { reading ->
        { effectScope.launch(start = CoroutineStart.UNDISPATCHED) { readPageAloud(reading, opening = false) } }
    }

    var translationResolved by remember(navigator) { mutableStateOf(false) }
    @Composable
    fun narrationAction() = audiobookAction(
        readAloud, audioDocument, reflowableText && !pageTranslated && !focusReadingActive, { gate.isGated },
        openingReady = bookOrbitFallback == null,
        alignOpening = align@{ start ->
            if (onBookSyncAction.syncedOpening == null) return@align OpeningAudio(start)
            val pending = openingAudioPending ?: return@align null
            val nav = navigatorNow ?: return@align null
            if (!pending.accepts(currentAudio(), moves.generation() - appMoves)) return@align null
            val drag = lastDragAt
            val target = pending.target
            val page = syncedViewport(
                target, syncedLocator(nav), { pageTranslated },
                { showsSyncedPlace(nav, target, effectiveScrollingNow) },
                { audioDocument?.viewport(false) },
            ) ?: return@align null
            val aligned = start.alignedTo(page) ?: return@align null
            OpeningAudio(aligned) {
                navigatorNow === nav && lastDragAt == drag && openingAudioPending === pending &&
                    pending.accepts(currentAudio(), moves.generation() - appMoves)
            }
        },
        translationResolved = rememberUpdatedState(translationResolved),
        settlePlace = holdReaderScrolledPlace,
        onSpeak = {
            chromeVisible = false
            when {
                pageReader == null -> Toast.makeText(context, R.string.read_aloud_notice_unavailable, Toast.LENGTH_SHORT).show()
                !readAloudConfigured -> readAloudSetup = true
                // A failed translation restore must not be bypassed by the chooser's voice action.
                readAloud?.listeningRequest == ListeningRequest.Start && !translationResolved ->
                    Toast.makeText(context, R.string.read_aloud_notice_unavailable, Toast.LENGTH_SHORT).show()
                else -> readPageAloud(pageReader, opening = true)
            }
        },
    ) {
        autoScrollArmed = false
        chromeVisible = false
        followDetached = false
    }

    val audioAction = narrationAction()
    fun narrate(dismiss: (() -> Unit)? = null, speak: () -> Unit) {
        if (audioAction == null) {
            dismiss?.invoke()
            speak()
        } else {
            audioAction(dismiss) {
                if (readAloudConfigured) speak() else readAloudSetup = true
            }
        }
    }

    // Starts standalone Focus Reading from the current page.
    // Disabled while page translation is active because FocusReadingCursor
    // walks the publication's original XHTML rather than translated swaps.
    val focusReadingFromHere: (() -> Unit)? = if (reflowableText && !pageTranslated) {
        {
            autoScrollArmed = false
            readAloudFeature.stop()
            returnRequested = false
            focusHudVisible = false
            chromeVisible = false
            val attempt = pageTranslationStarts.get()
            effectScope.launch(start = CoroutineStart.UNDISPATCHED) {
                val nav = navigatorNow ?: return@launch
                val captured = if (effectiveScrollingNow) {
                    scrolledPlace(nav) ?: return@launch
                } else {
                    capture(nav, nav.currentLocator.value)
                }
                if (
                    pageTranslationStarts.get() != attempt ||
                    navigatorNow !== nav ||
                    !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                ) {
                    return@launch
                }
                val startLocator = SpokenPassage.startingPoint(nav, captured)
                if (
                    pageTranslationStarts.get() != attempt ||
                    navigatorNow !== nav ||
                    !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                ) {
                    return@launch
                }
                onFocusReadingAction.start(startLocator)
            }
        }
    } else {
        null
    }

    fun exitFocusReading() {
        val exitTarget = focusReadingState?.locator ?: lastFocusLocator
        if (exitTarget != null) {
            pendingFocusExitLocator = exitTarget
            pendingFocusExitGeneration = moves.generation()
            pendingFocusExitAppMoves = appMoves
        }
        focusExitCaptured = true
        focusHudVisible = false
        onFocusReadingAction.stop()
    }

    /**
     * Translates the page sentence by sentence from [selection] on, the
     * way read aloud reads it, in place of the book's words. Read aloud
     * goes quiet first: it would be reading words no longer shown. True
     * once the run is on the page; any start, stop or read aloud coming
     * meanwhile, or another navigator, makes it give up.
     */
    suspend fun startTranslatingPage(nav: EpubNavigatorFragment, selection: Locator, source: String?, target: String): Boolean {
        val report = context.container.usageReporting.beginSession(mapOf("scope" to "page", "purpose" to "user", "translation_provider" to translate.reportingProvider()))
        report(com.chmouel.liseur.insights.UsageEvent.TRANSLATION_REQUESTED)
        report(com.chmouel.liseur.insights.UsageEvent.PAGE_TRANSLATION_STARTED)
        // This book read aloud in these languages: the page takes up the voice's translations.
        val shared = readAloud?.bookId?.let(readAloudFeature::translation)
            ?.takeIf { it.source == source && it.target == target }
        if (shared == null) readAloudFeature.stop()
        if (focusReadingActiveNow) onFocusReadingActionNow.stop()
        stopTranslatingPage()
        val attempt = pageTranslationStarts.get()
        return startPageTranslation(
            open = {
                shared?.translations?.takeIf { it.acquire() }
                    ?: translate.openPage(source, target, bookUrl ?: readAloud?.bookId)?.let {
                        SentenceTranslations(it, pageTranslations, PublicationContext.preceding(publication, source), bookFacts)
                    }
            },
            close = SentenceTranslations::release,
            prepare = { SpokenPassage.startingPoint(nav, selection) },
            wanted = { attempt == pageTranslationStarts.get() && navigatorNow === nav },
        ) { translations, start ->
            val run = PageTranslation<Locator>(effectScope, translations, { place ->
                PublicationContext.sentences(publication, place, source)
            }, behind = { sentence -> navigatorNow?.let { TranslatedPages.behind(it, sentence) } ?: false },
                onOutcome = { ready ->
                    val event = if (ready) com.chmouel.liseur.insights.UsageEvent.PAGE_TRANSLATION_READY
                    else com.chmouel.liseur.insights.UsageEvent.PAGE_TRANSLATION_HALTED
                    report(event)
                })
            cachedBookOrbitCfi = null
            // A place measured on the book's words is no longer the page's, nor will one measured from now on be.
            heldPlace.retire()
            pageTranslated = true
            pageTranslatedTurns++
            // The page's length changes under the footer's screen count.
            layoutGeneration++
            pageTranslation = run
            run.start(start, TranslatedPages.key(start))
            pageTranslationModes.remember(PageTranslationModes.Mode(source, target))
            translationMarked = true
        }
    }

    fun translatePage(selection: Locator, source: String?, target: String) {
        val nav = navigatorNow ?: return
        effectScope.launch { startTranslatingPage(nav, selection, source, target) }
    }

    /**
     * The run's languages, service or model changed from its bar: [save]
     * stores the choice, the book's words come back, and the page is
     * translated again from its first sentence on screen.
     */
    fun changeTranslation(source: String?, target: String, save: suspend () -> Unit) {
        val asked = pageTranslationStarts.get()
        effectScope.launch {
            save()
            // A Stop pressed while saving stays stopped.
            if (pageTranslationStarts.get() != asked) return@launch
            stopTranslatingPage()
            // Taken before the wait: a start or read aloud meanwhile supersedes this change.
            val attempt = pageTranslationStarts.get()
            // Measured on the book's words, with the restore finished rather than cut short by the new run.
            if (pageTranslated) {
                withTimeoutOrNull(RESTORE_WAIT_MS) { snapshotFlow { pageTranslated }.first { !it } } ?: run {
                    Toast.makeText(context, R.string.translation_page_change_failed, Toast.LENGTH_SHORT).show()
                    return@launch
                }
            }
            if (pageTranslationStarts.get() != attempt) return@launch
            val nav = navigatorNow ?: return@launch
            val place = placeOnScreen(nav) ?: return@launch
            if (pageTranslationStarts.get() != attempt || navigatorNow !== nav) return@launch
            startTranslatingPage(nav, place, source, target)
        }
    }

    // A book left translated opens translated, once its page is where the
    // reader left it. Only until something else starts or stops a run on
    // this screen: from then on that is what the reader asked for.
    suspend fun restorePageTranslation(nav: EpubNavigatorFragment) {
        if (!reflowableText || pageTranslationStarts.get() != 0) return
        val mode = pageTranslationModes.saved() ?: return
        translationMarked = true
        // Read aloud, already on in the book's own words, asked for them.
        // Read in translation, the page shows what the voice says again.
        if (listeningNow && !listeningTranslatedNow) {
            stopTranslatingBook()
            return
        }
        fun wanted() = pageTranslationStarts.get() == 0 && navigatorNow === nav && !(listeningNow && !listeningTranslatedNow)
        // The gate opening means the restore may go on, not that the page is ready.
        while (gate.isGated) settleLayout()
        val start = awaitOpeningPlace(
            awaitRest = { awaitPageAtRest(nav) },
            wanted = ::wanted,
            capture = {
                when {
                    reflow.active -> null
                    effectiveScrollingNow -> scrolledPlace(nav)
                    else -> nav.currentLocator.value
                }
            },
            settle = { settleLayout() },
        ) ?: return
        if (startTranslatingPage(nav, start, mode.source, mode.target)) translationResumedCue = true
    }

    val listeningAndTranslationEffects: @Composable () -> Unit = {
        LaunchedEffect(navigator, liveOpening?.target, onBookSyncAction.syncedOpening, audio) {
            val pending = liveOpening ?: return@LaunchedEffect
            if (onBookSyncAction.syncedOpening == null) return@LaunchedEffect
            val nav = navigator ?: return@LaunchedEffect
            val playback = audio ?: return@LaunchedEffect
            if (!pending.accepts(playback, moves.generation() - appMoves)) {
                openingAudioPending = null
                return@LaunchedEffect
            }
            prepareSyncedMove()
            val revision = playback.pausedMoveRevision
            val drag = lastDragAt
            while (gate.isGated) delay(75L)
            if (drag == lastDragAt && openingAudioPending === pending && playback.pausedMoveRevision == revision &&
                pending.accepts(playback, moves.generation() - appMoves)
            ) {
                playback.followArrival(nav, pending.target)
            }
            openingAudioPending = null
        }

        LaunchedEffect(navigator) {
            if (navigator == null || readAloud == null) return@LaunchedEffect
            snapshotFlow { appliedBottomReserve }.drop(1).collectLatest {
                val readerMoves = moves.generation() - appMoves
                val follow = readAloud.shouldFollowAfterResize(reflow, ::bottomReserveApplied) {
                    followDetached || moves.generation() - appMoves != readerMoves
                }
                if (follow) requestReturn()
            }
        }

        if (readAloud != null) ListeningAfterOpening(
            readAloud, listening, liveOpening,
            capturePausedPage = {
                LaunchedEffect(navigator, listening == null, lifecycle, pageTranslated) {
                    capturePausedPage(navigator ?: return@LaunchedEffect, readAloud)
                }
            },
        ) {
            LaunchedEffect(navigator, readAloudConfigured, listening != null, audio) {
                val reading = readAloud
                navigator ?: return@LaunchedEffect
                if (reading.listeningRequest != null && reading.listeningRequest != ListeningRequest.Resume) return@LaunchedEffect
                if (!readAloudFeature.isAvailable || (!readAloudConfigured && listening?.audiobook == null)) return@LaunchedEffect
                reading.unblocked.collect {
                    while (gate.isGated) delay(READ_ALOUD_CAPTURE_WAIT_MS)
                    if (!pageTranslated || (reading.listeningRequest == ListeningRequest.Resume && listeningTranslatedNow)) {
                        // A restored voice opens in the remembered size, full page disposing the navigator.
                        if (readAloudFeature.playerSize.filterNotNull().first() == PlayerSize.FULL) {
                            holdReaderScrolledPlace()
                        }
                        reading.continueListening()
                    }
                }
            }
        }

        LaunchedEffect(navigator) {
            val nav = navigator ?: return@LaunchedEffect
            restorePageTranslation(nav)
            // Starting in the original language would clear a saved translation that failed to reopen.
            translationResolved = !translationMarked || pageTranslation != null
        }

        LaunchedEffect(translationResumedCue) {
            if (!translationResumedCue) return@LaunchedEffect
            val shown = chromeVisible
            withTimeoutOrNull(TRANSLATION_RESUMED_CUE_MS) { snapshotFlow { chromeVisible }.first { it != shown } }
            translationResumedCue = false
        }

        // Read aloud in the book's own words has a translated page give them
        // back, and the book no longer opens translated. A start still on its
        // way is called off either way. Read in translation, the page stays.
        LaunchedEffect(listening != null, listening?.translated == true) {
            if (listening == null || listening.translated) return@LaunchedEffect
            if (pageTranslation != null || pageTranslated || translationMarked) stopTranslatingBook() else stopTranslatingPage()
        }

        val eInkPage = LocalEInk.current
        LaunchedEffect(navigator, pageTranslation) {
            val nav = navigator ?: return@LaunchedEffect
            val run = pageTranslation
            if (run != null) {
                TranslatedPages.follow(nav, run, translatedViews, eInkPage, spokenOnPage, spokenUnmarked) {
                    translatedRewrites.value++
                }
            } else if (pageTranslated) {
                TranslatedPages.restore(nav, translatedViews) {
                    // Measured on translated words, and maybe still in flight.
                    heldPlace.retire()
                    restoringPageTranslation = null
                    pageTranslated = false
                    pageTranslatedTurns++
                    layoutGeneration++
                }
            }
        }
        DisposableEffect(Unit) { onDispose { pageTranslation?.stop() } }
    }
    listeningAndTranslationEffects()

    LaunchedEffect(navigator, decorations, pageTranslated, translation) {
        val nav = navigator ?: return@LaunchedEffect
        if (pageTranslated && decorations.isNotEmpty()) {
            // Only attached views are asked, so a newly shown chapter needs its marks too.
            val chapter = nav.currentLocator.map { ResourceAddress.canonicalPath(it.href.toString()) }.distinctUntilChanged()
            merge(translatedRewrites, chapter).collectLatest {
                val shown = TranslatedPages.visibleHighlights(nav, decorations)
                // A swap replaces text nodes and invalidates Readium's ranges even
                // when the saved quotes are unchanged.
                nav.applyDecorations(emptyList(), DECORATION_GROUP)
                if (shown.isNotEmpty()) nav.applyDecorations(shown, DECORATION_GROUP)
            }
        } else {
            nav.applyDecorations(decorations, DECORATION_GROUP)
        }
    }

    // A mark tapped in one rendition is not drawn in another.
    LaunchedEffect(translation) { tappedSelection = null }

    LaunchedEffect(annotations) {
        tappedSelection = tappedSelection?.let { active ->
            annotations.firstOrNull { it.id == active.existing?.id }?.let {
                active.copy(existing = it)
            }
        }
    }

    LaunchedEffect(initialEditAnnotationId, annotations) {
        val id = initialEditAnnotationId ?: return@LaunchedEffect
        val annotation = annotations.firstOrNull { it.id == id } ?: return@LaunchedEffect
        val locator = annotation.noteLocator() ?: return@LaunchedEffect
        onInitialEditAnnotationHandled()
        noteFor = ActiveSelection(locator, rect = null, existing = annotation)
    }

    DisposableEffect(navigator) {
        val nav = navigator
        val listener = object : DecorableNavigator.Listener {
            override fun onDecorationActivated(event: DecorableNavigator.OnActivatedEvent): Boolean {
                // Readium calls this from its JavaScript bridge thread.
                linkClicks.markConsumed()
                effectScope.launch {
                    if (nav == null || navigatorNow !== nav || isPinching()) return@launch
                    val annotation = annotationsNow.firstOrNull { it.id == event.decoration.id }
                        ?: return@launch
                    val locator = annotation.locator() ?: return@launch
                    // Decoration bounds belong to the inset publication
                    // view; the popup is placed in the reader's root.
                    val origin = IntArray(2)
                    val root = nav.publicationViewOrNull ?: return@launch
                    root.getLocationInWindow(origin)
                    val rect = event.rect?.let {
                        RectF(it).apply {
                            offset(origin[0] - boxInWindow.x, origin[1] - boxInWindow.y)
                        }
                    }
                    onSelectionDismissed()
                    nav.clearSelection()
                    selection = null
                    extending = null
                    extensionEnd = null
                    tappedSelection = ActiveSelection(locator, rect, annotation)
                    tappedAt = SystemClock.elapsedRealtime()
                    chromeVisible = false
                }
                return true
            }
        }
        nav?.addDecorationListener(DECORATION_GROUP, listener)
        // A tap on the sentence being read raises the chrome, and with it
        // the player, rather than turning the page under the voice.
        val spokenListener = object : DecorableNavigator.Listener {
            override fun onDecorationActivated(event: DecorableNavigator.OnActivatedEvent): Boolean {
                // Same thread, same click dispatch, as the annotations
                // listener above; marking here is what keeps one tap from
                // both raising the chrome and following a link.
                linkClicks.markConsumed()
                effectScope.launch {
                    if (nav == null || navigatorNow !== nav || isPinching()) return@launch
                    chromeVisible = !chromeVisible
                }
                return true
            }
        }
        nav?.addDecorationListener(READ_ALOUD_DECORATION_GROUP, spokenListener)
        onDispose {
            nav?.removeDecorationListener(listener)
            nav?.removeDecorationListener(spokenListener)
        }
    }

    // The live place a tapped link started from, captured here because
    // the machinery is this screen's: scrolledPlace and captureExactly,
    // never the navigator's published position, which is debounced and
    // names where the reader was a moment ago. Without an exact place a
    // same-document link can still be followed, but cannot offer a way
    // back to an unverified position. Stale requests are still dropped.
    DisposableEffect(linkTaps) {
        linkTaps.captureOrigin = linkCapture@{ request, generation, resourceHref ->
            val nav = navigatorNow ?: return@linkCapture null
            val native = nav.currentLocator.value
            val guarding = resourceHref ?: native.href.toString()
            // The emitting resource must still be the one the navigator
            // is showing — the gate before the tap was best-effort, and
            // this is the same question asked again after the capture's
            // suspension.
            if (resourceHref != null && native.href.toString() != resourceHref) {
                return@linkCapture null
            }
            val place = if (effectiveScrollingNow) {
                scrolledPlace(nav)
            } else {
                captureExactly(nav, native)
            }
            currentCoroutineContext().ensureActive()
            if (navigatorNow !== nav || nav.currentLocator.value.href.toString() != guarding) {
                return@linkCapture null
            }
            if (request != linkTaps.latestRequest() || !moves.unchangedSince(generation)) {
                return@linkCapture null
            }
            LinkTaps.Origin(place) {
                navigatorNow === nav &&
                    nav.currentLocator.value.href.toString() == guarding &&
                    request == linkTaps.latestRequest() &&
                    moves.unchangedSince(generation)
            }
        }
        onDispose { linkTaps.captureOrigin = null }
    }

    // Tracked rather than read: the setting arrives with the book, and
    // asking a nullable navigator for it from the composition would make
    // the read itself conditional.
    LaunchedEffect(navigator) {
        val nav = navigator
        if (nav == null) {
            verticalText = false
            return@LaunchedEffect
        }
        nav.settings.collect { verticalText = it.verticalText }
    }

    /*
     * The page carrying itself.
     *
     * One predicate decides whether it moves, and it is written here in
     * one place rather than scattered through the screen, because the
     * pause ADR 6 asks for *is* the predicate: a tap raises the chrome,
     * the chrome is in the list, the page stops. Touch it again, the
     * chrome goes, the page carries on. A drag is a finger down, so the
     * text goes where the reader puts it and picks up from there.
     *
     * The pause button on the on-page controls (ADR 40) is one more
     * entry in the same list rather than a mechanism of its own. An
     * offer the reader has not answered — a pill, a dialog — holds the
     * page still too: a decision taken about a page that has moved on is
     * a decision about nothing.
     */
    val codexPanel = companion?.codex?.panel?.collectAsStateWithLifecycle()?.value
    val codexEnabled = companion?.codex?.enabled?.collectAsStateWithLifecycle()?.value == true
    val storyAvailable = companion?.storyAvailable?.collectAsStateWithLifecycle()?.value == true
    val companionPeek = companion?.peek?.collectAsStateWithLifecycle()?.value
    val canAutoScroll = autoScrollArmed &&
        // The player can open its own voice chooser when the book needs another language.
        LocalWindowInfo.current.isWindowFocused &&
        extending == null &&
        !autoScrollPaused &&
        !pinnedBookmarkCapturing &&
        effectiveScrolling &&
        !chromeVisible &&
        !fingerDown &&
        !showingEnd &&
        sheet == ReaderSheet.NONE &&
        contentsTab == null &&
        searchFor == null &&
        goToOpening == null &&
        !clearingTranslations &&
        !translationSettingsOpen &&
        !readAloudSetup &&
        footnote == null &&
        selection == null &&
        tappedSelection == null &&
        noteFor == null &&
        bookNoteEditor == null &&
        defineWord == null &&
        dictionaryTranslation == null &&
        jumpBack == null &&
        catchUp == null &&
        codexPanel?.visible != true &&
        companionPeek == null &&
        // A picture over the page is modal to a finger and to a screen
        // reader; it has to be modal to the clock as well, or the book
        // scrolls on underneath it and the reader comes back somewhere
        // they never asked to be.
        viewedImage == null &&
        !openingImage &&
        !blockedByDialog

    // Arming is a decision taken in a sheet, and the page it applies to
    // is behind the sheet. Get out of the way so the reader can see what
    // they asked for.
    LaunchedEffect(autoScrollArmed) {
        autoScrollPaused = false
        if (autoScrollArmed) {
            companion?.endPeek?.invoke()
            sheet = ReaderSheet.NONE
            chromeVisible = false
            autoScrollControlsPoke += 1
        }
    }

    // The on-page controls stay a moment after they were last touched,
    // then get out of the text's way. The wait is the one a reader who
    // needs longer to find a control has asked the system for.
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(autoScrollControlsPoke) {
        if (autoScrollControlsPoke == 0) return@LaunchedEffect
        autoScrollControlsLinger = true
        delay(
            accessibility?.calculateRecommendedTimeoutMillis(
                AUTO_SCROLL_CONTROLS_LINGER_MS,
                containsIcons = true,
                containsText = true,
                containsControls = true,
            ) ?: AUTO_SCROLL_CONTROLS_LINGER_MS,
        )
        autoScrollControlsLinger = false
    }

    // A book that stops being scrolled has nothing to scroll. Switching
    // to pages while the text was moving would otherwise leave the
    // switch on with nothing behind it.
    LaunchedEffect(effectiveScrolling) {
        if (!effectiveScrolling) autoScrollArmed = false
    }

    /*
     * Saving the reader's place while the page never stops.
     *
     * Readium notices a scroll through the web view's own
     * `onScrollChanged` and answers it with a *debounced* location
     * notification — a hundred milliseconds of stillness. A finger drag
     * always ends, so that debounce always lands. A page carrying itself
     * never stops, so it never lands at all, and the reader's place
     * would stay wherever they last lifted a finger.
     *
     * So the loop asks for the location itself, on its own clock, with
     * `scrolledPlace` — the same question the debounce would have asked,
     * just asked on time, and answered with a distance the navigator's
     * own answer does not carry. It is asked off the frame loop so the
     * page does not hitch waiting for a round trip into the document.
     */
    val autoScrollRunning by rememberUpdatedState(canAutoScroll)
    val density = LocalDensity.current.density

    LaunchedEffect(
        navigator,
        canAutoScroll,
        prefs.autoScrollSpeed,
        prefs.fontSize,
        density,
        lifecycle,
    ) {
        if (!canAutoScroll) return@LaunchedEffect
        val nav = navigator ?: return@LaunchedEffect
        val root = nav.publicationViewOrNull ?: return@LaunchedEffect
        val ticker = AutoScrollTicker()
        val webViews = visibleWebViewCache(root)
        // The pace cannot change under the loop: every term of it is a
        // key of this effect, so a reader who moves the slider gets a
        // new loop rather than a new number in the old one. Working it
        // out sixty times a second to arrive at the same answer is the
        // sort of arithmetic a frame should not be spending itself on.
        val pixelsPerSecond = AutoScrollSpeed.dpPerSecond(
            step = prefs.autoScrollSpeed,
            fontSize = prefs.fontSize,
        ) * density
        // RESUMED and not merely STARTED: a reader looking at something
        // else on a split screen is not reading this, and the page they
        // come back to should be the page they left.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            ticker.reset()
            var savedAtNanos = 0L
            var saving = false
            // The place kept for the pause outlives this loop, and a
            // book moved to another chapter while the reader was away
            // moved without anyone here to see it: the flow below only
            // starts watching now, and its first value is the state of
            // things rather than news. A locator from a chapter that is
            // no longer open is not the reader's place in this one.
            if (heldPlace.current()?.href != nav.currentLocator.value.href) {
                heldPlace.retire()
            }
            // Two events, told apart because they are not the same news.
            // Invalidating costs nothing and can be said too often —
            // the next frame simply looks the view up again — so it
            // rides both a new position and a layout pass, the pair
            // this screen already trusts elsewhere: Readium reports
            // arriving at a resource before laying it out, and a view
            // that does not exist yet cannot be found.
            launch {
                merge(nav.currentLocator.map { }, layoutPasses(root)).collect {
                    webViews.invalidate()
                }
            }
            // A chapter change, on the other hand, is rare and means
            // something: the carried fraction belongs to the page that
            // has gone, and so does the place kept for the pause.
            // Hanging that off every position — they arrive as the
            // reader moves within a chapter — would reset the pace
            // constantly and throw the pause position away for nothing.
            launch {
                nav.currentLocator
                    .map { it.href }
                    .distinctUntilChanged()
                    .drop(1)
                    .collect {
                        ticker.reset()
                        savedAtNanos = 0L
                        heldPlace.retire()
                    }
            }
            while (true) {
                val now = withFrameNanos { it }
                val web = webViews.current() ?: continue
                val vertical = nav.settings.value.verticalText
                val pixels = ticker.step(nowNanos = now, pixelsPerSecond = pixelsPerSecond)
                if (pixels <= 0) continue
                if (!saving && now - savedAtNanos >= AUTO_SCROLL_SAVE_NANOS) {
                    savedAtNanos = now
                    saving = true
                    launch {
                        try {
                            val since = heldPlace.mark()
                            val captured = scrolledPlace(nav)
                            // One question decides both: a measurement
                            // the reader has already moved past is not
                            // worth keeping, and publishing it would
                            // carry them back to it.
                            if (captured != null && heldPlace.hold(captured, since)) {
                                // Auto-scroll is reading, so it teaches
                                // the pace estimator and counts as time
                                // spent, which READER_MOVEMENT is what
                                // carries.
                                publishCaptured(
                                    nav,
                                    captured,
                                    NavigatorPositionEvent.READER_MOVEMENT,
                                )
                            }
                        } catch (e: CancellationException) {
                            // The loop is going down anyway, and a
                            // cancelled measurement is not an answer.
                            throw e
                        } catch (_: Exception) {
                            // A failed round trip must not take the loop
                            // down with it: this coroutine is the loop's
                            // child, and an exception here would cancel
                            // its parent and stop the page for good.
                        } finally {
                            saving = false
                        }
                    }
                }
                // Later text lies below in a book set in lines across,
                // and to the left in one set in lines down — the same
                // convention ScrollEdgeTurner reads its drags by.
                val atEnd = if (vertical) {
                    !web.canScrollHorizontally(-1)
                } else {
                    !web.canScrollVertically(1)
                }
                if (atEnd) {
                    // The last lines have only just arrived. Leave them
                    // on screen for as long as they took to get there.
                    val viewport = if (vertical) web.width else web.height
                    val moved = carryIntoNextChapter(
                        nav = nav,
                        pageTurner = pageTurner,
                        dwellMillis = dwellMillis(viewport, pixelsPerSecond),
                    )
                    ticker.reset()
                    savedAtNanos = 0L
                    heldPlace.retire()
                    webViews.invalidate()
                    if (!moved) {
                        autoScrollArmed = false
                        return@repeatOnLifecycle
                    }
                    continue
                }
                if (vertical) web.scrollBy(-pixels, 0) else web.scrollBy(0, pixels)
            }
        }
    }

    /*
     * The place a manually scrolled book has got to, kept for the pause.
     *
     * A page carried by a finger does stop, so Readium's debounce does
     * land — but `ReaderActivity` marks the reader inactive before the
     * fragment pauses, and a debounce still in the air when the reader
     * leaves is then dropped as movement nobody made. The last drag
     * would go with it.
     *
     * So the offset is watched as the reader scrolls and a place is kept
     * against it, ready to be published on the way out without asking
     * the document anything. Watching is the view's own scroll offset,
     * which costs a field read; the document is only asked once that
     * offset has moved, and no more often than auto-scroll asks it.
     *
     * An offset that is the same as it was a moment ago is a page at
     * rest, and a page at rest has already been answered for. So the
     * round trip is spent only on a page that moved within the window,
     * which is the only page whose place can still be in the air.
     *
     * It watches for as long as the book is scrolled, whether or not
     * auto-scroll is armed, because arming is not running: a finger on
     * the page, the chrome up, a dialog open — all of them stop the
     * carrying loop and leave the reader free to scroll by hand. One
     * place is held between the two, so whichever of them last measured
     * it is the one the pause publishes.
     */
    // A place belongs to the navigator that was asked for it and to the
    // book being scrolled when it was. A fragment recreated underneath
    // the reader, or a book switched to pages, leaves one behind that
    // names a document nobody is looking at — and the holder outlives
    // both, so it has to be told. `onDispose` runs as the keys change,
    // before anything new can hold against the old generation.
    DisposableEffect(navigator, effectiveScrolling) {
        onDispose { heldPlace.retire() }
    }

    TrackIssuedReaderMoves(navigator, moves)

    LaunchedEffect(navigator, effectiveScrolling, lifecycle) {
        val nav = navigator ?: return@LaunchedEffect
        if (!effectiveScrolling) return@LaunchedEffect
        val root = nav.publicationViewOrNull ?: return@LaunchedEffect
        val webViews = visibleWebViewCache(root)
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            launch {
                merge(nav.currentLocator.map { }, layoutPasses(root)).collect {
                    webViews.invalidate()
                }
            }
            scrollMovement.reset()
            while (true) {
                val web = webViews.current()
                val offset = scrollOffset(nav, web)
                val recentReaderDrag = lastDragAt != Long.MIN_VALUE &&
                    SystemClock.elapsedRealtime() - lastDragAt < DRAG_QUIET_MS
                val navigationGeneration = moves.readerNavigationGeneration()
                val lateNavigationTarget = listOfNotNull(
                    peekReturn.currentSupersededOrigin(),
                    peekReturn.currentOutboundTarget(),
                ).firstOrNull { target ->
                    val targetPath = ResourceAddress.canonicalPath(target.href.toString())
                    targetPath == ResourceAddress.canonicalPath(nav.currentLocator.value.href.toString()) ||
                        targetPath == ResourceAddress.canonicalPath(web?.url)
                }
                val automaticLateNavigation = lateNavigationTarget != null && !fingerDown && !recentReaderDrag
                if (automaticLateNavigation) {
                    peekReturn.arrived(
                        checkNotNull(lateNavigationTarget),
                        SystemClock.elapsedRealtime(),
                        navigationGeneration,
                    )
                }
                // The baseline is taken before the first wait, not after
                // it, or the first window of a chapter is one nobody was
                // watching — and the window a reader opens a book in is
                // exactly the one they scroll in. The page the opening
                // restored, or a place it was sent to for the reader, is
                // a new baseline rather than a scroll, including while
                // that move has not been reported yet.
                val moved = scrollMovement.sample(
                    offset,
                    automatic = gate.isGated || automaticLateNavigation ||
                        (pageMovingForReader() && !fingerDown && !recentReaderDrag),
                )
                // Auto-scroll keeps the same place on its own clock, and
                // it is the one moving the page: asking twice would be
                // two round trips for one answer. The offset is still
                // read, so that whatever it has reached while the loop
                // ran is the baseline the moment it stops.
                // Nor while the page follows the voice reading it aloud,
                // whose place is listening's to save, nor while peeking
                // at a source.
                val peek = companion?.peek?.value
                val stalledReturn = peek?.returnOutstanding == true
                val readerDragged = fingerDown || recentReaderDrag
                if (moved && !autoScrollRunning && !listeningPlayingNow &&
                    (peek == null || readerDragged)
                ) {
                    peekReturn.clearOutbound()
                    if (stalledReturn) {
                        peekReturn.supersede(checkNotNull(peek).origin)
                    }
                    if (peek != null) {
                        companion.onUserMovementConfirmed()
                    } else {
                        peekReturn.clear()
                    }
                    pendingPositionEvent = positionEventAfterReaderMovement(pendingPositionEvent)
                    // A finger on a scrolled page moves the reader
                    // without a `go` for anything to count, so the one
                    // place that notices says so. Held open for as long
                    // as the dragging lasts and let go of a moment
                    // after it stops: a layout fit settling over a page
                    // being dragged pulls it back under the finger.
                    moves.scrolled(SystemClock.elapsedRealtime())
                    // A place that cannot be had leaves the last one
                    // standing: it is behind the reader by a tick, where
                    // the alternative is nothing at all.
                    val since = heldPlace.mark()
                    val captured = try {
                        scrolledPlace(nav)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (captured != null && !gate.isGated && !pageMovingForReader() &&
                        heldPlace.hold(captured, since)
                    ) {
                        scrollHeldUnreported = true
                        val candidate = candidateFor(nav, captured)
                        cachedBookOrbitCfi = candidate?.takeIf {
                            heldPlace.current()?.toJSON()?.toString() == it.locatorJson
                        }
                    }
                }
                scrollMovement.held()
                delay(SCROLL_PLACE_POLL_MS)
            }
        }
    }

    /*
     * The last place before the reader leaves.
     *
     * `ReaderViewModel` drops a READER_MOVEMENT locator once the reader
     * is inactive, and `ReaderActivity.onPause` clears that flag before
     * `super.onPause()` — so nothing published from an ON_PAUSE observer
     * can arrive as movement, and Readium's own debounce, landing a
     * hundred milliseconds later, is dropped as well. What goes in here
     * is the place a scrolled book was last measured at — carried by the
     * loop or by the reader's own finger — republished as the jump it
     * effectively was: LOCAL_JUMP persists, is not dropped by that
     * guard, and does not count the same reading twice.
     *
     * Nothing is asked of the page and nothing is waited for, so this is
     * an ordinary synchronous call inside `onPause`. `onStop` — and with
     * it the closing of the position queue — cannot begin until
     * `onPause` has returned, so the position is always in the queue
     * before there is any question of the queue being shut.
     */
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event != Lifecycle.Event.ON_PAUSE) return@LifecycleEventObserver
            // A page still in the hand has already turned the book
            // underneath. It is put back here because here is the last
            // moment the navigator can be driven at all: after this its
            // fragments lose their views, and a turn nobody committed
            // would be saved as the place the reader left off. The
            // origin is published as well as navigated to, since the
            // navigator's own answer arrives on a later frame that a
            // closing reader is not obliged to have.
            val putBack = pageTurner.draggedFrom
            pageTurnDrag.abandon()
            putBack?.let { publishUnverified(it, NavigatorPositionEvent.LOCAL_JUMP) }
            heldPlace.current()?.let {
                val candidate = cachedBookOrbitCfi?.takeIf { saved ->
                    saved.locatorJson == it.toJSON().toString()
                }
                if (candidate != null) {
                    onVerifiedLocatorChanged(it, NavigatorPositionEvent.LOCAL_JUMP, candidate)
                } else {
                    publishUnverified(it, NavigatorPositionEvent.LOCAL_JUMP)
                }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val wayBack = jumpBack?.takeIf { !showingEnd }
    val goBack: (ReaderViewModel.JumpBack) -> Unit = { target ->
        if (onProgressAction.takeJumpBack(target)) {
            navigateLater(target.locator, NavigatorPositionEvent.LOCAL_JUMP)
        }
    }
    ImmersiveMode(hideSystemBars = !audioOnly && if (focusReadingActive) !focusHudVisible else !chromeVisible)
    // While the way-back pill shows, Back takes it (#275). This must be
    // registered before the overlays' handlers: the last one registered
    // wins, so search, the contents, a footnote or an image still close
    // first.
    BackHandler(enabled = wayBack != null) { wayBack?.let(goBack) }
    val returnToAsking: () -> Unit = {
        companion?.let { lookups ->
            navigatorNow?.let { nav ->
                effectScope.launch {
                    heldPlace.retire()
                    returnFromSource(
                        lookups,
                        nav,
                        ::go,
                        ::settleLayout,
                        scrolling = effectiveScrollingNow,
                        canContinue = {
                            navigatorNow === nav && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                        },
                    ) { origin, generation ->
                        finishVerifiedReturn(
                            peekReturn,
                            lookups,
                            origin,
                            generation,
                            moves.readerNavigationGeneration(),
                            SystemClock.elapsedRealtime(),
                        )
                    }
                }
            }
        }
    }
    // Back, while a source is shown, goes back to where the reader asked.
    BackHandler(enabled = companionPeek != null) { returnToAsking() }
    fun cancelExtension() {
        extending = null
        onSelectionDismissed()
        navigatorNow?.clearSelection()
        selection = null
    }
    BackHandler(enabled = extending != null, onBack = ::cancelExtension)
    // Auto-scroll and Focus Reading auto-advance imply it: a page or
    // sentence that carries itself past a screen timeout is one nobody
    // is reading. The reader's own switch still decides everything else.
    KeepScreenOn(enabled = keepScreenOn || autoScrollArmed || focusReadingState?.playing == true)

    // The bar's bookmark button advertises the mark of the page it will
    // toggle, and a scrolled page can be a screen ahead of the debounced
    // locator the view model last heard about. Ask where it is as the
    // chrome arrives, so the icon and the toggle agree about which mark
    // that is. The page really moved under the reader's finger, so the
    // answer goes as movement: sent as a jump it would land first and
    // the debounced movement behind it would be dropped as a duplicate,
    // and with it the pace sample and the reading-time checkpoint the
    // scroll earned.
    LaunchedEffect(chromeVisible) {
        if (chromeVisible) holdReaderScrolledPlace()
    }

    /*
     * The place a page stopped from the auto-scroll controls has reached.
     *
     * The loop saves every two seconds and the manual poll takes the
     * stopped page as unmoved, so without this a reader who pauses and
     * leaves could be saved up to two seconds behind the page.
     */
    fun holdScrolledPlaceNow() {
        effectScope.launch {
            if (!effectiveScrollingNow) return@launch
            val nav = navigatorNow ?: return@launch
            val since = heldPlace.mark()
            val captured = try {
                scrolledPlace(nav)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (captured != null && heldPlace.hold(captured, since)) {
                publishCaptured(nav, captured, NavigatorPositionEvent.READER_MOVEMENT)
            }
        }
    }

    fun stopAutoScroll() {
        autoScrollArmed = false
        holdScrolledPlaceNow()
    }

    /**
     * Marks the page, or unmarks it, from wherever the reader asked.
     *
     * The ribbon in the corner and the button in the chrome are two
     * doors onto one room: with the chrome up the app bar is hit before
     * the ribbon and the corner's taps die on it, so the toolbar carries
     * the control there instead. A bookmark has to land in the same
     * place whichever was used, so neither of them owns this.
     *
     * A scrolled page moves under the reader's thumb without Readium
     * saying so: its current locator is debounced, and between two of
     * those the view model's idea of the place can be a screen or more
     * behind what is on the page. A bookmark is taken at the moment it
     * is asked for and has to mean that moment, so the document is asked
     * where it is now — the same question the reader leaving the book
     * already asks — and only then is the mark made. It also decides
     * which mark is being toggled, so asking first is what stops a tap
     * meant as a new bookmark deleting the one behind it.
     *
     * Only a scrolled page is asked. A book set in pages publishes its
     * place on the turn, long before a finger can reach the corner, and
     * it does not scroll: `scrolledPlace` would read an offset of
     * nothing over a screenful and file the reader at the top of the
     * chapter — the very thing this is here to prevent. Every other
     * caller guards on the same flag.
     */
    fun toggleBookmarkHere() {
        if (pageTranslated || alternateLanguage) {
            Toast.makeText(context, R.string.translation_page_bookmarks_off, Toast.LENGTH_SHORT).show()
            return
        }
        view.performReaderHaptic(ReaderHaptic.CONFIRM)
        effectScope.launch {
            var fresh: Locator? = null
            if (effectiveScrollingNow) {
                navigatorNow?.let { nav ->
                    val since = heldPlace.mark()
                    scrolledPlace(nav)?.let {
                        if (heldPlace.hold(it, since)) {
                            publishCaptured(nav, it, NavigatorPositionEvent.LOCAL_JUMP)
                            fresh = it
                        }
                    }
                }
            }
            // The place the CFI was read for travels with it, so the bookmark cannot
            // be filed at a locator the page turn has moved on from.
            var place = fresh
            val bookmarkCfi = if (openedBookOrbit != null) {
                val nav = navigatorNow
                // A paged book publishes no exact anchor on the turn and the CFI lookup
                // needs one, so the page is measured the way a page turn measures it.
                val current = fresh ?: nav?.currentLocator?.value?.let { capture(nav, it) }
                if (nav != null && current != null) {
                    place = current
                    // A long chapter holds many cached CFIs; only the one for the
                    // exact locator just measured counts here.
                    val currentLocatorJson = current.toJSON().toString()
                    cachedBookOrbitCfi?.takeIf { it.locatorJson == currentLocatorJson }?.rawCfi
                        ?: candidateFor(nav, current)?.rawCfi
                } else {
                    null
                }
            } else {
                null
            }
            onAnnotationAction.toggleBookmark(bookmarkCfi, place)
        }
    }

    /*
     * The image lookup, which the pinch and the long press both wait on.
     *
     * Plain fields rather than snapshot state: the pointer loop writes
     * them and the coroutines below read them, and both run on the main
     * thread. Only the viewer itself is state, because only the viewer is
     * drawn.
     *
     * [TouchProbe.serial] is what makes an answer belong to a touch: a
     * finger lifted before the document replied leaves a job in flight
     * whose answer must not open a viewer over the next page.
     */
    val longPressMs = LocalViewConfiguration.current.longPressTimeoutMillis
    val publicationNow by rememberUpdatedState(publication)

    /**
     * Opens the picture, having fetched it out of the book.
     *
     * The bytes come from the publication rather than from the web view,
     * because the web view has already thrown away everything above the
     * size it drew the picture at, and the whole point is to see more
     * than that.
     */
    fun showImage(hit: ImageAtPoint.Hit) {
        if (touch.opening || viewedImage != null) return
        touch.opening = true
        openingImage = true
        touch.claimed = true
        val serial = touch.serial
        effectScope.launch {
            try {
                val href = ResourceAddress.href(hit.src) ?: return@launch
                val url = Url(href) ?: return@launch
                // Read a range rather than the whole entry, because the
                // entry's size is the book's word against the heap: this
                // reader opens whatever file it is pointed at, and a ZIP
                // can name a hundred megabytes as easily as one.
                //
                // The range is the entry's own length where the container
                // knows it, because Readium refuses a range that runs off
                // the end of a compressed entry rather than clamping it.
                // The declared length is still only the book's word, so
                // it bounds the range and never the trust: nothing over
                // the limit is asked for, and what comes back is measured
                // before it is used.
                val bytes = withContext(Dispatchers.IO) {
                    publicationNow.get(url)?.use {
                        val declared = it.length().getOrNull()
                        if (declared != null && declared > MAX_IMAGE_BYTES) {
                            null
                        } else {
                            it.read(0 until (declared ?: (MAX_IMAGE_BYTES + 1))).getOrNull()
                        }
                    }
                }
                if (bytes == null) return@launch
                if (bytes.size > MAX_IMAGE_BYTES) return@launch
                // The touch that asked may be long over, and the reader
                // somewhere else entirely.
                if (touch.serial != serial) return@launch
                // The size the *file* says, not the size the document
                // reported. `naturalWidth` is corrected for a `srcset`
                // descriptor and an SVG's fallback is only the box it is
                // drawn in, so a document can name a picture far smaller
                // than it decodes to and walk a huge raster straight past
                // the pixel budget. Reading the header allocates nothing.
                val (decodedW, decodedH) = withContext(Dispatchers.Default) {
                    val header = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, header)
                    header.outWidth to header.outHeight
                }
                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                viewedImage = ViewedImage(
                    bytes = bytes,
                    alt = hit.alt,
                    caption = hit.caption,
                    width = decodedW,
                    height = decodedH,
                )
            } finally {
                touch.opening = false
                openingImage = false
            }
        }
    }

    /**
     * Whether an image under the fingers may still take the gesture.
     *
     * The one place that is decided, because it is asked from two: the
     * coroutine that receives the document's answer, and the pointer loop
     * on the next event after it was written down. Asked in only one of
     * them the budget is no budget at all — the reply is stored, and the
     * next finger movement acts on it regardless.
     *
     * A gesture no resize has claimed yet is not on a clock: fingers that
     * take their time arriving at a picture still get the picture. Once a
     * resize has had hold of it, it is — and that is asked of the touch
     * rather than of `pinchStart`, which empties as soon as the pinch
     * drops to one finger while the touch itself runs on.
     */
    fun imageMayWin(): Boolean = touch.claim.imageMayWin(SystemClock.uptimeMillis())

    /**
     * Asks the document what is under the finger, as the finger lands.
     *
     * Fired on the *first* pointer rather than on the second, so that the
     * answer is already in hand by the time a second finger turns the
     * touch into a pinch and something has to be decided. On a resource
     * with no images in it at all, nothing is asked.
     */
    fun probeUnderFinger(position: Offset) {
        val serial = touch.serial
        val nav = navigatorNow ?: run { touch.answered = true; return }
        if (!touch.resourceHasImages) {
            touch.answered = true
            return
        }
        val web = nav.publicationViewOrNull?.let(::visibleWebView) ?: run { touch.answered = true; return }
        if (web.width <= 0 || web.height <= 0) {
            touch.answered = true
            return
        }
        val origin = IntArray(2)
        web.getLocationInWindow(origin)
        // As a fraction of the web view, not in pixels: see the script.
        val fx = (boxInWindow.x + position.x - origin[0]) / web.width
        val fy = (boxInWindow.y + position.y - origin[1]) / web.height
        effectScope.launch {
            val hit = ImageAtPoint.at(web, fx, fy)
            if (touch.serial != serial) return@launch
            touch.hit = hit
            touch.answered = true
            // The fingers may already be pinching, undecided, by the time
            // this lands. An image takes the gesture back off the resize,
            // which has committed nothing yet — but only while the pinch
            // is still young: changing a gesture's meaning under fingers
            // that have been moving for half a second is worse than
            // getting it wrong.
            if (hit != null && touch.pointers >= 2 && touch.edgeSwipe == null && imageMayWin()) {
                pinchStart.value = null
                pinchTarget = null
                pinchRefused = false
                pinchHeld = false
                showImage(hit)
            }
        }
        // A finger that stays put is the other way in. The wait is the
        // platform's own, so a long press means here what it means
        // everywhere else on the phone.
        effectScope.launch {
            delay(longPressMs)
            // Almost always already answered, since the question went out
            // when the finger landed; this is for the page that was busy.
            var waited = 0L
            while (!touch.answered && waited < DECIDE_BUDGET_MS) {
                delay(ANSWER_POLL_MS)
                waited += ANSWER_POLL_MS
            }
            if (touch.serial != serial || touch.moved || touch.pointers != 1 || touch.edgeSwipe != null) return@launch
            // A resize that took this touch keeps it. Without this, a
            // quick pinch held by a still first finger ends with that
            // finger alone and unmoved, which is exactly what a long
            // press looks like — so the size would commit and the
            // picture would open on top of it.
            if (!imageMayWin()) return@launch
            touch.hit?.let(::showImage)
        }
    }

    fun seekPosition(position: Int): Boolean {
        val target = onProgressAction.locatorAtPosition(position) ?: return false
        onProgressAction.onJump()
        navigateLater(target, NavigatorPositionEvent.LOCAL_JUMP)
        return true
    }

    val openCodex: () -> Unit = {
        val lookups = companion
        val nav = navigatorNow
        if (lookups != null && nav != null) effectScope.launch {
            val peekOrigin = lookups.peek.value?.origin
            val origin = peekOrigin
                ?: if (effectiveScrollingNow) scrolledPlace(nav) else capture(nav, nav.currentLocator.value)
            if (origin != null && navigatorNow === nav) {
                lookups.close()
                lookups.codex.open(origin, peekOrigin != null || pageTranslated, story = storyAvailable)
            }
        }
    }

    @Composable
    fun readerShortcuts(): ReaderShortcuts {
        fun afterCapture(open: () -> Unit) {
            val nav = navigatorNow ?: return
            val requestGeneration = moves.readerNavigationGeneration()
            effectScope.launch {
                runShortcutAfterCapture(
                    stillCurrent = {
                        navigatorNow === nav && moves.readerNavigationGeneration() == requestGeneration &&
                            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                    },
                    capture = holdReaderScrolledPlace,
                    open = open,
                )
            }
        }

        val openBookmarks = { afterCapture { contentsTab = ContentsTab.BOOKMARKS } }
        val openingBookmark = remember { Mutex() }
        val visitPinned = pinnedBookmarkTap(
            effectScope, openingBookmark, { navigatorNow },
            moves::readerNavigationGeneration,
            { footerPages(reflowableText, sectionScreens, progressFlow.value, bookScreens)?.page },
            companion,
            onAnnotationAction,
            scrolling = { effectiveScrollingNow },
            captureOrigin = { nav ->
                pinnedBookmarkCapturing = true
                try {
                    withTimeoutOrNull(PINNED_BOOKMARK_WAIT_MS) {
                        if (navigatorNow !== nav || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            return@withTimeoutOrNull null
                        }
                        if (!awaitPageAtRest(nav) {
                                navigatorNow === nav && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                            }
                        ) return@withTimeoutOrNull null
                        if (!awaitPositionCapture(nav) || navigatorNow !== nav ||
                            !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                        ) return@withTimeoutOrNull null
                        val beforeCapture = pinnedBookmarkOriginSnapshot(nav)
                        val origin = if (effectiveScrollingNow) {
                            holdReaderScrolledPlace()
                            scrolledPlace(nav)
                        } else {
                            capture(nav, nav.currentLocator.value)
                        }
                        origin.takeIf {
                            beforeCapture.stillMatches(pinnedBookmarkOriginSnapshot(nav)) &&
                                navigatorNow === nav && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                        }
                    }
                } finally {
                    pinnedBookmarkCapturing = false
                }
            },
            navigate = { nav, target, event, visit ->
                val visitActive = {
                    companion?.peek?.value?.let {
                        it.bookmark === visit && it.phase == SourcePeek.Phase.PEEKING
                    } == true
                }
                when {
                    !visitActive() -> PinnedBookmarkVisitResult.RETURN_AVAILABLE
                    navigatorNow !== nav || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ->
                        PinnedBookmarkVisitResult.REFUSED
                    else -> {
                        if (!go(nav, target, event)) {
                            if (visitActive()) PinnedBookmarkVisitResult.REFUSED
                            else PinnedBookmarkVisitResult.RETURN_AVAILABLE
                        } else {
                            visit.navigationAccepted()
                            val markerAt = pendingPositionEventAt
                            val arrived = withTimeoutOrNull(PINNED_BOOKMARK_WAIT_MS) {
                                if (!awaitPageAtRest(nav) {
                                        navigatorNow === nav &&
                                            lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && visitActive()
                                    }
                                ) return@withTimeoutOrNull false
                                awaitPositionCapture(nav) && navigatorNow === nav &&
                                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                                    visitActive() && showsSyncedPlace(
                                        nav,
                                        target,
                                        effectiveScrollingNow,
                                        companion?.showsSameOccurrence,
                                    )
                            } == true
                            if (arrived) visit.navigationArrived()
                            val stillVisiting = visitActive()
                            if (!arrived && navigatorNow === nav && pendingPositionEvent == event &&
                                pendingPositionEventAt == markerAt
                            ) pendingPositionEvent = null
                            when {
                                !stillVisiting -> PinnedBookmarkVisitResult.RETURN_AVAILABLE
                                arrived -> PinnedBookmarkVisitResult.ARRIVED
                                else -> PinnedBookmarkVisitResult.RETURN_AVAILABLE
                            }
                        }
                    }
                }
            },
            openBookmarks = openBookmarks,
            onReturn = returnToAsking,
        )

        val pendingChapter = remember(navigator) { PendingChapterStep() }
        LaunchedEffect(progress?.position) { progress?.position?.let(pendingChapter::reported) }

        fun stepChapter(forward: Boolean) {
            val reported = onProgressAction.positionNow() ?: progress?.position ?: return
            val now = SystemClock.elapsedRealtime()
            val target = chapterStep(onProgressAction.namedChapters(), pendingChapter.baseline(reported, now), forward)
            if (target != null && seekPosition(target)) {
                pendingChapter.sent(reported, target, now)
            } else {
                Toast.makeText(context, R.string.shortcut_no_chapter, Toast.LENGTH_SHORT).show()
            }
        }

        fun unavailable(action: ReaderAction): Int? = when (action) {
            ReaderAction.TOGGLE_BOOKMARK -> if (pageTranslated || alternateLanguage) {
                R.string.translation_page_bookmarks_off
            } else null
            ReaderAction.RETURN_TO_READING -> if (companionPeek == null && wayBack == null) {
                R.string.shortcut_need_reference
            } else null
            ReaderAction.INCREASE_FONT, ReaderAction.DECREASE_FONT, ReaderAction.SCROLL ->
                if (!readingCss.honoursAnything) R.string.reader_typography_fixed_layout else null
            ReaderAction.AUTO_SCROLL -> if (!effectiveScrolling) R.string.shortcut_need_scroll else null
            ReaderAction.FOCUS -> if (focusReadingFromHere == null || focusReadingActive) R.string.shortcut_unavailable else null
            ReaderAction.READ_ALOUD -> if (readAloudFromHere == null) R.string.read_aloud_notice_unavailable else null
            ReaderAction.PLAY_PAUSE -> if (listening == null) R.string.shortcut_need_audio else null
            ReaderAction.AUDIO_CONTROLS -> if (listening?.player == null) R.string.shortcut_need_audio else null
            ReaderAction.CODEX -> if (!codexEnabled && !storyAvailable) R.string.shortcut_need_companion else null
            ReaderAction.TRANSLATION -> if (!translate.isAvailable) R.string.shortcut_unavailable else null
            ReaderAction.SYNC -> if (!syncable && onBookSyncAction.trackerOnlySync == null) {
                R.string.reader_sync_book_not_synced
            } else null
            ReaderAction.PREVIOUS_CHAPTER, ReaderAction.NEXT_CHAPTER ->
                if (onProgressAction.namedChapters().isEmpty()) R.string.reader_no_contents else null
            ReaderAction.GO_TO -> if (progress == null) R.string.shortcut_unavailable else null
            ReaderAction.CYCLE -> if (!footerShowing || effectiveScrolling && !scrollFooter || listening != null) {
                R.string.reader_advanced_footer_hidden
            } else null
            else -> null
        }

        fun executeShortcut(action: ReaderAction) {
            unavailable(action)?.let {
                Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
                return
            }
            when (action) {
                ReaderAction.DEFAULT, ReaderAction.DISABLED -> Unit
                ReaderAction.MENU -> chromeVisible = true
                ReaderAction.PICKER -> sheet = ReaderSheet.ACTIONS
                ReaderAction.PREVIOUS_PAGE, ReaderAction.NEXT_PAGE -> pageTurner.turn(action == ReaderAction.NEXT_PAGE)
                ReaderAction.PREVIOUS_CHAPTER, ReaderAction.NEXT_CHAPTER -> afterCapture {
                    stepChapter(action == ReaderAction.NEXT_CHAPTER)
                }
                ReaderAction.GO_TO -> afterCapture {
                    if (onProgressAction.goToQuestions() != null) goToOpening = GoToOpening.PAGE
                    else Toast.makeText(context, R.string.shortcut_unavailable, Toast.LENGTH_SHORT).show()
                }
                ReaderAction.CONTENTS -> afterCapture { contentsTab = ContentsTab.CONTENTS }
                ReaderAction.SEARCH -> afterCapture { searchFor = "" }
                ReaderAction.TOGGLE_BOOKMARK -> toggleBookmarkHere()
                ReaderAction.BOOKMARKS -> openBookmarks()
                ReaderAction.PINNED_BOOKMARK -> visitPinned()
                ReaderAction.RETURN_TO_READING -> if (companionPeek != null) returnToAsking() else wayBack?.let(goBack)
                ReaderAction.HIGHLIGHTS -> afterCapture { contentsTab = ContentsTab.HIGHLIGHTS }
                ReaderAction.NOTES -> afterCapture { contentsTab = ContentsTab.NOTES }
                ReaderAction.TYPOGRAPHY -> afterCapture {
                    advancedOpenedFromMore = false
                    sheet = ReaderSheet.TYPOGRAPHY
                }
                ReaderAction.INCREASE_FONT, ReaderAction.DECREASE_FONT -> afterCapture {
                    val delta = if (action == ReaderAction.INCREASE_FONT) 1 else -1
                    onPrefsAction.setFontSize(PinchResize.sizeAt(PinchResize.positionOf(prefs.fontSize) + delta))
                }
                ReaderAction.DARK_MODE -> {
                    val theme = if (readingTheme.isDarkPage) prefs.lightTheme else prefs.darkTheme
                    onPrefsAction.setTheme(ReaderThemeChoice.fromPreset(theme))
                }
                ReaderAction.READING_SETTINGS, ReaderAction.CUSTOMIZE_FOOTER -> afterCapture {
                    advancedOpenedFromMore = true
                    advancedSelectedSection = if (action == ReaderAction.CUSTOMIZE_FOOTER) {
                        AdvancedSection.PROGRESS
                    } else AdvancedSection.TYPOGRAPHY
                    advancedOpenNonce++
                    sheet = ReaderSheet.ADVANCED
                }
                ReaderAction.SCROLL -> afterCapture { onScrollModeChanged(!scrollMode) }
                ReaderAction.AUTO_SCROLL -> if (autoScrollArmed) stopAutoScroll() else autoScrollArmed = true
                ReaderAction.FOCUS -> focusReadingFromHere?.invoke()
                ReaderAction.READ_ALOUD -> if (readAloudConfigured || audioAction != null) {
                    readAloudFromHere?.let { narrate(speak = it) }
                } else readAloudSetup = true
                ReaderAction.PLAY_PAUSE -> if (listeningPlaying) readAloudFeature.pause() else readAloudFeature.resume()
                ReaderAction.AUDIO_CONTROLS -> effectScope.launch {
                    listening?.player?.expand(settlePlace = holdReaderScrolledPlace)
                }
                ReaderAction.CODEX -> openCodex()
                ReaderAction.TRANSLATION -> translationSettingsOpen = true
                ReaderAction.BOOK_INFO -> sheet = ReaderSheet.BOOK_INFO
                ReaderAction.SYNC -> afterCapture {
                    if (syncable) onBookSyncAction.start() else onBookSyncAction.trackerOnlySync?.invoke()
                }
                ReaderAction.CYCLE -> onProgressAction.cycleFooterMode {}
            }
        }

        // Local function references compare equal even when they capture a new navigator.
        val reportedShortcuts = remember { com.chmouel.liseur.insights.DailyUsage() }
        fun reportShortcut(action: ReaderAction, surface: String) {
            if (action == ReaderAction.DEFAULT || action == ReaderAction.DISABLED || unavailable(action) != null) return
            val category = if (action == ReaderAction.TRANSLATION) "translation" else when (action.info.category) {
                R.string.shortcut_navigation -> "navigation"
                R.string.settings_reading -> "reading"
                R.string.book_details_annotations, R.string.reader_bookmarks -> "annotation"
                R.string.book_details_a11y_mode_auditory -> "listening"
                R.string.settings_appearance -> "appearance"
                else -> "other"
            }
            if (!reportedShortcuts.accept("$surface:$category")) return
            context.container.usageReporting.capture(com.chmouel.liseur.insights.UsageEvent.READER_SHORTCUT_INVOKED,
                mapOf("surface" to surface, "action" to category))
        }
        val shortcuts = ReaderShortcuts(::executeShortcut, ::reportShortcut, ::unavailable)
        val shortcutsNow by rememberUpdatedState(shortcuts)

        DisposableEffect(navigator) {
            val nav = navigator
            pageTurner.navigator = nav
            pageTurner.window = (view.context as? Activity)?.window
            pageTurner.publication = publication
            onPageTurnerChanged(if (nav != null) pageTurner else null)
            val listeners = nav?.let {
                val zones = ReaderTapZones(
                    navigator = it,
                    isChromeVisible = { chromeVisibleNow },
                    isScrolling = { effectiveScrollingNow },
                    layout = { tapLayoutNow },
                    isPinching = isPinching,
                    onAction = { action -> reportShortcut(action, "corner"); shortcutsNow.execute(action) },
                    onHideChrome = { chromeVisible = false },
                )
                listOf(
                    // Before the zones, which it stands in front of: when the
                    // page paints the spoken mark itself (translated-page TTS
                    // or an aligned audiobook highlight), a tap on the marked
                    // words toggles chrome, and any other tap is handed to
                    // the zones — the very listener below — as it always was.
                    SpokenMarkTaps(
                        scope = effectScope,
                        gate = {
                            SpokenMarkTaps.claims(
                                pinching = isPinching(),
                                pageTranslated = pageTranslated,
                                sentence = spokenOnPage.value,
                                decorationOwnsMark = decorationOwnsSpokenMark(),
                                audioHighlight = activeAudioPassage()?.let { audioDocument?.paints(it) } == true,
                            )
                        },
                        isCurrent = { navigatorNow === nav },
                        isPinching = isPinching,
                        onToggleChrome = { chromeVisible = !chromeVisible },
                        onZoneTap = zones::onTap,
                        markedOnPage = { event ->
                            val root = nav.publicationViewOrNull ?: return@SpokenMarkTaps false
                            if (pageTranslated) {
                                val spoken = spokenOnPage.value ?: return@SpokenMarkTaps false
                                pageMarksAt(root, event, spoken)
                            } else {
                                val passage = activeAudioPassage() ?: return@SpokenMarkTaps false
                                audioDocument?.markedAt(root, event, passage) == true
                            }
                        },
                    ),
                    zones,
                    ScrollEdgeTurner(
                        navigator = it,
                        isScrolling = { effectiveScrollingNow },
                        isVerticalText = { it.settings.value.verticalText },
                        isPinching = isPinching,
                        onStepChapter = { forward -> pageTurner.stepChapter(forward) },
                    ),
                    // A finger moving the page is the reader's own move, even
                    // just after the page followed the voice, when the
                    // navigator's report of it would be taken for following.
                    object : InputListener {
                        override fun onDrag(event: DragEvent): Boolean {
                            // Readium reports a drag a few pixels in, before
                            // the slop decides whether a finger on the edge
                            // is a brightness swipe, which moves no page.
                            if (touch.edgeCandidate || touch.edgeSwipe != null) return false
                            if (!contentsPaneOpenNow && !isPinching()) {
                                // The scroll poll may first see this movement after a shortcut was tapped.
                                if (effectiveScrollingNow && event.type == DragEvent.Type.Start) moves.readerNavigated()
                                lastDragAt = SystemClock.elapsedRealtime()
                                if (listeningPlayingNow) {
                                    followDetached = true
                                    returnRequested = false
                                }
                            }
                            return false
                        }
                    },
                ).onEach(it::addInputListener)
            }
            onDispose {
                if (nav != null) listeners?.forEach(nav::removeInputListener)
                pageTurner.navigator = null
                // After the navigator, deliberately: a rotation swaps it,
                // and the one being let go of has already lost its views,
                // so this drops the held page and forgets the turn without
                // trying to drive anything. Putting the book back is the
                // ON_PAUSE observer's job, while there is still a navigator
                // able to do it.
                pageTurnDrag.abandon()
                pageTurner.window = null
                pageTurner.publication = null
                onPageTurnerChanged(null)
                onNavigatorChanged(null)
            }
        }

        return shortcuts
    }
    val shortcuts = readerShortcuts()

    val chooseNarration: (() -> Unit)? = if (audioAction != null && readAloudFromHere != null) {
        {
            narrate {
                chromeVisible = false
                readAloudFromHere()
            }
        }
    } else null
    val onRecap = if (companion != null && listening != null) listeningRecapAction(companion, listening) else null
    val effectivePlayerHeight = effectiveBottomHeight(foldPosture)
    val readAloudNow by rememberUpdatedState(readAloud)
    val awayFromVoiceNow by rememberUpdatedState(awayFromVoice)
    val onReturnToVoiceNow by rememberUpdatedState(::requestReturn)
    val onReadFromHereNow by rememberUpdatedState(readAloudFromHere.takeIf { audio == null })
    val settlePlaceNow by rememberUpdatedState(holdReaderScrolledPlace)
    val onBookmarkNow by rememberUpdatedState(onAnnotationAction.bookmarkSpoken)
    val onRecapNow by rememberUpdatedState(onRecap)
    val chooseNarrationNow by rememberUpdatedState(chooseNarration)
    val bookNow by rememberUpdatedState(currentBookFlow.collectAsStateWithLifecycle().value)
    val displayAuthorsNow by rememberUpdatedState(displayAuthors)
    val effectivePlayerHeightNow by rememberUpdatedState(effectivePlayerHeight)
    val player = remember(readAloudFeature) {
        movableContentOf { modifier: Modifier, cardModifier: Modifier ->
            readAloudNow?.let {
                readAloudFeature.Player(
                    bookId = it.bookId,
                    theme = readingThemeNow,
                    away = awayFromVoiceNow,
                    onReturnToVoice = {
                        readAloudFeature.session.value?.takeIf { session -> session.bookId == it.bookId }
                            ?.audiobook?.clearPausedTarget()
                        onReturnToVoiceNow()
                    },
                    onReadFromHere = onReadFromHereNow,
                    settlePlace = settlePlaceNow,
                    onBookmark = onBookmarkNow,
                    onRecap = onRecapNow,
                    onChooseNarration = chooseNarrationNow,
                    onOpenBookInfo = { sheet = ReaderSheet.BOOK_INFO },
                    modifier = modifier,
                    cardModifier = cardModifier,
                    book = bookNow,
                    authors = displayAuthorsNow,
                    availableHeight = effectivePlayerHeightNow,
                    start = it.start,
                )
            }
        }
    }
    if (audioOnly && liveOpening == null) {
        BackHandler { listening?.player?.collapse() }
        player(Modifier.fillMaxSize(), Modifier)
        return
    }

    /**
     * What the page and the chrome become while a picture is full screen.
     *
     * The viewer is drawn as the last child of the same box rather than
     * in a window of its own, so nothing under it is reachable by touch
     * — the pointer loop stops there. A screen reader is not steered by
     * the pointer loop, and without this it walks straight past the
     * picture into a chapter and a row of controls that are not on
     * screen. See `docs/adr/0022-pinch-on-the-page.md`.
     */
    val behindViewer =
        if (viewedImage != null) Modifier.semantics { hideFromAccessibility() } else Modifier

    Box(
        Modifier
            .fillMaxSize()
            .background(readingTheme.background)
            .onGloballyPositioned {
                boxInWindow = it.positionInWindow()
                boxSize = it.size
            }
            .pointerInput(Unit) {
                val slop = viewConfiguration.touchSlop
                val velocity = VelocityTracker()
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        // A finger on the page is a finger on the page,
                        // whatever it is doing there. Auto-scroll waits
                        // for it to be lifted, so a reader nudging the
                        // text is not fighting the page for it.
                        fingerDown = event.changes.any { it.pressed }

                        val down = event.changes.filter { it.pressed }
                        val was = touch.pointers
                        touch.pointers = down.size

                        val contentsPaneBounds = contentsPaneBoundsNow
                        fun behindContentsPane(x: Float): Boolean =
                            contentsPaneBounds?.contains(x) != true
                        val startsBehindContents = contentsPaneOpenNow && down.isNotEmpty() && (
                            event.changes.any { it.pressed && !it.previousPressed &&
                                behindContentsPane(it.position.x)
                            } || was > 0 &&
                                behindContentsPane(touch.downAt.x)
                        )
                        if (touch.contentsBlocked || startsBehindContents) {
                            touch.contentsBlocked = down.isNotEmpty()
                            event.changes.forEach { it.consume() }
                            continue
                        }

                        // A swipe up or down the brightness edge, claimed
                        // below on the same event the page turn decides on,
                        // ahead of it. It keeps the touch until every
                        // finger has left: a second finger is not a pinch,
                        // and the lift is not a tap, since the web view saw
                        // the touch cancelled (ADR 64). Checked before the
                        // early outs so the lift always ends it.
                        touch.edgeSwipe?.let { swipe ->
                            event.changes.forEach { it.consume() }
                            if (swipe.slot != brightnessSlotNow) {
                                swipe.aborted = true
                            }
                            if (swipe.aborted) {
                                brightnessSwiping = false
                                brightnessPreview = null
                            } else {
                                event.changes.firstOrNull { it.id == swipe.pointer && it.pressed }?.let {
                                    brightnessPreview = BrightnessPreview(
                                        slot = swipe.slot,
                                        value = BrightnessSwipe.valueFor(
                                            swipe.value,
                                            it.position.y - swipe.y,
                                            boxSize.height.toFloat(),
                                        ),
                                    )
                                }
                            }
                            if (down.isEmpty()) {
                                touch.edgeSwipe = null
                                brightnessSwiping = false
                                if (!swipe.aborted) {
                                    brightnessPreview?.takeIf { it.slot == swipe.slot }?.let { preview ->
                                        // Saved once, on lift, and the preview
                                        // stays until the screen reads the
                                        // stored value back (ADR 64).
                                        effectScope.launch { settleBrightness(swipe.slot, preview.value) }
                                    }
                                }
                            }
                            continue
                        }

                        // A touch that opened the viewer belongs to the
                        // viewer until it is lifted. Consuming the rest of
                        // it is what keeps the long press that opened the
                        // picture from also being a long press on the web
                        // view, which answers one with a drag of the image
                        // or a selection under an overlay nobody can see
                        // past.
                        if (touch.claimed) {
                            event.changes.forEach { it.consume() }
                            if (down.isEmpty()) touch.claimed = false
                            continue
                        }
                        // The card is drawn inside this box, so without this
                        // guard reading a note would move it: every touch on
                        // the card would become the new anchor and the card
                        // would jump out from under the finger scrolling it.
                        if (noteShowing) continue
                        // The viewer is drawn inside this box and has
                        // gestures of its own. Nothing on the page below
                        // it is reachable while it is up.
                        if (viewedImage != null) continue

                        when {
                            down.isEmpty() -> Unit

                            // A fresh touch. The serial moves here and
                            // nowhere else: lifting a finger does not make
                            // the answer to that touch stale, and a long
                            // press ends with a lift.
                            was == 0 -> {
                                touch.serial++
                                touch.hit = null
                                touch.answered = false
                                touch.moved = false
                                touch.downAt = down[0].position
                                touch.startedAt = SystemClock.uptimeMillis()
                                touch.claim.begin(touch.startedAt)
                                touch.edgeSwipe = null
                                // The endpaper is chrome-free but scrolls on
                                // its own; a vertical drag there is the
                                // reader moving it, not the brightness.
                                touch.edgeCandidate = edgeBrightnessNow != EdgeBrightness.OFF &&
                                    !showingEndNow &&
                                    pageGesturesFree() &&
                                    BrightnessSwipe.inStrip(
                                        edge = edgeBrightnessNow,
                                        x = touch.downAt.x,
                                        y = touch.downAt.y,
                                        width = boxSize.width.toFloat(),
                                        height = boxSize.height.toFloat(),
                                        density = density,
                                        topExcluded = (systemGestures.getTop(this) - boxInWindow.y)
                                            .coerceAtLeast(0f),
                                        bottomExcluded = (
                                            boxInWindow.y + boxSize.height -
                                                (view.rootView.height - systemGestures.getBottom(this))
                                            ).coerceAtLeast(0f),
                                    )
                                pinchHeld = false
                                pageTurnDrag.reset()
                                velocity.resetTracking()
                                if (!contentsPaneOpenNow) probeUnderFinger(down[0].position)
                            }

                            (down[0].position - touch.downAt).getDistance() > slop ->
                                touch.moved = true
                        }
                        if (touch.edgeCandidate && (down.size != 1 || touch.moved)) {
                            touch.edgeCandidate = false
                            val finger = down.singleOrNull()
                            val travelled = finger?.let { it.position - touch.downAt }
                            if (finger != null && travelled != null && pageGesturesFree() &&
                                BrightnessSwipe.claims(
                                    dx = travelled.x,
                                    dy = travelled.y,
                                    elapsedMs = SystemClock.uptimeMillis() - touch.startedAt,
                                    longPressMs = longPressMs,
                                )
                            ) {
                                val slot = brightnessSlotNow
                                val start = brightnessPreview?.takeIf { it.slot == slot }?.value ?: brightnessNow
                                    ?: readerBrightnessForWindow(systemBrightness(view.context), eInkNow)
                                touch.edgeSwipe = EdgeSwipe(finger.id, finger.position.y, start, slot)
                                brightnessPreview = BrightnessPreview(slot, start)
                                brightnessSwiping = true
                                event.changes.forEach { it.consume() }
                                continue
                            }
                        }
                        /*
                         * A sideways drag under Lift or None curls the
                         * page off under the finger, and it is taken here
                         * because there is nowhere else to take it: the
                         * columns are moved by the web view's own native
                         * gesture code, which neither the page's scripts
                         * nor the navigator can call off. Consuming the
                         * touch is what stops them, the way the image
                         * viewer stops the long press that opened it from
                         * also reaching the page. Under Slide the drag is
                         * Readium's own, which is that motion already.
                         */
                        if (down.size == 1) velocity.addPointerInputChange(down[0])
                        if (down.isEmpty()) {
                            if (pageTurnDrag.release(velocity.calculateVelocity().x)) {
                                event.changes.forEach { it.consume() }
                                continue
                            }
                        } else if (down.size > 1 || touch.moved) {
                            // Asked while a second finger is down even if
                            // nothing has moved yet: that finger settles
                            // the gesture, and one that lands and leaves
                            // without travelling would otherwise never be
                            // seen at all.
                            val travelled = down[0].position - touch.downAt
                            val claimed = pageTurnDrag.offer(
                                pointers = down.size,
                                dx = travelled.x,
                                dy = travelled.y,
                                downY = touch.downAt.y,
                            )
                            if (claimed) {
                                event.changes.forEach { it.consume() }
                                continue
                            }
                        }
                        // What is under the fingers decides which gesture
                        // this is, and holds until they lift. Asked here
                        // as well as where the answer lands: an answer
                        // that came too late to take a running resize is
                        // written down all the same, and without this the
                        // next movement would act on it anyway.
                        if (!contentsPaneOpenNow && down.size >= 2 && touch.hit != null && imageMayWin()) {
                            touch.hit?.let(::showImage)
                            event.changes.forEach { it.consume() }
                            continue
                        }
                        when {
                            // The document has not said yet what is under
                            // the fingers, and the budget has not run out.
                            // Held: consumed so nothing else acts on the
                            // touch, but starting no resize, so a lift here
                            // commits no size to a gesture that may yet
                            // turn out to have been aimed at a picture.
                            // When the budget does run out the span is
                            // measured from that moment, so the size does
                            // not jump (ADR 22).
                            down.size >= 2 && pinchToResizeNow && !touch.answered &&
                                touch.claim.undecided(SystemClock.uptimeMillis()) -> {
                                pinchHeld = true
                                event.changes.forEach { it.consume() }
                            }

                            down.size >= 2 && pinchToResizeNow -> {
                                pinchHeld = false
                                touch.claim.resizeTook()
                                val span = PinchResize.spanOf(
                                    down[0].position.x, down[0].position.y,
                                    down[1].position.x, down[1].position.y,
                                )
                                val start = pinchStart.value ?: PinchStart(span, fontSizeNow)
                                    .also {
                                        pinchStart.value = it
                                        pinchTarget = null
                                        pinchRefused = false
                                    }
                                if (reflowableText) {
                                    val nextTarget =
                                        PinchResize.targetFor(start.size, start.span, span)
                                    pinchResizeStepHaptic(
                                        previousSize = pinchTarget ?: start.size,
                                        currentSize = nextTarget,
                                    )?.let(view::performReaderHaptic)
                                    pinchTarget = nextTarget
                                } else {
                                    // A fixed-layout book places every page
                                    // itself and Readium honours no font
                                    // size inside one, so the pinch says so
                                    // rather than doing nothing at all (ADR
                                    // 20, ADR 22) — but only once the
                                    // fingers have travelled as far as they
                                    // would have to on a page that can be
                                    // resized. Resting two fingers is not a
                                    // pinch on either kind of book.
                                    pinchRefused = PinchResize.moved(start.span, span)
                                }
                                // Only once a second finger is down.
                                // Consuming a lone pointer here would take
                                // the ordinary tap away from the page, and
                                // the ordinary tap is how the book is read.
                                event.changes.forEach { it.consume() }
                            }

                            pinchStart.value != null || pinchHeld -> {
                                // One commit, one reflow, one anchor. A
                                // gesture that was still undecided when the
                                // fingers left has nothing to commit, but
                                // it is still swallowed: its fingers were
                                // consumed all the way, and a page turn
                                // out of the end of one is not a tap.
                                pinchTarget?.let { if (it != fontSizeNow) setFontSizeNow(it) }
                                pinchStart.value = null
                                pinchTarget = null
                                pinchRefused = false
                                pinchHeld = false
                                pinchSettledAt.longValue = SystemClock.uptimeMillis()
                                event.changes.forEach { it.consume() }
                            }

                            else -> event.changes.firstOrNull { it.pressed }
                                ?.let {
                                    lastTouchX = it.position.x
                                    lastTouchY = it.position.y
                                }
                        }
                    }
                }
            },
    ) {
        // The page runs the whole screen in both modes. Readium's own
        // padding is switched off (see dimens.xml) because it is applied
        // after the page is laid out, which cuts the last line in half;
        // the small margin here is applied before the page loads, and is
        // the only thing between the text and the edges of the screen.
        //
        // The system bars used to be inset out of the way. They are
        // hidden while reading, so all that space bought was a band of
        // background at the top of every page; the top is not inset
        // now. The bottom of a paged book keeps clear of the footer
        // instead of the bars: the footer's own derived height
        // (FooterMetrics), which follows the system font scale the way
        // the fixed count of dp it replaces could not. The navigation
        // bar is not in that figure — the footer is only drawn while
        // the chrome is hidden, which is the very thing that hides the
        // bars, so reserving the bar's inset only left a blank band
        // under the footer, a finger deep on three-button navigation.
        // The reservation does not move when the chrome shows or hides,
        // so toggling the chrome still cannot reflow the page.
        //
        // The camera hole is the one thing still kept clear of a page
        // that is turned, because a line behind it is a line that never
        // comes back. The inset is the hole's own height on the hole's
        // own edge — zero on a phone that has none, which is all the
        // detection this needs, and no more than the hardware costs on a
        // phone that has one.
        //
        // A scrolled book keeps only the sides of it. Text moving up the
        // screen passes under a hole at the top and out again, so the
        // reader loses a word for a moment and gets it back; a hole on
        // the side, which is where it lands in landscape, sits over the
        // same end of every line and never gives any of them back.
        // Keyed on the column mode: the count is part of the ReadiumCSS
        // properties the navigator is constructed with and cannot be
        // changed on a live fragment, so the fragment is rebuilt instead.
        // The factory hands it lastLocator, so the page stays where it was.
        //
        // Scrolling is keyed for the same reason: whether a sideways
        // swipe turns a page is fixed at construction too, and it has to
        // stop turning them when the pages become one long column.
        // And on the imported fonts, third of the three, because a
        // font family is declared at construction as well.
        //
        // This is the reader's raw preference, not [containerScrolls]:
        // the key's job is to say what this fragment was *built* with,
        // and the activity builds it — the factory, the initial
        // preferences and the restore target all hang off the raw value
        // there. The two halves have to flip together, and a `scroll`
        // that differs between them invalidates Readium's view pager
        // even in a fixed-layout book, where nothing renders from it.
        key(columnMode, scrollMode, fontKey) {
            // Derived, not measured: the reservation must exist before
            // the page lays out, or the last line is cut in half. The
            // line height is the very style the footer draws with, and
            // toDp() owns the sp-to-dp conversion so nonlinear font
            // scaling is honoured. A footer switched off reserves only
            // the page's own 12dp margin, same as the top edge — the
            // footer band goes back to the text, and the one reflow
            // that costs is the settings change itself.
            //
            // A vertical-text book draws no footer either, but it keeps
            // the band: whether the text is vertical is only known once
            // the navigator has read the publication, and taking the
            // band back then would reflow the book under the reader on
            // open. An unused 38dp is the cheaper of the two.
            AndroidFragment<EpubNavigatorFragment>(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(sourceReturnBlocksReaderInput(companionPeek)) {
                        if (sourceReturnBlocksReaderInput(companionPeek)) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                                }
                            }
                        }
                    }
                    .padding(bottom = appliedBottomReserve)
                    .then(behindViewer)
                    .then(
                        if (paddingMargins == null) {
                            Modifier.windowInsetsPadding(
                                WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal),
                            )
                        } else {
                            val topMarginDp = paddingMargins.first.dp
                            val bottomMarginDp = paddingMargins.second.dp
                            Modifier
                                .windowInsetsPadding(WindowInsets.displayCutout)
                                .padding(
                                    top = topMarginDp,
                                    bottom = if (footerShowing && appliedBottomReserve == 0.dp) {
                                        maxOf(footerReserve, bottomMarginDp)
                                    } else {
                                        bottomMarginDp
                                    },
                                )
                        },
                    )
                    .motionEventSpy { selectionDrag?.touch(it) },
            ) { fragment ->
                builtNavigator.value = fragment
                fragment.view?.let(::consumeInsetsForReadium)
            }
        }

        if (showingEnd) {
            Box(Modifier.fillMaxSize().then(behindViewer)) {
                Endpaper(
                    title = publication.metadata.title.orEmpty(),
                    author = displayAuthors
                        .joinToString(", ")
                        .ifBlank { null },
                    theme = readingTheme,
                    finished = continuation?.finished,
                    timeSpentMs = continuation?.timeSpentMs,
                    seriesName = continuation?.seriesName,
                    finishedVolume = continuation?.finishedVolume,
                    next = continuation?.next,
                    missingIndex = continuation?.missingIndex,
                    noNextInLibrary = continuation?.noNextInLibrary == true,
                    seriesCompletion = continuation?.seriesCompletion,
                    rtl = endpaperRtl,
                    tapLayout = tapLayout,
                    onTurnBack = {
                        showingEnd = false
                        onLeftEndpaper()
                    },
                    onLibrary = {
                        onLeftEndpaper()
                        onBack()
                    },
                    onOpenNext = onContinueNext,
                )
            }
        }

        // PixelCopy captures the inset publication view. Keep its exact
        // size and origin instead of stretching that image over the screen.
        val pageOverlayBounds = Modifier.layout { measurable, constraints ->
            val pageView = navigator?.publicationViewOrNull
            val location = IntArray(2)
            pageView?.getLocationInWindow(location)
            val width = pageView?.width?.coerceAtLeast(1) ?: constraints.maxWidth
            val height = pageView?.height?.coerceAtLeast(1) ?: constraints.maxHeight
            val placeable = measurable.measure(Constraints.fixed(width, height))
            layout(constraints.maxWidth, constraints.maxHeight) {
                placeable.place(
                    (location[0] - boxInWindow.x).toInt(),
                    (location[1] - boxInWindow.y).toInt(),
                )
            }
        }
        PageTurnOverlay(pageTurnEffect, pageOverlayBounds)
        PageCurlOverlay(pageCurl, pageOverlayBounds)

        val activeFocusState = focusReadingState
        if (activeFocusState != null) {
            val importedFonts by context.container.userFonts.fonts.collectAsStateWithLifecycle()
            val focusFontFamily = prefs.font.readingFamily(importedFonts, previewFontWeight(prefs.fontWeight))
            val navigatorOverflow = navigator?.overflow?.collectAsStateWithLifecycle()?.value
            val focusRtl = isFocusReadingRtl(
                navigatorProgression = navigatorOverflow?.readingProgression,
                publicationProgression = publication.metadata.readingProgression,
            )
            if (activeFocusState.sentence.isNotBlank()) {
                FocusReadingOverlay(
                    sentence = activeFocusState.sentence,
                    theme = readingTheme,
                    prefs = prefs,
                    fontFamily = focusFontFamily,
                    rtl = focusRtl,
                    scrolling = effectiveScrolling,
                    tapLayout = tapLayout,
                    chromeVisible = focusHudVisible,
                    onShowChrome = {
                        onFocusReadingAction.pause()
                        focusHudVisible = true
                    },
                    onHideChrome = { focusHudVisible = false },
                    onPrevious = { onFocusReadingAction.step(false) },
                    onNext = { onFocusReadingAction.step(true) },
                )
            }
            FocusReadingHud(
                visible = focusHudVisible,
                state = activeFocusState,
                chapterTitle = progress?.chapterTitle ?: activeFocusState.locator.title,
                bookTitle = publication.metadata.title,
                progressPercent = progress?.percent
                    ?: activeFocusState.locator.locations.totalProgression?.let { (it * 100).toInt().coerceIn(0, 100) },
                theme = readingTheme,
                onExitFocus = ::exitFocusReading,
                onOpenTypography = {
                    onFocusReadingAction.pause()
                    advancedOpenedFromMore = false
                    sheet = ReaderSheet.TYPOGRAPHY
                },
                onAutoAdvanceChanged = { auto ->
                    onFocusReadingAction.setAutoAdvance(auto)
                },
                onPlay = {
                    focusHudVisible = false
                    onFocusReadingAction.play()
                },
                onPause = onFocusReadingAction.pause,
                onSlower = { onFocusReadingAction.stepWpm(-1) },
                onFaster = { onFocusReadingAction.stepWpm(1) },
                onPrevious = { onFocusReadingAction.step(false) },
                onNext = { onFocusReadingAction.step(true) },
                modifier = behindViewer,
            )
        }

        // The ribbon is the marker for a page with no chrome on it. The
        // app bar is placed over this corner and hit first, and its
        // pointer input is not shared with the siblings under it
        // (sharePointerInputWithSiblings), so while the chrome is up a
        // tap here never reaches the ribbon at all. The bookmark button
        // in the bar is what answers there instead.
        if (!showingEnd && !chromeVisible && !focusReadingActive) {
            val ribbonTap = tapLayout.corners[PageCorner.TOP_RIGHT]
            BookmarkRibbon(
                bookmarked = bookmarked,
                tapLabel = if (ribbonTap == ReaderAction.DEFAULT) null else stringResource(ribbonTap.info.title),
                onTap = {
                    if (!isPinching()) {
                        if (ribbonTap == ReaderAction.DEFAULT) toggleBookmarkHere() else shortcuts.execute(ribbonTap)
                    }
                },
                theme = readingTheme,
                onToggle = ::toggleBookmarkHere,
                modifier = Modifier
                    .align(AbsoluteAlignment.TopRight)
                    .then(behindViewer)
                    .absolutePadding(right = 12.dp),
            )
        }
        // What gave the translations in the resource on screen, for the credit a
        // service's terms ask for. A stopped run keeps it until its words are gone.
        val shownTranslation = pageTranslation ?: restoringPageTranslation
        val translationsBy by remember(shownTranslation, navigator) {
            val run = shownTranslation ?: return@remember flowOf(emptySet<String>())
            val nav = navigator ?: return@remember run.swaps.map { swaps -> swaps.values.flatten().mapTo(mutableSetOf(), PageSwap::by) }
            val said = nav.currentLocator.map { ResourceAddress.canonicalPath(it.href.toString()) }
            // Readium can show the next resource before its locator names it,
            // so the view on screen is asked too and both are credited.
            val onScreen = nav.publicationViewOrNull?.let(::shownResource) ?: flowOf(null)
            combine(run.swaps, said, onScreen) { swaps, href, shown ->
                // Without a known resource, everything the run placed is credited.
                val placed = if (href == null && shown == null) {
                    swaps.values.flatten()
                } else {
                    setOfNotNull(href, shown).flatMap { swaps[it].orEmpty() }
                }
                placed.mapTo(mutableSetOf(), PageSwap::by)
            }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(emptySet())
        val showEditionCredit = googleCredit && translationsBy.none { pageIdentityService(it) == ML_KIT_PROVIDER }
        if (!showingEnd && !chromeVisible && (shownTranslation != null || showEditionCredit)) {
            Row(
                verticalAlignment = Alignment.Top,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .then(behindViewer)
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .padding(start = 12.dp),
            ) {
                pageTranslation?.let { run ->
                    TranslatedPageMark(
                        source = run.translator.source,
                        target = run.translator.target,
                        theme = readingTheme,
                        onClick = { chromeVisible = true },
                    )
                }
                if (showEditionCredit) GoogleEditionCredit(translate, readingTheme, Modifier.padding(top = 10.dp))
                translate.PageCredit(translationsBy, readingTheme, Modifier.padding(top = 10.dp))
            }
        }

        val extensionPill: @Composable (Modifier) -> Unit = { modifier ->
            extending?.let { anchor ->
                ExtendSelectionPill(
                    theme = readingTheme,
                    excerpt = anchor.start.text.highlight?.take(64)?.takeUnless { anchorVisible },
                    atTop = extensionAtTop && !chromeVisible,
                    onMove = {
                        extensionAtTop = chromeVisible || !extensionAtTop
                        chromeVisible = false
                    },
                    onReturn = { navigateLater(anchor.start, NavigatorPositionEvent.LOCAL_JUMP) },
                    onCancel = ::cancelExtension,
                    modifier = modifier,
                )
            }
        }
        if (extensionAtTop && !chromeVisible && !showingEnd) {
            extensionPill(Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.displayCutout))
        }

        // The bars come and go with the chrome, so this corner takes the
        // live navigation-bar inset: it lifts the pills clear of a bar
        // that is actually there, and asks for nothing when there is
        // none. Reading it ignoring visibility parked everything a
        // bar's height up an empty screen.
        //
        // The inset is taken here as a spacer rather than as padding on
        // the column, because the scrubber must not float on it: a
        // scrolled page runs all the way to the screen's edge, and a
        // panel lifted a bar's height off that edge leaves a strip of
        // the book printed underneath it, across the gesture pill
        // (#223). The scrubber takes the same inset inside its own
        // paper instead, so the panel reaches the edge while its
        // controls stay where they are.
        // On short screens the two panels together would cover the playback controls.
        val scrubberShown = !showingEnd && !focusReadingActive && chromeVisible && progress != null &&
            (listening == null || (presentation?.collapsed != false && effectivePlayerHeight >= READ_ALOUD_SCRUBBER_MIN_HEIGHT))
        val footerDrawn = listening == null && footerShowing && !showingEnd && !focusReadingActive &&
            !chromeVisible && extending == null && contentsTab == null &&
            footerShortcutFitsPage(effectiveScrolling, scrollFooter, appliedBottomReserve == footerReserve) &&
            jumpBack == null && catchUp == null && !translationResumedCue
        val returnLabel = companionPeek?.bookmark?.page?.let {
            stringResource(R.string.jump_back_to_page, it)
        } ?: stringResource(R.string.companion_peek_return)
        ReaderBottomControls(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .then(tabletopBottomModifier(foldPosture))
                .then(behindViewer),
            peek = companionPeek.takeUnless { showingEnd },
            returnLabel = returnLabel,
            theme = readingTheme,
            onReturn = returnToAsking,
            onShow = codexPanel?.let { { companion.codex.reveal() } },
        ) {
            if (!showingEnd) {
                if (!extensionAtTop || chromeVisible) extensionPill(Modifier.align(Alignment.CenterHorizontally))
                jumpBack?.takeIf { extending == null }?.let { target ->
                    JumpBackPill(
                        position = target.position,
                        fromSync = target.fromSync,
                        excerpt = target.excerpt,
                        remoteAt = target.remoteAt,
                        confidence = target.confidence,
                        resumePosition = target.resumePosition,
                        theme = readingTheme,
                        onJumpBack = { goBack(target) },
                        onDismiss = onProgressAction.dismissJumpBack,
                    )
                }
                // The way back outranks the way forward: a jump that just
                // happened is the fresher offer, and two pills is a quiz.
                if (jumpBack == null && extending == null) {
                    catchUp?.let { offer ->
                        CatchUpPill(
                            position = offer.position,
                            excerpt = offer.excerpt,
                            remoteAt = offer.remoteAt,
                            confidence = offer.confidence,
                            theme = readingTheme,
                            onCatchUp = {
                                // Taking the other device's place is the
                                // reader's newest choice; the page it sends
                                // them to counts as the app's own move.
                                returnRequested = false
                                effectScope.launch {
                                    if (onProgressAction.prepareCatchUp()) {
                                        onProgressAction.acceptCatchUp(offer)
                                    }
                                }
                            },
                            onDismiss = onProgressAction.dismissCatchUp,
                        )
                    }
                }
                if (chromeVisible && showEditionCredit) {
                    GoogleEditionCredit(translate, readingTheme, Modifier.align(Alignment.CenterHorizontally))
                }
                pageTranslation?.let { run ->
                    val state by run.state.collectAsStateWithLifecycle()
                    translate.PageBar(
                        translator = run.translator,
                        state = state,
                        answeredBy = translationsBy,
                        theme = readingTheme,
                        controls = chromeVisible || translationResumedCue,
                        onRetry = run::retry,
                        onStop = ::stopTranslatingBook,
                        onChange = ::changeTranslation,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                } ?: run {
                    // Stopped with the controls up: the words are still being put back.
                    if (chromeVisible && restoringPageTranslation != null) {
                        translate.PageCredit(translationsBy, readingTheme, Modifier.align(Alignment.CenterHorizontally))
                    }
                }
            }
            if (!audioOnly && !focusReadingActive && (!showingEnd || listening != null)) {
                player(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)),
                    Modifier.onSizeChanged { playerHeight = (it.height / density).dp },
                )
            }
            if (!showingEnd) {
                // Above the scrubber, so a reader who stopped the page by
                // raising the chrome finds play right there. The offers
                // above hold the page still on their own, and two pills
                // is a quiz, so the controls wait for them to be answered.
                val autoScrollControlsUp = autoScrollControlsShown(
                    armed = autoScrollArmed && effectiveScrolling,
                    paused = autoScrollPaused,
                    chromeVisible = chromeVisible,
                    linger = autoScrollControlsLinger,
                    blocked = jumpBack != null || catchUp != null,
                )
                AnimatedVisibility(
                    visible = autoScrollControlsUp,
                    enter = if (eInk) EnterTransition.None else fadeIn(tween(CHROME_ANIM_MS)),
                    exit = if (eInk) ExitTransition.None else fadeOut(tween(CHROME_ANIM_MS)),
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    AutoScrollControls(
                        playing = !autoScrollPaused && !chromeVisible,
                        speed = prefs.autoScrollSpeed,
                        theme = readingTheme,
                        onPlay = {
                            autoScrollPaused = false
                            chromeVisible = false
                            autoScrollControlsPoke += 1
                        },
                        onPause = {
                            autoScrollPaused = true
                            autoScrollControlsPoke += 1
                            holdScrolledPlaceNow()
                        },
                        onSlower = {
                            onPrefsAction.nudgeAutoScrollSpeed(-1)
                            autoScrollControlsPoke += 1
                        },
                        onFaster = {
                            onPrefsAction.nudgeAutoScrollSpeed(1)
                            autoScrollControlsPoke += 1
                        },
                        onStop = ::stopAutoScroll,
                    )
                }
                if (scrubberShown) {
                    ChromeEdgeFade(theme = readingTheme, solidAtTop = false)
                    ReadingScrubber(
                        progress = progress,
                        theme = readingTheme,
                        chapterTicks = remember(progress?.totalPositions) {
                            onProgressAction.chapterTicks()
                        },
                        namedChapters = onProgressAction.namedChapters,
                        titleAtPosition = onProgressAction.chapterTitleAtPosition,
                        positionAtProgression = onProgressAction.positionAtProgression,
                        onSeek = ::seekPosition,
                        settlePlace = holdReaderScrolledPlace,
                        positionNow = onProgressAction.positionNow,
                        onGoTo = { goToOpening = it },
                    )
                }
            }
            // The panel's own paper covers the bar when the panel is
            // there; this is the same lift for the times it is not.
            if (!scrubberShown) {
                val bottom = if (footerDrawn && companionPeek != null) {
                    WindowInsets.navigationBars.union(WindowInsets(bottom = footerReserve))
                } else WindowInsets.navigationBars
                Spacer(Modifier.windowInsetsBottomHeight(bottom))
            }
        }

        // The footer sits outside that column, on the screen's edge and
        // no inset at all, because it is the one piece of chrome drawn
        // while the bars are hidden. Riding the inset would have it
        // slide down as the bars animate away — a slide the page cannot
        // follow, since the page's reservation is a constant, and one
        // e-paper repaints as a smear. It never shares the corner: the
        // pills displace it rather than stack on it.
        //
        // Two states put a bar back over it, and both are accepted. A
        // bar swiped out transiently is drawn over the page without
        // changing an inset, so nothing could dodge it anyway, and it
        // takes itself away again. A window that is not allowed to hide
        // its bars at all — split screen — covers the footer for good;
        // the figures are lost, which is the graceful half of that
        // trade, where floating the footer up a bar it cannot predict
        // would print it through the page's last line instead.
        val footerReturns = footerReturnsToReading(footerTap, companionPeek)
        ReaderLiveFooterOverlay(
            navigator = { navigator },
            footerDrawn = { footerDrawn },
            progress = { progress },
            reflowable = reflowableText,
            screens = { sectionScreens },
            bookScreens = { bookScreens },
            mode = prefs.footerMode,
            left = prefs.footerLeft,
            right = prefs.footerRight,
            footerLocked = footerTap == ReaderAction.DISABLED,
            shortcutLabel = when {
                footerReturns -> returnLabel
                shortcut -> stringResource(footerTap.info.title)
                else -> null
            },
            onShortcut = when {
                footerReturns -> returnToAsking
                shortcut -> ({
                    shortcuts.report(footerTap, "footer")
                    shortcuts.execute(footerTap)
                })
                else -> null
            },
            footerReserve = footerReserve,
            theme = readingTheme,
            footerPickOpen = { footerPick != null },
            onCycleMode = onProgressAction.cycleFooterMode,
            onCycleField = onProgressAction.cycleFooterField,
            onPickSlot = { footerPick = it },
            modifier = behindViewer,
        )

        // Electronic paper cannot slide: it repaints in whole frames and
        // leaves the last one behind, so a 300ms slide arrives as a stack
        // of smeared bars. Snapping it into place is the same gesture,
        // drawn once.
        val chromeEnter = if (eInk) {
            EnterTransition.None
        } else {
            slideInVertically(tween(CHROME_ANIM_MS)) { -it } +
                fadeIn(tween(CHROME_ANIM_MS))
        }
        val chromeExit = if (eInk) {
            ExitTransition.None
        } else {
            slideOutVertically(tween(CHROME_ANIM_MS)) { -it } +
                fadeOut(tween(CHROME_ANIM_MS))
        }
        AnimatedVisibility(
            visibleState = chromeTransition,
            enter = chromeEnter,
            exit = chromeExit,
            modifier = Modifier.align(Alignment.TopCenter).then(behindViewer),
        ) {
            Column {
                // Back, six actions and edge padding take 344 dp before the title.
                val separateRow = (audio != null || chooseNarration != null) && windowWidth() < 440.dp
                val narrationButton: @Composable () -> Unit = {
                    if (audio != null) {
                        IconButton(
                            onClick = {
                                chromeVisible = false
                                readAloudFeature.stop()
                            },
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.MenuBook, stringResource(R.string.audiobook_stop))
                        }
                    } else if (chooseNarration != null) {
                        IconButton(onClick = chooseNarration) {
                            Icon(Icons.Outlined.Headphones, stringResource(R.string.audiobook_choose))
                        }
                    }
                }
                val bookTitle: @Composable (Modifier) -> Unit = { modifier ->
                    Text(
                        text = publication.metadata.title.orEmpty(),
                        modifier = modifier.clickable(
                            role = Role.Button,
                            onClickLabel = stringResource(R.string.reader_menu_book_info),
                            onClick = { sheet = ReaderSheet.BOOK_INFO },
                        ),
                        color = readingTheme.chromeForeground,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TopAppBar(
                    title = { if (!separateRow) bookTitle(Modifier) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.reader_back),
                            )
                        }
                    },
                    actions = {
                        if (!separateRow) narrationButton()
                        IconButton(onClick = { searchFor = "" }) {
                            Icon(
                                Icons.Outlined.Search,
                                contentDescription = stringResource(R.string.reader_search),
                            )
                        }
                        // "Aa" is what a reader looks for and what every other
                        // reading app draws here, so it stays — but it is a
                        // picture of two letters, not a word, and TalkBack
                        // announcing "Aa" describes nothing. The button says
                        // what it opens instead.
                        val typographyLabel = stringResource(R.string.reader_typography)
                        IconButton(
                            onClick = {
                                advancedOpenedFromMore = false
                                sheet = ReaderSheet.TYPOGRAPHY
                            },
                            modifier = Modifier.semantics {
                                contentDescription = typographyLabel
                            },
                        ) {
                            Text(
                                text = "Aa",
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        IconButton(onClick = { contentsTab = ContentsTab.CONTENTS }) {
                            Icon(
                                Icons.AutoMirrored.Outlined.List,
                                contentDescription = stringResource(R.string.reader_contents),
                            )
                        }
                        // The bar owns this corner while it is up, ribbon and
                        // all, so it owns the bookmark with it. Next to the
                        // corner, with only the overflow past it.
                        IconButton(onClick = ::toggleBookmarkHere) {
                            Icon(
                                if (bookmarked) {
                                    Icons.Filled.Bookmark
                                } else {
                                    Icons.Outlined.BookmarkBorder
                                },
                                contentDescription = stringResource(
                                    if (bookmarked) {
                                        R.string.reader_remove_bookmark
                                    } else {
                                        R.string.reader_add_bookmark
                                    },
                                ),
                            )
                        }
                        IconButton(onClick = { sheet = ReaderSheet.MORE }) {
                            Icon(
                                Icons.Outlined.MoreVert,
                                contentDescription = stringResource(R.string.more_options),
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = readingTheme.background,
                        navigationIconContentColor = readingTheme.chromeForeground,
                        actionIconContentColor = readingTheme.chromeForeground,
                    ),
                )
                if (separateRow) {
                    Surface(color = readingTheme.background, contentColor = readingTheme.chromeForeground) {
                        Row(
                            Modifier.fillMaxWidth()
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                                .padding(start = 16.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            bookTitle(Modifier.weight(1f))
                            narrationButton()
                        }
                    }
                }
                ChromeEdgeFade(theme = readingTheme, solidAtTop = true)
            }
        }

        // Last inside the box, and so on top of everything in it: a note is
        // the thing the reader just asked for, and the page, the pills and
        // the chrome are all what they asked to be shown it over.
        footnote?.let { note ->
            Box(Modifier.fillMaxSize().then(behindViewer)) {
                FootnoteCard(
                    html = note.html,
                    theme = readingTheme,
                    anchorY = lastTouchY,
                    anchorX = lastTouchX,
                    foldPosture = foldPosture,
                    onGoToNote = {
                        onDismissFootnote()
                        navigator?.let { nav ->
                            // The captured place predates the card and any
                            // reveal below. Use it for the return offer before
                            // the note's layout can move the reader.
                            val origin = note.origin
                            val here = origin ?: nav.currentLocator.value
                            val from = here.restorePoint()
                            val fragment = note.link.href.toString().substringAfter('#', "")
                            effectScope.launch {
                                // The note is hidden in the page it belongs
                                // to, so going to it without this is going
                                // nowhere. Revealed before the jump rather
                                // than after, because after, the reader is
                                // already looking at the empty place it
                                // should have been.
                                //
                                // Putting a block back into the page moves
                                // every block after it, so the reveal is held
                                // in the reflow scope and settled inside it.
                                // Outside, that movement is the navigator
                                // announcing pages nobody turned.
                                if (fragment.isNotEmpty()) {
                                    reflow.within {
                                        val before = ExactLocatorAnchor.layoutSignature(nav)
                                        val revealed = FootnoteLayout.reveal(nav, fragment)
                                        // The hidden note was skipped when the
                                        // page's repairs first ran. Once it
                                        // is visible, mark its first blocks
                                        // before navigating to it.
                                        val repaired = reflowableText && repairPage(nav)
                                        if (revealed || repaired) {
                                            awaitReflowSettled(nav, before)
                                        }
                                    }
                                }
                                // Armed only now, and from the place read
                                // above. The marker is single use, so a
                                // reveal that announced anything would have
                                // spent it on the text moving and left the
                                // jump itself to be recorded as reading: a
                                // distance nobody read, taught to the pace
                                // estimator and published as progress.
                                // Record the jump even without a verified
                                // origin. The fallback policy only controls
                                // whether the reader gets a return offer.
                                val returnFrom = origin
                                    ?: here.takeIf { note.mayFallbackToPublishedPlace }
                                onProgressAction.jumpFrom(
                                    returnFrom,
                                    note.mayFallbackToPublishedPlace,
                                )
                                peekReturn.clear()
                                val noteToken = moves.issue(
                                    from = from,
                                    to = publication.locatorFromLink(note.link)?.destination(),
                                    nowMs = SystemClock.elapsedRealtime(),
                                )
                                if (nav.goIfShown(note.link)) {
                                    moves.readerNavigated()
                                } else {
                                    moves.cancel(noteToken)
                                }
                            }
                        }
                    },
                    onDismiss = onDismissFootnote,
                )
            }
        }

        // Above the note guard rather than below it, because a pinch is
        // refused outright while a note is open, so the two can never be
        // on screen together.
        ReaderGestureHudOverlay(
            pinchRefused = { pinchRefused },
            pinchTarget = { pinchTarget },
            brightnessSwiping = { brightnessSwiping },
            brightnessPreview = { brightnessPreview?.takeIf { it.slot == activeBrightnessSlot }?.value },
            theme = readingTheme,
            modifier = Modifier.fillMaxSize().then(behindViewer),
        )

        // Last of all: a picture asked for full screen is the thing the
        // reader is looking at, and everything else in the box is what
        // they asked to be shown it over.
        viewedImage?.let {
            ImageViewer(image = it, theme = readingTheme, onDismiss = { viewedImage = null })
        }
    }

    // Letting a selection go from our own bar rather than from the page.
    //
    // clearSelection() only asks the web view; the action mode is destroyed
    // a beat later, and the CLEARED that its destruction sends arrives
    // later still. A read started before the tap would land in that gap and
    // put the bar back up over a passage the reader has already dealt with,
    // so the same event is raised here first, where it cancels that read
    // instead of racing it.
    fun dismissSelection() {
        extensionEnd = null
        retainedDictionarySelection?.discard()
        retainedDictionarySelection = null
        automaticSelection = null
        pendingLookup = null
        onSelectionDismissed()
        navigator?.clearSelection()
        selection = null
        tappedSelection = null
    }

    // On a translated page, text before the sentence the translation started
    // from stays in the book's language. Null when the page cannot tell.
    suspend fun selectionShowsTranslation(
        nav: EpubNavigatorFragment,
        run: PageTranslation<Locator>,
        active: ActiveSelection,
        displayedText: String?,
    ): Boolean? {
        val originalSentence = displayedText?.let { text ->
            ResourceAddress.canonicalPath(active.locator.href.toString())?.let { href ->
                run.original(href, text, active.locator.text.before)
            }
        }
        val translatedSentence = originalSentence?.let { run.translationOf(it) } ?: return false
        return TranslatedPages.selectionIntersectsAppliedSwap(nav, translatedSentence.sentence)
    }

    fun lookUpSelection(active: ActiveSelection, automatically: Boolean = false, saveVocabulary: Boolean = false) {
        val translationRun = if (pageTranslated) pageTranslation ?: restoringPageTranslation else null
        fun abandonAutomaticLookup() {
            if (automatically && automaticSelection === active) {
                retainedDictionarySelection?.discard()
                retainedDictionarySelection = null
                automaticSelection = null
            }
        }
        fun openLookup(query: DefinitionQuery, block: SelectionBlock.Capture?) {
            val locator = active.locator
            val language = vocabularyLanguage(query.language ?: publication.metadata.languages.firstOrNull())
            val sentence = if (saveVocabularyContextNow && query.word.length <= MAX_VOCABULARY_WORD_LENGTH) {
                when {
                    block?.before != null && block.after != null ->
                        vocabularySentence(block.before, query.word, block.after, language)
                    !pageTranslated -> vocabularySentence(locator.text.before, active.text, locator.text.after, language)
                    else -> null
                }
            } else {
                null
            }
            val place = SelectionBlock.place(locator, block?.selector)
            val locationKey = vocabularyLocationKey(place.toJSON().toString())
            val storedPlace = if (saveVocabularyContextNow) place else place.copy(
                text = Locator.Text(highlight = place.text.highlight),
            )
            val occurrence = VocabularyOccurrence(
                bookUrl = vocabularyBookId,
                bookTitle = publication.metadata.title.orEmpty(),
                locationKey = locationKey,
                locator = storedPlace.toJSON().toString(),
                sentence = sentence,
                lastSeenAt = 0,
            )
            if (saveVocabulary) {
                effectScope.launch {
                    try {
                        val saved = vocabulary.collect(VocabularyLookup(query.word, language, occurrence), null, null)
                        Toast.makeText(
                            context,
                            if (saved != null) R.string.vocabulary_saved else R.string.vocabulary_selection_too_long,
                            Toast.LENGTH_SHORT,
                        ).show()
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        Toast.makeText(context, R.string.vocabulary_error, Toast.LENGTH_SHORT).show()
                    }
                }
            } else when (dictionary.target) {
                DefinitionTarget.BUILT_IN -> {
                    vocabularySource = query to occurrence
                    defineWord = query
                }
                DefinitionTarget.EXTERNAL_APP -> {
                    context.lookUpExternally(query.word, dictionary.baseUrl)
                    effectScope.launch {
                        try {
                            vocabulary.collect(
                                VocabularyLookup(query.word, language, occurrence), null, null,
                                existingOnly = !autoSaveVocabularyNow,
                            )
                        } catch (error: kotlinx.coroutines.CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            Toast.makeText(context, R.string.vocabulary_error, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
        if (pageTranslated) {
            val nav = navigatorNow
            val run = translationRun
            if (nav == null || run == null) {
                dismissSelection()
                Toast.makeText(
                    context,
                    R.string.dictionary_translated_selection_failed,
                    Toast.LENGTH_SHORT,
                ).show()
            } else if (active === tappedSelection) {
                // A tapped mark has no page selection; its saved words are the translation's.
                val query = definitionQuery(
                    originalText = active.text,
                    displayedText = null,
                    language = run.translator.target,
                    useDisplayedText = false,
                )
                dismissSelection()
                if (query == null) {
                    Toast.makeText(context, R.string.dictionary_translated_selection_failed, Toast.LENGTH_SHORT).show()
                } else {
                    openLookup(query, null)
                }
            } else {
                effectScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    val displayedText = TranslatedPages.selectedText(nav)
                    if (navigatorNow !== nav || (tappedSelection ?: selection ?: automaticSelection) !== active) {
                        abandonAutomaticLookup()
                        return@launch
                    }
                    if (
                        !pageTranslated ||
                        (pageTranslation ?: restoringPageTranslation) !== run
                    ) {
                        dismissSelection()
                        return@launch
                    }
                    val showsTranslation = selectionShowsTranslation(nav, run, active, displayedText)
                    if (navigatorNow !== nav || (tappedSelection ?: selection ?: automaticSelection) !== active) {
                        abandonAutomaticLookup()
                        return@launch
                    }
                    if (
                        !pageTranslated ||
                        (pageTranslation ?: restoringPageTranslation) !== run
                    ) {
                        dismissSelection()
                        return@launch
                    }
                    val lookupLanguage = when (showsTranslation) {
                        true -> run.translator.target
                        false -> run.translator.source ?: publication.metadata.languages.firstOrNull()
                        null -> {
                            dismissSelection()
                            Toast.makeText(
                                context,
                                R.string.dictionary_translated_selection_failed,
                                Toast.LENGTH_SHORT,
                            ).show()
                            return@launch
                        }
                    }
                    val query = definitionQuery(
                        originalText = active.text,
                        displayedText = displayedText,
                        language = lookupLanguage,
                        useDisplayedText = true,
                    )
                    val block = if (query == null || active === tappedSelection ||
                        query.word.length > MAX_VOCABULARY_WORD_LENGTH
                    ) null else SelectionBlock.read(nav, active.locator.href.toString(), query.word, saveVocabularyContextNow)
                    if (navigatorNow !== nav || (tappedSelection ?: selection ?: automaticSelection) !== active ||
                        !pageTranslated || (pageTranslation ?: restoringPageTranslation) !== run
                    ) {
                        abandonAutomaticLookup()
                        return@launch
                    }
                    if (!automatically) dismissSelection()
                    if (query == null) {
                        if (automatically) dismissSelection()
                        Toast.makeText(
                            context,
                            R.string.dictionary_translated_selection_failed,
                            Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        openLookup(query, block)
                    }
                }
            }
        } else {
            effectScope.launch(start = CoroutineStart.UNDISPATCHED) {
                val nav = navigatorNow
                val query = definitionQuery(
                    originalText = active.text,
                    displayedText = null,
                    language = publication.metadata.languages.firstOrNull(),
                    useDisplayedText = false,
                )
                val block = if (nav != null && query != null && active !== tappedSelection &&
                    query.word.length <= MAX_VOCABULARY_WORD_LENGTH
                ) {
                    SelectionBlock.read(nav, active.locator.href.toString(), query.word, saveVocabularyContextNow)
                } else null
                if (navigatorNow !== nav || pageTranslated || (tappedSelection ?: selection ?: automaticSelection) !== active) {
                    abandonAutomaticLookup()
                    return@launch
                }
                if (query != null) openLookup(query, block) else abandonAutomaticLookup()
                if (!automatically) dismissSelection()
            }
        }
    }

    // The settled selection trails a handle drag by the settle delay and a
    // slow read, so a tap in that gap would act on the word the long press
    // landed on (#388). The page is asked again before the bar acts. A
    // tapped mark has no page selection to ask. A strict read gives up
    // when the page cannot answer instead of trusting the settled one.
    suspend fun liveSelection(active: ActiveSelection, strict: Boolean = false): ActiveSelection? {
        if (active === tappedSelection) return active
        val nav = navigatorNow ?: return active.takeUnless { strict }
        val read = nav.currentSelection()
        if (navigatorNow !== nav || selection == null) return null
        if (read == null && strict) return null
        if (read != null) {
            // An equal value keeps the instance the bar already holds.
            selection = ActiveSelection(read.locator, read.rect)
        }
        return selection
    }

    fun beginExtension(active: ActiveSelection) {
        val nav = navigatorNow ?: return
        val serial = touch.serial
        val layout = layoutGeneration
        effectScope.launch {
            val live = liveSelection(active, strict = true) ?: return@launch
            val anchor = SelectionExtension.begin(nav, live.locator)
            if (nav !== navigatorNow || selection !== live || serial != touch.serial ||
                layout != layoutGeneration || pageTranslated || extending != null
            ) {
                anchor?.discard()
                return@launch
            }
            if (anchor == null) {
                Toast.makeText(context, R.string.selection_text_unavailable, Toast.LENGTH_SHORT).show()
                return@launch
            }
            anchorVisible = true
            extending = anchor
            dismissSelection()
        }
    }

    // Wait for the second long press to finish before changing its range.
    // Replacing a range can restart ActionMode, so its intermediate CLEARED
    // must not cancel the pending join or arm a new dictionary lookup.
    LaunchedEffect(extending) {
        val anchor = extending ?: return@LaunchedEffect
        val nav = navigator ?: return@LaunchedEffect
        while (extending === anchor) {
            snapshotFlow { selection != null && !fingerDown }.first { it }
            val serial = touch.serial
            fun wanted() = extending === anchor && nav === navigatorNow && serial == touch.serial &&
                !fingerDown && !pageTranslated && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            val endpoint = anchor.finish(nav, ::wanted)
            if (!wanted()) break
            if (endpoint != null) {
                withFrameNanos { }
                val combined = nav.currentSelection()
                if (!wanted()) break
                if (combined != null && anchor.current(nav)) {
                    lookupGesture.selectText()
                    endpoint.offset(-boxInWindow.x, -boxInWindow.y)
                    extensionEnd = endpoint
                    selection = ActiveSelection(combined.locator, combined.rect)
                    break
                }
            }
            dismissSelection()
            Toast.makeText(context, R.string.selection_text_unavailable, Toast.LENGTH_SHORT).show()
            if (!anchor.current(nav) || anchor.visible() == null) break
        }
        if (extending === anchor) extending = null
    }

    // One set of actions for the bar and for the definition sheet a long
    // press opens. The sheet acts on the selection it was opened for and
    // closes first.
    var intentAvailability by remember { mutableStateOf(0) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) intentAvailability++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val processAvailable = remember(intentAvailability) { context.canHandleSelectionIntent(processTextIntent()) }
    val webSearchAvailable = remember(intentAvailability) { context.canHandleSelectionIntent(webSearchIntent()) }

    // A double tap on the selection bar would launch two async CFI captures for
    // the same selection and duplicate the local mark, so only one runs at a time.
    var bookOrbitCaptureInFlight by remember { mutableStateOf(false) }

    fun selectionActionsFor(
        active: ActiveSelection,
        inSheet: Boolean,
        smartActions: List<SmartSelectionAction> = emptyList(),
    ): SelectionActions {
        // The language is that of the text as shown, which on a translated
        // page can still be the book's own. The sheet keeps the one its
        // lookup resolved.
        fun actOnShownText(withLanguage: Boolean, block: (String, String?) -> Unit) {
            val sheetLanguage = defineWord?.language
            effectScope.launch(start = CoroutineStart.UNDISPATCHED) {
                val nav = navigatorNow
                val translatedAt = pageTranslatedTurns
                val live = if (inSheet) active else liveSelection(active) ?: return@launch
                if (navigatorNow !== nav || translatedAt != pageTranslatedTurns) return@launch
                // A tapped mark has no page selection to read; its saved words are what it shows.
                val tapped = !inSheet && live === tappedSelection
                val text = if (tapped) live.text.takeIf { it.isNotBlank() } else selectionActionText(
                    original = live.text,
                    translated = pageTranslated,
                    inSheet = inSheet,
                    retainedText = retainedDictionarySelection?.displayedText,
                    readDisplayedText = { nav?.let { TranslatedPages.selectedText(it) } },
                )
                val run = pageTranslation ?: restoringPageTranslation
                val shownLanguage = when {
                    !withLanguage || !pageTranslated -> null
                    inSheet -> sheetLanguage
                    tapped || nav == null || run == null || text == null -> run?.translator?.target
                    selectionShowsTranslation(nav, run, live, text) == false -> run.translator.source
                    else -> run.translator.target
                }
                val stillSelected = if (inSheet) automaticSelection === active else
                    live === selection || live === tappedSelection
                if (!stillSelected || navigatorNow !== nav || translatedAt != pageTranslatedTurns) return@launch
                if (text == null) {
                    Toast.makeText(context, R.string.selection_text_unavailable, Toast.LENGTH_SHORT).show()
                    return@launch
                }
                if (inSheet) defineWord = null
                block(text, if (withLanguage) selectionSearchLanguage(publication.metadata.languages, shownLanguage) else null)
            }
        }
        fun actOnDisplayedText(block: (String) -> Unit) = actOnShownText(false) { text, _ -> block(text) }
        fun act(block: (ActiveSelection) -> Unit) {
            if (inSheet) {
                defineWord = null
                block(active)
            } else {
                effectScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    liveSelection(active)?.let(block)
                }
            }
        }
        return SelectionActions(
            layout = selectionActionLayout,
            onExtend = if (!inSheet && active.existing == null && reflowableText && !verticalText && !pageTranslated) {
                { beginExtension(active) }
            } else null,
            onWebsite = { entry -> actOnShownText(withLanguage = true) { text, language ->
                val here = progressFlow.value
                val shownPage = footerPages(reflowableText, sectionScreens, here, bookScreens)
                val book = SelectionBookContext(
                    title = publication.metadata.title,
                    authors = publication.metadata.authors.map { it.name },
                    chapter = here?.chapterTitle ?: active.locator.title,
                    progress = (active.locator.locations.totalProgression?.toFloat() ?: here?.totalProgression)
                        ?.let { (it * 100).toInt().coerceIn(0, 100) },
                    page = shownPage?.page,
                    pages = shownPage?.pages,
                    isbn = isbnOf(publication.metadata.identifier),
                )
                val query = if (entry.action.asksAi) context.askAiPrompt(text, language, book) else text
                selectionWebsiteIntent(entry, query, language, book)?.let { context.launchSelectionIntent(it) }
                dismissSelection()
            } },
            onSaveVocabulary = if (!inSheet && dictionary.target == DefinitionTarget.EXTERNAL_APP) {
                { act { live -> lookUpSelection(live, saveVocabulary = true) } }
            } else null,
            onCopy = { actOnDisplayedText { text -> context.copySelection(text); dismissSelection() } },
            onCitation = { actOnDisplayedText { text ->
                context.copySelection(citationText(text, publication.metadata.title, publication.metadata.authors.map { it.name }))
                dismissSelection()
            } },
            onOpenWith = if (processAvailable) ({ actOnDisplayedText { text ->
                context.launchSelectionIntent(processTextIntent(text), chooser = true); dismissSelection()
            } }) else null,
            onWebSearch = if (webSearchAvailable) ({ actOnDisplayedText { text ->
                context.launchSelectionIntent(webSearchIntent(text)); dismissSelection()
            } }) else null,
            onHighlight = { tint ->
                val translatedAt = pageTranslatedTurns
                act { live ->
                    if (translatedAt != pageTranslatedTurns || translation != translationNow()) return@act
                    if (translation != null) {
                        onAnnotationAction.highlight(live.locator.inTranslation(translation), tint, live.existing?.id)
                        dismissSelection()
                        return@act
                    }
                    val nav = navigatorNow
                    val opened = openedBookOrbit
                    if (nav != null && opened != null && live.existing == null && !inSheet) {
                        if (bookOrbitCaptureInFlight) return@act
                        bookOrbitCaptureInFlight = true
                        // Save the local mark first so it survives the reader
                        // closing mid-capture, then read the live selection's
                        // range CFI before the selection is dismissed and push
                        // the mark to BookOrbit.
                        val localId = onAnnotationAction.highlight(live.locator, tint, live.existing?.id)
                        val madeFrom = live.text
                        effectScope.launch {
                            try {
                                val captured = try {
                                    BookOrbitSelectionCfi.capture(
                                        nav, opened, checkBookOrbitContext, originalBookOrbitDocument,
                                    )
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Exception) {
                                    Log.w("bookorbit-annotation", "selection capture failed", error)
                                    null
                                }
                                if (captured != null && BookOrbitAnnotationCfi.sameText(captured.text, madeFrom)) {
                                    onAnnotationAction.pushAnnotationToBookOrbit(
                                        localId, captured.cfi, captured.text, tint.name, null, live.locator.title,
                                    )
                                } else if (captured != null) {
                                    Log.w("bookorbit-annotation", "capture outran the selection it was for; not pushed")
                                }
                            } finally {
                                bookOrbitCaptureInFlight = false
                            }
                            if (selection?.locator?.text?.highlight == madeFrom) dismissSelection()
                        }
                        return@act
                    }
                    onAnnotationAction.highlight(live.locator, tint, live.existing?.id)
                    dismissSelection()
                }
            },
            onNote = if (!pageTranslated && !alternateLanguage) ({
                act { live ->
                    val nav = navigatorNow
                    val opened = openedBookOrbit
                    if (nav != null && opened != null && live.existing == null && !inSheet) {
                        if (bookOrbitCaptureInFlight) return@act
                        bookOrbitCaptureInFlight = true
                        val madeFrom = live.text
                        effectScope.launch {
                            try {
                                val captured = try {
                                    BookOrbitSelectionCfi.capture(
                                        nav, opened, checkBookOrbitContext, originalBookOrbitDocument,
                                    )
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Exception) {
                                    Log.w("bookorbit-annotation", "selection capture failed", error)
                                    null
                                }
                                val cfi = captured?.takeIf { BookOrbitAnnotationCfi.sameText(it.text, madeFrom) }?.cfi
                                noteFor = live.copy(bookOrbitCfi = cfi)
                            } finally {
                                bookOrbitCaptureInFlight = false
                            }
                            if (selection?.locator?.text?.highlight == madeFrom) dismissSelection()
                        }
                        return@act
                    }
                    noteFor = live
                    dismissSelection()
                }
            }) else null,
            onSearch = {
                act { live ->
                    searchFor = live.text
                    dismissSelection()
                }
            },
            onCompanion = companion?.let { lookups ->
                {
                    act { live ->
                        // Readium's locator does not say where in its file the
                        // selection is; ask the page while the selection is live.
                        val nav = navigator.takeIf { tappedSelection == null }
                        val translated = pageTranslated
                        val opened = openedBookOrbit
                        effectScope.launch {
                            val block = nav?.let { SelectionBlock.selector(it, live.locator.href.toString()) }
                            // An answer saved from a fresh selection becomes a passage note, so
                            // it needs the range CFI a mark made here would carry: read it now,
                            // while the selection is still on the page.
                            val cfi = if (nav != null && opened != null && live.existing == null &&
                                !inSheet && !translated
                            ) {
                                try {
                                    BookOrbitSelectionCfi.capture(
                                        nav, opened, checkBookOrbitContext, originalBookOrbitDocument,
                                    )
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Exception) {
                                    Log.w("bookorbit-annotation", "selection capture failed", error)
                                    null
                                }
                            } else {
                                null
                            }
                            if (nav != null && navigatorNow !== nav) return@launch
                            if (live !== tappedSelection && live !== selection && live !== automaticSelection) {
                                return@launch
                            }
                            if (pageTranslated != translated) return@launch
                            lookups.open(
                                live.text,
                                SelectionBlock.place(live.locator, block),
                                translated,
                                // Passage notes are off here; a saved answer becomes a book note.
                                if (translated || alternateLanguage) null else NoteTarget(
                                    live.locator,
                                    live.existing?.id,
                                    cfi?.takeIf { BookOrbitAnnotationCfi.sameText(it.text, live.text) }?.cfi,
                                ),
                            )
                            dismissSelection()
                        }
                    }
                }
            },
            onLookUp = { act { lookUpSelection(it) } },
            onShare = {
                act { live ->
                    context.shareText(live.text, publication.metadata.title)
                    context.container.usageReporting.capture(com.chmouel.liseur.insights.UsageEvent.READER_EXPORTED, mapOf("scope" to "passage"))
                    dismissSelection()
                }
            },
            onDelete = active.existing?.let { existing ->
                {
                    onAnnotationAction.remove(existing)
                    dismissSelection()
                }
            },
            onTranslate = if (translate.isAvailable && translateReady && !pageTranslated) {
                {
                    act { live ->
                        translatePassage = live
                        dismissSelection()
                    }
                }
            } else {
                null
            },
            translateLabel = translateLabel,
            onReadAloud = readAloud
                ?.takeIf { readAloudFeature.isAvailable && (readAloudConfigured || audioAction != null) }
                ?.let { reading ->
                    {
                        act { live ->
                            val selectionWasTranslated = pageTranslated
                            val nav = navigator
                            // Translated words are not in the book; read from the sentence they translate.
                            val original = (pageTranslation ?: restoringPageTranslation)
                                ?.let { TranslatedPages.original(it, live.locator) }
                            suspend fun startingPoint(): Locator {
                                val source = readAloudStartLocator(live.locator, original, selectionWasTranslated)
                                if (original != null || nav == null) return source
                                val spoken = SpokenPassage.startingPoint(nav, source)
                                return if (selectionWasTranslated) capture(nav, spoken) else spoken
                            }
                            fun speak() {
                                effectScope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    startReadAloudFromHere(reading, startingPoint = ::startingPoint)
                                }
                            }
                            narrate(::dismissSelection, ::speak)
                        }
                    }
                },
            // The actions were classified from the selection as it was;
            // a handle dragged since then makes them about other words.
            smartActions = smartActions.map { action ->
                action.copy(
                    onInvoke = {
                        effectScope.launch(start = CoroutineStart.UNDISPATCHED) {
                            val live = liveSelection(active, strict = true) ?: return@launch
                            if (live.text.trim() == action.text) action.onInvoke()
                        }
                    },
                )
            },
        )
    }

    DisposableEffect(Unit) {
        onDispose { retainedDictionarySelection?.discard() }
    }

    // A rebuilt navigator (rotation, scroll or font change) takes the
    // retained range with it, so the sheet loses its selection actions
    // and Select text, but the definition itself still stands.
    LaunchedEffect(navigator) {
        retainedDictionarySelection?.discard()
        retainedDictionarySelection = null
        automaticSelection = null
        pendingLookup = null
        lookupGesture.clear()
    }

    LaunchedEffect(pageTranslatedTurns, dictionary.target) {
        retainedDictionarySelection?.discard()
        retainedDictionarySelection = null
        if (automaticSelection != null) defineWord = null
        automaticSelection = null
        pendingLookup = null
        lookupGesture.clear()
    }

    val selectionLocale = LocalConfiguration.current.locales[0]
    LaunchedEffect(selection, dictionary.onLongPress, dictionary.target) {
        val active = selection ?: return@LaunchedEffect
        if (extending != null || !dictionary.onLongPress || dictionary.target != DefinitionTarget.BUILT_IN ||
            tappedSelection != null || automaticSelection != null || defineWord != null ||
            active.existing != null || pendingLookup != null || lookupGesture.handled
        ) return@LaunchedEffect
        val nav = navigatorNow ?: return@LaunchedEffect
        pendingLookup = PendingLookup(touch.serial, nav, pageTranslatedTurns, active.locator.href)
    }

    // Keyed on the pending lookup rather than the selection, which keeps
    // changing while the finger drags it over more words.
    LaunchedEffect(pendingLookup) {
        val pending = pendingLookup ?: return@LaunchedEffect
        val nav = pending.navigator
        fun stillWanted(): Boolean = pendingLookup === pending && navigatorNow === nav &&
            pageTranslatedTurns == pending.translatedAt && touch.serial == pending.touchSerial &&
            selection != null && tappedSelection == null && automaticSelection == null && defineWord == null
        // Handle drags on the selection left behind must not arm another lookup.
        fun giveUp() {
            if (pendingLookup !== pending) return
            pendingLookup = null
            if (selection != null) lookupGesture.selectText()
        }
        snapshotFlow { fingerDown }.first { !it }
        // The settled selection trails the last step of the drag.
        val read = if (stillWanted()) nav.currentSelection() else null
        if (read == null || !stillWanted() || read.locator.href != pending.href) {
            giveUp()
            return@LaunchedEffect
        }
        // An equal value keeps the instance the selection already holds.
        selection = ActiveSelection(read.locator, read.rect)
        val active = selection ?: run {
            giveUp()
            return@LaunchedEffect
        }
        val text = if (pageTranslated) TranslatedPages.selectedText(nav) else active.text
        if (!stillWanted() || selection !== active) {
            giveUp()
            return@LaunchedEffect
        }
        val language = if (pageTranslated) {
            (pageTranslation ?: restoringPageTranslation)?.translator?.target
        } else {
            publication.metadata.languages.firstOrNull()
        }
        val locale = language?.let(java.util.Locale::forLanguageTag) ?: selectionLocale
        if (text == null || !lookupGesture.select(text, locale)) {
            giveUp()
            return@LaunchedEffect
        }
        val retained = DictionarySelection.save(nav, active.locator.href.toString())
        if (retained == null || !stillWanted() || selection !== active) {
            retained?.discard()
            giveUp()
            return@LaunchedEffect
        }
        retainedDictionarySelection = retained
        automaticSelection = active
        pendingLookup = null
        lookUpSelection(active, automatically = true)
    }

    // Not composed at all while a picture is open, rather than hidden the
    // way the rest of the chrome is. This one is a `Popup`, which is a
    // window of its own: a modifier on the box around it reaches neither
    // its semantics nor its drawing order, so hiding it would leave a bar
    // of buttons a screen reader could still operate — and draw them over
    // the picture besides. The selection itself is untouched and comes
    // back with the bar when the picture is dismissed.
    //
    // A tapped mark that carries a note opens as the note, not as the bar:
    // the reader put words there, and seeing them is what the tap was
    // for. The sheet is modal and has its own scrim, so unlike the bar it
    // is not placed by the selection's rectangle. A passage the reader
    // selected by hand over such a mark still gets the bar: they were
    // reaching for the words, not the note.
    val overlaysContent: @Composable () -> Unit = {
        val notedTap = tappedSelection?.takeIf { !it.existing?.note.isNullOrBlank() }
        notedTap
            ?.takeIf { viewedImage == null }
            ?.let { active ->
                val existing = active.existing ?: return@let
                val passage = existing.text?.takeIf { it.isNotBlank() } ?: active.text
                NoteSheet(
                    annotation = existing,
                    passage = passage,
                    theme = readingTheme,
                    palette = highlightPalette,
                    actions = remember(active) {
                        NoteSheetActions(
                            onEdit = {
                                noteFor = active
                                dismissSelection()
                            },
                            onRecolour = { tint ->
                                onAnnotationAction.highlight(active.locator, tint, existing.id)
                            },
                            onShare = {
                                context.shareText(
                                    NoteText.share(passage, existing.note),
                                    publication.metadata.title,
                                )
                                context.container.usageReporting.capture(com.chmouel.liseur.insights.UsageEvent.READER_EXPORTED, mapOf("scope" to "annotations"))
                                dismissSelection()
                            },
                            onDelete = {
                                onAnnotationAction.remove(existing)
                                dismissSelection()
                            },
                        )
                    },
                    onDismiss = ::dismissSelection,
                )
            }

        (tappedSelection ?: selection)
            ?.takeIf { extending == null && viewedImage == null && notedTap == null && automaticSelection == null && pendingLookup == null }
            ?.let { active ->
                val translationRun = if (pageTranslated) {
                    pageTranslation ?: restoringPageTranslation
                } else {
                    null
                }
                // A translated page shows other words than the locator
                // holds, so it gets no smart actions.
                val smartActions = rememberSmartSelectionActions(
                    text = active.text.takeUnless { pageTranslated },
                    languageTags = publication.metadata.languages.firstOrNull(),
                    onActionInvoked = ::dismissSelection,
                )
                SelectionPopup(
                    offset = active.popupOffset(density, extensionEnd, boxSize.height),
                    extended = extensionEnd != null,
                    activeTint = active.existing?.tint?.let(HighlightTint::fromName),
                    palette = highlightPalette,
                    actions = remember(
                        active,
                        verticalText,
                        dictionary,
                        translateReady,
                        translateLabel,
                        pageTranslated,
                        translationRun,
                        translation,
                        companion,
                        selectionActionLayout,
                        processAvailable,
                        webSearchAvailable,
                        smartActions,
                    ) {
                        selectionActionsFor(active, inSheet = false, smartActions = smartActions)
                    },
                    onDismiss = {
                        // The bar and the selection go together: leaving the page
                        // selected keeps the platform's handles alive and drawing
                        // over words the reader has finished with.
                        dismissSelection()
                    },
                    // A tapped mark has no platform selection, so only a touch
                    // elsewhere can close its bar. A live selection is closed
                    // by the web view, and its handles sit outside the bar.
                    dismissOnOutsideTouch = tappedSelection != null,
                )
            }

        val definitionOverlay: @Composable () -> Unit = {
            val query = defineWord
            if (query != null) key(query) {
                val appLanguage = LocalConfiguration.current.locales[0].toLanguageTag()
                val defaultDefinitionLanguage = query.language ?: publication.metadata.languages.firstOrNull()
                var selectedDefinitionLanguage by rememberSaveable(query) { mutableStateOf<String?>(null) }
                val definitionLanguage = selectedDefinitionLanguage ?: defaultDefinitionLanguage
                val vocabularyLookup = remember(query, definitionLanguage, vocabularySource) {
                    VocabularyLookup(
                        word = query.word,
                        language = vocabularyLanguage(definitionLanguage),
                        occurrence = vocabularySource?.takeIf { it.first === query }?.second,
                    )
                }
                DefinitionSheet(
                    word = query.word,
                    vocabularyAction = { definition, translationLanguage ->
                        VocabularyLookupAction(vocabulary, vocabularyLookup, autoSaveVocabularyNow, definition, translationLanguage)
                    },
                    fallbackWords = DefinitionQuery(query.word, definitionLanguage).fallbackWords(),
                    languages = remember(definitionLanguage, selectedDefinitionLanguage != null) {
                        definitionLookupLanguages(definitionLanguage, selectedDefinitionLanguage != null)
                    },
                    strictLanguage = selectedDefinitionLanguage != null,
                    onLanguageSelected = {
                        selectedDefinitionLanguage = resolveSelectedDefinitionLanguage(defaultDefinitionLanguage, it)
                    },
                    bookLanguage = definitionLanguage,
                    enabled = dictionary.enabled,
                    baseUrl = dictionary.baseUrl,
                    altLanguage = remember(definitionLanguage, dictionary.altLanguage, appLanguage) {
                        altLanguageFor(dictionary.altLanguage, definitionLanguage, appLanguage)
                    },
                    onEnable = onEnableDictionary,
                    onOpenInDictionaryApp = {
                        context.lookUpExternally(it, dictionary.baseUrl)
                        defineWord = null
                        if (automaticSelection != null) dismissSelection()
                    },
                    onOpenInBrowser = { term, site ->
                        context.openDictionaryEntry(term, site)
                        defineWord = null
                        if (automaticSelection != null) dismissSelection()
                    },
                    onLookupSuggestion = { word, language ->
                        if (automaticSelection != null) dismissSelection()
                        defineWord = DefinitionQuery(word, language ?: query.language)
                    },
                    selectedDefinitionActions = { text, language ->
                        val focus = LocalFocusManager.current
                        val nextQuery = definitionQuery(text, null, language, useDisplayedText = false)
                        fun closeCard() {
                            defineWord = null
                            if (automaticSelection != null) dismissSelection()
                        }
                        val title = publication.metadata.title
                        val authors = publication.metadata.authors.map { it.name }
                        SheetSelectionActionBar(
                            actions = SelectionActions(
                                layout = selectionActionLayout,
                                annotate = false,
                                onHighlight = {},
                                onNote = {
                                    closeCard()
                                    bookNoteEditor = BookNoteEditor(existing = null, initialNote = text)
                                },
                                noteLabel = R.string.annotation_book_note_title,
                                onLookUp = {
                                    if (nextQuery == query) focus.clearFocus()
                                    if (automaticSelection != null) dismissSelection()
                                    defineWord = nextQuery
                                },
                                onSearch = { closeCard(); searchFor = text },
                                onShare = {
                                    closeCard()
                                    context.shareText(text, title)
                                    context.container.usageReporting.capture(com.chmouel.liseur.insights.UsageEvent.READER_EXPORTED, mapOf("scope" to "annotations"))
                                },
                                onCopy = { closeCard(); context.copySelection(text) },
                                onOpenWith = if (processAvailable) ({
                                    closeCard()
                                    context.launchSelectionIntent(processTextIntent(text), chooser = true)
                                }) else null,
                                onWebSearch = if (webSearchAvailable) ({
                                    closeCard()
                                    context.launchSelectionIntent(webSearchIntent(text))
                                }) else null,
                                onWebsite = { entry ->
                                    val book = SelectionBookContext(title = title, authors = authors, isbn = isbnOf(publication.metadata.identifier))
                                    val request = if (entry.action.asksAi) context.askAiPrompt(text, language, book) else text
                                    selectionWebsiteIntent(entry, request, language, book)?.let { context.launchSelectionIntent(it) }
                                    closeCard()
                                },
                                onTranslate = if (translate.isAvailable && translateReady) ({
                                    closeCard()
                                    dictionaryTranslation = DefinitionQuery(text, language)
                                }) else null,
                                translateLabel = translateLabel,
                            ),
                            activeTint = null,
                            palette = highlightPalette,
                            lookUp = nextQuery != null,
                        )
                    },
                    selectionActions = automaticSelection?.let { active ->
                        {
                            val actions = remember(active, dictionary, translateReady, translateLabel, pageTranslated, translation, companion, selectionActionLayout, processAvailable, webSearchAvailable) {
                                selectionActionsFor(active, inSheet = true)
                            }
                            SheetSelectionActionBar(
                                actions = actions,
                                activeTint = null,
                                palette = highlightPalette,
                            )
                        }
                    },
                    onSelectText = automaticSelection?.let { active ->
                        {
                            val nav = navigatorNow
                            val retained = retainedDictionarySelection
                            val translatedAt = pageTranslatedTurns
                            val touchSerial = touch.serial
                            lookupGesture.selectText()
                            defineWord = null
                            effectScope.launch {
                                fun stillWanted(): Boolean = automaticSelection === active && navigatorNow === nav &&
                                    translatedAt == pageTranslatedTurns && touch.serial == touchSerial
                                fun abandonRestore() {
                                    if (touch.serial != touchSerial) lookupGesture.clear()
                                    if (automaticSelection === active) {
                                        retained?.discard()
                                        retainedDictionarySelection = null
                                        automaticSelection = null
                                    }
                                }
                                withFrameNanos { }
                                withFrameNanos { }
                                if (!stillWanted()) {
                                    abandonRestore()
                                    return@launch
                                }
                                val restored = nav != null && retained?.restore(nav, ::stillWanted) == true
                                if (!stillWanted()) {
                                    abandonRestore()
                                    return@launch
                                }
                                val current = if (restored) nav?.currentSelection() else null
                                if (!stillWanted()) {
                                    abandonRestore()
                                    return@launch
                                }
                                retained?.discard()
                                retainedDictionarySelection = null
                                automaticSelection = null
                                if (current != null) {
                                    selection = ActiveSelection(
                                        current.locator,
                                        current.rect,
                                    )
                                } else {
                                    dismissSelection()
                                }
                            }
                        }
                    },
                    onDismiss = {
                        defineWord = null
                        if (automaticSelection != null) dismissSelection()
                    },
                )
            }

        }
        definitionOverlay()

        companion?.let { CompanionPanelHost(it, navigatorNow, ::go, effectScope, onProgressAction) }

        dictionaryTranslation?.let { passage ->
            translate.Sheet(
                passage = passage.word,
                declared = listOfNotNull(passage.language),
                bookUrl = bookUrl ?: readAloud?.bookId,
                onDismiss = { dictionaryTranslation = null },
            )
        }

        translatePassage?.let { passage ->
            translate.Sheet(
                passage = passage.text,
                bookUrl = bookUrl ?: readAloud?.bookId,
                declared = publication.metadata.languages,
                onDismiss = { translatePassage = null },
                // A fixed-layout page's text sits where its picture put it.
                onTranslatePage = if (reflowableText) {
                    { source, target -> translatePage(passage.locator, source, target) }
                } else {
                    null
                },
                book = {
                    val href = passage.locator.href.toString()
                    bookFacts(ResourceAddress.canonicalPath(href) ?: href)
                },
            )
        }

        noteFor?.let { active ->
            val initialTint = active.existing?.tint?.let(HighlightTint::fromName)
                ?: highlightPalette.passageNoteTint
            NoteEditor(
                passage = active.text,
                initialNote = active.existing?.note.orEmpty(),
                initialTint = initialTint,
                theme = readingTheme,
                palette = highlightPalette,
                titleRes = R.string.annotation_note_title,
                hintRes = R.string.annotation_note_hint,
                clearRes = R.string.annotation_note_remove,
                onSave = { note, tint ->
                    onAnnotationAction.addNote(
                        active.locator,
                        note,
                        active.existing?.id,
                        tint,
                        active.existing?.note,
                        initialTint.name,
                        active.bookOrbitCfi,
                    )
                    noteFor = null
                },
                onDismiss = { noteFor = null },
            )
        }

        bookNoteEditor?.let { editor ->
            NoteEditor(
                passage = null,
                initialNote = editor.initialNote,
                canClear = editor.existing != null,
                initialTint = null,
                theme = readingTheme,
                palette = highlightPalette,
                titleRes = R.string.annotation_book_note_title,
                hintRes = R.string.annotation_book_note_hint,
                clearRes = R.string.annotation_note_delete,
                onSave = { note, _ ->
                    onAnnotationAction.saveBookNote(note, editor.existing?.id)
                    bookNoteEditor = null
                },
                onDismiss = { bookNoteEditor = null },
            )
        }

        if (translationSettingsOpen) {
            ReaderTranslationSettings(translate, onClose = { translationSettingsOpen = false })
        }

        if (readAloudSetup) {
            readAloud?.let { reading ->
                readAloudFeature.VoiceSheet(
                    bookId = reading.bookId,
                    start = reading.start,
                    onDismiss = { readAloudSetup = false },
                )
            }
        }

        val uiLocale = LocalConfiguration.current.locales[0]
        val translateEntry by produceState<ReaderTranslateEntry?>(
            null,
            chromeVisible,
            sheet == ReaderSheet.MORE,
            translateReady,
            pageTranslated,
            uiLocale,
            translationSettingsOpen,
        ) {
            if (translationSettingsOpen) return@produceState
            val languages = if (translate.isAvailable && translateReady && !pageTranslated && reflowableText) {
                translate.pageLanguages(publication.metadata.languages, uiLocale)
            } else {
                null
            }
            value = ReaderTranslateEntry.of(
                available = translate.isAvailable,
                reflowable = reflowableText,
                translated = pageTranslated,
                languages = languages,
            )
        }
        val translateFromHere: (PageTranslationModes.Mode) -> Unit = { languages ->
            effectScope.launch {
                val nav = navigatorNow ?: return@launch
                val locator = placeOnScreen(nav) ?: return@launch
                startTranslatingPage(nav, locator, languages.source, languages.target)
            }
        }
        val narrateEntry = readAloud?.let {
            ReaderNarrateEntry.of(
                available = readAloudFeature.isAvailable,
                reflowable = reflowableText,
                configured = readAloudConfigured || audioAction != null,
            )
        }

        if (sheet == ReaderSheet.ACTIONS) {
            ActionPicker(
                title = stringResource(R.string.shortcut_actions),
                selected = null,
                actions = ReaderAction.entries.filterNot {
                    it == ReaderAction.DEFAULT || it == ReaderAction.DISABLED || it == ReaderAction.PICKER
                },
                unavailable = shortcuts.unavailable,
                onSelect = {
                    sheet = ReaderSheet.NONE
                    shortcuts.execute(it)
                },
                onDismiss = { sheet = ReaderSheet.NONE },
            )
        }
        ReaderSheetHost(
            sheet = sheet,
            onSheetChanged = { sheet = it },
            advancedOpenedFromMore = advancedOpenedFromMore,
            onAdvancedOpenedFromMoreChanged = { advancedOpenedFromMore = it },
            advancedSelectedSection = advancedSelectedSection,
            onAdvancedSelectedSectionChanged = { advancedSelectedSection = it },
            advancedOpenNonce = advancedOpenNonce,
            onAdvancedOpenNonceChanged = { advancedOpenNonce = it },
            advancedScrollState = advancedScrollState,
            prefs = prefs,
            readingTheme = readingTheme,
            readingCss = readingCss,
            effectiveScrolling = effectiveScrolling,
            typographyIsOwn = typographyIsOwn,
            keepScreenOn = keepScreenOn,
            onKeepScreenOnChanged = onKeepScreenOnChanged,
            screenHandling = screenHandling,
            onEdgeBrightnessChanged = onEdgeBrightnessChanged,
            selectionActionLayout = selectionActionLayout,
            onSelectionActionLayoutChanged = onSelectionActionLayoutChanged,
            highlightPalette = highlightPalette,
            onHighlightTintToggled = onHighlightTintToggled,
            onHighlightDefaultTintChanged = onHighlightDefaultTintChanged,
            onPrefsAction = onPrefsAction,
            onProgressAction = onProgressAction,
            onClearTranslations = onClearTranslations?.let { { clearingTranslations = true } },
            companion = companion,
            footerPick = footerPick,
            onFooterPickChanged = { footerPick = it },
            cycleFooter = footerTap == ReaderAction.CYCLE,
            goTo = goToOpening,
            onGoToChanged = { goToOpening = it },
            clearingTranslations = clearingTranslations,
            onClearingTranslationsChanged = { clearingTranslations = it },
            onConfirmClearTranslations = onClearTranslations,
            onNavigateTo = { navigateLater(it, NavigatorPositionEvent.LOCAL_JUMP) },
            scrollMode = scrollMode,
            onScrollModeChanged = onScrollModeChanged,
            autoScrollArmed = autoScrollArmed,
            onAutoScrollChanged = { enable ->
                autoScrollArmed = enable
                if (enable) {
                    sheet = ReaderSheet.NONE
                    chromeVisible = false
                }
            },
            codexOrStoryAvailable = codexEnabled || storyAvailable,
            onOpenCodex = openCodex,
            translateEntry = translateEntry,
            uiLocale = uiLocale,
            onTranslateFromHere = { languages ->
                chromeVisible = false
                translateFromHere(languages)
            },
            onOpenTranslationSettings = { translationSettingsOpen = true },
            onStopTranslatingBook = ::stopTranslatingBook,
            listening = listening != null,
            hasAudiobook = audioAction != null,
            hasReadAloudFromHere = readAloudFromHere != null,
            narrateEntry = narrateEntry,
            onReadAloudFromHere = {
                chromeVisible = false
                readAloudFromHere?.let { narrate(speak = it) }
            },
            onStopReadAloud = readAloudFeature::stop,
            onOpenReadAloudSetup = { readAloudSetup = true },
            focusReadingAvailable = focusReadingFromHere != null && !focusReadingActive,
            onStartFocusReading = {
                chromeVisible = false
                focusReadingFromHere?.invoke()
            },
            syncable = syncable,
            onSyncBook = onBookSyncAction.start,
            trackerOnlySync = onBookSyncAction.trackerOnlySync,
            book = currentBookFlow.collectAsStateWithLifecycle().value,
            storedDescription = storedDescription,
            publicationMetadata = publication.metadata,
            displayAuthors = displayAuthors,
            progress = progress,
            reflowableText = reflowableText,
            sectionScreens = sectionScreens,
            bookScreens = bookScreens,
        )

        BackHandler(enabled = focusReadingActive && !showingEnd && sheet == ReaderSheet.NONE) {
            exitFocusReading()
        }

        BackHandler(enabled = showingEnd) {
            showingEnd = false
            onLeftEndpaper()
        }

        searchFor?.let { initial ->
            val closeSearch = {
                searchFor = null
                searchHit = null
                onSearchAction.clear()
            }
            val searchContent: @Composable () -> Unit = {
                SearchScreen(
                    state = searchState,
                    theme = readingTheme,
                    initialQuery = initial,
                    onSearch = onSearchAction.search,
                    onHitSelected = { hit ->
                        // Closed even as a side pane: it sits over the page,
                        // and the hit could land underneath it.
                        searchFor = null
                        searchHit = hit
                        chromeVisible = false
                        onProgressAction.onJump()
                        navigateLater(hit, NavigatorPositionEvent.LOCAL_JUMP)
                    },
                    onClose = closeSearch,
                    sidePane = sidePaneMetrics.enabled,
                    onCodex = if ((codexEnabled || storyAvailable) && companion != null) {
                        { query ->
                            searchFor = null
                            searchHit = null
                            onSearchAction.clear()
                            val lookups = companion
                            val nav = navigatorNow
                            if (nav != null) effectScope.launch {
                                val peekOrigin = lookups.peek.value?.origin
                                val origin = peekOrigin
                                    ?: if (effectiveScrollingNow) scrolledPlace(nav) else capture(nav, nav.currentLocator.value)
                                if (origin != null && navigatorNow === nav) {
                                    lookups.close()
                                    val translated = peekOrigin != null || pageTranslated
                                    // Without the scan there is nothing to search; the name gets its profile page instead.
                                    if (!codexEnabled && query.isNotBlank()) {
                                        lookups.codex.openCharacter(origin, translated, query, CharacterPane.PROFILE)
                                    } else {
                                        lookups.codex.open(origin, translated, query.takeIf { it.isNotBlank() })
                                    }
                                }
                            }
                        }
                    } else null,
                )
            }
            ReaderAdaptivePane(
                sidePane = sidePaneMetrics,
                theme = readingTheme,
                onDismiss = closeSearch,
                content = searchContent,
            )
        }

        // Taking the other device's position moves the reader there, which is
        // a jump like any other: the way back stays one tap away. The way back
        // is recorded before the move, so it is not done again here.
        LaunchedEffect(onBookSyncAction.goTo, navigator) {
            onBookSyncAction.goTo.collectLatest { move ->
                moves.readerNavigated()
                showingEnd = false
                onLeftEndpaper()
                contentsTab = null
                chromeVisible = false
                openingAudioPending = null
                prepareSyncedMove()
                val nav = navigator
                if (nav == null) {
                    if (move is PositionMove.BookOrbitCatchUp) move.reportArrival(false) { false }
                    return@collectLatest
                }
                val syncedAudio = currentAudio()
                val revision = syncedAudio?.pausedMoveRevision
                val drag = lastDragAt
                val target = if (move is PositionMove.BookOrbitCatchUp) {
                    // A seek saves a local position, which would invalidate the offer being verified.
                    go(nav, move.locator, move.event)
                    val generation = moves.generation()
                    val shown = (1..VERIFY_ATTEMPTS).any {
                        settleLayout()
                        showsExactPlace(nav, move.locator)
                    }
                    if (!move.reportArrival(shown) { navigatorNow === nav && moves.generation() == generation && lastDragAt == drag }) return@collectLatest
                    move.locator
                } else {
                    val destination = navigate(nav, move.locator, move.event, verify = true) ?: return@collectLatest
                    if (move is PositionMove.Restore) return@collectLatest
                    destination
                }
                if (drag == lastDragAt && syncedAudio != null && syncedAudio.pausedMoveRevision == revision) {
                    syncedAudio.followArrival(nav, target)
                }
            }
        }

        contentsTab?.let { initialTab ->
            val tocContent: @Composable () -> Unit = {
                ReaderContents(
                    initialTab = initialTab,
                    pinnedBookmarkId = onAnnotationAction.pinnedBookmarkId,
                    onTogglePin = onAnnotationAction.togglePin,
                    publication = publication,
                    theme = readingTheme,
                    currentLocator = navigator?.currentLocator,
                    annotations = annotations,
                    vocabulary = vocabulary,
                    book = VocabularyBook(vocabularyBookId, publication.metadata.title.orEmpty()),
                    onOpenNote = { bookNoteEditor = BookNoteEditor(it) },
                    onDeleteNote = onAnnotationAction.remove,
                    onExport = { context.container.usageReporting.capture(com.chmouel.liseur.insights.UsageEvent.READER_EXPORTED, mapOf("scope" to "annotations")); context.shareText(onAnnotationAction.notebookMarkdown(), publication.metadata.title) },
                    onClose = { contentsTab = null },
                    onSyncBook = if (syncable) onBookSyncAction.start else null,
                    sidePane = sidePaneMetrics.enabled,
                    onOpenPlace = { destination, refreshOrigin ->
                        val place = destination.highlightDestination(translation)
                        contentsTab = null
                        chromeVisible = false
                        if (refreshOrigin) {
                            effectScope.launch {
                                val nav = navigatorNow ?: return@launch
                                val from = if (effectiveScrollingNow) scrolledPlace(nav) else capture(nav, nav.currentLocator.value)
                                if (navigatorNow !== nav) return@launch
                                onProgressAction.jumpFrom(from, !effectiveScrollingNow)
                                navigate(nav, place, NavigatorPositionEvent.LOCAL_JUMP)
                            }
                        } else {
                            onProgressAction.onJump()
                            val soughtAudio = readAloud?.seekBookmark(place) == true
                            if (soughtAudio) {
                                followDetached = false
                                val event = spokenBookmarkNavigationEvent(
                                    alignedAudioCue = hasAlignedAudioCue(
                                        readAloudFeature, readAloud, pageTranslated, focusReadingActiveNow,
                                    ),
                                    listeningPlaying = listeningPlaying,
                                )
                                if (event == NavigatorPositionEvent.TTS_FOLLOW) {
                                    returnRequestedGeneration = moves.generation()
                                    returnRequestedAppMoves = appMoves
                                    returnRequested = true
                                } else {
                                    navigateLater(place.withoutListeningMetadata(), event)
                                }
                            } else {
                                navigateLater(place.withoutListeningMetadata(), NavigatorPositionEvent.LOCAL_JUMP)
                            }
                        }
                    },
                )
            }
            ReaderAdaptivePane(
                sidePane = sidePaneMetrics,
                theme = readingTheme,
                onDismiss = { contentsTab = null },
                onPaneBoundsChanged = { contentsPaneBounds = it },
                content = tocContent,
            )
        }
    }
    overlaysContent()
    // Above everything the reader window draws, side panes included, so
    // opening one at the lowest brightness does not light the screen back
    // up. It takes no touches.
    ReaderBrightness(
        slot = activeBrightnessSlot,
        saved = activeBrightness,
        preview = { brightnessPreview?.takeIf { it.slot == activeBrightnessSlot }?.value },
        eInk = eInk,
        motionRemoved = motionRemoved,
        imageViewerOpen = viewedImage != null,
    )
}

@Composable
private fun ReaderSheetHost(
    sheet: ReaderSheet,
    onSheetChanged: (ReaderSheet) -> Unit,
    advancedOpenedFromMore: Boolean,
    onAdvancedOpenedFromMoreChanged: (Boolean) -> Unit,
    advancedSelectedSection: AdvancedSection,
    onAdvancedSelectedSectionChanged: (AdvancedSection) -> Unit,
    advancedOpenNonce: Int,
    onAdvancedOpenNonceChanged: (Int) -> Unit,
    advancedScrollState: androidx.compose.foundation.ScrollState,
    prefs: ReaderPrefs,
    readingTheme: ReaderTheme,
    readingCss: com.chmouel.liseur.data.settings.ReadingCss,
    effectiveScrolling: Boolean,
    typographyIsOwn: Boolean,
    keepScreenOn: Boolean,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    screenHandling: ScreenHandling,
    onEdgeBrightnessChanged: (EdgeBrightness) -> Unit,
    selectionActionLayout: SelectionActionLayout,
    onSelectionActionLayoutChanged: ((SelectionActionLayout) -> SelectionActionLayout) -> Unit,
    highlightPalette: HighlightPalette,
    onHighlightTintToggled: (HighlightTint) -> Unit,
    onHighlightDefaultTintChanged: (HighlightTint) -> Unit,
    onPrefsAction: ReaderPrefsActions,
    onProgressAction: ReaderProgressActions,
    onClearTranslations: (() -> Unit)?,
    companion: ReaderCompanion?,
    footerPick: FooterPickTarget?,
    onFooterPickChanged: (FooterPickTarget?) -> Unit,
    cycleFooter: Boolean,
    goTo: GoToOpening?,
    onGoToChanged: (GoToOpening?) -> Unit,
    clearingTranslations: Boolean,
    onClearingTranslationsChanged: (Boolean) -> Unit,
    onConfirmClearTranslations: (() -> Unit)?,
    onNavigateTo: (Locator) -> Unit,
    scrollMode: Boolean,
    onScrollModeChanged: (Boolean) -> Unit,
    autoScrollArmed: Boolean,
    onAutoScrollChanged: (Boolean) -> Unit,
    codexOrStoryAvailable: Boolean,
    onOpenCodex: () -> Unit,
    translateEntry: ReaderTranslateEntry?,
    uiLocale: Locale,
    onTranslateFromHere: (PageTranslationModes.Mode) -> Unit,
    onOpenTranslationSettings: () -> Unit,
    onStopTranslatingBook: () -> Unit,
    listening: Boolean,
    hasAudiobook: Boolean,
    hasReadAloudFromHere: Boolean,
    narrateEntry: ReaderNarrateEntry?,
    onReadAloudFromHere: () -> Unit,
    onStopReadAloud: () -> Unit,
    onOpenReadAloudSetup: () -> Unit,
    focusReadingAvailable: Boolean,
    onStartFocusReading: () -> Unit,
    syncable: Boolean,
    onSyncBook: () -> Unit,
    trackerOnlySync: (() -> Unit)?,
    book: com.chmouel.liseur.data.db.Book?,
    storedDescription: String?,
    publicationMetadata: org.readium.r2.shared.publication.Metadata,
    displayAuthors: List<String>,
    progress: ReaderProgress?,
    reflowableText: Boolean,
    sectionScreens: SectionScreens?,
    bookScreens: BookScreenEstimate,
) {
    var handledAdvancedOpenNonce by rememberSaveable { mutableIntStateOf(advancedOpenNonce) }
    LaunchedEffect(advancedOpenNonce) {
        if (handledAdvancedOpenNonce != advancedOpenNonce) {
            handledAdvancedOpenNonce = advancedOpenNonce
            advancedScrollState.scrollTo(0)
        }
    }

    if (sheet == ReaderSheet.MORE) {
        ReaderMoreSheet(
            book = book,
            bookLanguages = publicationMetadata.languages,
            scrollMode = scrollMode,
            scrollModeEnabled = readingCss.honoursAnything,
            onScrollModeChanged = onScrollModeChanged,
            effectiveScrolling = effectiveScrolling,
            autoScrollArmed = autoScrollArmed,
            onAutoScrollChanged = onAutoScrollChanged,
            codexOrStoryAvailable = codexOrStoryAvailable,
            onOpenCodex = onOpenCodex,
            translateEntry = translateEntry,
            uiLocale = uiLocale,
            onTranslateFromHere = onTranslateFromHere,
            onOpenTranslationSettings = onOpenTranslationSettings,
            onStopTranslatingBook = onStopTranslatingBook,
            listening = listening,
            hasAudiobook = hasAudiobook,
            hasReadAloudFromHere = hasReadAloudFromHere,
            narrateEntry = narrateEntry,
            onReadAloudFromHere = onReadAloudFromHere,
            onStopReadAloud = onStopReadAloud,
            onOpenReadAloudSetup = onOpenReadAloudSetup,
            focusReadingAvailable = focusReadingAvailable,
            onStartFocusReading = onStartFocusReading,
            syncable = syncable,
            onSyncBook = onSyncBook,
            trackerOnlySync = trackerOnlySync,
            onOpenBookInfo = { onSheetChanged(ReaderSheet.BOOK_INFO) },
            onOpenSettings = {
                onAdvancedOpenedFromMoreChanged(true)
                onAdvancedSelectedSectionChanged(AdvancedSection.TYPOGRAPHY)
                onAdvancedOpenNonceChanged(advancedOpenNonce + 1)
                onSheetChanged(ReaderSheet.ADVANCED)
            },
            onDismiss = { onSheetChanged(ReaderSheet.NONE) },
        )
    }

    if (sheet == ReaderSheet.BOOK_INFO) {
        ReaderBookInfoSheet(
            book = book,
            storedDescription = storedDescription,
            metadata = publicationMetadata,
            displayAuthors = displayAuthors,
            progress = progress,
            reflowable = reflowableText,
            screens = sectionScreens,
            bookScreens = bookScreens,
            onDismiss = { onSheetChanged(ReaderSheet.NONE) },
        )
    }

    if (sheet == ReaderSheet.TYPOGRAPHY) {
        TypographySheet(
            prefs = prefs,
            readingTheme = readingTheme,
            readingCss = readingCss,
            onFontSelected = onPrefsAction.setFont,
            onFontSizeChanged = onPrefsAction.setFontSize,
            onThemeSelected = onPrefsAction.setTheme,
            onLightThemeSelected = onPrefsAction.setLightTheme,
            onDarkThemeSelected = onPrefsAction.setDarkTheme,
            onAutoNightModeChanged = onPrefsAction.setAutoNightMode,
            onNightScheduleChanged = onPrefsAction.setNightSchedule,
            onCustomAccentChanged = onPrefsAction.setCustomAccent,
            onDimImagesInDarkChanged = onPrefsAction.setDimImagesInDark,
            onBrightnessChanged = onPrefsAction.setBrightness,
            onOpenAdvanced = {
                onAdvancedOpenedFromMoreChanged(false)
                onAdvancedSelectedSectionChanged(AdvancedSection.TYPOGRAPHY)
                onAdvancedOpenNonceChanged(advancedOpenNonce + 1)
                onSheetChanged(ReaderSheet.ADVANCED)
            },
            onDismiss = { onSheetChanged(ReaderSheet.NONE) },
        )
    }

    if (sheet == ReaderSheet.SELECTION_TOOLBAR) {
        SelectionToolbarSheet(
            layout = selectionActionLayout,
            onChanged = onSelectionActionLayoutChanged,
            highlightPalette = highlightPalette,
            onHighlightTintToggled = onHighlightTintToggled,
            onHighlightDefaultTintChanged = onHighlightDefaultTintChanged,
            onDismiss = { onSheetChanged(ReaderSheet.ADVANCED) },
        )
    }

    if (sheet == ReaderSheet.ADVANCED) {
        AdvancedSheet(
            scrollState = advancedScrollState,
            prefs = prefs,
            scrolling = effectiveScrolling,
            autoScrollSpeed = prefs.autoScrollSpeed,
            typographyIsOwn = typographyIsOwn,
            readingCss = readingCss,
            fineTypography = onPrefsAction.fineTypography,
            onLineHeightChanged = onPrefsAction.setLineHeight,
            onPageMarginsChanged = onPrefsAction.setPageMargins,
            onTopMarginChanged = onPrefsAction.setTopMargin,
            onBottomMarginChanged = onPrefsAction.setBottomMargin,
            onVerticalMarginsChanged = onPrefsAction.setVerticalMargins,
            onSyncVerticalMarginsChanged = onPrefsAction.setSyncVerticalMargins,
            onColumnModeChanged = onPrefsAction.setColumnMode,
            onFooterModeChanged = onProgressAction.setFooterMode,
            onFooterFieldChanged = onProgressAction.setFooterField,
            onPageTurnStyleChanged = onPrefsAction.setPageTurnStyle,
            onOpenSelectionToolbar = { onSheetChanged(ReaderSheet.SELECTION_TOOLBAR) },
            onAutoScrollSpeedChanged = onPrefsAction.setAutoScrollSpeed,
            keepScreenOn = keepScreenOn,
            onKeepScreenOnChanged = onKeepScreenOnChanged,
            onTypographyIsOwnChanged = onPrefsAction.setTypographyIsOwn,
            edgeBrightness = screenHandling.edgeBrightness,
            onEdgeBrightnessChanged = onEdgeBrightnessChanged,
            onBrightnessTimeoutChanged = onPrefsAction.setBrightnessTimeout,
            orientation = screenHandling.orientation,
            onOrientationChanged = onPrefsAction.setReaderOrientation,
            selectedSection = advancedSelectedSection,
            onSelectSection = onAdvancedSelectedSectionChanged,
            openNonce = advancedOpenNonce,
            onClearTranslations = onClearTranslations,
            recapsHere = companion?.recapsHere?.collectAsStateWithLifecycle()?.value,
            onRecapsHereChanged = { companion?.setRecapsHere?.invoke(it) },
            onDismiss = {
                onSheetChanged(
                    if (advancedOpenedFromMore) ReaderSheet.NONE else ReaderSheet.TYPOGRAPHY,
                )
            },
        )
    }

    footerPick?.let { target ->
        FooterSlotSheet(
            target = target,
            field = when (target) {
                FooterPickTarget.RIGHT -> prefs.footerRight
                else -> prefs.footerLeft
            },
            mode = prefs.footerMode,
            locked = !cycleFooter,
            onFieldSelected = { field ->
                val slot = when (target) {
                    FooterPickTarget.RIGHT -> FooterSlot.RIGHT
                    else -> FooterSlot.LEFT
                }
                onProgressAction.setFooterField(slot, field)
            },
            onModeSelected = onProgressAction.setFooterMode,
            onDismiss = { onFooterPickChanged(null) },
        )
    }

    goTo?.let { opening ->
        // Asked once per opening: the answers are read from where the
        // reader was when the sheet came up.
        remember(opening) { onProgressAction.goToQuestions() }?.let { questions ->
            GoToSheet(
                opening = opening,
                questions = questions,
                onConfirm = { destination ->
                    onGoToChanged(null)
                    onProgressAction.onJump()
                    onNavigateTo(destination.locator)
                },
                onDismiss = { onGoToChanged(null) },
            )
        }
    }

    if (clearingTranslations) {
        onConfirmClearTranslations?.let { clear ->
            ClearTranslationsDialog(
                onConfirm = {
                    onClearingTranslationsChanged(false)
                    clear()
                },
                onDismiss = { onClearingTranslationsChanged(false) },
            )
        }
    }
}

// Only a decoration tap supplies an existing annotation ID, never text proximity
internal data class ActiveSelection(
    val locator: Locator,
    val rect: RectF?,
    val existing: BookAnnotation? = null,
    val bookOrbitCfi: String? = null,
) {
    val text: String get() = locator.text.highlight.orEmpty()

    /**
     * Where to put the action bar: above the selection when it fits, below
     * it otherwise, so the words being acted on are never covered.
     */
    fun popupOffset(density: Float, endpoint: RectF? = null, height: Int = 0): IntOffset {
        val r = endpoint ?: rect ?: return IntOffset(0, 0)
        val above = r.top - POPUP_HEIGHT_DP * density - POPUP_GAP_PX
        val gap = if (endpoint != null) 32 * density else POPUP_GAP_PX
        val y = if (above > 0) above else r.bottom + gap
        if (endpoint == null || height <= 0) return IntOffset(0, y.toInt())
        val maxY = (height - POPUP_HEIGHT_DP * density).coerceAtLeast(0f)
        return IntOffset(0, y.coerceIn(0f, maxY).toInt())
    }
}

/** The book-level note being written; null [existing] means a new one. */
private data class BookNoteEditor(
    val existing: BookAnnotation?,
    val initialNote: String = existing?.note.orEmpty(),
)

/** Decorations for search hits live apart from the reader's own marks. */
private const val SEARCH_DECORATION_GROUP = "search"

@OptIn(ExperimentalReadiumApi::class)
@Composable
private fun ReaderHighlights(
    navigator: EpubNavigatorFragment?,
    searchHit: Locator?,
    spoken: Locator?,
    spokenUnmarked: StateFlow<Pair<PageSentence, Locator.Text>?>,
    pageTranslated: Boolean,
    hidden: Boolean,
) {
    // Keep the hit you jumped to marked on the page, so the eye lands on
    // it rather than hunting the paragraph for the word that matched.
    LaunchedEffect(navigator, searchHit) {
        val nav = navigator ?: return@LaunchedEffect
        nav.applyDecorations(
            listOfNotNull(
                searchHit?.let {
                    Decoration(
                        id = "search-hit",
                        locator = it,
                        style = Decoration.Style.Highlight(
                            tint = SEARCH_HIT_TINT.toArgb(),
                            isActive = false,
                        ),
                    )
                },
            ),
            SEARCH_DECORATION_GROUP,
        )
    }

    val unmarked by spokenUnmarked.collectAsStateWithLifecycle()
    LaunchedEffect(navigator, spoken, pageTranslated, unmarked, hidden) {
        val nav = navigator ?: return@LaunchedEffect
        val marked = if (hidden) {
            null
        } else if (pageTranslated) {
            spoken?.let { at ->
                unmarked?.takeIf { it.first == SpeechKey.sentenceAt(at.text.highlight.orEmpty(), at) }
                    ?.let { at.copy(text = it.second) }
            }
        } else {
            spoken
        }
        nav.applyDecorations(
            listOfNotNull(
                marked?.let {
                    Decoration(
                        id = "read-aloud",
                        locator = it,
                        style = Decoration.Style.Highlight(tint = READ_ALOUD_TINT.toArgb(), isActive = false),
                    )
                },
            ),
            READ_ALOUD_DECORATION_GROUP,
        )
    }
}

/** The sentence being read aloud is marked apart from everything else. */
private const val READ_ALOUD_DECORATION_GROUP = "read-aloud"
private val READ_ALOUD_TINT = Color(0xFFFFD54F)

/**
 * How long after the page went after the voice a report of its move
 * is still that move rather than the reader's.
 */
private const val FOLLOW_SETTLE_MS = 1_500L

/** How long a listened place waits for the page before it is measured. */
private const val READ_ALOUD_CAPTURE_WAIT_MS = 300L

/** How long without a drag before the reader's gesture counts as over. */
private const val DRAG_QUIET_MS = 300L

/** How often a moving page is looked at to see whether it has stopped. */
private const val PAGE_REST_POLL_MS = 150L

/** How long the translation bar stays up on its own when a book reopens translated. */
private const val TRANSLATION_RESUMED_CUE_MS = 3_500L
private val SEARCH_HIT_TINT = Color(0xFF80CBC4)

private const val POPUP_HEIGHT_DP = 64f
private const val POPUP_GAP_PX = 24f

/**
 * How long after a tap a same-resource locator emission is still read
 * as the trailing report of a scroll that had already stopped, not the
 * reader moving on. ADR 6 documents the debounce it is covering: up to
 * a hundred milliseconds of stillness before Readium lands one.
 */
private const val TAPPED_SETTLE_GRACE_MS = 250L

@Composable
private fun ReaderBottomControls(
    modifier: Modifier,
    peek: SourcePeek?,
    returnLabel: String,
    theme: ReaderTheme,
    onReturn: () -> Unit,
    onShow: (() -> Unit)?,
    controls: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier) {
        if (peek != null) {
            CompanionPeekBar(
                returnLabel = returnLabel,
                theme = theme,
                returning = peek.phase == SourcePeek.Phase.RETURNING,
                onReturn = onReturn,
                onShow = onShow,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
        controls()
    }
}

/** Bundle of in-book search actions passed down to the reader chrome. */
class ReaderSearchActions(
    val search: (String) -> Unit,
    val clear: () -> Unit,
)

/** Bundle of annotation actions passed down to the reader chrome. */
class ReaderAnnotationActions(
    val pinnedBookmarkId: Flow<String?>,
    val togglePin: (String) -> Unit,
    val pinnedTarget: suspend () -> Locator?,
    val highlight: (Locator, HighlightTint, String?) -> String,
    val pushAnnotationToBookOrbit: (String, String, String, String?, String?, String?) -> Unit = { _, _, _, _, _, _ -> },
    val addNote: (
        Locator,
        String,
        String?,
        HighlightTint?,
        String?,
        String?,
        String?,
    ) -> String?,
    val saveBookNote: (String, String?) -> Unit,
    val toggleBookmark: (String?, Locator?) -> Unit,
    val bookmarkSpoken: (Locator) -> Unit,
    val remove: (BookAnnotation) -> Unit,
    val notebookMarkdown: () -> String,
)

/**
 * Puts right what a stylesheet alone cannot, in the document on screen.
 *
 * Three unrelated faults are repaired the same way — by measuring the live
 * DOM and writing an attribute back into it — so they are asked together
 * and answer as one: whether the page moved. Each is independent of the
 * others and none is allowed to hide another's answer, because the
 * caller uses it to decide whether the reader's place has to be put back.
 *
 * A refusal or a failure is not a change. The book's own
 * Content-Security-Policy can turn any of these down, and a page that
 * was never touched is a page that never moved.
 *
 * A note the navigator's own position names is kept: that fragment is
 * where the reader is being put, and hiding it would take the ground out
 * from under them.
 */
private suspend fun repairPage(nav: EpubNavigatorFragment): Boolean {
    val fitted = WideContentFit.apply(nav) == WideContentFit.Result.CHANGED
    val here = nav.currentLocator.value.locations.fragments
    val noted = FootnoteLayout.apply(nav, here) == FootnoteLayout.Result.CHANGED
    val led = SelectionHandleFix.apply(nav) == SelectionHandleFix.Result.CHANGED
    // Handed the same-document anchors nothing else sees. An
    // acknowledgment only — nothing here can move the page — so it never
    // feeds the answer below.
    SameDocumentLinks.apply(nav)
    return fitted || noted || led
}

/**
 * Opens the next chapter and waits for it to arrive, or says it could
 * not.
 *
 * Reaching the bottom of a chapter is not the moment to leave it: the
 * last lines have only just come into view, and a reader who has been
 * carried down to them still has to read them. So the page waits there
 * for as long as those lines took to arrive — [dwellMillis], one
 * viewport at the pace the reader chose — before turning.
 *
 * `stepChapter` answers false when it did not move: the endpaper, the
 * end of the book, a reading order it could not place. The page has
 * nowhere to carry itself to, and says so, rather than sitting against
 * the edge waiting for a chapter that is not coming.
 *
 * The wait afterwards is for the resource to actually change, not for a
 * fixed delay: too short and the next chapter is stepped through before
 * it has laid out, taking the reader two chapters on; too long and a
 * chapter shorter than a screen is read as a stall. It is bounded all
 * the same, because a wait that can never end is a page that can never
 * be stopped.
 *
 * The dwell is the one window in which someone else can turn the page
 * first. A volume or page key goes straight to the turner without the
 * chrome coming up, so auto-scroll stays armed and this call stays
 * alive; stepping again afterwards would carry the reader a chapter
 * further than they asked for. If the chapter changed while we waited,
 * the page moved — which is what the wait was there to allow — and the
 * loop carries on wherever the reader now is.
 */
private suspend fun carryIntoNextChapter(
    nav: EpubNavigatorFragment,
    pageTurner: PageTurner,
    dwellMillis: Long,
): Boolean {
    val leaving = nav.currentLocator.value.href
    delay(dwellMillis)
    if (nav.currentLocator.value.href != leaving) return true
    if (!pageTurner.stepChapter(forward = true)) return false
    return withTimeoutOrNull(CHAPTER_ARRIVAL_MS) {
        nav.currentLocator.first { it.href != leaving }
        // Arriving is not the same as being laid out, and a chapter
        // scrolled before it has settled scrolls the wrong distance.
        withFrameNanos { }
        withFrameNanos { }
        true
    } == true
}

/**
 * How long to leave the last lines of a chapter on screen: the time it
 * took the reader to be carried one screen, at the pace they chose, so a
 * slow reader gets the long look and a skimming one is not held up.
 *
 * Bounded at both ends. A viewport the layout has not measured yet would
 * otherwise be no wait at all, and a very slow pace would hold a reader
 * against the edge long enough to wonder whether it had broken.
 */
private fun dwellMillis(viewportPixels: Int, pixelsPerSecond: Double): Long {
    if (viewportPixels <= 0 || pixelsPerSecond <= 0.0) return MIN_CHAPTER_DWELL_MS
    val millis = (viewportPixels / pixelsPerSecond * 1_000L).toLong()
    return millis.coerceIn(MIN_CHAPTER_DWELL_MS, MAX_CHAPTER_DWELL_MS)
}

class ReaderFocusReadingActions(
    val start: (Locator) -> Unit = {},
    val stop: () -> Locator? = { null },
    val step: (Boolean) -> Unit = {},
    val play: () -> Unit = {},
    val pause: () -> Unit = {},
    val pauseForBackground: () -> Unit = {},
    val setAutoAdvance: (Boolean) -> Unit = {},
    val stepWpm: (Int) -> Unit = {},
)

/** Bundle of preference setters passed down to the reader chrome. */
class ReaderPrefsActions(
    val setFont: (ReadingFont) -> Unit,
    val setFontSize: (Double) -> Unit,
    val setTheme: (ReaderThemeChoice) -> Unit,
    val setLightTheme: (ReaderTheme.Preset) -> Unit = {},
    val setDarkTheme: (ReaderTheme.Preset) -> Unit = {},
    val setAutoNightMode: (Boolean) -> Unit = {},
    val setNightSchedule: (Int, Int) -> Unit = { _, _ -> },
    val setCustomAccent: (Int?) -> Unit = {},
    val setDimImagesInDark: (Boolean) -> Unit = {},
    val setLineHeight: (Double?) -> Unit,
    val setPageMargins: (Double?) -> Unit,
    val setTopMargin: (Double?) -> Unit,
    val setBottomMargin: (Double?) -> Unit,
    val setVerticalMargins: (Double?) -> Unit,
    val setSyncVerticalMargins: (Boolean) -> Unit,
    val setBrightness: (BrightnessSlot, Float?) -> Unit,
    // Saves the value an edge swipe reached, and returns once the store
    // has it, so the preview can stay up until then (ADR 64).
    val commitBrightness: suspend (BrightnessSlot, Float) -> Unit,
    val setBrightnessTimeout: (BrightnessTimeout) -> Unit = {},
    val expireBrightnessIfNeeded: () -> Unit = {},
    val setPageTurnStyle: (PageTurnStyle) -> Unit,
    val setColumnMode: (ColumnMode) -> Unit,
    val setAutoScrollSpeed: (Float) -> Unit,
    val nudgeAutoScrollSpeed: (Int) -> Unit,
    val setTypographyIsOwn: (Boolean) -> Unit,
    val setReaderOrientation: (ReaderOrientation) -> Unit,
    val fineTypography: FineTypographyActions,
)

/** Bundle of progress and navigation actions for the reader chrome. */
class ReaderProgressActions(
    val cycleFooterMode: (onChosen: (FooterMode) -> Unit) -> Unit,
    val setFooterMode: (FooterMode) -> Unit,
    val cycleFooterField: (FooterSlot, onChosen: (FooterField) -> Unit) -> Unit,
    val setFooterField: (FooterSlot, FooterField) -> Unit,
    val jumpFrom: (Locator?, Boolean) -> Unit,
    val dismissJumpBack: () -> Unit,
    val takeJumpBack: (ReaderViewModel.JumpBack) -> Boolean,
    val acceptCatchUp: (ReaderViewModel.CatchUp?) -> Unit,
    var prepareCatchUp: suspend () -> Boolean = { true },
    val dismissCatchUp: () -> Unit,
    val chapterTicks: () -> List<Float>,
    val chapterTitleAtPosition: (Int) -> String?,
    val positionAtProgression: (Float) -> Int,
    val locatorAtPosition: (Int) -> Locator?,
    val namedChapters: () -> List<BookChapter>,
    /** The position the view model holds now, ahead of any recomposition. */
    val positionNow: () -> Int?,
    val goToQuestions: () -> GoToQuestions?,
    val locatorAtOrBeforeProgression: (Double) -> Locator?,
    val resourceTargetFor: (Locator) -> Locator?,
    val prepareLocator: (Locator) -> Locator,
    val onApproximateResume: () -> Unit,
) {
    /** The reader is jumping away from wherever they are now. */
    fun onJump() = jumpFrom(null, true)
}

/** Sync actions and the positions the reader should display. The activity hosts any choice dialog. */
internal class ReaderBookSyncActions(
    val goTo: SharedFlow<PositionMove>,
    val syncedOpening: Locator?,
    val start: () -> Unit,
    val registerCapture: (suspend () -> Boolean) -> Unit = {},
    val requestEdition: ((bookUrl: String, push: Boolean) -> Unit)? = null,
    /** Direct push action for the build's reading tracker when server sync is unavailable. */
    val trackerOnlySync: (() -> Unit)? = null,
)

/** Hides the status and navigation bars while the chrome is hidden. */
@Composable
private fun ImmersiveMode(hideSystemBars: Boolean) {
    val view = LocalView.current
    LaunchedEffect(hideSystemBars) {
        val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hideSystemBars) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            val window = (view.context as? Activity)?.window ?: return@onDispose
            WindowCompat.getInsetsController(window, view)
                .show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
private fun ReaderBrightness(
    slot: BrightnessSlot,
    saved: Float?,
    preview: () -> Float?,
    eInk: Boolean,
    motionRemoved: Boolean,
    imageViewerOpen: Boolean,
) {
    // Sample the latest finger position once per frame. Only the display
    // is smoothed, so lifting always saves the exact target.
    val level = if (motionRemoved) {
        preview()
    } else {
        var displayed by remember(slot) { mutableStateOf<Float?>(null) }
        val savedNow by rememberUpdatedState(saved)
        LaunchedEffect(slot) {
            snapshotFlow { preview() }.collect { requested ->
                val start = displayed ?: savedNow
                if (requested == null || start == null || requested == start) {
                    displayed = requested
                    return@collect
                }
                val smoother = BrightnessSwipe.Smoother(start)
                var target: Float = requested
                do {
                    withFrameNanos {
                        target = preview() ?: savedNow ?: target
                        displayed = smoother.step(target)
                    }
                } while (displayed != target)
            }
        }
        displayed
    }
    val resolved = resolveScreenBrightness(level ?: saved, eInk)
    ScreenBrightness(resolved.windowBrightness, resolved.dimAlpha, imageViewerOpen)
    UltraDimOverlay(dimAlpha = resolved.dimAlpha)
}

/**
 * Applies the brightness override to the reader window; null follows the
 * system. Written only when it changes, and handed back to the system
 * only when the reader leaves: an edge swipe changes it every frame, and
 * going through the system's own value in between would flicker.
 */
@Composable
private fun ScreenBrightness(
    windowBrightness: Float,
    dimAlpha: Float,
    imageViewerOpen: Boolean,
) {
    val view = LocalView.current
    val window = view.context.findActivity()?.window
    val targetHdrHeadroom = desiredHdrHeadroom(dimAlpha = dimAlpha, imageViewerOpen = imageViewerOpen)
    SideEffect {
        if (window != null) {
            if (window.attributes.screenBrightness != windowBrightness) {
                window.attributes = window.attributes.apply { screenBrightness = windowBrightness }
            }
            if (Build.VERSION.SDK_INT >= 35 && window.desiredHdrHeadroom != targetHdrHeadroom) {
                window.desiredHdrHeadroom = targetHdrHeadroom
            }
        }
    }
    DisposableEffect(window) {
        val originalBrightness = window?.attributes?.screenBrightness
            ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        val originalHdrHeadroom = if (Build.VERSION.SDK_INT >= 35 && window != null) {
            window.desiredHdrHeadroom
        } else {
            0f
        }
        onDispose {
            if (window != null) {
                if (window.attributes.screenBrightness != originalBrightness) {
                    window.attributes = window.attributes.apply { screenBrightness = originalBrightness }
                }
                if (Build.VERSION.SDK_INT >= 35 && window.desiredHdrHeadroom != originalHdrHeadroom) {
                    window.desiredHdrHeadroom = originalHdrHeadroom
                }
            }
        }
    }
}

/**
 * The system's brightness, as a start for an edge swipe on a reader that
 * follows it. Approximate: the setting is 0-255 on most phones but not
 * all, and Android maps it to the panel on a curve. Middle when unknown.
 */
private fun systemBrightness(context: Context): Float =
    runCatching {
        android.provider.Settings.System.getInt(
            context.contentResolver,
            android.provider.Settings.System.SCREEN_BRIGHTNESS,
        ) / 255f
    }.getOrNull()?.coerceIn(0f, 1f) ?: 0.5f

/**
 * Keeps the reader window awake while [enabled].
 *
 * A window flag rather than a wake lock: the platform drops it whenever
 * the window is not in front, so nothing has to be released by hand when
 * the reader is backgrounded. Clearing it on dispose gives the device's
 * own screen timeout back the moment the reader is left.
 */
@Composable
private fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(enabled) {
        val window = (view.context as? Activity)?.window
        if (enabled) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

/**
 * The screen a book opens onto, before there is a book.
 *
 * [accent] is the indicator's colour rather than whatever `MaterialTheme`
 * is handing out, because inside the reader that is the reading page and
 * the spinner is the one thing here that is not reading chrome. See
 * `loadingAccentOn`.
 */
@Composable
fun ReaderLoadingScreen(accent: Color = ProgressIndicatorDefaults.circularColor) {
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center,
    ) {
        BusyIndicator(color = accent)
    }
}

/**
 * A brief word that a book is on its way to the server.
 *
 * Only shown where the policy sends without asking. That path used to
 * be entirely silent, which is what made a book failing to arrive so
 * hard to notice — the reader had no reason to think anything had been
 * attempted at all.
 *
 * It leaves on its own because it asks nothing. The offer that does ask
 * is a dialog, and waits.
 */
@Composable
fun SendingNote(
    title: String?,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val eInk = LocalEInk.current
    LaunchedEffect(title) {
        if (title != null) {
            delay(SENDING_NOTE_MS)
            onDone()
        }
    }
    AnimatedVisibility(
        visible = title != null,
        enter = if (eInk) EnterTransition.None else fadeIn(),
        exit = if (eInk) ExitTransition.None else fadeOut(),
        modifier = modifier,
    ) {
        Snackbar(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(16.dp),
        ) {
            Text(stringResource(R.string.upload_sending, title.orEmpty()))
        }
    }
}

private const val SENDING_NOTE_MS = 4_000L

@Composable
fun ReaderErrorScreen(message: String, onBack: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text(
            text = stringResource(R.string.reader_open_failed),
            style = MaterialTheme.typography.headlineSmall,
        )
        if (message.isNotBlank()) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontStyle = FontStyle.Italic,
            )
        }
        IconButton(onClick = onBack) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.reader_back),
            )
        }
    }
}

/**
 * Stops the window insets at Readium's own view.
 *
 * Readium lays its web view out inside a `CoordinatorLayout`, which offsets
 * its children by whatever insets reach it. Compose does not consume insets
 * on behalf of the views it hosts, so the status bar's height is added under
 * the page: the web view ends up pushed down by that much, hanging as far
 * past the bottom of the pager that clips it. Readium paginates against the
 * web view's full height, so the text in that hidden strip — a line or two
 * of every page — is laid out and then never drawn, and the reader simply
 * loses it. The page is meant to run the whole screen, so nothing gets to
 * move it.
 */
private fun consumeInsetsForReadium(view: View) {
    ViewCompat.setOnApplyWindowInsetsListener(view) { _, _ -> WindowInsetsCompat.CONSUMED }
    ViewCompat.requestApplyInsets(view)
}

/**
 * A locator, in the terms the opening gate reasons about.
 *
 * Nothing here is Readium-shaped on purpose: the decision the gate makes
 * is worth testing on its own, without a navigator to ask.
 */
/**
 * A captured locator as it may be saved: coarsened when the page it was
 * taken on was translated, or switched translation under the capture —
 * those words are not the book's (ADR 45), so the anchor goes and the
 * place stays.
 */
internal fun settleCapture(
    captured: Locator,
    turnsAtStart: Int,
    translatedAtStart: Boolean,
    turnsNow: Int,
    translatedNow: Boolean,
): Locator =
    if (translatedAtStart || translatedNow || turnsAtStart != turnsNow) {
        ExactLocatorAnchor.coarse(captured)
    } else {
        captured
    }

// Verify the passage on the visible page in the resource it names.
internal suspend fun showsExactPlace(nav: EpubNavigatorFragment, locator: Locator): Boolean {
    val root = nav.publicationViewOrNull ?: return false
    val web = visibleWebView(root) ?: return false
    val origin = IntArray(2)
    val bounds = Rect()
    fun isCurrent(): Boolean {
        root.getLocationOnScreen(origin)
        return web === visibleWebView(root) &&
            web.getGlobalVisibleRect(bounds) &&
            bounds.contains(origin[0] + root.width / 2, origin[1] + root.height / 2) &&
            ResourceAddress.shows(web.url, locator.href.toString())
    }
    return isCurrent() && ExactLocatorAnchor.verify(web, locator) && isCurrent()
}

@Composable
private fun TrackIssuedReaderMoves(navigator: EpubNavigatorFragment?, moves: IssuedMoves) {
    LaunchedEffect(navigator, moves) {
        val nav = navigator ?: return@LaunchedEffect
        nav.currentLocator.collect { locator ->
            moves.onPosition(locator.restorePoint(), SystemClock.elapsedRealtime())
        }
    }
}

internal fun finishVerifiedReturn(
    peekReturn: PeekReturnWindow,
    companion: ReaderCompanion,
    origin: Locator,
    generation: Int,
    navigationGeneration: Int,
    nowMs: Long,
) {
    val current = companion.peek.value
    if (current?.returnedBy(generation) == true && current.bookmark == null) companion.codex.reveal()
    current?.bookmark?.pendingTarget()?.let { peekReturn.outboundAccepted(it) }
    peekReturn.arrived(origin, nowMs, navigationGeneration)
    companion.returnArrived(generation)
}

internal suspend fun showsSyncedPlace(
    nav: EpubNavigatorFragment,
    target: Locator,
    scrolling: Boolean,
    sameOccurrence: ((Locator, Locator) -> Boolean)? = null,
): Boolean {
    if (sameOccurrence?.invoke(target, nav.currentLocator.value) == false) return false
    if (ExactLocatorAnchor.isExact(target)) return showsExactPlace(nav, target)
    val wanted = target.locations.progression ?: return false
    val root = nav.publicationViewOrNull ?: return false
    val web = visibleWebView(root) ?: return false
    fun current() = web === visibleWebView(root) && ResourceAddress.shows(web.url, target.href.toString())
    if (!current()) return false
    val shown = if (scrolling) {
        ScrollProgression.reached(nav, nav.settings.value.verticalText, wanted)
    } else {
        SectionScreenProgress.reached(web, wanted)
    }
    return shown && current()
}

/**
 * Where a move is going, in the terms [IssuedMoves] can check against
 * what the navigator later reports. The fragment is carried because a
 * contents entry pointing inside a resource is the one destination
 * nothing else tells apart from the resource merely having loaded.
 */
internal fun Locator.destination() = IssuedMoves.Destination(
    href = href.toString(),
    progression = locations.totalProgression,
    fragment = locations.fragments.firstOrNull(),
)

internal fun Locator.restorePoint(exact: Boolean = false) = RestorePoint(
    href = href.toString(),
    progression = locations.totalProgression,
    exact = exact,
)

/**
 * Whether Focus Reading should mirror horizontal navigation for RTL text:
 * uses the live navigator overflow progression when available, falling back
 * to the publication metadata progression before the navigator attaches.
 */
internal fun isFocusReadingRtl(
    navigatorProgression: ReadingProgression?,
    publicationProgression: PublicationReadingProgression?,
): Boolean =
    if (navigatorProgression != null) {
        navigatorProgression == ReadingProgression.RTL
    } else {
        publicationProgression == PublicationReadingProgression.RTL
    }

/**
 * Resolves the locator to persist when exiting Focus Mode onto a page
 * that already shows [exitLocator].
 *
 * Keeps the last-read sentence quote from [exitLocator] (or promotes it
 * into an exact anchor when a CSS selector is available) while adopting
 * the underlying page's resource progressions so reopening the book or
 * continuing Focus returns to the exact sentence last read.
 */
internal fun focusExitLocatorToSave(
    exitLocator: Locator,
    pageLocator: Locator?,
    pageTranslated: Boolean = false,
): Locator {
    val page = pageLocator?.takeIf {
        ResourceAddress.canonicalPath(it.href.toString()) ==
            ResourceAddress.canonicalPath(exitLocator.href.toString())
    }
    val exitSelector = (exitLocator.locations.otherLocations[ExactLocatorAnchor.CSS_SELECTOR] as? String)
        ?.takeIf { it.isNotBlank() }
    val pageSelector = (page?.locations?.otherLocations?.get(ExactLocatorAnchor.CSS_SELECTOR) as? String)
        ?.takeIf { it.isNotBlank() }
    val selector = exitSelector ?: pageSelector
    val baseLocations = page?.locations ?: exitLocator.locations
    val mergedOther = buildMap {
        putAll(baseLocations.otherLocations)
        putAll(exitLocator.locations.otherLocations)
        if (selector != null) {
            put(ExactLocatorAnchor.CSS_SELECTOR, selector)
        }
    }
    val merged = exitLocator.copy(
        locations = baseLocations.copy(
            progression = page?.locations?.progression ?: exitLocator.locations.progression,
            position = page?.locations?.position ?: exitLocator.locations.position,
            totalProgression = page?.locations?.totalProgression ?: exitLocator.locations.totalProgression,
            otherLocations = mergedOther,
        ),
    )
    if (pageTranslated) {
        return ExactLocatorAnchor.coarse(merged)
    }
    val highlight = exitLocator.text.highlight?.takeIf { it.isNotBlank() }
    return if (selector != null && highlight != null) {
        val clippedHighlight = highlight.take(ExactLocatorAnchor.MAX_HIGHLIGHT)
        val omittedSuffix = if (highlight.length > ExactLocatorAnchor.MAX_HIGHLIGHT) {
            highlight.substring(ExactLocatorAnchor.MAX_HIGHLIGHT)
        } else {
            ""
        }
        val contiguousAfter = (omittedSuffix + exitLocator.text.after.orEmpty())
            .take(ExactLocatorAnchor.MAX_AFTER)
        ExactLocatorAnchor.mark(
            merged,
            com.chmouel.liseur.reader.progress.ViewportTextAnchor(
                cssSelector = selector,
                before = exitLocator.text.before.orEmpty().takeLast(ExactLocatorAnchor.MAX_BEFORE),
                highlight = clippedHighlight,
                after = contiguousAfter,
            ),
        )
    } else {
        merged
    }
}

private class PendingLookup(
    val touchSerial: Int,
    val navigator: EpubNavigatorFragment,
    val translatedAt: Int,
    val href: Url,
)

/**
 * What the touch on the page is doing, and what the document said was
 * under it.
 *
 * Written by the pointer loop and read by the coroutines that answer for
 * it, all on the main thread, so plain fields rather than snapshot state:
 * none of this is drawn, and making it observable would recompose the
 * reader on every finger that moves.
 *
 * [serial] counts touches, and is what makes an answer belong to one.
 * Asking the document what is under a finger is a round trip, and a
 * finger lifted before the answer comes back leaves a job in flight whose
 * answer must not open a picture over whatever the reader did next.
 */
private class TouchProbe {
    var serial = 0
    var pointers = 0
    var contentsBlocked = false
    var downAt = Offset.Zero
    var startedAt = 0L
    var moved = false
    var answered = false
    var opening = false
    var hit: ImageAtPoint.Hit? = null

    /**
     * Whether this touch has been taken for the viewer.
     *
     * A claimed touch is consumed for the rest of its life, which is what
     * stops the same long press from also reaching the web view, where it
     * would start a drag of the image or open a selection under a viewer
     * the reader cannot see past.
     */
    var claimed = false

    /** Whether the resource on screen has any image in it; see the probe. */
    var resourceHasImages = false

    /**
     * Whether a resize has had hold of this touch at any point.
     *
     * Sticky for the life of the whole sequence, and cleared only when a
     * fresh touch begins; see [GestureClaim] for why the live pinch is
     * the wrong thing to read.
     */
    val claim = GestureClaim(DECIDE_BUDGET_MS)

    /** Landed in the brightness strip, and not yet decided either way. */
    var edgeCandidate = false

    /** Set while this touch is a brightness swipe; see [BrightnessSwipe]. */
    var edgeSwipe: EdgeSwipe? = null
}

private const val NIGHT_IMAGE_DIM_MAX_RETRIES = 4
private const val NIGHT_IMAGE_DIM_RETRY_MS = 120L
private const val NIGHT_IMAGE_DIM_EVAL_TIMEOUT_MS = 500L

private suspend fun WebView.evaluateJsResult(script: String): Result<String?> =
    runCatching {
        withTimeoutOrNull(NIGHT_IMAGE_DIM_EVAL_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                evaluateJavascript(script) { value ->
                    if (cont.isActive) cont.resume(value)
                }
            }
        }
    }.also { result ->
        val ex = result.exceptionOrNull()
        if (ex is CancellationException) throw ex
    }

private data class BrightnessPreview(
    val slot: BrightnessSlot,
    val value: Float,
)

/** A brightness swipe: the finger, where it was taken, the brightness then, and its slot. */
private class EdgeSwipe(
    val pointer: PointerId,
    val y: Float,
    val value: Float,
    val slot: BrightnessSlot,
    var aborted: Boolean = false,
)

@Composable
private fun effectiveBottomHeight(foldPosture: ReaderFoldPosture): Dp {
    val full = windowHeight()
    return if (foldPosture is ReaderFoldPosture.Tabletop && foldPosture.bottomPaneHeightPx > 0) {
        minOf(full, with(LocalDensity.current) { foldPosture.bottomPaneHeightPx.toDp() })
    } else {
        full
    }
}

@Composable
private fun tabletopBottomModifier(foldPosture: ReaderFoldPosture): Modifier =
    if (foldPosture is ReaderFoldPosture.Tabletop && foldPosture.bottomPaneHeightPx > 0) {
        Modifier.heightIn(max = with(LocalDensity.current) { foldPosture.bottomPaneHeightPx.toDp() })
    } else {
        Modifier
    }

private fun hasAlignedAudioCue(
    readAloudFeature: ReadAloudFeature,
    readAloud: ReaderReadAloud?,
    pageTranslated: Boolean,
    focusReadingActive: Boolean,
): Boolean {
    val session = readAloudFeature.session.value
    return session?.bookId == readAloud?.bookId &&
        session?.utterance != null &&
        session.audiobook?.passage?.value != null &&
        !pageTranslated &&
        !focusReadingActive
}

@Composable
private fun GoogleEditionCredit(translate: TranslateFeature, theme: ReaderTheme, modifier: Modifier) {
    val google = (translate as? ServiceTranslate)?.services?.firstOrNull { it.id == ML_KIT_PROVIDER }
    if (google != null) {
        google.Credit(theme.background, modifier)
    } else {
        // An exported edition can be read in the FOSS build without the translation service.
        Text(stringResource(R.string.translation_mlkit_credit), modifier, color = theme.chromeForeground,
            style = MaterialTheme.typography.labelSmall)
    }
}
