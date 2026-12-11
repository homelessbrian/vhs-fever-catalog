package org.vhsfever.review

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

@Composable
private fun TopBar(title: String, sub: String?, onBack: () -> Unit, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = C.text) }
        Column(Modifier.weight(1f)) {
            Text(title, color = C.text, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            sub?.let { Text(it, color = C.muted, fontSize = 12.sp) }
        }
        action?.invoke()
    }
}

/** Every shelf movie and its box, sorted into what needs a look. */
@Composable
fun BoxArtListScreen(m: AppModel) {
    val b = m.boxArt
    LaunchedEffect(Unit) { if (!b.loaded) b.load() }
    val list = remember(b.titles, b.picks, b.onTv, b.posterPicks, b.filter, b.search) { b.list() }
    // Each movie's usual TMDB poster, for rows whose cover is a poster, not a box.
    val defaultPosters = remember(m.files, m.decisions) {
        val out = HashMap<Int, String>()
        for (f in m.files) {
            val mv = m.decisions[f.id]?.movie ?: f.botMovie ?: f.guess ?: continue
            val p = mv.poster ?: continue
            if (mv.tmdbId !in out) out[mv.tmdbId] = p
        }
        out
    }
    Column(Modifier.fillMaxSize()) {
        TopBar("Box art", "Pick the box each movie shows on the TV", { m.back() }) {
            IconButton(onClick = { b.load() }) { Icon(Icons.Filled.Refresh, "Reload", tint = C.text) }
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(value = b.search, onValueChange = { b.search = it }, singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, null, tint = C.muted) }, placeholder = { Text("Search movies") },
                colors = fieldColors(), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ArtFilter.entries.forEach { f -> Chip("${f.label} · ${b.count(f)}", b.filter == f, { b.filter = f }) }
            }
            if (b.status.isNotEmpty()) Text(b.status, color = C.muted, fontSize = 13.sp)
            when (b.filter) {
                ArtFilter.REVIEW -> "The bot found boxes for these but isn't sure which is right."
                ArtFilter.ON_TV -> "These already show a real box on the TV. Tap one to see other versions the bot found, or search for a better one."
                ArtFilter.NONE -> "Nothing found yet. These show the TMDB poster on a VHS sleeve. The bot looks again every two weeks."
                else -> null
            }?.let { Text(it, color = C.muted, fontSize = 12.sp) }
        }
        if (!b.loaded) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                androidx.compose.material3.CircularProgressIndicator(color = C.gold)
                Text("Loading box art…", color = C.muted, fontSize = 14.sp)
            }
        } else if (list.isEmpty()) Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(if (b.search.isNotBlank()) "No movies match \"${b.search}\". Try fewer words."
                 else "Nothing in this pile. Try another filter above.",
                color = C.muted, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        } else LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
            items(list, key = { it.key }) { t -> ArtRow(m, t, t.tmdb?.let { defaultPosters[it] }) }
        }
    }
}

@Composable
private fun ArtRow(m: AppModel, t: ArtTitle, defaultPoster: String?) {
    val b = m.boxArt
    val shown = b.shown(t)
    // The icon is what the TV shows: Brian's pick first — a box, or the poster
    // he picked (his own TMDB poster, or the usual one when he chose "TMDB poster").
    fun pickUrl(v: String) = if (v.startsWith("https://")) v else "https://image.tmdb.org/t/p/w185$v"
    val posterUrl = when {
        b.picks[t.key] == "none" -> b.posterPicks[t.key]?.let { pickUrl(it) } ?: defaultPoster
        shown != null -> null
        b.posterPicks[t.key] != null -> pickUrl(b.posterPicks[t.key]!!)
        else -> defaultPoster
    }
    Row(Modifier.fillMaxWidth().clickable { m.open(Screen.BoxArtPick(t.key)) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(46.dp, 72.dp).clip(RoundedCornerShape(4.dp)).background(C.panel2), contentAlignment = Alignment.Center) {
            when {
                posterUrl != null -> CoverImage(posterUrl, Modifier.fillMaxSize())
                shown != null -> CoverImage(shown.thumb, Modifier.fillMaxSize(),
                    alignment = frontSide(shown, b.isFlipped(t.key, shown)))
                else -> Text("TMDB", color = C.muted, fontSize = 10.sp)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(t.name, color = C.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 3.dp)) {
                t.year?.let { Tag(it) }
                val n = b.candidatesOf(t).size
                Tag(if (n == 1) "1 version" else "$n versions")
                when (b.stateOf(t)) {
                    ArtFilter.MINE -> Tag(when {
                        b.picks[t.key] == "none" -> "You: TMDB poster"
                        b.posterPicks[t.key] != null -> "Your poster"
                        else -> "Your pick"
                    }, C.blueBg, C.blue)
                    ArtFilter.ON_TV -> Tag(b.whoChose(t) ?: "On TV", C.panel2, C.good)
                    ArtFilter.REVIEW -> Tag("Needs a look", C.warnBg, C.warn)
                    else -> {}
                }
            }
        }
    }
}

