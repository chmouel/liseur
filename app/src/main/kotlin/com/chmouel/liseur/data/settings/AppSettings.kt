package com.chmouel.liseur.data.settings

import android.content.Context
import android.content.pm.ActivityInfo
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import org.json.JSONObject
import androidx.datastore.preferences.preferencesDataStore
import com.chmouel.liseur.domain.DictionaryUrl
import com.chmouel.liseur.domain.LibraryFilters
import com.chmouel.liseur.domain.LibraryLayout
import com.chmouel.liseur.domain.LibraryScope
import com.chmouel.liseur.domain.LibrarySort
import com.chmouel.liseur.domain.LibraryStyle
import com.chmouel.liseur.domain.ShelfBackdrop
import com.chmouel.liseur.domain.ShelfGrouping
import com.chmouel.liseur.domain.ShelfTone
import com.chmouel.liseur.domain.StatsRange
import com.chmouel.liseur.readaloud.PlayerSize
import com.chmouel.liseur.reader.annotations.SelectionActionLayout
import com.chmouel.liseur.reader.annotations.HighlightPalette
import com.chmouel.liseur.reader.annotations.HighlightTint
import com.chmouel.liseur.reader.dictionary.ALT_LANGUAGE_OFF
import com.chmouel.liseur.translate.TranslationLanguages
import com.chmouel.liseur.tts.SpeechServerPresets
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** How the app itself is coloured, as opposed to the page you read. */
enum class ThemeMode(val id: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    /**
     * Whether this mode is asking for a dark app, given what the system
     * is currently set to.
     *
     * [systemDark] is only consulted under [SYSTEM]; the other two have
     * already answered. Kept here, off Compose, so the reading theme can
     * be resolved against the same answer the app draws itself with.
     */
    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        val Default = SYSTEM

        fun fromId(id: String?): ThemeMode = entries.firstOrNull { it.id == id } ?: Default
    }
}

/**
 * Whether the app draws for an electronic paper screen.
 *
 * E-paper repaints slowly and leaves the last frame behind for a moment,
 * so anything that moves is at best wasted and at worst a smear that has
 * to be cleared. [ON] takes the movement out: no page turn slide, no
 * fading chrome, no shimmer while the library loads, no spinner turning
 * on the spot.
 *
 * [AUTO] guesses from the device, which is a guess and known to be one,
 * hence the two settings either side of it that overrule it.
 */
enum class EInkMode(val id: String) {
    AUTO("auto"),
    ON("on"),
    OFF("off"),
    ;

    /** Whether to draw for e-paper, given what the device looks like. */
    fun resolve(deviceLooksLikeEInk: Boolean): Boolean = when (this) {
        AUTO -> deviceLooksLikeEInk
        ON -> true
        OFF -> false
    }

    companion object {
        val Default = AUTO

        fun fromId(id: String?): EInkMode = entries.firstOrNull { it.id == id } ?: Default
    }
}

/** How physical volume keys move through a book. */
enum class VolumeKeyMode(val id: String) {
    ON("on"),
    OFF("off"),
    REVERSED("reversed"),
    ;

    /** Direction for a volume key, or null when it should control system volume. */
    fun forwardFor(isVolumeDown: Boolean): Boolean? = when (this) {
        ON -> isVolumeDown
        OFF -> null
        REVERSED -> !isVolumeDown
    }

    companion object {
        val Default = ON

        fun fromId(id: String?): VolumeKeyMode = entries.firstOrNull { it.id == id } ?: Default
    }
}

/**
 * Which sides of a paginated page turn it when tapped.
 *
 * [BOTH] is the layout the app has always had: the side the book came
 * from goes back, the other goes forward, so the left of the page goes
 * back on a left-to-right book and the right of it on a right-to-left
 * one.
 *
 * [LEFT] and [RIGHT] put every page turn under one thumb, for reading
 * with the phone in one hand: the upper part of that side goes back,
 * the lower part goes forward, and the other side opens the menu like
 * the middle does. Up and down do not depend on reading direction, so
 * neither does a single side.
 *
 * [OFF] stops the sides turning pages at all. It is the answer for a
 * reader whose grip keeps landing on the edge of the page: the centre
 * and the top strip still reveal the chrome, and the volume keys and
 * swipes still turn pages.
 *
 * [LEFT] keeps the id of the old "Swapped" preset, which put the forward
 * turn under the left thumb on most books. A reader who had it keeps
 * turning forward with the left thumb, and an older build reading the
 * value back gets Swapped, the nearest thing it knows.
 *
 * A zone editor is a settings hobby; see
 * `docs/adr/0009-tap-zone-customization.md`. A book read by scrolling
 * has no page sides to tap in the first place.
 */
enum class TapZones(val id: String) {
    BOTH("standard"),
    LEFT("swapped"),
    RIGHT("right"),
    OFF("off"),
    ;

    /** Whether tapping a side of the page turns it. */
    val turnsPages: Boolean get() = this != OFF

    companion object {
        val Default = BOTH

        fun fromId(id: String?): TapZones = entries.firstOrNull { it.id == id } ?: Default
    }
}

/**
 * How much of the page width each side turns, in percent.
 *
 * [WIDE] is the layout the app always had: with both sides, the back
 * third of the page and everything forward of the centre box; with one
 * side, that whole half of the page outside the centre box. The other
 * stops make each side a narrow edge and leave the rest to the chrome,
 * for a reader who keeps turning the page when reaching for the menu
 * (#403).
 * See `docs/adr/0009-tap-zone-customization.md`.
 */
object TapSideWidth {
    const val WIDE = 0

    /** The slider's stops, narrowest first, ending on [WIDE]. */
    val STOPS = listOf(10, 15, 20, 25, 30, 35, WIDE)

    /** A stored value that is not a stop reads as [WIDE]. */
    fun sanitize(value: Int?): Int = value?.takeIf { it in STOPS } ?: WIDE
}

/**
 * The tap preset and side width, carried to the reader together so the
 * reader screen holds one value for both.
 */
data class TapLayout(
    val zones: TapZones = TapZones.Default,
    val sideWidth: Int = TapSideWidth.WIDE,
    val corners: CornerShortcuts = CornerShortcuts(),
)

/** App-wide reader settings about the screen itself, bundled for the reader. */
data class ScreenHandling(
    val edgeBrightness: EdgeBrightness = EdgeBrightness.Default,
    val orientation: ReaderOrientation = ReaderOrientation.Default,
)

/**
 * Which screen edge, if any, takes a vertical swipe as a brightness
 * change. The physical edge, whatever the book's reading direction. See
 * `docs/adr/0064-brightness-on-the-edge.md`.
 */
enum class EdgeBrightness(val id: String) {
    OFF("off"),
    LEFT("left"),
    RIGHT("right"),
    ;

    companion object {
        val Default = LEFT

        fun fromId(id: String?): EdgeBrightness = entries.firstOrNull { it.id == id } ?: Default
    }
}

/**
 * Which way up the reader holds the page. AUTO follows the system,
 * including its own rotation lock; the other two still let the sensor
 * pick between the two sides of the chosen orientation.
 */
enum class ReaderOrientation(val id: String) {
    AUTO("auto"),
    PORTRAIT("portrait"),
    LANDSCAPE("landscape"),
    ;

    /** The value for `Activity.requestedOrientation`. */
    val requested: Int
        get() = when (this) {
            AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }

    companion object {
        val Default = AUTO

        fun fromId(id: String?): ReaderOrientation = entries.firstOrNull { it.id == id } ?: Default

        /**
         * Whether the system obeys an orientation request on this screen.
         * From Android 16, an app targeting it has the request ignored on
         * a display whose smallest width is 600dp or more.
         */
        fun honoured(sdk: Int, smallestWidthDp: Int): Boolean = sdk < 36 || smallestWidthDp < 600
    }
}

/** Where the Define action sends selected text. */
enum class DefinitionTarget(val id: String) {
    BUILT_IN("built_in"),
    EXTERNAL_APP("external_app"),
    ;

    companion object {
        val Default = BUILT_IN

        fun fromId(id: String?): DefinitionTarget =
            entries.firstOrNull { it.id == id } ?: Default
    }
}

