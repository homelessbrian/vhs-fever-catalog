#!/usr/bin/env python3
"""Keeps only full-length VHS movies, and builds the one movie list.

Two steps, run by the "Find Video Fever movies" workflow:

  keep-long   After the Archive pages are read: throws away every recording
              shorter than 40 minutes, split into pieces, taped off TV, a tape
              opening, or a Blu-ray. Only what's left is matched on TMDB
              and checked for sound, so the bot doesn't waste time on clips.
              DVDs are kept (a DVD's .vob chunks are one film split by the
              disc, not a split tape), and a DVD run works the same way.

  finish      After the auto-sort: keeps only files it calls a movie on VHS
              or DVD that play, adds a clean name, year and TMDB genres, and
              writes the list both apps read (reviewer-feed.json), plus the
              details the review app shows (auto-sort.jsonl, audio-checks.jsonl).

A movie goes straight onto the shelves ("bot sure") only when TMDB found one
clear match whose running time fits the file, the file is clearly VHS or DVD,
and it plays with sound and picture. Everything else waits in the review app.
Confident matches wait in the review app's Bot sure section, where Brian does
his final review and marks bad anything he doesn't want on the shelves.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import sys
import time
import urllib.parse
import urllib.request
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
import not_movies  # noqa: E402
import kids_tapes  # noqa: E402
import imdb_genres  # noqa: E402
import unsure_kinds  # noqa: E402
import hand_added  # noqa: E402
import title_search  # noqa: E402

MIN_SECONDS = 40 * 60
DROP_CATEGORIES = {"tv_recording", "vhs_opening_or_previews", "other_media_release"}
MODEL_FILES = ("archive-items", "recordings", "editions", "titles", "artwork", "dropped")

TMDB = "https://api.themoviedb.org/3"
IMG = "https://image.tmdb.org/t/p/"
GENRE_NAMES = {"Science Fiction": "Sci-Fi", "TV Movie": "TV Movie",
               # TMDB TV genre names -> the shelf names the apps use.
               "Sci-Fi & Fantasy": "Sci-Fi", "Action & Adventure": "Action",
               "War & Politics": "War", "Kids": "Family", "News": "Documentary",
               "Reality": "Documentary", "Talk": "Documentary", "Soap": "Drama"}


def read_jsonl(path: Path) -> list[dict[str, Any]]:
    if not path.is_file():
        return []
    with path.open(encoding="utf-8") as fh:
        return [json.loads(x) for x in fh if x.strip()]


def write_jsonl(path: Path, rows: list[dict[str, Any]]) -> None:
    with path.open("w", encoding="utf-8") as fh:
        for r in rows:
            fh.write(json.dumps(r, ensure_ascii=False, sort_keys=True) + "\n")


# --------------------------------------------------------------------------
# Trimming the catalog model down to some recordings
# --------------------------------------------------------------------------
def is_long_candidate(rec: dict[str, Any], by_hand: bool = False) -> bool:
    """Long, whole (not split) and not a TV recording / tape opening / disc release.
    A file listed in data/hand-added.json is always kept: Brian picked it by
    hand, so no duration, split, or kind-of-release check drops it (a DVD ISO
    has no duration in the Archive metadata at all).
    A DVD's .vob chunks are one film split by the disc authoring, not a split
    tape, so a multi-part dvd_release recording counts when the parts add up
    to a full film."""
    if by_hand:
        return True
    return ((rec.get("duration_seconds") or 0) >= MIN_SECONDS
            and ((rec.get("part_count") or 1) == 1 or rec.get("catalog_category") == "dvd_release")
            and (by_hand or rec.get("catalog_category") not in DROP_CATEGORIES))


def trim_model(model: dict[str, list[dict[str, Any]]], keep_recs: set[str]) -> dict[str, list[dict[str, Any]]]:
    """Keeps only the given recordings, and the editions, titles, pages and
    artwork that go with them."""
    recs = [r for r in model["recordings"] if r["recording_id"] in keep_recs]
    editions = []
    for e in model["editions"]:
        ids = [x for x in e["recording_ids"] if x in keep_recs]
        if ids:
            editions.append(dict(e, recording_ids=ids))
    kept_eds = {e["edition_suggestion_id"] for e in editions}
    titles = []
    for t in model["titles"]:
        eds = [x for x in t.get("edition_suggestion_ids") or [] if x in kept_eds]
        un = [x for x in t.get("unassigned_recording_ids") or [] if x in keep_recs]
        if eds or un:
            titles.append(dict(t, edition_suggestion_ids=eds, unassigned_recording_ids=un))
    pages = {a for r in recs for a in r.get("archive_identifiers") or []}
    items = [i for i in model["archive-items"] if i["archive_identifier"] in pages]
    art = [a for a in model["artwork"] if a.get("recording_id") in keep_recs]
    # Dropped items aren't tied to any recording: they ride along unchanged,
    # so the reason an item was excluded stays visible after the trim.
    return {"archive-items": items, "recordings": recs, "editions": editions, "titles": titles, "artwork": art,
            "dropped": model.get("dropped", [])}


def load_model(d: Path) -> dict[str, list[dict[str, Any]]]:
    return {n: read_jsonl(d / f"{n}.jsonl") for n in MODEL_FILES}


def save_model(d: Path, model: dict[str, list[dict[str, Any]]], extra_summary: dict[str, Any]) -> None:
    d.mkdir(parents=True, exist_ok=True)
    for n in MODEL_FILES:
        write_jsonl(d / f"{n}.jsonl", model[n])
    # Files the movie list doesn't use are removed so nothing stale is left around.
    for n in ("archive-files.jsonl", "legacy-program-map.jsonl"):
        (d / n).unlink(missing_ok=True)
    summary = {"archive_pages": len(model["archive-items"]), "recordings": len(model["recordings"]),
               "titles": len(model["titles"]), **extra_summary}
    (d / "catalog-model.summary.json").write_text(json.dumps(summary, indent=2) + "\n")


def keep_long(model_dir: Path, hand_path: Path | None = hand_added.DEFAULT) -> dict[str, Any]:
    model = load_model(model_dir)
    total_pages = len(model["archive-items"])
    total = len(model["recordings"])
    blocked = {i["archive_identifier"] for i in model["archive-items"] if i.get("blocked")}
    entries = hand_added.load(hand_path)
    keep = set()
    for r in model["recordings"]:
        if blocked & set(r.get("archive_identifiers") or []):
            continue
        listed = hand_added.is_listed(r, entries)
        # From a page picked by hand, only the listed files count (a page can hold a whole collection).
        if hand_added.on_hand_page(r, entries) and not listed:
            continue
        if is_long_candidate(r, by_hand=listed):
            keep.add(r["recording_id"])
    trimmed = trim_model(model, keep)
    summary = {"pages_read": total_pages, "recordings_read": total, "long_enough": len(keep),
               "blocked_adult_pages": len(blocked),
               "dropped_disc_image_only": len(model.get("dropped", []))}
    save_model(model_dir, trimmed, summary)
    return summary


# --------------------------------------------------------------------------
# TMDB details (genres, running time, art) for matched movies
# --------------------------------------------------------------------------
def tmdb_details(ids: list[int], cache: dict[str, Any], token: str | None, delay: float = 0.05) -> int:
    """Fills cache[str(id)] for every id not looked up yet. Returns lookups made."""
    calls = 0
    for i in ids:
        if not token or (str(i) in cache and "votes" in cache[str(i)]):
            continue
        url = f"{TMDB}/movie/{i}?" + urllib.parse.urlencode({"language": "en-US"})
        req = urllib.request.Request(url, headers={"Authorization": f"Bearer {token}", "Accept": "application/json"})
        d = None
        for attempt in range(3):
            try:
                with urllib.request.urlopen(req, timeout=30) as r:
                    d = json.load(r)
                break
            except Exception:  # noqa: BLE001 - retry, then leave it for the next run
                time.sleep(2 * (attempt + 1))
        calls += 1
        time.sleep(delay)
        if d is None:
            continue
        cache[str(i)] = {
            "tmdb_id": i, "type": "movie", "imdb_id": d.get("imdb_id") or None, "title": d.get("title"), "year": (d.get("release_date") or "")[:4] or None,
            "genres": [GENRE_NAMES.get(g["name"], g["name"]) for g in d.get("genres") or [] if g.get("name")],
            "runtime": d.get("runtime") or None,
            "poster": IMG + "w342" + d["poster_path"] if d.get("poster_path") else None,
            "backdrop": IMG + "w780" + d["backdrop_path"] if d.get("backdrop_path") else None,
            "overview": (d.get("overview") or "")[:600] or None,
            "votes": d.get("vote_count") or 0,
        }
    return calls


def _tmdb_get(path: str, token: str) -> dict[str, Any] | None:
    req = urllib.request.Request(f"{TMDB}{path}", headers={"Authorization": f"Bearer {token}",
                                                            "Accept": "application/json"})
    for attempt in range(3):
        try:
            with urllib.request.urlopen(req, timeout=30) as r:
                return json.load(r)
        except Exception:  # noqa: BLE001 - retry, then leave it for the next run
            time.sleep(2 * (attempt + 1))
    return None


def tmdb_tv_details(pairs: list[tuple[int, int | None]], cache: dict[str, Any],
                    token: str | None, delay: float = 0.05) -> int:
    """Fills cache["tv:<id>"] (and season poster cache) for TV matches.

    Info mirrors tmdb_details but type="tv": title carries the season when
    known ("The Mighty Boosh — Series 1"), year is first_air_date's year,
    poster is the season poster when the season is known, else the series
    poster. Returns lookups made."""
    calls = 0
    for i, season in sorted(set(pairs)):
        key = f"tv:{i}"
        if token and not (key in cache and "votes" in cache[key]):
            d = _tmdb_get(f"/tv/{i}?" + urllib.parse.urlencode(
                {"language": "en-US", "append_to_response": "external_ids"}), token)
            calls += 1
            time.sleep(delay)
            if d is not None:
                cache[key] = {
                    "tmdb_id": i, "type": "tv",
                    "imdb_id": (d.get("external_ids") or {}).get("imdb_id") or None,
                    "title": d.get("name"), "year": (d.get("first_air_date") or "")[:4] or None,
                    "genres": [GENRE_NAMES.get(g["name"], g["name"]) for g in d.get("genres") or [] if g.get("name")],
                    "runtime": (d.get("episode_run_time") or [None])[0],
                    "poster": IMG + "w342" + d["poster_path"] if d.get("poster_path") else None,
                    "backdrop": IMG + "w780" + d["backdrop_path"] if d.get("backdrop_path") else None,
                    "overview": (d.get("overview") or "")[:600] or None,
                    "votes": d.get("vote_count") or 0,
                }
        if season and token and f"{key}:s{season}" not in cache:
            d = _tmdb_get(f"/tv/{i}/season/{season}?" + urllib.parse.urlencode({"language": "en-US"}), token)
            calls += 1
            time.sleep(delay)
            if d is not None:
                cache[f"{key}:s{season}"] = {
                    "poster": IMG + "w342" + d["poster_path"] if d.get("poster_path") else None,
                    "name": d.get("name"),
                    # TMDB doesn't know disc layouts; the disc knows title order
                    # (IFO TT_SRPT). Publishing the season's episode list lets the
                    # apps label disc titles with episode names in order.
                    "episodes": [{"n": ep.get("episode_number"), "name": ep.get("name")}
                                 for ep in d.get("episodes") or [] if ep.get("name")]}
    return calls


def tv_info(cache: dict[str, Any], tmdb_id: int, season: int | None) -> dict[str, Any] | None:
    """The publishable info for a TV match, season poster/title applied."""
    base = cache.get(f"tv:{tmdb_id}")
    if not base:
        return None
    info = dict(base)
    if season:
        info["title"] = f"{base['title']} — Series {season}"
        season_info = cache.get(f"tv:{tmdb_id}:s{season}") or {}
        if season_info.get("poster"):
            info["poster"] = season_info["poster"]
        if season_info.get("episodes"):
            info["episodes"] = season_info["episodes"]
    return info


def tmdb_search_hand(entries: list[dict[str, Any]], cache: dict[str, Any],
                     token: str | None) -> dict[tuple[str, str], dict[str, Any]]:
    """TMDB match by exact title for hand-added entries with no IMDb id
    (Brian, 2026-12-10: hand-adds must auto-match). Movies first; when no
    exact movie hit and the title looks like a series (or the cleaned series
    name differs), TMDB TV is searched by cleaned series name — TV DVDs like
    "The Mighty Boosh Series One To Three (DVD ISOs)" match the show, with
    the season read from the file name (S1/S2). Exact normalized name only;
    most-voted exact hit wins; ambiguous stays unmatched. Returns
    {(page, file stem): {"kind", "tmdb_id", "season"}}. Cached under
    hand:<title> (movie, legacy) and handtv:<series name>."""
    def norm(x: str) -> str:
        return re.sub(r"[^a-z0-9]", "", (x or "").lower())

    def search(kind: str, query: str) -> list[dict[str, Any]]:
        url = f"{TMDB}/search/{kind}?" + urllib.parse.urlencode(
            {"query": query, "include_adult": "true", "language": "en-US"})
        req = urllib.request.Request(url, headers={"Authorization": f"Bearer {token}",
                                                   "Accept": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=30) as r:
                return json.load(r).get("results") or []
        except Exception:  # noqa: BLE001 - leave it for the next run
            return []

    out: dict[tuple[str, str], dict[str, Any]] = {}
    for e in entries:
        if e.get("imdb_id") or not e.get("title"):
            continue
        title = e["title"]
        sq = title_search.series_query(title, e.get("file"))
        key = (e["page"], hand_added.stem(e["file"]))
        movie_key = "hand:" + norm(title)
        if cache.get(movie_key):
            out[key] = {"kind": "movie", "tmdb_id": cache[movie_key], "season": None}
            continue
        tv_key = "handtv:" + norm(sq["name"])
        if sq["looks_like_series"] and cache.get(tv_key):
            out[key] = {"kind": "tv", "tmdb_id": cache[tv_key], "season": sq["season"]}
            continue
        if not token:
            continue
        hits = search("movie", title)
        exact = [h for h in hits if norm(h.get("title") or "") == norm(title)
                 or norm(h.get("original_title") or "") == norm(title)]
        if exact:
            best = max(exact, key=lambda h: h.get("vote_count") or 0)
            out[key] = {"kind": "movie", "tmdb_id": best["id"], "season": None}
            cache[movie_key] = best["id"]
            time.sleep(0.05)
            continue
        # No exact movie: a series title (or a hand title whose cleaned name
        # differs) gets a TV search by series name. Never overrides a movie.
        if sq["looks_like_series"] or norm(sq["name"]) != norm(title):
            hits = search("tv", sq["name"])
            exact = [h for h in hits if norm(h.get("name") or "") == norm(sq["name"])
                     or norm(h.get("original_name") or "") == norm(sq["name"])]
            if exact:
                best = max(exact, key=lambda h: h.get("vote_count") or 0)
                out[key] = {"kind": "tv", "tmdb_id": best["id"], "season": sq["season"]}
                cache[tv_key] = best["id"]
        time.sleep(0.05)
    return out


def tmdb_find(imdb_ids: list[str], cache: dict[str, Any], token: str | None, delay: float = 0.05) -> dict[str, int]:
    """TMDB's movie id for each IMDb id (from the cache when it is there, else looked up). Misses are left out."""
    found = {v["imdb_id"]: int(k) for k, v in cache.items() if isinstance(v, dict) and v.get("imdb_id") and str(k).isdigit()}
    out = {i: found[i] for i in imdb_ids if i in found}
    for imdb in imdb_ids:
        if imdb in out or not token:
            continue
        url = f"{TMDB}/find/{urllib.parse.quote(imdb)}?" + urllib.parse.urlencode({"external_source": "imdb_id"})
        req = urllib.request.Request(url, headers={"Authorization": f"Bearer {token}", "Accept": "application/json"})
        for attempt in range(3):
            try:
                with urllib.request.urlopen(req, timeout=30) as r:
                    hit = (json.load(r).get("movie_results") or [None])[0]
                if hit and hit.get("id"):
                    out[imdb] = int(hit["id"])
                break
            except Exception:  # noqa: BLE001 - retry, then leave it for the next run
                time.sleep(2 * (attempt + 1))
        time.sleep(delay)
    return out


