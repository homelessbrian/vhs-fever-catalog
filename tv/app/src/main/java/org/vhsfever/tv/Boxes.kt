package org.vhsfever.tv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.background
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

fun coverText(t: Title) = t.name
fun yearText(t: Title) = t.year ?: t.tapes.firstNotNullOfOrNull { it.releaseYear } ?: ""
/** VHS or DVD: whichever most of this title's good tapes are. A Blu-ray stands in a disc case too. */
fun mediaTag(t: Title): String {
    val m = t.tapes.mapNotNull { it.media }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    return if (m == "DVD" || m == "Blu-ray") "DVD" else "VHS"
}
fun isDvd(t: Title) = mediaTag(t) == "DVD"

/**
 * Real boxes: a VHS sleeve is about 7.5 × 4.2 in and fat; a DVD case is 7.5 × 5.3 in and thin.
 * Same height on the shelf, DVDs about a quarter wider.
 */
const val DVD_WIDER = 1.25f
/** Width ÷ height of a plain VHS box. */
const val VHS_ASPECT = 86f / 152f

/**
 * Width ÷ height of this title's box front. A real box scan sets its own shape (sleeves weren't all the
 * same width), kept within sensible limits so a badly cut scan can't make a giant box; anything outside
 * them is squeezed a little to fit rather than having its edges cut off.
 */
fun frontAspect(t: Title): Float = when {
    isDvd(t) -> VHS_ASPECT * DVD_WIDER
    t.box != null -> t.box.aspect.coerceIn(0.53f, 0.63f)
    else -> VHS_ASPECT
}

fun boxWidth(t: Title, vhsWidth: Int): Int =
    if (!isDvd(t) && t.box == null) vhsWidth else Math.round(vhsWidth * frontAspect(t) / VHS_ASPECT)


/** The black plastic of a DVD keep-case. */
private val CasePlastic = Brush.verticalGradient(listOf(Color(0xFF1C1D22), Color(0xFF0A0A0C), Color(0xFF17181C)))

/**
 * A DVD keep-case seen face on, like a real one: the printed cover fills almost all of it. The cover wraps round
 * the hinge side, so no plastic shows there at all; a thin lip of black plastic shows along the top and bottom,
 * and even less down the open side. [openLeft] is for the back, where the open side is on the left.
 * The lips are fractions of the case's height, so they look the same at every size.
 */
@Composable
fun DvdCase(modifier: Modifier = Modifier, openLeft: Boolean = false, content: @Composable () -> Unit) {
    BoxWithConstraints(modifier.clip(RoundedCornerShape(3.px)).background(CasePlastic)) {
        val top = maxHeight * 0.024f          // plastic above the cover
        val bottom = maxHeight * 0.02f        // and below it
        val open = maxHeight * 0.012f         // the open side: a sliver
        Box(Modifier.fillMaxSize().padding(start = if (openLeft) open else 0.dp, end = if (openLeft) 0.dp else open,
            top = top, bottom = bottom)) {
            content()
            // where the cover folds round the hinge: a soft shadow along that edge
            Box(Modifier.fillMaxHeight().fillMaxWidth(0.035f).align(if (openLeft) Alignment.CenterEnd else Alignment.CenterStart)
                .background(Brush.horizontalGradient(if (openLeft) listOf(Color.Transparent, Color.Black.alpha(0.35f))
                    else listOf(Color.Black.alpha(0.35f), Color.Transparent))))
            // the clear sleeve over the cover: a soft diagonal shine
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(
                0f to Color.White.alpha(0.13f), 0.28f to Color.White.alpha(0.03f), 0.5f to Color.Transparent,
                0.8f to Color.White.alpha(0.04f), 1f to Color.Transparent)))
        }
        // light catching the case's top and bottom lips
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.alpha(0.2f)))
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(1.dp).background(Color.White.alpha(0.08f)))
    }
}

/** The hinge side of a DVD keep-case: the cover wraps round it, with the same thin plastic lips top and bottom. */
@Composable
fun DvdSpineCase(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    BoxWithConstraints(modifier.clip(RoundedCornerShape(2.px)).background(CasePlastic)) {
        Box(Modifier.fillMaxSize().padding(top = maxHeight * 0.024f, bottom = maxHeight * 0.02f)) {
            content()
            // the hinge is rounded, so the printed spine darkens towards both edges
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
                0f to Color.Black.alpha(0.3f), 0.25f to Color.White.alpha(0.1f), 0.6f to Color.Transparent, 1f to Color.Black.alpha(0.3f))))
        }
    }
}

