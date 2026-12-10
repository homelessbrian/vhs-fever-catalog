"""Tests for scripts/merge_dvd_feed.py: folding the DVD fragment into the VHS list."""
import copy
import json
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))

import merge_dvd_feed as m  # noqa: E402


def src(fid, name="Casablanca (2000 DVD).mp4", fmt="DVD", ok=False):
    d = {"id": fid, "n": name, "item": "dvd-page", "role": "original", "fmt": fmt,
         "url": "https://archive.org/download/dvd-page/" + name, "play": True, "dur": 6000}
    if ok:
        d["ok"] = True
    return d


def rec(rid, name="Casablanca (2000 DVD).mp4", cat="dvd_release", srcs=None, art=None):
    return {"id": rid, "name": name, "cat": cat, "why": [], "flags": [], "dur": 6000,
            "parts": 1, "items": ["dvd-page"], "also": [name], "ver": None, "notes": [],
            "ident": "md5", "art": art or [],
            "segs": [{"o": 1, "dur": 6000, "src": srcs or [src("f1", name)]}]}


def title(tid, t, eds=None, un=None, guess=True):
    d = {"id": tid, "t": t, "tmdb": {"status": "one_likely_candidate", "c": []},
         "eds": eds or [], "un": un or [], "cats": [], "nrec": 0, "nsrc": 0}
    if guess:
        d["guess"] = {"tmdb_id": 123, "title": t, "genres": []}
    return d


def dvd_title(tid="vhsf-title-dvd", t="Casablanca"):
    return title(tid, t, un=[rec("r-dvd")])


def dvd_rows():
    return [{"file_id": "f1", "recording_id": "r-dvd", "name": "Casablanca (2000 DVD).mp4",
             "format": "DVD", "shelf": "dvd_release", "kind": "movie", "verdict": "review",
             "confidence": "medium",
             "verdict_why": ["several possible TMDB matches"]}]


def vhs_feed():
    vhs = title("vhsf-title-vhs", "Bambi", eds=[{"id": "e-vhs", "media": "VHS", "year": "1989",
                                                 "notes": [], "flags": [],
                                                 "recs": [rec("r-vhs", "Bambi (1989 VHS).mp4", "vhs_release",
                                                              [src("f-vhs", "Bambi (1989 VHS).mp4", "VHS")])]}])
    vhs["movie"] = {"tmdb_id": 3170, "title": "Bambi", "genres": ["Animation"]}
    vhs["genres"] = ["Animation"]
    return {"generated_at": "2026-12-06T00:00:00Z", "summary": {}, "titles": [vhs]}


class MergeFeed(unittest.TestCase):
    def test_new_dvd_title_is_appended_and_stamped(self):
        feed = vhs_feed()
        stats = m.merge_feed(feed, {"titles": [dvd_title()]})
        self.assertEqual(stats["dvd_titles_new"], 1)
        self.assertEqual(len(feed["titles"]), 2)
        dvd = [t for t in feed["titles"] if t["id"] == "vhsf-title-dvd"][0]
        self.assertEqual(dvd["fmt"], "DVD")
        self.assertIsNone(dvd.get("movie"))   # a guess, not a confirmed movie
        self.assertEqual([t["t"] for t in feed["titles"]], ["Bambi", "Casablanca"])  # sorted by name

    def test_dvd_of_a_film_already_listed_is_a_second_copy(self):
        # Same title id as the VHS title: the DVD edition joins it, no second listing.
        feed = vhs_feed()
        dvd = title("vhsf-title-vhs", "Bambi",
                    eds=[{"id": "e-dvd", "media": "DVD", "year": "2000", "notes": [], "flags": [],
                          "recs": [rec("r-dvd", "Bambi (2000 DVD).mp4", "dvd_release")]}],
                    guess=False)
        stats = m.merge_feed(feed, {"titles": [dvd]})
        self.assertEqual((stats["dvd_titles_new"], stats["dvd_titles_merged"]), (0, 1))
        self.assertEqual(len(feed["titles"]), 1)
        t = feed["titles"][0]
        self.assertEqual(t["fmt"], "DVD")
        self.assertEqual([e["media"] for e in t["eds"]], ["VHS", "DVD"])  # VHS edition still first
        self.assertEqual(t["nrec"], 2)
        self.assertEqual(t["movie"]["tmdb_id"], 3170)  # the VHS copy's confirmed movie stays

    def test_merge_is_idempotent(self):
        feed = vhs_feed()
        frag = {"titles": [dvd_title()]}
        m.merge_feed(feed, copy.deepcopy(frag))
        first = json.dumps(feed, sort_keys=True)
        stats = m.merge_feed(feed, copy.deepcopy(frag))
        self.assertEqual((stats["dvd_titles_new"], stats["dvd_recs_added"]), (0, 0))
        self.assertEqual(json.dumps(feed, sort_keys=True), first)


