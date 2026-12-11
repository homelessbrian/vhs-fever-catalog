package org.vhsfever.tv

import org.json.JSONArray
import java.io.File
import org.json.JSONObject

/** The format word in a tape's bot-given name ("1977 DVD · Full screen"). */
private val MEDIA_WORD = Regex("\\b(DVD|VHS|LASERDISC|BETAMAX|BLU-RAY)\\b")

/** One playable file on archive.org. */
data class Source(
    val id: String,
    val name: String,
    val url: String,
    val format: String,
    val isArchiveCopy: Boolean,
)

/** One tape (one file Brian marked good), plus backup copies of the same recording. */
data class Tape(
    val fileId: String,
    val label: String,          // "1992 VHS · Version 2 · Canadian Copy"
    val fileName: String,
    val archiveItem: String,
    val minutes: Int?,
    val sources: List<Source>,  // the marked file first, then backups to try if it won't play
    val media: String? = null,
    val releaseYear: String? = null,
    val addedAt: String = "",   // when it was marked good
    val group: String = fileId, // copies of the same recording share this; the bot names it "tg"
    val rank: Int = Int.MAX_VALUE,  // the bot's order: lowest plays first
    val hidden: Boolean = false,    // no sound: only listed when there is no other tape
    val pinnedAt: String? = null,   // Brian chose this copy to play first (when)
)

/** One box on the shelf: a movie or show, with every good tape of it. */
data class Title(
    val key: String,
    val name: String,
    val year: String?,
    val poster: String?,
    val posterIsSuggestion: Boolean,  // poster from a TMDB guess nobody has confirmed yet
    val overview: String?,
    val shelf: String,
    val tapes: List<Tape>,
    val tmdbId: Int? = null,        // confirmed or suggested TMDB entry, used to fetch art
    val tmdbType: String = "movie",
    val searchName: String = name,  // what to search TMDB for when there is no TMDB entry yet
    val searchYear: String? = null,
    val confirmed: Boolean = false,  // Brian picked the TMDB match in the review app
    val backdrop: String? = null,
    val genres: List<String> = emptyList(),
    val addedAt: String = "",        // when the newest tape of it was marked good
    val adult: Boolean = false,      // adult tape: only behind the red curtain, never on the shelves
    val box: BoxScan? = null,        // real VHS sleeve scan (videotapes.io), when there is one
    val art: Art? = null,            // everything TMDB knows, for the printed back and spine
    val shots: List<File> = emptyList(),  // screenshots taken from this movie's own tape
    val colors: BoxColors? = null,   // colours picked from the poster
    val posterFrom: String = "TMDB", // where the poster came from: "btttr.cc" first, TMDB as backup
    val kidsLook: Boolean = false,   // made-up box uses the kids' looks (see withKidsLooks)
    val kids: Boolean = false,       // the bot says it is for small children: it sits on the Kids shelf
    val managerPick: Boolean = false, // Brian hand-picked it in the review app for Manager's Picks
    val shelfMove: String? = null,    // the shelf Brian moved it to in the review app: wins over the bot's shelf
    val votes: Int = 0,               // TMDB vote count: how well-known it is, for The Wall
) {
    /** The one store section this tape sits in (like a real rental store, never two). */
    val section: String by lazy { shelfMove?.takeIf { it in STORE_SHELVES }
        ?: if (kids) "Kids" else storeSection(genres, year, art?.tags ?: emptyList()) }

    /** Fills in TMDB art and blurb; the poster counts as confirmed only when the TMDB match is. */
    fun withArt(a: Art?): Title = if (a == null) this else copy(
        art = a,
        poster = poster ?: a.poster,
        posterIsSuggestion = if (poster != null) posterIsSuggestion else !confirmed,
        overview = overview ?: a.overview,
        year = year ?: a.year,
        backdrop = backdrop ?: a.backdrop,
        genres = genres.ifEmpty { a.genres },
    )
}

/** [titles] are the shelves; [curtain] holds adult tapes, shown only behind the red curtain. */
data class Catalog(val titles: List<Title>, val curtain: List<Title> = emptyList()) {
    /** Newest tapes marked good first. */
    val newArrivals: List<Title> by lazy { titles.sortedByDescending { it.addedAt } }

