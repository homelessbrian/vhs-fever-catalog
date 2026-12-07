#!/usr/bin/env python3
"""Find DVD rips on the Internet Archive for the VIDEO FEVER catalog.

There is no single "dvd vault" collection, so the sweep runs one search per
source and keeps a separate known-list per source, so each source's yield
stays countable. Every new item gets a quick first guess (format and kind)
from its title and tags, and a small sample per source gets its file list
checked against the Archive metadata API for the signs of a real DVD rip
(VIDEO_TS folder, .vob/.iso files, "dvdrip" in a file name, a full-length
runtime). Nothing is downloaded and nothing is added to the catalog: the
lists are kept on their own so a person decides when to bring a batch in.

The sweep works in slices: each run reads at most --max-pages pages per
source, first catching up with anything new at the top of the list, then
walking on through history from where the last run stopped
(data/dvd/slice-progress.json). Only the items a run found new are written
to dvd-new-items.jsonl, so the model, match and sound steps that follow
work on the slice, not the whole history. A run that fails commits nothing,
so the next run retries the same slice.
"""
from __future__ import annotations

import argparse
import json
import sys
import time
import urllib.parse
import urllib.request
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Callable

sys.path.insert(0, str(Path(__file__).resolve().parent))
import auto_sort  # noqa: E402
import discover_new_items as dni  # noqa: E402

UA = dni.UA
METADATA = "https://archive.org/metadata/"

# (key, Archive search query, what it is in plain words)
SOURCES: list[tuple[str, str, str]] = [
    ("feature_films", "collection:feature_films AND mediatype:movies",
     "Feature Films collection"),
    ("opensource_movies", "collection:opensource_movies AND mediatype:movies",
     "Open Source Movies collection"),
    ("dvd", "collection:dvd AND mediatype:movies", "DVD collection"),
    ("dvdtray", "collection:dvdtray AND mediatype:movies", "DVD Tray collection"),
    ("title_dvd", 'mediatype:movies AND title:dvd',
     "movies with dvd in the title"),
    ("dvdrip_text", 'mediatype:movies AND "dvdrip"',
     "movies mentioning dvdrip in their text"),
]

SOURCE_KEYS = [key for key, _q, _d in SOURCES]
SOURCE_QUERIES = {key: q for key, q, _d in SOURCES}


def dvd_first_guess(doc: dict[str, Any]) -> dict[str, Any]:
    """Format/kind guess that prefers DVD when the item says DVD anywhere.

    Reuses the VHS sweep's first guess (and through it auto_sort's helpers)
    for everything else, so a DVD rip of a TV recording or a trailer is
    still called that.
    """
    guess = dni.first_guess(doc)
    title = str(doc.get("title") or "")
    text = " ".join([title] + dni.as_list(doc.get("subject")))
    words = auto_sort.norm_words(text)
    dvd_here = any(rx.search(words) for rx, f, _s in auto_sort.RIP_TAGS if f == "DVD")
    if dvd_here:
        guess["format_guess"] = "DVD"
    return guess


def parse_runtime(value: Any) -> float | None:
    """Archive runtime to minutes. Accepts "1:32:00", "92:00" or seconds."""
    if value is None:
        return None
    if isinstance(value, (int, float)):
        seconds = float(value)
        return round(seconds / 60, 1) if seconds >= 600 else round(seconds, 1)
    text = str(value).strip()
    if not text:
        return None
    if ":" in text:
        parts = [float(p) for p in text.split(":")]
        seconds = 0.0
        for p in parts:
            seconds = seconds * 60 + p
        return round(seconds / 60, 1)
    try:
        seconds = float(text)
    except ValueError:
        return None
    return round(seconds / 60, 1) if seconds >= 600 else round(seconds, 1)


def dvd_signals(metadata: dict[str, Any]) -> dict[str, Any]:
    """File-check signals for one item's Archive metadata (no downloading).

    ``metadata`` is the JSON from https://archive.org/metadata/<identifier>:
    a "files" list (each with a "name") and a "metadata" dict that sometimes
    carries a runtime. The strong signs of a real DVD rip are a VIDEO_TS
    folder, .vob or .iso files, a zip holding a disc image, or "dvdrip" in a
    file name; a full-length runtime backs that up but on its own only says
    the file is long.
    """
    files = metadata.get("files") or []
    names = [str(f.get("name") or "") for f in files if isinstance(f, dict)]
    lower = [n.lower() for n in names]
    has_video_ts = any(n.startswith("video_ts/") or n == "video_ts" for n in lower)
    has_vob = any(n.endswith(".vob") for n in lower)
    has_iso = any(n.endswith(".iso") for n in lower)
    # Disc images are often zipped ("The_Actress_REG4ISO.zip", 4.4 GB): the
    # zip's name is the only sign without downloading it.
    has_dvd_zip = any(n.endswith(".zip") and ("iso" in n or "dvd" in n or "video_ts" in n)
                      for n in lower)
    dvdrip_in_filename = any("dvdrip" in n for n in lower)
    meta = metadata.get("metadata") or {}
    runtime = parse_runtime(meta.get("runtime")) if isinstance(meta, dict) else None
    full_length = runtime is not None and 40 <= runtime <= 300
    strong = has_video_ts or has_vob or has_iso or has_dvd_zip or dvdrip_in_filename
    return {
        "has_video_ts": has_video_ts, "has_vob": has_vob, "has_iso": has_iso,
        "has_dvd_zip": has_dvd_zip,
        "dvdrip_in_filename": dvdrip_in_filename, "runtime_minutes": runtime,
        "full_length": full_length, "looks_like_dvd": bool(strong),
        "file_count": len(names),
    }