class VerifyFragment(unittest.TestCase):
    def test_good_fragment_passes(self):
        self.assertEqual(m.verify_fragment({"titles": [dvd_title()]}, dvd_rows()), [])

    def test_row_for_a_title_less_recording_passes(self):
        # finish emits rows for recordings with no title suggestion (an
        # unnamed file), which never land in a title; the Video Fever run publishes
        # those rows too, so the check must not refuse the fragment for them.
        rows = dvd_rows() + [{"file_id": "f-orphan", "recording_id": "r-orphan",
                              "name": "__.mp4", "format": "DVD", "verdict": "review",
                              "confidence": "medium", "verdict_why": ["no title"]}]
        self.assertEqual(m.verify_fragment({"titles": [dvd_title()]}, rows), [])

    def test_bot_sure_file_is_allowed(self):
        # A confident DVD match is bot-sure now: an "ok" file waits in Bot
        # sure for Brian's final review instead of being refused.
        good = dvd_title()
        good["un"][0]["segs"][0]["src"][0]["ok"] = True
        self.assertEqual(m.verify_fragment({"titles": [good]}, dvd_rows()), [])

    def test_good_verdict_row_is_allowed(self):
        rows = dvd_rows()
        rows[0]["verdict"] = "good"
        self.assertEqual(m.verify_fragment({"titles": [dvd_title()]}, rows), [])

    def test_videotapes_art_is_refused(self):
        bad = dvd_title()
        bad["un"][0]["art"] = [{"url": "https://videotapes.io/covers/x.jpg", "role": "vhs_front",
                                "name": "x.jpg", "source": "videotapes.io"}]
        problems = m.verify_fragment({"titles": [bad]}, dvd_rows())
        self.assertTrue(any("videotapes.io" in p for p in problems))

    def test_tmdb_poster_art_passes(self):
        good = dvd_title()
        good["un"][0]["art"] = [{"url": "https://image.tmdb.org/t/p/w342/x.jpg", "role": "unknown",
                                 "name": "x.jpg", "source": "TMDB poster (backup, not the real box)"}]
        self.assertEqual(m.verify_fragment({"titles": [good]}, dvd_rows()), [])


