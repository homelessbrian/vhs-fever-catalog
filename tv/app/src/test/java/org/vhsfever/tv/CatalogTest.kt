package org.vhsfever.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs against a real slice of the catalog feed and Brian's saved decisions. */
class CatalogTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private val catalog = Catalog.build(res("feed-sample.json"), res("decisions-sample.json"))

    @Test fun everyGoodFileBecomesATape() {
        assertEquals(150, catalog.titles.sumOf { it.tapes.size })
    }

    @Test fun badFilesAreLeftOut() {
        val all = catalog.titles.flatMap { it.tapes }.map { it.fileId }.toSet()
        assertFalse("vhsf-program-02b3d8125608f162" in all)   // marked bad (clip)
    }

    @Test fun confirmedMovieGroupsAllItsTapes() {
        val bambi = catalog.titles.filter { it.name == "Bambi" }
        assertEquals(1, bambi.size)
        assertEquals(3, bambi[0].tapes.size)
        assertFalse(bambi[0].posterIsSuggestion)
    }

    @Test fun markedFilePlaysFirstThenBackups() {
        for (t in catalog.titles) for (tape in t.tapes) {
            assertEquals(tape.fileId, tape.sources.first().id)
            assertTrue(tape.sources.all { it.url.startsWith("https://archive.org/download/") })
        }
    }

    @Test fun cinepakAviHasNoBackupButIsKept() {
        val avi = catalog.titles.flatMap { it.tapes }.single { it.fileName == "A Bug's Life (1999 VHS).avi" }
        assertEquals("1999 VHS", avi.label)
    }

    @Test fun labels() {
        assertEquals("1992 VHS · Version 2 · Canadian Copy", Catalog.tapeLabel("VHS", "1992", "2", listOf("Canadian Copy")))
        assertEquals("1990 Tape", Catalog.tapeLabel("TAPE_UNSPECIFIED", "1990", null, emptyList()))
        assertEquals("Tape", Catalog.tapeLabel(null, null, null, emptyList()))
    }

    @Test fun tmdbSearchNames() {
        assertEquals("A Walt Disney Christmas" to null, Catalog.searchQuery("A Walt Disney Christmas (1992, UK VHS)"))
        assertEquals("Sonic the Hedgehog the Movie" to "1996", Catalog.searchQuery("1996 Sonic the Hedgehog the Movie [UPSCALED] new"))
        assertEquals("Wallace & Gromit - The Wrong Trousers" to null, Catalog.searchQuery("02 Wallace & Gromit - The Wrong Trousers"))
        assertEquals("101 Dalmatians" to null, Catalog.searchQuery("101 Dalmatians"))
    }

    @Test fun everyTitleHasSomethingToLookUp() {
        for (t in catalog.titles) assertTrue(t.name, t.tmdbId != null || t.searchName.isNotBlank())
    }

    @Test fun continueWatchingListsPartWatchedTapes() {
        val bambi = catalog.titles.single { it.name == "Bambi" }
        val other = catalog.titles.first { it.key != bambi.key && it.tapes.isNotEmpty() }
        val positions = mapOf(
            bambi.tapes[0].fileId to 1_800_000L,   // 30 minutes in
            other.tapes[0].fileId to 600_000L,     // 10 minutes in
            "not-a-real-file" to 999_999L,
        )
        val durations = mapOf(bambi.tapes[0].fileId to 3_600_000L, other.tapes[0].fileId to 3_600_000L)
        val watchedAt = mapOf(bambi.tapes[0].fileId to 100L, other.tapes[0].fileId to 200L)
        val cw = catalog.continueWatching(positions, durations, watchedAt)
        assertEquals(listOf(other.key, bambi.key), cw.map { it.first.key })   // most recently watched first
        assertEquals(0.5f, cw.single { it.first.key == bambi.key }.second, 0.001f)
    }

    @Test fun continueWatchingSkipsBarelyStartedAndNearlyFinished() {
        val t = catalog.titles.first { it.tapes.isNotEmpty() }
        val f = t.tapes[0].fileId
        assertTrue(catalog.continueWatching(mapOf(f to 10_000L), mapOf(f to 3_600_000L), emptyMap()).isEmpty())
        assertTrue(catalog.continueWatching(mapOf(f to 3_590_000L), mapOf(f to 3_600_000L), emptyMap()).isEmpty())
        assertTrue(catalog.continueWatching(emptyMap(), emptyMap(), emptyMap()).isEmpty())
    }

    @Test fun archiveLinkMatchesTheBots() {
        // same as scripts/vhs_movies.py archive_url (tests/test_vhs_movies.py)
        assertEquals("https://archive.org/download/item/A%20B/%5Bc%5D%20%C3%A9.mp4", Catalog.archiveUrl("item", "A B/[c] é.mp4"))
    }
}
