package com.folderspan.service.http.server.mp4

import kotlin.math.abs

internal class Mp4Layout(
    val offsets: LongArray,
    val sources: LongArray,
    val tracks: ByteArray,
    val trackCount: Int,
)

private const val MAX_CHUNKS = 512_000
private const val MAX_SAMPLES = 4_000_000
private const val UINT_MAX = 0xffff_ffffL

/** Rewrites only the caller's in-memory moov, after validating the entire mapping. */
internal fun buildMp4Layout(
    moov: ByteArray,
    sourceStart: Long,
    sourceSize: Long,
    targetStart: Long
): Mp4Layout? {
    if (sourceSize < 500_000 || sourceStart !in 0..Long.MAX_VALUE - sourceSize ||
        targetStart !in 0..Long.MAX_VALUE - sourceSize
    ) return null
    return try {
        val movie = Box(moov, 0, moov.size, "").children().singleOrNull() ?: return null
        require(movie.type == "moov")
        val boxes = movie.children()
        require(boxes.none { it.type in listOf("mvex", "cmov", "pssh", "meta") })
        val tracks = boxes.filter { it.type == "trak" }
        require(tracks.size in 2..8)
        var chunks = 0
        var samples = 0
        val streams = tracks.map { trak ->
            readTrack(trak, MAX_CHUNKS - chunks, MAX_SAMPLES - samples).also {
                chunks += it.count
                samples += it.samples
            }
        }
        require(streams.any { it.video } && streams.any { !it.video })

        // Validate exact coverage separately from playback order, including gaps between tracks.
        var position = sourceStart
        var latest = 0.0
        var late = false
        repeat(chunks) {
            val track = streams.minBy { if (it.done) Long.MAX_VALUE else it.source() }
            require(track.source() == position)
            val time = track.times[track.index]
            if (latest - time >= 1.0) late = true
            latest = maxOf(latest, time)
            val size = track.lengths[track.index++]
            require(size <= sourceStart + sourceSize - position)
            position += size
        }
        if (position != sourceStart + sourceSize || !late) return null

        val offsets = LongArray(chunks)
        val sources = LongArray(chunks)
        val order = ByteArray(chunks)
        streams.forEach { it.index = 0 }
        position = targetStart
        var shifted = false
        repeat(chunks) { i ->
            val stream = streams.indices.minBy {
                val t = streams[it]
                if (t.done) Double.POSITIVE_INFINITY else t.times[t.index]
            }
            val track = streams[stream]
            require(track.wide || position <= UINT_MAX)
            offsets[i] = position
            sources[i] = track.source()
            order[i] = stream.toByte()
            if (abs((sources[i] - sourceStart) - (position - targetStart)) >= 500_000) shifted = true
            position += track.lengths[track.index++]
        }
        if (!shifted) return null
        streams.forEach { it.index = 0 }
        repeat(chunks) { i -> streams[order[i].toInt()].writeOffset(offsets[i]) }
        Mp4Layout(offsets, sources, order, streams.size)
    } catch (_: IllegalArgumentException) {
        null
    }
}

private class Track(
    val video: Boolean,
    val samples: Int,
    val count: Int,
    private val table: Box
) {
    val times = DoubleArray(count)
    val lengths = LongArray(count)
    val wide = table.type == "co64"
    var index = 0
    val done get() = index == count
    private val cursor get() = 8 + index * (if (wide) 8 else 4)

    fun source(): Long = if (wide) (table.u32(cursor) shl 32) or table.u32(cursor + 4) else table.u32(cursor)

    fun writeOffset(value: Long) {
        val width = if (wide) 8 else 4
        val end = table.start + cursor + width
        for (i in 0 until width) table.bytes[end - 1 - i] = (value ushr (i * 8)).toByte()
        index++
    }
}

