package com.chmouel.liseur.ui.reading

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chmouel.liseur.R
import com.chmouel.liseur.container
import com.chmouel.liseur.data.settings.BrightnessTimeout
import com.chmouel.liseur.data.settings.ColumnMode
import com.chmouel.liseur.data.settings.FooterField
import com.chmouel.liseur.data.settings.FooterMode
import com.chmouel.liseur.data.settings.FooterSlot
import com.chmouel.liseur.data.settings.ReaderPrefs
import com.chmouel.liseur.data.settings.ReaderTextAlign
import com.chmouel.liseur.data.settings.ReadingCss
import com.chmouel.liseur.data.settings.TypographyRange
import com.chmouel.liseur.data.settings.justificationHyphenates
import com.chmouel.liseur.data.settings.spacingCommit
import com.chmouel.liseur.data.settings.spacingThumb
import com.chmouel.liseur.reader.chrome.FooterPickTarget
import com.chmouel.liseur.ui.settings.search.SettingsEntries
import com.chmouel.liseur.ui.theme.contrastRatio
import com.chmouel.liseur.ui.theme.isDarkSurface

internal val ReferenceLavenderDark = Color(0xFFCAB8FF)
internal val ReferenceLavenderLight = Color(0xFF563FA1)

internal enum class AdvancedAppearanceTab {
    TYPOGRAPHY,
    LAYOUT,
    PROGRESS,
    BRIGHTNESS,
}

internal val AdvancedAppearanceTab.labelRes: Int
    get() = when (this) {
        AdvancedAppearanceTab.TYPOGRAPHY -> R.string.reader_advanced_tab_typography
        AdvancedAppearanceTab.LAYOUT -> R.string.reader_advanced_tab_layout
        AdvancedAppearanceTab.PROGRESS -> R.string.reader_footer
        AdvancedAppearanceTab.BRIGHTNESS -> R.string.reader_brightness
    }

val BrightnessTimeout.label: Int
    get() = when (this) {
        BrightnessTimeout.NEVER -> R.string.brightness_timeout_never
        BrightnessTimeout.FIFTEEN_MINUTES -> R.string.brightness_timeout_15m
        BrightnessTimeout.THIRTY_MINUTES -> R.string.brightness_timeout_30m
        BrightnessTimeout.ONE_HOUR -> R.string.brightness_timeout_1h
    }

internal data class AdvancedReadingAnchors(
    val lineSpacing: Modifier = Modifier,
    val textAlign: Modifier = Modifier,
    val fontWeight: Modifier = Modifier,
    val letterSpacing: Modifier = Modifier,
    val wordSpacing: Modifier = Modifier,
    val paragraphSpacing: Modifier = Modifier,
    val hyphens: Modifier = Modifier,
    val margins: Modifier = Modifier,
    val syncVerticalMargins: Modifier = Modifier,
    val verticalMargins: Modifier = Modifier,
    val columns: Modifier = Modifier,
    val footer: Modifier = Modifier,
    val brightnessTimeout: Modifier = Modifier,
)

internal data class AdvancedAppearanceFocusTarget(
    val tab: AdvancedAppearanceTab,
    val expandFineSpacing: Boolean = false,
)

internal fun advancedAppearanceFocusTarget(key: String?): AdvancedAppearanceFocusTarget? = when (key) {
    SettingsEntries.LineSpacing.key,
    SettingsEntries.TextAlign.key,
    SettingsEntries.FontWeight.key,
    -> AdvancedAppearanceFocusTarget(AdvancedAppearanceTab.TYPOGRAPHY, expandFineSpacing = false)

    SettingsEntries.LetterSpacing.key,
    SettingsEntries.WordSpacing.key,
    SettingsEntries.ParagraphSpacing.key,
    SettingsEntries.Hyphens.key,
    -> AdvancedAppearanceFocusTarget(AdvancedAppearanceTab.TYPOGRAPHY, expandFineSpacing = true)

    SettingsEntries.Margins.key,
    SettingsEntries.VerticalMargins.key,
    SettingsEntries.SyncVerticalMargins.key,
    SettingsEntries.Columns.key,
    -> AdvancedAppearanceFocusTarget(AdvancedAppearanceTab.LAYOUT)

    SettingsEntries.Footer.key,
    -> AdvancedAppearanceFocusTarget(AdvancedAppearanceTab.PROGRESS)

    SettingsEntries.BrightnessTimeout.key,
    -> AdvancedAppearanceFocusTarget(AdvancedAppearanceTab.BRIGHTNESS)

    else -> null
}

internal data class AdvancedPalette(
    val accent: Color,
    val onAccentFill: Color,
    val accentWash: Color,
    val subtleSurface: Color,
    val pageSurface: Color,
    val pageInk: Color,
    val hairline: Color,
    val mutedText: Color,
    val eInk: Boolean,
)

internal fun resolveAdvancedPalette(
    colorScheme: ColorScheme,
    eInk: Boolean,
): AdvancedPalette {
    if (eInk) {
        return AdvancedPalette(
            accent = colorScheme.primary,
            onAccentFill = colorScheme.onPrimary,
            accentWash = colorScheme.surfaceContainerHigh,
            subtleSurface = colorScheme.surfaceContainerLow,
            pageSurface = colorScheme.surfaceContainerLowest,
            pageInk = colorScheme.onSurface,
            hairline = colorScheme.outline,
            mutedText = colorScheme.onSurfaceVariant,
            eInk = true,
        )
    }
    val darkSurface = isDarkSurface(colorScheme.surface)
    val washAmount = if (darkSurface) 0.16f else 0.22f
    val rawWash = lerp(colorScheme.surface, ReferenceLavenderDark, washAmount)
    val candidate = if (darkSurface) ReferenceLavenderDark else ReferenceLavenderLight
    val accent = when {
        contrastRatio(candidate, colorScheme.surface) >= 4.5 &&
            contrastRatio(candidate, rawWash) >= 4.5 -> candidate
        contrastRatio(colorScheme.primary, colorScheme.surface) >= 4.5 -> colorScheme.primary
        contrastRatio(colorScheme.onSurface, colorScheme.surface) >= 4.5 -> colorScheme.onSurface
        else -> if (darkSurface) Color.White else Color.Black
    }
    val accentWash = if (contrastRatio(accent, rawWash) >= 4.5) {
        rawWash
    } else {
        val contrastWash = lerp(
            colorScheme.surface,
            if (darkSurface) Color.Black else Color.White,
            washAmount,
        )
        if (contrastRatio(accent, contrastWash) >= 4.5) contrastWash else colorScheme.surface
    }
    return AdvancedPalette(
        accent = accent,
        onAccentFill = accent,
        accentWash = accentWash,
        subtleSurface = colorScheme.surfaceContainerLow,
        pageSurface = colorScheme.surfaceContainerLowest,
        pageInk = colorScheme.onSurface,
        hairline = colorScheme.outlineVariant,
        mutedText = colorScheme.onSurfaceVariant,
        eInk = false,
    )
}

