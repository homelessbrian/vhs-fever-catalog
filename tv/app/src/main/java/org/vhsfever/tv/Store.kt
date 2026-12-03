package org.vhsfever.tv

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.delay
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import coil.compose.AsyncImage
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text

sealed interface Section {
    data object Home : Section
    data object Browse : Section
    data object Genres : Section
    data class Genre(val name: String) : Section
    data object NewArrivals : Section
    data object Watchlist : Section
    data object Search : Section
    data object Curtain : Section
    data object Settings : Section
}

private data class NavItem(val label: String, val section: Section, val icon: ImageVector)

/** How far page content indents from the left: 232 with the menu showing, 24 with it hidden. */
internal val LocalStartPad = staticCompositionLocalOf { 232 }

private fun icon(build: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) = ImageVector.Builder(
    defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
).path(stroke = SolidColor(Color.White), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round,
    strokeLineJoin = StrokeJoin.Round, fill = null, pathBuilder = build).build()

private val NAV = listOf(
    NavItem("Home", Section.Home, icon { moveTo(3f, 11f); lineTo(12f, 3f); lineTo(21f, 11f); moveTo(5f, 10f); verticalLineTo(20f); horizontalLineTo(19f); verticalLineTo(10f); moveTo(10f, 20f); verticalLineTo(14f); horizontalLineTo(14f); verticalLineTo(20f) }),
    NavItem("Browse All", Section.Browse, icon { for ((x, y) in listOf(3f to 4f, 13f to 4f, 3f to 13f, 13f to 13f)) { moveTo(x, y); horizontalLineTo(x + 8); verticalLineTo(y + 7); horizontalLineTo(x); close() } }),
    NavItem("Genres", Section.Genres, icon { moveTo(3f, 9f); horizontalLineTo(21f); verticalLineTo(20f); horizontalLineTo(3f); close(); moveTo(3f, 9f); lineTo(5f, 4f); lineTo(9f, 5f); lineTo(7f, 9f); moveTo(9f, 5f); lineTo(13f, 6f); lineTo(11f, 10f); moveTo(13f, 6f); lineTo(17f, 7f); lineTo(15f, 11f) }),
    NavItem("New Arrivals", Section.NewArrivals, icon { moveTo(12f, 3f); verticalLineTo(7f); moveTo(12f, 17f); verticalLineTo(21f); moveTo(3f, 12f); horizontalLineTo(7f); moveTo(17f, 12f); horizontalLineTo(21f); moveTo(6f, 6f); lineTo(8.5f, 8.5f); moveTo(15.5f, 15.5f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(15.5f, 8.5f); moveTo(8.5f, 15.5f); lineTo(6f, 18f) }),
    NavItem("My Watchlist", Section.Watchlist, icon { moveTo(6f, 3f); horizontalLineTo(18f); verticalLineTo(21f); lineTo(12f, 17f); lineTo(6f, 21f); close() }),
    NavItem("Search", Section.Search, icon { moveTo(18f, 11f); arcTo(7f, 7f, 0f, true, true, 4f, 11f); arcTo(7f, 7f, 0f, true, true, 18f, 11f); moveTo(16.5f, 16.5f); lineTo(21f, 21f) }),
    // The back room: two curtain drapes hanging from a rod.
    NavItem("Red Curtain", Section.Curtain, icon { moveTo(3f, 4f); horizontalLineTo(21f); moveTo(5f, 4f); curveTo(5f, 11f, 7f, 16f, 11f, 20f); horizontalLineTo(5f); close(); moveTo(19f, 4f); curveTo(19f, 11f, 17f, 16f, 13f, 20f); horizontalLineTo(19f); close() }),
    NavItem("Settings", Section.Settings, icon { moveTo(15f, 12f); arcTo(3f, 3f, 0f, true, true, 9f, 12f); arcTo(3f, 3f, 0f, true, true, 15f, 12f); moveTo(12f, 2f); verticalLineTo(5f); moveTo(12f, 19f); verticalLineTo(22f); moveTo(2f, 12f); horizontalLineTo(5f); moveTo(19f, 12f); horizontalLineTo(22f); moveTo(5f, 5f); lineTo(7f, 7f); moveTo(17f, 17f); lineTo(19f, 19f); moveTo(19f, 5f); lineTo(17f, 7f); moveTo(7f, 17f); lineTo(5f, 19f) }),
)

/** The tilted VHS FEVER sign in the top-left corner. */
@Composable
fun LogoBadge(modifier: Modifier = Modifier) {
    Column(modifier.width(196.px).rotate(-3f).shadow(9.px, RoundedCornerShape(10.px))
        .background(Brush.linearGradient(listOf(Ink.BadgeTop, Ink.BadgeBottom), Offset.Zero, Offset(200f, 400f)), RoundedCornerShape(10.px))
        .border(3.px, Ink.Gold, RoundedCornerShape(10.px))
        .padding(start = 10.px, end = 10.px, top = 9.px, bottom = 10.px)) {
        FitText("VHS FEVER", style = TextStyle(fontFamily = Type.Oswald, fontWeight = FontWeight.Bold, fontSize = 35.fs, lineHeight = 35.fs,
            letterSpacing = 1f.fs, color = Ink.Gold, shadow = Shadow(Ink.BadgeShadow, Offset(3f, 3f), 0f)))
        FitText("THE VIDEO RENTAL STORE", modifier = Modifier.padding(top = 3.px), style = TextStyle(fontFamily = Type.Condensed,
            fontWeight = FontWeight.Bold, fontSize = 13.fs, letterSpacing = 1.8f.fs, color = Color.White))
        Box(Modifier.padding(top = 5.px).fillMaxWidth().height(4.px).background(Ink.Pink, RoundedCornerShape(2.px)))
    }
}

/** Grain over the whole picture, like the mockups. */
@Composable
fun Grain() {
    Image(painterResource(R.drawable.grain), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = 0.18f)
}

/*
 * Highlight rules, used on every screen:
 *  - where you are (focused): solid gold with dark text, a little bigger. Pictures (boxes, tiles, spines,
 *    the TV) get a gold ring and glow and lift instead, since they can't be filled.
 *  - chosen but you're elsewhere (the current menu page, the current box view, the current tape): gold tint, gold text.
 *  - everything else: dark with white text.
 */
object Hi {
    val tint = Ink.Gold.alpha(0.2f)
    val ring = 3
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun StoreScreen(
    catalog: Catalog, section: Section, status: String, watchlist: Set<String>, restoreKey: String?,
    onSection: (Section) -> Unit, onOpen: (Title) -> Unit, onRefresh: () -> Unit,
    update: Updater.State = Updater.State.Idle, onCheckUpdate: () -> Unit = {},
    curtainPinSet: Boolean = false, onCurtainPin: (String) -> Boolean = { false }, onCurtainReset: () -> Unit = {},
    restoreGenre: String? = null,
    continueWatching: List<Pair<Title, Float>> = emptyList(),
) {
    val nav = remember { StoreNav() }
    var menuHidden by remember { mutableStateOf(false) }
    // Back brings the menu back while it's hidden (and only then: otherwise Back keeps its usual job)
    androidx.activity.compose.BackHandler(enabled = menuHidden) { menuHidden = false }
    var wasHidden by remember { mutableStateOf(false) }
    LaunchedEffect(menuHidden) {
        if (menuHidden) { wasHidden = true; repeat(10) { if (nav.enterPage()) return@LaunchedEffect; delay(50) } }
        else if (wasHidden) { wasHidden = false; runCatching { nav.rail.requestFocus() } }
    }
    CompositionLocalProvider(LocalNav provides nav, LocalStartPad provides if (menuHidden) 24 else 232) {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Ink.NavyTop, 0.6f to Ink.Navy))) {
        when (section) {
            Section.Home -> HomeContent(catalog, restoreKey, onOpen, onSection, continueWatching)
            Section.Browse -> GridContent("Browse All", "Every tape in the store", catalog.titles, restoreKey, onOpen)
            Section.Genres -> GenresContent(catalog, restoreGenre, onSection)
            is Section.Genre -> ShelfPage(section.name, catalog.shelfTitles(section.name), restoreKey, onOpen)
            Section.NewArrivals -> GridContent("New Arrivals", "Newest tapes marked good", catalog.newArrivals, restoreKey, onOpen)
            Section.Watchlist -> GridContent("My Watchlist", "Tapes you saved for later",
                catalog.titles.filter { it.key in watchlist }, restoreKey, onOpen,
                empty = "Nothing saved yet. Press + WATCHLIST on a tape to keep it here.")
            Section.Search -> SearchContent(catalog, restoreKey, onOpen)
            Section.Curtain -> if (Curtain.open) {
                Column(Modifier.fillMaxSize()) {
                    GridContent("Behind the Red Curtain", "Adult tapes · 18+", catalog.curtain, restoreKey, onOpen,
                        empty = "No adult tapes marked good yet. Review them in the phone app, behind its curtain.")
                }
                Row(Modifier.align(Alignment.TopEnd).padding(top = 40.px, end = 40.px), horizontalArrangement = Arrangement.spacedBy(12.px)) {
                    OutlineButton("CLOSE THE CURTAIN", onClick = { Curtain.open = false })
                    OutlineButton("CHANGE PIN", onClick = onCurtainReset)
                }
            } else PinPad(curtainPinSet, onCurtainPin)
            Section.Settings -> SettingsContent(catalog, status, onRefresh, update, onCheckUpdate)
        }
        if (!menuHidden) LogoBadge(Modifier.offset(18.px, 16.px))
        // Coming back to the menu lands on the page you're on, not wherever the remote happens to point.
        // Right from the menu goes back to the box you came from (see Nav.kt).
        if (!menuHidden) Column(Modifier.offset(16.px, 140.px).width(204.px).focusRestorer { nav.rail }
            .onPreviewKeyEvent { e -> e.key == Key.DirectionRight && e.type == KeyEventType.KeyDown && nav.enterPage() }
            .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(4.px)) {
            NAV.forEachIndexed { i, n ->
                val selected = when (section) { is Section.Genre -> n.section == Section.Genres; else -> n.section == section }
                val ends = Modifier.focusProperties {
                    if (i == 0) up = FocusRequester.Cancel
                    if (i == NAV.lastIndex) down = FocusRequester.Cancel
                    left = FocusRequester.Cancel
                }
                RailButton(n, selected, if (selected) ends.focusRequester(nav.rail) else ends) { onSection(n.section) }
            }
            RailButton(NavItem("Hide Menu", section, icon { moveTo(15f, 5f); lineTo(8f, 12f); lineTo(15f, 19f); moveTo(20f, 5f); lineTo(13f, 12f); lineTo(20f, 19f) }),
                false, Modifier.focusProperties { down = FocusRequester.Cancel; left = FocusRequester.Cancel }) { menuHidden = true }
        }
        if (status.isNotBlank() && section != Section.Settings) {
            Text(status, modifier = Modifier.align(Alignment.BottomStart).padding(start = 22.px, bottom = 18.px).width(200.px),
                style = TextStyle(fontFamily = Type.Mono, fontSize = 11.fs, color = Ink.Gold))
        }
        // no full-screen grain over the shelves: blending it over every frame while scrolling
        // cost more than it added (the movie page keeps its grain, where nothing scrolls)
    }
    }
}