# --------------------------------------------------------------------------
# Picking the movies
# --------------------------------------------------------------------------
def best_candidate(title: dict[str, Any] | None) -> tuple[dict[str, Any], str | None]:
    tm = (title or {}).get("tmdb") or {}
    cands = tm.get("candidates") or []
    return (cands[0] if cands else {}), tm.get("confidence")


TAPED_OFF_TV = re.compile(
    r"\bS\d{1,2}\s?E\d{1,3}\b|\bep(?:isode)?s?\.?\s*\d|\bfull episodes?\b|\bepisodes\b|\btv series\b|"
    r"\(\s*(?:19|20)\d\d\s*,\s*tv\s*\)|\bprogrammes?\b|\brecordings?\b|\bshows\b|\btaped\b|\boff[- ]air\b|"
    r"\b(?:bbc ?(?:one|two|1|2|3|4)?|itv|cbeebies|cbbc|citv|channel ?[45]|nickelodeon|nick jr|syfy|sci-?fi channel|"
    r"hbo|showtime|cinemax|tnt|tbs|usa network|cartoon network|disney channel|abc family|fox kids|kids ?wb|"
    r"pbs|cbs|nbc|wgn|mtv|vh1|comedy central|amc|tcm)\b|\b(?:abc|ch\.?|channel) ?\d{1,2}\b|\bnight movie\b", re.I)


