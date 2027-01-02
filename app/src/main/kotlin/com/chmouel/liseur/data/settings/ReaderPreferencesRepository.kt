package com.chmouel.liseur.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private val Context.readerPrefsStore: DataStore<Preferences> by preferencesDataStore(
    name = "reader_preferences",
)

internal val READER_BACKUP_TYPES = mapOf(
    "font" to BackupValueType.STRING, "font_size" to BackupValueType.DOUBLE,
    "theme" to BackupValueType.STRING, "custom_theme" to BackupValueType.STRING,
    "light_theme" to BackupValueType.STRING, "dark_theme" to BackupValueType.STRING,
    "auto_night_mode" to BackupValueType.BOOLEAN,
    "night_start_minutes" to BackupValueType.INT, "night_end_minutes" to BackupValueType.INT,
    "custom_accent" to BackupValueType.STRING,
    "line_height" to BackupValueType.DOUBLE,
    "page_margins" to BackupValueType.DOUBLE, "top_margin" to BackupValueType.DOUBLE,
    "bottom_margin" to BackupValueType.DOUBLE, "sync_vertical_margins" to BackupValueType.BOOLEAN,
    "brightness" to BackupValueType.FLOAT,
    "dark_brightness" to BackupValueType.STRING,
    "night_brightness" to BackupValueType.STRING,
    "brightness_timeout" to BackupValueType.STRING,
    "dim_images_in_dark" to BackupValueType.BOOLEAN,
    "page_turn_style" to BackupValueType.STRING, "page_turn_animation" to BackupValueType.BOOLEAN,
    "footer_mode" to BackupValueType.STRING, "footer_left" to BackupValueType.STRING,
    "footer_right" to BackupValueType.STRING, "column_mode" to BackupValueType.STRING,
    "auto_scroll_speed" to BackupValueType.FLOAT, "text_align" to BackupValueType.STRING,
    "font_weight" to BackupValueType.STRING, "hyphens" to BackupValueType.BOOLEAN,
    "letter_spacing" to BackupValueType.DOUBLE, "word_spacing" to BackupValueType.DOUBLE,
    "paragraph_spacing" to BackupValueType.DOUBLE,
)

/**
 * Persists the reading preferences (font, size, theme, brightness…).
 *
 * Takes the store rather than a [Context] so the round trip can be
 * tested against a real one on a temporary file, without an emulator;
 * `ReadingPaceRepository` is the same shape for the same reason.
 */