@Composable
private fun RailButton(n: NavItem, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(44.px),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.px)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Hi.tint else Color.Transparent, focusedContainerColor = Ink.Gold,
            contentColor = if (selected) Ink.Gold else Ink.RailText, focusedContentColor = Ink.Dark,
        ),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 16.px), verticalAlignment = Alignment.CenterVertically) {
            Icon(n.icon, null, Modifier.size(24.px))
            Spacer(Modifier.width(14.px))
            FitText(n.label, style = TextStyle(fontFamily = Type.Barlow, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, fontSize = 19.fs))
        }
    }
}

@Composable
private fun RowHeader(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Bold, fontSize = 23.fs, color = Color.White))
        Spacer(Modifier.width(8.px))
        Text("›", style = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Bold, fontSize = 30.fs, color = Color.White))
    }
}

/*
 * Where the store banner sits and where the TV screen in it is, in mockup pixels.
 * The banner (2448×1024) runs to the right edge, scaled up a touch and cropped by the hero box,
 * so its TV sits at the right, bigger than the old banner's. The TV rect is inset a few pixels
 * inside the photo's screen glass, so the bezel overlaps the video's edges.
 */
private const val HERO_H = 352f
private const val PHOTO_SCALE = HERO_H / 1024f * 1.3f
private const val HERO_W = 2448 * PHOTO_SCALE
private const val HERO_X = 1280 - HERO_W
private const val PHOTO_X = 0f
private const val PHOTO_Y = -10f
private const val TV_X = PHOTO_X + 1559 * PHOTO_SCALE
private const val TV_Y = PHOTO_Y + 361 * PHOTO_SCALE
private const val TV_W = 451 * PHOTO_SCALE
private const val TV_H = 422 * PHOTO_SCALE

