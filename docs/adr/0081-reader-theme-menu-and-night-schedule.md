# 81. Reader theme menu, ReadEra presets, and auto night schedule

Status: accepted

Amends [69. Warm night reading themes](0069-warm-night-reading-themes.md)
and [78. Custom reading theme colours](0078-custom-reading-theme-colors.md).

## Context

As more reading palettes were added — everyday pages, three warm night
themes ([ADR 69](0069-warm-night-reading-themes.md)), and custom hex
page/text pairs ([ADR 78](0078-custom-reading-theme-colors.md)) — the
horizontal swatch strip in the "Aa" sheet and Reading Appearance settings
grew beyond a phone screen's width. Readers also wanted ReadEra-style
paper and night presets, a way to pick which light and dark palettes
automatic switching uses, a time-of-day night schedule independent from
the system theme, and an optional custom accent colour for reader chrome.

## Decision

The quick theme row in `ReadingAppearanceControls` presents up to five
compact circular swatches in a single row (four on e-ink or when
`prefs.darkTheme == ReaderTheme.NOCTURNE`, where the redundant `Night`
swatch is hidden):

1. **Auto** — selects `ReaderThemeChoice.FOLLOW_APP`, disables
   `autoNightMode`, and highlights when Follow app theme is active.
2. **Light** — selects the reader's configured light preset
   (`prefs.lightTheme`, default `ReaderTheme.LIGHT`), disables
   `autoNightMode` so a manual tap takes effect immediately, and highlights
   when the configured `lightTheme` is active.
3. **Dark** — selects the reader's configured dark preset
   (`prefs.darkTheme`, default `ReaderTheme.DARK`), disables
   `autoNightMode`, and highlights when the configured `darkTheme` is active.
4. **Night** (hidden on e-ink and when `prefs.darkTheme == ReaderTheme.NOCTURNE`)
   — selects `ReaderThemeChoice.NOCTURNE`
   (`#14131C` deep indigo-obsidian / `#D8CBB8` warm starlight parchment),
   disables `autoNightMode`, and highlights when `NOCTURNE` is active.
5. **Custom** — opens the **Reader Theme Customization Dialog** and highlights
   for a custom hex theme, Auto night mode, or an explicit preset outside
   `lightTheme`, `darkTheme`, and `NOCTURNE`.

Beneath the quick row, a concise one-line summary with an `Edit`
action appears when Follow app theme, Auto night mode, a custom hex pair,
or a non-default preset (other than `LIGHT`, `DARK`, or `NOCTURNE`) is active.

### Theme Customization Dialog

Wrapped in a standard light or dark `MaterialTheme` (preserving ADR 78's
contrast guarantee), the dialog presents:

1. **Follow app theme** (`ReaderThemeChoice.FOLLOW_APP`, mutually
   exclusive with Auto night mode).
2. **Auto night mode** (`autoNightMode`, with `Start` and `End` rows
   opening Material 3 `TimePicker` dialogs; default `18:00` to `06:00`).
3. **Light theme** 4-column circular swatch grid: `LIGHT`, `SEPIA`, `DAY`
   (`#F8F8F8` / `#222222`), `WARM_PAPER` (`#FAF5EB` / `#2B2520`),
   `PARCHMENT` (`#EBDCC0` / `#3B2E1E`), `SAND` (`#E8DFD1` / `#332B24`),
   and `SAGE` (`#DFF2DF` / `#1E3520`, `isHued = true`).
4. **Dark theme** 4-column circular swatch grid: `DARK`, `BLACK`, `AMBER`,
   `NIGHT_RED`, `CHARCOAL`, `TWILIGHT` (`#2B2730` / `#C4BFC9`), `CONSOLE`
   (`#0D1117` / `#58C472`), `MIDNIGHT` (`#1A2233` / `#C8D3E6`), and
   `NOCTURNE` (`#14131C` / `#D8CBB8`, `isHued = true`).
5. **Custom colors** (hidden on e-ink): opens the ADR 78 custom Page + Text
   dialog with live preview, WCAG contrast badge, a Text/Page segmented
   switch, a zero-dependency HSV colour wheel + brightness slider
   (`ui/reading/HsvColorPicker.kt`) synchronized bi-directionally with the
   6-digit hex inputs, and a swap button.
6. **Accent color** (hidden on e-ink): `Use custom accent color` toggle
   with curated swatches, the synchronized HSV colour wheel + brightness
   slider, and 6-digit hex input (`customAccentRgb`).

### Theme Resolution & Contrast Safety

`ReaderPrefs.resolveTheme(appIsDark, nowMinutes, eInk)` resolves the active
page in priority order:

1. `ReaderThemeChoice.Custom` → custom palette (or `BLACK` / `LIGHT` on e-ink).
2. `autoNightMode` → `darkTheme` when `isNightTime(nowMinutes, nightStartMinutes, nightEndMinutes)`
   is true, otherwise `lightTheme` (with e-ink fallback).
3. `ReaderThemeChoice.FOLLOW_APP` → `darkTheme` when `appIsDark`, else `lightTheme`
   (with e-ink fallback).
4. Any explicit preset → that preset (with e-ink fallback: hued dark presets
   fall back to `BLACK`, hued light presets to `LIGHT`).

When `customAccent` is set and `!eInk`, `readingColorScheme` applies it to
`primary` (and derives `onPrimary`, `primaryContainer`, `onPrimaryContainer`)
only if it clears 4.5:1 contrast against both `background` and
`surfaceContainerHighest`; otherwise the page's safe default accent is kept.

## Consequences

All existing theme IDs remain unchanged. Six new preferences (`light_theme`,
`dark_theme`, `auto_night_mode`, `night_start_minutes`, `night_end_minutes`,
`custom_accent`) are persisted in DataStore, validated in ZIP backups, and
synced per device via `liseur-sync`.

*Where:* `data/settings/ReaderPrefs.kt`,
`data/settings/ReaderPreferencesRepository.kt`,
`data/settings/SyncableSettings.kt`,
`data/library/SettingsBackupRepository.kt`,
`reader/ReaderPreferencesMapper.kt`,
`reader/ReaderActivity.kt`,
`ui/theme/ReadingColorScheme.kt`,
`ui/theme/Theme.kt`,
`ui/reading/HsvColorPicker.kt`,
`ui/reading/ReadingAppearanceControls.kt`,
`ui/settings/ReadingAppearanceScreen.kt`.
