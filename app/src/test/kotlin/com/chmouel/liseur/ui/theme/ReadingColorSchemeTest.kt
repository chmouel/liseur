package com.chmouel.liseur.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import com.chmouel.liseur.data.settings.ReaderTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * What the reader's chrome is painted in, checked two ways.
 *
 * The exact-role tests below say the scheme is built the way it was meant
 * to be. They would all still pass if it were unreadable, so the second
 * half measures contrast instead, over every reading theme and both
 * palettes. That half is what the mix factors in `ReadingColorScheme.kt`
 * are actually tuned against.
 */
class ReadingColorSchemeTest {

    private fun scheme(
        page: ReaderTheme,
        palette: PalettePair = BrandPalette,
        eInk: Boolean = false,
    ) = readingColorScheme(
        light = palette.light,
        dark = palette.dark,
        page = page,
        eInk = eInk,
    )

    private val palettes = listOf("brand" to BrandPalette, "mono" to MonoPalette)

    // ---- the page --------------------------------------------------------

    @Test
    fun `every plain surface is the page itself`() {
        for (page in ReaderTheme.entries) {
            val s = scheme(page)
            assertEquals("background of $page", page.background, s.background)
            assertEquals("surface of $page", page.background, s.surface)
            assertEquals("surfaceBright of $page", page.background, s.surfaceBright)
            assertEquals(
                "surfaceContainerLowest of $page",
                page.background,
                s.surfaceContainerLowest,
            )
        }
    }

    @Test
    fun `ink on the page is the reading theme's own`() {
        for (page in ReaderTheme.entries) {
            val s = scheme(page)
            assertEquals("onBackground of $page", page.foreground, s.onBackground)
            assertEquals("onSurface of $page", page.foreground, s.onSurface)
        }
    }

    @Test
    fun `raised containers climb rather than jump about`() {
        // This deliberately does not assert that each step differs from
        // the page: on the Black theme the lowest steps round back to
        // pure black, and a sheet that is exactly the page is what
        // NoteSheet and FootnoteCard already draw. What has to hold is
        // the order, so "high" never reads as lower than "low".
        for (page in ReaderTheme.entries) {
            val s = scheme(page)
            val steps = listOf(
                s.surfaceContainerLowest,
                s.surfaceContainerLow,
                s.surfaceContainer,
                s.surfaceContainerHigh,
                s.surfaceContainerHighest,
            ).map { wcagContrastRatio(it, page.background) }
            assertEquals(
                "raised containers on $page should get progressively more ink",
                steps.sorted(),
                steps,
            )
        }
    }

    @Test
    fun `a sheet on a light page is visibly lifted off it`() {
        // Where the page has room for it, elevation should actually show.
        // Black is excluded by its own definition, above.
        for (page in listOf(ReaderTheme.LIGHT, ReaderTheme.SEPIA, ReaderTheme.DARK)) {
            val s = scheme(page)
            assertTrue(
                "surfaceContainerHighest on $page should differ from the page",
                s.surfaceContainerHighest != page.background,
            )
        }
    }

    // ---- the bars over it ------------------------------------------------

    @Test
    fun `a sheet asks the bars for what the page asks them for`() {
        // A sheet is a window of its own and sets the bar icons from its
        // own paper, which is the page's. If those two answers could
        // differ, opening or closing a sheet would flip the status bar's
        // icons out from under a page that had not changed — and a theme
        // changed from an open sheet would leave them behind (#225).
        for ((name, palette) in palettes) {
            for (page in ReaderTheme.entries) {
                assertEquals(
                    "bar icons over a $name $page sheet",
                    page.isDarkPage,
                    isDarkSurface(scheme(page, palette).surface),
                )
            }
        }
    }

    // ---- the accents -----------------------------------------------------

