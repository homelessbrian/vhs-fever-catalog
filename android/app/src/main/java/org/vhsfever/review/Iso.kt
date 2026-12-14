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
    val extractors = ExtractorsFactory { arrayOf(DvdExtractor(url)) }
    return ProgressiveMediaSource.Factory(IsoDataSource.Factory(http), extractors)
        .createMediaSource(item)
}

private val discLayouts = java.util.concurrent.ConcurrentHashMap<String, List<Pair<Long, Long>>>()
private val discDurationsUs = java.util.concurrent.ConcurrentHashMap<String, Long>()

/** One audio track on a DVD, from the disc's own IFO table. */
data class DiscAudioTrack(
    val substream: Int, val label: String, val detail: String,
    val normal: Boolean, val channels: Int, val language: String?,
)

private val discAudio = java.util.concurrent.ConcurrentHashMap<String, List<DiscAudioTrack>>()
private val discAudioChoice = java.util.concurrent.ConcurrentHashMap<String, Int>()

/** Audio tracks the disc itself lists (empty until the disc has been probed). */
fun discAudioTracks(url: String): List<DiscAudioTrack> = discAudio[url] ?: emptyList()

/** The substream that will play: Brian's pick, else the normal track. */
fun discAudioSelected(url: String): Int? =
    discAudioChoice[url] ?: discAudio[url]?.firstOrNull { it.normal }?.substream
        ?: discAudio[url]?.firstOrNull()?.substream

fun setDiscAudio(url: String, substream: Int) { discAudioChoice[url] = substream }

/** One subtitle track on a DVD, from the disc's own IFO table. */
data class DiscSubTrack(val substream: Int, val label: String, val forced: Boolean, val language: String?)

private val discSubs = java.util.concurrent.ConcurrentHashMap<String, List<DiscSubTrack>>()
private val discSubChoice = java.util.concurrent.ConcurrentHashMap<String, Int>()
private val discPalettes = java.util.concurrent.ConcurrentHashMap<String, IntArray>()

/** Subtitle tracks the disc itself lists (empty until probed, or none on the disc). */
fun discSubTracks(url: String): List<DiscSubTrack> = discSubs[url] ?: emptyList()

/** Brian's subtitle pick, or null for off (forced captions still show). */
fun discSubSelected(url: String): Int? = discSubChoice[url]?.takeIf { it >= 0 }

fun setDiscSub(url: String, substream: Int?) { discSubChoice[url] = substream ?: -1 }

/** A decoded DVD subtitle picture with its display window (microseconds, disc time). */
class DiscSubtitle(
    val bitmap: android.graphics.Bitmap,
    val startUs: Long, val endUs: Long,
    val x: Int, val y: Int, val width: Int, val height: Int,
)

private class SubHolder { @Volatile var current: DiscSubtitle? = null }
private val discSubState = java.util.concurrent.ConcurrentHashMap<String, SubHolder>()

/** Latest decoded subtitle for this disc; UI shows it while position is in its window. */
fun discSubtitle(url: String): DiscSubtitle? = discSubState[url]?.current

/** One title (episode/feature/extra) on a DVD. */
data class DiscTitle(val index: Int, val label: String, val durationSec: Long?, val chapters: Int?)

private class TitleData(
    val title: DiscTitle, val segments: List<Pair<Long, Long>>,
    val audio: List<DiscAudioTrack>, val subs: List<DiscSubTrack>,
    val palette: IntArray?, val durationUs: Long?,
)
private val discTitleData = java.util.concurrent.ConcurrentHashMap<String, List<TitleData>>()
private val discTitleChoice = java.util.concurrent.ConcurrentHashMap<String, Int>()

fun discTitles(url: String): List<DiscTitle> = discTitleData[url]?.map { it.title } ?: emptyList()
fun discTitleSelected(url: String): Int = discTitleChoice[url] ?: 0

/** Switch the disc to another title: segments, audio/subtitle tables, palette. */
fun setDiscTitle(url: String, index: Int) {
    val data = discTitleData[url]?.getOrNull(index) ?: return
    discTitleChoice[url] = index
    discLayouts[url] = data.segments
    if (data.audio.isNotEmpty()) {
        discAudio[url] = data.audio
        val pick = data.audio.filter { it.normal }
            .sortedWith(compareByDescending<DiscAudioTrack> { it.language == "en" }
                .thenByDescending { it.channels }).firstOrNull() ?: data.audio.first()
        discAudioChoice[url] = pick.substream
    }
    discSubs[url] = data.subs
    discSubChoice.remove(url)
    data.palette?.let { discPalettes[url] = it }
    data.durationUs?.let { discDurationsUs[url] = it } ?: discDurationsUs.remove(url)
    publishSubtitle(url, null)
}