internal data class PreviewTypography(
    val lineHeight: Double?,
    val fontWeight: Double?,
    val textAlign: ReaderTextAlign,
    val letterSpacing: Double?,
    val wordSpacing: Double?,
    val paragraphSpacing: Double?,
)

internal fun effectivePreviewTypography(
    prefs: ReaderPrefs,
    readingCss: ReadingCss,
): PreviewTypography {
    if (!readingCss.honoursAnything) {
        return PreviewTypography(
            lineHeight = null,
            fontWeight = null,
            textAlign = ReaderTextAlign.DEFAULT,
            letterSpacing = null,
            wordSpacing = null,
            paragraphSpacing = null,
        )
    }
    return PreviewTypography(
        lineHeight = prefs.lineHeight,
        fontWeight = prefs.fontWeight,
        textAlign = if (readingCss.honoursAlignment) prefs.textAlign else ReaderTextAlign.DEFAULT,
        letterSpacing = if (readingCss.honoursLatinSpacing) prefs.letterSpacing else null,
        wordSpacing = if (readingCss.honoursLatinSpacing) prefs.wordSpacing else null,
        paragraphSpacing = prefs.paragraphSpacing,
    )
}

internal fun countFineTypographyOverrides(prefs: ReaderPrefs, css: ReadingCss): Int {
    if (!css.honoursAnything) return 0
    var count = 0
    if (prefs.paragraphSpacing != null) count++
    if (css.honoursLatinSpacing) {
        if (prefs.letterSpacing != null) count++
        if (prefs.wordSpacing != null) count++
        if (prefs.hyphens != null) count++
    }
    return count
}

internal fun hasTypographyOverrides(prefs: ReaderPrefs, css: ReadingCss): Boolean {
    if (!css.honoursAnything) return false
    if (prefs.lineHeight != null || prefs.fontWeight != null) return true
    if (css.honoursAlignment && prefs.textAlign != ReaderTextAlign.DEFAULT) return true
    return countFineTypographyOverrides(prefs, css) > 0
}

internal fun hasLayoutOverrides(
    prefs: ReaderPrefs,
    readingCss: ReadingCss,
    scrolling: Boolean,
    isAtLeastMediumWidth: Boolean,
): Boolean {
    if (!readingCss.honoursAnything) return false
    val sideModified = prefs.pageMargins != null
    val verticalModified = !scrolling && (
        prefs.topMargin != null ||
            prefs.bottomMargin != null ||
            !prefs.syncVerticalMargins
        )
    val columnsModified = !scrolling &&
        isAtLeastMediumWidth &&
        prefs.columnMode != ColumnMode.Default
    return sideModified || verticalModified || columnsModified
}

internal fun hasProgressOverrides(prefs: ReaderPrefs): Boolean =
    prefs.footerLeft != FooterField.defaultFor(FooterSlot.LEFT) ||
        prefs.footerMode != FooterMode.Default ||
        prefs.footerRight != FooterField.defaultFor(FooterSlot.RIGHT)

internal fun hasBrightnessOverrides(prefs: ReaderPrefs): Boolean =
    prefs.brightnessTimeout != BrightnessTimeout.Default

internal fun hasAppearanceTabOverrides(
    tab: AdvancedAppearanceTab,
    prefs: ReaderPrefs,
    readingCss: ReadingCss = ReadingCss.Unknown,
    scrolling: Boolean = false,
    isAtLeastMediumWidth: Boolean = true,
): Boolean = when (tab) {
    AdvancedAppearanceTab.TYPOGRAPHY -> hasTypographyOverrides(prefs, readingCss)
    AdvancedAppearanceTab.LAYOUT -> hasLayoutOverrides(
        prefs = prefs,
        readingCss = readingCss,
        scrolling = scrolling,
        isAtLeastMediumWidth = isAtLeastMediumWidth,
    )
    AdvancedAppearanceTab.PROGRESS -> hasProgressOverrides(prefs)
    AdvancedAppearanceTab.BRIGHTNESS -> hasBrightnessOverrides(prefs)
}

internal fun resetTypographySection(
    readingCss: ReadingCss,
    fineTypography: FineTypographyActions,
    onLineHeightChanged: (Double?) -> Unit,
) {
    if (!readingCss.honoursAnything) return
    onLineHeightChanged(null)
    fineTypography.onFontWeightChanged(null)
    if (readingCss.honoursAlignment) {
        fineTypography.onTextAlignChanged(ReaderTextAlign.DEFAULT)
    }
    fineTypography.onParagraphSpacingChanged(null)
    if (readingCss.honoursLatinSpacing) {
        fineTypography.onLetterSpacingChanged(null)
        fineTypography.onWordSpacingChanged(null)
        fineTypography.onHyphensChanged(null)
    }
}

internal fun resetLayoutSection(
    prefs: ReaderPrefs,
    readingCss: ReadingCss,
    scrolling: Boolean,
    isAtLeastMediumWidth: Boolean,
    onPageMarginsChanged: (Double?) -> Unit,
    onVerticalMarginsChanged: (Double?) -> Unit,
    onSyncVerticalMarginsChanged: (Boolean) -> Unit,
    onColumnModeChanged: (ColumnMode) -> Unit,
) {
    if (!readingCss.honoursAnything) return
    if (prefs.pageMargins != null) {
        onPageMarginsChanged(null)
    }
    if (!scrolling) {
        if (!prefs.syncVerticalMargins) {
            onSyncVerticalMarginsChanged(true)
        }
        if (prefs.topMargin != null || prefs.bottomMargin != null) {
            onVerticalMarginsChanged(null)
        }
        if (isAtLeastMediumWidth && prefs.columnMode != ColumnMode.Default) {
            onColumnModeChanged(ColumnMode.Default)
        }
    }
}

internal fun resetProgressSection(
    onFooterModeChanged: (FooterMode) -> Unit,
    onFooterFieldChanged: (FooterSlot, FooterField) -> Unit,
) {
    onFooterFieldChanged(FooterSlot.LEFT, FooterField.defaultFor(FooterSlot.LEFT))
    onFooterModeChanged(FooterMode.Default)
    onFooterFieldChanged(FooterSlot.RIGHT, FooterField.defaultFor(FooterSlot.RIGHT))
}