class ReaderPreferencesRepository(
    private val store: DataStore<Preferences>,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    constructor(context: Context) : this(context.readerPrefsStore)

    suspend fun backupValues(): JSONObject {
        val stored = store.data.first()
        val values = stored.backupJson(READER_BACKUP_TYPES.keys - "page_turn_animation")
        stored[Keys.FONT_WEIGHT]?.takeIf(ReaderFontWeight::isValidStoredString)?.let {
            values.put("font_weight", ReaderFontWeight.toStoredString(ReaderFontWeight.fromStoredString(it)))
        }
        val style = stored[Keys.PAGE_TURN_STYLE]
        val legacyAnimation = stored[Keys.LEGACY_PAGE_TURN_ANIMATION]
        if (style != null || legacyAnimation != null) {
            values.put("page_turn_style", pageTurnStyleFrom(style, legacyAnimation).id)
        }
        return values
    }

    suspend fun restoreBackupValues(values: JSONObject) {
        // The complete payload is checked before the edit so malformed input cannot
        // leave half of a preference store restored.
        values.validateBackupJson(READER_BACKUP_TYPES)
        store.edit {
            values.applyBackupJson(it, READER_BACKUP_TYPES)
            if (values.has("font_weight")) {
                val weight = ReaderFontWeight.fromStoredString(values.getString("font_weight"))
                it[Keys.FONT_WEIGHT] = ReaderFontWeight.toStoredString(weight)
            }
            if (!values.has("page_turn_style") && values.has("page_turn_animation")) {
                it[Keys.PAGE_TURN_STYLE] = pageTurnStyleFrom(null, values.getBoolean("page_turn_animation")).id
            }
            it.remove(Keys.BRIGHTNESS_UPDATED_AT)
            it.remove(Keys.DARK_BRIGHTNESS_UPDATED_AT)
            it.remove(Keys.NIGHT_BRIGHTNESS_UPDATED_AT)
            val restoredTimeout = BrightnessTimeout.fromId(it[Keys.BRIGHTNESS_TIMEOUT])
            if (restoredTimeout.durationMs != null) {
                seedActiveBrightnessTimestamps(it, clock())
            }
        }
    }

    private object Keys {
        val FONT = stringPreferencesKey("font")
        val FONT_SIZE = doublePreferencesKey("font_size")
        val THEME = stringPreferencesKey("theme")
        val CUSTOM_THEME = stringPreferencesKey("custom_theme")
        val LIGHT_THEME = stringPreferencesKey("light_theme")
        val DARK_THEME = stringPreferencesKey("dark_theme")
        val AUTO_NIGHT_MODE = booleanPreferencesKey("auto_night_mode")
        val NIGHT_START_MINUTES = intPreferencesKey("night_start_minutes")
        val NIGHT_END_MINUTES = intPreferencesKey("night_end_minutes")
        val CUSTOM_ACCENT = stringPreferencesKey("custom_accent")
        val LINE_HEIGHT = doublePreferencesKey("line_height")
        val PAGE_MARGINS = doublePreferencesKey("page_margins")
        val TOP_MARGIN = doublePreferencesKey("top_margin")
        val BOTTOM_MARGIN = doublePreferencesKey("bottom_margin")
        val SYNC_VERTICAL_MARGINS = booleanPreferencesKey("sync_vertical_margins")
        val BRIGHTNESS = floatPreferencesKey("brightness")
        val DARK_BRIGHTNESS = stringPreferencesKey("dark_brightness")
        val NIGHT_BRIGHTNESS = stringPreferencesKey("night_brightness")
        val BRIGHTNESS_TIMEOUT = stringPreferencesKey("brightness_timeout")
        val BRIGHTNESS_UPDATED_AT = longPreferencesKey("brightness_updated_at")
        val DARK_BRIGHTNESS_UPDATED_AT = longPreferencesKey("dark_brightness_updated_at")
        val NIGHT_BRIGHTNESS_UPDATED_AT = longPreferencesKey("night_brightness_updated_at")
        val DIM_IMAGES_IN_DARK = booleanPreferencesKey("dim_images_in_dark")
        val PAGE_TURN_STYLE = stringPreferencesKey("page_turn_style")

        /**
         * What the page turn was before it had three answers, kept only
         * to be read: off meant the instant jump, and a reader who chose
         * that should not find the page lifting again after an update.
         */
        val LEGACY_PAGE_TURN_ANIMATION = booleanPreferencesKey("page_turn_animation")
        val FOOTER_MODE = stringPreferencesKey("footer_mode")
        val FOOTER_LEFT = stringPreferencesKey("footer_left")
        val FOOTER_RIGHT = stringPreferencesKey("footer_right")
        val COLUMN_MODE = stringPreferencesKey("column_mode")
        val AUTO_SCROLL_SPEED = floatPreferencesKey("auto_scroll_speed")
        val TEXT_ALIGN = stringPreferencesKey("text_align")
        val FONT_WEIGHT = stringPreferencesKey("font_weight")
        val HYPHENS = booleanPreferencesKey("hyphens")
        val LETTER_SPACING = doublePreferencesKey("letter_spacing")
        val WORD_SPACING = doublePreferencesKey("word_spacing")
        val PARAGRAPH_SPACING = doublePreferencesKey("paragraph_spacing")
    }

    /**
     * Sanitized on the way out as well as on the way in: this file is on
     * a device, and a value that has been edited underneath us is a
     * crash in `EpubPreferences` rather than a wrong page.
     */
    val prefs: Flow<ReaderPrefs> = store.data.map { p ->
        val themeChoice = ReaderThemeChoice.fromId(p[Keys.THEME])
        val customTheme = ReaderTheme.Custom.parsePair(p[Keys.CUSTOM_THEME])
        val lightTheme = ReaderTheme.Preset.fromId(p[Keys.LIGHT_THEME])
            ?.takeUnless { it.isDarkPage }
            ?: ReaderTheme.LIGHT
        val darkTheme = ReaderTheme.Preset.fromId(p[Keys.DARK_THEME])
            ?.takeIf { it.isDarkPage }
            ?: ReaderTheme.DARK
        val customAccentRgb = p[Keys.CUSTOM_ACCENT]?.let(::parseHexColor)?.let {
            (it.value shr 32).toInt() and 0xFFFFFF
        }
        ReaderPrefs(
            font = ReadingFont.fromId(p[Keys.FONT]),
            fontSize = p[Keys.FONT_SIZE] ?: ReaderPrefs.DEFAULT_FONT_SIZE,
            themeChoice = themeChoice,
            customTheme = customTheme,
            lightTheme = lightTheme,
            darkTheme = darkTheme,
            autoNightMode = p[Keys.AUTO_NIGHT_MODE] ?: false,
            nightStartMinutes = p[Keys.NIGHT_START_MINUTES] ?: ReaderPrefs.DEFAULT_NIGHT_START_MINUTES,
            nightEndMinutes = p[Keys.NIGHT_END_MINUTES] ?: ReaderPrefs.DEFAULT_NIGHT_END_MINUTES,
            customAccentRgb = customAccentRgb,
            lineHeight = p[Keys.LINE_HEIGHT],
            pageMargins = p[Keys.PAGE_MARGINS],
            topMargin = p[Keys.TOP_MARGIN],
            bottomMargin = p[Keys.BOTTOM_MARGIN],
            syncVerticalMargins = p[Keys.SYNC_VERTICAL_MARGINS] ?: true,
            brightness = p[Keys.BRIGHTNESS],
            darkBrightness = BrightnessOverride.fromStoredString(p[Keys.DARK_BRIGHTNESS]),
            nightBrightness = BrightnessOverride.fromStoredString(p[Keys.NIGHT_BRIGHTNESS]),
            brightnessTimeout = BrightnessTimeout.fromId(p[Keys.BRIGHTNESS_TIMEOUT]),
            brightnessUpdatedAt = p[Keys.BRIGHTNESS_UPDATED_AT],
            darkBrightnessUpdatedAt = p[Keys.DARK_BRIGHTNESS_UPDATED_AT],
            nightBrightnessUpdatedAt = p[Keys.NIGHT_BRIGHTNESS_UPDATED_AT],
            dimImagesInDark = p[Keys.DIM_IMAGES_IN_DARK] ?: true,
            pageTurnStyle = pageTurnStyleFrom(
                stored = p[Keys.PAGE_TURN_STYLE],
                legacyAnimation = p[Keys.LEGACY_PAGE_TURN_ANIMATION],
            ),
            footerMode = FooterMode.fromId(p[Keys.FOOTER_MODE]),
            footerLeft = FooterField.fromId(p[Keys.FOOTER_LEFT], FooterSlot.LEFT),
            footerRight = FooterField.fromId(p[Keys.FOOTER_RIGHT], FooterSlot.RIGHT),
            columnMode = ColumnMode.fromId(p[Keys.COLUMN_MODE]),
            autoScrollSpeed = p[Keys.AUTO_SCROLL_SPEED] ?: AutoScrollPreference.DEFAULT_STEP,
            textAlign = ReaderTextAlign.fromId(p[Keys.TEXT_ALIGN]),
            fontWeight = ReaderFontWeight.fromStoredString(p[Keys.FONT_WEIGHT]),
            hyphens = p[Keys.HYPHENS],
            letterSpacing = p[Keys.LETTER_SPACING],
            wordSpacing = p[Keys.WORD_SPACING],
            paragraphSpacing = p[Keys.PARAGRAPH_SPACING],
        ).sanitized()
    }

    suspend fun setFont(font: ReadingFont) {
        store.edit { it[Keys.FONT] = font.id }
    }

    suspend fun setFontSize(size: Double) {
        store.edit { it[Keys.FONT_SIZE] = TypographyRange.FONT_SIZE.require(size) }
    }

    suspend fun setTheme(
        theme: ReaderThemeChoice,
        rememberCustom: Boolean = true,
        clearAutoNightMode: Boolean = rememberCustom,
    ) {
        store.edit {
            it[Keys.THEME] = theme.id
            if (rememberCustom && theme is ReaderThemeChoice.Custom) {
                it[Keys.CUSTOM_THEME] = theme.theme.pairId
            }
            if (clearAutoNightMode) {
                it[Keys.AUTO_NIGHT_MODE] = false
            }
        }
    }

    suspend fun setCustomTheme(custom: ReaderTheme.Custom?) {
        store.edit {
            if (custom == null) it.remove(Keys.CUSTOM_THEME) else it[Keys.CUSTOM_THEME] = custom.pairId
        }
    }

    suspend fun setLightTheme(preset: ReaderTheme.Preset) {
        val safe = if (preset.isDarkPage) ReaderTheme.LIGHT else preset
        store.edit { it[Keys.LIGHT_THEME] = safe.id }
    }

    suspend fun setDarkTheme(preset: ReaderTheme.Preset) {
        val safe = if (preset.isDarkPage) preset else ReaderTheme.DARK
        store.edit { it[Keys.DARK_THEME] = safe.id }
    }

    suspend fun setAutoNightMode(enabled: Boolean, normalizeTheme: Boolean = true) {
        store.edit {
            it[Keys.AUTO_NIGHT_MODE] = enabled
            if (enabled && normalizeTheme) {
                val currentChoice = ReaderThemeChoice.fromId(it[Keys.THEME])
                if (currentChoice == ReaderThemeChoice.FOLLOW_APP || currentChoice is ReaderThemeChoice.Custom) {
                    val lightTheme = ReaderTheme.Preset.fromId(it[Keys.LIGHT_THEME])
                        ?.takeUnless { preset -> preset.isDarkPage }
                        ?: ReaderTheme.LIGHT
                    val darkTheme = ReaderTheme.Preset.fromId(it[Keys.DARK_THEME])
                        ?.takeIf { preset -> preset.isDarkPage }
                        ?: ReaderTheme.DARK
                    val fallbackPreset = if (
                        currentChoice is ReaderThemeChoice.Custom && currentChoice.theme.isDarkPage
                    ) {
                        darkTheme
                    } else {
                        lightTheme
                    }
                    it[Keys.THEME] = fallbackPreset.id
                }
            }
        }
    }

    suspend fun setNightSchedule(startMinutes: Int, endMinutes: Int) {
        store.edit {
            it[Keys.NIGHT_START_MINUTES] = startMinutes.coerceIn(0, 1439)
            it[Keys.NIGHT_END_MINUTES] = endMinutes.coerceIn(0, 1439)
        }
    }

    suspend fun setNightStartMinutes(minutes: Int) {
        store.edit { it[Keys.NIGHT_START_MINUTES] = minutes.coerceIn(0, 1439) }
    }

    suspend fun setNightEndMinutes(minutes: Int) {
        store.edit { it[Keys.NIGHT_END_MINUTES] = minutes.coerceIn(0, 1439) }
    }

    suspend fun setCustomAccent(rgb: Int?) {
        store.edit {
            if (rgb == null) {
                it.remove(Keys.CUSTOM_ACCENT)
            } else {
                it[Keys.CUSTOM_ACCENT] = "%06X".format(java.util.Locale.ROOT, rgb and 0xFFFFFF)
            }
        }
    }

    suspend fun setLineHeight(value: Double?) {
        setNullableDouble(Keys.LINE_HEIGHT, TypographyRange.LINE_HEIGHT.sanitize(value))
    }

    suspend fun setPageMargins(value: Double?) {
        setNullableDouble(Keys.PAGE_MARGINS, TypographyRange.PAGE_MARGINS.sanitize(value))
    }

    suspend fun setTopMargin(value: Double?) {
        setNullableDouble(Keys.TOP_MARGIN, TypographyRange.VERTICAL_MARGINS.sanitize(value))
    }

    suspend fun setBottomMargin(value: Double?) {
        setNullableDouble(Keys.BOTTOM_MARGIN, TypographyRange.VERTICAL_MARGINS.sanitize(value))
    }

    suspend fun setVerticalMargins(value: Double?) {
        val safe = TypographyRange.VERTICAL_MARGINS.sanitize(value)
        store.edit {
            if (safe == null) {
                it.remove(Keys.TOP_MARGIN)
                it.remove(Keys.BOTTOM_MARGIN)
            } else {
                it[Keys.TOP_MARGIN] = safe
                it[Keys.BOTTOM_MARGIN] = safe
            }
        }
    }

    suspend fun setSyncVerticalMargins(sync: Boolean) {
        store.edit { prefs ->
            prefs[Keys.SYNC_VERTICAL_MARGINS] = sync
            if (sync) {
                val (top, bottom) = syncedVerticalMargins(prefs[Keys.TOP_MARGIN], prefs[Keys.BOTTOM_MARGIN])
                if (top == null) prefs.remove(Keys.TOP_MARGIN) else prefs[Keys.TOP_MARGIN] = top
                if (bottom == null) prefs.remove(Keys.BOTTOM_MARGIN) else prefs[Keys.BOTTOM_MARGIN] = bottom
            }
        }
    }

    suspend fun setBrightness(slot: BrightnessSlot, brightness: Float?) {
        val safe = brightness?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
        val override = if (safe == null) BrightnessOverride.System else BrightnessOverride.Level(safe)
        val nowMs = clock()
        store.edit {
            val updatedAtKey = slot.updatedAtKey()
            when (slot) {
                BrightnessSlot.DAY -> {
                    if (safe == null) it.remove(Keys.BRIGHTNESS) else it[Keys.BRIGHTNESS] = safe
                }
                BrightnessSlot.DARK -> {
                    it[Keys.DARK_BRIGHTNESS] = requireNotNull(override.toStoredString())
                }
                BrightnessSlot.NIGHT -> {
                    it[Keys.NIGHT_BRIGHTNESS] = requireNotNull(override.toStoredString())
                }
            }
            if (safe == null) {
                it.remove(updatedAtKey)
            } else {
                it[updatedAtKey] = nowMs
            }
        }
    }

    suspend fun setBrightnessTimeout(timeout: BrightnessTimeout) {
        val nowMs = clock()
        store.edit { prefs ->
            val previous = BrightnessTimeout.fromId(prefs[Keys.BRIGHTNESS_TIMEOUT])
            prefs[Keys.BRIGHTNESS_TIMEOUT] = timeout.id
            if (timeout.durationMs == null) {
                prefs.remove(Keys.BRIGHTNESS_UPDATED_AT)
                prefs.remove(Keys.DARK_BRIGHTNESS_UPDATED_AT)
                prefs.remove(Keys.NIGHT_BRIGHTNESS_UPDATED_AT)
            } else if (previous.durationMs == null) {
                seedActiveBrightnessTimestamps(prefs, nowMs)
            }
        }
    }

    suspend fun expireBrightnessIfNeeded(nowMs: Long = clock()): Boolean {
        var expiredAny = false
        store.edit { prefs ->
            val durationMs = BrightnessTimeout.fromId(prefs[Keys.BRIGHTNESS_TIMEOUT]).durationMs
                ?: return@edit
            if (prefs[Keys.BRIGHTNESS] != null) {
                val updatedAt = prefs[Keys.BRIGHTNESS_UPDATED_AT]
                if (updatedAt != null && nowMs >= updatedAt && nowMs - updatedAt >= durationMs) {
                    prefs.remove(Keys.BRIGHTNESS)
                    prefs.remove(Keys.BRIGHTNESS_UPDATED_AT)
                    expiredAny = true
                }
            }
            if (BrightnessOverride.fromStoredString(prefs[Keys.DARK_BRIGHTNESS]) is BrightnessOverride.Level) {
                val updatedAt = prefs[Keys.DARK_BRIGHTNESS_UPDATED_AT]
                if (updatedAt != null && nowMs >= updatedAt && nowMs - updatedAt >= durationMs) {
                    prefs[Keys.DARK_BRIGHTNESS] = BrightnessOverride.SYSTEM_VALUE
                    prefs.remove(Keys.DARK_BRIGHTNESS_UPDATED_AT)
                    expiredAny = true
                }
            }
            if (BrightnessOverride.fromStoredString(prefs[Keys.NIGHT_BRIGHTNESS]) is BrightnessOverride.Level) {
                val updatedAt = prefs[Keys.NIGHT_BRIGHTNESS_UPDATED_AT]
                if (updatedAt != null && nowMs >= updatedAt && nowMs - updatedAt >= durationMs) {
                    prefs[Keys.NIGHT_BRIGHTNESS] = BrightnessOverride.SYSTEM_VALUE
                    prefs.remove(Keys.NIGHT_BRIGHTNESS_UPDATED_AT)
                    expiredAny = true
                }
            }
        }
        return expiredAny
    }

    private fun seedActiveBrightnessTimestamps(prefs: MutablePreferences, nowMs: Long) {
        if (prefs[Keys.BRIGHTNESS] != null) {
            prefs[Keys.BRIGHTNESS_UPDATED_AT] = nowMs
        }
        if (BrightnessOverride.fromStoredString(prefs[Keys.DARK_BRIGHTNESS]) is BrightnessOverride.Level) {
            prefs[Keys.DARK_BRIGHTNESS_UPDATED_AT] = nowMs
        }
        if (BrightnessOverride.fromStoredString(prefs[Keys.NIGHT_BRIGHTNESS]) is BrightnessOverride.Level) {
            prefs[Keys.NIGHT_BRIGHTNESS_UPDATED_AT] = nowMs
        }
    }

    private fun BrightnessSlot.updatedAtKey() = when (this) {
        BrightnessSlot.DAY -> Keys.BRIGHTNESS_UPDATED_AT
        BrightnessSlot.DARK -> Keys.DARK_BRIGHTNESS_UPDATED_AT
        BrightnessSlot.NIGHT -> Keys.NIGHT_BRIGHTNESS_UPDATED_AT
    }

    suspend fun setDimImagesInDark(enabled: Boolean) {
        store.edit { it[Keys.DIM_IMAGES_IN_DARK] = enabled }
    }

    suspend fun setPageTurnStyle(style: PageTurnStyle) {
        store.edit { it[Keys.PAGE_TURN_STYLE] = style.id }
    }

    suspend fun setFooterMode(mode: FooterMode) {
        store.edit { it[Keys.FOOTER_MODE] = mode.id }
    }

    /**
     * Steps the middle of the footer on to its next figure, and says
     * which one it landed on.
     *
     * Read and write in the same [store] edit rather than from the
     * settings the reader last saw. A tap is answered by DataStore on
     * a writer of its own, and a reader tapping twice in quick
     * succession has both taps looking at the same starting figure:
     * they choose the same successor, the second write says what the
     * first already said, and a step is lost. What is read here is
     * whatever the last completed write left behind.
     *
     * The choice is handed back for the same reason. The note the
     * footer raises names the figure the tap chose, and a tap that
     * worked this out for itself would be working from the settings
     * the footer was drawn with, which the tap before it has already
     * moved on.
     */
    suspend fun cycleFooterMode(): FooterMode = cycleFooter { mode, left, right ->
        nextFooterMode(mode, left, right).also { this[Keys.FOOTER_MODE] = it.id }
    }

    /** Steps one edge on to its next figure, and says which one. */
    suspend fun cycleFooterField(slot: FooterSlot): FooterField =
        cycleFooter { mode, left, right ->
            nextFooterField(slot, mode, left, right).also {
                this[slot.key] = it.id
            }
        }

    /**
     * One footer step: the three settings as they stand are handed to
     * [choose], which writes its answer and returns it.
     *
     * The answer is picked up from inside the edit rather than read
     * back afterwards, so it is the value this step wrote and not
     * whatever a step behind it has written since.
     */
    private suspend fun <T : Any> cycleFooter(
        choose: MutablePreferences.(FooterMode, FooterField, FooterField) -> T,
    ): T {
        var chosen: T? = null
        store.edit { at ->
            chosen = at.choose(
                FooterMode.fromId(at[Keys.FOOTER_MODE]),
                FooterField.fromId(at[Keys.FOOTER_LEFT], FooterSlot.LEFT),
                FooterField.fromId(at[Keys.FOOTER_RIGHT], FooterSlot.RIGHT),
            )
        }
        return checkNotNull(chosen) { "the footer was stepped on without choosing a figure" }
    }

    /** What one edge of the reading footer shows. */
    suspend fun setFooterField(slot: FooterSlot, field: FooterField) {
        store.edit { it[slot.key] = field.id }
    }

    suspend fun setColumnMode(mode: ColumnMode) {
        store.edit { it[Keys.COLUMN_MODE] = mode.id }
    }

    suspend fun setAutoScrollSpeed(step: Float) {
        store.edit { it[Keys.AUTO_SCROLL_SPEED] = AutoScrollPreference.snap(step) }
    }

    /**
     * One notch slower or faster from the stored speed. Read and written
     * in one edit, so two quick taps on the page land two notches apart
     * instead of both nudging the value the screen last saw.
     */
    suspend fun nudgeAutoScrollSpeed(by: Int) {
        store.edit {
            val current = it[Keys.AUTO_SCROLL_SPEED] ?: AutoScrollPreference.DEFAULT_STEP
            it[Keys.AUTO_SCROLL_SPEED] = AutoScrollPreference.nudge(current, by)
        }
    }

    suspend fun setTextAlign(align: ReaderTextAlign) {
        store.edit { it[Keys.TEXT_ALIGN] = align.id }
    }

    suspend fun setFontWeight(weight: Double?) {
        store.edit { it[Keys.FONT_WEIGHT] = ReaderFontWeight.toStoredString(weight) }
    }

    suspend fun setHyphens(value: Boolean?) {
        store.edit {
            if (value == null) it.remove(Keys.HYPHENS) else it[Keys.HYPHENS] = value
        }
    }

    suspend fun setLetterSpacing(value: Double?) {
        setNullableDouble(Keys.LETTER_SPACING, TypographyRange.LETTER_SPACING.sanitize(value))
    }

    suspend fun setWordSpacing(value: Double?) {
        setNullableDouble(Keys.WORD_SPACING, TypographyRange.WORD_SPACING.sanitize(value))
    }

    suspend fun setParagraphSpacing(value: Double?) {
        setNullableDouble(Keys.PARAGRAPH_SPACING, TypographyRange.PARAGRAPH_SPACING.sanitize(value))
    }

    /**
     * Writing a spacing, where "no value" is a key that is not there
     * rather than a sentinel number: an absent key is what every reader
     * of this store already understands as the default, and a sentinel
     * would be one more number that has to be told apart from a real
     * one.
     */
    /** Which stored key an edge of the footer is kept under. */
    private val FooterSlot.key: Preferences.Key<String>
        get() = when (this) {
            FooterSlot.LEFT -> Keys.FOOTER_LEFT
            FooterSlot.RIGHT -> Keys.FOOTER_RIGHT
        }

    private suspend fun setNullableDouble(key: Preferences.Key<Double>, value: Double?) {
        store.edit {
            if (value == null) it.remove(key) else it[key] = value
        }
    }
}

/**
 * The stored page turn, reading a store written before it had three
 * answers.
 *
 * [stored] wins whenever it is there, including when it names something
 * this version does not know — [PageTurnStyle.fromId] answers that with
 * the default, and falling through to the old boolean instead would let
 * a setting from a newer version be quietly rewritten by a much older
 * one. [legacyAnimation] only ever said yes or no: yes meant the lifted
 * page and no the instant jump, whatever the default has since become.
 */
internal fun pageTurnStyleFrom(stored: String?, legacyAnimation: Boolean?): PageTurnStyle = when {
    stored != null -> PageTurnStyle.fromId(stored)
    legacyAnimation == true -> PageTurnStyle.LIFT
    legacyAnimation == false -> PageTurnStyle.NONE
    else -> PageTurnStyle.Default
}