private fun publishSubtitle(url: String, sub: DiscSubtitle?) {
    discSubState.getOrPut(url) { SubHolder() }.current = sub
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
        if (segments.isEmpty()) {
            // Reading the disc directory is several slow range requests;
            // remember the layout so reopening/seeking doesn't redo it.
            val key = dataSpec.uri.toString()
            segments = discLayouts[key] ?: probeDisc(dataSpec.uri).also { discLayouts[key] = it }
        }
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

    private fun scanPtsUs(data: ByteArray, wantMax: Boolean): Long? {
        // Walk pack/PES structure properly: scanning raw bytes finds fake
        // start codes inside picture data with garbage timestamps, which
        // made discs report 25+ hour durations.
        var result: Long? = null
        var i = 0
        while (i + 14 < data.size) {
            if (!(data[i].toInt() == 0 && data[i + 1].toInt() == 0 &&
                    data[i + 2].toInt() == 1)) { i++; continue }
            val streamId = data[i + 3].toInt() and 0xFF
            if (streamId == 0xBA) {
                i += 14 + (data[i + 13].toInt() and 0x07)
                continue
            }
            val length = ((data[i + 4].toInt() and 0xFF) shl 8) or
                (data[i + 5].toInt() and 0xFF)
            if (length == 0) { i += 4; continue }
            if ((streamId in 0xE0..0xEF || streamId == 0xBD) &&
                i + 14 < data.size &&
                (data[i + 7].toInt() shr 6 and 0x03) != 0) {
                val b = i + 9
                val pts = ((data[b].toLong() and 0x0E) shl 29) or
                    ((data[b + 1].toLong() and 0xFF) shl 22) or
                    ((data[b + 2].toLong() and 0xFE) shl 14) or
                    ((data[b + 3].toLong() and 0xFF) shl 7) or
                    ((data[b + 4].toLong() and 0xFE) shr 1)
                val us = pts * 100 / 9
                result = when {
                    result == null -> us
                    wantMax -> maxOf(result, us)
                    else -> minOf(result, us)
                }
            }
            i += 6 + length
        }
        return result
    }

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
        val vobRe = Regex("""VTS_(\d\d)_([1-9])\.VOB""")
        val sets = files.mapNotNull { f ->
            vobRe.matchEntire(f.name)?.let { m -> Triple(m.groupValues[1], m.groupValues[2].toInt(), f) }
        }.groupBy { it.first }
        if (sets.isEmpty()) throw IOException("No movie VOBs on this disc")

        // Every title set big enough to be a feature/episode, not just the
        // largest: TV discs put each episode in its own set.
        val big = sets.filter { (_, parts) -> parts.sumOf { it.third.length } > 50_000_000 }
            .ifEmpty { mapOf(sets.maxByOrNull { it.value.sumOf { p -> p.third.length } }!!.key to
                sets.maxByOrNull { it.value.sumOf { p -> p.third.length } }!!.value) }

        // Disc title order from VIDEO_TS.IFO TT_SRPT.
        val ttOrder = mutableMapOf<String, Pair<Int, Int>>() // setId -> (titleNo, chapters)
        try {
            val vmg = files.firstOrNull { it.name == "VIDEO_TS.IFO" }
            if (vmg != null) {
                val head = fetchRange(uri, vmg.sector * 2048, 2048)
                fun be32(o: Int) = ((head[o].toInt() and 0xFF) shl 24) or ((head[o+1].toInt() and 0xFF) shl 16) or
                    ((head[o+2].toInt() and 0xFF) shl 8) or (head[o+3].toInt() and 0xFF)
                val ttSector = be32(0xC4)
                if (ttSector > 0) {
                    val tt = fetchRange(uri, vmg.sector * 2048 + ttSector * 2048L, 4096)
                    val nr = ((tt[0].toInt() and 0xFF) shl 8) or (tt[1].toInt() and 0xFF)
                    for (i in 0 until minOf(nr, 99)) {
                        val o = 8 + i * 12
                        if (o + 12 > tt.size) break
                        val vts = tt[o + 6].toInt() and 0xFF
                        val chapters = ((tt[o+2].toInt() and 0xFF) shl 8) or (tt[o+3].toInt() and 0xFF)
                        ttOrder.putIfAbsent("%02d".format(vts), (i + 1) to chapters)
                    }
                }
            }
        } catch (e: Exception) {
        }

        val titles = mutableListOf<TitleData>()
        val orderedSets = big.entries.sortedWith(
            compareBy<Map.Entry<String, List<Triple<String, Int, DirEntry>>>> { ttOrder[it.key]?.first ?: 999 }
                .thenByDescending { it.value.sumOf { p -> p.third.length } })
        for ((setId, parts) in orderedSets) {
            val segments = parts.sortedBy { it.second }.map { it.third.sector * 2048 to it.third.length }
            var audio: List<DiscAudioTrack> = emptyList()
            var subTracks: List<DiscSubTrack> = emptyList()
            var paletteOut: IntArray? = null
            var pgcDurationSec: Long? = null
            var chaptersOut: Int? = ttOrder[setId]?.second
            try {
                val ifo = files.firstOrNull { it.name == "VTS_${setId}_0.IFO" }
                if (ifo != null) {
                    val head = fetchRange(uri, ifo.sector * 2048, 0x400)
                    val count = if (head.size > 0x204)
                        ((head[0x202].toInt() and 0xFF) shl 8) or (head[0x203].toInt() and 0xFF) else 0
                    val tracks = mutableListOf<DiscAudioTrack>()
                    var ac3 = 0; var dts = 0; var lpcm = 0
                    for (i in 0 until minOf(count, 8)) {
                        val o = 0x204 + i * 8
                        if (o + 8 > head.size) break
                        val b0 = head[o].toInt() and 0xFF
                        val format = b0 shr 5
                        val langType = (b0 shr 2) and 0x03
                        val channels = (head[o + 1].toInt() and 0x07) + 1
                        val lang = if (langType == 1)
                            String(head, o + 2, 2, Charsets.US_ASCII).lowercase() else null
                        val ext = head[o + 5].toInt() and 0xFF
                        val sub = when (format) {
                            0 -> 0x80 + ac3++
                            6 -> 0x88 + dts++
                            3 -> 0xA0 + lpcm++
                            else -> continue
                        }
                        val langName = lang?.let {
                            java.util.Locale(it).displayLanguage.replaceFirstChar { c -> c.uppercase() }
                        } ?: "Track ${i + 1}"
                        val kind = when (ext) {
                            3, 4 -> "Director's commentary"
                            2 -> "Visually impaired"
                            else -> null
                        }
                        tracks += DiscAudioTrack(
                            substream = sub,
                            label = listOfNotNull(langName, kind).joinToString(" · "),
                            detail = when (channels) { 1 -> "MONO"; 2 -> "STEREO"; 6 -> "5.1"; else -> "$channels CH" },
                            normal = ext == 0 || ext == 1,
                            channels = channels, language = lang)
                    }
                    if (tracks.isNotEmpty()) {
                        audio = tracks.distinctBy { it.label to it.detail }
                    }
                    // Subtitle table right after the audio table (0x254), and the
                    // PGC color palette the bitmap subtitles are drawn with.
                    val subCount = if (head.size > 0x256)
                        ((head[0x254].toInt() and 0xFF) shl 8) or (head[0x255].toInt() and 0xFF) else 0
                    val subs = mutableListOf<DiscSubTrack>()
                    val seenLabels = mutableMapOf<String, Int>()
                    for (i in 0 until minOf(subCount, 32)) {
                        val o = 0x256 + i * 6
                        if (o + 6 > head.size) break
                        if ((0 until 6).all { head[o + it].toInt() == 0 }) continue // padding
                        val lang = String(head, o + 2, 2, Charsets.US_ASCII).lowercase()
                            .takeIf { it.all { c -> c in 'a'..'z' } }
                        val ext = head[o + 5].toInt() and 0xFF
                        val langName = lang?.let {
                            java.util.Locale(it).displayLanguage.replaceFirstChar { c -> c.uppercase() }
                        } ?: "Subtitles ${i + 1}"
                        val kind = when (ext) {
                            5 -> "Captions"
                            9 -> "Forced"
                            13, 14 -> "Director's commentary"
                            else -> null
                        }
                        var label = listOfNotNull(langName, kind).joinToString(" · ")
                        val n = (seenLabels[label] ?: 0) + 1; seenLabels[label] = n
                        if (n > 1) label = "$label $n"
                        subs += DiscSubTrack(0x20 + i, label, forced = ext == 9, language = lang)
                    }
                    subTracks = subs
                    try {
                        val pgcitSector = if (head.size > 0xD0)
                            ((head[0xCC].toInt() and 0xFF) shl 24) or ((head[0xCD].toInt() and 0xFF) shl 16) or
                            ((head[0xCE].toInt() and 0xFF) shl 8) or (head[0xCF].toInt() and 0xFF) else 0
                        if (pgcitSector > 0) {
                            val pgcit = fetchRange(uri, ifo.sector * 2048 + pgcitSector * 2048L, 2048)
                            // The feature PGC is the one listing the most subtitle
                            // streams (PGC 0 is often a menu/intro with fewer).
                            val pgcCount = ((pgcit[0].toInt() and 0xFF) shl 8) or (pgcit[1].toInt() and 0xFF)
                            var pgc = ByteArray(0); var bestSubs = -1
                            for (e in 0 until minOf(pgcCount, 16)) {
                                val oo = 8 + e * 8 + 4
                                if (oo + 4 > pgcit.size) break
                                val off = ((pgcit[oo].toInt() and 0xFF) shl 24) or
                                    ((pgcit[oo + 1].toInt() and 0xFF) shl 16) or
                                    ((pgcit[oo + 2].toInt() and 0xFF) shl 8) or (pgcit[oo + 3].toInt() and 0xFF)
                                val cand = fetchRange(uri, ifo.sector * 2048 + pgcitSector * 2048L + off, 0xA4 + 64)
                                if (cand.size < 0xA4 + 64) continue
                                val n = (0 until 32).count { (cand[0x1C + it * 4].toInt() and 0x80) != 0 }
                                if (n >= bestSubs) { bestSubs = n; pgc = cand }
                            }
                            if (pgc.size >= 8) {
                                fun bcd(v: Int) = (v shr 4) * 10 + (v and 15)
                                val secs = bcd(pgc[4].toInt() and 0xFF) * 3600L +
                                    bcd(pgc[5].toInt() and 0xFF) * 60L + bcd(pgc[6].toInt() and 0xFF)
                                if (secs > 0) pgcDurationSec = secs
                                chaptersOut = pgc[3].toInt() and 0xFF
                            }
                            if (pgc.size >= 0xA4 + 64) {
                                val palette = IntArray(16) { i ->
                                    val o = 0xA4 + i * 4
                                    val yv = pgc[o + 1].toInt() and 0xFF
                                    val cr = (pgc[o + 2].toInt() and 0xFF) - 128
                                    val cb = (pgc[o + 3].toInt() and 0xFF) - 128
                                    fun clamp(v: Double) = v.toInt().coerceIn(0, 255)
                                    val r = clamp(1.164 * (yv - 16) + 1.596 * cr)
                                    val g = clamp(1.164 * (yv - 16) - 0.813 * cr - 0.391 * cb)
                                    val b = clamp(1.164 * (yv - 16) + 2.018 * cb)
                                    (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                                }
                                paletteOut = palette
                            }
                        }
                    } catch (e: Exception) {
                    }
                }
            } catch (e: Exception) {
            }
            // Duration: PGC playback time, else head/tail PTS scan.
            var durationUs = pgcDurationSec?.times(1_000_000)
            if (durationUs == null) try {
                val head = fetchRange(uri, segments.first().first, 128 * 1024)
                val last = segments.last()
                val tailLength = minOf(256L * 1024, last.second)
                val tail = fetchRange(uri, last.first + last.second - tailLength, tailLength)
                val first = scanPtsUs(head, wantMax = false)
                val end = scanPtsUs(tail, wantMax = true)
                if (first != null && end != null && end > first && end - first < 8L * 3600 * 1000000) {
                    durationUs = end - first
                }
            } catch (e: Exception) {
            }
            if (durationUs != null && durationUs < 180_000_000 && orderedSets.size > 1) continue
            val titleNo = ttOrder[setId]?.first
            titles += TitleData(
                DiscTitle(titles.size, if (titleNo != null) "Title $titleNo" else "Title ${titles.size + 1}",
                    durationUs?.div(1_000_000), chaptersOut),
                segments, audio, subTracks, paletteOut, durationUs)
        }
        if (titles.isEmpty()) throw IOException("No movie VOBs on this disc")
        val largestSize = titles.maxOf { it.segments.sumOf { s -> s.second } }
        val similar = titles.count { it.segments.sumOf { s -> s.second } > largestSize * 0.5 } >= 3
        // Renumber after filtering; episode discs read Episode 1..n.
        val renumbered = titles.mapIndexed { i, t ->
            TitleData(t.title.copy(index = i,
                label = if (similar) "Episode ${i + 1}" else t.title.label),
                t.segments, t.audio, t.subs, t.palette, t.durationUs)
        }
        discTitleData[uri.toString()] = renumbered
        // Default: the feature (largest). On episode discs, first episode.
        val largest = renumbered.maxByOrNull { it.segments.sumOf { s -> s.second } }!!
        val start = if (similar) 0 else largest.title.index
        if (discTitleChoice[uri.toString()] == null) setDiscTitle(uri.toString(), start)
        else setDiscTitle(uri.toString(), discTitleChoice[uri.toString()]!!.coerceIn(0, renumbered.lastIndex))
        return renumbered[discTitleSelected(uri.toString())].segments
    }
}

