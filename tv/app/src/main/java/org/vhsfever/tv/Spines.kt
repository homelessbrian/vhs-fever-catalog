package org.vhsfever.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Text
import coil.compose.AsyncImage

/*
 * The printed spines of made-up boxes. Like the boxes in a real store they never say "VHS" or "DVD": the studio's
 * logo sits at the top, the title runs down the middle and the rating box sits at the bottom. Each grown-up sleeve
 * look has its own spine, so the side carries on the front's design (Gold Foil front, Gold Foil spine).
 * Everything is sized from the spine's own height and width, so the same look works on the 3D box, the small
 * "More like this" spines, a thin DVD case and the shelf.
 */

private val SpCream = Ink.CoverCream
private val SpGold = Color(0xFFD9B25A)
private val SpPink = Color(0xFFFF3FB4)
private val SpBlue = Color(0xFF45E3FF)
private val SpPaper = Color(0xFFF1ECE0)
private val SpInk = Color(0xFF121114)

internal fun inkFor(bg: Color) = if (bg.luminance() > 0.45f) SpInk else SpCream

/** Everything one spine needs, in mockup units: [s] is 1 for the full 336-tall spine, [wu] the spine's width. */
private class SpineKit(val t: Title, val c: BoxColors, val s: Float, val wu: Float, val titleSize: Int) {
    val art = t.art
    val rating = art?.rating?.takeIf { it.isNotBlank() }
    val studio = art?.studio?.takeIf { it.isNotBlank() }?.uppercase()
    val studioLogo = art?.studioLogo
    /** Too thin for anything but the title (the shelf's side view). */
    val tiny = wu < 22f
    /** Pixels per mockup unit at this spine's size, for drawing. */
    fun u(density: Float) = s * Ui.unit * density
    fun d(v: Float): Dp = (v * s).px
    /** The top and bottom zones: a fixed share of the height, never more than the spine is wide. */
    val topH = minOf(42f * s, wu * 0.95f)
    val bottomH = minOf(42f * s, wu * 1.05f)
}

/** The printed spine for a grown-up look. [w] and [h] are the printed part (a DVD's plastic is drawn around it). */
@Composable
internal fun PrintedSpine(t: Title, style: SleeveStyle, w: Dp, h: Dp, titleSize: Int, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.size(w, h)) {
        val k = SpineKit(t, colorsOf(t), (maxHeight.value / Ui.unit) / 336f, maxWidth.value / Ui.unit, titleSize)
        when (style) {
            SleeveStyle.StudioHeader -> SpStudioHeader(k)
            SleeveStyle.ColorFade -> SpColorFade(k)
            SleeveStyle.Spectrum -> SpSpectrum(k)
            SleeveStyle.Framed -> SpFramed(k)
            SleeveStyle.BigStudio -> SpBigStudio(k)
            SleeveStyle.CornerSash -> SpCornerSash(k)
            SleeveStyle.SynthGrid -> SpSynthGrid(k)
            SleeveStyle.GoldFoil -> SpGoldFoil(k)
            SleeveStyle.RentalStickers -> SpRentalStickers(k)
            SleeveStyle.WhiteLabel -> SpWhiteLabel(k)
            SleeveStyle.Halftone -> SpHalftone(k)
            SleeveStyle.Neon -> SpNeon(k)
            SleeveStyle.DiagonalSplit -> SpDiagonalSplit(k)
            else -> SpClassic(k)
        }
        SpineShine()
    }
}

// ---- shared pieces ----

