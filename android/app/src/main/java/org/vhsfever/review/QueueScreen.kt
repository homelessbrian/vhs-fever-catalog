package org.vhsfever.review

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private data class Header(val id: String, val title: String, val count: Int)

/** The TV's shelves, in the order they're stocked (keep in step with STORE_SHELVES in the TV app's Catalog.kt). */
private val SHELVES = listOf(
    "Action", "Adventure", "Animation", "Kids", "Comedy", "Drama", "Romance", "Thriller", "Horror", "Science Fiction",
    "Fantasy", "Mystery", "Crime", "Family", "Western", "War", "Music & Musicals", "Documentary", "Classics",
)

fun mins(sec: Double?) = sec?.let { "${(it / 60).toInt()} min" } ?: "length ?"

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = C.text, unfocusedTextColor = C.text, focusedBorderColor = C.gold, unfocusedBorderColor = C.line,
    focusedContainerColor = C.panel, unfocusedContainerColor = C.panel, cursorColor = C.gold,
    focusedLabelColor = C.gold, unfocusedLabelColor = C.muted, focusedPlaceholderColor = C.muted, unfocusedPlaceholderColor = C.muted)

/** "Getting the newest list…" or "Couldn't get the newest list: … · Retry". Nothing when all is current. */
@Composable
fun ListStatusBar(m: AppModel) {
    val updating = m.updating
    val err = m.updateError
    if (updating == null && err == null) return
    Row(Modifier.fillMaxWidth().background(if (updating != null) C.blueBg else C.warnBg).padding(horizontal = Space.sm, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically) {
        Text(updating?.let { "⟳ $it" } ?: err!!, color = if (updating != null) C.blue else C.warn,
            fontSize = Type.bodySmall, modifier = Modifier.weight(1f))
        if (updating == null) VfLinkButton("Retry", onClick = { m.reloadCatalog() })
    }
}

/**
 * Home is Tonight at the counter: one recommended pile on a cream rental
 * card, the other piles as shelf-label rows under it, Library below, and
 * the side piles (Muse check, So bad, curtain, English) demoted to chips
 * at the bottom. One primary action: Start stamping, straight to judging.
 * Library is search-first, filters refining under the search field.
 */
@Composable
fun QueueScreen(m: AppModel) {
    // Shelf moves for the tags below; the full box art load waits until the box art screen opens.
    LaunchedEffect(Unit) { m.boxArt.loadShelfMoves(); if (!m.boxArt.loaded) m.boxArt.load() }
    // Reopening mid-pile lands back on the same tape, once the list, his saved
    // reviews, and cover data (which decides Ready vs No cover) are in.
    LaunchedEffect(m.firstSyncDone, m.files.isNotEmpty()) {
        if (!m.firstSyncDone || m.files.isEmpty()) return@LaunchedEffect
        var waited = 0
        while (!m.boxArt.loaded && waited < 3000) { delay(250); waited += 250 }
        m.restoreResume()
    }
    val list = remember(m.files, m.decisions, m.audio, m.mode, m.pile, m.search, m.englishOnly, m.foreign, m.robot, m.curtainOpen, m.soBad, m.boxArt.titles, m.boxArt.posterPicks) {
        val base = m.pile?.let { m.pileList(it) } ?: m.queue()
        val q = m.search.trim().lowercase()
        if (m.pile == null || q.isEmpty()) base else base.filter {
            it.name.lowercase().contains(q) || it.titleName.lowercase().contains(q) || it.archiveItem.lowercase().contains(q) }
    }
    val counts = remember(m.files, m.decisions, m.robot, m.englishOnly, m.foreign, m.curtainOpen, m.soBad) { QueueMode.entries.associateWith { m.count(it) } }
    val pileCounts = remember(m.files, m.decisions, m.robot, m.englishOnly, m.foreign, m.curtainOpen, m.boxArt.titles, m.boxArt.posterPicks) {
        Pile.entries.associateWith { m.pileCount(it) } }
    var libFilter by remember { mutableStateOf<String?>("good") }
    var shelfFilter by remember { mutableStateOf<String?>(null) }
    var libSort by remember { mutableStateOf("title") }  // title | year | newest
    var confirmRemove by remember { mutableStateOf(false) }
    // On the shelves = every movie marked good (what the TV shows), one row
    // per movie with all its shelved copies, so removing a row takes the
    // whole movie off TV, not just one copy.
    val onShelves = m.showLibrary && libFilter == "good"
    val shownList = remember(list, libFilter, shelfFilter, libSort, m.showLibrary, m.decisions, m.boxArt.shelfMoves) {
        val filtered = list.filter { f ->
            (!m.showLibrary || libFilter == null || m.decisionFor(f)?.status == libFilter) &&
            (shelfFilter == null || run {
                val key = m.movieFor(f).first?.tmdbId?.let { "tmdb:$it" } ?: "title:${f.titleId}"
                (m.boxArt.shelfMoves[key] ?: m.genresFor(f).firstOrNull()) == shelfFilter
            })
        }
        if (!m.showLibrary) filtered else when (libSort) {
            "year" -> filtered.sortedWith(compareByDescending<FileItem> {
                m.movieFor(it).first?.year?.toIntOrNull() ?: it.releaseYear?.toIntOrNull() ?: 0 }
                .thenBy { (m.movieFor(it).first?.title ?: it.titleName).lowercase() })
            "newest" -> filtered.sortedByDescending { m.decisionFor(it)?.addedAt ?: "" }
            else -> filtered.sortedBy { (m.movieFor(it).first?.title ?: it.titleName).lowercase()
                .removePrefix("the ").removePrefix("a ").removePrefix("an ") }
        }
    }
    // Shelved movies grouped: representative file -> all its shelved copies shown.
    val shelvedMovies = remember(shownList, onShelves) {
        if (!onShelves) emptyList() else shownList.groupBy { f ->
            m.movieFor(f).first?.tmdbId?.takeIf { it > 0 }?.let { "tmdb:$it" } ?: "title:${f.titleId}"
        }.values.toList()
    }
    val (good, bad, total) = remember(m.files, m.decisions, m.audio, m.englishOnly, m.foreign, m.mode, m.curtainOpen) { m.progress() }
    val home = !m.showLibrary && m.pile == null
    val ready = pileCounts[Pile.READY] ?: 0
    val readyToShow = m.files.isNotEmpty() && m.firstSyncDone
    LaunchedEffect(m.mode) { m.exitSelectMode() }

    Column(Modifier.fillMaxSize()) {
        ListStatusBar(m)
        Column(Modifier.padding(horizontal = Space.md, vertical = Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("VIDEO FEVER", color = C.gold, fontSize = Type.labelSmall,
                        fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)
                    Text(when {
                        onShelves -> "On the shelves"
                        m.showLibrary -> "Library"
                        m.pile != null -> m.pile!!.label
                        else -> "Tonight at the counter"
                    }, color = C.text, fontSize = Type.titleLarge, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(when {
                        onShelves -> "%,d movies on TV · %,d copies — select trash and pull it".format(shelvedMovies.size, shownList.size)
                        m.showLibrary -> "Everything decided · $good approved"
                        m.pile != null -> "${list.size} tapes · ${m.pile!!.sub}"
                        !readyToShow -> m.loadStatus.ifEmpty { "Loading movies…" }
                        ready > 0 -> "%,d tapes ready for your stamp.".format(ready)
                        else -> "Nothing waiting for your stamp."
                    }, color = C.muted, fontSize = Type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { m.open(Screen.BoxArt) }) { Icon(Icons.Filled.PhotoLibrary, "Box art", tint = C.text) }
                IconButton(onClick = { m.open(Screen.Settings) }) { Icon(Icons.Filled.Settings, "Settings", tint = C.text) }
            }
            if (home && readyToShow && m.sessionGood + m.sessionBad > 0) Text(
                "Stamped: ${m.sessionGood} approved · ${m.sessionBad} rejected" +
                    if (m.sessionGood > 0) " — approved will shelf on the TV" else "",
                color = C.good, fontSize = Type.body, fontWeight = FontWeight.SemiBold)
            if (!home && readyToShow) {
                // Way back and Select on one row; search is the first real control.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (m.pile != null) VfLinkButton("‹ All piles", onClick = { m.exitSelectMode(); m.pile = null })
                    else VfLinkButton("‹ Tonight at the counter", onClick = { m.exitSelectMode(); m.showLibrary = false })
                    Spacer(Modifier.weight(1f))
                    if (m.selectMode) Chip("Done selecting", true, { m.exitSelectMode() })
                    else Chip("Select", false, { m.enterSelectMode() })
                }
                OutlinedTextField(value = m.search, onValueChange = { m.search = it }, singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, null, tint = C.muted) },
                    placeholder = { Text(when { onShelves -> "Search movies on the shelves"; m.showLibrary -> "Search approved, bad, everything"; else -> "Search this pile" }) },
                    colors = fieldColors(), shape = RoundedCornerShape(Radius.md), modifier = Modifier.fillMaxWidth())
                if (m.showLibrary) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Chip("On the shelves", m.mode == QueueMode.DONE && libFilter == "good", { m.mode = QueueMode.DONE; libFilter = "good" })
                    Chip("Bad", m.mode == QueueMode.DONE && libFilter == "bad", { m.mode = QueueMode.DONE; libFilter = "bad" })
                    Chip("All", m.mode == QueueMode.ALL, { m.mode = QueueMode.ALL; libFilter = null })
                    listOf(QueueMode.CLAUDE, QueueMode.SOBAD).forEach { q ->
                        Chip("${q.label} · ${counts[q] ?: 0}", m.mode == q, { m.mode = q; libFilter = null }) }
                    if (m.curtainOpen) Chip(QueueMode.CURTAIN.label, m.mode == QueueMode.CURTAIN,
                        { m.mode = QueueMode.CURTAIN; libFilter = null }, C.curtain, Color.White)
                }
                if (m.showLibrary) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Chip("Title A–Z", libSort == "title", { libSort = "title" })
                    Chip("Year", libSort == "year", { libSort = "year" })
                    Chip("Recently shelved", libSort == "newest", { libSort = "newest" })
                }
                if (m.showLibrary) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Chip("Any shelf", shelfFilter == null, { shelfFilter = null })
                    SHELVES.forEach { sh -> Chip(sh, shelfFilter == sh, { shelfFilter = if (shelfFilter == sh) null else sh }) }
                }
            }
        }

        when {
            m.files.isEmpty() -> {
                val err = m.updateError
                if (err != null) ErrorState(err, Modifier.weight(1f).fillMaxWidth(),
                    retryLabel = "Retry", onRetry = { m.reloadCatalog() })
                else LoadingState(m.loadStatus.ifEmpty { "Loading movies…" }, Modifier.weight(1f).fillMaxWidth())
            }
            // Don't show anything to review until saved reviews are loaded, or reviewed files look new again.
            !m.firstSyncDone -> LoadingState("Loading your saved reviews…", Modifier.weight(1f).fillMaxWidth())
            home -> {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())
                    .padding(horizontal = Space.md, vertical = Space.xs),
                    verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    // The rental card: the one pile that needs him, dominating.
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.lg)).background(C.text)
                        .padding(Space.md), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                        Text("RENTAL CARD — READY TO APPROVE", color = C.onGold.copy(alpha = 0.65f),
                            fontSize = Type.labelSmall, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (ready > 0) "Bot sure. Match and cover look right."
                                 else "Ready pile is clear. Nice work.",
                                color = C.onGold, fontSize = Type.titleLarge, fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(Space.sm))
                            Text("%,d".format(ready), color = C.curtain, fontSize = Type.display,
                                fontWeight = FontWeight.Bold)
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(C.onGold.copy(alpha = 0.25f)))
                        Box(Modifier.fillMaxWidth().height(1.dp).background(C.onGold.copy(alpha = 0.25f)))
                        VfButton("Start stamping", onClick = { m.startStamping()?.let { m.open(Screen.Review(it.id)) } },
                            modifier = Modifier.fillMaxWidth().height(54.dp), enabled = ready > 0)
                    }
                    // The other piles: shelf-edge labels, spine color first.
                    Pile.entries.filter { it != Pile.READY }.forEach { p ->
                        val n = pileCounts[p] ?: 0
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md))
                            .clickable(enabled = n > 0) { m.exitSelectMode(); m.pile = p }
                            .padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            Box(Modifier.width(8.dp).height(52.dp).clip(RoundedCornerShape(Radius.xs))
                                .background(when (p) {
                                    Pile.CHECK -> C.notMatched; Pile.NOMATCH -> C.curtain
                                    Pile.NOCOVER -> C.blue; else -> C.bad }))
                            Column(Modifier.weight(1f)) {
                                Text(p.label, color = if (n > 0) C.text else C.muted,
                                    fontSize = Type.bodyLarge, fontWeight = FontWeight.Bold)
                                Text("%,d · %s".format(n, p.sub), color = C.muted, fontSize = Type.bodySmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text("›", color = C.muted, fontSize = Type.titleLarge)
                        }
                    }
                    // Library: everything decided, searchable, editable.
                    Row(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(Radius.md))
                        .clickable {
                            m.exitSelectMode(); m.showLibrary = true; m.pile = null
                            m.mode = QueueMode.DONE; libFilter = "good"
                        }.padding(horizontal = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                        Text("On the shelves — every movie on TV", color = C.gold,
                            fontSize = Type.bodyLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Text("›", color = C.gold, fontSize = Type.titleLarge)
                    }
                    // Side piles, demoted: still one tap, never shouting.
                    Text("MORE PILES", color = C.muted, fontSize = Type.labelSmall,
                        fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                        listOf(QueueMode.CLAUDE, QueueMode.SOBAD).forEach { q ->
                            Chip("${q.label} · ${counts[q] ?: 0}", false,
                                { m.mode = q; libFilter = null; m.showLibrary = true }) }
                        if (m.curtainOpen) Chip("${QueueMode.CURTAIN.label} · ${counts[QueueMode.CURTAIN] ?: 0}", false,
                            { m.mode = QueueMode.CURTAIN; libFilter = null; m.showLibrary = true }, C.curtain, Color.White)
                        Chip("English only", m.englishOnly, { m.changeEnglishOnly(!m.englishOnly) }, C.good)
                    }
                    Text(listOfNotNull("$good good · $bad bad · ${m.syncStatus}", m.listInfo).joinToString("\n"),
                        color = C.muted, fontSize = Type.bodySmall)
                    Spacer(Modifier.height(Space.md))
                }
            }
            else -> {
                if (m.loadStatus.isNotEmpty()) Text(m.loadStatus, color = C.muted, fontSize = Type.body,
                    modifier = Modifier.padding(horizontal = Space.md))
                val rows = remember(shownList) {
                    val n = shownList.groupingBy { it.titleId }.eachCount()
                    val out = ArrayList<Any>(shownList.size + n.size)
                    var last = ""
                    for (f in shownList) {
                        if (f.titleId != last) { out.add(Header(f.titleId, f.titleName, n[f.titleId] ?: 0)); last = f.titleId }
                        out.add(f)
                    }
                    out
                }
                // Coming back from a card: land on the file just opened. If it was decided
                // and left the list, land on the nearest file still there below where it sat.
                val restoreId = m.restoreQueueFileId
                LaunchedEffect(restoreId, rows) {
                    val id = restoreId ?: return@LaunchedEffect
                    try {
                        val idx = rows.indexOfFirst { it is FileItem && it.id == id }
                        when {
                            idx >= 0 -> m.queueListState.scrollToItem(idx)
                            else -> m.byId[id]?.let { f ->
                                val after = m.indexOfFirstRowAfter(f, rows)
                                if (after >= 0) m.queueListState.scrollToItem(after)
                                else if (rows.isNotEmpty()) m.queueListState.scrollToItem(rows.lastIndex)
                            }
                        }
                    } finally {
                        m.clearQueueRestore()
                    }
                }
                LazyColumn(Modifier.weight(1f), state = m.queueListState) {
                    if (onShelves) {
                        items(shelvedMovies, key = { copies -> copies.first().id }) { copies ->
                            ShelvedRow(m, copies) { confirmRemove = true }
                        }
                    } else {
                        items(rows, key = { r -> if (r is FileItem) r.id else "h:" + (r as Header).id }) { r ->
                            if (r is FileItem) FileRow(m, r) else {
                                val h = r as Header
                                Text("${h.title} · ${h.count} file${if (h.count == 1) "" else "s"}".uppercase(), color = C.muted, fontSize = Type.bodySmall, letterSpacing = 1.2.sp,
                                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = Space.md, top = Space.md, bottom = Space.xs))
                            }
                        }
                    }
                    if (shownList.isEmpty()) item {
                        EmptyState(if (m.search.isNotBlank()) "Nothing matches \"${m.search}\". Try fewer words."
                                   else if (onShelves) "Nothing on the shelves yet. Approve tapes and they land here."
                                   else "Nothing here — this pile is done. Nice work.", Modifier.fillMaxWidth())
                    }
                }
                if (confirmRemove) {
                    val movies = shelvedMovies.count { copies -> copies.any { it.id in m.selected } }
                    Dialog(onDismissRequest = { confirmRemove = false }) {
                        Column(Modifier.clip(RoundedCornerShape(Radius.md)).background(C.panel).padding(Space.md),
                            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                            Text("Remove $movies movie${if (movies == 1) "" else "s"} from the shelves?",
                                color = C.text, fontSize = Type.title, fontWeight = FontWeight.Bold)
                            Text("They come off the TV and are marked Bad, so they won't come back in review. " +
                                "Match, cover and notes are kept, and Undo puts them back.",
                                color = C.muted, fontSize = Type.body)
                            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                                VfButton("Keep them", onClick = { confirmRemove = false },
                                    modifier = Modifier.weight(1f).height(52.dp),
                                    container = C.panel2, content = C.text)
                                VfButton("Remove", onClick = {
                                        confirmRemove = false
                                        val n = m.removeSelectedFromShelves()
                                        if (n > 0) m.showToast("Removed $movies from shelves — marked Bad", durationMs = 6000)
                                    }, modifier = Modifier.weight(1f).height(52.dp),
                                    container = C.bad, content = C.onBad)
                            }
                        }
                    }
                }
                if (m.selectMode || m.selected.isNotEmpty()) {
                    Column(Modifier.fillMaxWidth().background(C.panel)
                        .padding(horizontal = Space.sm, vertical = Space.xs),
                        verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (m.selected.isEmpty()) "Tap movies to select"
                                 else if (onShelves) "${shelvedMovies.count { c -> c.any { it.id in m.selected } }} movies selected"
                                 else "${m.selected.size} selected",
                                color = C.text, fontSize = Type.body, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { m.selectAll(shownList.map { it.id }) },
                                modifier = Modifier.height(Touch.min)) { Text("All shown") }
                            TextButton(onClick = { m.exitSelectMode() },
                                modifier = Modifier.height(Touch.min)) { Text("Done") }
                        }
                        if (onShelves) {
                            VfButton("Remove from shelves", onClick = { confirmRemove = true },
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                container = C.bad, content = C.onBad, enabled = m.selected.isNotEmpty())
                            Text("Off the TV and marked Bad — won't come back in review.",
                                color = C.muted, fontSize = Type.bodySmall)
                        } else Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                            VfButton("Bad", onClick = {
                                    val n = m.markSelectedBad(emptyList())
                                    if (n > 0) m.showToast("Marked $n bad", durationMs = 5000)
                                },
                                modifier = Modifier.weight(1f).height(52.dp),
                                container = C.bad, content = C.onBad, enabled = m.selected.isNotEmpty())
                            VfButton("Good", onClick = {
                                    val n = m.markSelectedGood()
                                    if (n > 0) m.showToast("Approved $n", durationMs = 5000)
                                }, modifier = Modifier.weight(1f).height(52.dp),
                                container = C.good, content = C.onGood, enabled = m.selected.isNotEmpty())
                        }
                    }
                } else {
                    val first = if (onShelves) null else shownList.firstOrNull { m.decisionFor(it)?.status == null }
                    if (first != null) VfButton(if (m.pile == Pile.READY) "Start stamping" else "Start reviewing",
                        onClick = { m.open(Screen.Review(first.id)) },
                        modifier = Modifier.fillMaxWidth().padding(Space.md).height(52.dp))
                }
            }
        }

    }
}

