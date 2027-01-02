---
title: Liseur Privacy Policy
---

# Privacy Policy

**App:** Liseur (`com.chmouel.liseur`)
**Developer:** Chmouel Boudjnah
**Last updated:** 16 December 2026

Liseur is an open-source ebook reader with no advertising or Liseur account.
F-Droid and GitHub builds include no PostHog SDK or usage reporting. They keep
the latest sanitized JVM crash report on the device until you choose to share
or delete it. The Google Play build includes the optional ML Kit translator
described under “Google on this phone”.

## Usage and crash reports

### F-Droid and GitHub

After an uncaught JVM exception, Liseur saves the latest crash report in
private storage excluded from backups. It contains the app version and build,
Android API level, exception types, stack frames and a short hash of the
trace to group similar crashes. It excludes exception messages, filenames,
book content, account information and device identifiers.

When you next open the library, you can review or copy the report, share it
with an app you choose, or open an email draft to chmouel@chmouel.com.
Sending email reveals your email address to the recipient. The selected app
controls what happens to a shared report. Dismissing the prompt deletes the
local copy. A new crash replaces the previous report.

### Google Play

Only Google Play releases include automatic reporting. It is on by default
unless you previously opted out. Turn off “Share anonymous usage and crash
reports” in Settings > Advanced to stop collection
and delete unsent reports. The preference stays on this device and is not
backed up or synced. Re-enabling creates a new random installation identifier
and does not replay activity from while disabled.
Previously transmitted reports are not deleted by this switch.

Liseur sends explicit events for app foregrounding, opening books, read aloud,
translation requests, Vocabulary Builder and Companion use. Each foreground
also records which kind of server your main library is connected to —
calibre-web, Komga, BookOrbit, liseur-sync, Google Drive or a custom catalog you describe
(OPDS, KOReader sync or both) — or that none is connected. It never includes
the server address, library name, account or credentials. Companion events
include opening a profile, Connections or Story, requesting a recap or story
summary, completed automatic recaps, and whether a profile lookup started,
succeeded, was cancelled or failed in a broad category (network, service or
invalid response).
No request or response text or detailed error is included. Reports contain the
feature name, build distribution (`play`), app version, event time,
approximate location (city and country) and a random installation identifier.

Reports also include the configured translation, read-aloud and Companion provider
from a fixed list of service names, or a generic custom-server category. They
never include endpoint addresses or model names.

Vocabulary Builder events record opening the screen, saving a newly collected
word, successfully rating a card, and undoing a review. They do not include
saved words, meanings, personal notes, passages or rating choices.

Reading reports record when you open a book, mark it finished, and the duration
of a foreground reading session in broad time ranges. Read-aloud playback is
not included in those durations. Position sync reports include whether a run
succeeded, needs another run, or failed in a broad category. They contain no
book identifiers, reading positions, server addresses or detailed errors.
Reports also record successful server connections, passage translation
outcomes, page translation starting to show translated text or halting,
whole-book translation outcomes, and read-aloud completion or broad failure
categories. Configuration tests are marked separately from user translation.

Reports also cover narrated audiobooks (separate from synthesized read aloud),
coarse active listening time, playback/download outcomes, sample-book use,
Focus Reading, imports, language/edition changes, annotation creation and
bookmark use, dictionary lookups, sharing, custom shortcuts, library search
and organisation, appearance changes and font imports. Properties use fixed
categories such as streamed/downloaded/embedded audio, manual/automatic
progression, and enabled/disabled reading options. They never contain the
book, word, annotation, file, text or destination involved. Google Drive's
configured/active state is measured independently of other servers; Drive and
Hardcover outcomes contain only broad operation and failure categories.
Repeated identical sync failures are limited, and no-work sync attempts are
not reported. The existing installation identifier lets the developer count
repeat feature use across days without adding an identifier or recording
individual page turns, sentences, listening ticks or synced records.

Uncaught JVM crash reports include exception types, stack frames, the active
screen category (such as Library, Reader or Settings) and JVM heap usage in
megabytes, without exception messages. They do not contain book text, titles,
book identifiers, annotations, server addresses, credentials or account
identities. There is no navigation history or deep-link capture, replay, person
profile, native crash reporting, ANR collection or detailed performance
monitoring.

