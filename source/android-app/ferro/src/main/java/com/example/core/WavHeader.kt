package com.example.core

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class WavHeaderInfo(
    val audioFormat: Int,
    val channelCount: Int,
    val sampleRateHz: Int,
    val bitsPerSample: Int,
    val dataOffset: Long,
    val dataBytes: Long
)

internal fun parseWavHeader(stream: InputStream): WavHeaderInfo? {
    val riff = ByteArray(12)
    if (readExact(stream, riff, 0, 12) < 12) return null
    if (String(riff, 0, 4, Charsets.US_ASCII) != "RIFF") return null
    if (String(riff, 8, 4, Charsets.US_ASCII) != "WAVE") return null

    var offset = 12L
    var audioFormat = 1
    var channels = 1
    var sampleRate = 44_100
    var bitsPerSample = 16
    var foundFmt = false
    val chunkHdr = ByteArray(8)

    while (true) {
        if (readExact(stream, chunkHdr, 0, 8) < 8) return null
        offset += 8L
        val id = String(chunkHdr, 0, 4, Charsets.US_ASCII)
        val chunkSize = ByteBuffer.wrap(chunkHdr, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFF_FFFFL

        if (id == "fmt ") {
            if (chunkSize < 16L || chunkSize > 65_536L) return null
            val readLen = chunkSize.coerceIn(0L, 256L).toInt()
            val fmtBytes = ByteArray(readLen)
            if (readExact(stream, fmtBytes, 0, readLen) < 16) return null
            val bb = ByteBuffer.wrap(fmtBytes).order(ByteOrder.LITTLE_ENDIAN)
            audioFormat = bb.getShort(0).toInt() and 0xFFFF
            channels = bb.getShort(2).toInt() and 0xFFFF
            sampleRate = bb.getInt(4)
            bitsPerSample = bb.getShort(14).toInt() and 0xFFFF
            val remaining = chunkSize - readLen.toLong() + (chunkSize and 1L)
            if (remaining > 0L && !skipFully(stream, remaining)) return null
            offset += chunkSize + (chunkSize and 1L)
            foundFmt = true
        } else if (id == "data" && foundFmt) {
            if (chunkSize < 0L) return null
            if (audioFormat != 1 && audioFormat != 3) return null
            if (channels !in 1..16 || sampleRate <= 0 || bitsPerSample !in intArrayOf(8, 16, 24, 32)) return null
            return WavHeaderInfo(
                audioFormat = audioFormat,
                channelCount = channels,
                sampleRateHz = sampleRate.coerceAtLeast(8_000),
                bitsPerSample = bitsPerSample,
                dataOffset = offset,
                dataBytes = chunkSize
            )
        } else {
            if (chunkSize < 0L) return null
            val skipBytes = chunkSize + (chunkSize and 1L)
            if (skipBytes > 0L && !skipFully(stream, skipBytes)) return null
            offset += skipBytes
        }
    }
}

private fun readExact(stream: InputStream, dst: ByteArray, offset: Int, len: Int): Int {
    var read = 0
    while (read < len) {
        val n = stream.read(dst, offset + read, len - read)
        if (n <= 0) break
        read += n
    }
    return read
}

private fun skipFully(stream: InputStream, bytes: Long): Boolean {
    var remaining = bytes
    val scratch = ByteArray(4096)
    while (remaining > 0L) {
        val skipped = stream.skip(remaining)
        if (skipped > 0L) {
            remaining -= skipped
        } else {
            val n = stream.read(scratch, 0, minOf(remaining, scratch.size.toLong()).toInt())
            if (n <= 0) return false
            remaining -= n
        }
    }
    return true
}
