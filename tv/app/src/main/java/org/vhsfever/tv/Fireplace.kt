package org.vhsfever.tv

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Glow
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

/*
 * The Digital Fireplace: a fire crackling in a brick fireplace dressed for Christmas, drawn in the same
 * style as the loading screens (the store's navy, the VCR's green writing, the scanlines rolling down).
 * Christmas music plays over it (public domain recordings by the U.S. military bands, streamed from the
 * Internet Archive) with a soft crackle from the fire under it. On the right: a Christmas movie from the
 * shelves, picked at random, that opens straight to its page.
 *
 * Everything that moves is worked out from one clock that runs 0→1 every 12 seconds, and everything on it
 * goes round a whole number of times per lap, so the end of a lap is exactly its start: it loops with no seam.
 */

/** One piece of music: where it streams from on the Internet Archive, and what to show while it plays. */
data class Song(val url: String, val title: String, val by: String)

private fun ia(item: String, file: String) = "https://archive.org/download/$item/$file"

/** All U.S. government recordings (public domain), apart from the 1919 Edison cylinder, public domain by age. */
val CHRISTMAS_MUSIC = listOf(
    Song(ia("DeckTheHalls_163", "Deck_the_Halls_USAFB.mp3"), "Deck the Halls", "U.S. Air Force Band"),
    Song(ia("Holiday_Music_Selections-10648", "United_States_Marine_Band_-_We_Wish_You_a_Merry_Christmas.mp3"),
        "We Wish You a Merry Christmas", "U.S. Marine Band"),
    Song(ia("Holiday_Music_Selections-10648", "United_States_Marine_Band_-_Away_in_a_Manger.mp3"), "Away in a Manger", "U.S. Marine Band"),
    Song(ia("HolidayWishes", "07ThoseGloriousSongsOfOlde.mp3"), "Those Glorious Songs of Olde", "U.S. Navy Band"),
    Song(ia("HolidayWishes", "11JoyToTheWorld.mp3"), "Joy to the World", "U.S. Navy Band"),
    Song(ia("HolidayWishes", "15JesuJoyOfMansDesiring.mp3"), "Jesu, Joy of Man’s Desiring", "U.S. Navy Band"),
    Song(ia("HappyHolidays_495", "GoTellItOnTheMountain.mp3"), "Go Tell It on the Mountain", "U.S. Navy Band"),
    Song(ia("HappyHolidays_495", "WeWishYouAMerryChristmas.mp3"), "We Wish You a Merry Christmas", "U.S. Navy Band"),
    Song(ia("ParadeOfTheWoodenSoldiers_513", "parade_of_the_wooden_soldiers.mp3"), "Parade of the Wooden Soldiers", "U.S. Marine Band"),
    Song(ia("WhatChildIsThis_710", "greensleeves.mp3"), "What Child Is This", "U.S. Army Field Band"),
    Song(ia("christmasbells1919", "christmasbells1919.mp3"), "Christmas Bells", "Robert Gayler, Edison 1919"),
    Song(ia("Holiday_Music_Selections-10648", "United_States_Marine_Band_-_Auld_Lang_Syne.mp3"), "Auld Lang Syne", "U.S. Marine Band"),
)

/** What the fireplace remembers while you're off looking at a movie, so coming back carries on where it was. */
object Fireside {
    var pickKey: String? = null
    var track = -1
    var positionMs = 0L
}

/** The Christmas movies on the shelves (never the adult tapes). */
fun christmasMovies(catalog: Catalog): List<Title> = catalog.shelfTitles("Christmas").filterNot { it.adult }

/* ------------------------------------------------------------------------------------------------ */
/* The loop                                                                                           */
/* ------------------------------------------------------------------------------------------------ */

const val FIRE_LOOP_MS = 12000
private const val TAU = (2 * PI).toFloat()

/** A wave going round [k] whole times per lap of the loop, so it ends where it starts. */
internal fun wave(t: Float, k: Int, phase: Float): Float = sin(TAU * (k * t + phase))
private fun frac(x: Float) = x - floor(x)

/** How bright the fire is at [t]: a steady glow with a gentle flicker. */
internal fun flicker(t: Float) = .82f + .09f * wave(t, 9, .1f) + .06f * wave(t, 23, .37f) + .03f * wave(t, 41, .7f)

