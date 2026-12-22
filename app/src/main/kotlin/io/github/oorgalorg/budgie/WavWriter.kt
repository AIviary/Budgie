package io.github.oorgalorg.budgie

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink
import java.nio.ByteBuffer
import java.nio.ByteOrder

// The recording's PCM in a WAV container, for uploads
// (docs/specs/09-service-and-final-check.md, "WAV container").

internal object WavWriter {
    const val HEADER_SIZE = 44

    /** What the RIFF size field counts beyond the PCM: the header less "RIFF" and the field itself. */
    private const val RIFF_OVERHEAD = HEADER_SIZE - 8
    private const val FMT_CHUNK_BYTES = 16
    private const val FORMAT_PCM: Short = 1
    private const val CHANNELS = 1
    private const val BITS_PER_SAMPLE = 16
    private const val FRAME_BYTES = CHANNELS * BITS_PER_SAMPLE / 8

    private val AUDIO_WAV = "audio/wav".toMediaType()

    /** The header for [pcmSize] bytes of 16 kHz mono PCM16; every number little-endian. */
    fun header(pcmSize: Int): ByteArray {
        require(pcmSize >= 0 && pcmSize <= Int.MAX_VALUE - RIFF_OVERHEAD) { "No WAV holds $pcmSize bytes" }
        val out = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray(Charsets.US_ASCII))
        out.putInt(RIFF_OVERHEAD + pcmSize)
        out.put("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        out.putInt(FMT_CHUNK_BYTES)
        out.putShort(FORMAT_PCM)
        out.putShort(CHANNELS.toShort())
        out.putInt(Audio.SAMPLE_RATE)
        out.putInt(Audio.SAMPLE_RATE * FRAME_BYTES)
        out.putShort(FRAME_BYTES.toShort())
        out.putShort(BITS_PER_SAMPLE.toShort())
        out.put("data".toByteArray(Charsets.US_ASCII))
        out.putInt(pcmSize)
        return out.array()
    }

    /**
     * [pcm] as a WAV upload, written straight to the sink after its header: no combined copy.
     * It can be written again (OkHttp may, after a redirect or a retried connection).
     */
    fun requestBody(pcm: ByteArray): RequestBody {
        // Built (and its size checked) here, on the caller's thread, not on OkHttp's in writeTo.
        val head = header(pcm.size)
        return object : RequestBody() {
            override fun contentType() = AUDIO_WAV

            override fun contentLength(): Long = head.size.toLong() + pcm.size

            override fun writeTo(sink: BufferedSink) {
                sink.write(head)
                sink.write(pcm)
            }
        }
    }
}