/*
 * The TV's glass is cut out of tv_overlay.webp (a crop of the banner at 1460,290 sized 760×600,
 * with the screen's exact curved shape made transparent). The video plays in the rect above —
 * a touch bigger than the glass all round — and the overlay is drawn over it, so the photo's own
 * bezel overlaps the picture's edges however the set sits in the photo.
 */
internal const val OVERLAY_X = 1460f
internal const val OVERLAY_Y = 290f
internal const val OVERLAY_W = 760f
internal const val OVERLAY_H = 600f

/** The banner crop with the TV screen cut out, drawn over the video so it sits inside the set. */
@Composable
internal fun TvOverlay(scale: Float, originX: Float, originY: Float) {
    Image(painterResource(R.drawable.tv_overlay), null, contentScale = ContentScale.FillBounds,
        modifier = Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
            .offset((originX + OVERLAY_X * scale).px, (originY + OVERLAY_Y * scale).px)
            .size((OVERLAY_W * scale).px, (OVERLAY_H * scale).px))
}

/** The poster frames on the banner's back wall, in banner pixels (x, y, width, height): three equal
 *  frames in a row, bottoms lined up, hung a little closer than the photo's own painted frames. */
internal val POSTER_RECTS = listOf(
    floatArrayOf(1619f, 81f, 102f, 198f),
    floatArrayOf(1800f, 63f, 112f, 207f),
    floatArrayOf(1996f, 43f, 129f, 219f),
)

/**
 * The posters a real rental store would pin on its wall: iconic tapes, in roughly the order
 * you'd want them seen. Matched against the catalog by name, so only ones the store actually
 * has (with art) can show.
 */
internal val WALL_CLASSICS = listOf(
    "The Toxic Avenger", "The Evil Dead", "Evil Dead II", "Re-Animator", "Halloween",
    "Friday the 13th", "A Nightmare on Elm Street", "The Texas Chain Saw Massacre",
    "The Thing", "Escape from New York", "They Live", "Big Trouble in Little China",
    "The Terminator", "RoboCop", "Predator", "Aliens", "Ghostbusters", "Back to the Future",
    "The Goonies", "Gremlins", "Beetlejuice", "Killer Klowns from Outer Space",
    "Night of the Demons", "Maniac Cop", "Basket Case", "Street Trash", "Videodrome",
    "Critters", "Child's Play", "Hellraiser", "Phantasm", "The Return of the Living Dead",
    "Dawn of the Dead", "Day of the Dead", "C.H.U.D.", "Ghoulies", "Troll 2",
    "Sleepaway Camp", "The Lost Boys", "Fright Night", "An American Werewolf in London",
    "The Howling", "Poltergeist", "The Exorcist", "Jaws", "Raiders of the Lost Ark",
    "Mad Max", "The Road Warrior", "Death Race 2000", "Class of Nuke 'Em High",
    "The Blob", "Night of the Comet", "Chopping Mall", "Waxwork", "Pumpkinhead",
)

/** Picks the wall posters: classics the catalog has, rotated daily so the wall changes. */
internal fun wallPosters(titles: List<Title>): List<Title> {
    val withArt = titles.filter { it.poster != null || it.box != null }
    fun norm(s: String) = s.lowercase().removePrefix("the ").trim()
    // exact titles only (ignoring a leading "The"), so "Ghostbusters" doesn't land the cartoon
    val found = WALL_CLASSICS.mapNotNull { want ->
        withArt.firstOrNull { norm(it.name) == norm(want) }
    }.distinct()
    if (found.size <= POSTER_RECTS.size) return (found + withArt).distinct().take(POSTER_RECTS.size)
    val start = java.time.LocalDate.now().dayOfYear % found.size
    return (0 until POSTER_RECTS.size).map { found[(start + it) % found.size] }
}

/** Real catalog posters pinned over the banner's poster frames, dimmed to sit in the photo's light. */
@Composable
internal fun BannerPosters(titles: List<Title>, scale: Float, originX: Float, originY: Float, shrink: Float = 1f) {
    val faded = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0.65f) }) }
    titles.take(POSTER_RECTS.size).forEachIndexed { i, t ->
        val r = POSTER_RECTS[i]
        // shrink toward the frame's bottom center, so smaller posters keep their bottoms lined up
        val w = r[2] * shrink; val h = r[3] * shrink
        Box(Modifier.offset((originX + (r[0] + (r[2] - w) / 2) * scale).px, (originY + (r[1] + r[3] - h) * scale).px)
            .size((w * scale).px, (h * scale).px)
            .shadow(3.px, RoundedCornerShape(2.px))
            .border(2.px, Color(0xFF141414), RoundedCornerShape(2.px))
            .clip(RoundedCornerShape(2.px)).background(Color(0xFF161825))) {
            // whole poster, no cropping (Crop cut the titles off at the sides): the photo's
            // frames are taller than a real poster, so the poster is matted top and bottom in
            // the frame's own navy, which reads as part of the frame
            val model: Any? = t.poster ?: t.box?.front
            if (model != null) AsyncImage(model = model, contentDescription = t.name,
                contentScale = ContentScale.Fit, alignment = Alignment.Center, colorFilter = faded, modifier = Modifier.fillMaxSize())
            // dimmed and warmed, so the posters sit in the store's light instead of glowing off the wall
            Box(Modifier.fillMaxSize().background(Color.Black.alpha(0.38f)))
            Box(Modifier.fillMaxSize().background(Color(0xFF3A2410).alpha(0.10f)))
        }
    }
}

