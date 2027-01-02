package com.chmouel.liseur.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chmouel.liseur.R
import com.chmouel.liseur.data.settings.BrightnessSlot
import com.chmouel.liseur.data.settings.BrightnessTimeout
import com.chmouel.liseur.data.settings.ColumnMode
import com.chmouel.liseur.data.settings.brightnessSlotFor
import com.chmouel.liseur.data.settings.FooterField
import com.chmouel.liseur.data.settings.FooterMode
import com.chmouel.liseur.data.settings.FooterSlot
import com.chmouel.liseur.data.settings.ReaderPrefs
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.data.settings.ReaderThemeChoice
import com.chmouel.liseur.data.settings.ReadingCss
import com.chmouel.liseur.data.settings.ReadingFont
import com.chmouel.liseur.data.settings.fonts.UserFont
import com.chmouel.liseur.ui.LocalEInk
import com.chmouel.liseur.ui.contentWidthCap
import com.chmouel.liseur.ui.navigation.Route
import com.chmouel.liseur.ui.reading.AdvancedAppearanceTab
import com.chmouel.liseur.ui.reading.AdvancedBrightnessSection
import com.chmouel.liseur.ui.reading.AdvancedLayoutSection
import com.chmouel.liseur.ui.reading.AdvancedProgressSection
import com.chmouel.liseur.ui.reading.AdvancedReadingAnchors
import com.chmouel.liseur.ui.reading.AdvancedTabStrip
import com.chmouel.liseur.ui.reading.AdvancedTypographySection
import com.chmouel.liseur.ui.reading.FineTypographyActions
import com.chmouel.liseur.ui.reading.ReadingBrightnessSlider
import com.chmouel.liseur.ui.reading.ReadingFontDropdown
import com.chmouel.liseur.ui.reading.ReadingFontSizeSlider
import com.chmouel.liseur.ui.reading.ReadingSectionLabel
import com.chmouel.liseur.ui.reading.ReadingThemeRow
import com.chmouel.liseur.ui.reading.advancedAppearanceFocusTarget
import com.chmouel.liseur.ui.reading.applyWordSpacingPreview
import com.chmouel.liseur.ui.reading.hasAppearanceTabOverrides
import com.chmouel.liseur.ui.reading.labelRes
import com.chmouel.liseur.ui.reading.PendingFontWeight
import com.chmouel.liseur.ui.reading.previewFontWeight
import com.chmouel.liseur.ui.reading.previewLetterSpacing
import com.chmouel.liseur.ui.reading.previewParagraphGapSp
import com.chmouel.liseur.ui.reading.previewTextAlign
import com.chmouel.liseur.ui.reading.readingFamily
import com.chmouel.liseur.ui.reading.rememberActiveBrightness
import com.chmouel.liseur.ui.reading.rememberCurrentMinutesOfDay
import com.chmouel.liseur.ui.reading.rememberFontLibrary
import com.chmouel.liseur.ui.reading.resetAppearanceTab
import com.chmouel.liseur.ui.reading.resolveAdvancedPalette
import com.chmouel.liseur.ui.settings.search.ExpandForSettingsFocus
import com.chmouel.liseur.ui.settings.search.SettingsEntries
import com.chmouel.liseur.ui.settings.search.SettingsFocus
import com.chmouel.liseur.ui.settings.search.settingsAnchor
import com.chmouel.liseur.ui.widthClass
import com.chmouel.liseur.ui.windowWidth

