#!/usr/bin/env python3
"""
tag-series.py - write series name + book number into EPUB files so Kavita groups them
(e.g. all Halo books under one "Halo" series, in order).

Kavita only groups books into a series when the EPUB itself says so (calibre:series +
calibre:series_index). This script finds that information - from Chaptarr where it can -
and writes it with Calibre's `ebook-meta`.

Two steps, nothing is changed until step 2:

  1) PLAN   - reads every EPUB and Chaptarr, writes a CSV you can check/edit:
       python3 tag-series.py plan --books /path/to/ebooks \
           --chaptarr http://192.168.1.141:8790 --key CHAPTARR_API_KEY

  2) APPLY  - backs up each file it will change, then writes the series info:
       python3 tag-series.py apply --books /path/to/ebooks --csv series-plan.csv

  Add --dry-run to apply to see exactly what it would do without touching anything.

Then in Kavita: Settings -> Libraries -> (your ebook library) -> Scan.

CSV columns: file, title, author, current_series, series, index, source
  source = in-file      : the EPUB already had series info (left alone)
           chaptarr-file: matched the exact file Chaptarr imported (reliable)
           chaptarr-title: matched by title/author in Chaptarr (reliable)
           lookup       : Chaptarr's online search guess - CHECK THESE
           (blank)      : nothing found; fill in by hand or leave blank (= standalone book)
"""
import argparse
import csv
import json
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.parse
import urllib.request

COLUMNS = ["file", "title", "author", "current_series", "series", "index", "source"]


# ----------------------------------------------------------------------------- helpers

def norm(s):
    """Lower-case, drop leading articles and punctuation, collapse spaces."""
    s = (s or "").lower()
    s = re.sub(r"\(.*?\)|\[.*?\]", " ", s)
    s = re.sub(r"[^a-z0-9 ]+", " ", s)
    s = re.sub(r"^(the|a|an) ", "", s.strip())
    return re.sub(r"\s+", " ", s).strip()


def title_keys(title):
    """Full title and the part before a colon (subtitles differ between sources)."""
    keys = {norm(title)}
    if ":" in (title or ""):
        keys.add(norm(title.split(":", 1)[0]))
    return {k for k in keys if k}


def read_meta(path):
    """Title, author and existing series from `ebook-meta`."""
    out = subprocess.run(["ebook-meta", path], capture_output=True, text=True, timeout=120)
    meta = {"title": "", "author": "", "series": "", "index": ""}
    for line in out.stdout.splitlines():
        if ":" not in line:
            continue
        key, val = line.split(":", 1)
        key, val = key.strip().lower(), val.strip()
        if key == "title":
            meta["title"] = val
        elif key.startswith("author"):
            meta["author"] = re.sub(r"\s*\[.*?\]\s*$", "", val)
        elif key == "series":
            m = re.match(r"(.*?)\s*#\s*([\d.]+)\s*$", val)
            if m:
                meta["series"], meta["index"] = m.group(1).strip(), m.group(2)
            else:
                meta["series"] = val
    return meta


def split_series_title(s):
    """Chaptarr's seriesTitle looks like 'Halo #1; Halo Universe #3' -> ('Halo', '1')."""
    for part in (s or "").split(";"):
        m = re.match(r"\s*(.*?)\s*#\s*([\d.]+)\s*$", part)
        if m and m.group(1):
            return m.group(1), m.group(2)
    return "", ""


