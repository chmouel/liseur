package com.chmouel.liseur.ui.reading

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.BrightnessHigh
import androidx.compose.material.icons.outlined.BrightnessLow
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.BrightnessSlot
import com.chmouel.liseur.data.settings.ColumnMode
import com.chmouel.liseur.data.settings.EdgeBrightness
import com.chmouel.liseur.data.settings.FooterField
import com.chmouel.liseur.data.settings.FooterMode
import com.chmouel.liseur.data.settings.PageTurnStyle
import com.chmouel.liseur.data.settings.ReaderFont
import com.chmouel.liseur.data.settings.ReaderOrientation
import com.chmouel.liseur.data.settings.ReaderPrefs
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.data.settings.ReaderThemeChoice
import com.chmouel.liseur.data.settings.ReadingFont
import com.chmouel.liseur.data.settings.currentMinutesOfDay
import com.chmouel.liseur.data.settings.fonts.UserFont
import com.chmouel.liseur.data.settings.formatHex
import com.chmouel.liseur.data.settings.formatMinutesOfDay
import com.chmouel.liseur.data.settings.parseHexColor
import com.chmouel.liseur.reader.chrome.PinchResize
import com.chmouel.liseur.reader.chrome.ULTRA_DIM_THRESHOLD
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.Segment
import com.chmouel.liseur.ui.SegmentedChoiceRow
import com.chmouel.liseur.ui.theme.contrastRatio
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay
import java.text.NumberFormat
import kotlin.math.roundToInt

/*
 * The controls that say how a page looks, in one place.
 *
 * Two screens draw them: the "Aa" sheet over an open book, and the
 * reading appearance screen in Settings. They were only in the sheet
 * once, which meant the only way to find the dark reading theme was to
 * open a book and press a button labelled "Aa". Having them in both
 * places is deliberate; having them written twice would not be, so they
 * live here and both callers ask for the same composable.
 */

@Composable
fun ReadingSectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = maxLines,
        overflow = overflow,
        modifier = modifier,
    )
}

/** A line under a control, saying what it cannot do or will do anyway. */
@Composable
fun ReadingSupportingText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp),
    )
}

/**
 * The one line a fixed-layout book gets, at the top of a sheet.
 *
 * A fixed-layout EPUB is placed by the publisher, page by page, and
 * Readium honours no reflowable-text preference inside one. Several rows
 * on each sheet are greyed because of it, and a note under each would
 * print the same sentence three times, so it is said once, above
 * everything it answers for.
 *
 * See `docs/adr/0020-fixed-layout-reading-settings.md`.
 */
@Composable
fun FixedLayoutNotice() {
    ReadingSupportingText(stringResource(R.string.reader_typography_fixed_layout))
}

/**
 * The reading themes, as swatches of themselves.
 *
 * [resolved] is what the page is actually set in, which for
 * [ReaderThemeChoice.FOLLOW_APP] is not something the choice can say on
 * its own — so the Auto swatch borrows those colours and marks itself
 * with an icon rather than the "Aa" the fixed themes show. Selection is
 * compared on the choice, so sitting on Auto in the dark and having
 * asked for Dark outright stay visibly different states.
 */
@Composable
fun rememberCurrentMinutesOfDay(active: Boolean): Int {
    var minutes by remember { mutableIntStateOf(currentMinutesOfDay()) }
    LaunchedEffect(active) {
        if (!active) return@LaunchedEffect
        minutes = currentMinutesOfDay()
        while (true) {
            val nowMillis = System.currentTimeMillis()
            val delayMillis = (60_000L - (nowMillis % 60_000L)).coerceIn(1_000L, 60_000L)
            delay(delayMillis)
            minutes = currentMinutesOfDay()
        }
    }
    return minutes
}

private val CuratedAccentSwatches = listOf(
    Color(0xFF4CAF50),
    Color(0xFF2196F3),
    Color(0xFF009688),
    Color(0xFFFF9800),
    Color(0xFFE91E63),
    Color(0xFF9C27B0),
)

