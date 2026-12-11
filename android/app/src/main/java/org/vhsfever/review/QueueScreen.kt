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

@Composable
fun QueueScreen(m: AppModel) {
    // Shelf moves for the tags below; the full box art load waits until the box art screen opens.
    LaunchedEffect(Unit) { m.boxArt.loadShelfMoves(); if (!m.boxArt.loaded) m.boxArt.load() }
    val list = remember(m.files, m.decisions, m.audio, m.mode, m.pile, m.search, m.englishOnly, m.foreign, m.robot, m.curtainOpen, m.soBad, m.boxArt.titles, m.boxArt.posterPicks) {
        val base = m.pile?.let { m.pileList(it) } ?: m.queue()
        val q = m.search.trim().lowercase()
        if (m.pile == null || q.isEmpty()) base else base.filter {
            it.name.lowercase().contains(q) || it.titleName.lowercase().contains(q) || it.archiveItem.lowercase().contains(q) }
    }
    val counts = remember(m.files, m.decisions, m.robot, m.englishOnly, m.foreign, m.curtainOpen, m.soBad) { QueueMode.entries.associateWith { m.count(it) } }
    var libFilter by remember { mutableStateOf<String?>("good") }
    var shelfFilter by remember { mutableStateOf<String?>(null) }
    val shownList = remember(list, libFilter, shelfFilter, m.showLibrary, m.decisions, m.boxArt.shelfMoves) {
        list.filter { f ->
            (!m.showLibrary || libFilter == null || m.decisionFor(f)?.status == libFilter) &&
            (shelfFilter == null || run {
                val key = m.movieFor(f).first?.tmdbId?.let { "tmdb:$it" } ?: "title:${f.titleId}"
                (m.boxArt.shelfMoves[key] ?: m.genresFor(f).firstOrNull()) == shelfFilter
            })
        }
    }
    val (good, bad, total) = remember(m.files, m.decisions, m.audio, m.englishOnly, m.foreign, m.mode, m.curtainOpen) { m.progress() }
    Column(Modifier.fillMaxSize()) {
        ListStatusBar(m)
        Column(Modifier.padding(horizontal = Space.md, vertical = Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("VHS", color = C.onGold, fontWeight = FontWeight.Bold, fontSize = Type.body,
                    modifier = Modifier.clip(RoundedCornerShape(Radius.xs)).background(C.gold).padding(horizontal = Space.xs, vertical = Space.xxs))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (m.showLibrary) "Library" else "Tonight's pile", color = C.text, fontSize = Type.titleLarge, fontWeight = FontWeight.Bold)
                    m.listInfo?.let { Text(it, color = C.muted, fontSize = Type.bodySmall) }
                }
                IconButton(onClick = { m.open(Screen.BoxArt) }) { Icon(Icons.Filled.PhotoLibrary, "Box art", tint = C.text) }
                IconButton(onClick = { m.open(Screen.Settings) }) { Icon(Icons.Filled.Settings, "Settings", tint = C.text) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                Chip("Tonight's pile", !m.showLibrary && m.pile == null, { m.showLibrary = false; m.pile = null })
                Chip("Library", m.showLibrary, { m.showLibrary = true; m.pile = null; if (m.mode !in listOf(QueueMode.DONE, QueueMode.ALL)) m.mode = QueueMode.DONE })
            }
            if (!m.showLibrary && m.pile == null) {
                if (m.sessionGood + m.sessionBad > 0) Text(
                    "Session: ${m.sessionGood} approved · ${m.sessionBad} rejected" +
                        if (m.sessionGood > 0) " — approved will shelf on the TV" else "",
                    color = C.good, fontSize = Type.body, fontWeight = FontWeight.SemiBold)
                val pileCounts = remember(m.files, m.decisions, m.robot, m.boxArt.titles, m.boxArt.posterPicks) {
                    Pile.entries.associateWith { m.pileCount(it) } }
                Pile.entries.forEach { p ->
                    val n = pileCounts[p] ?: 0
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.lg)).background(C.panel)
                        .border(1.dp, C.line, RoundedCornerShape(Radius.lg))
                        .clickable(enabled = n > 0) { m.pile = p }
                        .padding(horizontal = Space.md, vertical = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.label, color = C.text, fontSize = Type.bodyLarge, fontWeight = FontWeight.Bold)
                            Text(p.sub, color = C.muted, fontSize = Type.bodySmall)
                        }
                        Text("%,d".format(n), color = when (p) {
                            Pile.READY -> C.good; Pile.CHECK, Pile.NOMATCH -> C.warn
                            Pile.NOCOVER -> C.blue; Pile.REVIEW -> C.bad },
                            fontSize = Type.titleLarge, fontWeight = FontWeight.Bold)
                    }
                }
                VfButton("Start reviewing →", onClick = { m.startReviewing()?.let { m.open(Screen.Review(it.id)) } },
                    modifier = Modifier.fillMaxWidth().height(54.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    listOf(QueueMode.CLAUDE, QueueMode.SOBAD).forEach { q ->
                        Chip("${q.label} · ${counts[q] ?: 0}", false, { m.mode = q; m.showLibrary = true }) }
                    if (m.curtainOpen) Chip("${QueueMode.CURTAIN.label} · ${counts[QueueMode.CURTAIN] ?: 0}", false,
                        { m.mode = QueueMode.CURTAIN; m.showLibrary = true }, C.curtain, Color.White)
                    Chip("English only", m.englishOnly, { m.changeEnglishOnly(!m.englishOnly) }, C.good)
                }
                Text("${good} good · ${bad} bad · ${m.syncStatus}", color = C.muted, fontSize = Type.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                if (m.pile != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Chip("‹ All piles", false, { m.pile = null })
                    Text(m.pile!!.label + " · ${list.size}", color = C.text, fontSize = Type.bodyLarge, fontWeight = FontWeight.Bold)
                }
                OutlinedTextField(value = m.search, onValueChange = { m.search = it }, singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, null, tint = C.muted) },
                    placeholder = { Text(if (m.showLibrary) "Search approved, bad, everything" else "Search this pile") },
                    colors = fieldColors(), shape = RoundedCornerShape(Radius.md), modifier = Modifier.fillMaxWidth())
                if (m.showLibrary) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Chip("Approved", m.mode == QueueMode.DONE && libFilter == "good", { m.mode = QueueMode.DONE; libFilter = "good" })
                    Chip("Bad", m.mode == QueueMode.DONE && libFilter == "bad", { m.mode = QueueMode.DONE; libFilter = "bad" })
                    Chip("All", m.mode == QueueMode.ALL, { m.mode = QueueMode.ALL; libFilter = null })
                    listOf(QueueMode.CLAUDE, QueueMode.SOBAD).forEach { q ->
                        Chip("${q.label} · ${counts[q] ?: 0}", m.mode == q, { m.mode = q; libFilter = null }) }
                    if (m.curtainOpen) Chip(QueueMode.CURTAIN.label, m.mode == QueueMode.CURTAIN,
                        { m.mode = QueueMode.CURTAIN; libFilter = null }, C.curtain, Color.White)
                }
                if (m.showLibrary) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Chip("Any shelf", shelfFilter == null, { shelfFilter = null })
                    SHELVES.forEach { sh -> Chip(sh, shelfFilter == sh, { shelfFilter = if (shelfFilter == sh) null else sh }) }
                }
            }
        }
        if (m.loadStatus.isNotEmpty() && (m.showLibrary || m.pile != null)) Text(m.loadStatus, color = C.muted, fontSize = Type.body, modifier = Modifier.padding(Space.md))
        val rows = remember(shownList) { val list = shownList
            val n = list.groupingBy { it.titleId }.eachCount()
            val out = ArrayList<Any>(list.size + n.size)
            var last = ""
            for (f in list) {
                if (f.titleId != last) { out.add(Header(f.titleId, f.titleName, n[f.titleId] ?: 0)); last = f.titleId }
                out.add(f)
            }
            out
        }
        if (!m.firstSyncDone && m.files.isNotEmpty()) {
            // Don't show anything to review until saved reviews are loaded, or reviewed files look new again.
            LoadingState("Loading your saved reviews…", Modifier.weight(1f).fillMaxWidth())
        } else {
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
        if (!m.showLibrary && m.pile == null) Spacer(Modifier.weight(1f)) else LazyColumn(Modifier.weight(1f), state = m.queueListState) {
            items(rows, key = { r -> if (r is FileItem) r.id else "h:" + (r as Header).id }) { r ->
                if (r is FileItem) FileRow(m, r) else {
                    val h = r as Header
                    Text("${h.title} · ${h.count} file${if (h.count == 1) "" else "s"}".uppercase(), color = C.muted, fontSize = Type.bodySmall, letterSpacing = 1.2.sp,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = Space.md, top = Space.md, bottom = Space.xs))
                }
            }
            if (list.isEmpty() && m.files.isNotEmpty()) item { EmptyState(if (m.search.isNotBlank()) "Nothing matches \"${m.search}\". Try fewer words." else "Nothing here — this pile is done. Nice work.", Modifier.fillMaxWidth()) }
        }
        var confirmGood by remember { mutableStateOf(false) }
        var badReasons by remember { mutableStateOf<Set<String>?>(null) }
        LaunchedEffect(m.mode) { m.clearSelection() }
        if (m.selected.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().background(C.panel).padding(horizontal = Space.sm, vertical = Space.xs),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text("${m.selected.size} selected", color = C.text, fontSize = Type.body, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { m.selectAll(list.map { it.id }) }, modifier = Modifier.height(Touch.min)) { Text("All shown") }
                Spacer(Modifier.weight(1f))
                VfButton("Good", onClick = { confirmGood = true }, container = C.good, content = C.onGood)
                VfButton("Bad", onClick = { badReasons = emptySet() }, container = C.bad, content = C.onBad)
                TextButton(onClick = { m.clearSelection() }, modifier = Modifier.height(Touch.min)) { Text("Clear") }
            }
        } else {
            val first = if (m.showLibrary || m.pile != null) list.firstOrNull { m.decisionFor(it)?.status == null } else null
            if (first != null) VfButton("Start reviewing", onClick = { m.open(Screen.Review(first.id)) },
                modifier = Modifier.fillMaxWidth().padding(Space.md).height(52.dp))
        }
        if (confirmGood) {
            Dialog(onDismissRequest = { confirmGood = false }) {
                Column(Modifier.clip(RoundedCornerShape(Radius.md)).background(C.panel).padding(Space.md),
                    verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text("Mark ${m.selected.size} file${if (m.selected.size == 1) "" else "s"} good?", color = C.text,
                        fontSize = Type.bodyLarge, fontWeight = FontWeight.SemiBold)
                    Text("They go on the TV shelves with the match shown for each.", color = C.muted, fontSize = Type.body)
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { confirmGood = false }, modifier = Modifier.height(Touch.min)) { Text("Cancel") }
                        VfButton("Mark good", onClick = { val n = m.selected.size; confirmGood = false; m.markSelectedGood(); m.showToast("Approved $n") },
                            container = C.good, content = C.onGood)
                    }
                }
            }
        }
        badReasons?.let { chosen ->
            Dialog(onDismissRequest = { badReasons = null }) {
                Column(Modifier.clip(RoundedCornerShape(Radius.md)).background(C.panel).padding(Space.md),
                    verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text("Mark ${m.selected.size} file${if (m.selected.size == 1) "" else "s"} bad", color = C.text,
                        fontSize = Type.bodyLarge, fontWeight = FontWeight.SemiBold)
                    Text("Why? Pick any that fit, or none.", color = C.muted, fontSize = Type.body)
                    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        BAD_REASONS.chunked(3).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                                row.forEach { reason ->
                                    Chip(reason, reason in chosen, {
                                        badReasons = if (reason in chosen) chosen - reason else chosen + reason
                                    })
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { badReasons = null }, modifier = Modifier.height(Touch.min)) { Text("Cancel") }
                        VfButton("Mark bad", onClick = { val r = chosen.toList(); val n = m.selected.size; badReasons = null; m.markSelectedBad(r); m.showToast("Marked $n bad") },
                            container = C.bad, content = C.onBad)
                    }
                }
            }
        }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(m: AppModel, f: FileItem) {
    val d = m.decisionFor(f)
    val sound = m.soundFor(f)
    val selecting = m.selected.isNotEmpty()
    val isSelected = f.id in m.selected
    Row(Modifier.fillMaxWidth()
        .background(if (isSelected) C.panel2 else Color.Transparent)
        .combinedClickable(
            onClick = { if (selecting) m.toggleSelected(f.id) else m.open(Screen.Review(f.id)) },
            onLongClick = { m.toggleSelected(f.id) },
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
