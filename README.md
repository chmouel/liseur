# Liseur

<p align="center">
  <a href="https://github.com/chmouel/liseur/releases/latest">
    <img src="https://img.shields.io/github/v/release/chmouel/liseur?style=flat-square&color=10b981" alt="Latest Release">
  </a>
  <img src="https://img.shields.io/github/downloads/chmouel/liseur/total?style=flat-square&color=3b82f6&logo=github" alt="Total Downloads">
  <a href="https://github.com/chmouel/liseur/blob/main/LICENSE">
    <img src="https://img.shields.io/github/license/chmouel/liseur?style=flat-square&color=3b82f6" alt="License">
  </a>
</p>

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/brand/banner-dark.png">
    <img src="docs/brand/banner-light.png" alt="Liseur: a woman reading a tablet over an open book" width="640">
  </picture>
</p>

Liseur is an open-source EPUB reader and audiobook player for Android. Listen with the screen off or follow the highlighted text as the narrator reads. Switch between the two without losing your place.

<p align="center">
  <a href="https://play.google.com/store/apps/details?id=com.chmouel.liseur">
    <img alt="Get it on Google Play" src="https://appure.io/badges/playstore/en.svg" height="80" width="180" />
  </a>
  <a href="https://f-droid.org/en/packages/com.chmouel.liseur/">
    <img src="https://f-droid.org/badge/get-it-on.png" alt="Get it on F-Droid" height="80" />
  </a>
  <a href="https://github.com/chmouel/liseur/releases">
    <img src="https://raw.githubusercontent.com/Kunzisoft/Github-badge/main/get-it-on-github.png"
         alt="Get it on GitHub" height="80" />
  </a>
</p>