/** One tongue of flame: where it stands, how big, and its own rhythm (whole turns per lap). */
private class Tongue(val x: Float, val w: Float, val h: Float, val k1: Int, val k2: Int, val k3: Int,
                     val p1: Float, val p2: Float, val p3: Float)

private fun tongues(seed: Int, n: Int, from: Float, to: Float, w: ClosedFloatingPointRange<Float>, h: ClosedFloatingPointRange<Float>): List<Tongue> {
    val r = kotlin.random.Random(seed)
    fun rf(range: ClosedFloatingPointRange<Float>) = range.start + r.nextFloat() * (range.endInclusive - range.start)
    return List(n) { i ->
        val x = from + (to - from) * (i + .5f) / n + (r.nextFloat() - .5f) * 14f
        val middle = 1f - ((x - 450f) / 150f).let { it * it } * .55f   // taller in the middle, lower at the ends
        Tongue(x, rf(w), rf(h) * middle, 7 + r.nextInt(7), 15 + r.nextInt(9), 5 + r.nextInt(7), r.nextFloat(), r.nextFloat(), r.nextFloat())
    }
}

private val BACK = tongues(25, 11, 320f, 580f, 50f..70f, 130f..190f)
private val MIDDLE = tongues(12, 8, 345f, 555f, 38f..52f, 95f..150f)
private val INNER = tongues(7, 5, 385f, 515f, 26f..36f, 60f..100f)
private val BACK_INK = listOf(Color(0xFFB3200A), Color(0xEEE0480F), Color(0x00F0700F))
private val MIDDLE_INK = listOf(Color(0xFFF07A12), Color(0xEEFFA22A), Color(0x00FFC040))
private val INNER_INK = listOf(Color(0xFFFFF4C8), Color(0xEEFFD34A), Color(0x00FFE080))

private class Ember(val x: Float, val k: Int, val phase: Float, val sway: Float, val swayPhase: Float)
private val EMBERS = kotlin.random.Random(3).let { r ->
    List(26) { Ember(340f + r.nextFloat() * 220f, 2 + r.nextInt(3), r.nextFloat(), 8f + r.nextFloat() * 16f, r.nextFloat()) }
}

private class Coal(val x: Float, val y: Float, val r: Float, val k: Int, val phase: Float)
private val COALS = kotlin.random.Random(9).let { r ->
    List(18) { i -> Coal(330f + i * 14f + r.nextFloat() * 6f, 606f + r.nextFloat() * 10f, 8f + r.nextFloat() * 6f, 3 + r.nextInt(6), r.nextFloat()) }
}

private val BULB_INK = listOf(Color(0xFFFF4040), Color(0xFFFFC83A), Color(0xFF4CE07A), Color(0xFF4FA8FF), Color(0xFFFF6FD0))

/* ------------------------------------------------------------------------------------------------ */
/* The screen                                                                                         */
/* ------------------------------------------------------------------------------------------------ */

@Composable
fun FireplaceContent(catalog: Catalog, onOpen: (Title) -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("fireplace", Context.MODE_PRIVATE) }
    var musicOn by remember { mutableStateOf(prefs.getBoolean("music", true)) }
    var crackleOn by remember { mutableStateOf(prefs.getBoolean("crackle", true)) }
    val awake = rememberAwake()
    // no sound in the screen-picture tests
    val preview = androidx.compose.ui.platform.LocalInspectionMode.current
    val song = if (preview) null else rememberChristmasMusic(musicOn && awake)

    // the fire's crackle, only while the page is on screen and the app is open
    DisposableEffect(crackleOn, awake) {
        val fire = FireSound()
        if (crackleOn && awake && !preview) fire.start()
        onDispose { fire.stop() }
    }
    // a fireplace is left on: keep the TV's screensaver away while it's up
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val movies = remember(catalog) { christmasMovies(catalog) }
    var pick by remember(movies) {
        mutableStateOf(movies.firstOrNull { it.key == Fireside.pickKey } ?: movies.randomOrNull())
    }
    LaunchedEffect(pick) { Fireside.pickKey = pick?.key }
    fun another() { pick = (movies.filter { it.key != pick?.key }.randomOrNull() ?: pick) }

    val anim = rememberInfiniteTransition(label = "fire")
    val clock = anim.animateFloat(0f, 1f, infiniteRepeatable(tween(FIRE_LOOP_MS, easing = LinearEasing)), label = "lap")

    Box(Modifier.fillMaxSize().storeGlow(.7f)) {
        Mockup {
            FireplaceScene(clock)
            // the VCR's writing, as on the loading screens
            Row(Modifier.offset(112.px, 30.px)) {
                Text("CH 25  ", style = osd(40f))
                Text("▶", style = osd(40f), modifier = Modifier.graphicsLayer { alpha = if (frac(clock.value * 12f) < .5f) 1f else 0f })
            }
            Text(song?.let { "♪ ${it.title} · ${it.by}" } ?: if (musicOn) "♪ Tuning in…" else "♪ Music off",
                modifier = Modifier.offset(112.px, 678.px).width(660.px), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = osd(24f))
            PickPanel(pick, onOpen, ::another, musicOn, crackleOn,
                onMusic = { musicOn = !musicOn; prefs.edit().putBoolean("music", musicOn).apply() },
                onCrackle = { crackleOn = !crackleOn; prefs.edit().putBoolean("crackle", crackleOn).apply() })
        }
        Scanlines(clock)
    }
}

