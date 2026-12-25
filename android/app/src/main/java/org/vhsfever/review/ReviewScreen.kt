package org.vhsfever.review

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import coil.imageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlin.math.roundToInt
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C as MediaC
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

/**
 * One file, everything on one screen, no scrolling:
 * a still picture to tap and play · file line · one line saying who thinks what ·
 * the movie (poster, genres, story) · Bad / Good.
 * Bad marks bad and moves on. No reasons — just bad.
 */
@Composable
fun ReviewScreen(m: AppModel, fileId: String) {
    val f = m.byId[fileId] ?: run {
        EmptyState("That tape isn't in the list anymore. It may have been removed on the last refresh.",
            Modifier.fillMaxSize(), actionLabel = "Back to the pile", onAction = { m.back() })
        return
    }
    val d = m.decisionFor(f)
    var notes by remember(fileId) { mutableStateOf(d?.notes ?: "") }
    var editNotes by remember(fileId) { mutableStateOf(false) }

    fun goNext(onlyUnreviewed: Boolean = true) {
        val n = m.nextAfter(f.id, onlyUnreviewed)
        if (n != null) m.replaceTop(Screen.Review(n.id)) else m.back()
    }
    val ctx0 = LocalContext.current
    LaunchedEffect(fileId) {
        if (!m.boxArt.loaded) m.boxArt.load()
        // Preload the next title's poster so advancing feels instant.
        m.nextAfter(f.id, moveToNextPile = false)?.let { n ->
            val key = m.movieFor(n).first?.tmdbId?.takeIf { it > 0 }?.let { "tmdb:$it" } ?: "title:${n.titleId}"
            val t = m.boxArt.titles.firstOrNull { it.key == key }
            val url = t?.let { m.boxArt.shown(it)?.thumb } ?: m.movieFor(n).first?.poster
            url?.let { coil.Coil.imageLoader(ctx0).enqueue(
                coil.request.ImageRequest.Builder(ctx0).data(archiveThumb(it)).build()) }
        }
    }
    var acted by remember(fileId) { mutableStateOf(false) }
    fun markGoodOnce() {
        if (acted) return; acted = true
        m.markGoodShown(f, notes); m.showToast("Marked good"); goNext()
    }
    fun markBadOnce() {
        if (acted) return; acted = true
        if (d?.status == "good") {
            // Remove from store: off the shelves and marked Bad — not back in review.
            m.removeFromShelves(m.copiesOfMovie(f))
            m.showToast("Removed from shelves — marked Bad", durationMs = 6000)
        } else {
            m.markBad(f, emptyList(), "", notes)
            m.showToast("Marked bad")
        }
        goNext()
    }

    Column(Modifier.fillMaxSize()) {
        Box { VideoPlayer(m, f); IconButton(onClick = { m.back() }, modifier = Modifier.padding(Space.xxs)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = C.text,
                modifier = Modifier.clip(RoundedCornerShape(Radius.pill)).background(C.scrim).padding(Space.xxs)) } }
        ListStatusBar(m)
        // Prev / Skip / Notes live under the video, far from Bad/Good, as full-size buttons.
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.xxs),
            horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalAlignment = Alignment.CenterVertically) {
            @Composable fun NavBtn(label: String, weight: Float = 1f, onClick: () -> Unit) {
                Box(Modifier.weight(weight).height(48.dp).clip(RoundedCornerShape(Radius.md))
                    .background(C.panel).border(1.dp, C.line, RoundedCornerShape(Radius.md))
                    .clickable { onClick() }, contentAlignment = Alignment.Center) {
                    Text(label, color = C.text, fontWeight = FontWeight.SemiBold, fontSize = Type.body) }
            }
            NavBtn("‹ Prev") { m.previousBefore(f.id)?.let { m.replaceTop(Screen.Review(it.id)) } }
            val (i, n) = remember(f.id, m.files) { m.siblingsCount(f) }
            if (n > 1) Text("$i of $n", color = C.muted, fontSize = Type.bodySmall)
            NavBtn(if (notes.isNotBlank()) "Notes (1)" else "Notes") { editNotes = true }
            if (m.lastUndoLabel != null) NavBtn("Undo") { m.undoLast()?.let { id -> m.replaceTop(Screen.Review(id)) } }
            // In "To review", Skip goes to the next file that still needs a decision.
            NavBtn("Skip ›") { goNext(onlyUnreviewed = m.mode == QueueMode.REVIEW) }
        }
        var dragX by remember(fileId) { mutableStateOf(0f) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.sm, vertical = Space.xs)
            .pointerInput(fileId) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        when {
                            dragX > 160f -> markGoodOnce()
                            dragX < -160f -> markBadOnce()
                        }
                        dragX = 0f
                    },
                    onHorizontalDrag = { _, amount -> dragX += amount })
            }, verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            run {
                TitleLine(m, f)
                MediaSwitch(m, f)
                CoverStrip(m, f)
                if (d?.status == "good") {
                    var showShelf by remember(fileId) { mutableStateOf(false) }
                    val key = m.movieFor(f).first?.tmdbId?.let { "tmdb:$it" } ?: "title:${f.titleId}"
                    VfLinkButton("Shelf: " + (m.boxArt.shelfMoves[key] ?: m.genresFor(f).firstOrNull() ?: "bot's shelf") + "  ·  change ›",
                        onClick = { showShelf = true }, alignStart = true)
                    if (showShelf) ShelfPicker(m, key, m.boxArt.shelfMoves[key]) { showShelf = false }
                }
                Text("← swipe Bad · swipe Good →", color = C.muted, fontSize = Type.bodySmall,
                    modifier = Modifier.align(Alignment.CenterHorizontally))
            }
        }
        // ---- bottom bar
        Column(Modifier.background(C.bg).padding(horizontal = Space.sm).padding(bottom = Space.xxs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            // Match / cover always visible above Bad/Good — never below the fold.
            run {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    val needsMatch = m.matchState(f) != "matched"
                    Box(Modifier.weight(1f).height(Touch.min).clip(RoundedCornerShape(Radius.md))
                        .background(if (needsMatch) C.gold else C.panel)
                        .border(1.dp, if (needsMatch) C.gold else C.line, RoundedCornerShape(Radius.md))
                        .clickable { m.open(Screen.MovieEdit(f.id)) }, contentAlignment = Alignment.Center) {
                        Text("Match movie", color = if (needsMatch) C.onGold else C.text,
                            fontWeight = FontWeight.Bold, fontSize = Type.body) }
                    Box(Modifier.weight(1f).height(Touch.min).clip(RoundedCornerShape(Radius.md))
                        .background(C.panel).border(1.dp, C.line, RoundedCornerShape(Radius.md))
                        .clickable {
                            val key = m.movieFor(f).first?.tmdbId?.takeIf { it > 0 }?.let { "tmdb:$it" } ?: "title:${f.titleId}"
                            if (m.boxArt.titles.any { it.key == key }) m.open(Screen.BoxArtPick(key, isDisc(m, f)))
                            else m.open(Screen.BoxArt)
                        }, contentAlignment = Alignment.Center) {
                        Text("Choose / edit cover", color = C.text, fontWeight = FontWeight.Bold, fontSize = Type.body) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                OutlinedButton(onClick = { markBadOnce() }, shape = RoundedCornerShape(Radius.lg),
                    border = androidx.compose.foundation.BorderStroke(1.dp, C.bad),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = C.badBg, contentColor = C.badText),
                    modifier = Modifier.weight(1f).height(52.dp)) {
                    Text(if (d?.status == "good") "Remove from shelves" else "✕  Bad", fontWeight = FontWeight.Bold, fontSize = Type.bodyLarge)
                }
                Button(onClick = { markGoodOnce() }, shape = RoundedCornerShape(Radius.lg),
                    colors = ButtonDefaults.buttonColors(containerColor = C.good, contentColor = C.onGood),
                    modifier = Modifier.weight(1f).height(52.dp)) {
                    Text(if (d?.status == "bad") "✓  Approve again" else "✓  Good", fontWeight = FontWeight.Bold, fontSize = Type.bodyLarge)
                }
            }
        }
    }
    if (editNotes) {
        var text by remember { mutableStateOf(notes) }
        AlertDialog(onDismissRequest = { editNotes = false }, containerColor = C.panel,
            title = { Text("Notes", color = C.text) },
            text = { OutlinedTextField(text, { text = it }, colors = fieldColors(), placeholder = { Text("Timestamps, quality, anything to remember") },
                modifier = Modifier.fillMaxWidth().height(120.dp)) },
            confirmButton = { TextButton(modifier = Modifier.height(Touch.min), onClick = {
                notes = text; editNotes = false
                if (notes != (m.decisionFor(f)?.notes ?: "")) { m.update(f.id) { it.copy(notes = notes) }; m.showToast("Notes saved") }
            }) { Text("Save", color = C.gold) } },
            dismissButton = { TextButton(modifier = Modifier.height(Touch.min), onClick = { editNotes = false }) { Text("Cancel", color = C.muted) } })
    }
}


