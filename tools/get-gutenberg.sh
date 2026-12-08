#!/usr/bin/env bash
# get-gutenberg.sh - download Project Gutenberg's books as EPUB into a folder Kavita reads.
#
# Uses Gutenberg's own catalog to pick one EPUB per book (EPUB3 with images) in the chosen
# language, then fetches them with rsync from Gutenberg's official mirror - the method
# Gutenberg asks bulk downloaders to use. Safe to re-run: only new/changed books download.
#
#   ./get-gutenberg.sh /mnt/backups/media/gutenberg                    # English, CHECK SIZE ONLY
#   ./get-gutenberg.sh /mnt/backups/media/gutenberg en --small          # size check, text-only EPUBs
#   ./get-gutenberg.sh /mnt/backups/media/gutenberg en --small --go     # download text-only
#   ./get-gutenberg.sh /mnt/backups/media/gutenberg en --go             # download with pictures
#   (use "all" instead of "en" for every language)
#
# With pictures:  pg<N>-images-3.epub  (illustrated books can be 20+ MB each)
# --small:        pg<N>.epub           (text only, usually well under 1 MB)
#
# Layout: DEST/<book number>/<file>  (Kavita reads the title/author from inside each
# EPUB, so the folder names don't matter).
set -euo pipefail

DEST="${1:?usage: $0 DEST [LANG|all] [--small] [--go]}"
LANG_CODE="${2:-en}"
GO=""; SMALL=""
for a in "${@:3}"; do
  case "$a" in
    --go) GO="--go" ;;
    --small) SMALL=1 ;;
    *) echo "unknown option: $a"; exit 1 ;;
  esac
done
MIRROR="aleph.gutenberg.org::gutenberg-epub"

command -v rsync >/dev/null || { echo "rsync is missing: sudo apt install rsync"; exit 1; }
command -v python3 >/dev/null || { echo "python3 is missing"; exit 1; }
mkdir -p "$DEST"
cd "$DEST"

echo "Fetching Gutenberg's catalog..."
# Download to a temp file so a failed download never destroys the catalog from last time.
if curl -fsSL --retry 3 --retry-delay 20 -o .pg_catalog.csv.new https://www.gutenberg.org/cache/epub/feeds/pg_catalog.csv; then
  mv .pg_catalog.csv.new .pg_catalog.csv
else
  rm -f .pg_catalog.csv.new
  if [ -s .pg_catalog.csv ]; then
    echo "Gutenberg's website didn't answer; using the catalog saved last time."
  else
    echo "Couldn't download Gutenberg's catalog and there's no saved copy. Try again later."
    exit 1
  fi
fi

python3 - "$LANG_CODE" "${SMALL:-0}" > .pg_files.txt <<'PY'
import csv, sys
lang = sys.argv[1]
small = sys.argv[2] == "1"
csv.field_size_limit(10_000_000)
n = 0
with open(".pg_catalog.csv", encoding="utf-8", newline="") as f:
    for r in csv.DictReader(f):
        if (r.get("Type") or "").strip() != "Text":
            continue                      # skip audio books, images, data sets
        langs = [l.strip() for l in (r.get("Language") or "").split(";")]
        if lang != "all" and lang not in langs:
            continue
        num = (r.get("Text#") or "").strip()
        if num.isdigit():
            print(f"{num}/pg{num}.epub" if small else f"{num}/pg{num}-images-3.epub")
            n += 1
print(f"{n} books selected", file=sys.stderr)
PY

if [ "$GO" != "--go" ]; then
  echo
  echo "SIZE CHECK ONLY (nothing downloaded). This asks the mirror how big the download is;"
  echo "it can take several minutes. Look for 'Total transferred file size' below."
  rsync -a --dry-run --stats --ignore-missing-args --files-from=.pg_files.txt "$MIRROR" "$DEST" | tail -n 20
  echo
  echo "Free space here:"; df -h "$DEST" | tail -n 1
  echo
  echo "If that fits, run again with --go at the end to download."
  exit 0
fi

echo "Downloading (this takes hours the first time; re-running later only fetches new books)..."
# nice/ionice keep the Docker VM responsive while it runs.
nice -n 10 ionice -c3 rsync -a --info=progress2 --ignore-missing-args --files-from=.pg_files.txt "$MIRROR" "$DEST"
echo
echo "Done. Books: $(find "$DEST" -name '*.epub' | wc -l)   Size: $(du -sh "$DEST" | cut -f1)"
echo "Now scan the Gutenberg library in Kavita."
