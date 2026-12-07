package dev.example.jpcontext.data

import java.io.File
import java.io.RandomAccessFile
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import dev.example.jpcontext.data.remote.SpeechFailure
import java.security.MessageDigest

internal const val MAX_WAVE_BYTES = 24 * 1024 * 1024L

internal data class WaveAudio(val size: Long, val durationMs: Long, val sha256: String)

internal fun inspectWave(file: File): WaveAudio = RandomAccessFile(file, "r").use { input ->
    val size = input.length()
    require(size >= 44 && size <= MAX_WAVE_BYTES)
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
                require(bytesPerSecond == 0L && length >= 16)
                val format = input.ushortLE()
                val channels = input.ushortLE()
                val sampleRate = input.uintLE()
                bytesPerSecond = input.uintLE()
                frameSize = input.ushortLE()
                require(input.ushortLE() == 16 && channels in 1..2 && sampleRate in 8000L..48000L &&
                    frameSize == channels * 2 && bytesPerSecond == sampleRate * frameSize)
                // WAVE_FORMAT_EXTENSIBLE uses the same PCM samples with an explicit format GUID.
                if (format == 0xfffe) {
                    require(length >= 40 && input.ushortLE() in 22..(length - 18).toInt())
                    require(input.ushortLE() == 16)
                    input.skipBytes(4) // Channel mask
                    require(ByteArray(16).also(input::readFully).contentEquals(pcmFormatGuid))
                } else {
                    require(format == 1)
                }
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


private val pcmFormatGuid = byteArrayOf(1, 0, 0, 0, 0, 0, 16, 0, -128, 0, 0, -86, 0, 56, -101, 113)

internal fun writeQwenAudio(encoded: String, model: String, output: OutputStream) {
    val audio = try {
        Base64.getDecoder().decode(encoded)
    } catch (_: IllegalArgumentException) {
        throw SpeechFailure("语音服务返回了无效的音频数据。")
    }
    if (audio.size > MAX_WAVE_BYTES) throw SpeechFailure("语音文件超过大小限制。")
    val isWave = audio.size >= 12 && audio.decodeToString(0, 4) == "RIFF"
    if (!isWave) {
        // Qwen3-TTS-Flash returns 24 kHz, mono, signed 16-bit PCM for raw audio data.
        if (model != "qwen3-tts-flash" || audio.isEmpty() || audio.size % 2 != 0 || audio.size + 44 > MAX_WAVE_BYTES)
            throw SpeechFailure("语音服务返回了不支持的音频格式。")
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".encodeToByteArray()).putInt(36 + audio.size)
        header.put("WAVEfmt ".encodeToByteArray()).putInt(16)
        header.putShort(1).putShort(1).putInt(24000).putInt(48000).putShort(2).putShort(16)
        header.put("data".encodeToByteArray()).putInt(audio.size)
        output.write(header.array())
    }
    output.write(audio)
}
