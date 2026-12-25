package org.vhsfever.review

import android.content.Context
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant

sealed interface Screen {
    data object Queue : Screen
    data class Review(val fileId: String) : Screen
    data class MovieEdit(val fileId: String) : Screen
    data object Settings : Screen
    data object BoxArt : Screen
    data class BoxArtPick(val key: String, val disc: Boolean = false) : Screen
    data class BoxAlign(val key: String) : Screen
    /** Mark the spine on one picture (id), often the front's or the back's own scan. */
    data class BoxSpine(val key: String, val id: String) : Screen
}

/** Tonight's piles: sorted by what needs Brian, not by the bot's queues. */
enum class Pile(val label: String, val sub: String) {
    READY("Ready to approve", "Bot sure. Match and cover look right."),
    CHECK("Check match", "Bot guessed — needs your eye"),
    NOMATCH("No match", "Tap to find it on TMDB"),
    NOCOVER("No cover", "Pick a VHS cover or poster"),
    REVIEW("To review", "Mostly garbage — batch Bad"),
}

enum class QueueMode(val label: String) {
    REVIEW("To review"), SURE("Bot sure"), CLAUDE("Muse check"), SOBAD("So bad it's good"), DONE("Done"), ALL("All"),
    /** Adult tapes. Only there while the curtain is open; never in the other lists. */
    CURTAIN("Behind the curtain")
}

