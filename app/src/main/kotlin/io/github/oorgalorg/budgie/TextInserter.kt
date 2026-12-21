package io.github.oorgalorg.budgie

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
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
 * (null, false) without the hooks. It is read on the insert thread when a capture or insert runs,
 * since that may be well after it was posted, behind an earlier insert to an app that hangs.
 */
internal class TextInserter(
    private val service: AccessibilityService,
    private val typingInput: () -> Pair<String?, Boolean>,
) {

    private val lock = Any()
    /** Guarded by [lock]. */
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var closed = false

    /** Insert thread only. Replaced, and its field freed, by the next capture. */
    private var target: StartTarget<Field> = StartTarget(null, null, false)

    private val clipboard by lazy { service.getSystemService(ClipboardManager::class.java) }

    /** Notes where a dictation starts: the app, the input-focused field and whether it is a password field. */
    @AnyThread
    fun captureTarget() {
        post(::capture)
    }

    /**
     * Inserts [text] and reports the result to [onDone] on the insert thread, exactly once,
     * whatever goes wrong there. Once closed, the insert is refused and reported as
     * [InsertResult.FAILED] at once.
     */
    @AnyThread
    fun insert(text: String, onDone: (InsertResult) -> Unit) {
        val posted = post {
            val result = try {
                insertNow(text)
            } catch (t: Throwable) {
                // insertNow catches everything itself; this only keeps the report certain.
                Log.e(TAG, "Insert failed", t)
                InsertResult.FAILED
            }
            onDone(result)
        }
        if (!posted) onDone(InsertResult.FAILED)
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

    /** Frees the captured field after any queued work, then ends the thread. Later calls do nothing. */
    @AnyThread
    fun close() {
        val running = synchronized(lock) {
            if (closed) return
            closed = true
            handler?.post(guarded(::releaseTarget))
            thread
        }
        running?.quitSafely()
    }

    /** False once closed. */
    private fun post(task: () -> Unit): Boolean {
        val queue = synchronized(lock) {
            if (closed) return false
            handler ?: HandlerThread("Budgie:insert").let { started ->
                started.start()
                thread = started
                Handler(started.looper).also { handler = it }
            }
        }
        return queue.post(guarded(task))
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
     * The password status is stored as soon as the field is found, before any other lookup, so a
     * lookup that fails afterwards can't lose it. Without the hooks (Android 11–12) the typing
     * state isn't used: the focus lookup that feeds it doesn't run while the button is busy, so
     * at a retry it may be stale.
     */
    @WorkerThread
    private fun capture() {
        releaseTarget()
        val (typingApp, typingPassword) = typingInput()
        target = StartTarget(typingApp, null, typingPassword)
        val lookups = Lookups()
        try {
            val field = lookups.focusedField(keep = true)
            // Before any other lookup. A field that was found but couldn't be read still counts.
            val password = typingPassword || lookups.passwordSeen
            target = StartTarget(typingApp, field, password)
            field?.let { logField("Capture", it) }
            if (typingApp == null) target = StartTarget(field?.app ?: lookups.activeWindowPackage(), field, password)
        } catch (t: Throwable) {
            Log.w(TAG, "Capture failed", t)
        } finally {
            lookups.free()
        }
    }

    @WorkerThread
    private fun releaseTarget() {
        target.field?.let { recycleNode(it.node) }
        target = StartTarget(null, null, false)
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
        focused?.let { logField("Focused", it) }
        val app = typingApp ?: focused?.app ?: lookups.activeWindowPackage()
        // A focused field whose password flag was read but which then couldn't be read in full
        // (so [focused] is null) is still a password field.
        val focusedPassword = typingPassword || focused?.password == true || lookups.passwordSeen
        val step = firstStep(start, InsertContext(app, focused, focusedPassword))
        if (step is FirstStep.Stop) return stop(step.result, step.copy, text, lookups)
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
            is FieldChoice.Stop -> stop(choice.result, choice.copy, text, lookups)
            is FieldChoice.Fields -> write(text, choice.fields)
        }
    }

    /** Copies only when no password field was seen in this insert; otherwise the result is PASSWORD. */
    @WorkerThread
    private fun stop(result: InsertResult, copy: Boolean, text: String, lookups: Lookups): InsertResult {
        if (copy && lookups.passwordSeen) return InsertResult.PASSWORD
        if (copy) copy(text)
        return result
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
            ownApp = service.packageName,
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
        val order = writeOrder(field.settable, fieldEmpty = empty, caretKnown = insertion != null)
        if (order.first() != WriteStep.SET_TEXT || insertion == null) {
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
        val clip = ClipData.newPlainText(CLIP_LABEL, text)
        clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
        val manager = clipboard
        if (manager != null) manager.setPrimaryClip(clip) else Log.w(TAG, "No clipboard service")
    }

    private fun logField(label: String, field: Field) {
        Log.i(TAG, "$label field: ${field.shape}")
    }

    /**
     * The nodes one capture or insert fetched, freed together at its end. The active window's
     * root is fetched once, whether the app check or the window walk asks first. A lookup that
     * throws counts as "nothing found", so the steps after it still run.
     */
    private inner class Lookups {
        private val owned = ArrayList<AccessibilityNodeInfo>(4)
        private var activeRoot: AccessibilityNodeInfo? = null
        private var rootFetched = false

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

        @WorkerThread
        fun activeRoot(): AccessibilityNodeInfo? {
            if (!rootFetched) {
                rootFetched = true
                activeRoot = try {
                    service.rootInActiveWindow?.let(::own)
                } catch (e: Exception) {
                    Log.w(TAG, "Active window lookup failed", e)
                    null
                }
            }
            return activeRoot
        }

        @WorkerThread
        fun activeWindowPackage(): String? = activeRoot()?.packageName?.toString()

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
            val root = activeRoot()
            focusIn(root)?.let { fields += it }
            val windows = try {
                service.windows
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
            activeRoot = null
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