def fetch_metadata(identifier: str) -> dict[str, Any]:
    url = METADATA + urllib.parse.quote(identifier)
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    for attempt in range(3):
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                return json.load(r)
        except Exception:  # noqa: BLE001
            time.sleep(3 * (attempt + 1))
    raise RuntimeError(f"Archive metadata failed for {identifier}")


def load_known(path: Path) -> dict[str, dict[str, Any]]:
    known: dict[str, dict[str, Any]] = {}
    if path.is_file():
        for line in path.read_text(encoding="utf-8").splitlines():
            if line.strip():
                row = json.loads(line)
                known[row["identifier"]] = row
    return known


PROGRESS_FILE = "slice-progress.json"
# Where the history walk has got to, per source: the next newest-first page
# to read, and whether the walk has reached the end of the source. A run
# never re-lists pages it has already walked, and a run that fails or runs
# out of time commits nothing, so the next run retries the same slice.
# Once a source is walked to the end, later runs only check the top of the
# list for things added since (catch-up mode).


def load_progress(path: Path) -> dict[str, dict[str, Any]]:
    if not path.is_file():
        return {}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except Exception:  # noqa: BLE001 - a damaged progress file just restarts the walk
        return {}
    if not isinstance(data, dict) or not isinstance(data.get("sources"), dict):
        return {}
    return data["sources"]


def save_progress(path: Path, progress: dict[str, dict[str, Any]]) -> None:
    path.write_text(json.dumps({"version": 1, "sources": progress}, indent=2, sort_keys=True) + "\n",
                    encoding="utf-8")


