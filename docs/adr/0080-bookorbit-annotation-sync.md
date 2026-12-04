# 80. BookOrbit annotation sync

Status: accepted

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
than times, so device clocks do not matter. A missing or ambiguous
(`UNRESOLVED`) create is retried on every later sync against a fresh
listing — still without resending — so a row that appears late because
of server lag is adopted then rather than stranded.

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

Two-way sync for personal highlights, passage notes, and bookmarks is
now active for bound BookOrbit EPUBs in all builds via
`BookOrbitAnnotationSync`, serialized under
`LiseurDatabase.bookOrbitAnnotationMutex`:

- Opening a bound book settles any interrupted creates, flushes queued
  offline creates/updates/deletes, and reconciles remote changes and
  deletions into `annotations` and `book_orbit_annotation_agreement`.
- Pending creates persist their baseline and `sent` flag before the
  HTTP POST (under a negative `remote_id` in the agreement table), so a
  lost response or process death settles on the next open without
  replaying the create.
- Local note edits, note clears, and tint changes patch only the fields
  that changed, preserving unfamiliar BookOrbit colours and styles.
- Overlapping note edits keep both versions (the remote edit updates
  the agreed mark and the local edit is preserved as a separate copy);
  edit-versus-delete preserves the locally edited mark. A note saved or
  cleared over an edit imported while its editor was open keeps both
  too, and a remote note a repeatedly failing PATCH would overwrite
  keeps a single copy of itself. A save that leaves the words as the
  editor opened them writes none of them back, so the note imported
  meanwhile stands and a note BookOrbit cleared meanwhile stays
  cleared, and neither does the save carry the editor's copy of the
  location over a mark sync has since re-placed.
- A colour the editor only showed, and did not change, is not an edit:
  a highlight BookOrbit recoloured while its note editor was open keeps
  the new colour, and only a tint the reader picked patches the colour.
- A mark that arrives again, on the same or another bound edition, is
  merged against the link it already had rather than overwritten: a
  note or colour changed here since is kept and stays queued, a
  remote-only change copies nothing, and a delete queued here is carried
  over to the new edition instead of the mark being re-imported. A PATCH
  that link still holds is settled against the listing before it is
  used as the merge base, and a mark deleted after the reader switched
  editions queues its delete on the link that edition left, to be sent
  when that edition is opened again rather than under the new binding.
- A note edited, cleared or deleted from the library notebook queues the
  same way, from the stored binding, without the book being open, and its
  local write and queued operation commit in the same Room transaction so
  closing the notebook in between cannot leave the change unsent.
- A new passage note and a new bookmark are written in the same Room
  transaction as their queued create, so closing the reader cannot leave
  a mark here that opening the book will never upload. A companion
  answer saved on a selection that carried no mark becomes one of those
  passage notes: the range CFI is read while the selection is still on
  the page and travels with the answer.
- A PATCH keeps the fields it sent until a complete listing shows
  whether the attempt landed, so a note the reader moves back to after
  a lost answer is sent again rather than read as already agreed. A
  PATCH whose queued update or fields are no longer the reader's own is
  not sent at all. A pending update whose row a complete listing omits
  is unlinked without sending a PATCH, and takes an unchanged local mark
  with it; a mark changed here since, or one whose PATCH is still
  unsettled, is kept without its link. That removal is published to
  liseur-sync once it has committed, so other devices hear of it.
- Bookmarks sync both ways using verified point CFIs; an uncertain
  bookmark create is settled from the listing rather than resent so a
  late retry cannot resurrect a remotely deleted bookmark. A pending
  bookmark delete remembers the version it saw before sending, so a
  row restored under the same ID afterwards is not deleted. Because
  BookOrbit dedupes bookmarks by their CFI string, that settlement
  matches rows by `cfi`, not by an echoed ID, and an answer naming a row
  already linked here coalesces the two local bookmarks into one. A
  delete whose row a later create has taken over is not sent. A delete
  that follows a lost PATCH answer is not read as another device's edit
  when the row still holds the text this device sent, and a duplicate
  bookmark folded into one publishes the deletion once it has committed.

Out of scope for v1: standalone book notes (BookOrbit's journal route
requires App Attest), retroactive CFI reconstruction for marks saved
before this feature, a dedicated conflict resolution UI, reading-club
shared annotations, and carrying BookOrbit remote IDs through
liseur-sync.