private fun osd(size: Float, color: Color = Color(0xFF7CFF8A)) = TextStyle(fontFamily = Type.Vt, fontSize = size.fs, letterSpacing = 2f.fs,
    color = color, shadow = Shadow(Color.Black, Offset(3f, 3f), 0f))

/** The right-hand card: tonight's Christmas movie, with buttons to open it, pick another, and the sound switches. */
@Composable
private fun PickPanel(t: Title?, onOpen: (Title) -> Unit, onAnother: () -> Unit, musicOn: Boolean, crackleOn: Boolean,
                      onMusic: () -> Unit, onCrackle: () -> Unit) {
    val card = RoundedCornerShape(14.px)
    Column(Modifier.offset(806.px, 40.px).width(440.px).background(Color(0xD9060818), card)
        .border(2.px, Ink.Gold.alpha(.35f), card).padding(horizontal = 22.px, vertical = 18.px)) {
        Text("TONIGHT BY THE FIRE", style = TextStyle(fontFamily = Type.Oswald, fontWeight = FontWeight.Bold, fontSize = 30.fs,
            letterSpacing = 1f.fs, color = Ink.Gold))
        Text("A Christmas movie from the shelves", style = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Medium,
            fontSize = 16.fs, color = Ink.Muted))
        if (t == null) {
            Text("No Christmas movies on the shelves yet. Pull up a chair and enjoy the fire.",
                modifier = Modifier.padding(top = 24.px),
                style = TextStyle(fontFamily = Type.Barlow, fontSize = 19.fs, lineHeight = 27.fs, color = Ink.Body))
        } else {
            Row(Modifier.padding(top = 16.px)) {
                val shape = RoundedCornerShape(3.px)
                Surface(onClick = { onOpen(t) },
                    modifier = Modifier.size(boxWidth(t, 150).px, 265.px).pageItem(leftEdge = true, entry = true),
                    shape = ClickableSurfaceDefaults.shape(shape),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
                    colors = ClickableSurfaceDefaults.colors(containerColor = Color.Transparent, focusedContainerColor = Color.Transparent),
                    border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(Hi.ring.px, Ink.Gold), shape = shape)),
                    glow = ClickableSurfaceDefaults.glow(focusedGlow = Glow(Ink.Gold.alpha(.45f), 24.px)),
                ) {
                    BoxFront(t, scale = 150f / 86f, modifier = Modifier.fillMaxSize())
                }
                Column(Modifier.padding(start = 18.px).weight(1f).height(265.px)) {
                    FitText(t.name.uppercase(), modifier = Modifier.fillMaxWidth(), maxLines = 3, minScale = .55f,
                        style = TextStyle(fontFamily = Type.Oswald, fontWeight = FontWeight.Bold, fontSize = 30.fs, lineHeight = 33.fs,
                            color = Color.White, shadow = Shadow(Color.Black, Offset(0f, 3f), 10f)))
                    val art = t.art
                    val meta = listOfNotNull(t.year, art?.rating, art?.runtime?.let { "$it min" }).joinToString("  ·  ")
                    if (meta.isNotBlank()) Text(meta, modifier = Modifier.padding(top = 6.px), maxLines = 1,
                        style = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Medium, fontSize = 16.fs, color = Ink.Muted))
                    Spacer(Modifier.weight(1f))
                    GoldButton("▶  Watch it", Modifier.fillMaxWidth()) { onOpen(t) }
                    StoreButton("↻  Another one", Modifier.padding(top = 10.px).fillMaxWidth(), Color.White.alpha(.35f), Ink.RailText,
                        onAnother, size = 18)
                }
            }
            FitText(t.overview ?: t.art?.overview ?: "No summary yet.", modifier = Modifier.padding(top = 14.px).fillMaxWidth().heightIn(max = 180.px),
                maxLines = 7, minScale = .62f,
                style = TextStyle(fontFamily = Type.Barlow, fontSize = 17.fs, lineHeight = 24.fs, color = Ink.Body))
        }
        Row(Modifier.padding(top = 14.px), horizontalArrangement = Arrangement.spacedBy(10.px)) {
            StoreButton(if (musicOn) "♪  Music on" else "♪  Music off", Modifier, Color.White.alpha(.35f), Ink.RailText, onMusic,
                size = 16, chosen = musicOn)
            StoreButton(if (crackleOn) "Fire sound on" else "Fire sound off", Modifier, Color.White.alpha(.35f), Ink.RailText, onCrackle,
                size = 16, chosen = crackleOn)
        }
    }
}

