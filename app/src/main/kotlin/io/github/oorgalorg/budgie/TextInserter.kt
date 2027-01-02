package io.github.oorgalorg.budgie

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.PersistableBundle
import android.text.InputType
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.AnyThread
import androidx.annotation.RequiresApi
import androidx.annotation.WorkerThread

private const val TAG = "Budgie"

/** The clipboard label of Budgie's text. */
private const val CLIP_LABEL = "budgie"

/**
 * `ClipDescription.EXTRA_IS_SENSITIVE` became a constant in Android 13; older versions read the
 * same key, so the literal works on every version.
 */
private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

/** The editable field the Android 11–12 focus lookup found, as typing detection reads it. */
internal data class FocusedInput(val app: String?, val inputType: Int, val password: Boolean)

/**
 * Puts a dictation's text into the field where it started (docs/specs/01-text-insertion.md), and
 * runs every accessibility call into another app that this needs. Those calls wait for the target
 * app's UI thread, so they all run on one background thread, `Budgie:insert`: an app that hangs
 * can't freeze the button. The thread starts on first use and stays until [close], so no thread is
 * created per dictation. Capture and insert share it and run in order, so an insert always sees
 * the capture made for its dictation.
 *
 * [typingInput] gives the input-method hooks' (app, password) at the moment it is called, or
 * (null, false) without the hooks. An insert reads it on the insert thread when it runs, since
 * that may be well after it was posted, behind an earlier insert to an app that hangs. A capture
 * gets the caller's snapshot instead: by the time it runs, input may have moved to another field.
 */
