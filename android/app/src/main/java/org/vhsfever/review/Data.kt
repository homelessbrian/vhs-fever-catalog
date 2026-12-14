package org.vhsfever.review

import org.json.JSONArray
import org.json.JSONObject

/** One video file of a VHS movie, from the movie list the bot publishes. */
data class FileItem(
    val id: String,
    val name: String,
    val archiveItem: String,
    val role: String,               // original | unverified_original | archive_derivative
    val format: String?,
    val url: String,
    val durationSec: Double?,
    val recordingId: String,
    val versionLabel: String?,
    val titleId: String,
    val titleName: String,          // cleaned-up name (TMDB's name when the bot is sure)
    val rawName: String,            // the name as the bot read it from the file
    val editionId: String?,
    val releaseYear: String?,       // year the tape came out
    val editionNotes: List<String>,
    val tmdbCeiling: Int?,
    val suggestions: List<Movie>,
    val botMovie: Movie?,           // the movie the bot is sure about, if any
    val guess: Movie?,              // TMDB's best guess when the bot isn't sure
    val genres: List<String>,
    val botSure: Boolean,           // the bot put this file on the shelves by itself
    val adult: Boolean = false,     // adult tape: only shown behind the red curtain
    val tapeName: String? = null,   // the bot's name for the tape this file is ("1992 VHS · Full screen")
    val tapeRank: Int? = null,      // the bot's order for the movie: lowest plays first
    val added: String = "",          // when it was added to the catalog (hand-adds), for newest-first queues
    val hand: Boolean = false,       // added by hand (Muse/Brian): waits in Bot sure, not To review
    var copyIds: List<String> = emptyList(),   // Archive copies made from this file
    var originalId: String? = null,            // for a copy: the file it was made from
) {
    val isCopy get() = role == "archive_derivative"
    val ext get() = name.substringAfterLast('.', "").lowercase()
    // No ogv: the Archive's OGV copies are Theora video, which neither the
    // phone nor the software decoder can play; the MP4 copy is used instead.
    // iso: a DVD disc image, streamed piece by piece (see Iso.kt).
    val phonePlayable get() = ext in setOf("mp4", "m4v", "mkv", "webm", "mov", "3gp", "ts", "iso")
}

data class Movie(
    val tmdbId: Int,
    val type: String,       // "movie" or "tv" (TV-series DVDs match the show on TMDB)
    val title: String,
    val year: String?,
    val poster: String?,
    val overview: String? = null,
    val imdbId: String? = null,
    val tooNew: Boolean = false,
    val source: String = "tmdb",    // tmdb | manual (named by the reviewer) | none (reviewer said no match)
    val genres: List<String> = emptyList(),
    val runtimeMin: Int? = null,   // TMDB runtime, to check the file's length against the match
) {
    /** The reviewer said nothing on TMDB matches this file. */
    val isNoMatch get() = source == "none"
    /** The reviewer typed the name in themselves. */
    val isManual get() = source == "manual"
    val heading get() = if (isNoMatch) "No match" else title + (year?.let { " ($it)" } ?: "")
    val pageUrl get() = if (isNoMatch || isManual) null else "https://www.themoviedb.org/${if (type == "tv") "tv" else "movie"}/$tmdbId"
    val key get() = when (source) {
        "manual", "none" -> "$source:$title:$year"
        else -> "$source:$tmdbId"
    }

    fun toJson(): JSONObject = JSONObject().put("tmdb_id", tmdbId).put("type", type).put("title", title)
        .put("year", year).put("poster", poster).put("imdb_id", imdbId).put("source", source).put("runtime", runtimeMin)
        .put("genres", JSONArray(genres))

    companion object {
        /** "Nothing matches": saved as a real choice so the bot's suggestion stops coming back. */
        fun noMatch() = Movie(0, "movie", "", null, null, source = "none")

        /** A name the reviewer typed in for a movie that isn't on TMDB. */
        fun manual(title: String, year: String?) =
            Movie(0, "movie", title.trim(), year?.trim()?.ifBlank { null }, null, source = "manual")

        fun fromJson(o: JSONObject?): Movie? = o?.let {
            Movie(it.optInt("tmdb_id"), it.optString("type", "movie"), it.optString("title"),
                it.optStringOrNull("year"), it.optStringOrNull("poster"), null, it.optStringOrNull("imdb_id"),
                source = it.optString("source", "tmdb"), genres = it.optJSONArray("genres").strings(),
                runtimeMin = it.optInt("runtime").takeIf { r -> r > 0 })
        }

        /** The bot's movie info (tmdb_id, title, year, genres, poster, overview). */
        fun fromBot(o: JSONObject?): Movie? = o?.takeIf { it.optInt("tmdb_id") > 0 }?.let {
            Movie(it.optInt("tmdb_id"), it.optString("type", "movie"), it.optString("title"), it.optStringOrNull("year"),
                it.optStringOrNull("poster"), it.optStringOrNull("overview"), genres = it.optJSONArray("genres").strings(),
                runtimeMin = it.optInt("runtime").takeIf { r -> r > 0 })
        }
    }
}