private fun readTrack(trak: Box, maxChunks: Int, maxSamples: Int): Track {
    val media = trak.children().one("mdia").children()
    val header = media.one("mdhd")
    val scale = header.u32(when (header.u32(0)) {
        0L -> 12
        0x0100_0000L -> 20
        else -> throw IllegalArgumentException()
    })
    require(scale > 0)
    val handler = media.one("hdlr").text(8)
    require(handler == "vide" || handler == "soun")
    val info = media.one("minf").children()
    val ref = info.one("dinf").children().one("dref")
    require(ref.u32(0) == 0L && ref.u32(4) == 1L)
    val url = ref.children(8).singleOrNull()
    require(url?.type == "url " && url.u32(0) == 1L)
    val table = info.one("stbl").children()
    require(table.none { it.type in listOf("saio", "saiz", "senc", "stz2", "uuid") })
    val desc = table.one("stsd")
    require(desc.u32(0) == 0L && desc.u32(4) == 1L)
    val entry = requireNotNull(desc.children(8).singleOrNull())
    require(entry.u32(4) == 1L)
    val video = handler == "vide"
    require(if (video) entry.type in listOf("avc1", "avc3", "hvc1", "hev1", "av01", "vp09", "mp4v")
            else entry.type in listOf("mp4a", "ac-3", "ec-3", "Opus", "alac", "fLaC"))

    val offsets = requireNotNull(table.singleOrNull { it.type == "stco" || it.type == "co64" })
    val chunks = offsets.entries(if (offsets.type == "co64") 8 else 4)
    require(chunks <= maxChunks)
    val sizes = table.one("stsz")
    val fixed = sizes.u32(4)
    val samples = sizes.int(8)
    require(sizes.u32(0) == 0L && samples in chunks..maxSamples)
    require(sizes.size == 12 + if (fixed == 0L) samples * 4 else 0)
    val grouping = table.one("stsc")
    val runs = grouping.entries(12)
    val timing = table.one("stts")
    val durations = timing.entries(8)
    val result = Track(video, samples, chunks, offsets)
    var sample = 0
    var durationIndex = 0
    var remaining = 0
    var delta = 0L
    var ticks = 0L
    require(grouping.int(8) == 1)
    repeat(runs) { run ->
        val p = 8 + run * 12
        val first = grouping.int(p) - 1
        val end = if (run + 1 == runs) chunks else grouping.int(p + 12) - 1
        val perChunk = grouping.int(p + 4)
        require(first in 0 until end && end <= chunks && perChunk > 0 && grouping.int(p + 8) == 1)
        for (chunk in first until end) {
            require(perChunk <= samples - sample)
            result.times[chunk] = ticks.toDouble() / scale
            var length = 0L
            repeat(perChunk) {
                if (remaining == 0) {
                    require(durationIndex < durations)
                    remaining = timing.int(8 + durationIndex * 8)
                    delta = timing.u32(12 + durationIndex * 8)
                    require(remaining > 0 && delta > 0)
                    durationIndex++
                }
                val size = if (fixed > 0) fixed else sizes.u32(12 + sample * 4)
                require(size > 0)
                length += size
                ticks += delta
                remaining--
                sample++
            }
            result.lengths[chunk] = length
        }
    }
    require(sample == samples && remaining == 0 && durationIndex == durations)
    return result
}

private fun List<Box>.one(type: String) = requireNotNull(singleOrNull { it.type == type })

private class Box(val bytes: ByteArray, val start: Int, val size: Int, val type: String) {
    fun u32(offset: Int): Long {
        require(offset in 0..size - 4)
        var value = 0L
        for (i in start + offset until start + offset + 4) value = (value shl 8) or (bytes[i].toLong() and 255)
        return value
    }

    fun int(offset: Int): Int = u32(offset).toInt().also { require(it >= 0) }

    fun text(offset: Int): String {
        require(offset in 0..size - 4)
        return bytes.decodeToString(start + offset, start + offset + 4)
    }

    fun entries(width: Int): Int {
        val count = int(4)
        require(u32(0) == 0L && count > 0 && size.toLong() == 8L + width.toLong() * count)
        return count
    }

    fun children(offset: Int = 0): List<Box> {
        val result = mutableListOf<Box>()
        var p = offset
        while (p < size) {
            val length = int(p)
            require(length in 8..size - p && result.size < 128)
            result += Box(bytes, start + p + 8, length - 8, text(p + 4))
            p += length
        }
        return result
    }
}
