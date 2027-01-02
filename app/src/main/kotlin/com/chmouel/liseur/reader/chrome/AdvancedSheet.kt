package com.chmouel.liseur.reader.chrome

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.AutoScrollPreference
import com.chmouel.liseur.data.settings.BrightnessTimeout
import com.chmouel.liseur.data.settings.ColumnMode
import com.chmouel.liseur.data.settings.EdgeBrightness
import com.chmouel.liseur.data.settings.FooterField
import com.chmouel.liseur.data.settings.FooterMode
import com.chmouel.liseur.data.settings.FooterSlot
import com.chmouel.liseur.data.settings.PageTurnStyle
import com.chmouel.liseur.data.settings.ReaderOrientation
import com.chmouel.liseur.data.settings.ReaderPrefs
import com.chmouel.liseur.data.settings.ReadingCss
import com.chmouel.liseur.ui.LiseurModalBottomSheet
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.reading.AdvancedLayoutSection
import com.chmouel.liseur.ui.reading.AdvancedPalette
import com.chmouel.liseur.ui.reading.AdvancedProgressSection
import com.chmouel.liseur.ui.reading.AdvancedSectionResetButton
import com.chmouel.liseur.ui.reading.AdvancedTabStrip
import com.chmouel.liseur.ui.reading.AdvancedTypographySection
import com.chmouel.liseur.ui.reading.BrightnessTimeoutControl
import com.chmouel.liseur.ui.reading.FineTypographyActions
import com.chmouel.liseur.ui.reading.FixedLayoutNotice
import com.chmouel.liseur.ui.reading.FlatChoiceRow
import com.chmouel.liseur.ui.reading.FlatChoiceSegment
import com.chmouel.liseur.ui.reading.FlatLabeledChoiceGroup
import com.chmouel.liseur.ui.reading.FlatSwitchRow
import com.chmouel.liseur.ui.reading.SectionHairline
import com.chmouel.liseur.ui.reading.SelectionToolbarRow
import com.chmouel.liseur.ui.reading.StepButton
import com.chmouel.liseur.ui.reading.detail
import com.chmouel.liseur.ui.reading.hasLayoutOverrides
import com.chmouel.liseur.ui.reading.hasProgressOverrides
import com.chmouel.liseur.ui.reading.hasTypographyOverrides
import com.chmouel.liseur.ui.reading.label
import com.chmouel.liseur.ui.reading.orientationLockHonoured
import com.chmouel.liseur.ui.reading.resetLayoutSection
import com.chmouel.liseur.ui.reading.resetProgressSection
import com.chmouel.liseur.ui.reading.resetTypographySection
import com.chmouel.liseur.ui.reading.resolveAdvancedPalette
import com.chmouel.liseur.ui.widthClass
import com.chmouel.liseur.ui.windowWidth
import kotlin.math.roundToInt

enum class AdvancedSection {
    TYPOGRAPHY,
    LAYOUT,
    PROGRESS,
    BEHAVIOUR,
    BOOK,
}

private val AdvancedSection.labelRes: Int
    get() = when (this) {
        AdvancedSection.TYPOGRAPHY -> R.string.reader_advanced_tab_typography
        AdvancedSection.LAYOUT -> R.string.reader_advanced_tab_layout
        AdvancedSection.PROGRESS -> R.string.reader_footer
        AdvancedSection.BEHAVIOUR -> R.string.reader_advanced_tab_behaviour
        AdvancedSection.BOOK -> R.string.reader_advanced_tab_book
    }