data class ReleaseInfo(
    val media: String? = null, val year: String? = null, val region: String? = null,
    val distributor: String? = null, val notes: String? = null,
    /** True only when Brian tapped a format himself; auto-saved defaults are not his pick. */
    val mediaExplicit: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().put("media", media).put("year", year).put("region", region)
        .put("distributor", distributor).put("notes", notes)
        .apply { if (mediaExplicit) put("media_explicit", true) }

    companion object {
        fun fromJson(o: JSONObject?): ReleaseInfo? = o?.let {
            ReleaseInfo(it.optStringOrNull("media"), it.optStringOrNull("year"), it.optStringOrNull("region"),
                it.optStringOrNull("distributor"), it.optStringOrNull("notes"), it.optBoolean("media_explicit"))
        }
    }
}

/**
 * What the reviewer decided about one file. Anything else an older version of the app saved
 * (shelves, kinds, tags) is kept as it was in [extra], so nothing saved before is lost.
 */
data class FileDecision(
    val status: String? = null,            // good | bad
    val reasons: List<String> = emptyList(),
    val otherReason: String = "",
    val notes: String = "",
    val movie: Movie? = null,
    val release: ReleaseInfo? = null,
    val updatedAt: String = "",
    /** "agreed": took the bot's call on this file; "agreed_all": part of "agree with all". */
    val robot: String? = null,
    /** Brian chose this copy to play first on the TV. */
    val playFirst: Boolean = false,
    /** Brian put this movie on the Manager's Picks shelf. */
    val managerPick: Boolean = false,
    val extra: JSONObject? = null,
    /** When it was first marked good. Picks, play-first and edits don't change it, so New Arrivals only shows really new tapes. */
    val addedAt: String = "",
) {
    fun toJson(): JSONObject {
        val o = JSONObject(extra?.toString() ?: "{}")
        return o.put("status", status).put("reasons", JSONArray(reasons))
            .put("other_reason", otherReason).put("notes", notes)
            .put("movie", movie?.toJson()).put("release", release?.toJson()).put("updated_at", updatedAt)
            .put("robot", robot).apply { if (playFirst) put("play_first", true) else remove("play_first") }
            .apply { if (managerPick) put("manager_pick", true) else remove("manager_pick") }
            .apply { if (addedAt.isNotBlank()) put("added_at", addedAt) else remove("added_at") }
    }

    companion object {
        private val OWN = setOf("status", "reasons", "other_reason", "notes", "movie", "release", "updated_at", "robot", "play_first", "manager_pick", "added_at")

        fun fromJson(o: JSONObject): FileDecision {
            val extra = JSONObject()
            o.keys().forEach { k -> if (k !in OWN) extra.put(k, o.get(k)) }
            return FileDecision(
                o.optStringOrNull("status"), o.optJSONArray("reasons").strings(), o.optString("other_reason", ""),
                o.optString("notes", ""), Movie.fromJson(o.optJSONObject("movie")),
                ReleaseInfo.fromJson(o.optJSONObject("release")), o.optString("updated_at", ""),
                o.optStringOrNull("robot"), o.optBoolean("play_first"), o.optBoolean("manager_pick"), extra.takeIf { it.length() > 0 },
                addedAt = o.optString("added_at", ""))
        }
    }
}

