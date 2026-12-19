package com.evilknivel.phonewhisper

import java.io.File
import java.io.RandomAccessFile

/**
 * Reads the `metadata_props` of an ONNX file without loading the model. sherpa-onnx exports put
 * the model's kind there (`model_type`: "whisper-base", "EncDecCTCModelBPE", "sense_voice_ctc",
 * …), which tells models apart that share the same file names.
 *
 * An ONNX file is a protobuf `ModelProto`; the walk reads only the top-level field headers and
 * seeks past everything else, so even a model of several hundred MB costs a few small reads.
 */
object OnnxMetadata {
    private const val METADATA_PROPS = 14
    private const val MAX_ENTRY = 1 shl 20

    /** The metadata of [file], or null if it isn't readable as an ONNX model. */
    fun read(file: File): Map<String, String>? = try {
        RandomAccessFile(file, "r").use(::readFrom)
    } catch (_: Exception) {
        null
    }

    /** The `model_type` entry of [file], if it has one. */
    fun modelType(file: File): String? = read(file)?.get("model_type")

    private fun readFrom(f: RandomAccessFile): Map<String, String>? {
        val out = mutableMapOf<String, String>()
        val length = f.length()
        while (f.filePointer < length) {
            val tag = f.varint() ?: return null
            when ((tag and 7).toInt()) {
                0 -> f.varint() ?: return null
                1 -> f.skip(8, length) ?: return null
                2 -> {
                    val size = f.varint() ?: return null
                    if (size < 0 || f.filePointer + size > length) return null
                    if ((tag ushr 3).toInt() == METADATA_PROPS) {
                        if (size > MAX_ENTRY) return null
                        val bytes = ByteArray(size.toInt()).also(f::readFully)
                        entry(bytes)?.let { (k, v) -> out[k] = v } ?: return null
                    } else {
                        f.seek(f.filePointer + size)
                    }
                }
                5 -> f.skip(4, length) ?: return null
                else -> return null
            }
        }
        return out
    }

    /** A `StringStringEntryProto`: field 1 the key, field 2 the value. */
    private fun entry(bytes: ByteArray): Pair<String, String>? {
        var pos = 0
        var key = ""
        var value = ""
        fun varint(): Long? {
            var result = 0L
            var shift = 0
            while (pos < bytes.size && shift < 64) {
                val b = bytes[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b < 0x80) return result
                shift += 7
            }
            return null
        }
        while (pos < bytes.size) {
            val tag = varint() ?: return null
            if ((tag and 7) != 2L) return null
            val size = varint() ?: return null
            if (size < 0 || pos + size > bytes.size) return null
            val text = String(bytes, pos, size.toInt(), Charsets.UTF_8)
            pos += size.toInt()
            when ((tag ushr 3).toInt()) {
                1 -> key = text
                2 -> value = text
            }
        }
        return key to value
    }

    private fun RandomAccessFile.varint(): Long? {
        var result = 0L
        var shift = 0
        while (shift < 64) {
            val b = read()
            if (b < 0) return null
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b < 0x80) return result
            shift += 7
        }
        return null
    }

    private fun RandomAccessFile.skip(n: Long, length: Long): Unit? =
        if (filePointer + n > length) null else seek(filePointer + n)
}