/**
 * One shelved movie: poster first (what Brian sees on TV), title/year,
 * shelf and copy count. Tap opens it to edit; long-press or Select ticks
 * every shelved copy; Remove pulls the whole movie off the shelves.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelvedRow(m: AppModel, copies: List<FileItem>, onRemove: () -> Unit) {
    val f = copies.first()
    val movie = m.movieFor(f).first
    val selecting = m.selectMode || m.selected.isNotEmpty()
    val isSelected = copies.any { it.id in m.selected }
    fun toggle() {
        if (isSelected) copies.forEach { if (it.id in m.selected) m.toggleSelected(it.id) }
        else copies.forEach { if (it.id !in m.selected) m.toggleSelected(it.id) }
    }
    val key = movie?.tmdbId?.takeIf { it > 0 }?.let { "tmdb:$it" } ?: "title:${f.titleId}"
    val poster = m.boxArt.posterPicks[key]?.let { if (it.startsWith("https://")) it else "https://image.tmdb.org/t/p/w185$it" }
        ?: movie?.imdbId?.let { "https://btttr.cc/poster-n/imdb/poster-default/$it.jpg?tag=none" }
        ?: movie?.poster
    Row(Modifier.fillMaxWidth()
        .background(if (isSelected) C.panel2 else Color.Transparent)
        .combinedClickable(
            onClick = { if (selecting) toggle() else m.open(Screen.Review(f.id)) },
            onLongClick = { m.enterSelectMode(); if (!isSelected) toggle() },
        )
        .padding(horizontal = Space.md, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (selecting) {
            Box(Modifier.size(24.dp).clip(RoundedCornerShape(Radius.md))
                .background(if (isSelected) C.gold else Color.Transparent)
                .border(2.dp, if (isSelected) C.gold else C.muted, RoundedCornerShape(Radius.md)),
                contentAlignment = Alignment.Center) {
                if (isSelected) Text("✓", color = C.onGold, fontSize = Type.body, fontWeight = FontWeight.Bold)
            }
        }
        Box(Modifier.size(width = 48.dp, height = 72.dp).clip(RoundedCornerShape(Radius.sm)).background(C.panel2),
            contentAlignment = Alignment.Center) {
            if (poster != null) CoverImage(poster, Modifier.fillMaxSize())
            else Text("No\npicture", color = C.muted, fontSize = Type.bodySmall)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            Text(movie?.let { it.title + (it.year?.let { y -> " ($y)" } ?: "") } ?: f.titleName.ifBlank { f.name },
                color = C.text, fontSize = Type.body, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            val shelf = m.boxArt.shelfMoves[key] ?: m.genresFor(f).firstOrNull()
            Text(listOfNotNull(shelf, "${copies.size} cop${if (copies.size == 1) "y" else "ies"}",
                mins(f.durationSec)).joinToString(" · "),
                color = C.muted, fontSize = Type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!selecting) TextButton(onClick = {
                m.enterSelectMode(); if (!isSelected) toggle(); onRemove()
            }, modifier = Modifier.height(Touch.min)) {
            Text("Remove", color = C.bad, fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(m: AppModel, f: FileItem) {
    val d = m.decisionFor(f)
    val sound = m.soundFor(f)
    val selecting = m.selectMode || m.selected.isNotEmpty()
    val isSelected = f.id in m.selected
    Row(Modifier.fillMaxWidth()
        .background(if (isSelected) C.panel2 else Color.Transparent)
        .combinedClickable(
            onClick = { if (selecting) m.toggleSelected(f.id) else m.open(Screen.Review(f.id)) },
            onLongClick = { m.enterSelectMode(); m.toggleSelected(f.id) },
        )
        .padding(horizontal = Space.md, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (selecting) {
            Box(Modifier.size(24.dp).clip(RoundedCornerShape(Radius.md))
                .background(if (isSelected) C.gold else Color.Transparent)
                .border(2.dp, if (isSelected) C.gold else C.muted, RoundedCornerShape(Radius.md)),
                contentAlignment = Alignment.Center) {
                if (isSelected) Text("✓", color = C.onGold, fontSize = Type.body, fontWeight = FontWeight.Bold)
            }
        }
        Box(Modifier.size(width = 60.dp, height = 42.dp).clip(RoundedCornerShape(Radius.sm)).background(C.panel2), contentAlignment = Alignment.Center) {
            Text(mins(f.durationSec), color = C.muted, fontSize = Type.bodySmall)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            // The movie the bot matched, not the raw file name ("13050V2.iso").
            val matched = m.movieFor(f).first
            val shown = matched?.let { it.title + (it.year?.let { y -> " ($y)" } ?: "") }
                ?: f.titleName.ifBlank { f.name }
            Text(shown, color = C.text, fontSize = Type.body, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (shown != f.name) Text(f.name, color = C.muted, fontSize = Type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalAlignment = Alignment.CenterVertically) {
                // The tape label carries the real format ("2000 DVD · Full screen"),
                // so use its head instead of always writing VHS.
                val tapeTag = f.tapeName?.substringBefore(" · ") ?: f.releaseYear?.let { "$it VHS" }
                tapeTag?.let { Tag(it, C.blueBg, C.blue) }
                // The shelf the movie sits on: tap it to move the movie to another shelf.
                val movieKey = m.movieFor(f).first?.tmdbId?.let { "tmdb:$it" } ?: "title:${f.titleId}"
                val movedShelf = m.boxArt.shelfMoves[movieKey]
                var showShelfPicker by remember { mutableStateOf(false) }
                // The shelf is tappable, so it is a full-size chip, not a small tag.
                if (movedShelf != null) {
                    Chip("Your shelf: $movedShelf", true, { showShelfPicker = true },
                        selectedColor = C.blueBg, selectedText = C.blue, enabled = !selecting)
                } else m.genresFor(f).firstOrNull()?.let { genre ->
                    Chip(genre, false, { showShelfPicker = true }, enabled = !selecting)
                }
                if (showShelfPicker) ShelfPicker(m, movieKey, movedShelf) { showShelfPicker = false }
                soundLabel(sound?.verdict)?.takeIf { sound?.verdict in SOUND_PROBLEMS }?.let { Tag(it, C.warnBg, C.warn) }
                when (d?.status) {
                    "good" -> Tag("Good", C.goodBg, C.goodText)
                    "bad" -> Tag("Bad", C.badBg, C.badText)
                }
                if (d?.status == null && m.claudeFor(f) != null) Tag("Muse check", C.panel2, C.good)
                if (d?.status == null) m.robotFor(f)?.let { g ->
                    when (g.verdict) {
                        "good" -> Tag("Bot sure", C.panel2, C.good)
                        "bad" -> Tag("Bot: " + (g.reason ?: "bad"), C.panel2, C.bad)
                        // Held-sure files (the bot matched them, they just wait for
                        // Brian's check) say so instead of looking unsure.
                        else -> if (g.why.any { it.contains("the bot is sure about this one") }) Tag("Bot sure — waiting", C.panel2, C.good)
                        else Tag("Bot not sure", C.panel2, C.warn)
                    }
                }
            }
        }
    }
}

/** Move this movie to another shelf. "Bot's shelf" clears the move. */
@Composable
fun ShelfPicker(m: AppModel, key: String, current: String?, onDone: () -> Unit) {
    Dialog(onDismissRequest = onDone) {
        Column(Modifier.clip(RoundedCornerShape(Radius.md)).background(C.panel).padding(Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            Text("Move to another shelf", color = C.text, fontSize = Type.bodyLarge, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = Space.xxs))
            LazyColumn(Modifier.height(340.dp)) {
                item {
                    VfLinkButton("Bot's shelf", onClick = { m.boxArt.setShelf(key, null); m.showToast("Back on the bot's shelf"); onDone() },
                        modifier = Modifier.fillMaxWidth(), color = if (current == null) C.gold else C.text, alignStart = true)
                }
                items(SHELVES) { shelf ->
                    VfLinkButton(shelf, onClick = { m.boxArt.setShelf(key, shelf); m.showToast("Moved to $shelf"); onDone() },
                        modifier = Modifier.fillMaxWidth(), color = if (current == shelf) C.gold else C.text, alignStart = true)
                }
            }
            TextButton(onClick = onDone, modifier = Modifier.align(Alignment.End).height(Touch.min)) { Text("Cancel", color = C.muted) }
        }
    }
}