class Chaptarr:
    def __init__(self, url, key):
        self.url = url.rstrip("/")
        self.key = key

    def get(self, path, **params):
        q = ("?" + urllib.parse.urlencode(params)) if params else ""
        req = urllib.request.Request(self.url + path + q, headers={"X-Api-Key": self.key, "Accept": "application/json"})
        with urllib.request.urlopen(req, timeout=60) as r:
            return json.loads(r.read().decode("utf-8"))

    def load(self):
        """Returns (by_file, by_title): maps to (series, index)."""
        by_file, by_title = {}, {}
        authors = self.get("/api/v1/author")
        print(f"Chaptarr: {len(authors)} authors")
        for a in authors:
            aid = a.get("id")
            aname = norm(a.get("authorName", ""))
            try:
                series = self.get("/api/v1/series", authorId=aid)
                books = self.get("/api/v1/book", authorId=aid)
                files = self.get("/api/v1/bookfile", authorId=aid)
            except Exception as e:  # keep going; one bad author shouldn't stop the run
                print(f"  ! author {a.get('authorName')}: {e}")
                continue
            # bookId -> (series, position); first link with a numeric position wins.
            book_series = {}
            for s in series:
                for link in sorted(s.get("links") or [], key=lambda l: l.get("seriesPosition") or 0):
                    pos = str(link.get("position") or "").strip()
                    if not re.fullmatch(r"\d+(\.\d+)?", pos):
                        continue
                    book_series.setdefault(link.get("bookId"), (s.get("title", "").strip(), pos))
            for b in books:
                if b.get("id") in book_series:
                    continue
                st, pos = split_series_title(b.get("seriesTitle"))
                if st:
                    book_series[b["id"]] = (st, pos)
            for f in files:
                hit = book_series.get(f.get("bookId"))
                if hit and f.get("path"):
                    by_file[os.path.basename(f["path"]).lower()] = hit
            for b in books:
                hit = book_series.get(b.get("id"))
                if not hit:
                    continue
                for k in title_keys(b.get("title", "")):
                    by_title[(aname, k)] = hit
                    by_title.setdefault(("", k), hit)
        print(f"Chaptarr: series info for {len(by_file)} files, {len(by_title)} title keys")
        return by_file, by_title

    def lookup(self, title, author):
        try:
            res = self.get("/api/v1/book/lookup", term=f"{title} {author}".strip())
        except Exception:
            return "", ""
        for b in res[:5]:
            if title_keys(b.get("title", "")) & title_keys(title):
                st, pos = split_series_title(b.get("seriesTitle"))
                if st:
                    return st, pos
        return "", ""


# ----------------------------------------------------------------------------- plan

