#!/usr/bin/env python3
"""
convert-ebooks.py - make every ebook readable in Kavita (and so in Home Library).

Kavita only understands EPUB, PDF and comic archives. This finds books in other
formats and converts them next to the original, which is never touched:

    MOBI, AZW, AZW3, AZW4, KF8, PRC, PDB, LIT, LRF, FB2, FBZ, RTF, DOC, DOCX, ODT,
    TXT, CHM, SNB, TCR, PML  ->  EPUB   (Calibre's ebook-convert)
    DJVU                     ->  PDF    (ddjvu, from the djvulibre-bin package, if installed)

A book is skipped if an EPUB/PDF with the same name already sits next to it.
Books that fail (usually Amazon DRM) are remembered in .convert-failed.txt in the
library folder and not retried, so a cron job doesn't keep hammering them.

Usage (on the Docker VM, where the books live):
    python3 convert-ebooks.py /mnt/backups/media/ebooks            # dry run: list only
    python3 convert-ebooks.py /mnt/backups/media/ebooks --apply    # convert
Then rescan the library in Kavita (or let its folder watching pick it up).
"""
import argparse
import os
import shutil
import subprocess
import sys
import time

TO_EPUB = {
    ".mobi", ".azw", ".azw3", ".azw4", ".kf8", ".prc", ".pdb", ".lit", ".lrf",
    ".fb2", ".fbz", ".rtf", ".doc", ".docx", ".odt", ".txt", ".chm", ".snb", ".tcr", ".pml",
}
TO_PDF = {".djvu", ".djv"}
FAILED_LIST = ".convert-failed.txt"
# Calibre leaves these behind / they're not books.
SKIP_NAMES = {"readme.txt", "license.txt", "metadata.opf", "desktop.ini"}


def ext_of(name):
    n = name.lower()
    if n.endswith(".fb2.zip"):
        return ".fbz"
    return os.path.splitext(n)[1]


def stem_of(path):
    base = os.path.basename(path)
    if base.lower().endswith(".fb2.zip"):
        return base[:-8]
    return os.path.splitext(base)[0]


def already_readable(path):
    folder, stem = os.path.dirname(path), stem_of(path).lower()
    for other in os.listdir(folder):
        o = other.lower()
        if (o.endswith(".epub") or o.endswith(".pdf")) and os.path.splitext(o)[0] == stem:
            return True
    return False


def keep_owner(src, dst):
    """Give the new file the same owner/permissions as the original (works when run with sudo)."""
    try:
        st = os.stat(src)
        os.chown(dst, st.st_uid, st.st_gid)
        os.chmod(dst, st.st_mode & 0o666 | 0o644)
    except PermissionError:
        pass


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("library", help="folder holding the books (e.g. /mnt/backups/media/ebooks)")
    p.add_argument("--apply", action="store_true", help="actually convert (default is a dry run)")
    p.add_argument("--retry-failed", action="store_true", help="try books that failed before again")
    p.add_argument("--timeout", type=int, default=900, help="seconds allowed per book (default 900)")
    args = p.parse_args()

    if not os.path.isdir(args.library):
        sys.exit(f"Not a folder: {args.library}")
    have_calibre = shutil.which("ebook-convert") is not None
    have_ddjvu = shutil.which("ddjvu") is not None
    if not have_calibre:
        sys.exit("ebook-convert not found. Install Calibre first: sudo apt install calibre")

    failed_path = os.path.join(args.library, FAILED_LIST)
    failed = set()
    if os.path.exists(failed_path) and not args.retry_failed:
        with open(failed_path, encoding="utf-8") as f:
            failed = {line.strip() for line in f if line.strip()}

    todo, skipped_failed, no_tool = [], 0, 0
    for root, dirs, files in os.walk(args.library):
        dirs[:] = [d for d in dirs if not d.startswith(".")]
        for name in sorted(files):
            if name.lower() in SKIP_NAMES or name.startswith("."):
                continue
            e = ext_of(name)
            if e not in TO_EPUB and e not in TO_PDF:
                continue
            path = os.path.join(root, name)
            rel = os.path.relpath(path, args.library)
            if already_readable(path):
                continue
            if rel in failed:
                skipped_failed += 1
                continue
            if e in TO_PDF and not have_ddjvu:
                no_tool += 1
                continue
            todo.append((path, rel, e))

    print(f"{len(todo)} books to convert" + (" (dry run - nothing will change)" if not args.apply else ""))
    if skipped_failed:
        print(f"{skipped_failed} skipped because they failed before (see {FAILED_LIST}; --retry-failed to try again)")
    if no_tool:
        print(f"{no_tool} DJVU files skipped: install djvulibre-bin for those (sudo apt install djvulibre-bin)")

    ok = bad = 0
    for path, rel, e in todo:
        out = os.path.join(os.path.dirname(path), stem_of(path) + (".pdf" if e in TO_PDF else ".epub"))
        if not args.apply:
            print(f"  would convert  {rel}")
            continue
        tmp = out + ".part" + (".pdf" if e in TO_PDF else ".epub")
        start = time.time()
        if e in TO_PDF:
            cmd = ["ddjvu", "-format=pdf", path, tmp]
        else:
            cmd = ["ebook-convert", path, tmp]
        try:
            res = subprocess.run(cmd, capture_output=True, text=True, timeout=args.timeout)
            success = res.returncode == 0 and os.path.exists(tmp) and os.path.getsize(tmp) > 0
            err = (res.stderr or res.stdout or "").strip().splitlines()[-1:] if not success else []
        except subprocess.TimeoutExpired:
            success, err = False, ["timed out"]
        if success:
            os.replace(tmp, out)
            keep_owner(path, out)
            ok += 1
            print(f"  ok   ({time.time() - start:.0f}s)  {rel}")
        else:
            if os.path.exists(tmp):
                os.remove(tmp)
            bad += 1
            reason = err[0] if err else "unknown error"
            if "drm" in reason.lower():
                reason = "DRM-protected (can't be converted)"
            print(f"  FAIL {rel}: {reason[:160]}")
            with open(failed_path, "a", encoding="utf-8") as f:
                f.write(rel + "\n")

    if args.apply:
        print(f"\nDone: {ok} converted, {bad} failed. Originals untouched.")
        if ok:
            print("Rescan the library in Kavita to see them (Settings -> Libraries -> Scan).")
    elif todo:
        print("\nRun again with --apply to convert.")


if __name__ == "__main__":
    main()