    /**
     * Tapes part-watched, most recently watched first, with how far through each one is (0–1).
     * [positions], [durations] and [watchedAt] are the player's saved places, by tape file id.
     * Adult tapes never appear here: they stay behind the curtain.
     */
    fun continueWatching(positions: Map<String, Long>, durations: Map<String, Long>,
                         watchedAt: Map<String, Long>): List<Pair<Title, Float>> =
        titles.mapNotNull { t ->
            val tape = t.tapes.filter { (positions[it.fileId] ?: 0L) > 30_000L }
                .maxByOrNull { watchedAt[it.fileId] ?: 0L } ?: return@mapNotNull null
            val pos = positions.getValue(tape.fileId)
            val dur = durations[tape.fileId] ?: tape.minutes?.let { it * 60_000L } ?: 0L
            val frac = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
            if (frac >= 0.97f) null else Triple(t, frac, watchedAt[tape.fileId] ?: 0L)
        }.sortedByDescending { it.third }.map { it.first to it.second }

    /**
     * The shelf a title actually sits on. A series sits together on one shelf, like a real store:
     * titles in the same TMDB collection (or, with no collection, sharing a series name once sequel
     * markers are stripped) all take the shelf most of them are on — ties go to the earliest movie's.
     * So the Dalmatians aren't split between Kids, Animation and Family.
     */
    val sectionByKey: Map<String, String> by lazy {
        val out = HashMap<String, String>()
        fun unify(members: List<Title>) {
            // A movie Brian moved stays where he put it: it neither votes nor gets pulled along.
            val members = members.filter { it.shelfMove !in STORE_SHELVES }
            if (members.size < 2) return
            // A series unifies within its medium: the animated Dalmatians sit together in Animation
            // (the kids-tagged Christmas special included — it is a cartoon), the live-action ones
            // together elsewhere, and neither side drags the other across (Animal Farm 1999 stays
            // out of the 1954 cartoon's shelf)
            for (group in members.groupBy { "Animation" in it.genres || it.section == "Animation" }.values) {
                if (group.size < 2) continue
                // unidentified tapes ("Other") don't vote: a series follows its identified members,
                // so one matched 411VM issue pulls its unmatched siblings onto the same shelf
                val voters = group.filter { it.section != OTHER }.ifEmpty { group }
                val counts = voters.groupingBy { it.section }.eachCount()
                val best = counts.values.max()
                val tied = voters.filter { counts[it.section] == best }
                // a family comedy is a family movie first: on a tie Family beats Comedy (the
                // live-action Dalmatians split one vote each); otherwise earliest movie wins
                val chosen = (tied.firstOrNull { it.section == "Family" } ?: tied.minByOrNull {
                    it.year?.take(4)?.toIntOrNull() ?: Int.MAX_VALUE
                })?.section ?: continue
                for (m in group) {
                    if (m.section == chosen) continue
                    // Classics is an era shelf: a series never pulls a newer remake into it (Mighty
                    // Joe Young 1998 stays out of the 1949 original's Classics), nor an oldie out of it
                    val pre1960 = (m.year?.take(4)?.toIntOrNull() ?: Int.MAX_VALUE) < CLASSICS_BEFORE
                    if (chosen == "Classics" && !pre1960) continue
                    if (m.section == "Classics" && chosen != "Classics") continue
                    out[m.key] = chosen
                }
            }
        }
        titles.filter { it.art?.collection != null }.groupBy { it.art!!.collection!! }.values.forEach(::unify)
        titles.filter { it.key !in out }.groupBy { seriesKey(it.name) }.values.forEach(::unify)
        out
    }

    fun sectionOf(t: Title): String = t.shelfMove?.takeIf { it in STORE_SHELVES } ?: sectionByKey[t.key] ?: t.section

    /**
     * Each store section with its titles, in the store's order (see STORE_SHELVES); empty shelves are left out
     * and movies TMDB gives no genre go on "Other", last. A movie is on one shelf only, like a real rental store.
     */
    val genreShelves: List<Pair<String, List<Title>>> by lazy {
        val bySection = titles.groupBy { sectionOf(it) }
        STORE_SHELVES.mapNotNull { s -> bySection[s]?.let { s to it } } +
            listOfNotNull(bySection[OTHER]?.let { OTHER to it })
    }

    /** Brian's hand-picked tapes (marked in the review app). A pick still sits on its own genre shelf too. */
    val managerPicks: List<Title> by lazy { titles.filter { it.managerPick } }

    /** The Wall: the well-known VHS-era titles face-out at the front, like a real store's wall.
     *  Ranked by TMDB votes; until votes land in the feed, era titles with posters stand in. */
    val theWall: List<Title> by lazy {
        val era = titles.filter { t ->
            val y = t.year?.take(4)?.toIntOrNull()
            !t.adult && !t.kids && y != null && y in 1970..1999 && t.poster != null
        }
        val ranked = era.filter { it.votes > 0 }.sortedByDescending { it.votes }
        // Until TMDB votes land in the feed, a hand-picked classics list stands in
        // (copies-on-hand ranking just makes a Disney wall with a stray Scooby-Doo).
        val picked = if (ranked.size >= 12) ranked else
            era.filter { seriesKey(it.name) in WALL_CLASSICS }
                .sortedBy { WALL_CLASSICS.indexOf(seriesKey(it.name)) }
        // Collections sit together, in year order, at their best member's spot.
        val best = picked.withIndex().groupBy { seriesKey(it.value.name) }
            .mapValues { (_, v) -> v.minOf { it.index } }
        picked.sortedWith(compareBy({ best[seriesKey(it.name)] ?: Int.MAX_VALUE },
            { it.year?.take(4)?.toIntOrNull() ?: Int.MAX_VALUE })).take(48)
    }

