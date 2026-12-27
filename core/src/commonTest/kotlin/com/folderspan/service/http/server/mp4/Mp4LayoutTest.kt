package com.folderspan.service.http.server.mp4

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private const val VIDEO_SIZE = 512 * 1024
private const val PAYLOAD_SIZE = 2L * VIDEO_SIZE + 32

internal fun sampleMp4(): ByteArray {
    val ftyp = box("ftyp", "isom".encodeToByteArray() + words(0) + "isommp42".encodeToByteArray())
    val payload = ByteArray(VIDEO_SIZE) { 1 } + ByteArray(VIDEO_SIZE) { 2 } +
        ByteArray(16) { 3 } + ByteArray(16) { 4 }
    return ftyp + box("mdat", payload) + movie(32)
}

private fun words(vararg values: Int) = ByteArray(values.size * 4) { i ->
    (values[i / 4] ushr (24 - i % 4 * 8)).toByte()
}

private fun box(type: String, bytes: ByteArray) =
    words(bytes.size + 8) + type.encodeToByteArray() + bytes

private fun movie(
    start: Long,
    wide: Boolean = false,
    audio: Long = start + 2 * VIDEO_SIZE,
    alreadySorted: Boolean = false,
    codec: String = "avc1"
): ByteArray {
    fun offset(value: Long) =
        if (wide) words((value ushr 32).toInt(), value.toInt()) else words(value.toInt())

    fun track(video: Boolean, first: Long, second: Long): ByteArray {
        val scale = if (video) 30 else 48000
        val kind = if (video) "vide" else "soun"
        val header = box("mdhd", words(0, 0, 0, scale, scale * 2, 0))
        val handler = box("hdlr", words(0, 0) + kind.encodeToByteArray())
        val data = box("dinf", box("dref", words(0, 1) + box("url ", words(1))))
        val desc = box("stsd", words(0, 1) + box(if (video) codec else "mp4a", words(0, 1)))
        val sizes = if (video) words(0, 0, 3, VIDEO_SIZE, 20, VIDEO_SIZE - 20) else words(0, 16, 2)
        val groups = if (video) words(0, 2, 1, 1, 1, 2, 2, 1) else words(0, 1, 1, 1, 1)
        val times = if (video) words(0, 2, 1, scale, 2, scale / 2) else words(0, 1, 2, scale)
        val offsets = box(if (wide) "co64" else "stco", words(0, 2) + offset(first) + offset(second))
        val table = box("stbl", desc + box("stts", times) + box("stsc", groups) + box("stsz", sizes) + offsets)
        return box("trak", box("mdia", header + handler + box("minf", data + table)))
    }

    val videoTrack = track(true, start, start + VIDEO_SIZE + if (alreadySorted) 16 else 0)
    val audioTrack = track(false, if (alreadySorted) start + VIDEO_SIZE else audio, audio + 16)
    return box("moov", videoTrack + audioTrack)
}

class Mp4LayoutTest {
    @Test
    fun reordersChunksAndRewritesOnlyOffsetsForBothTableWidths() {
        for (wide in listOf(false, true)) {
            val source = if (wide) 5_000_000_000L else 32L
            val target = source + 4096
            val moov = movie(source, wide)
            val layout = assertNotNull(buildMp4Layout(moov, source, PAYLOAD_SIZE, target))
            assertContentEquals(
                longArrayOf(source, source + 2 * VIDEO_SIZE, source + VIDEO_SIZE, source + 2 * VIDEO_SIZE + 16),
                layout.sources
            )
            assertContentEquals(
                longArrayOf(target, target + VIDEO_SIZE, target + VIDEO_SIZE + 16, target + PAYLOAD_SIZE - 16),
                layout.offsets
            )
            assertContentEquals(movie(target, wide, alreadySorted = true), moov)
        }
    }

    @Test
    fun leavesNormalEncryptedGappedAndOverlappingMediaUntouched() {
        for (data in listOf(
            movie(32, alreadySorted = true),
            movie(32, codec = "encv"),
            movie(32, audio = 2L * VIDEO_SIZE + 31),
            movie(32, audio = 2L * VIDEO_SIZE + 33)
        )) {
            val before = data.copyOf()
            assertNull(buildMp4Layout(data, 32, PAYLOAD_SIZE, 48))
            assertContentEquals(before, data)
        }
    }

    @Test
    fun rejectsTruncationOverflowAndInvalidSampleCounts() {
        val moov = movie(32)
        val original = moov.copyOf()
        assertNull(buildMp4Layout(moov, 32, PAYLOAD_SIZE, 0xffff_ffffL))
        assertNull(buildMp4Layout(moov, 32, PAYLOAD_SIZE, Long.MAX_VALUE))
        assertNull(buildMp4Layout(moov, 32, PAYLOAD_SIZE + 1, 48))
        assertContentEquals(original, moov)
        assertNull(buildMp4Layout(moov.copyOf(moov.lastIndex), 32, PAYLOAD_SIZE, 48))
        val count = moov.decodeToString().indexOf("stts") + 12
        words(Int.MAX_VALUE).copyInto(moov, count)
        assertNull(buildMp4Layout(moov, 32, PAYLOAD_SIZE, 48))
    }
}