def run(a: argparse.Namespace,
        fetch_page: Callable[[str, int, int], list[dict[str, Any]]] = dni.fetch_page,
        scrape_all: Callable[[str, list[str]], list[dict[str, Any]]] = dni.scrape_all,
        fetch_meta: Callable[[str], dict[str, Any]] = fetch_metadata) -> dict[str, Any]:
    out = Path(a.output_dir)
    known_dir = out / "known"
    known_dir.mkdir(parents=True, exist_ok=True)
    progress = load_progress(out / PROGRESS_FILE)
    now = datetime.now(timezone.utc).isoformat(timespec="seconds")
    chosen = [s for s in SOURCES if s[0] in a.sources]
    per_source: dict[str, dict[str, Any]] = {}
    combined: dict[str, dict[str, Any]] = {}
    new_rows: list[dict[str, Any]] = []

    for key, query, _desc in chosen:
        known = load_known(known_dir / f"{key}.jsonl")
        first_run = not known
        state = progress.get(key) or {}
        next_page = int(state.get("next_page", 1) or 1)
        done = bool(state.get("done", False))
        added, pages, stopped = 0, 0, "page limit reached"
        added_idents: list[str] = []

        def take(docs: list[dict[str, Any]]) -> int:
            fresh = 0
            for d in docs:
                ident = d.get("identifier")
                if not ident or ident in known:
                    continue
                fresh += 1
                known[ident] = {
                    "identifier": ident, "title": d.get("title"), "added_to_archive": d.get("addeddate"),
                    "first_seen": now, "source": key, "collections": dni.as_list(d.get("collection")),
                    "size_bytes": d.get("item_size"), "files": d.get("num_files"),
                    "url": f"https://archive.org/details/{ident}", **dvd_first_guess(d),
                }
                added_idents.append(ident)
            return fresh

        if a.full:
            docs = scrape_all(query, [f for f in dni.FIELDS if f != "num_files"])
            added += take(docs)
            pages += 1
            stopped = "listed the whole source"
            # A full listing covers the source end to end: the walk is done.
            done = True
            next_page = 1
        else:
            # 1. Catch up with anything new at the top (newest first), so
            #    fresh arrivals are never left waiting behind the walk.
            # 2. Walk on through history from where the last run stopped.
            # Each has its own page budget, so the catch-up check never eats
            # the walk's slice.
            catchup_pages = 0
            catchup_stopped = "page limit reached"
            for page in range(1, a.max_pages + 1):
                docs = fetch_page(query, page, a.rows)
                catchup_pages += 1
                pages += 1
                if not docs:
                    catchup_stopped = "no more results"
                    break
                fresh = take(docs)
                added += fresh
                if fresh == 0 and not first_run:
                    catchup_stopped = "caught up with items seen before"
                    break
                time.sleep(a.delay)
            if catchup_pages:
                # The walk resumes below the newest pages just read.
                next_page = max(next_page, catchup_pages + 1)
            walk_pages = 0
            if not done:
                page = next_page
                while walk_pages < a.max_pages:
                    docs = fetch_page(query, page, a.rows)
                    walk_pages += 1
                    pages += 1
                    if not docs:
                        stopped = "source fully listed"
                        done = True
                        next_page = 1
                        break
                    fresh = take(docs)
                    added += fresh
                    time.sleep(a.delay)
                    page += 1
                if not done:
                    next_page = page
                    stopped = "page limit reached"
            else:
                stopped = catchup_stopped
        progress[key] = {"next_page": next_page, "done": done}

        rows = sorted(known.values(), key=lambda r: str(r.get("added_to_archive") or ""), reverse=True)
        with (known_dir / f"{key}.jsonl").open("w", encoding="utf-8") as fh:
            for r in rows:
                fh.write(json.dumps(r, ensure_ascii=False, sort_keys=True) + "\n")
        for r in rows:
            combined.setdefault(r["identifier"], r)
            if key not in combined[r["identifier"]].get("sources", []):
                combined[r["identifier"]].setdefault("sources", []).append(key)

        # File-check sample: a few newest candidates, metadata only, no downloads.
        sampled: list[dict[str, Any]] = []
        if a.sample > 0:
            for r in rows[:a.sample]:
                try:
                    signals = dvd_signals(fetch_meta(r["identifier"]))
                except Exception as exc:  # noqa: BLE001
                    signals = {"error": str(exc)[:120]}
                r["dvd_signals"] = signals
                sampled.append({"identifier": r["identifier"], "title": r["title"], **signals})
                time.sleep(a.delay)
        with (known_dir / f"{key}.jsonl").open("w", encoding="utf-8") as fh:
            for r in rows:
                fh.write(json.dumps(r, ensure_ascii=False, sort_keys=True) + "\n")

        waiting = [r for r in rows if r.get("format_guess") == "DVD"]
        per_source[key] = {
            "query": query, "pages_read": pages, "stopped_because": stopped,
            "new_this_run": added, "items_known": len(rows),
            "next_page": next_page, "walk_done": done,
            "dvd_format_guesses": len(waiting),
            "waiting_by_format_guess": dict(Counter(r["format_guess"] for r in rows).most_common()),
            "waiting_by_kind_guess": dict(Counter(r["kind_guess"] for r in rows).most_common()),
            "sample_checked": len(sampled),
            "sample_looks_like_dvd": sum(1 for s in sampled if s.get("looks_like_dvd")),
            "sample": sampled,
        }
        new_rows.extend(known[i] for i in added_idents if i in known)

    combined_rows = sorted(combined.values(), key=lambda r: str(r.get("added_to_archive") or ""), reverse=True)
    with (out / "dvd-items.jsonl").open("w", encoding="utf-8") as fh:
        for r in combined_rows:
            fh.write(json.dumps(r, ensure_ascii=False, sort_keys=True) + "\n")
    # Only what this run found: the model, match and sound steps work from
    # this file, so a slice never re-processes pages an earlier run did.
    new_sorted = sorted(new_rows, key=lambda r: str(r.get("added_to_archive") or ""), reverse=True)
    with (out / "dvd-new-items.jsonl").open("w", encoding="utf-8") as fh:
        for r in new_sorted:
            fh.write(json.dumps(r, ensure_ascii=False, sort_keys=True) + "\n")
    save_progress(out / PROGRESS_FILE, progress)
    summary = {
        "checked_at": now, "sources": per_source,
        "total_items_known": len(combined_rows),
        "total_new_this_run": sum(s["new_this_run"] for s in per_source.values()),
        "total_dvd_format_guesses": sum(s["dvd_format_guesses"] for s in per_source.values()),
    }
    (out / "dvd-summary.json").write_text(json.dumps(summary, indent=2, ensure_ascii=False) + "\n")
    print(json.dumps(summary, indent=2, ensure_ascii=False))
    return summary


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--output-dir", required=True)
    ap.add_argument("--sources", nargs="+", default=SOURCE_KEYS, choices=SOURCE_KEYS,
                    help="which sources to sweep (default: all six)")
    ap.add_argument("--rows", type=int, default=200)
    ap.add_argument("--max-pages", type=int, default=25, help="safety limit per source per run")
    ap.add_argument("--delay", type=float, default=1.0)
    ap.add_argument("--sample", type=int, default=5,
                    help="newest items per source to check against the metadata API (0 to skip)")
    ap.add_argument("--full", action="store_true", help="list the whole source now with the bulk listing")
    a = ap.parse_args()
    run(a)


if __name__ == "__main__":
    main()
