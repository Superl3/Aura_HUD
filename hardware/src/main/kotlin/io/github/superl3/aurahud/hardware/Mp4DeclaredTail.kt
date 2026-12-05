package io.github.superl3.aurahud.hardware

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Independent bounded check for the ordinary non-fragmented MP4 written by
 * Aura's muxer. MediaExtractor can conflate a short read with natural EOS.
 * Do not promote an unknown-span recovery when sample tables cannot establish
 * terminal sample location, size and PTS. This is NOT a full decode or a
 * general-purpose MP4 validator. Unsupported layouts remain private.
 */
internal data class DeclaredTrackTail(val count: Int, val lastSize: Int, val spanUs: Long) {
    fun matches(firstUs: Long, lastUs: Long, readableSize: Long): Boolean =
        firstUs >= 0 && lastUs >= firstUs && readableSize == lastSize.toLong() &&
            kotlin.math.abs(lastUs - firstUs - spanUs) <= 5_000L
}

private const val MAX_MOOV = 8 * 1024 * 1024
private const val MAX_SAMPLES = 262_144
private const val MAX_BOXES = 4096
private const val MAX_SAMPLE_BYTES = 8 * 1024 * 1024
private fun fourcc(s: String): Int = s.fold(0) { n, c -> (n shl 8) or c.code }
private data class Box(val type: Int, val start: Int, val end: Int)
private data class DataRange(val start: Long, val end: Long)

private fun ByteBuffer.u32(): Long = int.toLong() and 0xffffffffL
private fun ByteBuffer.u32At(i: Int): Long = getInt(i).toLong() and 0xffffffffL
private fun ByteBuffer.sliceOf(b: Box): ByteBuffer =
    duplicate().apply { position(b.start); limit(b.end) }.slice()
private fun ByteBuffer.children(start: Int, end: Int): List<Box> {
    require(start in 0..end && end <= limit())
    val list = ArrayList<Box>()
    var p = start
    while (p < end) {
        require(end - p >= 8 && list.size < MAX_BOXES)
        var size = u32At(p)
        val type = getInt(p + 4)
        var header = 8
        if (size == 1L) {
            require(end - p >= 16)
            size = getLong(p + 8)
            header = 16
        } else if (size == 0L) size = (end - p).toLong()
        require(size >= header && size <= end - p)
        val next = p + size.toInt()
        list.add(Box(type, p + header, next))
        p = next
    }
    return list
}
private fun List<Box>.one(name: String): Box = single { it.type == fourcc(name) }
private fun List<Box>.has(name: String): Boolean = any { it.type == fourcc(name) }
private fun ByteBuffer.count(width: Int): Int {
    val n = u32()
    require(n in 1..MAX_SAMPLES.toLong() && n * width <= remaining().toLong())
    return n.toInt()
}
private fun ByteBuffer.fullBox() { require(int == 0) }

