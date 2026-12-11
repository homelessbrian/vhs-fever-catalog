package org.vhsfever.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

fun tapeRelease(tape: Tape?): String? =
    if (tape == null) null else listOfNotNull(tape.releaseYear, tape.media).joinToString(" ").ifBlank { null }

/*
 * The tape page is the store itself: the store photo fills the screen, and the movie's trailer plays on the real
 * TV on the counter. The photo (2352×1008 units) is scaled a touch past the screen's height and lined up on
 * the right, so its TV sits right of middle. Where the TV's screen is, in mockup pixels:
 */
private const val DETAIL_PHOTO_SCALE = 720f / 1024f * 1.02f
private const val DETAIL_PHOTO_X = 1280f - 2448f * DETAIL_PHOTO_SCALE + 80f
private const val DETAIL_PHOTO_Y = -14f
private const val DETAIL_TV_X = DETAIL_PHOTO_X + 1559f * DETAIL_PHOTO_SCALE
private const val DETAIL_TV_Y = DETAIL_PHOTO_Y + 361f * DETAIL_PHOTO_SCALE
private const val DETAIL_TV_W = 451f * DETAIL_PHOTO_SCALE
private const val DETAIL_TV_H = 422f * DETAIL_PHOTO_SCALE

/** The views of the box, in the order the turn button goes through them. */
private val BOX_VIEWS = listOf(24f, 0f, 90f, 180f)

