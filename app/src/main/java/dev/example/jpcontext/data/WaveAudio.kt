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

private data class PcmWave(
    val channels: Int,
    val sampleRate: Int,
    val bytesPerSample: Int,
    val dataOffset: Long,
    val dataSize: Long,
    val headerNeedsRepair: Boolean,
) {
    val durationMs get() = (dataSize * 1000 / (channels * sampleRate * bytesPerSample)).coerceAtLeast(1)
}

private val unknownChunkLengths = setOf(0L, 0x7fffffffL, 0xffffffffL)

private fun readPcmWave(input: RandomAccessFile, downloaded: Boolean): PcmWave {
    val size = input.length()
    require(size in 44..MAX_WAVE_BYTES) { "文件大小超出范围" }
    require(input.readInt() == 0x52494646) { "响应不是 RIFF 音频" }
    val riffLength = input.uintLE()
    val riffLengthMismatch = riffLength + 8 != size
    require(downloaded || !riffLengthMismatch) { "RIFF 长度与下载大小不符" }
    require(input.readInt() == 0x57415645) { "RIFF 容器不是 WAVE" }
    var channels = 0
    var sampleRate = 0
    var sampleBytes = 0
    var dataOffset = 0L
    var dataSize = 0L
    while (input.filePointer + 8 <= size) {
        val tag = input.readInt()
        val declaredLength = input.uintLE()
        // An unfinished streaming header can leave both RIFF and the final data chunk
        // with placeholder sizes. Only use EOF this way for a completed download.
        val openEndedData = downloaded && riffLengthMismatch && tag == 0x64617461 &&
            (riffLength in unknownChunkLengths || (riffLength == 36L && declaredLength == 0L)) &&
            declaredLength in unknownChunkLengths
        val length = if (openEndedData) size - input.filePointer else declaredLength
        val chunkEnd = input.filePointer + length
        require(chunkEnd <= size) { "WAV 数据块不完整" }
        // Some exported WAVs omit the padding byte of the final odd-length chunk.
        val next = if (chunkEnd == size) chunkEnd else chunkEnd + length % 2
        when (tag) {
            0x666d7420 -> {
                require(channels == 0 && length >= 16) { "WAV 格式块无效" }
                val format = input.ushortLE()
                channels = input.ushortLE()
                val rate = input.uintLE()
                val bytesPerSecond = input.uintLE()
                val frameSize = input.ushortLE()
                val bits = input.ushortLE()
                require(bits in setOf(16, 24) && channels in 1..2 && rate in 8000L..48000L) {
                    "不支持的 PCM 参数（${bits} 位，${rate} Hz，${channels} 声道）"
                }
                sampleRate = rate.toInt()
                sampleBytes = bits / 8
                require(frameSize == channels * sampleBytes && bytesPerSecond == rate * frameSize) {
                    "WAV 采样参数不一致"
                }
                if (format == 0xfffe) {
                    require(length >= 40 && input.ushortLE() in 22..(length - 18).toInt()) { "WAV 扩展格式块不完整" }
                    require(input.ushortLE() == bits) { "WAV 有效位深与容器位深不一致" }
                    input.skipBytes(4)
                    require(ByteArray(16).also(input::readFully).contentEquals(pcmFormatGuid)) { "WAV 扩展编码不是 PCM" }
                } else {
                    require(format == 1) { "WAV 编码不是整数 PCM" }
                }
            }
            0x64617461 -> {
                require(dataSize == 0L && length > 0 && sampleBytes > 0 && length % (channels * sampleBytes) == 0L) {
                    "WAV 音频帧不完整"
                }
                dataOffset = input.filePointer
                dataSize = length
            }
        }
        input.seek(next)
    }
    require(input.filePointer == size && dataSize > 0) { "WAV 缺少完整音频" }
    return PcmWave(channels, sampleRate, sampleBytes, dataOffset, dataSize, riffLengthMismatch)
}

internal fun normalizeDownloadedWave(source: File, converted: File): File = RandomAccessFile(source, "r").use { input ->
    val wave = readPcmWave(input, downloaded = true)
    if (wave.bytesPerSample == 2 && !wave.headerNeedsRepair) return@use source

    val outputSize = (wave.dataSize / wave.bytesPerSample * 2).toInt()
    input.seek(wave.dataOffset)
    converted.outputStream().buffered().use { output ->
        output.write(pcmWaveHeader(outputSize, wave.channels, wave.sampleRate))
        val inputBuffer = ByteArray(8190)
        val outputBuffer = ByteArray(inputBuffer.size / 3 * 2)
        var remaining = wave.dataSize
        while (remaining > 0) {
            val count = minOf(inputBuffer.size.toLong(), remaining).toInt()
            input.readFully(inputBuffer, 0, count)
            if (wave.bytesPerSample == 2) {
                output.write(inputBuffer, 0, count)
            } else {
                var out = 0
                for (offset in 0 until count step 3) {
                    // Keep the high 16 bits of each signed little-endian sample.
                    outputBuffer[out++] = inputBuffer[offset + 1]
                    outputBuffer[out++] = inputBuffer[offset + 2]
                }
                output.write(outputBuffer, 0, out)
            }
            remaining -= count
        }
    }
    converted
}

internal fun inspectWave(file: File): WaveAudio {
    val wave = RandomAccessFile(file, "r").use { readPcmWave(it, downloaded = false) }
    require(wave.bytesPerSample == 2) { "本地音频须为 16 位 PCM" }
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { stream ->
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return WaveAudio(file.length(), wave.durationMs, digest.digest().hex())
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
        output.write(pcmWaveHeader(audio.size, channels = 1, sampleRate = 24000))
    }
    output.write(audio)
}


internal fun pcmWaveHeader(size: Int, channels: Int, sampleRate: Int): ByteArray =
    ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".encodeToByteArray()).putInt(36 + size)
        put("WAVEfmt ".encodeToByteArray()).putInt(16)
        putShort(1).putShort(channels.toShort()).putInt(sampleRate)
        putInt(sampleRate * channels * 2).putShort((channels * 2).toShort()).putShort(16)
        put("data".encodeToByteArray()).putInt(size)
    }.array()
