package com.chmouel.liseur.data.settings

import com.chmouel.liseur.domain.DictionaryUrl
import com.chmouel.liseur.reader.annotations.HighlightTint
import com.chmouel.liseur.reader.dictionary.ALT_LANGUAGE_OFF
import com.chmouel.liseur.translate.TranslationLanguages
import kotlinx.coroutines.flow.first

/**
 * What a setting with no value looks like on the wire.
 *
 * Six of the typography settings treat null as a real answer — "use
 * whatever the publisher asked for" — which is a different state from
 * never having been set. The server has no delete and no null, so
 * absence has to travel as a value of its own. Without one, unsetting a
 * setting could never be pushed, and worse, the snapshot would still
 * hold the old number and put it back on the next pass.
 */
const val SETTING_UNSET = "__unset__"

/**
 * One setting this device backs up to its liseur-sync account.
 *
 * The server stores opaque strings keyed by [key]; this type carries the
 * two directions of the translation between the string on the wire and
 * the typed value in the DataStore.
 *
 * [write] returns whether the string was understood. That answer is not
 * decoration: every `fromId` in this app falls back to the default for
 * an id it does not recognise, so a device running an older build that
 * silently accepted a newer build's font would store the fallback and
 * report a restore that never happened. A `false` means the value is
 * left alone and this device's own value is uploaded in its place.
 *
 * [affectsOpenBook] marks a setting that re-lays out a book already on
 * screen, and those are held back until the reader closes it. Most of
 * them are the `reader.` typography keys, which is the default, but the
 * wire key is not what decides it: `app.scroll_mode` keys the navigator
 * itself, so applying it under an open book rebuilds the page the
 * reader is looking at.
 */
class SyncableSetting(
    val key: String,
    val read: suspend () -> String,
    val write: suspend (String) -> Boolean,
    val affectsOpenBook: Boolean = key.startsWith("reader."),
)

/**
 * The settings this device backs up to a connected liseur-sync account.
 * The server keeps them for this device alone (ADR-0041); they restore
 * here and are never shown to another device.
 *
 * Each entry names a wire key (`reader.font`, `app.scroll_mode`, …) and
 * the two lambdas that read and write the local value as a string. The
 * server never interprets the value; both sides agree only on the key.
 *
 * Settings not listed here are not backed up, and the line is drawn at
 * anything that is about *this* device rather than about the reader:
 * hardware-dependent choices (e-ink mode, brightness, tap zones, whether
 * the volume keys turn pages), anything that follows the screen
 * (columns), anything about power (keeping the screen on), and UI state
 * (library sort, stats range).
 *
 * The two dictionary settings are a deliberate exception, weighed rather
 * than overlooked: a server that sent both could turn lookups on and
 * point them at a host of its choosing, so they are restored only
 * because the reader's own server is the one being trusted.
 */