    @Test
    fun `accents come from the palette matching the page's lightness`() {
        // A night page takes the dark scheme's accents even under a light
        // app, which is the whole point: the light scheme's dark brown on
        // a black page is the pairing this prevents.
        for (page in ReaderTheme.entries) {
            val base = if (page.isDarkPage) BrandPalette.dark else BrandPalette.light
            val s = scheme(page)
            assertEquals("primary on $page", base.primary, s.primary)
            assertEquals("onPrimary on $page", base.onPrimary, s.onPrimary)
            assertEquals("primaryContainer on $page", base.primaryContainer, s.primaryContainer)
            assertEquals("secondary on $page", base.secondary, s.secondary)
            assertEquals("tertiary on $page", base.tertiary, s.tertiary)
            assertEquals("error on $page", base.error, s.error)
            assertEquals("onError on $page", base.onError, s.onError)
            assertEquals("inversePrimary on $page", base.inversePrimary, s.inversePrimary)
        }
    }

    @Test
    fun `the failed-lookup red follows the page and not the app`() {
        // The case from the bug report's neighbourhood: a reader on a black
        // page with the app still light. The message must not arrive in the
        // light scheme's dark red.
        assertEquals(BrandPalette.dark.error, scheme(ReaderTheme.BLACK).error)
        assertEquals(BrandPalette.light.error, scheme(ReaderTheme.SEPIA).error)
        assertTrue(
            "the two schemes should not agree about red, or this proves nothing",
            BrandPalette.dark.error != BrandPalette.light.error,
        )
    }

    // ---- the rest --------------------------------------------------------

    @Test
    fun `elevation cannot tint the page`() {
        for (page in ReaderTheme.entries) {
            assertEquals(
                "surfaceTint on $page",
                Color.Transparent,
                scheme(page).surfaceTint,
            )
        }
    }

    @Test
    fun `a scrim darkens, whatever the page`() {
        // Built from a night page's own ink it would lighten the page
        // instead of pushing it back.
        for (page in ReaderTheme.entries) {
            assertEquals("scrim on $page", Color.Black, scheme(page).scrim)
        }
    }

    @Test
    fun `inverse surfaces swap the page`() {
        for (page in ReaderTheme.entries) {
            val s = scheme(page)
            assertEquals(page.foreground, s.inverseSurface)
            assertEquals(page.background, s.inverseOnSurface)
        }
    }

    @Test
    fun `electronic paper gets the full ink rather than a wash`() {
        for (page in ReaderTheme.entries) {
            assertEquals(
                "onSurfaceVariant on $page under e-ink",
                page.foreground,
                scheme(page, eInk = true).onSurfaceVariant,
            )
            if (page.isDim) continue
            assertTrue(
                "a screen that can dither should still get the quieter wash on $page",
                scheme(page, eInk = false).onSurfaceVariant != page.foreground,
            )
        }
    }

    // ---- contrast --------------------------------------------------------

    /** Every surface a reader might see text or a border laid over. */
    private fun surfacesOf(s: ColorScheme) = listOf(
        "surface" to s.surface,
        "surfaceBright" to s.surfaceBright,
        "surfaceDim" to s.surfaceDim,
        "surfaceVariant" to s.surfaceVariant,
        "surfaceContainerLowest" to s.surfaceContainerLowest,
        "surfaceContainerLow" to s.surfaceContainerLow,
        "surfaceContainer" to s.surfaceContainer,
        "surfaceContainerHigh" to s.surfaceContainerHigh,
        "surfaceContainerHighest" to s.surfaceContainerHighest,
    )

    private val customPages = listOf(
        ReaderTheme.Custom(0x002B36, 0xA8B5B5),
        ReaderTheme.Custom(0xFBF1C7, 0x3C3836),
        ReaderTheme.Custom(0x808080, 0x000000),
        ReaderTheme.Custom(0x0B3D91, 0xFFD60A),
        ReaderTheme.Custom(0xA8B5B5, 0x002B36),
        ReaderTheme.Custom(0x000000, 0x000000),
        ReaderTheme.Custom(0xFFFFFF, 0xFFFFFF),
    )

    private fun eachScheme(body: (String, ColorScheme) -> Unit) {
        for (page in ReaderTheme.entries + customPages) {
            for ((name, palette) in palettes) {
                for (eInk in listOf(false, true)) {
                    body("$page/$name/eInk=$eInk", scheme(page, palette, eInk))
                }
            }
        }
    }

