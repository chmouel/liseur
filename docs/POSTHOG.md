# Usage and crash reporting

Only Play releases send reports automatically. Reporting is on by default
and respects an existing opt-out. F-Droid and GitHub share the `foss` build,
which has no PostHog SDK or automatic reporting. It lets you share a
sanitized JVM crash report yourself. Play stores the reporting preference
outside backups, settings archives and account sync. Turning reporting off
deletes queued events.

The pinned `com.posthog:posthog-android:4.1.0` SDK is MIT licensed. Its runtime
closure adds the MIT core SDK and Apache-2.0 Kotlin, AndroidX, Curtains, Gson,
OkHttp and Okio dependencies. The Android SDK core client is configured directly
so no Android automatic capture integrations are installed. Its license is
shipped in Play assets and listed in About. Re-audit SDK queue and transport
behavior when upgrading: SDK opt-out does not erase the queue, and close flushes.

Only the fixed `UsageEvent` values, build distribution (`play`),
fixed server and provider categories, and
sanitized JVM exceptions (with the
active screen tag and JVM heap used/max in megabytes) may enter the queue.
Events omit `$geoip_disable` so ingestion can add a location. The before-send
allowlist removes SDK context enrichment. The transport gate allows only
`/i/v1/analytics/events` for usage and crash batches. The SDK sends the project
token in the Bearer authorization header and moves `$process_person_profile`
to `options.process_person_profile` with the value `false`. A successful response
must include a `results` object so the SDK can identify events to retry.

Disable closes that gate, cancels calls, persists the
preference, drains queue deletion and discards the installation ID. An HTTP
request already delivered cannot be recalled. The uncaught handler waits at
most two seconds for crash persistence before calling Android's prior handler.
Delivery is best effort, including disk-full and abrupt process termination.
Native crashes and ANRs are out of scope.

## Configuration

Play releases use the public client token for the Liseur project
(344562) on PostHog Cloud EU. Debug and dev builds disable reporting.

Official CI uses `-PofficialPlayRelease=true` and requires
`LISEUR_REPORTING_CONSENT_REVIEWED=true` after the release prerequisites below
have been reviewed.

The project has "Discard client IP data" on. Its GeoIP transformation is
followed by a property filter that keeps only `$geoip_city_name`,
`$geoip_country_code` and `$geoip_country_name`; the IP is discarded after the
lookup, so neither it nor finer location is stored. Keep that filter directly
after GeoIP whenever transformations change. Autocapture, heatmaps, web
vitals, dead clicks, exception autocapture, console log and network capture,
surveys and session replay are off, and no destinations are configured.
Billing has no subscription, so usage is capped at the free allocation and
cannot incur charges. Events are kept for one year, the free plan's retention,
which `docs/PRIVACY.md` states.

## Before publication

