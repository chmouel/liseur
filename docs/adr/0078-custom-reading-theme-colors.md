# 78. Custom reading theme colours

Status: accepted

Amends [69. Warm night reading themes](0069-warm-night-reading-themes.md).
GitHub issue: [#653](https://github.com/chmouel/liseur/issues/653)

## Context

The seven preset reading themes cover everyday light and dark pages and
three warm night palettes, and [ADR 69](0069-warm-night-reading-themes.md)
left out a custom colour picker so the theme row stayed a quick row of
swatches. Some readers still want an exact pair of their own — Solarized,
Gruvbox, or a specific tinted paper and ink — and know it as two
six-digit hex codes.

Letting the page take any pair of colours brings a hazard the presets
never had: the reader's own chrome is painted on the page
([ADR 31](0031-the-readers-chrome-is-painted-on-the-page.md)), so a pair
with little or no contrast (`#000000` on `#000000`) would make the top
bar, the scrubber, the typography sheet and the dialog that changes the
colours back unreadable.

## Decision

`ReaderTheme` and `ReaderThemeChoice` become sealed interfaces with their
presets kept under `Preset` and a `Custom` case carrying opaque 24-bit
background and foreground colours (`custom:RRGGBB:RRGGBB`, backed by a
separate `custom_theme` `RRGGBB:RRGGBB` key so switching to a preset
keeps the custom swatch configured).

The theme row gains one circular Custom swatch at the far end, after Low
light, hidden on e-ink. When unconfigured it shows a palette icon and
opens a hex dialog; once configured it wears the chosen colours (`Aa`),
selects them on a tap, and opens the dialog on a second tap or from the
subtle `#FG on #BG · Edit` line beneath the row. The dialog itself takes
two six-digit hex codes (Text and Page) with a swap button, a live
two-line preview card with a miniature footer, and an advisory WCAG
contrast readout (`AAA`, `AA`, or `Low contrast`) that never blocks Apply.
The dialog is wrapped in a standard light or dark `MaterialTheme` so its
own fields and buttons stay legible regardless of what was applied before.

Readium receives `theme.background` and `theme.foreground` verbatim.
Reader chrome and `readingColorScheme` instead use
`theme.chromeForeground`, which is `foreground` while it clears 4.5:1
against `background` and falls back to whichever of white or black has
higher contrast otherwise; raised containers step toward the opposite
luminance pole when stepping toward `chromeForeground` would drop below
4.5:1, and `primary` and `error` fall back to `chromeForeground` when the
brand accent cannot clear 4.5:1 on the custom paper.

## Consequences

On e-ink the Custom swatch is not offered, and a stored custom choice
resolves to `BLACK` when `isDarkPage` (`luminance < 0.179`) and `LIGHT`
otherwise.

Both `reader.theme` and `reader.custom_theme` travel in the settings
backup archive and in per-device `liseur-sync` settings backup.

*Where:* `data/settings/ReaderPrefs.kt`,
`data/settings/ReaderPreferencesRepository.kt`,
`data/settings/SyncableSettings.kt`,
`data/library/SettingsBackupRepository.kt`,
`ui/theme/ReadingColorScheme.kt`,
`ui/reading/ReadingAppearanceControls.kt`.