    private fun assertContrast(where: String, fg: Color, bg: Color, atLeast: Double) {
        val ratio = wcagContrastRatio(fg, bg)
        assertTrue(
            "$where: contrast %.2f is below %.1f".format(ratio, atLeast),
            ratio >= atLeast,
        )
    }

    @Test
    fun `body text is readable on every surface it can land on`() {
        assertContrast(
            "Nocturne page ink on background",
            ReaderTheme.NOCTURNE.foreground,
            ReaderTheme.NOCTURNE.background,
            10.0,
        )
        eachScheme { where, s ->
            for ((name, surface) in surfacesOf(s)) {
                assertContrast("$where onSurface on $name", s.onSurface, surface, TEXT)
            }
        }
    }

    @Test
    fun `the quieter label is readable on every surface it can land on`() {
        // It is the supporting text inside sheets and cards, not only on the
        // bare page, so a raised container has to hold it too.
        eachScheme { where, s ->
            for ((name, surface) in surfacesOf(s)) {
                assertContrast(
                    "$where onSurfaceVariant on $name",
                    s.onSurfaceVariant,
                    surface,
                    TEXT,
                )
            }
        }
    }

    @Test
    fun `faded ink on a dim page stays readable`() {
        // The reader's own screens soften the ink by hand; a dim page has
        // no contrast to give away, whatever the fade asked for.
        for (page in ReaderTheme.entries.filter { it.isDim }) {
            for (alpha in listOf(0.45f, 0.6f, 0.82f)) {
                assertContrast(
                    "$page faded($alpha)",
                    page.faded(alpha).compositeOver(page.background),
                    page.background,
                    TEXT,
                )
            }
        }
    }

    @Test
    fun `accents drawn straight on the page are readable`() {
        // The definition sheet puts the part of speech in primary and the
        // lookup failure in error, both directly on the sheet's own surface.
        eachScheme { where, s ->
            assertContrast("$where primary on surface", s.primary, s.surface, TEXT)
            assertContrast("$where error on surface", s.error, s.surface, TEXT)
        }
    }

    @Test
    fun `custom-theme accents stay readable on every raised container`() {
        // Custom pages can replace primary/error with fallback ink when the
        // palette accents disappear into the page; the replacements still have
        // to hold contrast inside every raised layer.
        for (page in customPages) {
            for ((name, palette) in palettes) {
                for (eInk in listOf(false, true)) {
                    val where = "$page/$name/eInk=$eInk"
                    val s = scheme(page, palette, eInk)
                    val raised = listOf(
                        "surfaceContainerLow" to s.surfaceContainerLow,
                        "surfaceContainer" to s.surfaceContainer,
                        "surfaceContainerHigh" to s.surfaceContainerHigh,
                        "surfaceContainerHighest" to s.surfaceContainerHighest,
                    )
                    for ((surfaceName, surface) in raised) {
                        assertContrast("$where primary on $surfaceName", s.primary, surface, TEXT)
                        assertContrast("$where error on $surfaceName", s.error, surface, TEXT)
                    }
                }
            }
        }
    }

    @Test
    fun `isDarkSurface matches custom page darkness on mid-tone surfaces`() {
        val midTone = Color(0xFFB0B0B0)
        val page = ReaderTheme.Custom(0xB0B0B0, 0x000000)
        assertEquals(page.isDarkPage, isDarkSurface(midTone))
        assertFalse(isDarkSurface(midTone))
    }

    @Test
    fun `an outline separates what it encloses`() {
        // Text-field borders, the e-ink footnote card's edge, and the
        // selection bar, which is an outline on surfaceContainerHighest.
        eachScheme { where, s ->
            assertContrast("$where outline on surface", s.outline, s.surface, NON_TEXT)
            assertContrast(
                "$where outline on surfaceContainerHighest",
                s.outline,
                s.surfaceContainerHighest,
                NON_TEXT,
            )
        }
    }

    @Test
    fun `an accent's own label is readable on it`() {
        // Inherited from Material rather than derived here, so this is a
        // tripwire for a future palette edit rather than a claim about
        // this change.
        eachScheme { where, s ->
            assertContrast("$where onPrimary on primary", s.onPrimary, s.primary, TEXT)
            assertContrast(
                "$where onPrimaryContainer on primaryContainer",
                s.onPrimaryContainer,
                s.primaryContainer,
                TEXT,
            )
            assertContrast("$where onError on error", s.onError, s.error, TEXT)
        }
    }

