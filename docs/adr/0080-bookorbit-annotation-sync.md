# 80. BookOrbit annotation sync

Status: proposed

## Context

Issue #545 asks for two-way sync of highlights, passage notes,
bookmarks and book notes with BookOrbit ([ADR 38](0038-bookorbit-as-a-remote-provider.md)).
Before building storage and reconciliation, the first step was to prove
that one highlight survives a round trip between Liseur and the
BookOrbit web reader on the exact passage, and to find out what the
server does when a create's response is lost.

The checks ran against BookOrbit v3.11.0
(`17ffd73efc41bfe7d471204799f5e4462a7c1b03`) on the test instance,
with a fixture EPUB uploaded as book 2272, file 2598. Its first
chapter repeats a sentence, and the second copy has `<em>` inside the
passage, which is where a quote search would mark the wrong words.

## What the server does

| Route | Behaviour seen |
| --- | --- |
| `GET /books/{id}/annotations?readerFileId=` | The complete list, CFIs projected onto that file. |
| `POST /books/{id}/annotations` | Plain insert. The same body twice gives two identical rows; nothing in a row says which client made it (`origin` is `web` for every API client). The quote is not checked against the CFI. |
| `PATCH /books/{id}/annotations/{rid}` | Changes only the fields sent. `note: null` and `note: ""` both clear the note and keep the highlight. No version or precondition. |
| `DELETE /books/{id}/annotations/{rid}` | 204, then 404 on a repeat or a later PATCH. |
| `POST /books/{id}/bookmarks` | Returns the live bookmark at the same CFI string. After a delete, the same create restores the old row, same ID, with the title from the new request. Rows carry a server-made `clientId`. |
| `/books/{id}/journal` | 403 `APP_ATTEST_REQUIRED`. In production only BookOrbit's own signed apps pass. |
| KOReader exchange | Needs KOReader credentials, a KOReader MD5 of the file and xpointer positions, so it does not fit an EPUB reader that speaks CFI. |

The web reader writes a range with the shared steps in the parent,
`epubcfi(/6/4!/4/6,/1:25,/1:56)`, and colours in either case
(`#38BDF8`). Its palette and its underline, strikethrough and squiggly
styles go beyond Liseur's six tints.

## Decision

Use the native annotation and bookmark routes with the signed-in
session.

An annotation create is sent once, never replayed. Before sending,
Liseur records the remote IDs a complete listing shows. When the answer
is lost, a later complete listing settles it: one new, unmapped row with
the sent CFI, quote, file, note and colour is adopted; none is reported
missing; more than one is left as ambiguous. Missing and ambiguous go to
the reader, who decides whether to send again. If another client
created the identical passage with the identical note and colour at the
same moment, adopting its row is harmless, because the content is the
same; a row at that location with a different note or colour is
somebody else's mark that happens to share it, not a candidate, so
matching also compares what was actually sent. IDs are compared rather
than times, so device clocks do not matter.

Both directions resolve the CFI in the bound EPUB's original resource
and compare the text between its endpoints with the quote. A range that
lands on other words is not drawn and not sent. Outgoing ranges use the
web reader's form, because BookOrbit compares some CFIs as strings.

Incoming marks become text-quote locators with context taken from the
original resource, so Readium places them on the occurrence BookOrbit
meant. Their local ID is derived from the account and remote row.
Colours map to the nearest tint; the remote colour and style stay as
they are on the server.

Book notes cannot use the journal. They stay local until there is
another place for them.

## Evidence

- A selection of "counted the ships that passed" across the `<em>` in
  the second copy, made on the emulator, captured
  `epubcfi(/6/2!/4/8,/1:22,/3:12)`, the CFI BookOrbit stores as `exact`
  for that passage. Created through the API, it showed in the web
  reader on the second copy, with both boundaries where they were
  selected.
- A highlight made in the web reader on "carrying driftwood and old
  rope" was imported on the emulator onto the same words, in blue.
  Reopening the book imported nothing new.
- A proxy that forwarded a create to the server and dropped the answer
  left the client with no response and a new row on the server. A row
  whose quote did not match its CFI was skipped on import.
- Unit tests cover the range capture and checks, the lost-response
  case against a local server, the recovery rules, and the import.

## Consequences

Debug builds now persist a `book_orbit_annotation_agreement` row per
imported or pushed annotation, import the book's annotations when it
opens (skipping remote rows already recorded in an agreement), and push
newly captured highlights to BookOrbit with the saved local mark's ID
stored in the agreement. Release builds do none of these yet.

A push takes a baseline listing before sending and, on a lost response,
settles once against a fresh listing using the step 1 recovery rule,
within the same call: adopted links the existing local mark, missing or
ambiguous are left for the reader rather than resent. This settles only
while the app is still running the push; a process death between the
send and the settlement attempt still leaves an unmapped remote row, for
which a write-ahead queue is still needed. A highlight pushed from a
mark the reader deleted while the request was in flight is undone on the
server rather than linked to nothing.

Still needed before this can be enabled outside debug builds: a
write-ahead queue that survives a process death between send and
settlement, note edits, bookmark writes, a conflict UI, and remote-ID
carriage via liseur-sync so a second device does not create the mark
again.

A bookmark retry after a delete brings the bookmark back, so a retry
needs a fresh listing first. A note edit cannot be made conditional on
the server's version, so two clients editing one note at once keep
whichever arrives last on the server. Reconciliation will have to
compare with the last agreed version and keep both copies when they
disagree.