@Composable
fun ReadingThemeRow(
    prefs: ReaderPrefs,
    resolved: ReaderTheme,
    onSelected: (ReaderThemeChoice) -> Unit,
    onLightThemeSelected: (ReaderTheme.Preset) -> Unit = {},
    onDarkThemeSelected: (ReaderTheme.Preset) -> Unit = {},
    onAutoNightModeChanged: (Boolean) -> Unit = {},
    onNightScheduleChanged: (Int, Int) -> Unit = { _, _ -> },
    onCustomAccentChanged: (Int?) -> Unit = {},
    onDimImagesInDarkChanged: (Boolean) -> Unit = {},
) {
    val eInk = LocalEInk.current
    var menuDialogOpen by rememberSaveable { mutableStateOf(false) }
    var hexDialogOpen by rememberSaveable { mutableStateOf(false) }

    val selected = prefs.themeChoice
    val effectiveCustom = (selected as? ReaderThemeChoice.Custom)?.theme ?: prefs.customTheme
    val lightPalette = ReaderThemeChoice.fromPreset(prefs.lightTheme).resolve(appIsDark = false, eInk = eInk)
    val darkPalette = ReaderThemeChoice.fromPreset(prefs.darkTheme).resolve(appIsDark = true, eInk = eInk)

    val isAutoSelected = !prefs.autoNightMode && selected == ReaderThemeChoice.FOLLOW_APP
    val showNightSwatch = !eInk && prefs.darkTheme != ReaderTheme.NOCTURNE
    val isNightSelected = showNightSwatch && !prefs.autoNightMode && selected == ReaderThemeChoice.NOCTURNE
    val isLightSelected = !prefs.autoNightMode &&
        selected !is ReaderThemeChoice.Custom &&
        !isAutoSelected &&
        !isNightSelected &&
        !resolved.isDarkPage &&
        resolved == lightPalette
    val isDarkSelected = !prefs.autoNightMode &&
        selected !is ReaderThemeChoice.Custom &&
        !isAutoSelected &&
        !isNightSelected &&
        resolved.isDarkPage &&
        resolved == darkPalette
    val isCustomSelected = !isAutoSelected && !isLightSelected && !isDarkSelected && !isNightSelected

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ReadingSectionLabel(stringResource(R.string.settings_theme))
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.Top,
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
        ) {
            val autoBg = if (isAutoSelected) resolved.background else MaterialTheme.colorScheme.surfaceContainerLow
            val autoFg = if (isAutoSelected) resolved.foreground else MaterialTheme.colorScheme.onSurfaceVariant
            ThemeSwatch(
                background = autoBg,
                selected = isAutoSelected,
                label = stringResource(R.string.reader_theme_auto_short),
                onClick = { onSelected(ReaderThemeChoice.FOLLOW_APP) },
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    Icons.Outlined.BrightnessAuto,
                    contentDescription = null,
                    tint = autoFg,
                )
            }
            ThemeSwatch(
                background = lightPalette.background,
                selected = isLightSelected,
                label = stringResource(R.string.reader_theme_light),
                onClick = { onSelected(ReaderThemeChoice.fromPreset(prefs.lightTheme)) },
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = "Aa",
                    color = lightPalette.foreground,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            ThemeSwatch(
                background = darkPalette.background,
                selected = isDarkSelected,
                label = stringResource(R.string.reader_theme_dark),
                onClick = { onSelected(ReaderThemeChoice.fromPreset(prefs.darkTheme)) },
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = "Aa",
                    color = darkPalette.foreground,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            if (showNightSwatch) {
                ThemeSwatch(
                    background = ReaderTheme.NOCTURNE.background,
                    selected = isNightSelected,
                    label = stringResource(R.string.reader_theme_quick_night),
                    onClick = { onSelected(ReaderThemeChoice.NOCTURNE) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = "Aa",
                        color = ReaderTheme.NOCTURNE.foreground,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
            val customSwatchBg = when {
                selected is ReaderThemeChoice.Custom && !eInk -> selected.theme.background
                isCustomSelected -> resolved.background
                effectiveCustom != null && !eInk -> effectiveCustom.background
                else -> MaterialTheme.colorScheme.surfaceContainerLow
            }
            val customSwatchFg = when {
                selected is ReaderThemeChoice.Custom && !eInk -> selected.theme.foreground
                isCustomSelected -> resolved.foreground
                effectiveCustom != null && !eInk -> effectiveCustom.foreground
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            ThemeSwatch(
                background = customSwatchBg,
                selected = isCustomSelected,
                label = stringResource(R.string.reader_theme_custom_short),
                onClick = { menuDialogOpen = true },
                modifier = Modifier.weight(1f),
            ) {
                when {
                    selected is ReaderThemeChoice.Custom && !eInk -> {
                        Text(
                            text = "Aa",
                            color = customSwatchFg,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    prefs.autoNightMode -> {
                        Icon(
                            Icons.Outlined.BrightnessAuto,
                            contentDescription = null,
                            tint = customSwatchFg,
                        )
                    }
                    else -> {
                        Icon(
                            Icons.Outlined.Tune,
                            contentDescription = null,
                            tint = customSwatchFg,
                        )
                    }
                }
            }
        }

        val statusSummary: String? = when {
            selected is ReaderThemeChoice.Custom && !eInk -> stringResource(
                R.string.reader_theme_custom_summary,
                formatHex(selected.theme.foreground),
                formatHex(selected.theme.background),
            )
            prefs.autoNightMode -> stringResource(
                R.string.reader_theme_auto_night_summary,
                formatMinutesOfDay(prefs.nightStartMinutes),
                formatMinutesOfDay(prefs.nightEndMinutes),
            )
            selected == ReaderThemeChoice.FOLLOW_APP -> stringResource(
                R.string.reader_theme_follow_system_summary,
                stringResource(prefs.lightTheme.label),
                stringResource(prefs.darkTheme.label),
            )
            resolved is ReaderTheme.Preset &&
                resolved != ReaderTheme.LIGHT &&
                resolved != ReaderTheme.DARK &&
                resolved != ReaderTheme.NOCTURNE -> stringResource(resolved.label)
            else -> null
        }

        if (statusSummary != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = statusSummary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = if (selected is ReaderThemeChoice.Custom && !eInk) {
                        FontFamily.Monospace
                    } else {
                        null
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        if (selected is ReaderThemeChoice.Custom && !eInk) {
                            hexDialogOpen = true
                        } else {
                            menuDialogOpen = true
                        }
                    },
                ) {
                    Text(text = stringResource(R.string.reader_theme_custom_edit))
                }
            }
        }
    }

    if (menuDialogOpen) {
        ReaderThemeCustomizationDialog(
            prefs = prefs,
            resolved = resolved,
            eInk = eInk,
            onFollowSystemChanged = { enabled ->
                if (enabled) {
                    onSelected(ReaderThemeChoice.FOLLOW_APP)
                } else {
                    val activePreset = if (resolved.isDarkPage) prefs.darkTheme else prefs.lightTheme
                    onSelected(ReaderThemeChoice.fromPreset(activePreset))
                }
            },
            onAutoNightModeChanged = onAutoNightModeChanged,
            onNightScheduleChanged = onNightScheduleChanged,
            onSelectLightPreset = { preset ->
                onLightThemeSelected(preset)
                val manualMode = !prefs.autoNightMode && selected != ReaderThemeChoice.FOLLOW_APP
                if (manualMode && (!resolved.isDarkPage || selected is ReaderThemeChoice.Custom)) {
                    onSelected(ReaderThemeChoice.fromPreset(preset))
                }
            },
            onSelectDarkPreset = { preset ->
                onDarkThemeSelected(preset)
                val manualMode = !prefs.autoNightMode && selected != ReaderThemeChoice.FOLLOW_APP
                if (manualMode && (resolved.isDarkPage || selected is ReaderThemeChoice.Custom)) {
                    onSelected(ReaderThemeChoice.fromPreset(preset))
                }
            },
            onOpenCustomHex = {
                menuDialogOpen = false
                hexDialogOpen = true
            },
            onCustomAccentChanged = onCustomAccentChanged,
            onDimImagesInDarkChanged = onDimImagesInDarkChanged,
            onDismiss = { menuDialogOpen = false },
        )
    }

    if (hexDialogOpen && !eInk) {
        CustomThemeDialog(
            initialTheme = effectiveCustom ?: resolved,
            resolved = resolved,
            onApply = { custom ->
                hexDialogOpen = false
                onSelected(ReaderThemeChoice.Custom(custom))
            },
            onDismiss = { hexDialogOpen = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderThemeCustomizationDialog(
    prefs: ReaderPrefs,
    resolved: ReaderTheme,
    eInk: Boolean,
    onFollowSystemChanged: (Boolean) -> Unit,
    onAutoNightModeChanged: (Boolean) -> Unit,
    onNightScheduleChanged: (Int, Int) -> Unit,
    onSelectLightPreset: (ReaderTheme.Preset) -> Unit,
    onSelectDarkPreset: (ReaderTheme.Preset) -> Unit,
    onOpenCustomHex: () -> Unit,
    onCustomAccentChanged: (Int?) -> Unit,
    onDimImagesInDarkChanged: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var pickingStart by rememberSaveable { mutableStateOf(false) }
    var pickingEnd by rememberSaveable { mutableStateOf(false) }

    val followSystem = !prefs.autoNightMode && prefs.themeChoice == ReaderThemeChoice.FOLLOW_APP
    val lightPresets = remember(eInk) {
        ReaderTheme.Preset.lightPresets.filter { !eInk || !it.isHued }
    }
    val darkPresets = remember(eInk) {
        ReaderTheme.Preset.darkPresets.filter { !eInk || !it.isHued }
    }

    val dialogScheme = if (resolved.isDarkPage) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        colorScheme = dialogScheme,
    ) {
        val sectionColor = prefs.customAccent?.takeIf {
            !eInk && contrastRatio(it, dialogScheme.surfaceContainerHigh) >= 4.5
        } ?: dialogScheme.primary

        Dialog(onDismissRequest = onDismiss) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = dialogScheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 420.dp),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 20.dp),
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .toggleable(
                                    value = followSystem,
                                    role = Role.Switch,
                                    onValueChange = onFollowSystemChanged,
                                ),
                        ) {
                            Text(
                                text = stringResource(R.string.reader_theme_follow_system),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = followSystem,
                                onCheckedChange = null,
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .toggleable(
                                    value = prefs.autoNightMode,
                                    role = Role.Switch,
                                    onValueChange = onAutoNightModeChanged,
                                ),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.reader_theme_auto_night),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = stringResource(R.string.reader_theme_auto_night_detail),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = prefs.autoNightMode,
                                onCheckedChange = null,
                            )
                        }

                        if (prefs.autoNightMode) {
                            Column {
                                ScheduleTimeRow(
                                    label = stringResource(R.string.reader_theme_auto_night_start),
                                    minutes = prefs.nightStartMinutes,
                                    onClick = { pickingStart = true },
                                )
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                ScheduleTimeRow(
                                    label = stringResource(R.string.reader_theme_auto_night_end),
                                    minutes = prefs.nightEndMinutes,
                                    onClick = { pickingEnd = true },
                                )
                            }
                        }

                        Text(
                            text = stringResource(R.string.reader_theme_section_light),
                            style = MaterialTheme.typography.labelLarge,
                            color = sectionColor,
                        )
                        PresetSwatchGrid(
                            presets = lightPresets,
                            selected = prefs.lightTheme,
                            ringColor = Color(0xFFD47B6A),
                            onSelect = onSelectLightPreset,
                        )

                        Text(
                            text = stringResource(R.string.reader_theme_section_dark),
                            style = MaterialTheme.typography.labelLarge,
                            color = sectionColor,
                        )
                        PresetSwatchGrid(
                            presets = darkPresets,
                            selected = prefs.darkTheme,
                            ringColor = Color(0xFF73B878),
                            onSelect = onSelectDarkPreset,
                        )

                        if (!eInk) {
                            val activeCustom = (prefs.themeChoice as? ReaderThemeChoice.Custom)?.theme
                                ?: prefs.customTheme
                            Text(
                                text = stringResource(R.string.reader_theme_section_custom_colors),
                                style = MaterialTheme.typography.labelLarge,
                                color = sectionColor,
                            )
                            OutlinedButton(
                                onClick = onOpenCustomHex,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(
                                    Icons.Outlined.Palette,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = if (activeCustom != null) {
                                        stringResource(
                                            R.string.reader_theme_custom_summary,
                                            formatHex(activeCustom.foreground),
                                            formatHex(activeCustom.background),
                                        )
                                    } else {
                                        stringResource(R.string.reader_theme_custom_colors_button)
                                    },
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }

                            Text(
                                text = stringResource(R.string.reader_theme_section_accent),
                                style = MaterialTheme.typography.labelLarge,
                                color = sectionColor,
                            )
                            val customAccentActive = prefs.customAccentRgb != null
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .toggleable(
                                        value = customAccentActive,
                                        role = Role.Switch,
                                        onValueChange = { enabled ->
                                            if (!enabled) {
                                                onCustomAccentChanged(null)
                                            } else {
                                                val defaultAccent = CuratedAccentSwatches.first()
                                                onCustomAccentChanged(defaultAccent.toArgb() and 0xFFFFFF)
                                            }
                                        },
                                    ),
                            ) {
                                Text(
                                    text = stringResource(R.string.reader_theme_use_custom_accent),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                Switch(
                                    checked = customAccentActive,
                                    onCheckedChange = null,
                                )
                            }

                            if (customAccentActive) {
                                CustomAccentPicker(
                                    currentAccent = prefs.customAccent ?: CuratedAccentSwatches.first(),
                                    onAccentSelected = { color ->
                                        onCustomAccentChanged(color.toArgb() and 0xFFFFFF)
                                    },
                                )
                            }

                            Text(
                                text = stringResource(R.string.reader_theme_section_night_reading),
                                style = MaterialTheme.typography.labelLarge,
                                color = sectionColor,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .toggleable(
                                        value = prefs.dimImagesInDark,
                                        role = Role.Switch,
                                        onValueChange = onDimImagesInDarkChanged,
                                    ),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.reader_theme_dim_images),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = stringResource(R.string.reader_theme_dim_images_detail),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = prefs.dimImagesInDark,
                                    onCheckedChange = null,
                                )
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.End,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                    ) {
                        TextButton(onClick = onDismiss) {
                            Text(
                                text = stringResource(R.string.reader_theme_ok),
                                color = sectionColor,
                            )
                        }
                    }
                }
            }
        }

        if (pickingStart) {
            NightScheduleTimePickerDialog(
                title = stringResource(R.string.reader_theme_auto_night_start),
                initialMinutes = prefs.nightStartMinutes,
                onConfirm = { minutes ->
                    pickingStart = false
                    onNightScheduleChanged(minutes, prefs.nightEndMinutes)
                },
                onDismiss = { pickingStart = false },
            )
        }

        if (pickingEnd) {
            NightScheduleTimePickerDialog(
                title = stringResource(R.string.reader_theme_auto_night_end),
                initialMinutes = prefs.nightEndMinutes,
                onConfirm = { minutes ->
                    pickingEnd = false
                    onNightScheduleChanged(prefs.nightStartMinutes, minutes)
                },
                onDismiss = { pickingEnd = false },
            )
        }
    }
}