The developer uses these reports to understand feature use and fix crashes.
They are sent over HTTPS to PostHog Cloud EU in Frankfurt. PostHog receives
your IP address as part of the connection. It uses the address to look up the
city and country, keeps only those two, and discards the address and any finer
location before storing the report. PostHog processes the reports only on the
developer's behalf, under a signed data processing agreement, and keeps them
for one year before deleting them. See [PostHog privacy information](https://posthog.com/privacy).

Other data leaves your device only for the services described below.

## What Liseur stores on your device

All of this stays in the app's own private storage:

- Your library: the books you added, their metadata and their covers.
- Where you are in each book, along with your reading history and the
  time you have spent reading.
- Your highlights, notes and bookmarks.
- Your reading preferences: theme, font, size, spacing, margins.
- If you connect a book server, its address and the credentials or token
  it issued. Those are encrypted with a key held in the Android Keystore,
  which cannot be exported from the device.
- The server or Gemini API keys you paste on the External services and API keys page, for
  reading aloud or translation, encrypted the same way. A server key is
  kept for the server you pasted it for, and is sent only to that
  server.
- The translated sentences of every page you translate in the reader,
  so a page you read again does not have to be translated again. They are
  kept for the book they came from, at most 50,000 of them, the least
  recently read going first. Deleting the book deletes them, and Settings,
  Translation, Advanced has a button to clear the disposable cache.
  Sentences saved by earlier whole-book translations stay until you clear
  that book’s translations or remove the book. Liseur keeps local editions
  in a separate multilingual EPUB. Saving or sharing this file includes
  its translations. Settings backups exclude these files and translated
  sentences. Liseur skips saved translations in older backups.
  A passage translated in the sheet is not saved.
- Which books you left translated, and between which two languages, so
  they open translated. Tapping Stop or deleting the book removes it.
- If you turn on background chapter recaps for the reading companion, the
  short recaps your chosen server wrote of the chapters you finished,
  and the chapters still waiting for one. Recaps written before you
  switched to another server or model are kept and used by
  the new one on the phone; nothing more is sent. They are kept for the book
  they came from, the oldest going first past a fixed limit. Deleting
  the book deletes them, and turning recaps off stops the work and drops
  the waiting chapters. They are not automatically backed up or synced.
  Completed recaps, and the summaries of the story so far written from
  them, are included in ZIP backups you export from Settings. Character
  profiles themselves are not saved.
- Which books you turned background recaps on or off for from the
  reader's menu, overriding the setting. Deleting the book removes it.
  It is not backed up and not synced.
- The translation direction you saved for a book, the names and terms you
  saved for it in the language you translate into, and in the Google Play
  build the narration direction you saved for reading it aloud. Removing
  the book keeps them for when it comes back; they are not synced, and
  the ZIP backups you export from Settings do not carry them.

Uninstalling the app removes all of it.

Liseur reads EPUB files from a folder you pick through Android's own
document picker. It only ever sees the folder you granted, and it does
not copy your books anywhere.

## Network access

Liseur talks only to addresses you choose. Every build knows the kinds
below; the Google Play build adds Google Drive sync, Google Gemini,
Google's on-phone translator and Hardcover, each used only if you choose it.

### Your book server

If you connect a book server, Liseur talks to the calibre-web, Komga or
liseur-sync server whose address you entered. It sends the credentials that
server asked for, downloads the books and covers you request, and exchanges
your reading position so the same book resumes in the right place on another
device. Your personal ratings and private reviews also sync with your
liseur-sync account. They are not published in catalogs or sent to other
providers. Removing a rating or review sends a deletion marker; old review
text is not retained in sync receipts.

The reader’s sentence cache stays on this device. Clearing it has no
effect on copies sent to a server by older versions of Liseur. When you
add a language to a linked book, liseur-sync translates the book through
the service configured on that server. The resulting edition and your
choice of reading language are available to your other devices. Languages
added only on this device stay here.

Your Vocabulary Builder also syncs with your liseur-sync account. This
includes saved words, definitions,
personal notes, the book titles, locations and context sentences where
you saw them, and your spaced-repetition review ratings and timestamps.
Removing a word or undoing a review sends a deletion marker so it is
cleared on your other devices as well. Vocabulary stays scoped to the
account you signed in with and is never sent to other providers. You
operate that server, or someone you trust does. This policy does not
cover what the server does with the data it receives.

### Free book catalogs

An empty library offers to start from a free public catalog:
[Project Gutenberg](https://www.gutenberg.org), [textos.info](https://www.textos.info),
[ManyBooks](https://manybooks.net) or [Gallica](https://gallica.bnf.fr/opds). Nothing is
contacted until you pick one in the chooser, and picking one only saves its
OPDS address as an anonymous catalog connection, exactly as if you had typed
it yourself. If you saved that same catalog yourself earlier, the chooser
reopens yours rather than adding a second copy, with the address and the
credentials you gave it. From then on, browsing it sends ordinary OPDS feed
and cover requests to that site, and downloading a book fetches the file from
it, so the site sees which book or section you asked for, the same as any
other visitor. Liseur adds nothing of its own to those requests: no account,
no identifier of the app or the device, no reading position, nothing about
the rest of your library. These catalogs have no sign-in, and a connection
you saved yourself sends only what you configured for it, credentials
included. Each saved catalog can be removed from Remote libraries like any
other, and the presets are HTTPS addresses. The presets shipped in the app
decide which sites are offered; the four above are what this version offers.

### Sample books

The welcome screen and the library’s + menu offer sample ebooks and audiobooks
in several languages. Some ebooks are inside the app and open without any request.
The others are downloaded only when you tap Download: ebooks from
[Project Gutenberg](https://www.gutenberg.org) (`www.gutenberg.org`), and audiobooks
(EPUBs with built-in narration) from [ReadBeyond](https://www.readbeyond.it/ebooks.html)
(`www.readbeyond.it`) or from the IDPF EPUB 3 samples on GitHub (`github.com`, which
redirects to GitHub's own download hosts). Each is one ordinary HTTPS download.
Those sites see your address and which file you asked for, like any other visitor,
and Liseur adds nothing else: no account, no identifier, nothing about your
library. The ReadBeyond audiobooks are licensed CC BY-NC-SA; Liseur downloads them
from ReadBeyond and does not redistribute them.

### A dictionary site, if you enable it

Looking a word up online is off by default. When you switch it on, Liseur
sends the selected word to the dictionary site configured in Settings,
by default the public Wiktionary API, over HTTPS. “Open dictionary on long
press” is on by default. Holding a word opens its definition. If online
lookup is enabled and no offline entry is available, this sends the word
to the site. Turn off “Open dictionary on long press” in Settings →
Reading & navigation → Dictionary to keep a long press from opening the
dictionary. You can still tap **Define** in the selection bar. The gesture
setting does not enable online lookup. For plural or conjugated
forms, it may also look up base words explicitly linked by that dictionary,
on the same site. It follows these links one step only, with at most four
additional requests. When the book declares a language other than Liseur's,
the alternative language for translations is Liseur's language unless you
choose another one or turn it off in Settings. With an alternative language,
each online definition lookup also fetches that word's full entry page from the
same site, plus its translations page when the entry keeps them there, with
at most two additional requests. Opening the translations, or tapping a
translated word, looks that word up on the public Wiktionary of the
language, such as fr.wiktionary.org. This only happens when your
dictionary site is itself a Wikimedia Wiktionary. No identifier, book title
or account accompanies it. You may point this at any Wiktionary edition or
mirror, or leave the feature off and hand words to an offline dictionary app
installed on your device instead. When you pick or type a dictionary site in
Settings, Liseur checks it once with a fixed word ("book"). A dead address
fails then, and opening the screen makes no request.

### Offline dictionaries

When you choose a dictionary to download in Settings, Liseur fetches that
language’s StarDict archive from `www.reader-dict.com` over HTTPS. Only the
archive request and ordinary connection metadata (such as your IP address)
are sent. You can also import a StarDict `.zip` archive from your device
with no network request. When an enabled offline dictionary matches the
book’s language and has an entry for the selected word, definitions are
looked up entirely on your device. If online lookup is enabled, Liseur
checks the configured site when no offline entry is available. With an
offline entry open, tapping the translation link requests translations online.

### Selection searches in other apps

Wikipedia, Open Library, Ask Brave, Duck.ai and custom website actions
open the selected text as a search in your browser or an app registered
for that website. This happens only when you tap the action. On a
translated page, the search uses the displayed translation. Wikipedia
and Open Library receive only the selected text, plus the language in
the Wikipedia address. Ask Brave and Duck.ai send Brave Search or
DuckDuckGo a question that holds the selected text and, when known, the
book's title, authors, current chapter and the passage's language. A
custom address can also carry the book's title, authors, ISBN and
language, and the current chapter, page and percentage read, but only
the ones you put in the address as placeholders. No account is included.
Liseur makes no request to check these websites or their search results;
the receiving browser or app handles the connection. Custom search
addresses and names are stored in your toolbar settings and settings
backups.

### Reading a translated book aloud

Reading aloud a book you are reading translated in the page reads the
translation. Each sentence goes first to the translation service you
chose, as page translation sends it, with the book's text before it and
the book's details described for that service below. Liseur can prepare
up to eight passages ahead of the voice. The speech service receives
the translation in place of the book's words. This carries on with the screen
off or the book closed, for as long as the voice plays, and stops when
you stop the voice or the translation. Saved translation direction and
matching names and terms also go to the translation service. A saved
Gemini narration direction goes to Gemini with speech requests.

Temporary speech network and server failures are retried up to twice. A
provider may charge for a request whose response was lost. The sentence
is never skipped when retries fail. Translation preparation is not retried
by speech recovery.

### Device voices, for reading aloud

Reading aloud with Device voices uses the text-to-speech engine already
on your device, and only its voices that work offline. The text being
read goes to that engine and nowhere else; Liseur sends nothing over
the network for it. The engine is an app on your device with its own
terms, chosen in Android's settings.

### A speech server, for reading aloud

Liseur can read aloud with any speech server that speaks OpenAI's API:
a server of your own running a model such as Kokoro, OpenAI itself, or
another hosted service; and with Gradium, a hosted speech service with
its own API. Nothing is sent until you add that server in Settings, External services and API keys,
typing its address or picking it from the services listed on that field
(picking one only fills in its address), and choose it in Settings, Read
aloud. Liseur then
asks it for its lists of models and voices, with your API key if you entered one, when you save the address
or the key and when you open that screen. When the address is
DeepInfra's, `https://api.deepinfra.com/v1/openai`, it also asks
`https://api.deepinfra.com/models/` followed by the model's name for
that model's voices, without your key or any text. Tapping a voice there, or
typing one, sends a fixed sample sentence so you can hear it; it is not
text from a book. "Test connection" on the External services and API keys page asks only for
the list of models; on the Read aloud screen it asks for the same lists and sends
the single word "Hello." with the model and voice you picked. Once you
press play, Liseur sends the passage to that address with the model,
voice and any API key you entered. A passage is one sentence by default
or up to five if you raise that in the read-aloud settings. Liseur can
prepare up to eight passages ahead. A paid service may charge for those
passages even if you stop before hearing them. By default no book title, file, identifier
or reading position goes with it. If you turn on "Send book context" in
Settings, Read aloud, Advanced, and the chosen model accepts non-spoken
instructions (such as OpenAI Realtime or OpenRouter's `gpt-4o-mini-tts`), each request
also carries the book details and preceding source sentences from the
same chapter according to the shared "Earlier text" and "Send book
details" settings, even when reading a translated page aloud. Who else can see
that text depends on the server and the network you chose; a plain
`http://` address is not encrypted. With a hosted service, the text goes
to that service under its own terms and privacy policy. "Get a key" on
the API key row opens that service's key page in your browser (Liseur
sends nothing there), and the paste button inside the field reads your
clipboard once when tapped.
Requests to `api.openai.com` use Realtime with `gpt-realtime-2.1-mini`;
other OpenAI-compatible servers, including Kokoro, keep their `/v1/audio/speech`
requests. Realtime is asked to read the supplied text exactly, but the model
can still change its wording.
Saving a key checks it against that server's models endpoint, sending
the key without any book text.

With Gradium (`https://api.gradium.ai/api`, or its `eu.` and `us.`
hosts if you picked a region), the same things are sent to the same
ends: the key check and the lists ask for its voices, with your key,
and once you press play the text being read goes to Gradium with the
voice you picked and your key. There is one model, so none is listed or
sent. What Gradium keeps and for how long is under its own terms and
privacy policy; its data retention and region settings are made in its
Studio, not in Liseur.

### This phone's translator, for translation

Translating a passage with This phone uses the translator built into
Android 12 and later. The passage goes to that system service and
nowhere else; Liseur sends nothing over the network for it. Android may
download language packs for it, which you manage in the system's
settings.

### A server, for translation

When you add a language to a local book with an AI service, Liseur sends
the book’s text to that service in batches after you confirm. This includes
chapters you have not read. Requests can include book details, preceding
text, your saved translation direction and matching names and terms.
Checking the book sends no book text. Fetching prices requests model
metadata only. With a supported on-device translator, the text stays on
your device. You may need to download language packs first.

Tapping “Try a passage” sends a short passage at your reading position,
with the draft direction and matching terminology, to the selected service.
Previewing saves no preferences and does not approve a whole-book run.
Companion name suggestions send nothing to any service: they offer the
names the phone had already cached for the chapters before yours. Gemini
whole-book translation is available only in the Play build and uses the
same Gemini service described below. Pause or cancel stops new requests,
but a request already received by the provider may still be charged. A
request that fails on the way, or that a busy server turns down, is sent
again a few times, so it can be charged twice. A job that Android or a
passing server or connection problem stopped carries on by itself the
next time you open Liseur, until you pause or cancel it. A job stopped
by a spent quota or credit limit waits for you.

Liseur can translate a selected passage with any server on the External
services and API keys page that speaks OpenAI's chat API, such as
OpenRouter, Together AI (`https://api.together.ai/v1`), or a server of
your own (LM Studio or Ollama, for example).
Nothing is sent until you choose that server in Settings, Translation.
Liseur then asks it for its list of models, with your API key if you
entered one for that server, so you can pick one. "Translate a test
sentence" sends one fixed English sentence, not text from a book. When
you tap Translate on a passage, it sends that passage, up to 2,000
characters, with its language and the language you want, the model you
picked and, if you entered one, your API key. If you set any of the
server's Advanced options in Settings, Translation, such as extra
instructions, they go with every request to that server. Unless you turn
off "Send book details" in Settings, Translation, Advanced (or Read aloud,
Advanced), each request also
carries the book's title and author and the title of the chapter the
text comes from, written as your template there says. If you add
`{language}` or `{percent}` to the template, it also carries the book's
source language or how far into the book that
chapter starts, as a percentage. No file, identifier or
exact reading position goes with it. TranslateGemma models never get
the book's details. A translation direction you saved for the book goes
with each request, and so do the book's saved names and terms whose
original text the passage or the sentence holds, TranslateGemma
included. Who else can see that
text depends on the server and the network you chose; with a hosted
service, the passage goes to that service under its own terms and
privacy policy. When you translate a page in the reader, each sentence
goes the same way, with some of the book's text before it from the same
chapter, as set by "Earlier text" in Settings,
Translation, Advanced: by default up to 8 sentences and 4,000 characters, and
some of it may come from before the place you started translating. Set
it to Off, or turn off the server's Advanced option to send earlier
text, and no earlier text goes. The book's details still go unless "Send
book details" is off too. TranslateGemma models never get earlier text.
[Local AI servers](LOCAL_AI_SERVERS.md) explains how to
run a translation server on your own computer.

### A server, for the reading companion

Selecting a name in the reader and tapping Ask companion asks a server on the
External services and API keys page that speaks OpenAI's chat API who
that character, place, object or idea is, from the book up to your selection.
Nothing is sent until you choose that server and a model in Settings,
Intelligence, Reading companion, and Liseur then asks it for its list of models the same way
as for translation. A lookup sends the name you selected, how many
chapters the book has and how many come before yours, and passages from
the earlier chapters and from your chapter up to the paragraph you
selected in: the ones that mention the name with the paragraphs around
them, then the ones the model asks to search or read, up to 64,000
characters of book text in all. Nothing from the paragraph you selected
in or anything after it is sent. The model, and your API key if you entered one, go
with every request. No book title, file, identifier or precise reading
position goes with it, and the recaps
described below are only used on the phone to find passages; a lookup
never sends their wording. Tapping a name or a pair inside Companion sends
nothing until you tap Ask on its Profile, which looks up that name, or
a pair's first name, the same way, from the place where you opened
Companion. Before that, the Profile and the Relationships map's pair
rows show what recaps already saved on the phone say about earlier
chapters, which sends nothing.

If you also turn on background chapter recaps, then while the book is
open on screen and you read on from the end of one chapter into the
next, Liseur sends the whole chapter you just finished to the same
server, in parts of about 12,000 characters, and keeps the short recap
it writes back. Chapters you skip, or that you read before turning
recaps on, are not sent. The reader's Aa > Advanced sheet turns recaps on or off
for the book you are reading, whatever the setting says. Requests to a hosted service may be charged
to your account there. A model may also know a well-known book from
its training and let something from later in it slip into its answer;
Liseur asks it not to, and shows next to every statement the passage
from the book it relied on, but it cannot guarantee what a model
writes.

If you enter answer instructions for the companion, Liseur sends them
to your chosen service with every companion request: each part of each
chapter it recaps, whether in the background or from Story, each name you
look up, "Where was I?" and listening catch-up recaps. Story's "so far"
summary does not get them. The chosen answer language is sent with the same requests, as a language name only. Settings backups include those instructions and the chosen language.

Companion's Story tab, shown once a companion server is chosen, lists the
chapters before yours with their recaps. Recapping a chapter from there,
with or without background recaps on, sends that whole chapter the same
way. The first time it opens it asks before doing anything on its own;
once you allow it, each time you open it at a new place it recaps the
chapter right before your place if it has no recap, and, once at least
two chapters have one, writes a summary of the
story so far by sending the recaps' summary sentences with their chapter
numbers, and no book text. Not now, Stop, and the switch in the
companion settings stop this; the buttons on the tab still work.

Story's Where was I? card sends something only when you tap Remind me.
It then sends, to the same server, the text just before your place (up to
about 12,000 characters, never the paragraph on screen or anything after
it) and the summary sentences of up to six saved recaps of earlier
chapters with their chapter numbers. The answer is kept in memory until
you close the book.

The player’s Recap button pauses playback. Once you confirm, Liseur
sends the chosen service the text so far in the current chapter in
parts of up to 12,000 characters. For text-to-speech this stops before
the spoken paragraph. For audiobooks it includes only complete timed
passages within the audio chapter up to the pause. No audio or timestamps
are sent. The recap is discarded when you close the dialog.

A profile or Where was I? answer is not stored unless you tap Save as
note. It then becomes one of your notes, on the passage you selected or
on the book, and is stored, backed up and synced like any note you
write.

### Google Gemini, for reading aloud (Google Play build only)

Narration direction, when saved for a book, is sent separately as speech
style metadata; the spoken passage stays unchanged and `store: false`
remains set. Direction and translation preferences stay on this device
across removal and reimport and are not synced or included in custom
settings exports.

The Google Play build can read a book aloud with a voice made by Google's
Gemini service. The F-Droid and GitHub builds do not contain this voice
at all.

It does nothing until you choose Gemini in Settings, Read aloud, and
paste a Gemini API key of your own from Google AI Studio. Once you press
play, Liseur sends passages to `generativelanguage.googleapis.com` over
HTTPS with your key, the voice you picked and any saved narration
direction. A passage is one sentence by default or up to five if you
raise that in the read-aloud settings. No book title, file, identifier
or reading position is sent. Google bills requests to your key under
its terms, including up to eight passages prepared ahead of the voice.

"Get a key" next to the key field opens Google AI Studio's key page in
your browser; Liseur itself sends nothing there. "Paste" reads your
clipboard once, when you tap it, and saves what it holds as the key.
Under [Google's terms](https://ai.google.dev/gemini-api/terms), unpaid
requests may be used to improve its products and reviewed by people.
Requests through a project with active billing are not used for product
improvement. The paid-service data terms also apply to unpaid use in the
European Economic Area, Switzerland, and the United Kingdom.
Saving a Gemini key checks it against Google's models endpoint, sending
the key without any book text.

Each request asks Google not to store it (`store: false`). That turns off
the optional storage of the request on Google's side; it does not change
Google's own retention policy for the Gemini API, which this policy does
not cover. The audio that comes back is kept in memory while you listen
and is never written to storage.

Pressing "Hear this voice" on that screen sends one fixed sample
sentence, not text from a book, the same way and billed the same way.

With a key saved, opening that screen also asks the same address which
speech models the key can use, so you can pick one. That request carries
only your key.

Stopping the voice stops the requests. Remove the key in Settings and no
more are made.

### Google Gemini, for translation (Google Play build only)

The Google Play build can also translate a selected passage with Gemini,
using the same key as reading aloud. It does nothing until you choose
Gemini in Settings, Translation. Opening the model list on that screen
asks `generativelanguage.googleapis.com` which text models the key can
use, carrying only your key. "Translate a test sentence" sends one fixed
English sentence. When you tap Translate on a passage, Liseur sends that
passage, up to 2,000 characters, with its language and the language you
want, to the same address over HTTPS, together with your key and the
model you picked. The book's details go with it as described for a
server above, unless you turn them off; no file, identifier or exact
reading position does. A page translated in the reader sends each sentence with
some of the book's text before it, as described for a server above. A
saved translation direction and the book's matching names and terms go
too, as described there.
Requests are billed to your key under Google's terms, and
Google's retention policy for the Gemini API applies to them. A
passage's translation is shown on screen and is never written to
storage; sentences translated in the page are saved on your device as
described above, whichever service translated them.

### Google on this phone, for translation (Google Play build only)

The Google Play build can translate with Google's ML Kit translator,
which runs on your device. The F-Droid and GitHub builds do not contain
it. None of it runs until you choose "Google on this phone" in Settings,
Translation, and agree to the notice shown at that point.

The passages and pages you translate with it stay on your device; it
does not send book text, titles or reading positions anywhere. It needs
a language model for each language, about 30 MB each, which it downloads
from Google only after you agree. Downloads use Wi-Fi when available. On
mobile data, Liseur asks you to confirm the download first. You can delete
those models in Settings, Translation. English is built in.

Google's SDK sends Google diagnostic and usage data about itself,
starting when you choose this translator. Android may upload events it
has already recorded after you switch to another translator, and the
identifier it created stays on the device until you clear the app's
storage or uninstall it. Per Google's
[ML Kit data disclosure](https://developers.google.com/ml-kit/android-data-disclosure),
that covers the device model and Android version, the app's name and
version, an identifier generated for this installation, timings, sizes
of the text in and out, the kinds of events (such as a translation or a
model download) and error codes. It goes to
`firebaselogging.googleapis.com` over HTTPS; the first model download
also creates that identifier with Firebase and fetches the SDK's
settings from Google. Google says it does not share this data with
third parties. It is covered by the
[ML Kit terms](https://developers.google.com/ml-kit/terms) and Google's
privacy policy, which this policy does not cover.

### Google Gemini, for the reading companion (Google Play build only)

The Google Play build can also run the reading companion on Gemini,
using the same key as reading aloud. It does nothing until you choose
Gemini as the companion's service in Settings, Intelligence, Reading
companion. Opening the model list on that screen asks
`generativelanguage.googleapis.com` which text models the key can use,
carrying only your key. From then on, lookups, chapter recaps and
the story so far and Where was I? send exactly what is described above for a server, the same
passages from the book up to your selection, the same whole chapters and the
same recap sentences, to that
address over HTTPS, together with your key and the model you picked.
Requests are billed to your key under Google's terms, and Google's
retention policy for the Gemini API applies to them.

### Hardcover, for tracking your reading (Google Play build only)

The Google Play build can tell [Hardcover](https://hardcover.app), a
reading tracker, what you are reading. The F-Droid and GitHub builds do
not contain this at all.

It does nothing until you paste a Hardcover API token of your own under
Reading services, on the External services and API keys page (Settings,
Library, Reading services leads there too). Connecting sends the token to
`api.hardcover.app` to learn your Hardcover user name. "Get a token"
opens Hardcover's token page in your browser; Liseur itself sends
nothing there.

Once connected, closing a book, changing its reading status, rating it
or reviewing it sends that book to `api.hardcover.app` over HTTPS with
your token, and opening Book details for a matched book checks Hardcover
at most once every ten minutes. To find the book on Hardcover, Liseur
sends the ISBN the file carries, or its title and author when it has
none; this happens once per book. It then reads what your Hardcover
library holds for that book and sends what differs: its status (want to
read, currently reading, read, paused or did not finish), the page you
reached in the chosen edition, the days you started and finished it, and
your rating and review. Your rating and review sync both ways with
Hardcover: your Liseur review is published as your public review on
Hardcover, and a rating or review on your Hardcover entry for a matched
book is brought back into Liseur (and synced to your other devices if
`liseur-sync` is configured). If a rating or review changed on both
sides, Liseur waits for you to choose which one to keep in Book details.
Nothing is sent for an unmatched book you have not opened, rated,
reviewed or given a status. No book text, file, highlight or note is
sent, and no reading status or position from your Hardcover library is
brought back into Liseur.

When you choose an edition by hand, the picker asks `api.hardcover.app`,
with your token, for the catalogue entries matching what you submit: the
search text when you press Search on the keyboard (never while you type),
the slug of a pasted Hardcover book link, or a pasted book ID or ISBN. A
pasted link to any other site is not sent anywhere. The picker also loads
cover images from `assets.hardcover.app` over HTTPS, without your token;
that host sees the image requested and the usual connection details such
as your IP address. Picker cover previews are kept in memory only. When
you tap "Update from Hardcover" in Book details, Liseur asks
`api.hardcover.app` with your token for the matched edition's public
catalogue details, downloads the cover from `assets.hardcover.app`
without your token to show and compare it, and saves only the fields you tick on
this device as your own metadata edits (synced like any other edit if
`liseur-sync` is configured).

You can turn off automatic updates and push a book by hand from the
reader menu or Book details, keep a single book off Hardcover from Book
details, or disconnect in Settings, after which no more requests are
made. What Hardcover keeps is under
[Hardcover's own terms](https://hardcover.app/pages/privacy-policy).

### Google Drive sync (Google Play build only)

The Google Play build can sync your library and reading data directly
between your devices using your own Google Drive account. The F-Droid
and GitHub builds do not contain Google Drive sync or Google Play
Services Auth at all.

It does nothing until you tap **Connect Google Drive** in Settings and
grant access through Android's Google Play Services
(`AuthorizationClient`). Liseur requests only two non-sensitive Google
Drive scopes:

- `https://www.googleapis.com/auth/drive.appdata` — for private app data
  stored in your Google Drive `appDataFolder`. This holds your library
  catalog entries, edition SHA-256 hashes, reading positions and status,
  highlights, notes, bookmarks, personal ratings and reviews, metadata
  overrides, size-capped custom covers, series membership and ordering,
  and reading sessions. Liseur does not sync Vocabulary Builder data
  through Google Drive.
- `https://www.googleapis.com/auth/drive.file` — for an app-created
  **Liseur** folder in your Drive holding only the `.epub` files you agree
  to send. EPUB upload is opt-in, and Liseur cannot access unrelated files
  in your Google Drive.

An EPUB leaves your device for that folder only after you agree to send
it, in one of three ways. **Upload EPUB files** in Settings lists the
EPUBs on this device and uploads the ones you tick. The offer shown when
a book lands on the device asks about that one book and uploads it if
you say yes; tapping **Upload to server** in a book's menu authorizes
that one book. If you answer **Always send** on that offer, or pick
**Send automatically** under **Books added on this device** in Settings,
books added afterwards are uploaded without being asked and without
needing to be selected in **Upload EPUB files**.
**Send automatically** does nothing until you have answered **Upload EPUB
files** once for the connected Google account, so connecting an account
sends no book by itself, and books already on the device stay out of it.

Reading layout settings, cached sentence translations, whole-book
translations, chapter recaps and server or API credentials are never
uploaded to Google Drive.

After authorization, Liseur reads your Google account's stable Drive
`permissionId` and email address from `www.googleapis.com` (`about.get`)
and partitions all local Drive sync cursors, upload queues and file
mappings in a separate local database (`drive_sync.db`) by `permissionId`
rather than email. Switching Google accounts requires confirmation
before anything is written to the new account, and keeps the previous
account's local sync state paused so switching back resumes cleanly.

All synced data lives in your own Google Drive account under Google's
terms and privacy policy. Liseur talks directly to Google's Drive API
(`www.googleapis.com`) over HTTPS — no developer server receives, relays
or has access to your Google Drive files, metadata or OAuth tokens. You
can disconnect Google Drive at any time in Settings, or revoke access
from your Google Account settings.

Liseur never contacts any other host, apart from the sample downloads above; under Hardcover, the only extra
one is `assets.hardcover.app`, for cover images. It requests the `INTERNET` and
`ACCESS_NETWORK_STATE` permissions for the purposes above and for nothing
else. It requests `POST_NOTIFICATIONS`, `WAKE_LOCK` and
`FOREGROUND_SERVICE_DATA_SYNC` only to translate a whole book: to show a
progress notification while it runs, and to hold a wake lock and a
foreground service that keep that local job going. They send nothing over
the network.

## Manual ZIP backups

Backups exported from Settings include reading data, companion recaps, fonts,
settings and service addresses. If you tick “Include reading stats”, the ZIP
also carries your reading sessions, and if you tick “Include book files” it
carries the original EPUBs you select. Liseur leaves out generated editions,
translation jobs and cached sentences. Reading sessions and books remain
unencrypted even when a backup password is set.

Backups exclude passwords, tokens and API keys by default. If you check “Include accounts, services and passwords”, Liseur also
includes your library account, KOReader pairing, service API keys and, in the
Google Play build, your Gemini key and Hardcover token. These credentials are encrypted with a
backup password you choose, using AES-256-GCM and PBKDF2-HMAC-SHA256 with a
random salt and 600,000 iterations. Only this connection payload is encrypted;
the other ZIP contents remain readable. Keep the password to restore the
credentials; Liseur does not save or send it anywhere.

Restoring such a backup replaces saved library and KOReader accounts, service
configuration and credentials without contacting the servers to sign in.
Credentials are encrypted again with the new device’s Keystore. Sync cursors,
acknowledgements and queued work are not transferred. Backups without
credentials leave existing accounts and API keys alone.

## Android backup

Liseur takes part in Android's standard backup, so your library, reading
positions, highlights, notes and settings can follow you to a new device.
That backup is handled by Android and stored in your own Google account,
under Google's terms, not the developer's. Liseur has no access to it.
Downloaded book files, generated covers, saved translations, chapter
recaps and, in the
Google Play build, ML Kit's language models and installation identifier
and local Google Drive sync state (`drive_sync.db`)
are deliberately excluded.
Server credentials are included but arrive unreadable on a new device,
because the key that encrypts them never leaves the old one. Liseur notices
this and asks you to sign in again. A server or Gemini API key
and, in the Google Play build, the Hardcover token and which Hardcover
book each file was matched to are not backed up at all; you paste the
key or token again on a new device. The servers'
addresses, and the models, voices and languages you chose for reading
aloud, translation and character profiles, are backed up with your
other settings.

You can turn this off in your device's backup settings.

## Children

Liseur is not directed at children. Only Google Play releases automatically send
usage and crash reports, and you can turn them off. These reports carry no name,
contact or account. The Play build’s optional Google translator sends Google
the diagnostic data described above.

## Sharing

Nothing is sold. If automatic reporting is enabled on Google Play, the developer receives only the
usage and crash reports described above, through PostHog acting as a service
provider. If you choose Google's on-phone translator, Google receives the
diagnostic data described above under its own terms.

## Changes

Any change to this policy will be published on this page with a new date
above, and its history is visible in the repository.

## Contact

Questions, or a problem with this policy: open an issue at
<https://github.com/chmouel/liseur/issues> or write to
<chmouel@chmouel.com>.