/** True while the app is on screen (false once the TV goes to another app or to sleep). */
@Composable
private fun rememberAwake(): Boolean {
    val activity = LocalContext.current as? ComponentActivity
    var awake by remember { mutableStateOf(activity?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) ?: true) }
    DisposableEffect(activity) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_START) awake = true
            if (e == Lifecycle.Event.ON_STOP) awake = false
        }
        activity?.lifecycle?.addObserver(obs)
        onDispose { activity?.lifecycle?.removeObserver(obs) }
    }
    return awake
}

/**
 * The Christmas music: every song, shuffled, round and round. Fades in when the page opens, and carries on
 * from the same song and spot when you come back from a movie's page. A song that won't play is skipped.
 */
@Composable
private fun rememberChristmasMusic(playing: Boolean): Song? {
    val ctx = LocalContext.current
    var now by remember { mutableStateOf<Song?>(null) }
    val player = remember {
        val http = DefaultHttpDataSource.Factory().setUserAgent("VHS-FEVER-TV").setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20000).setReadTimeoutMs(30000)
        ExoPlayer.Builder(ctx).setMediaSourceFactory(DefaultMediaSourceFactory(http)).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            volume = 0f
        }
    }
    DisposableEffect(player) {
        var failures = 0
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                now = mediaItem?.mediaId?.toIntOrNull()?.let { CHRISTMAS_MUSIC.getOrNull(it) }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) failures = 0 }
            override fun onPlayerError(error: PlaybackException) {
                // skip a song that won't load, but don't spin forever when the Archive can't be reached at all
                if (++failures < CHRISTMAS_MUSIC.size) { player.seekToNextMediaItem(); player.prepare() }
                else now = null
            }
        }
        player.addListener(listener)
        val items = CHRISTMAS_MUSIC.mapIndexed { i, s ->
            MediaItem.Builder().setUri(s.url).setMediaId(i.toString())
                .setMediaMetadata(MediaMetadata.Builder().setTitle(s.title).setArtist(s.by).build()).build()
        }
        if (Fireside.track < 0) Fireside.track = CHRISTMAS_MUSIC.indices.random()
        player.setMediaItems(items, Fireside.track, Fireside.positionMs)
        player.shuffleModeEnabled = true
        player.repeatMode = Player.REPEAT_MODE_ALL
        player.prepare()
        onDispose {
            Fireside.track = player.currentMediaItemIndex
            Fireside.positionMs = player.currentPosition
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(playing) {
        player.playWhenReady = playing
        if (playing) while (player.volume < .85f) { player.volume = (player.volume + .03f).coerceAtMost(.85f); delay(100) }
    }
    return now
}

/** Scanlines and the bright band rolling down, on the fire's own clock (three rolls a lap) so they loop with it. */
@Composable
private fun Scanlines(clock: State<Float>) {
    val p = unitPx()
    Canvas(Modifier.fillMaxSize()) {
        var y = 0f
        while (y < size.height) { drawRect(Color(0x40000000), Offset(0f, y), Size(size.width, 1.5f * p)); y += 4.5f * p }
        val top = (-140f + frac(clock.value * 3f) * (size.height / p + 140f)) * p
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color(0x0FFFFFFF), Color.Transparent), top, top + 140f * p),
            Offset(0f, top), Size(size.width, 140f * p))
    }
}

