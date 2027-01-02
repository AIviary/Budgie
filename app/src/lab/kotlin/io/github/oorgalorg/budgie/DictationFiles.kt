package io.github.oorgalorg.budgie

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The saved dictations in [dir]: `<id>.json`, and `<id>.wav` when there was audio. Not thread-safe:
 * [LabArchive.worker] runs every call, so an export never meets a half-written or deleted dictation.
 */
internal class DictationFiles(private val dir: File) {

    data class Summary(val count: Int, val bytes: Long)

    /** The WAV goes first, so a JSON file never names audio that isn't there. */
    fun save(id: String, json: String, pcm: ByteArray?) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("No folder for the dictations")
        val wav = File(dir, "$id.wav")
        // A retry of the same recording changes only the text.
        if (pcm != null && !wav.exists()) write(wav) {
            it.write(WavWriter.header(pcm.size))
            it.write(pcm)
        }
        write(File(dir, "$id.json")) { it.write(json.toByteArray()) }
    }

    fun delete(id: String) {
        for (name in listOf("$id.json", "$id.wav")) {
            val file = File(dir, name)
            if (file.exists() && !file.delete()) throw IOException("A dictation can't be deleted")
        }
    }

    fun summary(): Summary = Summary(entries().size, dir.listFiles().orEmpty().sumOf { it.length() })

    /** `dictations.jsonl`, oldest first, and the recordings under `audio/`. */
    fun export(out: OutputStream) {
        val entries = entries()
        ZipOutputStream(out.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("dictations.jsonl"))
            for (entry in entries) {
                zip.write(entry.readBytes())
                zip.write('\n'.code)
            }
            zip.closeEntry()
            for (entry in entries) {
                val wav = File(dir, "${entry.nameWithoutExtension}.wav")
                if (!wav.exists()) continue
                zip.putNextEntry(ZipEntry("audio/${wav.name}"))
                wav.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    fun clear() {
        val left = dir.listFiles().orEmpty().count { !it.delete() }
        if (left > 0) throw IOException("$left files can't be deleted")
    }

    /** The IDs are times, so the names sort by age. */
    private fun entries(): List<File> = dir.listFiles { file -> file.extension == "json" }.orEmpty().sortedBy { it.name }

    /** Through a temporary file, so a full disk or a killed process leaves no half file under the real name. */
    private fun write(file: File, content: (OutputStream) -> Unit) {
        val part = File(dir, "${file.name}.part")
        try {
            part.outputStream().use(content)
            if (!part.renameTo(file)) throw IOException("A dictation can't be stored")
        } finally {
            part.delete()
        }
    }
}
