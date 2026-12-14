"""Regression tests for the Title -> Edition -> Recording -> Source model.

All fixtures are real Internet Archive file entries (tests/fixtures/
archive_real_items.json), captured 2026-11-24. The main proof case is
``fun-and-fancy-free-1997-vhs``, an item titled "All Animated VHS and DVD
Capture (Hauppauge USB-Live 2)" that holds hundreds of unrelated movies.
"""
import json
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))

from catalog_model import DISC_IMAGE_ONLY_REASON, archive_file_id, build, interpret_filename, summarize  # noqa: E402

FIXTURE = json.loads((ROOT / "tests/fixtures/archive_real_items.json").read_text(encoding="utf-8"))
DISNEY = "fun-and-fancy-free-1997-vhs"


def model():
    return build(FIXTURE["items"])


def editions_by(m, title, media, year):
    return [e for e in m["editions"]
            if e["display_title"] == title and e["media_format"] == media and e["release_year"] == year]


def recordings_of(m, edition):
    ids = set(edition["recording_ids"])
    return [r for r in m["recordings"] if r["recording_id"] in ids]


class FilenameInterpretation(unittest.TestCase):
    def test_vhs_release_with_version(self):
        i = interpret_filename("101 Dalmatians (1992 VHS) (Version 1).mp4")
        self.assertEqual(i["title"], "101 Dalmatians")
        self.assertEqual(i["media_format"], "VHS")
        self.assertEqual(i["release_year"], "1992")
        self.assertEqual(i["version_label"], "1")
        # The bracket year is the tape's year, never the film's year.
        self.assertIsNone(i["work_year"])

    def test_archive_derivative_suffix(self):
        i = interpret_filename("A Bug's Life (1999 VHS) (Version 2).ia.mp4")
        self.assertEqual(i["title"], "A Bug's Life")
        self.assertEqual(i["archive_derivative_suffix"], ".ia")
        self.assertEqual(i["version_label"], "2")

    def test_dvd_is_not_vhs(self):
        i = interpret_filename("101 Dalmatians (2015 DVD).mp4")
        self.assertEqual(i["media_format"], "DVD")

    def test_dvdrip_is_a_dvd(self):
        # The scene tags are stripped before the media is read, so the rip
        # marker is the only format signal left.
        i = interpret_filename("Casablanca dvdrip.mp4")
        self.assertEqual(i["media_format"], "DVD")
        self.assertIn("format_from_dvdrip_in_filename", i["flags"])
        self.assertNotIn("no_media_format_in_filename", i["flags"])
        # Underscore-separated scene names: \b misses "DVDRIP_350MB".
        i = interpret_filename("500.days.of.summer_[2009]_English_DVDRIP_350MB_www.MoviePARK.in.mkv")
        self.assertEqual(i["media_format"], "DVD")

    def test_meaningful_parentheses_kept_as_title_qualifier(self):
        i = interpret_filename("101 Dalmatians (Live Action) (1997 VHS) (Version 2).mp4")
        self.assertEqual(i["title"], "101 Dalmatians")
        self.assertEqual(i["title_qualifiers"], ["Live Action"])

    def test_notes_after_release_are_edition_notes(self):
        i = interpret_filename("A Bug's Life (2003 DVD) (Widescreen Edition).mp4")
        self.assertEqual(i["edition_notes"], ["Widescreen Edition"])
        self.assertEqual(i["title_qualifiers"], [])

    def test_malformed_year_is_flagged_not_guessed(self):
        i = interpret_filename("A Bug's Life (199 VHS) (Version 2).mp4")
        self.assertIsNone(i["release_year"])
        self.assertIn("release_year_malformed", i["flags"])

    def test_irregular_media_case_flagged(self):
        i = interpret_filename("A Goofy Movie (2000 vHS).mp4")
        self.assertEqual(i["media_format"], "VHS")
        self.assertIn("media_label_irregular_case", i["flags"])

    def test_stray_parenthesis_flagged(self):
        i = interpret_filename("An Extremely Goofy Movie (2000 VHS)( (Version 2).mp4")
        self.assertIn("unbalanced_parentheses", i["flags"])

    def test_part_numbers(self):
        i = interpret_filename("101 Dalmatians (1992 VHS) (Version 2) - 01of20.ia.mp4")
        self.assertEqual((i["part_index"], i["part_total"]), (1, 20))
        i = interpret_filename("Alice in Wonderland (1996 VHS) part 11.mp4")
        self.assertEqual(i["part_index"], 11)

    def test_leading_film_year(self):
        i = interpret_filename("(1955b) Godzilla Raids Again.mp4")
        self.assertEqual(i["title"], "Godzilla Raids Again")
        self.assertEqual(i["work_year"], "1955")
        self.assertIn("year_has_letter_suffix", i["flags"])
        self.assertIsNone(i["media_format"])

    def test_tv_episode(self):
        i = interpret_filename("Gullah.Gullah.Island.S01E15.The.School.Show.CBS.WEB-DL.AAC2.0.x264.mp4")
        self.assertEqual(i["title"], "Gullah Gullah Island")
        self.assertEqual((i["season"], i["episode"]), (1, 15))
        self.assertIn("web_download_not_tape", i["flags"])
        self.assertIsNone(i["media_format"])

    def test_unknown_or_unusable_names_flagged(self):
        i = interpret_filename("Richard Scarry's Busy Town/Disk 2/9.ogv")
        self.assertIsNone(i["title"])
        self.assertIn("no_usable_title", i["flags"])
        self.assertIn("file_in_subfolder", i["flags"])
        self.assertIn("no_media_format_in_filename", interpret_filename("My Movie 259.mp4")["flags"])

    def test_tape_without_stated_format(self):
        i = interpret_filename("Mickeys Christmas Carol Walt Disney Mini-Classics 1983 Tape.mpg")
        self.assertEqual(i["release_year"], "1983")
        self.assertEqual(i["media_format"], "TAPE_UNSPECIFIED")