/** The store photo at the top of Home. The highlighted movie plays (muted) on the TV in the photo. */
@Composable
private fun HeroPhoto(playing: Title?, posters: List<Title> = emptyList()) {
    // only the photo itself is clipped to the hero area: clipping the whole box (video included)
    // can leave YouTube's video surface black on some TVs
    Box(Modifier.offset(HERO_X.px, 0.px).size(HERO_W.px, HERO_H.px)) {
        Box(Modifier.fillMaxSize().clipToBounds()) {
            Image(painterResource(R.drawable.store_hero), null, contentScale = ContentScale.FillBounds,
                modifier = Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).offset(PHOTO_X.px, PHOTO_Y.px)
                    .size((2448 * PHOTO_SCALE).px, (1024 * PHOTO_SCALE).px))
        }
        // fade the left under the menu and welcome text, and the bottom into the shelves —
        // long and gradual, so no hard line shows where the photo meets the blue. Drawn over
        // the photo only, UNDER the posters, picture and TV cut-out below: over everything,
        // the navy washed the TV and counter blue and hazed the OPEN sign.
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
            0f to Ink.NavyTop, 0.1f to Color(0xE60C1340), 0.22f to Color(0xB30C1340),
            0.34f to Color(0x800C1340), 0.46f to Color(0x4D0C1340), 0.56f to Color(0x260C1340),
            0.68f to Color(0x000C1340))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0.35f to Color(0x00080B22), 0.55f to Color(0x26080B22), 0.72f to Color(0x59080B22),
            0.86f to Color(0x99080B22), 0.95f to Color(0xCC080B22), 1f to Ink.Navy)))
        BannerPosters(posters, PHOTO_SCALE, PHOTO_X, PHOTO_Y)
        // the store TV plays random clips of the tape itself; only look up a trailer when
        // there's no tape to play, so scrolling doesn't spend time on unused lookups
        val tape = playing?.tapes?.firstOrNull()
        val trailers = rememberTrailers(if (tape == null) playing else null)
        var trailerFailed by remember(playing?.key) { mutableStateOf(false) }
        val trailerKeys = trailers?.takeIf { it.isNotEmpty() && !trailerFailed }
        var trailerShowing by remember { mutableStateOf(false) }
        var tapeShowing by remember(playing?.key) { mutableStateOf(false) }
        // the picture plays behind the photo's TV; the cut-out overlay below puts the set's own
        // bezel over its edges, so it fills the glass exactly, curve and tilt and all.
        Box(Modifier.offset(TV_X.px, TV_Y.px).size(TV_W.px, TV_H.px).background(Color.Black)) {
            if (tape != null) TapeVideo(tape, onShowing = { tapeShowing = it }, onPosition = {})
            // only create the trailer player for a settled title with no tape: creating its
            // WebView during the short settle wait (playing == null) blanks the store
            // backdrop on some TVs, so the TV just stays black until the clip starts
            else if (playing != null) TrailerVideo(trailerKeys ?: emptyList(), onShowing = { trailerShowing = it }, onTime = {},
                onFailed = { trailerShowing = false; trailerFailed = true })
            // no glass drawn over the picture: a canvas over YouTube's video surface can
            // leave it black on some TVs (the photo's own bezel overlay still sells the set)
            Text("PLAY ▶", modifier = Modifier.padding(start = 18.px, top = 14.px),
                style = TextStyle(fontFamily = Type.Vt, fontSize = 18.fs, color = Color.White, shadow = Shadow(Color.Black, Offset(1f, 1f), 0f)))
        }
        TvOverlay(PHOTO_SCALE, PHOTO_X, PHOTO_Y)
    }
}

/*
 * The highlighted movie is read here, not in the page: moving along a shelf then redraws only the store photo
 * and the info beside it, instead of every box on screen.
 */
@Composable
private fun HeroPhotoOf(hero: HeroState, posters: List<Title> = emptyList()) = HeroPhoto(hero.playing, posters)

@Composable
private fun HeroInfoOf(hero: HeroState, sectionOf: (Title) -> String, label: () -> String?) =
    HeroInfo(hero.shown, label(), hero.shown?.let(sectionOf))

/** The movie the remote is on, and (once the remote settles on it) the one playing on the store TV. */
@Stable
private class HeroState(initial: Title?) {
    var highlighted by mutableStateOf(initial)
    /** The title the info panel shows: follows [highlighted] a beat later, so fast scrolling doesn't re-lay-out text per box. */
    var shown by mutableStateOf(initial)
    var playing by mutableStateOf<Title?>(null)
}