/** All the boxes found for one movie; tap one to show it on the TV. */
@Composable
fun BoxArtPickScreen(m: AppModel, key: String) {
    val b = m.boxArt
    val t = b.titles.firstOrNull { it.key == key } ?: run { LaunchedEffect(key) { m.back() }; return }
    val picked = b.picks[key]
    val onTv = b.onTv[key]
    var big by remember { mutableStateOf<ArtCandidate?>(null) }
    var bigPoster by remember { mutableStateOf<Tmdb.Poster?>(null) }
    var query by remember(key) { mutableStateOf(t.name) }
    var tab by remember(key) { mutableStateOf(0) }  // 0 = VHS covers, 1 = posters
    LaunchedEffect(key) { b.clearSearchFor(key); b.loadInfo(t); b.loadPosters(t) }
    val listed = b.candidatesOf(t)
    val uri = LocalUriHandler.current
    Column(Modifier.fillMaxSize()) {
        TopBar(t.name, listOfNotNull(t.year, if (listed.size == 1) "1 version" else "${listed.size} versions").joinToString(" · "), { m.back() })
        if (b.status.isNotEmpty()) Text(b.status, color = C.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp))
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf("VHS covers", "Posters").forEachIndexed { i, label ->
                val sel = tab == i
                val enabled = i == 1 || listed.isNotEmpty()
                Text(label, color = when { sel -> Color(0xFF1A1206); enabled -> C.text; else -> C.muted },
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp))
                        .background(if (sel) C.gold else C.panel2)
                        .clickable(enabled = enabled) { tab = i }
                        .padding(horizontal = 16.dp, vertical = 9.dp))
            }
            if (listed.isEmpty()) Text("No VHS covers found", color = C.muted, fontSize = 12.sp,
                modifier = Modifier.padding(top = 10.dp))
        }
        LazyVerticalGrid(GridCells.Fixed(2), Modifier.fillMaxSize().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // which movie and which tape this is, so the right version's box gets picked
            item(span = { GridItemSpan(2) }) { MovieContext(m, t) }
            item(span = { GridItemSpan(2) }) { Column {
                Text(when {
                    picked == "none" -> "Showing the TMDB poster. Tap a box to use it instead."
                    picked != null -> "Showing your pick. Tap another box to change it."
                    onTv != null -> "Showing the box on the TV now. Tap another to change it."
                    t.sure -> "The bot picked the box marked BOT. Tap any box to use it instead."
                    listed.isEmpty() -> "No boxes found yet — the TV shows the TMDB poster. Try searching below."
                    else -> "The bot isn't sure. Tap the right box — a full wrap gives the TV a real back and spine too."
                } + if (listed.any { it.kind != "wrap" }) " Two pictures? Tap the front, then “Use as the back” on the other. " +
                    "Spine on the front or back? Tap that picture, then “Use as spine”." else "", color = C.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
                // straighten up the box that's showing: spine lines and trimmed edges
                if (b.shown(t) != null && picked != "none") TextButton(onClick = { m.open(Screen.BoxAlign(key)) }) {
                    Text("Edit lineup — spine and edges", color = C.gold)
                }
                b.spines[key]?.let { (sp, _) ->
                    TextButton(onClick = { m.open(Screen.BoxSpine(key, sp.id)) }) { Text("Change where the spine is", color = C.gold) }
                }
            } }
            if (tab == 0) items(listed, key = { it.id }) { c ->
                val chosen = picked == c.id || (picked == null && onTv == c.id)
                ArtCard(c, chosen = chosen, bot = t.botPick == c.id && t.sure, onTv = onTv == c.id, flipped = b.isFlipped(key, c),
                    isBack = b.backs[key]?.id == c.id, isSpine = b.spines[key]?.first?.id == c.id,
                    onPick = { if (!chosen) { b.pick(key, c.id, c.takeIf { it.source == "manual" }); m.showToast("Cover saved"); m.back() } }, onLook = { big = c },
                    onBack = if (chosen || c.kind == "wrap") null else ({ b.setBack(key, if (b.backs[key]?.id == c.id) null else c) }))
            }
            if (tab == 0) item {
                // keep the poster instead of any box
                val chosen = picked == "none"
                Column(Modifier.clip(RoundedCornerShape(10.dp)).background(C.panel)
                    .border(if (chosen) 3.dp else 1.dp, if (chosen) C.gold else C.line, RoundedCornerShape(10.dp))
                    .clickable { b.pick(key, "none"); m.showToast("Poster saved"); m.back() }.padding(10.dp)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(0.62f).clip(RoundedCornerShape(6.dp)).background(C.panel2),
                        contentAlignment = Alignment.Center) { Text("Poster\non a VHS sleeve", color = C.muted, fontSize = 13.sp) }
                    Text("No box: use the poster", color = C.text, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                }
            }
            if (tab == 0 && picked != null) item(span = { GridItemSpan(2) }) {
                TextButton(onClick = { b.pick(key, null); m.showToast("Bot will choose"); m.back() }) { Text("Let the bot choose again", color = C.gold) }
            }
            // which TMDB poster goes on the VHS sleeve when there's no real box
            if (tab == 1) item(span = { GridItemSpan(2) }) {
                PosterPicker(m, t, showsPoster = picked == "none" || b.shown(t) == null,
                        onPicked = { m.showToast("Poster saved"); m.back() }) { big = null; bigPoster = it }
            }
            // look for a box yourself: any words, or paste an Archive link or item id
            if (tab == 0) item(span = { GridItemSpan(2) }) {
                Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("Search the Archive yourself")
                    OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
                        placeholder = { Text("Words, or paste an Archive link") },
                        trailingIcon = { IconButton(onClick = { b.searchArchive(query, key) }, enabled = !b.searching) {
                            Icon(Icons.Filled.Search, "Search", tint = C.gold) } },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { b.searchArchive(query, key) }),
                        colors = fieldColors(), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                    if (b.searchNote.isNotEmpty()) Text(b.searchNote, color = C.muted, fontSize = 12.sp)
                    if (b.searchResults.isNotEmpty()) Text("Tap a picture to use it. A tall picture becomes the front; " +
                        "a wide scan of the whole sleeve gives the back and spine too.", color = C.muted, fontSize = 12.sp)
                }
            }
            if (tab == 0) items(b.searchResults.filter { r -> listed.none { it.id == r.id } }, key = { "s-" + it.id }) { c ->
                ArtCard(c, chosen = picked == c.id, bot = false, onTv = false, isBack = b.backs[key]?.id == c.id,
                    isSpine = b.spines[key]?.first?.id == c.id,
                    onPick = { b.pick(key, c.id, c); m.showToast("Cover saved"); m.back() }, onLook = { big = c },
                    onBack = { b.setBack(key, if (b.backs[key]?.id == c.id) null else c) })
            }
        }
    }
    bigPoster?.let { p ->
        Dialog(onDismissRequest = { bigPoster = null }) {
            Column(Modifier.clip(RoundedCornerShape(12.dp)).background(C.panel).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CoverImage(p.big, Modifier.fillMaxWidth().height(460.dp), ContentScale.Fit, small = false)
                Text(posterLabel(p), color = C.muted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (b.posterPicks[key] == p.path) TextButton(onClick = { b.setPoster(key, null); bigPoster = null; m.showToast("Poster saved"); m.back() }) {
                        Text("Go back to the usual poster", color = C.gold) }
                    else TextButton(onClick = { b.setPoster(key, p.path); bigPoster = null; m.showToast("Poster saved"); m.back() }) { Text("Use this poster", color = C.gold) }
                    TextButton(onClick = { bigPoster = null }) { Text("Close", color = C.muted) }
                }
            }
        }
    }
    big?.let { c ->
        // the front can't be its own back
        val isFront = picked == c.id || (picked == null && onTv == c.id)
        Dialog(onDismissRequest = { big = null }) {
            Column(Modifier.clip(RoundedCornerShape(12.dp)).background(C.panel).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CoverImage(c.url, Modifier.fillMaxWidth().height(460.dp), ContentScale.Fit, small = false)
                Text(c.label, color = C.text, fontSize = 13.sp)
                Text(c.why.joinToString(" · "), color = C.muted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { b.pick(key, c.id, c.takeIf { it.source == "manual" }); big = null; m.open(Screen.BoxAlign(key)) }) { Text("Use as front", color = C.gold) }
                    if (isFront) TextButton(onClick = { big = null; m.open(Screen.BoxAlign(key)) }) { Text("Edit lineup", color = C.gold) }
                    if (c.kind != "wrap" && !isFront) TextButton(onClick = { b.setBack(key, c); big = null; m.showToast("Back saved") }) { Text("Use as back", color = C.gold) }
                    // mark the spine on this picture (a spine scanned attached to the front or the back)
                    if (c.kind != "wrap") TextButton(onClick = { big = null; m.open(Screen.BoxSpine(key, c.id)) }) { Text("Use as spine", color = C.gold) }
                }
                // a whole wrap scanned the other way round (front on the left): swap the front and the back
                if (c.kind == "wrap") {
                    val flipped = b.isFlipped(key, c)
                    Text(if (flipped) "The TV uses the left half as the front." else "The TV uses the right half as the front.",
                        color = C.muted, fontSize = 12.sp)
                    TextButton(onClick = { b.flip(key, c); big = null; m.showToast("Cover flipped") }) {
                        Text(if (flipped) "Flip: use the right half as the front" else "Flip: use the left half as the front", color = C.gold)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    c.link?.let { l -> TextButton(onClick = { uri.openUri(l) }) { Text("Open on Archive", color = C.blue) } }
                    TextButton(onClick = { big = null }) { Text("Close", color = C.muted) }
                }
            }
        }
    }
}

