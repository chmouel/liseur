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

Liseur is an open-source ebook reader and audiobook player for Android. Read a book, listen to it, or do both with the text highlighted as the narrator goes, and switch whenever you like without losing your place.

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

- Audiobooks, built into the EPUB or paired through liseur-sync, streamed or downloaded.
- Books from your phone, calibre-web, Komga, BookOrbit, liseur-sync or any OPDS catalog, with your place synced down to the sentence.
- A reading companion, dictionary, vocabulary flashcards, translation and read aloud.
- Focus Reading, one sentence at a time.
- Google Drive sync and Hardcover on the Play build.
- No ads and no account.

<table>
  <tr>
    <td width="33%"><img src="docs/screenshots/33-audiobook-player.png" alt="Treasure Island in the full-screen player at 1.25× speed"></td>
    <td width="33%"><img src="docs/screenshots/34-read-along.png" alt="A passage highlighted in time with the audiobook above the playback controls"></td>
    <td width="33%"><img src="docs/screenshots/35-audiobook-home.png" alt="Home with Continue and Listen buttons and the Audiobooks shelf"></td>
  </tr>
  <tr>
    <td align="center"><sub>Listening.</sub></td>
    <td align="center"><sub>Reading along.</sub></td>
    <td align="center"><sub>Home, ready to read or listen.</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/01-library.png" alt="Library with book covers and reading progress"></td>
    <td><img src="docs/screenshots/36-mini-player.png" alt="Treasure Island in the light theme with the mini-player below the text"></td>
    <td><img src="docs/screenshots/25-companion-profile.png" alt="Reading companion character profile with source passages"></td>
  </tr>
  <tr>
    <td align="center"><sub>Your library.</sub></td>
    <td align="center"><sub>The player tucked under the text.</sub></td>
    <td align="center"><sub>A character profile from the companion.</sub></td>
  </tr>
</table>

<sub><a href="docs/SCREENSHOTS.md">More screenshots</a></sub>

## About Liseur

Pick your font, theme, margins and spacing, for one book or the whole
library. Highlight, take notes and look up words without leaving the page,
and footnotes open right where you are. When a book isn't in your language,
translate a passage or the whole page. With liseur-sync and [Liseur Narrate](https://github.com/chmouel/liseur-narrate),
you can translate a book and switch languages in one multi-rendition EPUB 3 file.

Liseur is also an audiobook player. Some EPUBs come with the narration
built in, and liseur-sync can pair a book with its audiobook. Listen with
the screen off, or read along while the text lights up as it's spoken. The
player has speed control and a sleep timer, can recap the chapter so far if
you lost the thread, and lets you bookmark what was just said.

Words you look up can go into a list with the sentence they came from, and
Liseur quizzes you on them later or sends them to Anki. The reading
companion answers questions like "who is this again?" using only what
you've already read, so it won't spoil anything.

Your books can live on the phone, on [calibre-web](https://github.com/janeczku/calibre-web),
[Komga](https://komga.org), [BookOrbit](https://bookorbit.app), [liseur-sync](https://chmouel.github.io/liseur-sync/)
or any [OPDS](https://specs.opds.io/opds-1.2) catalog, and your place
follows you between devices. Move your books to a memory card and Liseur
can match them to their old entries, so your place and highlights come
with them. Starting from nothing? Try a sample ebook or
audiobook in your language, or browse free catalogs like Project Gutenberg. The [Google Play](https://play.google.com/store/apps/details?id=com.chmouel.liseur)
build can also sync through Google Drive and log your reading on
[Hardcover](https://hardcover.app/).

No ads and no accounts. The Google Play build sends usage and crash reports
unless you turn them off in Settings; the F-Droid and GitHub builds only
send a crash report when you ask them to. The
[privacy policy](https://chmouel.github.io/liseur/PRIVACY) has the details.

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