/** [near] gives the boxes either side of a movie, whose trailers are looked up ahead of time. */
@Composable
private fun rememberHero(initial: Title?, near: (Title) -> List<Title>): HeroState {
    val h = remember { HeroState(initial) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val inspection = androidx.compose.ui.platform.LocalInspectionMode.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(h.highlighted?.key) {
        val t = h.highlighted
        // the current clip keeps playing while the remote moves along a shelf: tearing the
        // player down on every box passed wasted a fresh load (and a static burst) per box.
        // The picture only switches once the remote settles (below); a cleared highlight
        // still stops it right away.
        if (t == null) { h.playing = null; h.shown = null; return@LaunchedEffect }
        // trailers are only the fallback when a title has no tape to clip, so don't spend
        // network/CPU prefetching them for every box the remote passes
        if (t != null && !inspection && t.tapes.isEmpty()) scope.launch {
            Trailers.prefetch(ctx, (listOf(t) + near(t)).filter { it.tapes.isEmpty() })
        }
        delay(120)
        h.shown = h.highlighted
        delay(480)            // wait for the remote to settle before loading a video
        h.playing = h.highlighted
    }
    return h
}

/** A few boxes either side of [t] in [list]. */
private fun around(list: List<Title>, t: Title, n: Int = 3): List<Title> {
    val i = list.indexOfFirst { it.key == t.key }
    if (i < 0) return emptyList()
    return (1..n).flatMap { listOfNotNull(list.getOrNull(i + it), list.getOrNull(i - it)) }
}

/**
 * Over the left of the store photo: what the highlighted movie is. [label] says where you are
 * (the shelf it's on, or the genre page).
 */
@Composable
private fun HeroInfo(t: Title?, label: String?, section: String? = null) {
    val sh = Shadow(Color(0xCC000000), Offset(0f, 3f), 8f)
    Column(Modifier.offset((LocalStartPad.current + 20).px, 54.px).width(if (LocalStartPad.current < 100) 760.px else 500.px).height(290.px)) {
        if (label != null) Text(label.uppercase(), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFamily = Type.Mono, fontWeight = FontWeight.Medium, fontSize = 14.fs, letterSpacing = 1.8f.fs,
                color = Ink.Gold, shadow = sh))
        if (t == null) return@Column
        FitText(t.name.uppercase(), modifier = Modifier.padding(top = 6.px).fillMaxWidth(), maxLines = 2, minScale = 0.55f,
            style = TextStyle(fontFamily = Type.Oswald, fontWeight = FontWeight.Bold, fontSize = 46.fs, lineHeight = 50.fs,
                letterSpacing = 0.8f.fs, color = Color.White, shadow = sh))
        Box(Modifier.padding(top = 6.px).size(180.px, 5.px).background(Ink.Pink, RoundedCornerShape(3.px)))
        val a = t.art
        val minutes = a?.runtime ?: t.tapes.firstOrNull()?.minutes
        val meta = listOfNotNull(t.year, a?.rating, minutes?.let { "$it min" },
            (section ?: t.section).takeIf { it != Catalog.OTHER && !t.adult }, a?.director?.let { "Dir. $it" }).joinToString("  ·  ")
        if (meta.isNotBlank()) Text(meta, modifier = Modifier.padding(top = 12.px), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFamily = Type.Mono, fontSize = 15.fs, color = Ink.Lavender, shadow = sh))
        val cast = a?.cast?.take(3)?.joinToString(", ")?.takeIf { it.isNotBlank() }
        if (cast != null) Text("With $cast", modifier = Modifier.padding(top = 4.px), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Medium, fontSize = 16.fs, color = Ink.Soft, shadow = sh))
        Text(t.overview ?: a?.tagline ?: "No summary yet.", modifier = Modifier.padding(top = 10.px), maxLines = if (t.name.length > 24) 3 else 4, overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFamily = Type.Barlow, fontSize = 18.fs, lineHeight = 24.fs, color = Color(0xFFE9EBFF), shadow = sh))
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun HomeContent(catalog: Catalog, restoreKey: String?, onOpen: (Title) -> Unit, onSection: (Section) -> Unit,
                        continueWatching: List<Pair<Title, Float>> = emptyList()) {
    val first = remember { FocusRequester() }
    val displays = remember(catalog) { catalog.displays() }
    val posters = remember(catalog) { wallPosters(catalog.titles) }
    val progressByKey = remember(continueWatching) { continueWatching.associate { it.first.key to it.second } }
    val rows = remember(catalog, displays, continueWatching) {
        buildList {
            // tapes part-watched sit right at the front of the store
            if (continueWatching.isNotEmpty()) add(Catalog.CONTINUE_WATCHING to continueWatching.map { it.first })
            // holiday displays go at the front of the store while they're up
            // holiday racks, Manager's Picks and Cult Classics go at the front of the store
            for (d in displays) add(d)
            add("New Arrivals" to catalog.newArrivals.take(16))
            // Every genre gets its own shelf, biggest first.
            for ((g, list) in catalog.genreShelves) add(g to list)
        }.filter { it.second.isNotEmpty() }
    }
    val restoreRow = rows.indexOfFirst { r -> r.second.any { it.key == restoreKey } }
    // which row the remote is on (-1 = genre tiles); below the first row the tiles fold away to show more shelf
    var focusRow by remember { mutableIntStateOf(restoreRow.coerceAtLeast(0)) }
    // which shelf the highlighted box is on, for the label over the info
    var heroRow by remember { mutableIntStateOf(restoreRow.coerceAtLeast(0)) }
    val hero = rememberHero(rows.getOrNull(restoreRow)?.second?.firstOrNull { it.key == restoreKey }
        ?: rows.firstOrNull()?.second?.firstOrNull()) { t -> around(rows.getOrNull(heroRow)?.second ?: emptyList(), t) }
    // start on the first box (try for a moment, since the shelf may still be laying out)
    LaunchedEffect(Unit) {
        if (restoreKey == null) repeat(10) { if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect; delay(100) }
    }
    val collapsed = focusRow > 0
    // keep the shelf you're on lined up at the top, instead of a half-cut shelf above it
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = restoreRow.coerceAtLeast(0))
    // snap, don't animate: re-animating the row alignment on every Up/Down made the remote feel behind
    LaunchedEffect(focusRow) { if (focusRow >= 0) runCatching { listState.scrollToItem(focusRow) } }
    // not animated: sliding the whole list's top padding while it also scrolls made Up/Down jumpy
    val rowsTop = if (collapsed) 352.px else 452.px
    val genres = displays.map { it.first } + catalog.genreShelves.map { it.first }.take(8)

    Box(Modifier.fillMaxSize()) {
        HeroPhotoOf(hero, posters)
        HeroInfoOf(hero, catalog::sectionOf) { rows.getOrNull(heroRow)?.first }
        AnimatedVisibility(!collapsed && genres.isNotEmpty(), enter = fadeIn(), exit = fadeOut(),
            modifier = Modifier.offset(0.px, 352.px)) {
            RowWithFocusPivot {
            LazyRow(Modifier.fillMaxWidth().padding(start = LocalStartPad.current.px).clipToBounds().focusRestorer(),
                contentPadding = PaddingValues(start = 20.px, end = 60.px, top = 8.px, bottom = 10.px),
                horizontalArrangement = Arrangement.spacedBy(12.px)) {
                itemsIndexed(genres) { gi, g ->
                    Box(Modifier.pageItem(leftEdge = gi == 0).onFocusChanged { if (it.hasFocus) focusRow = -1 }) {
                        GenreTile(g, 150, 84) { onSection(Section.Genre(g)) }
                    }
                }
            }
            }
        }
        LazyColumn(Modifier.fillMaxSize().padding(top = rowsTop), state = listState, contentPadding = PaddingValues(top = 4.px, bottom = 400.px)) {
            rows.forEachIndexed { ri, (name, list) ->
                item(key = "row-$name") {
                    Column(Modifier.padding(bottom = 4.px)) {
                        Box(Modifier.padding(start = (LocalStartPad.current + 20).px)) { RowHeader(name) }
                        // a real shelf: the wall behind the boxes, the boxes standing on the plank, the plank's front edge.
                        // Shelves stop at the menu's edge instead of sliding under it.
                        Box(Modifier.padding(start = LocalStartPad.current.px).fillMaxWidth().shelfWall()) {
                            val backTo = if (ri == restoreRow) list.indexOfFirst { it.key == restoreKey } else -1
                            val rowState = rememberLazyListState(initialFirstVisibleItemIndex = (backTo - 1).coerceAtLeast(0))
                            RowWithFocusPivot {
                            LazyRow(Modifier.fillMaxWidth().clipSides().focusRestorer(), state = rowState,
                                contentPadding = PaddingValues(start = 20.px, end = 60.px, top = 26.px, bottom = 4.px),
                                horizontalArrangement = Arrangement.spacedBy(18.px), verticalAlignment = Alignment.Bottom) {
                                itemsIndexed(list, key = { _, it -> it.key }) { i, t ->
                                    Box(if (ri == 0 && i == 0) Modifier.focusRequester(first) else Modifier) {
                                        ShelfBox(t, 86, 152, ri == restoreRow && t.key == restoreKey, onOpen,
                                            onFocused = { hero.highlighted = it; heroRow = ri; focusRow = ri },
                                            leftEdge = i == 0, entry = ri == 0 && i == 0,
                                            progress = if (name == Catalog.CONTINUE_WATCHING) progressByKey[t.key] else null)
                                    }
                                }
                            }
                            }
                        }
                        ShelfLip(name, Modifier.padding(start = LocalStartPad.current.px).fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
fun GenreTile(name: String, w: Int, h: Int, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.px)
    Surface(
        onClick = onClick,
        modifier = Modifier.size(w.px, h.px),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.08f),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(2.px, Color.White.alpha(0.55f)), shape = shape),
            focusedBorder = Border(BorderStroke(2.px, Ink.Gold.alpha(0.9f)), shape = shape)),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = androidx.tv.material3.Glow(Ink.Gold.alpha(0.22f), 10.px)),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color.Black, focusedContainerColor = Color.Black),
    ) { GenreArt(name, scale = w / 150f) }
}

