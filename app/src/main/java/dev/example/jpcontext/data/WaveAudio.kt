package dev.example.jpcontext.data

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

internal data class WaveAudio(val size: Long, val durationMs: Long, val sha256: String)

internal fun inspectWave(file: File): WaveAudio = RandomAccessFile(file, "r").use { input ->
    val size = input.length()
    require(size >= 44 && size <= 24 * 1024 * 1024L)
    require(input.readInt() == 0x52494646 && input.uintLE() + 8 == size && input.readInt() == 0x57415645)
    var bytesPerSecond = 0L
    var frameSize = 0
    var dataSize = 0L
    while (input.filePointer + 8 <= size) {
        val tag = input.readInt()
        val length = input.uintLE()
        val next = input.filePointer + length + (length % 2)
        require(next <= size)
        when (tag) {
            0x666d7420 -> { // fmt
                require(bytesPerSecond == 0L && length >= 16 && input.ushortLE() == 1)
                val channels = input.ushortLE()
                val sampleRate = input.uintLE()
                bytesPerSecond = input.uintLE()
                frameSize = input.ushortLE()
                require(input.ushortLE() == 16 && channels in 1..2 && sampleRate in 8000L..48000L &&
                    frameSize == channels * 2 && bytesPerSecond == sampleRate * frameSize)
            }
            0x64617461 -> { // data
                require(dataSize == 0L && length > 0 && frameSize > 0 && length % frameSize == 0L)
                dataSize = length
            }
        }
        input.seek(next)
    }
    require(input.filePointer == size && bytesPerSecond > 0 && dataSize > 0)
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { stream ->
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    WaveAudio(size, (dataSize * 1000 / bytesPerSecond).coerceAtLeast(1), digest.digest().hex())
}

private fun RandomAccessFile.uintLE(): Long = Integer.reverseBytes(readInt()).toLong() and 0xffffffffL
private fun RandomAccessFile.ushortLE(): Int = java.lang.Short.reverseBytes(readShort()).toInt() and 0xffff
internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