/** The movie's TMDB posters to choose from; the picked one goes on the VHS sleeve whenever there's no real box. */
@Composable
private fun PosterPicker(m: AppModel, t: ArtTitle, showsPoster: Boolean, onPicked: () -> Unit, onLook: (Tmdb.Poster) -> Unit) {
    val b = m.boxArt
    val list = b.tmdbPosters[t.key].orEmpty()
    val mine = b.posterPicks[t.key]
    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Posters")
        Text(if (showsPoster) "This movie shows a poster on a VHS sleeve. Tap one to use it; tap the picture to see it bigger."
            else "Only used if this movie has no real box (or you pick \"No box: use the poster\"). Tap one to use it.",
            color = C.muted, fontSize = 12.sp)
        b.postersNote[t.key]?.takeIf { it.isNotEmpty() }?.let { Text(it, color = C.muted, fontSize = 12.sp) }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // the poster the TV picks by itself: btttr.cc's, or TMDB's main one
            PosterTile(chosen = mine == null, onPick = { if (mine != null) { b.setPoster(t.key, null); onPicked() } }) {
                Box(Modifier.fillMaxSize().background(C.panel2), contentAlignment = Alignment.Center) {
                    Text("Usual\nposter", color = C.muted, fontSize = 13.sp)
                }
            }
            if (mine != null && list.none { it.path == mine } && !mine.startsWith("https://"))
                PosterTile(chosen = true, onPick = {}, label = "TMDB") {
                CoverImage("https://image.tmdb.org/t/p/w342$mine", Modifier.fillMaxSize())
            }
            // Other poster sources, by IMDb id / Archive item.
            val imdb = b.info[t.key]?.imdbId
            val alt = listOfNotNull(
                imdb?.let { "btttr.cc" to "https://btttr.cc/poster/imdb/poster-default/$it.jpg" },
                imdb?.let { "btttr.cc clean" to "https://btttr.cc/poster/imdb/poster-n/$it.jpg" },
                imdb?.let { "Metahub" to "https://images.metahub.space/poster/medium/$it/img" },
            )
            alt.forEach { (label, url) ->
                PosterTile(chosen = mine == url, label = label,
                    onPick = { if (mine != url) { b.setPoster(t.key, url); onPicked() } }) {
                    CoverImage(url, Modifier.fillMaxSize())
                }
            }
            list.forEach { p ->
                PosterTile(chosen = mine == p.path, label = "TMDB", onPick = { if (mine != p.path) { b.setPoster(t.key, p.path); onPicked() } },
                    tag = if (p.language == null) "NO WORDS" else null) {
                    CoverImage(p.thumb, Modifier.fillMaxSize().clickable { onLook(p) })
                }
            }
        }
        if (list.isNotEmpty()) Text("${list.size} posters on TMDB, plus other sources above", color = C.muted, fontSize = 11.sp)
    }
}