private val coverShadow = Shadow(Color(0xD9000000), Offset(0f, 3f), 5f)

/**
 * The front of a rental box: the poster (or the box colours and title when there is no art),
 * a dark fade at the bottom, the studio and year printed small at the top and the plastic-sleeve shine.
 * [scale] is 1 for the 86×152 shelf box and grows with bigger boxes.
 */
@Composable
fun BoxFront(t: Title, scale: Float, modifier: Modifier = Modifier, dvd: Boolean = isDvd(t), inCase: Boolean = false) {
    if (dvd && !inCase) { DvdCase(modifier) { BoxFront(t, scale * 0.98f, Modifier.fillMaxSize(), dvd = true, inCase = true) }; return }
    val c = colorsOf(t)
    Box(modifier.background(Brush.verticalGradient(listOf(c.c1, c.c2)))) {
        Box(Modifier.fillMaxSize().drawBehind {
            drawRect(Brush.radialGradient(listOf(c.c3.alpha(0.47f), Color.Transparent),
                center = Offset(size.width / 2, size.height * 0.22f), radius = size.width * 0.9f))
        })
        val scan = if (Prefs.postersFirst && t.poster != null) null else t.box
        when {
            // the real sleeve: it has its own title and printing, so nothing is drawn over it but the shine
            // the whole front, never cut: the box takes the scan's shape, so at most it's squeezed a touch
            scan != null -> AsyncImage(model = scan.front, contentDescription = t.name,
                contentScale = if (dvd) ContentScale.Crop else ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize())
            t.poster != null -> PosterSleeve(t, c, scale, dvd)
            else -> {
                Row(Modifier.fillMaxWidth().padding(horizontal = (6 * scale).px, vertical = (6 * scale).px),
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    val st = TextStyle(fontFamily = Type.Mono, fontSize = (7 * scale).fs, letterSpacing = (0.6f * scale).fs,
                        color = Color.White.alpha(0.85f), shadow = Shadow(Color.Black, Offset(0f, 1f), 3f))
                    Text((t.art?.studio ?: "").uppercase(), style = st, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    Text(yearText(t), style = st, modifier = Modifier.padding(start = (4 * scale).px))
                }
                // no art: the title printed on the box, shrunk to fit rather than broken mid-word
                FitText(coverText(t).uppercase(), modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(0.6f)
                    .padding(start = (7 * scale).px, end = (7 * scale).px, bottom = (10 * scale).px),
                    style = TextStyle(fontFamily = Type.Oswald, fontWeight = FontWeight.Bold, fontSize = (15 * scale).fs,
                        lineHeight = (15 * scale).fs, color = Ink.CoverCream, shadow = coverShadow),
                    maxLines = 5, minScale = 0.55f, wordsWhole = true, align = Alignment.BottomStart)
            }
        }
        // shelf wear on made-up boxes (real scans have their own)
        if (scan == null && !dvd) Box(Modifier.fillMaxSize().boxWear(t, WearFace.Front))
        // a DVD's shine comes from its case's clear sleeve (DvdCase)
        if (!dvd) Sheen()
    }
}

@Composable
fun Sheen() {
    Box(Modifier.fillMaxSize().background(Brush.linearGradient(
        0f to Color.White.alpha(0.24f), 0.36f to Color.Transparent, 0.7f to Color.Transparent, 1f to Color.White.alpha(0.08f),
        start = Offset(0f, 0f), end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY))))
}

/** Lays text out sideways, reading top to bottom like a box spine. */
fun Modifier.sideways(): Modifier = this
    .layout { m, c ->
        val p = m.measure(Constraints(maxWidth = c.maxHeight, maxHeight = c.maxWidth))
        layout(p.height, p.width) { p.place(-(p.width - p.height) / 2, (p.width - p.height) / 2) }
    }
    .graphicsLayer { rotationZ = 90f }

/**
 * The spine of a made-up box. Like real store boxes it never says VHS or DVD: each sleeve look has its own
 * printed spine (studio at the top, title down the middle, rating at the bottom), see Spines.kt.
 */