@Composable
fun DetailScreen(
    t: Title, catalog: Catalog, onWatchlist: Boolean, previewOn: Boolean,
    onBack: () -> Unit, onOpen: (Title) -> Unit, onToggleWatchlist: () -> Unit, startAngle: Float = 24f,
) {
    val ctx = LocalContext.current
    var tapeIndex by remember(t.key) { mutableIntStateOf(0) }
    var sourceIndex by remember(t.key) { mutableIntStateOf(0) }
    var angle by remember(t.key) { mutableFloatStateOf(startAngle) }
    var chooser by remember(t.key) { mutableStateOf(false) }
    val tape = t.tapes.getOrNull(tapeIndex)
    val dvd = tape?.media?.let { it == "DVD" } ?: isDvd(t)
    val play = remember { FocusRequester() }
    val tapeButton = remember { FocusRequester() }
    // where the highlight goes when the tape list closes: PLAY after picking a tape, the tape button after backing out
    var refocus by remember { mutableStateOf<FocusRequester?>(null) }
    LaunchedEffect(t.key) { runCatching { play.requestFocus() } }
    LaunchedEffect(chooser, refocus) {
        val target = refocus
        if (!chooser && target != null) {
            for (attempt in 0 until 10) {
                if (runCatching { target.requestFocus() }.isSuccess) break
                delay(50)
            }
            refocus = null
        }
    }
    BackHandler { if (chooser) { chooser = false; refocus = tapeButton } else onBack() }

    // the movies most like this one (same series, TMDB pairings, director, stars, themes), topped up from its shelf
    val related = remember(t.key, catalog) { Similar.pick(t, catalog.titles, count = 9) }

    Box(Modifier.fillMaxSize().clipToBounds().background(Ink.Navy)) {
        // the store, with its counter and TV on the right
        Image(painterResource(R.drawable.store_hero), null, contentScale = ContentScale.FillBounds,
            modifier = Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset(DETAIL_PHOTO_X.px, DETAIL_PHOTO_Y.px)
                .size((2448f * DETAIL_PHOTO_SCALE).px, (1024f * DETAIL_PHOTO_SCALE).px))
        // smaller posters here than on Home: at this zoom the full-size ones covered the OPEN sign and shelves
        BannerPosters(remember(catalog) { wallPosters(catalog.titles) },
            DETAIL_PHOTO_SCALE, DETAIL_PHOTO_X, DETAIL_PHOTO_Y)
        // darken the aisles on the left for the box and the writing, and the floor for the shelf of
        // spines — long, gradual fades so no hard line shows where the photo meets the blue
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
            0f to Ink.Navy.alpha(0.93f), 0.25f to Ink.Navy.alpha(0.9f), 0.45f to Ink.Navy.alpha(0.78f),
            0.6f to Ink.Navy.alpha(0.58f), 0.72f to Ink.Navy.alpha(0.38f), 0.82f to Ink.Navy.alpha(0.18f),
            0.92f to Ink.Navy.alpha(0f))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0.3f to Ink.Navy.alpha(0f), 0.5f to Ink.Navy.alpha(0.18f), 0.68f to Ink.Navy.alpha(0.42f),
            0.84f to Ink.Navy.alpha(0.68f), 1f to Ink.Navy.alpha(0.9f))))

        // the trailer on the counter TV; select it to watch full screen
        Box(Modifier.offset(DETAIL_TV_X.px, DETAIL_TV_Y.px)) {
            CounterTv(t, tape, previewOn && !chooser, DETAIL_TV_W, DETAIL_TV_H) { pos ->
                if (tape != null) ctx.startActivity(PlayerActivity.intent(ctx, t.name, tape, startMs = pos, startSource = sourceIndex))
            }
        }
        // the photo's own bezel over the picture's edges (the glass is cut out of this crop)
        TvOverlay(DETAIL_PHOTO_SCALE, DETAIL_PHOTO_X, DETAIL_PHOTO_Y)

        // where this tape sits; the remote's Back button goes back to the store
        val genre = catalog.sectionOf(t).takeIf { it != Catalog.OTHER && !t.adult } ?: t.shelf
        Text("$genre shelf", modifier = Modifier.offset(48.px, 34.px),
            style = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Medium, fontSize = 19.fs, color = Ink.Muted))

        // left: the box, and a button to turn it
        Column(Modifier.offset(36.px, 92.px).width(232.px), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(232.px, 318.px), contentAlignment = Alignment.BottomCenter) {
                Box(Modifier.padding(bottom = 2.px).size(200.px, 20.px).drawBehind {
                    drawOval(Brush.radialGradient(listOf(Color.Black.alpha(0.85f), Color.Transparent)))
                })
                Box(Modifier.padding(bottom = 10.px).graphicsLayer {
                    scaleX = 0.88f; scaleY = 0.88f
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                }) {
                    Box3D(t, angle, tapeText = tapeRelease(tape)?.let { "$it release" } ?: "Edition unresolved", dvd = dvd)
                }
            }
            val view = when (angle) { 0f -> "front"; 90f -> "spine"; 180f -> "back"; else -> "angle" }
            StoreButton("↻  Turn box · $view", Modifier.padding(top = Space.Sm), Color.White.alpha(0.3f), Ink.RailText, {
                angle = BOX_VIEWS[(BOX_VIEWS.indexOf(angle) + 1) % BOX_VIEWS.size]
            }, size = 16)
        }

        // middle: the writing. Everything shrinks to fit rather than being cut off.
        Column(Modifier.offset(282.px, 92.px).width(376.px).height(414.px)) {
            // two lines at most: a long title steps down in size instead of pushing everything below it down
            FitText(t.name.uppercase(), modifier = Modifier.fillMaxWidth(), maxLines = 2, minScale = 0.5f,
                style = TextStyle(fontFamily = Type.Oswald, fontWeight = FontWeight.Bold, fontSize = 58.fs, lineHeight = 60.fs,
                    color = Color.White, shadow = Shadow(Color.Black, Offset(0f, 3f), 10f)))
            val art = t.art
            val minutes = art?.runtime ?: tape?.minutes
            val meta = listOfNotNull(t.year, art?.rating, minutes?.let { "$it min" }, art?.director?.let { "Dir. $it" }).joinToString("  ·  ")
            if (meta.isNotBlank()) Text(meta, modifier = Modifier.padding(top = 10.px), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Medium, fontSize = TextSize.Body, color = Ink.Muted))
            FitText(t.overview ?: "No summary yet.", modifier = Modifier.padding(top = Space.Sm).fillMaxWidth().weight(1f, fill = false),
                maxLines = 9, minScale = 0.62f,
                style = TextStyle(fontFamily = Type.Barlow, fontSize = 19.fs, lineHeight = 27.fs, color = Ink.Body))
            val cast = art?.cast.orEmpty().take(3)
            if (cast.isNotEmpty()) Text(buildAnnotatedString {
                append("Starring ")
                withStyle(SpanStyle(color = Color.White)) { append(cast.joinToString(", ")) }
            }, modifier = Modifier.padding(top = 10.px), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = TextStyle(fontFamily = Type.Barlow, fontSize = TextSize.Small, color = Ink.Muted))

            // which version plays; every file on record is an option, select to pick another
            val version = tape?.takeIf { it.sources.size > 1 }?.let { sourceLabel(it, sourceIndex) }
            val tapeText = listOfNotNull(tape?.let { tapeName(t, tapeIndex) }, version, tape?.minutes?.let { "$it min" }).joinToString(" · ").ifBlank { "—" }
            val options = t.tapes.sumOf { it.sources.size.coerceAtLeast(1) }
            val many = options > 1
            val optionPos = t.tapes.take(tapeIndex).sumOf { it.sources.size.coerceAtLeast(1) } + sourceIndex + 1
            var tf by remember { mutableStateOf(false) }
            val shape = Corners.Sm
            Surface(onClick = { if (many) chooser = true }, modifier = Modifier.padding(top = 14.px).fillMaxWidth().focusRequester(tapeButton).onFocusChanged { tf = it.isFocused },
                shape = ClickableSurfaceDefaults.shape(shape),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.03f),
                colors = ClickableSurfaceDefaults.colors(containerColor = Color.White.alpha(0.05f), focusedContainerColor = Ink.Gold,
                    contentColor = Color.White, focusedContentColor = Ink.Dark),
                border = ClickableSurfaceDefaults.border(border = Border(BorderStroke(1.px, Ink.RailText.alpha(0.25f)), shape = shape)),
            ) {
                Row(Modifier.padding(horizontal = 14.px, vertical = 10.px), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.Sm)) {
                    Text(if (dvd) "Disc" else "Tape", style = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Medium, fontSize = TextSize.Small,
                        color = if (tf) Ink.Dark else Ink.Muted))
                    Text(tapeText, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Medium, fontSize = 17.fs))
                    Text(if (many) "$optionPos of $options  ›" else "Only copy",
                        style = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Medium, fontSize = TextSize.Small, color = if (tf) Ink.Dark else Ink.Muted))
                }
            }
            Row(Modifier.padding(top = Space.Md), horizontalArrangement = Arrangement.spacedBy(Space.Sm)) {
                GoldButton(if (dvd) "▶  Play disc" else "▶  Play tape", Modifier.focusRequester(play)) {
                    if (tape != null) ctx.startActivity(PlayerActivity.intent(ctx, t.name, tape, startSource = sourceIndex))
                }
                StoreButton(if (onWatchlist) "✓  On watchlist" else "+  Watchlist", Modifier, Color.White.alpha(0.35f), Ink.RailText,
                    onToggleWatchlist, chosen = onWatchlist)
            }
        }

        // bottom: spines of similar movies, standing on the shelf
        if (related.isNotEmpty()) Column(Modifier.offset(48.px, 500.px)) {
            Text("More like this", style = TextStyle(fontFamily = Type.Oswald, fontWeight = FontWeight.Medium, fontSize = 23.fs, color = Color.White))
            Row(Modifier.padding(top = Space.Xs), horizontalArrangement = Arrangement.spacedBy(Space.Sm)) {
                for (r in related) {
                    var f by remember(r.key) { mutableStateOf(false) }
                    Box(Modifier.lift(if (f) (-6).px else 0.px)) {
                        Surface(onClick = { onOpen(r) }, modifier = Modifier.size(miniSpineWidth(r).px, MINI_SPINE_HEIGHT.px).onFocusChanged { f = it.isFocused },
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(2.px)),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
                            colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
                            border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.px, Ink.Gold.alpha(0.85f)), shape = RoundedCornerShape(2.px))),
                            glow = ClickableSurfaceDefaults.glow(focusedGlow = androidx.tv.material3.Glow(Ink.Gold.alpha(0.22f), 8.px)),
                        ) { MiniSpine(r) }
                    }
                }
            }
        }

        if (chooser) TapeChooser(t, tapeIndex, sourceIndex,
            onPick = { ti, si -> tapeIndex = ti; sourceIndex = si; chooser = false; refocus = play })
    }
}