@Composable
private fun SectionHeader(title: String, sub: String) {
    Column(Modifier.padding(start = (LocalStartPad.current + 20).px, top = 40.px, bottom = 18.px, end = 40.px)) {
        Text(sub.uppercase(), style = TextStyle(fontFamily = Type.Mono, fontSize = 13.fs, letterSpacing = 1.6f.fs, color = Ink.Gold))
        FitText(title, style = TextStyle(fontFamily = Type.Playfair, fontSize = 52.fs, lineHeight = 56.fs, color = Color.White,
            shadow = Shadow(Color(0xB3000000), Offset(0f, 4f), 10f)))
        Box(Modifier.padding(top = 4.px).size(180.px, 5.px).background(Ink.Pink, RoundedCornerShape(3.px)))
    }
}

/**
 * A grid of boxes on shelves. Each cell fits a DVD and is a piece of shelf, so a row of cells makes one long shelf;
 * empty pieces finish off the last shelf.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun BoxGrid(titles: List<Title>, restoreKey: String?, onOpen: (Title) -> Unit, first: FocusRequester?, top: Int,
                    onFocused: (Title) -> Unit = {}) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // same count the grid works out: what's left after the menu and the padding, in 150-wide cells
        val cols = (((maxWidth - LocalStartPad.current.px - 60.px) / 150.px).toInt()).coerceAtLeast(1)
        val fill = if (titles.isEmpty()) 0 else (cols - titles.size % cols) % cols
        // keep the shelf you're on lined up at the top, instead of a half-cut shelf above it
        val backTo = titles.indexOfFirst { it.key == restoreKey }
        val state = rememberLazyGridState(initialFirstVisibleItemIndex = if (backTo > 0) backTo / cols * cols else 0)
        var focusShelf by remember { mutableIntStateOf(-1) }
        LaunchedEffect(focusShelf) { if (focusShelf >= 0) runCatching { state.scrollToItem(focusShelf * cols) } }
        // The grid starts where the menu ends (not under it). Left from its first column goes to the menu (Nav.kt).
        LazyVerticalGrid(GridCells.Fixed(cols), Modifier.fillMaxSize().padding(start = LocalStartPad.current.px).focusRestorer(), state = state,
            contentPadding = PaddingValues(start = 20.px, end = 40.px, top = top.px, bottom = 40.px),
            verticalArrangement = Arrangement.spacedBy(6.px)) {
            itemsIndexed(titles, key = { _, it -> it.key }) { i, t ->
                GridShelf {
                    Box(if (first != null && i == 0) Modifier.focusRequester(first) else Modifier) {
                        ShelfBox(t, 112, 198, t.key == restoreKey, onOpen, onFocused = { onFocused(it); focusShelf = i / cols },
                            leftEdge = i % cols == 0, entry = i == 0)
                    }
                }
            }
            items(fill) { GridShelf {} }
        }
    }
}

@Composable
private fun GridShelf(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        // tall enough for a highlighted box to grow and lift without its top going past the shelf above
        // (the grid cuts off anything that pokes above its top edge)
        Box(Modifier.fillMaxWidth().height(262.px).shelfWall().padding(bottom = 4.px), contentAlignment = Alignment.BottomCenter) { content() }
        ShelfLip(null, Modifier.fillMaxWidth())
    }
}

@Composable
private fun GridContent(title: String, sub: String, titles: List<Title>, restoreKey: String?, onOpen: (Title) -> Unit, empty: String = "No tapes here yet.") {
    val first = remember { FocusRequester() }
    LaunchedEffect(title) { if (restoreKey == null || titles.none { it.key == restoreKey }) runCatching { first.requestFocus() } }
    Column(Modifier.fillMaxSize()) {
        SectionHeader(title, "$sub · ${titles.size}")
        if (titles.isEmpty()) Text(empty, modifier = Modifier.padding(start = (LocalStartPad.current + 20).px),
            style = TextStyle(fontFamily = Type.Barlow, fontSize = 22.fs, color = Ink.Body))
        BoxGrid(titles, restoreKey, onOpen, first, 14)
    }
}

/**
 * A genre's page: laid out like Home, with the store photo at the top, the highlighted movie's trailer on its
 * TV and its details beside it, and the genre's boxes on shelves underneath.
 */
