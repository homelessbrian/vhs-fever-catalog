package org.vhsfever.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FireplaceTest {
    /** The end of the loop is exactly its start, so the fire never jumps when it goes round. */
    @Test fun loopsWithNoSeam() {
        for (k in 1..41) for (ph in listOf(0f, .13f, .5f, .77f)) assertEquals(wave(0f, k, ph), wave(1f, k, ph), 1e-4f)
        assertEquals(flicker(0f), flicker(1f), 1e-4f)
    }

    /** The crackle is quiet, never clips, and actually crackles (some loud moments over a soft bed). */
    @Test fun crackleIsSubtle() {
        val c = Crackle(22050, seed = 1)
        val s = FloatArray(22050 * 10) { c.next() }
        val peak = s.maxOf { kotlin.math.abs(it) }
        val rms = kotlin.math.sqrt(s.drop(22050).map { it * it }.average()).toFloat()
        assertTrue("peak $peak", peak < .9f)
        assertTrue("rms $rms", rms in .005f..0.15f)
        assertTrue("no snaps", s.count { kotlin.math.abs(it) > rms * 4 } > 20)
    }

    @Test fun musicIsAllFromTheArchive() {
        assertTrue(CHRISTMAS_MUSIC.size >= 10)
        CHRISTMAS_MUSIC.forEach { assertTrue(it.url, it.url.startsWith("https://archive.org/download/")) }
    }
}
