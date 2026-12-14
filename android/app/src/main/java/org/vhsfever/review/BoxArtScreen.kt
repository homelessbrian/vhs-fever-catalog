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
import androidx.compose.foundation.layout.heightIn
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
    VfHeader(title, sub = sub, onBack = onBack, action = action)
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
        Column(Modifier.padding(horizontal = Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            OutlinedTextField(value = b.search, onValueChange = { b.search = it }, singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, null, tint = C.muted) }, placeholder = { Text("Search movies") },
                colors = fieldColors(), shape = RoundedCornerShape(Radius.md), modifier = Modifier.fillMaxWidth())
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                ArtFilter.entries.forEach { f -> Chip("${f.label} · ${b.count(f)}", b.filter == f, { b.filter = f }) }
            }
            if (b.status.isNotEmpty()) Text(b.status, color = C.muted, fontSize = Type.body)
            when (b.filter) {
                ArtFilter.REVIEW -> "The bot found boxes for these but isn't sure which is right."
                ArtFilter.ON_TV -> "These already show a real box on the TV. Tap one to see other versions the bot found, or search for a better one."
                ArtFilter.NONE -> "Nothing found yet. These show the TMDB poster on a VHS sleeve. The bot looks again every two weeks."
                else -> null
            }?.let { Text(it, color = C.muted, fontSize = Type.bodySmall) }
        }
        if (!b.loaded) LoadingState("Loading box art…", Modifier.fillMaxSize())
        else if (list.isEmpty()) EmptyState(
            if (b.search.isNotBlank()) "No movies match \"${b.search}\". Try fewer words."
            else "Nothing in this pile. Try another filter above.", Modifier.fillMaxSize()) else LazyColumn(Modifier.fillMaxSize().padding(top = Space.xs)) {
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
    Row(Modifier.fillMaxWidth().clickable { m.open(Screen.BoxArtPick(t.key)) }.padding(horizontal = Space.md, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        Box(Modifier.size(46.dp, 72.dp).clip(RoundedCornerShape(Radius.xs)).background(C.panel2), contentAlignment = Alignment.Center) {
            when {
                posterUrl != null -> CoverImage(posterUrl, Modifier.fillMaxSize())
                shown != null -> CoverImage(shown.thumb, Modifier.fillMaxSize(),
                    alignment = frontSide(shown, b.isFlipped(t.key, shown)))
                else -> Text("TMDB", color = C.muted, fontSize = Type.bodySmall)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(t.name, color = C.text, fontSize = Type.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs), modifier = Modifier.padding(top = Space.xxs)) {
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

/** Pick the cover: every choice on one scroll, artwork first — no tabs to hunt through. */
@Composable
fun BoxArtPickScreen(m: AppModel, key: String, disc: Boolean = false) {
    val b = m.boxArt
    val t = b.titles.firstOrNull { it.key == key } ?: run { LaunchedEffect(key) { m.back() }; return }
    val picked = b.picks[key]
    val onTv = b.onTv[key]
    var big by remember { mutableStateOf<ArtCandidate?>(null) }
    var bigPoster by remember { mutableStateOf<Tmdb.Poster?>(null) }
    var query by remember(key) { mutableStateOf(t.name) }
    LaunchedEffect(key) { b.clearSearchFor(key); b.loadInfo(t); b.loadPosters(t) }
    val listed = b.candidatesOf(t)
    val uri = LocalUriHandler.current
    val showsPoster = disc || picked == "none" || b.shown(t) == null
    val mine = b.posterPicks[key]
    val tmdbPosters = b.tmdbPosters[key].orEmpty()
    val imdb = b.info[key]?.imdbId
    val altPosters = listOfNotNull(
        imdb?.let { "btttr.cc clean" to "https://btttr.cc/poster-n/imdb/poster-default/$it.jpg?tag=none" },
        imdb?.let { "Metahub" to "https://images.metahub.space/poster/medium/$it/img" },
    )
    Column(Modifier.fillMaxSize()) {
        TopBar(t.name, listOfNotNull(t.year, if (listed.size == 1) "1 version" else "${listed.size} versions").joinToString(" · "), { m.back() })
        if (b.status.isNotEmpty()) Text(b.status, color = C.muted, fontSize = Type.bodySmall, modifier = Modifier.padding(horizontal = Space.md))
        // 6 columns: posters take 2 (three across), VHS boxes take 3 (two across), headings all 6.
        LazyVerticalGrid(GridCells.Fixed(6), Modifier.fillMaxSize().padding(horizontal = Space.sm),
            horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            // what's showing now, compact, with the lineup editor right beside it
            item(span = { GridItemSpan(6) }) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).background(C.panel).padding(Space.xs),
                    horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp, 66.dp).clip(RoundedCornerShape(Radius.sm)).background(C.panel2), contentAlignment = Alignment.Center) {
                        val shown = b.shown(t)
                        when {
                            !showsPoster && shown != null -> CoverImage(shown.thumb, Modifier.fillMaxSize(), alignment = frontSide(shown, b.isFlipped(key, shown)))
                            b.info[key]?.poster != null -> CoverImage(b.info[key]!!.poster!!, Modifier.fillMaxSize())
                            else -> Text("No\ncover", color = C.muted, fontSize = Type.bodySmall)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                        Text(when {
                            disc -> "Disc — poster cover, no VHS sleeve"
                            picked == "none" -> "Showing the poster on a VHS sleeve"
                            picked != null -> "Showing your pick"
                            onTv != null -> "Showing the box on the TV now"
                            listed.isEmpty() -> "No VHS covers found — showing the poster"
                            t.sure -> "Best pick is highlighted"
                            else -> "The bot isn't sure — tap the right box"
                        }, color = C.text, fontSize = Type.body, fontWeight = FontWeight.SemiBold)
                        Text("Tap any cover below to use it. Tap a picture to see it bigger.",
                            color = C.muted, fontSize = Type.bodySmall)
                    }
                    if (!disc && b.shown(t) != null && picked != "none")
                        TextButton(modifier = Modifier.height(Touch.min), onClick = { m.open(Screen.BoxAlign(key)) }) {
                            Text("Edit\nlineup", color = C.gold, fontSize = Type.bodySmall)
                        }
                }
            }
            if (!disc) {
                item(span = { GridItemSpan(6) }) { SectionLabel("VHS covers") }
                if (listed.isEmpty()) item(span = { GridItemSpan(6) }) {
                    Text("No boxes found yet — pick a poster below, or search the Archive at the bottom.",
                        color = C.muted, fontSize = Type.bodySmall)
                }
                items(listed, key = { it.id }, span = { GridItemSpan(3) }) { c ->
                    val chosen = picked == c.id || (picked == null && onTv == c.id)
                    ArtCard(c, chosen = chosen || (t.botPick == c.id && t.sure), bot = t.botPick == c.id && t.sure, onTv = onTv == c.id, flipped = b.isFlipped(key, c),
                        isBack = b.backs[key]?.id == c.id, isSpine = b.spines[key]?.first?.id == c.id,
                        onPick = { if (!chosen) { b.pick(key, c.id, c.takeIf { it.source == "manual" }); m.showToast("Cover saved"); m.back() } }, onLook = { big = c },
                        onBack = if (chosen || c.kind == "wrap") null else ({ b.setBack(key, if (b.backs[key]?.id == c.id) null else c) }))
                }
                item(span = { GridItemSpan(3) }) {
                    val chosen = picked == "none"
                    Column(Modifier.clip(RoundedCornerShape(Radius.md)).background(C.panel)
                        .border(if (chosen) 3.dp else 1.dp, if (chosen) C.gold else C.line, RoundedCornerShape(Radius.md))
                        .clickable { b.pick(key, "none"); m.showToast("Poster saved"); m.back() }.padding(Space.xs)) {
                        Box(Modifier.fillMaxWidth().aspectRatio(0.62f).clip(RoundedCornerShape(Radius.sm)).background(C.panel2),
                            contentAlignment = Alignment.Center) { Text("Poster\non a VHS sleeve", color = C.muted, fontSize = Type.body) }
                        Text("No box: use the poster", color = C.text, fontSize = Type.body, modifier = Modifier.padding(top = Space.xs))
                    }
                }
                if (picked != null) item(span = { GridItemSpan(6) }) {
                    TextButton(modifier = Modifier.height(Touch.min), onClick = { b.pick(key, null); m.showToast("Bot will choose"); m.back() }) { Text("Let the bot choose again", color = C.gold) }
                }
                b.spines[key]?.let { (sp, _) ->
                    item(span = { GridItemSpan(6) }) {
                        TextButton(modifier = Modifier.height(Touch.min), onClick = { m.open(Screen.BoxSpine(key, sp.id)) }) { Text("Change where the spine is", color = C.gold) }
                    }
                }
            }
            item(span = { GridItemSpan(6) }) { Column {
                SectionLabel(if (disc) "Posters" else "Posters — for when there's no box")
                if (!showsPoster) Text("Only used if there's no real box, or you pick \"No box: use the poster\" above.",
                    color = C.muted, fontSize = Type.bodySmall)
                b.postersNote[key]?.takeIf { it.isNotEmpty() }?.let { Text(it, color = C.muted, fontSize = Type.bodySmall) }
            } }
            item(span = { GridItemSpan(2) }) {
                PosterTile(chosen = mine == null, label = "Usual poster",
                    onPick = { if (mine != null) { b.setPoster(key, null); m.showToast("Poster saved"); m.back() } }) {
                    Box(Modifier.fillMaxSize().background(C.panel2), contentAlignment = Alignment.Center) {
                        Text("Usual\nposter", color = C.muted, fontSize = Type.body)
                    }
                }
            }
            if (mine != null && tmdbPosters.none { it.path == mine } && !mine.startsWith("https://"))
                item(span = { GridItemSpan(2) }) {
                    PosterTile(chosen = true, onPick = {}, label = "TMDB") {
                        CoverImage("https://image.tmdb.org/t/p/w342$mine", Modifier.fillMaxSize())
                    }
                }
            items(altPosters, key = { it.second }, span = { GridItemSpan(2) }) { (label, url) ->
                PosterTile(chosen = mine == url, label = label,
                    onPick = { if (mine != url) { b.setPoster(key, url); m.showToast("Poster saved"); m.back() } }) {
                    CoverImage(url, Modifier.fillMaxSize())
                }
            }
            items(tmdbPosters, key = { it.path }, span = { GridItemSpan(2) }) { p ->
                PosterTile(chosen = mine == p.path, label = "TMDB",
                    onPick = { if (mine != p.path) { b.setPoster(key, p.path); m.showToast("Poster saved"); m.back() } },
                    tag = if (p.language == null) "NO WORDS" else null) {
                    CoverImage(p.thumb, Modifier.fillMaxSize().clickable { bigPoster = p })
                }
            }
            if (tmdbPosters.isNotEmpty()) item(span = { GridItemSpan(6) }) {
                Text("${tmdbPosters.size} posters on TMDB, plus other sources above", color = C.muted, fontSize = Type.bodySmall)
            }
            if (!disc) {
                item(span = { GridItemSpan(6) }) {
                    Column(Modifier.padding(top = Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        SectionLabel("Search the Archive yourself")
                        OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true,
                            placeholder = { Text("Words, or paste an Archive link") },
                            trailingIcon = { IconButton(onClick = { b.searchArchive(query, key) }, enabled = !b.searching) {
                                Icon(Icons.Filled.Search, "Search", tint = C.gold) } },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { b.searchArchive(query, key) }),
                            colors = fieldColors(), shape = RoundedCornerShape(Radius.md), modifier = Modifier.fillMaxWidth())
                        if (b.searchNote.isNotEmpty()) Text(b.searchNote, color = C.muted, fontSize = Type.bodySmall)
                        if (b.searchResults.isNotEmpty()) Text("Tap a picture to use it. A tall picture becomes the front; " +
                            "a wide scan of the whole sleeve gives the back and spine too.", color = C.muted, fontSize = Type.bodySmall)
                    }
                }
                items(b.searchResults.filter { r -> listed.none { it.id == r.id } }, key = { "s-" + it.id }, span = { GridItemSpan(3) }) { c ->
                    ArtCard(c, chosen = picked == c.id, bot = false, onTv = false, isBack = b.backs[key]?.id == c.id,
                        isSpine = b.spines[key]?.first?.id == c.id,
                        onPick = { b.pick(key, c.id, c); m.showToast("Cover saved"); m.back() }, onLook = { big = c },
                        onBack = { b.setBack(key, if (b.backs[key]?.id == c.id) null else c) })
                }
            }
            // the movie itself, compact, after the artwork it explains
            item(span = { GridItemSpan(6) }) { MovieContext(m, t) }
        }
    }
    bigPoster?.let { p ->
        Dialog(onDismissRequest = { bigPoster = null }) {
            Column(Modifier.clip(RoundedCornerShape(Radius.md)).background(C.panel).padding(Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                CoverImage(p.big, Modifier.fillMaxWidth().height(460.dp), ContentScale.Fit, small = false)
                Text(posterLabel(p), color = C.muted, fontSize = Type.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    if (b.posterPicks[key] == p.path) TextButton(modifier = Modifier.height(Touch.min), onClick = { b.setPoster(key, null); bigPoster = null; m.showToast("Poster saved"); m.back() }) {
                        Text("Go back to the usual poster", color = C.gold) }
                    else TextButton(modifier = Modifier.height(Touch.min), onClick = { b.setPoster(key, p.path); bigPoster = null; m.showToast("Poster saved"); m.back() }) { Text("Use this poster", color = C.gold) }
                    TextButton(modifier = Modifier.height(Touch.min), onClick = { bigPoster = null }) { Text("Close", color = C.muted) }
                }
            }
        }
    }
    big?.let { c ->
        // the front can't be its own back
        val isFront = picked == c.id || (picked == null && onTv == c.id)
        Dialog(onDismissRequest = { big = null }) {
            Column(Modifier.clip(RoundedCornerShape(Radius.md)).background(C.panel).padding(Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                CoverImage(c.url, Modifier.fillMaxWidth().height(460.dp), ContentScale.Fit, small = false)
                Text(c.label, color = C.text, fontSize = Type.body)
                Text(c.why.joinToString(" · "), color = C.muted, fontSize = Type.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    TextButton(modifier = Modifier.height(Touch.min), onClick = { b.pick(key, c.id, c.takeIf { it.source == "manual" }); big = null; m.open(Screen.BoxAlign(key)) }) { Text("Use as front", color = C.gold) }
                    if (isFront) TextButton(modifier = Modifier.height(Touch.min), onClick = { big = null; m.open(Screen.BoxAlign(key)) }) { Text("Edit lineup", color = C.gold) }
                    if (c.kind != "wrap" && !isFront) TextButton(modifier = Modifier.height(Touch.min), onClick = { b.setBack(key, c); big = null; m.showToast("Back saved") }) { Text("Use as back", color = C.gold) }
                    // mark the spine on this picture (a spine scanned attached to the front or the back)
                    if (c.kind != "wrap") TextButton(modifier = Modifier.height(Touch.min), onClick = { big = null; m.open(Screen.BoxSpine(key, c.id)) }) { Text("Use as spine", color = C.gold) }
                }
                // a whole wrap scanned the other way round (front on the left): swap the front and the back
                if (c.kind == "wrap") {
                    val flipped = b.isFlipped(key, c)
                    Text(if (flipped) "The TV uses the left half as the front." else "The TV uses the right half as the front.",
                        color = C.muted, fontSize = Type.bodySmall)
                    TextButton(modifier = Modifier.height(Touch.min), onClick = { b.flip(key, c); big = null; m.showToast("Cover flipped") }) {
                        Text(if (flipped) "Flip: use the right half as the front" else "Flip: use the left half as the front", color = C.gold)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    c.link?.let { l -> TextButton(modifier = Modifier.height(Touch.min), onClick = { uri.openUri(l) }) { Text("Open on Archive", color = C.blue) } }
                    TextButton(modifier = Modifier.height(Touch.min), onClick = { big = null }) { Text("Close", color = C.muted) }
                }
            }
        }
    }
}

@Composable
private fun PosterTile(chosen: Boolean, onPick: () -> Unit, tag: String? = null, label: String? = null, picture: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).background(C.panel)
        .border(if (chosen) 3.dp else 1.dp, if (chosen) C.gold else C.line, RoundedCornerShape(Radius.md))
        .clickable(onClick = onPick).padding(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(Radius.sm)).background(Color.Black)) {
            picture()
            tag?.let { Box(Modifier.padding(Space.xxs)) { Tag(it, C.panel2, C.muted) } }
        }
        Text(listOfNotNull(label, if (chosen) "using" else null).joinToString(" · ").ifEmpty { if (chosen) "Using this" else "Use this" },
            color = if (chosen) C.gold else C.text, fontSize = Type.label, maxLines = 1,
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
    Column(Modifier.clip(RoundedCornerShape(Radius.md)).background(C.panel)
        .border(if (chosen) 3.dp else 1.dp, if (chosen) C.gold else C.line, RoundedCornerShape(Radius.md))
        .clickable(onClick = onPick).padding(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.62f).clip(RoundedCornerShape(Radius.sm)).background(Color.Black)
            .clickable(onClick = onLook)) {
            // a full wrap shows its front half here; tap the picture to see all of it
            CoverImage(c.thumb, Modifier.fillMaxSize(), alignment = frontSide(c, flipped))
            Row(Modifier.padding(Space.xxs), horizontalArrangement = Arrangement.spacedBy(Space.xxs)) {
                if (bot) Tag("BOT", C.panel2, C.good)
                if (onTv) Tag("ON TV", C.blueBg, C.blue)
                if (isBack) Tag("BACK", C.warnBg, C.warn)
                if (isSpine) Tag("SPINE", C.warnBg, C.warn)
            }
        }
        Text(c.label, color = C.text, fontSize = Type.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.xxs)) {
            Tag(c.sourceName)
            Tag(when (c.kind) { "wrap" -> "Full wrap"; "front" -> if (c.hasBack) "Front + back" else "Front"; else -> "Picture" })
        }
        // a separate picture for the back (for fronts and backs scanned as two pictures)
        if (onBack != null) VfLinkButton(if (isBack) "Remove as back" else "Use as the back",
            onClick = onBack, alignStart = true)
        if (c.score > 0) Text("Match ${c.score}", color = if (c.score >= 70) C.good else C.muted, fontSize = Type.bodySmall)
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
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).background(C.panel).padding(Space.sm),
        verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Box(Modifier.size(48.dp, 72.dp).clip(RoundedCornerShape(Radius.sm)).background(C.panel2), contentAlignment = Alignment.Center) {
                if (info?.poster != null) CoverImage(info.poster, Modifier.fillMaxSize())
                else Text(if (t.tmdb == null) "No TMDB\nmatch" else "…", color = C.muted, fontSize = Type.bodySmall)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                Text(listOfNotNull(info?.title ?: t.name, (info?.year ?: t.year)?.let { "($it)" }).joinToString(" "),
                    color = C.text, fontSize = Type.bodyLarge, fontWeight = FontWeight.SemiBold)
                val facts = listOfNotNull(info?.runtime?.let { "$it min" }, info?.genres?.take(3)?.joinToString(", ")?.ifBlank { null })
                if (facts.isNotEmpty()) Text(facts.joinToString(" · "), color = C.muted, fontSize = Type.bodySmall)
                info?.director?.let { Text("Directed by $it", color = C.muted, fontSize = Type.bodySmall) }
                info?.cast?.takeIf { it.isNotEmpty() }?.let { Text(it.joinToString(", "), color = C.muted, fontSize = Type.bodySmall, maxLines = 2) }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    t.tmdb?.let { id -> VfLinkButton("TMDB", onClick = { uri.openUri("https://www.themoviedb.org/movie/$id") }, color = C.blue) }
                    info?.imdbId?.let { id -> VfLinkButton("IMDb", onClick = { uri.openUri("https://www.imdb.com/title/$id/") }, color = C.blue) }
                }
            }
        }
        info?.overview?.let {
            Text(it, color = C.text, fontSize = Type.body, maxLines = if (more) 20 else 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.heightIn(min = Touch.min).clickable { more = !more }.padding(vertical = Space.xs))
        }
        if (tapes.isNotEmpty() || shots.isNotEmpty()) {
            SectionLabel(if (tapes.size > 1) "Your tapes (${tapes.size})" else "Your tape")
            tapes.take(3).forEach { f ->
                Text(listOfNotNull(f.name, f.releaseYear, mins(f.durationSec)).joinToString(" · "), color = C.muted, fontSize = Type.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.heightIn(min = Touch.min)
                        .clickable { uri.openUri("https://archive.org/details/${f.archiveItem}") }
                        .padding(vertical = Space.xs))
            }
            if (shots.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                shots.take(3).forEach { p ->
                    coil.compose.AsyncImage(model = b.privateImage(ctx, p), contentDescription = "Screenshot from the tape",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.weight(1f).aspectRatio(4f / 3).clip(RoundedCornerShape(Radius.xs)).background(Color.Black))
                }
            }
        }
    }
}