/* ------------------------------------------------------------------------------------------------ */
/* Drawing the fireplace, in mockup pixels (1280×720)                                                 */
/* ------------------------------------------------------------------------------------------------ */

/** The opening the fire sits in: straight sides with an arch over the top. */
private fun openingPath() = Path().apply {
    moveTo(280f, 630f); lineTo(280f, 400f)
    arcTo(Rect(280f, 330f, 620f, 470f), 180f, 180f, false)
    lineTo(620f, 630f); close()
}

@Composable
private fun FireplaceScene(clock: State<Float>) {
    val p = unitPx()
    // what doesn't move, drawn once
    Canvas(Modifier.fillMaxSize()) { scale(p, Offset.Zero) { drawRoom() } }
    // what does, every frame
    Canvas(Modifier.fillMaxSize()) { scale(p, Offset.Zero) { drawFire(clock.value) } }
}

private val BRICKS = listOf(Color(0xFF8E3B2A), Color(0xFF7C3324), Color(0xFF9A4632), Color(0xFF6E2E22), Color(0xFF85402E), Color(0xFF904030))

private fun DrawScope.drawRoom() {
    // the floor
    drawRect(Brush.verticalGradient(listOf(Color(0xFF1E1411), Color(0xFF0C0807)), 662f, 720f), Offset(0f, 662f), Size(1280f, 58f))
    var x = 0f
    while (x < 1280f) { drawLine(Color(0x33000000), Offset(x, 662f), Offset(x - 30f, 720f), 2f); x += 96f }

    // the brick chimney breast
    clipRect(170f, 186f, 730f, 630f) {
        drawRect(Color(0xFF3A2A26), Offset(170f, 186f), Size(560f, 444f))
        var row = 0; var y = 186f
        while (y < 630f) {
            var bx = 170f - (if (row % 2 == 0) 0f else 29f)
            var col = 0
            while (bx < 730f) {
                val c = BRICKS[Math.floorMod(row * 31 + col * 17 + row * col, BRICKS.size)]
                drawRoundRect(c, Offset(bx + 1.5f, y + 1.5f), Size(55f, 19f), CornerRadius(2f))
                drawLine(Color(0x22FFFFFF), Offset(bx + 3f, y + 3f), Offset(bx + 54f, y + 3f), 1.5f)
                bx += 58f; col++
            }
            y += 22f; row++
        }
        // lit from the fire below: darker towards the top
        drawRect(Brush.verticalGradient(listOf(Color(0x99000000), Color(0x00000000)), 186f, 520f), Offset(170f, 186f), Size(560f, 444f))
    }
    drawLine(Color(0x66000000), Offset(170f, 186f), Offset(170f, 630f), 4f)
    drawLine(Color(0x66000000), Offset(730f, 186f), Offset(730f, 630f), 4f)

    // the stone trim round the opening, and its keystone
    val opening = openingPath()
    drawPath(opening, Color(0xFF6F6960), style = Stroke(26f))
    drawPath(opening, Color(0xFF9A938A), style = Stroke(16f))
    drawPath(Path().apply { moveTo(436f, 312f); lineTo(464f, 312f); lineTo(460f, 346f); lineTo(440f, 346f); close() }, Color(0xFFA8A196))

    // the hearth
    drawRect(Brush.verticalGradient(listOf(Color(0xFF6A655E), Color(0xFF3E3B38)), 628f, 666f), Offset(150f, 628f), Size(600f, 38f))
    drawLine(Color(0x55FFFFFF), Offset(150f, 629f), Offset(750f, 629f), 2f)
    for (sx in listOf(250f, 350f, 550f, 650f)) drawLine(Color(0x44000000), Offset(sx, 632f), Offset(sx, 664f), 2f)

    // the mantel: a wooden shelf with a trim under it and two brackets
    drawRect(Brush.verticalGradient(listOf(Color(0xFF6A4428), Color(0xFF3B2414)), 146f, 186f), Offset(140f, 146f), Size(620f, 40f))
    drawRect(Color(0xFF85593A), Offset(136f, 142f), Size(628f, 7f))
    drawRect(Color(0xFF2A190E), Offset(160f, 186f), Size(580f, 9f))
    for (bx in listOf(172f, 700f)) drawRect(Brush.horizontalGradient(listOf(Color(0xFF4A2E1A), Color(0xFF2A190E)), bx, bx + 28f),
        Offset(bx, 195f), Size(28f, 34f))

    // two VIDEO FEVER tapes lying on the mantel, beside the wreath
    drawRoundRect(Color(0xFF16171C), Offset(520f, 122f), Size(124f, 20f), CornerRadius(3f))
    drawRoundRect(Color(0xFF1C1D24), Offset(528f, 104f), Size(112f, 18f), CornerRadius(3f))
    drawRect(Ink.CoverCream, Offset(532f, 127f), Size(100f, 10f))
    drawRect(Ink.CoverCream, Offset(540f, 108f), Size(88f, 9f))
    drawRect(Ink.Pink, Offset(536f, 130f), Size(56f, 4f))
    drawRect(Ink.Pink, Offset(544f, 111f), Size(50f, 3f))

    // candle sticks
    for (cx in listOf(205f, 695f)) {
        drawOval(Color(0xFFB88A3A), Offset(cx - 16f, 138f), Size(32f, 9f))
        drawRect(Brush.horizontalGradient(listOf(Color(0xFFE9D9B4), Color(0xFFFFF6DF), Color(0xFFD8C69C)), cx - 9f, cx + 9f),
            Offset(cx - 9f, 88f), Size(18f, 54f))
        drawLine(Color(0xFF2A1A10), Offset(cx, 88f), Offset(cx, 80f), 2f)
    }
}