internal fun hasSectionOverrides(
    section: AdvancedSection,
    prefs: ReaderPrefs,
    scrolling: Boolean,
    autoScrollSpeed: Float,
    typographyIsOwn: Boolean,
    readingCss: ReadingCss,
    edgeBrightness: EdgeBrightness,
    orientation: ReaderOrientation,
    isAtLeastMediumWidth: Boolean,
    orientationHonoured: Boolean,
    keepScreenOn: Boolean = true,
): Boolean = when (section) {
    AdvancedSection.TYPOGRAPHY -> hasTypographyOverrides(prefs, readingCss)

    AdvancedSection.LAYOUT -> hasLayoutOverrides(
        prefs = prefs,
        readingCss = readingCss,
        scrolling = scrolling,
        isAtLeastMediumWidth = isAtLeastMediumWidth,
    )

    AdvancedSection.PROGRESS -> hasProgressOverrides(prefs)

    AdvancedSection.BEHAVIOUR -> {
        val pagedModified = !scrolling && (
            prefs.pageTurnStyle != PageTurnStyle.Default ||
                edgeBrightness != EdgeBrightness.LEFT
            )
        val scrollModified = scrolling &&
            autoScrollSpeed != AutoScrollPreference.DEFAULT_STEP
        val brightnessTimeoutModified = prefs.brightnessTimeout != BrightnessTimeout.Default
        val orientationModified = orientationHonoured &&
            orientation != ReaderOrientation.AUTO
        val keepScreenOnModified = !keepScreenOn
        pagedModified || scrollModified || brightnessTimeoutModified || orientationModified || keepScreenOnModified
    }

    AdvancedSection.BOOK -> typographyIsOwn
}

internal fun resetSection(
    section: AdvancedSection,
    prefs: ReaderPrefs,
    scrolling: Boolean,
    readingCss: ReadingCss,
    isAtLeastMediumWidth: Boolean,
    orientationHonoured: Boolean,
    keepScreenOn: Boolean,
    fineTypography: FineTypographyActions,
    onLineHeightChanged: (Double?) -> Unit,
    onPageMarginsChanged: (Double?) -> Unit,
    onVerticalMarginsChanged: (Double?) -> Unit,
    onSyncVerticalMarginsChanged: (Boolean) -> Unit,
    onColumnModeChanged: (ColumnMode) -> Unit,
    onFooterModeChanged: (FooterMode) -> Unit,
    onFooterFieldChanged: (FooterSlot, FooterField) -> Unit,
    onPageTurnStyleChanged: (PageTurnStyle) -> Unit,
    onAutoScrollSpeedChanged: (Float) -> Unit,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    onTypographyIsOwnChanged: (Boolean) -> Unit,
    onEdgeBrightnessChanged: (EdgeBrightness) -> Unit,
    onBrightnessTimeoutChanged: (BrightnessTimeout) -> Unit = {},
    onOrientationChanged: (ReaderOrientation) -> Unit,
) {
    when (section) {
        AdvancedSection.TYPOGRAPHY -> resetTypographySection(
            readingCss = readingCss,
            fineTypography = fineTypography,
            onLineHeightChanged = onLineHeightChanged,
        )

        AdvancedSection.LAYOUT -> resetLayoutSection(
            prefs = prefs,
            readingCss = readingCss,
            scrolling = scrolling,
            isAtLeastMediumWidth = isAtLeastMediumWidth,
            onPageMarginsChanged = onPageMarginsChanged,
            onVerticalMarginsChanged = onVerticalMarginsChanged,
            onSyncVerticalMarginsChanged = onSyncVerticalMarginsChanged,
            onColumnModeChanged = onColumnModeChanged,
        )

        AdvancedSection.PROGRESS -> resetProgressSection(
            onFooterModeChanged = onFooterModeChanged,
            onFooterFieldChanged = onFooterFieldChanged,
        )

        AdvancedSection.BEHAVIOUR -> {
            if (!scrolling) {
                onPageTurnStyleChanged(PageTurnStyle.Default)
                onEdgeBrightnessChanged(EdgeBrightness.LEFT)
            } else {
                onAutoScrollSpeedChanged(AutoScrollPreference.DEFAULT_STEP)
            }
            if (prefs.brightnessTimeout != BrightnessTimeout.Default) {
                onBrightnessTimeoutChanged(BrightnessTimeout.Default)
            }
            if (orientationHonoured) {
                onOrientationChanged(ReaderOrientation.AUTO)
            }
            if (!keepScreenOn) {
                onKeepScreenOnChanged(true)
            }
        }

        AdvancedSection.BOOK -> {
            onTypographyIsOwnChanged(false)
        }
    }
}

internal fun shouldResetAdvancedScroll(
    previousOpenNonce: Int,
    openNonce: Int,
    previousSection: AdvancedSection,
    selectedSection: AdvancedSection,
): Boolean = previousOpenNonce != openNonce || previousSection != selectedSection

