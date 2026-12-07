#!/usr/bin/env python3
"""Find DVD rips on the Internet Archive for the VHS FEVER catalog.

There is no single "dvd vault" collection, so the sweep runs one search per
source and keeps a separate known-list per source, so each source's yield
stays countable. Every new item gets a quick first guess (format and kind)
from its title and tags, and a small sample per source gets its file list
checked against the Archive metadata API for the signs of a real DVD rip
(VIDEO_TS folder, .vob/.iso files, "dvdrip" in a file name, a full-length
runtime). Nothing is downloaded and nothing is added to the catalog: the
lists are kept on their own so a person decides when to bring a batch in.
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


def run(a: argparse.Namespace,
        fetch_page: Callable[[str, int, int], list[dict[str, Any]]] = dni.fetch_page,
        scrape_all: Callable[[str, list[str]], list[dict[str, Any]]] = dni.scrape_all,
        fetch_meta: Callable[[str], dict[str, Any]] = fetch_metadata) -> dict[str, Any]:
    out = Path(a.output_dir)
    known_dir = out / "known"
    known_dir.mkdir(parents=True, exist_ok=True)
    now = datetime.now(timezone.utc).isoformat(timespec="seconds")
    chosen = [s for s in SOURCES if s[0] in a.sources]
    per_source: dict[str, dict[str, Any]] = {}
    combined: dict[str, dict[str, Any]] = {}

    for key, query, _desc in chosen:
        known = load_known(known_dir / f"{key}.jsonl")
        first_run = not known
        added, pages, stopped = 0, 0, "page limit reached"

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
            return fresh

        if a.full:
            docs = scrape_all(query, [f for f in dni.FIELDS if f != "num_files"])
            added += take(docs)
            pages += 1
            stopped = "listed the whole source"
        else:
            for page in range(1, a.max_pages + 1):
                docs = fetch_page(query, page, a.rows)
                pages += 1
                if not docs:
                    stopped = "no more results"
                    break
                fresh = take(docs)
                added += fresh
                if fresh == 0 and not first_run:
                    stopped = "caught up with items seen before"
                    break
                time.sleep(a.delay)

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
            "dvd_format_guesses": len(waiting),
            "waiting_by_format_guess": dict(Counter(r["format_guess"] for r in rows).most_common()),
            "waiting_by_kind_guess": dict(Counter(r["kind_guess"] for r in rows).most_common()),
            "sample_checked": len(sampled),
            "sample_looks_like_dvd": sum(1 for s in sampled if s.get("looks_like_dvd")),
            "sample": sampled,
        }

    combined_rows = sorted(combined.values(), key=lambda r: str(r.get("added_to_archive") or ""), reverse=True)
    with (out / "dvd-items.jsonl").open("w", encoding="utf-8") as fh:
        for r in combined_rows:
            fh.write(json.dumps(r, ensure_ascii=False, sort_keys=True) + "\n")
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
