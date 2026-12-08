# Play usage and crash reporting

Play releases default to reporting on; an existing opt-out wins. FOSS has a
no-op reporter and no SDK, endpoint or reporting strings. Reporting uses a
separate no-backup file, never the settings archive or account sync.

The pinned `com.posthog:posthog-android:3.76.2` SDK is MIT licensed. Its runtime
closure adds the MIT core SDK and Apache-2.0 Kotlin, AndroidX, Curtains, Gson,
OkHttp and Okio dependencies. The Android SDK core client is configured directly
so no Android automatic capture integrations are installed. The license is
shipped in Play assets and listed in About. Re-audit SDK queue and transport
behavior when upgrading: SDK opt-out does not erase the queue, and close flushes.

Only the fixed `UsageEvent` values, fixed server and provider categories, and
sanitized JVM exceptions (with the
active screen tag and JVM heap used/max in megabytes) may enter the queue.
Events omit `$geoip_disable` so ingestion can add a location. The before-send
allowlist removes SDK context enrichment. A transport gate rejects all paths
except batch ingestion. Disable closes that gate, cancels calls, persists the
preference, drains queue deletion and discards the installation ID. An HTTP
request already delivered cannot be recalled. The uncaught handler waits at
most two seconds for crash persistence before calling Android's prior handler.
Delivery is best effort, including disk-full and abrupt process termination.
Native crashes and ANRs are out of scope.

## Configuration

Set `LISEUR_POSTHOG_PROJECT_TOKEN` to the EU project's public `phc_` token.
Never supply a personal or administrative API token. Missing configuration
leaves local releases disconnected. Debug and dev ignore the production token;
explicit `LISEUR_POSTHOG_TEST_TOKEN` enables a separate EU test project only.
Do not set the test variable to the production token.

Official CI uses `-PofficialPlayRelease=true`, requiring both the public token
and `LISEUR_REPORTING_CONSENT_REVIEWED=true`. Set these repository variables
only after completing the release prerequisites below. The boolean records a
human review; it is not consent and does not establish a legal exemption.

## Projects

Both projects are on PostHog Cloud EU, on the free plan. The free plan allows
one project per organization, so they live in separate organizations:

| Use | Organization | Project | ID |
| --- | --- | --- | --- |
| Play releases | Chmouel's Organization | Liseur | 344562 |
| Debug and dev builds | Liseur Test | Liseur Test | 344594 |

Each project has "Discard client IP data" on. Its GeoIP transformation is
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
meaning, note or rating data. They follow the existing reporting opt-out;
FOSS keeps the no-op reporter.

Reader reports record a book being marked finished and a closed foreground
reading session in one of four duration ranges: under 5, 5–15, 15–30 and
30 or more minutes. Sessions do not include read-aloud playback. Position
sync runs report success, continuation or a broad failure category, including
partial failures. They contain no book identifier, position or error detail.
Successful server connections, passage translation outcomes (including service
tests), and read-aloud completion and broad failure categories are also
reported. Page translation reports the first translated sentence and the first
halt per run; whole-book runs report completion, partial completion or failure.

Each project has a "Liseur usage" dashboard: daily and weekly active
installations from `app_foregrounded`, total and unique counts for Reader,
Read aloud, Translation and Companion, `$exception` counts by `app_version`,
and installations by `app_version`. Use `app_version` for release comparisons.
Turning reporting off and on resets identity, so counts are installations,
not people.

## Server kind probe

`app_foregrounded` carries `server_type`, read from the connected account on
every foreground: `calibre_web`, `komga`, `bookorbit`, `liseur_sync`, `custom`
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

Run `testPlayDebugUnitTest --tests 'com.chmouel.liseur.insights.*'`, both flavor
lint/debug builds, and `assemblePlayRelease`. A release build reads only
`LISEUR_POSTHOG_PROJECT_TOKEN`, so for a local minified check set it to the
test project's token; never ship that APK.
Check the Play R8 mapping and a minified test crash for readable frames. App
class/member names and line tables are retained, but R8 still optimizes app
code and may inline small methods, so a crash needs the mapping of the build
that produced it. Play has it: AGP embeds the mapping in the bundle
(`BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map`) and the
console retraces from that. The Developer Reporting API does not, and answers
with the raw names plus a `r8-map-id-<id>` source file, which is the mapping
header's `pg_map_id`. PostHog stores the frames exactly as captured, with
neither marker nor source file, so pick the mapping by the report's version
(`app_version` on the event) and retrace with it:

```bash
./gradlew :app:assemblePlayRelease          # at the report's version
tools_path=$ANDROID_HOME/cmdline-tools/latest/bin
"$tools_path/retrace" app/build/outputs/mapping/playRelease/mapping.txt trace.txt
```

A mapping rebuilt from a tag comes out identical to the published one, source
tree and toolchain permitting, and the release workflow keeps the copy it
published as the `r8-mapping-<versionCode>` artifact. Do not match input and
output frames by index: retrace omits frames it cannot place and expands
inlined calls, so retrace the whole stack, and a frame on its own only when
that answer matters. Inspect
`fossDebugRuntimeClasspath` and the FOSS APK for SDK classes
and the EU endpoint.

On a disposable emulator with an explicitly configured test token: capture all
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
These describe the configured choice at capture time. Known hosted services use
fixed names (OpenAI, DeepInfra, OpenRouter, Mistral, Groq, Together, Gradium and
DeepSeek); other endpoints are `custom`. Built-in choices are `device`, `mlkit`
and `gemini`; an unconfigured service is `none`. Addresses and model names never
leave the device. Older events have no provider property.