internal fun resetAppearanceTab(
    tab: AdvancedAppearanceTab,
    prefs: ReaderPrefs,
    readingCss: ReadingCss = ReadingCss.Unknown,
    scrolling: Boolean = false,
    isAtLeastMediumWidth: Boolean = true,
    fineTypography: FineTypographyActions,
    onLineHeightChanged: (Double?) -> Unit,
    onPageMarginsChanged: (Double?) -> Unit,
    onVerticalMarginsChanged: (Double?) -> Unit,
    onSyncVerticalMarginsChanged: (Boolean) -> Unit,
    onColumnModeChanged: (ColumnMode) -> Unit,
    onFooterModeChanged: (FooterMode) -> Unit,
    onFooterFieldChanged: (FooterSlot, FooterField) -> Unit,
    onBrightnessTimeoutChanged: (BrightnessTimeout) -> Unit = {},
) {
    when (tab) {
        AdvancedAppearanceTab.TYPOGRAPHY -> resetTypographySection(
            readingCss = readingCss,
            fineTypography = fineTypography,
            onLineHeightChanged = onLineHeightChanged,
        )
        AdvancedAppearanceTab.LAYOUT -> resetLayoutSection(
            prefs = prefs,
            readingCss = readingCss,
            scrolling = scrolling,
            isAtLeastMediumWidth = isAtLeastMediumWidth,
            onPageMarginsChanged = onPageMarginsChanged,
            onVerticalMarginsChanged = onVerticalMarginsChanged,
            onSyncVerticalMarginsChanged = onSyncVerticalMarginsChanged,
            onColumnModeChanged = onColumnModeChanged,
        )
        AdvancedAppearanceTab.PROGRESS -> resetProgressSection(
            onFooterModeChanged = onFooterModeChanged,
            onFooterFieldChanged = onFooterFieldChanged,
        )
        AdvancedAppearanceTab.BRIGHTNESS -> onBrightnessTimeoutChanged(BrightnessTimeout.Default)
    }
}

/**
 * Steps a nullable spacing or margin by [delta] notches (-1 or +1).
 *
 * When [current] is null (Default), stepping starts from [defaultThumb]:
 * one notch away from it, in the direction of the tap. With the default
 * thumb at [TypographyRange.min] that commits `range.min` below and the
 * first positive notch above, so both an explicit zero and positive
 * adjustments are reachable in one tap without a separate toggle button.
 */
internal fun stepSpacingValue(
    current: Double?,
    range: TypographyRange.Slider,
    delta: Int,
    defaultThumb: Double = range.min,
): Double {
    if (current == null && defaultThumb == range.min) {
        val targetTick = if (delta < 0) 0 else 1.coerceAtMost(range.tickCount)
        return range.min + targetTick * range.increment
    }
    val nextTick = (range.tickOf(current ?: defaultThumb) + delta).coerceIn(0, range.tickCount)
    return range.min + nextTick * range.increment
}

internal fun applyWordSpacingPreview(
    text: String,
    wordSpacing: Double?,
    baseLetterSpacing: TextUnit = TextUnit.Unspecified,
): AnnotatedString {
    if (wordSpacing == null || wordSpacing <= 0.0) return AnnotatedString(text)
    val baseEm = if (baseLetterSpacing != TextUnit.Unspecified) baseLetterSpacing.value.toDouble() else 0.0
    val extraEm = (baseEm + wordSpacing * 0.45).em
    return buildAnnotatedString {
        text.forEach { ch ->
            if (ch == ' ') {
                withStyle(SpanStyle(letterSpacing = extraEm)) {
                    append(' ')
                }
            } else {
                append(ch)
            }
        }
    }
}

internal fun previewUsesTwoColumns(
    columnMode: ColumnMode,
    scrolling: Boolean,
    isAtLeastMediumWidth: Boolean,
): Boolean = !scrolling && isAtLeastMediumWidth && columnMode != ColumnMode.ONE