/** A tongue of flame standing on ([cx], [by]), [h] tall, its tip leaning [dx]. */
private fun DrawScope.flame(path: Path, cx: Float, by: Float, w: Float, h: Float, dx: Float, ink: List<Color>, blend: BlendMode = BlendMode.SrcOver) {
    path.reset()
    path.moveTo(cx - w / 2, by)
    path.cubicTo(cx - w / 2, by - h * .35f, cx + dx - w * .15f, by - h * .62f, cx + dx, by - h)
    path.cubicTo(cx + dx + w * .15f, by - h * .62f, cx + w / 2, by - h * .35f, cx + w / 2, by)
    path.quadraticTo(cx, by + w * .3f, cx - w / 2, by)
    path.close()
    drawPath(path, Brush.verticalGradient(ink, by + w * .2f, by - h), blendMode = blend)
}

private fun DrawScope.tongues(list: List<Tongue>, t: Float, by: Float, ink: List<Color>, path: Path, blend: BlendMode = BlendMode.SrcOver) {
    for (g in list) {
        val h = g.h * (.74f + .15f * wave(t, g.k1, g.p1) + .11f * wave(t, g.k2, g.p2))
        val dx = g.w * .55f * wave(t, g.k3, g.p3) + g.w * .2f * wave(t, g.k2 + 3, g.p1)
        flame(path, g.x, by, g.w, h, dx, ink, blend)
    }
}

/** A log lying at ([cx], [cy]), turned [angle] degrees, its underside glowing by [glow]. */
private fun DrawScope.log(cx: Float, cy: Float, len: Float, thick: Float, angle: Float, glow: Float) {
    rotate(angle, Offset(cx, cy)) {
        val left = cx - len / 2; val top = cy - thick / 2
        drawRoundRect(Brush.verticalGradient(listOf(Color(0xFF6B4226), Color(0xFF3A2212), Color(0xFF1E1009)), top, top + thick),
            Offset(left, top), Size(len, thick), CornerRadius(thick / 2.5f))
        for (i in 0 until 4) {
            val y = top + thick * (.25f + i * .17f)
            drawLine(Color(0x55120804), Offset(left + 14f + i * 22f, y), Offset(left + len * .55f + i * 18f, y), 2f)
        }
        // embers along the underside
        drawRoundRect(Brush.verticalGradient(listOf(Color(0x00FF6A1A), Color(0xFFFF6A1A).alpha(.75f * glow)), cy, top + thick),
            Offset(left, cy), Size(len, thick / 2), CornerRadius(thick / 2.5f))
        // the sawn end, rings showing
        drawOval(Color(0xFFB0794A), Offset(left + len - thick * .45f, top), Size(thick * .7f, thick))
        drawOval(Color(0xFF7A4A28), Offset(left + len - thick * .32f, top + thick * .2f), Size(thick * .44f, thick * .6f), style = Stroke(2f))
        drawOval(Color(0xFF7A4A28), Offset(left + len - thick * .2f, top + thick * .38f), Size(thick * .2f, thick * .24f), style = Stroke(1.5f))
    }
}