/** The studio's logo printed in one colour across the spine, or its name when TMDB has no logo. */
@Composable
private fun StudioMark(k: SpineKit, color: Color, modifier: Modifier = Modifier, family: FontFamily = Type.Oswald,
                       italic: Boolean = false, big: Boolean = false) {
    if (k.tiny) return
    Box(modifier.fillMaxSize().padding(horizontal = (k.wu * 0.1f).px, vertical = k.d(4f)), contentAlignment = Alignment.Center) {
        val logo = k.studioLogo?.takeIf { LocalPosterStandIn.current == null }
        // a logo of several colours turns into a solid blob printed in one, so those get the name instead
        val look = logo?.let { rememberLogoLook(it) }
        if (look is LogoLook.Pending) return@Box
        if (logo != null && look!!.printsInOneColour) AsyncImage(model = logo, contentDescription = k.art?.studio,
            colorFilter = ColorFilter.tint(color), contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        else if (k.studio != null) FitText(k.studio, TextStyle(fontFamily = family,
            fontWeight = if (family == Type.Oswald) FontWeight.Medium else FontWeight.Black,
            fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
            fontSize = ((if (big) 13f else 10f) * k.s).fs, lineHeight = ((if (big) 13f else 10f) * k.s).fs,
            letterSpacing = (0.6f * k.s).fs, color = color),
            Modifier.fillMaxSize(), maxLines = 2, minScale = 0.4f, wordsWhole = true, textAlign = TextAlign.Center, align = Alignment.Center)
    }
}

/** The rating in its little printed box; with no rating, the year in small type. */
@Composable
private fun RatingMark(k: SpineKit, color: Color, modifier: Modifier = Modifier, round: Boolean = false) {
    if (k.tiny) return
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val r = k.rating
        if (r != null) {
            val side = minOf(26f * k.s, k.wu * 0.5f)
            Box(Modifier.size(side.px).border(maxOf(1f, 2f * k.s).px, color, if (round) CircleShape else RoundedCornerShape(1.px)),
                contentAlignment = Alignment.Center) {
                Text(r, maxLines = 1, softWrap = false, style = TextStyle(fontFamily = Type.Oswald, fontWeight = FontWeight.Bold,
                    fontSize = (side * (if (r.length > 2) 0.36f else 0.56f)).fs, color = color))
            }
        } else {
            val y = yearText(k.t)
            if (y.isNotBlank()) Text(y, maxLines = 1, softWrap = false, style = TextStyle(fontFamily = Type.Mono,
                fontSize = minOf(10f * k.s, k.wu * 0.2f).fs, letterSpacing = (0.8f * k.s).fs, color = color))
        }
    }
}

/**
 * The title running down the spine: the movie's TMDB title logo in its own colours, or the name in the
 * look's lettering, shrunk to fit rather than cut off.
 */
@Composable
private fun TitleDown(k: SpineKit, color: Color, modifier: Modifier = Modifier, family: FontFamily = Type.Oswald,
                      weight: FontWeight = FontWeight.Bold, italic: Boolean = false, glow: Color? = null, across: Float = 0.8f,
                      bg: Color = k.c.c2) {
    // never print the title in a colour that disappears into the spine (cream on a pale spine, say)
    val ink = if (contrast(color, bg) < 2.2f) inkFor(bg) else color
    Box(modifier.fillMaxSize().padding(vertical = k.d(10f)), contentAlignment = Alignment.Center) {
        val text = @Composable {
            val size = k.titleSize.toFloat()
            FitText(coverText(k.t).uppercase(), modifier = Modifier.sideways(), maxLines = if (k.tiny) 1 else 2, minScale = 0.35f,
                textAlign = TextAlign.Center, align = Alignment.Center, wordsWhole = true,
                style = TextStyle(fontFamily = family, fontWeight = weight, fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
                    fontSize = size.fs, lineHeight = (size * 1.06f).fs, letterSpacing = (size * 0.04f).fs, color = ink,
                    shadow = glow?.let { Shadow(it, Offset.Zero, 10f) } ?: Shadow(Color(0x99000000), Offset(0f, 2f), 3f)))
        }
        if (k.art?.titleLogo != null && !k.tiny) SpineTitle(k.t, across, k.titleSize, maxLines = 2, bg = bg, ink = ink, text = text)
        else text()
    }
}

/** A spine split into its studio zone, the title and the rating zone. */
@Composable
private fun Zones(k: SpineKit, modifier: Modifier = Modifier, topH: Float = k.topH, bottomH: Float = k.bottomH,
                  top: @Composable () -> Unit, middle: @Composable ColumnScope.() -> Unit, bottom: @Composable () -> Unit) {
    Column(modifier.fillMaxSize()) {
        if (!k.tiny) Box(Modifier.fillMaxWidth().height(topH.px)) { top() }
        middle()
        if (!k.tiny) Box(Modifier.fillMaxWidth().height(bottomH.px)) { bottom() }
    }
}