/** The bot's call for one file (from auto-sort.jsonl). */
data class RobotGuess(
    val verdict: String,          // good (bot is sure) | bad | review
    val reason: String?,          // bad reason, in the app's own words
    val why: List<String>,
    val formatConfidence: String,
    val formatClues: List<String>,
) {
    val label get() = when (verdict) {
        "good" -> "Sure it's good"
        "bad" -> "Bad" + (reason?.let { ": $it" } ?: "")
        // Held-sure: the bot matched it, it just waits for Brian's check —
        // same discriminator as the list chip in QueueScreen.kt.
        else -> if (why.any { it.contains("the bot is sure about this one") }) "Sure — waiting" else "Not sure"
    }
}

fun parseRobot(text: String): Map<String, RobotGuess> = parseRobotLines(text.lineSequence())

/** Muse's call for one file (from review/claude-check.json): a match it is confident in, for Brian to check. */
data class ClaudePick(
    val movie: Movie,
    val confidence: String,   // high | medium
    val why: String,          // in plain words: what lined up
    val checkedAt: String,
)

fun parseClaudeCheck(text: String): Map<String, ClaudePick> {
    val m = HashMap<String, ClaudePick>()
    val files = JSONObject(text).optJSONObject("files") ?: return m
    files.keys().forEach { k ->
        val o = files.optJSONObject(k) ?: return@forEach
        val movie = Movie.fromJson(o.optJSONObject("movie"))?.takeIf { it.tmdbId > 0 } ?: return@forEach
        m[k] = ClaudePick(movie, o.optString("confidence", "high"), o.optString("why"), o.optString("checked_at"))
    }
    return m
}

/** The so-bad-they're-good list (review/so-bad.json), matched by IMDb id or title. */
data class SoBadList(val imdbIds: Set<String> = emptySet(), val titles: Set<String> = emptySet())

fun soBadKey(title: String?): String =
    (title ?: "").lowercase().replace(Regex("[^a-z0-9 ]"), " ").replace(Regex(" +"), " ").trim()
        .removePrefix("the ")

fun parseSoBad(text: String): SoBadList {
    val imdb = HashSet<String>(); val titles = HashSet<String>()
    val arr = JSONObject(text).optJSONArray("titles") ?: return SoBadList()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        o.optString("imdb_id").takeIf { it.isNotBlank() }?.let { imdb.add(it) }
        soBadKey(o.optString("title")).takeIf { it.isNotBlank() }?.let { titles.add(it) }
    }
    return SoBadList(imdb, titles)
}

/** Reads the file line by line, so a big list never has to sit in memory as one piece of text. */
fun parseRobotFile(f: java.io.File): Map<String, RobotGuess> = f.bufferedReader().useLines { parseRobotLines(it) }

fun parseAudioFile(f: java.io.File): Map<String, AudioCheck> = f.bufferedReader().useLines { parseAudioLines(it) }

private fun parseRobotLines(lines: Sequence<String>): Map<String, RobotGuess> {
    val m = HashMap<String, RobotGuess>()
    lines.filter { it.isNotBlank() }.forEach { line ->
        val o = JSONObject(line)
        m[o.optString("file_id")] = RobotGuess(
            o.optString("verdict"), o.optStringOrNull("reason"), o.optJSONArray("verdict_why").strings(),
            o.optString("format_confidence"), o.optJSONArray("format_clues").strings())
    }
    return m
}

/** Changes made for every file of one tape release ("apply to all"). */
data class ReleaseDecision(val movie: Movie? = null, val release: ReleaseInfo? = null, val updatedAt: String = "") {
    fun toJson(): JSONObject = JSONObject().put("movie", movie?.toJson()).put("release", release?.toJson())
        .put("updated_at", updatedAt)

    companion object {
        fun fromJson(o: JSONObject) = ReleaseDecision(Movie.fromJson(o.optJSONObject("movie")),
            ReleaseInfo.fromJson(o.optJSONObject("release")), o.optString("updated_at", ""))
    }
}

data class AudioCheck(val verdict: String, val hasAudio: Boolean?, val width: Int?, val height: Int?)

val BAD_REASONS = listOf("Not a movie", "Not VHS", "Cut off / partial", "No audio", "No video", "Out of sync",
    "Wrong movie", "Foreign language", "Poor quality", "Won’t play", "Duplicate")

val SOUND_PROBLEMS = setOf("no_audio_track", "silent_audio", "could_not_open", "no_video_track")