/** Title, match chip, and the version line. Approved titles show their shelf. */
@Composable
private fun TitleLine(m: AppModel, f: FileItem) {
    val (movie, _) = m.movieFor(f)
    val d = m.decisionFor(f)
    val state = m.matchState(f)
    Column(verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
        Text(if (movie == null || movie.isNoMatch) f.titleName.ifBlank { f.name } else movie.heading,
            color = C.text, fontSize = Type.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            val (label, color) = when {
                d?.status == "good" -> "APPROVED" to C.good
                d?.status == "bad" -> "MARKED BAD" to C.bad
                state == "matched" -> "MATCHED" to C.good
                state == "check" -> "CHECK MATCH" to C.warn
                else -> "NOT MATCHED" to C.notMatched
            }
            // Match state as a clerk's stamp, not a pill.
            Text(label, color = color, fontSize = Type.bodySmall, fontWeight = FontWeight.Bold,
                modifier = Modifier.graphicsLayer { rotationZ = -2f }
                    .border(2.dp, color, RoundedCornerShape(Radius.xs))
                    .padding(horizontal = Space.xs, vertical = Space.xxs))
            val shelf = if (d?.status == "good") {
                val key = movie?.tmdbId?.let { "tmdb:$it" } ?: "title:${f.titleId}"
                m.boxArt.shelfMoves[key] ?: m.genresFor(f).firstOrNull()
            } else null
            Text(listOfNotNull(
                shelf?.let { "on shelf: $it" },
                f.tapeName,
                if (f.hand) "hand-added" else null,
                m.foreignReason(f)?.let { "Non-English? $it" },
            ).joinToString(" · "), color = C.muted, fontSize = Type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        LengthLine(f, movie)
    }
}

/**
 * File length next to the matched movie's length, always visible: this is
 * how Brian tells whether the match can be right. It used to be buried in
 * the tape line above, where a long tape name pushed it off the end, and
 * the movie's runtime was stripped from the feed entirely.
 */
@Composable
private fun LengthLine(f: FileItem, movie: Movie?) {
    var fetched by remember(movie?.key) { mutableStateOf<Int?>(null) }
    LaunchedEffect(movie?.key) {
        // Feed runtime when the bot has it; older feeds / Brian's own picks
        // may not carry it, so ask TMDB once for this movie.
        if (movie != null && movie.runtimeMin == null && movie.source == "tmdb" &&
            movie.tmdbId > 0 && Tmdb.available) {
            fetched = withContext(Dispatchers.IO) {
                runCatching { Tmdb.details(movie).runtime }.getOrNull()
            }
        }
    }
    val fileMin = f.durationSec?.let { (it / 60).roundToInt() }
    val movieMin = movie?.runtimeMin ?: fetched
    val (text, color) = when {
        fileMin == null && movieMin == null -> "Length unknown" to C.warn
        fileMin == null -> "File length ? · Movie $movieMin min" to C.warn
        movie == null || movie.isNoMatch -> "File $fileMin min · no movie matched yet" to C.muted
        movieMin == null -> "File $fileMin min · movie length unknown" to C.muted
        movie.type == "tv" -> "File $fileMin min · episode about $movieMin min" to C.muted
        else -> {
            val diff = fileMin - movieMin
            val pct = kotlin.math.abs(diff).toDouble() / movieMin
            when {
                kotlin.math.abs(diff) <= 3 || pct <= 0.04 ->
                    "File $fileMin min · Movie $movieMin min ✓ lengths match" to C.good
                pct <= 0.10 -> {
                    val dir = if (diff < 0) "${-diff} min shorter" else "$diff min longer"
                    "File $fileMin min · Movie $movieMin min · $dir — close, check the cut" to C.warn
                }
                else -> {
                    val dir = if (diff < 0) "${-diff} min shorter" else "$diff min longer"
                    "⚠ File $fileMin min · Movie $movieMin min — $dir. Check the match." to C.bad
                }
            }
        }
    }
    Text(text, color = color, fontSize = Type.body, fontWeight = FontWeight.Bold,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.sm))
            .background(C.panel).border(1.dp, C.line, RoundedCornerShape(Radius.sm))
            .padding(horizontal = Space.xs, vertical = Space.xxs))
}

