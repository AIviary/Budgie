package io.github.oorgalorg.budgie

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.edit
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/**
 * Reads and writes [PromptVocabularyFile.FILE_NAME]. Folder sync keeps one
 * directory cursor open and a [ContentObserver] on the children URI. There is
 * no poll loop, no periodic worker, and no extra foreground service.
 */
object PromptVocabularySync {
    private const val TAG = "Budgie"
    private const val FLAGS =
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    private val io = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Budgie:prompt-file").apply { isDaemon = true }
    }
    private val lock = Any()

    private var watchResolver: ContentResolver? = null
    private var watchThread: HandlerThread? = null
    private var watchCursor: Cursor? = null
    private var watchObserver: ContentObserver? = null
    private var watchedTree: Uri? = null

    fun folderUri(prefs: SharedPreferences): Uri? =
        prefs.getString(Prefs.PROMPT_VOCAB_FOLDER_URI, null)?.takeIf { it.isNotBlank() }?.let(Uri::parse)

    fun folderSyncOn(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(Prefs.PROMPT_VOCAB_FOLDER_SYNC, false) &&
            !prefs.getString(Prefs.PROMPT_VOCAB_FOLDER_URI, null).isNullOrBlank()

    /**
     * Background watch, auto-write, and auto-load run only when automatic sync is on
     * and the accessibility service is on. Manual Export and Import do not use this.
     */
    fun backgroundSyncAllowed(folderSyncOn: Boolean, accessibilityServiceOn: Boolean): Boolean =
        folderSyncOn && accessibilityServiceOn

    fun backgroundSyncOn(context: Context): Boolean =
        backgroundSyncAllowed(
            folderSyncOn(Prefs.of(context)),
            WhisperAccessibilityService.isEnabled(context),
        )

    /** Short folder name for menu rows. Blank or missing URI means no folder is set. */
    fun folderNameFromStoredUri(stored: String?): String {
        val raw = stored?.trim().orEmpty()
        if (raw.isEmpty()) return "No folder selected"
        val decoded = try {
            java.net.URLDecoder.decode(raw, Charsets.UTF_8.name())
        } catch (_: Exception) {
            raw
        }
        val afterTree = decoded.substringAfter("/tree/", missingDelimiterValue = "")
        val docId = if (afterTree.isNotEmpty()) afterTree.substringBefore("/document/")
            else decoded.substringAfterLast('/')
        val name = docId.substringAfterLast('/').substringAfterLast(':').trim()
        return name.ifBlank { "Folder" }
    }

    fun lastHash(prefs: SharedPreferences): String? =
        prefs.getString(Prefs.PROMPT_VOCAB_FILE_SHA256, null)?.takeIf { it.isNotBlank() }

    fun rememberHash(prefs: SharedPreferences, bytes: ByteArray) {
        prefs.edit { putString(Prefs.PROMPT_VOCAB_FILE_SHA256, PromptVocabularyFile.sha256Hex(bytes)) }
    }

    fun displayName(resolver: ContentResolver, uri: Uri): String? = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }

    fun folderLabel(context: Context): String {
        val stored = Prefs.of(context).getString(Prefs.PROMPT_VOCAB_FOLDER_URI, null)
        if (stored.isNullOrBlank()) return "No folder selected"
        val tree = folderUri(Prefs.of(context))
        if (tree != null) {
            val doc = try {
                DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            } catch (_: Exception) {
                null
            }
            val queried = doc?.let { displayName(context.contentResolver, it) }
            if (!queried.isNullOrBlank()) return queried
        }
        return folderNameFromStoredUri(stored)
    }

    fun takeFolderGrant(context: Context, tree: Uri): Boolean = try {
        context.contentResolver.takePersistableUriPermission(tree, FLAGS)
        true
    } catch (e: SecurityException) {
        Log.w(TAG, "Folder grant failed", e)
        false
    }

    fun saveFolder(context: Context, tree: Uri) {
        val prefs = Prefs.of(context)
        val previous = folderUri(prefs)
        if (previous != null && previous != tree) {
            try {
                context.contentResolver.releasePersistableUriPermission(previous, FLAGS)
            } catch (_: SecurityException) {
            }
        }
        prefs.edit { putString(Prefs.PROMPT_VOCAB_FOLDER_URI, tree.toString()) }
        if (!folderSyncOn(prefs)) stopWatch()
    }

    fun setFolderSync(context: Context, on: Boolean) {
        Prefs.of(context).edit { putBoolean(Prefs.PROMPT_VOCAB_FOLDER_SYNC, on) }
        if (on && backgroundSyncOn(context)) {
            io.execute {
                synchronized(lock) { seedOrLoadLocked(context.applicationContext) }
            }
            startWatch(context)
        } else {
            stopWatch()
        }
    }

    /** Manual export bytes, or null when the prompt list cannot be read in full. */
    fun exportBytes(prefs: SharedPreferences): ByteArray? {
        val payload = PromptVocabularyFile.snapshot(prefs) ?: return null
        return PromptVocabularyFile.encodeBytes(payload)
    }

    fun writeUri(resolver: ContentResolver, uri: Uri, bytes: ByteArray): Boolean = try {
        resolver.openOutputStream(uri, "wt")?.use { out ->
            out.write(bytes)
            out.flush()
        } != null
    } catch (e: Exception) {
        Log.w(TAG, "Write of prompts and vocabulary failed", e)
        false
    }

    fun readUri(resolver: ContentResolver, uri: Uri): ByteArray? = try {
        resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8_192)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > PromptVocabularyFile.MAX_BYTES) return null
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    } catch (e: Exception) {
        Log.w(TAG, "Read of prompts and vocabulary failed", e)
        null
    }

    fun afterExport(prefs: SharedPreferences, bytes: ByteArray) {
        rememberHash(prefs, bytes)
    }

    /**
     * Apply a parsed file. [merge] keeps the phone lists and the phone selection.
     * Replace writes the file lists. Returns an error message, or null on success.
     */
    fun applyImport(prefs: SharedPreferences, payload: PromptVocabularyPayload, merge: Boolean): String? {
        return try {
            val next = if (merge) {
                PromptVocabularyFile.merge(PromptVocabularyFile.phonePayload(prefs), payload)
            } else {
                PromptVocabularyFile.replace(payload)
            }
            PromptVocabularyFile.apply(prefs, next)
            null
        } catch (e: Exception) {
            Log.w(TAG, "Import of prompts and vocabulary failed", e)
            "Could not save the imported lists."
        }
    }

    fun afterLocalEdit(context: Context) {
        val app = context.applicationContext
        if (!backgroundSyncOn(app)) return
        io.execute {
            synchronized(lock) { writeFolderLocked(app) }
        }
    }

    /**
     * Write [PromptVocabularyFile.FILE_NAME] into the remembered folder.
     * Works with automatic sync off. Does not start a watch.
     */
    fun exportToRememberedFolder(context: Context): String? {
        val prefs = Prefs.of(context)
        if (folderUri(prefs) == null) return "Pick a folder first."
        val payload = PromptVocabularyFile.snapshot(prefs)
            ?: return "Open Cleanup prompts first. The saved prompt list cannot be read in full."
        val bytes = PromptVocabularyFile.encodeBytes(payload)
        val tree = folderUri(prefs) ?: return "Pick a folder first."
        val uri = findSharedFile(context) ?: createSharedFile(context, tree)
            ?: return "Could not write the file into that folder."
        if (!writeUri(context.contentResolver, uri, bytes)) {
            return "Could not write the file into that folder."
        }
        rememberHash(prefs, bytes)
        return null
    }

    /**
     * Read the remembered folder's [PromptVocabularyFile.FILE_NAME] by hand.
     * Does not start a watch. Returns null when the file is missing or unreadable.
     */
    fun readRememberedFile(context: Context): ByteArray? {
        if (folderUri(Prefs.of(context)) == null) return null
        val uri = findSharedFile(context) ?: return null
        return readUri(context.contentResolver, uri)
    }

    fun onServiceConnected(context: Context) {
        if (!folderSyncOn(Prefs.of(context))) {
            stopWatch()
            return
        }
        io.execute {
            synchronized(lock) { seedOrLoadLocked(context.applicationContext) }
        }
        startWatch(context)
    }

    fun onServiceDestroyed() {
        stopWatch()
    }

    /**
     * When Budgie settings open: keep the watch only while the accessibility
     * service is on. If the service is off, stop the watch and do not auto-load.
     */
    fun onSettingsOpened(context: Context) {
        val app = context.applicationContext
        if (!backgroundSyncOn(app)) {
            stopWatch()
            return
        }
        startWatch(app)
    }

    fun startWatch(context: Context) {
        val app = context.applicationContext
        if (!backgroundSyncOn(app)) {
            stopWatch()
            return
        }
        io.execute { synchronized(lock) { startWatchLocked(app) } }
    }

    fun stopWatch() {
        io.execute { synchronized(lock) { stopWatchLocked() } }
    }

    private fun startWatchLocked(context: Context) {
        if (!backgroundSyncOn(context)) {
            stopWatchLocked()
            return
        }
        val tree = folderUri(Prefs.of(context)) ?: run {
            stopWatchLocked()
            return
        }
        if (watchedTree == tree && watchCursor?.isClosed == false && watchObserver != null) {
            loadFolderLocked(context)
            return
        }
        stopWatchLocked()
        val children = childrenUri(tree) ?: return
        val cursor = try {
            context.contentResolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                ),
                null, null, null,
            )
        } catch (e: Exception) {
            Log.w(TAG, "Folder watch query failed", e)
            null
        } ?: return
        val thread = HandlerThread("Budgie:folder-watch").also { it.start() }
        val handler = Handler(thread.looper)
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = onChange(selfChange, null)
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                io.execute {
                    synchronized(lock) {
                        if (!backgroundSyncOn(context)) return@synchronized
                        if (uri != null && uri != children) {
                            val name = displayName(context.contentResolver, uri)
                            // Other names never enter import. A skip name also stops here.
                            if (name != null && !PromptVocabularyFile.watchesName(name)) {
                                return@synchronized
                            }
                        }
                        loadFolderLocked(context)
                    }
                }
            }
        }
        try {
            context.contentResolver.registerContentObserver(children, true, observer)
        } catch (e: Exception) {
            Log.w(TAG, "Folder observer failed", e)
            cursor.close()
            thread.quitSafely()
            return
        }
        watchResolver = context.contentResolver
        watchThread = thread
        watchCursor = cursor
        watchObserver = observer
        watchedTree = tree
        loadFolderLocked(context)
    }

    private fun stopWatchLocked() {
        watchObserver?.let { observer ->
            try {
                watchResolver?.unregisterContentObserver(observer)
            } catch (_: Exception) {
            }
        }
        try {
            watchCursor?.close()
        } catch (_: Exception) {
        }
        watchThread?.quitSafely()
        watchResolver = null
        watchObserver = null
        watchCursor = null
        watchThread = null
        watchedTree = null
    }

    private fun seedOrLoadLocked(context: Context) {
        if (!backgroundSyncOn(context)) return
        if (findSharedFile(context) == null) writeFolderLocked(context)
        else loadFolderLocked(context)
    }

    private fun loadFolderLocked(context: Context) {
        if (!backgroundSyncOn(context)) return
        val uri = findSharedFile(context) ?: return
        val bytes = readUri(context.contentResolver, uri) ?: return
        val hash = PromptVocabularyFile.sha256Hex(bytes)
        val prefs = Prefs.of(context)
        if (hash == lastHash(prefs)) return
        when (val parsed = PromptVocabularyFile.parseBytes(bytes)) {
            is PromptVocabularyParse.Reject -> {
                Log.w(TAG, "Auto-load skipped: ${parsed.reason}")
            }
            is PromptVocabularyParse.Ok -> {
                PromptVocabularyFile.apply(prefs, PromptVocabularyFile.replace(parsed.payload))
                rememberHash(prefs, bytes)
            }
        }
    }

    private fun writeFolderLocked(context: Context) {
        if (!backgroundSyncOn(context)) return
        val prefs = Prefs.of(context)
        val payload = PromptVocabularyFile.snapshot(prefs) ?: return
        val bytes = PromptVocabularyFile.encodeBytes(payload)
        if (PromptVocabularyFile.sha256Hex(bytes) == lastHash(prefs)) return
        val tree = folderUri(prefs) ?: return
        val uri = findSharedFile(context) ?: createSharedFile(context, tree) ?: return
        val previous = lastHash(prefs)
        // Store the hash first so the observer callback for this write does not reload.
        rememberHash(prefs, bytes)
        if (!writeUri(context.contentResolver, uri, bytes)) {
            prefs.edit {
                if (previous == null) remove(Prefs.PROMPT_VOCAB_FILE_SHA256)
                else putString(Prefs.PROMPT_VOCAB_FILE_SHA256, previous)
            }
        }
    }

    private fun findSharedFile(context: Context): Uri? {
        val tree = folderUri(Prefs.of(context)) ?: return null
        val children = childrenUri(tree) ?: return null
        return try {
            context.contentResolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                ),
                null, null, null,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                if (idIdx < 0 || nameIdx < 0) return@use null
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIdx) ?: continue
                    if (PromptVocabularyFile.skipName(name)) continue
                    if (!PromptVocabularyFile.watchesName(name)) continue
                    return@use DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(idIdx))
                }
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Folder list failed", e)
            null
        }
    }

    private fun createSharedFile(context: Context, tree: Uri): Uri? = try {
        val parent = DocumentsContract.buildDocumentUriUsingTree(
            tree, DocumentsContract.getTreeDocumentId(tree),
        )
        DocumentsContract.createDocument(
            context.contentResolver, parent, PromptVocabularyFile.MIME_TYPE, PromptVocabularyFile.FILE_NAME,
        )
    } catch (e: Exception) {
        Log.w(TAG, "Could not create ${PromptVocabularyFile.FILE_NAME}", e)
        null
    }

    private fun childrenUri(tree: Uri): Uri? = try {
        DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    } catch (_: Exception) {
        null
    }
}