/**
 * How the page looks, away from any particular page.
 *
 * The same controls the "Aa" sheet shows, on a screen you can reach
 * without opening a book — which is what a reader who had turned the app
 * dark and found their books still white was looking for, and could not
 * find (issue #13).
 *
 * The preview at the top is the point of having this here rather than a
 * row of sentences: with no page behind them, these settings need
 * something to be true of. It stays above the Advanced section and goes
 * on answering to what is inside it, so opening that is not a step away
 * from the only page there is to look at.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingAppearanceScreen(
    prefs: ReaderPrefs,
    appIsDark: Boolean,
    onTheme: (ReaderThemeChoice) -> Unit,
    onLightTheme: (ReaderTheme.Preset) -> Unit = {},
    onDarkTheme: (ReaderTheme.Preset) -> Unit = {},
    onAutoNightMode: (Boolean) -> Unit = {},
    onNightSchedule: (Int, Int) -> Unit = { _, _ -> },
    onCustomAccent: (Int?) -> Unit = {},
    onDimImagesInDark: (Boolean) -> Unit = {},
    onFont: (ReadingFont) -> Unit,
    onFontSize: (Double) -> Unit,
    onLineHeight: (Double?) -> Unit,
    onPageMargins: (Double?) -> Unit,
    onTopMargin: (Double?) -> Unit,
    onBottomMargin: (Double?) -> Unit,
    onVerticalMargins: (Double?) -> Unit,
    onSyncVerticalMargins: (Boolean) -> Unit,
    onBrightness: (BrightnessSlot, Float?) -> Unit,
    onBrightnessTimeout: (BrightnessTimeout) -> Unit = {},
    onExpireBrightnessIfNeeded: () -> Unit = {},
    onColumnMode: (ColumnMode) -> Unit,
    onFooterMode: (FooterMode) -> Unit,
    onFooterField: (FooterSlot, FooterField) -> Unit,
    fineTypography: FineTypographyActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val eInk = LocalEInk.current
    val nowMinutes = rememberCurrentMinutesOfDay(prefs.autoNightMode)
    val resolved = prefs.resolveTheme(appIsDark, nowMinutes, eInk)
    var previewWeight by remember(prefs.fontWeight) { mutableStateOf<PendingFontWeight?>(null) }
    val palette = resolveAdvancedPalette(MaterialTheme.colorScheme, eInk)
    val activeBrightness = rememberActiveBrightness(
        prefs = prefs,
        readingTheme = resolved,
        eInk = eInk,
        onExpireBrightnessIfNeeded = onExpireBrightnessIfNeeded,
    )

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.settings_reading_appearance)) },
                navigationIcon = { PaneBackButton(onBack) },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = contentWidthCap(windowWidth()))
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
            ) {
                val fontLibrary = rememberFontLibrary(onSelected = onFont)
                ReadingPreview(
                    prefs = previewWeight?.let { prefs.copy(fontWeight = it.value) } ?: prefs,
                    theme = resolved,
                    imported = fontLibrary.fonts,
                )
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp),
                ) {
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        Column(Modifier.settingsAnchor(SettingsEntries.ReaderTheme)) {
                            ReadingThemeRow(
                                prefs = prefs,
                                resolved = resolved,
                                onSelected = onTheme,
                                onLightThemeSelected = onLightTheme,
                                onDarkThemeSelected = onDarkTheme,
                                onAutoNightModeChanged = onAutoNightMode,
                                onNightScheduleChanged = onNightSchedule,
                                onCustomAccentChanged = onCustomAccent,
                                onDimImagesInDarkChanged = onDimImagesInDark,
                            )
                        }
                        Column(Modifier.settingsAnchor(SettingsEntries.FontSize)) {
                            ReadingFontSizeSlider(
                                value = prefs.fontSize,
                                enabled = true,
                                onChanged = onFontSize,
                            )
                        }
                        Column(Modifier.settingsAnchor(SettingsEntries.Brightness)) {
                            val brightnessSlot = brightnessSlotFor(resolved)
                            ReadingBrightnessSlider(
                                value = activeBrightness,
                                slot = brightnessSlot,
                                onChanged = { onBrightness(brightnessSlot, it) },
                            )
                        }
                        Column(Modifier.settingsAnchor(SettingsEntries.Font)) {
                            ReadingFontDropdown(
                                selected = prefs.font,
                                imported = fontLibrary.fonts,
                                enabled = true,
                                onSelected = onFont,
                                onImport = fontLibrary.pick,
                                onRemove = fontLibrary.remove,
                            )
                        }
                        Text(
                            text = stringResource(R.string.settings_reading_appearance_detail),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                var advancedOpen by rememberSaveable { mutableStateOf(false) }
                var activeTab by rememberSaveable { mutableStateOf(AdvancedAppearanceTab.TYPOGRAPHY) }
                var fineSpacingExpanded by rememberSaveable { mutableStateOf(false) }

                ExpandForSettingsFocus(Route.ReadingAppearance) { advancedOpen = true }

                val focusKey = SettingsFocus.key
                LaunchedEffect(focusKey) {
                    val target = advancedAppearanceFocusTarget(focusKey) ?: return@LaunchedEffect
                    advancedOpen = true
                    activeTab = target.tab
                    if (target.expandFineSpacing) {
                        fineSpacingExpanded = true
                    }
                }

                val isAtLeastMediumWidth = widthClass().isAtLeastMedium
                val currentTabHasOverrides = hasAppearanceTabOverrides(
                    tab = activeTab,
                    prefs = prefs,
                    readingCss = ReadingCss.Unknown,
                    scrolling = false,
                    isAtLeastMediumWidth = isAtLeastMediumWidth,
                )

                val anchors = AdvancedReadingAnchors(
                    lineSpacing = Modifier.settingsAnchor(SettingsEntries.LineSpacing),
                    textAlign = Modifier.settingsAnchor(SettingsEntries.TextAlign),
                    fontWeight = Modifier.settingsAnchor(SettingsEntries.FontWeight),
                    letterSpacing = Modifier.settingsAnchor(SettingsEntries.LetterSpacing),
                    wordSpacing = Modifier.settingsAnchor(SettingsEntries.WordSpacing),
                    paragraphSpacing = Modifier.settingsAnchor(SettingsEntries.ParagraphSpacing),
                    hyphens = Modifier.settingsAnchor(SettingsEntries.Hyphens),
                    margins = Modifier.settingsAnchor(SettingsEntries.Margins),
                    syncVerticalMargins = Modifier.settingsAnchor(SettingsEntries.SyncVerticalMargins),
                    verticalMargins = Modifier.settingsAnchor(SettingsEntries.VerticalMargins),
                    columns = Modifier.settingsAnchor(SettingsEntries.Columns),
                    footer = Modifier.settingsAnchor(SettingsEntries.Footer),
                    brightnessTimeout = Modifier.settingsAnchor(SettingsEntries.BrightnessTimeout),
                )

                SettingsExpandableGroup(
                    title = stringResource(R.string.settings_advanced),
                    expanded = advancedOpen,
                    onExpandedChange = { advancedOpen = it },
                ) {
                    AdvancedTabStrip(
                        tabs = AdvancedAppearanceTab.entries,
                        selectedTab = activeTab,
                        palette = palette,
                        labelRes = { it.labelRes },
                        hasOverrides = { tab ->
                            hasAppearanceTabOverrides(
                                tab = tab,
                                prefs = prefs,
                                readingCss = ReadingCss.Unknown,
                                scrolling = false,
                                isAtLeastMediumWidth = isAtLeastMediumWidth,
                            )
                        },
                        onSelectTab = { activeTab = it },
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        showReset = currentTabHasOverrides,
                        onReset = {
                            resetAppearanceTab(
                                tab = activeTab,
                                prefs = prefs,
                                readingCss = ReadingCss.Unknown,
                                scrolling = false,
                                isAtLeastMediumWidth = isAtLeastMediumWidth,
                                fineTypography = fineTypography,
                                onLineHeightChanged = onLineHeight,
                                onPageMarginsChanged = onPageMargins,
                                onVerticalMarginsChanged = onVerticalMargins,
                                onSyncVerticalMarginsChanged = onSyncVerticalMargins,
                                onColumnModeChanged = onColumnMode,
                                onFooterModeChanged = onFooterMode,
                                onFooterFieldChanged = onFooterField,
                                onBrightnessTimeoutChanged = onBrightnessTimeout,
                            )
                        },
                    )
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        when (activeTab) {
                            AdvancedAppearanceTab.TYPOGRAPHY -> AdvancedTypographySection(
                                prefs = prefs,
                                readingCss = ReadingCss.Unknown,
                                palette = palette,
                                fineTypography = fineTypography,
                                onLineHeightChanged = onLineHeight,
                                showPreview = false,
                                onFontWeightPreview = { previewWeight = it },
                                fineSpacingExpanded = fineSpacingExpanded,
                                onFineSpacingExpandedChange = { fineSpacingExpanded = it },
                                anchors = anchors,
                            )

                            AdvancedAppearanceTab.LAYOUT -> AdvancedLayoutSection(
                                prefs = prefs,
                                scrolling = false,
                                enabled = true,
                                showColumns = isAtLeastMediumWidth,
                                palette = palette,
                                onPageMarginsChanged = onPageMargins,
                                onTopMarginChanged = onTopMargin,
                                onBottomMarginChanged = onBottomMargin,
                                onVerticalMarginsChanged = onVerticalMargins,
                                onSyncVerticalMarginsChanged = onSyncVerticalMargins,
                                onColumnModeChanged = onColumnMode,
                                anchors = anchors,
                            )

                            AdvancedAppearanceTab.PROGRESS -> AdvancedProgressSection(
                                footerMode = prefs.footerMode,
                                footerLeft = prefs.footerLeft,
                                footerRight = prefs.footerRight,
                                palette = palette,
                                onModeSelected = onFooterMode,
                                onFieldSelected = onFooterField,
                                anchors = anchors,
                            )

                            AdvancedAppearanceTab.BRIGHTNESS -> AdvancedBrightnessSection(
                                brightnessTimeout = prefs.brightnessTimeout,
                                palette = palette,
                                onBrightnessTimeoutChanged = onBrightnessTimeout,
                                anchors = anchors,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * A few lines of a book that is not there.
 *
 * Drawn in the reading theme's own colours rather than the app's, so
 * the difference between the two — the thing the reporter of #13 could
 * not see — is on the screen where the setting is. The size, spacing
 * and margins are the real ones; the brightness is not, since it is the
 * screen's and not the page's.
 */