    // ---- the loading indicator -------------------------------------------

    /*
     * The one accent in the reader allowed to stay the app's own, wallpaper
     * colours included. What has to hold is that it is only ever the app's
     * when it can actually be seen on the page, and that it is nobody's
     * business at all until somebody turns dynamic colour on.
     */

    /** A wallpaper accent, at the two tones Material would pick for one. */
    private val aquamarineLight = Color(0xFF00696B)
    private val aquamarineDark = Color(0xFF4FD8DB)

    private fun pageAccent(page: ReaderTheme, palette: PalettePair) =
        scheme(page, palette).primary

    @Test
    fun `the app's accent is kept when it can be seen on the page`() {
        for (page in ReaderTheme.entries) {
            val wallpaper = if (page.isDarkPage) aquamarineDark else aquamarineLight
            assertEquals(
                "the wallpaper accent should survive on $page",
                wallpaper,
                loadingAccentOn(page, wallpaper, pageAccent(page, BrandPalette)),
            )
        }
    }

    @Test
    fun `an accent that vanishes into the page is refused`() {
        // A colour close enough to each page to disappear into it. The
        // reader would be left watching a wait with nothing in it.
        for (page in ReaderTheme.entries) {
            val fallback = pageAccent(page, BrandPalette)
            assertEquals(
                "an accent the colour of $page should be refused",
                fallback,
                loadingAccentOn(page, page.background, fallback),
            )
        }
    }

    @Test
    fun `wallpaper colour off changes nothing at all`() {
        // The whole safety argument for the exception. Walk the settings
        // the way the app walks them, through eInkPalette() and the
        // wallpaper gate, and check that wherever that gate is shut the
        // accent the indicator takes is the one the page already had.
        val shut = listOf(
            FixedPalette("dynamic colour off", dynamicColor = false),
            FixedPalette("below API 31", available = false),
            FixedPalette("e-ink, monochrome", eInk = true),
            FixedPalette("e-ink, colour", eInk = true, colorEInk = true),
        )
        for (settings in shut) {
            val ink = eInkPalette(settings.eInk, settings.colorEInk)
            assertTrue(
                "${settings.name} should not be taking wallpaper colours",
                !usesWallpaperColours(ink, settings.dynamicColor, settings.available),
            )
            val pair = palettePairFor(ink)
            for (page in ReaderTheme.entries) {
                // What appAccent() returns once schemeFor() has fallen
                // through its wallpaper branch.
                val app = pair.at(page.isDarkPage).primary
                val fallback = scheme(page, pair, settings.eInk).primary
                assertEquals("${settings.name} on $page", fallback, app)
                assertEquals(
                    "${settings.name} on $page",
                    fallback,
                    loadingAccentOn(page, app, fallback),
                )
            }
        }
    }

    @Test
    fun `the threshold is the one for a control, not for text`() {
        // A tone that clears 3:1 on the page but not 4.5:1. Held by the
        // indicator, which carries no glyphs, and that is the distinction
        // the constant exists to record.
        val page = ReaderTheme.LIGHT
        val borderline = Color(0xFF949494)
        val ratio = wcagContrastRatio(borderline, page.background)
        assertTrue(
            "this fixture only proves something between 3 and 4.5, was %.2f".format(ratio),
            ratio >= NON_TEXT && ratio < TEXT,
        )
        assertEquals(
            borderline,
            loadingAccentOn(page, borderline, pageAccent(page, BrandPalette)),
        )
    }

