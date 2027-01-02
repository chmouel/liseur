package com.chmouel.liseur.reader.chrome

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.em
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
import com.chmouel.liseur.data.settings.ReaderTextAlign
import com.chmouel.liseur.data.settings.ReaderTheme
import com.chmouel.liseur.data.settings.ReadingCss
import com.chmouel.liseur.data.settings.TypographyRange
import com.chmouel.liseur.data.settings.spacingCommit
import com.chmouel.liseur.data.settings.spacingThumb
import com.chmouel.liseur.ui.reading.AdvancedAppearanceFocusTarget
import com.chmouel.liseur.ui.reading.AdvancedAppearanceTab
import com.chmouel.liseur.ui.reading.FineTypographyActions
import com.chmouel.liseur.ui.reading.PreviewTypography
import com.chmouel.liseur.ui.reading.ReferenceLavenderDark
import com.chmouel.liseur.ui.reading.ReferenceLavenderLight
import com.chmouel.liseur.ui.reading.advancedAppearanceFocusTarget
import com.chmouel.liseur.ui.reading.applyWordSpacingPreview
import com.chmouel.liseur.ui.reading.countFineTypographyOverrides
import com.chmouel.liseur.ui.reading.effectivePreviewTypography
import com.chmouel.liseur.ui.reading.flatChoiceSegmentTextColor
import com.chmouel.liseur.ui.reading.hasAppearanceTabOverrides
import com.chmouel.liseur.ui.reading.hasTypographyOverrides
import com.chmouel.liseur.ui.reading.previewLetterSpacing
import com.chmouel.liseur.ui.reading.previewUsesTwoColumns
import com.chmouel.liseur.ui.reading.resetAppearanceTab
import com.chmouel.liseur.ui.reading.resolveAdvancedPalette
import com.chmouel.liseur.ui.reading.stepSpacingValue
import com.chmouel.liseur.ui.settings.search.SettingsEntries
import com.chmouel.liseur.ui.theme.BrandPalette
import com.chmouel.liseur.ui.theme.MonoPalette
import com.chmouel.liseur.ui.theme.contrastRatio
import com.chmouel.liseur.ui.theme.readingColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdvancedSheetTest {

    @Test
    fun `palette uses #CAB8FF on dark reading themes and WCAG lavender on light and sepia`() {
        val darkScheme = readingColorScheme(
            light = BrandPalette.light,
            dark = BrandPalette.dark,
            page = ReaderTheme.Preset.DARK,
            eInk = false,
        )
        val darkPalette = resolveAdvancedPalette(darkScheme, eInk = false)
        assertEquals(ReferenceLavenderDark, darkPalette.accent)
        assertTrue(contrastRatio(darkPalette.accent, darkPalette.pageSurface) >= 4.5)
        assertTrue(contrastRatio(darkPalette.accent, darkPalette.accentWash) >= 4.5)

        for (lightPage in listOf(ReaderTheme.Preset.LIGHT, ReaderTheme.Preset.SEPIA)) {
            val scheme = readingColorScheme(
                light = BrandPalette.light,
                dark = BrandPalette.dark,
                page = lightPage,
                eInk = false,
            )
            val palette = resolveAdvancedPalette(scheme, eInk = false)
            assertEquals(ReferenceLavenderLight, palette.accent)
            assertTrue(contrastRatio(palette.accent, palette.pageSurface) >= 4.5)
            assertTrue(contrastRatio(palette.accent, palette.accentWash) >= 4.5)
        }
    }

    @Test
    fun `palette maintains 4_5 contrast on both surface and accentWash on #4E4E4E dark custom surface`() {
        val customDarkScheme = readingColorScheme(
            light = BrandPalette.light,
            dark = BrandPalette.dark,
            page = ReaderTheme.Custom(0x4E4E4E, 0xFFFFFF),
            eInk = false,
        )
        val customPalette = resolveAdvancedPalette(customDarkScheme, eInk = false)
        assertTrue(contrastRatio(customPalette.accent, customDarkScheme.surface) >= 4.5)
        assertTrue(contrastRatio(customPalette.accent, customPalette.accentWash) >= 4.5)

        val directDarkScheme = BrandPalette.dark.copy(surface = Color(0xFF4E4E4E))
        val directPalette = resolveAdvancedPalette(directDarkScheme, eInk = false)
        assertTrue(contrastRatio(directPalette.accent, directDarkScheme.surface) >= 4.5)
        assertTrue(contrastRatio(directPalette.accent, directPalette.accentWash) >= 4.5)
    }

    @Test
    fun `palette respects monochrome E-Ink without pastel tints`() {
        val monoLight = readingColorScheme(
            light = MonoPalette.light,
            dark = MonoPalette.dark,
            page = ReaderTheme.Preset.LIGHT,
            eInk = true,
        )
        val palette = resolveAdvancedPalette(monoLight, eInk = true)
        assertTrue(palette.eInk)
        assertEquals(monoLight.primary, palette.accent)
        assertEquals(monoLight.outline, palette.hairline)

        val disabledSelectedText = flatChoiceSegmentTextColor(
            selected = true,
            enabled = false,
            palette = palette,
            onSurface = monoLight.onSurface,
        )
        assertEquals(palette.onAccentFill, disabledSelectedText)
        assertTrue(contrastRatio(disabledSelectedText, palette.accent) >= 4.5)
    }

    @Test
    fun `weight default and explicit 400 share a thumb but not a committed value`() {
        val range = TypographyRange.FONT_WEIGHT
        val up = stepSpacingValue(null, range, 1, 1.0)
        assertEquals(1.125, up, 0.0)
        assertEquals(0.875, stepSpacingValue(null, range, -1, 1.0), 0.0)
        assertEquals(1.0, stepSpacingValue(up, range, -1, 1.0), 0.0)
        assertEquals(1.0, spacingCommit(1f, range), 0.0)
        assertEquals(1f, spacingThumb(null, range, 1.0), 0f)
    }

    @Test
    fun `stepSpacingValue steps to zero and first notch from null default`() {
        val range = TypographyRange.LETTER_SPACING
        assertEquals(0.0, stepSpacingValue(null, range, -1), 1e-9)
        assertEquals(0.01, stepSpacingValue(null, range, 1), 1e-9)
    }

    @Test
    fun `stepSpacingValue steps across notches and clamps at bounds`() {
        val range = TypographyRange.PAGE_MARGINS
        assertEquals(0.0, stepSpacingValue(0.0, range, -1), 1e-9)
        assertEquals(0.25, stepSpacingValue(0.0, range, 1), 1e-9)
        assertEquals(1.5, stepSpacingValue(1.2, range, 1), 1e-9)
        assertEquals(4.0, stepSpacingValue(4.0, range, 1), 1e-9)
    }

    @Test
    fun `typography overrides respect ReadingCss guards`() {
        val latinCustom = ReaderPrefs(letterSpacing = 0.05, hyphens = true)
        assertEquals(2, countFineTypographyOverrides(latinCustom, ReadingCss.Default))
        assertTrue(hasTypographyOverrides(latinCustom, ReadingCss.Default))
        assertEquals(2, countFineTypographyOverrides(latinCustom, ReadingCss.Unknown))
        assertTrue(hasTypographyOverrides(latinCustom, ReadingCss.Unknown))

        assertEquals(0, countFineTypographyOverrides(latinCustom, ReadingCss.Cjk))
        assertFalse(hasTypographyOverrides(latinCustom, ReadingCss.Cjk))

        val cjkAlignOnly = ReaderPrefs(textAlign = ReaderTextAlign.JUSTIFIED)
        assertFalse(hasTypographyOverrides(cjkAlignOnly, ReadingCss.Cjk))
        assertTrue(hasTypographyOverrides(cjkAlignOnly, ReadingCss.Rtl))

        val fixedBook = ReaderPrefs(lineHeight = 1.8, fontWeight = 1.75)
        assertFalse(hasTypographyOverrides(fixedBook, ReadingCss.Unsupported))
    }

    @Test
    fun `effectivePreviewTypography masks settings the book cannot honour`() {
        val custom = ReaderPrefs(
            lineHeight = 1.8,
            fontWeight = 1.75,
            textAlign = ReaderTextAlign.JUSTIFIED,
            letterSpacing = 0.05,
            wordSpacing = 0.1,
            paragraphSpacing = 0.75,
        )

        val defaultPreview = effectivePreviewTypography(custom, ReadingCss.Default)
        assertEquals(
            PreviewTypography(
                lineHeight = 1.8,
                fontWeight = 1.75,
                textAlign = ReaderTextAlign.JUSTIFIED,
                letterSpacing = 0.05,
                wordSpacing = 0.1,
                paragraphSpacing = 0.75,
            ),
            defaultPreview,
        )

        val rtlPreview = effectivePreviewTypography(custom, ReadingCss.Rtl)
        assertEquals(
            PreviewTypography(
                lineHeight = 1.8,
                fontWeight = 1.75,
                textAlign = ReaderTextAlign.JUSTIFIED,
                letterSpacing = null,
                wordSpacing = null,
                paragraphSpacing = 0.75,
            ),
            rtlPreview,
        )

        val cjkPreview = effectivePreviewTypography(custom, ReadingCss.Cjk)
        assertEquals(
            PreviewTypography(
                lineHeight = 1.8,
                fontWeight = 1.75,
                textAlign = ReaderTextAlign.DEFAULT,
                letterSpacing = null,
                wordSpacing = null,
                paragraphSpacing = 0.75,
            ),
            cjkPreview,
        )

        val unsupportedPreview = effectivePreviewTypography(custom, ReadingCss.Unsupported)
        assertEquals(
            PreviewTypography(
                lineHeight = null,
                fontWeight = null,
                textAlign = ReaderTextAlign.DEFAULT,
                letterSpacing = null,
                wordSpacing = null,
                paragraphSpacing = null,
            ),
            unsupportedPreview,
        )
    }

    @Test
    fun `applyWordSpacingPreview styles spaces only when wordSpacing is positive`() {
        val plain = applyWordSpacingPreview("One two", null)
        assertTrue(plain.spanStyles.isEmpty())

        val zero = applyWordSpacingPreview("One two", 0.0)
        assertTrue(zero.spanStyles.isEmpty())

        val spaced = applyWordSpacingPreview("One two", 0.2)
        assertEquals("One two", spaced.text)
        assertEquals(1, spaced.spanStyles.size)
        assertEquals(3, spaced.spanStyles.single().start)
        assertEquals(4, spaced.spanStyles.single().end)
        assertEquals((0.2 * 0.45).em, spaced.spanStyles.single().item.letterSpacing)

        val baseLetterSpacing = previewLetterSpacing(0.1)
        val combined = applyWordSpacingPreview("One two", 0.2, baseLetterSpacing)
        assertEquals(
            (baseLetterSpacing.value.toDouble() + 0.2 * 0.45).em,
            combined.spanStyles.single().item.letterSpacing,
        )
    }

    @Test
    fun `previewUsesTwoColumns resolves AUTO against medium width and scrolling`() {
        assertTrue(previewUsesTwoColumns(ColumnMode.AUTO, scrolling = false, isAtLeastMediumWidth = true))
        assertFalse(previewUsesTwoColumns(ColumnMode.AUTO, scrolling = false, isAtLeastMediumWidth = false))
        assertFalse(previewUsesTwoColumns(ColumnMode.AUTO, scrolling = true, isAtLeastMediumWidth = true))

        assertFalse(previewUsesTwoColumns(ColumnMode.TWO, scrolling = false, isAtLeastMediumWidth = false))
        assertTrue(previewUsesTwoColumns(ColumnMode.TWO, scrolling = false, isAtLeastMediumWidth = true))
        assertFalse(previewUsesTwoColumns(ColumnMode.TWO, scrolling = true, isAtLeastMediumWidth = true))

        assertFalse(previewUsesTwoColumns(ColumnMode.ONE, scrolling = false, isAtLeastMediumWidth = true))
        assertFalse(previewUsesTwoColumns(ColumnMode.ONE, scrolling = false, isAtLeastMediumWidth = false))
    }

    @Test
    fun `shouldResetAdvancedScroll resets on fresh open nonce or section change but preserves selection toolbar return`() {
        assertTrue(
            shouldResetAdvancedScroll(
                previousOpenNonce = 0,
                openNonce = 1,
                previousSection = AdvancedSection.TYPOGRAPHY,
                selectedSection = AdvancedSection.TYPOGRAPHY,
            ),
        )
        assertTrue(
            shouldResetAdvancedScroll(
                previousOpenNonce = 1,
                openNonce = 1,
                previousSection = AdvancedSection.TYPOGRAPHY,
                selectedSection = AdvancedSection.BEHAVIOUR,
            ),
        )
        assertFalse(
            shouldResetAdvancedScroll(
                previousOpenNonce = 1,
                openNonce = 1,
                previousSection = AdvancedSection.BEHAVIOUR,
                selectedSection = AdvancedSection.BEHAVIOUR,
            ),
        )
    }

    @Test
    fun `behaviour overrides detect keepScreenOn false`() {
        assertFalse(
            hasSectionOverrides(
                section = AdvancedSection.BEHAVIOUR,
                prefs = ReaderPrefs(),
                scrolling = false,
                autoScrollSpeed = AutoScrollPreference.DEFAULT_STEP,
                typographyIsOwn = false,
                readingCss = ReadingCss.Default,
                edgeBrightness = EdgeBrightness.LEFT,
                orientation = ReaderOrientation.AUTO,
                isAtLeastMediumWidth = true,
                orientationHonoured = true,
                keepScreenOn = true,
            ),
        )
        assertTrue(
            hasSectionOverrides(
                section = AdvancedSection.BEHAVIOUR,
                prefs = ReaderPrefs(),
                scrolling = false,
                autoScrollSpeed = AutoScrollPreference.DEFAULT_STEP,
                typographyIsOwn = false,
                readingCss = ReadingCss.Default,
                edgeBrightness = EdgeBrightness.LEFT,
                orientation = ReaderOrientation.AUTO,
                isAtLeastMediumWidth = true,
                orientationHonoured = true,
                keepScreenOn = false,
            ),
        )
    }

    @Test
    fun `layout overrides respect scrolling, width, and fixed layout guards`() {
        val verticalAndColumnPrefs = ReaderPrefs(
            topMargin = 24.0,
            columnMode = ColumnMode.TWO,
            syncVerticalMargins = false,
        )
        assertTrue(
            hasSectionOverrides(
                section = AdvancedSection.LAYOUT,
                prefs = verticalAndColumnPrefs,
                scrolling = false,
                autoScrollSpeed = AutoScrollPreference.DEFAULT_STEP,
                typographyIsOwn = false,
                readingCss = ReadingCss.Default,
                edgeBrightness = EdgeBrightness.LEFT,
                orientation = ReaderOrientation.AUTO,
                isAtLeastMediumWidth = true,
                orientationHonoured = true,
            ),
        )
        assertFalse(
            hasSectionOverrides(
                section = AdvancedSection.LAYOUT,
                prefs = verticalAndColumnPrefs,
                scrolling = true,
                autoScrollSpeed = AutoScrollPreference.DEFAULT_STEP,
                typographyIsOwn = false,
                readingCss = ReadingCss.Default,
                edgeBrightness = EdgeBrightness.LEFT,
                orientation = ReaderOrientation.AUTO,
                isAtLeastMediumWidth = true,
                orientationHonoured = true,
            ),
        )
        assertFalse(
            hasSectionOverrides(
                section = AdvancedSection.LAYOUT,
                prefs = verticalAndColumnPrefs.copy(pageMargins = 2.0),
                scrolling = false,
                autoScrollSpeed = AutoScrollPreference.DEFAULT_STEP,
                typographyIsOwn = false,
                readingCss = ReadingCss.Unsupported,
                edgeBrightness = EdgeBrightness.LEFT,
                orientation = ReaderOrientation.AUTO,
                isAtLeastMediumWidth = true,
                orientationHonoured = true,
            ),
        )
    }

    @Test
    fun `resetSection restores defaults for each section independently`() {
        var lineHeight: Double? = 1.8
        var textAlign = ReaderTextAlign.JUSTIFIED
        var hyphens: Boolean? = false
        var fontWeight: Double? = 1.75
        var letterSpacing: Double? = 0.05
        var wordSpacing: Double? = 0.1
        var paragraphSpacing: Double? = 0.5
        var pageMargins: Double? = 1.5
        var topMargin: Double? = 20.0
        var bottomMargin: Double? = 28.0
        var syncVertical = false
        var columnMode = ColumnMode.TWO
        var footerMode = FooterMode.NONE
        var footerLeft = FooterField.CLOCK
        var footerRight = FooterField.BATTERY
        var pageTurn = PageTurnStyle.LIFT
        var scrollSpeed = 8f
        var keepScreenOn = false
        var typographyOwn = true
        var edgeBrightness = EdgeBrightness.RIGHT
        var orientation = ReaderOrientation.PORTRAIT

        val fineActions = FineTypographyActions(
            onTextAlignChanged = { textAlign = it },
            onHyphensChanged = { hyphens = it },
            onFontWeightChanged = { fontWeight = it },
            onLetterSpacingChanged = { letterSpacing = it },
            onWordSpacingChanged = { wordSpacing = it },
            onParagraphSpacingChanged = { paragraphSpacing = it },
        )

        fun currentPrefs() = ReaderPrefs(
            lineHeight = lineHeight,
            textAlign = textAlign,
            hyphens = hyphens,
            fontWeight = fontWeight,
            letterSpacing = letterSpacing,
            wordSpacing = wordSpacing,
            paragraphSpacing = paragraphSpacing,
            pageMargins = pageMargins,
            topMargin = topMargin,
            bottomMargin = bottomMargin,
            syncVerticalMargins = syncVertical,
            columnMode = columnMode,
            footerMode = footerMode,
            footerLeft = footerLeft,
            footerRight = footerRight,
            pageTurnStyle = pageTurn,
            autoScrollSpeed = scrollSpeed,
        )

        fun triggerReset(section: AdvancedSection, scrolling: Boolean = false) {
            resetSection(
                section = section,
                prefs = currentPrefs(),
                scrolling = scrolling,
                readingCss = ReadingCss.Default,
                isAtLeastMediumWidth = true,
                orientationHonoured = true,
                keepScreenOn = keepScreenOn,
                fineTypography = fineActions,
                onLineHeightChanged = { lineHeight = it },
                onPageMarginsChanged = { pageMargins = it },
                onVerticalMarginsChanged = {
                    topMargin = it
                    bottomMargin = it
                },
                onSyncVerticalMarginsChanged = { syncVertical = it },
                onColumnModeChanged = { columnMode = it },
                onFooterModeChanged = { footerMode = it },
                onFooterFieldChanged = { slot, field ->
                    if (slot == FooterSlot.LEFT) footerLeft = field else footerRight = field
                },
                onPageTurnStyleChanged = { pageTurn = it },
                onAutoScrollSpeedChanged = { scrollSpeed = it },
                onKeepScreenOnChanged = { keepScreenOn = it },
                onTypographyIsOwnChanged = { typographyOwn = it },
                onEdgeBrightnessChanged = { edgeBrightness = it },
                onOrientationChanged = { orientation = it },
            )
        }

        triggerReset(AdvancedSection.TYPOGRAPHY)
        assertNull(lineHeight)
        assertEquals(ReaderTextAlign.DEFAULT, textAlign)
        assertNull(hyphens)
        assertNull(fontWeight)
        assertNull(letterSpacing)
        assertNull(wordSpacing)
        assertNull(paragraphSpacing)
        assertEquals(1.5, pageMargins!!, 1e-9)

        triggerReset(AdvancedSection.LAYOUT)
        assertNull(pageMargins)
        assertNull(topMargin)
        assertNull(bottomMargin)
        assertTrue(syncVertical)
        assertEquals(ColumnMode.Default, columnMode)

        triggerReset(AdvancedSection.PROGRESS)
        assertEquals(FooterField.defaultFor(FooterSlot.LEFT), footerLeft)
        assertEquals(FooterMode.Default, footerMode)
        assertEquals(FooterField.defaultFor(FooterSlot.RIGHT), footerRight)

        triggerReset(AdvancedSection.BEHAVIOUR, scrolling = false)
        assertEquals(PageTurnStyle.Default, pageTurn)
        assertEquals(EdgeBrightness.LEFT, edgeBrightness)
        assertEquals(ReaderOrientation.AUTO, orientation)
        assertTrue(keepScreenOn)
        assertEquals(8f, scrollSpeed, 1e-6f)

        triggerReset(AdvancedSection.BEHAVIOUR, scrolling = true)
        assertEquals(AutoScrollPreference.DEFAULT_STEP, scrollSpeed, 1e-6f)

        triggerReset(AdvancedSection.BOOK)
        assertFalse(typographyOwn)
    }

    @Test
    fun `resetSection layout skips redundant writes when fields are already default`() {
        var pageMarginsCalls = 0
        var syncCalls = 0
        var verticalCalls = 0
        var columnCalls = 0

        val fineActions = FineTypographyActions(
            onTextAlignChanged = {},
            onHyphensChanged = {},
            onFontWeightChanged = {},
            onLetterSpacingChanged = {},
            onWordSpacingChanged = {},
            onParagraphSpacingChanged = {},
        )

        resetSection(
            section = AdvancedSection.LAYOUT,
            prefs = ReaderPrefs(pageMargins = 1.5, syncVerticalMargins = true),
            scrolling = false,
            readingCss = ReadingCss.Default,
            isAtLeastMediumWidth = true,
            orientationHonoured = true,
            keepScreenOn = true,
            fineTypography = fineActions,
            onLineHeightChanged = {},
            onPageMarginsChanged = { pageMarginsCalls++ },
            onVerticalMarginsChanged = { verticalCalls++ },
            onSyncVerticalMarginsChanged = { syncCalls++ },
            onColumnModeChanged = { columnCalls++ },
            onFooterModeChanged = {},
            onFooterFieldChanged = { _, _ -> },
            onPageTurnStyleChanged = {},
            onAutoScrollSpeedChanged = {},
            onKeepScreenOnChanged = {},
            onTypographyIsOwnChanged = {},
            onEdgeBrightnessChanged = {},
            onOrientationChanged = {},
        )

        assertEquals(1, pageMarginsCalls)
        assertEquals(0, syncCalls)
        assertEquals(0, verticalCalls)
        assertEquals(0, columnCalls)
    }

    @Test
    fun `shared appearance tab overrides and resets match across Typography, Layout, and Progress`() {
        val modified = ReaderPrefs(
            lineHeight = 1.2,
            pageMargins = 2.0,
            footerMode = FooterMode.CHAPTER_TITLE,
        )
        assertTrue(hasAppearanceTabOverrides(AdvancedAppearanceTab.TYPOGRAPHY, modified))
        assertTrue(hasAppearanceTabOverrides(AdvancedAppearanceTab.LAYOUT, modified))
        assertTrue(hasAppearanceTabOverrides(AdvancedAppearanceTab.PROGRESS, modified))

        var resetLineHeightCalled = false
        var resetMarginsCalled = false
        var resetFooterCalled = false
        val fineActions = FineTypographyActions({}, {}, {}, {}, {}, {})

        resetAppearanceTab(
            tab = AdvancedAppearanceTab.TYPOGRAPHY,
            prefs = modified,
            fineTypography = fineActions,
            onLineHeightChanged = { if (it == null) resetLineHeightCalled = true },
            onPageMarginsChanged = {},
            onVerticalMarginsChanged = {},
            onSyncVerticalMarginsChanged = {},
            onColumnModeChanged = {},
            onFooterModeChanged = {},
            onFooterFieldChanged = { _, _ -> },
        )
        assertTrue(resetLineHeightCalled)

        resetAppearanceTab(
            tab = AdvancedAppearanceTab.LAYOUT,
            prefs = modified,
            fineTypography = fineActions,
            onLineHeightChanged = {},
            onPageMarginsChanged = { if (it == null) resetMarginsCalled = true },
            onVerticalMarginsChanged = {},
            onSyncVerticalMarginsChanged = {},
            onColumnModeChanged = {},
            onFooterModeChanged = {},
            onFooterFieldChanged = { _, _ -> },
        )
        assertTrue(resetMarginsCalled)

        resetAppearanceTab(
            tab = AdvancedAppearanceTab.PROGRESS,
            prefs = modified,
            fineTypography = fineActions,
            onLineHeightChanged = {},
            onPageMarginsChanged = {},
            onVerticalMarginsChanged = {},
            onSyncVerticalMarginsChanged = {},
            onColumnModeChanged = {},
            onFooterModeChanged = { if (it == FooterMode.Default) resetFooterCalled = true },
            onFooterFieldChanged = { _, _ -> },
        )
        assertTrue(resetFooterCalled)
    }

    @Test
    fun `advancedAppearanceFocusTarget maps every advanced ReadingAppearance search entry`() {
        assertEquals(
            AdvancedAppearanceFocusTarget(AdvancedAppearanceTab.TYPOGRAPHY, expandFineSpacing = false),
            advancedAppearanceFocusTarget(SettingsEntries.LineSpacing.key),
        )
        assertEquals(
            AdvancedAppearanceFocusTarget(AdvancedAppearanceTab.TYPOGRAPHY, expandFineSpacing = false),
            advancedAppearanceFocusTarget(SettingsEntries.TextAlign.key),
        )
        assertEquals(
            AdvancedAppearanceFocusTarget(AdvancedAppearanceTab.TYPOGRAPHY, expandFineSpacing = false),
            advancedAppearanceFocusTarget(SettingsEntries.FontWeight.key),
        )

        for (fineEntry in listOf(
            SettingsEntries.LetterSpacing,
            SettingsEntries.WordSpacing,
            SettingsEntries.ParagraphSpacing,
            SettingsEntries.Hyphens,
        )) {
            assertEquals(
                AdvancedAppearanceFocusTarget(AdvancedAppearanceTab.TYPOGRAPHY, expandFineSpacing = true),
                advancedAppearanceFocusTarget(fineEntry.key),
            )
        }

        for (layoutEntry in listOf(
            SettingsEntries.Margins,
            SettingsEntries.VerticalMargins,
            SettingsEntries.SyncVerticalMargins,
            SettingsEntries.Columns,
        )) {
            assertEquals(
                AdvancedAppearanceFocusTarget(AdvancedAppearanceTab.LAYOUT, expandFineSpacing = false),
                advancedAppearanceFocusTarget(layoutEntry.key),
            )
        }

        assertEquals(
            AdvancedAppearanceFocusTarget(AdvancedAppearanceTab.PROGRESS, expandFineSpacing = false),
            advancedAppearanceFocusTarget(SettingsEntries.Footer.key),
        )
        assertEquals(
            AdvancedAppearanceFocusTarget(AdvancedAppearanceTab.BRIGHTNESS, expandFineSpacing = false),
            advancedAppearanceFocusTarget(SettingsEntries.BrightnessTimeout.key),
        )

        assertNull(advancedAppearanceFocusTarget(null))
        assertNull(advancedAppearanceFocusTarget(SettingsEntries.ReaderTheme.key))
        assertNull(advancedAppearanceFocusTarget(SettingsEntries.FontSize.key))
        assertNull(advancedAppearanceFocusTarget(SettingsEntries.PageTurnStyle.key))
    }

    @Test
    fun `appearance layout tab respects isAtLeastMediumWidth for column overrides`() {
        val columnOnly = ReaderPrefs(columnMode = ColumnMode.TWO)
        assertTrue(
            hasAppearanceTabOverrides(
                tab = AdvancedAppearanceTab.LAYOUT,
                prefs = columnOnly,
                isAtLeastMediumWidth = true,
            ),
        )
        assertFalse(
            hasAppearanceTabOverrides(
                tab = AdvancedAppearanceTab.LAYOUT,
                prefs = columnOnly,
                isAtLeastMediumWidth = false,
            ),
        )
    }

    @Test
    fun `brightness timeout counts as override and resets in appearance brightness tab and reader behaviour section`() {
        val defaultPrefs = ReaderPrefs()
        val withTimeout = ReaderPrefs(brightnessTimeout = BrightnessTimeout.FIFTEEN_MINUTES)

        assertFalse(hasAppearanceTabOverrides(AdvancedAppearanceTab.BRIGHTNESS, defaultPrefs))
        assertTrue(hasAppearanceTabOverrides(AdvancedAppearanceTab.BRIGHTNESS, withTimeout))

        var resetAppearanceTimeout: BrightnessTimeout? = null
        resetAppearanceTab(
            tab = AdvancedAppearanceTab.BRIGHTNESS,
            prefs = withTimeout,
            fineTypography = FineTypographyActions({}, {}, {}, {}, {}, {}),
            onLineHeightChanged = {},
            onPageMarginsChanged = {},
            onVerticalMarginsChanged = {},
            onSyncVerticalMarginsChanged = {},
            onColumnModeChanged = {},
            onFooterModeChanged = {},
            onFooterFieldChanged = { _, _ -> },
            onBrightnessTimeoutChanged = { resetAppearanceTimeout = it },
        )
        assertEquals(BrightnessTimeout.NEVER, resetAppearanceTimeout)

        assertTrue(
            hasSectionOverrides(
                section = AdvancedSection.BEHAVIOUR,
                prefs = withTimeout,
                scrolling = false,
                autoScrollSpeed = AutoScrollPreference.DEFAULT_STEP,
                typographyIsOwn = false,
                readingCss = ReadingCss.Default,
                edgeBrightness = EdgeBrightness.LEFT,
                orientation = ReaderOrientation.AUTO,
                isAtLeastMediumWidth = true,
                orientationHonoured = true,
                keepScreenOn = true,
            ),
        )

        var resetBehaviourTimeout: BrightnessTimeout? = null
        resetSection(
            section = AdvancedSection.BEHAVIOUR,
            prefs = withTimeout,
            scrolling = false,
            readingCss = ReadingCss.Default,
            isAtLeastMediumWidth = true,
            orientationHonoured = true,
            keepScreenOn = true,
            fineTypography = FineTypographyActions({}, {}, {}, {}, {}, {}),
            onLineHeightChanged = {},
            onPageMarginsChanged = {},
            onVerticalMarginsChanged = {},
            onSyncVerticalMarginsChanged = {},
            onColumnModeChanged = {},
            onFooterModeChanged = {},
            onFooterFieldChanged = { _, _ -> },
            onPageTurnStyleChanged = {},
            onAutoScrollSpeedChanged = {},
            onKeepScreenOnChanged = {},
            onTypographyIsOwnChanged = {},
            onEdgeBrightnessChanged = {},
            onBrightnessTimeoutChanged = { resetBehaviourTimeout = it },
            onOrientationChanged = {},
        )
        assertEquals(BrightnessTimeout.NEVER, resetBehaviourTimeout)
    }
}
