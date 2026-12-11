# 82. Night reading brightness memory, OLED Nocturne, and illustration dimming

Status: accepted

Amends [69. Warm night reading themes](0069-warm-night-reading-themes.md)
and [81. Reader theme menu, ReadEra presets, and auto night schedule](0081-reader-theme-menu-and-night-schedule.md).

## Context

Reading in a pitch-dark room revealed four rough edges with the existing
dark and night palettes:

1. `NOCTURNE` used a tinted dark-indigo background (`#14131C`) with high-contrast
   parchment ink (`#D8CBB8`), which still emitted visible OLED panel glow
   in a dark room instead of serving as a true low-glare night preset.
2. A single `brightness` preference was shared across light, dark, and
   night themes, so switching between day and night reading forced readers
   to drag the brightness slider or edge-swipe every time.
3. The ultra-dim software scrim started at `0.15f`, leaving a narrow band
   for fine dark-room adjustment and giving no explicit visual indication
   when extra-dim software dimming was active.
4. Bright white illustrations, photos, and diagrams inside EPUBs still
   flashed at full luminance on dark and night pages.

## Decision

### True OLED Warm Dim `NOCTURNE`

`ReaderTheme.Preset.NOCTURNE` is redefined as pure OLED black (`#000000`)
with muted low-blue warm amber ink (`#A6845E`, ~6.08:1 contrast),
`isDarkPage = true`, `isHued = true`, and `isDim = true`. Sharing
`NIGHT_RED`'s `isDim` chrome policy keeps secondary labels, icons, and
outlines above 4.5:1 contrast on raised chrome surfaces without raising
page glare.

### Per-Mode Brightness Memory (`DAY`, `DARK`, `NIGHT`)

Themes are partitioned into three brightness slots by `brightnessSlotFor(theme)`:

- `DAY`: any light page (`!theme.isDarkPage`), backed by the existing
  `"brightness"` float key.
- `DARK`: standard dark pages (`DARK`, `BLACK`, `CHARCOAL`, `TWILIGHT`,
  `CONSOLE`, `MIDNIGHT`, or dark custom themes with contrast >= 6:1),
  backed by `"dark_brightness"` (`BrightnessOverride`: unset, `"system"`,
  or a lossless float string in `0f..1f`). When unset, `DARK` falls back
  to `brightness` so existing dark-mode readers migrate seamlessly.
- `NIGHT`: dim dark pages (`theme.isDim`, including `NOCTURNE` and
  `NIGHT_RED`, plus `AMBER`), backed by `"night_brightness"`. When unset,
  `NIGHT` defaults to `0.12f` (`DEFAULT_NIGHT_BRIGHTNESS`) on emissive
  screens. On e-ink, hued night presets resolve to `BLACK` (which uses the
  `DARK` brightness slot, so e-ink effectively has Day and Dark slots),
  while `effectiveBrightness` still guards `eInk` against auto-dimming to
  `0.12f` if passed a Night theme directly.

All three brightness keys remain hardware-local and excluded from
cross-device `liseur-sync`, while `"dark_brightness"` and
`"night_brightness"` are included in local ZIP backups with strict string
validation.

### Extra-Dim Calibration & Feedback

`ULTRA_DIM_THRESHOLD` is widened from `0.15f` to `0.20f` while keeping
`MAX_ULTRA_DIM_ALPHA = 0.65f` so `NOCTURNE` and HUD pills remain legible
in sRGB. `ReadingBrightnessSlider` shows the active slot (`Brightness`,
`Brightness · Dark`, or `Brightness · Night`) alongside a right-aligned
status tag (`System`, `Extra dim`, or percentage). `BrightnessHud` adds
the localized `Extra dim` label alongside the percentage (and in its
accessibility description) whenever extra-dim is active on non-e-ink
displays.

### Illustration Dimming (`NightImageDim`)

A new `dim_images_in_dark` boolean preference (default `true`, backed up
in ZIP archives and synced via `liseur-sync` with `affectsOpenBook = false`)
controls CSS dimming of embedded `img`, `video`, and top-level
`svg:not(svg svg)` elements inside attached reader WebViews:

- `1.0f` (style removed) on light pages, e-ink, or when disabled.
- `0.65f` on `NIGHT` slot themes.
- `0.80f` on `DARK` slot themes.

The script targets `<style data-liseur-night-images="1">`, falls back from
`document.head` to `document.documentElement` for standalone SVG spine
items, and skips rewriting `textContent` when unchanged to avoid
redundant WebView style recalculations. It is exposed as a switch under a
**Night reading** section inside `ReaderThemeCustomizationDialog` (hidden
on e-ink).

Opening the full-screen `ImageViewer` intentionally bypasses the WebView
CSS `NightImageDim` filter and the HDR headroom cap (`desiredHdrHeadroom`)
so readers can inspect photos and diagrams at full fidelity when tapped,
while the window brightness override and `UltraDimOverlay` still apply.

## Consequences

Switching between day, dark, and night reading themes immediately recalls
each mode's brightness without stale edge-swipe preview stickiness.
`NOCTURNE` now keeps OLED pixels off and body ink low-glare, and bright
illustrations no longer break dark adaptation on dark or night pages.

*Where:* `data/settings/ReaderPrefs.kt`,
`data/settings/ReaderPreferencesRepository.kt`,
`data/settings/SyncableSettings.kt`,
`data/library/SettingsBackupRepository.kt`,
`reader/NightImageDim.kt`,
`reader/ReaderScreen.kt`,
`reader/ReaderViewModel.kt`,
`reader/ReaderActivity.kt`,
`reader/chrome/ReaderDisplayMode.kt`,
`reader/chrome/FontSizeHud.kt`,
`reader/chrome/TypographySheet.kt`,
`ui/reading/ReadingAppearanceControls.kt`,
`ui/settings/ReadingAppearanceScreen.kt`,
`MainActivity.kt`.
