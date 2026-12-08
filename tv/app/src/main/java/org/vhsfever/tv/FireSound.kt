package org.vhsfever.tv

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.Random
import kotlin.math.exp
import kotlin.math.max

/**
 * The fireplace's crackle, made on the TV as it plays (no recording, so nothing to license and no seam
 * where a loop would restart): a soft low roar, with little snaps and pops at random, now and then a few in a row.
 * Kept quiet under the music.
 */
class FireSound {
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ play() }, "fire-sound").apply { priority = Thread.NORM_PRIORITY + 1; start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
    }

    private fun play() {
        val rate = 22050
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(max(min, 8192))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: run { running = false; return }
        val gen = Crackle(rate)
        val buf = ShortArray(1024)
        try {
            track.play()
            while (running) {
                gen.fill(buf)
                if (track.write(buf, 0, buf.size) < 0) break
            }
        } catch (_: Exception) {
        } finally {
            runCatching { track.pause(); track.flush(); track.release() }
        }
    }
}

/** The sound itself, one sample at a time. Separate from the speaker so it can be checked in a test. */
class Crackle(private val rate: Int, seed: Long = System.nanoTime()) {
    private val rnd = Random(seed)
    private var low = 0f; private var mid = 0f       // the roar: noise with the highs taken off
    private var roarGain = .8f; private var roarTarget = .8f
    private var burstLeft = 0; private var burstEnv = 0f; private var burstDecay = 0f; private var burstAmp = 0f
    private var lastNoise = 0f; private var popLow = 0f; private var popWeight = 0f
    private var gapLeft = -1                          // a follow-up snap is due in this many samples (-1: none)
    private var fadeIn = 0                            // eases in over the first second, never a click on start
    private var n = 0L

    fun fill(out: ShortArray) {
        for (i in out.indices) out[i] = (next().coerceIn(-1f, 1f) * 32767f * .9f).toInt().toShort()
    }

    fun next(): Float {
        val white = rnd.nextFloat() * 2f - 1f
        // the roar: a deep rumble that slowly breathes louder and softer
        low += .025f * (white - low)
        mid += .2f * (white - mid)
        if (n % 4096 == 0L) roarTarget = .55f + rnd.nextFloat() * .45f
        roarGain += (roarTarget - roarGain) * .0004f
        val roar = (low * 2.2f + (mid - low) * .08f) * roarGain

        // snaps and pops: about seven a second, most small, a few loud
        if (burstLeft <= 0) {
            val due = if (gapLeft == 0) true else rnd.nextFloat() < 7f / rate
            if (gapLeft >= 0) gapLeft--
            if (due) {
                gapLeft = -1
                val len = (rate * (.002f + rnd.nextFloat() * .022f)).toInt().coerceAtLeast(8)
                burstLeft = len
                burstEnv = 1f
                burstDecay = exp(-5f / len)
                val r = rnd.nextFloat()
                burstAmp = .12f + r * r * r * .85f
                // a bigger, rounder pop now and then; mostly sharp little snaps
                popWeight = if (rnd.nextFloat() < .18f) .7f else .1f
                // snaps often come in little runs, like wood splitting
                if (rnd.nextFloat() < .35f) gapLeft = (rate * (.006f + rnd.nextFloat() * .05f)).toInt()
            }
        }
        var crack = 0f
        if (burstLeft > 0) {
            val sharp = white - lastNoise                // the highs: a dry snap
            popLow += .3f * (white - popLow)            // the lows: a woody pop
            crack = (sharp * (1f - popWeight) + popLow * popWeight * 2.5f) * burstEnv * burstAmp
            burstEnv *= burstDecay
            burstLeft--
        }
        lastNoise = white
        n++
        if (fadeIn < rate) fadeIn++
        return (roar * .3f + crack * .55f) * (fadeIn.toFloat() / rate)
    }
}