    @Test
    fun `custom accent applies when contrast is safe and falls back on e-ink or low contrast`() {
        val safeDarkAccent = Color(0xFF80CBC4)
        val darkWithAccent = readingColorScheme(
            light = BrandPalette.light,
            dark = BrandPalette.dark,
            page = ReaderTheme.DARK,
            eInk = false,
            customAccent = safeDarkAccent,
        )
        assertEquals(safeDarkAccent, darkWithAccent.primary)
        assertEquals(Color.Black, darkWithAccent.onPrimary)

        val eInkIgnored = readingColorScheme(
            light = MonoPalette.light,
            dark = MonoPalette.dark,
            page = ReaderTheme.DARK,
            eInk = true,
            customAccent = safeDarkAccent,
        )
        assertEquals(MonoPalette.dark.primary, eInkIgnored.primary)

        // Low-contrast accent against dark page (#202020 on #1F1F1F) falls back to palette primary
        val unreadableAccent = Color(0xFF202020)
        val fallbackDark = readingColorScheme(
            light = BrandPalette.light,
            dark = BrandPalette.dark,
            page = ReaderTheme.DARK,
            eInk = false,
            customAccent = unreadableAccent,
        )
        assertEquals(BrandPalette.dark.primary, fallbackDark.primary)

        // Accepted custom accents keep onPrimaryContainer >= 4.5 on custom themes and dim presets
        val customBorderlineInk = ReaderTheme.Custom(0xFFFFFF, 0x767676)
        val customWithBlackAccent = readingColorScheme(
            light = BrandPalette.light,
            dark = BrandPalette.dark,
            page = customBorderlineInk,
            eInk = false,
            customAccent = Color.Black,
        )
        assertEquals(Color.Black, customWithBlackAccent.primary)
        assertContrast(
            "custom(FFFFFF,767676) with Black accent onPrimaryContainer",
            customWithBlackAccent.onPrimaryContainer,
            customWithBlackAccent.primaryContainer,
            TEXT,
        )

        val accents = listOf(
            Color.Black,
            Color.White,
            Color(0xFF80CBC4),
            Color(0xFF4CAF50),
            Color(0xFFE91E63),
        )
        for (page in customPages + listOf(customBorderlineInk, ReaderTheme.NIGHT_RED)) {
            for (accent in accents) {
                val s = readingColorScheme(
                    light = BrandPalette.light,
                    dark = BrandPalette.dark,
                    page = page,
                    eInk = false,
                    customAccent = accent,
                )
                assertContrast(
                    "$page with accent $accent onPrimaryContainer on primaryContainer",
                    s.onPrimaryContainer,
                    s.primaryContainer,
                    TEXT,
                )
            }
        }
    }

    @Test
    fun `the measured ratio agrees with an independent implementation`() {
        // This file works out its own contrast so its claims depend on
        // nothing. The app now measures contrast too, and the two have to
        // be the same measurement or one of these tests is checking a rule
        // the app does not apply.
        val samples = listOf(
            Color.White to Color.Black,
            aquamarineLight to Color.White,
            aquamarineDark to Color.Black,
            Leather to ReaderTheme.SEPIA.background,
            LeatherNight to ReaderTheme.BLACK.background,
        )
        for ((a, b) in samples) {
            assertEquals(
                "contrast of $a on $b",
                wcagContrastRatio(a, b),
                contrastRatio(a, b),
                0.01,
            )
        }
    }
}

/** One set of settings that leaves the app on its own fixed palette. */
private data class FixedPalette(
    val name: String,
    val eInk: Boolean = false,
    val colorEInk: Boolean = false,
    val dynamicColor: Boolean = true,
    val available: Boolean = true,
)

/** WCAG 2.x body-text minimum. */
private const val TEXT = 4.5

/** WCAG 2.x minimum for a border or other non-text mark. */
private const val NON_TEXT = 3.0

/**
 * The WCAG contrast ratio between two opaque colours, 1.0 to 21.0.
 *
 * Written out rather than taken from a library so the test depends on
 * nothing, and because it is eight lines. The app has its own, built on
 * Compose's `luminance()`; `the measured ratio agrees with an independent
 * implementation` is what keeps the two honest.
 */
private fun wcagContrastRatio(a: Color, b: Color): Double {
    val la = relativeLuminance(a)
    val lb = relativeLuminance(b)
    return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
}

private fun relativeLuminance(colour: Color): Double {
    fun channel(raw: Float): Double {
        val c = raw.toDouble()
        return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * channel(colour.red) +
        0.7152 * channel(colour.green) +
        0.0722 * channel(colour.blue)
}