    /** Cult favourites, going by TMDB's tags. Like the holiday racks, it's a display: the tape keeps its genre shelf. */
    val cultClassics: List<Title> by lazy { titles.filter { isCultClassic(it) } }

    /** The tapes on a genre shelf, or on a display (holiday, Manager's Picks, Cult Classics) when [name] is one. */
    fun shelfTitles(name: String): List<Title> = when (name) {
        THE_WALL -> theWall
        MANAGERS_PICKS -> managerPicks
        CULT_CLASSICS -> cultClassics
        else -> {
            val h: Holiday? = Holidays.ALL.firstOrNull { it.name == name }
            if (h != null) titles.filter { t -> Holidays.matches(t, h) } else titles.filter { t -> sectionOf(t) == name }
        }
    }

    /** The displays at the front of the store right now: holidays first, then Manager's Picks and Cult Classics. */
    fun displays(today: java.time.LocalDate = java.time.LocalDate.now()): List<Pair<String, List<Title>>> =
        listOf(THE_WALL to theWall).filter { it.second.isNotEmpty() } +
            holidayShelves(today).map { it.first.name to it.second } +
            listOf(MANAGERS_PICKS to managerPicks, CULT_CLASSICS to cultClassics).filter { it.second.isNotEmpty() }

    /** The holiday displays up right now (about 3 weeks before each holiday to a week after), nearest first. */
    fun holidayShelves(today: java.time.LocalDate = java.time.LocalDate.now()): List<Pair<Holiday, List<Title>>> =
        Holidays.active(today).mapNotNull { h -> titles.filter { Holidays.matches(it, h) }.takeIf { it.isNotEmpty() }?.let { h to it } }