@Composable
private fun PosterTile(chosen: Boolean, onPick: () -> Unit, tag: String? = null, label: String? = null, picture: @Composable () -> Unit) {
    Column(Modifier.size(width = 112.dp, height = 196.dp).clip(RoundedCornerShape(10.dp)).background(C.panel)
        .border(if (chosen) 3.dp else 1.dp, if (chosen) C.gold else C.line, RoundedCornerShape(10.dp))
        .clickable(onClick = onPick).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)).background(Color.Black)) {
            picture()
            tag?.let { Box(Modifier.padding(4.dp)) { Tag(it, C.panel2, C.muted) } }
        }
        Text(listOfNotNull(label, if (chosen) "using" else null).joinToString(" · ").ifEmpty { if (chosen) "Using this" else "Use this" },
            color = if (chosen) C.gold else C.text, fontSize = 12.sp, maxLines = 1,
            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal)
    }
}

private fun posterLabel(p: Tmdb.Poster) = listOfNotNull(
    if (p.language == null) "No words" else "English",
    if (p.width > 0) "${p.width}×${p.height}" else null,
    if (p.votes > 0) "liked ${"%.1f".format(p.rating)} by ${p.votes}" else null,
).joinToString(" · ")

@Composable
private fun ArtCard(c: ArtCandidate, chosen: Boolean, bot: Boolean, onTv: Boolean, onPick: () -> Unit, onLook: () -> Unit,
                    isBack: Boolean = false, onBack: (() -> Unit)? = null, isSpine: Boolean = false, flipped: Boolean = false) {
    Column(Modifier.clip(RoundedCornerShape(10.dp)).background(C.panel)
        .border(if (chosen) 3.dp else 1.dp, if (chosen) C.gold else C.line, RoundedCornerShape(10.dp))
        .clickable(onClick = onPick).padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.62f).clip(RoundedCornerShape(6.dp)).background(Color.Black)
            .clickable(onClick = onLook)) {
            // a full wrap shows its front half here; tap the picture to see all of it
            CoverImage(c.thumb, Modifier.fillMaxSize(), alignment = frontSide(c, flipped))
            Row(Modifier.padding(5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (bot) Tag("BOT", C.panel2, C.good)
                if (onTv) Tag("ON TV", C.blueBg, C.blue)
                if (isBack) Tag("BACK", C.warnBg, C.warn)
                if (isSpine) Tag("SPINE", C.warnBg, C.warn)
            }
        }
        Text(c.label, color = C.text, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Tag(c.sourceName)
            Tag(when (c.kind) { "wrap" -> "Full wrap"; "front" -> if (c.hasBack) "Front + back" else "Front"; else -> "Picture" })
        }
        // a separate picture for the back (for fronts and backs scanned as two pictures)
        if (onBack != null) Text(if (isBack) "Remove as back" else "Use as the back", color = C.gold, fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable(onClick = onBack).padding(vertical = 4.dp))
        if (c.score > 0) Text("Match ${c.score}", color = if (c.score >= 70) C.good else C.muted, fontSize = 11.sp)
    }
}