fun soundLabel(v: String?): String? = when (v) {
    "no_audio_track" -> "No audio track"
    "silent_audio" -> "Silent audio"
    "no_video_track" -> "No picture"
    "could_not_open" -> "Couldn’t open"
    "ok" -> "Sound OK"
    else -> null
}

fun JSONObject.optStringOrNull(k: String): String? = if (isNull(k) || !has(k)) null else optString(k).ifEmpty { null }
fun JSONObject.optIntOrNull(k: String): Int? = if (isNull(k) || !has(k)) null else optInt(k)
fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }
fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

/**
 * Flatten the movie list (Movie -> Tape release -> Recording -> File) into reviewable files.
 *
 * Streaming parse: reads one title at a time with JsonReader, so the whole list never sits in
 * memory as one JSON document. The old parse built a JSONObject tree for the entire feed on top
 * of a String holding all of it, which is what ran the phone out of memory on a 21 MB list.
 * Only one title's worth of JSON is in memory at once now, so the feed can keep growing without
 * the list failing to load. The files produced are the same as the old whole-document parse:
 * title-level fields can come in any order, so each title's recordings are buffered until the
 * title object ends, then turned into files.
 */
fun parseFeed(text: String): List<FileItem> = parseFeedStream(java.io.StringReader(text))

/** Reads the feed straight from a file, title by title — the whole list is never one big String. */
fun parseFeedFile(f: java.io.File): List<FileItem> = f.bufferedReader().use { parseFeedStream(it) }

fun parseFeedStream(reader: java.io.Reader): List<FileItem> {
    val r = com.google.gson.stream.JsonReader(reader)
    val out = ArrayList<FileItem>(2000)
    var sawTitles = false
    r.use {
        it.beginObject()
        while (it.hasNext()) {
            if (it.nextName() == "titles" && it.peek() == com.google.gson.stream.JsonToken.BEGIN_ARRAY) {
                sawTitles = true
                it.beginArray()
                while (it.hasNext()) parseTitle(it, out)
                it.endArray()
            } else it.skipValue()
        }
        it.endObject()
    }
    if (!sawTitles) throw IllegalStateException("review feed has no titles")
    return out
}

/** One file of one segment, as read from the feed, before the title-level fields are known. */
private class ParsedFile(
    val id: String, val name: String, val archiveItem: String, val role: String, val format: String?,
    val url: String, val durationSec: Double?, val tapeName: String?, val tapeRank: Int?, val botSure: Boolean,
)

/** One segment's files, with the recording/edition they belong to. */
private class SegFiles(
    val recordingId: String, val versionLabel: String?, val editionId: String?, val releaseYear: String?,
    val editionNotes: List<String>, val files: List<ParsedFile>,
)