    companion object {
        const val OTHER = "Other"
        const val CONTINUE_WATCHING = "Continue Watching"
        const val THE_WALL = "Top Rentals"

        /** Series keys of the classics that stand in on The Wall until votes arrive. */
        val WALL_CLASSICS = listOf(
            "back to the future", "ghostbusters", "princess bride", "who framed roger rabbit",
            "total recall", "star wars", "spaceballs", "home alone", "jurassic park", "toy story",
            "thing", "nightmare on elm street", "friday the 13th", "re-animator",
            "close encounters of the third kind", "robocop", "short circuit", "labyrinth",
            "halloween", "evil dead", "they live", "trading places", "wayne's world",
            "big trouble in little china", "karate kid", "revenge of the nerds",
            "american werewolf in london", "videodrome", "return of the living dead",
            "caddyshack", "bill & ted's excellent adventure", "ace ventura", "mask", "legend",
            "young frankenstein", "blazing saddles", "fly", "big", "overboard", "sandlot",
            "hook", "rocketeer", "dick tracy", "batteries not included", "last starfighter",
            "monster squad", "night of the creeps", "maximum overdrive", "cujo", "carrie",
            "near dark", "house", "lion king", "aladdin", "beauty and the beast",
            "little mermaid", "jungle book", "robin hood", "mulan", "tarzan",
        )
        const val MANAGERS_PICKS = "Manager's Picks"
        const val CULT_CLASSICS = "Cult Classics"

        /** TMDB tags that mean a movie has a cult following. */
        val CULT_TAGS = setOf("cult film", "cult classic", "cult favorite", "midnight movie")

        fun isCultClassic(t: Title): Boolean = !t.adult && t.art?.tags.orEmpty().any { it.lowercase() in CULT_TAGS }

        /** Everything on the shelves is a VHS movie now. */
        const val SHELF = "VHS Movies"

        /** Builds the shelf from the movie list and the saved review decisions. */
        fun build(feedText: String, decisionsText: String): Catalog = build(listOf { feedText }, decisionsText)

        /**
         * Builds the shelf from the movie list and the saved review decisions. A file is on the
         * shelf only when Brian marked it good (or asked for it by hand, tg "thand"): Bot sure
         * titles wait in the review app for his approval, they do not shelve themselves.
         * Several lists can be given (tests use this); a file in more
         * than one is only added once.
         */
        fun build(feeds: List<() -> String>, decisionsText: String): Catalog {
            val decisions = JSONObject(decisionsText).optJSONObject("files") ?: JSONObject()
            val good = HashMap<String, JSONObject>()
            val bad = HashSet<String>()
            val pinned = HashMap<String, String>()   // file -> when Brian chose it to play first
            val picks = HashSet<String>()             // files of movies Brian put on Manager's Picks
            for (k in decisions.keys()) {
                val d = decisions.optJSONObject(k) ?: continue
                when (d.optString("status")) { "good" -> good[k] = d; "bad" -> bad += k }
                if (d.optBoolean("play_first")) pinned[k] = d.optString("updated_at")
                if (d.optBoolean("manager_pick")) picks += k
            }
            val found = mutableListOf<Triple<String, Tape, Meta>>()
            val seen = HashSet<String>()
            // Every copy of each recording, whether or not it was marked: they are the backups.
            val groupNames = HashMap<String, String>()
            val groupFiles = HashMap<String, MutableList<JSONObject>>()

            for (readFeed in feeds) {
                val feed = JSONObject(readFeed())
                val listDate = feed.optString("generated_at")
                for (t in feed.optJSONArray("titles").objs()) {
                    // For now any TMDB suggestion is used for art (marked as a suggestion on screen).
                    val candidate = t.optJSONObject("tmdb")?.optJSONArray("c")?.optJSONObject(0)
                        ?.takeIf { it.optInt("tmdb_id") > 0 }
                    // The movie the bot is sure about, with its genres.
                    val botMovie = t.optJSONObject("movie")?.takeIf { it.optInt("tmdb_id") > 0 }
                    val feedGenres = t.optJSONArray("genres").strings()
                    val adult = t.optBoolean("adult")
                    val recs = t.optJSONArray("un").objs().map { null to it } +
                        t.optJSONArray("eds").objs().flatMap { e -> e.optJSONArray("recs").objs().map { e to it } }
                    for ((ed, rec) in recs) {
                        for (seg in rec.optJSONArray("segs").objs()) {
                            // Include files a web browser can't play (MKV, MPEG-2, AVI): the TV player may still manage them.
                            val srcs = seg.optJSONArray("src").objs()
                            for (src in srcs) {
                                src.str("tg")?.let { g ->
                                    src.str("lab")?.let { groupNames[g] = it }
                                    if (src.optString("id") !in bad) groupFiles.getOrPut(g) { mutableListOf() } += src
                                }
                            }
                            for (src in srcs) {
                                val id = src.optString("id")
                                // The Archive's own copy is only a backup of the original, not a tape of its own.
                                val hasOriginal = srcs.any { it.optString("role") != "archive_derivative" }
                                val byHand = (t.optBoolean("hand") || src.str("tg")?.startsWith("thand") == true) && botMovie != null &&
                                    !(src.optString("role") == "archive_derivative" && hasOriginal)
                                val d = good[id] ?: (if (byHand && id !in bad) JSONObject() else null) ?: continue
                                if (!seen.add(id)) continue
                                val movie = d.optJSONObject("movie")
                                val release = d.optJSONObject("release")
                                // Unassigned recordings have no edition to carry the format, but the
                                // bot's tape name says it ("1977 DVD · Full screen") — believe that,
                                // so a DVD gets the disc loading animation and a DVD case, not VHS.
                                val media = if (srcs.any { it.optString("n").endsWith(".iso", true) }) "DVD"
                                    else release?.str("media") ?: ed?.str("media")
                                    ?: src.str("lab")?.let { MEDIA_WORD.find(it)?.value }
                                val year = release?.str("year") ?: ed?.str("year")
                                val shelf = SHELF
                                val tape = Tape(
                                    fileId = id,
                                    label = tapeLabel(media, year, rec.str("ver"), rec.optJSONArray("notes").strings() +
                                        listOfNotNull(release?.str("notes"))),
                                    fileName = src.optString("n"),
                                    archiveItem = src.optString("item"),
                                    minutes = src.optDouble("dur").takeIf { !it.isNaN() && it > 0 }?.let { Math.round(it / 60).toInt() },
                                    sources = orderSources(id, srcs),
                                    media = media?.takeIf { it != "TAPE_UNSPECIFIED" },
                                    releaseYear = year,
                                    addedAt = d.optString("added_at").ifBlank { d.optString("updated_at") }.ifBlank { listDate },
                                    group = src.str("tg") ?: id,
                                    rank = if (src.has("pk")) src.optInt("pk") else Int.MAX_VALUE,
                                    hidden = src.optBoolean("hide"),
                                    pinnedAt = pinned[id],
                                )
                                val meta = if (adult) Meta(
                                    // Behind the curtain: a plain box with the name. No TMDB art is ever looked up.
                                    key = "adult:" + t.optString("id"),
                                    name = movie?.str("title")?.takeIf { movie.optString("source") != "none" } ?: cleanName(t.optString("t")),
                                    year = movie?.str("year"), poster = null, suggested = false, overview = null, shelf = shelf,
                                    adult = true,
                                ) else if (movie != null && movie.optString("title").isNotBlank()) Meta(
                                    key = "tmdb:" + movie.optInt("tmdb_id"), name = movie.optString("title"),
                                    year = movie.str("year"), poster = movie.str("poster"), suggested = false,
                                    overview = null, shelf = shelf,
                                    tmdbId = movie.optInt("tmdb_id").takeIf { it > 0 }, tmdbType = movie.optString("type", "movie"),
                                    genres = movie.optJSONArray("genres").strings().ifEmpty {
                                        if (botMovie?.optInt("tmdb_id") == movie.optInt("tmdb_id")) feedGenres else emptyList() },
                                ) else if (botMovie != null) Meta(
                                    key = "tmdb:" + botMovie.optInt("tmdb_id"), name = botMovie.str("title") ?: t.optString("t"),
                                    year = botMovie.str("year"), poster = botMovie.str("poster"), suggested = false,
                                    overview = botMovie.str("overview"), shelf = shelf,
                                    tmdbId = botMovie.optInt("tmdb_id"), tmdbType = botMovie.optString("type", "movie"),
                                    genres = feedGenres, backdrop = botMovie.str("backdrop"), votes = botMovie.optInt("votes"),
                                ) else Meta(
                                    key = "title:" + t.optString("id"), name = candidate?.str("title") ?: cleanName(t.optString("t")),
                                    year = candidate?.str("release_date")?.take(4), poster = candidate?.str("poster"),
                                    suggested = true, overview = candidate?.str("overview"), shelf = shelf,
                                    tmdbId = candidate?.optInt("tmdb_id"), tmdbType = candidate?.str("media_type") ?: "movie",
                                    feedName = t.optString("t"),
                                )
                                found += Triple(t.optString("id"), tape, meta.copy(kids = t.optBoolean("kids")))
                            }
                        }
                    }
                }
            }

            // A movie confirmed on one tape applies to the other tapes the catalog grouped with it.
            val confirmed = HashMap<String, Meta>()
            for ((tid, _, m) in found) if (m.key.startsWith("tmdb:")) confirmed.putIfAbsent(tid, m)
            val groups = LinkedHashMap<String, MutableList<Pair<Tape, Meta>>>()
            for ((tid, tape, m) in found) {
                val meta = if (m.key.startsWith("title:")) confirmed[tid]?.copy(shelf = m.shelf) ?: m else m
                groups.getOrPut(meta.key) { mutableListOf() } += tape to meta
            }
            // An unmatched copy whose TMDB guess is a movie already on the shelf, under the same
            // name, is the same movie: one box, not two.
            for (k in groups.keys.filter { it.startsWith("title:") }) {
                val list = groups[k] ?: continue
                val m = list.first().second
                val into = m.tmdbId?.let { groups["tmdb:$it"] } ?: continue
                if (sameName(m.name, into.first().second.name)) { into += list; groups.remove(k) }
            }

            val titles = groups.values.map { list ->
                val metas = list.map { it.second }
                val best = metas.firstOrNull { !it.suggested && it.poster != null } ?: metas.first()
                Title(
                    key = best.key, name = best.name, year = best.year,
                    poster = metas.firstNotNullOfOrNull { it.poster },
                    posterIsSuggestion = metas.none { !it.suggested && it.poster != null },
                    overview = metas.firstNotNullOfOrNull { it.overview },
                    shelf = metas.groupingBy { it.shelf }.eachCount().maxBy { it.value }.key,
                    tapes = tapesOf(list.map { it.first }.distinctBy { it.fileId }, groupNames, groupFiles),
                    tmdbId = (metas.firstOrNull { !it.suggested && it.tmdbId != null } ?: metas.firstOrNull { it.tmdbId != null })?.tmdbId,
                    tmdbType = (metas.firstOrNull { !it.suggested && it.tmdbId != null } ?: metas.firstOrNull { it.tmdbId != null })?.tmdbType ?: "movie",
                    confirmed = metas.any { !it.suggested },
                    genres = metas.firstOrNull { it.genres.isNotEmpty() }?.genres ?: emptyList(),
                    backdrop = metas.firstNotNullOfOrNull { it.backdrop },
                    addedAt = list.maxOf { it.first.addedAt },
                    searchName = searchQuery(metas.firstNotNullOfOrNull { it.feedName } ?: best.name).first,
                    // Tape years are release years of the tape, not the film, so they are not used here.
                    searchYear = searchQuery(metas.firstNotNullOfOrNull { it.feedName } ?: best.name).second,
                    adult = metas.any { it.adult },
                    kids = metas.any { it.kids },
                    votes = metas.maxOfOrNull { it.votes } ?: 0,
                    managerPick = list.any { it.first.fileId in picks },
                )
            }.flatMap(::splitFormats).sortedBy { sortKey(it.name) }
            return Catalog(titles.filter { !it.adult }, titles.filter { it.adult })
        }

        /** Added to a movie's key for its DVD box, when the movie is on the shelves as a tape too. */
        const val DVD_KEY = "|dvd"

        /**
         * A movie the store has on both tape and DVD stands on the shelf as two boxes, like a real store:
         * the tape box holds only its tapes and the DVD box only its discs, so each opens on its own.
         */
        fun splitFormats(t: Title): List<Title> {
            val (discs, tapes) = t.tapes.partition { it.media == "DVD" }
            if (discs.isEmpty() || tapes.isEmpty()) return listOf(t)
            return listOf(
                t.copy(tapes = tapes, addedAt = tapes.maxOf { it.addedAt }),
                t.copy(key = t.key + DVD_KEY, tapes = discs, addedAt = discs.maxOf { it.addedAt }),
            )
        }

        private data class Meta(
            val key: String, val name: String, val year: String?, val poster: String?,
            val suggested: Boolean, val overview: String?, val shelf: String,
            val tmdbId: Int? = null, val tmdbType: String = "movie",
            val feedName: String? = null,
            val genres: List<String> = emptyList(),
            val backdrop: String? = null,
            val adult: Boolean = false,
            val kids: Boolean = false,
            val votes: Int = 0,
        )

        fun tapeLabel(media: String?, year: String?, version: String?, notes: List<String>): String {
            val m = media?.takeIf { it != "TAPE_UNSPECIFIED" } ?: if (media == "TAPE_UNSPECIFIED") "Tape" else null
            val parts = mutableListOf<String>()
            listOfNotNull(year, m).joinToString(" ").takeIf { it.isNotBlank() }?.let { parts += it }
            version?.takeIf { it.isNotBlank() }?.let { parts += "Version $it" }
            parts += notes.filter { it.isNotBlank() }.distinct()
            return parts.joinToString(" · ").ifBlank { "Tape" }
        }

        /**
         * Copies of the same recording become one tape: named by the bot, with every copy behind it
         * as a backup (the TV tries the next one when a copy won't play). The copy Brian chose to play
         * first leads; then the bot's order. A tape with no sound is only listed when it's the only one.
         * Lists from before the bot named tapes have no groups: then each file is its own tape.
         */
        fun tapesOf(tapes: List<Tape>, names: Map<String, String>, files: Map<String, List<JSONObject>>): List<Tape> {
            val merged = tapes.groupBy { it.group + "|" + (it.media ?: "") }.map { (key, members) ->
                val g = key.substringBefore("|")
                val ms = members.sortedBy { it.rank }
                val lead = ms.firstOrNull { it.pinnedAt != null } ?: ms.first()
                val backups = files[g].orEmpty().sortedBy { if (it.has("pk")) it.optInt("pk") else Int.MAX_VALUE }
                // backups keep the bot's order (best recording first); Ogg copies go last
                val extra = backups.flatMap { orderSources("", listOf(it)) }.partition { !it.name.lowercase().endsWith(".ogv") }
                val sources = (listOf(lead) + ms.filter { it !== lead }).flatMap { it.sources } + extra.first + extra.second
                lead.copy(
                    label = (names[g] ?: lead.label).let {
                        if (sources.any { s -> s.name.endsWith(".iso", true) }) it.replace("VHS", "DVD") else it
                    },
                    sources = sources.distinctBy { it.url },
                    pinnedAt = ms.mapNotNull { it.pinnedAt }.maxOrNull(),
                    hidden = ms.all { it.hidden },
                    addedAt = ms.maxOf { it.addedAt },
                )
            }
            val listed = merged.filter { !it.hidden }.ifEmpty { merged }
            return listed.sortedWith(
                compareBy<Tape>({ it.pinnedAt == null }).thenByDescending { it.pinnedAt ?: "" }
                    .thenBy { it.rank }.thenBy { it.label }.thenBy { it.fileName })
        }

        private fun sameName(a: String, b: String): Boolean {
            fun n(s: String) = s.lowercase().replace(Regex("^(the|a|an) "), "").replace(Regex("[^a-z0-9]"), "")
            val x = n(a); val y = n(b)
            return x.isNotEmpty() && y.isNotEmpty() && (x == y || x.contains(y) || y.contains(x))
        }

        /** The file Brian marked first; then Archive's own MP4 copies; Ogg copies last. */
        fun orderSources(markedId: String, srcs: List<JSONObject>): List<Source> {
            fun rank(o: JSONObject): Int {
                if (o.optString("id") == markedId) return 0
                val n = o.optString("n").lowercase()
                return when {
                    n.endsWith(".mp4") || n.endsWith(".m4v") -> 1
                    n.endsWith(".mkv") || n.endsWith(".webm") -> 2
                    n.endsWith(".ogv") -> 4
                    else -> 3
                }
            }
            return srcs.sortedBy { rank(it) }.map {
                Source(it.optString("id"), it.optString("n"),
                    it.optString("url").ifBlank { archiveUrl(it.optString("item"), it.optString("n")) }, it.optString("fmt"),
                    it.optString("role") == "archive_derivative")
            }.distinctBy { it.url }
        }

        /** "0 JeffLynnesEloHydeParkHq mp4" -> "0 JeffLynnesEloHydeParkHq"; keeps the rest as written. */
        fun cleanName(s: String): String =
            s.replace(Regex("\\s+(mp4|mkv|avi|mpg|ia)\\s*$", RegexOption.IGNORE_CASE), "").trim().ifBlank { s }

        /**
         * A TMDB search from a catalog name: drops "(1992, UK VHS)", "[UPSCALED]", track numbers like "02 ",
         * a trailing "new"; a leading year ("1996 Sonic…") becomes the search year.
         */
        fun searchQuery(name: String): Pair<String, String?> {
            var q = name.replace(Regex("\\([^)]*\\)|\\[[^]]*]"), " ")
            q = q.replace(Regex("^0\\d\\s+"), "").replace(Regex("\\s+new\\s*$", RegexOption.IGNORE_CASE), "")
            var year: String? = null
            Regex("^((?:19|20)\\d\\d)\\s+(.+)$").find(q.trim())?.let { m -> year = m.groupValues[1]; q = m.groupValues[2] }
            return q.replace(Regex("\\s+"), " ").trim().trimEnd('.', '-', ' ').ifBlank { name } to year
        }

        /**
         * The Archive's download link for a file, the same link the bot writes (the TV's movie list leaves
         * it out to stay small). Spaces and other characters are %-encoded; slashes in the name are kept.
         */
        fun archiveUrl(item: String, name: String): String {
            val sb = StringBuilder("https://archive.org/download/").append(item).append('/')
            for (b in name.toByteArray(Charsets.UTF_8)) {
                val c = b.toInt() and 0xFF
                val ch = c.toChar()
                if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch in "_.-~/") sb.append(ch)
                else sb.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
            }
            return sb.toString()
        }