class Categories(unittest.TestCase):
    def rec(self, name):
        return build([{"identifier": "x", "title": "x", "files": [
            {"name": name, "source": "original", "format": "MPEG4", "md5": "m" + name}]}])["recordings"][0]

    def test_categories(self):
        self.assertEqual(self.rec("Peter Pan (1998 VHS).mp4")["catalog_category"], "vhs_release")
        self.assertEqual(self.rec("101 Dalmatians (2015 DVD).mp4")["catalog_category"], "dvd_release")
        self.assertEqual(self.rec("Casablanca (2000 Blu-ray).mp4")["catalog_category"], "other_media_release")
        self.assertEqual(self.rec("Opening to Toy Story 1996 VHS.mp4")["catalog_category"], "vhs_opening_or_previews")
        r = self.rec("Blue's Spooky Adventures (Fanmade VHS)_2.mp4")
        self.assertEqual(r["catalog_category"], "manual_review")
        self.assertIn("fan-made, not an official release", r["category_reasons"])
        r = self.rec("Gullah.Gullah.Island.S01E15.The.School.Show.CBS.WEB-DL.AAC2.0.x264.mp4")
        self.assertEqual(r["catalog_category"], "manual_review")
        self.assertIn("web download, not a tape", r["category_reasons"])
        self.assertEqual(self.rec("Toy Story (1995).mp4")["catalog_category"], "manual_review")
        r = self.rec("A Bug's Life (199 VHS) (Version 2).mp4")
        self.assertEqual(r["catalog_category"], "manual_review")
        self.assertIn("release year in filename is malformed", r["category_reasons"])


class VideoTsGrouping(unittest.TestCase):
    def test_video_ts_chunks_group_into_one_dvd_recording(self):
        # A DVD's VIDEO_TS folder: the film is split into .vob chunks whose
        # names say nothing about the film. The chunks play through as one
        # film named after the Archive page; chunk 0 (the disc menu) stays out.
        item = {"identifier": "london-in-the-raw", "title": "London in the Raw (1964)",
                "files": [{"name": f"VIDEO_TS/VTS_01_{n}.VOB", "source": "original", "format": "MPEG2",
                           "md5": f"vts{n}", "length": dur}
                          for n, dur in [(0, 25), (1, 1100), (2, 1100), (3, 800)]]}
        m = build([item])
        film = [r for r in m["recordings"] if r["display_name"] == "London in the Raw"]
        self.assertEqual(len(film), 1)
        self.assertEqual(film[0]["catalog_category"], "dvd_release")
        self.assertEqual(film[0]["duration_seconds"], 3000)
        self.assertEqual(film[0]["part_count"], 3)
        self.assertEqual(film[0]["interpretation"]["media_format"], "DVD")
        self.assertEqual(film[0]["interpretation"]["release_year"], "1964")
        self.assertNotIn("dvd_video_ts_file", film[0]["flags"])
        eds = editions_by(m, "London in the Raw", "DVD", "1964")
        self.assertEqual(len(eds), 1)
        self.assertEqual(recordings_of(m, eds[0]), film)

    def test_video_ts_without_a_page_title_stays_split(self):
        # No usable title on the page: nothing to name the film after, so the
        # chunks stay separate (and keep-long drops them as too short).
        item = {"identifier": "no-title", "title": "",
                "files": [{"name": f"VIDEO_TS/VTS_01_{n}.VOB", "source": "original", "format": "MPEG2",
                           "md5": f"nt{n}", "length": 1100} for n in (1, 2)]}
        m = build([item])
        self.assertEqual(len(m["recordings"]), 2)
        self.assertTrue(all(r["catalog_category"] == "manual_review" for r in m["recordings"]))