/**
 * The second sheet, reached from the typography sheet's last row or the
 * reader menu.
 *
 * Organised into five flat, navigable sections (Typography, Layout, Progress,
 * Behaviour, Book) so every rare reading preference stays reachable without an
 * endless vertical scroll.
 *
 * [scrolling] is whether the text runs rather than turns, which is not
 * only the reader's own choice: vertical text is laid out that way
 * whatever the setting says, and a fixed-layout book is paginated
 * whatever it says.
 *
 * [readingCss] is what this book can honour. A fixed-layout book greys
 * the line spacing, the margins and the columns along with the fine
 * typography rows, under the one line at the top. See
 * `docs/adr/0001-advanced-reading-menu.md` and
 * `docs/adr/0020-fixed-layout-reading-settings.md`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdvancedSheet(
    scrollState: ScrollState,
    prefs: ReaderPrefs,
    scrolling: Boolean,
    autoScrollSpeed: Float,
    typographyIsOwn: Boolean,
    readingCss: ReadingCss,
    fineTypography: FineTypographyActions,
    onLineHeightChanged: (Double?) -> Unit,
    onPageMarginsChanged: (Double?) -> Unit,
    onTopMarginChanged: (Double?) -> Unit,
    onBottomMarginChanged: (Double?) -> Unit,
    onVerticalMarginsChanged: (Double?) -> Unit,
    onSyncVerticalMarginsChanged: (Boolean) -> Unit,
    onColumnModeChanged: (ColumnMode) -> Unit,
    onFooterModeChanged: (FooterMode) -> Unit,
    onFooterFieldChanged: (FooterSlot, FooterField) -> Unit,
    onPageTurnStyleChanged: (PageTurnStyle) -> Unit,
    onOpenSelectionToolbar: () -> Unit,
    onAutoScrollSpeedChanged: (Float) -> Unit,
    keepScreenOn: Boolean,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    onTypographyIsOwnChanged: (Boolean) -> Unit,
    edgeBrightness: EdgeBrightness,
    onEdgeBrightnessChanged: (EdgeBrightness) -> Unit,
    onBrightnessTimeoutChanged: (BrightnessTimeout) -> Unit = {},
    orientation: ReaderOrientation,
    onOrientationChanged: (ReaderOrientation) -> Unit,
    selectedSection: AdvancedSection = AdvancedSection.TYPOGRAPHY,
    onSelectSection: (AdvancedSection) -> Unit = {},
    openNonce: Int = 0,
    onClearTranslations: (() -> Unit)? = null,
    recapsHere: Boolean? = null,
    onRecapsHereChanged: (Boolean) -> Unit = {},
    onDismiss: () -> Unit,
) {
    val eInk = LocalEInk.current
    val palette = resolveAdvancedPalette(MaterialTheme.colorScheme, eInk)
    val isAtLeastMediumWidth = widthClass().isAtLeastMedium
    val orientationHonoured = orientationLockHonoured()
    val reshapeable = readingCss.honoursAnything

    var previousOpenNonce by remember { mutableIntStateOf(openNonce) }
    var previousSection by remember { mutableStateOf(selectedSection) }
    LaunchedEffect(openNonce, selectedSection) {
        if (shouldResetAdvancedScroll(
                previousOpenNonce = previousOpenNonce,
                openNonce = openNonce,
                previousSection = previousSection,
                selectedSection = selectedSection,
            )
        ) {
            previousOpenNonce = openNonce
            previousSection = selectedSection
            scrollState.scrollTo(0)
        }
    }

    val currentSectionHasOverrides = hasSectionOverrides(
        section = selectedSection,
        prefs = prefs,
        scrolling = scrolling,
        autoScrollSpeed = autoScrollSpeed,
        typographyIsOwn = typographyIsOwn,
        readingCss = readingCss,
        edgeBrightness = edgeBrightness,
        orientation = orientation,
        isAtLeastMediumWidth = isAtLeastMediumWidth,
        orientationHonoured = orientationHonoured,
        keepScreenOn = keepScreenOn,
    )

    LiseurModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = contentWidthCap(windowWidth()))
                .fillMaxWidth(),
        ) {
            AdvancedSheetHeader(
                palette = palette,
                showReset = currentSectionHasOverrides,
                onResetSection = {
                    resetSection(
                        section = selectedSection,
                        prefs = prefs,
                        scrolling = scrolling,
                        readingCss = readingCss,
                        isAtLeastMediumWidth = isAtLeastMediumWidth,
                        orientationHonoured = orientationHonoured,
                        keepScreenOn = keepScreenOn,
                        fineTypography = fineTypography,
                        onLineHeightChanged = onLineHeightChanged,
                        onPageMarginsChanged = onPageMarginsChanged,
                        onVerticalMarginsChanged = onVerticalMarginsChanged,
                        onSyncVerticalMarginsChanged = onSyncVerticalMarginsChanged,
                        onColumnModeChanged = onColumnModeChanged,
                        onFooterModeChanged = onFooterModeChanged,
                        onFooterFieldChanged = onFooterFieldChanged,
                        onPageTurnStyleChanged = onPageTurnStyleChanged,
                        onAutoScrollSpeedChanged = onAutoScrollSpeedChanged,
                        onKeepScreenOnChanged = onKeepScreenOnChanged,
                        onTypographyIsOwnChanged = onTypographyIsOwnChanged,
                        onEdgeBrightnessChanged = onEdgeBrightnessChanged,
                        onBrightnessTimeoutChanged = onBrightnessTimeoutChanged,
                        onOrientationChanged = onOrientationChanged,
                    )
                },
            )

            if (!reshapeable) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .padding(bottom = 8.dp),
                ) {
                    FixedLayoutNotice()
                }
            }

            AdvancedTabStrip(
                tabs = AdvancedSection.entries,
                selectedTab = selectedSection,
                palette = palette,
                labelRes = { it.labelRes },
                hasOverrides = { section ->
                    hasSectionOverrides(
                        section = section,
                        prefs = prefs,
                        scrolling = scrolling,
                        autoScrollSpeed = autoScrollSpeed,
                        typographyIsOwn = typographyIsOwn,
                        readingCss = readingCss,
                        edgeBrightness = edgeBrightness,
                        orientation = orientation,
                        isAtLeastMediumWidth = isAtLeastMediumWidth,
                        orientationHonoured = orientationHonoured,
                        keepScreenOn = keepScreenOn,
                    )
                },
                onSelectTab = onSelectSection,
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 24.dp)
                    .padding(top = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (selectedSection) {
                    AdvancedSection.TYPOGRAPHY -> AdvancedTypographySection(
                        prefs = prefs,
                        readingCss = readingCss,
                        palette = palette,
                        fineTypography = fineTypography,
                        onLineHeightChanged = onLineHeightChanged,
                    )

                    AdvancedSection.LAYOUT -> AdvancedLayoutSection(
                        prefs = prefs,
                        scrolling = scrolling,
                        enabled = reshapeable,
                        showColumns = !scrolling && isAtLeastMediumWidth,
                        palette = palette,
                        onPageMarginsChanged = onPageMarginsChanged,
                        onTopMarginChanged = onTopMarginChanged,
                        onBottomMarginChanged = onBottomMarginChanged,
                        onVerticalMarginsChanged = onVerticalMarginsChanged,
                        onSyncVerticalMarginsChanged = onSyncVerticalMarginsChanged,
                        onColumnModeChanged = onColumnModeChanged,
                    )

                    AdvancedSection.PROGRESS -> AdvancedProgressSection(
                        footerMode = prefs.footerMode,
                        footerLeft = prefs.footerLeft,
                        footerRight = prefs.footerRight,
                        palette = palette,
                        onModeSelected = onFooterModeChanged,
                        onFieldSelected = onFooterFieldChanged,
                    )

                    AdvancedSection.BEHAVIOUR -> BehaviourSectionContent(
                        prefs = prefs,
                        scrolling = scrolling,
                        autoScrollSpeed = autoScrollSpeed,
                        edgeBrightness = edgeBrightness,
                        orientation = orientation,
                        orientationHonoured = orientationHonoured,
                        keepScreenOn = keepScreenOn,
                        recapsHere = recapsHere,
                        palette = palette,
                        onPageTurnStyleChanged = onPageTurnStyleChanged,
                        onEdgeBrightnessChanged = onEdgeBrightnessChanged,
                        onBrightnessTimeoutChanged = onBrightnessTimeoutChanged,
                        onAutoScrollSpeedChanged = onAutoScrollSpeedChanged,
                        onOrientationChanged = onOrientationChanged,
                        onKeepScreenOnChanged = onKeepScreenOnChanged,
                        onRecapsHereChanged = onRecapsHereChanged,
                        onOpenSelectionToolbar = onOpenSelectionToolbar,
                    )

                    AdvancedSection.BOOK -> BookSectionContent(
                        typographyIsOwn = typographyIsOwn,
                        onTypographyIsOwnChanged = onTypographyIsOwnChanged,
                        onClearTranslations = onClearTranslations,
                        palette = palette,
                    )
                }
            }
        }
    }
}

@Composable
private fun AdvancedSheetHeader(
    palette: AdvancedPalette,
    showReset: Boolean,
    onResetSection: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.reader_advanced),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (showReset) {
            AdvancedSectionResetButton(
                palette = palette,
                onClick = onResetSection,
            )
        }
    }
}

@Composable
private fun BehaviourSectionContent(
    prefs: ReaderPrefs,
    scrolling: Boolean,
    autoScrollSpeed: Float,
    edgeBrightness: EdgeBrightness,
    orientation: ReaderOrientation,
    orientationHonoured: Boolean,
    keepScreenOn: Boolean,
    recapsHere: Boolean?,
    palette: AdvancedPalette,
    onPageTurnStyleChanged: (PageTurnStyle) -> Unit,
    onEdgeBrightnessChanged: (EdgeBrightness) -> Unit,
    onBrightnessTimeoutChanged: (BrightnessTimeout) -> Unit,
    onAutoScrollSpeedChanged: (Float) -> Unit,
    onOrientationChanged: (ReaderOrientation) -> Unit,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    onRecapsHereChanged: (Boolean) -> Unit,
    onOpenSelectionToolbar: () -> Unit,
) {
    if (!scrolling) {
        FlatLabeledChoiceGroup(
            label = stringResource(R.string.reader_page_turn_style),
            palette = palette,
            note = stringResource(prefs.pageTurnStyle.detail),
        ) {
            FlatChoiceRow(palette = palette) {
                PageTurnStyle.entries.forEach { style ->
                    FlatChoiceSegment(
                        text = stringResource(style.label),
                        selected = prefs.pageTurnStyle == style,
                        enabled = true,
                        palette = palette,
                        onClick = { onPageTurnStyleChanged(style) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        SectionHairline(palette)

        FlatLabeledChoiceGroup(
            label = stringResource(R.string.settings_brightness_edge),
            palette = palette,
            note = stringResource(R.string.reader_brightness_edge),
        ) {
            FlatChoiceRow(palette = palette) {
                EdgeBrightness.entries.forEach { option ->
                    FlatChoiceSegment(
                        text = stringResource(option.label),
                        selected = edgeBrightness == option,
                        enabled = true,
                        palette = palette,
                        onClick = { onEdgeBrightnessChanged(option) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        SectionHairline(palette)
    } else {
        AutoScrollSpeedControl(
            value = autoScrollSpeed,
            palette = palette,
            onChanged = onAutoScrollSpeedChanged,
        )

        SectionHairline(palette)
    }

    BrightnessTimeoutControl(
        selected = prefs.brightnessTimeout,
        palette = palette,
        onSelected = onBrightnessTimeoutChanged,
    )

    SectionHairline(palette)

    if (orientationHonoured) {
        FlatLabeledChoiceGroup(
            label = stringResource(R.string.settings_reader_orientation),
            palette = palette,
        ) {
            FlatChoiceRow(palette = palette) {
                ReaderOrientation.entries.forEach { option ->
                    FlatChoiceSegment(
                        text = stringResource(option.label),
                        selected = orientation == option,
                        enabled = true,
                        palette = palette,
                        onClick = { onOrientationChanged(option) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        SectionHairline(palette)
    }

    FlatSwitchRow(
        title = stringResource(R.string.settings_keep_screen_on),
        subtitle = null,
        checked = keepScreenOn,
        enabled = true,
        onCheckedChange = onKeepScreenOnChanged,
    )

    recapsHere?.let { enabled ->
        SectionHairline(palette)
        FlatSwitchRow(
            title = stringResource(R.string.companion_settings_recaps),
            subtitle = null,
            checked = enabled,
            enabled = true,
            onCheckedChange = onRecapsHereChanged,
        )
    }

    SectionHairline(palette)

    SelectionToolbarRow(onOpenSelectionToolbar)
}

@Composable
private fun BookSectionContent(
    typographyIsOwn: Boolean,
    onTypographyIsOwnChanged: (Boolean) -> Unit,
    onClearTranslations: (() -> Unit)?,
    palette: AdvancedPalette,
) {
    FlatSwitchRow(
        title = stringResource(R.string.reader_typography_own),
        subtitle = if (typographyIsOwn) {
            stringResource(R.string.reader_typography_own_on)
        } else {
            stringResource(R.string.reader_typography_own_off)
        },
        checked = typographyIsOwn,
        enabled = true,
        onCheckedChange = onTypographyIsOwnChanged,
    )

    onClearTranslations?.let { clear ->
        SectionHairline(palette)
        ClearTranslationsRow(onClick = clear)
    }
}

@Composable
private fun ClearTranslationsRow(onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(6.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Icon(
            Icons.Outlined.Delete,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
        )
        Text(
            text = stringResource(R.string.reader_clear_translations),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

/**
 * Auto-scroll speed in notches (`1..10`), committed when the scrub bar is
 * released or stepped. Only offered to a book read by scrolling.
 *
 * See `docs/adr/0006-auto-scroll.md`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AutoScrollSpeedControl(
    value: Float,
    palette: AdvancedPalette,
    onChanged: (Float) -> Unit,
) {
    var sliderValue by remember(value) { mutableFloatStateOf(value) }
    val stepInt = sliderValue.roundToInt().coerceIn(
        AutoScrollPreference.MIN_STEP,
        AutoScrollPreference.MAX_STEP,
    )
    val label = stringResource(R.string.reader_auto_scroll_speed)
    val valueLabel = stringResource(R.string.reader_auto_scroll_speed_value, stepInt)
    val canDecrease = stepInt > AutoScrollPreference.MIN_STEP
    val canIncrease = stepInt < AutoScrollPreference.MAX_STEP

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (stepInt != AutoScrollPreference.DEFAULT_STEP.roundToInt()) {
                    palette.accent
                } else {
                    palette.mutedText
                },
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            StepButton(
                enabled = canDecrease,
                isDecrement = true,
                contentDescription = stringResource(R.string.reader_auto_scroll_slower),
                palette = palette,
                onClick = {
                    val next = AutoScrollPreference.nudge(sliderValue, -1)
                    sliderValue = next
                    onChanged(next)
                },
            )

            val trackRange = AutoScrollPreference.MIN_STEP.toFloat()..AutoScrollPreference.MAX_STEP.toFloat()
            val steps = AutoScrollPreference.MAX_STEP - AutoScrollPreference.MIN_STEP - 1
            val sliderState = remember(steps, trackRange) {
                SliderState(sliderValue, steps, trackRange)
            }
            sliderState.value = sliderValue
            Slider(
                state = sliderState,
                onValueChange = { sliderValue = AutoScrollPreference.snap(it) },
                onValueChangeFinished = { onChanged(AutoScrollPreference.snap(sliderValue)) },
                colors = SliderDefaults.colors(
                    thumbColor = palette.accent,
                    activeTrackColor = palette.accent,
                    inactiveTrackColor = palette.hairline,
                ),
                thumb = {
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .background(palette.accent, CircleShape),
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
                            color = palette.hairline,
                            size = size,
                            cornerRadius = radius,
                        )
                        if (fraction > 0f) {
                            drawRoundRect(
                                color = palette.accent,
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
                        stateDescription = valueLabel
                    },
            )

            StepButton(
                enabled = canIncrease,
                isDecrement = false,
                contentDescription = stringResource(R.string.reader_auto_scroll_faster),
                palette = palette,
                onClick = {
                    val next = AutoScrollPreference.nudge(sliderValue, 1)
                    sliderValue = next
                    onChanged(next)
                },
            )
        }
    }
}