@Composable
internal fun AdvancedSectionResetButton(
    palette: AdvancedPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(6.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.Restore,
            contentDescription = null,
            tint = palette.accent,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = stringResource(R.string.reader_advanced_reset_section),
            style = MaterialTheme.typography.labelLarge,
            color = palette.accent,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
internal fun <T> AdvancedTabStrip(
    tabs: List<T>,
    selectedTab: T,
    palette: AdvancedPalette,
    labelRes: (T) -> Int,
    hasOverrides: (T) -> Boolean,
    onSelectTab: (T) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    showReset: Boolean = false,
    onReset: (() -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
                    .padding(contentPadding)
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                tabs.forEach { tab ->
                    val selected = tab == selectedTab
                    val modified = hasOverrides(tab)
                    val label = stringResource(labelRes(tab))
                    val bringIntoViewRequester = remember { BringIntoViewRequester() }
                    LaunchedEffect(selected) {
                        if (selected) bringIntoViewRequester.bringIntoView()
                    }
                    Column(
                        modifier = Modifier
                            .bringIntoViewRequester(bringIntoViewRequester)
                            .width(IntrinsicSize.Max)
                            .heightIn(min = 48.dp)
                            .selectable(
                                selected = selected,
                                role = Role.Tab,
                                onClick = { onSelectTab(tab) },
                            )
                            .padding(horizontal = 10.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Spacer(Modifier.height(2.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) {
                                    if (palette.eInk) MaterialTheme.colorScheme.onSurface else palette.accent
                                } else {
                                    palette.mutedText
                                },
                                maxLines = 1,
                            )
                            if (modified) {
                                Box(
                                    modifier = Modifier
                                        .size(5.dp)
                                        .background(
                                            color = if (selected) palette.accent else palette.accent.copy(alpha = 0.7f),
                                            shape = CircleShape,
                                        ),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                                .background(
                                    color = if (selected) palette.accent else Color.Transparent,
                                    shape = RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp),
                                ),
                        )
                    }
                }
            }
            if (showReset && onReset != null) {
                AdvancedSectionResetButton(
                    palette = palette,
                    onClick = onReset,
                    modifier = Modifier.padding(end = 12.dp),
                )
            }
        }
        HorizontalDivider(
            thickness = if (palette.eInk) 1.dp else 0.5.dp,
            color = palette.hairline,
        )
    }
}

@Composable
internal fun SectionHairline(palette: AdvancedPalette) {
    HorizontalDivider(
        thickness = if (palette.eInk) 1.dp else 0.5.dp,
        color = palette.hairline,
    )
}

@Composable
internal fun AdvancedTypographySection(
    prefs: ReaderPrefs,
    readingCss: ReadingCss,
    palette: AdvancedPalette,
    fineTypography: FineTypographyActions,
    onLineHeightChanged: (Double?) -> Unit,
    showPreview: Boolean = true,
    onFontWeightPreview: ((PendingFontWeight?) -> Unit)? = null,
    fineSpacingExpanded: Boolean? = null,
    onFineSpacingExpandedChange: ((Boolean) -> Unit)? = null,
    anchors: AdvancedReadingAnchors = AdvancedReadingAnchors(),
) {
    val enabled = readingCss.honoursAnything
    val latinOnly = enabled && readingCss.honoursLatinSpacing
    val fineOverridesCount = countFineTypographyOverrides(prefs, readingCss)
    var internalFineExpanded by rememberSaveable { mutableStateOf(false) }
    val isFineExpanded = fineSpacingExpanded ?: internalFineExpanded
    val setFineExpanded: (Boolean) -> Unit = onFineSpacingExpandedChange ?: { internalFineExpanded = it }

    var previewWeight by remember(prefs.fontWeight) { mutableStateOf<PendingFontWeight?>(null) }
    val currentFontWeightPreview by rememberUpdatedState(onFontWeightPreview)
    DisposableEffect(Unit) {
        onDispose { currentFontWeightPreview?.invoke(null) }
    }
    if (showPreview) {
        TypographyLivePreview(
            prefs = previewWeight?.let { prefs.copy(fontWeight = it.value) } ?: prefs,
            readingCss = readingCss,
            palette = palette,
        )
    }

    // A stored lineHeight outside the three presets leaves all segments unselected on purpose
    val lineSpacingOptions = listOf(
        R.string.reader_spacing_compact to 1.2,
        R.string.reader_spacing_default to null,
        R.string.reader_spacing_relaxed to 1.8,
    )
    FlatLabeledChoiceGroup(
        label = stringResource(R.string.reader_line_spacing),
        palette = palette,
        modifier = anchors.lineSpacing,
    ) {
        FlatChoiceRow(palette = palette) {
            lineSpacingOptions.forEach { (labelRes, optionValue) ->
                FlatChoiceSegment(
                    text = stringResource(labelRes),
                    selected = prefs.lineHeight == optionValue,
                    enabled = enabled,
                    palette = palette,
                    onClick = { onLineHeightChanged(optionValue) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    SectionHairline(palette)

    val alignEnabled = enabled && readingCss.honoursAlignment
    val alignNote = when {
        !enabled -> null
        !readingCss.honoursAlignment -> stringResource(R.string.reader_typography_not_in_cjk)
        readingCss == ReadingCss.Unknown -> stringResource(R.string.reader_typography_align_scope)
        else -> null
    }
    val alignOptions = listOf(
        ReaderTextAlign.DEFAULT to R.string.reader_text_align_default,
        ReaderTextAlign.RAGGED to R.string.reader_text_align_ragged,
        ReaderTextAlign.JUSTIFIED to R.string.reader_text_align_justified,
    )
    FlatLabeledChoiceGroup(
        label = stringResource(R.string.reader_text_align),
        palette = palette,
        note = alignNote,
        modifier = anchors.textAlign,
    ) {
        FlatChoiceRow(palette = palette) {
            alignOptions.forEach { (align, labelRes) ->
                FlatChoiceSegment(
                    text = stringResource(labelRes),
                    selected = prefs.textAlign == align,
                    enabled = alignEnabled,
                    palette = palette,
                    onClick = { fineTypography.onTextAlignChanged(align) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    SectionHairline(palette)

    CompactSpacingControl(
        label = stringResource(R.string.reader_font_weight),
        value = prefs.fontWeight,
        range = TypographyRange.FONT_WEIGHT,
        defaultThumb = 1.0,
        enabled = enabled,
        note = null,
        palette = palette,
        modifier = anchors.fontWeight,
        formatValue = { weight ->
            weight?.let { previewFontWeight(it).weight.toString() }
                ?: stringResource(R.string.reader_spacing_value_default)
        },
        onPreviewChanged = {
            previewWeight = PendingFontWeight(it)
            onFontWeightPreview?.invoke(previewWeight)
        },
        onChanged = {
            val pending = PendingFontWeight(it).takeIf { p -> p.value != prefs.fontWeight }
            previewWeight = pending
            onFontWeightPreview?.invoke(pending)
            fineTypography.onFontWeightChanged(it)
        },
    )

    SectionHairline(palette)

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable(
                    role = Role.Button,
                    onClick = { setFineExpanded(!isFineExpanded) },
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.reader_advanced_fine_spacing),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (fineOverridesCount > 0) {
                    Text(
                        text = stringResource(R.string.reader_advanced_overrides_active, fineOverridesCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (palette.eInk) palette.onAccentFill else palette.accent,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .background(
                                color = if (palette.eInk) palette.accent else palette.accentWash,
                                shape = RoundedCornerShape(4.dp),
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Icon(
                    imageVector = if (isFineExpanded) {
                        Icons.Outlined.ExpandLess
                    } else {
                        Icons.Outlined.ExpandMore
                    },
                    contentDescription = stringResource(
                        if (isFineExpanded) {
                            R.string.settings_section_expanded
                        } else {
                            R.string.settings_section_collapsed
                        },
                    ),
                    tint = palette.mutedText,
                )
            }
        }

        val fineContent: @Composable () -> Unit = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                CompactSpacingControl(
                    label = stringResource(R.string.reader_letter_spacing),
                    value = prefs.letterSpacing,
                    range = TypographyRange.LETTER_SPACING,
                    enabled = latinOnly,
                    note = null,
                    palette = palette,
                    onChanged = fineTypography.onLetterSpacingChanged,
                    modifier = anchors.letterSpacing,
                )

                CompactSpacingControl(
                    label = stringResource(R.string.reader_word_spacing),
                    value = prefs.wordSpacing,
                    range = TypographyRange.WORD_SPACING,
                    enabled = latinOnly,
                    note = latinNote(readingCss, enabled),
                    palette = palette,
                    onChanged = fineTypography.onWordSpacingChanged,
                    modifier = anchors.wordSpacing,
                )

                CompactSpacingControl(
                    label = stringResource(R.string.reader_paragraph_spacing),
                    value = prefs.paragraphSpacing,
                    range = TypographyRange.PARAGRAPH_SPACING,
                    enabled = enabled,
                    note = null,
                    palette = palette,
                    onChanged = fineTypography.onParagraphSpacingChanged,
                    modifier = anchors.paragraphSpacing,
                )

                val hyphensNote = stringResource(R.string.reader_hyphens_justified_note)
                    .takeIf { latinOnly && justificationHyphenates(prefs.textAlign, prefs.hyphens) }
                val hyphensOptions = listOf(
                    null to R.string.reader_hyphens_default,
                    false to R.string.reader_hyphens_off,
                    true to R.string.reader_hyphens_on,
                )
                FlatLabeledChoiceGroup(
                    label = stringResource(R.string.reader_hyphens),
                    palette = palette,
                    note = hyphensNote,
                    modifier = anchors.hyphens,
                ) {
                    FlatChoiceRow(palette = palette) {
                        hyphensOptions.forEach { (choice, labelRes) ->
                            FlatChoiceSegment(
                                text = stringResource(labelRes),
                                selected = prefs.hyphens == choice,
                                enabled = latinOnly,
                                palette = palette,
                                onClick = { fineTypography.onHyphensChanged(choice) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        if (palette.eInk) {
            if (isFineExpanded) fineContent()
        } else {
            AnimatedVisibility(visible = isFineExpanded) {
                fineContent()
            }
        }
    }
}

@Composable
private fun TypographyLivePreview(
    prefs: ReaderPrefs,
    readingCss: ReadingCss,
    palette: AdvancedPalette,
) {
    val context = LocalContext.current
    val imported by remember(context) { context.container.userFonts.fonts }
        .collectAsStateWithLifecycle()
    val effective = remember(prefs, readingCss) {
        effectivePreviewTypography(prefs, readingCss)
    }
    val family = prefs.font.readingFamily(imported, previewFontWeight(effective.fontWeight)) ?: FontFamily.Serif
    val baseSp = 15.0
    val paragraphGap = with(LocalDensity.current) {
        previewParagraphGapSp(effective.paragraphSpacing, baseSp).sp.toDp()
    }
    val customised = hasTypographyOverrides(prefs, readingCss)

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = palette.pageSurface,
        border = BorderStroke(if (palette.eInk) 1.dp else 0.75.dp, palette.hairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.subtleSurface)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.reader_preview_title),
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.mutedText,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (customised) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .background(palette.accent, CircleShape),
                        )
                    }
                    Text(
                        text = stringResource(
                            if (customised) {
                                R.string.reader_advanced_customised
                            } else {
                                R.string.reader_advanced_publisher_default
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        fontStyle = if (customised) FontStyle.Normal else FontStyle.Italic,
                        fontWeight = if (customised) FontWeight.Medium else FontWeight.Normal,
                        color = if (customised) palette.accent else palette.mutedText,
                    )
                }
            }
            HorizontalDivider(
                thickness = if (palette.eInk) 1.dp else 0.5.dp,
                color = palette.hairline,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(paragraphGap),
            ) {
                val letterSpacing = previewLetterSpacing(effective.letterSpacing)
                listOf(
                    R.string.reader_preview_body,
                    R.string.reader_preview_body_second,
                ).forEach { bodyRes ->
                    val raw = stringResource(bodyRes)
                    val styledText = remember(raw, effective.wordSpacing, letterSpacing) {
                        applyWordSpacingPreview(raw, effective.wordSpacing, letterSpacing)
                    }
                    Text(
                        text = styledText,
                        color = palette.pageInk,
                        fontFamily = family,
                        fontSize = baseSp.sp,
                        fontWeight = previewFontWeight(effective.fontWeight),
                        letterSpacing = letterSpacing,
                        lineHeight = (baseSp * (effective.lineHeight ?: 1.4)).sp,
                        textAlign = previewTextAlign(effective.textAlign),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun AdvancedLayoutSection(
    prefs: ReaderPrefs,
    scrolling: Boolean,
    enabled: Boolean,
    showColumns: Boolean,
    palette: AdvancedPalette,
    onPageMarginsChanged: (Double?) -> Unit,
    onTopMarginChanged: (Double?) -> Unit,
    onBottomMarginChanged: (Double?) -> Unit,
    onVerticalMarginsChanged: (Double?) -> Unit,
    onSyncVerticalMarginsChanged: (Boolean) -> Unit,
    onColumnModeChanged: (ColumnMode) -> Unit,
    anchors: AdvancedReadingAnchors = AdvancedReadingAnchors(),
) {
    PageLayoutLivePreview(
        pageMargins = prefs.pageMargins,
        topMargin = prefs.topMargin,
        bottomMargin = prefs.bottomMargin,
        columnMode = prefs.columnMode,
        scrolling = scrolling,
        showColumns = showColumns,
        palette = palette,
    )

    CompactSpacingControl(
        label = stringResource(R.string.reader_side_margins),
        value = prefs.pageMargins,
        range = TypographyRange.PAGE_MARGINS,
        enabled = enabled,
        note = null,
        palette = palette,
        onChanged = onPageMarginsChanged,
        formatValue = { marginMultiplierLabel(it) },
        modifier = anchors.margins,
    )

    if (!scrolling) {
        SectionHairline(palette)

        FlatSwitchRow(
            title = stringResource(R.string.reader_sync_vertical_margins),
            subtitle = null,
            checked = prefs.syncVerticalMargins,
            enabled = enabled,
            onCheckedChange = onSyncVerticalMarginsChanged,
            modifier = anchors.syncVerticalMargins,
        )

        Column(
            modifier = anchors.verticalMargins,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (prefs.syncVerticalMargins) {
                CompactSpacingControl(
                    label = stringResource(R.string.reader_vertical_margins),
                    value = prefs.topMargin,
                    range = TypographyRange.VERTICAL_MARGINS,
                    enabled = enabled,
                    note = null,
                    palette = palette,
                    onChanged = onVerticalMarginsChanged,
                    formatValue = { marginDpLabel(it) },
                )
            } else {
                CompactSpacingControl(
                    label = stringResource(R.string.reader_top_margin),
                    value = prefs.topMargin,
                    range = TypographyRange.VERTICAL_MARGINS,
                    enabled = enabled,
                    note = null,
                    palette = palette,
                    onChanged = onTopMarginChanged,
                    formatValue = { marginDpLabel(it) },
                )
                CompactSpacingControl(
                    label = stringResource(R.string.reader_bottom_margin),
                    value = prefs.bottomMargin,
                    range = TypographyRange.VERTICAL_MARGINS,
                    enabled = enabled,
                    note = null,
                    palette = palette,
                    onChanged = onBottomMarginChanged,
                    formatValue = { marginDpLabel(it) },
                )
            }
        }
    }

    if (showColumns) {
        SectionHairline(palette)

        FlatLabeledChoiceGroup(
            label = stringResource(R.string.reader_columns),
            palette = palette,
            modifier = anchors.columns,
        ) {
            FlatChoiceRow(palette = palette) {
                ColumnMode.entries.forEach { mode ->
                    FlatChoiceSegment(
                        text = stringResource(mode.label),
                        selected = prefs.columnMode == mode,
                        enabled = enabled,
                        palette = palette,
                        onClick = { onColumnModeChanged(mode) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun PageLayoutLivePreview(
    pageMargins: Double?,
    topMargin: Double?,
    bottomMargin: Double?,
    columnMode: ColumnMode,
    scrolling: Boolean,
    showColumns: Boolean,
    palette: AdvancedPalette,
) {
    val sideMultiplier = (pageMargins ?: 1.0).coerceIn(0.0, 4.0).toFloat()
    val effectiveTopDp = (topMargin ?: ReaderPrefs.DEFAULT_VERTICAL_MARGIN_DP).coerceIn(0.0, 64.0).toFloat()
    val effectiveBottomDp = (bottomMargin ?: ReaderPrefs.DEFAULT_VERTICAL_MARGIN_DP).coerceIn(0.0, 64.0).toFloat()
    val twoColumns = previewUsesTwoColumns(
        columnMode = columnMode,
        scrolling = scrolling,
        isAtLeastMediumWidth = showColumns,
    )

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = palette.subtleSurface,
        border = BorderStroke(if (palette.eInk) 1.dp else 0.75.dp, palette.hairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(if (twoColumns) 88.dp else 68.dp)
                    .height(84.dp)
                    .background(palette.pageSurface, RoundedCornerShape(4.dp))
                    .border(
                        width = 1.dp,
                        color = palette.hairline,
                        shape = RoundedCornerShape(4.dp),
                    ),
            ) {
                val inkColor = palette.pageInk.copy(alpha = if (palette.eInk) 0.85f else 0.55f)
                val guideColor = palette.accent.copy(alpha = if (palette.eInk) 0.6f else 0.35f)
                val sideModified = pageMargins != null
                val verticalModified = !scrolling && (topMargin != null || bottomMargin != null)

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val sideInset = (size.width * 0.06f) + (sideMultiplier / 4f) * (size.width * 0.26f)
                    val topInset = if (scrolling) {
                        size.height * 0.06f
                    } else {
                        (size.height * 0.06f) + (effectiveTopDp / 64f) * (size.height * 0.28f)
                    }
                    val bottomInset = if (scrolling) {
                        size.height * 0.06f
                    } else {
                        (size.height * 0.06f) + (effectiveBottomDp / 64f) * (size.height * 0.28f)
                    }

                    if (sideModified) {
                        drawLine(
                            color = guideColor,
                            start = Offset(sideInset, 0f),
                            end = Offset(sideInset, size.height),
                            strokeWidth = 1.dp.toPx(),
                        )
                        drawLine(
                            color = guideColor,
                            start = Offset(size.width - sideInset, 0f),
                            end = Offset(size.width - sideInset, size.height),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }
                    if (verticalModified) {
                        drawLine(
                            color = guideColor,
                            start = Offset(0f, topInset),
                            end = Offset(size.width, topInset),
                            strokeWidth = 1.dp.toPx(),
                        )
                        drawLine(
                            color = guideColor,
                            start = Offset(0f, size.height - bottomInset),
                            end = Offset(size.width, size.height - bottomInset),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }

                    val contentWidth = (size.width - sideInset * 2f).coerceAtLeast(4f)
                    val contentHeight = (size.height - topInset - bottomInset).coerceAtLeast(4f)
                    val lineCount = 7
                    val strokeH = 2.dp.toPx()
                    val stepY = contentHeight / lineCount.toFloat()

                    val cols = if (twoColumns) 2 else 1
                    val colGap = if (twoColumns) 6.dp.toPx() else 0f
                    val colWidth = ((contentWidth - colGap) / cols).coerceAtLeast(2f)

                    for (col in 0 until cols) {
                        val startX = sideInset + col * (colWidth + colGap)
                        for (i in 0 until lineCount) {
                            val y = topInset + i * stepY + strokeH / 2f
                            if (y + strokeH <= size.height - bottomInset + 1f) {
                                val fraction = if (i == lineCount - 1) 0.68f else 1f
                                drawRoundRect(
                                    color = inkColor,
                                    topLeft = Offset(startX, y),
                                    size = Size(colWidth * fraction, strokeH),
                                    cornerRadius = CornerRadius(strokeH / 2f, strokeH / 2f),
                                )
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(
                        if (scrolling) {
                            R.string.reader_advanced_layout_scrolled
                        } else {
                            R.string.reader_advanced_layout_paged
                        },
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.mutedText,
                )
                LayoutMetricRow(
                    label = stringResource(R.string.reader_side_margins),
                    value = marginMultiplierLabel(pageMargins),
                    overridden = pageMargins != null,
                    palette = palette,
                )
                if (!scrolling) {
                    val verticalSummary = if (topMargin == bottomMargin) {
                        marginDpLabel(topMargin)
                    } else {
                        "${marginDpLabel(topMargin)} / ${marginDpLabel(bottomMargin)}"
                    }
                    LayoutMetricRow(
                        label = stringResource(R.string.reader_vertical_margins),
                        value = verticalSummary,
                        overridden = topMargin != null || bottomMargin != null,
                        palette = palette,
                    )
                }
                if (showColumns) {
                    LayoutMetricRow(
                        label = stringResource(R.string.reader_columns),
                        value = stringResource(columnMode.label),
                        overridden = columnMode != ColumnMode.Default,
                        palette = palette,
                    )
                }
            }
        }
    }
}

@Composable
private fun LayoutMetricRow(
    label: String,
    value: String,
    overridden: Boolean,
    palette: AdvancedPalette,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = palette.mutedText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontStyle = if (overridden) FontStyle.Normal else FontStyle.Italic,
            fontWeight = if (overridden) FontWeight.SemiBold else FontWeight.Normal,
            color = if (overridden) palette.accent else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
internal fun AdvancedProgressSection(
    footerMode: FooterMode,
    footerLeft: FooterField,
    footerRight: FooterField,
    palette: AdvancedPalette,
    onModeSelected: (FooterMode) -> Unit,
    onFieldSelected: (FooterSlot, FooterField) -> Unit,
    anchors: AdvancedReadingAnchors = AdvancedReadingAnchors(),
) {
    var selectedTarget by rememberSaveable { mutableStateOf(FooterPickTarget.MIDDLE) }
    val footerHidden = footerMode == FooterMode.NONE

    Column(
        modifier = anchors.footer.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = palette.pageSurface,
            border = BorderStroke(if (palette.eInk) 1.dp else 0.75.dp, palette.hairline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .height(2.dp)
                            .background(palette.pageInk.copy(alpha = 0.16f), CircleShape),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.64f)
                            .height(2.dp)
                            .background(palette.pageInk.copy(alpha = 0.16f), CircleShape),
                    )
                }

                HorizontalDivider(
                    thickness = if (palette.eInk) 1.dp else 0.5.dp,
                    color = palette.hairline,
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .selectableGroup(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FooterDiagramSlot(
                        slotTitle = stringResource(R.string.reader_advanced_footer_slot_left),
                        sampleText = footerFieldSample(footerLeft),
                        showBatteryIcon = footerLeft == FooterField.BATTERY,
                        selected = selectedTarget == FooterPickTarget.LEFT,
                        dimmed = footerHidden,
                        alignment = Alignment.Start,
                        palette = palette,
                        onClick = { selectedTarget = FooterPickTarget.LEFT },
                        modifier = Modifier.weight(1f),
                    )

                    Box(
                        modifier = Modifier
                            .width(if (palette.eInk) 1.dp else 0.5.dp)
                            .fillMaxHeight()
                            .background(palette.hairline),
                    )

                    FooterDiagramSlot(
                        slotTitle = stringResource(R.string.reader_advanced_footer_slot_centre),
                        sampleText = if (footerHidden) {
                            stringResource(R.string.reader_advanced_footer_hidden)
                        } else {
                            footerModeSample(footerMode)
                        },
                        showBatteryIcon = false,
                        selected = selectedTarget == FooterPickTarget.MIDDLE,
                        dimmed = footerHidden,
                        alignment = Alignment.CenterHorizontally,
                        palette = palette,
                        onClick = { selectedTarget = FooterPickTarget.MIDDLE },
                        modifier = Modifier.weight(1.35f),
                    )

                    Box(
                        modifier = Modifier
                            .width(if (palette.eInk) 1.dp else 0.5.dp)
                            .fillMaxHeight()
                            .background(palette.hairline),
                    )

                    FooterDiagramSlot(
                        slotTitle = stringResource(R.string.reader_advanced_footer_slot_right),
                        sampleText = footerFieldSample(footerRight),
                        showBatteryIcon = footerRight == FooterField.BATTERY,
                        selected = selectedTarget == FooterPickTarget.RIGHT,
                        dimmed = footerHidden,
                        alignment = Alignment.End,
                        palette = palette,
                        onClick = { selectedTarget = FooterPickTarget.RIGHT },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(
                    when (selectedTarget) {
                        FooterPickTarget.LEFT -> R.string.footer_pick_left
                        FooterPickTarget.MIDDLE -> R.string.footer_pick_middle
                        FooterPickTarget.RIGHT -> R.string.footer_pick_right
                    },
                ),
                style = MaterialTheme.typography.labelLarge,
                color = palette.mutedText,
            )

            Surface(
                shape = RoundedCornerShape(8.dp),
                color = palette.subtleSurface,
                border = BorderStroke(if (palette.eInk) 1.dp else 0.5.dp, palette.hairline),
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
            ) {
                Column {
                    if (selectedTarget == FooterPickTarget.MIDDLE) {
                        FooterMode.entries.forEachIndexed { index, entry ->
                            if (index > 0) {
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = palette.hairline,
                                )
                            }
                            FooterChoiceRow(
                                label = stringResource(entry.label),
                                sample = footerModeSample(entry),
                                selected = entry == footerMode,
                                palette = palette,
                                onClick = { onModeSelected(entry) },
                            )
                        }
                    } else {
                        val slot = if (selectedTarget == FooterPickTarget.LEFT) {
                            FooterSlot.LEFT
                        } else {
                            FooterSlot.RIGHT
                        }
                        val currentField = if (slot == FooterSlot.LEFT) footerLeft else footerRight
                        FooterField.entries.forEachIndexed { index, entry ->
                            if (index > 0) {
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = palette.hairline,
                                )
                            }
                            FooterChoiceRow(
                                label = stringResource(entry.label),
                                sample = footerFieldSample(entry),
                                selected = entry == currentField,
                                palette = palette,
                                onClick = { onFieldSelected(slot, entry) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FooterDiagramSlot(
    slotTitle: String,
    sampleText: String,
    showBatteryIcon: Boolean,
    selected: Boolean,
    dimmed: Boolean,
    alignment: Alignment.Horizontal,
    palette: AdvancedPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val backgroundColor = if (selected) palette.accentWash else Color.Transparent
    Column(
        modifier = modifier
            .fillMaxHeight()
            .heightIn(min = 54.dp)
            .background(backgroundColor)
            .selectable(
                selected = selected,
                role = Role.Tab,
                onClick = onClick,
            ),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalAlignment = alignment,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = slotTitle,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) palette.accent else palette.mutedText,
                maxLines = 1,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (showBatteryIcon && !dimmed) {
                    Icon(
                        imageVector = Icons.Outlined.BatteryStd,
                        contentDescription = null,
                        tint = palette.pageInk.copy(alpha = 0.75f),
                        modifier = Modifier.size(11.dp),
                    )
                }
                Text(
                    text = sampleText,
                    style = MaterialTheme.typography.labelSmall,
                    fontStyle = if (dimmed) FontStyle.Italic else FontStyle.Normal,
                    color = if (dimmed) {
                        palette.mutedText.copy(alpha = 0.65f)
                    } else {
                        palette.pageInk.copy(alpha = 0.85f)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(if (selected) palette.accent else Color.Transparent),
        )
    }
}

@Composable
private fun FooterChoiceRow(
    label: String,
    sample: String,
    selected: Boolean,
    palette: AdvancedPalette,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(
                if (selected) {
                    palette.accentWash.copy(alpha = if (palette.eInk) 1f else 0.55f)
                } else {
                    Color.Transparent
                },
            )
            .selectable(
                selected = selected,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected && !palette.eInk) {
                    palette.accent
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
            if (sample.isNotEmpty()) {
                Text(
                    text = sample,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.mutedText,
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = null,
                tint = palette.accent,
                modifier = Modifier.size(18.dp),
            )
        } else {
            Spacer(Modifier.size(18.dp))
        }
    }
}

@Composable
private fun footerFieldSample(field: FooterField): String = when (field) {
    FooterField.PERCENT_READ -> stringResource(R.string.footer_percent, 42)
    FooterField.PERCENT_LEFT -> stringResource(R.string.footer_percent_left, 58)
    FooterField.PAGE_OF_BOOK -> stringResource(R.string.footer_screen_compact, 137, 320)
    FooterField.PAGES_LEFT_BOOK -> pluralStringResource(R.plurals.footer_pages_left_book, 183, 183)
    FooterField.TIME_LEFT_BOOK -> "2h 15m"
    FooterField.LOCATION -> stringResource(R.string.footer_location, 137)
    FooterField.PAGES_LEFT_CHAPTER -> pluralStringResource(R.plurals.footer_pages_left_chapter_short, 6, 6)
    FooterField.PAGE_IN_CHAPTER -> stringResource(R.string.footer_screen_compact, 8, 14)
    FooterField.PERCENT_READ_CHAPTER -> stringResource(R.string.footer_percent, 57)
    FooterField.PERCENT_LEFT_CHAPTER -> stringResource(R.string.footer_percent_left, 43)
    FooterField.TIME_LEFT_CHAPTER -> "12m"
    FooterField.CLOCK -> "21:40"
    FooterField.BATTERY -> stringResource(R.string.footer_percent, 78)
    FooterField.EMPTY -> "—"
}

@Composable
private fun footerModeSample(mode: FooterMode): String = when (mode) {
    FooterMode.SMART -> stringResource(R.string.footer_left_in_chapter, "12m")
    FooterMode.PAGES_LEFT_CHAPTER -> pluralStringResource(R.plurals.footer_pages_left_in_chapter, 6, 6)
    FooterMode.TIME_LEFT_BOOK -> stringResource(R.string.footer_left_in_book, "2h 15m")
    FooterMode.CHAPTER_TITLE -> stringResource(R.string.reader_advanced_footer_chapter_sample)
    FooterMode.EMPTY -> "—"
    FooterMode.NONE -> ""
}

/**
 * Clean, compact numeric adjustment control replacing dotted tick sliders.
 *
 * Distinguishes "Default" (unset null) from user overrides, provides single-step
 * `-` and `+` buttons alongside a continuous dot-free scrub bar, and offers an
 * inline reset action when overridden. Commits on button tap or scrub release
 * (`onValueChangeFinished`) so `ReaderScreen`'s reflow anchor preserves reading
 * position.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CompactSpacingControl(
    label: String,
    value: Double?,
    range: TypographyRange.Slider,
    enabled: Boolean,
    note: String?,
    palette: AdvancedPalette,
    onChanged: (Double?) -> Unit,
    modifier: Modifier = Modifier,
    defaultThumb: Double = range.min,
    onPreviewChanged: ((Double?) -> Unit)? = null,
    formatValue: @Composable (Double?) -> String = { spacingLabel(it) },
) {
    var currentValue by remember(value) { mutableStateOf(value) }
    var thumb by remember(value) { mutableFloatStateOf(spacingThumb(value, range, defaultThumb)) }
    var scrubbing by remember(value) { mutableStateOf(false) }
    val activeValue = currentValue
    val displayedValue = if (scrubbing) spacingCommit(thumb, range) else activeValue
    val valueText = formatValue(displayedValue)
    val isOverridden = displayedValue != null

    val canDecrease = enabled && (activeValue == null || activeValue > range.min)
    val canIncrease = enabled && (activeValue == null || activeValue < range.max)
    val decreaseDesc = stringResource(R.string.reader_spacing_decrease, label)
    val increaseDesc = stringResource(R.string.reader_spacing_increase, label)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    palette.mutedText.copy(alpha = 0.6f)
                },
                modifier = Modifier.weight(1f),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.labelLarge,
                    fontStyle = if (isOverridden) FontStyle.Normal else FontStyle.Italic,
                    fontWeight = if (isOverridden) FontWeight.SemiBold else FontWeight.Normal,
                    color = when {
                        !enabled -> palette.mutedText.copy(alpha = 0.6f)
                        isOverridden -> palette.accent
                        else -> palette.mutedText
                    },
                )
                if (activeValue != null && enabled) {
                    IconButton(
                        onClick = {
                            currentValue = null
                            thumb = spacingThumb(null, range, defaultThumb)
                            onPreviewChanged?.invoke(null)
                            onChanged(null)
                        },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Restore,
                            contentDescription = stringResource(R.string.reader_control_reset, label),
                            tint = palette.accent,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else {
                    Spacer(Modifier.size(48.dp))
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            StepButton(
                enabled = canDecrease,
                isDecrement = true,
                contentDescription = decreaseDesc,
                palette = palette,
                onClick = {
                    val next = stepSpacingValue(currentValue, range, -1, defaultThumb)
                    currentValue = next
                    thumb = next.toFloat()
                    onPreviewChanged?.invoke(next)
                    onChanged(next)
                },
            )

            val activeTrackColor = when {
                !enabled -> palette.hairline
                isOverridden -> palette.accent
                else -> palette.mutedText.copy(alpha = 0.45f)
            }
            val inactiveTrackColor = palette.hairline

            val trackRange = range.min.toFloat()..range.max.toFloat()
            val steps = range.steps
            val sliderState = remember(steps, trackRange) {
                SliderState(thumb, steps, trackRange)
            }
            sliderState.value = thumb
            Slider(
                state = sliderState,
                enabled = enabled,
                onValueChange = {
                    scrubbing = true
                    thumb = range.snap(it.toDouble()).toFloat()
                    onPreviewChanged?.invoke(spacingCommit(thumb, range))
                },
                onValueChangeFinished = {
                    scrubbing = false
                    val committed = spacingCommit(thumb, range)
                    currentValue = committed
                    onChanged(committed)
                },
                colors = SliderDefaults.colors(
                    thumbColor = activeTrackColor,
                    activeTrackColor = activeTrackColor,
                    inactiveTrackColor = inactiveTrackColor,
                ),
                thumb = {
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .background(activeTrackColor, CircleShape),
                    )
                },
                track = { sliderState ->
                    val fraction = ((sliderState.value - sliderState.trackRange.start) /
                        (sliderState.trackRange.endInclusive - sliderState.trackRange.start))
                        .coerceIn(0f, 1f)
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                    ) {
                        val radius = CornerRadius(size.height / 2f, size.height / 2f)
                        drawRoundRect(
                            color = inactiveTrackColor,
                            size = size,
                            cornerRadius = radius,
                        )
                        if (fraction > 0f) {
                            drawRoundRect(
                                color = activeTrackColor,
                                size = Size(size.width * fraction, size.height),
                                cornerRadius = radius,
                            )
                        }
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        contentDescription = label
                        stateDescription = valueText
                    },
            )

            StepButton(
                enabled = canIncrease,
                isDecrement = false,
                contentDescription = increaseDesc,
                palette = palette,
                onClick = {
                    val next = stepSpacingValue(currentValue, range, 1, defaultThumb)
                    currentValue = next
                    thumb = next.toFloat()
                    onPreviewChanged?.invoke(next)
                    onChanged(next)
                },
            )
        }

        note?.let { ReadingSupportingText(it) }
    }
}

@Composable
internal fun StepButton(
    enabled: Boolean,
    isDecrement: Boolean,
    contentDescription: String,
    palette: AdvancedPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconButton(
        enabled = enabled,
        onClick = onClick,
        modifier = modifier.size(48.dp),
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .border(
                    width = 1.dp,
                    color = if (enabled) palette.hairline else palette.hairline.copy(alpha = 0.4f),
                    shape = RoundedCornerShape(6.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (isDecrement) Icons.Outlined.Remove else Icons.Outlined.Add,
                contentDescription = contentDescription,
                tint = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    palette.mutedText.copy(alpha = 0.4f)
                },
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
internal fun FlatLabeledChoiceGroup(
    label: String,
    palette: AdvancedPalette,
    modifier: Modifier = Modifier,
    note: String? = null,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        content()
        note?.let { ReadingSupportingText(it) }
    }
}

@Composable
internal fun FlatChoiceRow(
    palette: AdvancedPalette,
    content: @Composable RowScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = palette.subtleSurface,
        border = BorderStroke(if (palette.eInk) 1.dp else 0.75.dp, palette.hairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .selectableGroup()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

internal fun flatChoiceSegmentTextColor(
    selected: Boolean,
    enabled: Boolean,
    palette: AdvancedPalette,
    onSurface: Color,
): Color = when {
    selected && palette.eInk -> palette.onAccentFill
    !enabled -> palette.mutedText.copy(alpha = 0.5f)
    selected -> palette.accent
    else -> onSurface
}

@Composable
internal fun FlatChoiceSegment(
    text: String,
    selected: Boolean,
    enabled: Boolean,
    palette: AdvancedPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val backgroundColor = when {
        !selected -> Color.Transparent
        palette.eInk -> palette.accent
        else -> palette.accentWash
    }
    val borderMod = if (selected && !palette.eInk) {
        Modifier.border(
            width = 1.dp,
            color = palette.accent.copy(alpha = 0.45f),
            shape = RoundedCornerShape(6.dp),
        )
    } else {
        Modifier
    }
    val textColor = flatChoiceSegmentTextColor(
        selected = selected,
        enabled = enabled,
        palette = palette,
        onSurface = MaterialTheme.colorScheme.onSurface,
    )
    Box(
        modifier = modifier
            .fillMaxHeight()
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(backgroundColor)
            .then(borderMod)
            .selectable(
                selected = selected,
                enabled = enabled,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = textColor,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun FlatSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(vertical = 4.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                },
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
    }
}

@Composable
internal fun BrightnessTimeoutControl(
    selected: BrightnessTimeout,
    palette: AdvancedPalette,
    onSelected: (BrightnessTimeout) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlatLabeledChoiceGroup(
        label = stringResource(R.string.reader_brightness_timeout),
        palette = palette,
        note = stringResource(R.string.reader_brightness_timeout_detail),
        modifier = modifier,
    ) {
        FlatChoiceRow(palette = palette) {
            BrightnessTimeout.entries.forEach { option ->
                FlatChoiceSegment(
                    text = stringResource(option.label),
                    selected = selected == option,
                    enabled = true,
                    palette = palette,
                    onClick = { onSelected(option) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
internal fun AdvancedBrightnessSection(
    brightnessTimeout: BrightnessTimeout,
    palette: AdvancedPalette,
    onBrightnessTimeoutChanged: (BrightnessTimeout) -> Unit,
    anchors: AdvancedReadingAnchors = AdvancedReadingAnchors(),
) {
    BrightnessTimeoutControl(
        selected = brightnessTimeout,
        palette = palette,
        onSelected = onBrightnessTimeoutChanged,
        modifier = anchors.brightnessTimeout,
    )
}