class DiscImageOnly(unittest.TestCase):
    def test_iso_only_item_is_recorded_dropped_and_yields_no_recordings(self):
        # 'the-actress-reg-4-iso': a 4.4 GB zip holding the disc image and
        # nothing playable. The film is trapped inside the image, so the item
        # is excluded — recorded as dropped, not silently skipped.
        item = {"identifier": "the-actress-reg-4-iso", "title": "The Actress",
                "files": [{"name": "The_Actress_REG4ISO.zip", "source": "original",
                           "format": "ZIP", "size": 4462121641}]}
        m = build([item])
        self.assertEqual(m["recordings"], [])
        self.assertEqual(len(m["dropped"]), 1)
        self.assertEqual(m["dropped"][0]["archive_identifier"], "the-actress-reg-4-iso")
        self.assertEqual(m["dropped"][0]["reason"], DISC_IMAGE_ONLY_REASON)
        self.assertTrue(m["dropped"][0]["has_dvd_zip"])
        self.assertFalse(m["dropped"][0]["has_iso"])
        self.assertEqual(summarize(m)["dropped_disc_image_only"], 1)

    def test_iso_only_item_with_a_short_menu_video_is_still_dropped(self):
        # The real page also holds an 87-second 'Title Menu' video. A menu
        # isn't the film, so the item is still dropped.
        item = {"identifier": "the-actress-reg-4-iso", "title": "The Actress",
                "files": [{"name": "The_Actress_REG4ISO.zip", "source": "original",
                           "format": "ZIP", "size": 4462121641},
                          {"name": "Title Menu.mp4", "source": "original", "format": "MPEG4",
                           "md5": "menu", "length": 87.32},
                          {"name": "Title Menu.ia.mp4", "source": "derivative", "format": "h.264 IA",
                           "original": "Title Menu.mp4", "length": 87.32}]}
        m = build([item])
        self.assertEqual(len(m["dropped"]), 1)
        self.assertEqual(m["dropped"][0]["reason"], DISC_IMAGE_ONLY_REASON)

    def test_iso_with_a_full_length_file_is_not_dropped(self):
        # A page holding both the disc image and a playable copy of the film
        # is not disc-image-only: the film can play.
        item = {"identifier": "dual-upload", "title": "Some Film (2000)",
                "files": [{"name": "Some Film.iso", "source": "original", "format": "ISO",
                           "size": 4000000000},
                          {"name": "Some Film.mp4", "source": "original", "format": "MPEG4",
                           "md5": "film", "length": 5400}]}
        m = build([item])
        self.assertEqual(m["dropped"], [])
        # The ISO forms a recording too now: the apps stream the feature
        # from inside the disc image. keep-long still drops it unless the
        # file was listed by hand.
        self.assertEqual(len(m["recordings"]), 2)

    def test_video_ts_item_is_not_dropped(self):
        # A VIDEO_TS folder holds real .vob files: the film plays, so the
        # item is not a disc-image-only drop.
        item = {"identifier": "london-in-the-raw", "title": "London in the Raw (1964)",
                "files": [{"name": f"VIDEO_TS/VTS_01_{n}.VOB", "source": "original", "format": "MPEG2",
                           "md5": f"vts{n}", "length": dur}
                          for n, dur in [(0, 25), (1, 1100), (2, 1100), (3, 800)]]}
        m = build([item])
        self.assertEqual(m["dropped"], [])
        self.assertEqual(len([r for r in m["recordings"] if r["display_name"] == "London in the Raw"]), 1)