fun syncableSettings(
    app: AppSettingsRepository,
    reader: ReaderPreferencesRepository,
): List<SyncableSetting> = listOf(
    SyncableSetting(
        key = "reader.font",
        read = { reader.prefs.first().font.id },
        write = { raw -> writeById(raw, ReadingFont::fromId, { it.id }) { reader.setFont(it) } },
    ),
    SyncableSetting(
        key = "reader.font_size",
        read = { reader.prefs.first().fontSize.toString() },
        write = { raw ->
            writeNumber(raw, TypographyRange.FONT_SIZE, nullable = false) {
                reader.setFontSize(it!!)
            }
        },
    ),
    SyncableSetting(
        key = "reader.theme",
        read = { reader.prefs.first().themeChoice.id },
        write = { raw ->
            writeById(raw, ReaderThemeChoice::fromId, { it.id }) {
                reader.setTheme(it, rememberCustom = false)
            }
        },
    ),
    SyncableSetting(
        key = "reader.custom_theme",
        read = { reader.prefs.first().customTheme?.pairId ?: SETTING_UNSET },
        write = { raw ->
            if (raw == SETTING_UNSET) {
                reader.setCustomTheme(null)
                true
            } else {
                val custom = ReaderTheme.Custom.parsePair(raw)
                if (custom == null || custom.pairId != raw) {
                    false
                } else {
                    reader.setCustomTheme(custom)
                    true
                }
            }
        },
        affectsOpenBook = false,
    ),
    SyncableSetting(
        key = "reader.light_theme",
        read = { reader.prefs.first().lightTheme.id },
        write = { raw ->
            val preset = ReaderTheme.Preset.fromId(raw)
            if (preset == null || preset.isDarkPage || preset.id != raw) {
                false
            } else {
                reader.setLightTheme(preset)
                true
            }
        },
    ),
    SyncableSetting(
        key = "reader.dark_theme",
        read = { reader.prefs.first().darkTheme.id },
        write = { raw ->
            val preset = ReaderTheme.Preset.fromId(raw)
            if (preset == null || !preset.isDarkPage || preset.id != raw) {
                false
            } else {
                reader.setDarkTheme(preset)
                true
            }
        },
    ),
    SyncableSetting(
        key = "reader.auto_night_mode",
        read = { reader.prefs.first().autoNightMode.toString() },
        write = { raw -> writeBoolean(raw) { reader.setAutoNightMode(it, normalizeTheme = false) } },
    ),
    SyncableSetting(
        key = "reader.night_start_minutes",
        read = { reader.prefs.first().nightStartMinutes.toString() },
        write = { raw ->
            writeMinutesOfDay(raw) { reader.setNightStartMinutes(it) }
        },
    ),
    SyncableSetting(
        key = "reader.night_end_minutes",
        read = { reader.prefs.first().nightEndMinutes.toString() },
        write = { raw ->
            writeMinutesOfDay(raw) { reader.setNightEndMinutes(it) }
        },
    ),
    SyncableSetting(
        key = "reader.custom_accent",
        read = {
            reader.prefs.first().customAccent?.let { formatHex(it).removePrefix("#") }
                ?: SETTING_UNSET
        },
        write = { raw ->
            if (raw == SETTING_UNSET) {
                reader.setCustomAccent(null)
                true
            } else {
                val parsed = parseHexColor(raw)
                val canonical = parsed?.let { formatHex(it).removePrefix("#") }
                if (canonical == null || canonical != raw) {
                    false
                } else {
                    reader.setCustomAccent(canonical.toInt(16))
                    true
                }
            }
        },
    ),
    SyncableSetting(
        key = "reader.dim_images_in_dark",
        read = { reader.prefs.first().dimImagesInDark.toString() },
        write = { raw -> writeBoolean(raw) { reader.setDimImagesInDark(it) } },
        affectsOpenBook = false,
    ),
    SyncableSetting(
        key = "reader.line_height",
        read = { reader.prefs.first().lineHeight.orUnset() },
        write = { raw ->
            writeNumber(raw, TypographyRange.LINE_HEIGHT, nullable = true) {
                reader.setLineHeight(it)
            }
        },
    ),
    SyncableSetting(
        key = "reader.page_margins",
        read = { reader.prefs.first().pageMargins.orUnset() },
        write = { raw ->
            writeNumber(raw, TypographyRange.PAGE_MARGINS, nullable = true) {
                reader.setPageMargins(it)
            }
        },
    ),
    SyncableSetting(
        key = "reader.top_margin",
        read = { reader.prefs.first().topMargin.orUnset() },
        write = { raw ->
            writeNumber(raw, TypographyRange.VERTICAL_MARGINS, nullable = true) {
                reader.setTopMargin(it)
            }
        },
    ),
    SyncableSetting(
        key = "reader.bottom_margin",
        read = { reader.prefs.first().bottomMargin.orUnset() },
        write = { raw ->
            writeNumber(raw, TypographyRange.VERTICAL_MARGINS, nullable = true) {
                reader.setBottomMargin(it)
            }
        },
    ),
    SyncableSetting(
        key = "reader.sync_vertical_margins",
        read = { reader.prefs.first().syncVerticalMargins.toString() },
        write = { raw -> writeBoolean(raw) { reader.setSyncVerticalMargins(it) } },
    ),
    SyncableSetting(
        key = "reader.page_turn_style",
        read = { reader.prefs.first().pageTurnStyle.id },
        write = { raw ->
            writeById(raw, PageTurnStyle::fromId, { it.id }) { reader.setPageTurnStyle(it) }
        },
    ),
    SyncableSetting(
        key = "reader.footer_mode",
        read = { reader.prefs.first().footerMode.id },
        write = { raw ->
            writeById(raw, FooterMode::fromId, { it.id }) { reader.setFooterMode(it) }
        },
    ),
    SyncableSetting(
        key = "reader.footer_left",
        read = { reader.prefs.first().footerLeft.id },
        write = { raw ->
            writeById(raw, { FooterField.fromId(it, FooterSlot.LEFT) }, { it.id }) {
                reader.setFooterField(FooterSlot.LEFT, it)
            }
        },
    ),
    SyncableSetting(
        key = "reader.footer_right",
        read = { reader.prefs.first().footerRight.id },
        write = { raw ->
            writeById(raw, { FooterField.fromId(it, FooterSlot.RIGHT) }, { it.id }) {
                reader.setFooterField(FooterSlot.RIGHT, it)
            }
        },
    ),
    SyncableSetting(
        key = "reader.text_align",
        read = { reader.prefs.first().textAlign.id },
        write = { raw ->
            writeById(raw, ReaderTextAlign::fromId, { it.id }) { reader.setTextAlign(it) }
        },
    ),
    SyncableSetting(
        key = "reader.font_weight",
        // On downgrade, older builds reject numeric weights (Applied.NEVER) and upload their
        // local value with a newer timestamp. This key is per-device, including restored backups.
        read = { ReaderFontWeight.toStoredString(reader.prefs.first().fontWeight) },
        write = { raw ->
            if (!ReaderFontWeight.isValidStoredString(raw)) {
                false
            } else {
                reader.setFontWeight(ReaderFontWeight.fromStoredString(raw))
                true
            }
        },
    ),
    SyncableSetting(
        key = "reader.hyphens",
        read = { reader.prefs.first().hyphens.orUnset() },
        write = { raw -> writeNullableBoolean(raw) { reader.setHyphens(it) } },
    ),
    SyncableSetting(
        key = "reader.letter_spacing",
        read = { reader.prefs.first().letterSpacing.orUnset() },
        write = { raw ->
            writeNumber(raw, TypographyRange.LETTER_SPACING, nullable = true) {
                reader.setLetterSpacing(it)
            }
        },
    ),
    SyncableSetting(
        key = "reader.word_spacing",
        read = { reader.prefs.first().wordSpacing.orUnset() },
        write = { raw ->
            writeNumber(raw, TypographyRange.WORD_SPACING, nullable = true) {
                reader.setWordSpacing(it)
            }
        },
    ),
    SyncableSetting(
        key = "reader.paragraph_spacing",
        read = { reader.prefs.first().paragraphSpacing.orUnset() },
        write = { raw ->
            writeNumber(raw, TypographyRange.PARAGRAPH_SPACING, nullable = true) {
                reader.setParagraphSpacing(it)
            }
        },
    ),
    SyncableSetting(
        key = "reader.auto_scroll_speed",
        read = { reader.prefs.first().autoScrollSpeed.toString() },
        write = { raw ->
            val v = raw.toFloatOrNull()
            // On a notch, not merely between the ends: the setter snaps,
            // so anything else would be filed as agreed under a number
            // that was never stored, and this device would push its own
            // rounding back over the choice that was made.
            val ok = v != null && v.isFinite() &&
                v >= AutoScrollPreference.MIN_STEP && v <= AutoScrollPreference.MAX_STEP &&
                AutoScrollPreference.snap(v) == v
            if (ok) reader.setAutoScrollSpeed(v)
            ok
        },
    ),
    SyncableSetting(
        key = "app.scroll_mode",
        read = { app.current().scrollMode.toString() },
        write = { raw -> writeBoolean(raw) { app.setScrollMode(it) } },
        // Not a `reader.` key, but it decides how the navigator is
        // built, so switching it under an open book rebuilds the page
        // being read.
        affectsOpenBook = true,
    ),
    SyncableSetting(
        // Keep the device snapshot key and its two original wire values.
        key = "app.lock_footer_on",
        affectsOpenBook = true,
        read = {
            when (val tap = app.current().footerTap) {
                ReaderAction.DISABLED -> "true"
                ReaderAction.CYCLE -> "false"
                else -> tap.id
            }
        },
        write = { raw ->
            val locked = raw.toBooleanStrictOrNull()
            if (locked != null) {
                app.setFooterTap(ReaderAction.fromLock(locked))
                true
            } else {
                writeById(raw, ReaderAction::forFooter, { it.id }, app::setFooterTap)
            }
        },
    ),
    SyncableSetting(
        key = "app.corner_size",
        read = { app.current().corners.size.toString() },
        write = { raw ->
            val size = raw.toIntOrNull()
            if (size != null && size in CornerShortcuts.sizes && size.toString() == raw) {
                app.setCornerSize(size)
                true
            } else false
        },
    ),
    SyncableSetting(
        key = "app.resume_last_book",
        read = { app.current().resumeLastBook.toString() },
        write = { raw -> writeBoolean(raw) { app.setResumeLastBook(it) } },
    ),
    SyncableSetting(
        key = "app.dictionary_on_long_press",
        read = { app.current().dictionaryOnLongPress.toString() },
        write = { raw -> writeBoolean(raw) { app.setDictionaryOnLongPress(it) } },
    ),
    SyncableSetting(
        key = "app.dictionary_enabled",
        read = { app.current().dictionaryLookupEnabled.toString() },
        write = { raw -> writeBoolean(raw) { app.setDictionaryLookupEnabled(it) } },
    ),
    SyncableSetting(
        key = "app.dictionary_base_url",
        read = { app.current().dictionaryBaseUrl },
        write = { raw ->
            // Asked before writing, not after. setDictionaryBaseUrl puts
            // the default back for anything it refuses, so writing first
            // would destroy this device's URL on the way to reporting
            // that the server's was no good.
            if (DictionaryUrl.normalise(raw) != raw) {
                false
            } else {
                app.setDictionaryBaseUrl(raw)
                true
            }
        },
    ),
    SyncableSetting(
        key = "app.dictionary_alt_language",
        read = { app.current().dictionaryAltLanguage ?: SETTING_UNSET },
        write = { raw ->
            val tag = raw.takeUnless { it == SETTING_UNSET }
            if (tag != null && tag != ALT_LANGUAGE_OFF && TranslationLanguages.of(tag) != tag) {
                false
            } else {
                app.setDictionaryAltLanguage(tag)
                true
            }
        },
    ),
    SyncableSetting(
        key = "app.definition_target",
        read = { app.current().definitionTarget.id },
        write = { raw ->
            writeById(raw, DefinitionTarget::fromId, { it.id }) { app.setDefinitionTarget(it) }
        },
    ),
    SyncableSetting(
        key = "app.highlight_tints",
        // The stored set, not HighlightPalette.offered: that resolves an
        // absent set to the default, so a reader who never chose
        // would be indistinguishable from one who chose exactly those,
        // and "never chose" would travel as a choice and win.
        read = {
            app.offeredHighlightTintNames()?.sorted()?.joinToString(",") ?: SETTING_UNSET
        },
        write = { raw ->
            if (raw == SETTING_UNSET) {
                app.setOfferedHighlightTints(null)
                true
            } else {
                val names = raw.split(",").filter { it.isNotBlank() }
                val known = names.mapNotNull { n ->
                    HighlightTint.entries.firstOrNull { it.name == n }
                }
                if (known.size != names.size) {
                    false
                } else {
                    // Written whole rather than toggled colour by
                    // colour: a toggle per swatch publishes every
                    // palette on the way, and one of those is the empty
                    // set, which means something else entirely.
                    app.setOfferedHighlightTints(known.map { it.name }.toSet())
                    true
                }
            }
        },
    ),
    SyncableSetting(
        key = "app.highlight_tint_default",
        read = { app.current().highlightPalette.default.name },
        write = { raw ->
            val tint = HighlightTint.entries.firstOrNull { it.name == raw }
            if (tint != null) app.setHighlightDefaultTint(tint)
            tint != null
        },
    ),
) + PageCorner.entries.map { corner ->
    SyncableSetting(
        key = "app.${corner.key}",
        read = { app.current().corners[corner].id },
        write = { raw ->
            writeById(raw, ReaderAction::fromId, { it.id }) { app.setCorner(corner, it) }
        },
    )
}