/**
 * Minimal MPEG program stream demuxer for DVD VOBs. Media3's PsExtractor
 * crashes on DVD Dolby tracks (Ac3Reader header parse, still present in
 * 1.9.3), so we split the stream ourselves: video PES payloads become
 * MPEG-2 samples, the first Dolby substream becomes AC3 samples.
 * Everything else (other audio, subtitles, navigation packs) is skipped.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class DvdExtractor(private val url: String) : androidx.media3.extractor.Extractor {
    private var output: androidx.media3.extractor.ExtractorOutput? = null
    private var videoTrack: androidx.media3.extractor.TrackOutput? = null
    private var audioTrack: androidx.media3.extractor.TrackOutput? = null
    private var tracksEnded = false

    private val scratch = ByteArray(64 * 1024)
    private var videoBuffer = java.io.ByteArrayOutputStream()
    private var videoPtsUs = C.TIME_UNSET
    private var videoKeyFrame = false
    private var audioBuffer = java.io.ByteArrayOutputStream()
    private var audioPtsUs = C.TIME_UNSET
    private var audioSubstream = discAudioSelected(url) ?: -1
    private val spuBuffer = java.io.ByteArrayOutputStream()
    private var spuPtsUs = C.TIME_UNSET
    private var firstPtsUs = C.TIME_UNSET
    private var lastRelUs = C.TIME_UNSET
    private var scrambledPes = 0
    private var bufferHasPicture = false
    private var width = 0
    private var height = 0
    private var videoFormatSent = false
    private var audioFormatSent = false

    override fun sniff(input: androidx.media3.extractor.ExtractorInput): Boolean = true

    override fun init(output: androidx.media3.extractor.ExtractorOutput) {
        this.output = output
        videoTrack = output.track(0, C.TRACK_TYPE_VIDEO)
        audioTrack = output.track(1, C.TRACK_TYPE_AUDIO)
        // Seek map goes out on first read, once the disc probe has
        // measured the duration.
        // Without this the period never finishes preparing and the player
        // sits buffering without loading.
        output.endTracks()
    }

    private var seekTimeUs = 0L
    private var seekMapSent = false
    private var totalLength = 0L

    override fun seek(position: Long, timeUs: Long) {
        readPos = 0; readLimit = 0; inputEnded = false
        videoBuffer.reset(); audioBuffer.reset(); spuBuffer.reset(); spuPtsUs = C.TIME_UNSET
        publishSubtitle(url, null)
        videoPtsUs = C.TIME_UNSET; audioPtsUs = C.TIME_UNSET
        firstPtsUs = C.TIME_UNSET
        lastRelUs = C.TIME_UNSET
        seekTimeUs = timeUs
        lastVideoPtsUs = timeUs
        scrambledPes = 0; bufferHasPicture = false
    }

    override fun release() {}

    // Own read buffer: the start-code scan reads a byte at a time, and
    // unbuffered that is a network read per byte — the player declares
    // itself stuck. Refill in large chunks instead.
    private val readBuffer = ByteArray(1024 * 1024)
    private var readPos = 0
    private var readLimit = 0
    private var inputEnded = false

    private fun refill(input: androidx.media3.extractor.ExtractorInput): Boolean {
        if (readPos < readLimit) return true
        if (inputEnded) return false
        readPos = 0; readLimit = 0
        while (readLimit < readBuffer.size) {
            val n = input.read(readBuffer, readLimit, readBuffer.size - readLimit)
            if (n == C.RESULT_END_OF_INPUT) { inputEnded = true; break }
            readLimit += n
            if (readLimit >= 512 * 1024) break
        }
        return readLimit > 0
    }

    private fun readFully(input: androidx.media3.extractor.ExtractorInput,
                          buffer: ByteArray, offset: Int, length: Int): Boolean {
        var read = 0
        while (read < length) {
            if (!refill(input)) return false
            val take = minOf(length - read, readLimit - readPos)
            System.arraycopy(readBuffer, readPos, buffer, offset + read, take)
            readPos += take
            read += take
        }
        return true
    }

    private fun skipBytes(input: androidx.media3.extractor.ExtractorInput, length: Int) {
        var remaining = length
        while (remaining > 0) {
            if (!refill(input)) return
            val take = minOf(remaining, readLimit - readPos)
            readPos += take
            remaining -= take
        }
    }

    private fun ptsUs(b: ByteArray, offset: Int): Long {
        val pts = ((b[offset].toLong() and 0x0E) shl 29) or
            ((b[offset + 1].toLong() and 0xFF) shl 22) or
            ((b[offset + 2].toLong() and 0xFE) shl 14) or
            ((b[offset + 3].toLong() and 0xFF) shl 7) or
            ((b[offset + 4].toLong() and 0xFE) shr 1)
        return pts * 100 / 9 // 90 kHz ticks to microseconds
    }

    private fun relative(pts: Long): Long {
        if (firstPtsUs == C.TIME_UNSET) firstPtsUs = pts - seekTimeUs
        val wrap = (1L shl 33) * 100 / 9 // 33-bit PTS wraps every ~26.5 hours
        var rel = pts - firstPtsUs
        // Only a jump of more than half the wrap period is a real wrap.
        // A stream whose first timestamp is a little earlier than the one
        // that anchored us (audio/subtitle PES, B-frames) is a small
        // negative, not +26.5 hours — that was the 26:30:44 timer.
        if (rel < -wrap / 2) rel += wrap
        else if (rel > wrap / 2) rel -= wrap
        if (rel < 0) rel = 0
        // DVD timestamps can reset at a cell/title boundary. If time jumps
        // backwards by more than a few seconds, rebase so playback time
        // keeps moving forward from where it was instead of restarting.
        if (lastRelUs != C.TIME_UNSET && rel < lastRelUs - 5_000_000) {
            firstPtsUs -= lastRelUs - rel
            rel = lastRelUs
        }
        if (rel > lastRelUs) lastRelUs = rel
        // Never report past the disc's measured length.
        discDurationsUs[url]?.let { if (it > 0 && rel > it) rel = it }
        return rel
    }

    override fun read(input: androidx.media3.extractor.ExtractorInput,
                      seekPosition: androidx.media3.extractor.PositionHolder): Int {
        if (!seekMapSent) {
            seekMapSent = true
            if (input.length != C.LENGTH_UNSET.toLong()) {
                totalLength = input.position + input.length
            }
            val durationUs = discDurationsUs[url] ?: C.TIME_UNSET
            val length = totalLength
            output?.seekMap(object : androidx.media3.extractor.SeekMap {
                override fun isSeekable() = durationUs != C.TIME_UNSET && length > 0
                override fun getDurationUs() = durationUs
                override fun getSeekPoints(timeUs: Long):
                    androidx.media3.extractor.SeekMap.SeekPoints {
                    // DVD bitrate varies, so byte position from time is
                    // an estimate; timestamps correct the landing spot.
                    val position = if (durationUs > 0) {
                        (length * timeUs / durationUs).coerceIn(0, length)
                    } else 0L
                    return androidx.media3.extractor.SeekMap.SeekPoints(
                        androidx.media3.extractor.SeekPoint(timeUs, position))
                }
            })
        }
        // Find the next start code.
        var zeros = 0
        while (true) {
            if (!readFully(input, scratch, 0, 1)) return endOfInput()
            val byte = scratch[0].toInt() and 0xFF
            if (zeros >= 2 && byte == 1) break
            zeros = if (byte == 0) zeros + 1 else 0
        }
        if (!readFully(input, scratch, 0, 1)) return endOfInput()
        val streamId = scratch[0].toInt() and 0xFF
        when {
            streamId == 0xBA -> { // pack header
                if (!readFully(input, scratch, 0, 10)) return endOfInput()
                val stuffing = scratch[9].toInt() and 0x07
                if (stuffing > 0) skipBytes(input, stuffing)
            }
            streamId == 0xBB || streamId == 0xBC || streamId == 0xBE ||
                streamId == 0xBF || streamId == 0xF0 || streamId == 0xF1 ||
                streamId == 0xFF -> skipPes(input)
            streamId in 0xE0..0xEF || streamId == 0xBD || streamId in 0xC0..0xDF ->
                readPes(input, streamId)
            else -> skipPes(input)
        }
        return androidx.media3.extractor.Extractor.RESULT_CONTINUE
    }

    private fun endOfInput(): Int {
        flushVideo(); flushAudio()
        if (!tracksEnded) {
            tracksEnded = true
            output?.endTracks()
        }
        return androidx.media3.extractor.Extractor.RESULT_END_OF_INPUT
    }

    private fun skipPes(input: androidx.media3.extractor.ExtractorInput) {
        if (!readFully(input, scratch, 0, 2)) return
        val length = ((scratch[0].toInt() and 0xFF) shl 8) or (scratch[1].toInt() and 0xFF)
        if (length > 0) skipBytes(input, length)
    }

    private fun readPes(input: androidx.media3.extractor.ExtractorInput, streamId: Int) {
        if (!readFully(input, scratch, 0, 2)) return
        var length = ((scratch[0].toInt() and 0xFF) shl 8) or (scratch[1].toInt() and 0xFF)
        if (length == 0) return // unbounded PES: not in DVD VOBs
        // PES header: '10' flags, PTS/DTS flags, header data length.
        if (!readFully(input, scratch, 0, 3)) return
        length -= 3
        // CSS copy protection scrambles most packs (PES scrambling bits).
        // Feeding scrambled data to the decoder plays as streaky garbage
        // (Mighty Boosh ISOs), so name it plainly instead.
        if ((scratch[0].toInt() shr 4 and 0x03) != 0 && ++scrambledPes >= 3) {
            throw IOException("copy-protected disc (CSS scrambled)")
        }
        val ptsDtsFlags = (scratch[1].toInt() shr 6) and 0x03
        val headerLength = scratch[2].toInt() and 0xFF
        var pts = C.TIME_UNSET
        if (headerLength > 0) {
            if (!readFully(input, scratch, 0, headerLength)) return
            length -= headerLength
            if (ptsDtsFlags != 0) pts = relative(ptsUs(scratch, 0))
        }
        if (length <= 0) return
        val payload = ByteArray(length)
        if (!readFully(input, payload, 0, length)) return
        when {
            streamId in 0xE0..0xEF -> videoPayload(payload, pts)
            streamId == 0xBD -> privatePayload(payload, pts)
            // MPEG audio (0xC0..) is rare on DVD; skip for now.
        }
    }

    private var frameDurationUs = 41708L // 23.976 fps until sequence header says otherwise
    private var repeatFirstField = false
    private var gopBaseUs = C.TIME_UNSET
    private var lastAnchorPtsUs = C.TIME_UNSET
    private var picturesSinceAnchor = 0
    private var prevTemporalRef = -1

    private fun videoPayload(payload: ByteArray, pts: Long) {
        // Split at picture start codes so each sample is one picture with
        // its own timestamp; lumping pictures together plays as a slideshow.
        var segmentStart = 0
        // A PES timestamp belongs to the picture that starts the payload.
        // Most payloads continue a picture from the previous PES, and
        // anchoring to those timestamps makes frame times jump around.
        var pesPtsUsed = !(payload.size > 3 && payload[0].toInt() == 0 &&
            payload[1].toInt() == 0 && payload[2].toInt() == 1 &&
            (payload[3].toInt() and 0xFF) in intArrayOf(0x00, 0xB3, 0xB8))
        var i = 0
        while (i + 3 < payload.size) {
            if (payload[i].toInt() == 0 && payload[i + 1].toInt() == 0 &&
                payload[i + 2].toInt() == 1) {
                val code = payload[i + 3].toInt() and 0xFF
                if (code == 0x00) {
                    if (bufferHasPicture) {
                        videoBuffer.write(payload, segmentStart, i - segmentStart)
                        flushVideo()
                        segmentStart = i
                    }
                    bufferHasPicture = true
                    // Pictures arrive in decode order (B-frames out of
                    // display order), so time each by its temporal
                    // reference within the GOP, anchored to PES timestamps.
                    val tr = if (i + 5 < payload.size)
                        ((payload[i + 4].toInt() and 0xFF) shl 2) or
                            ((payload[i + 5].toInt() shr 6) and 0x03) else -1
                    if (pts != C.TIME_UNSET && !pesPtsUsed && tr >= 0) {
                        // Film discs say 29.97 in the header but store
                        // 23.976 pictures; derive the real frame duration
                        // from anchor spacing over pictures counted.
                        if (lastAnchorPtsUs != C.TIME_UNSET && picturesSinceAnchor >= 8) {
                            val per = (pts - lastAnchorPtsUs) / picturesSinceAnchor
                            val known = longArrayOf(41708, 41667, 40000, 33367, 33333, 20000, 16683)
                            val best = known.minByOrNull { kotlin.math.abs(it - per) }
                            if (best != null && kotlin.math.abs(best - per) < 1500) {
                                frameDurationUs = best
                            }
                        }
                        lastAnchorPtsUs = pts
                        picturesSinceAnchor = 0
                        gopBaseUs = pts - tr * frameDurationUs
                    } else if (tr >= 0 && prevTemporalRef >= 0 && tr < prevTemporalRef - 8) {
                        // New GOP: it starts one frame after the last picture shown.
                        gopBaseUs = lastVideoPtsUs + frameDurationUs - tr * frameDurationUs
                    }
                    videoPtsUs = if (tr >= 0 && gopBaseUs != C.TIME_UNSET)
                        gopBaseUs + tr * frameDurationUs
                    else if (pts != C.TIME_UNSET && !pesPtsUsed) pts
                    else lastVideoPtsUs + frameDurationUs
                    if (tr >= 0) prevTemporalRef = tr
                    picturesSinceAnchor++
                    pesPtsUsed = true
                    repeatFirstField = false
                }
                if (code == 0xB3 && i + 7 < payload.size) { // sequence header
                    width = ((payload[i + 4].toInt() and 0xFF) shl 4) or
                        ((payload[i + 5].toInt() shr 4) and 0x0F)
                    height = ((payload[i + 5].toInt() and 0x0F) shl 8) or
                        (payload[i + 6].toInt() and 0xFF)
                    val rateCode = payload[i + 7].toInt() and 0x0F
                    frameDurationUs = when (rateCode) {
                        1 -> 41708L; 2 -> 41667L; 3 -> 40000L; 4 -> 33367L
                        5 -> 33333L; 6 -> 20000L; 7 -> 16683L; 8 -> 16667L
                        else -> frameDurationUs
                    }
                    if (bufferHasPicture) {
                        videoBuffer.write(payload, segmentStart, i - segmentStart)
                        flushVideo()
                        segmentStart = i
                    }
                    videoKeyFrame = true
                }
                if (code == 0xB8) { // GOP header
                    if (bufferHasPicture) {
                        videoBuffer.write(payload, segmentStart, i - segmentStart)
                        flushVideo()
                        segmentStart = i
                    }
                    videoKeyFrame = true
                }
                if (code == 0xB5 && i + 8 < payload.size &&
                    (payload[i + 4].toInt() shr 4 and 0x0F) == 8) {
                    // Picture coding extension: repeat_first_field is bit 5
                    // of byte 7 (after the start code).
                    repeatFirstField = payload[i + 7].toInt() and 0x20 != 0
                }
                i += 4
            } else i++
        }
        if (videoPtsUs == C.TIME_UNSET && pts != C.TIME_UNSET) videoPtsUs = pts
        videoBuffer.write(payload, segmentStart, payload.size - segmentStart)
        if (videoBuffer.size() > 2 * 1024 * 1024) flushVideo()
    }

    private var lastVideoPtsUs = 0L

    private fun flushVideo() {
        if (videoBuffer.size() == 0) return
        if (!videoFormatSent) {
            videoFormatSent = true
            videoTrack?.format(androidx.media3.common.Format.Builder()
                .setSampleMimeType(androidx.media3.common.MimeTypes.VIDEO_MPEG2)
                .setWidth(if (width > 0) width else 720)
                .setHeight(if (height > 0) height else 480)
                .setFrameRate(1_000_000f / frameDurationUs)
                .build())
        }
        val data = videoBuffer.toByteArray()
        videoBuffer.reset()
        val track = videoTrack ?: return
        val samplePts = if (videoPtsUs == C.TIME_UNSET) lastVideoPtsUs else videoPtsUs
        lastVideoPtsUs = samplePts
        track.sampleData(androidx.media3.common.util.ParsableByteArray(data), data.size)
        track.sampleMetadata(
            samplePts,
            if (videoKeyFrame) C.BUFFER_FLAG_KEY_FRAME else 0,
            data.size, 0, null)
        videoPtsUs = C.TIME_UNSET
        videoKeyFrame = false
        bufferHasPicture = false
    }

    private fun privatePayload(payload: ByteArray, pts: Long) {
        if (payload.size < 2) return
        val substream = payload[0].toInt() and 0xFF
        if (substream in 0x20..0x3F) { subPayload(payload, pts); return }
        if (payload.size < 4) return
        if (substream !in 0x80..0x87) return // only Dolby; skip DTS/LPCM
        if (audioSubstream == -1) audioSubstream = discAudioSelected(url) ?: substream
        if (substream != audioSubstream) return // first Dolby track only
        if (audioPtsUs == C.TIME_UNSET && pts != C.TIME_UNSET) audioPtsUs = pts
        // Skip substream id + access-unit pointer header (4 bytes).
        audioBuffer.write(payload, 4, payload.size - 4)
        flushAudioFrames()
    }

    // ---- DVD bitmap subtitles (subpicture units) ----
    // Decode the picked track; with subtitles off, decode a forced track if
    // the disc has one, else scan the normal English track and show only
    // forced captions (that's where Elvish-style translations usually live).
    private fun subPayload(payload: ByteArray, pts: Long) {
        val tracks = discSubTracks(url)
        if (tracks.isEmpty()) return
        val selected = discSubSelected(url)
        val forcedTrack = tracks.firstOrNull { it.forced }
        val decodeSub = selected ?: forcedTrack?.substream
            ?: tracks.firstOrNull { it.language == "en" && !it.label.contains("commentary", true) }?.substream
            ?: tracks.first().substream
        if ((payload[0].toInt() and 0xFF) != decodeSub) return
        val forcedOnly = selected == null && forcedTrack == null
        if (spuBuffer.size() == 0) spuPtsUs = pts
        spuBuffer.write(payload, 1, payload.size - 1)
        val data = spuBuffer.toByteArray()
        if (data.size < 4) return
        val total = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
        if (total < 10 || total > 65535) { spuBuffer.reset(); return }
        if (data.size < total) return
        spuBuffer.reset()
        if (data.size > total) spuBuffer.write(data, total, data.size - total)
        try { decodeSpu(data.copyOf(total), spuPtsUs, forcedOnly) } catch (e: Exception) { }
    }

    private fun decodeSpu(spu: ByteArray, ptsUs: Long, forcedOnly: Boolean) {
        fun be16(o: Int) = ((spu[o].toInt() and 0xFF) shl 8) or (spu[o + 1].toInt() and 0xFF)
        var ctrl = be16(2)
        var forced = false
        var startDate = 0; var stopDate = -1
        var paletteIdx = intArrayOf(0, 1, 2, 3)
        var alpha = intArrayOf(0, 15, 15, 15)
        var x1 = 0; var x2 = 719; var y1 = 0; var y2 = 479
        var topOffset = 4; var bottomOffset = 4
        var guard = 0
        while (ctrl in 4 until spu.size - 4 && guard++ < 16) {
            val date = be16(ctrl); val next = be16(ctrl + 2)
            var p = ctrl + 4
            var done = false
            while (p < spu.size && !done) {
                when (spu[p].toInt() and 0xFF) {
                    0x00 -> { forced = true; startDate = date; p++ }
                    0x01 -> { startDate = date; p++ }
                    0x02 -> { stopDate = date; p++ }
                    0x03 -> { val v = be16(p + 1)
                        paletteIdx = intArrayOf((v shr 12) and 15, (v shr 8) and 15, (v shr 4) and 15, v and 15); p += 3 }
                    0x04 -> { val v = be16(p + 1)
                        alpha = intArrayOf((v shr 12) and 15, (v shr 8) and 15, (v shr 4) and 15, v and 15); p += 3 }
                    0x05 -> { x1 = (spu[p+1].toInt() and 0xFF) shl 4 or ((spu[p+2].toInt() and 0xFF) shr 4)
                        x2 = ((spu[p+2].toInt() and 0x0F) shl 8) or (spu[p+3].toInt() and 0xFF)
                        y1 = (spu[p+4].toInt() and 0xFF) shl 4 or ((spu[p+5].toInt() and 0xFF) shr 4)
                        y2 = ((spu[p+5].toInt() and 0x0F) shl 8) or (spu[p+6].toInt() and 0xFF); p += 7 }
                    0x06 -> { topOffset = be16(p + 1); bottomOffset = be16(p + 3); p += 5 }
                    0xFF -> done = true
                    else -> done = true
                }
            }
            if (next == ctrl || next <= ctrl) break
            ctrl = next
        }
        if (forcedOnly && !forced) return
        val w = (x2 - x1 + 1).coerceIn(1, 720)
        val h = (y2 - y1 + 1).coerceIn(1, 576)
        val palette = discPalettes[url] ?: IntArray(16) { i ->
            val v = i * 17; (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
        val colors = IntArray(4) { i -> (alpha[i] * 17 shl 24) or (palette[paletteIdx[i]] and 0xFFFFFF) }
        val pixels = IntArray(w * h)
        // RLE: nibble codes, top and bottom fields on alternate lines.
        for (field in 0..1) {
            var pos = if (field == 0) topOffset else bottomOffset
            var nibbleHigh = true
            fun nibble(): Int {
                if (pos >= spu.size) return 0
                val b = spu[pos].toInt() and 0xFF
                return if (nibbleHigh) { nibbleHigh = false; b shr 4 }
                    else { nibbleHigh = true; pos++; b and 0x0F }
            }
            var line = field
            while (line < h) {
                var x = 0
                while (x < w) {
                    var v = nibble()
                    if (v < 0x04) { v = (v shl 4) or nibble()
                        if (v < 0x10) { v = (v shl 4) or nibble()
                            if (v < 0x40) v = (v shl 4) or nibble() } }
                    var run = v shr 2
                    val color = colors[v and 3]
                    if (run == 0) run = w - x
                    val end = minOf(w, x + run)
                    for (xx in x until end) pixels[line * w + xx] = color
                    x += run
                }
                if (!nibbleHigh) { nibbleHigh = true; pos++ } // byte-align each line
                line += 2
            }
        }
        val bitmap = android.graphics.Bitmap.createBitmap(pixels, w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val base = if (ptsUs == C.TIME_UNSET) 0L else ptsUs
        val startUs = base + startDate * 1024L * 1000000L / 90000L
        val endUs = if (stopDate >= 0) base + stopDate * 1024L * 1000000L / 90000L
            else startUs + 5_000_000L
        publishSubtitle(url, DiscSubtitle(bitmap, startUs, endUs, x1, y1, w, h))
    }

    private fun flushAudioFrames() {
        while (true) {
            val data = audioBuffer.toByteArray()
            // Find an AC3 syncword.
            var start = -1
            var i = 0
            while (i + 1 < data.size) {
                if ((data[i].toInt() and 0xFF) == 0x0B && (data[i + 1].toInt() and 0xFF) == 0x77) {
                    start = i; break
                }
                i++
            }
            if (start == -1) {
                // Keep a possible split syncword byte.
                audioBuffer.reset()
                if (data.isNotEmpty() && (data[data.size - 1].toInt() and 0xFF) == 0x0B) {
                    audioBuffer.write(0x0B)
                }
                return
            }
            if (data.size - start < 7) {
                audioBuffer.reset(); audioBuffer.write(data, start, data.size - start); return
            }
            val frameSize = ac3FrameSize(data, start)
            if (frameSize <= 0) { // bad header: drop the syncword and resync
                audioBuffer.reset(); audioBuffer.write(data, start + 2, data.size - start - 2); continue
            }
            if (data.size - start < frameSize) {
                audioBuffer.reset(); audioBuffer.write(data, start, data.size - start); return
            }
            emitAudioFrame(data.copyOfRange(start, start + frameSize))
            audioBuffer.reset()
            audioBuffer.write(data, start + frameSize, data.size - start - frameSize)
        }
    }

    private fun ac3FrameSize(data: ByteArray, offset: Int): Int {
        val fscod = (data[offset + 4].toInt() shr 6) and 0x03
        val frmsizecod = data[offset + 4].toInt() and 0x3F
        if (fscod == 3 || frmsizecod >= 38) return -1
        // Frame size in 16-bit words, by sample rate (48k, 44.1k, 32k).
        val words48 = intArrayOf(64, 64, 80, 80, 96, 96, 112, 112, 128, 128, 160, 160,
            192, 192, 224, 224, 256, 256, 320, 320, 384, 384, 448, 448, 512, 512,
            640, 640, 768, 768, 896, 896, 1024, 1024, 1152, 1152, 1280, 1280)
        val words = when (fscod) {
            0 -> words48[frmsizecod]
            1 -> (words48[frmsizecod] * 48000 / 44100 + 1) and 1.inv()
            else -> words48[frmsizecod] * 3 / 2
        }
        return words * 2
    }

    private fun emitAudioFrame(frame: ByteArray) {
        if (!audioFormatSent) {
            audioFormatSent = true
            val fscod = (frame[4].toInt() shr 6) and 0x03
            val sampleRate = intArrayOf(48000, 44100, 32000)[fscod]
            val acmod = (frame[6].toInt() shr 5) and 0x07
            // lfeon follows acmod plus optional mix-level fields; 5.1 is
            // acmod 7 (5 channels) + LFE = 6. Reporting 5 made the audio
            // sink configure an invalid layout and hang on some boxes.
            var bit = 6 * 8 + 3
            fun bits(n: Int): Int {
                var v = 0
                repeat(n) {
                    v = (v shl 1) or ((frame[bit / 8].toInt() shr (7 - bit % 8)) and 1); bit++
                }
                return v
            }
            if (acmod and 0x01 != 0 && acmod != 0x01) bits(2)
            if (acmod and 0x04 != 0) bits(2)
            if (acmod == 0x02) bits(2)
            val lfe = bits(1)
            val channels = intArrayOf(2, 1, 2, 3, 3, 4, 4, 5)[acmod] + lfe
            audioTrack?.format(androidx.media3.common.Format.Builder()
                .setSampleMimeType(androidx.media3.common.MimeTypes.AUDIO_AC3)
                .setSampleRate(sampleRate)
                .setChannelCount(channels)
                .build())
        }
        val track = audioTrack ?: return
        track.sampleData(androidx.media3.common.util.ParsableByteArray(frame), frame.size)
        track.sampleMetadata(
            if (audioPtsUs == C.TIME_UNSET) 0 else audioPtsUs,
            C.BUFFER_FLAG_KEY_FRAME, frame.size, 0, null)
        if (audioPtsUs != C.TIME_UNSET) audioPtsUs += 32000 // 1536 samples at 48 kHz
    }

    private fun flushAudio() { flushAudioFrames() }
}