/**
 * Front / spine / back at a glance, cut exactly as the TV box will be:
 * Brian's saved line-up (folds, trim, rotate, flip) when there is one,
 * else the bot's detected folds, else standard sleeve proportions
 * (labeled an estimate). Poster front when there's no box.
 */
@Composable
private fun CoverStrip(m: AppModel, f: FileItem) {
    val (movie, _) = m.movieFor(f)
    val key = movie?.tmdbId?.takeIf { it > 0 }?.let { "tmdb:$it" } ?: "title:${f.titleId}"
    val t = m.boxArt.titles.firstOrNull { it.key == key }
    // A DVD / Blu-ray never wears a videotapes.io VHS sleeve: poster front
    // only. Switching the format back to VHS brings the box straight back.
    val disc = isDisc(m, f)
    val shown = if (disc) null else t?.let { m.boxArt.shown(it) }
    val pick = m.boxArt.posterPicks[key]
    val poster = pick?.let { if (it.startsWith("https://")) it else "https://image.tmdb.org/t/p/w342$it" } ?: movie?.poster
    val saved = shown?.let { m.boxArt.adjustFor(key, it) }
    val wrap = shown?.kind == "wrap"
    val folds = saved?.folds ?: if (wrap) shown?.folds ?: (0.442f to 0.558f) else null
    val estimate = shown != null && wrap && saved?.folds == null && shown.folds == null
    val a = (saved ?: Adjust(shown?.sleeve ?: "", folds)).let {
        it.copy(folds = folds, flip = it.flip ?: shown?.let { c -> m.boxArt.isFlipped(key, c) })
    }
    val bmp = rememberCoverBitmap(shown?.url, a.rotate)
    val spinePick = if (disc) null else m.boxArt.spines[key]
    val spineBmp = rememberCoverBitmap(spinePick?.first?.url, spinePick?.second?.rotate ?: 0)
    val backPick = if (disc) null else m.boxArt.backs[key]
    // Sequel-number mismatch: box says III / 3 / Part 2 but matched title doesn't (or vice versa).
    fun sequelOf(text: String?): String? {
        val t = " " + (text ?: "").lowercase().replace(Regex("[^a-z0-9 ]"), " ") + " "
        val roman = mapOf(" ii " to "2", " iii " to "3", " iv " to "4", " v " to "5", " vi " to "6")
        roman.entries.firstOrNull { it.key in t }?.let { return it.value }
        return Regex(" (?:part )?(2|3|4|5|6) ").find(t)?.groupValues?.get(1)
    }
    val coverSequel = sequelOf(listOfNotNull(shown?.itemTitle, shown?.label).joinToString(" "))
    val titleSequel = sequelOf(movie?.title ?: f.titleName)
    val coverMismatch = shown != null && coverSequel != null && coverSequel != titleSequel
    Column(Modifier.clickable {
        if (m.boxArt.titles.any { it.key == key }) m.open(Screen.BoxArtPick(key, disc)) else m.open(Screen.BoxArt)
    }, verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
        if (coverMismatch) Text("⚠ Cover may be the wrong movie — it looks like part $coverSequel",
            color = C.warn, fontSize = Type.body, fontWeight = FontWeight.Bold)
        SectionLabel(when {
            disc -> "Cover — ${chosenMedia(m, f)} poster"
            shown == null -> "Cover — poster (no box yet)"
            estimate -> "Cover — estimated cut, line it up to be sure"
            else -> "Cover — as it will look on the TV"
        })
        Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            if (disc) {
                CoverPanel(poster, "FRONT", Modifier.weight(1.4f))
                return@Row
            }
            // FRONT
            when {
                shown != null && bmp != null && folds != null ->
                    CropPanel(bmp, if (a.flip == true) a.left to folds.first else folds.second to a.right,
                        a.top, a.bottom, "FRONT", Modifier.weight(1.4f))
                shown != null && bmp != null ->
                    CropPanel(bmp, a.left to a.right, a.top, a.bottom, "FRONT", Modifier.weight(1.4f))
                else -> CoverPanel(shown?.thumb ?: poster, "FRONT", Modifier.weight(1.4f))
            }
            // SPINE: Brian's marked spine wins, else the wrap's fold strip
            when {
                spinePick != null && spineBmp != null ->
                    CropPanel(spineBmp, spinePick.second.left to spinePick.second.right,
                        spinePick.second.top, spinePick.second.bottom, "SPINE", Modifier.weight(0.45f))
                shown != null && bmp != null && folds != null ->
                    CropPanel(bmp, folds, a.top, a.bottom, "SPINE", Modifier.weight(0.45f))
                else -> CoverPanel(spinePick?.first?.thumb, "SPINE", Modifier.weight(0.45f))
            }
            // BACK: separate back picture wins, else the wrap's other side
            when {
                backPick != null -> CoverPanel(backPick.thumb, "BACK", Modifier.weight(1.4f))
                shown != null && bmp != null && folds != null ->
                    CropPanel(bmp, if (a.flip == true) folds.second to a.right else a.left to folds.first,
                        a.top, a.bottom, "BACK", Modifier.weight(1.4f))
                shown?.hasBack == true -> CoverPanel(shown.thumb, "BACK", Modifier.weight(1.4f))
                else -> CoverPanel(null, "BACK", Modifier.weight(1.4f))
            }
        }
    }
}

