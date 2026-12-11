package org.vhsfever.tv

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory

/**
 * Soundtracks TVs claim to handle but then fail on: the box advertises a Dolby
 * decoder, the player hands it the track, and creating the audio output fails
 * ("audio init fail") — sometimes wedging sound for every app until a restart.
 * Hiding the TV's own decoders for these formats sends them to the FFmpeg
 * software decoder instead, which decodes to plain PCM the TV accepts.
 * Everything else (AAC, MP3, Opus) still uses the TV's hardware.
 */
private val SOFTWARE_AUDIO = setOf(
    "audio/ac3", "audio/eac3", "audio/eac3-joc",
    "audio/vnd.dts", "audio/vnd.dts.hd", "audio/true-hd",
)

@OptIn(UnstableApi::class)
class FeverRenderersFactory(context: Context, private val downmix: Boolean = true) : NextRenderersFactory(context) {

    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>,
    ) {
        val selector = MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
            if (mimeType in SOFTWARE_AUDIO) emptyList()
            else mediaCodecSelector.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
        }
        super.buildAudioRenderers(
            context, extensionRendererMode, selector, enableDecoderFallback,
            audioSink, eventHandler, eventListener, out,
        )
    }

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: androidx.media3.exoplayer.video.VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {
        // TV hardware MPEG-2 decoders hang on DVD picture samples (the
        // phone, with no such decoder, plays the same disc smoothly via
        // FFmpeg). Hide the platform MPEG-2 decoder like Dolby audio.
        val selector = MediaCodecSelector { mimeType, requiresSecureDecoder, requiresTunnelingDecoder ->
            if (mimeType == "video/mpeg2") emptyList()
            else mediaCodecSelector.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
        }
        super.buildVideoRenderers(
            context, extensionRendererMode, selector, enableDecoderFallback,
            eventHandler, eventListener, allowedVideoJoiningTimeMs, out,
        )
    }

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink {
        // A decoded 5.1 soundtrack is six channels of PCM, which some TVs
        // refuse to play at all. Mix surround down to stereo; stereo and
        // mono tapes pass through untouched.
        val mixer = DownmixProcessor()
        // The mixer refuses any channel count it has no table for, so mono
        // and stereo need identity tables or every tape fails audio init.
        // Media3's ready-made downmix tables stop at 6 channels (asking for
        // 7 or 8 throws and crashes the player on open), so 6.1/7.1 are
        // supplied by hand: front pair kept, center and surrounds folded in
        // at -3 dB, LFE dropped. Coefficients are one row per input channel,
        // [left, right] per row.
        mixer.putChannelMixingMatrix(ChannelMixingMatrix.createForConstantPower(1, 1))
        mixer.putChannelMixingMatrix(ChannelMixingMatrix.createForConstantPower(2, 2))
        for (channels in 3..6) {
            mixer.putChannelMixingMatrix(ChannelMixingMatrix.createForConstantPower(channels, 2))
        }
        val c = 0.7071f
        // 6.1 inputs: FL FR FC LFE BC SL SR
        mixer.putChannelMixingMatrix(ChannelMixingMatrix(7, 2, floatArrayOf(
            1f, 0f,  0f, 1f,  c, c,  0f, 0f,  0.5f, 0.5f,  c, 0f,  0f, c,
        )))
        // 7.1 inputs: FL FR FC LFE BL BR SL SR
        mixer.putChannelMixingMatrix(ChannelMixingMatrix(8, 2, floatArrayOf(
            1f, 0f,  0f, 1f,  c, c,  0f, 0f,  c, 0f,  0f, c,  c, 0f,  0f, c,
        )))
        // Even with surround on, some boxes (AM9 Pro) refuse a 5.1 PCM
        // AudioTrack and the disc never starts. Ask the box first: if it
        // can't open 5.1 PCM, downmix anyway so 5.1 discs still play.
        val model = (android.os.Build.MODEL + " " + android.os.Build.MANUFACTURER).lowercase()
        val surroundOk = "am9" !in model && "ugoos" !in model &&
            android.media.AudioTrack.getMinBufferSize(
            48000, android.media.AudioFormat.CHANNEL_OUT_5POINT1,
            android.media.AudioFormat.ENCODING_PCM_16BIT) > 0
        return DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setAudioProcessors(if (downmix || !surroundOk) arrayOf(mixer) else emptyArray())
            .build()
    }
}

/**
 * Surround-to-stereo downmix that never refuses a tape: the channel mixer
 * only accepts 16-bit PCM with a table for the channel count, and anything
 * else (24-bit/float PCM, more than 8 channels) would fail audio init for
 * the whole file. Those pass through untouched instead.
 */
@OptIn(UnstableApi::class)
private class DownmixProcessor : BaseAudioProcessor() {
    private val mixer = ChannelMixingAudioProcessor()
    private var mixing = false

    fun putChannelMixingMatrix(matrix: ChannelMixingMatrix) = mixer.putChannelMixingMatrix(matrix)

    override fun onConfigure(input: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        mixing = input.encoding == C.ENCODING_PCM_16BIT && input.channelCount in 1..8
        return if (mixing) mixer.configure(input) else AudioProcessor.AudioFormat.NOT_SET
    }

    override fun queueInput(inputBuffer: java.nio.ByteBuffer) {
        // Copy through a scratch array: the buffers handed in here can turn
        // out to be the very buffer replaceOutputBuffer returns (the channel
        // mixer passes its input straight through for some layouts), and
        // ByteBuffer.put(itself) throws "The source buffer is this buffer".
        val source = if (!mixing) {
            inputBuffer
        } else {
            mixer.queueInput(inputBuffer)
            mixer.output
        }
        val bytes = ByteArray(source.remaining())
        source.get(bytes)
        val out = replaceOutputBuffer(bytes.size)
        out.put(bytes)
        out.flip()
    }

    override fun onFlush() { mixer.flush() }
    override fun onReset() { mixer.reset(); mixing = false }
}
