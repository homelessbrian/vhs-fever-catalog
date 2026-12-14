package org.vhsfever.tv

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repo = Repo(applicationContext)
        val artRepo = ArtRepo(applicationContext)
        val boxRepo = BoxArtRepo(applicationContext)
        val posterColors = PosterColors(applicationContext)
        val posterRepo = PosterRepo(applicationContext)
        val prefs = applicationContext.getSharedPreferences("store", Context.MODE_PRIVATE)
        Shelf.load(applicationContext)
        Prefs.load(applicationContext)
        val dm = resources.displayMetrics
        Ui.fit(dm.widthPixels / dm.density, dm.heightPixels / dm.density)
        setContent { StoreTheme { App(repo, artRepo, boxRepo, posterRepo, posterColors, prefs) } }
    }

    /** Leaving the app closes the red curtain again. */
    override fun onStop() {
        super.onStop()
        Curtain.open = false
    }
}

/**
 * Things the store fills in after the movie list has loaded, kept by title key. Written from loading threads,
 * read when the shelves are put together.
 */
class Extras(cachedBoxes: Map<String, BoxScan>, cachedShots: Map<String, List<java.io.File>>,
             cachedPosters: Map<String, java.io.File> = emptyMap(), cachedPosterPicks: Map<String, String> = emptyMap(),
             cachedShelfMoves: Map<String, String> = emptyMap()) {
    val art = ConcurrentHashMap<String, Art>()
    val posters = ConcurrentHashMap(cachedPosters)   // btttr.cc posters on the TV, by IMDb id
    val boxes = ConcurrentHashMap(cachedBoxes)
    val posterPicks = ConcurrentHashMap(cachedPosterPicks)   // TMDB posters picked in the review app, by title key
    val shelfMoves = ConcurrentHashMap(cachedShelfMoves)   // shelves movies were moved to in the review app, by title key
    val shots = ConcurrentHashMap(cachedShots)
    val picking: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val pending = AtomicBoolean(false)

    /** A movie with its TMDB info, real box (never for adult tapes, which stay plain boxes), screenshots and colours. */
    fun dress(t: Title, artRepo: ArtRepo, posterColors: PosterColors): Title {
        val a = t.withArt(art[t.key] ?: art[t.key.removeSuffix(Catalog.DVD_KEY)] ?: artRepo.cached(t))
            // real box scans are VHS sleeves: never on a DVD / Blu-ray case
            .let { a -> if (a.adult || isDvd(a)) a else a.copy(box = boxes[a.key] ?: a.tmdbId?.takeIf { a.tmdbType == "movie" }?.let { boxes["tmdb:$it"] }) }
        // no real box: the TMDB poster picked in the review app, else btttr.cc's when there is one, else TMDB's
        val picked = if (a.box == null && !a.adult) pickedPoster(a) else null
        val p = if (picked == null && a.box == null && !a.adult) a.art?.imdbId?.let { posters[it] } else null
        val poster = picked ?: p?.let(::posterUri) ?: a.poster
        return a.copy(
            poster = poster,
            posterFrom = if (picked == null && p != null) "btttr.cc" else "TMDB",
            shots = shots[a.key] ?: a.tmdbId?.let { shots["tmdb:$it"] } ?: emptyList(),
            // a shelf Brian moved it to in the review app (by title key, or its TMDB id)
            shelfMove = shelfMoves[a.key] ?: a.tmdbId?.let { shelfMoves["tmdb:$it"] },
            // colours for a made-up spine and back: from the real box front when there is one, else the poster
            colors = a.box?.front?.let { f -> posterColors.cached(posterColors.keyOf(f)) } ?: poster?.let { posterColors.cached(it) },
        )
    }

    private fun pickedPoster(t: Title): String? = posterPicks[t.key] ?: t.tmdbId?.let { posterPicks["tmdb:$it"] }

    /** IMDb ids of the movies that will show a poster (no box, or a disc), for btttr.cc posters. */
    fun wantsPoster(titles: List<Title>, artRepo: ArtRepo): List<String> = titles.mapNotNull { t ->
        if (t.adult || pickedPoster(t) != null) null
        else if (!isDvd(t) && (boxes[t.key] != null || t.tmdbId?.let { boxes["tmdb:$it"] } != null)) null
        else (art[t.key] ?: artRepo.cached(t))?.imdbId
    }

    companion object {
        fun posterUri(f: java.io.File) = "file://" + f.path
    }
}

/** The red curtain in front of the adult tapes. Open only until the app is left; the PIN is kept on the TV. */
object Curtain {
    var open by mutableStateOf(false)
}