@Composable
private fun TapeChooser(t: Title, currentTape: Int, currentSource: Int, onPick: (Int, Int) -> Unit) {
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
    Box(Modifier.fillMaxSize().background(Ink.Scrim), contentAlignment = Alignment.Center) {
        Column(Modifier.width(760.px).fillMaxHeight(0.86f)
            .background(Brush.verticalGradient(listOf(Ink.NavyTop, Ink.Navy)), Corners.Lg)
            .border(3.px, Ink.Gold, Corners.Lg).padding(28.px)) {
            Text("Pick a version", style = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Medium, fontSize = TextSize.Body, color = Ink.Muted))
            Text(t.name.uppercase(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = TextStyle(fontFamily = Type.Oswald, fontWeight = FontWeight.Bold, fontSize = TextSize.Headline, color = Color.White))
            Spacer(Modifier.height(14.px))
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Space.Xs), contentPadding = PaddingValues(Space.Xxs)) {
                // Every file on record is an option, not just every tape: the Archive's
                // converted copy of a recording can be picked on its own, in case the
                // original won't play on this TV.
                // Sources grouped under their format: VHS tapes under a VHS heading,
                // DVDs under DVD, so both existing is clear at a glance.
                val ordered = t.tapes.withIndex().sortedBy { if (it.value.media == "DVD") 1 else 0 }
                var lastMedia: String? = null
                ordered.forEach { (i, tp) ->
                    val media = tp.media ?: "VHS"
                    if (media != lastMedia) {
                        lastMedia = media
                        item(key = "head:$media") {
                            Text(media, style = TextStyle(fontFamily = Type.Oswald, fontWeight = FontWeight.Bold,
                                fontSize = TextSize.BodyLarge, letterSpacing = 3f.fs, color = Ink.Gold),
                                modifier = Modifier.padding(top = 10.px, bottom = 2.px))
                        }
                    }
                    itemsIndexed(tp.sources, key = { _, s -> tp.fileId + ":" + s.id }) { j, _ ->
                        val sel = i == currentTape && j == currentSource
                        Surface(onClick = { onPick(i, j) }, modifier = (if (sel) Modifier.focusRequester(fr) else Modifier).fillMaxWidth(),
                            shape = ClickableSurfaceDefaults.shape(Corners.Sm),
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
                            colors = ClickableSurfaceDefaults.colors(containerColor = if (sel) Ink.Gold.alpha(0.16f) else Color.White.alpha(0.06f),
                                focusedContainerColor = Ink.Gold, contentColor = Color.White, focusedContentColor = Ink.Dark),
                        ) {
                            Row(Modifier.padding(horizontal = 18.px, vertical = 10.px), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(tapeName(t, i), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Bold, fontSize = 21.fs))
                                    if (tp.sources.size > 1) Text(sourceLabel(tp, j), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Medium, fontSize = TextSize.Small, color = Ink.Muted))
                                }
                                Text(listOfNotNull(tp.minutes?.let { "$it min" }, if (sel) "Chosen" else null).joinToString("  ·  "),
                                    style = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Medium, fontSize = 17.fs))
                            }
                        }
                    }
                }
            }
        }
    }
}


