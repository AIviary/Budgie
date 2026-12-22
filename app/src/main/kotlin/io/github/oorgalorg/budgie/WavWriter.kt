package io.github.oorgalorg.budgie

import okhttp3.RequestBody

// The recording's PCM in a WAV container, for uploads
// (docs/specs/09-service-and-final-check.md, "WAV container").

internal object WavWriter {
    const val HEADER_SIZE = 44

    fun header(pcmSize: Int): ByteArray = TODO("PR 9")

    fun requestBody(pcm: ByteArray): RequestBody = TODO("PR 9")
}
