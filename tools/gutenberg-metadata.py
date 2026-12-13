#!/usr/bin/env python3
"""
gutenberg-metadata.py - give Gutenberg books in Kavita a description, tidy genres,
tags and a link back to Gutenberg.

Gutenberg's EPUBs carry a title, author and long library-catalogue subject headings, but
no description. Gutenberg's own catalog record for each book (pg<N>.rdf, sitting in each
book's folder on the mirror) has a summary plus simple "bookshelf" names like "Romance" or
"Science Fiction". This copies those into Kavita through its API - the EPUB files are not
touched. Anything already edited by hand in Kavita (a "locked" field) is left alone.

Step 0 - fetch the .rdf files (small; same mirror as the books), on the Docker VM:
    cd /mnt/backups/media/gutenberg && sed -E 's#^([0-9]+)/.*#\\1/pg\\1.rdf#' .pg_files.txt > .pg_rdf.txt \\
      && rsync -a --info=progress2 --ignore-missing-args --files-from=.pg_rdf.txt \\
         aleph.gutenberg.org::gutenberg-epub /mnt/backups/media/gutenberg

Step 1 - dry run (changes nothing, shows examples):
    python3 gutenberg-metadata.py
Step 2 - try it on 20 books, check them in Kavita:
    python3 gutenberg-metadata.py --apply --limit 20
Step 3 - everything:
    python3 gutenberg-metadata.py --apply
(Signs in to Kavita as Hellishfetus64 and asks for the password; --user NAME to change.)

Safe to run again: books that already have what this would add are skipped.
"""
import argparse
import concurrent.futures as cf
import getpass
import json
import os
import re
import sys
import threading
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET

NS = {
    "rdf": "http://www.w3.org/1999/02/22-rdf-syntax-ns#",
    "dcterms": "http://purl.org/dc/terms/",
    "pgterms": "http://www.gutenberg.org/2009/pgterms/",
}
AUTO_NOTE = re.compile(r"\s*\(This is an automatically generated summary\.?\)\s*$", re.I)


# ----------------------------------------------------------------------------- Gutenberg data

def read_rdf(path):
    """Summary, bookshelves, subjects and language from a pg<N>.rdf file (or None)."""
    try:
        root = ET.parse(path).getroot()
    except (OSError, ET.ParseError):
        return None
    ebook = root.find("pgterms:ebook", NS)
    if ebook is None:
        return None
    summary = " ".join(e.text.strip() for e in ebook.findall("pgterms:marc520", NS) if e.text)
    summary = AUTO_NOTE.sub("", summary).strip()
    # Gutenberg's newer "Category: X" shelves are real genres; older shelves are often
    # reading lists ("Best Books Ever Listings", "Harvard Classics") - use those only as a fallback.
    categories, others = [], []
    for b in ebook.findall("pgterms:bookshelf", NS):
        v = b.find(".//rdf:value", NS)
        if v is None or not v.text:
            continue
        raw = v.text.strip()
        name = re.sub(r"^\s*(Category|Browsing)\s*:\s*", "", raw).strip()
        target = categories if re.match(r"^\s*(Category|Browsing)\s*:", raw) else others
        if name and name not in target:
            target.append(name)
    others = [o for o in others if not re.search(r"list|best|top \d|harvard|banned|bestseller", o, re.I)]
    shelves = categories or others
    subjects = []
    for s in ebook.findall("dcterms:subject", NS):
        v = s.find(".//rdf:value", NS)
        if v is not None and v.text:
            subjects.append(v.text.strip())
    lang = ""
    lv = ebook.find("dcterms:language//rdf:value", NS)
    if lv is not None and lv.text:
        lang = lv.text.strip()
    return {"summary": summary, "shelves": shelves, "subjects": subjects, "language": lang}


def simple_tags(subjects, limit=8):
    """'England -- Social life and customs -- Fiction' -> 'England'; dedupe; keep short ones."""
    out = []
    for s in subjects:
        first = s.split(" -- ")[0].strip().rstrip(".")
        first = re.sub(r"\s*\(.*?\)\s*$", "", first)          # drop "(Fictitious character)" etc.
        if 2 <= len(first) <= 40 and first.lower() not in (t.lower() for t in out):
            out.append(first)
        if len(out) >= limit:
            break
    return out


