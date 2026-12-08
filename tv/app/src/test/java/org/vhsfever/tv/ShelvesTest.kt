package org.vhsfever.tv

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** One shelf per movie, like a real store; and which trailer plays. */
class ShelvesTest {
    private fun title(name: String, vararg g: String) =
        Title(key = name, name = name, year = null, poster = null, posterIsSuggestion = false, overview = null,
            shelf = Catalog.SHELF, tapes = emptyList(), genres = g.toList())

    @Test fun storeSections() {
        assertEquals("Horror", storeSection(listOf("Comedy", "Horror")))
        assertEquals("Animation", storeSection(listOf("Adventure", "Animation", "Family")))
        // the bot's Kids tag wins over Animation and Family
        assertEquals("Kids", storeSection(listOf("Kids", "Animation", "Family")))
        assertEquals("Kids", storeSection(listOf("Kids")))
        assertEquals("Science Fiction", storeSection(listOf("Action", "Thriller", "Science Fiction")))
        assertEquals("Science Fiction", storeSection(listOf("Adventure", "Action", "Science Fiction")))
        // Dude, Where's My Car? and friends: a comedy first, whatever the premise
        assertEquals("Comedy", storeSection(listOf("Comedy", "Science Fiction")))
        assertEquals("Comedy", storeSection(listOf("Adventure", "Comedy", "Science Fiction")))
        assertEquals("Comedy", storeSection(listOf("Action", "Comedy", "Crime")))
        assertEquals("Comedy", storeSection(listOf("Comedy", "Action")))
        assertEquals("Comedy", storeSection(listOf("Romance", "Comedy", "Drama")))
        assertEquals("Comedy", storeSection(listOf("Western", "Comedy")))
        assertEquals("Drama", storeSection(listOf("Drama", "Comedy")))
        assertEquals("Family", storeSection(listOf("Comedy", "Family")))
        assertEquals("Family", storeSection(listOf("Music", "Comedy", "Family", "Fantasy", "Drama")))
        assertEquals("Music & Musicals", storeSection(listOf("Music", "Documentary")))
        // a skate tape with a soundtrack is a documentary, not a musical
        assertEquals("Documentary", storeSection(listOf("Documentary", "Music"), null, listOf("skateboarding", "skateboard")))
        assertEquals("Music & Musicals", storeSection(listOf("Documentary", "Music"), null, listOf("concert", "live performance")))
        assertEquals("Music & Musicals", storeSection(listOf("Romance", "Music")))
        assertEquals("Documentary", storeSection(listOf("Documentary", "History")))
        assertEquals("Horror", storeSection(listOf("Music", "Comedy", "Horror", "TV Movie")))
        // the shelves that used to be folded into others
        assertEquals("Action", storeSection(listOf("Action", "Thriller")))
        assertEquals("Adventure", storeSection(listOf("Adventure", "Action")))
        assertEquals("Mystery", storeSection(listOf("Mystery", "Crime")))
        assertEquals("Crime", storeSection(listOf("Crime", "Drama", "Thriller")))
        assertEquals("Crime", storeSection(listOf("Thriller", "Crime")))
        assertEquals("Crime", storeSection(listOf("Drama", "Crime")))
        assertEquals("Thriller", storeSection(listOf("Thriller", "Drama")))
        assertEquals("Romance", storeSection(listOf("Romance", "Drama")))
        assertEquals("Romance", storeSection(listOf("Drama", "Romance")))
        assertEquals("Fantasy", storeSection(listOf("Adventure", "Fantasy", "Action")))
        assertEquals("War", storeSection(listOf("War", "Action", "Drama")))
        assertEquals("War", storeSection(listOf("Drama", "War")))
        assertEquals("War", storeSection(listOf("History", "Drama", "War")))
        assertEquals("Drama", storeSection(listOf("History", "Drama")))
        assertEquals("Western", storeSection(listOf("Western", "Action")))
        assertEquals("Drama", storeSection(listOf("TV Movie", "Drama")))
        // old live-action movies go in Classics; old cartoons stay in Animation
        assertEquals("Classics", storeSection(listOf("Drama", "Romance"), "1942"))
        assertEquals("Classics", storeSection(listOf("Horror"), "1931"))
        assertEquals("Animation", storeSection(listOf("Animation", "Family"), "1950"))
        assertEquals("Romance", storeSection(listOf("Drama", "Romance"), "1960"))
        assertEquals(Catalog.OTHER, storeSection(emptyList()))
        // TMDB's genre order is by genre id, not importance: a stray Fantasy/Sci-Fi tag must not
        // outrank what the movie actually is (Spice World is a comedy, Donnie Darko a drama)
        assertEquals("Comedy", storeSection(listOf("Adventure", "Fantasy", "Drama", "Comedy", "Music")))   // Spice World (TMDB order)
        assertEquals("Drama", storeSection(listOf("Drama", "Mystery", "Science Fiction", "Thriller")))     // Donnie Darko
        assertEquals("Drama", storeSection(listOf("Fantasy", "Drama", "Thriller", "Science Fiction", "Mystery"))) // Donnie Darko, TMDB id order
        assertEquals("Drama", storeSection(listOf("Drama", "Fantasy", "Crime")))                            // The Green Mile
        assertEquals("Drama", storeSection(listOf("Drama", "Science Fiction")))                            // Contact
        assertEquals("Science Fiction", storeSection(listOf("Action", "Science Fiction", "Thriller")))     // Total Recall
        assertEquals("Fantasy", storeSection(listOf("Adventure", "Fantasy", "Action")))                    // Conan
        assertEquals("Comedy", storeSection(listOf("Comedy", "Fantasy", "Drama")))                         // Big
        // every shelf a movie can land on is one of Brian's
        for (g in listOf("Action", "Adventure", "Comedy", "Crime", "Documentary", "Drama", "Family", "Fantasy", "History",
                "Horror", "Music", "Mystery", "Romance", "Science Fiction", "Thriller", "War", "Western", "Kids", "Reality"))
            assertTrue(storeSection(listOf(g)).let { it in STORE_SHELVES || it == Catalog.OTHER })
    }