private fun Double?.orUnset(): String = this?.toString() ?: SETTING_UNSET

private fun Boolean?.orUnset(): String = this?.toString() ?: SETTING_UNSET

/**
 * Writes a value named by an id, refusing one this build does not know.
 *
 * Recognition is decided by round-tripping rather than by a second copy
 * of each `fromId`'s table: a parse that gives back the same id
 * understood it, and one that fell through to the default gives back the
 * default's id instead.
 */
private suspend fun <T> writeById(
    raw: String,
    fromId: (String) -> T,
    idOf: (T) -> String,
    set: suspend (T) -> Unit,
): Boolean {
    val parsed = fromId(raw)
    if (idOf(parsed) != raw) return false
    set(parsed)
    return true
}

/**
 * Writes a number, refusing one outside the range it belongs to.
 *
 * Refusing matters because the setters express "out of range" and "not
 * set" the same way — `sanitize` returns null for both — so passing a
 * bad number straight through would quietly clear the setting, and the
 * reader would have to notice and set it again by hand.
 */
private suspend fun writeNumber(
    raw: String,
    range: TypographyRange,
    nullable: Boolean,
    set: suspend (Double?) -> Unit,
): Boolean {
    if (raw == SETTING_UNSET) {
        if (!nullable) return false
        set(null)
        return true
    }
    val v = raw.toDoubleOrNull() ?: return false
    if (!v.isFinite() || v < range.min || v > range.max) return false
    // A slider stores notches, and its setter moves anything else onto
    // the nearest one. Accepting a value between two of them would file
    // an agreement about a number that was never stored, and this device
    // would push its own rounding back over the choice that was made.
    // A build whose notches are finer is a build this one cannot follow,
    // which is the same answer it gives an unrecognised font.
    if (range is TypographyRange.Slider && range.snapsStoredValues && range.snap(v) != v) return false
    set(v)
    return true
}

private suspend fun writeMinutesOfDay(
    raw: String,
    set: suspend (Int) -> Unit,
): Boolean {
    val v = raw.toIntOrNull() ?: return false
    if (v !in 0..1439 || v.toString() != raw) return false
    set(v)
    return true
}

private suspend fun writeBoolean(raw: String, set: suspend (Boolean) -> Unit): Boolean {
    val v = raw.toBooleanStrictOrNull() ?: return false
    set(v)
    return true
}

private suspend fun writeNullableBoolean(raw: String, set: suspend (Boolean?) -> Unit): Boolean {
    if (raw == SETTING_UNSET) {
        set(null)
        return true
    }
    val v = raw.toBooleanStrictOrNull() ?: return false
    set(v)
    return true
}
