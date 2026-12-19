# 83. Unified listening player for audiobooks and text-to-speech

Status: accepted

Amends [74. Read aloud problems stay on screen and the player gains entry points](0074-read-aloud-player-controls.md).

## Context

Audiobooks and text-to-speech had separate player surfaces and lifecycle
rules in the reader:

1. Audiobooks owned a `presentation` state (`AudioPresentation`) supporting
   mini, read-along, and full-screen listen-only modes, docked below the
   page by reserving `playerHeight` in pagination.
2. TTS had no session-backed presentation state: its expanded flag lived in
   local composable state (resetting on rotation), the card hid whenever
   reader chrome hid, and it floated over the bottom of the page without
   reserving space—covering the bottom lines right before a page turn.
3. Measuring the entire player column would have included transient problem
   cards and notice pills in the pagination reserve, causing spurious
   reflows whenever a notice appeared or vanished.

## Decision

### Presentation state owned by the session

`ListeningPresentation(listenOnly, collapsed, wholeBook)` and
`ListeningPlayerState` live in `readaloud/ListeningPresentation.kt`. Both
`AudioPlayback` and `ReadAloudSession` own a `ListeningPlayerState` and
expose it on `ReadAloudUi.player`.

- New active sessions start in read-along (`collapsed = false`, or
  listen-only for unmapped recordings); paused restores start collapsed
  (`collapsed = !play`) so the page remains unobstructed until resumed.
- Because sessions live in the application container, the chosen mode
  survives rotation and activity recreation. Changing the TTS service in
  settings carries `presentation` through `ReadAloudRestart` and `Carried`
  to the replacement session.
- `suspendsReading` observes `player.presentation.fullScreen` for any
  paused session so reading-time tracking pauses while full-screen
  listen-only hides the book.

### One `ListeningPlayer`, only the card reserved

`AudiobookPlayer` is generalized into `ListeningPlayer`, branching on
`here.audiobook` only where the two sources differ (time scrubber and ±15 s
skip-duration chooser vs. chapter progress bar, `VoiceChip`, sentence skip,
and "Read from this page" when away).

- `ReadAloudFeature.Player` drops its `controls` visibility tie and takes a
  separate `cardModifier` applied only to the `ChromeCard`. Docked mini and
  read-along cards stay mounted while listening and replace the reader
  footer.
- `AccessPrompt`, `ProblemCard`, `notice` pills, and the `starting`-only
  "Preparing the voice" pill render unmeasured above the card (or inside a
  top-aligned `safeDrawing` overlay in listen-only), so transient messages
  never change `playerHeight` or repaginate the book.
- Inside the read-along card, Undo stays mounted and disabled when
  unavailable, and the TTS progress row holds a fixed minimum height
  (`48.dp`) whether showing the chapter percentage or "Read from this
  page", preventing mid-playback layout wraps from triggering reflows.

### Listen-only removes the navigator for both sources

`ReaderActivity` keys the navigator fragment factory on
`listening?.player?.presentation?.fullScreen == true`. Entering full-screen
listen-only settles the scrolled reading place first and disposes the
`EpubNavigatorFragment` for TTS just as for audiobooks—keeping the WebView
unreachable by accessibility services underneath while Readium's
`TtsNavigator` continues over the publication. Leaving listen-only rebuilds
the navigator at the latest saved locator and requests a return to the
spoken sentence when an utterance is active.

### Return-to-voice after a dock reflow

TTS page-follow skips moves while a reflow is active and otherwise waits
for the next sentence. When `appliedPlayerReserve` changes (docking on
start, undocking on stop, or switching between mini and read-along),
`ReaderScreen` issues a return-to-voice request whenever TTS is actively
playing and not detached (`!followDetached`). The existing return loop
waits for `reflow.active` to clear and turns the page only if the resized
reserve pushed the current sentence off screen.

## Consequences

- Audiobooks and TTS share one mini, read-along, and listen-only player
  experience with consistent docking and chrome rules.
- Pagination reflows once on start, once on stop, and once per
  expand/collapse; toggling reader chrome or showing notices causes zero
  reflows.
- No new localized strings (beyond restoring the audiobook skip-length
  chooser strings), database migrations, sync changes, or `foss`/`play`
  boundary changes are required.
