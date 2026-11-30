# 79. Chapter buttons and one Go to

Status: accepted

## Context

The scrubber ([ADR 7](0007-scrubber-page-peek.md)) covers the whole book
and marks each chapter with a tick, and the two readouts under it open
go-to dialogs ([ADR 17](0017-go-to-page.md),
[ADR 19](0019-go-to-percentage.md)). Moving by chapter was still slow.
The ticks are hairlines, so landing on one with a thumb takes several
tries, and the alternative is a trip through Contents. The two dialogs
also hid behind small text that most readers never tap, and each took
one kind of answer.

Other open-source readers agree on the shape. KOReader's skim widget
puts previous/next chapter buttons beside a whole-book bar, and its one
go-to dialog takes a page, `+x`/`-x` or a percentage. Readest has
previous/next section buttons on both sides of its page controls.
Foliate seeks on release and adds first/previous/next/last chapter
buttons. None of them uses a mode toggle for the kind of answer.

## Decision

The scrubber gets a previous and a next chapter button on either side.
Next goes to the start of the following chapter. Previous works like a
music player: from inside a chapter it goes back to that chapter's
start, and from its first position it goes to the chapter before.
Long-pressing either one opens the chapter list. Only chapters with a
title count, the rule `pagesLeftInChapter` already uses, so an untitled
cover is not a stop and a book without a table of contents shows no
buttons.

The scrubber sits in a panel tinted from the page theme, with a plain
border on e-ink. Its header shows the chapter title, "Chapter 5 of 23"
and the book percentage. Under the bar, "Page 17 of 212" sits next to
a "Go to" button. While dragging, the thumb snaps to a chapter tick
within 8dp, the header previews the chapter under the thumb, and the
bottom row reads "Release to jump". A release on a tick lands on the
chapter's first page. The book still moves only on release.

The page readout, the percentage and the button open one sheet, which
replaces the two dialogs. It has two tabs. Chapters, the default after
a long press on a chapter button, lists each chapter's first page,
marks the current one, scrolls to it, and has a search field that
filters titles. Position, the default from the button and the
readouts, has a field that starts on the current page or on the
percentage, still selected as ADR 19 requires.
The field takes:

- a number or a printed label: a page, resolved as in ADR 17;
- `45%`: a percentage, resolved as in ADR 19;
- `+10` or `-5`: a move of that many pages from here, stopping at
  either end of the book;
- anything else: words matching a chapter title.

Under the field, a line shows where the answer lands, next to a Go
button. Quick percentage chips were left out: the bar already does
coarse moves.

This replaces ADR 19's choice of one dialog per readout. That choice
rejected a mode toggle, and parsing the answer needs no toggle: a
percent sign or a plus sign already says what the reader means.

## Consequences

The keyboard is a text keyboard, because `%`, `+` and printed labels
such as `iv` need one. A reader typing a plain page number has to
switch to digits on some keyboards. That costs one tap, and the chapter
list and the readout prefill mean most jumps need no typing at all.

A relative move counts the app's own pages even in a book with a
printed page list. The landing line shows the page it reaches, so the
difference is visible before confirming.

Chapters are reading-order resources, as the ticks already are. A table
of contents entry pointing into the middle of a file lands on the
file's start, and nested entries are not stops.

Every jump still records the way back, so the "Back to page N" pill
follows a chapter button or a go-to like any other jump. A forward
history, as Readest has, was left out.

*Where:* `reader/progress/ChapterStep.kt`, `reader/progress/GoToPage.kt`,
`reader/chrome/GoToSheet.kt` (was `GoToDialogs.kt`),
`reader/chrome/ReadingProgressUi.kt`, `reader/ReaderViewModel.kt`,
`reader/ReaderScreen.kt`.