@Composable
private fun ShelfPage(genre: String, titles: List<Title>, restoreKey: String?, onOpen: (Title) -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(genre) {
        if (restoreKey == null || titles.none { it.key == restoreKey })
            repeat(10) { if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect; delay(100) }
    }
    val hero = rememberHero(titles.firstOrNull { it.key == restoreKey } ?: titles.firstOrNull()) { around(titles, it) }
    val posters = remember(titles) { wallPosters(titles) }
    Box(Modifier.fillMaxSize()) {
        HeroPhotoOf(hero, posters)
        HeroInfoOf(hero, { genre }) { "$genre  ·  ${titles.size} ${if (titles.size == 1) "tape" else "tapes"}" }
        Box(Modifier.fillMaxSize().padding(top = 352.px)) {
            if (titles.isEmpty()) Text("No tapes here yet.", modifier = Modifier.padding(start = (LocalStartPad.current + 20).px, top = 20.px),
                style = TextStyle(fontFamily = Type.Barlow, fontSize = 22.fs, color = Ink.Body))
            BoxGrid(titles, restoreKey, onOpen, first, 4, onFocused = { hero.highlighted = it })
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun GenresContent(catalog: Catalog, restoreGenre: String?, onSection: (Section) -> Unit) {
    val first = remember { FocusRequester() }
    val shelves = remember(catalog) { catalog.displays() + catalog.genreShelves }
    // coming back from a genre: start on that genre's tile, not the first one
    val start = shelves.indexOfFirst { it.first == restoreGenre }.coerceAtLeast(0)
    LaunchedEffect(Unit) {
        for (attempt in 0 until 10) { if (runCatching { first.requestFocus() }.isSuccess) break; delay(100) }
    }
    Column(Modifier.fillMaxSize()) {
        SectionHeader("Genres", "Pick a shelf · ${shelves.size}")
        if (catalog.genreShelves.isEmpty()) Text("Genres show up once the TMDB info has loaded.", modifier = Modifier.padding(start = (LocalStartPad.current + 20).px),
            style = TextStyle(fontFamily = Type.Barlow, fontSize = 22.fs, color = Ink.Body))
        BoxWithConstraints(Modifier.fillMaxSize()) {
        // how many 210-wide tiles (20 apart) fit beside the menu, so the first column is known
        val cols = (((maxWidth - LocalStartPad.current.px - 60.px + 20.px) / 230.px).toInt()).coerceAtLeast(1)
        val gridState = rememberLazyGridState(initialFirstVisibleItemIndex = start / cols * cols)
        LazyVerticalGrid(GridCells.Fixed(cols), Modifier.fillMaxSize().padding(start = LocalStartPad.current.px).focusRestorer(), state = gridState,
            contentPadding = PaddingValues(start = 20.px, end = 40.px, top = 10.px, bottom = 40.px),
            horizontalArrangement = Arrangement.spacedBy(20.px), verticalArrangement = Arrangement.spacedBy(20.px)) {
            itemsIndexed(shelves, key = { _, it -> it.first }) { i, (g, list) ->
                Column((if (i == start) Modifier.focusRequester(first) else Modifier).pageItem(leftEdge = i % cols == 0, entry = i == start)) {
                    GenreTile(g, 210, 118) { onSection(Section.Genre(g)) }
                    Text("${list.size} ${if (list.size == 1) "title" else "titles"}", modifier = Modifier.padding(top = 6.px),
                        style = TextStyle(fontFamily = Type.Mono, fontSize = 12.fs, color = Ink.Soft))
                }
            }
        }
        }
    }
}

@Composable
private fun SearchContent(catalog: Catalog, restoreKey: String?, onOpen: (Title) -> Unit) {
    var q by remember { mutableStateOf("") }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (restoreKey == null) runCatching { field.requestFocus() } }
    val words = remember(q) { q.lowercase().split(' ').filter { it.isNotBlank() } }
    // by title, year and genre (file names aren't shown anywhere, so they aren't searched either)
    val hay = remember(catalog) { catalog.titles.map { t -> t to listOfNotNull(t.name, t.year, catalog.sectionOf(t), *t.genres.toTypedArray()).joinToString(" ").lowercase() } }
    val hits = remember(words, hay) { if (words.isEmpty()) emptyList() else hay.filter { (_, h) -> words.all { it in h } }.map { it.first } }
    Column(Modifier.fillMaxSize()) {
        SectionHeader("Search", if (words.isEmpty()) "Type a title" else "${hits.size} found")
        var focused by remember { mutableStateOf(false) }
        BasicTextField(q, { q = it }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            textStyle = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Medium, fontSize = 26.fs, color = Color.White),
            cursorBrush = SolidColor(Ink.Gold),
            modifier = Modifier.padding(start = (LocalStartPad.current + 20).px).width(640.px).pageItem(leftEdge = true, fr = field).onFocusChanged { focused = it.isFocused }
                .background(if (focused) Hi.tint else Color(0xB3080B22), RoundedCornerShape(10.px))
                .border(if (focused) Hi.ring.px else 2.px, if (focused) Ink.Gold else Color.White.alpha(0.5f), RoundedCornerShape(10.px))
                .padding(horizontal = 18.px, vertical = 12.px),
            decorationBox = { inner ->
                if (q.isEmpty()) Text("Title, year or genre…", style = TextStyle(fontFamily = Type.Barlow, fontSize = 26.fs, color = Ink.Muted))
                inner()
            })
        BoxGrid(hits, restoreKey, onOpen, null, 28)
    }
}

@Composable
private fun SettingsContent(catalog: Catalog, status: String, onRefresh: () -> Unit, update: Updater.State, onCheckUpdate: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    val tapes = catalog.titles.sumOf { it.tapes.size }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.fillMaxSize()) {
        SectionHeader("Settings", "VHS FEVER TV")
        Column(Modifier.padding(start = (LocalStartPad.current + 20).px).width(700.px)) {
            for ((k, v) in listOf(
                "IN THE STORE" to "${catalog.titles.size} titles · $tapes tapes",
                "WHERE THE TAPES COME FROM" to "Files marked good in the review app",
                "BOX ART" to "Real box scans (videotapes.io, Internet Archive) · btttr.cc posters for the rest, TMDB as backup",
                "APP VERSION" to "Build ${Updater.currentBuild}",
                "UPDATES" to when (update) {
                    Updater.State.Idle -> "Checked automatically when the app opens"
                    Updater.State.Checking -> "Checking…"
                    Updater.State.UpToDate -> "Up to date"
                    is Updater.State.Downloading -> "Downloading build ${update.build}… ${update.percent}%"
                    is Updater.State.Ready -> "Build ${update.build} ready to install"
                    is Updater.State.Failed -> update.message
                },
            )) {
                Row(Modifier.fillMaxWidth().drawBehind {
                    drawLine(Color(0x4DCFD4FF), Offset(0f, size.height), Offset(size.width, size.height), 1f)
                }.padding(vertical = 12.px), horizontalArrangement = Arrangement.spacedBy(16.px), verticalAlignment = Alignment.CenterVertically) {
                    Text(k, style = TextStyle(fontFamily = Type.Mono, fontSize = 13.fs, letterSpacing = 1.3f.fs, color = Ink.Muted))
                    Text(v, modifier = Modifier.weight(1f), style = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Medium,
                        fontSize = 21.fs, color = Color.White, textAlign = TextAlign.End))
                }
            }
            Spacer(Modifier.height(26.px))
            Row(horizontalArrangement = Arrangement.spacedBy(12.px)) {
                GoldButton("↻ CHECK FOR NEW TAPES", Modifier.focusRequester(first), onRefresh)
                OutlineButton("⇩ CHECK FOR APP UPDATE", onClick = onCheckUpdate)
            }
            // cycles Wood → Black metal → Rental store blue
            OutlineButton("SHELF STYLE: ${Shelf.look.label.uppercase()}", Modifier.padding(top = 12.px), onClick = { Shelf.next(ctx) })
            if (status.isNotBlank()) Text(status, modifier = Modifier.padding(top = 12.px),
                style = TextStyle(fontFamily = Type.Mono, fontSize = 13.fs, color = Ink.Gold))
        }
    }
}

