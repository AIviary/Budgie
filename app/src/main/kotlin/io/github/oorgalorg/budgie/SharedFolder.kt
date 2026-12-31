package io.github.oorgalorg.budgie

import android.content.ContentProviderClient
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import java.io.IOException

/**
 * The folder the user picked for [PromptVocabularyFile.NAME], through Android's file picker. Every
 * call here can wait for another app (the storage provider), so none runs on the main thread, and
 * a failure is an [IOException] or a [SecurityException].
 */
internal class SharedFolder(context: Context, val tree: Uri) {
    private val resolver: ContentResolver = context.contentResolver
    val children: Uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    /**
     * The folder's list. While it is open the provider reports changes in the folder. [file] is
     * null without the file; while [loading] (a cloud folder) it may still turn up.
     */
    class Listing(val file: Uri?, val loading: Boolean, private val client: ContentProviderClient, private val cursor: Cursor) : AutoCloseable {
        override fun close() {
            cursor.close()
            client.close()
        }
    }

    /**
     * [observer] hears of changes until the listing closes. It is put on the list itself: providers
     * report to the lists they gave out, not to this folder's own address.
     */
    @WorkerThread
    fun list(observer: ContentObserver? = null): Listing {
        // Unstable: a cursor from a stable provider, kept open, would take Budgie's process (and
        // the accessibility service) down with the provider's when that one is updated or crashes.
        val client = resolver.acquireUnstableContentProviderClient(children) ?: throw IOException("No provider for the folder")
        var cursor: Cursor? = null
        try {
            cursor = client.query(children, arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?: throw IOException("The folder has no list")
            if (observer != null) cursor.registerContentObserver(observer)
            var file: Uri? = null
            while (file == null && cursor.moveToNext()) {
                // The exact name, so Syncthing's conflict copies and temporary files never count.
                if (cursor.getString(1) == PromptVocabularyFile.NAME) {
                    file = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))
                }
            }
            val loading = file == null && cursor.extras?.getBoolean(DocumentsContract.EXTRA_LOADING) == true
            return Listing(file, loading, client, cursor)
        } catch (e: Exception) {
            cursor?.close()
            client.close()
            throw e.asIo()
        }
    }

    /** The file's content; a folder without the file is [PromptVocabularyContent.Empty]. */
    @WorkerThread
    fun load(): PromptVocabularyContent = list().use { listing ->
        if (listing.loading) throw IOException("The folder is still loading")
        listing.file?.let { read(resolver, it) } ?: PromptVocabularyContent.Empty
    }

    @WorkerThread
    fun save(lists: PromptVocabularyLists) = list().use { save(lists, it) }

    @WorkerThread
    fun save(lists: PromptVocabularyLists, listing: Listing, history: List<String> = emptyList()) {
        // Created now, it would become a second file with the same name.
        if (listing.loading) throw IOException("The folder is still loading")
        write(resolver, listing.file ?: create(), lists, history)
    }

    private fun create(): Uri = io {
        val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val created = DocumentsContract.createDocument(resolver, folder, PromptVocabularyFile.MIME_TYPE, PromptVocabularyFile.NAME)
            ?: throw IOException("The file wasn't created")
        val name = displayName(resolver, created)
        if (name != null && name != PromptVocabularyFile.NAME) {
            // It would never be found again, and every sync would add another one.
            DocumentsContract.deleteDocument(resolver, created)
            throw IOException("The folder renamed the file")
        }
        created
    }

    companion object {
        private const val GRANT = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        /** The picked folder, or null. */
        fun of(context: Context): SharedFolder? {
            val stored = Prefs.of(context)[Prefs.PROMPT_FILE_FOLDER]?.takeIf { it.isNotBlank() } ?: return null
            return try {
                SharedFolder(context, Uri.parse(stored))
            } catch (_: IllegalArgumentException) {
                null
            }
        }

        /** Keeps access to [tree] (null: forget the folder) and gives the old folder's access back. */
        fun pick(context: Context, tree: Uri?) {
            val prefs = Prefs.of(context)
            val old = prefs[Prefs.PROMPT_FILE_FOLDER]?.let(Uri::parse)
            // Also for the folder it already was: picked again, it gets lost access back.
            if (tree != null) context.contentResolver.takePersistableUriPermission(tree, GRANT)
            if (tree == old) return
            prefs.edit {
                if (tree == null) remove(Prefs.PROMPT_FILE_FOLDER) else put(Prefs.PROMPT_FILE_FOLDER, tree.toString())
                if (tree == null) remove(Prefs.PROMPT_FILE_SYNC)
                // What the phone had in common with the old folder's file says nothing about this one.
                remove(Prefs.PROMPT_FILE_SYNCED_HASH)
            }
            try {
                if (old != null) context.contentResolver.releasePersistableUriPermission(old, GRANT)
            } catch (_: SecurityException) {
                // The user already took it back in the system settings.
            }
        }

        /** The folder's name out of its document id, such as `primary:Documents/Budgie`. */
        fun nameOf(documentId: String): String? =
            documentId.trimEnd('/').substringAfterLast('/').substringAfterLast(':').ifBlank { null }

        @WorkerThread
        fun read(resolver: ContentResolver, file: Uri): PromptVocabularyContent = io {
            val stream = resolver.openInputStream(file) ?: throw IOException("The file has no content")
            // One byte more than allowed is enough to tell.
            val bytes = stream.use { it.readNBytesCompat(PromptVocabularyFile.MAX_BYTES + 1) }
            if (bytes.size > PromptVocabularyFile.MAX_BYTES) PromptVocabularyContent.Unreadable(UiText(R.string.this_file_is_too_large))
            else PromptVocabularyFile.parse(bytes)
        }

        @WorkerThread
        fun write(resolver: ContentResolver, file: Uri, lists: PromptVocabularyLists, history: List<String> = emptyList()): Unit = io {
            val bytes = PromptVocabularyFile.encode(lists, history).toByteArray()
            if (bytes.size > PromptVocabularyFile.MAX_BYTES) throw IOException("The lists are too large for the file")
            val stream = resolver.openOutputStream(file, "wt") ?: throw IOException("The file can't be written")
            stream.use { it.write(bytes) }
        }

        private fun displayName(resolver: ContentResolver, file: Uri): String? =
            resolver.query(file, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }

        /** `InputStream.readNBytes` needs Android 13. */
        private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8_192)
            while (out.size() < limit) {
                val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
                if (n < 0) break
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        }

        /** A provider is another app and may throw anything; callers handle two kinds. */
        private inline fun <T> io(block: () -> T): T = try {
            block()
        } catch (e: Exception) {
            throw e.asIo()
        }

        private fun Exception.asIo(): Exception = if (this is IOException || this is SecurityException) this else IOException(this)
    }
}