class RealArchiveItem(unittest.TestCase):
    def setUp(self):
        self.m = model()

    def test_many_movies_in_one_item_are_not_one_record(self):
        titles = {t["display_title"] for t in self.m["titles"]
                  if any(r["archive_identifiers"] == [DISNEY] for r in self.m["recordings"]
                         if r.get("title_suggestion_id") == t["title_suggestion_id"])}
        for expected in ["101 Dalmatians", "101 Dalmatians (Live Action)", "A Bug's Life",
                         "A Goofy Movie", "An Extremely Goofy Movie"]:
            self.assertIn(expected, titles)
        archive_title = next(i["archive_title"] for i in self.m["archive_items"]
                             if i["archive_identifier"] == DISNEY)
        self.assertNotIn(archive_title, {t["display_title"] for t in self.m["titles"]})

    def test_different_release_years_are_separate_editions(self):
        for year in ("1992", "1999"):
            self.assertEqual(len(editions_by(self.m, "101 Dalmatians", "VHS", year)), 1)
        self.assertEqual(len(editions_by(self.m, "A Bug's Life", "VHS", "1999")), 1)
        self.assertEqual(len(editions_by(self.m, "A Bug's Life", "VHS", "2000")), 1)

    def test_dvd_edition_is_separate_and_not_vhs(self):
        dvd = editions_by(self.m, "101 Dalmatians", "DVD", "2015")
        self.assertEqual(len(dvd), 1)
        self.assertFalse(dvd[0]["is_vhs"])

    def test_version_1_and_2_are_separate_recordings_of_one_edition(self):
        ed = editions_by(self.m, "A Bug's Life", "VHS", "1999")[0]
        names = {r["display_name"] for r in recordings_of(self.m, ed)}
        self.assertIn("A Bug's Life (1999 VHS) (Version 1).mp4", names)
        self.assertIn("A Bug's Life (1999 VHS) (Version 2).mp4", names)
        # plain .mp4 and the .avi are kept apart too (no evidence they match)
        self.assertIn("A Bug's Life (1999 VHS).mp4", names)
        self.assertIn("A Bug's Life (1999 VHS).avi", names)
        self.assertEqual(len(names), 4)

    def test_archive_derivative_is_alternate_source_not_new_recording(self):
        ed = editions_by(self.m, "A Goofy Movie", "VHS", "2000")[0]
        (rec,) = recordings_of(self.m, ed)
        roles = sorted((s["role"], s["original_name"]) for s in rec["segments"][0]["sources"])
        self.assertEqual(roles, [("archive_derivative", "A Goofy Movie (2000 vHS).ia.mp4"),
                                 ("original", "A Goofy Movie (2000 vHS).mp4")])

    def test_original_and_derivative_encodes_of_tape(self):
        ed = [e for e in self.m["editions"] if e["release_year"] == "1983"][0]
        (rec,) = recordings_of(self.m, ed)
        roles = sorted(s["role"] for s in rec["segments"][0]["sources"])
        self.assertEqual(roles, ["archive_derivative", "archive_derivative", "original"])

    def test_identical_bytes_in_two_items_collapse(self):
        rec = [r for r in self.m["recordings"]
               if r["archive_identifiers"] == ["a-goofy-movie-1995-vhs_20221030", "sleeping-beauty-1986-vhs"]]
        self.assertEqual(len(rec), 1)
        self.assertEqual(rec[0]["identity_basis"], "md5")

    def test_same_filename_different_bytes_stay_separate(self):
        name = "101 Dalmatians (1992 VHS) (Version 2).mp4"
        recs = [r for r in self.m["recordings"] if name in r["also_named"]]
        self.assertEqual(len(recs), 2)  # Disney item vs. the identical pair

    def test_split_parts_form_one_multipart_recording(self):
        (rec,) = [r for r in self.m["recordings"] if r["part_count"] > 1]
        self.assertEqual(rec["part_count"], 3)
        self.assertEqual([s["order"] for s in rec["segments"]], [1, 2, 3])
        self.assertIn("parts_incomplete_3_of_20", rec["flags"])

    def test_typo_titles_not_merged_but_hinted(self):
        typo = [t for t in self.m["titles"] if t["display_title"] == "101 Dalmatisns (Live Action)"]
        self.assertEqual(len(typo), 1)
        self.assertTrue(typo[0].get("possibly_same_as"))

    def test_no_film_year_without_evidence_and_nothing_auto_confirmed(self):
        for t in self.m["titles"]:
            self.assertEqual(t["review_status"], "suggested")
        dal = [t for t in self.m["titles"] if t["display_title"] == "101 Dalmatians"][0]
        self.assertEqual(dal["work_years_seen"], [])

    def test_recordings_without_media_info_are_kept_unassigned(self):
        g = [r for r in self.m["recordings"] if r["display_name"] == "(1954) Godzilla.mp4"]
        self.assertEqual(len(g), 1)
        self.assertIsNone(g[0]["edition_suggestion_id"])
        self.assertEqual(g[0]["unassigned_reason"], "media_or_release_year_missing")

    def test_packaging_linked_to_its_own_tape_and_thumbnails_ignored(self):
        arts = self.m["artwork"]
        self.assertEqual(sorted(a["role_guess"] for a in arts), ["vhs_back", "vhs_front", "vhs_label"])
        self.assertTrue(all(a["recording_id"] for a in arts))
        self.assertFalse(any(a["archive_identifier"] == DISNEY for a in arts))

    def test_every_file_preserved_byte_for_byte(self):
        given = {(i["identifier"], f["name"]) for i in FIXTURE["items"] for f in i["files"]}
        kept = {(f["archive_identifier"], f["original_name"]) for f in self.m["archive_files"]}
        self.assertEqual(given, kept)
        video_sources = {(s["archive_identifier"], s["original_name"])
                         for r in self.m["recordings"] for seg in r["segments"] for s in seg["sources"]}
        videos = {(f["archive_identifier"], f["original_name"])
                  for f in self.m["archive_files"] if f["kind"] == "video"}
        self.assertEqual(video_sources, videos)

    def test_legacy_program_ids_map_one_to_one(self):
        f = next(x for x in self.m["archive_files"] if x["kind"] == "video")
        self.assertEqual(f["file_id"], archive_file_id(f["archive_identifier"], f["original_name"]))
        self.assertEqual(len(self.m["legacy_program_map"]),
                         sum(x["kind"] == "video" for x in self.m["archive_files"]))

    def test_non_vhs_items_go_to_manual_review_not_removed(self):
        cat = {r["display_name"]: r["catalog_category"] for r in self.m["recordings"]}
        self.assertEqual(cat["A Bug's Life (2000 VHS).mp4"], "vhs_release")
        # A DVD is its own shelf now, not "other media": the DVD run picks it up.
        self.assertEqual(cat["101 Dalmatians (2015 DVD).mp4"], "dvd_release")
        self.assertEqual(cat["(1954) Godzilla.mp4"], "manual_review")
        mickey = [r for r in self.m["recordings"] if r["display_name"].startswith("Mickeys")][0]
        self.assertEqual(mickey["catalog_category"], "manual_review")
        self.assertIn("tape format not stated in filename", mickey["category_reasons"])
        # every recording has a category; none are dropped
        self.assertTrue(all(r["catalog_category"] for r in self.m["recordings"]))

    def test_proof_case_counts(self):
        disney = [r for r in self.m["recordings"] if DISNEY in r["archive_identifiers"]]
        eds = {r["edition_suggestion_id"] for r in disney}
        self.assertEqual(len(disney), 19)
        self.assertEqual(len(eds), 11)  # 10 + the typo'd live-action title kept apart
        self.assertEqual(sum(r["source_count"] for r in disney), 36)