# Home-video labels named after a TV company ("CBS/FOX Video", "HBO Home Video"):
# the tape was sold in stores, not taped off TV.
VIDEO_LABEL = re.compile(r"\bcbs\s*[/_-]?\s*fox\b(?:\s+video)?|\b(?:hbo|fox|cbs|abc|nbc|pbs|bbc)\s+(?:home\s+)?video\b", re.I)


def taped_off_tv(text: str) -> bool:
    return bool(TAPED_OFF_TV.search(VIDEO_LABEL.sub(" ", text or "")))


# Tape collections on the Archive. VHS Vault also holds some DVDs and downloads,
# but a page there is still a reasonable sign of a tape.
TAPE_COLLECTIONS = {"vhsvault", "vhsmovies", "vhskids", "vhstvshows", "vhsmisc", "adultvhs"}
TAPE_WORDS_ON_PAGE = re.compile(r"\b(?:vhs|betamax|beta\s*max|video\s*tape|videocassette|vcr|laserdisc)\b", re.I)
LAST_TAPE_YEAR = 2006   # films after this were hardly ever sold on VHS


def tape_sign(row: dict[str, Any], title: dict[str, Any] | None, page: dict[str, Any] | None) -> str | None:
    """Why the bot thinks this came off a tape, or None when nothing says so.

    "Long and plays" is not enough: DJ sets, talks and news streams are that
    too. Something has to point at a tape.
    """
    if row.get("format_confidence") in {"high", "medium"}:
        return "file looks like a tape"
    page = page or {}
    cols = page.get("collection") or []
    cols = {cols} if isinstance(cols, str) else set(cols)
    if cols & TAPE_COLLECTIONS:
        return "page is in a tape collection"
    if TAPE_WORDS_ON_PAGE.search(str(row.get("name") or "").replace("_", " ")):
        return "file name says it's a tape"
    if (page.get("page_context") or {}).get("format") in {"VHS", "BETAMAX", "LASERDISC"} \
            or TAPE_WORDS_ON_PAGE.search(str(page.get("archive_title") or "")):
        return "page says it's a tape"
    cand, conf = best_candidate(title)
    year = str(cand.get("release_date") or "")[:4]
    if conf in {"sure", "likely", "several"} and cand.get("media_type") == "movie" and year.isdigit() \
            and int(year) <= LAST_TAPE_YEAR:
        return "a movie from the VHS years"
    return None


