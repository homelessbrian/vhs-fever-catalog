package org.vhsfever.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bot sure movies wait for Brian's approval; only marked-good movies shelve. */
class BotSureTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private val noDecisions = """{"files":{}}"""
    // Snoopy, Come Home: the sample's one Bot sure title (original + Archive copy).
    private val snoopy = listOf("vhsf-program-082d2cf929a94a0a", "vhsf-program-999fe451b7f30a5d")
    private fun decisions(status: String) =
        """{"files":{""" + snoopy.joinToString(",") { "\"$it\":{\"status\":\"$status\"}" } + "}}"

    @Test fun botSureMovieWaitsForApproval() {
        assertTrue(Catalog.build(res("movies-feed-sample.json"), noDecisions).titles.isEmpty())
        val c = Catalog.build(res("movies-feed-sample.json"), decisions("good"))
        assertEquals(1, c.titles.size)
        val t = c.titles.single()
        assertEquals("Snoopy, Come Home", t.name)
        assertEquals(listOf("Animation", "Family"), t.genres)
        assertEquals(1, t.tapes.size)
        assertEquals(listOf("Animation"), c.genreShelves.map { it.first })
    }

    @Test fun markingItBadKeepsItOff() {
        assertTrue(Catalog.build(res("movies-feed-sample.json"), decisions("bad")).titles.isEmpty())
    }

    @Test fun adultTapesOnlyGoBehindTheCurtain() {
        val feed = org.json.JSONObject(res("movies-feed-sample.json"))
        val titles = feed.getJSONArray("titles")
        for (i in 0 until titles.length()) titles.getJSONObject(i).put("adult", true)
        val c = Catalog.build(feed.toString(), decisions("good"))
        assertTrue(c.titles.isEmpty())
        assertTrue(c.genreShelves.isEmpty())
        val t = c.curtain.single()
        assertTrue(t.adult)
        assertEquals(null, t.poster)
        assertEquals(null, t.tmdbId)
    }
}