    @Test fun shelfMoveWins() {
        // Battle of the Monster Trucks: both databases call it Adventure, but it's a filmed show
        val moved = title("Battle of the Monster Trucks", "Adventure").copy(shelfMove = "Documentary")
        assertEquals("Documentary", moved.section)
        assertEquals("Documentary", Catalog(listOf(moved)).sectionOf(moved))
        // clearing the move puts it back on the bot's shelf
        val cleared = moved.copy(shelfMove = null)
        assertEquals("Adventure", cleared.section)
        assertEquals("Adventure", Catalog(listOf(cleared)).sectionOf(cleared))
        // a made-up shelf name is ignored: the bot's shelf stands
        val bogus = moved.copy(shelfMove = "Monster Trucks")
        assertEquals("Adventure", bogus.section)
        assertEquals("Adventure", Catalog(listOf(bogus)).sectionOf(bogus))
    }

    @Test fun shelfMovesParsed() {
        val moves = parseShelfMoves("""{"about": "Box art picked in the review app. \"none\" = show the TMDB poster.",
            "titles": {"tmdb:764494": {"shelf": "Documentary", "at": "2026-12-07T00:00:00Z"},
            "tmdb:603": {"shelf": "No such shelf"}, "tmdb:1": {"pick": "vt:uk7"}}}""")
        assertEquals(mapOf("tmdb:764494" to "Documentary"), moves)
        assertEquals(emptyMap<String, String>(), parseShelfMoves("""{"titles": {}}"""))
        assertEquals(emptyMap<String, String>(), parseShelfMoves("""{}"""))
    }

    @Test fun tapesForSmallChildrenSitOnTheKidsShelf() {
        val bob = title("Bob the Builder: Pets in a Pickle").copy(kids = true)
        val aladdin = title("Aladdin", "Animation", "Family", "Adventure")
        val c = Catalog(listOf(bob, aladdin, title("Barney's Good Day").copy(kids = true, genres = listOf("Animation"))))
        val shelves = c.genreShelves.toMap()
        assertEquals(listOf("Barney's Good Day", "Bob the Builder: Pets in a Pickle"), shelves["Kids"]!!.map { it.name }.sorted())
        assertEquals(listOf("Aladdin"), shelves["Animation"]!!.map { it.name })
        assertEquals(c.titles.size, shelves.values.sumOf { it.size })
        // Kids comes right after Animation in the store
        assertEquals(listOf("Animation", "Kids"), c.genreShelves.map { it.first })
    }

    @Test fun shelvesFollowTheStoreOrder() {
        val c = Catalog(listOf(title("Psycho", "Horror").copy(year = "1960"), title("Alien", "Horror", "Science Fiction"),
            title("Die Hard", "Action", "Thriller"), title("Casablanca", "Drama", "Romance").copy(year = "1942")))
        assertEquals(listOf("Action", "Horror", "Classics"), c.genreShelves.map { it.first })
    }