@Composable
private fun ReadingPreview(
    prefs: ReaderPrefs,
    theme: ReaderTheme,
    imported: List<UserFont>,
) {
    val family = prefs.font.readingFamily(imported, previewFontWeight(prefs.fontWeight))
    val textSp = 17 * prefs.fontSize
    val paragraphGap = with(LocalDensity.current) {
        previewParagraphGapSp(prefs.paragraphSpacing, textSp).sp.toDp()
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ReadingSectionLabel(stringResource(R.string.reader_preview_title))
        val topPreviewPadding = previewVerticalPadding(prefs.topMargin)
        val bottomPreviewPadding = previewVerticalPadding(prefs.bottomMargin)
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(theme.background)
                .padding(
                    start = (24 * (prefs.pageMargins ?: 1.0)).dp,
                    end = (24 * (prefs.pageMargins ?: 1.0)).dp,
                    top = topPreviewPadding,
                    bottom = bottomPreviewPadding,
                ),
        ) {
            val letterSpacing = previewLetterSpacing(prefs.letterSpacing)
            Column(verticalArrangement = Arrangement.spacedBy(paragraphGap)) {
                listOf(
                    R.string.reader_preview_body,
                    R.string.reader_preview_body_second,
                ).forEach { body ->
                    val raw = stringResource(body)
                    val styledText = remember(raw, prefs.wordSpacing, letterSpacing) {
                        applyWordSpacingPreview(raw, prefs.wordSpacing, letterSpacing)
                    }
                    Text(
                        text = styledText,
                        color = theme.foreground,
                        fontFamily = family,
                        fontSize = textSp.sp,
                        fontWeight = previewFontWeight(prefs.fontWeight),
                        letterSpacing = letterSpacing,
                        lineHeight = (textSp * (prefs.lineHeight ?: 1.4)).sp,
                        textAlign = previewTextAlign(prefs.textAlign),
                    )
                }
            }
        }
    }
}

private fun previewVerticalPadding(marginDp: Double?): Dp =
    (4.0 + (marginDp ?: ReaderPrefs.DEFAULT_VERTICAL_MARGIN_DP) * 0.5).dp