/** Our colours, and text at its designed size whatever the TV's text-size setting is. */
@Composable
fun StoreTheme(content: @Composable () -> Unit) {
    val d = LocalDensity.current
    // Size everything from this TV's screen (and again if the screen size ever changes).
    val conf = LocalConfiguration.current
    val w = conf.screenWidthDp; val h = conf.screenHeightDp
    remember(w, h) { if (w > 0 && h > 0) Ui.fit(w.toFloat(), h.toFloat()) }
    CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale = 1f)) {
        MaterialTheme(colorScheme = darkColorScheme(primary = Ink.Gold, surface = Ink.Navy)) { key(w, h) { content() } }
    }
}

@Composable
fun App(repo: Repo, artRepo: ArtRepo, boxRepo: BoxArtRepo, posterRepo: PosterRepo, posterColors: PosterColors, prefs: android.content.SharedPreferences) {
    var raw by remember { mutableStateOf<Catalog?>(null) }
    // What arrives while the store loads (TMDB info, real box scans, tape screenshots, box colours) is collected here,
    // and the shelves are refreshed from it every so often instead of once for every single movie.
    val extras = remember { Extras(boxRepo.cached(), boxRepo.cachedShots(), posterRepo.cached(), boxRepo.posterPicks(), boxRepo.shelfMoves()) }
    var version by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val changed: () -> Unit = remember {
        { if (extras.pending.compareAndSet(false, true)) scope.launch(Dispatchers.Main) { delay(1500); extras.pending.set(false); version++ } }
    }
    // Movies whose info hasn't changed keep the very same box, so only the boxes that did change are redrawn.
    val kept = remember { HashMap<String, Title>() }
    val last = remember { arrayOfNulls<Catalog>(1) }
    val catalog = remember(raw, version) {
        raw?.let { c ->
            fun keep(t: Title) = kept[t.key]?.takeIf { it == t } ?: t.also { kept[t.key] = it }
            val built = Catalog(withKidsLooks(c.titles.map { t -> extras.dress(t, artRepo, posterColors) }).map(::keep), c.curtain.map(::keep))
            last[0]?.takeIf { it == built } ?: built
        }.also { last[0] = it }
    }
    var curtainPin by remember { mutableStateOf(prefs.getString("curtain_pin", null)) }
    var status by remember { mutableStateOf("Loading the shelves…") }
    var section by remember { mutableStateOf<Section>(Section.Home) }
    var openKey by remember { mutableStateOf<String?>(null) }
    var restoreKey by remember { mutableStateOf<String?>(null) }
    var restoreGenre by remember { mutableStateOf<String?>(null) }
    var watchlist by remember { mutableStateOf(prefs.getStringSet("watchlist", emptySet())!!.toSet()) }
    val ctx = LocalContext.current
    // Coming back from the player: re-read where each tape was left, for the Continue Watching shelf.
    var resumeTick by remember { mutableIntStateOf(0) }
    val activity = ctx as? ComponentActivity
    DisposableEffect(activity) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumeTick++ }
        activity?.lifecycle?.addObserver(obs)
        onDispose { activity?.lifecycle?.removeObserver(obs) }
    }
    val continueWatching = remember(catalog, resumeTick, Prefs.positionsTick) {
        val pos = ctx.getSharedPreferences("positions", Context.MODE_PRIVATE).all
            .mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap()
        catalog?.continueWatching(
            pos.filterKeys { ':' !in it },
            pos.filterKeys { it.endsWith(":dur") }.mapKeys { it.key.removeSuffix(":dur") },
            pos.filterKeys { it.endsWith(":at") }.mapKeys { it.key.removeSuffix(":at") },
        ) ?: emptyList()
    }
    // app updates: checked a few seconds after opening, and from Settings
    var update by remember { mutableStateOf<Updater.State>(Updater.State.Idle) }
    var updateDismissed by remember { mutableStateOf(false) }
    fun checkUpdate() { scope.launch { updateDismissed = false; Updater.check(ctx) { update = it } } }
    LaunchedEffect(Unit) { delay(4000); checkUpdate() }

    fun reload() {
        scope.launch {
            status = if (raw == null) "Loading the shelves…" else "Checking for new tapes…"
            try { repo.refresh()?.let { raw = it }; status = "" } catch (e: Exception) {
                status = if (raw == null) "Couldn’t load the catalog: ${e.message}" else "Couldn’t refresh: ${e.message}"
            }
        }
    }
    LaunchedEffect(Unit) {
        repo.cached()?.let { raw = it }
        reload()
    }
    fun pickColors(key: String, model: Any) {
        if (posterColors.done(key) || !extras.picking.add(key)) return
        scope.launch {
            val got = if (model is java.io.File) posterColors.colorsFor(model) else posterColors.colorsFor(model as String)
            if (got != null) changed()
            extras.picking.remove(key)
        }
    }
    // btttr.cc posters for movies with no real box (each downloaded once), TMDB's poster staying as the backup.
    suspend fun fetchPosters(c: Catalog) = runCatching {
        posterRepo.fetch(extras.wantsPoster(c.titles, artRepo)) { imdb, f ->
            extras.posters[imdb] = f; changed()
            Extras.posterUri(f).let { pickColors(it, it) }
        }
    }
    // TMDB posters, summaries and genres for movies not looked up yet, and box colours picked from each poster.
    LaunchedEffect(raw) {
        val c = raw ?: return@LaunchedEffect
        c.titles.forEach { t -> (t.poster ?: artRepo.cached(t)?.poster)?.let { pickColors(it, it) } }
        extras.posters.values.forEach { f -> Extras.posterUri(f).let { pickColors(it, it) } }
        extras.boxes.values.forEach { b -> pickColors(posterColors.keyOf(b.front), b.front) }
        artRepo.loadAll(c.titles) { key, a -> extras.art[key] = a; changed(); a.poster?.let { pickColors(it, it) } }
        // No poster fetch here: the box-art effect below fetches posters once the real boxes are in,
        // so movies that have a box never ask btttr.cc, and the work isn't done twice.
    }
    LaunchedEffect(raw) {
        val c = raw ?: return@LaunchedEffect
        val keys = c.titles.flatMap { listOfNotNull(it.key, it.tmdbId?.let { id -> "tmdb:$id" }) }.toSet()
        runCatching { boxRepo.refresh(keys) { id, b ->
            if (extras.boxes.put(id, b) != b) changed()
            if (posterColors.cached(posterColors.keyOf(b.front)) == null) scope.launch(Dispatchers.Main) {
                if (posterColors.colorsFor(b.front) != null) changed()
            }
        } }
        // posters picked in the review app (the list just came in with the boxes)
        val picks = boxRepo.posterPicks()
        if (picks != extras.posterPicks.toMap()) {
            extras.posterPicks.clear(); extras.posterPicks.putAll(picks); changed()
        }
        picks.values.forEach { pickColors(it, it) }
        // shelf moves picked in the review app (choices.json just came in with the boxes)
        val moves = boxRepo.shelfMoves()
        if (moves != extras.shelfMoves.toMap()) {
            extras.shelfMoves.clear(); extras.shelfMoves.putAll(moves); changed()
        }
        runCatching { boxRepo.refreshShots(keys) { k, f -> if (extras.shots.put(k, f) != f) changed() } }
        // only once the real boxes are in, so movies that have one never ask btttr.cc
        fetchPosters(c)
    }

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Ink.NavyTop, Ink.Navy)))) {
        val c = catalog
        val t = openKey?.let { k -> c?.titles?.firstOrNull { it.key == k }
            ?: c?.curtain?.firstOrNull { it.key == k && Curtain.open } }
        when {
            t != null && c != null -> DetailScreen(
                // "More like this" under an adult tape only ever shows other adult tapes.
                t, if (t.adult) Catalog(c.curtain) else c, onWatchlist = t.key in watchlist, previewOn = true,
                onBack = { restoreKey = t.key; openKey = null },
                onOpen = { openKey = it.key },
                onToggleWatchlist = {
                    watchlist = if (t.key in watchlist) watchlist - t.key else watchlist + t.key
                    prefs.edit().putStringSet("watchlist", watchlist).apply()
                },
            )
            c != null -> {
                if (section != Section.Home) BackHandler {
                    restoreKey = null
                    val s = section
                    // leaving a genre: the genre pages open with that genre highlighted
                    restoreGenre = (s as? Section.Genre)?.name
                    section = if (s is Section.Genre) Section.Genres else Section.Home
                }
                StoreScreen(c, section, status, watchlist, restoreKey,
                    onSection = { restoreKey = null; restoreGenre = null; section = it },
                    onOpen = { restoreKey = it.key; openKey = it.key },
                    onRefresh = { reload() },
                    update = update, onCheckUpdate = { checkUpdate() },
                    curtainPinSet = curtainPin != null,
                    onCurtainPin = { pin ->
                        when {
                            curtainPin == null -> { prefs.edit().putString("curtain_pin", pin).apply(); curtainPin = pin; Curtain.open = true; true }
                            pin == curtainPin -> { Curtain.open = true; true }
                            else -> false
                        }
                    },
                    onCurtainReset = { prefs.edit().remove("curtain_pin").apply(); curtainPin = null; Curtain.open = false },
                    restoreGenre = restoreGenre, continueWatching = continueWatching)
            }
            status.startsWith("Couldn’t") -> Text(status, modifier = Modifier.align(Alignment.Center).padding(Space.Screen),
                style = TextStyle(fontFamily = Type.Barlow, fontSize = TextSize.Title, color = Ink.Cream, textAlign = TextAlign.Center))
            else -> ShelvesLoading()
        }
        val u = update
        if (u is Updater.State.Downloading) UpdateBadge("Downloading update… ${u.percent}%", Modifier.align(Alignment.BottomEnd))
        if (u is Updater.State.Ready && !updateDismissed) UpdateDialog(u.build,
            onInstall = { (ctx as? android.app.Activity)?.let { Updater.install(it, u.file) } ?: true },
            onLater = { updateDismissed = true })
    }
}