@Composable
fun BoxSpine(t: Title, w: Dp, h: Dp, titleSize: Int = 22, modifier: Modifier = Modifier, dvd: Boolean = isDvd(t),
             style: SleeveStyle = sleeveStyle(t), inCase: Boolean = false) {
    if (style.kids && !dvd) {
        Box(modifier.size(w, h).boxWear(t, WearFace.Spine, t.box == null)) {
            KidsSpineBody(t, kidsTheme(style, colorsOf(t)), w, mini = false, titleSize = titleSize); SpineShine()
        }
        return
    }
    if (dvd && !inCase) { DvdSpineCase(modifier.size(w, h)) { BoxSpine(t, w, h, titleSize, Modifier.fillMaxSize(), dvd = true, style = style, inCase = true) }; return }
    val look = if (style.kids) GROWN_UP_LOOKS[Math.floorMod(lookKey(t).hashCode(), GROWN_UP_LOOKS.size)] else style
    Box(modifier.size(w, h).boxWear(t, WearFace.Spine, t.box == null && !dvd)) {
        PrintedSpine(t, look, w, h, titleSize, Modifier.fillMaxSize())
    }
}

/**
 * The movie's title running down a spine: its TMDB title logo in the logo's own colours, or the name in
 * type ([text], or bold type that shrinks to fit, never cut off with "…").
 *
 * A logo that's nearly square (a badge or a splat) comes out tiny turned sideways on a narrow spine, so
 * those get the name in type instead, like a real spine. [bg] is the spine colour behind the title: a
 * one-colour logo that would vanish into it (white on a pale spine, black on a black one) is printed in
 * [ink]; a logo of several colours keeps them and gets a thin outline that stands out from the spine,
 * instead of being flattened into a solid shape.
 */
@Composable
internal fun SpineTitle(t: Title, across: Float, titleSize: Int, maxLines: Int, bg: Color = Color(0xFF111111),
                        ink: Color = Ink.CoverCream, text: (@Composable () -> Unit)? = null) {
    val logo = t.art?.titleLogo
    val look = logo?.let { rememberLogoLook(it) }
    val info = (look as? LogoLook.Known)?.info
    if (logo == null || (info != null && info.aspect < SQUARISH)) {
        if (text != null) text() else FitText(coverText(t).uppercase(), modifier = Modifier.sideways(), maxLines = maxLines, minScale = 0.4f,
            textAlign = TextAlign.Center, align = Alignment.Center,
            style = TextStyle(fontFamily = Type.Oswald, fontWeight = FontWeight.Bold, fontSize = titleSize.fs,
                lineHeight = (titleSize * 1.08f).fs, letterSpacing = (titleSize * 0.04f).fs,
                color = if (contrast(ink, bg) < 2.2f) inkFor(bg) else ink,
                shadow = Shadow(Color(0xCC000000), Offset(0f, 2f), 3f)))
        return
    }
    // still being looked at: leave the spot empty for a blink rather than show the wrong thing
    if (look is LogoLook.Pending) return
    val blends = info != null && LogoInk.blendsInto(info, bg)
    val tint = if (blends && info!!.oneColour) (if (contrast(ink, bg) >= 3f) ink else inkFor(bg)) else null
    val outline = if (blends && !info!!.oneColour) inkFor(bg) else null
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val m = Modifier.requiredSize(maxHeight, maxWidth * across).graphicsLayer { rotationZ = 90f }
        if (outline != null) for ((dx, dy) in OUTLINE) AsyncImage(model = logo, contentDescription = null, contentScale = ContentScale.Fit,
            colorFilter = ColorFilter.tint(outline), modifier = Modifier.offset((dx * 1.6f).px, (dy * 1.6f).px).then(m))
        AsyncImage(model = logo, contentDescription = t.name, contentScale = ContentScale.Fit,
            colorFilter = tint?.let { ColorFilter.tint(it) }, modifier = m)
    }
}

/** Logos narrower than this (width over height) count as square-ish: too small turned down a spine. */
private const val SQUARISH = 2.2f

/** The eight directions the outline copies sit in. */
private val OUTLINE = listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f, 0.7f to 0.7f, -0.7f to 0.7f, 0.7f to -0.7f, -0.7f to -0.7f)

/**
 * A real barcode of [text] (Code 128), drawn to fill its box: bars run across a vertical one.
 * Each movie's comes from its IMDb id, so no two boxes share one.
 */
@Composable
fun Barcode(text: String, modifier: Modifier, vertical: Boolean = false, paper: Color = Color(0xFFF1F1EE)) {
    val widths = remember(text) { Code128.widths(text) }
    Box(modifier.background(paper).drawBehind {
        val quiet = 4f  // blank modules each side
        val total = widths.sum() + quiet * 2
        val along = if (vertical) size.height else size.width
        val unit = along / total
        var p = quiet * unit
        widths.forEachIndexed { i, wMod ->
            val bw = wMod * unit
            if (i % 2 == 0) {
                if (vertical) drawRect(Color(0xFF111111), Offset(size.width * 0.12f, p),
                    androidx.compose.ui.geometry.Size(size.width * 0.76f, bw))
                else drawRect(Color(0xFF111111), Offset(p, size.height * 0.12f), androidx.compose.ui.geometry.Size(bw, size.height * 0.76f))
            }
            p += bw
        }
    })
}