/**
 * Settings that belong to the app rather than to a book.
 *
 * @param themeMode Light, dark, or whatever the system is doing.
 * @param dynamicColor Take the palette from the wallpaper (Android 12+).
 *   On by default where the system can do it; the hand-made palette is
 *   what you get back by turning it off, and what older phones always get.
 * @param volumeKeyMode Whether volume keys move through the book, and in
 *   which direction.
 * @param tapZones Which sides of a paginated page turn it when tapped.
 * @param tapSideWidth How much of the page width each side turns; one of
 *   [TapSideWidth.STOPS].
 * @param pinchToResize A two-finger pinch on the page changes the reading
 *   font size. On by default; it is here for a grip that produces stray
 *   two-finger touches, since a stray resize changes how every page looks
 *   from then on. Pinching an image to enlarge it is not covered: that one
 *   is one visible thing, dismissed with a tap.
 * @param edgeBrightness Which edge of a paginated page changes the screen
 *   brightness when swiped up or down.
 * @param readerOrientation Whether the reader rotates with the phone or
 *   stays in portrait or landscape. Applies to the reader only.
 * @param resumeLastBook Opening the app goes back into the book you were in.
 * @param keepScreenOn The screen stays awake while a book is open. On by
 *   default for new installs, and can be turned off per reader or per
 *   book.
 * @param scrollMode Books are read by scrolling rather than by turning
 *   pages. The default for the whole library; a book read the other way
 *   is set apart from inside it.
 * @param librarySort How the library grid is arranged.
 * @param librarySortReversed The library order read back to front.
 * @param libraryFilters What the library grid is narrowed to.
 * @param libraryLayout Which style the library is drawn in, with its options.
 * @param eInkMode Whether to drop animation for an electronic paper screen.
 * @param colorEInk Keep the small useful colour palette on a colour e-paper
 *   panel. Ignored while e-ink mode is inactive.
 * @param vendorRefresh Whether to drive the panel through the maker's own
 *   screen controller where the device has one. Off until asked for: it
 *   is reached by reflection into firmware that differs between devices
 *   sold under the same name, so it is a thing the reader turns on and
 *   sees the result of, not a thing done to them.
 * @param definitionTarget Whether Define opens Liseur's definition card or
 *   sends the text to another app.
 * @param dictionaryLookupEnabled Whether Define may ask a dictionary server
 *   for a definition. Off until asked for, because that server is the one
 *   thing the app talks to that the reader did not choose themselves.
 * @param dictionaryBaseUrl The site definitions are fetched from. Any
 *   Wiktionary works, so a reader can pick their own language's edition or
 *   a mirror instead of the default.
 * @param dictionaryAltLanguage The language the definition card lists a
 *   word's Wiktionary translations in, as a BCP 47 tag; [ALT_LANGUAGE_OFF]
 *   for none; null for automatic, the app's language for a book in another.
 * @param highlightPalette Which colours the bar over a selected passage
 *   offers, and the configured default for a plain highlight. A passage note
 *   uses the first colour in that bar's stable order, or the default when
 *   the bar is empty.
 * @param readAloudVoice The Gemini voice reading aloud uses, by name, or
 *   null for the engine's default. Only builds that can read aloud offer it.
 * @param readAloudModel The Gemini speech model reading aloud uses, by name,
 *   or null for the engine's default.
 * @param readAloudProvider Which speech service reads aloud, by id, or null
 *   for the build's default.
 * @param servers The OpenAI-compatible servers listed on the Services page.
 * @param readAloudServer The id of the server reading aloud uses when its
 *   provider is a server, or null for none chosen.
 * @param readAloudServerStates Read aloud's model and voices on each server,
 *   by server id.
 * @param unsettledReadAloudServers The servers whose read-aloud model and
 *   voice are still to be chosen from their own lists.
 * @param readAloudSpeed How fast reading aloud plays, 1 being as the voice
 *   speaks.
 * @param readAloudSentencesPerRequest How many sentences reading aloud asks
 *   the voice for at once, as stored; see `BoundedSentenceTokenizer`.
 * @param listeningPlayerSize The player size listening last used, which
 *   the next session opens in. Kept on this device only.
 * @param narrationIntroSeen Whether the one-time question about listening
 *   to a narrated book has been answered. Kept on this device only.
 * @param deviceVoice The voice of the device's own speech engine reading
 *   aloud uses, by the engine's name for it, or null to pick one
 *   automatically; see `DeviceVoices.pick`.
 * @param translationProvider Which translation service the reader chose,
 *   by id, or null before they opt in.
 * @param translationServer The id of the server translation uses when its
 *   provider is a server.
 * @param translationStates Translation's model and options on each server, by server id.
 * @param translationGeminiModel The Gemini model translation uses, or null
 *   for the default.
 * @param translationTarget The language passages are translated into, as a
 *   BCP 47 tag, or null to follow the app's language.
 * @param translationBookContext What an AI translator is told about the
 *   book, as a template with placeholders: null for the default one,
 *   empty to tell it nothing.
 * @param companionServer The id of the server character profiles use.
 * @param companionStates The reading companion's model on each server, by server id.
 * @param companionRecaps Whether chapters are recapped in the background as
 *   they are finished, to help later character lookups.
 * @param storyAutoOk Whether the reader allowed Story to send earlier
 *   chapters on its own: up to five missing ones to summarize, and their
 *   summaries to write the story so far.
 * @param companionProvider Which service the reading companion asks, by id,
 *   or null for a listed server.
 * @param companionGeminiModel The Gemini model the reading companion uses,
 *   or null for the default.
 * @param companionDetail How long the reading companion's answers are.
 * @param companionInstructions Extra instructions sent with every companion request.
 * @param companionLanguage The language companion answers are written in, as a BCP-47 tag,
 *   [COMPANION_LANGUAGE_APP] to follow the app, or "" for the book's language.
 */
/**
 * Where the reader pressed the supporter rubber stamp on the support
 * screen's checkout card, in fractions of the card's ledger area.
 *
 * Kept only in local preferences on this device; never backed up,
 * synced, or checked against a payment.
 */
data class CardStamp(
    val x: Float,
    val y: Float,
    val stampedAt: Long,
) {
    fun encode(): String = "$x,$y,$stampedAt"

    companion object {
        const val MIN_X = 0.18f
        const val MAX_X = 0.82f
        const val MIN_Y = 0.22f
        const val MAX_Y = 0.80f

        fun clamped(x: Float, y: Float, stampedAt: Long): CardStamp = CardStamp(
            x = x.coerceIn(MIN_X, MAX_X),
            y = y.coerceIn(MIN_Y, MAX_Y),
            stampedAt = stampedAt,
        )

        fun decode(raw: String?): CardStamp? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split(',')
            if (parts.size != 3) return null
            val x = parts[0].toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
            val y = parts[1].toFloatOrNull()?.takeIf { it.isFinite() } ?: return null
            val at = parts[2].toLongOrNull() ?: return null
            return clamped(x, y, at)
        }
    }
}

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.Default,
    val dynamicColor: Boolean = true,
    val cardStamp: CardStamp? = null,
    val volumeKeyMode: VolumeKeyMode = VolumeKeyMode.Default,
    val corners: CornerShortcuts = CornerShortcuts(),
    val tapZones: TapZones = TapZones.Default,
    val tapSideWidth: Int = TapSideWidth.WIDE,
    val pinchToResize: Boolean = true,
    val edgeBrightness: EdgeBrightness = EdgeBrightness.Default,
    val readerOrientation: ReaderOrientation = ReaderOrientation.Default,
    val resumeLastBook: Boolean = true,
    val keepScreenOn: Boolean = true,
    val scrollMode: Boolean = false,
    val footerTap: ReaderAction = ReaderAction.DISABLED,
    val librarySort: LibrarySort = LibrarySort.Default,
    val librarySortReversed: Boolean = false,
    val libraryFilters: LibraryFilters = LibraryFilters.None,
    val libraryLayout: LibraryLayout = LibraryLayout(),
    val eInkMode: EInkMode = EInkMode.Default,
    val colorEInk: Boolean = false,
    val vendorRefresh: Boolean = false,
    val definitionTarget: DefinitionTarget = DefinitionTarget.Default,
    val dictionaryLookupEnabled: Boolean = false,
    val vocabularyAutoSave: Boolean = true,
    val vocabularySaveContext: Boolean = true,
    val vocabularyNewLimit: Int = 20,
    val vocabularyReviewLimit: Int = 0,
    val vocabularyReminders: Boolean = false,
    val dictionaryOnLongPress: Boolean = true,
    val dictionaryBaseUrl: String = DictionaryUrl.DEFAULT_BASE_URL,
    val dictionaryAltLanguage: String? = null,
    val uploadPolicy: UploadPolicy = UploadPolicy.Default,
    val statsRange: StatsRange = StatsRange.Default,
    val weeklyGoalMinutes: Int = DEFAULT_WEEKLY_GOAL_MINUTES,
    val highlightPalette: HighlightPalette = HighlightPalette(),
    val selectionActionLayout: SelectionActionLayout = SelectionActionLayout.default,
    val readAloudVoice: String? = null,
    val readAloudModel: String? = null,
    val readAloudProvider: String? = null,
    val servers: ServerList = ServerList.Empty,
    val readAloudServer: String? = null,
    val readAloudServerStates: Map<String, ServerSpeechState> = emptyMap(),
    val unsettledReadAloudServers: Set<String> = emptySet(),
    val readAloudSpeed: Float = 1f,
    val readAloudFocusMode: Boolean = false,
    val focusReadingWpm: Int = com.chmouel.liseur.reader.focus.FocusReadingSpeed.DEFAULT_WPM,
    val focusReadingAutoAdvance: Boolean = false,
    val readAloudSentencesPerRequest: Int = 1,
    val readAloudContext: Boolean = false,
    val listeningPlayerSize: PlayerSize = PlayerSize.Default,
    val narrationIntroSeen: Boolean = false,
    val deviceVoice: String? = null,
    /** The voice chosen for each language, per speech service; see [VoicePreference]. */
    val voicePreferences: List<VoicePreference> = emptyList(),
    val translationProvider: String? = null,
    val translationServer: String? = null,
    val translationStates: Map<String, ServerTranslationState> = emptyMap(),
    val translationGeminiModel: String? = null,
    val translationTarget: String? = null,
    val translationContext: TranslationContextSize = TranslationContextSize.Default,
    val translationBookContext: String? = null,
    val companionServer: String? = null,
    val companionStates: Map<String, ServerCompanionState> = emptyMap(),
    val companionRecaps: Boolean = false,
    val storyAutoOk: Boolean = false,
    val codexEnabled: Boolean = true,
    val companionAiHintDismissed: Boolean = false,
    val companionProvider: String? = null,
    val companionGeminiModel: String? = null,
    val companionDetail: CompanionDetail = CompanionDetail.Default,
    val companionInstructions: String = "",
    val companionLanguage: String = "",
) {
    /** The server character profiles are set to use, when it is listed. */
    val companionServerConnection: ServerConnection?
        get() = servers.readable?.firstOrNull { it.id == companionServer }

    /** The model character profiles use on their server, when one is chosen. */
    val companionModel: String?
        get() = companionServerConnection?.let { companionStates[it.id]?.model }

    /** Translation's model on each server, by server id. */
    val translationModels: Map<String, String>
        get() = translationStates.mapNotNull { (id, state) -> state.model?.let { id to it } }.toMap()

    /** The server translation is set to use, when it is listed. */
    val translationServerConnection: ServerConnection?
        get() = servers.readable?.firstOrNull { it.id == translationServer }

    /** The server read aloud is set to use, when it is listed. */
    val readAloudServerConnection: ServerConnection?
        get() = servers.readable?.firstOrNull { it.id == readAloudServer }

    private val speechServerState: ServerSpeechState?
        get() = readAloudServerConnection?.let { readAloudServerStates[it.id] }

    /** The address of the server read aloud uses, as typed, or null for none. */
    val speechServerUrl: String? get() = readAloudServerConnection?.url

    /** The voice asked of that server, by name, or null for none chosen yet. */
    val speechServerVoice: String? get() = speechServerState?.voice

    /** The model asked of that server, by name, or null for none chosen yet. */
    val speechServerModel: String? get() = speechServerState?.model

    /** The voices of that server the reader wants offered; empty offers every voice it lists. */
    val speechServerVoices: Set<String> get() = speechServerState?.voices.orEmpty()

    /** That server's address while its model and voice are still to be chosen from its lists. */
    val speechServerUnsettledUrl: String?
        get() = readAloudServerConnection?.takeIf { it.id in unsettledReadAloudServers }?.url

    companion object {
        const val DEFAULT_WEEKLY_GOAL_MINUTES = 180

        /** Weekly goals are whole hours, from one hour to the whole week. */
        fun weeklyGoalMinutes(minutes: Int): Int =
            ((minutes.coerceIn(0, 7 * 24 * 60) + 30) / 60).coerceAtLeast(1) * 60

        /** The sentences per read-aloud request on offer; a stored value outside is brought within. */
        val SENTENCES_PER_REQUEST = 1..5
    }
}

