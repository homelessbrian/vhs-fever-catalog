package org.vhsfever.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bot sure movies wait for Brian's approval; only marked-good movies shelve. */
class BotSureTest {
    private fun res(name: String) = javaClass.classLoader!!.getResource(name)!!.readText()
    private val noDecisions = """{"files":{}}"""

    @Test fun botSureMovieWaitsForApproval() {
        assertTrue(Catalog.build(res("movies-feed-sample.json"), noDecisions).titles.isEmpty())
        val feed = org.json.JSONObject(res("movies-feed-sample.json"))
        val ids = mutableListOf<String>()
        val titles = feed.getJSONArray("titles")
        for (i in 0 until titles.length()) {
            val un = titles.getJSONObject(i).getJSONArray("un")
            for (j in 0 until un.length()) {
                val segs = un.getJSONObject(j).getJSONArray("segs")
                for (k in 0 until segs.length()) {
                    val src = segs.getJSONObject(k).getJSONArray("src")
                    for (n in 0 until src.length()) if (src.getJSONObject(n).optBoolean("ok")) ids += src.getJSONObject(n).getString("id")
                }
            }
        }
        val good = "{\"files\":{" + ids.joinToString(",") { "\"$it\":{\"status\":\"good\"}" } + "}}"
        val c = Catalog.build(res("movies-feed-sample.json"), good)
        assertEquals(1, c.titles.size)               // only the one marked good
        val t = c.titles.single()
        assertEquals("Snoopy, Come Home", t.name)
        assertEquals(listOf("Animation", "Family"), t.genres)
        assertEquals(1, t.tapes.size)                // the original, with the Archive copy as a backup
        assertEquals(listOf("Animation"), c.genreShelves.map { it.first })   // one shelf only, like a real store
    }

    @Test fun markingItBadTakesItOff() {
        val ids = listOf("vhsf-program-0000000000000001")
        val bad = """{"files":{""" + ids.joinToString(",") { "\"$it\":{\"status\":\"bad\"}" } + "}}"
        assertTrue(Catalog.build(res("movies-feed-sample.json"), bad).titles.isEmpty())
    }

    @Test fun adultTapesOnlyGoBehindTheCurtain() {
        val feed = org.json.JSONObject(res("movies-feed-sample.json"))
        val titles = feed.getJSONArray("titles")
        for (i in 0 until titles.length()) titles.getJSONObject(i).put("adult", true)
        val ids = mutableListOf<String>()
        for (i in 0 until titles.length()) {
            val un = titles.getJSONObject(i).optJSONArray("un") ?: continue
            for (j in 0 until un.length()) {
                val segs = un.getJSONObject(j).optJSONArray("segs") ?: continue
                for (k in 0 until segs.length()) {
                    val src = segs.getJSONObject(k).optJSONArray("src") ?: continue
                    for (n in 0 until src.length()) if (src.getJSONObject(n).optBoolean("ok")) ids += src.getJSONObject(n).getString("id")
                }
            }
        }
        val good = """{"files":{""" + ids.joinToString(",") { "\"$it\":{\"status\":\"good\"}" } + "}}"
        val c = Catalog.build(feed.toString(), good)
        assertTrue(c.titles.isEmpty())               // never on the shelves, New Arrivals or genres
        assertTrue(c.genreShelves.isEmpty())
        val t = c.curtain.single()
        assertTrue(t.adult)
        assertEquals(null, t.poster)                 // no pictures, and no TMDB art to look up
        assertEquals(null, t.tmdbId)
    }
}