@Composable private fun Rule(k: SpineKit, color: Color, thick: Float = 2f) =
    Box(Modifier.fillMaxWidth().height(maxOf(1f, thick * k.s).px).background(color))

/** Light catching the plastic sleeve: brighter on the left edge, a touch darker on the right. */
@Composable
internal fun SpineShine() {
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
        0f to Color.White.alpha(0.18f), 0.3f to Color.Transparent, 0.75f to Color.Transparent, 1f to Color.Black.alpha(0.22f))))
}

// ---- the looks, in the same order as the fronts ----

/** 1 · Classic: the poster's dark colour, the studio on a band of its main colour, an accent rule under it. */
@Composable
private fun SpClassic(k: SpineKit) = Zones(k, Modifier.background(Brush.horizontalGradient(listOf(k.c.c2, lerp(k.c.c2, k.c.c1, 0.35f)))),
    top = { Box(Modifier.fillMaxSize().background(k.c.c1)) { StudioMark(k, inkFor(k.c.c1)) } },
    middle = { Rule(k, k.c.c3, 3f); TitleDown(k, SpCream, Modifier.weight(1f)); Rule(k, k.c.c3, 3f) },
    bottom = { RatingMark(k, SpCream) })

/** 2 · Studio Header: black with the two-colour rule under the studio and over the rating. */
@Composable
private fun SpStudioHeader(k: SpineKit) = Zones(k, Modifier.background(Color(0xFF0B0B0C)),
    top = { StudioMark(k, SpCream) },
    middle = {
        Rule(k, k.c.c1); Rule(k, k.c.c3)
        TitleDown(k, SpCream, Modifier.weight(1f), bg = Color(0xFF0B0B0C))
        Rule(k, k.c.c3); Rule(k, k.c.c1)
    },
    bottom = { RatingMark(k, SpCream) })

/** 3 · Colour Fade: the poster's top colour melting into its bottom one, no hard edges. */
@Composable
private fun SpColorFade(k: SpineKit) {
    val top = k.c.top ?: k.c.c1
    val bottom = k.c.bottom ?: k.c.c2
    Zones(k, Modifier.background(Brush.verticalGradient(0f to top, 0.5f to lerp(top, bottom, 0.5f), 1f to bottom)),
        top = { StudioMark(k, inkFor(top)) },
        middle = { TitleDown(k, inkFor(lerp(top, bottom, 0.5f)), Modifier.weight(1f), bg = lerp(top, bottom, 0.5f)) },
        bottom = { RatingMark(k, inkFor(bottom)) })
}

/** 4 · Spectrum: near-black with thin stripes in the poster's colours. */
@Composable
private fun SpSpectrum(k: SpineKit) {
    val stripes = listOf(k.c.c1, lerp(k.c.c1, k.c.c3, 0.5f), k.c.c3)
    @Composable fun band(cs: List<Color>) = Column(Modifier.fillMaxWidth().padding(vertical = k.d(2f)),
        verticalArrangement = Arrangement.spacedBy(k.d(1.4f))) { for (c in cs) Rule(k, c, 2.4f) }
    Zones(k, Modifier.background(Color(0xFF0D0C0E)),
        top = { StudioMark(k, SpCream) },
        middle = { band(stripes); TitleDown(k, SpCream, Modifier.weight(1f), bg = Color(0xFF0D0C0E)); band(stripes.reversed()) },
        bottom = { RatingMark(k, SpCream) })
}

/** 5 · Framed: the title in a thin cream frame on the poster's dark colour. */
@Composable
private fun SpFramed(k: SpineKit) = Zones(k, Modifier.background(k.c.c2),
    top = { StudioMark(k, SpCream) },
    middle = {
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = (k.wu * 0.12f).px)
            .border(maxOf(1f, 2f * k.s).px, SpCream).padding(maxOf(1f, 2.4f * k.s).px)
            .border(maxOf(1f, 0.8f * k.s).px, SpCream.alpha(0.6f))) {
            TitleDown(k, SpCream, across = 0.72f)
        }
    },
    bottom = { RatingMark(k, SpCream) })