class ReviewerFeed(unittest.TestCase):
    def test_feed_nests_movie_release_recording_file(self):
        import tempfile
        from catalog_model import build_reviewer_feed, summarize
        m = model()
        with tempfile.TemporaryDirectory() as d:
            for name, rows in m.items():
                Path(d, name.replace("_", "-") + ".jsonl").write_text(
                    "".join(json.dumps(r) + "\n" for r in rows), encoding="utf-8")
            Path(d, "catalog-model.summary.json").write_text(json.dumps(summarize(m)))
            feed = build_reviewer_feed(d)
        bug = next(t for t in feed["titles"] if t["t"] == "A Bug's Life")
        self.assertEqual([(e["media"], e["year"]) for e in bug["eds"]], [("VHS", "1999"), ("VHS", "2000")])
        self.assertEqual(len(bug["eds"][0]["recs"]), 4)
        files = sum(len(s["src"]) for t in feed["titles"] for e in t["eds"] for r in e["recs"] for s in r["segs"])
        files += sum(len(s["src"]) for t in feed["titles"] for r in t["un"] for s in r["segs"])
        self.assertEqual(files, sum(f["kind"] == "video" for f in m["archive_files"]))


class DownloadBudget(unittest.TestCase):
    def test_pages_past_the_budget_are_left_for_next_run(self):
        import io
        import tempfile
        import time
        from unittest import mock
        from catalog_model import fetch_items

        def slow_urlopen(req, timeout=0):
            time.sleep(0.05)
            return io.BytesIO(json.dumps({"metadata": {"title": "T"}, "files": []}).encode())

        ids = [f"page-{n}" for n in range(8)]
        with tempfile.TemporaryDirectory() as tmp, mock.patch("urllib.request.urlopen", slow_urlopen):
            first = fetch_items(ids, tmp, delay=0, workers=1, time_budget_minutes=0.001)
            self.assertGreaterEqual(len(first), 1)
            self.assertLess(len(first), len(ids))
            # The pages that were downloaded are saved, so the next run carries on from there.
            second = fetch_items(ids, tmp, delay=0, workers=1, time_budget_minutes=0.001)
            self.assertGreater(len(second), len(first))
            # No budget: everything is read.
            everything = fetch_items(ids, tmp, delay=0, workers=1)
            self.assertEqual(len(everything), len(ids))