        fun sortKey(name: String): String =
            name.lowercase().removePrefix("the ").removePrefix("a ").removePrefix("an ").trim()
    }
}

private fun JSONObject.str(k: String): String? =
    if (isNull(k)) null else optString(k).takeIf { it.isNotBlank() && it != "null" }

private fun JSONArray?.objs(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

private fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { opt(it) as? String }

/** Brian's store shelves, in the order they're stocked. A movie TMDB gives no genre goes on "Other", last. */
val STORE_SHELVES = listOf(
    "Action", "Adventure", "Animation", "Kids", "Comedy", "Drama", "Romance", "Thriller", "Horror", "Science Fiction",
    "Fantasy", "Mystery", "Crime", "Family", "Western", "War", "Music & Musicals", "Documentary", "Classics",
)

/** Live-action movies made before this year go on the Classics shelf. */
const val CLASSICS_BEFORE = 1960

/**
 * The series a title belongs to, for shelving sequels together when TMDB has no collection for them:
 * the name with subtitles and sequel markers stripped ("Friday the 13th Part 2" → "friday the 13th",
 * "102 Dalmatians" → "dalmatians"). Deliberately conservative: it only strips clear sequel markers.
 */
private val SERIES_ALIASES = mapOf(
    "empire strikes back" to "star wars",
    "return of the jedi" to "star wars",
)

fun seriesKey(name: String): String {
    var s = name.lowercase().trim()
    s = s.removePrefix("the ")
    s = s.substringBefore(" - ").substringBefore(": ").trim()
    s = s.replace(Regex("\\s+(part|chapter|episode|issue|vol\\.?|volume)\\s*#?\\S+$"), "")
    s = s.replace(Regex("\\s+(christmas|holiday)(\\s+special)?$"), "")
    s = s.replace(Regex("\\s+#?(ii|iii|iv|v|vi|vii|viii|ix|x|\\d+)$"), "")
    // leading numbers, spelled out or not ("One Hundred and One Dalmatians", "1961 101 Dalmatians")
    s = s.replace(Regex("^(one\\s+)?(hundred\\s+and\\s+)?(one\\s+)?"), "")
    s = s.replace(Regex("^(\\d+\\s+)+"), "")
    s = s.trim()
    // sequels whose own titles share nothing with the series name: without this the Star Wars
    // saga splits three ways ("star wars" / "empire strikes back" / "return of the jedi") and
    // only the one confirmed movie lands on a real shelf while the rest sit in Other
    return SERIES_ALIASES[s] ?: s
}

/**
 * Where a rental store would file a movie with these TMDB genres, thinking like a Blockbuster clerk:
 * what will the customer feel watching it? One shelf only.
 *  - Tapes made for small children (Bob the Builder, sing-alongs, ABCs; the bot tags them) go in Kids.
 *  - Cartoons go in Animation, whatever their age.
 *  - Other movies made before 1960 go in Classics.
 *  - Concert tapes go in Music & Musicals; other documentaries in Documentary.
 *  - Kids' and family movies go in Family (Home Alone, the Muppets, Mary Poppins).
 *  - Anything scary goes in Horror, even a horror comedy or musical.
 *  - A comedy (Comedy first, or second behind anything but Drama) goes in Comedy. TMDB tags a lot of
 *    comedies "Sci-Fi" or "Fantasy" just for the premise (Back to the Future, Spice World), so those
 *    stay in Comedy: a Fantasy or Sci-Fi tag never outranks a Comedy one.
 *  - Other musicals go in Music & Musicals (Grease, Purple Rain).
 *  - Then Western, War, Science Fiction (Star Wars, Total Recall) and Fantasy (Conan, Labyrinth).
 *    A drama with a sci-fi premise stays in Drama (Donnie Darko, Contact): the Sci-Fi tag only wins
 *    when the movie isn't a drama first.
 *  - The rest by the movie's main genre: Action, Adventure, Thriller, Mystery, Crime, Romance, Drama.
 */
/** TMDB keyword tags that mean "sports tape", however musical its soundtrack is. */
private val SPORT_WORDS = listOf("skate", "surf", "snowboard", "bmx", "sport", "wrestling", "boxing", "martial art")

fun storeSection(genres: List<String>, year: String? = null, tags: List<String> = emptyList()): String {
    val g = genres.map { ArtRepo.shortGenre(it) }.filter { it != "TV Movie" }
    val main = g.firstOrNull() ?: return Catalog.OTHER
    val second = g.getOrNull(1)
    val top2 = g.take(2)
    val made = year?.take(4)?.toIntOrNull()
    return when {
        "Kids" in g -> "Kids"
        "Animation" in g -> "Animation"
        made != null && made < CLASSICS_BEFORE -> "Classics"
        // concert tapes go in Music & Musicals — but a skate/surf/sports tape with a soundtrack
        // (411VM and friends, tagged Documentary+Music by TMDB) is a documentary, not a musical
        "Music" in g && "Documentary" in g ->
            if (tags.any { t -> SPORT_WORDS.any { it in t } }) "Documentary" else "Music & Musicals"
        "Documentary" in g -> "Documentary"
        "Family" in g -> "Family"
        "Horror" in g -> "Horror"
        main == "Comedy" || (second == "Comedy" && main != "Drama") ||
            ("Comedy" in g && (main == "Adventure" || main == "Fantasy")) -> "Comedy"
        "Music" in top2 -> "Music & Musicals"
        "Western" in g -> "Western"
        "War" in top2 || (main == "History" && "War" in g) -> "War"
        "Sci-Fi" in g && "Drama" !in g -> "Science Fiction"
        "Fantasy" in g && "Comedy" !in g && "Drama" !in g -> "Fantasy"
        main == "Thriller" -> when (second) { "Crime" -> "Crime"; "Mystery" -> "Mystery"; else -> "Thriller" }
        main == "Drama" && "Sci-Fi" in g -> "Drama"
        main == "Drama" -> when (second) {
            "Romance" -> "Romance"; "Crime" -> "Crime"; "Mystery" -> "Mystery"; "Thriller" -> "Thriller"
            "Action" -> "Action"; "Adventure" -> "Adventure"; else -> "Drama"
        }
        main == "History" -> "Drama"
        main == "Music" -> "Music & Musicals"
        // a drama with a fantasy or sci-fi premise is still a drama (Donnie Darko, The Green Mile):
        // TMDB sorts Fantasy/Sci-Fi ahead of Drama by genre id, so they must not win by position
        (main == "Fantasy" || main == "Sci-Fi") && "Drama" in g -> "Drama"
        main in STORE_SHELVES -> main
        else -> Catalog.OTHER
    }
}