def published_year(summary):
    """'... is a novel published in 1813.' -> 1813 (only this exact wording, to stay safe)."""
    m = re.search(r"\bpublished in (1[0-9]{3}|20[0-2][0-9])\b", summary or "")
    return int(m.group(1)) if m else 0


def looks_like_catalog_heading(title):
    """Kavita genres imported from the EPUB are long LCSH headings like 'England -- Fiction'."""
    return " -- " in title or len(title) > 40


# ----------------------------------------------------------------------------- Kavita API

class Kavita:
    def __init__(self, base):
        self.base = base.rstrip("/")
        self.headers = {"Content-Type": "application/json", "Accept": "application/json"}

    def call(self, method, path, body=None, tries=3):
        data = json.dumps(body).encode() if body is not None else None
        for attempt in range(tries):
            req = urllib.request.Request(self.base + path, data=data, method=method, headers=self.headers)
            try:
                with urllib.request.urlopen(req, timeout=60) as r:
                    raw = r.read().decode("utf-8")
                    return json.loads(raw) if raw.strip().startswith(("{", "[")) else raw
            except urllib.error.HTTPError as e:
                if e.code in (401, 403) or attempt == tries - 1:
                    raise
            except (urllib.error.URLError, TimeoutError):
                if attempt == tries - 1:
                    raise
            time.sleep(2 * (attempt + 1))

    def use_key(self, key):
        """Kavita 0.8.9+: an API/auth key works for every call, no password needed."""
        self.headers["x-api-key"] = key
        try:
            self.call("GET", "/api/Library/libraries", tries=1)
        except urllib.error.HTTPError as e:
            sys.exit(f"Kavita didn't accept that key (HTTP {e.code}). Copy it again from Kavita: "
                     "your user icon -> Settings -> Account (API / auth key).")

    def login(self, user, password):
        try:
            r = self.call("POST", "/api/Account/login", {"username": user, "password": password}, tries=1)
        except urllib.error.HTTPError as e:
            msg = ""
            try:
                msg = e.read().decode("utf-8", "replace").strip()[:200]
            except Exception:
                pass
            sys.exit(
                f"Kavita refused the sign-in (HTTP {e.code}): {msg or 'no reason given'}\n"
                "Check the username (it must match Kavita exactly, including capitals) and password.\n"
                "Or skip the password: run with --key YOUR_KAVITA_API_KEY instead of --user."
            )
        if "Admin" not in (r.get("roles") or []):
            sys.exit("That Kavita account isn't an admin; metadata can only be edited by an admin.")
        self.headers["Authorization"] = "Bearer " + r["token"]
        if r.get("apiKey"):
            self.headers["x-api-key"] = r["apiKey"]

    def library_id(self, name):
        for lib in self.call("GET", "/api/Library/libraries"):
            if lib.get("name", "").lower() == name.lower():
                return lib["id"]
        names = ", ".join(l.get("name", "") for l in self.call("GET", "/api/Library/libraries"))
        sys.exit(f"No Kavita library called '{name}'. Libraries: {names}")

    def all_series(self, library_id):
        flt = {"id": 0, "name": "", "combination": 1, "limitTo": 0,
               "statements": [{"field": 19, "comparison": 0, "value": str(library_id)}],
               "sortOptions": {"sortField": 1, "isAscending": True}}
        out, page = [], 1
        while True:
            batch = self.call("POST", f"/api/Series/all-v2?PageNumber={page}&PageSize=1000", flt)
            out += batch
            print(f"\r  listed {len(out)} books...", end="", flush=True)
            if len(batch) < 1000:
                break
            page += 1
        print()
        return out


def ebook_number(series):
    """The Gutenberg number from the series folder (/gutenberg/1342 -> 1342)."""
    for key in ("folderPath", "lowestFolderPath"):
        parts = [p for p in re.split(r"[\\/]", series.get(key) or "") if p]
        for p in reversed(parts):
            if p.isdigit():
                return p
    return None


# ----------------------------------------------------------------------------- main