# Kinds the file-name check guesses that TMDB can overrule: a confident feature-film match whose
# running time fits is a movie, whatever the name looks like ("Teenage Mutant Ninja Turtles" is a
# cartoon and a film). Extras, workouts, instructional, trailers, sports and the like stay out.
OVERRULED_KINDS = {"kids_show", "tv_recording", "tv_movie", "tv_special", "religious", "documentary",
                   "kids_learning", "animated_feature"}
TAPE_FORMATS = {"VHS", "BETAMAX", "LASERDISC"}


def is_feature_film(row: dict[str, Any], title: dict[str, Any] | None) -> bool:
    """TMDB's best match is a feature film and the file's length fits its running time.
    ("several" counts: the top match is usually right, and these only ever wait in the review app.)"""
    cand, conf = best_candidate(title)
    rt = cand.get("runtime") or 0
    mins = (row.get("duration_seconds") or 0) / 60
    return (conf in {"sure", "likely", "several"} and cand.get("media_type") == "movie" and rt >= 70
            and abs(mins - rt) <= max(0.25 * rt, 15))


def why_not_kept(row: dict[str, Any], title: dict[str, Any] | None,
                 page: dict[str, Any] | None = None, check_tape: bool = False, by_hand: bool = False,
                 recording_seconds: float | None = None) -> str | None:
    if by_hand:
        # Picked by a person (data/hand-added.json): only a file that is too short or won't play is left out.
        if (row.get("duration_seconds") or 0) < MIN_SECONDS:
            return "shorter than 40 minutes"
        if row["verdict"] == "bad":
            return "doesn't play (" + (row.get("reason") or "bad") + ")"
        return None
    if ((title or {}).get("tmdb") or {}).get("status") == "skipped_not_english":
        return "not in English"
    words = not_movies.not_a_movie(row.get("name"), (title or {}).get("display_title"),
                                   (page or {}).get("archive_title"))
    if words:
        return f"not a movie ({words})"
    film = is_feature_film(row, title)
    if not film and (taped_off_tv(row.get("name") or "") or taped_off_tv((title or {}).get("display_title") or "")):
        return "taped off TV or a TV episode"
    if row["kind"] != "movie" and not (film and row["kind"] in OVERRULED_KINDS):
        return "not a movie (" + row["kind"] + ")"
    if row["format"] == "DVD":
        # A DVD goes through the same gate as a VHS tape, minus the
        # VHS-only checks: nobody needs "clearly a VHS tape" from a DVD.
        pass
    elif row["format"] not in TAPE_FORMATS:
        return "not VHS (" + row["format"] + ")"
    # A DVD's .vob chunks are judged by the whole film's length, not one
    # chunk's: keep-long already checked the recording adds up to a film.
    seconds = recording_seconds if (row["format"] == "DVD" and recording_seconds) else row.get("duration_seconds")
    if (seconds or 0) < MIN_SECONDS:
        return "shorter than 40 minutes"
    if row["verdict"] == "bad":
        return "doesn't play (" + (row.get("reason") or "bad") + ")"
    cand, conf = best_candidate(title)
    if conf in {"sure", "likely"} and cand.get("media_type") == "tv":
        return "TMDB says it's a TV show"
    if row["format"] != "DVD" and check_tape and not tape_sign(row, title, page):
        return "not VHS (nothing says it's a tape)"
    return None


def bot_sure(row: dict[str, Any], title: dict[str, Any] | None, is_adult: bool = False,
             by_hand: bool = False) -> list[str]:
    """Why the bot can't put this movie on the shelf by itself (empty = sure)."""
    if is_adult:
        return ["adult tape: always checked by hand"]
    if by_hand:
        return ["added by hand: always checked in the review app"]
    cand, conf = best_candidate(title)
    worries = []
    if conf != "sure" or cand.get("media_type") != "movie":
        worries.append({"likely": "TMDB match is likely but not certain",
                        "several": "several possible TMDB matches",
                        "weak": "only weak TMDB matches",
                        None: "not looked up on TMDB"}.get(conf, "no TMDB match"))
    if row.get("kind") not in (None, "movie"):
        worries.append("file name looks like a " + str(row["kind"]).replace("_", " ") + ", but TMDB says it's a film")
    if taped_off_tv(row.get("name") or ""):
        worries.append("file name looks taped off TV, but TMDB says it's a film")
    # A confident TMDB match is enough for Bot sure (Brian, 2026-12-09): format
    # confidence and benign playback notes (odd codecs the MP4 copy covers, hot
    # sound, not yet checked) don't hold it back. Real problems still do.
    sure_match = conf == "sure" and cand.get("media_type") == "movie"
    if row["format_confidence"] != "high" and not sure_match:
        worries.append("not clear it's a DVD" if row.get("format") == "DVD" else "not clear it's a VHS tape")
    if row["verdict"] != "good":
        why = row.get("verdict_why") or []
        if sure_match:
            benign = ("may not play on TV", "sound is maxed out", "not checked yet",
                      "can't stream this file type", "plays through the Archive's MP4 copy",
                      "not looked up on TMDB")
            why = [w for w in why if not any(b in w for b in benign)]
        if why:
            worries.append("; ".join(why))
        elif not sure_match:
            worries.append("sound or picture not checked")
    return worries


