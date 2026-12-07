#!/usr/bin/env python3
"""Fold the DVD bot's matched titles into the VHS movie list.

The DVD run (dvd-movies.yml) matches DVDs on TMDB and writes a fragment
under data/dvd/: dvd-feed.json (a reviewer-feed.json shaped exactly like the
VHS one), auto-sort.jsonl, audio-checks.jsonl. This script merges that
fragment into the site/ the VHS run just built, so the next publish carries
both. It runs in the movies.yml publish job, after `finish` and before
`tape_copies measure` (which names every file, DVDs included).

Rules:
* A DVD title the VHS list doesn't have is appended, stamped "fmt": "DVD".
* A DVD title the VHS list already has (same title id — same film) gets its
  DVD editions and recordings appended to the existing title instead of a
  second listing; the title is stamped "fmt": "DVD" so the apps can tell it
  has a DVD copy. A DVD of a film already on the shelves is a second copy,
  not a second listing.
* A DVD recording is never bot-sure: the fragment's files have no "ok" and
  the merge refuses any that do (a bug in the DVD run, not something to
  publish). The review app shows them in To review; only a file Brian
  marks good there goes on the shelves.
* DVD cover art is the TMDB poster only. The fragment's art comes from
  pick_art (Archive scans + TMDB poster); the merge refuses a fragment with
  any art whose source mentions videotapes.io, so a DVD title can never
  carry a VHS sleeve scan from that site.
* Re-running the merge over an already-merged list changes nothing
  (idempotent): titles are matched by id, recordings by id, files by id.

--check only verifies the fragment (no writes): every title has an id and
a name, no file is marked "ok", no row is verdict good, and no art source
mentions videotapes.io. Standard library only.
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))


def read_json(path: Path) -> Any:
    return json.loads(path.read_text(encoding="utf-8"))


def read_jsonl(path: Path) -> list[dict[str, Any]]:
    if not path.is_file():
        return []
    return [json.loads(x) for x in path.read_text(encoding="utf-8").split("\n") if x.strip()]


def write_json(path: Path, obj: Any) -> None:
    path.write_text(json.dumps(obj, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")


def write_jsonl(path: Path, rows: list[dict[str, Any]]) -> None:
    with path.open("w", encoding="utf-8") as fh:
        for r in rows:
            fh.write(json.dumps(r, ensure_ascii=False, sort_keys=True) + "\n")


def feed_files(title: dict[str, Any]) -> list[dict[str, Any]]:
    """Every file (src) of one feed title, with its recording and edition."""
    out = []
    for r in list(title.get("un") or []) + [r for e in title.get("eds") or [] for r in e.get("recs") or []]:
        for seg in r.get("segs") or []:
            out.extend(seg.get("src") or [])
    return out


def title_recs(title: dict[str, Any]) -> list[dict[str, Any]]:
    return list(title.get("un") or []) + [r for e in title.get("eds") or [] for r in e.get("recs") or []]


def verify_fragment(dvd_feed: dict[str, Any], dvd_rows: list[dict[str, Any]]) -> list[str]:
    """Invariants a DVD fragment must hold before it goes anywhere near the list."""
    problems = []
    for t in dvd_feed.get("titles") or []:
        if not t.get("id") or not t.get("t"):
            problems.append(f"DVD title without id or name: {t.get('id')}")
        for x in feed_files(t):
            if x.get("ok"):
                problems.append(f"DVD file {x['id']} is marked bot-sure (ok); DVDs always wait for review")
        for r in title_recs(t):
            for a in r.get("art") or []:
                if "videotapes" in str(a.get("source") or "") or "videotapes" in str(a.get("url") or ""):
                    problems.append(f"DVD art from videotapes.io on recording {r.get('id')}")
    for row in dvd_rows:
        # No blanket "every row must be in the feed" rule: finish
        # legitimately emits rows for recordings with no title suggestion
        # (an unnamed file, e.g. "__.mp4"), which never land in a title.
        # Those rows are published by the VHS run too; the checks that
        # matter here are the ones that could shelve something.
        if row.get("verdict") == "good":
            problems.append(f"auto-sort row {row.get('file_id')} is verdict good; DVDs always wait for review")
    return problems


def merge_feed(vhs_feed: dict[str, Any], dvd_feed: dict[str, Any]) -> dict[str, Any]:
    """Fold the DVD titles into the VHS feed. Returns counts of what changed."""
    stats = {"dvd_titles_new": 0, "dvd_titles_merged": 0, "dvd_editions_added": 0,
             "dvd_recs_added": 0}
    by_id = {t["id"]: t for t in vhs_feed["titles"]}
    for dt in dvd_feed.get("titles") or []:
        cur = by_id.get(dt["id"])
        if cur is None:
            nt = dict(dt)
            nt["fmt"] = "DVD"
            allrecs = title_recs(nt)
            nt["cats"] = sorted({r.get("cat") for r in allrecs if r.get("cat")})
            nt["nrec"] = len(allrecs)
            nt["nsrc"] = sum(len(s.get("src") or []) for r in allrecs for s in r.get("segs") or [])
            vhs_feed["titles"].append(nt)
            by_id[nt["id"]] = nt
            stats["dvd_titles_new"] += 1
            stats["dvd_recs_added"] += len(title_recs(nt))
            stats["dvd_editions_added"] += len(nt.get("eds") or [])
            continue
        # Same film, already listed: the DVD is a second copy, not a second listing.
        stats["dvd_titles_merged"] += 1
        cur["fmt"] = "DVD"
        have_eds = {e["id"]: e for e in cur.get("eds") or []}
        for de in dt.get("eds") or []:
            if de["id"] in have_eds:
                have_recs = {r["id"] for r in have_eds[de["id"]].get("recs") or []}
                for r in de.get("recs") or []:
                    if r["id"] not in have_recs:
                        have_eds[de["id"]]["recs"].append(r)
                        stats["dvd_recs_added"] += 1
            else:
                cur.setdefault("eds", []).append(de)
                stats["dvd_editions_added"] += 1
                stats["dvd_recs_added"] += len(de.get("recs") or [])
        cur.setdefault("eds", []).sort(key=lambda e: (e.get("media") != "VHS", e.get("year")))
        have_un = {r["id"] for r in cur.get("un") or []}
        for r in dt.get("un") or []:
            if r["id"] not in have_un:
                cur.setdefault("un", []).append(r)
                stats["dvd_recs_added"] += 1
        allrecs = title_recs(cur)
        cur["cats"] = sorted({r.get("cat") for r in allrecs if r.get("cat")})
        cur["nrec"] = len(allrecs)
        cur["nsrc"] = sum(len(s.get("src") or []) for r in allrecs for s in r.get("segs") or [])
    vhs_feed["titles"].sort(key=lambda t: (t.get("t") or "").casefold())
    return stats


def merge_rows(existing: list[dict[str, Any]], new: list[dict[str, Any]], key: str) -> tuple[list[dict[str, Any]], int, int]:
    """Append rows keyed by ``key``; an existing row always wins on a clash.

    Returns (merged rows, added, skipped). Skipped rows are files the VHS
    run already covered — the VHS row is the canonical one.
    """
    have = {r[key] for r in existing}
    added = skipped = 0
    out = list(existing)
    for r in new:
        if r.get(key) in have:
            skipped += 1
        else:
            out.append(r)
            have.add(r[key])
            added += 1
    return out, added, skipped


def merge(site: Path, model_audio: Path, dvd_dir: Path) -> dict[str, Any]:
    """Merge the DVD fragment into site/ and the model audio checks."""
    import vhs_movies  # noqa: PLC0415 - only needed when merging, not for --check

    dvd_feed = read_json(dvd_dir / "dvd-feed.json")
    dvd_rows = read_jsonl(dvd_dir / "auto-sort.jsonl")
    dvd_audio = read_jsonl(dvd_dir / "audio-checks.jsonl")
    problems = verify_fragment(dvd_feed, dvd_rows)
    if problems:
        raise SystemExit("DVD fragment refused:\n- " + "\n- ".join(problems))

    feed = read_json(site / "reviewer-feed.json")
    stats = merge_feed(feed, dvd_feed)
    write_json(site / "reviewer-feed.json", feed)
    write_json(site / "tv-feed.json", vhs_movies.tv_feed(feed))

    rows, added, skipped = merge_rows(read_jsonl(site / "auto-sort.jsonl"), dvd_rows, "file_id")
    write_jsonl(site / "auto-sort.jsonl", rows)
    stats["dvd_sort_rows_added"] = added
    stats["dvd_sort_rows_skipped"] = skipped

    audio, a_added, a_skipped = merge_rows(read_jsonl(site / "audio-checks.jsonl"), dvd_audio, "file_id")
    write_jsonl(site / "audio-checks.jsonl", audio)
    stats["dvd_audio_rows_added"] = a_added
    stats["dvd_audio_rows_skipped"] = a_skipped
    # The model audio is what the next run's picture checks read; keep it in step.
    model_rows, m_added, _m_skipped = merge_rows(read_jsonl(model_audio), dvd_audio, "file_id")
    write_jsonl(model_audio, model_rows)
    stats["model_audio_rows_added"] = m_added

    summary = read_json(site / "summary.json")
    summary["vhs_movies"] = len(feed["titles"])
    summary["waiting_for_review"] = len(feed["titles"]) - summary.get("bot_sure", 0) - summary.get("behind_the_curtain", 0)
    summary["files"] = len(rows)
    summary["dvd_titles"] = sum(1 for t in feed["titles"] if t.get("fmt") == "DVD")
    summary["dvd_files"] = sum(1 for r in rows if r.get("format") == "DVD")
    (site / "summary.json").write_text(json.dumps(summary, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    stats["merged_titles"] = len(feed["titles"])
    return stats


def merge_fragment(existing_dir: Path, slice_dir: Path) -> dict[str, Any]:
    """Fold one slice's fragment into the committed data/dvd/.

    The slice fragment is what the DVD run just built from this slice's
    pages (same file layout as data/dvd/); the existing dir is what earlier
    slices committed. Everything merges by id, so a slice never wipes out
    an earlier slice's DVDs:
    * dvd-feed.json: titles merge by title id (a DVD of a film already
      listed becomes a second copy, same as the VHS merge).
    * auto-sort.jsonl / audio-checks.jsonl: rows merge by file_id, the
      committed row wins on a clash (a file is only ever in one slice).
    * titles.jsonl: rows merge by title_suggestion_id, the slice wins
      (a re-match is fresher than the stored guess).
    * dropped.jsonl: rows merge by identifier.
    The slice is verified first with the same rules as any fragment (no
    bot-sure files, no videotapes.io art): a bad slice is refused before
    it touches the committed data.
    """
    from datetime import datetime, timezone  # noqa: PLC0415 - only needed when merging

    from catalog_model import DISC_IMAGE_ONLY_REASON  # noqa: PLC0415 - same

    slice_feed = read_json(slice_dir / "dvd-feed.json")
    slice_rows = read_jsonl(slice_dir / "auto-sort.jsonl")
    problems = verify_fragment(slice_feed, slice_rows)
    if problems:
        raise SystemExit("DVD slice refused:\n- " + "\n- ".join(problems))

    stats: dict[str, Any] = {}
    existing_feed = (read_json(existing_dir / "dvd-feed.json")
                     if (existing_dir / "dvd-feed.json").is_file()
                     else {"titles": [], "summary": {}})
    stats.update(merge_feed(existing_feed, slice_feed))
    for name in ("auto-sort.jsonl", "audio-checks.jsonl"):
        rows, added, skipped = merge_rows(read_jsonl(existing_dir / name),
                                          read_jsonl(slice_dir / name), "file_id")
        write_jsonl(existing_dir / name, rows)
        stats[name + "_added"] = added
        stats[name + "_skipped"] = skipped
    have = {r["title_suggestion_id"]: r for r in read_jsonl(existing_dir / "titles.jsonl")}
    titles_added = titles_updated = 0
    for r in read_jsonl(slice_dir / "titles.jsonl"):
        tid = r.get("title_suggestion_id")
        if tid in have:
            have[tid] = r
            titles_updated += 1
        else:
            have[tid] = r
            titles_added += 1
    write_jsonl(existing_dir / "titles.jsonl",
                sorted(have.values(), key=lambda r: str(r.get("title_suggestion_id"))))
    stats["titles_added"] = titles_added
    stats["titles_updated"] = titles_updated
    dropped, d_added, _d_skipped = merge_rows(read_jsonl(existing_dir / "dropped.jsonl"),
                                              read_jsonl(slice_dir / "dropped.jsonl"),
                                              "archive_identifier")
    write_jsonl(existing_dir / "dropped.jsonl", dropped)
    stats["dropped_added"] = d_added
    summary = existing_feed.setdefault("summary", {})
    summary["vhs_movies"] = len(existing_feed["titles"])
    summary["dvd_titles"] = sum(1 for t in existing_feed["titles"] if t.get("fmt") == "DVD")
    summary["dropped_disc_image_only"] = sum(
        1 for d in dropped if d.get("reason") == DISC_IMAGE_ONLY_REASON)
    summary["generated_at"] = datetime.now(timezone.utc).isoformat(timespec="seconds") + "Z"
    write_json(existing_dir / "dvd-feed.json", existing_feed)
    stats["merged_titles"] = len(existing_feed["titles"])
    return stats


def check(dvd_dir: Path) -> dict[str, Any]:
    """Verify the fragment without writing anything."""
    dvd_feed = read_json(dvd_dir / "dvd-feed.json")
    dvd_rows = read_jsonl(dvd_dir / "auto-sort.jsonl")
    problems = verify_fragment(dvd_feed, dvd_rows)
    if problems:
        raise SystemExit("DVD fragment refused:\n- " + "\n- ".join(problems))
    titles = dvd_feed.get("titles") or []
    return {"dvd_titles": len(titles), "dvd_files": len(dvd_rows),
            "dvd_titles_with_guess": sum(1 for t in titles if t.get("guess")),
            "dvd_titles_with_movie": sum(1 for t in titles if t.get("movie")),
            "dvd_ok_files": sum(1 for t in titles for x in feed_files(t) if x.get("ok"))}


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--site", type=Path, help="site/ the VHS run just built")
    ap.add_argument("--model-audio", type=Path, help="model/audio-checks.jsonl to keep in step")
    ap.add_argument("--dvd-dir", type=Path, required=True, help="data/dvd/ fragment from the DVD run")
    ap.add_argument("--check", action="store_true", help="verify the fragment only; write nothing")
    ap.add_argument("--merge-slice", type=Path,
                    help="a slice fragment (data/dvd/ layout) to fold into --dvd-dir; "
                         "the committed data keeps every earlier slice")
    a = ap.parse_args()
    if a.merge_slice:
        if not a.dvd_dir:
            ap.error("--merge-slice needs --dvd-dir")
        print(json.dumps(merge_fragment(a.dvd_dir, a.merge_slice), indent=2))
        return
    if a.check:
        print(json.dumps(check(a.dvd_dir), indent=2))
        return
    if not a.site or not a.model_audio:
        ap.error("--site and --model-audio are required unless --check is given")
    print(json.dumps(merge(a.site, a.model_audio, a.dvd_dir), indent=2))


if __name__ == "__main__":
    main()
