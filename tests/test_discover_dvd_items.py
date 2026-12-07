import argparse
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import discover_dvd_items as dd  # noqa: E402


def doc(ident, title, date, cols=("dvd",), **extra):
    return {"identifier": ident, "title": title, "addeddate": date, "collection": list(cols), **extra}


class SourceListTest(unittest.TestCase):
    def test_six_sources_each_with_its_own_query(self):
        self.assertEqual(len(dd.SOURCES), 6)
        keys = [k for k, _q, _d in dd.SOURCES]
        self.assertEqual(len(set(keys)), 6)
        queries = [q for _k, q, _d in dd.SOURCES]
        self.assertIn("collection:feature_films", queries[0])
        self.assertIn("collection:opensource_movies", queries[1])
        self.assertIn("collection:dvd", queries[2])
        self.assertIn("collection:dvdtray", queries[3])
        self.assertIn("title:dvd", queries[4])
        self.assertIn("dvdrip", queries[5])


class FirstGuessTest(unittest.TestCase):
    def test_dvd_rip_title_is_dvd(self):
        g = dd.dvd_first_guess(doc("a", "Big (1988) DVDRip", "2021-01-01T00:00:00Z"))
        self.assertEqual(g["format_guess"], "DVD")

    def test_plain_dvd_in_title_is_dvd(self):
        g = dd.dvd_first_guess(doc("a", "Big (1988) DVD", "2021-01-01T00:00:00Z"))
        self.assertEqual(g["format_guess"], "DVD")

    def test_dvd_wins_over_vhs_when_both_are_named(self):
        g = dd.dvd_first_guess(doc("a", "Big (1988) VHS to DVD transfer", "2021-01-01T00:00:00Z"))
        self.assertEqual(g["format_guess"], "DVD")

    def test_plain_vhs_title_stays_vhs(self):
        g = dd.dvd_first_guess(doc("a", "Big (1988) VHS Rip", "2021-01-01T00:00:00Z"))
        self.assertEqual(g["format_guess"], "VHS")

    def test_trailer_kind_still_guessed(self):
        g = dd.dvd_first_guess(doc("a", "Big (1988) DVD Trailer", "2021-01-01T00:00:00Z"))
        self.assertEqual(g["kind_guess"], "trailers")


class DvdSignalsTest(unittest.TestCase):
    def test_video_ts_folder_and_vob(self):
        meta = {"files": [{"name": "VIDEO_TS/VIDEO_TS.IFO"}, {"name": "VIDEO_TS/VTS_01_1.VOB"},
                          {"name": "movie.mp4"}],
                "metadata": {"runtime": "1:47:00"}}
        s = dd.dvd_signals(meta)
        self.assertTrue(s["has_video_ts"])
        self.assertTrue(s["has_vob"])
        self.assertFalse(s["has_iso"])
        self.assertTrue(s["looks_like_dvd"])
        self.assertEqual(s["runtime_minutes"], 107.0)
        self.assertTrue(s["full_length"])

    def test_iso_and_dvdrip_filename(self):
        meta = {"files": [{"name": "Big.1988.DVDRip.iso"}, {"name": "cover.jpg"}],
                "metadata": {"runtime": "6420"}}
        s = dd.dvd_signals(meta)
        self.assertTrue(s["has_iso"])
        self.assertTrue(s["dvdrip_in_filename"])
        self.assertTrue(s["looks_like_dvd"])
        self.assertEqual(s["runtime_minutes"], 107.0)

    def test_zipped_disc_image(self):
        meta = {"files": [{"name": "The_Actress_REG4ISO.zip"}, {"name": "Title Menu.mp4"}],
                "metadata": {}}
        s = dd.dvd_signals(meta)
        self.assertTrue(s["has_dvd_zip"])
        self.assertTrue(s["looks_like_dvd"])

    def test_plain_zip_is_not_a_dvd(self):
        meta = {"files": [{"name": "extras.zip"}, {"name": "movie.mp4"}], "metadata": {}}
        s = dd.dvd_signals(meta)
        self.assertFalse(s["has_dvd_zip"])
        self.assertFalse(s["looks_like_dvd"])

    def test_plain_long_mp4_is_not_a_dvd(self):
        meta = {"files": [{"name": "Big.1988.mp4"}], "metadata": {"runtime": "1:47:00"}}
        s = dd.dvd_signals(meta)
        self.assertFalse(s["looks_like_dvd"])
        self.assertTrue(s["full_length"])

    def test_short_clip_is_not_full_length(self):
        meta = {"files": [{"name": "clip.mp4"}], "metadata": {"runtime": "0:03:30"}}
        s = dd.dvd_signals(meta)
        self.assertEqual(s["runtime_minutes"], 3.5)
        self.assertFalse(s["full_length"])

    def test_no_files_and_no_runtime(self):
        s = dd.dvd_signals({"files": [], "metadata": {}})
        self.assertFalse(s["looks_like_dvd"])
        self.assertIsNone(s["runtime_minutes"])
        self.assertFalse(s["full_length"])

    def test_runtime_parsing(self):
        self.assertEqual(dd.parse_runtime("1:47:00"), 107.0)
        self.assertEqual(dd.parse_runtime("47:00"), 47.0)
        self.assertEqual(dd.parse_runtime(6420), 107.0)
        self.assertIsNone(dd.parse_runtime(None))
        self.assertIsNone(dd.parse_runtime("unknown"))