/** 6 · Big Studio: a tall block of the poster's main colour with the studio printed big. */
@Composable
private fun SpBigStudio(k: SpineKit) = Zones(k, Modifier.background(k.c.c2), topH = minOf(64f * k.s, k.wu * 1.3f),
    top = { Box(Modifier.fillMaxSize().background(k.c.c1)) { StudioMark(k, inkFor(k.c.c1), family = Type.Anton, big = true) } },
    middle = { TitleDown(k, SpCream, Modifier.weight(1f)) },
    bottom = { RatingMark(k, SpCream) })

/** 7 · Corner Sash: a slanted sash in the poster's main colour under the studio, an accent line along the bottom. */
@Composable
private fun SpCornerSash(k: SpineKit) = Zones(k, Modifier.background(k.c.c2).drawBehind {
        val u = k.u(density)
        val y = k.topH * u
        val band = 14f * u
        drawPath(Path().apply {
            moveTo(0f, y + band * 0.4f); lineTo(size.width, y - band * 0.6f); lineTo(size.width, y + band * 0.4f); lineTo(0f, y + band * 1.4f); close()
        }, k.c.c1)
    },
    top = { StudioMark(k, SpCream) },
    middle = { TitleDown(k, SpCream, Modifier.weight(1f).padding(top = k.d(10f))); Rule(k, k.c.c3, 1.6f) },
    bottom = { RatingMark(k, SpCream) })

/** 8 · Synth Grid: deep purple with a glowing grid top and bottom, neon lettering. */
@Composable
private fun SpSynthGrid(k: SpineKit) {
    val cyan = Color(0xFF59E6FF)
    val pink = Color(0xFFFFD6F0)
    fun Modifier.grid() = drawBehind {
        val line = Color(0x8CFF3CC8); val u = k.u(density); val lw = maxOf(1f, 0.6f * u)
        var x = 0f; while (x < size.width) { drawLine(line, Offset(x, 0f), Offset(x, size.height), lw); x += 9f * u }
        var y = 0f; while (y < size.height) { drawLine(line, Offset(0f, y), Offset(size.width, y), lw); y += 6f * u }
    }
    Zones(k, Modifier.background(Brush.verticalGradient(listOf(Color(0xFF1B0B2E), Color(0xFF2C0C3E), Color(0xFF1B0B2E)))),
        top = { Box(Modifier.fillMaxSize().grid()) { StudioMark(k, pink) } },
        middle = { TitleDown(k, pink, Modifier.weight(1f), family = Type.Orbitron, weight = FontWeight.ExtraBold, glow = SpPink, bg = Color(0xFF2C0C3E)) },
        bottom = { Box(Modifier.fillMaxSize().grid()) { RatingMark(k, cyan) } })
}

/** 9 · Gold Foil: black with double gold rules and italic serif, like the "classics" collections. */
@Composable
private fun SpGoldFoil(k: SpineKit) {
    @Composable fun rules() = Column(Modifier.fillMaxWidth().padding(horizontal = (k.wu * 0.08f).px),
        verticalArrangement = Arrangement.spacedBy(k.d(2.2f))) { Rule(k, SpGold, 1.2f); Rule(k, SpGold, 1.2f) }
    Zones(k, Modifier.background(Color(0xFF0A0A0A)),
        top = { StudioMark(k, SpGold, family = Type.Playfair, italic = true) },
        middle = { rules(); TitleDown(k, SpGold, Modifier.weight(1f), family = Type.Playfair, weight = FontWeight.Black, italic = true, bg = Color(0xFF0A0A0A)); rules() },
        bottom = { RatingMark(k, SpGold, round = true) })
}

