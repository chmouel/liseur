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
    <source media="(prefers-color-scheme: dark)" srcset="docs/banner-dark.png">
    <img src="docs/banner-light.png" alt="A woman reading on a couch under a lamp" width="640">
  </picture>
</p>

An open-source ebook reader for Android, and a client for [calibre-web](https://github.com/janeczku/calibre-web), [Komga](https://komga.org), [BookOrbit](https://bookorbit.app), [liseur-sync](https://github.com/chmouel/liseur-sync) and any [OPDS](https://specs.opds.io/opds-1.2) catalog: EPUBs on your phone or in sync with book server.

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

- EPUBs on your phone, or from calibre-web, Komga, BookOrbit, liseur-sync and any OPDS catalog, with positions synced to the sentence.
- Reading companion, vocabulary builder with spaced repetition, dictionary, translation and read aloud.
- No ads, no account, no trackers in the F-Droid and GitHub builds.

<table>
  <tr>
    <td width="33%"><img src="docs/screenshots/30-home-dark.png" alt="Home: the book you are reading, your shelves and a quote from your reading"></td>
    <td width="33%"><img src="docs/screenshots/01-library.png" alt="Library: books in the default cover grid"></td>
    <td width="33%"><img src="docs/screenshots/32-reading-light.png" alt="Reading, light theme"></td>
  </tr>
  <tr>
    <td align="center"><sub>Home: pick up where you left off.</sub></td>
    <td align="center"><sub>Library: your books, in the default grid.</sub></td>
    <td align="center"><sub>Distraction-free page, in light or dark.</sub></td>
  </tr>
  <tr>
    <td width="33%"><img src="docs/screenshots/24-read-aloud.png" alt="Read aloud"></td>
    <td width="33%"><img src="docs/screenshots/25-companion-profile.png" alt="Reading companion character profile with source passages"></td>
    <td width="33%"><img src="docs/screenshots/26-codex-relationships.png" alt="Companion map of character relationships across chapters"></td>
  </tr>
  <tr>
    <td align="center"><sub>Read aloud with device voices or your own server.</sub></td>
    <td align="center"><sub>Character profiles grounded in earlier passages.</sub></td>
    <td align="center"><sub>Which characters appear together, chapter by chapter.</sub></td>
  </tr>
</table>

<sub><a href="docs/SCREENSHOTS.md">More screenshots</a></sub>

## About Liseur

Liseur reads EPUBs in open typefaces or the publisher's own, with light and
dark themes and warm low-light ones. Fonts, margins, spacing, brightness and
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
passages before your selection. Without a server the index of people, places and
groups still runs on your phone; the answers need a server you configure.

The library is one shelf: local folders, [calibre-web](https://github.com/janeczku/calibre-web),
[Komga](https://komga.org), [BookOrbit](https://bookorbit.app), [liseur-sync](https://chmouel.github.io/liseur-sync/)
or any [OPDS](https://specs.opds.io/opds-1.2) catalog. Series stack with
reading order, progress and missing volumes, and positions sync through those
servers, most of them to the exact sentence. A Custom connection can be a
catalog, a sync server or both. An empty library offers free catalogs (Project
Gutenberg, textos.info, ManyBooks, Gallica), no account needed. Two widgets show
the current cover or a shelf of your covers.

Liseur has no ads and no account. The F-Droid and GitHub builds carry no
trackers or analytics; the Play build reports feature use under an anonymous
install ID plus crash reports, off-able in Settings > Advanced. See the
[privacy policy](https://chmouel.github.io/liseur/PRIVACY).

## Related Projects

- [liseur-sync](https://chmouel.github.io/liseur-sync/): lightweight self-hosted library and sync server. Watched folders, browse, download, positions and reading stats. Closest to a Kindle that just works.
- ~[liseur-desktop](https://github.com/chmouel/liseur-desktop): Desktop version of Liseur (abandoned).~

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
    <img src="docs/video-thumbnail.jpg" alt="Liseur: free and open source, no ads, no account. Watch the video on YouTube" width="640">
  </a>
  <br>
  <sub><a href="https://www.youtube.com/watch?v=csXAmDJxxok">Watch the 30-second tour on YouTube</a></sub>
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