TAPE_WORDS = re.compile(
    r"\b(?:vhs(?:rip)?|dvd|betamax|ntsc|pal|secam|full(?: movie| vhs| tape)?|video release|fan ?made|screener|"
    r"uk|us|usa|aus?|nz|canadian|australian|american|british|rip|tape|capture|upscaled|hq)\b", re.I)
# A year after the name ("Snoopy Come Home 1996"), never one that starts it ("2001 A Space Odyssey").
LATE_YEAR = re.compile(r"(?<=\S)\s+(?:19|20)\d\d(?:\s*-\s*(?:19|20)\d\d)?\b")


def clean_title(text: str) -> str:
    """'19b. Thomas and His Friends Get Along (US VHS) ([2000]).mp4' -> 'Thomas and His Friends Get Along'."""
    raw = (text or "").strip()
    t = re.sub(r"\.(mp4|m4v|mkv|avi|mpe?g|mov|ogv|webm|ts|wmv)$", "", raw, flags=re.I)
    if t.count(".") >= 2 and " " not in t:
        t = t.replace(".", " ")
    t = t.replace("_", " ")
    t = re.sub(r"\([^)]*\)|\[[^\]]*\]|\{[^}]*\}", " ", t)
    t = re.sub(r"^\s*(?:\d{1,3}[a-z]?\.?|S\d{1,2})\s+-?\s*", "", t, flags=re.I)   # "02 ", "19b. ", "S5 - "
    t = TAPE_WORDS.sub(" ", t)
    t = LATE_YEAR.sub(" ", t)
    pieces = [x.strip() for x in t.split(" - ")]
    if len(pieces) >= 3 and all(len(x.split()) <= 2 for x in pieces):
        t = " ".join(pieces)                     # "Inspector - Gadget - Beats - The - Trap"
    t = re.sub(r"\s+", " ", t).strip(" -_.,:;&")
    m = re.match(r"^(.*), (The|A|An)$", t)
    if m:
        t = f"{m.group(2)} {m.group(1)}"
    return t or raw


# What the TV app reads from the movie list; everything else is only for the review app.
_TV_TITLE = ("id", "t", "adult", "genres", "kids", "hand")
_TV_MOVIE = ("tmdb_id", "type", "title", "year", "poster", "overview", "backdrop", "votes", "episodes")
_TV_GUESS = ("tmdb_id", "title", "release_date", "poster", "overview", "media_type")
_TV_SRC = ("id", "ok", "role", "n", "item", "dur", "url", "fmt", "lab", "tg", "pk", "hide")


def _pick(o: dict[str, Any] | None, keys: tuple[str, ...]) -> dict[str, Any]:
    return {k: o[k] for k in keys if o and o.get(k) is not None}


def archive_url(item: str, name: str) -> str:
    """The Archive's download link for a file; the TV app works out the same link."""
    return f"https://archive.org/download/{item}/{urllib.parse.quote(name)}"


def _tv_src(src: dict[str, Any]) -> dict[str, Any]:
    out = _pick(src, _TV_SRC)
    # the usual download link is left out (the TV builds it from the item and file name)
    if out.get("url") == archive_url(out.get("item", ""), out.get("n", "")):
        del out["url"]
    return out


def _tv_rec(rec: dict[str, Any]) -> dict[str, Any]:
    out = _pick(rec, ("ver", "notes"))
    out["segs"] = [{"src": [_tv_src(s) for s in seg.get("src") or []]} for seg in rec.get("segs") or []]
    return out


def tv_feed(feed: dict[str, Any]) -> dict[str, Any]:
    """A much smaller copy of the movie list with only what the TV app uses, so TVs load it quickly."""
    titles = []
    for t in feed["titles"]:
        o = _pick(t, _TV_TITLE)
        if t.get("movie"):
            o["movie"] = _pick(t["movie"], _TV_MOVIE)
        first = ((t.get("tmdb") or {}).get("c") or [None])[0]
        if first:
            o["tmdb"] = {"c": [_pick(first, _TV_GUESS)]}
        if t.get("un"):
            o["un"] = [_tv_rec(r) for r in t["un"]]
        if t.get("eds"):
            o["eds"] = [{**_pick(e, ("media", "year")), "recs": [_tv_rec(r) for r in e.get("recs") or []]} for e in t["eds"]]
        titles.append(o)
    return {"generated_at": feed.get("generated_at"), "titles": titles}


def _foreign_name(name: str) -> str | None:
    import auto_sort  # noqa: E402
    return auto_sort.foreign_reason(name)


DEFAULT_OVERRIDES = Path(__file__).resolve().parent.parent / "data" / "genre-overrides.json"


def hand_entry_for(title: dict[str, Any], entries: list[dict[str, Any]]) -> dict[str, Any] | None:
    """The hand-added entry for one of the movie list's titles (matched on Archive page + file name), if any."""
    by_file = {(e["page"], hand_added.stem(e["file"])): e for e in entries}
    for rec in title.get("un", []) + [r for e in title.get("eds", []) for r in e.get("recs", [])]:
        for seg in rec.get("segs", []):
            for x in seg.get("src", []):
                hit = by_file.get((x.get("item"), hand_added.stem(x.get("n"))))
                if hit:
                    return hit
    return None


