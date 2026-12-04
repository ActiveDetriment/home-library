# Home Library

A simple Android reader for the ebooks on my Kavita server (LAN / Tailscale only).
Big text, big buttons, no ads. Made for someone who finds normal reader apps cluttered.

## What it does
Bottom tabs:
- **My Books**: books saved on the phone, newest-read first, with % read. Works offline.
- **Find**: search, sort (A–Z / Newest / My top rated), filter by library, browse Genres and
  Collections. EPUB and PDF only.
- **Favorites**: Kavita's "Want to Read" list (same list as the website).
- **History**: everything you've started, most recent first, from Kavita (so it includes
  reading done on the website). Offline it shows books opened on this phone.

Book page: cover, author (tap for their other books), your star rating (tap to rate) plus
the average from other users, Favorites button, % read, year, reading time, word count, age
rating, genres (tap to browse), description, "More in this series", "More by this author".
**Read now** reads online (a temporary copy, kept for the last 5 books); **Download to
phone** keeps it in My Books. An online book can be kept from inside the reader.

Sync: reading position goes to Kavita whenever the chapter changes and when you leave the
reader. If you're offline it's queued and sent the next time the app opens. When you open a
book, if Kavita has a newer position (from the website or another device) the reader jumps to
it and says so.
- **Reader**: two modes, set in Settings or the reader menu: *Turn pages* (tap right =
  next, left = back, middle = menu, optional swipe) or *Scroll up and down* (like a web page,
  with Next/Previous chapter buttons). Big Back / Menu / Next buttons at the bottom (on by
  default). Text size, fonts, colours, spacing, margins, brightness, bookmarks. A first-time
  guide shows where to tap; a welcome tour runs after first sign-in (both re-showable).
  It remembers your place, and when you leave the reader it sends your progress back to
  Kavita, so the web reader stays in step.
- PDFs: same tap zones, plus pinch or double-tap to zoom and a page slider.

## Server requirements
- Kavita 0.8.9+ (tested against the 0.9.1 API).
- The Kavita user needs the **Download** role (Kavita → Settings → Users → edit user).

## Build
GitHub Actions builds a signed APK on every push to `main` (artifact `HomeLibrary-apk`).
Signing key secrets: `KEYSTORE_B64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
Keep the same key, otherwise Android refuses to install an update over the old app.

Local build: Android Studio → open the folder, or `gradle assembleRelease` with an Android SDK.

## Layout
- `data/KavitaApi.kt`: Kavita REST calls (login, all-v2 series filter, volumes, download, progress)
- `data/LocalLibrary.kt`: downloaded books, covers, index (books.json), download jobs
- `reader/Epub.kt`: EPUB unzip + OPF/nav/NCX parsing (unit tested)
- `reader/EpubReader.kt` + `assets/reader.js`: WebView reader; CSS columns make the pages
- `reader/PdfReader.kt`: Android PdfRenderer