private fun ByteBuffer.trackTail(trak: Box, data: List<DataRange>): Pair<String, DeclaredTrackTail> {
    val mdia = children(trak.start, trak.end).one("mdia")
    val media = children(mdia.start, mdia.end)
    val header = sliceOf(media.one("hdlr"))
    header.fullBox()
    header.int
    val mime = when (header.int) {
        fourcc("vide") -> "video/avc"
        fourcc("soun") -> "audio/mp4a-latm"
        else -> error("unsupported recovery track")
    }
    val clock = sliceOf(media.one("mdhd"))
    val version = clock.int ushr 24
    require(version == 0 || version == 1)
    clock.position(if (version == 0) 12 else 20)
    val scale = clock.u32()
    require(scale > 0)
    val minf = media.one("minf")
    val stbl = children(minf.start, minf.end).one("stbl")
    val tables = children(stbl.start, stbl.end)
    // Aura's AVC disables B frames. Do not infer presentation timestamps
    // for composition offsets, fragmented or compact sample-table layouts.
    require(!tables.has("ctts") && !tables.has("stz2"))
    val desc = sliceOf(tables.one("stsd"))
    desc.fullBox()
    require(desc.u32() == 1L && desc.remaining() >= 8)
    val entry = desc.int
    val codec = desc.int
    require(entry >= 8 && entry == desc.remaining() + 8 && (if (mime == "video/avc") codec == fourcc("avc1") else codec == fourcc("mp4a")))
    val sizes = sliceOf(tables.one("stsz"))
    sizes.fullBox()
    val constant = sizes.u32()
    val n = sizes.u32()
    require(n in 1..MAX_SAMPLES.toLong())
    require(constant <= MAX_SAMPLE_BYTES && sizes.remaining().toLong() == (if (constant == 0L) n * 4 else 0L))
    val sampleCount = n.toInt()
    val time = sliceOf(tables.one("stts"))
    time.fullBox()
    val runs = time.count(8)
    require(time.remaining() == runs * 8)
    var ticks = 0L
    var timedSamples = 0L
    var lastDelta = 0L
    repeat(runs) {
        val c = time.u32()
        val d = time.u32()
        require(c in 1..n && d > 0 && timedSamples <= n - c)
        ticks = Math.addExact(ticks, Math.multiplyExact(c, d))
        timedSamples += c
        lastDelta = d
    }
    require(timedSamples == n && ticks >= lastDelta)
    val span = Math.multiplyExact(ticks - lastDelta, 1_000_000L) / scale

    val wide = tables.has("co64")
    require(wide != tables.has("stco"))
    val offsets = sliceOf(tables.one(if (wide) "co64" else "stco"))
    offsets.fullBox()
    val width = if (wide) 8 else 4
    val chunks = offsets.count(width)
    require(offsets.remaining() == chunks * width)
    val sc = sliceOf(tables.one("stsc"))
    sc.fullBox()
    val mappings = sc.count(12)
    require(sc.remaining() == mappings * 12)
    var nextChunk = sc.u32()
    var nextSamples = sc.u32()
    require(sc.u32() == 1L && nextChunk == 1L && nextSamples in 1..n)
    var left = mappings - 1
    var perChunk = 0L
    var consumed = 0
    var lastSize = 0
    var prevEnd = 0L
    for (chunk in 1..chunks) {
        if (chunk.toLong() == nextChunk) {
            perChunk = nextSamples
            if (left > 0) {
                nextChunk = sc.u32()
                nextSamples = sc.u32()
                require(sc.u32() == 1L && nextChunk in (chunk.toLong()+1)..chunks.toLong() &&
                    nextSamples in 1..n)
                left--
            } else nextChunk = Long.MAX_VALUE
        }
        require(perChunk in 1..(sampleCount-consumed).toLong())
        val offset = if (wide) offsets.long else offsets.u32()
        require(offset >= prevEnd)
        var length = 0L
        repeat(perChunk.toInt()) {
            val size = if (constant == 0L) sizes.u32() else constant
            require(size in 1..MAX_SAMPLE_BYTES.toLong())
            length = Math.addExact(length, size)
            lastSize = size.toInt()
            consumed++
        }
        val end = Math.addExact(offset, length)
        require(data.any { offset >= it.start && end <= it.end })
        prevEnd = end
    }
    require(consumed == sampleCount && left == 0 && nextChunk == Long.MAX_VALUE)
    return mime to DeclaredTrackTail(sampleCount, lastSize, span)
}

/** Reads metadata only, never media payloads. Limits apply before allocation. */
internal fun declaredMp4Tails(file: File): Map<String, DeclaredTrackTail>? = try {
    RandomAccessFile(file, "r").use { input ->
        var moov: ByteBuffer? = null
        val data = ArrayList<DataRange>()
        val length = input.length()
        var boxes = 0
        while (input.filePointer < length) {
            val start = input.filePointer
            require(length - start >= 8 && boxes++ < MAX_BOXES)
            var size = input.readInt().toLong() and 0xffffffffL
            val type = input.readInt()
            if (size == 1L) {
                require(length - start >= 16)
                size = input.readLong()
            } else if (size == 0L) size = length - start
            val payload = input.filePointer
            require(size >= payload - start && size <= length - start)
            val end = start + size
            when (type) {
                fourcc("moof") -> error("fragmented recovery unsupported")
                fourcc("mdat") -> {
                    require(data.size < 16)
                    data.add(DataRange(payload, end))
                }
                fourcc("moov") -> {
                    require(moov == null && end - payload in 1..MAX_MOOV.toLong())
                    val bytes = ByteArray((end - payload).toInt())
                    input.readFully(bytes)
                    moov = ByteBuffer.wrap(bytes)
                }
            }
            input.seek(end)
        }
        val meta = requireNotNull(moov)
        val movie = meta.children(0, meta.limit())
        require(data.isNotEmpty() && !movie.has("mvex"))
        val tracks = movie.filter { it.type == fourcc("trak") }
        require(tracks.size in 1..2)
        val result = LinkedHashMap<String, DeclaredTrackTail>()
        for (track in tracks) {
            val (mime, tail) = meta.trackTail(track, data)
            require(result.put(mime, tail) == null)
        }
        require(result.containsKey("video/avc"))
        result
    }
} catch (_: Exception) { null }
