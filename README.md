# Home Library

A simple Android reader for the ebooks on my Kavita server (LAN / Tailscale only).
Big text, big buttons, no ads. Made for someone who finds normal reader apps cluttered.

## What it does
- **My Books**: books saved on the phone, newest-read first, with % read. Works offline.
- **Find Books**: browse or search the Kavita ebook libraries (EPUB and PDF only), tap a
  book, then **Download to phone**.
- **Reader**: tap the right side of the page to go forward, the left side to go back, the
  middle for the menu (text size, Day/Sepia/Night, plain font, contents). Swiping also works.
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