private fun parseTitle(r: com.google.gson.stream.JsonReader, out: MutableList<FileItem>) {
    var titleId = ""
    var titleName = ""
    var rawName: String? = null
    var ceiling: Int? = null
    var suggestions: List<Movie> = emptyList()
    var botMovie: Movie? = null
    var guess: Movie? = null
    var genres: List<String> = emptyList()
    var adult = false
    var added = ""
    var hand = false
    val segments = ArrayList<SegFiles>()
    r.beginObject()
    while (r.hasNext()) {
        when (r.nextName()) {
            "id" -> titleId = r.nextStringOrEmpty()
            "t" -> titleName = r.nextStringOrEmpty()
            "raw" -> rawName = if (r.peek() == com.google.gson.stream.JsonToken.NULL) { r.nextNull(); null } else r.nextString()
            "tmdb" -> { val tm = parseTmdb(r); ceiling = tm.first; suggestions = tm.second }
            "movie" -> botMovie = parseBotMovie(r)
            "guess" -> guess = parseBotMovie(r)
            "genres" -> genres = r.readStrings()
            "adult" -> adult = r.nextBooleanOrFalse()
            "added" -> added = r.nextStringOrEmpty()
            "hand" -> hand = r.nextBooleanOrFalse()
            "eds" -> {
                if (r.peek() == com.google.gson.stream.JsonToken.BEGIN_ARRAY) {
                    r.beginArray()
                    while (r.hasNext()) parseEdition(r, segments)
                    r.endArray()
                } else r.skipValue()
            }
            "un" -> {
                if (r.peek() == com.google.gson.stream.JsonToken.BEGIN_ARRAY) {
                    r.beginArray()
                    while (r.hasNext()) parseRecording(r, null, null, emptyList(), segments)
                    r.endArray()
                } else r.skipValue()
            }
            else -> r.skipValue()
        }
    }
    r.endObject()
    val raw = rawName ?: titleName
    for (seg in segments) {
        val built = seg.files.map { pf ->
            FileItem(
                id = pf.id, name = pf.name, archiveItem = pf.archiveItem, role = pf.role, format = pf.format,
                url = pf.url, durationSec = pf.durationSec, recordingId = seg.recordingId,
                versionLabel = seg.versionLabel, titleId = titleId, titleName = titleName, rawName = raw,
                editionId = seg.editionId, releaseYear = seg.releaseYear, editionNotes = seg.editionNotes,
                tmdbCeiling = ceiling, suggestions = suggestions, botMovie = botMovie, guess = guess,
                genres = genres, botSure = pf.botSure, adult = adult, tapeName = pf.tapeName?.let { if (pf.name.endsWith(".iso", true)) it.replace("VHS", "DVD") else it }, tapeRank = pf.tapeRank, added = added, hand = hand,
            )
        }
        val originals = built.filter { !it.isCopy }
        val copies = built.filter { it.isCopy }
        originals.firstOrNull()?.let { o ->
            o.copyIds = copies.map { it.id }
            copies.forEach { it.originalId = o.id }
        }
        out.addAll(built)
    }
}

private fun parseTmdb(r: com.google.gson.stream.JsonReader): Pair<Int?, List<Movie>> {
    if (r.peek() != com.google.gson.stream.JsonToken.BEGIN_OBJECT) { r.skipValue(); return null to emptyList() }
    var ceiling: Int? = null
    var suggestions: List<Movie> = emptyList()
    r.beginObject()
    while (r.hasNext()) {
        when (r.nextName()) {
            "ceiling" -> ceiling = r.nextIntOrNull()
            "c" -> suggestions = parseCandidates(r)
            else -> r.skipValue()
        }
    }
    r.endObject()
    return ceiling to suggestions
}

private fun parseCandidates(r: com.google.gson.stream.JsonReader): List<Movie> {
    if (r.peek() != com.google.gson.stream.JsonToken.BEGIN_ARRAY) { r.skipValue(); return emptyList() }
    val out = ArrayList<Movie>()
    r.beginArray()
    while (r.hasNext()) {
        var tmdbId = 0
        var mediaType = "movie"
        var title = ""
        var releaseDate: String? = null
        var poster: String? = null
        var overview: String? = null
        var runtimeMin: Int? = null
        var yearConsistentSeen = false
        var yearConsistent: Boolean? = null
        if (r.peek() == com.google.gson.stream.JsonToken.BEGIN_OBJECT) {
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "tmdb_id" -> tmdbId = r.nextIntOrZero()
                    "media_type" -> mediaType = if (r.peek() == com.google.gson.stream.JsonToken.NULL) { r.nextNull(); "movie" } else r.nextString()
                    "title" -> title = r.nextStringOrEmpty()
                    "release_date" -> releaseDate = r.nextStringOrNull()
                    "poster" -> poster = r.nextStringOrNull()
                    "overview" -> overview = r.nextStringOrNull()
                    "runtime" -> runtimeMin = r.nextIntOrNull()?.takeIf { it > 0 }
                    "year_consistent" -> {
                        yearConsistentSeen = true
                        yearConsistent = when (r.peek()) {
                            com.google.gson.stream.JsonToken.NULL -> { r.nextNull(); null }
                            com.google.gson.stream.JsonToken.BOOLEAN -> r.nextBoolean()
                            com.google.gson.stream.JsonToken.STRING -> r.nextString().equals("true", ignoreCase = true)
                            else -> { r.skipValue(); null }
                        }
                    }
                    else -> r.skipValue()
                }
            }
            r.endObject()
        } else r.skipValue()
        if (mediaType in setOf("movie", "tv") && tmdbId > 0) {
            out += Movie(tmdbId, mediaType, title, releaseDate?.take(4), poster, overview, null,
                yearConsistentSeen && yearConsistent != null && yearConsistent == false, runtimeMin = runtimeMin)
        }
    }
    r.endArray()
    return out
}

