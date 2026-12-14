package org.vhsfever.tv

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Plays one tape, with an old VCR's front panel for the controls (see Vcr.kt). If the file won't play
 * (or plays with no picture), it moves on to the next copy of the same recording and says so on screen.
 * The picture can be set to fill the screen in different ways (aspect) and zoomed in; both are kept per tape.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer
    private lateinit var view: PlayerView
    private lateinit var frame: FrameLayout
    private lateinit var banner: TextView
    private lateinit var vcr: VcrState
    private val prefs by lazy { getSharedPreferences("positions", MODE_PRIVATE) }
    private val picture by lazy { getSharedPreferences("picture", MODE_PRIVATE) }

    private lateinit var title: String
    private lateinit var fileId: String
    private lateinit var urls: List<String>
    private lateinit var formats: List<String>
    private var names: List<String> = emptyList()
    /** Multi-disc set: source indexes that are Disc 1, 2, ... in order (empty = not a set). */
    private var discs: List<Int> = emptyList()
    private var discPos = 0
    private var changingDisc = androidx.compose.runtime.mutableStateOf<Pair<Int, Int>?>(null)
    private var startWatchdog: kotlinx.coroutines.Job? = null
    private var audioRetryDone = false
    private var index = 0
    private val problems = mutableListOf<String>()
    private var videoCheckDone = false
    /** Whether this file's sound track has been checked for English yet. */
    private var audioCheckDone = false
    private var audioRefs = listOf<Pair<Tracks.Group, Int>>()
    private var subRefs = listOf<Pair<Tracks.Group, Int>>()
    /** A key whose press we used (e.g. to bring up the deck), so its release doesn't also press a button. */
    private var swallowUp = -1
    /** Which loading screen this movie gets: the rewinding tape or the tape going into the VCR. */
    private val look = LoadingLook.entries.random()
    /** A DVD gets a disc instead: the tray sliding out, or the disc spinning up. */
    private val discLook = DiscLook.entries.random()
    private val dvdBase by lazy { intent.getBooleanExtra("dvd", false) }
    private val dvd get() = dvdBase || urls.getOrNull(index)?.let { isIsoUrl(it) } == true ||
        names.any { it.endsWith(".iso", true) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        title = intent.getStringExtra("title") ?: ""
        fileId = intent.getStringExtra("fileId") ?: ""
        urls = intent.getStringArrayListExtra("urls") ?: arrayListOf()
        formats = intent.getStringArrayListExtra("formats") ?: arrayListOf()
        names = intent.getStringArrayListExtra("names") ?: arrayListOf()
        discs = names.withIndex().mapNotNull { (i, n) ->
            if (!n.endsWith(".iso", true)) null
            else Regex("(?i)(?:_D|DISC[ _-]?)(\\d+)").find(n)?.groupValues?.get(1)?.toIntOrNull()?.let { it to i }
        }.sortedBy { it.first }.map { it.second }.takeIf { it.size > 1 } ?: emptyList()
        discPos = discs.indexOf(0).takeIf { it >= 0 } ?: 0
        val dm = resources.displayMetrics
        Ui.fit(dm.widthPixels / dm.density, dm.heightPixels / dm.density)

        vcr = VcrState(title).apply {
            aspect = Aspect.entries.firstOrNull { it.name == picture.getString("$fileId:aspect", null) } ?: Aspect.Auto
            zoom = picture.getInt("$fileId:zoom", 100).takeIf { it in ZOOMS } ?: 100
        }

        val http = DefaultHttpDataSource.Factory()
            .setUserAgent("VHS-FEVER-TV")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20000)
            .setReadTimeoutMs(30000)
        // Hardware decoders first, except Dolby-class audio, which TVs claim
        // to handle and then fail on: that goes to the FFmpeg software
        // decoder (see AudioDecoders.kt).
        player = ExoPlayer.Builder(this)
            .setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder()
                .setBufferDurationsMs(15000, 60000, 1500, 3000)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build())
            .setRenderersFactory(FeverRenderersFactory(this, downmix = !Prefs.bool(this, "surround", false)).setEnableDecoderFallback(true)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON))
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .build()
        // English sound first, even when it isn't the file's first track (e.g. a dubbed tape with the original second)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguages("en")
            .setPreferredTextLanguages("en")
            .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, !Prefs.bool(this, "subtitles", false))
            .build()

        // The picture is sized by us (aspect × zoom) and may be bigger than the screen; the frame crops it.
        view = PlayerView(this).apply {
            player = this@PlayerActivity.player
            useController = false
            keepScreenOn = true
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)  // our own animations instead (Loading.kt)
            isFocusable = false
        }
        frame = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            clipChildren = true
            addView(view, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> layoutVideo() }
        }
        banner = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 20f; typeface = Typeface.DEFAULT_BOLD
            setBackgroundColor(0xCC000000.toInt()); gravity = Gravity.CENTER
            setPadding(48, 32, 48, 32); visibility = View.GONE
        }
        val deck = ComposeView(this).apply {
            setContent {
                StoreTheme {
                  Box(Modifier.fillMaxSize()) {
                    // DVD bitmap subtitles, scaled from disc coordinates (720 wide).
                    var sub by remember { mutableStateOf<DiscSubtitle?>(null) }
                    LaunchedEffect(Unit) {
                        while (true) {
                            val cur = discSubtitle(urls.getOrNull(index) ?: "")
                            val posUs = player.currentPosition * 1000
                            sub = cur?.takeIf { posUs in it.startUs until it.endUs }
                            delay(100)
                        }
                    }
                    sub?.let { ds ->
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
                    // full screen until the first picture, then a small tape whenever it stops to load more
                    // The deck stays reachable while loading, so audio/subtitle
                    // tracks can be changed on a disc that won't start.
                    val starting = !vcr.started && !vcr.gaveUp && vcr.menu == null && !vcr.visible
                    val cover by animateFloatAsState(if (starting) 1f else 0f, tween(if (starting) 0 else 450), label = "loading")
                    val change = changingDisc.value
                    if (change != null) DiscChangeScreen(change.first, change.second, discs.size)
                    else if (cover > 0f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = cover }) { if (dvd) DiscLoadingScreen(discLook) else LoadingScreen(look) }
                    else if (vcr.loading && !vcr.ended && !vcr.stopped && !vcr.gaveUp) { if (dvd) BufferingDisc() else BufferingTape() }
                    VcrOverlay(vcr, actions())
                    // the tape counter
                    LaunchedEffect(Unit) {
                        while (true) {
                            vcr.positionMs = player.currentPosition
                            vcr.durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
                            delay(250)
                        }
                    }
                    // the deck tucks away after a few seconds of playing with nothing pressed
                    LaunchedEffect(vcr.touched, vcr.visible, vcr.playing, vcr.menu, vcr.loading, vcr.stopped, vcr.ended) {
                        if (vcr.visible && vcr.playing && !vcr.stopped && !vcr.ended && vcr.menu == null && !vcr.loading) {
                            delay(5000); vcr.visible = false
                        }
                    }
                  }
                }
            }
        }
        val root = FrameLayout(this)
        root.addView(frame, ViewGroup.LayoutParams(-1, -1))
        root.addView(deck, ViewGroup.LayoutParams(-1, -1))
        root.addView(banner, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        setContentView(root)

        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val msg = generateSequence(error.cause) { it.cause }.mapNotNull { it.message }.joinToString(" ")
                tryNext(when {
                    "copy-protected" in msg -> "this disc is copy-protected (CSS) and needs a clean copy"
                    "403" in msg -> "the Archive refused it (403) — it may have been removed"
                    "404" in msg -> "it's gone from the Archive (404)"
                    error.errorCodeName.contains("IO") -> "the Archive didn't answer"
                    else -> "it won't play on this TV"
                })
            }
            override fun onRenderedFirstFrame() { vcr.started = true }
            override fun onTracksChanged(tracks: Tracks) {
                readTracks(tracks)
                pickEnglish(tracks)
                // a tape with sound but no picture never draws a first frame
                if (tracks.groups.isNotEmpty() && tracks.groups.none { it.type == C.TRACK_TYPE_VIDEO }) vcr.started = true
                if (videoCheckDone || tracks.groups.isEmpty()) return
                val video = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                if (video.isEmpty()) return
                videoCheckDone = true
                if (video.none { it.isSupported }) {
                    val fmt = video.firstOrNull()?.getTrackFormat(0)?.sampleMimeType ?: "unknown"
                    tryNext("this TV can’t decode the picture ($fmt)")
                }
            }
            override fun onVideoSizeChanged(videoSize: VideoSize) { layoutVideo() }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { vcr.playing = playWhenReady }
            override fun onPlaybackStateChanged(state: Int) {
                vcr.loading = state == Player.STATE_BUFFERING || state == Player.STATE_IDLE
                vcr.ended = state == Player.STATE_ENDED
                if (state == Player.STATE_READY) banner.visibility = View.GONE
                if (state == Player.STATE_ENDED) {
                    if (discs.isNotEmpty() && discPos + 1 < discs.size && changingDisc.value == null) {
                        // next disc of the set: swap animation, then play it
                        val from = discPos + 1; discPos++
                        changingDisc.value = from to discPos + 1
                        prefs.edit().putInt("$fileId:disc", discPos).putLong(fileId, 0L).apply()
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                            changingDisc.value = null
                            start(discs[discPos], resume = false)
                        }, 3700)
                    } else {
                        prefs.edit().remove(fileId).remove("$fileId:dur").remove("$fileId:at").remove("$fileId:disc").apply(); vcr.show("eject")
                    }
                }
            }
        })
        val from = intent.getLongExtra("startMs", -1L)
        if (from >= 0) start(0, resume = false, fromMs = from)
        else if (discs.isNotEmpty() && Prefs.bool(this, "resume", true)) {
            discPos = prefs.getInt("$fileId:disc", 0).coerceIn(0, discs.size - 1)
            start(discs[discPos], resume = true)
        } else start(0, resume = true)
        vcr.show("pause")
    }

    private fun actions() = VcrActions(
        play = { playTape() },
        pause = { player.pause() },
        stop = { player.pause(); vcr.stopped = true },
        rew = { seekBy(-10_000); vcr.flash("◀◀ REW") },
        ff = { seekBy(10_000); vcr.flash("FF ▶▶") },
        eject = { finish() },
        seekBy = { seekBy(it) },
        aspect = { a -> vcr.aspect = a; picture.edit().putString("$fileId:aspect", a.name).apply(); layoutVideo() },
        zoom = { z -> vcr.zoom = z; picture.edit().putInt("$fileId:zoom", z).apply(); layoutVideo() },
        audio = { id ->
            val disc = discAudioTracks(urls.getOrNull(index) ?: "")
            if (disc.size > 1 && id in disc.indices) {
                // DVD track switch: point the extractor at that substream and
                // restart the disc where it was.
                setDiscAudio(urls[index], disc[id].substream)
                val pos = player.currentPosition
                start(index, resume = false, fromMs = pos)
                vcr.audio = disc.mapIndexed { i, t -> TrackChoice(i, t.label.uppercase(), t.detail, i == id) }
            } else audioRefs.getOrNull(id)?.let { (g, i) -> choose(C.TRACK_TYPE_AUDIO, g, i) }
        },
        title = { id ->
            setDiscTitle(urls[index], id)
            vcr.titles = discTitles(urls[index]).map { t ->
                TrackChoice(t.index, t.label.uppercase(),
                    t.durationSec?.let { "%d MIN".format(it / 60) } ?: "", t.index == id)
            }
            start(index, resume = false, fromMs = 0)
        },
        subs = { id ->
            val disc = discSubTracks(urls.getOrNull(index) ?: "")
            if (disc.isNotEmpty()) {
                setDiscSub(urls[index], id?.let { disc.getOrNull(it)?.substream })
                val pos = player.currentPosition
                start(index, resume = false, fromMs = pos)
                vcr.subs = disc.mapIndexed { i, t ->
                    TrackChoice(i, t.label.uppercase(), if (t.forced) "FORCED" else "", i == id)
                }
            } else {
                val ref = id?.let { subRefs.getOrNull(it) }
                if (ref == null) player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                else choose(C.TRACK_TYPE_TEXT, ref.first, ref.second)
            }
        },
    )

    private fun playTape() {
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        vcr.stopped = false
        player.play()
    }

    private fun seekBy(ms: Long) {
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: Long.MAX_VALUE
        val to = (player.currentPosition + ms).coerceIn(0L, dur)
        player.seekTo(to)
        vcr.positionMs = to
    }

    private fun choose(type: Int, g: Tracks.Group, i: Int) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(type, false)
            .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
            .build()
    }

    /**
     * Once per file: if the English sound isn't the one playing, switch to it. Files whose tracks carry a
     * language tag are already handled by the preferred language; this also catches tracks that are only
     * named ("English", "Inglês", "Original") without a tag. Picking a track in the AUDIO menu still wins.
     */
    private fun pickEnglish(tracks: Tracks) {
        if (audioCheckDone) return
        val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (audio.isEmpty()) return
        audioCheckDone = true
        if (audio.sumOf { it.length } < 2) return
        fun english(f: Format): Boolean {
            val lang = f.language?.lowercase()?.substringBefore('-')
            if (lang == "en" || lang == "eng") return true
            val label = f.label?.lowercase() ?: return false
            return Regex("\\b(english|eng|ingl[eê]s|ingles|anglais|englisch|inglese|original)\\b").containsMatchIn(label)
        }
        val pairs = audio.flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { g to it } }
        val playing = pairs.firstOrNull { (g, i) -> g.isTrackSelected(i) }
        if (playing != null && english(playing.first.getTrackFormat(playing.second))) return
        val en = pairs.firstOrNull { (g, i) -> english(g.getTrackFormat(i)) } ?: return
        choose(C.TRACK_TYPE_AUDIO, en.first, en.second)
    }

    /** The sound tracks and subtitles on this file, for the AUDIO and SUBTITLES menus. */
    private fun readTracks(tracks: Tracks) {
        fun lang(f: Format) = f.language?.takeIf { it.isNotBlank() && it != "und" }?.let { Locale(it).displayLanguage.uppercase() }
        val audio = mutableListOf<TrackChoice>(); val aRefs = mutableListOf<Pair<Tracks.Group, Int>>()
        val subs = mutableListOf<TrackChoice>(); val sRefs = mutableListOf<Pair<Tracks.Group, Int>>()
        for (g in tracks.groups) for (i in 0 until g.length) {
            if (!g.isTrackSupported(i)) continue
            val f = g.getTrackFormat(i)
            when (g.type) {
                C.TRACK_TYPE_AUDIO -> {
                    val ch = when (f.channelCount) { 1 -> "MONO"; 2 -> "STEREO"; 6 -> "5.1"; 8 -> "7.1"; Format.NO_VALUE -> "SOUND"; else -> "${f.channelCount} CH" }
                    audio += TrackChoice(aRefs.size, f.label?.uppercase() ?: lang(f) ?: "TRACK ${aRefs.size + 1}", ch, g.isTrackSelected(i))
                    aRefs += g to i
                }
                C.TRACK_TYPE_TEXT -> {
                    subs += TrackChoice(sRefs.size, f.label?.uppercase() ?: lang(f) ?: "SUBTITLES ${sRefs.size + 1}", lang(f) ?: "", g.isTrackSelected(i))
                    sRefs += g to i
                }
            }
        }
        audioRefs = aRefs; subRefs = sRefs
        val disc = discAudioTracks(urls.getOrNull(index) ?: "")
        vcr.audio = if (disc.size > 1) disc.mapIndexed { i, t ->
            TrackChoice(i, t.label.uppercase(), t.detail, t.substream == discAudioSelected(urls[index]))
        } else audio
        val discSubsList = discSubTracks(urls.getOrNull(index) ?: "")
        vcr.subs = if (discSubsList.isNotEmpty()) discSubsList.mapIndexed { i, t ->
            TrackChoice(i, t.label.uppercase(), if (t.forced) "FORCED" else "",
                t.substream == discSubSelected(urls[index]))
        } else subs
        vcr.titles = discTitles(urls.getOrNull(index) ?: "").map { t ->
            TrackChoice(t.index, t.label.uppercase(),
                t.durationSec?.let { "%d MIN".format(it / 60) } ?: "",
                t.index == discTitleSelected(urls[index]))
        }
    }

    /**
     * Sizes the picture: AUTO keeps the file's own shape, 4:3 and 16:9 force that shape (16:9 stretches a 4:3
     * tape across the screen), FILL fills the whole screen and crops what doesn't fit. Zoom then enlarges it.
     */
    private fun layoutVideo() {
        val fw = frame.width; val fh = frame.height
        if (fw <= 0 || fh <= 0) return
        val v = player.videoSize
        val own = if (v.width > 0 && v.height > 0) v.width * v.pixelWidthHeightRatio / v.height else 4f / 3f
        val shape = when (vcr.aspect) { Aspect.Four3 -> 4f / 3f; Aspect.Wide -> 16f / 9f; else -> own }
        val screen = fw.toFloat() / fh
        val cover = vcr.aspect == Aspect.Fill
        var w: Float; var h: Float
        if ((shape > screen) != cover) { w = fw.toFloat(); h = w / shape } else { h = fh.toFloat(); w = h * shape }
        val z = vcr.zoom / 100f
        w *= z; h *= z
        val lp = view.layoutParams as FrameLayout.LayoutParams
        val nw = w.roundToInt(); val nh = h.roundToInt()
        if (lp.width != nw || lp.height != nh) {
            view.layoutParams = FrameLayout.LayoutParams(nw, nh, Gravity.CENTER)
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val code = e.keyCode
        if (!down && code == swallowUp) { swallowUp = -1; return true }
        // While the loading screen covers everything, Back leaves and the other keys wait.
        if (!vcr.started && !vcr.gaveUp) {
            if (code == KeyEvent.KEYCODE_BACK && down && e.repeatCount == 0) finish()
            return true
        }
        fun used(block: () -> Unit): Boolean { if (down) { if (e.repeatCount == 0) swallowUp = code; block() }; return true }
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK ->
                return used { if (e.repeatCount == 0) { if (player.playWhenReady && !vcr.stopped) player.pause() else playTape(); vcr.show() } }
            KeyEvent.KEYCODE_MEDIA_PLAY -> return used { if (e.repeatCount == 0) { playTape(); vcr.show() } }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> return used { if (e.repeatCount == 0) { player.pause(); vcr.show() } }
            KeyEvent.KEYCODE_MEDIA_STOP -> return used { if (e.repeatCount == 0) { player.pause(); vcr.stopped = true; vcr.show("play") } }
            KeyEvent.KEYCODE_MEDIA_REWIND -> return used { seekBy(-10_000); vcr.flash("◀◀ REW") }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> return used { seekBy(10_000); vcr.flash("FF ▶▶") }
            KeyEvent.KEYCODE_BACK -> {
                // Back closes a menu, then tucks the deck away, then leaves.
                if (vcr.menu != null) return used { if (e.repeatCount == 0) { vcr.menu = null; vcr.touched++ } }
                if (vcr.visible && !vcr.ended) return used { if (e.repeatCount == 0) vcr.visible = false }
            }
        }
        if (!vcr.visible) {
            val dpad = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_DPAD_UP ||
                code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
            if (dpad) return used {
                when (code) {
                    // Left/Right while watching jump back/ahead 10 seconds, with the tape bar showing where you are
                    KeyEvent.KEYCODE_DPAD_LEFT -> { seekBy(-10_000); vcr.show("bar") }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { seekBy(10_000); vcr.show("bar") }
                    else -> if (e.repeatCount == 0) vcr.show(if (player.playWhenReady && !vcr.stopped) "pause" else "play")
                }
            }
        } else vcr.touched++
        return super.dispatchKeyEvent(e)
    }

    private fun start(i: Int, resume: Boolean, fromMs: Long = 0L) {
        index = i
        videoCheckDone = false
        audioCheckDone = false
        vcr.started = false
        if (isIsoUrl(urls[i])) player.setMediaSource(isoMediaSource(urls[i]))
        else player.setMediaItem(MediaItem.fromUri(urls[i]))
        val pos = if (resume && Prefs.bool(this, "resume", true)) prefs.getLong(fileId, 0L) else fromMs
        if (pos > 0) player.seekTo(pos)
        player.prepare()
        player.playWhenReady = true
        // Stuck-loading watchdog: a disc/file that never draws a frame shouldn't
        // sit on the loading screen forever — say so and try the next copy.
        startWatchdog?.cancel()
        val startedIndex = i
        startWatchdog = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
            // The disc's audio/subtitle tables are known as soon as the disc
            // is probed, long before tracks change — fill the menus during
            // loading so a stuck disc's track can still be changed.
            repeat(15) {
                delay(2000)
                if (vcr.started || index != startedIndex) return@launch
                val disc = discAudioTracks(urls[startedIndex])
                if (disc.size > 1) vcr.audio = disc.mapIndexed { i, t ->
                    TrackChoice(i, t.label.uppercase(), t.detail, t.substream == discAudioSelected(urls[startedIndex]))
                }
            }
            delay(0)
            if (!vcr.started && !vcr.gaveUp && index == startedIndex) {
                // A 5.1 track can wedge some boxes before the first frame
                // (AM9 Pro). Retry the same disc on its stereo track once.
                val url = urls[startedIndex]
                val tracks = discAudioTracks(url)
                val current = tracks.firstOrNull { it.substream == discAudioSelected(url) }
                val stereo = tracks.filter { it.normal && it.channels <= 2 }
                    .firstOrNull { it.substream != current?.substream }
                if (isIsoUrl(url) && current != null && current.channels > 2 && stereo != null && !audioRetryDone) {
                    audioRetryDone = true
                    setDiscAudio(url, stereo.substream)
                    showBanner("Still loading — retrying with stereo sound…")
                    start(startedIndex, resume = false, fromMs = player.currentPosition)
                } else tryNext("still loading after 30 seconds")
            }
        }
    }

    private fun tryNext(reason: String) {
        problems += (if (index == 0) (if (dvd) "The disc" else "The tape") else "Backup copy $index") + ": $reason"
        val pos = player.currentPosition
        val next = (index + 1 until urls.size).firstOrNull { it !in discs || it == index }
        if (next != null) {
            showBanner("Couldn’t play that file ($reason).\nTrying another version…")
            Toast.makeText(this, "Switching to backup copy", Toast.LENGTH_SHORT).show()
            start(next, resume = false)
            if (pos > 0) player.seekTo(pos)
        } else {
            player.stop()
            vcr.gaveUp = true
            showBanner((if (dvd) "This disc won’t play on this TV." else "This tape won’t play on this TV.") + "\n\n" + problems.joinToString("\n"))
            vcr.show("eject")
        }
    }

    private fun showBanner(text: String) { banner.text = text; banner.visibility = View.VISIBLE }

    override fun onPause() {
        super.onPause()
        if (player.playbackState != Player.STATE_ENDED && player.currentPosition > 30_000) {
            // where you stopped, how long the tape is, and when — the store's Continue Watching shelf uses all three
            val e = prefs.edit().putLong(fileId, player.currentPosition).putInt("$fileId:disc", discPos)
                .putLong("$fileId:at", System.currentTimeMillis())
            player.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let { e.putLong("$fileId:dur", it) }
            e.apply()
        }
        player.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        player.release()
    }

    companion object {
        /**
         * [startMs] ≥ 0 starts there (e.g. where the little TV preview was); otherwise resumes where you stopped.
         * [startSource] is the version Brian picked on the movie page: it plays first, the rest stay
         * behind it as fallbacks in case it won't play.
         */
        fun intent(ctx: Context, title: String, tape: Tape, startMs: Long = -1L, startSource: Int = 0): Intent {
            val ordered = tape.sources.drop(startSource) + tape.sources.take(startSource)
            return Intent(ctx, PlayerActivity::class.java)
                .putExtra("startMs", startMs)
                .putExtra("title", title)
                .putExtra("fileId", tape.fileId)
                .putExtra("dvd", tape.media == "DVD")
                .putStringArrayListExtra("urls", ArrayList(ordered.map { it.url }))
                .putStringArrayListExtra("formats", ArrayList(ordered.map { it.format }))
                .putStringArrayListExtra("names", ArrayList(ordered.map { it.name }))
        }
    }
}