Resolve applicable consent requirements before enabling the official release
gate. Default-on pseudonymous analytics is not automatically exempt:
[CNIL guidance](https://www.cnil.fr/en/sheet-ndeg16-use-analytics-your-websites-and-applications)
and [PostHog GDPR guidance](https://posthog.com/docs/privacy/gdpr-compliance).
If consent is required in the distribution markets, change initialization to
wait for consent before publication. EU hosting alone does not resolve this.

Play Data safety declares App activity / App interactions and App info and
performance / Crash logs as collected, not shared, not ephemeral, optional,
for Analytics (Play's Analytics purpose covers crash diagnosis). Device or
other IDs was already declared for ML Kit as optional, for App functionality
and Analytics, which covers the installation identifier. Location /
Approximate location (city and country from GeoIP) is collected, not shared,
not ephemeral, optional, for Analytics; Precise location is not. Data is
encrypted in transit. PostHog is a service provider under the PostHog DPA
signed for the production organization (listed under Settings > Legal
documents), so nothing is declared as shared.
Keep the ML Kit answers when editing these. No book content, server
address or account identity is collected by this feature.

Companion reports record profile, Connections and Story openings; manual recap
and summary requests; automatic recap completions; and profile lookup starts
and outcomes. Failure events carry only fixed broad categories. Automatic recap
completions and manual requests measure different things, not a conversion.
No request, response, title, name, server or error detail is included.

Vocabulary Builder reports `vocabulary_opened` once per screen entry,
`vocabulary_word_saved` for a newly collected word, `vocabulary_reviewed`
for an accepted rating from Home or Review, and `vocabulary_review_undone`
for a successful undo. Collection, rating and undo events run after the
database transaction commits; repeat lookups, rejected ratings and failed
undo attempts do not count. Imports do not emit collection events. All four
use only the fixed `vocabulary` feature category, without word, passage,
meaning, note or rating data.

Reader reports record when a book is opened or marked finished and a closed
foreground reading session in one of four duration ranges: under 5, 5–15,
15–30 and 30 or more minutes. Sessions do not include read-aloud playback. Position
sync runs report success, continuation or a broad failure category, including
partial failures. They contain no book identifier, position or error detail.
Successful server connections, passage translation outcomes (with configuration
tests marked separately), and read-aloud completion and broad failure categories are also
reported. Page translation reports the first translated sentence and the first
halt per run; whole-book runs report completion, partial completion or failure.

Each project has a "Liseur usage" dashboard: daily and weekly active
installations from `app_foregrounded`, total and unique counts for Reader,
Read aloud, Translation and Companion, `$exception` counts by `app_version`,
and installations by `app_version`. Use `app_version` for release comparisons.
Turning reporting off and on resets identity, so counts are installations,
not people.

## Server kind probe

Every event carries `distribution=play`. The
`app_foregrounded` event also carries `server_type`, read from the connected account on
every foreground: `calibre_web`, `komga`, `bookorbit`, `liseur_sync`, `google_drive` (active Drive sync), `custom`
(an OPDS catalog, a KOReader sync address or both) or `none` (no primary server
connected; saved catalogs and local books do not count). `none` is a value
rather than a missing property, so it can be counted; a report without one
means the account could not be read, and the foreground event is still sent.
Nothing else about the server travels: no address, port, library name, account,
credential or book. The spellings live in `ReportedServerType`, and the payload
allowlist accepts only those, whatever a caller passes.

Break the `app_foregrounded` event down by `server_type` for the share of
installations per kind; a `BOOK_OPENED` per `server_type` cohort shows whether
a kind gets used after being connected. Adding a `ServerKind` without adding a
`ReportedServerType` fails `everyServerKindHasItsOwnReportedNameAndNoneIsOneToo`.

## Verification

Run the Play reporting tests with

```bash
./gradlew :app:testPlayDebugUnitTest --tests 'com.chmouel.liseur.insights.*'
```

Also run both flavor lint/debug builds and `assembleFossRelease` plus
`assemblePlayRelease`. Check both R8 mappings and a minified test crash for
readable frames. App class/member names and line tables are retained, but R8
still optimizes app code and may inline small methods, so a crash needs the
mapping of the build that produced it. Play has it: AGP embeds the mapping in the bundle
(`BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map`) and the
console retraces from that. The Developer Reporting API does not, and answers
with the raw names plus a `r8-map-id-<id>` source file, which is the mapping
header's `pg_map_id`. PostHog stores the frames exactly as captured, with
neither marker nor source file, so pick the mapping by the report's version
(`app_version` on the event) and retrace with it:

```bash
./gradlew :app:assemblePlayRelease            # use the report's version
tools_path=$ANDROID_HOME/cmdline-tools/latest/bin
"$tools_path/retrace" app/build/outputs/mapping/playRelease/mapping.txt trace.txt
```

A mapping rebuilt from a tag comes out identical to the published one, source
tree and toolchain permitting. The release workflow keeps the FOSS mapping as
`r8-mapping-foss-<versionCode>` and the Play mapping as
`r8-mapping-<versionCode>`; Play also embeds its mapping in the bundle. Do
not match input and output frames by index: retrace omits frames it cannot
place and expands inlined calls, so retrace the whole stack, and a frame on
its own only when that answer matters. Verify that `fossReleaseRuntimeClasspath`
and the FOSS APK contain no PostHog dependencies, SDK classes, project token
or EU endpoint.

On a disposable emulator running a Play release with reporting enabled, capture all
five events, generate an uncaught test exception containing a private
sentinel, restart, and inspect received event JSON. `adb shell am crash <pid>`
on the main process raises a JVM exception; `am crash <package>` hits the
WebView renderer instead, which is a native crash. Confirm the sentinel and
free-form context are absent, and that the only location properties are city
name and country, with no `$ip`, subdivision, postal code or coordinates.
Disable while reports are queued, restart offline then online, and verify no
pending or new reports arrive. Re-enable and confirm a new installation ID and
no disabled-period activity. Never run a deliberate crash or install over the
app on a real phone without permission.

## Feature providers

Foreground events also carry `translation_provider`, `read_aloud_provider` and
`companion_provider`. Feature events carry their corresponding provider property.
Foreground properties describe configured choices. Passage and page translations and actual speech playback report the resolved provider; delayed session reports retain their initial provider context. Known hosted services use
fixed names (OpenAI, DeepInfra, OpenRouter, Mistral, Groq, Together, Gradium and
DeepSeek); other endpoints are `custom`. Built-in choices are `device`, `mlkit`
and `gemini`; an unconfigured service is `none`. Addresses and model names never
leave the device. Older events have no provider property.

## Feature usage and session measurements

Foreground reports carry `reporting_schema=2`. It marks availability of the
expanded measurements, not a second identity. `drive_state` independently
records `active`, `configured` (retained but inactive), or `disconnected`, even
with a primary server. `hardcover_state` records `active` or `disconnected`.
Keep historical `server_type=none` as recorded; it cannot identify old
Drive-only installations. Missing properties mean unknown, never disconnected.

The event vocabulary remains `UsageEvent`; `UsageProperties` and
`ReportedProviders` allow only fixed categories. No title, author, filename,
URI, server address, account, model, content, selected word, annotation,
prompt, translated text or exception message is included. All events use the
existing opt-out and installation identity; FOSS keeps the no-op implementation.

| Event | Meaning |
| --- | --- |
| `audiobook_started` | First actual playback in a narration session. `source` is `streamed`, `downloaded` or `embedded`; never TTS. Pauses, seeks, buffering and chapter transitions do not restart it. |
| `audiobook_session`, `read_aloud_session` | A closed playback session with active wall time in `under_5_min`, `5_to_15_min`, `15_to_30_min` or `30_plus_min`. Pauses and buffering are excluded; background playback counts. Process termination can lose an unclosed session. |
| `audiobook_completed` | After actual playback, the player reaches the end of its recording, including when seeking there. It does not assert that every second was heard. |
| `audiobook_failed` | Playback or revalidation failure, categorized as `network`, `auth`, `service` or `other`. |
| `audiobook_highlighting_used` | First verified text cue shown while the playing narration is followed by the reader. At most once per session. |
| `audiobook_download_started` | An offline recording download worker begins its first attempt. Enqueueing the same work again and retry attempts do not emit more starts. |
| `audiobook_download_completed`, `audiobook_download_failed` | A download attempt finishes or exhausts retries; retryable attempts do not emit failure events. |
| `sample_catalogue_opened` | Entry into the sample picker. |
| `sample_selected` | An ebook or audiobook sample is chosen while no other sample import is running. `kind` distinguishes them. |
| `sample_download_started`, `sample_download_completed`, `sample_download_failed` | The sample becomes available through download or bundled copy, or the attempt fails. An already available sample does not emit another transfer pair. Cancellation is not failure. |
| `sample_opened` | The reader successfully opens a known catalogue sample. |
| `sample_played` | Narrated sample audio actually begins; synthesized speech does not count. |
| `focus_reading_started`, `focus_reading_session` | Focus mode successfully opens and later closes. Duration excludes background time. `progression` records manual, automatic or both modes; current Focus Reading excludes narration (`narration=none`). No sentence events. |
| `book_import_succeeded`, `book_import_failed` | File selection, Android share or a remote download is accepted or fails. Fixed `source` and format categories distinguish local, share, supported cloud document providers and remote libraries. |
| `page_translation_started` | A page translation run is requested through the common start path. |
| `whole_book_translation_started` | A whole-book translation run is accepted, including a resumed run. |
| `translated_book_opened` | A local translated edition or alternate-language publication is opened. |
| `book_language_switched` | The reader explicitly selects another language/edition. Background reconciliation does not count. |
| `reader_shortcut_configured` | A custom corner or footer assignment is saved from settings. |
| `reader_shortcut_invoked` | An available custom action is invoked; once per UTC day, surface and broad action category in a reader composition. No per-page-turn stream. |
| `highlight_created`, `note_created`, `bookmark_created` | A new annotation is persisted. Recolouring, editing and imported marks do not count as new annotations. |
| `bookmark_revisited` | A pinned bookmark resolves to a valid reading target or a saved bookmark is selected in Contents. |
| `dictionary_lookup` | A term is displayed in the definition sheet, without recording the term. |
| `reader_exported` | Sharing a passage, annotation or vocabulary word is requested, or a vocabulary file export succeeds. `scope` distinguishes them. Sharing does not claim delivery to another app. |
| `library_search`, `library_filter_used`, `library_collection_used` | Nonempty search, filtering or opening a series shelf, at most once per UTC day in a library ViewModel. |
| `reading_status_changed` | A local reading-status choice is persisted, including reaching the end. Remote status adoption is excluded. |
| `reader_appearance_changed` | First successful appearance change per UTC day in a reader ViewModel; layout changes separately report `paginated` or `scrolling` once per day. |
| `custom_font_imported` | A new font import succeeds; duplicates and backup restores are excluded. |
| `drive_sync_succeeded`, `drive_sync_failed` | A Drive state-sync run finishes, with a broad failure category if applicable. Not-applicable runs are silent. |
| `drive_upload_completed`, `drive_download_completed`, `drive_transfer_failed` | A bulk upload run sends at least one book, an on-demand download finishes, or a transfer run fails in a broad category. No per-sync-record events. |
| `hardcover_sync_succeeded`, `hardcover_sync_failed` | Successful progress, status, rating or review writes, or a broad failure. Each category is limited to one report per six hours in the process; recovery is reported immediately. |

`book_opened` now carries a sample boolean and whether the publication declares
embedded EPUB narration. Subsequent non-sample opens use the existing event,
so the funnel needs no new persistent state or identifier.
`read_aloud_started` now means actual audio instead of a playback request.
Speech starts and durations record the actual provider, translated playback,
skipped-word use and sentence pauses as enabled/disabled categories. Sentence
pauses are always enabled in the current implementation. Completion and each
failure category are reported at most once per speech session.

`translation_requested` is emitted at the common passage request boundary and
at page/whole-book starts, with `scope` and `purpose=user|test`. Provider tests
have `purpose=test` on requests and passage outcomes and are excluded from
adoption. Passage and page events use the resolved provider; session reporting
freezes provider configuration for delayed outcomes. Older passage outcomes
included tests without a purpose property and cannot safely be reclassified.
Whole-book cancellation or failure with retained translated passages reports
partial completion. Failures before any retained progress report failure;
cancellation before progress has no outcome. None of these reports include content.

Position sync no longer emits `position_sync_started` or
`position_sync_not_applicable`. The coordinator called its start hook before
routing determined applicability, including automatic reader checkpoints and
background retries. Reporting now waits for the outcome without changing any
sync request, retry, merge or scheduling. Identical failure categories are
limited to the first occurrence per six hours in the process; success resets
the suppression. Drive uses the same policy independently. A process restart
resets these in-memory limits, so failure counts measure reports, not attempts.

The analytics tools count returning usage on two distinct UTC calendar days,
merging related events per installation and feature. Weekly engaged readers
have a reading session of at least five minutes on two days in the last seven
days. Listening uses the same threshold in a separate combined metric; the
original reading metric remains. Both compare with the preceding period.
Durations are attributed to the UTC day the closing event is emitted; they
are coarse session ranges, not exact minutes or a reconstruction of activity.