def plan_changes(meta, g, number):
    """Returns (new_meta, list of human-readable changes)."""
    changes = []
    m = dict(meta)
    if g["summary"] and not (m.get("summary") or "").strip() and not m.get("summaryLocked"):
        m["summary"] = g["summary"]
        changes.append("description")
    genres = m.get("genres") or []
    if g["shelves"] and not m.get("genresLocked") and (not genres or all(looks_like_catalog_heading(x.get("title", "")) for x in genres)):
        m["genres"] = [{"id": 0, "title": s} for s in g["shelves"][:6]]
        changes.append("genres: " + ", ".join(g["shelves"][:6]))
    tags = m.get("tags") or []
    new_tags = simple_tags(g["subjects"])
    if new_tags and not m.get("tagsLocked") and (not tags or all(looks_like_catalog_heading(x.get("title", "")) for x in tags)):
        m["tags"] = [{"id": 0, "title": t} for t in new_tags]
        changes.append("tags")
    year = published_year(g["summary"])
    if year and not m.get("releaseYear") and not m.get("releaseYearLocked"):
        m["releaseYear"] = year
        changes.append(f"year {year}")
    if g["language"] and not m.get("language") and not m.get("languageLocked"):
        m["language"] = g["language"]
        changes.append("language")
    link = f"https://www.gutenberg.org/ebooks/{number}"
    links = [x for x in (m.get("webLinks") or "").split(",") if x.strip()]
    if link not in links:
        m["webLinks"] = ",".join(links + [link])
        changes.append("link")
    return m, changes


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--kavita", default="http://localhost:5000")
    p.add_argument("--user", default="Hellishfetus64", help="a Kavita ADMIN username (password is asked for)")
    p.add_argument("--key", help="a Kavita ADMIN user's API key, instead of --user/password")
    p.add_argument("--library", default="Gutenberg")
    p.add_argument("--books", default="/mnt/backups/media/gutenberg", help="folder holding <N>/pg<N>.rdf")
    p.add_argument("--apply", action="store_true", help="write the changes (default: dry run)")
    p.add_argument("--limit", type=int, default=0, help="only process this many books")
    p.add_argument("--workers", type=int, default=3)
    args = p.parse_args()

    k = Kavita(args.kavita)
    if args.key:
        k.use_key(args.key.strip())
    elif args.user:
        k.login(args.user, os.environ.get("KAVITA_PASSWORD") or getpass.getpass(f"Kavita password for {args.user}: "))
    else:
        sys.exit("Give --user NAME (asks for the password) or --key YOUR_KAVITA_API_KEY.")
    lib = k.library_id(args.library)
    print(f"Library '{args.library}' (id {lib})")
    series = k.all_series(lib)
    if args.limit:
        series = series[: args.limit]

    stats = {"updated": 0, "nothing to add": 0, "no rdf file": 0, "no number": 0, "failed": 0}
    lock = threading.Lock()
    examples = []

    def work(s):
        number = ebook_number(s)
        if not number:
            return "no number", None
        g = read_rdf(os.path.join(args.books, number, f"pg{number}.rdf"))
        if g is None:
            return "no rdf file", None
        meta = k.call("GET", f"/api/Series/metadata?seriesId={s['id']}")
        new, changes = plan_changes(meta, g, number)
        if not changes:
            return "nothing to add", None
        if args.apply:
            k.call("POST", "/api/Series/metadata", {"seriesMetadata": new})
        return "updated", (s.get("name"), changes)

    done = 0
    with cf.ThreadPoolExecutor(max_workers=max(1, args.workers)) as pool:
        futures = [pool.submit(work, s) for s in series]
        for f in cf.as_completed(futures):
            try:
                result, ex = f.result()
            except Exception as e:  # keep going; report at the end
                result, ex = "failed", None
                with lock:
                    if stats["failed"] < 5:
                        print(f"\n  ! {e}")
            with lock:
                stats[result] += 1
                if ex and len(examples) < 8:
                    examples.append(ex)
                done += 1
                if done % 250 == 0 or done == len(series):
                    print(f"\r  {done}/{len(series)} checked", end="", flush=True)
    print("\n")
    verb = "Updated" if args.apply else "Would update"
    for name, ch in examples:
        print(f"  {verb}: {name}  ->  {'; '.join(ch)}")
    print("\n" + ", ".join(f"{v} {k}" for k, v in stats.items()))
    if stats["no rdf file"]:
        print("Books without a pg<N>.rdf file: run Step 0 (see the top of this script) first.")
    if not args.apply:
        print("\nDry run - nothing changed. Add --apply (try --limit 20 first).")


if __name__ == "__main__":
    main()
