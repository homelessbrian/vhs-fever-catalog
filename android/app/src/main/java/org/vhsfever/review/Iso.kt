package org.vhsfever.review

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ts.PsExtractor
import java.io.IOException

// DVD ISO playback without downloading the disc: the Archive serves the ISO
// in pieces (HTTP range requests), so we read the disc's directory, find the
// main feature's VOB files inside VIDEO_TS, and present them to the player
// as one continuous MPEG program stream. No menus or extras — just the movie.

fun isIsoUrl(url: String): Boolean =
    url.substringBefore('?').endsWith(".iso", ignoreCase = true)

fun isoMediaSource(url: String): MediaSource {
    val http = DefaultHttpDataSource.Factory()
        .setUserAgent("VideoFever")
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(20000)
        .setReadTimeoutMs(30000)
    val item = MediaItem.Builder().setUri(url).setMimeType("video/mpeg").build()
    // The feature inside a DVD is an MPEG program stream; say so directly
    // instead of letting the player sniff every format it knows.
    val extractors = ExtractorsFactory { arrayOf(PsExtractor()) }
    return ProgressiveMediaSource.Factory(IsoDataSource.Factory(http), extractors)
        .createMediaSource(item)
}

private class IsoDataSource(private val upstreamFactory: DataSource.Factory) : DataSource {

    class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource = IsoDataSource(upstream)
    }

    private var listener: TransferListener? = null
    private var upstream: DataSource? = null
    private var uri: Uri? = null
    private var openSpec: DataSpec? = null

    // The feature's VOBs inside the ISO: (byte offset in ISO, length) each,
    // played back to back as one virtual stream.
    private var segments: List<Pair<Long, Long>> = emptyList()
    private var totalLength = 0L
    private var position = 0L
    private var remaining = 0L
    private var segmentIndex = -1
    private var segmentRemaining = 0L

    override fun addTransferListener(transferListener: TransferListener) {
        listener = transferListener
    }

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        openSpec = dataSpec
        if (segments.isEmpty()) segments = probeDisc(dataSpec.uri)
        totalLength = segments.sumOf { it.second }
        position = dataSpec.position
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) {
            totalLength - position
        } else {
            minOf(dataSpec.length, totalLength - position)
        }
        if (remaining < 0) throw IOException("ISO feature shorter than seek position")
        openSegmentAt(position)
        listener?.onTransferStart(this, dataSpec, false)
        return remaining
    }

    private fun openSegmentAt(virtualPos: Long) {
        upstream?.close()
        upstream = null
        var acc = 0L
        for ((i, seg) in segments.withIndex()) {
            if (virtualPos < acc + seg.second) {
                segmentIndex = i
                val within = virtualPos - acc
                segmentRemaining = seg.second - within
                val ds = upstreamFactory.createDataSource()
                val spec = DataSpec.Builder()
                    .setUri(uri!!)
                    .setPosition(seg.first + within)
                    .setLength(segmentRemaining)
                    .build()
                ds.open(spec)
                upstream = ds
                return
            }
            acc += seg.second
        }
        segmentIndex = segments.size
        segmentRemaining = 0
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        if (segmentRemaining == 0L) {
            if (segmentIndex + 1 >= segments.size) return C.RESULT_END_OF_INPUT
            openSegmentAt(position)
            if (segmentRemaining == 0L) return C.RESULT_END_OF_INPUT
        }
        val toRead = minOf(length.toLong(), remaining, segmentRemaining).toInt()
        val read = upstream!!.read(buffer, offset, toRead)
        if (read == C.RESULT_END_OF_INPUT) {
            // Segment ended early; move to the next VOB.
            segmentRemaining = 0
            return read(buffer, offset, length)
        }
        position += read
        remaining -= read
        segmentRemaining -= read
        openSpec?.let { listener?.onBytesTransferred(this, it, false, read) }
        return read
    }

    override fun getUri(): Uri? = uri

    override fun getResponseHeaders(): Map<String, List<String>> = emptyMap()

    override fun close() {
        upstream?.close()
        upstream = null
        openSpec?.let { listener?.onTransferEnd(this, it, false) }
    }

    // --- Disc probing: ISO9660 directory + VIDEO_TS listing over range reads ---

    private fun fetchRange(uri: Uri, start: Long, length: Long): ByteArray {
        val ds = upstreamFactory.createDataSource()
        try {
            val spec = DataSpec.Builder().setUri(uri).setPosition(start).setLength(length).build()
            ds.open(spec)
            val out = ByteArray(length.toInt())
            var got = 0
            while (got < out.size) {
                val n = ds.read(out, got, out.size - got)
                if (n == C.RESULT_END_OF_INPUT) break
                got += n
            }
            return out.copyOf(got)
        } finally {
            ds.close()
        }
    }

    private data class DirEntry(val name: String, val sector: Long, val length: Long, val isDir: Boolean)

    private fun listDir(uri: Uri, sector: Long, length: Long): List<DirEntry> {
        val data = fetchRange(uri, sector * 2048, length)
        val out = mutableListOf<DirEntry>()
        var i = 0
        while (i < data.size) {
            val recLen = data[i].toInt() and 0xFF
            if (recLen == 0) {
                i = (i / 2048 + 1) * 2048
                continue
            }
            val loc = le32(data, i + 2)
            val len = le32(data, i + 10)
            val flags = data[i + 25].toInt() and 0xFF
            val nameLen = data[i + 32].toInt() and 0xFF
            val name = String(data, i + 33, nameLen, Charsets.US_ASCII)
            out += DirEntry(name, loc, len, flags and 2 != 0)
            i += recLen
        }
        return out
    }

    private fun le32(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFF) or ((b[off + 1].toLong() and 0xFF) shl 8) or
            ((b[off + 2].toLong() and 0xFF) shl 16) or ((b[off + 3].toLong() and 0xFF) shl 24)

    private fun probeDisc(uri: Uri): List<Pair<Long, Long>> {
        val pvd = fetchRange(uri, 16 * 2048L, 2048)
        if (pvd.size < 190 || String(pvd, 1, 5, Charsets.US_ASCII) != "CD001") {
            throw IOException("Not an ISO9660 disc image")
        }
        val rootSector = le32(pvd, 156 + 2)
        val rootLength = le32(pvd, 156 + 10)
        val videoTs = listDir(uri, rootSector, rootLength)
            .firstOrNull { it.isDir && it.name.equals("VIDEO_TS", ignoreCase = true) }
            ?: throw IOException("No VIDEO_TS on this disc")
        val files = listDir(uri, videoTs.sector, videoTs.length)
            .map { it.copy(name = it.name.substringBefore(';').uppercase()) }

        // Group feature VOBs by title set (VTS_01_1.VOB, VTS_01_2.VOB, ...).
        // _0.VOB is the menu, so it never joins the feature.
        val vobRe = Regex("""VTS_(\d\d)_([1-9])\.VOB""")
        val sets = files.mapNotNull { f ->
            vobRe.matchEntire(f.name)?.let { m ->
                Triple(m.groupValues[1], m.groupValues[2].toInt(), f)
            }
        }.groupBy { it.first }
        if (sets.isEmpty()) throw IOException("No movie VOBs on this disc")

        // The feature is the largest title set on the disc.
        val feature = sets.values.maxByOrNull { parts -> parts.sumOf { it.third.length } }!!
        return feature.sortedBy { it.second }
            .map { it.third.sector * 2048 to it.third.length }
    }
}