class RunTest(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.pages = {
            "collection:feature_films AND mediatype:movies": [
                doc("f1", "Big (1988) DVDRip", "2021-01-01T00:00:00Z", cols=("feature_films",)),
                doc("f2", "Willow (1988) DVD", "2021-01-02T00:00:00Z", cols=("feature_films",)),
            ],
            "collection:dvd AND mediatype:movies": [
                doc("f1", "Big (1988) DVDRip", "2021-01-01T00:00:00Z", cols=("dvd",)),
            ],
        }
        self.meta_calls = []

    def fake_fetch(self, query, page, rows):
        if page > 1:
            return []
        return list(self.pages.get(query, []))

    def fake_meta(self, ident):
        self.meta_calls.append(ident)
        return {"files": [{"name": "VIDEO_TS/VTS_01_1.VOB"}], "metadata": {"runtime": "1:47:00"}}

    def args(self, **kw):
        base = dict(output_dir=str(self.tmp / "out"), sources=["feature_films", "dvd"],
                    rows=200, max_pages=5, delay=0, sample=1, full=False)
        base.update(kw)
        return argparse.Namespace(**base)

    def test_one_run_per_source_with_separate_known_files(self):
        summary = dd.run(self.args(), self.fake_fetch, lambda q, f: [], self.fake_meta)
        self.assertEqual(summary["total_items_known"], 2)
        self.assertEqual(summary["total_new_this_run"], 3)  # f1 counted once per source
        self.assertEqual(summary["sources"]["feature_films"]["items_known"], 2)
        self.assertEqual(summary["sources"]["dvd"]["items_known"], 1)
        self.assertEqual(summary["sources"]["feature_films"]["dvd_format_guesses"], 2)
        self.assertEqual(summary["sources"]["feature_films"]["sample_looks_like_dvd"], 1)
        known = self.tmp / "out" / "known"
        self.assertTrue((known / "feature_films.jsonl").is_file())
        self.assertTrue((known / "dvd.jsonl").is_file())
        combined = [json.loads(x) for x in (self.tmp / "out" / "dvd-items.jsonl").read_text().splitlines()]
        self.assertEqual({r["identifier"] for r in combined}, {"f1", "f2"})
        f1 = next(r for r in combined if r["identifier"] == "f1")
        self.assertEqual(sorted(f1["sources"]), ["dvd", "feature_films"])

    def test_second_run_stops_when_a_page_is_all_known(self):
        dd.run(self.args(), self.fake_fetch, lambda q, f: [], self.fake_meta)
        calls = []

        def counting_fetch(query, page, rows):
            calls.append((query, page))
            return self.fake_fetch(query, page, rows)

        summary = dd.run(self.args(), counting_fetch, lambda q, f: [], self.fake_meta)
        self.assertEqual(summary["total_new_this_run"], 0)
        self.assertEqual(summary["sources"]["feature_films"]["stopped_because"],
                         "caught up with items seen before")
        # One page per source, then stop: no page 2 fetched.
        self.assertEqual(calls, [("collection:feature_films AND mediatype:movies", 1),
                                 ("collection:dvd AND mediatype:movies", 1)])


if __name__ == "__main__":
    unittest.main()