/** The bot's movie (or its best guess): same shape as Movie.fromBot, null unless TMDB matched. */
private fun parseBotMovie(r: com.google.gson.stream.JsonReader): Movie? {
    if (r.peek() != com.google.gson.stream.JsonToken.BEGIN_OBJECT) { r.skipValue(); return null }
    var tmdbId = 0
    var type = "movie"
    var title = ""
    var year: String? = null
    var poster: String? = null
    var overview: String? = null
    var genres: List<String> = emptyList()
    var runtimeMin: Int? = null
    r.beginObject()
    while (r.hasNext()) {
        when (r.nextName()) {
            "tmdb_id" -> tmdbId = r.nextIntOrZero()
            "type" -> type = r.nextStringOrNull() ?: "movie"
            "title" -> title = r.nextStringOrEmpty()
            "year" -> year = r.nextStringOrNull()
            "poster" -> poster = r.nextStringOrNull()
            "overview" -> overview = r.nextStringOrNull()
            "genres" -> genres = r.readStrings()
            "runtime" -> runtimeMin = r.nextIntOrNull()?.takeIf { it > 0 }
            else -> r.skipValue()
        }
    }
    r.endObject()
    if (tmdbId <= 0) return null
    return Movie(tmdbId, type, title, year, poster, overview, genres = genres, runtimeMin = runtimeMin)
}

private fun parseEdition(r: com.google.gson.stream.JsonReader, segments: MutableList<SegFiles>) {
    if (r.peek() != com.google.gson.stream.JsonToken.BEGIN_OBJECT) { r.skipValue(); return }
    var edId = ""
    var year: String? = null
    var notes: List<String> = emptyList()
    r.beginObject()
    while (r.hasNext()) {
        when (r.nextName()) {
            "id" -> edId = r.nextStringOrEmpty()
            "year" -> year = r.nextStringOrNull()
            "notes" -> notes = r.readStrings()
            "recs" -> {
                if (r.peek() == com.google.gson.stream.JsonToken.BEGIN_ARRAY) {
                    r.beginArray()
                    while (r.hasNext()) parseRecording(r, edId, year, notes, segments)
                    r.endArray()
                } else r.skipValue()
            }
            else -> r.skipValue()
        }
    }
    r.endObject()
}

private fun parseRecording(r: com.google.gson.stream.JsonReader, edId: String?, year: String?, notes: List<String>, segments: MutableList<SegFiles>) {
    if (r.peek() != com.google.gson.stream.JsonToken.BEGIN_OBJECT) { r.skipValue(); return }
    var recId = ""
    var ver: String? = null
    val segLists = ArrayList<List<ParsedFile>>()
    r.beginObject()
    while (r.hasNext()) {
        when (r.nextName()) {
            "id" -> recId = r.nextStringOrEmpty()
            "ver" -> ver = r.nextStringOrNull()
            "segs" -> {
                if (r.peek() == com.google.gson.stream.JsonToken.BEGIN_ARRAY) {
                    r.beginArray()
                    while (r.hasNext()) parseSegment(r)?.let { segLists += it }
                    r.endArray()
                } else r.skipValue()
            }
            else -> r.skipValue()
        }
    }
    r.endObject()
    for (files in segLists) segments += SegFiles(recId, ver, edId, year, notes, files)
}

private fun parseSegment(r: com.google.gson.stream.JsonReader): List<ParsedFile>? {
    if (r.peek() != com.google.gson.stream.JsonToken.BEGIN_OBJECT) { r.skipValue(); return null }
    var files: List<ParsedFile> = emptyList()
    r.beginObject()
    while (r.hasNext()) {
        when (r.nextName()) {
            "src" -> files = parseFiles(r)
            else -> r.skipValue()
        }
    }
    r.endObject()
    return files
}

private fun parseFiles(r: com.google.gson.stream.JsonReader): List<ParsedFile> {
    if (r.peek() != com.google.gson.stream.JsonToken.BEGIN_ARRAY) { r.skipValue(); return emptyList() }
    val out = ArrayList<ParsedFile>()
    r.beginArray()
    while (r.hasNext()) parseFile(r)?.let { out += it }
    r.endArray()
    return out
}