class FetchFlags(unittest.TestCase):
    def test_fetch_workers_and_delay_are_accepted(self):
        # The DVD run downloads more pages per run, so it tunes the fetch;
        # the defaults must stay exactly as the Video Fever run uses them.
        import tempfile
        from unittest import mock
        import catalog_model

        with tempfile.TemporaryDirectory() as tmp:
            fixture = Path(tmp) / "in.json"
            fixture.write_text(json.dumps(
                {"items": [{"identifier": "x", "title": "Big (1988)", "files": []}]}))
            out = Path(tmp) / "out"
            argv = ["catalog_model.py", "--archive-json", str(fixture),
                    "--fetch-workers", "12", "--fetch-delay", "0.1",
                    "--output-dir", str(out)]
            with mock.patch.object(sys, "argv", argv):
                catalog_model.main()
            self.assertTrue((out / "catalog-model.summary.json").is_file())


if __name__ == "__main__":
    unittest.main()


class PageContextTests(unittest.TestCase):
    """Clues from the Archive page a file sits on."""

    def _item(self, title, names, subject=None):
        from catalog_model import build
        files = [{"name": n, "source": "original", "format": "MPEG4", "length": "3000", "md5": f"m{i}"}
                 for i, n in enumerate(names)]
        return build([{"identifier": "page1", "title": title, "subject": subject, "files": files}])

    def test_show_short_form_and_page_format(self):
        model = self._item("Blue's Clues VHS Collection",
                           ["01 BCStoryTimeCANADA.mpg", "02 BCArts&Crafts.mpg", "03 BCBirthday.mpg"],
                           ["blue's clues", "nick jr"])
        recs = {r["display_name"]: r["interpretation"] for r in model["recordings"]}
        story = recs["01 BCStoryTimeCANADA.mpg"]
        self.assertEqual(story["title"], "Blue's Clues Story Time")
        self.assertEqual(story["media_format"], "VHS")
        self.assertIn("Canada", story["edition_notes"])
        self.assertEqual(recs["02 BCArts&Crafts.mpg"]["title"], "Blue's Clues Arts & Crafts")

    def test_episode_code_with_show_from_page(self):
        # rickys-room-little-ones-vhs: "#205" is season 2, episode 5 of the
        # show the page is about; the file name never says "Ricky's Room".
        model = self._item("Ricky's Room: \"Little Ones\" - 2001 VHS",
                           ["#205. Little Ones [2000].mp4", "#209. My Far Away Friend [2000].mp4"],
                           ["Ricky's Room", "kids"])
        recs = {r["display_name"]: r["interpretation"] for r in model["recordings"]}
        little = recs["#205. Little Ones [2000].mp4"]
        self.assertEqual((little["series_title"], little["season"], little["episode"], little["episode_title"]),
                         ("Ricky's Room", 2, 5, "Little Ones"))
        self.assertEqual(little["content_hint"], "tv_episode")
        self.assertEqual(little["work_year"], "2000")
        self.assertEqual(little["media_format"], "VHS")
        self.assertEqual(recs["#209. My Far Away Friend [2000].mp4"]["episode"], 9)
        titles = {t["display_title"] for t in model["titles"]}
        self.assertIn("Ricky's Room S02E05 Little Ones", titles)

    def test_unnumbered_file_on_episode_page_gets_episode_hint(self):
        # Only once another file on the page is a numbered episode of the show.
        model = self._item("Ricky's Room: \"Little Ones\" - 2001 VHS", ["Little Ones.mp4", "#209. Other One.mp4"],
                           ["Ricky's Room"])
        it = next(r["interpretation"] for r in model["recordings"] if r["display_name"] == "Little Ones.mp4")
        self.assertIsNone(it["episode"])
        self.assertEqual(it["show_dash_hint"], {"show": "Ricky's Room", "episode_title": "Little Ones",
                                                "from": "Archive page show"})
        model = self._item("Ricky's Room: \"Little Ones\" - 2001 VHS", ["Little Ones.mp4", "Other One.mp4"],
                           ["Ricky's Room"])
        self.assertTrue(all(not r["interpretation"].get("show_dash_hint") for r in model["recordings"]))

    def test_episode_code_needs_a_show_page(self):
        model = self._item("Random uploads", ["#205. Little Ones [2000].mp4", "101 Dalmatians.mp4"])
        self.assertTrue(all(r["interpretation"]["episode"] is None for r in model["recordings"]))

    def test_page_naming_two_formats_settles_nothing(self):
        model = self._item("All Animated VHS and DVD Capture", ["Some Movie.mp4", "Other Movie.mp4"])
        self.assertTrue(all(r["interpretation"]["media_format"] is None for r in model["recordings"]))

    def test_other_files_on_page_fill_the_gap(self):
        names = [f"Show Tape {i} (199{i} VHS).mp4" for i in range(1, 6)] + ["Show Tape Extra.mp4"]
        model = self._item("Some Uploads", names)
        extra = next(r for r in model["recordings"] if r["display_name"] == "Show Tape Extra.mp4")
        self.assertEqual(extra["interpretation"]["media_format"], "VHS")
        self.assertIn("format_from_other_files_on_page", extra["interpretation"]["flags"])


