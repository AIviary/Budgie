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
 */
internal class TextInserter(private val service: AccessibilityService) {

    private val lock = Any()
    /** Guarded by [lock]. */
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var closed = false

    /** Insert thread only. Replaced, and its field freed, by the next capture. */
    private var target: StartTarget<Field> = StartTarget(null, null, false)

    private val clipboard by lazy { service.getSystemService(ClipboardManager::class.java) }

    /**
     * Notes where a dictation starts. [typingApp] and [typingPassword] come from the input-method
     * hooks at the tap (null and false without them); the field, and the app when the hooks don't
     * know it, are asked on the insert thread.
     */
    @AnyThread
    fun captureTarget(typingApp: String?, typingPassword: Boolean) {
        post { capture(typingApp, typingPassword) }
    }

    /**
     * Inserts [text] and reports the result to [onDone] on the insert thread. [typingApp] and
     * [typingPassword] are the hooks' state at delivery, as for [captureTarget]. Once closed, the
     * insert is refused and reported as [InsertResult.FAILED] at once.
     */
    @AnyThread
    fun insert(text: String, typingApp: String?, typingPassword: Boolean, onDone: (InsertResult) -> Unit) {
        val posted = post {
            val result = insertNow(text, typingApp, typingPassword)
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

    @WorkerThread
    private fun capture(typingApp: String?, typingPassword: Boolean) {
        // Replaced before the lookups, so a lookup that throws leaves no field of the last dictation.
        releaseTarget()
        target = StartTarget(typingApp, null, typingPassword)
        val lookups = Lookups()
        var field: Field? = null
        try {
            field = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let(::Field)
            field?.let { logField("Capture", it) }
            target = StartTarget(
                app = typingApp ?: field?.app ?: lookups.activeWindowPackage(),
                field = field,
                password = typingPassword || field?.password == true,
            )
        } catch (e: Exception) {
            Log.w(TAG, "Capture failed", e)
            // Not kept: the target above still has no field.
            field?.let { recycleNode(it.node) }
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

    /** Steps 1–9 of the description. One focused-field lookup, reused by every step after it. */
    @WorkerThread
    private fun insertNow(text: String, typingApp: String?, typingPassword: Boolean): InsertResult {
        val start = target
        val lookups = Lookups()
        val result = try {
            decide(text, start, typingApp, typingPassword, lookups)
        } catch (e: Exception) {
            Log.w(TAG, "Insert failed", e)
            // Step 9: text near a password field is never copied.
            if (start.password || typingPassword || lookups.passwordSeen) {
                InsertResult.PASSWORD
            } else {
                try {
                    copy(text)
                } catch (copyFailure: Exception) {
                    Log.w(TAG, "Copy failed", copyFailure)
                }
                InsertResult.FAILED
            }
        } finally {
            lookups.free()
        }
        Log.i(TAG, "Insert: $result")
        return result
    }

    @WorkerThread
    private fun decide(
        text: String, start: StartTarget<Field>, typingApp: String?, typingPassword: Boolean, lookups: Lookups,
    ): InsertResult {
        val focused = lookups.focusedField()
        focused?.let { logField("Insert", it) }
        val app = typingApp ?: focused?.app ?: lookups.activeWindowPackage()
        val step = firstStep(start, InsertContext(app, focused, typingPassword || focused?.password == true))
        if (step is FirstStep.Stop) return stop(step.result, step.copy, text)
        if (step == FirstStep.TryCommit && Build.VERSION.SDK_INT >= 33 &&
            commitViaInputMethod(text, start.app, focusedFound = focused != null)
        ) {
            return InsertResult.COMMITTED
        }
        // The field found above is the only one when there is one; the windows are walked only without it.
        val candidates = if (focused != null) listOf(focused) else lookups.windowFields()
        return when (val choice = chooseFields(start, candidates.map { it.candidate })) {
            is FieldChoice.Stop -> stop(choice.result, choice.copy, text)
            is FieldChoice.Fields -> write(text, choice.fields)
        }
    }

    @WorkerThread
    private fun stop(result: InsertResult, copy: Boolean, text: String): InsertResult {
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
        if (editor == null || connection == null) {
            false
        } else if (!mayCommit(
                sdkInt = Build.VERSION.SDK_INT,
                editorApp = editor.packageName,
                ownApp = service.packageName,
                startApp = startApp,
                acceptsText = InputTypes.acceptsText(editor.inputType),
                editorPassword = InputTypes.isPassword(editor.inputType),
                focusedFound = focusedFound,
            )
        ) {
            false
        } else {
            connection.commitText(text, 1, null)
            true
        }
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
        if (order.first() != WriteStep.SET_TEXT || insertion == null) return SetText.SKIPPED

        val textArgs = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, insertion.text)
        }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, textArgs)) return SetText.SKIPPED
        val caretArgs = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, insertion.caret)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, insertion.caret)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, caretArgs)
        if (!node.refresh()) return SetText.UNCONFIRMED
        val after = node.text?.toString().orEmpty()
        // A field that already held the same text would read back the same whether or not it took the write.
        val confirmed = after.contains(text) && (empty || after != before)
        return if (confirmed) SetText.CONFIRMED else SetText.UNCONFIRMED
    }

    /** The standard paste first; a custom "Paste" action only if that failed. */
    @WorkerThread
    private fun paste(field: Field): Boolean {
        if (field.node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) return true
        val custom = field.customPasteAction ?: return false
        return field.node.performAction(custom)
    }

    /** Marked sensitive, so Android hides the text in its clipboard preview. */
    @WorkerThread
    private fun copy(text: String) {
        val clip = ClipData.newPlainText(CLIP_LABEL, text)
        clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
        val manager = clipboard
        if (manager != null) manager.setPrimaryClip(clip) else Log.w(TAG, "No clipboard service")
    }

    /** Only the field's shape: never its text, which belongs to another app. */
    private fun logField(label: String, field: Field) {
        val node = field.node
        Log.d(
            TAG,
            "$label field: package=${field.app} class=${field.className} focused=${node.isFocused} " +
                "editable=${field.editable} password=${field.password} textLength=${node.text?.length ?: 0} " +
                "actions=${field.actionLabels}",
        )
    }

    /**
     * The nodes one capture or insert fetched, freed together at its end. The active window's
     * root is fetched once, whether the app check or the window walk asks first.
     */
    private inner class Lookups {
        private val owned = ArrayList<AccessibilityNodeInfo>(4)
        private var activeRoot: AccessibilityNodeInfo? = null
        private var rootFetched = false

        /** A password field was among the fields this insert looked at. */
        var passwordSeen = false
            private set

        private fun own(node: AccessibilityNodeInfo) = node.also { owned += it }

        private fun field(node: AccessibilityNodeInfo) = Field(own(node)).also { if (it.password) passwordSeen = true }

        @WorkerThread
        fun activeRoot(): AccessibilityNodeInfo? {
            if (!rootFetched) {
                rootFetched = true
                activeRoot = service.rootInActiveWindow?.let(::own)
            }
            return activeRoot
        }

        @WorkerThread
        fun activeWindowPackage(): String? = activeRoot()?.packageName?.toString()

        /** One lookup across all windows (flagRetrieveInteractiveWindows). */
        @WorkerThread
        fun focusedField(): Field? = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let(::field)

        /**
         * The input-focused field of the active window and of each focused window. Only those: any
         * other field could be an unrelated one, such as a search bar.
         */
        @WorkerThread
        fun windowFields(): List<Field> {
            val fields = ArrayList<Field>(2)
            val root = activeRoot()
            root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { fields += field(it) }
            for (window in service.windows) {
                try {
                    // The active window was asked already.
                    if (window.isFocused && (root == null || window.id != root.windowId)) {
                        window.root?.let(::own)?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { fields += field(it) }
                    }
                } finally {
                    recycleWindow(window)
                }
            }
            return fields
        }

        fun free() {
            owned.forEach(::recycleNode)
            owned.clear()
            activeRoot = null
        }
    }

    /**
     * A field with what the insert needs read once. Equal when the nodes are: the same view in the
     * same window.
     */
    private class Field(val node: AccessibilityNodeInfo) {
        val app: String? = node.packageName?.toString()
        val className: String? = node.className?.toString()
        val editable: Boolean = node.isEditable
        val password: Boolean = node.isPassword || InputTypes.isPassword(node.inputType)
        /** Set-text can run on it. */
        val settable: Boolean = editable || isEditTextClass(className)
        val customPasteAction: Int?
        val actionLabels: List<String>
        val takesText: Boolean

        init {
            val actions = node.actionList
            customPasteAction = actions.firstOrNull {
                it.id != AccessibilityNodeInfo.ACTION_PASTE && isPasteLabel(it.label?.toString())
            }?.id
            actionLabels = actions.mapNotNull { it.label?.toString() }
            val standardPaste = actions.any { it.id == AccessibilityNodeInfo.ACTION_PASTE }
            takesText = settable || isTerminalClass(className) || standardPaste || customPasteAction != null
        }

        val candidate: Candidate<Field> get() = Candidate(this, app, password, takesText, editable)

        override fun equals(other: Any?): Boolean = other is Field && other.node == node
        override fun hashCode(): Int = node.hashCode()
    }
}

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
