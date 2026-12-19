package com.evilknivel.phonewhisper

import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink

/** Wraps raw PCM bytes in a WAV container. */
object WavWriter {
    const val HEADER_SIZE = 44

    /** The 44-byte header of a WAV file holding [pcmSize] bytes of PCM. */
    fun header(pcmSize: Int, sampleRate: Int = Audio.SAMPLE_RATE, channels: Int = 1, bitsPerSample: Int = 16): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val header = ByteArray(HEADER_SIZE)

        fun putStr(off: Int, s: String) = s.forEachIndexed { i, c -> header[off + i] = c.code.toByte() }
        fun putInt(off: Int, v: Int) { for (i in 0..3) header[off + i] = (v shr (8 * i) and 0xFF).toByte() }
        fun putShort(off: Int, v: Int) { header[off] = (v and 0xFF).toByte(); header[off + 1] = (v shr 8 and 0xFF).toByte() }

        putStr(0, "RIFF")
        putInt(4, 36 + pcmSize)
        putStr(8, "WAVE")
        putStr(12, "fmt ")
        putInt(16, 16)            // fmt chunk size
        putShort(20, 1)           // PCM format
        putShort(22, channels)
        putInt(24, sampleRate)
        putInt(28, byteRate)
        putShort(32, blockAlign)
        putShort(34, bitsPerSample)
        putStr(36, "data")
        putInt(40, pcmSize)
        return header
    }

    /** The whole WAV file in one array. */
    fun encode(pcm: ByteArray, sampleRate: Int = Audio.SAMPLE_RATE, channels: Int = 1, bitsPerSample: Int = 16): ByteArray =
        header(pcm.size, sampleRate, channels, bitsPerSample) + pcm

    /**
     * The WAV file as an upload: the header and then [pcm] are written straight to the connection,
     * so a long recording isn't copied into one more array first.
     */
    fun requestBody(pcm: ByteArray, type: MediaType = "audio/wav".toMediaType()): RequestBody = object : RequestBody() {
        override fun contentType() = type
        override fun contentLength() = (HEADER_SIZE + pcm.size).toLong()
        override fun writeTo(sink: BufferedSink) {
            sink.write(header(pcm.size))
            sink.write(pcm)
        }
    }
}