/** The main action. Gold outline when you're elsewhere, solid gold when you're on it. */
@Composable
fun GoldButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    StoreButton(text, modifier, Ink.Gold, Ink.Gold, onClick)

/** Other actions. White outline when you're elsewhere, solid gold when you're on it. */
@Composable
fun OutlineButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    StoreButton(text, modifier, Color.White.alpha(0.6f), Color.White, onClick)

@Composable
fun StoreButton(text: String, modifier: Modifier, edge: Color, label: Color, onClick: () -> Unit, size: Int = 24, chosen: Boolean = false) {
    val shape = RoundedCornerShape(8.px)
    Surface(onClick = onClick, modifier = modifier.heightIn(min = 48.px),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.06f),
        colors = ClickableSurfaceDefaults.colors(containerColor = if (chosen) Hi.tint else Color(0x99080B22), focusedContainerColor = Ink.Gold,
            contentColor = if (chosen) Ink.Gold else label, focusedContentColor = Ink.Dark),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(2.px, if (chosen) Ink.Gold else edge), shape = shape),
            focusedBorder = Border(BorderStroke(2.px, Ink.Gold), shape = shape)),
        glow = ClickableSurfaceDefaults.glow(focusedGlow = androidx.tv.material3.Glow(Ink.Gold.alpha(0.4f), 24.px)),
    ) {
        Box(Modifier.padding(horizontal = 22.px, vertical = 8.px), contentAlignment = Alignment.Center) {
            Text(text, maxLines = 1, softWrap = false,
                style = TextStyle(fontFamily = Type.Condensed, fontWeight = FontWeight.Bold, fontSize = size.fs, letterSpacing = (size * 0.08f).fs))
        }
    }
}

/** Small note in the corner while an update downloads. */
@Composable
fun UpdateBadge(text: String, modifier: Modifier = Modifier) {
    Box(modifier.padding(24.px).background(Color(0xE6080B22), RoundedCornerShape(8.px))
        .border(2.px, Ink.Gold, RoundedCornerShape(8.px)).padding(horizontal = 16.px, vertical = 10.px)) {
        Text(text, style = TextStyle(fontFamily = Type.Mono, fontSize = 14.fs, color = Ink.Gold))
    }
}

/** "A new version is ready" with Install / Later. Install may first open the TV's permission screen. */
@Composable
fun UpdateDialog(build: Int, onInstall: () -> Boolean, onLater: () -> Unit) {
    val fr = remember { FocusRequester() }
    var needsPermission by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
    androidx.activity.compose.BackHandler { onLater() }
    Box(Modifier.fillMaxSize().background(Color(0xCC04051A)), contentAlignment = Alignment.Center) {
        Column(Modifier.width(620.px).background(Brush.verticalGradient(listOf(Ink.NavyTop, Ink.Navy)), RoundedCornerShape(12.px))
            .border(3.px, Ink.Gold, RoundedCornerShape(12.px)).padding(32.px)) {
            Text("NEW VERSION READY", style = TextStyle(fontFamily = Type.Mono, fontSize = 14.fs, letterSpacing = 1.6f.fs, color = Ink.Gold))
            Text("VHS FEVER build $build", style = TextStyle(fontFamily = Type.Oswald, fontWeight = FontWeight.Bold, fontSize = 36.fs, color = Color.White))
            Text(if (needsPermission) "Your TV opened its setting for installing apps. Turn it on for VHS FEVER, press Back, then press Install again."
                else "It’s downloaded. Install it now? The app will restart on the new version.",
                modifier = Modifier.padding(top = 10.px),
                style = TextStyle(fontFamily = Type.Barlow, fontSize = 20.fs, lineHeight = 27.fs, color = Ink.Body))
            Row(Modifier.padding(top = 24.px), horizontalArrangement = Arrangement.spacedBy(12.px)) {
                GoldButton("INSTALL", Modifier.focusRequester(fr)) { if (!onInstall()) needsPermission = true }
                OutlineButton("LATER", onClick = onLater)
            }
        }
    }
}

/**
 * In front of the adult tapes: a red curtain and a number pad for the PIN. The first time, the PIN
 * typed here becomes the PIN (4 to 8 numbers).
 */
@Composable
private fun PinPad(pinSet: Boolean, onPin: (String) -> Boolean) {
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    val drape = Brush.horizontalGradient(listOf(Color(0xFF4A060B), Color(0xFF9E1B22), Color(0xFF5E0A10), Color(0xFFB02129),
        Color(0xFF4A060B), Color(0xFF9E1B22), Color(0xFF5E0A10)))
    Box(Modifier.fillMaxSize().padding(start = 236.px).background(drape)) {
        Column(Modifier.align(Alignment.Center).background(Color(0xE6080B22), RoundedCornerShape(16.px))
            .border(2.px, Ink.Gold, RoundedCornerShape(16.px)).padding(28.px),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.px)) {
            Text("ADULTS ONLY · 18+", style = TextStyle(fontFamily = Type.Mono, fontSize = 14.fs, letterSpacing = 2f.fs, color = Ink.Gold))
            Text(if (pinSet) "Enter the PIN" else "Pick a PIN for the curtain",
                style = TextStyle(fontFamily = Type.Barlow, fontWeight = FontWeight.Bold, fontSize = 28.fs, color = Color.White))
            Text(if (pin.isEmpty()) " " else "●".repeat(pin.length),
                style = TextStyle(fontFamily = Type.Mono, fontSize = 30.fs, letterSpacing = 8f.fs, color = Color.White))
            Text(when { wrong -> "Wrong PIN"; !pinSet -> "4 to 8 numbers. You'll need it each time you open the app."; else -> " " },
                style = TextStyle(fontFamily = Type.Barlow, fontSize = 17.fs, color = if (wrong) Ink.Pink else Ink.Soft))
            val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "OK")
            for (row in keys.chunked(3)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.px)) {
                    for (k in row) {
                        val mod = Modifier.width(92.px).let { if (k == "1") it.focusRequester(first) else it }
                        val press = {
                            wrong = false
                            when (k) {
                                "⌫" -> pin = pin.dropLast(1)
                                "OK" -> if (pin.length >= 4) { if (!onPin(pin)) wrong = true; pin = "" }
                                else -> if (pin.length < 8) pin += k
                            }
                        }
                        if (k == "OK") GoldButton(k, mod, press) else OutlineButton(k, mod, press)
                    }
                }
            }
        }
    }
}