    @Test fun everyMovieIsOnOneShelf() {
        val c = Catalog(listOf(title("Die Hard", "Action", "Thriller"), title("Airplane!", "Comedy"),
            title("Beverly Hills Cop", "Action", "Comedy"), title("Gremlins", "Comedy", "Horror"), title("Mystery tape")))
        val shelves = c.genreShelves.toMap()
        assertEquals(c.titles.size, shelves.values.sumOf { it.size })
        assertEquals(listOf("Die Hard"), shelves["Action"]!!.map { it.name })
        assertEquals(listOf("Airplane!", "Beverly Hills Cop"), shelves["Comedy"]!!.map { it.name })
        assertEquals(listOf("Gremlins"), shelves["Horror"]!!.map { it.name })
        assertEquals(Catalog.OTHER, c.genreShelves.last().first)
    }

    @Test fun aSeriesSitsTogetherOnOneShelf() {
        fun art(collection: Int?) = Art(poster = null, backdrop = null, overview = null, year = null, collection = collection)
        // the Dalmatians problem: animated original, live-action remake, a kids-tagged special
        val animated = title("One Hundred and One Dalmatians", "Animation", "Family").copy(year = "1961", art = art(7))
        val live = title("101 Dalmatians", "Family", "Comedy").copy(year = "1996", art = art(7))
        val special = title("101 Dalmatians Christmas", "Animation").copy(year = "1998", kids = true, art = art(7))
        val other = title("Die Hard", "Action", "Thriller")
        val c = Catalog(listOf(animated, live, special, other))
        // the cartoons sit together in Animation (the kids-tagged special included);
        // the live-action remake keeps its own shelf — a series unifies within its medium
        assertEquals("Animation", c.sectionOf(animated))
        assertEquals("Family", c.sectionOf(live))
        assertEquals("Animation", c.sectionOf(special))
        val shelves = c.genreShelves.toMap()
        assertEquals(2, shelves["Animation"]!!.size)
        assertEquals(1, shelves["Family"]!!.size)
        assertEquals(null, shelves["Kids"])
        assertEquals(c.titles.size, shelves.values.sumOf { it.size })
        // shelfTitles agrees with genreShelves
        assertEquals(2, c.shelfTitles("Animation").size)
    }

    @Test fun animatedDalmatiansSitTogetherByName() {
        // the real feed shapes: spelled-out number, Christmas special with the kids flag, sequel marker
        assertEquals("dalmatians", seriesKey("One Hundred and One Dalmatians"))
        assertEquals("dalmatians", seriesKey("101 Dalmatians Christmas"))
        assertEquals("dalmatians", seriesKey("101 Dalmatians II: Patch's London Adventure"))
        assertEquals("dalmatians", seriesKey("1961 101 Dalmatians"))
        val original = title("One Hundred and One Dalmatians", "Adventure", "Animation", "Comedy").copy(key = "d61", year = "1961")
        val sequel = title("101 Dalmatians II: Patch's London Adventure", "Animation", "Adventure", "Comedy").copy(key = "d03", year = "2003")
        val christmas = title("101 Dalmatians Christmas", "Animation", "Family").copy(key = "d98", year = "1998", kids = true)
        val live101 = title("101 Dalmatians", "Comedy", "Adventure", "Crime").copy(key = "d96", year = "1996")
        val live102 = title("102 Dalmatians", "Family", "Comedy", "Adventure").copy(key = "d00", year = "2000")
        val c = Catalog(listOf(original, sequel, christmas, live101, live102))
        assertEquals("Animation", c.sectionOf(original))
        assertEquals("Animation", c.sectionOf(sequel))
        assertEquals("Animation", c.sectionOf(christmas))
        // live-action ones together on their own shelf, not with the cartoons; a family
        // comedy is a family movie first, so the 1-1 tie goes to Family, not Comedy
        assertEquals(c.sectionOf(live101), c.sectionOf(live102))
        assertEquals("Family", c.sectionOf(live101))
    }