- [Audiobooks](#audiobooks) embedded in EPUBs or paired through liseur-sync, with offline playback, speed controls and a sleep timer.
- EPUBs from local folders, calibre-web, Komga, BookOrbit, liseur-sync or any OPDS catalog, with positions synced to the sentence.
- Reading companion, vocabulary builder with spaced repetition, dictionary, translation and read aloud.
- Focus Reading shows one sentence at a time; tap left or right to move, or turn on timed advance.
- The Play build also syncs through Google Drive and can report reading to Hardcover.
- No ads or Liseur account. F-Droid and GitHub builds send no usage reports and share a crash report only when you choose to. Google Play enables reporting by default and lets you turn it off in Settings.

<table>
  <tr>
    <td width="33%"><img src="docs/screenshots/33-audiobook-player.png" alt="Treasure Island in the full-screen player at 1.25× speed"></td>
    <td width="33%"><img src="docs/screenshots/34-read-along.png" alt="A passage highlighted in time with the audiobook above the playback controls"></td>
    <td width="33%"><img src="docs/screenshots/35-audiobook-home.png" alt="Home with Continue and Listen buttons and the Audiobooks shelf"></td>
  </tr>
  <tr>
    <td align="center"><sub>Listen at your own pace.</sub></td>
    <td align="center"><sub>Follow the narrator on the page.</sub></td>
    <td align="center"><sub>Resume reading or listening from Home.</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/01-library.png" alt="Library with book covers and reading progress"></td>
    <td><img src="docs/screenshots/36-mini-player.png" alt="Treasure Island in the light theme with the mini-player below the text"></td>
    <td><img src="docs/screenshots/25-companion-profile.png" alt="Reading companion character profile with source passages"></td>
  </tr>
  <tr>
    <td align="center"><sub>Your library, sorted by recent reads.</sub></td>
    <td align="center"><sub>Collapse the player for more room to read.</sub></td>
    <td align="center"><sub>A character profile, with the passages it came from.</sub></td>
  </tr>
</table>

<sub><a href="docs/SCREENSHOTS.md">More screenshots</a></sub>

## Audiobooks

Choose **Listen only** for the full-screen player or **Read along** to
see the page. Tap the down arrow to keep a mini-player below the text.
You can change playback speed, skip back 15 seconds or set the sleep timer
to stop at the end of the chapter.

If your EPUB 3 includes recorded narration (Media Overlays), open
**Read aloud** and choose **Included in EPUB**. It works offline without
an account. When the publisher times individual words, Liseur highlights
the current word against a lighter sentence highlight. For sentence or
paragraph timings, it highlights the whole passage. Long passages may
span several pages between cues. For partially
narrated books, playback skips unrecorded sections. You can choose
text-to-speech separately.

You can also pair an EPUB with an audiobook on [liseur-sync](https://github.com/chmouel/liseur-sync).
Download the EPUB, open it and choose **Read aloud**. The audiobook appears
above text-to-speech. Liseur streams the recording from your Sync library
or Audiobookshelf. Tap **Listen** on Home to resume a paired audiobook.

For offline listening, tap **Download** beside the audiobook in **Book
details**. Wait for **On this device** before going offline. You can
remove the recording later and keep the EPUB and your listening position.

Generate a transcript on the Sync book page to
follow the text and start playback from a selection. The current playback
position is saved on this device.

Tap the section or chapter in the player to jump. With a recording, tap
**Chapter** under the slider to seek across the whole book. **Undo** takes
you back after a jump. After a pause of at least a minute, playback backs
up one sentence or five seconds unless you moved while paused.

With a Companion service set up, tap **Recap** in the expanded player
to pause and catch up on the current chapter. Pick **Long**, **Normal**
or **Short** to send the text up to your listening position and get a
recap of that length. Audiobooks need a timed transcript.
For text-to-speech, the recap stops before the paragraph being read.

Tap the bookmark in the player to save the spoken passage. Find it under
**Bookmarks**, where you can also remove it. With an aligned audiobook,
opening the bookmark seeks to its saved time if the same recording is
active. Spoken bookmarks use Liseur’s bookmark list and liseur-sync.
They are separate from page bookmarks and are not sent to BookOrbit.

## About Liseur

Liseur renders EPUBs with open typefaces or the publisher's own, in light,
dark or a warm low-light theme. Fonts, margins, spacing, brightness and
scrolling are set per book or library-wide, and auto-scroll carries on across
chapters.

A footer shows the page and time left in the chapter. Highlights, margin notes,
bookmarks and dictionary lookups are inline, book notes live in the notebook,
and footnotes open over the page instead of at the back of the book. Translate a
passage with Android's translator or a server you add, or the whole page
sentence by sentence.

Vocabulary Builder keeps words from the dictionary with the passage they came
from and drills them offline with spaced repetition, and exports to Anki.

The reading companion answers questions about characters and events from the
passages before the selection.

Books come from local folders, [calibre-web](https://github.com/janeczku/calibre-web),
[Komga](https://komga.org), [BookOrbit](https://bookorbit.app), [liseur-sync](https://chmouel.github.io/liseur-sync/)
or any [OPDS](https://specs.opds.io/opds-1.2) catalog. Series stack with
reading order, progress and missing volumes, and positions sync through those
servers, most of them to the exact sentence. A custom connection can be a
catalog, a sync server or both. An empty library offers four free catalogs
(Project Gutenberg, textos.info, ManyBooks, Gallica), none of which need an
account. Two home-screen widgets show the current cover or a grid of library
covers.

On the [Google Play](https://play.google.com/store/apps/details?id=com.chmouel.liseur) build, 
Google Drive or [Hardcover](https://hardcover.app/) can be used for your book server. allows you to sync your book positions your epubs catalogs 
your reading progress, notes etc. 

Liseur has no ads and no accounts. Only the Google Play build includes
automatic usage and JVM crash reporting. Turn it off in Settings > Advanced.
The [privacy policy](https://chmouel.github.io/liseur/PRIVACY) explains what
reports contain and which services the app contacts.

## Related Projects

- [liseur-sync](https://chmouel.github.io/liseur-sync/): self-hosted library and sync server. Watched folders, browse, download, positions and reading stats.
- [liseur-desktop](https://github.com/chmouel/liseur-desktop): desktop port, abandoned.

## Development

See [DEVELOPER.md](DEVELOPER.md) for build instructions and architecture.

## What's in a name?

**Liseur** ([li.zœʁ], *lee-ZUR*) is French for an avid reader or book lover. It sounds dignified, like the English *leisure*. It also nods to Renoir's painting of [Claude Monet](https://en.wikipedia.org/wiki/Claude_Monet) as "Le Liseur":

<p align="center">
  <picture>
    <img width="30%" height="30%" alt="image" align="center" src="https://github.com/user-attachments/assets/3a412231-9d5d-4131-8afd-b1a1f6da2a90" />
  </picture>
</p>

## Video 

<p align="center">
  <a href="https://www.youtube.com/watch?v=csXAmDJxxok">
    <img src="docs/video-thumbnail.jpg" alt="Liseur video thumbnail" width="640">
  </a>
  <br>
  <sub><a href="https://www.youtube.com/watch?v=csXAmDJxxok">A 30-second tour on YouTube</a></sub>
</p>

## Author

[![Sponsor](https://img.shields.io/badge/Sponsor-❤️-ff69b4?style=for-the-badge&logo=github)](https://github.com/sponsors/chmouel)

### Chmouel Boudjnah

- Fediverse - <[@chmouel@chmouel.com](https://fosstodon.org/@chmouel)>
- Twitter - <[@chmouel](https://twitter.com/chmouel)>
- Blog  - <[https://blog.chmouel.com](https://blog.chmouel.com)>

## Licence

[MIT](LICENSE). Bundled fonts are under the SIL Open Font License. The Shelves
wallpapers are William Morris designs in the public domain.