class AppModel(private val ctx: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val prefs = ctx.getSharedPreferences("vhsfever", Context.MODE_PRIVATE)
    /** The one movie list, published by the "Find Video Fever movies" bot. */
    private val list = "https://raw.githubusercontent.com/${BuildConfig.REPO}/movies-data"
    private val feedRaw = "$list/reviewer-feed.json"
    private val audioRaw = "$list/audio-checks.jsonl"
    private val robotRaw = "$list/auto-sort.jsonl"
    private val summaryRaw = "$list/summary.json"

    // ---- loaded data
    var files by mutableStateOf<List<FileItem>>(emptyList()); private set
    var byId: Map<String, FileItem> = emptyMap(); private set
    var audio by mutableStateOf<Map<String, AudioCheck>>(emptyMap()); private set
    /** The bot's call per file. */
    var robot by mutableStateOf<Map<String, RobotGuess>>(emptyMap()); private set
    /** Muse's confident matches per file, for Brian to check (review/claude-check.json). */
    var claudePicks by mutableStateOf<Map<String, ClaudePick>>(emptyMap()); private set
    /** So-bad-they're-good titles (review/so-bad.json), for their own tab. */
    var soBad by mutableStateOf(SoBadList()); private set
    var loadStatus by mutableStateOf("Loading movies…"); private set
    /** "Built Nov 25, 7:02 PM · 6,500 Archive pages read". */
    var listInfo by mutableStateOf<String?>(prefs.getString("movies_list_info", null)); private set
    /** Set while a newer list is being downloaded. What's on screen may be old until it's done. */
    var updating by mutableStateOf<String?>(null); private set
    /** Why the newest list couldn't be loaded, shown until it works. */
    var updateError by mutableStateOf<String?>(null); private set
    private var lastCheck = 0L
    private var loadJob: Job? = null

    // ---- decisions (local copy is the source of truth on the phone)
    var decisions by mutableStateOf<Map<String, FileDecision>>(emptyMap()); private set
    var releaseDecisions by mutableStateOf<Map<String, ReleaseDecision>>(emptyMap()); private set
    /** Settings an older version of the app saved (its shelves and tags), kept as they were. */
    private var oldSettings: JSONObject = JSONObject()
    var dirty by mutableStateOf(false); private set
    var syncStatus by mutableStateOf("Not synced yet"); private set
    /** False until saved reviews have been checked against GitHub once after opening the app. */
    var firstSyncDone by mutableStateOf(false); private set
    private var syncJob: Job? = null

    // ---- navigation & queue
    val stack = mutableStateListOf<Screen>(Screen.Queue)
    /** The queue list's scroll position, kept here so leaving the list for a card doesn't lose it. */
    val queueListState = LazyListState()
    /**
     * File the queue should scroll back to when returning from a card, or null.
     * Set by back(); QueueScreen scrolls to it once, then clears it. Only ever set
     * on back-navigation, never when the list itself changes, so a refresh can't
     * yank the list to the top.
     */
    var restoreQueueFileId by mutableStateOf<String?>(null)
        private set

    fun clearQueueRestore() { restoreQueueFileId = null }

    var mode by mutableStateOf(QueueMode.REVIEW)

    /**
     * Where Brian left off mid-pile, kept on the phone so closing the app and
     * reopening lands back on the same tape. The pile, the tape, and its place
     * in the pile (in case that tape is gone next time, the tape that slid
     * into its place is next). Leaving the pile on purpose (All piles /
     * Library) clears it: that was a finished sitting, not an interruption.
     */
    private var resumePile: Pile? = prefs.getString("resume_pile", null)
        ?.let { name -> Pile.entries.firstOrNull { it.name == name } }
    private var resumeFileId: String? = prefs.getString("resume_file", null)
    private var resumeIndex: Int = prefs.getInt("resume_index", -1)
    private var resumeChecked = false

    private fun clearResume() {
        resumePile = null; resumeFileId = null; resumeIndex = -1
        prefs.edit().remove("resume_pile").remove("resume_file").remove("resume_index").apply()
    }

    /** Pile being worked, or null for the old queue lists (Muse check, So bad, curtain, library). */
    private val pileState = mutableStateOf<Pile?>(null)
    var pile: Pile?
        get() = pileState.value
        set(value) {
            if (value != pileState.value) {
                // A different pile is a different sitting: the old tape no
                // longer says where he left off. Opening a tape in the new
                // pile records it again (see open/replaceTop).
                resumeFileId = null; resumeIndex = -1
                prefs.edit().remove("resume_file").remove("resume_index").apply()
            }
            pileState.value = value
            resumePile = value
            if (value == null) clearResume()
            else prefs.edit().putString("resume_pile", value.name).apply()
        }
    var showLibrary by mutableStateOf(false)

    /** Stamped this sitting. Kept on the phone, so an interruption doesn't lose the count. */
    var sessionGood by mutableStateOf(prefs.getInt("session_good", 0)); private set
    var sessionBad by mutableStateOf(prefs.getInt("session_bad", 0)); private set
    fun startSession() {
        sessionGood = 0; sessionBad = 0
        prefs.edit().putInt("session_good", 0).putInt("session_bad", 0).apply()
    }
    private fun bumpSession(good: Boolean) {
        if (good) sessionGood++ else sessionBad++
        prefs.edit().putInt("session_good", sessionGood).putInt("session_bad", sessionBad).apply()
    }
    private fun persistSession() {
        prefs.edit().putInt("session_good", sessionGood).putInt("session_bad", sessionBad).apply()
    }
    var search by mutableStateOf("")
    /** Hide files that look non-English (on by default). */
    var englishOnly by mutableStateOf(prefs.getBoolean("english_only", true)); private set
    /** Archive item -> its language tags, read from archive.org. */
    var itemLanguages by mutableStateOf<Map<String, List<String>>>(emptyMap()); private set
    /** File id -> why it looks non-English. Files missing here look English. */
    var foreign by mutableStateOf<Map<String, String>>(emptyMap()); private set
    private val undo = ArrayDeque<Pair<String, FileDecision?>>()
    var lastUndoLabel by mutableStateOf<String?>(null)

    /** Brief confirmation pill shown over whatever screen is up ("Cover saved"). */
    var toast by mutableStateOf<String?>(null); private set
    private var toastJob: Job? = null
    fun showToast(msg: String, durationMs: Long = 2800) {
        toast = msg
        toastJob?.cancel()
        toastJob = scope.launch { delay(durationMs); if (toast == msg) toast = null }
    }
    fun dismissToast() { toastJob?.cancel(); toast = null }

    // ---- the red curtain (adult tapes)
    /** Is a curtain PIN set on this phone? */
    var curtainPinSet by mutableStateOf(!prefs.getString("curtain_pin", null).isNullOrEmpty()); private set
    /** Open only until the app is closed; never saved. */
    var curtainOpen by mutableStateOf(false); private set

    /** Sets the PIN the first time, and opens the curtain. */
    fun setCurtainPin(pin: String): String? {
        if (!pin.matches(Regex("\\d{4,8}"))) return "Use 4 to 8 numbers."
        prefs.edit().putString("curtain_pin", pin).apply()
        curtainPinSet = true
        curtainOpen = true
        return null
    }

    fun openCurtain(pin: String): Boolean {
        val ok = pin == prefs.getString("curtain_pin", null)
        if (ok) curtainOpen = true
        return ok
    }

    fun closeCurtain() {
        curtainOpen = false
        if (mode == QueueMode.CURTAIN) mode = QueueMode.REVIEW
        // Leave any adult tape that's open on screen.
        while (stack.size > 1 && stack.last().let { s -> (s as? Screen.Review)?.fileId ?: (s as? Screen.MovieEdit)?.fileId }
                ?.let { byId[it]?.adult } == true) stack.removeAt(stack.lastIndex)
    }

    /** Forget the PIN (needs the old one), so a new one can be set. */
    fun clearCurtainPin(pin: String): Boolean {
        if (pin != prefs.getString("curtain_pin", null)) return false
        prefs.edit().remove("curtain_pin").apply()
        curtainPinSet = false
        closeCurtain()
        return true
    }

    /** The lists to show as chips: the curtain only while it's open. */
    fun modes(): List<QueueMode> = QueueMode.entries.filter { it != QueueMode.CURTAIN || curtainOpen }

    var token by mutableStateOf(prefs.getString("github_token", "") ?: "")
        private set

    /** The tapes on file for a box art entry ("tmdb:603" or "title:…"), for telling versions apart. */
    fun tapesFor(key: String): List<FileItem> {
        val tmdb = key.removePrefix("tmdb:").toIntOrNull().takeIf { key.startsWith("tmdb:") }
        val title = key.removePrefix("title:").takeIf { key.startsWith("title:") }
        return files.filter { f ->
            if (f.isCopy) return@filter false
            if (title != null) return@filter f.titleId == title
            val chosen = decisions[f.id]?.movie
            (chosen?.tmdbId ?: f.botMovie?.tmdbId ?: f.guess?.tmdbId) == tmdb && decisions[f.id]?.status != "bad"
        }.sortedBy { it.name }
    }

    /** Box art: what the finder bot found for each movie, and Brian's picks. */
    val boxArt = BoxArtModel(scope) { token }
    var githubUser by mutableStateOf(prefs.getString("github_user", "") ?: "")
        private set
    var updateStatus by mutableStateOf<String?>(null)
    var pendingUpdate by mutableStateOf<GitHub.Update?>(null)

    init {
        loadLocalDecisions()
        loadLocalClaude()
        loadLocalSoBad()
        loadJob = scope.launch { loadCatalog() }
        if (token.isNotBlank()) scope.launch { sync(); checkForUpdate(quiet = true) } else firstSyncDone = true
    }

    // ------------------------------------------------------------------ loading

    private fun stampLabel(builtAt: String?, pages: Int?): String? {
        val t = builtAt?.let { runCatching {
            java.time.format.DateTimeFormatter.ofPattern("MMM d, h:mm a")
                .format(Instant.parse(it).atZone(java.time.ZoneId.systemDefault()))
        }.getOrNull() }
        return listOfNotNull(t?.let { "Built $it" }, pages?.let { "%,d Archive pages read".format(it) })
            .joinToString(" · ").ifEmpty { null }
    }

    private suspend fun loadCatalog(force: Boolean = false) {
        val feedCache = File(ctx.filesDir, "movies-feed.json")
        val audioCache = File(ctx.filesDir, "movies-audio.jsonl")
        val robotCache = File(ctx.filesDir, "movies-bot.jsonl")
        lastCheck = System.currentTimeMillis()
        // 1. Show what's saved on the phone right away.
        if (files.isEmpty()) withContext(Dispatchers.IO) {
            if (feedCache.exists()) runCatching { publish(parseFeedFile(feedCache)) }
            if (audioCache.exists()) runCatching { val a = parseAudioFile(audioCache); withContext(Dispatchers.Main) { audio = a } }
            if (robotCache.exists()) runCatching { val r = parseRobotFile(robotCache); withContext(Dispatchers.Main) { robot = r } }
        }
        loadStatus = if (files.isEmpty()) "Downloading the movie list…" else ""
        // 2. Is there a newer list on GitHub? (summary.json says when it was built.)
        val fresh = "?t=" + (System.currentTimeMillis() / 60000)
        var builtAt: String? = null
        var pages: Int? = null
        runCatching {
            val info = JSONObject(withContext(Dispatchers.IO) { Http.request(summaryRaw + fresh, timeoutMs = 20000) })
            builtAt = info.optStringOrNull("built_at"); pages = info.optIntOrNull("pages_read")
        }
        if (!force && builtAt != null && builtAt == prefs.getString("movies_built_at", null) && files.isNotEmpty()) {
            updateError = null
            if (files.isNotEmpty()) loadStatus = ""
            return   // already showing the newest list
        }
        // 3. Download all three files side by side, check they read correctly, then switch over at once.
        updating = "Getting the newest movie list…"
        try {
            val result = withContext(Dispatchers.IO) {
                val jobs = listOf(feedRaw to feedCache, robotRaw to robotCache, audioRaw to audioCache).map { (u, dest) ->
                    async {
                        val part = File(dest.path + ".part")
                        runCatching { Http.download(u + fresh, emptyMap(), part); part }
                    }
                }
                val (feedPart, robotPart, audioPart) = jobs.map { it.await() }
                val newFiles = parseFeedFile(feedPart.getOrThrow())
                val newRobot = parseRobotFile(robotPart.getOrThrow())
                val newAudio = audioPart.map { parseAudioFile(it) }.getOrNull()
                feedPart.getOrNull()?.renameTo(feedCache); robotPart.getOrNull()?.renameTo(robotCache); audioPart.getOrNull()?.renameTo(audioCache)
                Triple(newFiles, newRobot, newAudio)
            }
            publish(result.first)
            robot = result.second
            result.third?.let { audio = it }
            listInfo = stampLabel(builtAt, pages)
            prefs.edit().putString("movies_built_at", builtAt).putString("movies_list_info", listInfo).apply()
            updateError = null
            loadItemLanguages()
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            val why = when (e) {
                is OutOfMemoryError -> "the phone ran out of memory reading it"
                is java.net.SocketTimeoutException -> "the download timed out"
                is java.net.UnknownHostException -> "no internet connection"
                else -> e.message?.take(80) ?: e.javaClass.simpleName
            }
            updateError = "Couldn’t get the newest list: $why"
            if (files.isEmpty()) loadStatus = "Couldn’t download the movie list: $why"
        } finally {
            updating = null
            if (files.isNotEmpty()) loadStatus = ""
        }
    }

    /** Check for a newer list when the app comes back to the front (at most once a minute). */
    fun refreshIfStale() {
        if (loadJob?.isActive == true || System.currentTimeMillis() - lastCheck < 60_000) return
        loadJob = scope.launch { loadCatalog() }
    }

    fun reloadCatalog() {
        if (loadJob?.isActive == true) return
        loadJob = scope.launch { loadCatalog(force = true) }
    }

    private suspend fun publish(list: List<FileItem>) {
        withContext(Dispatchers.Main) {
            files = list
            byId = list.associateBy { it.id }
        }
        recomputeLanguage()
    }

    // ------------------------------------------------------------------ language
    private val langCache get() = File(ctx.filesDir, "item-languages.json")

    fun changeEnglishOnly(on: Boolean) { englishOnly = on; prefs.edit().putBoolean("english_only", on).apply() }

    fun foreignReason(f: FileItem): String? = foreign[f.id]

    private suspend fun recomputeLanguage() {
        val list = files
        val langs = itemLanguages
        val out = withContext(Dispatchers.Default) {
            val m = HashMap<String, String>()
            for (f in list) Language.foreignReason(f.name, langs[f.archiveItem] ?: emptyList())?.let { m[f.id] = it }
            m
        }
        withContext(Dispatchers.Main) { foreign = out }
    }

    /** Reads each Archive item's language tag (cached on the phone, refreshed in the background). */
    private suspend fun loadItemLanguages() {
        withContext(Dispatchers.IO) {
            if (itemLanguages.isEmpty() && langCache.exists()) runCatching {
                val o = JSONObject(langCache.readText())
                val m = o.keys().asSequence().associateWith { k -> o.optJSONArray(k).strings() }
                withContext(Dispatchers.Main) { itemLanguages = m }
                recomputeLanguage()
            }
            val ids = files.map { it.archiveItem }.distinct().filter { it !in itemLanguages }
            if (ids.isEmpty()) return@withContext
            val fetched = java.util.concurrent.ConcurrentHashMap<String, List<String>>()
            val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
            try {
                ids.map { id ->
                    pool.submit {
                        runCatching {
                            val text = Http.request("https://archive.org/metadata/${java.net.URLEncoder.encode(id, "UTF-8")}/metadata/language", timeoutMs = 20000)
                            val r = JSONObject(text).opt("result")
                            fetched[id] = when (r) {
                                is JSONArray -> r.strings()
                                is String -> r.split(';', ',').map { it.trim() }.filter { it.isNotEmpty() }
                                else -> emptyList()
                            }
                        }
                    }
                }.forEach { runCatching { it.get() } }
            } finally { pool.shutdown() }
            if (fetched.isEmpty()) return@withContext
            val merged = itemLanguages + fetched
            val j = JSONObject(); merged.forEach { (k, v) -> j.put(k, JSONArray(v)) }
            runCatching { langCache.writeText(j.toString()) }
            withContext(Dispatchers.Main) { itemLanguages = merged }
            recomputeLanguage()
        }
    }

    // ------------------------------------------------------------------ the bot's calls
    fun robotFor(f: FileItem): RobotGuess? = robot[f.id] ?: f.originalId?.let { robot[it] }

    /** Take the bot's call for one file. Files it isn't sure about have nothing to agree with. */
    fun agreeWithRobot(fileId: String, notes: String = ""): Boolean {
        val f = byId[fileId] ?: return false
        val g = robotFor(f) ?: return false
        if (g.verdict != "good" && g.verdict != "bad") return false
        val shown = if (g.verdict == "good") shownMovieToSave(f) else null
        update(fileId, "Agreed with the bot") {
            it.copy(status = g.verdict, movie = it.movie ?: shown, reasons = if (g.verdict == "bad") listOfNotNull(g.reason) else emptyList(),
                otherReason = if (g.verdict == "bad" && g.reason == null) "bot: " + g.why.firstOrNull().orEmpty() else "",
                notes = notes.ifBlank { it.notes }, robot = "agreed")
        }
        return true
    }

    fun claudeFor(f: FileItem): ClaudePick? = claudePicks[f.id] ?: f.originalId?.let { claudePicks[it] }

    /** Take Muse's match for one file: marked good with Muse's movie, noted as Muse's call. */
    fun agreeWithClaude(fileId: String, notes: String = ""): Boolean {
        val f = byId[fileId] ?: return false
        val pick = claudeFor(f) ?: return false
        update(fileId, "Agreed with Muse") {
            it.copy(status = "good", movie = it.movie ?: pick.movie, robot = "claude",
                notes = listOf(notes.ifBlank { it.notes }, "Muse check: " + pick.why).filter { n -> n.isNotBlank() }.joinToString(" · "))
        }
        return true
    }

    /**
     * The one Good button: takes whichever match is on screen and records whose call it was —
     * Muse's pick, the bot's sure movie, or just the movie shown with no one vouching for it.
     */
    fun markGoodShown(f: FileItem, notes: String) {
        if (decisionFor(f)?.status != "good") bumpSession(good = true)
        val (mv, _) = movieFor(f)
        val pick = claudeFor(f)
        val g = robotFor(f)
        when {
            pick != null && mv?.tmdbId == pick.movie.tmdbId -> agreeWithClaude(f.id, notes)
            g?.verdict == "good" && mv?.tmdbId == f.botMovie?.tmdbId -> agreeWithRobot(f.id, notes)
            else -> markGood(f, notes)
        }
    }

    // ------------------------------------------------------------------ effective values
    /** A copy follows its original unless it was reviewed itself. */
    fun decisionFor(f: FileItem): FileDecision? = decisions[f.id] ?: f.originalId?.let { decisions[it] }

    /** The movie: your pick, else one picked for the whole tape, else the bot's. Second = confirmed by you. */
    fun movieFor(f: FileItem): Pair<Movie?, Boolean> {
        decisionFor(f)?.movie?.let { return it to true }
        f.editionId?.let { releaseDecisions[it]?.movie }?.let { return it to true }
        claudeFor(f)?.let { return it.movie to false }
        f.botMovie?.let { return it to false }
        val s = f.guess?.takeIf { g -> f.suggestions.firstOrNull()?.tmdbId == g.tmdbId }
            ?: f.suggestions.firstOrNull { !it.tooNew }
        return s to false
    }

    /** Genres for the movie on screen: the bot's, the guess's, or what was saved with your pick. */
    fun genresFor(f: FileItem): List<String> {
        val (mv, _) = movieFor(f)
        return when {
            mv == null || mv.isNoMatch || mv.isManual -> emptyList()
            mv.genres.isNotEmpty() -> mv.genres
            f.botMovie?.tmdbId == mv.tmdbId -> f.botMovie.genres
            f.guess?.tmdbId == mv.tmdbId -> f.guess.genres
            else -> emptyList()
        }
    }

    fun releaseFor(f: FileItem): ReleaseInfo {
        decisionFor(f)?.release?.let { return it }
        f.editionId?.let { releaseDecisions[it]?.release }?.let { return it }
        return ReleaseInfo("VHS", f.releaseYear, null, null, f.editionNotes.joinToString("; ").ifEmpty { null })
    }

    fun soundFor(f: FileItem): AudioCheck? = audio[f.id]

    /** The movie on screen, if it's only the bot's guess: saved with "good" so the box finder and TV see it too. */
    private fun shownMovieToSave(f: FileItem): Movie? {
        val (mv, confirmed) = movieFor(f)
        if (confirmed || mv == null || mv.tmdbId <= 0) return null
        return mv.copy(genres = genresFor(f))
    }

    fun markGood(f: FileItem, notes: String) {
        val shown = shownMovieToSave(f)
        update(f.id, "Marked good") { it.copy(status = "good", reasons = emptyList(), otherReason = "", notes = notes,
            movie = it.movie ?: shown) }
    }

    /**
     * Play this copy first on the TV (or stop doing that). One copy per movie: choosing one
     * clears the others. Choosing a copy also marks it good, since it has to be on the shelf.
     */
    fun togglePlayFirst(f: FileItem) {
        val on = decisionFor(f)?.playFirst != true
        if (on) {
            val movie = movieFor(f).first?.tmdbId
            files.filter { it.id != f.id && decisions[it.id]?.playFirst == true }
                .filter { o -> if (movie != null) movieFor(o).first?.tmdbId == movie else o.titleId == f.titleId }
                .forEach { o -> update(o.id) { it.copy(playFirst = false) } }
        }
        val shown = shownMovieToSave(f)
        update(f.id, if (on) "Play first" else "Not first") {
            if (on) it.copy(playFirst = true, status = "good", reasons = emptyList(), otherReason = "", movie = it.movie ?: shown)
            else it.copy(playFirst = false)
        }
    }

    /** Whether this file's movie is on the Manager's Picks shelf (any copy of it counts). */
    fun isManagerPick(f: FileItem): Boolean {
        if (decisions[f.id]?.managerPick == true) return true
        val movie = movieFor(f).first?.tmdbId ?: return false
        return files.any { it.id != f.id && decisions[it.id]?.managerPick == true && movieFor(it).first?.tmdbId == movie }
    }

    /**
     * Put this movie on the Manager's Picks shelf (or take it off). Putting it there marks this copy
     * good, since it has to be on the shelf; taking it off clears every copy of the movie.
     */
    fun toggleManagerPick(f: FileItem) {
        val on = !isManagerPick(f)
        if (!on) {
            val movie = movieFor(f).first?.tmdbId
            files.filter { it.id != f.id && decisions[it.id]?.managerPick == true }
                .filter { o -> if (movie != null) movieFor(o).first?.tmdbId == movie else o.titleId == f.titleId }
                .forEach { o -> update(o.id) { it.copy(managerPick = false) } }
        }
        val shown = shownMovieToSave(f)
        update(f.id, if (on) "Manager's pick" else "Not a pick") {
            if (on) it.copy(managerPick = true, status = "good", reasons = emptyList(), otherReason = "", movie = it.movie ?: shown)
            else it.copy(managerPick = false)
        }
    }

    fun markBad(f: FileItem, reasons: List<String>, other: String, notes: String) {
        if (decisionFor(f)?.status != "bad") bumpSession(good = false)
        update(f.id, "Marked bad") { it.copy(status = "bad", reasons = reasons, otherReason = other, notes = notes, playFirst = false, managerPick = false) }
    }

    // ---- multi-select in the queue: tap Select (or long-press a file), tap
    // more or All shown, mark the batch. One Undo takes the whole batch back.
    var selected by mutableStateOf<Set<String>>(emptySet()); private set
    /** Select mode is on even before anything is ticked, so the button is discoverable. */
    var selectMode by mutableStateOf(false); private set

    fun enterSelectMode() { selectMode = true }
    fun exitSelectMode() { selectMode = false; selected = emptySet() }
    fun toggleSelected(id: String) { selected = if (id in selected) selected - id else selected + id }
    fun selectAll(ids: Collection<String>) { selected = selected + ids }
    fun clearSelection() { selected = emptySet() }

    /** True while a batch is being marked: saves and sync wait until it lands as one change. */
    private var inBatch = false
    /** The last batch marked, so Undo reverses all of it, not just the last file. */
    private var batchUndoIds: List<String>? = null
    private var batchSessionGood = 0
    private var batchSessionBad = 0

    fun markSelectedGood(): Int {
        val targets = selected.mapNotNull { byId[it] }
        batchSessionGood = targets.count { decisionFor(it)?.status != "good" }
        batchSessionBad = 0
        inBatch = true
        try { targets.forEach { markGoodShown(it, decisionFor(it)?.notes ?: "") } }
        finally { inBatch = false }
        batchUndoIds = targets.map { it.id }
        saveLocal(); scheduleSync()
        exitSelectMode()
        return targets.size
    }

    fun markSelectedBad(reasons: List<String>): Int {
        val targets = selected.mapNotNull { byId[it] }
        batchSessionBad = targets.count { decisionFor(it)?.status != "bad" }
        batchSessionGood = 0
        inBatch = true
        try { targets.forEach { markBad(it, reasons, "", decisionFor(it)?.notes ?: "") } }
        finally { inBatch = false }
        batchUndoIds = targets.map { it.id }
        saveLocal(); scheduleSync()
        exitSelectMode()
        return targets.size
    }

    /**
     * Take movies off the TV shelves without calling them bad: the good stamp
     * comes off every shelved copy, so they go back to the review piles
     * (Bot sure / To review) with match, cover and notes kept. One Undo
     * puts the whole batch back on the shelves.
     */
    fun removeFromShelves(targets: List<FileItem>): Int {
        val shelved = targets.distinctBy { it.id }.filter { decisionFor(it)?.status == "good" }
        if (shelved.isEmpty()) return 0
        batchSessionGood = 0; batchSessionBad = 0
        inBatch = true
        try {
            shelved.forEach { f ->
                update(f.id, "Removed from shelves") {
                    it.copy(status = null, reasons = emptyList(), otherReason = "",
                        playFirst = false, managerPick = false)
                }
            }
        } finally { inBatch = false }
        batchUndoIds = shelved.map { it.id }
        saveLocal(); scheduleSync()
        return shelved.size
    }

    /** Every shelved copy of the same movie as [f], so removing a movie really takes it off TV. */
    fun shelvedCopiesOf(f: FileItem): List<FileItem> {
        val movie = movieFor(f).first?.tmdbId?.takeIf { it > 0 }
        return files.filter { decisionFor(it)?.status == "good" &&
            (it.titleId == f.titleId || (movie != null && movieFor(it).first?.tmdbId == movie)) }
    }

    fun removeSelectedFromShelves(): Int {
        // Expand to every shelved copy, even ones a search/filter hid.
        val n = removeFromShelves(selected.mapNotNull { byId[it] }.flatMap { shelvedCopiesOf(it) })
        exitSelectMode()
        return n
    }

    /** Copies are hidden unless their sound/picture check differs from the original's. */
    private fun visibleInQueue(f: FileItem, inList: QueueMode = mode): Boolean {
        // Adult tapes only ever show in the curtain list, and only while it's open.
        if (f.adult != (inList == QueueMode.CURTAIN) || (f.adult && !curtainOpen)) return false
        // A movie Brian has already decided on always shows, so he can always
        // find it again (for example to change its poster). The English-only
        // filter and the copy rule below only hide undecided files.
        if (decisionFor(f)?.status != null) return true
        if (englishOnly && f.id in foreign) return false
        if (!f.isCopy) return true
        val orig = f.originalId?.let { byId[it] } ?: return true
        val a = audio[f.id]?.verdict
        val b = audio[orig.id]?.verdict
        return a != null && b != null && a != b
    }

    fun isSoBad(f: FileItem): Boolean {
        if (soBad.titles.isEmpty() && soBad.imdbIds.isEmpty()) return false
        val movie = decisionFor(f)?.movie ?: f.botMovie ?: f.guess
        if (movie?.imdbId != null && movie.imdbId in soBad.imdbIds) return true
        return soBadKey(f.titleName) in soBad.titles || soBadKey(movie?.title) in soBad.titles
    }

    private fun inMode(f: FileItem, mode: QueueMode): Boolean {
        val d = decisionFor(f)?.status
        val sure = robotFor(f)?.verdict == "good" || f.hand
        val claude = claudeFor(f) != null
        return when (mode) {
            QueueMode.REVIEW -> d == null && !sure && !claude
            QueueMode.SURE -> d == null && sure
            QueueMode.CLAUDE -> d == null && claude
            QueueMode.SOBAD -> isSoBad(f)
            QueueMode.DONE -> d != null
            QueueMode.ALL -> true
            QueueMode.CURTAIN -> f.adult && curtainOpen
        }
    }

    // Newest additions first (Brian's ask), then alphabetical for everything older.
    private val order = compareByDescending<FileItem> { it.added }
        .thenBy { it.titleName.lowercase() }.thenBy { it.titleId }.thenBy { it.releaseYear ?: "9999" }.thenBy { it.name }

    fun queue(): List<FileItem> {
        val q = search.trim().lowercase()
        return files.asSequence().filter { visibleInQueue(it) }.filter { inMode(it, mode) }
            .filter { q.isEmpty() || it.name.lowercase().contains(q) || it.titleName.lowercase().contains(q) ||
                it.archiveItem.lowercase().contains(q) || movieFor(it).first?.title?.lowercase()?.contains(q) == true }
            .sortedWith(order).toList()
    }

    fun count(mode: QueueMode): Int = files.count { visibleInQueue(it, mode) && inMode(it, mode) }

    /** Match state for the chip: matched (bot sure / confirmed), check (guess), none. */
    fun matchState(f: FileItem): String {
        val (mv, confirmed) = movieFor(f)
        return when {
            mv == null || mv.isNoMatch -> "none"
            confirmed || mv.isManual -> "matched"
            f.botMovie != null && mv.tmdbId == f.botMovie.tmdbId -> "matched"
            claudeFor(f)?.movie?.tmdbId == mv.tmdbId -> "check"
            else -> "check"
        }
    }

    fun hasCover(f: FileItem): Boolean {
        val (mv, _) = movieFor(f)
        val key = mv?.tmdbId?.takeIf { it > 0 }?.let { "tmdb:$it" } ?: "title:${f.titleId}"
        if (boxArt.posterPicks[key] != null) return true
        val t = boxArt.titles.firstOrNull { it.key == key }
        if (t != null && boxArt.shown(t) != null) return true
        return mv?.poster != null
    }

    fun pileFor(f: FileItem): Pile? {
        if (decisionFor(f)?.status != null || f.adult) return null
        val sure = robotFor(f)?.verdict == "good" || f.hand
        return when {
            matchState(f) == "none" && sure -> Pile.NOMATCH
            sure && matchState(f) == "matched" && hasCover(f) -> Pile.READY
            sure && matchState(f) == "matched" -> Pile.NOCOVER
            sure || claudeFor(f) != null -> Pile.CHECK
            matchState(f) == "none" -> Pile.NOMATCH
            else -> Pile.REVIEW
        }
    }

    fun pileList(p: Pile): List<FileItem> =
        files.asSequence().filter { visibleInQueue(it) }.filter { pileFor(it) == p }.sortedWith(order).toList()

    fun pileCount(p: Pile): Int = files.count { visibleInQueue(it) && pileFor(it) == p }

    /**
     * Start stamping: straight to judging, no list in between. The tape he
     * left off on in Ready if it's still waiting, else the first Ready tape
     * (or the one that slid into the left-off place). Null when Ready is
     * clear — the other piles are still there as shelf rows.
     */
    fun startStamping(): FileItem? {
        val leftFile = resumeFileId.takeIf { resumePile == Pile.READY }
        val leftIndex = resumeIndex.takeIf { resumePile == Pile.READY } ?: -1
        val list = pileList(Pile.READY)
        val target = leftFile?.let { id -> list.firstOrNull { it.id == id } }
            ?: list.getOrNull(leftIndex.coerceAtLeast(0))
            ?: list.lastOrNull()
            ?: return null
        pile = Pile.READY
        return target
    }

    /** Most valuable first: ready, check, no match, no cover, to review. */
    fun startReviewing(): FileItem? {
        startStamping()?.let { return it }
        for (p in Pile.entries.drop(1)) pileList(p).firstOrNull()?.let { pile = p; return it }
        return null
    }

    /** Remember the tape being judged, so reopening the app lands back on it. */
    private fun persistResume(fileId: String) {
        val p = pile ?: return
        resumePile = p; resumeFileId = fileId
        val i = pileList(p).indexOfFirst { it.id == fileId }
        if (i >= 0) resumeIndex = i
        prefs.edit().putString("resume_pile", p.name).putString("resume_file", fileId)
            .putInt("resume_index", resumeIndex).apply()
    }

    /**
     * Reopening mid-pile lands on the same tape. Called once the list and
     * saved reviews are in; a tape that's been decided or has left the pile
     * falls to the tape in its place, and a finished pile just opens home.
     */
    fun restoreResume() {
        if (resumeChecked || files.isEmpty()) return
        resumeChecked = true
        val p = resumePile ?: return
        if (stack.size > 1) return   // he already went somewhere himself
        val leftFile = resumeFileId
        val leftIndex = resumeIndex
        // He was only looking at the pile list, not judging a tape: reopen there.
        if (leftFile == null) { pile = p; return }
        val list = pileList(p)
        val target = leftFile?.let { id -> list.firstOrNull { it.id == id } }
            ?: list.getOrNull(leftIndex.coerceAtLeast(0))
            ?: list.lastOrNull()
        if (target == null) { clearResume(); return }
        pile = p
        open(Screen.Review(target.id))
    }

    /** Index in [rows] of the first file that sorts after [file] in queue order, or -1. */
    fun indexOfFirstRowAfter(file: FileItem, rows: List<Any>): Int =
        rows.indexOfFirst { it is FileItem && order.compare(it, file) > 0 }

    fun progress(): Triple<Int, Int, Int> {
        val visible = files.filter { visibleInQueue(it) }
        val good = visible.count { decisionFor(it)?.status == "good" }
        val bad = visible.count { decisionFor(it)?.status == "bad" }
        return Triple(good, bad, visible.size)
    }

    // ------------------------------------------------------------------ editing
    private fun now() = Instant.now().toString()

    fun update(fileId: String, label: String? = null, change: (FileDecision) -> FileDecision) {
        val old = decisions[fileId]
        val base = old ?: byId[fileId]?.originalId?.let { decisions[it] }?.copy(updatedAt = "") ?: FileDecision()
        val edited = change(base)
        // "Added" is when the tape was first marked good; a pick, play-first or any other edit keeps it.
        val added = if (edited.status != "good") "" else
            edited.addedAt.ifBlank { base.addedAt.ifBlank { if (base.status == "good") base.updatedAt else "" } }.ifBlank { now() }
        val new = edited.copy(updatedAt = now(), addedAt = added)
        if (label != null) {
            if (!inBatch) { batchUndoIds = null; batchSessionGood = 0; batchSessionBad = 0 }
            undo.addLast(fileId to old)
            // Keep the whole batch undoable, however many were shown and ticked.
            val cap = if (inBatch) selected.size + 20 else 10_000
            while (undo.size > cap) undo.removeFirst()
            lastUndoLabel = label
        }
        decisions = decisions + (fileId to new)
        changed()
    }

    private fun restoreDecision(id: String, prev: FileDecision?) {
        decisions = if (prev == null) decisions - id else decisions + (id to prev.copy(updatedAt = now()))
        // a removed decision must also be removed on GitHub: keep an empty marker
        if (prev == null) decisions = decisions + (id to FileDecision(updatedAt = now()))
    }

    fun undoLast(): String? {
        // A batch goes back all at once: its entries are on top of the stack.
        batchUndoIds?.takeIf { it.isNotEmpty() }?.let { ids ->
            var lastId: String? = null
            repeat(ids.size) {
                val (id, prev) = undo.removeLastOrNull() ?: return@repeat
                restoreDecision(id, prev)
                lastId = id
            }
            sessionGood = (sessionGood - batchSessionGood).coerceAtLeast(0)
            sessionBad = (sessionBad - batchSessionBad).coerceAtLeast(0)
            persistSession()
            batchUndoIds = null; batchSessionGood = 0; batchSessionBad = 0
            lastUndoLabel = undo.lastOrNull()?.let { "previous change" }
            changed()
            return lastId
        }
        val (id, prev) = undo.removeLastOrNull() ?: return null
        restoreDecision(id, prev)
        lastUndoLabel = undo.lastOrNull()?.let { "previous change" }
        changed()
        return id
    }

    fun setReleaseDecision(editionId: String, movie: Movie?, release: ReleaseInfo?) {
        releaseDecisions = releaseDecisions + (editionId to ReleaseDecision(movie, release, now()))
        changed()
    }

    private fun changed() {
        dirty = true
        if (inBatch) return   // the batch saves and syncs once, when it lands
        saveLocal()
        scheduleSync()
    }

    // ------------------------------------------------------------------ navigation
    fun open(s: Screen) {
        stack.add(s)
        if (s is Screen.Review) persistResume(s.fileId)
    }
    fun back(): Boolean {
        if (stack.size <= 1) return false
        val popped = stack.removeAt(stack.lastIndex)
        if (stack.last() == Screen.Queue) {
            // Coming back to the list from a card: remember which file to land on.
            // A file just decided may have left the list; QueueScreen falls back
            // to the nearest file still there, below where it sat.
            val id = when (popped) {
                is Screen.Review -> popped.fileId
                is Screen.MovieEdit -> popped.fileId
                else -> null
            }
            if (id != null) restoreQueueFileId = id
        }
        return true
    }
    fun replaceTop(s: Screen) {
        stack[stack.lastIndex] = s
        // Auto-advance lands here: the next tape is where he left off now.
        if (s is Screen.Review) persistResume(s.fileId)
    }

    /**
     * Next file in the current list after [fileId], skipping ones already decided.
     * Marking Good/Bad removes the tape from its pile before this is called, so
     * position is found by queue order, not by looking the marked tape up in the
     * list — the next tape slides into its place. (Looking it up failed and the
     * old fallback restarted at the beginning of the pile.)
     * [moveToNextPile] is false for look-aheads (poster preload) so peeking at
     * the last tape doesn't switch piles or clear the resume spot.
     */
    fun nextAfter(fileId: String, onlyUnreviewed: Boolean = true, moveToNextPile: Boolean = true): FileItem? {
        val file = byId[fileId]
        fun after(list: List<FileItem>): FileItem? {
            val i = list.indexOfFirst { it.id == fileId }
            val rest = when {
                i >= 0 -> list.drop(i + 1)
                file != null -> list.filter { order.compare(it, file) > 0 }
                else -> list
            }
            return rest.firstOrNull { !onlyUnreviewed || decisionFor(it)?.status == null }
        }
        pile?.let { p ->
            after(pileList(p))?.let { return it }
            if (!moveToNextPile) return null
            // Pile done: fall through to the next pile that still needs him.
            for (np in Pile.entries.drop(p.ordinal + 1)) pileList(np).firstOrNull()?.let { pile = np; return it }
            clearResume()   // every pile is done: nothing to come back to
            return null
        }
        val q = files.asSequence().filter { visibleInQueue(it) }
            .filter { mode == QueueMode.ALL || mode == QueueMode.DONE || mode == QueueMode.CURTAIN || inMode(it, mode) || it.id == fileId }
            .sortedWith(order).toList()
        return after(q)
    }

    fun previousBefore(fileId: String): FileItem? {
        val file = byId[fileId]
        val q = pile?.let { pileList(it) } ?: queue().ifEmpty { files }
        val i = q.indexOfFirst { it.id == fileId }
        if (i > 0) return q[i - 1]
        if (i == 0) return null
        // Tape left the list (just decided): nearest one before where it sat.
        return file?.let { f -> q.lastOrNull { order.compare(it, f) < 0 } }
    }

    fun siblingsCount(f: FileItem): Pair<Int, Int> {
        val same = files.filter { it.titleId == f.titleId && visibleInQueue(it) }
        return (same.indexOfFirst { it.id == f.id } + 1) to same.size
    }

    // ------------------------------------------------------------------ local storage
    private val localFile get() = File(ctx.filesDir, "decisions.json")

    private fun toJson(): JSONObject {
        val filesJ = JSONObject(); decisions.forEach { (k, v) -> filesJ.put(k, v.toJson()) }
        val relJ = JSONObject(); releaseDecisions.forEach { (k, v) -> relJ.put(k, v.toJson()) }
        return JSONObject().put("schema", "vhsfever-review-decisions-v2").put("files", filesJ).put("releases", relJ)
            .put("settings", oldSettings)
    }

    private data class Parsed(val files: Map<String, FileDecision>, val releases: Map<String, ReleaseDecision>,
                              val settings: JSONObject)

    private fun parse(text: String): Parsed {
        val o = JSONObject(text)
        val f = HashMap<String, FileDecision>()
        o.optJSONObject("files")?.let { j -> j.keys().forEach { k -> f[k] = FileDecision.fromJson(j.getJSONObject(k)) } }
        val r = HashMap<String, ReleaseDecision>()
        o.optJSONObject("releases")?.let { j -> j.keys().forEach { k -> r[k] = ReleaseDecision.fromJson(j.getJSONObject(k)) } }
        return Parsed(f, r, o.optJSONObject("settings") ?: JSONObject())
    }

    private fun loadLocalClaude() {
        val f = File(ctx.filesDir, "claude-check.json")
        if (f.exists()) runCatching { claudePicks = parseClaudeCheck(f.readText()) }
    }

    private fun loadLocalSoBad() {
        val f = File(ctx.filesDir, "so-bad.json")
        if (f.exists()) runCatching { soBad = parseSoBad(f.readText()) }
    }

    private fun loadLocalDecisions() {
        val p = listOf(localFile, File(ctx.filesDir, "decisions.json.bak"))
            .firstNotNullOfOrNull { f -> runCatching { parse(f.readText()) }.getOrNull() } ?: return
        decisions = p.files; releaseDecisions = p.releases; oldSettings = p.settings
        dirty = prefs.getBoolean("dirty", false)
    }

    private val saveLock = Any()

    /** Writes one save at a time, through a temp file, so a save can never leave a half-written file behind. */
    private fun saveLocal() {
        val text = toJson().toString()
        scope.launch(Dispatchers.IO) {
            synchronized(saveLock) {
                val tmp = File(ctx.filesDir, "decisions.json.tmp")
                tmp.writeText(text)
                if (localFile.exists()) localFile.copyTo(File(ctx.filesDir, "decisions.json.bak"), overwrite = true)
                if (!tmp.renameTo(localFile)) { localFile.writeText(text); tmp.delete() }
            }
        }
        prefs.edit().putBoolean("dirty", dirty).apply()
    }

    // ------------------------------------------------------------------ GitHub sync
    private fun scheduleSync() {
        if (token.isBlank()) { syncStatus = "Saved on this phone · add GitHub in Settings to back up"; return }
        syncJob?.cancel()
        syncJob = scope.launch { delay(8000); sync() }
    }

    fun syncNow() { syncJob?.cancel(); scope.launch { sync() } }

    suspend fun sync() {
        if (token.isBlank()) return
        syncStatus = "Saving to GitHub…"
        val gh = GitHub(token)
        // Muse's picks ride along with the sync; they never hold up the queue,
        // and an unchanged file isn't downloaded again.
        scope.launch {
            runCatching {
                val known = prefs.getString("claude_sha", null)
                val fetched = withContext(Dispatchers.IO) { gh.readClaudeCheck(known) }
                if (fetched != null && !fetched.unchanged && fetched.text != null) {
                    claudePicks = withContext(Dispatchers.Default) { parseClaudeCheck(fetched.text) }
                    withContext(Dispatchers.IO) {
                        runCatching { File(ctx.filesDir, "claude-check.json").writeText(fetched.text) }
                    }
                    prefs.edit().putString("claude_sha", fetched.sha).apply()
                }
            }
        }
        // The so-bad list rides along the same way.
        scope.launch {
            runCatching {
                val known = prefs.getString("so_bad_sha", null)
                val fetched = withContext(Dispatchers.IO) { gh.readSoBad(known) }
                if (fetched != null && !fetched.unchanged && fetched.text != null) {
                    soBad = withContext(Dispatchers.Default) { parseSoBad(fetched.text) }
                    withContext(Dispatchers.IO) {
                        runCatching { File(ctx.filesDir, "so-bad.json").writeText(fetched.text) }
                    }
                    prefs.edit().putString("so_bad_sha", fetched.sha).apply()
                }
            }
        }
        try {
            repeat(3) { attempt ->
                // Nothing new on this phone and GitHub's copy is the one already
                // merged: no download, no upload, done.
                val knownSha = if (dirty) null else prefs.getString("decisions_sha", null)
                val remote = withContext(Dispatchers.IO) { gh.readDecisions(knownSha) }
                if (remote != null && remote.unchanged) {
                    syncStatus = "Up to date · ${clock()}"; return
                }
                val merged = withContext(Dispatchers.Default) {
                    if (remote?.text == null) MergeResult(toJson().toString(), changed = true)
                    else mergeWith(parse(remote.text))
                }
                // Saved reviews are in; the queue can show while any upload finishes.
                firstSyncDone = true
                if (remote != null && !dirty && !merged.changed) {
                    prefs.edit().putString("decisions_sha", remote.sha).apply()
                    saveLocal()   // keep reviews made on other devices on this phone too
                    syncStatus = "Up to date · ${clock()}"; return
                }
                try {
                    val newSha = withContext(Dispatchers.IO) { gh.writeDecisions(merged.text, remote?.sha) }
                    dirty = false; saveLocal()
                    if (newSha != null) prefs.edit().putString("decisions_sha", newSha).apply()
                    syncStatus = "Saved to GitHub · ${clock()}"
                    return
                } catch (e: HttpError) {
                    if (e.code != 409 && e.code != 422 || attempt == 2) throw e   // someone else saved first: re-read
                }
            }
        } catch (e: Exception) {
            syncStatus = "Not saved to GitHub yet (${e.message?.take(60)}) · kept on phone"
        } finally {
            firstSyncDone = true
        }
    }

    private data class MergeResult(val text: String, val changed: Boolean)

    /** Newest change wins, per file and per release. [MergeResult.changed] says whether GitHub's copy needs the upload. */
    private fun mergeWith(remote: Parsed): MergeResult {
        var changed = remote.settings.length() == 0 && oldSettings.length() > 0
        val f = HashMap(remote.files)
        decisions.forEach { (k, v) ->
            val r = f[k]
            if (r == null || v.updatedAt >= r.updatedAt) { if (v != r) changed = true; f[k] = v }
        }
        val r = HashMap(remote.releases)
        releaseDecisions.forEach { (k, v) ->
            val o = r[k]
            if (o == null || v.updatedAt >= o.updatedAt) { if (v != o) changed = true; r[k] = v }
        }
        decisions = f; releaseDecisions = r
        if (remote.settings.length() > 0) oldSettings = remote.settings
        return MergeResult(toJson().toString(), changed)
    }

    private fun clock() = java.time.LocalTime.now().withNano(0).withSecond(0).toString()

    fun saveToken(t: String, onDone: (String?) -> Unit) {
        scope.launch {
            val clean = t.trim()
            val result = withContext(Dispatchers.IO) { runCatching { GitHub(clean).whoAmI() } }
            result.onSuccess { login ->
                token = clean; githubUser = login
                prefs.edit().putString("github_token", clean).putString("github_user", login).apply()
                onDone(null); sync(); checkForUpdate(quiet = true)
            }.onFailure { onDone("That token didn’t work: ${it.message?.take(80)}") }
        }
    }

    fun signOut() {
        token = ""; githubUser = ""
        prefs.edit().remove("github_token").remove("github_user").apply()
        syncStatus = "Saved on this phone · add GitHub in Settings to back up"
    }

    // ------------------------------------------------------------------ app updates
    fun checkForUpdate(quiet: Boolean = false) {
        if (token.isBlank()) { if (!quiet) updateStatus = "Add your GitHub token first"; return }
        scope.launch {
            if (!quiet) updateStatus = "Checking…"
            val r = withContext(Dispatchers.IO) { runCatching { GitHub(token).findUpdate(BuildConfig.VERSION_CODE) } }
            r.onSuccess { u ->
                pendingUpdate = u
                updateStatus = if (u != null) "Version ${u.runNumber} is ready to install" else if (quiet) null else "You have the latest version"
            }.onFailure { if (!quiet) updateStatus = "Couldn’t check: ${it.message?.take(60)}" }
        }
    }

    fun downloadUpdate(onApk: (File) -> Unit) {
        val u = pendingUpdate ?: return
        scope.launch {
            updateStatus = "Downloading version ${u.runNumber}…"
            val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
            val r = withContext(Dispatchers.IO) { runCatching { GitHub(token).downloadApk(u, dir) } }
            r.onSuccess { updateStatus = "Installing…"; onApk(it) }
                .onFailure { updateStatus = "Download failed: ${it.message?.take(60)}" }
        }
    }

    fun launch(block: suspend CoroutineScope.() -> Unit) = scope.launch(block = block)
}