private fun parseFile(r: com.google.gson.stream.JsonReader): ParsedFile? {
    if (r.peek() != com.google.gson.stream.JsonToken.BEGIN_OBJECT) { r.skipValue(); return null }
    var id = ""
    var name = ""
    var item = ""
    var role = ""
    var format: String? = null
    var url = ""
    var dur: Double? = null
    var lab: String? = null
    var pk: Int? = null
    var ok = false
    r.beginObject()
    while (r.hasNext()) {
        when (r.nextName()) {
            "id" -> id = r.nextStringOrEmpty()
            "n" -> name = r.nextStringOrEmpty()
            "item" -> item = r.nextStringOrEmpty()
            "role" -> role = r.nextStringOrEmpty()
            "fmt" -> format = r.nextStringOrNull()
            "url" -> url = r.nextStringOrEmpty()
            "dur" -> dur = r.nextDoubleOrNull()
            "lab" -> lab = r.nextStringOrNull()
            "pk" -> pk = r.nextIntOrNull()
            "ok" -> ok = r.nextBooleanOrFalse()
            else -> r.skipValue()
        }
    }
    r.endObject()
    return ParsedFile(id.ifEmpty { "$item/$name" }, name, item, role, format, url, dur, lab, pk, ok)
}

// ---- JsonReader helpers: org.json's opt* leniency (missing/null -> default, "" -> null for optStringOrNull)

private fun com.google.gson.stream.JsonReader.nextStringOrEmpty(): String =
    if (peek() == com.google.gson.stream.JsonToken.NULL) { nextNull(); "" } else nextString()

private fun com.google.gson.stream.JsonReader.nextStringOrNull(): String? =
    if (peek() == com.google.gson.stream.JsonToken.NULL) { nextNull(); null } else nextString().ifEmpty { null }

private fun com.google.gson.stream.JsonReader.nextIntOrNull(): Int? = when (peek()) {
    com.google.gson.stream.JsonToken.NULL -> { nextNull(); null }
    com.google.gson.stream.JsonToken.NUMBER -> nextInt()
    com.google.gson.stream.JsonToken.STRING -> nextString().toIntOrNull() ?: 0
    else -> { skipValue(); null }
}

private fun com.google.gson.stream.JsonReader.nextIntOrZero(): Int = nextIntOrNull() ?: 0

private fun com.google.gson.stream.JsonReader.nextDoubleOrNull(): Double? = when (peek()) {
    com.google.gson.stream.JsonToken.NULL -> { nextNull(); null }
    com.google.gson.stream.JsonToken.NUMBER -> nextDouble()
    com.google.gson.stream.JsonToken.STRING -> nextString().toDoubleOrNull() ?: Double.NaN
    else -> { skipValue(); null }
}

private fun com.google.gson.stream.JsonReader.nextBooleanOrFalse(): Boolean = when (peek()) {
    com.google.gson.stream.JsonToken.NULL -> { nextNull(); false }
    com.google.gson.stream.JsonToken.BOOLEAN -> nextBoolean()
    com.google.gson.stream.JsonToken.STRING -> nextString().equals("true", ignoreCase = true)
    else -> { skipValue(); false }
}

private fun com.google.gson.stream.JsonReader.readStrings(): List<String> {
    if (peek() != com.google.gson.stream.JsonToken.BEGIN_ARRAY) { skipValue(); return emptyList() }
    val out = ArrayList<String>()
    beginArray()
    while (hasNext()) out += nextStringOrEmpty()
    endArray()
    return out
}

fun parseAudio(text: String): Map<String, AudioCheck> = parseAudioLines(text.lineSequence())

private fun parseAudioLines(lines: Sequence<String>): Map<String, AudioCheck> {
    val m = HashMap<String, AudioCheck>()
    lines.filter { it.isNotBlank() }.forEach { line ->
        val o = JSONObject(line)
        val key = o.optString("file_id")
        m[key] = AudioCheck(o.optString("verdict"), if (o.has("has_audio_track")) o.optBoolean("has_audio_track") else null,
            if (o.isNull("width")) null else o.optInt("width"), if (o.isNull("height")) null else o.optInt("height"))
    }
    return m
}