/** Load a cover picture (turned as lined up) for exact panel crops. */
@Composable
private fun rememberCoverBitmap(url: String?, rotate: Int): ImageBitmap? {
    val ctx = LocalContext.current
    var bmp by remember(url, rotate) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url, rotate) {
        bmp = null
        if (url == null) return@LaunchedEffect
        val r = ctx.imageLoader.execute(
            ImageRequest.Builder(ctx).data(url).allowHardware(false).size(1200).build())
        val orig = ((r as? SuccessResult)?.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
        bmp = orig?.let { o ->
            if (rotate == 0) o.asImageBitmap()
            else android.graphics.Bitmap.createBitmap(o, 0, 0, o.width, o.height,
                android.graphics.Matrix().apply { postRotate(rotate.toFloat()) }, true).asImageBitmap()
        }
    }
    return bmp
}

/** One exact cut piece of the cover picture, same fractions the box job cuts for the TV. */
@Composable
private fun CropPanel(img: ImageBitmap, x: Pair<Float, Float>, y0: Float, y1: Float,
                      label: String, modifier: Modifier) {
    val sx = (x.first * img.width).roundToInt().coerceIn(0, img.width - 1)
    val sw = ((x.second - x.first) * img.width).roundToInt().coerceIn(1, img.width - sx)
    val sy = (y0 * img.height).roundToInt().coerceIn(0, img.height - 1)
    val sh = ((y1 - y0) * img.height).roundToInt().coerceIn(1, img.height - sy)
    Box(modifier.height(150.dp).clip(RoundedCornerShape(Radius.md)).background(C.panel2)
        .border(1.dp, C.line, RoundedCornerShape(Radius.md)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            // fill the panel, cropping the overflow evenly (panel shape differs from cut shape)
            val scale = maxOf(size.width / sw, size.height / sh)
            val dw = (sw * scale).roundToInt(); val dh = (sh * scale).roundToInt()
            drawImage(img, srcOffset = IntOffset(sx, sy), srcSize = IntSize(sw, sh),
                dstOffset = IntOffset(((size.width - dw) / 2).roundToInt(), ((size.height - dh) / 2).roundToInt()),
                dstSize = IntSize(dw, dh))
        }
        Text(label, color = Color.White, fontSize = Type.bodySmall, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.BottomCenter).clip(RoundedCornerShape(Radius.sm))
                .background(C.scrimStrong).padding(horizontal = Space.xs, vertical = Space.xxs))
    }
}

@Composable
private fun CoverPanel(url: String?, label: String, modifier: Modifier, alignment: Alignment = Alignment.Center) {
    Box(modifier.height(150.dp).clip(RoundedCornerShape(Radius.md)).background(C.panel2)
        .border(1.dp, C.line, RoundedCornerShape(Radius.md)), contentAlignment = Alignment.Center) {
        if (url != null) CoverImage(url, Modifier.fillMaxSize(), alignment = alignment)
        Text(label, color = if (url != null) Color.White else C.muted, fontSize = Type.bodySmall, fontWeight = FontWeight.Bold,
            modifier = Modifier.align(Alignment.BottomCenter).clip(RoundedCornerShape(Radius.sm))
                .background(C.scrimStrong).padding(horizontal = Space.xs, vertical = Space.xxs))
    }
}

@Composable
private fun SmallLink(label: String, color: Color = C.muted, onClick: () -> Unit) {
    VfLinkButton(label, onClick = onClick, color = color)
}