@Composable
private fun ScheduleTimeRow(
    label: String,
    minutes: Int,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = formatMinutesOfDay(minutes),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PresetSwatchGrid(
    presets: List<ReaderTheme.Preset>,
    selected: ReaderTheme.Preset,
    ringColor: Color,
    onSelect: (ReaderTheme.Preset) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        presets.chunked(4).forEach { rowPresets ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                rowPresets.forEach { preset ->
                    val isSelected = preset == selected
                    val name = stringResource(preset.label)
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.weight(1f),
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = preset.background,
                            border = BorderStroke(
                                width = if (isSelected) 2.5.dp else 1.5.dp,
                                color = ringColor,
                            ),
                            modifier = Modifier
                                .size(54.dp)
                                .selectable(
                                    selected = isSelected,
                                    role = Role.RadioButton,
                                    onClick = { onSelect(preset) },
                                )
                                .semantics { contentDescription = name },
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.clearAndSetSemantics {},
                            ) {
                                if (isSelected) {
                                    Icon(
                                        Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = preset.foreground,
                                        modifier = Modifier.size(24.dp),
                                    )
                                } else {
                                    Text(
                                        text = "Aa",
                                        color = preset.foreground,
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }
                            }
                        }
                    }
                }
                repeat(4 - rowPresets.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomAccentPicker(
    currentAccent: Color,
    onAccentSelected: (Color) -> Unit,
) {
    var accentHex by rememberSaveable {
        mutableStateOf(formatHex(currentAccent).removePrefix("#"))
    }
    var accentHsv by rememberSaveable(stateSaver = HsvColorSaver) {
        mutableStateOf((parseHexColor(accentHex) ?: currentAccent).toHsv())
    }
    var isDragging by remember { mutableStateOf(false) }
    LaunchedEffect(currentAccent) {
        if (isDragging) return@LaunchedEffect
        val currentRgb = currentAccent.toArgb() and 0xFFFFFF
        if ((accentHsv.toColor().toArgb() and 0xFFFFFF) != currentRgb) {
            accentHsv = currentAccent.toHsv(
                fallbackHue = accentHsv.hue,
                fallbackSaturation = accentHsv.saturation,
            )
        }
        val parsedHex = parseHexColor(accentHex)
        if (parsedHex != null && (parsedHex.toArgb() and 0xFFFFFF) != currentRgb) {
            accentHex = formatHex(currentAccent).removePrefix("#")
        }
    }
    val parsed = parseHexColor(accentHex)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            CuratedAccentSwatches.forEach { swatch ->
                val isSelected = (swatch.toArgb() and 0xFFFFFF) == (currentAccent.toArgb() and 0xFFFFFF)
                val hexLabel = formatHex(swatch)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .selectable(
                            selected = isSelected,
                            role = Role.RadioButton,
                            onClick = {
                                accentHex = hexLabel.removePrefix("#")
                                accentHsv = swatch.toHsv(
                                    fallbackHue = accentHsv.hue,
                                    fallbackSaturation = accentHsv.saturation,
                                )
                                onAccentSelected(swatch)
                            },
                        )
                        .semantics { contentDescription = hexLabel },
                ) {
                    Surface(
                        shape = CircleShape,
                        color = swatch,
                        border = BorderStroke(
                            width = if (isSelected) 2.5.dp else 1.dp,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                        ),
                        modifier = Modifier.size(36.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isSelected) {
                                Icon(
                                    Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = if (contrastRatio(Color.White, swatch) >= contrastRatio(Color.Black, swatch)) {
                                        Color.White
                                    } else {
                                        Color.Black
                                    },
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        HsvColorWheelPicker(
            hsv = accentHsv,
            onHsvChange = { newHsv ->
                accentHsv = newHsv
                accentHex = formatHex(newHsv.toColor()).removePrefix("#")
            },
            onHsvChangeFinished = { finalHsv ->
                accentHsv = finalHsv
                val color = finalHsv.toColor()
                accentHex = formatHex(color).removePrefix("#")
                onAccentSelected(color)
            },
            onDragStateChange = { dragging ->
                isDragging = dragging
            },
            wheelSize = 160.dp,
        )
        HexColorField(
            label = stringResource(R.string.reader_theme_accent_hex),
            value = accentHex,
            swatchColor = parsed ?: currentAccent,
            isValid = parsed != null,
            onValueChange = { raw ->
                val clean = sanitizeHexInput(raw)
                accentHex = clean
                parseHexColor(clean)?.let { color ->
                    accentHsv = color.toHsv(
                        fallbackHue = accentHsv.hue,
                        fallbackSaturation = accentHsv.saturation,
                    )
                    onAccentSelected(color)
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NightScheduleTimePickerDialog(
    title: String,
    initialMinutes: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val clamped = initialMinutes.coerceIn(0, 1439)
    val state = rememberTimePickerState(
        initialHour = clamped / 60,
        initialMinute = clamped % 60,
        is24Hour = true,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxWidth(),
            ) {
                TimePicker(state = state)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(state.hour * 60 + state.minute) }) {
                Text(stringResource(R.string.reader_theme_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

private enum class CustomColorTarget {
    TEXT,
    PAGE,
}

@Composable
private fun CustomThemeDialog(
    initialTheme: ReaderTheme,
    resolved: ReaderTheme,
    onApply: (ReaderTheme.Custom) -> Unit,
    onDismiss: () -> Unit,
) {
    var textHex by rememberSaveable {
        mutableStateOf(formatHex(initialTheme.foreground).removePrefix("#"))
    }
    var pageHex by rememberSaveable {
        mutableStateOf(formatHex(initialTheme.background).removePrefix("#"))
    }
    var activeTarget by rememberSaveable { mutableStateOf(CustomColorTarget.TEXT) }
    var textHsv by rememberSaveable(stateSaver = HsvColorSaver) {
        mutableStateOf((parseHexColor(textHex) ?: initialTheme.foreground).toHsv())
    }
    var pageHsv by rememberSaveable(stateSaver = HsvColorSaver) {
        mutableStateOf((parseHexColor(pageHex) ?: initialTheme.background).toHsv())
    }

    val parsedText = parseHexColor(textHex)
    val parsedPage = parseHexColor(pageHex)
    val previewTheme = ReaderTheme.Custom(
        background = parsedPage ?: pageHsv.toColor(),
        foreground = parsedText ?: textHsv.toColor(),
    )
    val ratio = contrastRatio(previewTheme.foreground, previewTheme.background)
    val canApply = parsedText != null && parsedPage != null

    // Wrap the dialog in a standard light or dark scheme so inputs, labels,
    // and buttons stay readable even if a zero-contrast custom theme was
    // previously applied; candidate custom colours stay inside the preview card.
    MaterialTheme(
        colorScheme = if (resolved.isDarkPage) darkColorScheme() else lightColorScheme(),
    ) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.reader_theme_custom_title)) },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = previewTheme.background,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.reader_low_light_sample),
                                color = previewTheme.foreground,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Serif,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val footerTint = previewTheme.faded(0.6f)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = stringResource(R.string.footer_page, 12, 340),
                                    color = footerTint,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                LinearProgressIndicator(
                                    progress = { 12f / 340f },
                                    color = footerTint,
                                    trackColor = footerTint.copy(alpha = 0.25f),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(2.dp),
                                )
                            }
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (ratio < 4.5) {
                            Icon(
                                Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Text(
                            text = when {
                                ratio >= 7.0 -> stringResource(R.string.reader_theme_custom_contrast_aaa, ratio)
                                ratio >= 4.5 -> stringResource(R.string.reader_theme_custom_contrast_aa, ratio)
                                else -> stringResource(R.string.reader_theme_custom_contrast_low, ratio)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SegmentedChoiceRow(modifier = Modifier.fillMaxWidth()) {
                        Segment(
                            index = 0,
                            count = 2,
                            selected = activeTarget == CustomColorTarget.TEXT,
                            onClick = { activeTarget = CustomColorTarget.TEXT },
                        ) {
                            Text(stringResource(R.string.reader_theme_custom_text))
                        }
                        Segment(
                            index = 1,
                            count = 2,
                            selected = activeTarget == CustomColorTarget.PAGE,
                            onClick = { activeTarget = CustomColorTarget.PAGE },
                        ) {
                            Text(stringResource(R.string.reader_theme_custom_page))
                        }
                    }
                    HsvColorWheelPicker(
                        hsv = if (activeTarget == CustomColorTarget.TEXT) textHsv else pageHsv,
                        onHsvChange = { newHsv ->
                            val hex = formatHex(newHsv.toColor()).removePrefix("#")
                            if (activeTarget == CustomColorTarget.TEXT) {
                                textHsv = newHsv
                                textHex = hex
                            } else {
                                pageHsv = newHsv
                                pageHex = hex
                            }
                        },
                        wheelSize = 168.dp,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            HexColorField(
                                label = stringResource(R.string.reader_theme_custom_text),
                                value = textHex,
                                swatchColor = previewTheme.foreground,
                                isValid = parsedText != null,
                                onValueChange = { raw ->
                                    val clean = sanitizeHexInput(raw)
                                    textHex = clean
                                    parseHexColor(clean)?.let { color ->
                                        textHsv = color.toHsv(
                                            fallbackHue = textHsv.hue,
                                            fallbackSaturation = textHsv.saturation,
                                        )
                                    }
                                },
                                modifier = Modifier.onFocusChanged {
                                    if (it.isFocused) activeTarget = CustomColorTarget.TEXT
                                },
                            )
                            HexColorField(
                                label = stringResource(R.string.reader_theme_custom_page),
                                value = pageHex,
                                swatchColor = previewTheme.background,
                                isValid = parsedPage != null,
                                onValueChange = { raw ->
                                    val clean = sanitizeHexInput(raw)
                                    pageHex = clean
                                    parseHexColor(clean)?.let { color ->
                                        pageHsv = color.toHsv(
                                            fallbackHue = pageHsv.hue,
                                            fallbackSaturation = pageHsv.saturation,
                                        )
                                    }
                                },
                                modifier = Modifier.onFocusChanged {
                                    if (it.isFocused) activeTarget = CustomColorTarget.PAGE
                                },
                            )
                        }
                        IconButton(
                            onClick = {
                                val previousText = textHex
                                textHex = pageHex
                                pageHex = previousText
                                val previousHsv = textHsv
                                textHsv = pageHsv
                                pageHsv = previousHsv
                            },
                        ) {
                            Icon(
                                Icons.Outlined.SwapVert,
                                contentDescription = stringResource(R.string.reader_theme_custom_swap),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = canApply,
                    onClick = {
                        if (parsedPage != null && parsedText != null) {
                            onApply(ReaderTheme.Custom(background = parsedPage, foreground = parsedText))
                        }
                    },
                ) {
                    Text(stringResource(R.string.reader_theme_custom_apply))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun HexColorField(
    label: String,
    value: String,
    swatchColor: Color,
    isValid: Boolean,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = !isValid && value.isNotEmpty(),
        leadingIcon = {
            Surface(
                shape = CircleShape,
                color = swatchColor,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.size(28.dp),
            ) {}
        },
        prefix = {
            Text(
                text = "#",
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

internal fun sanitizeHexInput(raw: String): String =
    raw.trim()
        .removePrefix("#")
        .uppercase(java.util.Locale.ROOT)

@Composable
private fun ThemeSwatch(
    background: Color,
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(vertical = 2.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = background,
            border = BorderStroke(
                width = if (selected) 3.dp else 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
            ),
            modifier = Modifier.size(44.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.clearAndSetSemantics {},
            ) {
                content()
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The reading face, bundled and imported alike.
 *
 * [enabled] is false in a fixed-layout book, whose pages carry their own
 * typesetting: Readium gates `fontFamily` on a reflowable publication,
 * so opening this menu there would take a tap and change nothing. The
 * chosen face still shows, because it has not been lost — the next book
 * that can be set in it will be.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingFontDropdown(
    selected: ReadingFont,
    imported: List<UserFont>,
    enabled: Boolean,
    onSelected: (ReadingFont) -> Unit,
    onImport: () -> Unit,
    onRemove: (UserFont) -> Unit,
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var pendingRemoval by remember { mutableStateOf<UserFont?>(null) }
    val open = expanded && enabled

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ReadingSectionLabel(stringResource(R.string.reader_font))
        ExposedDropdownMenuBox(
            expanded = open,
            onExpandedChange = { if (enabled) expanded = it },
        ) {
            OutlinedTextField(
                value = selected.displayName(imported),
                onValueChange = {},
                readOnly = true,
                singleLine = true,
                enabled = enabled,
                textStyle = LocalTextStyle.current.copy(
                    fontFamily = selected.readingFamily(imported),
                    fontSize = 18.sp,
                ),
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
                modifier = Modifier
                    .fillMaxWidth()
                    // The anchor takes the same answer, not just the
                    // field. Without it the node keeps its `expandable`
                    // semantics and a screen reader announces a menu
                    // that can be opened, which this one cannot.
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled),
            )
            ExposedDropdownMenu(
                expanded = open,
                onDismissRequest = { expanded = false },
            ) {
                ReaderFont.entries.forEach { font ->
                    val choice = ReadingFont.Bundled(font)
                    val family = remember(font) { font.composeFamily(context.assets) }
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(font.label),
                                fontFamily = family,
                                fontSize = 18.sp,
                            )
                        },
                        trailingIcon = { SelectedMark(choice.id == selected.id) },
                        onClick = {
                            onSelected(choice)
                            expanded = false
                        },
                    )
                }

                imported.forEach { font ->
                    val choice = ReadingFont.Imported(font.digest)
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = font.displayName,
                                fontFamily = rememberImportedFamily(font),
                                fontSize = 18.sp,
                            )
                        },
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SelectedMark(choice.id == selected.id)
                                IconButton(onClick = { pendingRemoval = font }) {
                                    Icon(
                                        Icons.Outlined.Delete,
                                        contentDescription = stringResource(
                                            R.string.reader_font_remove,
                                            font.displayName,
                                        ),
                                    )
                                }
                            }
                        },
                        onClick = {
                            onSelected(choice)
                            expanded = false
                        },
                    )
                }

                DropdownMenuItem(
                    text = { Text(stringResource(R.string.reader_font_add)) },
                    leadingIcon = { Icon(Icons.Outlined.Add, contentDescription = null) },
                    onClick = {
                        expanded = false
                        onImport()
                    },
                )
            }
        }
    }

    pendingRemoval?.let { font ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text(stringResource(R.string.reader_font_remove_title, font.displayName)) },
            // Says plainly what happens, because neither half is
            // guessable: books reading in it fall back rather than break,
            // and the choice is dormant rather than gone, so importing the
            // same file again puts every one of them back.
            text = { Text(stringResource(R.string.reader_font_remove_body)) },
            confirmButton = {
                TextButton(onClick = {
                    onRemove(font)
                    pendingRemoval = null
                }) { Text(stringResource(R.string.reader_font_remove_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoval = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun SelectedMark(selected: Boolean) {
    if (!selected) return
    Icon(
        Icons.Default.Check,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
    )
}

/**
 * A preview face for an imported font, or the default if it will not load.
 *
 * The import path already refuses a file the platform cannot make a
 * [android.graphics.Typeface] of, so this should never fire. It is here
 * because the alternative is throwing inside composition — the settings
 * screen would not fail to draw one row, it would fail to draw at all,
 * and the reader would have no way back to the font that did it.
 */
@OptIn(ExperimentalTextApi::class)
@Composable
private fun rememberImportedFamily(
    font: UserFont,
    weight: FontWeight = FontWeight.Normal,
): FontFamily? = remember(font.id, weight) {
    runCatching {
        val range = font.weightRange
        if (range != null && range.first < range.last) {
            val axis = FontVariation.weight(weight.weight.coerceIn(range))
            FontFamily(Font(font.file, weight = weight, variationSettings = FontVariation.Settings(axis)))
        } else {
            FontFamily(Font(font.file))
        }
    }.getOrNull()
}

/**
 * The name to show for a font, resolving one that is no longer installed.
 *
 * An imported font whose file has gone is shown as the default, because
 * the default is what the page is actually rendering in. The stored id is
 * not drawn as a ghost row and, crucially, is not written over — only the
 * reader picking something replaces it.
 */
@Composable
private fun ReadingFont.displayName(imported: List<UserFont>): String =
    when (val resolved = effective(imported.mapTo(HashSet()) { it.id })) {
        is ReadingFont.Bundled -> stringResource(resolved.font.label)
        is ReadingFont.Imported ->
            imported.first { it.id == resolved.id }.displayName
    }

/** The face to preview a font in, resolving one that is no longer installed. */
@Composable
internal fun ReadingFont.readingFamily(
    imported: List<UserFont>,
    weight: FontWeight = FontWeight.Normal,
): FontFamily? {
    val context = LocalContext.current
    return when (val resolved = effective(imported.mapTo(HashSet()) { it.id })) {
        is ReadingFont.Bundled -> remember(resolved.font, weight) {
            resolved.font.composeFamily(context.assets, weight)
        }
        is ReadingFont.Imported ->
            rememberImportedFamily(imported.first { it.id == resolved.id }, weight)
    }
}

/**
 * How big the text is set.
 *
 * [enabled] is false in a fixed-layout book: Readium gates `fontSize` on
 * a reflowable publication, so the thumb would slide and the page would
 * not move. The stored size still shows, and comes back with the next
 * book that can be resized.
 */
@Composable
fun ReadingFontSizeSlider(value: Double, enabled: Boolean, onChanged: (Double) -> Unit) {
    var sliderValue by remember(value) { mutableFloatStateOf(value.toFloat()) }
    val decreaseFontSize = stringResource(R.string.reader_size_decrease)
    val increaseFontSize = stringResource(R.string.reader_size_increase)
    fun step(delta: Int) {
        val next = PinchResize.sizeAt(PinchResize.positionOf(sliderValue.toDouble()) + delta)
        sliderValue = next.toFloat()
        onChanged(next)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReadingSectionLabel(stringResource(R.string.reader_size))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                enabled = enabled && sliderValue > ReaderPrefs.MIN_FONT_SIZE.toFloat(),
                onClick = { step(-1) },
            ) {
                Text(
                    "A",
                    fontSize = 14.sp,
                    modifier = Modifier.semantics {
                        contentDescription = decreaseFontSize
                    },
                )
            }
            Slider(
                value = sliderValue,
                enabled = enabled,
                onValueChange = { sliderValue = it },
                onValueChangeFinished = { onChanged(sliderValue.toDouble()) },
                valueRange = ReaderPrefs.MIN_FONT_SIZE.toFloat()..ReaderPrefs.MAX_FONT_SIZE.toFloat(),
                steps = ReaderPrefs.FONT_SIZE_SLIDER_STEPS,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            )
            IconButton(
                enabled = enabled && sliderValue < ReaderPrefs.MAX_FONT_SIZE.toFloat(),
                onClick = { step(1) },
            ) {
                Text(
                    "A",
                    fontSize = 26.sp,
                    modifier = Modifier.semantics {
                        contentDescription = increaseFontSize
                    },
                )
            }
        }
    }
}

/** The short name of an edge, for the brightness row and the settings. */
val EdgeBrightness.label: Int
    get() = when (this) {
        EdgeBrightness.OFF -> R.string.brightness_edge_off
        EdgeBrightness.LEFT -> R.string.brightness_edge_left
        EdgeBrightness.RIGHT -> R.string.brightness_edge_right
    }

private const val BRIGHTNESS_STEP = 0.1f
private const val BRIGHTNESS_BOUNDARY_EPSILON = 0.0001f

@Composable
fun rememberActiveBrightness(
    prefs: ReaderPrefs,
    readingTheme: ReaderTheme,
    eInk: Boolean,
    brightnessSwiping: Boolean = false,
    onExpireBrightnessIfNeeded: () -> Unit,
): Float? {
    var checkTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        checkTick++
        onExpireBrightnessIfNeeded()
    }
    LaunchedEffect(Unit) {
        onExpireBrightnessIfNeeded()
    }
    val deadlineMs = prefs.activeBrightnessDeadlineMs(readingTheme)
    LaunchedEffect(deadlineMs, brightnessSwiping, checkTick) {
        val targetMs = deadlineMs ?: return@LaunchedEffect
        if (brightnessSwiping) return@LaunchedEffect
        while (true) {
            val remainingMs = targetMs - System.currentTimeMillis()
            if (remainingMs <= 0L) break
            delay(remainingMs)
        }
        onExpireBrightnessIfNeeded()
    }
    return remember(prefs, readingTheme, eInk, checkTick) {
        prefs.effectiveBrightnessAt(readingTheme, eInk, System.currentTimeMillis())
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReadingBrightnessSlider(
    value: Float?,
    slot: BrightnessSlot = BrightnessSlot.DAY,
    onChanged: (Float?) -> Unit,
) {
    val eInk = LocalEInk.current
    var sliderValue by remember(value, slot) { mutableFloatStateOf(value ?: 0.5f) }
    fun step(delta: Float) {
        val next = when {
            delta < 0f && sliderValue <= BRIGHTNESS_STEP + BRIGHTNESS_BOUNDARY_EPSILON -> 0f
            delta > 0f && sliderValue >= 1f - BRIGHTNESS_STEP - BRIGHTNESS_BOUNDARY_EPSILON -> 1f
            else -> (sliderValue + delta).coerceIn(0f, 1f)
        }
        sliderValue = next
        onChanged(next)
    }
    val labelRes = when (slot) {
        BrightnessSlot.DAY -> R.string.reader_brightness
        BrightnessSlot.DARK -> R.string.reader_brightness_dark
        BrightnessSlot.NIGHT -> R.string.reader_brightness_night
    }
    val isExtraDim = value != null && !eInk && value < ULTRA_DIM_THRESHOLD
    val statusText = when {
        value == null -> stringResource(R.string.reader_brightness_status_system)
        isExtraDim -> stringResource(R.string.reader_brightness_extra_dim)
        else -> NumberFormat.getPercentInstance().format((value * 100).roundToInt() / 100.0)
    }
    val statusColor = if (isExtraDim) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            ReadingSectionLabel(
                text = stringResource(labelRes),
                modifier = Modifier.padding(end = 8.dp),
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelMedium,
                color = statusColor,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                enabled = sliderValue > BRIGHTNESS_BOUNDARY_EPSILON,
                onClick = { step(-BRIGHTNESS_STEP) },
            ) {
                Icon(
                    Icons.Outlined.BrightnessLow,
                    contentDescription = stringResource(R.string.reader_brightness_decrease),
                )
            }
            key(slot) {
                Slider(
                    value = sliderValue,
                    onValueChange = {
                        sliderValue = it
                        onChanged(it)
                    },
                    valueRange = 0f..1f,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                )
            }
            IconButton(
                enabled = sliderValue < 1f - BRIGHTNESS_BOUNDARY_EPSILON,
                onClick = { step(BRIGHTNESS_STEP) },
            ) {
                Icon(
                    Icons.Outlined.BrightnessHigh,
                    contentDescription = stringResource(R.string.reader_brightness_increase),
                )
            }
            IconButton(onClick = { onChanged(null) }) {
                Icon(
                    Icons.Outlined.BrightnessAuto,
                    contentDescription = stringResource(R.string.reader_brightness_system),
                    tint = if (value == null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

/**
 * How a tapped page gets out of the way, in the three motions it can
 * make.
 *
 * A segmented row rather than a switch because the answer stopped being
 * yes or no: a reader who wanted the seamless slide a finger drag gives
 * had no way to ask for it on a tap (#156). What the names describe is
 * the movement, not the machinery behind it — the reader is choosing
 * between a page being lifted, a page sliding across, and a page simply
 * being the next one.
 */
@Composable
fun ReadingPageTurnStyleControl(
    selected: PageTurnStyle,
    onSelected: (PageTurnStyle) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReadingSectionLabel(stringResource(R.string.reader_page_turn_style))
        SegmentedChoiceRow(Modifier.fillMaxWidth()) {
            val options = PageTurnStyle.entries
            options.forEachIndexed { index, style ->
                Segment(
                    index,
                    options.size,
                    selected = selected == style,
                    onClick = { onSelected(style) },
                ) { Text(stringResource(style.label)) }
            }
        }
        Text(
            text = stringResource(selected.detail),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Which edge of the page a vertical swipe changes the brightness from (#393). */
@Composable
fun ReadingBrightnessEdgeControl(
    selected: EdgeBrightness,
    onSelected: (EdgeBrightness) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReadingSectionLabel(stringResource(R.string.settings_brightness_edge))
        SegmentedChoiceRow(Modifier.fillMaxWidth()) {
            val options = EdgeBrightness.entries
            options.forEachIndexed { index, option ->
                Segment(
                    index,
                    options.size,
                    selected = selected == option,
                    onClick = { onSelected(option) },
                ) { Text(stringResource(option.label)) }
            }
        }
        Text(
            text = stringResource(R.string.reader_brightness_edge),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The short name of an orientation, for the reader sheet and the settings. */
val ReaderOrientation.label: Int
    get() = when (this) {
        ReaderOrientation.AUTO -> R.string.reader_orientation_auto
        ReaderOrientation.PORTRAIT -> R.string.reader_orientation_portrait
        ReaderOrientation.LANDSCAPE -> R.string.reader_orientation_landscape
    }

/**
 * Whether the system would obey the orientation lock on this screen.
 * Android 16 judges the whole display, not the app's window, so a split
 * screen on a tablet still counts as large.
 */
@Composable
fun orientationLockHonoured(): Boolean {
    val context = LocalContext.current
    // Read so a fold or display change recomposes the check.
    LocalConfiguration.current
    if (Build.VERSION.SDK_INT < 36) return true
    val display = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
    val smallestDp = minOf(display.width(), display.height()) / context.resources.displayMetrics.density
    return ReaderOrientation.honoured(Build.VERSION.SDK_INT, smallestDp.toInt())
}

/** Whether the reader turns with the phone or stays one way up (#438). */
@Composable
fun ReadingOrientationControl(
    selected: ReaderOrientation,
    onSelected: (ReaderOrientation) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReadingSectionLabel(stringResource(R.string.settings_reader_orientation))
        SegmentedChoiceRow(Modifier.fillMaxWidth()) {
            val options = ReaderOrientation.entries
            options.forEachIndexed { index, option ->
                Segment(
                    index,
                    options.size,
                    selected = selected == option,
                    onClick = { onSelected(option) },
                ) { Text(stringResource(option.label)) }
            }
        }
    }
}

internal val PageTurnStyle.label: Int
    get() = when (this) {
        PageTurnStyle.LIFT -> R.string.reader_page_turn_style_lift
        PageTurnStyle.SLIDE -> R.string.reader_page_turn_style_slide
        PageTurnStyle.NONE -> R.string.reader_page_turn_style_none
    }

internal val PageTurnStyle.detail: Int
    get() = when (this) {
        PageTurnStyle.LIFT -> R.string.reader_page_turn_style_lift_detail
        PageTurnStyle.SLIDE -> R.string.reader_page_turn_style_slide_detail
        PageTurnStyle.NONE -> R.string.reader_page_turn_style_none_detail
    }

@OptIn(ExperimentalTextApi::class)
internal fun ReaderFont.composeFamily(
    assets: android.content.res.AssetManager,
    weight: FontWeight = FontWeight.Normal,
): FontFamily? {
    fun variable(path: String, min: Int) = FontFamily(
        Font(
            path,
            assets,
            weight = weight,
            variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight.coerceIn(min, 900))),
        ),
    )
    return when (this) {
        ReaderFont.LITERATA -> variable("fonts/Literata.ttf", 200)
        ReaderFont.VOLLKORN -> variable("fonts/Vollkorn.ttf", 400)
        ReaderFont.ATKINSON -> FontFamily(
            Font("fonts/AtkinsonHyperlegible-Regular.ttf", assets, weight = FontWeight.Normal),
            Font("fonts/AtkinsonHyperlegible-Bold.ttf", assets, weight = FontWeight.Bold),
        )
        ReaderFont.INTER -> variable("fonts/Inter.ttf", 100)
        ReaderFont.PUBLISHER -> null
    }
}

/*
 * The names these settings go by, mapped where the strings live rather
 * than carried on the enums, which stay pure Kotlin and testable off a
 * device. Same shape as ThemeMode.label and EInkMode.label in Settings.
 */

val ReaderTheme.Preset.label: Int
    get() = when (this) {
        ReaderTheme.Preset.LIGHT -> R.string.reader_theme_light
        ReaderTheme.Preset.SEPIA -> R.string.reader_theme_sepia
        ReaderTheme.Preset.DAY -> R.string.reader_theme_day
        ReaderTheme.Preset.WARM_PAPER -> R.string.reader_theme_warm_paper
        ReaderTheme.Preset.PARCHMENT -> R.string.reader_theme_parchment
        ReaderTheme.Preset.SAND -> R.string.reader_theme_sand
        ReaderTheme.Preset.SAGE -> R.string.reader_theme_sage
        ReaderTheme.Preset.DARK -> R.string.reader_theme_dark
        ReaderTheme.Preset.BLACK -> R.string.reader_theme_black
        ReaderTheme.Preset.AMBER -> R.string.reader_theme_amber
        ReaderTheme.Preset.NIGHT_RED -> R.string.reader_theme_night_red
        ReaderTheme.Preset.CHARCOAL -> R.string.reader_theme_charcoal
        ReaderTheme.Preset.TWILIGHT -> R.string.reader_theme_twilight
        ReaderTheme.Preset.CONSOLE -> R.string.reader_theme_console
        ReaderTheme.Preset.MIDNIGHT -> R.string.reader_theme_midnight
        ReaderTheme.Preset.NOCTURNE -> R.string.reader_theme_nocturne
    }

val ReaderThemeChoice.label: Int
    get() = when (this) {
        ReaderThemeChoice.Preset.FOLLOW_APP -> R.string.reader_theme_auto
        ReaderThemeChoice.Preset.LIGHT -> R.string.reader_theme_light
        ReaderThemeChoice.Preset.SEPIA -> R.string.reader_theme_sepia
        ReaderThemeChoice.Preset.DAY -> R.string.reader_theme_day
        ReaderThemeChoice.Preset.WARM_PAPER -> R.string.reader_theme_warm_paper
        ReaderThemeChoice.Preset.PARCHMENT -> R.string.reader_theme_parchment
        ReaderThemeChoice.Preset.SAND -> R.string.reader_theme_sand
        ReaderThemeChoice.Preset.SAGE -> R.string.reader_theme_sage
        ReaderThemeChoice.Preset.DARK -> R.string.reader_theme_dark
        ReaderThemeChoice.Preset.BLACK -> R.string.reader_theme_black
        ReaderThemeChoice.Preset.AMBER -> R.string.reader_theme_amber
        ReaderThemeChoice.Preset.NIGHT_RED -> R.string.reader_theme_night_red
        ReaderThemeChoice.Preset.CHARCOAL -> R.string.reader_theme_charcoal
        ReaderThemeChoice.Preset.TWILIGHT -> R.string.reader_theme_twilight
        ReaderThemeChoice.Preset.CONSOLE -> R.string.reader_theme_console
        ReaderThemeChoice.Preset.MIDNIGHT -> R.string.reader_theme_midnight
        ReaderThemeChoice.Preset.NOCTURNE -> R.string.reader_theme_nocturne
        is ReaderThemeChoice.Custom -> R.string.reader_theme_custom
    }

val ReaderFont.label: Int
    get() = when (this) {
        ReaderFont.LITERATA -> R.string.reader_font_literata
        ReaderFont.VOLLKORN -> R.string.reader_font_vollkorn
        ReaderFont.ATKINSON -> R.string.reader_font_atkinson
        ReaderFont.INTER -> R.string.reader_font_inter
        ReaderFont.PUBLISHER -> R.string.reader_font_publisher
    }

val ColumnMode.label: Int
    get() = when (this) {
        ColumnMode.AUTO -> R.string.reader_columns_auto
        ColumnMode.ONE -> R.string.reader_columns_one
        ColumnMode.TWO -> R.string.reader_columns_two
    }

val FooterMode.label: Int
    get() = when (this) {
        FooterMode.SMART -> R.string.footer_mode_smart
        FooterMode.PAGES_LEFT_CHAPTER -> R.string.footer_mode_pages_chapter
        FooterMode.TIME_LEFT_BOOK -> R.string.footer_mode_time_book
        FooterMode.CHAPTER_TITLE -> R.string.footer_mode_chapter
        FooterMode.EMPTY -> R.string.footer_mode_empty
        FooterMode.NONE -> R.string.footer_mode_none
    }

val FooterField.label: Int
    get() = when (this) {
        FooterField.PERCENT_READ -> R.string.footer_field_percent
        FooterField.PERCENT_LEFT -> R.string.footer_field_percent_left
        FooterField.PAGE_OF_BOOK -> R.string.footer_field_page
        FooterField.PAGES_LEFT_BOOK -> R.string.footer_field_pages_left_book
        FooterField.TIME_LEFT_BOOK -> R.string.footer_field_time_book
        FooterField.LOCATION -> R.string.footer_field_location
        FooterField.PAGES_LEFT_CHAPTER -> R.string.footer_field_pages_chapter
        FooterField.PAGE_IN_CHAPTER -> R.string.footer_field_page_chapter
        FooterField.PERCENT_READ_CHAPTER -> R.string.footer_field_percent_chapter
        FooterField.PERCENT_LEFT_CHAPTER -> R.string.footer_field_percent_left_chapter
        FooterField.TIME_LEFT_CHAPTER -> R.string.footer_field_time_chapter
        FooterField.CLOCK -> R.string.footer_field_clock
        FooterField.BATTERY -> R.string.footer_field_battery
        FooterField.EMPTY -> R.string.footer_field_empty
    }

@Composable
internal fun marginMultiplierLabel(value: Double?): String {
    val locale = Locale.current
    val format = remember(locale) {
        NumberFormat.getNumberInstance(java.util.Locale.forLanguageTag(locale.toLanguageTag()))
            .apply {
                minimumFractionDigits = 0
                maximumFractionDigits = 2
            }
    }
    return when {
        value == null -> stringResource(R.string.reader_spacing_value_default)
        value == 0.0 -> stringResource(R.string.reader_spacing_value_none)
        else -> stringResource(R.string.reader_margin_multiplier_value, format.format(value))
    }
}

@Composable
internal fun marginDpLabel(value: Double?): String = when {
    value == null -> stringResource(R.string.reader_spacing_value_default)
    value == 0.0 -> stringResource(R.string.reader_spacing_value_none)
    else -> stringResource(R.string.reader_margin_dp_value, value.roundToInt())
}