def hand_info(cache: dict[str, Any], match: dict[str, Any] | None) -> dict[str, Any] | None:
    """Publishable info for a hand match (movie or TV), from the TMDB cache."""
    if not match:
        return None
    if match.get("kind") == "tv":
        return tv_info(cache, match["tmdb_id"], match.get("season"))
    return cache.get(str(match["tmdb_id"]))


def ensure_hand_added(feed: dict[str, Any], entries: list[dict[str, Any]],
                      cache: dict[str, Any], hand_tmdb: dict[str, int],
                      hand_matches: dict[tuple[str, str], dict[str, Any]] | None = None) -> int:
    """Every hand-added file ends up in the feed, whatever the pipeline did.

    The rebuild has repeatedly dropped hand-added titles (disc images, pages
    it failed to read), and each publish wiped them from both apps. So after
    the feed is built, any listed file that is not in it is added back as its
    own title, grouped by movie, waiting in review like any hand-added file.
    Returns how many files were restored.
    """
    present = set()
    for t in feed["titles"]:
        for rec in t.get("un", []) + [r for e in t.get("eds", []) for r in e.get("recs", [])]:
            for seg in rec.get("segs", []):
                for x in seg.get("src", []):
                    present.add((x.get("item"), hand_added.stem(x.get("n"))))
    missing: dict[str, list[dict[str, Any]]] = {}
    for e in entries:
        if (e["page"], hand_added.stem(e["file"])) not in present:
            missing.setdefault(e.get("imdb_id") or e["title"], []).append(e)
    restored = 0
    for group in missing.values():
        first = group[0]
        matches = [(hand_matches or {}).get((e["page"], hand_added.stem(e["file"]))) for e in group]
        match = next((m for m in matches if m), None)
        if match and match.get("kind") == "tv" and len({m.get("season") for m in matches if m}) > 1:
            match = dict(match, season=None)   # several series in one title: name the show, not one series
        exact = cache.get(str(hand_tmdb.get(first.get("imdb_id")))) or hand_info(cache, match)
        srcs = []
        for e in group:
            restored += 1
            iso = e["file"].lower().endswith(".iso")
            srcs.append({
                "id": "vhsf-program-" + hashlib.sha256(f"{e['page']}/{e['file']}".encode()).hexdigest()[:16],
                "n": e["file"], "item": e["page"], "ok": True,
                "tg": "thand-" + hashlib.sha256(first["title"].encode()).hexdigest()[:8],
                "lab": "DVD" if iso else "VHS", "role": "original",
                "fmt": "ISO" if iso else "MPEG4", "dur": 7200,
                "url": f"https://archive.org/download/{e['page']}/{urllib.parse.quote(e['file'])}",
            })
        title = {
            "id": "vhsf-title-hand-test-" + hashlib.sha256(first["title"].encode()).hexdigest()[:12],
            "t": (exact or {}).get("title") or first["title"], "raw": first["title"],
            "genres": (exact or {}).get("genres") or [], "adult": False, "hand": True,
            "un": [{"segs": [{"src": srcs}]}], "eds": [],
            "cat": "manual_review", "added": first.get("added"), "tmdb": {"ceiling": None, "c": []},
        }
        if exact:
            title["movie"] = dict(exact)
            title["guess"] = dict(exact)
        feed["titles"].append(title)
    return restored