/** File name, Archive link, and the warnings that matter, in two short lines. */
@Composable
private fun FileLine(m: AppModel, f: FileItem) {
    val ctx = LocalContext.current
    val d = m.decisionFor(f)
    Column(verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(f.name, color = C.text, fontSize = Type.body, fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            VfLinkButton("Page ↗", onClick = {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://archive.org/details/${f.archiveItem}")))
            })
        }
        val warn = listOfNotNull(
            m.foreignReason(f)?.let { "Non-English? $it" },
            // the bot's tape name says year, shape and sound; the uploader's "Version 2" says nothing
            f.tapeName?.let { tn ->
                val chosen = m.decisionFor(f)?.release?.media
                if (chosen == null) tn else tn.replace(Regex("\\b(VHS|DVD|Blu-ray)\\b"), chosen)
            } ?: listOfNotNull(f.versionLabel?.let { "“Version $it”" }, f.releaseYear?.let { "$it tape" }).joinToString(" · ").ifEmpty { null },
            mins(f.durationSec),
            when (d?.status) { "good" -> "Marked good"; "bad" -> "Marked bad"; else -> null },
        )
        if (warn.isNotEmpty()) Text(warn.joinToString(" · "), color = if (d?.status == "good") C.good else C.warn, fontSize = Type.bodySmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** One line saying who thinks what about this file: the bot, Muse, or both. No button here — the Good button below takes whichever match is shown. */
@Composable
private fun VerdictLine(m: AppModel, f: FileItem) {
    val d = m.decisionFor(f)
    val g = m.robotFor(f)
    val pick = m.claudeFor(f)
    if (g == null && pick == null) return
    val (movie, _) = m.movieFor(f)
    // Do the bot and Muse agree on the same movie?
    val sameMovie = pick != null && g != null &&
        pick.movie.tmdbId == (f.botMovie?.tmdbId ?: movie?.tmdbId)
    val color = when {
        pick != null -> C.good
        g?.verdict == "good" -> C.good
        g?.verdict == "bad" -> C.bad
        else -> C.warn
    }
    val main = when {
        d?.status == "bad" -> "You marked it bad"
        d?.robot == "claude" -> "✓ You agreed with Muse"
        d?.robot == "agreed" || d?.robot == "agreed_all" -> "✓ You agreed with the bot" + (if (d?.robot == "agreed_all") " (all)" else "")
        d?.status == "good" -> "✓ You marked it good"
        g != null && pick != null && sameMovie -> "Bot is sure · Muse agrees"
        g != null -> "Bot: " + g.label
        else -> "Muse: " + (pick?.movie?.heading ?: "")
    }
    val sub = when {
        d != null -> when {
            g != null && pick != null && sameMovie -> "Bot is sure · Muse agrees"
            g != null -> "Bot: " + g.label
            else -> "Muse: " + (pick?.movie?.heading ?: "")
        }
        g != null && pick != null && !sameMovie -> "Muse: " + pick.movie.heading
        g != null -> (if (g.verdict == "good") g.formatClues.firstOrNull() else g.why.firstOrNull())
            ?: pick?.why?.takeIf { it.isNotBlank() }
        else -> pick?.why?.takeIf { it.isNotBlank() }
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).background(C.panel).border(1.dp, color, RoundedCornerShape(Radius.md))
        .padding(start = Space.xs, end = Space.xs, top = Space.xs, bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            Text(main, color = color, fontSize = Type.body, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            sub?.let { Text(it, color = C.muted, fontSize = Type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}


/** VHS or DVD, switchable before marking good (Brian, 2026-12-10). Saved on the
 *  file's decision; the bot names the tape from it on the next publish. */
/** The format shown for this file: Brian's pick, else the bot's tape name, else VHS. An .iso is a DVD. */
private fun chosenMedia(m: AppModel, f: FileItem): String {
    val saved = m.decisionFor(f)?.release
    val isIso = f.name.endsWith(".iso", true)
    // A VHS value auto-saved before .iso meant DVD (it showed as "your pick"
    // when Brian never picked it) is ignored; only a format Brian taps
    // himself (mediaExplicit) sticks over the disc itself.
    return when {
        saved?.media != null && (saved.mediaExplicit || !(isIso && saved.media == "VHS")) -> saved.media
        f.tapeName?.contains("Blu-ray") == true && !isIso -> "Blu-ray"
        isIso || f.tapeName?.contains("DVD") == true -> "DVD"
        else -> "VHS"
    }
}

/** DVD / Blu-ray: a disc case with a poster, never a videotapes.io VHS sleeve. */
private fun isDisc(m: AppModel, f: FileItem) = chosenMedia(m, f) in setOf("DVD", "Blu-ray")

@Composable
private fun MediaSwitch(m: AppModel, f: FileItem) {
    val isIso = f.name.endsWith(".iso", true)
    val chosen = chosenMedia(m, f)
    // Save the shown format right away, so going off to pick a match and
    // coming back doesn't reset it. Auto-saves are not marked as his pick.
    LaunchedEffect(f.id) {
        val cur = m.decisionFor(f)?.release
        if (cur?.media == null || (isIso && cur.media == "VHS" && !cur.mediaExplicit))
            m.update(f.id) { it.copy(release = m.releaseFor(f).copy(media = chosen, mediaExplicit = false)) }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text("Format", color = C.muted, fontSize = Type.bodySmall, fontWeight = FontWeight.SemiBold)
        listOf("VHS", "DVD", "Blu-ray").forEach { media ->
            val sel = chosen == media
            Chip(media, sel, {
                if (!sel) m.update(f.id) { it.copy(release = m.releaseFor(f).copy(media = media, mediaExplicit = true)) }
            })
        }
        if (m.decisionFor(f)?.release?.mediaExplicit == true)
            Text("your pick ✓", color = C.good, fontSize = Type.bodySmall, fontWeight = FontWeight.SemiBold)
    }
}

/** The movie this file is: poster, name, genres and the story. Tap to pick a different one. */
@Composable
private fun MovieCard(m: AppModel, f: FileItem, onFix: () -> Unit) {
    val (movie, confirmed) = m.movieFor(f)
    val genres = m.genresFor(f)
    var storyFull by remember(f.id) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).background(C.panel).clickable(onClick = onFix).padding(Space.xs),
        horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        Box(Modifier.size(84.dp, 126.dp).clip(RoundedCornerShape(Radius.sm)).background(C.panel2)) {
            movie?.poster?.let { CoverImage(it, Modifier.fillMaxSize()) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            Text(if (movie == null || movie.isNoMatch) f.titleName else movie.heading, color = C.text, fontSize = Type.bodyLarge,
                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(when {
                movie?.isNoMatch == true -> "No match (your call)"
                movie?.isManual == true -> "Your own name"
                confirmed -> "You confirmed this"
                movie != null && m.claudeFor(f)?.movie?.tmdbId == movie.tmdbId -> "Muse’s match — check it"
                movie != null && f.botMovie != null && movie.tmdbId == f.botMovie.tmdbId -> "The bot is sure"
                movie != null -> "The bot’s best guess — check it"
                else -> "Not matched yet — tap to find it"
            }, color = if (confirmed || (f.botMovie != null && movie?.tmdbId == f.botMovie.tmdbId)) C.good else C.warn, fontSize = Type.bodySmall)
            if (genres.isNotEmpty()) Text(genres.joinToString(" · "), color = C.gold, fontSize = Type.bodySmall, fontWeight = FontWeight.SemiBold)
            (movie?.overview ?: f.botMovie?.overview ?: f.guess?.overview)?.let {
                Text(it, color = C.muted, fontSize = Type.body, maxLines = if (storyFull) 8 else 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.heightIn(min = Touch.min).clickable { storyFull = !storyFull }.padding(vertical = Space.xs))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Change movie ›", color = C.gold, fontWeight = FontWeight.SemiBold, fontSize = Type.body)
            }
        }
    }
}

@Composable
private fun Grid(items: List<Pair<String, String>>, columns: Int, cell: @Composable (String, String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        items.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                row.forEach { (id, label) -> Box(Modifier.weight(1f)) { cell(id, label) } }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** A small square button. [guess] outlines the robot's guess when nothing is picked yet. */
@Composable
private fun Cell(label: String, selected: Boolean, guess: Boolean, onClick: () -> Unit, color: Color = C.gold,
                 modifier: Modifier = Modifier, height: Dp = Touch.min) {
    Box(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(Radius.sm))
        .background(if (selected) color else C.panel)
        .border(if (guess && !selected) 2.dp else 1.dp, if (selected || guess) color else C.line, RoundedCornerShape(Radius.sm))
        .clickable(onClick = onClick).padding(horizontal = Space.xxs), contentAlignment = Alignment.Center) {
        Text(label, color = if (selected) C.onGold else C.text, fontSize = Type.label, lineHeight = Type.bodyLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun VideoPlayer(m: AppModel, f: FileItem) {
    val ctx = LocalContext.current
    // Play the uploaded file when the phone can; otherwise use the Archive's MP4 copy of it.
    // Versions to try in order: the file itself, then its copies. A file
    // whose container the player rejects (e.g. a QuickTime .mov with a
    // zero-size audio box) falls through to the Archive's MP4 copy instead
    // of just failing; the "MP4 copy" label says which one is playing.
    val candidates = remember(f.id) {
        val copies = f.copyIds.mapNotNull { m.byId[it] }.filter { it.phonePlayable }
        (listOf(f) + copies).filter { it.phonePlayable }.distinctBy { it.id }
            .ifEmpty { listOf(f) }
    }
    var candidateIndex by remember(f.id) { mutableStateOf(0) }
    val playable = candidates[candidateIndex.coerceAtMost(candidates.lastIndex)]
    val sound = m.soundFor(f)
    var error by remember(f.id) { mutableStateOf<String?>(null) }
    var retryTick by remember(f.id) { mutableStateOf(0) }
    var liveAudio by remember(f.id) { mutableStateOf<Boolean?>(null) }
    var discTracks by remember(f.id) { mutableStateOf<List<DiscAudioTrack>>(emptyList()) }
    var discPick by remember(f.id) { mutableStateOf<Int?>(null) }
    var subTracks by remember(f.id) { mutableStateOf<List<DiscSubTrack>>(emptyList()) }
    var subPick by remember(f.id) { mutableStateOf<Int?>(null) }
    var titles by remember(f.id) { mutableStateOf<List<DiscTitle>>(emptyList()) }
    var titlePick by remember(f.id) { mutableStateOf(0) }
    var discSub by remember(f.id) { mutableStateOf<DiscSubtitle?>(null) }
    // Autoplay: Brian checks the video on every card, so it starts on its own.
    // It opens big, with the player controls and seek chips, so there's no
    // extra tap to scrub; Smaller shrinks it back to the strip. The Good/Bad
    // buttons sit in the pinned bottom bar, so they stay on screen either way.
    var expanded by remember(f.id) { mutableStateOf(true) }
    var posMs by remember(f.id) { mutableStateOf(0L) }
    var durMs by remember(f.id) { mutableStateOf(0L) }
    var playing by remember(f.id) { mutableStateOf(false) }
    var scrub by remember(f.id) { mutableStateOf<Float?>(null) }
    val player = remember(f.id) {
        // Same Archive-tuned loading as the TV and the ISO path. The plain
        // defaults (8s timeouts, no cross-protocol redirects, a 50s buffer
        // target) fail good files on slow Archive nodes: 2001 Faces is a
        // clean H.264/AAC MP4 whose 2 MB index sits at the end of the
        // original (front of the IA copy) on a node serving ~0.2-0.5 MB/s,
        // and both copies errored on the phone while decoding fine
        // elsewhere. Longer timeouts let the index arrive; the smaller
        // start buffer lets playback begin instead of waiting to fill.
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent("VideoFever")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20000)
            .setReadTimeoutMs(30000)
        // Software decoding for MPEG-2/Dolby files the phone can't play itself.
        ExoPlayer.Builder(ctx)
            .setLoadControl(DefaultLoadControl.Builder()
                .setBufferDurationsMs(15000, 60000, 1500, 3000)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build())
            .setRenderersFactory(FeverRenderersFactory(ctx).setEnableDecoderFallback(true)
                .setExtensionRendererMode(androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON))
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .build()
    }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                if (candidateIndex < candidates.lastIndex) { candidateIndex++; return }
                val msg = generateSequence(e.cause) { it.cause }.mapNotNull { it.message }.joinToString(" ")
                error = when {
                    "copy-protected" in msg -> "This disc is copy-protected (CSS), so it plays as streaky garbage. It needs a clean copy — marking it Bad is fine."
                    "403" in msg -> "This file won't load — the Archive refused it (403). It may have been removed. Try another copy, or mark it Bad."
                    "404" in msg -> "This file won't load — it's gone from the Archive (404). Try another copy, or mark it Bad."
                    e.errorCodeName.contains("IO") || "TIMEOUT" in e.errorCodeName || "STUCK" in e.errorCodeName ->
                        "This file won't load — the Archive is answering too slowly. Tap Retry, or try another copy."
                    "DECODER" in e.errorCodeName -> "The phone's decoder rejected this file. Try another copy, or mark it Bad."
                    "PARSING" in e.errorCodeName -> "This file's container looks damaged. Try another copy, or mark it Bad."
                    else -> "This file won't play on the phone. Try another copy, or mark it Bad."
                } }
            override fun onTracksChanged(t: Tracks) {
                liveAudio = t.groups.any { it.type == MediaC.TRACK_TYPE_AUDIO }
                discTracks = discAudioTracks(playable.url)
                discPick = discAudioSelected(playable.url)
                subTracks = discSubTracks(playable.url)
                subPick = discSubSelected(playable.url)
                titles = discTitles(playable.url)
                titlePick = discTitleSelected(playable.url)
            }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release() }
    }
    LaunchedEffect(f.id, candidateIndex) {
        while (true) {
            val cur = discSubtitle(playable.url)
            val posUs = player.currentPosition * 1000
            discSub = cur?.takeIf { posUs in it.startUs until it.endUs }
            kotlinx.coroutines.delay(100)
        }
    }
    LaunchedEffect(f.id, candidateIndex, retryTick) {
        error = null
        if (isIsoUrl(playable.url)) player.setMediaSource(isoMediaSource(playable.url))
        else player.setMediaItem(MediaItem.fromUri(playable.url))
        player.prepare(); player.play()
    }
    // Our own transport bar, always on screen under the video. The old
    // controls were Media3's overlay: they auto-hide after a few seconds
    // and a tap that should bring them back could land on the subtitle /
    // error layers instead, so in practice there were no controls and no
    // running time. Nothing here hides, and the seek bar shows
    // current / total the whole time.
    LaunchedEffect(player) {
        while (true) {
            posMs = player.currentPosition.coerceAtLeast(0)
            durMs = player.duration.takeIf { it > 0 }
                ?: ((f.durationSec ?: 0.0) * 1000).toLong()
            playing = player.isPlaying
            kotlinx.coroutines.delay(250)
        }
    }
    fun fmtMs(ms: Long): String {
        val sec = (ms / 1000).coerceAtLeast(0)
        val h = sec / 3600; val min = (sec % 3600) / 60; val ss = sec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, min, ss) else "%d:%02d".format(min, ss)
    }
    val bits = listOfNotNull(
        when {
            sound == null -> null
            sound.verdict in SOUND_PROBLEMS -> soundLabel(sound.verdict)
            liveAudio == false -> "No sound track"
            else -> "♪ OK"
        },
        sound?.width?.let { "${it}×${sound.height}" },
        if (playable.id != f.id) "MP4 copy" else null,
    )
    val badSound = sound?.verdict in SOUND_PROBLEMS || liveAudio == false
    @Composable
    fun Controls() {
        Column(Modifier.fillMaxWidth().background(C.panel)
            .padding(horizontal = Space.xs, vertical = Space.xxs),
            verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(Radius.md)).background(C.panel2)
                    .border(1.dp, C.line, RoundedCornerShape(Radius.md))
                    .clickable {
                        if (error != null) retryTick++
                        else if (player.isPlaying) player.pause() else player.play()
                    }, contentAlignment = Alignment.Center) {
                    Text(if (playing) "❚❚" else "▶", color = C.text,
                        fontSize = Type.bodyLarge, fontWeight = FontWeight.Bold)
                }
                Text(fmtMs(scrub?.let { (durMs * it).toLong() } ?: posMs),
                    color = C.text, fontSize = Type.bodySmall, fontWeight = FontWeight.SemiBold)
                Slider(
                    value = scrub ?: if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f,
                    onValueChange = { scrub = it },
                    onValueChangeFinished = {
                        scrub?.let { if (durMs > 0) player.seekTo((durMs * it).toLong()) }
                        scrub = null
                    },
                    valueRange = 0f..1f, enabled = durMs > 0,
                    colors = SliderDefaults.colors(thumbColor = C.gold, activeTrackColor = C.gold,
                        inactiveTrackColor = C.line),
                    modifier = Modifier.weight(1f).height(48.dp))
                Text(fmtMs(durMs), color = C.muted, fontSize = Type.bodySmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                listOf("Start" to 0.02, "Mid" to 0.5, "End" to 0.95).forEach { (label, frac) ->
                    VfLinkButton(label, onClick = {
                        if (durMs > 0) { player.seekTo((durMs * frac).toLong()); player.play() }
                    }, background = C.panel2)
                }
                Text(bits.joinToString(" · "), color = if (badSound) C.warn else C.muted,
                    fontSize = Type.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f))
                VfLinkButton(if (expanded) "Smaller ▾" else "Enlarge ▸",
                    onClick = { expanded = !expanded }, background = C.panel2)
            }
        }
    }
    if (!expanded) {
        Column {
            Box(Modifier.fillMaxWidth().height(96.dp).background(Color.Black), contentAlignment = Alignment.Center) {
                AndroidView(factory = { PlayerView(it).apply { this.player = player; useController = false } },
                    update = { it.player = player }, modifier = Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    if (player.isPlaying) player.pause() else player.play() })
                error?.let { msg ->
                    Column(Modifier.align(Alignment.Center).padding(Space.md),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Text(msg, color = C.warn, fontSize = Type.body, textAlign = TextAlign.Center)
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                            VfLinkButton("Retry", onClick = { retryTick++ }, background = C.panel2)
                            if (candidates.size > 1) VfLinkButton("Next copy", onClick = {
                                candidateIndex = (candidateIndex + 1) % candidates.size }, background = C.panel2)
                        }
                    }
                }
            }
            Controls()
        }
        return
    }
    Column {
        Box(Modifier.fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
            Box(Modifier.heightIn(max = 180.dp).aspectRatio(16f / 9f)) {
                AndroidView(factory = { PlayerView(it).apply { this.player = player; useController = false } },
                    update = { it.player = player }, modifier = Modifier.fillMaxSize())
                discSub?.let { ds ->
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val scaleX = maxWidth / 720f
                        val scaleY = maxHeight / 480f
                        Image(ds.bitmap.asImageBitmap(), contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier
                                .offset(x = scaleX * ds.x, y = scaleY * ds.y)
                                .size(width = scaleX * ds.width, height = scaleY * ds.height))
                    }
                }
                Box(Modifier.fillMaxSize().clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    if (player.isPlaying) player.pause() else player.play() })
                error?.let { msg ->
                    Column(Modifier.align(Alignment.Center).padding(Space.md),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Text(msg, color = C.warn, fontSize = Type.body, textAlign = TextAlign.Center)
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                            VfLinkButton("Retry", onClick = { retryTick++ }, background = C.panel2)
                            if (candidates.size > 1) VfLinkButton("Next copy", onClick = {
                                candidateIndex = (candidateIndex + 1) % candidates.size }, background = C.panel2)
                        }
                    }
                }
            }
        }
        Controls()
        var discOpen by remember(f.id) { mutableStateOf(false) }
        if (titles.size > 1 || discTracks.size > 1 || subTracks.isNotEmpty())
            Row(Modifier.fillMaxWidth().background(C.panel).padding(horizontal = Space.xs, vertical = Space.xxs)) {
                VfLinkButton(if (discOpen) "Disc ▾" else "Disc ▸  episodes · audio · subtitles",
                    onClick = { discOpen = !discOpen }, background = C.panel2)
            }
        if (discOpen && titles.size > 1) Row(Modifier.fillMaxWidth().background(C.panel)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Space.xs, vertical = Space.xxs),
            horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalAlignment = Alignment.CenterVertically) {
            Text("Episodes", color = C.muted, fontSize = Type.bodySmall, fontWeight = FontWeight.SemiBold)
            titles.forEach { t ->
                val sel = t.index == titlePick
                Chip(t.label + (t.durationSec?.let { " · ${it / 60} min" } ?: ""), sel, {
                    if (!sel) {
                        setDiscTitle(playable.url, t.index); titlePick = t.index
                        player.setMediaSource(isoMediaSource(playable.url))
                        player.prepare(); player.seekTo(0); player.play()
                    }
                })
            }
        }
        if (discOpen && discTracks.size > 1) Row(Modifier.fillMaxWidth().background(C.panel)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Space.xs, vertical = Space.xxs),
            horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalAlignment = Alignment.CenterVertically) {
            Text("Audio", color = C.muted, fontSize = Type.bodySmall, fontWeight = FontWeight.SemiBold)
            discTracks.forEach { t ->
                val sel = t.substream == discPick
                Chip(t.label, sel, {
                    if (!sel) {
                        setDiscAudio(playable.url, t.substream); discPick = t.substream
                        val pos = player.currentPosition
                        player.setMediaSource(isoMediaSource(playable.url))
                        player.prepare(); player.seekTo(pos); player.play()
                    }
                })
            }
        }
        if (discOpen && subTracks.isNotEmpty()) Row(Modifier.fillMaxWidth().background(C.panel)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Space.xs, vertical = Space.xxs),
            horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalAlignment = Alignment.CenterVertically) {
            Text("Subtitles", color = C.muted, fontSize = Type.bodySmall, fontWeight = FontWeight.SemiBold)
            val options = listOf<Pair<String, Int?>>("Off" to null) + subTracks.map { it.label to it.substream }
            options.forEach { (label, sub) ->
                val sel = sub == subPick
                Chip(label, sel, {
                    if (!sel) {
                        setDiscSub(playable.url, sub); subPick = sub
                        val pos = player.currentPosition
                        player.setMediaSource(isoMediaSource(playable.url))
                        player.prepare(); player.seekTo(pos); player.play()
                    }
                })
            }
        }
    }
}