/** A Christmas stocking hanging from ([x], [y]). */
private fun DrawScope.stocking(x: Float, y: Float, body: Color, stripe: Color, sway: Float) {
    rotate(sway, Offset(x, y)) {
        translate(x, y + 8f) {
            val leg = Path().apply {
                moveTo(-22f, 0f); lineTo(22f, 0f); lineTo(22f, 64f)
                cubicTo(22f, 74f, 40f, 76f, 52f, 80f); cubicTo(66f, 85f, 64f, 108f, 46f, 108f)
                lineTo(0f, 108f); cubicTo(-18f, 108f, -22f, 96f, -22f, 84f); close()
            }
            drawPath(leg, Brush.horizontalGradient(listOf(body, lerp(body, Color.Black, .25f)), -22f, 60f))
            clipPath(leg) {
                drawRect(stripe, Offset(-30f, 40f), Size(100f, 8f))
                drawRect(stripe, Offset(-30f, 54f), Size(100f, 4f))
                drawOval(Color(0xFFF4F1EA), Offset(36f, 86f), Size(34f, 28f))   // the toe
            }
            // the furry cuff
            drawRoundRect(Color(0xFFF4F1EA), Offset(-26f, -8f), Size(52f, 22f), CornerRadius(8f))
            for (i in 0 until 5) drawCircle(Color(0xFFFFFFFF), 5f, Offset(-20f + i * 10f, 13f))
        }
        drawLine(Color(0xFFB88A3A), Offset(x, y - 2f), Offset(x, y + 2f), 4f)
    }
}

