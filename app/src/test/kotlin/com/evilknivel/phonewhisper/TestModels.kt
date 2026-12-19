package com.evilknivel.phonewhisper

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

/** Fake model folders for detection tests: no real weights, only the names and metadata that count. */
object TestModels {
    /**
     * A minimal ONNX file: `ir_version`, a stand-in `graph` of [graphBytes] bytes, then the
     * `metadata_props` entries, in the order the exporters write them.
     */
    fun onnx(metadata: Map<String, String>, graphBytes: Int = 300): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x08); out.varint(8)
        out.lengthDelimited(7, ByteArray(graphBytes) { (it % 251).toByte() })
        for ((key, value) in metadata) {
            val entry = ByteArrayOutputStream()
            entry.lengthDelimited(1, key.toByteArray())
            entry.lengthDelimited(2, value.toByteArray())
            out.lengthDelimited(14, entry.toByteArray())
        }
        return out.toByteArray()
    }

    /**
     * Runs [block] with a folder named [name] holding [files]. Files named in [modelTypes] are
     * fake ONNX models with that `model_type`; every other file just holds "x".
     */
    fun withDir(name: String, files: List<String>, modelTypes: Map<String, String> = emptyMap(), block: (File) -> Unit) {
        val parent = Files.createTempDirectory("models").toFile()
        try {
            val dir = File(parent, name).apply { mkdirs() }
            for (file in files) {
                val type = modelTypes[file]
                if (type != null) File(dir, file).writeBytes(onnx(mapOf("model_type" to type)))
                else File(dir, file).writeText("x")
            }
            block(dir)
        } finally {
            parent.deleteRecursively()
        }
    }

    private fun ByteArrayOutputStream.varint(value: Int) {
        var v = value
        while (v >= 0x80) { write((v and 0x7F) or 0x80); v = v ushr 7 }
        write(v)
    }

    private fun ByteArrayOutputStream.lengthDelimited(field: Int, bytes: ByteArray) {
        varint((field shl 3) or 2)
        varint(bytes.size)
        write(bytes)
    }
}