/**
 * What a tape is called on screen: its description ("1992 VHS · Version 2"), plus "Copy 2" when other tapes
 * of the movie have the same description. File names are never shown (they're often just numbers).
 */
fun tapeName(t: Title, i: Int): String {
    val label = t.tapes.getOrNull(i)?.label ?: return "Tape"
    val same = t.tapes.withIndex().filter { it.value.label == label }
    if (same.size < 2) return label
    return "$label · Copy ${same.indexOfFirst { it.index == i } + 1}"
}

/** What one file of a tape is called: the upload itself, or the Archive's converted copy of it. */
fun sourceLabel(tape: Tape, i: Int): String {
    val s = tape.sources.getOrNull(i) ?: return "Version ${i + 1}"
    val disc = Regex("(?i)(?:_D|DISC[ _-]?)(\\d+)").find(s.name)?.groupValues?.get(1)
    val kind = when {
        disc != null && s.name.endsWith(".iso", true) -> "Disc $disc"
        s.isArchiveCopy -> "Archive's converted copy"
        s.id == tape.fileId -> "Original file"
        else -> "Another copy"
    }
    val fmt = when (s.format.lowercase()) {
        "matroska" -> "MKV"
        "h.264", "mpeg4" -> "MP4"
        "ogg video" -> "Ogg"
        else -> s.format
    }
    return if (fmt.isBlank()) kind else "$kind ($fmt)"
}

/** "PARAMOUNT HOME VIDEO" → "Paramount Home Video"; labels already in mixed case are left alone. */
fun titleCase(s: String): String = if (s != s.uppercase()) s else
    s.lowercase().split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