private fun DrawScope.drawFire(t: Float) {
    val f = flicker(t)
    val opening = openingPath()
    val path = Path()

    // the warm light on the wall, the bricks and the floor
    drawCircle(Brush.radialGradient(listOf(Color(0xFFFF7A22).alpha(.28f * f), Color.Transparent), Offset(450f, 540f), 560f),
        560f, Offset(450f, 540f), blendMode = BlendMode.Screen)

    clipPath(opening) {
        // inside the firebox: soot-black firebrick, lit from the fire
        drawRect(Brush.verticalGradient(listOf(Color(0xFF0A0403), Color(0xFF1C0904)), 330f, 630f), Offset(270f, 320f), Size(360f, 320f))
        var y = 350f
        while (y < 630f) { drawLine(Color(0x1FFF8040), Offset(280f, y), Offset(620f, y), 1.5f); y += 24f }
        drawCircle(Brush.radialGradient(listOf(Color(0xFFFF8A2A).alpha(.6f * f), Color.Transparent), Offset(450f, 570f), 260f),
            260f, Offset(450f, 570f))

        tongues(BACK, t, 592f, BACK_INK, path)
        log(450f, 584f, 250f, 34f, 0f, f)
        for (c in COALS) {
            val heat = .5f + .5f * wave(t, c.k, c.phase)
            drawCircle(lerp(Color(0xFF5A1206), Color(0xFFFF7A1C), heat * f), c.r, Offset(c.x, c.y))
        }
        tongues(MIDDLE, t, 588f, MIDDLE_INK, path, BlendMode.Screen)
        tongues(INNER, t, 594f, INNER_INK, path, BlendMode.Screen)
        // the front logs hide where the flames start, as on a real fire
        log(400f, 604f, 200f, 32f, -8f, f)
        log(505f, 607f, 200f, 32f, 9f, f)

        // the andirons
        for (ax in listOf(318f, 582f)) {
            drawRect(Color(0xFF15151A), Offset(ax - 4f, 560f), Size(8f, 70f))
            drawCircle(Color(0xFF26262E), 9f, Offset(ax, 556f))
        }
        drawRect(Color(0xFF15151A), Offset(310f, 616f), Size(280f, 7f))

        // sparks drifting up the chimney
        for (e in EMBERS) {
            val p = frac(e.k * t + e.phase)
            val a = (1f - p).let { it * it } * (if (p < .08f) p / .08f else 1f)
            val pos = Offset(e.x + e.sway * p * wave(p, 2, e.swayPhase), 585f - p * 270f)
            drawCircle(Color(0xFFFFC04A).alpha(a), 1.2f + 2.2f * (1f - p), pos, blendMode = BlendMode.Screen)
        }
    }

    // candle flames on the mantel
    for ((i, cx) in listOf(205f, 695f).withIndex()) {
        drawCircle(Brush.radialGradient(listOf(Color(0xFFFFB84A).alpha(.35f * f), Color.Transparent), Offset(cx, 66f), 46f),
            46f, Offset(cx, 66f), blendMode = BlendMode.Screen)
        val h = 26f * (.85f + .1f * wave(t, 17 + i * 2, .2f * i) + .05f * wave(t, 29, .5f))
        flame(path, cx, 82f, 11f, h, 2.5f * wave(t, 11 + i, .3f), MIDDLE_INK)
        flame(path, cx, 82f, 6f, h * .6f, 1.5f * wave(t, 11 + i, .3f), INNER_INK)
    }

    // the wreath over the mantel
    drawCircle(Color(0xFF1B4E27), 40f, Offset(450f, 74f), style = Stroke(20f))
    for (i in 0 until 24) {
        val a = TAU * i / 24
        drawCircle(if (i % 2 == 0) Color(0xFF2B6E38) else Color(0xFF164020), 7f, Offset(450f + 40f * kotlin.math.cos(a), 74f + 40f * sin(a)))
    }
    for (i in 0 until 8) {
        val a = TAU * (i + .5f) / 8
        drawCircle(Color(0xFFD21F2C), 4f, Offset(450f + 46f * kotlin.math.cos(a), 74f + 46f * sin(a)))
    }
    for (i in 0 until 10) {
        val a = TAU * i / 10 + .3f
        val on = frac(t * (3 + i % 4) + i * .13f) < .65f
        val c = Offset(450f + 34f * kotlin.math.cos(a), 74f + 34f * sin(a))
        if (on) drawCircle(Color(0x99FFE08A), 6f, c, blendMode = BlendMode.Screen)
        drawCircle(if (on) Color(0xFFFFF2B0) else Color(0xFF7A6A3A), 2.4f, c)
    }
    val bow = Color(0xFFC8202E)
    drawPath(Path().apply { moveTo(450f, 112f); lineTo(424f, 100f); lineTo(426f, 126f); close() }, bow)
    drawPath(Path().apply { moveTo(450f, 112f); lineTo(476f, 100f); lineTo(474f, 126f); close() }, bow)
    drawPath(Path().apply { moveTo(446f, 114f); lineTo(436f, 142f); lineTo(444f, 138f); lineTo(450f, 116f); close() }, bow)
    drawPath(Path().apply { moveTo(454f, 114f); lineTo(464f, 142f); lineTo(456f, 138f); lineTo(450f, 116f); close() }, bow)
    drawCircle(Color(0xFF9A1622), 7f, Offset(450f, 112f))

    // stockings, swaying a touch in the warm air
    stocking(250f, 192f, Color(0xFFC62828), Color(0xFFF4F1EA), 1.8f * wave(t, 2, 0f))
    stocking(450f, 192f, Color(0xFF2E7D32), Color(0xFFC62828), 1.8f * wave(t, 2, .33f))
    stocking(650f, 192f, Color(0xFFC62828), Color(0xFF2E7D32), 1.8f * wave(t, 2, .66f))

    // the garland along the mantel, and its lights twinkling
    val garland = Path().apply {
        moveTo(146f, 188f)
        for (i in 0 until 6) quadraticTo(146f + 101f * i + 50.5f, 236f, 146f + 101f * (i + 1), 188f)
    }
    drawPath(garland, Color(0xFF173F20), style = Stroke(20f, cap = StrokeCap.Round))
    drawPath(garland, Color(0xFF2A6A36), style = Stroke(10f, cap = StrokeCap.Round))
    var bulb = 0
    for (i in 0 until 6) for (s in listOf(.12f, .37f, .63f, .88f)) {
        val x = 146f + 101f * (i + s)
        val y = 188f + 96f * s * (1 - s)
        val leaf = Offset(x - 12f, y - 2f)
        drawCircle(Color(0xFF3E8A48), 3f, leaf)
        val on = frac(t * (3 + bulb % 5) + bulb * .137f) < .7f
        val ink = BULB_INK[bulb % BULB_INK.size]
        if (on) drawCircle(ink.alpha(.45f * f.coerceAtMost(1f)), 13f, Offset(x, y + 10f), blendMode = BlendMode.Screen)
        drawRect(Color(0xFF2A2A2A), Offset(x - 3f, y + 1f), Size(6f, 5f))
        drawOval(if (on) ink else lerp(ink, Color.Black, .6f), Offset(x - 4.5f, y + 5f), Size(9f, 13f))
        bulb++
    }
}