/** 10 · Rental Stickers: plain print with the store's own stickers on it: a price dot and the rental barcode. */
@Composable
private fun SpRentalStickers(k: SpineKit) = Zones(k, Modifier.background(Brush.horizontalGradient(listOf(k.c.c2, lerp(k.c.c2, k.c.c1, 0.3f)))),
    bottomH = minOf(96f * k.s, k.wu * 2.2f),
    top = { StudioMark(k, SpCream) },
    middle = {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            TitleDown(k, SpCream)
            if (!k.tiny) Box(Modifier.align(Alignment.TopCenter).padding(top = k.d(6f)).size(minOf(20f * k.s, k.wu * 0.42f).px)
                .rotate(-12f).clip(CircleShape).background(Color(0xFFFFD23A)))
        }
    },
    bottom = {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(0.42f)) { RatingMark(k, SpCream) }
            // the store's barcode label, stuck on a little crooked
            Column(Modifier.weight(0.58f).padding(bottom = k.d(6f)).widthIn(max = (k.wu * 0.78f).px).rotate(1.5f)
                .background(Color.White).padding(k.d(2f)), horizontalAlignment = Alignment.CenterHorizontally) {
                Barcode(barcodeText(k.t), Modifier.weight(1f).fillMaxWidth(), vertical = true, paper = Color.White)
                Text("VIDEO FEVER", maxLines = 1, softWrap = false, style = TextStyle(fontFamily = Type.Oswald, fontWeight = FontWeight.Bold,
                    fontSize = minOf(5.5f * k.s, k.wu * 0.12f).fs, color = Color(0xFFB3151A)))
            }
        }
    })

/** 11 · White Label: cream paper ends with dark print, the title on a band of the poster's dark colour. */
@Composable
private fun SpWhiteLabel(k: SpineKit) = Zones(k, Modifier.background(SpPaper),
    top = { StudioMark(k, SpInk) },
    middle = {
        Rule(k, k.c.c1, 3f)
        Box(Modifier.weight(1f).fillMaxWidth().background(k.c.c2)) { TitleDown(k, SpCream) }
        Rule(k, k.c.c1, 3f)
    },
    bottom = { RatingMark(k, SpInk) })

/** 12 · Halftone: the poster's main colour with a printed dot texture, the ends in its dark colour. */
@Composable
private fun SpHalftone(k: SpineKit) = Zones(k, Modifier.background(k.c.c1).drawBehind {
        val u = k.u(density); val step = 4.6f * u; val r = 0.95f * u
        val dot = Color.Black.alpha(0.28f)
        var y = step / 2; var row = 0
        while (y < size.height) {
            var x = if (row % 2 == 0) step / 2 else step
            while (x < size.width) { drawCircle(dot, r, Offset(x, y)); x += step }
            y += step; row++
        }
    },
    top = { Box(Modifier.fillMaxSize().background(k.c.c2)) { StudioMark(k, SpCream) } },
    middle = { TitleDown(k, SpCream, Modifier.weight(1f), bg = k.c.c1) },
    bottom = { Box(Modifier.fillMaxSize().background(k.c.c2)) { RatingMark(k, SpCream) } })

/** 13 · Neon: black with a pink tube down one edge and a blue one down the other, glowing lettering. */
@Composable
private fun SpNeon(k: SpineKit) = Zones(k, Modifier.background(Color(0xFF07060C)).drawBehind {
        val u = k.u(density)
        for ((x, color) in listOf(3f * u to SpPink, size.width - 3f * u to SpBlue))
            for ((w, a) in listOf(6f to 0.12f, 3.6f to 0.25f, 1.3f to 1f))
                drawLine(color.alpha(a), Offset(x, 0f), Offset(x, size.height), maxOf(1f, w * u))
    },
    top = { StudioMark(k, Color(0xFFBFF4FF)) },
    middle = { TitleDown(k, Color(0xFFFFD6F0), Modifier.weight(1f), glow = SpPink, across = 0.72f, bg = Color(0xFF07060C)) },
    bottom = { RatingMark(k, Color(0xFFFFD6F0)) })

/** 14 · Diagonal Split: two poster colours meeting on a slant at each end. */
@Composable
private fun SpDiagonalSplit(k: SpineKit) {
    fun Modifier.split(first: Color, second: Color) = drawBehind {
        drawRect(second)
        drawPath(Path().apply {
            moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width, size.height * 0.25f); lineTo(0f, size.height * 0.75f); close()
        }, first)
    }
    Zones(k, Modifier.background(k.c.c2),
        top = { Box(Modifier.fillMaxSize().split(k.c.c1, k.c.c2)) { StudioMark(k, SpCream) } },
        middle = { TitleDown(k, SpCream, Modifier.weight(1f)) },
        bottom = { Box(Modifier.fillMaxSize().split(k.c.c2, k.c.c1)) { RatingMark(k, SpCream) } })
}
