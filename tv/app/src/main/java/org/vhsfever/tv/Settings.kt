package org.vhsfever.tv

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Viewer settings, saved on this TV. Defaults match how the store always behaved. */
object Prefs {
    var postersFirst by mutableStateOf(false)   // covers: false = real box art, true = posters
    var kidsSection by mutableStateOf(true)
    var holidayShelves by mutableStateOf(true)
    var positionsTick by mutableStateOf(0)  // bumped when resume points are cleared
    var resume by mutableStateOf(true)          // pick up where you left off
    var subtitles by mutableStateOf(false)
    var surround by mutableStateOf(false)       // false = stereo downmix, true = original channels

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("store", Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        val p = prefs(ctx)
        postersFirst = p.getBoolean("posters_first", false)
        kidsSection = p.getBoolean("kids_section", true)
        holidayShelves = p.getBoolean("holiday_shelves", true)
        resume = p.getBoolean("resume", true)
        subtitles = p.getBoolean("subtitles", false)
        surround = p.getBoolean("surround", false)
    }

    fun set(ctx: Context, key: String, value: Boolean) {
        prefs(ctx).edit().putBoolean(key, value).apply()
        when (key) {
            "posters_first" -> postersFirst = value
            "kids_section" -> kidsSection = value
            "holiday_shelves" -> holidayShelves = value
            "resume" -> resume = value
            "subtitles" -> subtitles = value
            "surround" -> surround = value
        }
    }

    fun bool(ctx: Context, key: String, fallback: Boolean) = prefs(ctx).getBoolean(key, fallback)
}