/** Where a box's front is in its picture: the right half of a wrap, or the left half of one scanned the other way round. */
private fun frontSide(c: ArtCandidate, flipped: Boolean) =
    if (c.kind != "wrap") Alignment.Center else if (flipped) Alignment.CenterStart else Alignment.CenterEnd

/** The movie (TMDB) and its tape(s) on file, with screenshots from the tape. */
@Composable
private fun MovieContext(m: AppModel, t: ArtTitle) {
    val b = m.boxArt
    val info = b.info[t.key]
    val tapes = remember(t.key, m.files, m.decisions) { m.tapesFor(t.key) }
    val shots = b.shots[t.key].orEmpty()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val uri = LocalUriHandler.current
    var more by remember(t.key) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.panel).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(70.dp, 105.dp).clip(RoundedCornerShape(6.dp)).background(C.panel2), contentAlignment = Alignment.Center) {
                if (info?.poster != null) CoverImage(info.poster, Modifier.fillMaxSize())
                else Text(if (t.tmdb == null) "No TMDB\nmatch" else "…", color = C.muted, fontSize = 10.sp)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                SectionLabel("The movie")
                Text(listOfNotNull(info?.title ?: t.name, (info?.year ?: t.year)?.let { "($it)" }).joinToString(" "),
                    color = C.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                val facts = listOfNotNull(info?.runtime?.let { "$it min" }, info?.genres?.take(3)?.joinToString(", ")?.ifBlank { null })
                if (facts.isNotEmpty()) Text(facts.joinToString(" · "), color = C.muted, fontSize = 12.sp)
                info?.director?.let { Text("Directed by $it", color = C.muted, fontSize = 12.sp) }
                info?.cast?.takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(", "), color = C.muted, fontSize = 12.sp, maxLines = 2) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    t.tmdb?.let { id -> Text("TMDB", color = C.blue, fontSize = 12.sp,
                        modifier = Modifier.clickable { uri.openUri("https://www.themoviedb.org/movie/$id") }) }
                    info?.imdbId?.let { id -> Text("IMDb", color = C.blue, fontSize = 12.sp,
                        modifier = Modifier.clickable { uri.openUri("https://www.imdb.com/title/$id/") }) }
                }
            }
        }
        info?.overview?.let {
            Text(it, color = C.text, fontSize = 13.sp, maxLines = if (more) 20 else 3, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { more = !more })
        }
        if (tapes.isNotEmpty() || shots.isNotEmpty()) {
            SectionLabel(if (tapes.size > 1) "Your tapes (${tapes.size})" else "Your tape")
            tapes.take(3).forEach { f ->
                Text(listOfNotNull(f.name, f.releaseYear, mins(f.durationSec)).joinToString(" · "), color = C.muted, fontSize = 12.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { uri.openUri("https://archive.org/details/${f.archiveItem}") })
            }
            if (shots.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                shots.take(3).forEach { p ->
                    coil.compose.AsyncImage(model = b.privateImage(ctx, p), contentDescription = "Screenshot from the tape",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(1f).aspectRatio(4f / 3).clip(RoundedCornerShape(4.dp)).background(Color.Black))
                }
            }
        }
    }
}