    @Test fun starWarsSagaSitsTogether() {
        // the real feed shapes: only Empire is a confirmed movie with genres; the rest are
        // TMDB suggestions with no genres yet, shelved in Other until their art arrives
        assertEquals("star wars", seriesKey("The Empire Strikes Back"))
        assertEquals("star wars", seriesKey("Return of the Jedi"))
        assertEquals("star wars", seriesKey("Star Wars: Episode I - The Phantom Menace"))
        val empire = title("The Empire Strikes Back", "Adventure", "Sci-Fi", "Fantasy").copy(key = "sw5", year = "1980")
        val jedi = title("Return of the Jedi").copy(key = "sw6", year = "1983")
        val hope = title("Star Wars").copy(key = "sw4", year = "1977")
        val phantom = title("Star Wars: Episode I - The Phantom Menace").copy(key = "sw1", year = "1999")
        val c = Catalog(listOf(empire, jedi, hope, phantom))
        assertEquals("Science Fiction", c.sectionOf(empire))
        assertEquals("Science Fiction", c.sectionOf(jedi))
        assertEquals("Science Fiction", c.sectionOf(hope))
        assertEquals("Science Fiction", c.sectionOf(phantom))
    }

    @Test fun seriesNamesGroupSequelsWithoutACollection() {
        assertEquals("friday the 13th", seriesKey("Friday the 13th Part 2"))
        assertEquals("friday the 13th", seriesKey("Friday the 13th"))
        assertEquals("dalmatians", seriesKey("102 Dalmatians"))
        assertEquals("star wars", seriesKey("Star Wars: Episode IV - A New Hope"))
        assertEquals("rocky", seriesKey("Rocky II"))
        // video-magazine issues are one series however the issue marker is written
        assertEquals("411vm", seriesKey("411VM Issue #15"))
        assertEquals("411vm", seriesKey("411VM Issue 01"))
        assertEquals("411vm", seriesKey("411vm issue4"))
        assertEquals("411vm", seriesKey("411VM - Around the World"))
        assertEquals("411vm", seriesKey("411VM: Issue 36"))
        // no collection: the name alone still keeps the series together, majority shelf wins
        val a = title("Jaws", "Horror", "Thriller").copy(year = "1975")
        val b = title("Jaws 2", "Thriller", "Adventure").copy(year = "1978")
        val c = Catalog(listOf(a, b))
        assertEquals(c.sectionOf(a), c.sectionOf(b))
    }

    @Test fun remakesDontCrossEraOrMediumShelves() {
        // Mighty Joe Young: the 1998 remake must not be pulled into the 1949 original's Classics
        val joe49 = title("Mighty Joe Young", "Adventure", "Fantasy", "Drama").copy(key = "joe49", year = "1949")
        val joe98 = title("Mighty Joe Young", "Adventure", "Family").copy(key = "joe98", year = "1998")
        // Animal Farm: the live-action 1999 adaptation must not join the 1954 cartoon in Animation
        val farm54 = title("Animal Farm", "Animation", "Drama").copy(key = "farm54", year = "1954")
        val farm99 = title("Animal Farm", "Drama", "Comedy", "Family").copy(key = "farm99", year = "1999")
        val c = Catalog(listOf(joe49, joe98, farm54, farm99))
        assertEquals("Classics", c.sectionOf(joe49))
        assertEquals("Family", c.sectionOf(joe98))
        assertEquals("Animation", c.sectionOf(farm54))
        assertEquals("Family", c.sectionOf(farm99))
    }

    @Test fun unidentifiedIssuesFollowTheirSeries() {
        // only one 411VM issue is identified (a skate tape: Documentary+Music, skateboard tag);
        // its unidentified siblings must not be left behind on Other
        val skateArt = Art(poster = null, backdrop = null, overview = null, year = null, tags = listOf("skateboarding"))
        val known = title("411VM Issue #15", "Documentary", "Music").copy(year = "1996", art = skateArt)
        val unknown1 = title("411VM Issue 01")
        val unknown2 = title("411VM - Around the World")
        val c = Catalog(listOf(known, unknown1, unknown2))
        assertEquals("Documentary", c.sectionOf(known))
        assertEquals("Documentary", c.sectionOf(unknown1))
        assertEquals("Documentary", c.sectionOf(unknown2))
    }

    @Test fun realTrailerBeforeTeasersAndClips() {
        fun v(key: String, type: String, official: Boolean = true, site: String = "YouTube") =
            JSONObject().put("key", key).put("type", type).put("official", official).put("site", site).put("iso_639_1", "en")
        val picked = Trailers.best(listOf(v("clip", "Clip"), v("teaser", "Teaser"), v("fan", "Trailer", official = false),
            v("vimeo", "Trailer", site = "Vimeo"), v("real", "Trailer"), v("bts", "Behind the Scenes")))
        assertEquals(listOf("real", "fan", "teaser"), picked)
    }
}