def finish(model_dir: Path, sort_path: Path, audio_path: Path, out: Path, cache_path: Path | None,
           pages_read: int | None, imdb_cache_path: Path | None = None,
           overrides_path: Path | None = DEFAULT_OVERRIDES,
           hand_path: Path | None = hand_added.DEFAULT) -> dict[str, Any]:
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import catalog_model  # noqa: E402

    model = load_model(model_dir)
    titles = {t["title_suggestion_id"]: t for t in model["titles"]}
    # Adult tapes (kept behind the apps' red curtain) and blocked ones (never kept).
    adult_pages = {i["archive_identifier"] for i in model["archive-items"] if i.get("adult")}
    blocked_pages = {i["archive_identifier"] for i in model["archive-items"] if i.get("blocked")}
    pages = {i["archive_identifier"]: i for i in model["archive-items"]}
    rec_pages = {r["recording_id"]: set(r.get("archive_identifiers") or []) for r in model["recordings"]}
    rec_dur = {r["recording_id"]: r.get("duration_seconds") for r in model["recordings"]}
    adult_recs = {rid for rid, pages in rec_pages.items() if pages & adult_pages}
    # Files a person added by hand (data/hand-added.json): kept as they are, always checked in the review app.
    hand_entries = hand_added.load(hand_path)
    hand_recs = {r["recording_id"] for r in model["recordings"] if hand_added.is_listed(r, hand_entries)}
    rows = read_jsonl(sort_path)
    rows_by_rec: dict[str, list[dict[str, Any]]] = {}
    for r in rows:
        rows_by_rec.setdefault(r["recording_id"], []).append(r)

    # A recording is kept when its original file (or, without one, any file) passes.
    keep_recs: set[str] = set()
    dropped: Counter[str] = Counter()
    for rid, group in rows_by_rec.items():
        group.sort(key=lambda r: (r.get("role") != "original", r["verdict"] == "bad"))
        title = titles.get(group[0].get("title_suggestion_id"))
        # The same tape can be on several pages: one tape-looking page is enough.
        on_pages = [pages[p] for p in sorted(rec_pages.get(rid, set()) | {group[0].get("archive_identifier")})
                    if p in pages] or [None]
        on_pages.sort(key=lambda pg: tape_sign(group[0], title, pg) is None)
        why = why_not_kept(group[0], title, on_pages[0], check_tape=True, by_hand=rid in hand_recs,
                           recording_seconds=rec_dur.get(rid))
        if rec_pages.get(rid, set()) & blocked_pages:
            why = "blocked adult tape"
        if why is None:
            keep_recs.add(rid)
        else:
            dropped[re.sub(r" \(.*", "", why)] += 1

    # Genres and art for every movie TMDB matched with some confidence.
    cache: dict[str, Any] = {}
    if cache_path and cache_path.is_file():
        cache = json.loads(cache_path.read_text(encoding="utf-8"))
    want = sorted({c["tmdb_id"] for rid in keep_recs - adult_recs for r in rows_by_rec[rid][:1]
                   for c, conf in [best_candidate(titles.get(r.get("title_suggestion_id")))]
                   if c.get("media_type") == "movie" and c.get("tmdb_id") and conf in {"sure", "likely", "several"}})
    # For files added by hand the list gives the exact IMDb id, so that movie is looked up too.
    token = os.environ.get("TMDB_API_READ_ACCESS_TOKEN")
    hand_tmdb = tmdb_find(sorted({e["imdb_id"] for e in hand_entries if e.get("imdb_id")}), cache, token) \
        if hand_entries else {}
    hand_matches = tmdb_search_hand(hand_entries, cache, token) if hand_entries else {}
    want = sorted(set(want) | set(hand_tmdb.values())
                  | {m["tmdb_id"] for m in hand_matches.values() if m["kind"] == "movie"})
    calls = tmdb_details(want, cache, token)
    # TV matches: hand-added series plus confident TV candidates from the matcher.
    tv_pairs = {(m["tmdb_id"], m.get("season")) for m in hand_matches.values() if m["kind"] == "tv"}
    tv_pairs |= {(c["tmdb_id"], None) for rid in keep_recs - adult_recs
                 for c, conf in [best_candidate(titles.get(rows_by_rec[rid][0].get("title_suggestion_id")))]
                 if c.get("media_type") == "tv" and c.get("tmdb_id") and conf in {"sure", "likely", "several"}}
    calls += tmdb_tv_details(sorted(tv_pairs), cache, token)

    # IMDb's genres for the same movies (see imdb_genres.py); TMDB's are the fallback.
    imdb_cache: dict[str, list[str]] = {}
    if imdb_cache_path and imdb_cache_path.is_file():
        imdb_cache = json.loads(imdb_cache_path.read_text(encoding="utf-8"))
    imdb_lookups = imdb_genres.fetch_missing(
        [(cache.get(str(i)) or {}).get("imdb_id") for i in want], imdb_cache)
    overrides = imdb_genres.load_overrides(overrides_path) if overrides_path else {}
    genre_source: Counter[str] = Counter()

    def genres_of(info: dict[str, Any]) -> list[str]:
        """The movie's genres: a hand-written override, else IMDb's with TMDB's order, else TMDB's."""
        imdb_id = info.get("imdb_id")
        hand = imdb_genres.override_for(overrides, info.get("tmdb_id"), imdb_id)
        if hand is not None:
            genre_source["hand-written override"] += 1
            return hand
        theirs = imdb_cache.get(imdb_id or "")
        genre_source["IMDb" if theirs else "TMDB (nothing from IMDb)"] += 1
        return imdb_genres.merge(info.get("genres") or [], theirs)

    # The bot's call per file: "good" only when it's sure, otherwise "review".
    sure_files: set[str] = set()
    out_rows = []
    for rid in keep_recs:
        for r in rows_by_rec[rid]:
            if r["verdict"] == "bad":
                out_rows.append(r)
                continue
            worries = bot_sure(r, titles.get(r.get("title_suggestion_id")), rid in adult_recs, rid in hand_recs)
            if worries:
                r = dict(r, verdict="review", confidence="low", verdict_why=worries)
            else:
                sure_files.add(r["file_id"])
            out_rows.append(r)
    # Kids' TV / series tapes, home videos, instructional and foreign-language
    # tapes stay only when the bot is sure about them; the rest are left out.
    for rid in sorted(keep_recs - adult_recs - hand_recs):
        group = rows_by_rec[rid]
        if any(r["file_id"] in sure_files for r in group):
            continue
        title = titles.get(group[0].get("title_suggestion_id")) or {}
        # A page title only counts when the page is about this one video.
        page_titles = [(pages.get(p) or {}).get("archive_title") for p in rec_pages.get(rid, set())
                       if 0 < ((pages.get(p) or {}).get("video_file_count") or 0) <= 2]
        feature = is_feature_film(dict(group[0], duration_seconds=max((r.get("duration_seconds") or 0) for r in group)),
                                  title)
        why = unsure_kinds.reason(title.get("display_title"), *page_titles, foreign_check=_foreign_name,
                                  file_names=[r.get("name") for r in group], feature_film=feature)
        if why:
            keep_recs.discard(rid)
            dropped[why + " (not bot sure)"] += 1
    out_rows = [r for r in out_rows if r["recording_id"] in keep_recs]
    out_rows.sort(key=lambda r: (r.get("title") or "").casefold())

    trimmed = trim_model(model, keep_recs)
    out.mkdir(parents=True, exist_ok=True)
    save_model(out, trimmed, {"vhs_movies": len(keep_recs)})
    feed = catalog_model.build_reviewer_feed(str(out))

    # Clean names, genres, and which files the bot is sure about.
    genre_count: Counter[str] = Counter()
    kids_count: Counter[str] = Counter()
    sure_titles = 0
    curtain = 0
    for t in feed["titles"]:
        recs_out = t["un"] + [r for e in t["eds"] for r in e["recs"]]
        if any(r["id"] in adult_recs for r in recs_out):
            # Behind the curtain: title and Archive links only. No pictures,
            # no TMDB guesses (TMDB isn't searched for adult tapes).
            t["adult"] = True
            for r in recs_out:
                r["art"] = []
            t["tmdb"] = {"status": "adult_not_looked_up", "c": []}
            t["raw"] = t["t"]
            t["t"] = clean_title(t["t"])
            t["genres"] = []
            curtain += 1
            continue
        src_title = titles.get(t["id"]) or {}
        cand, conf = best_candidate(src_title)
        info = cache.get(str(cand.get("tmdb_id"))) if cand.get("media_type") == "movie" else \
            tv_info(cache, cand["tmdb_id"], None) if cand.get("media_type") == "tv" and cand.get("tmdb_id") else None
        files = [x for r in t["un"] + [r for e in t["eds"] for r in e["recs"]] for s in r["segs"] for x in s["src"]]
        any_sure = False
        for x in files:
            if x["id"] in sure_files:
                x["ok"] = True
                any_sure = True
        t["raw"] = t["t"]
        # Little kids' tapes go on the TV app's Kids shelf (see kids_tapes.py).
        item_pages = [pages[i] for r in recs_out for i in r.get("items") or [] if i in pages]
        why_kids = kids_tapes.reason(
            [t["raw"], (info or {}).get("title")] + [r.get("name") for r in recs_out]
            + [pg.get("archive_title") for pg in item_pages if 0 < (pg.get("video_file_count") or 0) <= 2],
            overview=(info or {}).get("overview"), genres=(info or {}).get("genres"),
            runtime=(info or {}).get("runtime"), year=(info or {}).get("year"),
            minutes=max([(r.get("dur") or 0) for r in recs_out] or [0]) / 60,
            collections={c for pg in item_pages for c in pg.get("collection") or []})
        if why_kids:
            t["kids"] = True
            kids_count[why_kids.split(" (")[0]] += 1
        if any_sure and info and info.get("type") != "tv":
            t["t"] = info["title"] or cand.get("title") or clean_title(t["t"])
            genres = genres_of(info)
            t["movie"] = dict(info, genres=genres)
            t["genres"] = genres
            sure_titles += 1
            genre_count.update(genres or ["No genre"])
        else:
            t["t"] = clean_title(t["t"])
            if info:
                t["guess"] = dict(info, genres=genres_of(info))    # TMDB's best guess, for the review screen; not confirmed
            t["genres"] = []
        # Added by hand: the list's own IMDb id gives the first TMDB candidate and the name.
        mine = hand_entry_for(t, hand_entries)
        if mine:
            t["hand"] = True
            exact = cache.get(str(hand_tmdb.get(mine.get("imdb_id")))) or hand_info(
                cache, hand_matches.get((mine["page"], hand_added.stem(mine["file"]))))
            if exact and not t.get("movie"):
                t["t"] = exact["title"] or mine["title"]
                t["movie"] = dict(exact, genres=genres_of(exact))
                t["guess"] = dict(exact, genres=genres_of(exact))
                t["genres"] = genres_of(exact)
                cands = t.setdefault("tmdb", {}).setdefault("c", [])
                cands[:] = [c for c in cands if c.get("tmdb_id") != exact["tmdb_id"]]
                cands.insert(0, {"tmdb_id": exact["tmdb_id"], "source": "IMDb id from the list added by hand",
                                 "media_type": exact.get("type", "movie"), "title": exact["title"],
                                 "release_date": exact.get("year"),
                                 "poster": exact.get("poster"), "overview": exact.get("overview"),
                                 "runtime": exact.get("runtime")})
            elif not t.get("movie"):
                t["t"] = mine["title"]
    restored = ensure_hand_added(feed, hand_entries, cache, hand_tmdb, hand_matches)
    if restored:
        print(f"hand-added files restored to the feed: {restored}")
    feed["titles"].sort(key=lambda t: t["t"].casefold())
    feed["summary"] = {
        "pages_read": pages_read, "vhs_movies": len(feed["titles"]), "bot_sure": sure_titles,
        "waiting_for_review": len(feed["titles"]) - sure_titles - curtain,
        "behind_the_curtain": curtain,
        "files": len(out_rows), "genres": dict(genre_count.most_common()),
        "kids_shelf": dict(kids_count.most_common()),
        "genre_source": dict(genre_source.most_common()), "imdb_lookups": imdb_lookups,
        "left_out": dict(dropped.most_common()), "tmdb_detail_lookups": calls,
        "dropped_disc_image_only": len(model.get("dropped", [])),
    }
    # The list outgrew the review app's memory (35 MB, Dec 7 2026): strip
    # everything the apps don't read before writing. tv_feed below only
    # picks fields the slim keeps, and the DVD merge reads the written file
    # (rec art/cat stay).
    catalog_model.slim_reviewer_feed(feed)
    (out / "reviewer-feed.json").write_text(json.dumps(feed, ensure_ascii=False, separators=(",", ":")),
                                            encoding="utf-8")
    (out / "tv-feed.json").write_text(json.dumps(tv_feed(feed), ensure_ascii=False, separators=(",", ":")),
                                      encoding="utf-8")
    write_jsonl(out / "auto-sort.jsonl", out_rows)
    keep_files = {r["file_id"] for r in out_rows}
    write_jsonl(out / "audio-checks.jsonl", [a for a in read_jsonl(audio_path) if a.get("file_id") in keep_files])
    if imdb_cache_path:
        (out / "imdb-genres.json").write_text(json.dumps(imdb_cache, ensure_ascii=False, sort_keys=True), encoding="utf-8")
    if cache_path:
        (out / "tmdb-movies.json").write_text(json.dumps(cache, ensure_ascii=False, sort_keys=True), encoding="utf-8")
    (out / "summary.json").write_text(json.dumps(feed["summary"], indent=2, ensure_ascii=False) + "\n")
    return feed["summary"]


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = ap.add_subparsers(dest="step", required=True)
    k = sub.add_parser("keep-long", help="drop everything under 40 minutes, split, TV, openings, DVD/Blu-ray")
    k.add_argument("--model-dir", required=True)
    f = sub.add_parser("finish", help="keep only VHS movies and write the movie list")
    f.add_argument("--model-dir", required=True)
    f.add_argument("--auto-sort", required=True)
    f.add_argument("--audio", required=True)
    f.add_argument("--output-dir", required=True)
    f.add_argument("--tmdb-cache", help="earlier tmdb-movies.json (genres already looked up)")
    f.add_argument("--imdb-cache", help="earlier imdb-genres.json (IMDb genres already looked up)")
    f.add_argument("--genre-overrides", default=str(DEFAULT_OVERRIDES), help="hand-written genres per movie")
    f.add_argument("--pages-read", type=int)
    a = ap.parse_args()
    if a.step == "keep-long":
        s = keep_long(Path(a.model_dir))
    else:
        s = finish(Path(a.model_dir), Path(a.auto_sort), Path(a.audio), Path(a.output_dir),
                   Path(a.tmdb_cache) if a.tmdb_cache else None, a.pages_read,
                   Path(a.imdb_cache) if a.imdb_cache else None, Path(a.genre_overrides))
    s["built_at"] = datetime.now(timezone.utc).isoformat(timespec="seconds")
    print(json.dumps(s, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