/**
 * The 3D rental box on the detail page. [angle] is how far the box is turned:
 * 24 = three-quarter view, 0 = front, 90 = spine, 180 = back.
 * Each side is squeezed by how far it faces away (a flat, even view of the box) and slid into place,
 * so the edges meet. This draws the same on every TV, unlike real 3D layers.
 */
@Composable
fun Box3D(t: Title, angle: Float, tapeText: String, dvd: Boolean, modifier: Modifier = Modifier) {
    val a by animateFloatAsState(angle, tween(700, easing = CubicBezierEasing(.3f, .7f, .2f, 1f)), label = "turn")
    val h = 336f
    val w = if (dvd) 238f else if (t.box != null) h * frontAspect(t) else 190f
    val d = if (dvd) 26f else 54f
    val density = LocalDensity.current.density
    val rad = Math.toRadians(a.toDouble())
    val toPx = Ui.unit * density
    // where each face's middle ends up (mockup pixels), and which way it faces
    val faces = listOf(
        Triple("front", (d / 2) * sin(rad).toFloat(), a),
        Triple("spine", -(w / 2) * cos(rad).toFloat(), a - 90f),
        Triple("back", -(d / 2) * sin(rad).toFloat(), a - 180f),
        Triple("edge", (w / 2) * cos(rad).toFloat(), a + 90f),
    )
    Box(modifier.size(w.px, h.px), contentAlignment = Alignment.Center) {
        for ((name, cx, face) in faces) {
            val f = ((face % 360f) + 540f) % 360f - 180f   // -180..180
            if (abs(f) >= 90f) continue
            val faceW = if (name == "front" || name == "back") w else d
            Box(Modifier.size(faceW.px, h.px).graphicsLayer {
                translationX = cx * toPx
                scaleX = cos(Math.toRadians(f.toDouble())).toFloat()
                clip = true
            }) {
                when (name) {
                    "front" -> Box(Modifier.fillMaxSize()) {
                        BoxFront(t, scale = 1.36f, modifier = Modifier.fillMaxSize(), dvd = dvd)
                        Box(Modifier.fillMaxSize().border(1.dp, Color.White.alpha(0.12f)))
                    }
                    "spine" -> t.box?.spine?.let { AsyncImage(model = it, contentDescription = null,
                        contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize()) }
                        ?: BoxSpine(t, d.px, h.px, titleSize = if (dvd) 14 else 22, dvd = dvd)
                    "back" -> t.box?.back?.let { AsyncImage(model = it, contentDescription = null,
                        contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize()) }
                        ?: if (dvd) DvdCase(Modifier.fillMaxSize(), openLeft = true) { BoxBack(t, tapeText, Modifier.fillMaxSize()) }
                        else BoxBack(t, tapeText, Modifier.fillMaxSize())
                    else -> Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xFF16161A), Color(0xFF0B0B0D)))))
                }
                // darken sides turned away from the light
                Box(Modifier.fillMaxSize().background(Color.Black.alpha((abs(f) / 90f) * 0.45f)))
            }
        }
    }
}

fun miniSpineWidth(t: Title) = if (isDvd(t)) 36 else 58
const val MINI_SPINE_HEIGHT = 168

/** The little upright spine used in "More like this" (DVDs thinner, like the real thing): the same printed spine as the box. */
@Composable
fun MiniSpine(t: Title, modifier: Modifier = Modifier) {
    val dvd = isDvd(t)
    val style = sleeveStyle(t)
    val w = miniSpineWidth(t).px
    val h = MINI_SPINE_HEIGHT.px
    if (style.kids && !dvd) {
        Box(modifier.size(w, h).clip(RoundedCornerShape(2.px)).boxWear(t, WearFace.Spine)) {
            KidsSpineBody(t, kidsTheme(style, colorsOf(t)), w, mini = true, titleSize = 16); SpineShine()
        }
        return
    }
    BoxSpine(t, w, h, titleSize = if (dvd) 11 else 15, modifier = modifier.clip(RoundedCornerShape(2.px)), dvd = dvd, style = style)
}