def plan(args):
    epubs = []
    for root, _, files in os.walk(args.books):
        for name in files:
            if name.lower().endswith(".epub"):
                epubs.append(os.path.join(root, name))
    epubs.sort()
    print(f"Found {len(epubs)} EPUB files under {args.books}")

    by_file, by_title = ({}, {})
    ch = None
    if args.chaptarr and args.key:
        ch = Chaptarr(args.chaptarr, args.key)
        try:
            by_file, by_title = ch.load()
        except Exception as e:
            print(f"! Could not read Chaptarr ({e}). Continuing without it.")
            ch = None
    else:
        print("(No --chaptarr/--key given: only existing series info will be listed.)")

    rows = []
    for path in epubs:
        rel = os.path.relpath(path, args.books)
        m = read_meta(path)
        row = {"file": rel, "title": m["title"], "author": m["author"],
               "current_series": f"{m['series']} #{m['index']}" if m["series"] else "",
               "series": "", "index": "", "source": ""}
        if m["series"] and m["index"]:
            row.update(series=m["series"], index=m["index"], source="in-file")
        else:
            hit = by_file.get(os.path.basename(path).lower())
            src = "chaptarr-file"
            if not hit:
                a = norm(m["author"])
                for k in title_keys(m["title"]) | title_keys(os.path.splitext(os.path.basename(path))[0]):
                    hit = by_title.get((a, k)) or by_title.get(("", k))
                    if hit:
                        break
                src = "chaptarr-title"
            if not hit and ch and args.lookup:
                st, pos = ch.lookup(m["title"], m["author"])
                if st:
                    hit, src = (st, pos), "lookup"
                time.sleep(0.5)  # be gentle with Chaptarr's metadata server
            if hit:
                row.update(series=hit[0], index=hit[1], source=src)
        rows.append(row)

    with open(args.csv, "w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=COLUMNS)
        w.writeheader()
        w.writerows(rows)

    counts = {}
    for r in rows:
        counts[r["source"] or "nothing found"] = counts.get(r["source"] or "nothing found", 0) + 1
    print("\nPLAN (nothing has been changed):")
    for r in rows:
        tag = f"{r['series']} #{r['index']}" if r["series"] else "-"
        print(f"  [{(r['source'] or 'none'):14}] {tag:35.35} {r['file']}")
    print("\nSummary: " + ", ".join(f"{v} {k}" for k, v in sorted(counts.items())))
    print(f"\nWrote {args.csv}. Check it (fix or blank out anything wrong, especially 'lookup' rows),")
    print(f"then run:  python3 {sys.argv[0]} apply --books {args.books} --csv {args.csv} --dry-run")


# ----------------------------------------------------------------------------- apply

def apply(args):
    with open(args.csv, newline="", encoding="utf-8") as f:
        rows = list(csv.DictReader(f))
    todo = [r for r in rows if r.get("series", "").strip() and r.get("index", "").strip() and r.get("source") != "in-file"]
    print(f"{len(todo)} files to update ({len(rows) - len(todo)} unchanged).")
    stamp = time.strftime("%Y%m%d-%H%M%S")
    backup_root = args.backup or os.path.join(os.path.dirname(os.path.abspath(args.books.rstrip('/'))), f"epub-backup-{stamp}")
    ok = failed = 0
    for r in todo:
        path = os.path.join(args.books, r["file"])
        series, index = r["series"].strip(), r["index"].strip()
        if not re.fullmatch(r"\d+(\.\d+)?", index):
            print(f"  ! skip (index '{index}' is not a number): {r['file']}")
            failed += 1
            continue
        if not os.path.isfile(path):
            print(f"  ! skip (file missing): {r['file']}")
            failed += 1
            continue
        if args.dry_run:
            print(f"  would set  {series} #{index}  on  {r['file']}")
            continue
        backup = os.path.join(backup_root, r["file"])
        os.makedirs(os.path.dirname(backup), exist_ok=True)
        shutil.copy2(path, backup)
        st = os.stat(path)
        res = subprocess.run(["ebook-meta", path, "--series", series, "--index", index],
                             capture_output=True, text=True, timeout=300)
        # Keep the original owner/permissions if ebook-meta replaced the file.
        try:
            os.chown(path, st.st_uid, st.st_gid)
            os.chmod(path, st.st_mode & 0o7777)
        except PermissionError:
            pass
        check = read_meta(path)
        if res.returncode == 0 and check["series"] == series:
            ok += 1
            print(f"  ok   {series} #{index}  {r['file']}")
        else:
            failed += 1
            print(f"  FAIL {r['file']}: {res.stderr.strip()[:200]}  (original kept in backup)")
    if args.dry_run:
        print("\nDry run: nothing changed. Run again without --dry-run to apply.")
    else:
        print(f"\nDone: {ok} updated, {failed} failed. Backups of the originals: {backup_root}")
        print("Now rescan the library in Kavita (Settings -> Libraries -> Scan).")


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)
    pp = sub.add_parser("plan")
    pp.add_argument("--books", required=True, help="folder holding the EPUBs (the host path Kavita reads)")
    pp.add_argument("--chaptarr", help="e.g. http://192.168.1.141:8790")
    pp.add_argument("--key", help="Chaptarr API key (Settings -> General)")
    pp.add_argument("--csv", default="series-plan.csv")
    pp.add_argument("--no-lookup", dest="lookup", action="store_false", help="don't ask Chaptarr's online search for unmatched books")
    pa = sub.add_parser("apply")
    pa.add_argument("--books", required=True)
    pa.add_argument("--csv", default="series-plan.csv")
    pa.add_argument("--backup", help="where to copy originals (default: epub-backup-<time> next to the books folder)")
    pa.add_argument("--dry-run", action="store_true")
    args = p.parse_args()
    if shutil.which("ebook-meta") is None:
        sys.exit("ebook-meta not found. Install Calibre first (sudo apt install calibre).")
    if not os.path.isdir(args.books):
        sys.exit(f"Not a folder: {args.books}")
    plan(args) if args.cmd == "plan" else apply(args)


if __name__ == "__main__":
    main()