class MergeEndToEnd(unittest.TestCase):
    def test_merge_writes_site_files_and_summary(self):
        with tempfile.TemporaryDirectory() as d:
            site = Path(d) / "site"
            site.mkdir()
            dvd_dir = Path(d) / "dvd"
            dvd_dir.mkdir()
            feed = vhs_feed()
            (site / "reviewer-feed.json").write_text(json.dumps(feed))
            (site / "auto-sort.jsonl").write_text(json.dumps(
                {"file_id": "f-vhs", "format": "VHS", "verdict": "good"}) + "\n")
            (site / "audio-checks.jsonl").write_text(json.dumps({"file_id": "f-vhs", "verdict": "ok"}) + "\n")
            (site / "summary.json").write_text(json.dumps(
                {"vhs_movies": 1, "bot_sure": 1, "behind_the_curtain": 0, "files": 1}))
            model_audio = Path(d) / "model-audio.jsonl"
            model_audio.write_text(json.dumps({"file_id": "f-vhs", "verdict": "ok"}) + "\n")
            (dvd_dir / "dvd-feed.json").write_text(json.dumps({"titles": [dvd_title()]}))
            (dvd_dir / "auto-sort.jsonl").write_text("\n".join(json.dumps(r) for r in dvd_rows()) + "\n")
            (dvd_dir / "audio-checks.jsonl").write_text(json.dumps({"file_id": "f1", "verdict": "ok"}) + "\n")
            stats = m.merge(site, model_audio, dvd_dir)
            self.assertEqual(stats["dvd_titles_new"], 1)
            merged = json.loads((site / "reviewer-feed.json").read_text())
            self.assertEqual(len(merged["titles"]), 2)
            tv = json.loads((site / "tv-feed.json").read_text())
            self.assertEqual(len(tv["titles"]), 2)  # the TV list is rebuilt from the merged list
            rows = [json.loads(x) for x in (site / "auto-sort.jsonl").read_text().splitlines() if x.strip()]
            self.assertEqual({r["file_id"] for r in rows}, {"f-vhs", "f1"})
            self.assertEqual(json.loads(model_audio.read_text().splitlines()[1])["file_id"], "f1")
            summary = json.loads((site / "summary.json").read_text())
            self.assertEqual((summary["vhs_movies"], summary["waiting_for_review"], summary["files"]), (2, 1, 2))
            self.assertEqual((summary["dvd_titles"], summary["dvd_files"]), (1, 1))

    def test_check_mode_writes_nothing(self):
        with tempfile.TemporaryDirectory() as d:
            dvd_dir = Path(d) / "dvd"
            dvd_dir.mkdir()
            (dvd_dir / "dvd-feed.json").write_text(json.dumps({"titles": [dvd_title()]}))
            (dvd_dir / "auto-sort.jsonl").write_text("\n".join(json.dumps(r) for r in dvd_rows()) + "\n")
            out = m.check(dvd_dir)
            self.assertEqual(out["dvd_titles"], 1)
            self.assertEqual(out["dvd_titles_with_movie"], 0)
            self.assertEqual(out["dvd_ok_files"], 0)
            self.assertEqual(sorted(p.name for p in dvd_dir.iterdir()),
                             ["auto-sort.jsonl", "dvd-feed.json"])

    def test_no_videotapes_client_in_the_dvd_path(self):
        # Guard: the DVD path (model, sort, finish, merge) must never call
        # the videotapes client. Naming the site in prose or in the merge's
        # own refuse-check is fine; importing or calling it is not.
        scripts = ROOT / "scripts"
        for name in ("catalog_model.py", "auto_sort.py", "vhs_movies.py", "merge_dvd_feed.py",
                     "tape_copies.py", "discover_dvd_items.py"):
            text = (scripts / name).read_text()
            self.assertNotIn("videotapes_client", text, name)
            self.assertNotIn("import videotapes", text, name)
            self.assertNotIn("https://videotapes", text, name)
            self.assertNotIn("http://videotapes", text, name)