/**
 * What to do with a book that arrives on the device when the active
 * upload destination accepts it: the connected server, or Google Drive.
 *
 * The default is [ASK] because sending a book nobody asked to send, over
 * whatever connection happens to be up, is the one way this feature can
 * cost a reader something.
 */
enum class UploadPolicy(val id: String) {
    ASK("ask"),
    ALWAYS("always"),
    NEVER("never"),
    ;

    companion object {
        val Default = ASK

        fun fromId(id: String?): UploadPolicy = entries.firstOrNull { it.id == id } ?: Default
    }
}

/**
 * How much of the book's own text, just before a sentence, goes with it
 * when a page is translated by a model that can use it: at most
 * [sentences] earlier sentences of the same chapter file, and at most
 * [characters] of them. More helps a model with who speaks and what a
 * word means, and sends more of the book.
 */
enum class TranslationContextSize(val id: String, val sentences: Int, val characters: Int) {
    OFF("off", 0, 0),
    SMALL("small", 4, 2_000),
    STANDARD("standard", 8, 4_000),
    LARGE("large", 16, 8_000),
    ;

    companion object {
        val Default = STANDARD

        fun fromId(id: String?): TranslationContextSize = entries.firstOrNull { it.id == id } ?: Default
    }
}

const val MAX_COMPANION_INSTRUCTIONS = 1_000

/** Stored in [AppSettings.companionLanguage] for "follow the app language"; longer than a 2-3 letter code. */
const val COMPANION_LANGUAGE_APP = "follow_app"

/** How long the reading companion's answers are; [NORMAL] asks what it always has. */
enum class CompanionDetail(val id: String) {
    BRIEF("brief"),
    NORMAL("normal"),
    DETAILED("detailed"),
    ;

    companion object {
        val Default = NORMAL

        fun fromId(id: String?): CompanionDetail = entries.firstOrNull { it.id == id } ?: Default
    }
}

private val Context.appSettingsStore: DataStore<Preferences> by preferencesDataStore(
    name = "app_settings",
    produceMigrations = { context -> listOf(LegacySpeechServerMigration(serverNamer(context))) },
)

/** A new server's name: the hosted service it is on, or its host. */
internal fun serverNamer(context: Context): (String) -> String = { url ->
    SpeechServerPresets.matching(url)?.let { context.getString(it.name) } ?: defaultServerName(url)
}

internal fun defaultServerName(url: String): String =
    ServerConnection.idOf(url)?.let { ServerConnection(it, "", url).host } ?: url.trim()

/**
 * Persists [AppSettings].
 *
 * @param serverName Names a server brought in from an archive of an older
 *   version, which knew a single unnamed one.
 */
