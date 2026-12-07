package org.vhsfever.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import java.util.concurrent.ConcurrentHashMap

/** How readable one colour is on another: 1 = the same, 21 = black on white. */
fun contrast(a: Color, b: Color): Float {
    val la = a.luminance(); val lb = b.luminance()
    return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
}

/**
 * What a logo looks like, worked out once from its pixels (kept for the rest of the visit):
 * [lums] a sample of its solid pixels' brightness, [aspect] how wide it is for its height (empty
 * edges trimmed), and [oneColour] whether it's printed in a single colour (a plain white or black
 * wordmark) rather than several (coloured letters on a coloured badge, say).
 */
class LogoInfo(val lums: FloatArray, val aspect: Float, val oneColour: Boolean)

/** A logo's [LogoInfo]: still being looked at, couldn't be looked at, or known. */
sealed interface LogoLook {
    data object Pending : LogoLook
    data object Unknown : LogoLook
    class Known(val info: LogoInfo) : LogoLook
}

/**
 * Printing a logo in one flat colour only works for a one-colour logo. Flattening a logo made of several
 * colours (a badge with letters in it, a splat behind the name) turns it into a solid blob, so those
 * get the studio's name in type instead. Unknown logos (couldn't be checked) print as before.
 */
val LogoLook.printsInOneColour: Boolean get() = this !is LogoLook.Known || info.oneColour

@Composable
fun rememberLogoLook(url: String): LogoLook {
    val ctx = LocalContext.current
    val look by produceState<LogoLook>(LogoInk.cached(url)?.let { LogoLook.Known(it) } ?: LogoLook.Pending, url) {
        if (value is LogoLook.Pending)
            value = runCatching { LogoInk.load(ctx, url) }.getOrNull()?.let { LogoLook.Known(it) } ?: LogoLook.Unknown
    }
    return look
}

/**
 * Title logos from TMDB come in their own colours, and plenty are all white or all black. Printed on a pale
 * spine a white logo vanishes, and a black one vanishes on a black spine. This looks at a logo's pixels once
 * and says how to print it so it stands out.
 */
object LogoInk {
    private val seen = ConcurrentHashMap<String, LogoInfo>()

    fun cached(url: String): LogoInfo? = seen[url]

    suspend fun load(ctx: Context, url: String): LogoInfo? {
        seen[url]?.let { return it }
        val req = ImageRequest.Builder(ctx).data(url).allowHardware(false).size(240, 120).build()
        val result = ctx.imageLoader.execute(req) as? SuccessResult ?: return null
        val d = result.drawable
        val bmp = (d as? BitmapDrawable)?.bitmap ?: run {
            val w = d.intrinsicWidth.coerceIn(1, 480); val h = d.intrinsicHeight.coerceIn(1, 480)
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b ->
                d.setBounds(0, 0, w, h); d.draw(android.graphics.Canvas(b))
            }
        }
        return look(bmp).also { seen[url] = it }
    }

    private fun look(bmp: Bitmap): LogoInfo {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        // the logo's real extent: the box around its visible pixels, ignoring empty margins in the file
        var x0 = w; var x1 = -1; var y0 = h; var y1 = -1
        for (y in 0 until h) for (x in 0 until w) if ((px[y * w + x] ushr 24) > 40) {
            if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y
        }
        val aspect = if (x1 < x0) w.toFloat() / maxOf(1, h) else (x1 - x0 + 1).toFloat() / (y1 - y0 + 1)
        // solid pixels only (soft edges blend with whatever is behind and would read as extra colours)
        val step = maxOf(1, px.size / 6000)
        val solid = ArrayList<Int>()
        var i = 0
        while (i < px.size) { if ((px[i] ushr 24) > 160) solid.add(px[i]); i += step }
        val lums = FloatArray(solid.size) { Color(solid[it]).copy(alpha = 1f).luminance() }
        return LogoInfo(lums, aspect, oneColour(solid))
    }

    /** True when nearly all of the solid pixels are close to the logo's most common colour. */
    private fun oneColour(solid: List<Int>): Boolean {
        if (solid.isEmpty()) return true
        val buckets = HashMap<Int, Int>()
        for (p in solid) {
            val key = (((p shr 16) and 0xFF) shr 5 shl 6) or (((p shr 8) and 0xFF) shr 5 shl 3) or ((p and 0xFF) shr 5)
            buckets[key] = (buckets[key] ?: 0) + 1
        }
        val top = buckets.maxByOrNull { it.value }!!.key
        val r = ((top shr 6) and 7) * 32 + 16; val g = ((top shr 3) and 7) * 32 + 16; val b = (top and 7) * 32 + 16
        val near = solid.count { p ->
            val dr = ((p shr 16) and 0xFF) - r; val dg = ((p shr 8) and 0xFF) - g; val db = (p and 0xFF) - b
            dr * dr + dg * dg + db * db < 70 * 70
        }
        return near >= solid.size * 0.85f
    }

    /** True when over half of the logo would be hard to see on [bg]. */
    fun blendsInto(info: LogoInfo, bg: Color): Boolean {
        if (info.lums.isEmpty()) return false
        val lb = bg.luminance()
        val faint = info.lums.count { l -> (maxOf(l, lb) + 0.05f) / (minOf(l, lb) + 0.05f) < 1.9f }
        return faint >= info.lums.size * 0.5f
    }
}