class MergeFragment(unittest.TestCase):
    def write_slice(self, base, name, titles, rows, audio, titles_rows, dropped):
        d = Path(base) / name
        d.mkdir()
        (d / "dvd-feed.json").write_text(json.dumps({"titles": titles, "summary": {}}))
        (d / "auto-sort.jsonl").write_text("".join(json.dumps(r) + "\n" for r in rows))
        (d / "audio-checks.jsonl").write_text("".join(json.dumps(r) + "\n" for r in audio))
        (d / "titles.jsonl").write_text("".join(json.dumps(r) + "\n" for r in titles_rows))
        (d / "dropped.jsonl").write_text("".join(json.dumps(r) + "\n" for r in dropped))
        return d

    def slice_a(self):
        return {
            "titles": [dvd_title()],
            "rows": dvd_rows(),
            "audio": [{"file_id": "f1", "verdict": "ok"}],
            "titles_rows": [{"title_suggestion_id": "vhsf-title-sugg-casa",
                             "display_title": "Casablanca",
                             "tmdb": {"status": "one_likely_candidate", "confidence": "likely"}}],
            "dropped": [{"archive_identifier": "iso-only-a", "archive_title": "Iso Only",
                         "reason": "disc image in a zip only — the app can't unpack it"}],
        }

    def slice_b(self):
        bambi = title("vhsf-title-dvd2", "Bambi",
                      un=[rec("r-dvd2", "Bambi (2000 DVD).mp4",
                              srcs=[src("f2", "Bambi (2000 DVD).mp4")])])
        rows = [{"file_id": "f2", "recording_id": "r-dvd2", "name": "Bambi (2000 DVD).mp4",
                 "format": "DVD", "shelf": "dvd_release", "kind": "movie", "verdict": "review",
                 "confidence": "medium", "verdict_why": ["the bot is sure about this one"]}]
        return {
            "titles": [bambi],
            "rows": rows,
            "audio": [{"file_id": "f2", "verdict": "ok"}],
            "titles_rows": [{"title_suggestion_id": "vhsf-title-sugg-bambi",
                             "display_title": "Bambi",
                             "tmdb": {"status": "one_likely_candidate", "confidence": "sure"}}],
            "dropped": [{"archive_identifier": "iso-only-b", "archive_title": "Iso Only B",
                         "reason": "disc image in a zip only — the app can't unpack it"}],
        }

    def test_first_slice_creates_the_committed_data(self):
        with tempfile.TemporaryDirectory() as d:
            existing = Path(d) / "dvd"
            existing.mkdir()
            a = self.slice_a()
            sl = self.write_slice(d, "slice", a["titles"], a["rows"], a["audio"],
                                  a["titles_rows"], a["dropped"])
            stats = m.merge_fragment(existing, sl)
            self.assertEqual(stats["merged_titles"], 1)
            feed = json.loads((existing / "dvd-feed.json").read_text())
            self.assertEqual([t["id"] for t in feed["titles"]], ["vhsf-title-dvd"])
            self.assertEqual(feed["summary"]["dropped_disc_image_only"], 1)
            rows = [json.loads(x) for x in (existing / "auto-sort.jsonl").read_text().splitlines()]
            self.assertEqual([r["file_id"] for r in rows], ["f1"])

    def test_second_slice_keeps_the_first(self):
        with tempfile.TemporaryDirectory() as d:
            existing = Path(d) / "dvd"
            existing.mkdir()
            a, b = self.slice_a(), self.slice_b()
            m.merge_fragment(existing, self.write_slice(
                d, "s1", a["titles"], a["rows"], a["audio"], a["titles_rows"], a["dropped"]))
            stats = m.merge_fragment(existing, self.write_slice(
                d, "s2", b["titles"], b["rows"], b["audio"], b["titles_rows"], b["dropped"]))
            self.assertEqual(stats["merged_titles"], 2)
            feed = json.loads((existing / "dvd-feed.json").read_text())
            self.assertEqual({t["t"] for t in feed["titles"]}, {"Bambi", "Casablanca"})
            self.assertEqual(feed["summary"]["dropped_disc_image_only"], 2)
            rows = [json.loads(x) for x in (existing / "auto-sort.jsonl").read_text().splitlines()]
            self.assertEqual({r["file_id"] for r in rows}, {"f1", "f2"})
            audio = [json.loads(x) for x in (existing / "audio-checks.jsonl").read_text().splitlines()]
            self.assertEqual({r["file_id"] for r in audio}, {"f1", "f2"})
            titles = [json.loads(x) for x in (existing / "titles.jsonl").read_text().splitlines()]
            self.assertEqual({r["title_suggestion_id"] for r in titles},
                             {"vhsf-title-sugg-casa", "vhsf-title-sugg-bambi"})

    def test_same_film_second_slice_is_a_second_copy(self):
        with tempfile.TemporaryDirectory() as d:
            existing = Path(d) / "dvd"
            existing.mkdir()
            a = self.slice_a()
            m.merge_fragment(existing, self.write_slice(
                d, "s1", a["titles"], a["rows"], a["audio"], a["titles_rows"], a["dropped"]))
            # Same film, another DVD edition of it.
            again = title("vhsf-title-dvd", "Casablanca",
                          eds=[{"id": "e-dvd2", "media": "DVD", "year": "2001", "notes": [],
                                "flags": [],
                                "recs": [rec("r-dvd-2", "Casablanca (2001 DVD).mp4",
                                             srcs=[src("f3", "Casablanca (2001 DVD).mp4")])]}],
                          guess=False)
            rows = [{"file_id": "f3", "recording_id": "r-dvd-2", "name": "Casablanca (2001 DVD).mp4",
                     "format": "DVD", "shelf": "dvd_release", "kind": "movie",
                     "verdict": "review", "confidence": "medium", "verdict_why": ["new slice"]}]
            stats = m.merge_fragment(existing, self.write_slice(
                d, "s2", [again], rows, [{"file_id": "f3", "verdict": "ok"}],
                a["titles_rows"], []))
            self.assertEqual((stats["dvd_titles_new"], stats["dvd_titles_merged"]), (0, 1))
            feed = json.loads((existing / "dvd-feed.json").read_text())
            self.assertEqual(len(feed["titles"]), 1)  # still one listing
            self.assertEqual(len(feed["titles"][0]["eds"]), 1)
            self.assertEqual(feed["titles"][0]["nrec"], 2)

    def test_titles_union_prefers_the_slice(self):
        with tempfile.TemporaryDirectory() as d:
            existing = Path(d) / "dvd"
            existing.mkdir()
            a = self.slice_a()
            m.merge_fragment(existing, self.write_slice(
                d, "s1", a["titles"], a["rows"], a["audio"], a["titles_rows"], a["dropped"]))
            fresher = [{"title_suggestion_id": "vhsf-title-sugg-casa",
                        "display_title": "Casablanca",
                        "tmdb": {"status": "one_likely_candidate", "confidence": "sure"}}]
            m.merge_fragment(existing, self.write_slice(
                d, "s2", a["titles"], a["rows"], a["audio"], fresher, []))
            titles = [json.loads(x) for x in (existing / "titles.jsonl").read_text().splitlines()]
            self.assertEqual(len(titles), 1)
            self.assertEqual(titles[0]["tmdb"]["confidence"], "sure")

    def test_merge_is_idempotent(self):
        with tempfile.TemporaryDirectory() as d:
            existing = Path(d) / "dvd"
            existing.mkdir()
            a = self.slice_a()
            sl = self.write_slice(d, "s1", a["titles"], a["rows"], a["audio"],
                                  a["titles_rows"], a["dropped"])
            m.merge_fragment(existing, sl)
            before = {p.name: p.read_bytes() for p in existing.iterdir()}
            stats = m.merge_fragment(existing, sl)
            self.assertEqual(stats["merged_titles"], 1)
            after = {p.name: p.read_bytes() for p in existing.iterdir()}
            # The feed summary carries a fresh timestamp, so compare the rest.
            self.assertEqual({k: v for k, v in before.items() if k != "dvd-feed.json"},
                             {k: v for k, v in after.items() if k != "dvd-feed.json"})
            feed = json.loads((existing / "dvd-feed.json").read_text())
            self.assertEqual(len(feed["titles"]), 1)

    def test_slice_with_bot_sure_file_merges(self):
        # A slice whose confident matches are bot-sure folds in like any
        # other slice; only videotapes.io art still refuses a slice.
        with tempfile.TemporaryDirectory() as d:
            existing = Path(d) / "dvd"
            existing.mkdir()
            good = dvd_title()
            good["un"][0]["segs"][0]["src"][0]["ok"] = True
            sl = self.write_slice(d, "good", [good], dvd_rows(),
                                  [{"file_id": "f1", "verdict": "ok"}], [], [])
            m.merge_fragment(existing, sl)
            self.assertTrue((existing / "dvd-feed.json").is_file())


if __name__ == "__main__":
    unittest.main()
