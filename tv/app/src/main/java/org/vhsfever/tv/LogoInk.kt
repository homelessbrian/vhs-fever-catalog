package org.vhsfever.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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
 * Title logos from TMDB come in their own colours, and plenty are all white or all black. Printed on a pale
 * spine a white logo vanishes, and a black one vanishes on a black spine. This looks at a logo's pixels once
 * (kept for the rest of the visit) and, when most of it would blend into the spine, says which colour to
 * print it in instead.
 */
object LogoInk {
    /** Each logo's pixel brightnesses (a sample of its solid pixels), by address. */
    private val seen = ConcurrentHashMap<String, FloatArray>()

    fun cached(url: String): FloatArray? = seen[url]

    suspend fun load(ctx: Context, url: String): FloatArray? {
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
        return brightness(bmp).also { seen[url] = it }
    }

    private fun brightness(bmp: Bitmap): FloatArray {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val step = maxOf(1, px.size / 6000)
        val out = ArrayList<Float>()
        var i = 0
        while (i < px.size) {
            val p = px[i]
            if ((p ushr 24) > 160) out.add(Color(p).copy(alpha = 1f).luminance())
            i += step
        }
        return out.toFloatArray()
    }

    /**
     * The colour to print the logo in on [bg], or null to keep its own colours. When over half of the logo
     * would be hard to see on [bg], it's printed in [ink] (or whichever of dark ink and cream stands out).
     */
    fun tintFor(lums: FloatArray, bg: Color, ink: Color): Color? {
        if (lums.isEmpty()) return null
        val lb = bg.luminance()
        val faint = lums.count { l -> (maxOf(l, lb) + 0.05f) / (minOf(l, lb) + 0.05f) < 1.9f }
        if (faint < lums.size * 0.5f) return null
        return if (contrast(ink, bg) >= 3f) ink else inkFor(bg)
    }
}