class AppSettingsRepository(
    private val store: DataStore<Preferences>,
    private val serverName: (String) -> String = ::defaultServerName,
) {

    constructor(context: Context) : this(context.appSettingsStore, serverNamer(context))

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val CARD_STAMP = stringPreferencesKey("support_card_stamp")
        val LEGACY_VOLUME_KEYS = booleanPreferencesKey("volume_keys_turn_pages")
        val VOLUME_KEY_MODE = stringPreferencesKey("volume_keys_mode")
        val CORNERS = PageCorner.entries.associateWith { stringPreferencesKey(it.key) }
        val CORNER_SIZE = intPreferencesKey("corner_size")
        val TAP_ZONES = stringPreferencesKey("tap_zones")
        val TAP_SIDE_WIDTH = intPreferencesKey("tap_side_width")
        val PINCH_TO_RESIZE = booleanPreferencesKey("pinch_to_resize")
        val EDGE_BRIGHTNESS = stringPreferencesKey("edge_brightness")
        val READER_ORIENTATION = stringPreferencesKey("reader_orientation")
        val RESUME_LAST_BOOK = booleanPreferencesKey("resume_last_book")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val SCROLL_MODE = booleanPreferencesKey("scroll_mode")
        fun pinnedBookmark(bookId: String) = stringPreferencesKey("pinned_bookmark:$bookId")
        val FOOTER_TAP = stringPreferencesKey("footer_tap")
        val LEGACY_LOCK_FOOTER = booleanPreferencesKey("lock_footer_on")
        val LIBRARY_SORT = stringPreferencesKey("library_sort")
        val LIBRARY_SORT_REVERSED = booleanPreferencesKey("library_sort_reversed")
        val LIBRARY_FILTERS = stringPreferencesKey("library_filters")
        val LIBRARY_GROUP_BY_SERIES = booleanPreferencesKey("library_group_by_series")
        val LIBRARY_STYLE = stringPreferencesKey("library_style")
        val LIBRARY_SHELF_GROUPING = stringPreferencesKey("library_shelf_grouping")
        val LIBRARY_SHELF_BACKDROP = stringPreferencesKey("library_shelf_backdrop")
        val LIBRARY_SHELF_BACKDROP_URI = stringPreferencesKey("library_shelf_backdrop_uri")
        val LIBRARY_SHELF_TONE = stringPreferencesKey("library_shelf_tone")
        val LIBRARY_COMPACT_LIST = booleanPreferencesKey("library_compact_list")
        val LIBRARY_GRID_COMPACT = booleanPreferencesKey("library_grid_compact")
        val LIBRARY_SCOPE = stringPreferencesKey("library_scope")
        val LEGACY_LIBRARY_BOTTOM_BAR = booleanPreferencesKey("library_bottom_bar")
        val LIBRARY_START_HOME = booleanPreferencesKey("library_start_home")
        val LIBRARY_HOME_PULSE = booleanPreferencesKey("library_home_pulse")
        val LIBRARY_HOME_QUOTE = booleanPreferencesKey("library_home_quote")
        val LIBRARY_HOME_VOCABULARY = booleanPreferencesKey("library_home_vocabulary")
        val EINK_MODE = stringPreferencesKey("eink_mode")
        val COLOR_EINK = booleanPreferencesKey("color_eink")
        val VENDOR_REFRESH = booleanPreferencesKey("vendor_refresh")
        val DEFINITION_TARGET = stringPreferencesKey("definition_target")
        val DICTIONARY_ENABLED = booleanPreferencesKey("dictionary_lookup_enabled")
        val VOCABULARY_AUTO_SAVE = booleanPreferencesKey("vocabulary_auto_save")
        val VOCABULARY_SAVE_CONTEXT = booleanPreferencesKey("vocabulary_save_context")
        val VOCABULARY_NEW_LIMIT = intPreferencesKey("vocabulary_new_limit")
        val VOCABULARY_REVIEW_LIMIT = intPreferencesKey("vocabulary_review_limit")
        val VOCABULARY_REMINDERS = booleanPreferencesKey("vocabulary_reminders")
        val DICTIONARY_ON_LONG_PRESS = booleanPreferencesKey("dictionary_on_long_press")
        val DICTIONARY_BASE_URL = stringPreferencesKey("dictionary_base_url")
        val DICTIONARY_ALT_LANGUAGE = stringPreferencesKey(DICTIONARY_ALT_LANGUAGE_NAME)
        val ACCOUNT_LOST = booleanPreferencesKey("calibre_account_lost_to_restore")
        val UPLOAD_POLICY = stringPreferencesKey("upload_policy")
        val STATS_RANGE = stringPreferencesKey("stats_range")
        val WEEKLY_GOAL_MINUTES = intPreferencesKey("weekly_goal_minutes")
        val SELECTION_ACTION_LAYOUT = stringPreferencesKey("selection_action_layout")
        val HIGHLIGHT_TINTS = stringSetPreferencesKey("highlight_tints_offered")
        val HIGHLIGHT_TINT_DEFAULT = stringPreferencesKey("highlight_tint_default")
        val CATALOG_PARTIAL_DISMISSED = stringPreferencesKey("catalog_partial_dismissed")
        val READ_ALOUD_VOICE = stringPreferencesKey("read_aloud_voice")
        val READ_ALOUD_MODEL = stringPreferencesKey("read_aloud_model")
        val READ_ALOUD_PROVIDER = stringPreferencesKey("read_aloud_provider")
        val READ_ALOUD_SPEED = floatPreferencesKey("read_aloud_speed")
        val READ_ALOUD_FOCUS_MODE = booleanPreferencesKey("read_aloud_focus_mode")
        val FOCUS_READING_WPM = intPreferencesKey("focus_reading_wpm")
        val FOCUS_READING_AUTO_ADVANCE = booleanPreferencesKey("focus_reading_auto_advance")
        val READ_ALOUD_SENTENCES_PER_REQUEST = intPreferencesKey("read_aloud_sentences_per_request")
        val READ_ALOUD_CONTEXT = booleanPreferencesKey(READ_ALOUD_CONTEXT_NAME)
        val LISTENING_PLAYER_SIZE = stringPreferencesKey("listening_player_size")
        val NARRATION_INTRO_SEEN = booleanPreferencesKey("narration_intro_seen")
        val READ_ALOUD_DEVICE_VOICE = stringPreferencesKey("read_aloud_device_voice")
        val READ_ALOUD_VOICE_PREFERENCES = stringPreferencesKey("read_aloud_voice_preferences")
        val TRANSLATION_GEMINI_MODEL = stringPreferencesKey(TRANSLATION_GEMINI_MODEL_NAME)
        val TRANSLATION_TARGET = stringPreferencesKey(TRANSLATION_TARGET_NAME)
        val TRANSLATION_CONTEXT = stringPreferencesKey(TRANSLATION_CONTEXT_NAME)
        val TRANSLATION_BOOK_CONTEXT = stringPreferencesKey(TRANSLATION_BOOK_CONTEXT_NAME)
        val CODEX_ENABLED = booleanPreferencesKey(CODEX_ENABLED_NAME)
        val COMPANION_AI_HINT_DISMISSED = booleanPreferencesKey("companion_ai_hint_dismissed")
        val COMPANION_RECAPS = booleanPreferencesKey(COMPANION_RECAPS_NAME)
        val STORY_AUTO_OK = booleanPreferencesKey(STORY_AUTO_OK_NAME)
        val COMPANION_PROVIDER = stringPreferencesKey(COMPANION_PROVIDER_NAME)
        val COMPANION_GEMINI_MODEL = stringPreferencesKey(COMPANION_GEMINI_MODEL_NAME)
        val COMPANION_DETAIL = stringPreferencesKey(COMPANION_DETAIL_NAME)
        val RECAP_INSTRUCTIONS = stringPreferencesKey(RECAP_INSTRUCTIONS_NAME)
        val COMPANION_LANGUAGE = stringPreferencesKey(COMPANION_LANGUAGE_NAME)
    }

    private fun Preferences.volumeKeyMode(): VolumeKeyMode =
        this[Keys.VOLUME_KEY_MODE]?.let { VolumeKeyMode.fromId(it) }
            ?: this[Keys.LEGACY_VOLUME_KEYS]?.let {
                if (it) VolumeKeyMode.ON else VolumeKeyMode.OFF
            }
            ?: VolumeKeyMode.Default

    /** The scope, from the bar an older version stored as a yes or a no. */
    private fun Preferences.libraryScope(): LibraryScope =
        this[Keys.LIBRARY_SCOPE]?.let { LibraryScope.fromId(it) }
            ?: this[Keys.LEGACY_LIBRARY_BOTTOM_BAR]?.let {
                if (it) LibraryScope.DETAILED else LibraryScope.SIMPLE
            }
            ?: LibraryScope.Default

    /**
     * The catalog address whose part-read notice has been put away.
     *
     * Kept apart from [settings] because it is an answer to one message
     * rather than a preference, and kept as an address rather than a
     * flag so a reader who later points Liseur somewhere else is told
     * about that catalog.
     */
    val catalogPartialDismissedFor: Flow<String?> =
        store.data.map { it[Keys.CATALOG_PARTIAL_DISMISSED] }

    suspend fun setCatalogPartialDismissedFor(catalogUrl: String?) {
        store.edit { prefs ->
            if (catalogUrl == null) {
                prefs.remove(Keys.CATALOG_PARTIAL_DISMISSED)
            } else {
                prefs[Keys.CATALOG_PARTIAL_DISMISSED] = catalogUrl
            }
        }
    }

    /**
     * Whether a calibre-web account was dropped because its password
     * arrived from another device and could not be decrypted.
     *
     * Kept apart from [settings] because it is a one-off message rather
     * than a preference: it is raised once and cleared as soon as it has
     * been read, or as soon as an account is connected again.
     */
    val accountLostToRestore: Flow<Boolean> =
        store.data.map { it[Keys.ACCOUNT_LOST] ?: false }

    suspend fun setAccountLostToRestore(lost: Boolean) {
        store.edit { it[Keys.ACCOUNT_LOST] = lost }
    }

    val settings: Flow<AppSettings> = store.data.map { p ->
        AppSettings(
            themeMode = ThemeMode.fromId(p[Keys.THEME_MODE]),
            dynamicColor = p[Keys.DYNAMIC_COLOR] ?: true,
            cardStamp = CardStamp.decode(p[Keys.CARD_STAMP]),
            volumeKeyMode = p.volumeKeyMode(),
            corners = CornerShortcuts(
                Keys.CORNERS.mapValues { ReaderAction.fromId(p[it.value]) }
                    .filterValues { it != ReaderAction.DEFAULT },
                p[Keys.CORNER_SIZE]?.takeIf { it in CornerShortcuts.sizes } ?: CornerShortcuts.DEFAULT_SIZE,
            ),
            tapZones = TapZones.fromId(p[Keys.TAP_ZONES]),
            tapSideWidth = TapSideWidth.sanitize(p[Keys.TAP_SIDE_WIDTH]),
            pinchToResize = p[Keys.PINCH_TO_RESIZE] ?: true,
            edgeBrightness = EdgeBrightness.fromId(p[Keys.EDGE_BRIGHTNESS]),
            readerOrientation = ReaderOrientation.fromId(p[Keys.READER_ORIENTATION]),
            resumeLastBook = p[Keys.RESUME_LAST_BOOK] ?: true,
            keepScreenOn = p[Keys.KEEP_SCREEN_ON] ?: true,
            scrollMode = p[Keys.SCROLL_MODE] ?: false,
            footerTap = p[Keys.FOOTER_TAP]?.let(ReaderAction::forFooter)
                ?: ReaderAction.fromLock(p[Keys.LEGACY_LOCK_FOOTER] ?: true),
            librarySort = LibrarySort.fromId(p[Keys.LIBRARY_SORT]),
            librarySortReversed = p[Keys.LIBRARY_SORT_REVERSED] ?: false,
            libraryFilters = LibraryFilters(
                options = LibraryFilters.parse(p[Keys.LIBRARY_FILTERS]),
                groupBySeries = p[Keys.LIBRARY_GROUP_BY_SERIES] ?: true,
            ),
            libraryLayout = LibraryLayout(
                style = LibraryStyle.fromId(p[Keys.LIBRARY_STYLE]),
                shelfGrouping = ShelfGrouping.fromId(p[Keys.LIBRARY_SHELF_GROUPING]),
                shelfBackdrop = ShelfBackdrop.fromId(p[Keys.LIBRARY_SHELF_BACKDROP]),
                shelfBackdropUri = p[Keys.LIBRARY_SHELF_BACKDROP_URI],
                shelfTone = ShelfTone.fromId(p[Keys.LIBRARY_SHELF_TONE]),
                compactList = p[Keys.LIBRARY_COMPACT_LIST] ?: false,
                compactGrid = p[Keys.LIBRARY_GRID_COMPACT] ?: false,
                scope = p.libraryScope(),
                startOnHome = p[Keys.LIBRARY_START_HOME] ?: true,
                homePulse = p[Keys.LIBRARY_HOME_PULSE] ?: true,
                homeQuote = p[Keys.LIBRARY_HOME_QUOTE] ?: true,
                homeVocabulary = p[Keys.LIBRARY_HOME_VOCABULARY] ?: true,
            ),
            eInkMode = EInkMode.fromId(p[Keys.EINK_MODE]),
            colorEInk = p[Keys.COLOR_EINK] ?: false,
            vendorRefresh = p[Keys.VENDOR_REFRESH] ?: false,
            definitionTarget = DefinitionTarget.fromId(p[Keys.DEFINITION_TARGET]),
            dictionaryLookupEnabled = p[Keys.DICTIONARY_ENABLED] ?: false,
            vocabularyAutoSave = p[Keys.VOCABULARY_AUTO_SAVE] ?: true,
            vocabularySaveContext = p[Keys.VOCABULARY_SAVE_CONTEXT] ?: true,
            vocabularyNewLimit = p[Keys.VOCABULARY_NEW_LIMIT] ?: 20,
            vocabularyReviewLimit = p[Keys.VOCABULARY_REVIEW_LIMIT] ?: 0,
            vocabularyReminders = p[Keys.VOCABULARY_REMINDERS] ?: false,
            dictionaryOnLongPress = p[Keys.DICTIONARY_ON_LONG_PRESS] ?: true,
            dictionaryBaseUrl = p[Keys.DICTIONARY_BASE_URL]?.let(DictionaryUrl::normalise)
                ?: DictionaryUrl.DEFAULT_BASE_URL,
            dictionaryAltLanguage = p[Keys.DICTIONARY_ALT_LANGUAGE]
                ?.takeIf { it == ALT_LANGUAGE_OFF || TranslationLanguages.of(it) == it },
            uploadPolicy = UploadPolicy.fromId(p[Keys.UPLOAD_POLICY]),
            statsRange = StatsRange.fromId(p[Keys.STATS_RANGE]),
            weeklyGoalMinutes = AppSettings.weeklyGoalMinutes(
                p[Keys.WEEKLY_GOAL_MINUTES] ?: AppSettings.DEFAULT_WEEKLY_GOAL_MINUTES,
            ),
            selectionActionLayout = SelectionActionLayout.parse(p[Keys.SELECTION_ACTION_LAYOUT]),
            highlightPalette = HighlightPalette.of(
                offeredNames = p[Keys.HIGHLIGHT_TINTS],
                defaultName = p[Keys.HIGHLIGHT_TINT_DEFAULT],
            ),
            readAloudVoice = p[Keys.READ_ALOUD_VOICE],
            readAloudModel = p[Keys.READ_ALOUD_MODEL],
            readAloudProvider = p[Keys.READ_ALOUD_PROVIDER],
            servers = ServerSettings.servers(p),
            readAloudServer = p[ServerSettings.READ_ALOUD_SERVER],
            readAloudServerStates = ServerSettings.states(p),
            unsettledReadAloudServers = p[ServerSettings.READ_ALOUD_UNSETTLED].orEmpty(),
            readAloudSpeed = p[Keys.READ_ALOUD_SPEED] ?: 1f,
            readAloudFocusMode = p[Keys.READ_ALOUD_FOCUS_MODE] ?: false,
            focusReadingWpm = com.chmouel.liseur.reader.focus.FocusReadingSpeed.of(
                p[Keys.FOCUS_READING_WPM] ?: com.chmouel.liseur.reader.focus.FocusReadingSpeed.DEFAULT_WPM,
            ),
            focusReadingAutoAdvance = p[Keys.FOCUS_READING_AUTO_ADVANCE] ?: false,
            readAloudSentencesPerRequest = (p[Keys.READ_ALOUD_SENTENCES_PER_REQUEST] ?: 1)
                .coerceIn(AppSettings.SENTENCES_PER_REQUEST),
            readAloudContext = p[Keys.READ_ALOUD_CONTEXT] ?: false,
            listeningPlayerSize = PlayerSize.entries.firstOrNull { it.name == p[Keys.LISTENING_PLAYER_SIZE] }
                ?: PlayerSize.Default,
            narrationIntroSeen = p[Keys.NARRATION_INTRO_SEEN] ?: false,
            deviceVoice = p[Keys.READ_ALOUD_DEVICE_VOICE],
            voicePreferences = VoicePreferences.decode(p[Keys.READ_ALOUD_VOICE_PREFERENCES]),
            translationProvider = p[ServerSettings.TRANSLATION_PROVIDER],
            translationServer = p[ServerSettings.TRANSLATION_SERVER],
            translationStates = ServerSettings.translationStates(p),
            translationGeminiModel = p[Keys.TRANSLATION_GEMINI_MODEL],
            translationTarget = p[Keys.TRANSLATION_TARGET],
            translationContext = TranslationContextSize.fromId(p[Keys.TRANSLATION_CONTEXT]),
            translationBookContext = p[Keys.TRANSLATION_BOOK_CONTEXT],
            companionServer = p[ServerSettings.COMPANION_SERVER],
            companionStates = ServerSettings.companionStates(p),
            companionRecaps = p[Keys.COMPANION_RECAPS] ?: false,
            storyAutoOk = p[Keys.STORY_AUTO_OK] ?: false,
            codexEnabled = p[Keys.CODEX_ENABLED] ?: true,
            companionAiHintDismissed = p[Keys.COMPANION_AI_HINT_DISMISSED] ?: false,
            companionProvider = p[Keys.COMPANION_PROVIDER],
            companionGeminiModel = p[Keys.COMPANION_GEMINI_MODEL],
            companionDetail = CompanionDetail.fromId(p[Keys.COMPANION_DETAIL]),
            companionInstructions = p[Keys.RECAP_INSTRUCTIONS].orEmpty().trim().take(MAX_COMPANION_INSTRUCTIONS),
            companionLanguage = normalizeCompanionLanguage(p[Keys.COMPANION_LANGUAGE].orEmpty()),
        )
    }

    suspend fun current(): AppSettings = settings.first()

    /** Stored, user-facing preferences only; account and transient state stay private. */
    suspend fun backupValues(): JSONObject {
        val stored = store.data.first()
        val storedMode = stored[Keys.VOLUME_KEY_MODE]
        val legacyEnabled = stored[Keys.LEGACY_VOLUME_KEYS]
        val storedScope = stored[Keys.LIBRARY_SCOPE]
        val legacyTabs = stored[Keys.LEGACY_LIBRARY_BOTTOM_BAR]
        return stored.backupJson(APP_BACKUP_TYPES.keys).apply {
            remove("lock_footer_on")
            stored[Keys.LEGACY_LOCK_FOOTER]?.let { locked ->
                if (!has("footer_tap")) put("footer_tap", ReaderAction.fromLock(locked).id)
            }
            remove("volume_keys_turn_pages")
            if (storedMode == null && legacyEnabled != null) {
                put(
                    "volume_keys_mode",
                    if (legacyEnabled) VolumeKeyMode.ON.id else VolumeKeyMode.OFF.id,
                )
            }
            remove("library_bottom_bar")
            if (storedScope == null && legacyTabs != null) {
                put(
                    "library_scope",
                    if (legacyTabs) LibraryScope.DETAILED.id else LibraryScope.SIMPLE.id,
                )
            }
        }
    }

    /**
     * Applies validated allowlisted values in one DataStore edit. An
     * archive whose servers do not hold together, alone or with the
     * device's, is rejected with nothing changed; one from before servers
     * were listed has its single server brought into the list.
     */
    suspend fun restoreBackupValues(values: JSONObject, replaceServices: Boolean = false) {
        ServerSettings.validateBackup(values)
        store.edit {
            if (replaceServices) {
                it.asMap().keys.filter { key ->
                    key.name in APP_BACKUP_TYPES && (key.name == ServerSettings.SERVERS_NAME ||
                        key.name.startsWith("read_aloud_") || key.name.startsWith("speech_") ||
                        key.name.startsWith("translation_") || key.name.startsWith("companion_"))
                }.forEach { key -> it.remove(key) }
            }
            values.applyBackupJson(it, APP_BACKUP_TYPES)
            for (key in listOf(Keys.VOCABULARY_NEW_LIMIT, Keys.VOCABULARY_REVIEW_LIMIT)) {
                it[key]?.let { value -> it[key] = value.coerceIn(0, 9999) }
            }
            if (values.has("footer_tap") || values.has("lock_footer_on")) {
                if (!values.has("footer_tap")) {
                    it[Keys.LEGACY_LOCK_FOOTER]?.let { locked ->
                        it[Keys.FOOTER_TAP] = ReaderAction.fromLock(locked).id
                    }
                }
                it.remove(Keys.LEGACY_LOCK_FOOTER)
            }
            if (values.has("volume_keys_mode") || values.has("volume_keys_turn_pages")) {
                if (!values.has("volume_keys_mode")) {
                    it[Keys.VOLUME_KEY_MODE] =
                        if (it[Keys.LEGACY_VOLUME_KEYS] == true) {
                            VolumeKeyMode.ON.id
                        } else {
                            VolumeKeyMode.OFF.id
                        }
                }
                it.remove(Keys.LEGACY_VOLUME_KEYS)
            }
            if (values.has("library_scope") || values.has("library_bottom_bar")) {
                if (!values.has("library_scope")) {
                    it[Keys.LIBRARY_SCOPE] = if (it[Keys.LEGACY_LIBRARY_BOTTOM_BAR] == true) {
                        LibraryScope.DETAILED.id
                    } else {
                        LibraryScope.SIMPLE.id
                    }
                }
                it.remove(Keys.LEGACY_LIBRARY_BOTTOM_BAR)
            }
            ServerSettings.restoreLegacy(it, values, serverName)
            ServerSettings.settleRestore(it, values)
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        store.edit { it[Keys.THEME_MODE] = mode.id }
    }

    suspend fun setStatsRange(range: StatsRange) {
        store.edit { it[Keys.STATS_RANGE] = range.id }
    }

    suspend fun setWeeklyGoalMinutes(minutes: Int) {
        store.edit { it[Keys.WEEKLY_GOAL_MINUTES] = AppSettings.weeklyGoalMinutes(minutes) }
    }

    suspend fun setUploadPolicy(policy: UploadPolicy) {
        store.edit { it[Keys.UPLOAD_POLICY] = policy.id }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        store.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setCardStamp(stamp: CardStamp?) {
        store.edit {
            if (stamp == null) {
                it.remove(Keys.CARD_STAMP)
            } else {
                it[Keys.CARD_STAMP] = CardStamp.clamped(stamp.x, stamp.y, stamp.stampedAt).encode()
            }
        }
    }

    suspend fun setVolumeKeyMode(mode: VolumeKeyMode) {
        store.edit {
            it[Keys.VOLUME_KEY_MODE] = mode.id
            it.remove(Keys.LEGACY_VOLUME_KEYS)
        }
    }

    suspend fun setCorner(corner: PageCorner, action: ReaderAction) {
        store.edit { it[Keys.CORNERS.getValue(corner)] = action.id }
    }

    suspend fun setCornerSize(size: Int) {
        require(size in CornerShortcuts.sizes)
        store.edit { it[Keys.CORNER_SIZE] = size }
    }

    suspend fun resetReaderShortcuts() {
        store.edit { prefs ->
            Keys.CORNERS.values.forEach { prefs[it] = ReaderAction.DEFAULT.id }
            prefs[Keys.CORNER_SIZE] = CornerShortcuts.DEFAULT_SIZE
            prefs[Keys.FOOTER_TAP] = ReaderAction.DISABLED.id
            prefs.remove(Keys.LEGACY_LOCK_FOOTER)
        }
    }

    suspend fun setTapZones(zones: TapZones) {
        store.edit { it[Keys.TAP_ZONES] = zones.id }
    }

    suspend fun setTapSideWidth(percent: Int) {
        store.edit { it[Keys.TAP_SIDE_WIDTH] = TapSideWidth.sanitize(percent) }
    }

    suspend fun setPinchToResize(enabled: Boolean) {
        store.edit { it[Keys.PINCH_TO_RESIZE] = enabled }
    }

    suspend fun setEdgeBrightness(edge: EdgeBrightness) {
        store.edit { it[Keys.EDGE_BRIGHTNESS] = edge.id }
    }

    suspend fun setReaderOrientation(orientation: ReaderOrientation) {
        store.edit { it[Keys.READER_ORIENTATION] = orientation.id }
    }

    suspend fun setResumeLastBook(enabled: Boolean) {
        store.edit { it[Keys.RESUME_LAST_BOOK] = enabled }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        store.edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    }

    suspend fun setScrollMode(enabled: Boolean) {
        store.edit { it[Keys.SCROLL_MODE] = enabled }
    }

    // Only the footer action travels. The bookmark ID belongs to this local book.
    fun pinnedBookmark(bookId: String): Flow<String?> = store.data.map { it[Keys.pinnedBookmark(bookId)] }

    suspend fun toggleBookmarkPin(bookId: String, id: String) {
        val key = Keys.pinnedBookmark(bookId)
        store.edit {
            if (it[key] == id) it.remove(key) else it[key] = id
        }
    }

    suspend fun clearBookmarkPins(bookIds: List<String>) {
        store.edit { values -> bookIds.forEach { values.remove(Keys.pinnedBookmark(it)) } }
    }

    suspend fun clearBookmarkPin(bookId: String, deletedId: String) {
        val key = Keys.pinnedBookmark(bookId)
        store.edit { if (it[key] == deletedId) it.remove(key) }
    }

    suspend fun setFooterTap(action: ReaderAction) {
        store.edit {
            it[Keys.FOOTER_TAP] = action.id
            it.remove(Keys.LEGACY_LOCK_FOOTER)
        }
    }

    suspend fun setLibrarySort(sort: LibrarySort) {
        store.edit { it[Keys.LIBRARY_SORT] = sort.id }
    }

    suspend fun setLibrarySortReversed(reversed: Boolean) {
        store.edit { it[Keys.LIBRARY_SORT_REVERSED] = reversed }
    }

    suspend fun setLibraryStyle(style: LibraryStyle) {
        store.edit { it[Keys.LIBRARY_STYLE] = style.id }
    }

    suspend fun setLibraryLayout(layout: LibraryLayout) {
        store.edit {
            it[Keys.LIBRARY_STYLE] = layout.style.id
            it[Keys.LIBRARY_SHELF_GROUPING] = layout.shelfGrouping.id
            it[Keys.LIBRARY_SHELF_BACKDROP] = layout.shelfBackdrop.id
            if (layout.shelfBackdropUri != null) {
                it[Keys.LIBRARY_SHELF_BACKDROP_URI] = layout.shelfBackdropUri
            } else {
                it.remove(Keys.LIBRARY_SHELF_BACKDROP_URI)
            }
            it[Keys.LIBRARY_SHELF_TONE] = layout.shelfTone.id
            it[Keys.LIBRARY_COMPACT_LIST] = layout.compactList
            it[Keys.LIBRARY_GRID_COMPACT] = layout.compactGrid
            it[Keys.LIBRARY_SCOPE] = layout.scope.id
            it.remove(Keys.LEGACY_LIBRARY_BOTTOM_BAR)
            it[Keys.LIBRARY_START_HOME] = layout.startOnHome
            it[Keys.LIBRARY_HOME_PULSE] = layout.homePulse
            it[Keys.LIBRARY_HOME_QUOTE] = layout.homeQuote
            it[Keys.LIBRARY_HOME_VOCABULARY] = layout.homeVocabulary
        }
    }

    /**
     * Changes the filters from whatever is stored at the moment of the
     * write.
     *
     * A read of [current] followed by a write would be two steps, and
     * every checkbox in the filter menu is one tap away from the next:
     * two taps in quick succession would both read the selection as it
     * was before either, and the second write would drop the first
     * option. A menu whose boxes are meant to be ticked together cannot
     * afford to behave as single-select under a fast hand.
     *
     * DataStore serialises `edit`, so doing the reading inside it is
     * what makes the whole change atomic.
     */
    suspend fun editLibraryFilters(edit: (LibraryFilters) -> LibraryFilters) {
        store.edit { p ->
            val filters = edit(
                LibraryFilters(
                    options = LibraryFilters.parse(p[Keys.LIBRARY_FILTERS]),
                    groupBySeries = p[Keys.LIBRARY_GROUP_BY_SERIES] ?: true,
                ),
            )
            p[Keys.LIBRARY_FILTERS] = filters.serialise()
            p[Keys.LIBRARY_GROUP_BY_SERIES] = filters.groupBySeries
        }
    }

    suspend fun setEInkMode(mode: EInkMode) {
        store.edit { it[Keys.EINK_MODE] = mode.id }
    }

    suspend fun setColorEInk(enabled: Boolean) {
        store.edit { it[Keys.COLOR_EINK] = enabled }
    }

    suspend fun setVendorRefresh(enabled: Boolean) {
        store.edit { it[Keys.VENDOR_REFRESH] = enabled }
    }

    suspend fun setDefinitionTarget(target: DefinitionTarget) {
        store.edit { it[Keys.DEFINITION_TARGET] = target.id }
    }

    suspend fun setVocabularyAutoSave(enabled: Boolean) {
        store.edit { it[Keys.VOCABULARY_AUTO_SAVE] = enabled }
    }

    suspend fun setVocabularySaveContext(enabled: Boolean) {
        store.edit { it[Keys.VOCABULARY_SAVE_CONTEXT] = enabled }
    }

    suspend fun setVocabularyReminders(enabled: Boolean) {
        store.edit { it[Keys.VOCABULARY_REMINDERS] = enabled }
    }

    suspend fun setVocabularyLimits(newWords: Int, reviews: Int) {
        store.edit {
            it[Keys.VOCABULARY_NEW_LIMIT] = newWords.coerceIn(0, 9999)
            it[Keys.VOCABULARY_REVIEW_LIMIT] = reviews.coerceIn(0, 9999)
        }
    }

    suspend fun setDictionaryOnLongPress(enabled: Boolean) {
        store.edit { it[Keys.DICTIONARY_ON_LONG_PRESS] = enabled }
    }

    suspend fun setDictionaryLookupEnabled(enabled: Boolean) {
        store.edit { it[Keys.DICTIONARY_ENABLED] = enabled }
    }

    /**
     * Stores the dictionary site, normalised. Anything that cannot be a
     * URL puts the default back rather than leaving the reader with a
     * dictionary that silently never answers.
     */
    suspend fun setDictionaryBaseUrl(url: String) {
        val normalised = DictionaryUrl.normalise(url) ?: DictionaryUrl.DEFAULT_BASE_URL
        store.edit { it[Keys.DICTIONARY_BASE_URL] = normalised }
    }

    /** Stores the language the definition card lists translations in: a tag, [ALT_LANGUAGE_OFF], or null for automatic. */
    suspend fun setDictionaryAltLanguage(tag: String?) = setOrRemove(Keys.DICTIONARY_ALT_LANGUAGE, tag.orEmpty())

    /**
     * Offers [tint] when it was not offered, and stops offering it when
     * it was.
     *
     * The toggle happens inside the edit, against the set that is
     * actually stored, as `editLibraryFilters` does: two swatches tapped
     * faster than DataStore writes would otherwise both be worked out
     * from the same stale set, and the second would undo the first.
     *
     * The empty set is a legal answer, and a different one from never
     * having chosen: the bar then offers a plain Highlight in the
     * default colour instead of chips. Only names this build knows are
     * written, so nothing can be stored that has no swatch to untick it
     * with.
     */
    suspend fun toggleHighlightTint(tint: HighlightTint) {
        store.edit { p ->
            val next = HighlightPalette.of(p[Keys.HIGHLIGHT_TINTS], null).toggled(tint)
            p[Keys.HIGHLIGHT_TINTS] = next.offered.map { it.name }.toSet()
        }
    }

    suspend fun setSelectionActionLayout(layout: SelectionActionLayout) {
        updateSelectionActionLayout { layout }
    }

    suspend fun updateSelectionActionLayout(change: (SelectionActionLayout) -> SelectionActionLayout) {
        store.edit { p ->
            val current = SelectionActionLayout.parse(p[Keys.SELECTION_ACTION_LAYOUT])
            p[Keys.SELECTION_ACTION_LAYOUT] = SelectionActionLayout.parse(change(current).serialize()).serialize()
        }
    }

    suspend fun setHighlightDefaultTint(tint: HighlightTint) {
        store.edit { it[Keys.HIGHLIGHT_TINT_DEFAULT] = tint.name }
    }

    suspend fun setReadAloudVoice(name: String) {
        store.edit { it[Keys.READ_ALOUD_VOICE] = name }
    }

    /** Saves the Gemini speech model; blank goes back to the default. */
    suspend fun setReadAloudModel(name: String) {
        store.edit { if (name.isBlank()) it.remove(Keys.READ_ALOUD_MODEL) else it[Keys.READ_ALOUD_MODEL] = name }
    }

    suspend fun setReadAloudProvider(id: String) {
        store.edit { it[Keys.READ_ALOUD_PROVIDER] = id }
    }

    /**
     * Lists a new server named [name] at [url], with its read-aloud model
     * and voice still to be chosen from its lists.
     */
    suspend fun addServer(name: String, url: String): ServerChange {
        val trimmed = url.trim()
        val id = ServerConnection.idOf(trimmed) ?: return ServerChange.Invalid
        var change: ServerChange = ServerChange.Unreadable
        store.edit { p ->
            val edit = ServerEdit.of(p) ?: return@edit
            edit.servers.firstOrNull { it.id == id }?.let {
                change = ServerChange.Duplicate(it.name)
                return@edit
            }
            edit.servers += ServerConnection(id, name.trim().ifEmpty { defaultServerName(trimmed) }, trimmed)
            edit.unsettled += id
            edit.save()
            change = ServerChange.Saved(id)
        }
        return change
    }

    /**
     * Renames the server [id] and moves it to [url]. A new address is a new
     * id: every reference to the old one moves with it in the same write,
     * and its read-aloud model and voice are to be chosen again from the
     * new server's lists.
     */
    suspend fun updateServer(id: String, name: String, url: String): ServerChange {
        val trimmed = url.trim()
        val newId = ServerConnection.idOf(trimmed) ?: return ServerChange.Invalid
        var change: ServerChange = ServerChange.Unreadable
        store.edit { p ->
            val edit = ServerEdit.of(p) ?: return@edit
            val index = edit.servers.indexOfFirst { it.id == id }
            if (index < 0) {
                change = ServerChange.Invalid
                return@edit
            }
            if (newId != id) {
                edit.servers.firstOrNull { it.id == newId }?.let {
                    change = ServerChange.Duplicate(it.name)
                    return@edit
                }
            }
            edit.servers[index] = ServerConnection(newId, name.trim().ifEmpty { edit.servers[index].name }, trimmed)
            if (newId != id) {
                edit.move(id, newId)
                val preferences = VoicePreferences.decode(p[ServerSettings.VOICE_PREFERENCES])
                if (preferences.any { it.ownedBy(id) }) {
                    p[ServerSettings.VOICE_PREFERENCES] = VoicePreferences.encode(
                        preferences.map { if (it.ownedBy(id)) it.copy(context = newId) else it },
                    )
                }
            }
            edit.save()
            change = ServerChange.Saved(newId)
        }
        return change
    }

    /**
     * Forgets the server [id] and each feature's state on it; read aloud
     * and translation go back to the device when they used it. False when
     * nothing was deleted.
     */
    suspend fun deleteServer(id: String): Boolean {
        var deleted = false
        store.edit { p ->
            val edit = ServerEdit.of(p) ?: return@edit
            if (!edit.forget(id)) return@edit
            val preferences = VoicePreferences.decode(p[ServerSettings.VOICE_PREFERENCES])
            if (preferences.any { it.ownedBy(id) }) {
                p[ServerSettings.VOICE_PREFERENCES] = VoicePreferences.encode(preferences.filterNot { it.ownedBy(id) })
            }
            edit.save()
            deleted = true
        }
        return deleted
    }

    /** Has read aloud use the listed server [id]; false when it is not listed. */
    suspend fun selectReadAloudServer(id: String): Boolean {
        var selected = false
        store.edit { p ->
            if (ServerSettings.servers(p).readable?.any { it.id == id } != true) return@edit
            p[Keys.READ_ALOUD_PROVIDER] = ServerSettings.SERVER_PROVIDER
            p[ServerSettings.READ_ALOUD_SERVER] = id
            selected = true
        }
        return selected
    }

    /** Has translation use the device's own translator, or Gemini; see [selectTranslationServer] for a server. */
    suspend fun setTranslationProvider(id: String) {
        store.edit { it[ServerSettings.TRANSLATION_PROVIDER] = id }
    }

    /** Has translation use the listed server [id]; false when it is not listed. */
    suspend fun selectTranslationServer(id: String): Boolean {
        var selected = false
        store.edit { p ->
            if (ServerSettings.servers(p).readable?.any { it.id == id } != true) return@edit
            p[ServerSettings.TRANSLATION_PROVIDER] = ServerSettings.SERVER_PROVIDER
            p[ServerSettings.TRANSLATION_SERVER] = id
            selected = true
        }
        return selected
    }

    /** Stores translation's model on the server at [url], if it is still listed there; blank forgets it. */
    suspend fun setTranslationServerModel(url: String, model: String) {
        val id = ServerConnection.idOf(url) ?: return
        val trimmed = model.trim()
        store.edit { p ->
            val edit = ServerEdit.of(p) ?: return@edit
            if (edit.servers.none { it.id == id && it.url == url }) return@edit
            val previous = edit.translationStates[id] ?: ServerTranslationState()
            val model = trimmed.ifEmpty { null }
            // What was learnt of a model goes with it.
            val state = if (model == previous.model) previous else previous.copy(model = model, noTemperature = false)
            if (state.isEmpty) edit.translationStates.remove(id) else edit.translationStates[id] = state
            edit.save()
        }
    }

    /**
     * Changes how translation asks the server at [url], if it is still
     * listed there. What [change] returns is kept within bounds; a value
     * out of them, or blank, goes back to the default.
     */
    suspend fun editTranslationServer(url: String, change: (ServerTranslationState) -> ServerTranslationState) {
        val id = ServerConnection.idOf(url) ?: return
        store.edit { p ->
            val edit = ServerEdit.of(p) ?: return@edit
            if (edit.servers.none { it.id == id && it.url == url }) return@edit
            val previous = edit.translationStates[id] ?: ServerTranslationState()
            val changed = change(previous)
            val temperature = changed.temperature?.let(ServerTranslationState::temperature)?.takeIf { it != 0.0 }
            // What was learnt of a model goes with it, and a new temperature is tried once.
            val learnt = changed.noTemperature && changed.model == previous.model && temperature == previous.temperature
            val state = changed.copy(
                temperature = temperature,
                noTemperature = learnt,
                instructions = changed.instructions?.trim()?.take(ServerTranslationState.MAX_INSTRUCTIONS)?.ifEmpty { null },
                maxTokens = changed.maxTokens?.takeIf { it in ServerTranslationState.MAX_TOKENS },
                keepAlive = changed.keepAlive?.trim()?.takeIf(ServerTranslationState::validKeepAlive),
            )
            if (state.isEmpty) edit.translationStates.remove(id) else edit.translationStates[id] = state
            edit.save()
        }
    }

    /** Has the reading companion use the listed server [id], over any other service; false when it is not listed. */
    suspend fun selectCompanionServer(id: String): Boolean {
        var selected = false
        store.edit { p ->
            if (ServerSettings.servers(p).readable?.any { it.id == id } != true) return@edit
            p[ServerSettings.COMPANION_SERVER] = id
            p.remove(Keys.COMPANION_PROVIDER)
            selected = true
        }
        return selected
    }

    /**
     * Stores character profiles' model on the server at [url], if it is
     * still listed there; blank forgets it. [noTemperature] records that
     * the model refused a temperature, and is forgotten with the model.
     */
    suspend fun setCompanionServerModel(url: String, model: String, noTemperature: Boolean = false) {
        val id = ServerConnection.idOf(url) ?: return
        val trimmed = model.trim().ifEmpty { null }
        store.edit { p ->
            val edit = ServerEdit.of(p) ?: return@edit
            if (edit.servers.none { it.id == id && it.url == url }) return@edit
            val previous = edit.companionStates[id] ?: ServerCompanionState()
            val state = ServerCompanionState(
                model = trimmed,
                noTemperature = trimmed != null && (noTemperature || (trimmed == previous.model && previous.noTemperature)),
            )
            if (state.isEmpty) edit.companionStates.remove(id) else edit.companionStates[id] = state
            edit.save()
        }
    }

    suspend fun setCodexEnabled(enabled: Boolean) {
        store.edit { it[Keys.CODEX_ENABLED] = enabled }
    }

    /** Turns background chapter recaps for character profiles on or off. */
    suspend fun setCompanionRecaps(enabled: Boolean) {
        store.edit { it[Keys.COMPANION_RECAPS] = enabled }
    }

    suspend fun setCompanionInstructions(text: String) =
        setOrRemove(Keys.RECAP_INSTRUCTIONS, text.trim().take(MAX_COMPANION_INSTRUCTIONS))

    /** Sets the language companion answers are written in; "" keeps the book's. */
    suspend fun setCompanionLanguage(value: String) =
        setOrRemove(Keys.COMPANION_LANGUAGE, normalizeCompanionLanguage(value))

    suspend fun setCompanionDetail(detail: CompanionDetail) {
        store.edit { it[Keys.COMPANION_DETAIL] = detail.id }
    }

    /** Records whether Story may send earlier chapters on its own. */
    suspend fun dismissCompanionAiHint() {
        store.edit { it[Keys.COMPANION_AI_HINT_DISMISSED] = true }
    }

    suspend fun setStoryAutoOk(allowed: Boolean) {
        store.edit { it[Keys.STORY_AUTO_OK] = allowed }
    }

    /** Has the reading companion ask the service [id]; see [selectCompanionServer] for a server. */
    suspend fun setCompanionProvider(id: String) {
        store.edit { it[Keys.COMPANION_PROVIDER] = id }
    }

    /**
     * Has the companion use the service [id], storing [model] as its
     * Gemini model when the service is newly chosen and none was ever
     * stored. Someone already on it keeps the default they had.
     */
    suspend fun chooseCompanionGemini(id: String, model: String) {
        store.edit {
            if (it[Keys.COMPANION_PROVIDER] != id && it[Keys.COMPANION_GEMINI_MODEL].isNullOrBlank()) {
                it[Keys.COMPANION_GEMINI_MODEL] = model
            }
            it[Keys.COMPANION_PROVIDER] = id
        }
    }

    /**
     * Chooses [id] for the reading companion and for reading aloud when a
     * Gemini key is saved and no AI server is listed yet, unless the
     * reader already picked a provider for that feature. Stores
     * [companionModel] as the companion's Gemini model when none was ever
     * stored.
     */
    suspend fun adoptGeminiDefaults(id: String, companionModel: String) {
        store.edit {
            val servers = ServerSettings.servers(it).readable ?: return@edit
            if (servers.isNotEmpty()) return@edit
            if (it[Keys.COMPANION_PROVIDER] == null && it[ServerSettings.COMPANION_SERVER] == null) {
                if (it[Keys.COMPANION_GEMINI_MODEL].isNullOrBlank()) {
                    it[Keys.COMPANION_GEMINI_MODEL] = companionModel
                }
                it[Keys.COMPANION_PROVIDER] = id
            }
            if (it[Keys.READ_ALOUD_PROVIDER] == null && it[ServerSettings.READ_ALOUD_SERVER] == null) {
                it[Keys.READ_ALOUD_PROVIDER] = id
            }
        }
    }

    /** Stores the Gemini model the reading companion uses; blank goes back to the default. */
    suspend fun setCompanionGeminiModel(name: String) = setOrRemove(Keys.COMPANION_GEMINI_MODEL, name)

    /** Stores the Gemini model translation uses; blank goes back to the default. */
    suspend fun setTranslationGeminiModel(name: String) = setOrRemove(Keys.TRANSLATION_GEMINI_MODEL, name)

    /** Stores the language passages are translated into; null follows the app's language again. */
    suspend fun setTranslationTarget(tag: String?) = setOrRemove(Keys.TRANSLATION_TARGET, tag.orEmpty())

    /** Stores how much earlier text goes with each sentence of a translated page. */
    suspend fun setTranslationContext(size: TranslationContextSize) {
        store.edit { it[Keys.TRANSLATION_CONTEXT] = size.id }
    }

    /** Stores what an AI translator is told about the book; null goes back to the default, empty tells it nothing. */
    suspend fun setTranslationBookContext(template: String?) {
        store.edit { p ->
            if (template == null) p.remove(Keys.TRANSLATION_BOOK_CONTEXT) else p[Keys.TRANSLATION_BOOK_CONTEXT] = template.trim()
        }
    }

    /** Changes read aloud's state on the server at [url], if it is still listed there. */
    private suspend fun editSpeechServer(url: String, change: (ServerSpeechState) -> ServerSpeechState) {
        val id = ServerConnection.idOf(url) ?: return
        store.edit { p ->
            val edit = ServerEdit.of(p) ?: return@edit
            if (edit.servers.none { it.id == id && it.url == url }) return@edit
            edit.states[id] = change(edit.states[id] ?: ServerSpeechState())
            edit.save()
        }
    }

    /** Clears the mark left by [addServer] or [updateServer] on the server at [url]. */
    suspend fun settleSpeechServer(url: String) {
        val id = ServerConnection.idOf(url) ?: return
        store.edit { p ->
            val edit = ServerEdit.of(p) ?: return@edit
            if (edit.servers.none { it.id == id && it.url == url }) return@edit
            if (edit.unsettled.remove(id)) edit.save()
        }
    }

    /** Stores the voice read aloud asks of the server at [url], or forgets it when [name] is blank. */
    suspend fun setSpeechServerVoice(url: String, name: String) =
        editSpeechServer(url) { it.copy(voice = name.trim().ifEmpty { null }) }

    /** Stores the device's voice, or goes back to the engine's default when [name] is blank. */
    suspend fun setDeviceVoice(name: String) = setOrRemove(Keys.READ_ALOUD_DEVICE_VOICE, name)

    /**
     * Stores read aloud's model and voice on the server at [url] in one
     * write, so nothing ever reads the new model with the old model's voice.
     */
    suspend fun setSpeechServerModelAndVoice(url: String, model: String, voice: String) =
        editSpeechServer(url) { it.copy(model = model.trim().ifEmpty { null }, voice = voice.trim().ifEmpty { null }) }

    /** Stores the server's voices to offer, or offers them all again when [names] is empty. */
    suspend fun setSpeechServerVoices(url: String, names: Set<String>) =
        editSpeechServer(url) { it.copy(voices = names) }

    /**
     * One write of a read-aloud voice: what [block] reads is what is
     * stored when it runs, and what it sets is saved together, or not at
     * all when it returns false. Returns what [block] returned.
     */
    suspend fun editReadAloudVoice(block: ReadAloudVoiceEdit.() -> Boolean): Boolean {
        var saved = false
        store.edit { p ->
            val edit = ReadAloudVoiceEdit(p)
            saved = edit.block()
            if (saved) edit.apply()
        }
        return saved
    }

    /** The stored read-aloud values a voice write checks, and the changes it makes. */
    class ReadAloudVoiceEdit internal constructor(private val p: MutablePreferences) {
        val geminiModel: String? get() = p[Keys.READ_ALOUD_MODEL]
        private val server: ServerConnection? = ServerSettings.readAloudServer(p)
        val serverUrl: String? get() = server?.url
        val serverModel: String? get() = server?.let { ServerSettings.states(p)[it.id]?.model }

        private val changes = mutableListOf<(MutablePreferences) -> Unit>()

        fun setGeminiVoice(name: String) = set(Keys.READ_ALOUD_VOICE, name)

        fun setServerVoice(name: String) {
            val id = server?.id ?: return
            val trimmed = name.trim().ifEmpty { null }
            changes += { p ->
                ServerEdit.of(p)?.let { edit ->
                    edit.states[id] = (edit.states[id] ?: ServerSpeechState()).copy(voice = trimmed)
                    edit.save()
                }
            }
        }

        fun setDeviceVoice(name: String) = set(Keys.READ_ALOUD_DEVICE_VOICE, name)

        /** Remembers [preference] for its language, keeping every other language's. */
        fun remember(preference: VoicePreference) {
            changes += { p ->
                val stored = VoicePreferences.decode(p[Keys.READ_ALOUD_VOICE_PREFERENCES])
                p[Keys.READ_ALOUD_VOICE_PREFERENCES] = VoicePreferences.encode(VoicePreferences.with(stored, preference))
            }
        }

        private fun set(key: Preferences.Key<String>, value: String) {
            val trimmed = value.trim()
            changes += { p -> if (trimmed.isEmpty()) p.remove(key) else p[key] = trimmed }
        }

        internal fun apply() = changes.forEach { it(p) }
    }

    suspend fun setReadAloudSpeed(speed: Float) {
        store.edit { it[Keys.READ_ALOUD_SPEED] = speed }
    }

    suspend fun setListeningPlayerSize(size: PlayerSize) {
        store.edit { it[Keys.LISTENING_PLAYER_SIZE] = size.name }
    }

    suspend fun setNarrationIntroSeen() {
        store.edit { it[Keys.NARRATION_INTRO_SEEN] = true }
    }

    suspend fun setReadAloudFocusMode(enabled: Boolean) {
        store.edit { it[Keys.READ_ALOUD_FOCUS_MODE] = enabled }
    }

    suspend fun setFocusReadingWpm(wpm: Int) {
        store.edit { it[Keys.FOCUS_READING_WPM] = com.chmouel.liseur.reader.focus.FocusReadingSpeed.of(wpm) }
    }

    suspend fun setFocusReadingAutoAdvance(enabled: Boolean) {
        store.edit { it[Keys.FOCUS_READING_AUTO_ADVANCE] = enabled }
    }

    suspend fun setReadAloudSentencesPerRequest(count: Int) {
        store.edit { it[Keys.READ_ALOUD_SENTENCES_PER_REQUEST] = count.coerceIn(AppSettings.SENTENCES_PER_REQUEST) }
    }

    /** Turns sending book facts and earlier sentences to supported speech services on or off. */
    suspend fun setReadAloudContext(enabled: Boolean) {
        store.edit { it[Keys.READ_ALOUD_CONTEXT] = enabled }
    }

    private fun normalizeCompanionLanguage(tag: String): String {
        val trimmed = tag.trim()
        return when (trimmed) {
            "", COMPANION_LANGUAGE_APP -> trimmed
            else -> TranslationLanguages.of(trimmed).orEmpty()
        }
    }

    private suspend fun setOrRemove(key: Preferences.Key<String>, value: String) {
        val trimmed = value.trim()
        store.edit { p -> if (trimmed.isEmpty()) p.remove(key) else p[key] = trimmed }
    }

    /**
     * The offered set exactly as stored, with null for a reader who
     * never chose one.
     *
     * [AppSettings.highlightPalette] cannot answer this: it resolves an
     * absent set to the default, so through it a reader who never
     * chose looks identical to one who chose exactly that.
     * The settings backup has to tell them apart, or "never chose" is
     * stored as a choice and comes back as one on a restore.
     */
    suspend fun offeredHighlightTintNames(): Set<String>? =
        store.data.first()[Keys.HIGHLIGHT_TINTS]

    /**
     * Replaces the offered set outright, or clears it when [names] is
     * null so the reader counts as never having chosen.
     *
     * Unlike [toggleHighlightTint] this says where to end up rather than
     * which swatch was tapped, which is what an incoming palette is:
     * toggling its way there would publish every set on the route, and
     * one of those is the empty set, which is its own answer rather than
     * a step towards another.
     */
    suspend fun setOfferedHighlightTints(names: Set<String>?) {
        store.edit { p ->
            if (names == null) p.remove(Keys.HIGHLIGHT_TINTS) else p[Keys.HIGHLIGHT_TINTS] = names
        }
    }
}

internal val APP_BACKUP_TYPES = mapOf(
    "theme_mode" to BackupValueType.STRING, "dynamic_color" to BackupValueType.BOOLEAN,
    "volume_keys_turn_pages" to BackupValueType.BOOLEAN, "volume_keys_mode" to BackupValueType.STRING,
    "corner_size" to BackupValueType.INT,
    "tap_zones" to BackupValueType.STRING, "tap_side_width" to BackupValueType.INT,
    "pinch_to_resize" to BackupValueType.BOOLEAN, "edge_brightness" to BackupValueType.STRING,
    "reader_orientation" to BackupValueType.STRING, "resume_last_book" to BackupValueType.BOOLEAN,
    "keep_screen_on" to BackupValueType.BOOLEAN, "scroll_mode" to BackupValueType.BOOLEAN,
    "library_sort" to BackupValueType.STRING, "library_sort_reversed" to BackupValueType.BOOLEAN,
    "library_filters" to BackupValueType.STRING, "library_group_by_series" to BackupValueType.BOOLEAN,
    "library_style" to BackupValueType.STRING, "library_shelf_grouping" to BackupValueType.STRING,
    "library_shelf_backdrop" to BackupValueType.STRING, "library_shelf_tone" to BackupValueType.STRING,
    "library_compact_list" to BackupValueType.BOOLEAN,
    "library_grid_compact" to BackupValueType.BOOLEAN,
    "library_start_home" to BackupValueType.BOOLEAN,
    "library_home_pulse" to BackupValueType.BOOLEAN,
    "library_home_quote" to BackupValueType.BOOLEAN,
    "library_home_vocabulary" to BackupValueType.BOOLEAN,
    "library_scope" to BackupValueType.STRING,
    "library_bottom_bar" to BackupValueType.BOOLEAN,
    "eink_mode" to BackupValueType.STRING, "color_eink" to BackupValueType.BOOLEAN,
    "vendor_refresh" to BackupValueType.BOOLEAN, "definition_target" to BackupValueType.STRING,
    "dictionary_on_long_press" to BackupValueType.BOOLEAN,
    "dictionary_lookup_enabled" to BackupValueType.BOOLEAN, "dictionary_base_url" to BackupValueType.STRING,
    DICTIONARY_ALT_LANGUAGE_NAME to BackupValueType.STRING,
    "vocabulary_auto_save" to BackupValueType.BOOLEAN, "vocabulary_save_context" to BackupValueType.BOOLEAN,
    "vocabulary_new_limit" to BackupValueType.INT, "vocabulary_review_limit" to BackupValueType.INT,
    "upload_policy" to BackupValueType.STRING, "stats_range" to BackupValueType.STRING,
    "weekly_goal_minutes" to BackupValueType.INT,
    "highlight_tints_offered" to BackupValueType.STRING_SET,
    "lock_footer_on" to BackupValueType.BOOLEAN, "footer_tap" to BackupValueType.STRING,
    "highlight_tint_default" to BackupValueType.STRING,
    "selection_action_layout" to BackupValueType.STRING,
    "read_aloud_voice" to BackupValueType.STRING, "read_aloud_model" to BackupValueType.STRING,
    "read_aloud_provider" to BackupValueType.STRING,
    ServerSettings.SERVERS_NAME to BackupValueType.STRING,
    ServerSettings.READ_ALOUD_SERVER_NAME to BackupValueType.STRING,
    ServerSettings.READ_ALOUD_STATE_NAME to BackupValueType.STRING,
    "read_aloud_speed" to BackupValueType.FLOAT,
    "read_aloud_focus_mode" to BackupValueType.BOOLEAN,
    "focus_reading_wpm" to BackupValueType.INT,
    "focus_reading_auto_advance" to BackupValueType.BOOLEAN,
    "read_aloud_sentences_per_request" to BackupValueType.INT,
    READ_ALOUD_CONTEXT_NAME to BackupValueType.BOOLEAN,
    "read_aloud_device_voice" to BackupValueType.STRING,
    "read_aloud_voice_preferences" to BackupValueType.STRING,
    ServerSettings.TRANSLATION_PROVIDER_NAME to BackupValueType.STRING,
    ServerSettings.TRANSLATION_SERVER_NAME to BackupValueType.STRING,
    ServerSettings.TRANSLATION_STATE_NAME to BackupValueType.STRING,
    TRANSLATION_GEMINI_MODEL_NAME to BackupValueType.STRING,
    TRANSLATION_TARGET_NAME to BackupValueType.STRING,
    TRANSLATION_CONTEXT_NAME to BackupValueType.STRING,
    TRANSLATION_BOOK_CONTEXT_NAME to BackupValueType.STRING,
    ServerSettings.COMPANION_SERVER_NAME to BackupValueType.STRING,
    ServerSettings.COMPANION_STATE_NAME to BackupValueType.STRING,
    CODEX_ENABLED_NAME to BackupValueType.BOOLEAN,
    COMPANION_RECAPS_NAME to BackupValueType.BOOLEAN,
    STORY_AUTO_OK_NAME to BackupValueType.BOOLEAN,
    COMPANION_PROVIDER_NAME to BackupValueType.STRING,
    COMPANION_GEMINI_MODEL_NAME to BackupValueType.STRING,
    COMPANION_DETAIL_NAME to BackupValueType.STRING,
    RECAP_INSTRUCTIONS_NAME to BackupValueType.STRING,
    COMPANION_LANGUAGE_NAME to BackupValueType.STRING,
) + PageCorner.entries.associate { it.key to BackupValueType.STRING }

private const val DICTIONARY_ALT_LANGUAGE_NAME = "dictionary_alt_language"
private const val READ_ALOUD_CONTEXT_NAME = "read_aloud_context"
private const val TRANSLATION_GEMINI_MODEL_NAME = "translation_gemini_model"
private const val TRANSLATION_TARGET_NAME = "translation_target"
private const val TRANSLATION_CONTEXT_NAME = "translation_context"
private const val TRANSLATION_BOOK_CONTEXT_NAME = "translation_book_context"
private const val CODEX_ENABLED_NAME = "codex_enabled"
private const val COMPANION_RECAPS_NAME = "companion_recaps"
private const val STORY_AUTO_OK_NAME = "story_auto_ok"
private const val COMPANION_PROVIDER_NAME = "companion_provider"
private const val COMPANION_GEMINI_MODEL_NAME = "companion_gemini_model"
private const val COMPANION_DETAIL_NAME = "companion_detail"
private const val RECAP_INSTRUCTIONS_NAME = "recap_instructions"
private const val COMPANION_LANGUAGE_NAME = "companion_language"