class SequelsOnOnePage(unittest.TestCase):
    """Numbered files that are each movie length are sequels, not pieces of one video."""

    @staticmethod
    def page(ident, names, seconds):
        files = [{"name": n, "source": "original", "format": "MPEG4", "length": str(seconds),
                  "size": str(1000 + i), "md5": f"{i:032x}"} for i, n in enumerate(names)]
        return {"identifier": ident, "title": ident, "files": files}

    def test_movie_length_parts_stay_separate_movies(self):
        names = [f"Back to the future/Back to the Future Part {i}.mp4" for i in (1, 2, 3)]
        m = build([self.page("back-to-the-future-trilogy", names, 7000)])
        self.assertEqual(len(m["recordings"]), 3)
        self.assertTrue(all(r["part_count"] == 1 for r in m["recordings"]))

    def test_short_numbered_pieces_still_join_into_one_video(self):
        names = [f"Pocahontas part {i:02d}.mp4" for i in range(1, 6)]
        m = build([self.page("pocahontas-split", names, 600)])
        self.assertEqual([r["part_count"] for r in m["recordings"]], [5])


class SlimReviewerFeed(unittest.TestCase):
    """The review app ran out of memory reading the 35 MB list (Dec 7 2026):
    slim_reviewer_feed drops everything the apps, the DVD merge and
    tape_copies don't read, and keeps everything they do."""

    def _feed(self):
        src = {"id": "f1", "n": "A Goofy Movie (DVD 2000).mp4", "item": "goofy-dvd",
               "role": "original", "fmt": "MPEG4", "url": "https://archive.org/download/goofy-dvd/x.mp4",
               "dur": 4664.0, "play": True, "ok": False, "lab": "2000 DVD · Full screen",
               "tg": "t1", "pk": 1000}
        rec = {"id": "r1", "name": "A Goofy Movie", "cat": "dvd_release", "why": ["long"],
               "flags": [], "dur": 4664.0, "parts": 1, "items": ["goofy-dvd"], "also": [],
               "ver": "1", "notes": [], "ident": "goofy-dvd", "tv": True,
               "art": [{"url": "https://example.org/a.jpg", "role": "front", "name": "a.jpg"}],
               "segs": [{"o": 0, "dur": 4664.0, "src": [src]}]}
        return {"generated_at": "2026-12-07", "summary": {}, "titles": [{
            "id": "t1", "t": "A Goofy Movie", "raw": "a goofy movie (dvd 2000)", "fmt": "DVD",
            "genres": ["Animation"], "adult": False, "kids": False, "hand": False,
            "similar": ["x"], "hint": "h", "years": [2000], "series": {}, "dash": {},
            "cats": ["dvd_release"], "nrec": 1, "nsrc": 1, "tape_note": "n",
            "tmdb": {"status": "one_likely_candidate", "q": "A Goofy Movie", "kind": "movie",
                     "src": "tmdb", "ceiling": 1995, "conf": "sure", "found_with": "name",
                     "c": [{"tmdb_id": 15789, "title": "A Goofy Movie", "media_type": "movie",
                            "release_date": "1995-04-05", "poster": "p", "overview": "A story",
                            "year_consistent": True, "similarity": 1.0, "why": "w",
                            "tmdb_url": "https://www.themoviedb.org/movie/15789",
                            "episode": None, "runtime": 78, "tvdb_id": 1, "source": "tmdb"}]},
            "movie": {"tmdb_id": 15789, "title": "A Goofy Movie", "year": "1995", "poster": "p",
                      "overview": "A story", "backdrop": "b", "genres": ["Animation"],
                      "imdb_id": "tt0113198", "runtime": 78},
            "guess": {"tmdb_id": 15789, "title": "A Goofy Movie", "year": "1995", "poster": "p",
                      "overview": "A story", "backdrop": "b", "genres": ["Animation"],
                      "imdb_id": "tt0113198", "runtime": 78},
            "eds": [{"id": "e1", "media": "DVD", "year": "2000", "notes": [], "flags": ["f"],
                     "recs": [rec]}],
            "un": [],
        }]}

    def test_drops_only_what_nothing_reads(self):
        from catalog_model import slim_reviewer_feed
        feed = slim_reviewer_feed(self._feed())
        t = feed["titles"][0]
        for k in ("similar", "hint", "years", "series", "dash", "cats", "nrec", "nsrc"):
            self.assertNotIn(k, t)
        for k in ("status", "q", "kind", "src", "conf", "found_with"):
            self.assertNotIn(k, t["tmdb"])
        self.assertEqual(t["tmdb"]["ceiling"], 1995)
        c = t["tmdb"]["c"][0]
        self.assertEqual(set(c), {"tmdb_id", "title", "media_type", "release_date", "poster",
                                  "year_consistent", "runtime"})
        self.assertEqual(c["runtime"], 78)
        # The guess loses its backdrop (never shown); the confirmed movie
        # keeps its backdrop for the TV app. Neither needs imdb_id, but
        # runtime stays: the review card compares file vs movie length.
        self.assertNotIn("backdrop", t["guess"])
        self.assertNotIn("imdb_id", t["guess"])
        self.assertEqual(t["guess"]["runtime"], 78)
        self.assertEqual(t["movie"]["backdrop"], "b")
        self.assertNotIn("imdb_id", t["movie"])
        self.assertEqual(t["movie"]["runtime"], 78)
        # The story line on the review card still has its overview.
        self.assertEqual(t["movie"]["overview"], "A story")
        self.assertEqual(t["guess"]["overview"], "A story")
        e = t["eds"][0]
        self.assertNotIn("flags", e)
        self.assertEqual(e["media"], "DVD")
        r = e["recs"][0]
        for k in ("also", "name", "items", "flags", "why", "dur", "ident", "parts", "tv"):
            self.assertNotIn(k, r)
        # The DVD merge's videotapes.io guard and cat counts still work.
        self.assertEqual(r["art"][0]["url"], "https://example.org/a.jpg")
        self.assertEqual(r["cat"], "dvd_release")
        self.assertEqual(r["ver"], "1")
        s = r["segs"][0]
        self.assertEqual(set(s), {"src"})
        x = s["src"][0]
        self.assertNotIn("play", x)
        for k in ("id", "n", "item", "role", "fmt", "url", "dur", "ok", "lab", "tg", "pk"):
            self.assertIn(k, x)
        # Nothing the apps list is gone: title, files, tape label, DVD stamp.
        self.assertEqual(t["t"], "A Goofy Movie")
        self.assertEqual(t["fmt"], "DVD")
        self.assertEqual(x["lab"], "2000 DVD · Full screen")

    def test_slim_is_idempotent(self):
        from catalog_model import slim_reviewer_feed
        import copy
        feed = self._feed()
        once = slim_reviewer_feed(copy.deepcopy(feed))
        twice = slim_reviewer_feed(copy.deepcopy(once))
        self.assertEqual(once, twice)