internal class TextInserter(
    private val service: AccessibilityService,
    private val typingInput: () -> Pair<String?, Boolean>,
) {

    private val lock = Any()
    /** Guarded by [lock]. */
    private var handler: Handler? = null
    private var closed = false

    /** Written on the insert thread only. Replaced, and its field freed, by the next capture. */
    @Volatile private var target: StartTarget<Field> = StartTarget(null, null, false)

    /**
     * Notes where a dictation starts: the app, the input-focused field and whether it is a password
     * field. [typing] is the hooks' (app, password) taken by the caller when the dictation starts.
     */
    @AnyThread
    fun captureTarget(typing: Pair<String?, Boolean>) {
        post { capture(typing.first, typing.second) }
    }

    /**
     * Inserts [text] and reports the result to [onDone] on the insert thread, exactly once,
     * whatever goes wrong there. Once closed, the insert is refused and reported as
     * [InsertResult.FAILED] at once.
     */
    @AnyThread
    fun insert(text: String, onDone: (InsertResult) -> Unit) {
        if (!post { onDone(insertOrFailed(text)) }) onDone(refused(text))
    }

    /** Closed: no field can be looked up, so the text is only copied, as [InsertResult.FAILED]'s message says. */
    @AnyThread
    private fun refused(text: String): InsertResult {
        if (target.password || typingInput().second) return InsertResult.PASSWORD
        try {
            copySensitiveText(service, text)
        } catch (copyFailure: Throwable) {
            Log.w(TAG, "Copy failed", copyFailure)
        }
        return InsertResult.FAILED
    }

    /** Even an error outside [insertNow]'s own catch (an `OutOfMemoryError`) is reported, once. */
    @WorkerThread
    private fun insertOrFailed(text: String): InsertResult = try {
        insertNow(text)
    } catch (t: Throwable) {
        Log.e(TAG, "Insert failed", t)
        InsertResult.FAILED
    }

    /**
     * Android 11–12: asks for the input-focused field on the insert thread, never the main
     * thread. [onStart] runs when the lookup begins, [onResult] with the editable field found, or
     * null. `TYPE_NULL` is read as plain text here: without the hooks there is no keyboard
     * session to tell a terminal from a field that simply reports no type.
     */
    @AnyThread
    fun lookupFocusedInput(onStart: () -> Unit, onResult: (FocusedInput?) -> Unit) {
        post {
            onStart()
            val found = try {
                focusedInput()
            } catch (e: Exception) {
                Log.w(TAG, "Focus lookup failed", e)
                null
            }
            onResult(found)
        }
    }

    /**
     * Asks on the insert thread for the app in front, for the app list ([AppFilter]). [onStart]
     * runs when the lookup begins, [onResult] with the app's package, or null when no app's window
     * has focus (the notification shade is open, or a new window isn't ready yet).
     */
    @AnyThread
    fun lookupFrontApp(onStart: () -> Unit, onResult: (String?) -> Unit) {
        post {
            onStart()
            val app = try {
                frontApp()
            } catch (e: Exception) {
                Log.w(TAG, "Looking for the app in front failed", e)
                null
            }
            onResult(app)
        }
    }

    /**
     * Asks on the insert thread whether [app], when it is in front, still shows an input-focused
     * text field. [onResult] gets null when that can't be told: another app or none is in front,
     * or the lookup failed.
     */
    @AnyThread
    fun lookupFieldPresence(app: String?, onStart: () -> Unit, onResult: (Boolean?) -> Unit) {
        post {
            onStart()
            val present = try {
                fieldPresence(app)
            } catch (e: Exception) {
                Log.w(TAG, "Looking for the field failed", e)
                null
            }
            onResult(present)
        }
    }

    /**
     * Asks on the insert thread, after any capture, whether the dictation started in a password
     * field or one has focus now. True when that can't be told.
     */
    @AnyThread
    fun inPassword(onResult: (Boolean) -> Unit) {
        val posted = post {
            onResult(try {
                target.password || typingInput().second || focusedInput()?.password == true
            } catch (t: Throwable) {
                Log.w(TAG, "Looking for a password field failed", t)
                true
            })
        }
        if (!posted) onResult(true)
    }

    /** Frees the captured field after any queued work, then ends the thread. Later calls do nothing. */
    @AnyThread
    fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            handler?.post(guarded(::releaseTarget))
            handler?.looper?.quitSafely()
        }
    }

    /**
     * False once closed. Posted under the lock, so nothing can queue after [close]'s release of the
     * captured field.
     */
    private fun post(task: () -> Unit): Boolean = synchronized(lock) {
        if (closed) return false
        val queue = handler ?: HandlerThread("Budgie:insert").run {
            start()
            Handler(looper).also { handler = it }
        }
        queue.post(guarded(task))
    }

    /** An exception escaping a task on this thread would end the process. */
    private fun guarded(task: () -> Unit) = Runnable {
        try {
            task()
        } catch (t: Throwable) {
            Log.e(TAG, "Insert thread task failed", t)
        }
    }

    // --- On the insert thread ---

    /**
     * The package of the application window with focus. The keyboard, the system bars and Budgie's
     * button are windows of other types, so they never count as the app in front.
     */
    @WorkerThread
    private fun frontApp(): String? {
        val root = frontRoot() ?: return null
        return root.packageName?.toString().also { recycleNode(root) }
    }

    /** The content of the application window with focus; the caller recycles it. */
    @WorkerThread
    private fun frontRoot(): AccessibilityNodeInfo? {
        val windows = service.allInteractiveWindows()
        try {
            return windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }?.root
        } finally {
            windows.forEach(::recycleWindow)
        }
    }

    private var lastFieldCheck = ""

    /** Logged only when it changes: a check can run every 300 ms. Never the field's text or the app. */
    @WorkerThread
    private fun logFieldCheck(result: String) {
        if (result == lastFieldCheck) return
        lastFieldCheck = result
        Log.i(TAG, "Field check: $result")
    }

    /** A field kept in the window but hidden or scrolled away counts as gone: nobody can see it. */
    @WorkerThread
    private fun fieldPresence(app: String?): Boolean? {
        val root = frontRoot() ?: return null.also { logFieldCheck("unclear, no app window in front") }
        try {
            if (app == null || root.packageName?.toString() != app) {
                logFieldCheck("unclear, another app in front")
                return null
            }
            val node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: return false.also { logFieldCheck("missing, nothing focused") }
            try {
                val visible = node.isVisibleToUser
                val editable = node.isEditable
                val editText = isEditTextClass(node.className?.toString())
                val present = visible && (editable || editText)
                logFieldCheck("${if (present) "found" else "missing"}, visible=$visible editable=$editable editText=$editText")
                return present
            } finally {
                recycleNode(node)
            }
        } finally {
            recycleNode(root)
        }
    }

    /**
     * [typingApp] and [typingPassword] come from the hooks (Android 13+) when the dictation
     * started; without them they are (null, false). The field's password flag is noted as soon as
     * the field is found ([Lookups.passwordSeen]), so the window lookup after it can't lose it, and
     * a field that was found but couldn't be read in full still counts.
     */
    @WorkerThread
    private fun capture(typingApp: String?, typingPassword: Boolean) {
        releaseTarget()
        val lookups = Lookups()
        // Outside the try: a field found before a later step threw is still kept (and freed later).
        var field: Field? = null
        target = try {
            field = lookups.focusedField(keep = true)
            field?.let { Log.i(TAG, "Capture field: ${it.shape}") }
            val app = typingApp ?: field?.app ?: lookups.activeWindowPackage()
            StartTarget(app, field, typingPassword || lookups.passwordSeen)
        } catch (t: Throwable) {
            Log.w(TAG, "Capture failed", t)
            StartTarget(typingApp ?: field?.app, field, typingPassword || lookups.passwordSeen)
        } finally {
            lookups.free()
        }
    }

    @WorkerThread
    private fun releaseTarget() {
        target.field?.let { recycleNode(it.node) }
        // The password flag stays: an insert refused after close reads it.
        target = StartTarget(null, null, target.password)
    }

    @WorkerThread
    private fun focusedInput(): FocusedInput? {
        val node = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return null
        try {
            if (!node.isEditable) return null
            val type = node.inputType.takeUnless { it == InputType.TYPE_NULL } ?: InputType.TYPE_CLASS_TEXT
            return FocusedInput(node.packageName?.toString(), type, node.isPassword)
        } finally {
            recycleNode(node)
        }
    }

    /** Steps 1–9 of the description. Catches everything, so the result is always reported. */
    @WorkerThread
    private fun insertNow(text: String): InsertResult {
        val start = target
        val lookups = Lookups()
        var typingPassword = false
        val result = try {
            val (typingApp, password) = typingInput()
            typingPassword = password
            decide(text, start, typingApp, typingPassword, lookups)
        } catch (t: Throwable) {
            // Step 9, for anything but a failed lookup, which counts as "nothing found".
            Log.w(TAG, "Insert failed", t)
            if (start.password || typingPassword || lookups.passwordSeen) {
                InsertResult.PASSWORD
            } else {
                try {
                    copy(text)
                } catch (copyFailure: Throwable) {
                    Log.w(TAG, "Copy failed", copyFailure)
                }
                InsertResult.FAILED
            }
        }
        lookups.free()
        Log.i(TAG, "Insert: $result")
        return result
    }

    @WorkerThread
    private fun decide(
        text: String, start: StartTarget<Field>, typingApp: String?, typingPassword: Boolean, lookups: Lookups,
    ): InsertResult {
        // One focused-field lookup, reused by every step after it.
        val focused = lookups.focusedField()
        focused?.let { Log.i(TAG, "Focused field: ${it.shape}") }
        val app = typingApp ?: focused?.app ?: lookups.activeWindowPackage()
        // A focused field whose password flag was read but which then couldn't be read in full
        // (so [focused] is null) is still a password field.
        val focusedPassword = typingPassword || focused?.password == true || lookups.passwordSeen
        val step = firstStep(start, InsertContext(app, focused, focusedPassword))
        if (step is FirstStep.Stop) {
            if (step.copy) copy(text)
            return step.result
        }
        if (step == FirstStep.TryCommit && Build.VERSION.SDK_INT >= 33 &&
            commitViaInputMethod(text, start.app, focusedFound = focused != null)
        ) {
            return InsertResult.COMMITTED
        }
        // The windows are walked only when the lookup above found nothing.
        val candidates = if (focused != null) listOf(focused) else lookups.windowFields()
        Log.i(TAG, "Insert: ${candidates.size} field(s) found")
        // Step 6: also a password field that was dropped because the rest of it couldn't be read,
        // which chooseFields never sees. No lookup comes after this one, so no copy below can
        // follow a password field.
        if (lookups.passwordSeen) return InsertResult.PASSWORD
        return when (val choice = chooseFields(start, candidates.map { it.candidate })) {
            is FieldChoice.Stop -> choice.result.also { if (choice.copy) copy(text) }
            is FieldChoice.Fields -> write(text, choice.fields)
        }
    }

    /**
     * Step 5. One-way: the input connection reports nothing back, so the commit counts as done
     * once the checks pass. It keeps the field's formatting, the caret and undo, and finishes a
     * half-typed word first, which no other way does.
     */
    @RequiresApi(33)
    @WorkerThread
    private fun commitViaInputMethod(text: String, startApp: String?, focusedFound: Boolean): Boolean = try {
        val method = service.inputMethod
        val editor = method?.takeIf { it.currentInputStarted }?.currentInputEditorInfo
        val connection = method?.currentInputConnection
        val allowed = editor != null && connection != null && mayCommit(
            sdkInt = Build.VERSION.SDK_INT,
            editorApp = editor.packageName,
            startApp = startApp,
            acceptsText = InputTypes.acceptsText(editor.inputType),
            editorPassword = InputTypes.isPassword(editor.inputType),
            focusedFound = focusedFound,
        )
        Log.i(
            TAG,
            "Keyboard commit: editor=${editor?.packageName} inputType=0x${Integer.toHexString(editor?.inputType ?: 0)} " +
                "allowed=$allowed",
        )
        if (allowed) connection.commitText(text, 1, null)
        allowed
    } catch (e: Exception) {
        Log.w(TAG, "Keyboard commit failed", e)
        false
    }

    /**
     * Steps 7 and 8. Set-text is tried on every field that allows it before anything touches the
     * clipboard; a write that was accepted but doesn't read back ends the insert, since a paste
     * could put the text in twice.
     */
    @WorkerThread
    private fun write(text: String, fields: List<Field>): InsertResult {
        for (field in fields) {
            when (setText(field, text)) {
                SetText.CONFIRMED -> return InsertResult.SET_TEXT
                SetText.UNCONFIRMED -> {
                    copy(text)
                    return InsertResult.UNCONFIRMED
                }
                SetText.SKIPPED -> Unit
            }
        }
        copy(text)
        for (field in fields) {
            if (paste(field)) return InsertResult.PASTED
        }
        return InsertResult.FAILED
    }

    private enum class SetText { CONFIRMED, UNCONFIRMED, SKIPPED }

    /** The dictation at the caret (or in place of the placeholder), the caret after it, then a read-back. */
    @WorkerThread
    private fun setText(field: Field, text: String): SetText {
        val node = field.node
        val before = node.text?.toString()
        val hint = node.hintText?.toString()
        val showingHint = node.isShowingHintText
        val empty = isPlaceholderOrEmpty(before, hint, showingHint)
        val insertion = insertAtCaret(before, hint, showingHint, node.textSelectionStart, node.textSelectionEnd, text)
        if (!maySetText(field.settable, fieldEmpty = empty, caretKnown = insertion != null) || insertion == null) {
            Log.i(TAG, "Set text skipped (settable=${field.settable} empty=$empty caretKnown=${insertion != null}): ${field.shape}")
            return SetText.SKIPPED
        }

        val textArgs = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, insertion.text)
        }
        val accepted = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, textArgs)
        if (!accepted) {
            Log.i(TAG, "Set text refused: ${field.shape}")
            return SetText.SKIPPED
        }
        // From here the field may hold the text: anything that fails is UNCONFIRMED, never a paste.
        val matched = try {
            val caretArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, insertion.caret)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, insertion.caret)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, caretArgs)
            val after = if (node.refresh()) node.text?.toString() else null
            setTextConfirmed(before, after, text, empty)
        } catch (e: Exception) {
            Log.w(TAG, "Set text read-back failed", e)
            false
        }
        Log.i(TAG, "Set text accepted, read-back ${if (matched) "matched" else "did not match"}: ${field.shape}")
        return if (matched) SetText.CONFIRMED else SetText.UNCONFIRMED
    }

    /** The standard paste first; a custom "Paste" action only if that failed. */
    @WorkerThread
    private fun paste(field: Field): Boolean {
        val standard = field.node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        Log.i(TAG, "Paste (standard) ${if (standard) "accepted" else "refused"}: ${field.shape}")
        if (standard) return true
        val custom = field.customPaste ?: return false
        val accepted = field.node.performAction(custom.id)
        Log.i(TAG, "Paste (custom \"${custom.label}\", id ${custom.id}) ${if (accepted) "accepted" else "refused"}: ${field.shape}")
        return accepted
    }

    /** Marked sensitive, so Android hides the text in its clipboard preview. */
    @WorkerThread
    private fun copy(text: String) {
        copySensitiveText(service, text)
    }

    /**
     * The nodes one capture or insert fetched, freed together at its end. The active window's
     * root is fetched once, whether the app check or the window walk asks first. A lookup that
     * throws counts as "nothing found", so the steps after it still run.
     */
    private inner class Lookups {
        private val owned = ArrayList<AccessibilityNodeInfo>(4)

        /** A password field was among the fields this lookup set found. */
        var passwordSeen = false
            private set

        private fun own(node: AccessibilityNodeInfo) = node.also { owned += it }

        /** The node becomes a [Field]; [keep] leaves it to the caller to free (the captured field). */
        private fun field(node: AccessibilityNodeInfo, keep: Boolean = false): Field? {
            if (!keep) own(node)
            return try {
                // First, so reading the rest of the field can't lose it.
                if (isPasswordNode(node)) passwordSeen = true
                Field(node)
            } catch (e: Exception) {
                Log.w(TAG, "Reading a field failed", e)
                if (keep) recycleNode(node)
                null
            }
        }

        /** Fetched on first use. */
        private val activeRoot: AccessibilityNodeInfo? by lazy(LazyThreadSafetyMode.NONE) {
            try {
                service.rootInActiveWindow?.let(::own)
            } catch (e: Exception) {
                Log.w(TAG, "Active window lookup failed", e)
                null
            }
        }

        @WorkerThread
        fun activeWindowPackage(): String? = activeRoot?.packageName?.toString()

        /** One lookup across all windows (flagRetrieveInteractiveWindows). */
        @WorkerThread
        fun focusedField(keep: Boolean = false): Field? {
            val node = try {
                service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            } catch (e: Exception) {
                Log.w(TAG, "Focused field lookup failed", e)
                null
            } ?: return null
            return field(node, keep)
        }

        /**
         * The input-focused field of the active window and of each focused window. Only those: any
         * other field could be an unrelated one, such as a search bar. A window whose lookup throws
         * is skipped.
         */
        @WorkerThread
        fun windowFields(): List<Field> {
            val fields = ArrayList<Field>(2)
            val root = activeRoot
            focusIn(root)?.let { fields += it }
            val windows = try {
                service.allInteractiveWindows()
            } catch (e: Exception) {
                Log.w(TAG, "Window list failed", e)
                emptyList()
            }
            for (window in windows) {
                try {
                    // The active window was asked already.
                    if (window.isFocused && (root == null || window.id != root.windowId)) {
                        focusIn(window.root?.let(::own))?.let { fields += it }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Window lookup failed", e)
                } finally {
                    recycleWindow(window)
                }
            }
            return fields
        }

        private fun focusIn(root: AccessibilityNodeInfo?): Field? {
            root ?: return null
            val node = try {
                root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            } catch (e: Exception) {
                Log.w(TAG, "Window focus lookup failed", e)
                null
            } ?: return null
            return field(node)
        }

        /** Never throws: the result must still be reported. */
        fun free() {
            for (node in owned) {
                try {
                    recycleNode(node)
                } catch (t: Throwable) {
                    Log.w(TAG, "Freeing a node failed", t)
                }
            }
            owned.clear()
        }
    }

    /** A custom action that pastes. */
    private class CustomPaste(val id: Int, val label: String)

    /**
     * A field with what the insert needs read once. Equal when the nodes are: the same view in the
     * same window.
     */
    private class Field(val node: AccessibilityNodeInfo) {
        val app: String? = node.packageName?.toString()
        val className: String? = node.className?.toString()
        val editable: Boolean = node.isEditable
        val password: Boolean = isPasswordNode(node)
        /** Set-text can run on it. */
        val settable: Boolean = editable || isEditTextClass(className)
        val customPaste: CustomPaste?
        val takesText: Boolean
        /** Only the field's shape, for the log: never its text, which belongs to another app. */
        val shape: String

        init {
            val actions = node.actionList
            customPaste = actions.firstOrNull {
                it.id != AccessibilityNodeInfo.ACTION_PASTE && isPasteLabel(it.label?.toString())
            }?.let { CustomPaste(it.id, it.label.toString()) }
            val standardPaste = actions.any { it.id == AccessibilityNodeInfo.ACTION_PASTE }
            takesText = settable || isTerminalClass(className) || standardPaste || customPaste != null
            shape = "package=$app class=$className focused=${node.isFocused} editable=$editable " +
                "password=$password textLength=${node.text?.length ?: 0} " +
                "actions=${actions.mapNotNull { it.label?.toString() }}"
        }

        val candidate: Candidate<Field> get() = Candidate(this, app, password, takesText, editable)

        override fun equals(other: Any?): Boolean = other is Field && other.node == node
        override fun hashCode(): Int = node.hashCode()
    }
}

/**
 * Put [text] on the clipboard with the label "budgie", marked sensitive.
 * Keyboard voice typing and the floating button share this copy.
 */
internal fun copySensitiveText(context: Context, text: String) {
    val clip = ClipData.newPlainText(CLIP_LABEL, text)
    clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
    val manager = context.getSystemService(ClipboardManager::class.java)
    if (manager != null) manager.setPrimaryClip(clip) else Log.w(TAG, "No clipboard service")
}

/** The field's accessibility password flag, or a password input type: some apps set only one. */
private fun isPasswordNode(node: AccessibilityNodeInfo): Boolean =
    node.isPassword || InputTypes.isPassword(node.inputType)

/** Before Android 13 nodes come from a pool and must be given back once no longer used. */
private fun recycleNode(node: AccessibilityNodeInfo) {
    if (Build.VERSION.SDK_INT < 33) {
        @Suppress("DEPRECATION")
        node.recycle()
    }
}

private fun recycleWindow(window: AccessibilityWindowInfo) {
    if (Build.VERSION.SDK_INT < 33) {
        @Suppress("DEPRECATION")
        window.recycle()
    }
}
