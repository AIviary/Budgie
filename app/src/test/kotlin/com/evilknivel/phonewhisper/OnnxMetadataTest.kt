package com.evilknivel.phonewhisper

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OnnxMetadataTest {
    @Test fun `reads the metadata behind a large graph`() = withFile(
        TestModels.onnx(linkedMapOf("model_type" to "whisper-base", "n_mels" to "80"), graphBytes = 200_000)
    ) { file ->
        assertEquals(mapOf("model_type" to "whisper-base", "n_mels" to "80"), OnnxMetadata.read(file))
        assertEquals("whisper-base", OnnxMetadata.modelType(file))
    }

    @Test fun `a model without metadata has none`() = withFile(TestModels.onnx(emptyMap())) { file ->
        assertEquals(emptyMap<String, String>(), OnnxMetadata.read(file))
        assertNull(OnnxMetadata.modelType(file))
    }

    @Test fun `files that aren't ONNX are not read`() {
        withFile("x".toByteArray()) { assertNull(OnnxMetadata.read(it)) }
        // A field that claims more bytes than the file has.
        withFile(byteArrayOf(0x3A, 0x7F, 1, 2, 3)) { assertNull(OnnxMetadata.read(it)) }
        // A cut-off varint.
        withFile(byteArrayOf(0x08, 0x80.toByte())) { assertNull(OnnxMetadata.read(it)) }
        // Group wire types don't occur in ONNX.
        withFile(byteArrayOf(0x0B)) { assertNull(OnnxMetadata.read(it)) }
        assertNull(OnnxMetadata.read(File("/nonexistent/model.onnx")))
    }

    private fun withFile(bytes: ByteArray, block: (File) -> Unit) {
        val file = Files.createTempFile("model", ".onnx").toFile()
        try {
            file.writeBytes(bytes)
            block(file)
        } finally {
            file.delete()
        }
    }
}
