package io.github.oorgalorg.budgie

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.core.view.doOnNextLayout
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import io.github.oorgalorg.budgie.Prefs.geminiThinkingLevel
import com.google.android.material.R as MR
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/**
 * Base for the settings screens, built in code like the rest of the UI. A screen calls
 * [setScreen] in onCreate; rows that show a current value register an updater with [onRefresh],
 * and all of them run in [refresh] (on resume and after every change).
 *
 * The look is Material 3 Expressive: a large title that shrinks as the page scrolls, and rows
 * drawn as rounded cards. Consecutive visible rows form one group (rounder outer corners, small
 * gaps); a header, a note or any other view between them starts a new group. Groups are worked
 * out after every layout pass, so rows that are added, shown or hidden later regroup by themselves.
 */
abstract class SettingsScreen : AppCompatActivity() {

    private val refreshers = mutableListOf<() -> Unit>()
    private var page: LinearLayout? = null
    private var pageScroll: NestedScrollView? = null
    private var titleExpanded = true
    private var groups: List<View?> = emptyList()
    private var observedRoot: View? = null
    private var layoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null
    private var focusChangeListener: ViewTreeObserver.OnGlobalFocusChangeListener? = null

    /** The main screen is the app's root and has no back arrow. */
    protected open val showsBackArrow = true

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
    }

    override fun onDestroy() {
        detachTreeListeners()
        // A dialog still open when its screen goes away would leak its window.
        openDialogs.forEach { it.dialog.dismiss() }
        openDialogs.clear()
        super.onDestroy()
    }

    // --- Dialogs ---

    /** A dialog shown by [showDialog]; with a [tag] it comes back after the screen is recreated. */
    private class OpenDialog(val dialog: AlertDialog, val tag: String?, val args: Bundle?, val drafts: List<TextView>)
    private val openDialogs = mutableListOf<OpenDialog>()

    /**
     * Show [dialog]; every dialog of a settings screen goes through here. Android destroys the
     * screen and builds it again on a rotation, a dark mode switch or a resize, and a dialog does
     * not survive that by itself: left open it leaks its window, and what was typed is lost. So:
     *
     * - Every dialog is dismissed in onDestroy.
     * - A dialog with a [tag] is also written to the saved instance state while it is open: the
     *   tag, its [args] (what it edits, e.g. a list index) and the text of its [drafts]. The new
     *   screen passes tag and args to [reopenDialog], which shows the dialog the usual way, and
     *   the saved texts are then put back into the new dialog's [drafts], in the same order.
     *
     * A dialog without a tag is only dismissed, which is enough for a choice or a confirmation.
     * The API key dialog has to stay without one: a typed key must not end up in saved state.
     */
    protected fun showDialog(
        dialog: AlertDialog, tag: String? = null, args: Bundle? = null, vararg drafts: TextView,
    ): AlertDialog {
        // E.g. a model list that arrives late: a finished screen can't show a dialog.
        if (isFinishing || isDestroyed) return dialog
        openDialogs.removeAll { !it.dialog.isShowing }
        openDialogs += OpenDialog(dialog, tag, args, drafts.toList())
        dialog.show()
        return dialog
    }

    /**
     * Show the dialog that was saved as [tag] with [args] again, through [showDialog] with the same
     * tag. A screen with tagged dialogs overrides this and calls super for the tags it doesn't know.
     */
    protected open fun reopenDialog(tag: String, args: Bundle) {
        if (tag != DIALOG_MODEL) return
        val task = CloudTask.entries.firstOrNull { it.name == args.getString("task") } ?: return
        pickModel(task, args.getString("title").orEmpty())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val open = openDialogs.lastOrNull { it.tag != null && it.dialog.isShowing } ?: return
        val texts = open.drafts.map { it.text.toString() }
        // Saved state has a size limit (about 1 MB for the whole app); a huge draft is given up.
        if (texts.sumOf { it.length } > MAX_DRAFT_CHARS) return
        outState.putString(STATE_DIALOG, open.tag)
        outState.putBundle(STATE_DIALOG_ARGS, open.args)
        outState.putStringArrayList(STATE_DIALOG_DRAFTS, ArrayList(texts))
    }

    /** After onCreate has built the screen: bring back the dialog that was open, with its drafts. */
    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        val tag = savedInstanceState?.getString(STATE_DIALOG) ?: return
        val shownBefore = openDialogs.size
        reopenDialog(tag, savedInstanceState.getBundle(STATE_DIALOG_ARGS) ?: Bundle.EMPTY)
        // Nothing was shown if what the dialog edited is gone.
        val reopened = openDialogs.getOrNull(shownBefore)?.takeIf { it.tag == tag } ?: return
        val texts = savedInstanceState.getStringArrayList(STATE_DIALOG_DRAFTS).orEmpty()
        for ((field, text) in reopened.drafts.zip(texts)) {
            // Unchanged text is left alone, so the field's text watchers don't see an edit.
            if (field.text.toString() == text) continue
            field.text = text
            (field as? EditText)?.setSelection(field.length())
        }
    }

    private fun detachTreeListeners() {
        val observer = observedRoot?.viewTreeObserver?.takeIf { it.isAlive }
            ?: window?.decorView?.viewTreeObserver?.takeIf { it.isAlive }
        if (observer != null) {
            layoutListener?.let { observer.removeOnGlobalLayoutListener(it) }
            focusChangeListener?.let { observer.removeOnGlobalFocusChangeListener(it) }
        }
        observedRoot = null
        layoutListener = null
        focusChangeListener = null
    }

    /**
     * Build the screen. Calling it again (the setup assistant does, once per step) replaces it.
     * A [bottomBar] stays at the bottom, outside the scrolling page. With [keepPosition] the new
     * screen opens scrolled where the old one was, for a page rebuilt after a choice on it.
     */
    protected fun setScreen(
        title: String, bottomBar: View? = null, keepPosition: Boolean = false, content: LinearLayout.() -> Unit,
    ) {
        detachTreeListeners()
        refreshers.clear()
        val keptScroll = if (keepPosition) pageScroll?.scrollY ?: 0 else 0
        val keptExpanded = !keepPosition || titleExpanded
        val surface = attrColor(MR.attr.colorSurfaceContainer)

        val root = vertical(0, 0).apply { setPadding(0, dp(4), 0, dp(32)) }
        root.content()
        page = root
        groups = emptyList()
        // After a layout pass, not before every draw: adding, removing, showing or hiding (GONE) a
        // row asks for a layout, while scrolling and ripples only draw. The listener runs before
        // the frame is drawn, so new shapes show at once.
        val onLayout = ViewTreeObserver.OnGlobalLayoutListener { regroup() }
        observedRoot = root
        layoutListener = onLayout
        root.viewTreeObserver.addOnGlobalLayoutListener(onLayout)

        val scroll = NestedScrollView(this).apply {
            clipToPadding = false
            addView(root)
            layoutParams = CoordinatorLayout.LayoutParams(LP_MATCH, LP_MATCH).apply {
                behavior = AppBarLayout.ScrollingViewBehavior()
            }
        }
        val toolbar = MaterialToolbar(this).apply {
            if (showsBackArrow) {
                setNavigationIcon(R.drawable.ic_sym_arrow_back)
                navigationContentDescription = "Back"
                setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
            }
            layoutParams = CollapsingToolbarLayout.LayoutParams(LP_MATCH, attrSize(androidx.appcompat.R.attr.actionBarSize)).apply {
                collapseMode = CollapsingToolbarLayout.LayoutParams.COLLAPSE_MODE_PIN
            }
        }
        val collapsing = CollapsingToolbarLayout(this, null, MR.attr.collapsingToolbarLayoutLargeStyle).apply {
            this.title = title
            setContentScrimColor(surface)
            setStatusBarScrimColor(surface)
            addView(toolbar)
            layoutParams = AppBarLayout.LayoutParams(LP_MATCH, attrSize(MR.attr.collapsingToolbarLayoutLargeSize)).apply {
                scrollFlags = AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or
                    AppBarLayout.LayoutParams.SCROLL_FLAG_EXIT_UNTIL_COLLAPSED or
                    AppBarLayout.LayoutParams.SCROLL_FLAG_SNAP
            }
        }
        val appBar = AppBarLayout(this).apply {
            setBackgroundColor(surface)
            addView(collapsing)
            layoutParams = CoordinatorLayout.LayoutParams(LP_MATCH, LP_WRAP)
            setExpanded(keptExpanded, false)
            titleExpanded = keptExpanded
            addOnOffsetChangedListener { bar, offset -> titleExpanded = -offset < bar.totalScrollRange }
        }
        pageScroll = scroll
        if (keptScroll > 0) scroll.doOnLayout { scroll.scrollTo(0, keptScroll) }
        val coordinator = CoordinatorLayout(this).apply {
            addView(appBar)
            addView(scroll)
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, 0, 1f)
        }
        val frame = vertical(0, 0).apply {
            setBackgroundColor(surface)
            addView(coordinator)
            if (bottomBar != null) addView(bottomBar, LinearLayout.LayoutParams(LP_MATCH, LP_WRAP))
        }

        // targetSdk 35+ draws edge-to-edge: the title bar takes the status bar's height, and the
        // page (or the bottom bar) ends above the navigation bar and the keyboard.
        val barPadding = bottomBar?.paddingBottom ?: 0
        var keyboardOpen = false
        ViewCompat.setOnApplyWindowInsetsListener(frame) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            val bottom = maxOf(bars.bottom, ime)
            if (ime > 0 && !keyboardOpen) scroll.doOnNextLayout { revealFocusedField(appBar, scroll) }
            keyboardOpen = ime > 0
            v.setPadding(bars.left, 0, bars.right, 0)
            appBar.setPadding(0, bars.top, 0, 0)
            if (bottomBar != null) {
                bottomBar.setPadding(bottomBar.paddingLeft, bottomBar.paddingTop, bottomBar.paddingRight, barPadding + bottom)
            } else {
                scroll.setPadding(0, 0, 0, bottom)
            }
            WindowInsetsCompat.CONSUMED
        }
        // Move the focused field above the keyboard when focus changes.
        val onFocus = ViewTreeObserver.OnGlobalFocusChangeListener { _, _ ->
            if (keyboardOpen) scroll.post { revealFocusedField(appBar, scroll) }
        }
        focusChangeListener = onFocus
        root.viewTreeObserver.addOnGlobalFocusChangeListener(onFocus)
        setContentView(frame)
    }

    /**
     * Scroll the focused text field (with its label) above the keyboard. The large title bar
     * collapses first: while expanded it pushes the bottom of the page off screen, so the page
     * itself would think the field is visible.
     */
    private fun revealFocusedField(appBar: AppBarLayout, scroll: NestedScrollView) {
        val focused = scroll.findFocus() as? EditText ?: return
        appBar.setExpanded(false, true)
        val target = (focused.parentOfType<TextInputLayout>() ?: focused)
        val rect = Rect(0, 0, target.width, target.height)
        scroll.offsetDescendantRectToMyCoords(target, rect)
        val margin = dp(16)
        // While the title bar is (still) expanded, the page reaches below the screen: count only
        // what is on screen, so the field ends up visible however far the bar has collapsed.
        val visible = minOf(scroll.height, (scroll.parent as View).height - scroll.top) - scroll.paddingBottom
        val y = when {
            rect.bottom + margin > scroll.scrollY + visible -> rect.bottom + margin - visible
            rect.top - margin < scroll.scrollY -> rect.top - margin
            else -> return
        }
        scroll.smoothScrollTo(0, y.coerceAtLeast(0))
    }

    private inline fun <reified T : View> View.parentOfType(): T? {
        var p = parent
        while (p is View) { if (p is T) return p; p = p.parent }
        return null
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    /** Re-read prefs into every row. Subclasses add their own updates and call super. */
    open fun refresh() = refreshers.forEach { it() }

    protected fun onRefresh(update: () -> Unit) { refreshers += update }

    // --- Rows ---

    /** A settings row; [regroup] gives it its card shape. */
    private class Row(context: Context) : LinearLayout(context)

    protected fun settingsRow(
        title: String, subtitle: String, widget: View? = null, icon: Int? = null, onClick: (() -> Unit)? = null,
    ): LinearLayout {
        val row = Row(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                setMargins(dp(16), dp(1), dp(16), dp(1))
            }
            isClickable = onClick != null
            isFocusable = onClick != null
            if (onClick != null) setOnClickListener { onClick() }
        }

        if (icon != null) {
            row.addView(ImageView(this).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(attrColor(androidx.appcompat.R.attr.colorPrimary))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(16) })
        }

        val textContainer = vertical(0).apply {
            tag = "text"
            layoutParams = LinearLayout.LayoutParams(0, LP_WRAP, 1f)
        }

        textContainer.addView(TextView(this).apply {
            text = title
            setTextAppearance(MR.style.TextAppearance_Material3_BodyLarge)
            setTextColor(attrColor(MR.attr.colorOnSurface))
        })

        textContainer.addView(TextView(this).apply {
            tag = "subtitle"
            text = subtitle
            setTextAppearance(MR.style.TextAppearance_Material3_BodyMedium)
            setTextColor(attrColor(MR.attr.colorOnSurfaceVariant))
            setPadding(0, dp(2), 0, 0)
            visibility = if (subtitle.isEmpty()) View.GONE else View.VISIBLE
        })

        row.addView(textContainer)
        if (widget != null) {
            row.addView(widget, LinearLayout.LayoutParams(LP_WRAP, LP_WRAP).apply { marginStart = dp(12) })
        }

        return row
    }

    protected fun LinearLayout.subtitle(): TextView = findViewWithTag("subtitle")

    /** The column with a row's title and subtitle, for adding a progress bar under them. */
    protected fun LinearLayout.textColumn(): LinearLayout = findViewWithTag("text")

    /**
     * A switch for the boolean pref [key]. [read] is its accessor in [Prefs] (`{ haptics() }`), so
     * the default lives in one place and the switch can't show another one than the service uses. [onChange] runs after the pref is written.
     */
    protected fun switchRow(
        title: String, subtitle: String, key: String, read: SharedPreferences.() -> Boolean, icon: Int? = null,
        onChange: (Boolean) -> Unit = {},
    ): LinearLayout = toggleRow(title, subtitle, icon, get = { prefs().read() }) {
        prefs().edit { putBoolean(key, it) }
        onChange(it)
    }

    /** A switch row for a value that isn't stored as a plain boolean pref. */
    protected fun toggleRow(
        title: String, subtitle: String, icon: Int? = null, get: () -> Boolean, set: (Boolean) -> Unit,
    ): LinearLayout {
        val switch = MaterialSwitch(this).apply {
            isClickable = false
            isFocusable = false
        }
        val row = settingsRow(title, subtitle, switch, icon) {
            set(!get())
            refresh()
        }
        onRefresh { switch.isChecked = get() }
        return row
    }

    /**
     * A row whose subtitle shows the current choice; tapping it offers [options] (pref value to
     * label). A current value that isn't among them shows [unset] and leaves nothing checked.
     */
    protected fun <T> choiceRow(
        title: String, options: List<Pair<T, String>>, icon: Int? = null, current: () -> T, unset: String = "",
        onPick: (T) -> Unit,
    ): LinearLayout {
        val row = settingsRow(title, "", icon = icon) {
            val value = current()
            val index = options.indexOfFirst { it.first == value }
            showDialog(MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setSingleChoiceItems(options.map { it.second }.toTypedArray(), index) { dialog, which ->
                    onPick(options[which].first)
                    dialog.dismiss()
                    refresh()
                }
                .setNegativeButton("Cancel", null)
                .create())
        }
        val sub = row.subtitle()
        onRefresh {
            val value = current()
            sub.text = options.firstOrNull { it.first == value }?.second ?: unset
            sub.visibility = View.VISIBLE
        }
        return row
    }

    /**
     * A row that picks the provider of [task] and stores it in that task's provider pref. A stored
     * provider the task doesn't know (one restored from a newer version) shows "Not set".
     */
    protected fun providerRow(task: CloudTask, title: String) =
        choiceRow<CloudProvider?>(
            title,
            task.providers.map { it to it.label },
            R.drawable.ic_sym_dns,
            current = { prefs().cloudTarget(task).provider },
            unset = NOT_SET,
            onPick = { picked ->
                val value = picked?.prefValue ?: return@choiceRow
                forgettingStaleThinkingLevel(task) { prefs().edit { putString(task.providerPref, value) } }
            },
        )

    /**
     * Run [change], then forget a picked Gemini thinking level if the cleanup provider or model
     * changed: a level picked for one model would otherwise carry over to another.
     */
    protected fun forgettingStaleThinkingLevel(task: CloudTask, change: () -> Unit) {
        val before = if (task == CloudTask.POST_PROCESSING) prefs().postProcessingTarget() else null
        change()
        if (before == null) return
        val after = prefs().postProcessingTarget()
        if (after.provider != before.provider || after.model != before.model) {
            prefs().edit { remove(Prefs.GEMINI_THINKING_LEVEL) }
        }
    }

    /** A row whose subtitle is the current model of [task]; a tap opens [pickModel]. */
    protected fun modelRow(task: CloudTask, title: String) =
        settingsRow(title, "", icon = R.drawable.ic_sym_memory) { pickModel(task, title) }.also { row ->
            val sub = row.subtitle()
            onRefresh {
                val target = prefs().cloudTarget(task)
                sub.visibility = View.VISIBLE
                sub.text = if (target.provider == null) NOT_SET else target.model
            }
        }

    /**
     * Gemini thinking level. The row shows only when Gemini is the cleanup and
     * translation provider and the selected model lists thinking levels. The dialog
     * offers only the levels that model accepts.
     */
    protected fun geminiThinkingRow(): LinearLayout {
        val title = "Gemini thinking"
        val row = settingsRow(title, "", icon = R.drawable.ic_sym_auto_awesome) {
            val target = prefs().postProcessingTarget()
            val levels = PostProcessor.geminiThinkingLevels(target.model)
            if (target.provider != CloudProvider.GEMINI || levels.isEmpty()) return@settingsRow
            val options = levels.map { it to PostProcessor.geminiThinkingLabel(it, target.model) }
            val current = PostProcessor.resolveGeminiThinkingLevel(
                target.model, prefs().geminiThinkingLevel(),
            )
            val index = options.indexOfFirst { it.first == current }
            showDialog(MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setSingleChoiceItems(options.map { it.second }.toTypedArray(), index) { dialog, which ->
                    // The model's lowest level is the default: store nothing for it.
                    val picked = options[which].first
                    prefs().edit {
                        if (picked == levels.first()) remove(Prefs.GEMINI_THINKING_LEVEL)
                        else putString(Prefs.GEMINI_THINKING_LEVEL, picked)
                    }
                    dialog.dismiss()
                    refresh()
                }
                .setNegativeButton("Cancel", null)
                .create())
        }
        val sub = row.subtitle()
        onRefresh {
            val target = prefs().postProcessingTarget()
            val levels = PostProcessor.geminiThinkingLevels(target.model)
            val show = target.provider == CloudProvider.GEMINI && levels.isNotEmpty()
            row.visibility = if (show) View.VISIBLE else View.GONE
            if (show) {
                val level = PostProcessor.resolveGeminiThinkingLevel(
                    target.model, prefs().geminiThinkingLevel(),
                ).orEmpty()
                sub.text = PostProcessor.geminiThinkingLabel(level, target.model)
                sub.visibility = View.VISIBLE
            }
        }
        return row
    }

    /**
     * Free-text model ID with a filterable list: presets first, replaced by the provider's live
     * model list once loaded (OpenRouter's is public; OpenAI's and a custom server's use the key).
     */
    protected fun pickModel(task: CloudTask, title: String) {
        val target = prefs().cloudTarget(task)
        val source = modelListSource(target, task)
        val provider = target.provider
        if (provider == null) {
            // Without a provider there is no model pref to write.
            toast(getString(R.string.pick_provider_first))
            return
        }
        val presets = task.presets(provider)
        val default = task.defaultModel(provider)
        val prefKey = task.modelPref(provider)
        var allModels = presets
        val field = textField("Model ID", placeholder = if (provider == CloudProvider.OPENROUTER) "provider/model" else "model") {
            isSingleLine = true
            setText(target.model)
        }
        val input = field.input
        val status = TextView(this).apply {
            text = getString(R.string.loading_models, provider.label)
            setTextAppearance(MR.style.TextAppearance_Material3_BodyMedium)
            setTextColor(attrColor(MR.attr.colorOnSurfaceVariant))
            setPadding(0, dp(8), 0, dp(8))
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, presets.toMutableList())
        val list = ListView(this).apply {
            this.adapter = adapter
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, dp(300))
        }

        // Only filter once the user edits the field, so the full list shows when the dialog opens.
        var edited = false
        fun applyFilter() {
            val query = if (edited) input.text.toString().trim() else ""
            val matches = allModels.filter { it.contains(query, ignoreCase = true) }
            adapter.clear()
            adapter.addAll(matches.ifEmpty { allModels })
        }

        list.setOnItemClickListener { _, _, pos, _ ->
            input.setText(adapter.getItem(pos))
            input.setSelection(input.length())
        }
        input.doAfterTextChanged { edited = true; applyFilter() }

        val onModels: (List<String>?, String?) -> Unit = { models, error ->
            runOnUiThread {
                // The list can arrive after the screen (and its dialog) is gone.
                if (isDestroyed) return@runOnUiThread
                if (!models.isNullOrEmpty()) {
                    allModels = models
                    status.visibility = View.GONE
                    applyFilter()
                } else {
                    status.text = getString(R.string.model_list_load_failed, error ?: getString(R.string.model_list_empty))
                }
            }
        }
        // The presets show at once; a list that loads replaces them. Errors arrive already worded.
        when (source) {
            // Anthropic and Gemini: the presets, and any model ID can be typed.
            ModelListSource.PresetsOnly -> onModels(presets, null)
            is ModelListSource.Fetch -> when (source.kind) {
                ModelListKind.OPENROUTER_PUBLIC -> OpenRouter.listModels(task.outputModality, callback = onModels)
                ModelListKind.OPENAI_FILTERED, ModelListKind.SERVER_UNFILTERED ->
                    OpenAiModels.listModels(target, task, callback = onModels)
                ModelListKind.PRESETS -> onModels(presets, null)
            }
            is ModelListSource.Unavailable -> status.text = getString(
                when (source.reason) {
                    ModelListBlock.NO_PROVIDER -> R.string.pick_provider_first
                    ModelListBlock.NEEDS_KEY -> R.string.set_openai_key_for_models
                    ModelListBlock.NEEDS_ADDRESS -> R.string.set_server_address
                    ModelListBlock.NEEDS_HTTPS -> R.string.set_https_server_address
                }
            )
        }

        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle("$title (${provider.label})")
            .setView(dialogContent(field, status).apply { addView(list) })
            .setPositiveButton("Save") { _, _ ->
                val model = input.text.toString().trim().ifBlank { default }
                forgettingStaleThinkingLevel(task) { prefs().edit { putString(prefKey, model) } }
                refresh()
            }
            .setNeutralButton("Default") { _, _ ->
                forgettingStaleThinkingLevel(task) { prefs().edit { remove(prefKey) } }
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .create(), DIALOG_MODEL, bundleOf("task" to task.name, "title" to title), input)
    }

    /** A row that opens another settings screen. */
    protected fun navRow(title: String, subtitle: String, screen: Class<out SettingsScreen>, icon: Int? = null): LinearLayout =
        settingsRow(title, subtitle, ImageView(this).apply {
            setImageResource(R.drawable.ic_sym_chevron_right)
            imageTintList = ColorStateList.valueOf(attrColor(MR.attr.colorOnSurfaceVariant))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, icon) { startActivity(Intent(this, screen)) }

    /**
     * The settings this phone's maker needs so the service survives "clear all" and battery
     * saving (see [BackgroundSettings]), numbered, with a ✓ where the state can be read.
     */
    protected fun LinearLayout.addBackgroundSteps() {
        val vendor = BackgroundSettings.vendor()
        BackgroundSettings.steps(vendor, packageName).forEachIndexed { i, step ->
            val row = settingsRow("${i + 1}. ${step.title}", "") { BackgroundSettings.open(this@SettingsScreen, step) }
            val sub = row.subtitle()
            onRefresh {
                sub.visibility = View.VISIBLE
                sub.text = if (step.status(this@SettingsScreen) == BackgroundSettings.Status.DONE) "Done" else step.howTo
            }
            addView(row)
        }
        if (BackgroundSettings.hasRecentsLock(vendor)) {
            addView(note(
                "Also lock Budgie in the recent apps: open this screen, open the recent apps, then " +
                    "long-press (or swipe down on) Budgie and tap the lock. \"Clear all\" then leaves it running."
            ))
        }
        addView(note("Settings for ${vendor.label}. If a screen doesn't open, Budgie's app info opens instead."))
    }

    /** A short explanation under a group of rows. */
    protected fun note(text: String) = TextView(this).apply {
        this.text = text
        setTextAppearance(MR.style.TextAppearance_Material3_BodySmall)
        setTextColor(attrColor(MR.attr.colorOnSurfaceVariant))
        setPadding(dp(32), dp(8), dp(32), dp(8))
    }

    protected fun sectionHeader(title: String) = TextView(this).apply {
        text = title
        setTextAppearance(MR.style.TextAppearance_Material3_TitleSmall)
        setTextColor(attrColor(androidx.appcompat.R.attr.colorPrimary))
        setPadding(dp(32), dp(24), dp(32), dp(8))
        isAccessibilityHeading = true
    }

    /**
     * An outlined text field. [label] is the floating label; an example goes in [placeholder],
     * shown once the label has moved up (an EditText hint would be drawn over the label).
     */
    protected fun textField(
        label: String, placeholder: String? = null, field: TextInputEditText.() -> Unit = {},
    ): TextInputLayout =
        TextInputLayout(this, null, MR.attr.textInputOutlinedStyle).apply {
            hint = label
            placeholderText = placeholder
            addView(TextInputEditText(context).apply(field))
        }

    protected val TextInputLayout.input: TextInputEditText get() = editText as TextInputEditText

    /** A view for a dialog, with the dialog's side margins. */
    protected fun dialogContent(vararg views: View) = vertical(dp(24), dp(8)).apply {
        for (v in views) addView(v, LinearLayout.LayoutParams(LP_MATCH, LP_WRAP))
    }

    /** Rounded background in [color] with [radiusDp] corners, for cards that aren't rows. */
    protected fun rounded(color: Int, radiusDp: Int): Drawable = MaterialShapeDrawable(
        ShapeAppearanceModel.builder().setAllCorners(CornerFamily.ROUNDED, dp(radiusDp).toFloat()).build()
    ).apply { fillColor = ColorStateList.valueOf(color) }

    // --- Groups ---

    /** Give every visible row the shape of its place in its group; only when the order changed. */
    private fun regroup() {
        val root = page ?: return
        val items = mutableListOf<View?>()
        fun walk(group: ViewGroup) {
            for (i in 0 until group.childCount) {
                val child = group.getChildAt(i)
                if (child.visibility != View.VISIBLE) continue
                when {
                    child is Row -> items += child
                    // Plain containers (e.g. the model list) are looked through; anything else separates groups.
                    child.javaClass == LinearLayout::class.java -> walk(child as ViewGroup)
                    else -> if (items.lastOrNull() != null) items += null
                }
            }
        }
        walk(root)
        if (items.size == groups.size && items.indices.all { items[it] === groups[it] }) return
        groups = items
        items.forEachIndexed { i, view ->
            if (view == null) return@forEachIndexed
            view.background = rowBackground(
                first = items.getOrNull(i - 1) == null,
                last = items.getOrNull(i + 1) == null,
                clickable = view.isClickable,
            )
        }
    }

    private fun rowBackground(first: Boolean, last: Boolean, clickable: Boolean): Drawable {
        val outer = dp(20).toFloat()
        val inner = dp(4).toFloat()
        val top = if (first) outer else inner
        val bottom = if (last) outer else inner
        val shape = ShapeAppearanceModel.builder()
            .setTopLeftCorner(CornerFamily.ROUNDED, top).setTopRightCorner(CornerFamily.ROUNDED, top)
            .setBottomLeftCorner(CornerFamily.ROUNDED, bottom).setBottomRightCorner(CornerFamily.ROUNDED, bottom)
            .build()
        val fill = MaterialShapeDrawable(shape).apply {
            fillColor = ColorStateList.valueOf(attrColor(MR.attr.colorSurfaceBright))
        }
        if (!clickable) return fill
        val ripple = ColorStateList.valueOf(attrColor(androidx.appcompat.R.attr.colorControlHighlight))
        return RippleDrawable(ripple, fill, MaterialShapeDrawable(shape))
    }

    // --- Helpers ---

    protected fun vertical(padH: Int, padV: Int = padH) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(padH, padV, padH, padV)
    }

    protected fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    protected fun hasPerm(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    /**
     * Android 17 blocks connections into the local network without `ACCESS_LOCAL_NETWORK`. Asked
     * for when a custom server address that looks local is saved, not before anyone needs it.
     */
    /**
     * Asks before the custom key goes to another server ([customKeyNeedsConfirmation] decides
     * when): [decided] gets true for "Remove key", false for "Keep key". Back or a tap outside
     * calls nothing, so nothing is saved. No tag: a recreated screen shows the address again,
     * not this question.
     */
    protected fun askAboutCustomKey(oldAddress: String, newAddress: String, decided: (removeKey: Boolean) -> Unit) {
        val oldHost = customAddressHost(oldAddress).orEmpty()
        val newHost = customAddressHost(newAddress)
        val keepIf = if (newHost == null) "you'll use it with this server again" else "$newHost should receive it"
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle("Remove the saved API key?")
            .setMessage("The custom server key was saved for $oldHost. Keep it only if $keepIf.")
            .setPositiveButton("Remove key") { _, _ -> decided(true) }
            .setNegativeButton("Keep key") { _, _ -> decided(false) }
            .create())
    }

    protected fun requestLocalNetworkFor(rawAddress: String) {
        if (Build.VERSION.SDK_INT < 37 || !looksLikeLocalNetwork(normalizeBaseUrl(rawAddress))) return
        if (hasPerm(Manifest.permission.ACCESS_LOCAL_NETWORK)) return
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_LOCAL_NETWORK), 3)
    }
    protected fun attrColor(attr: Int): Int = MaterialColors.getColor(this, attr, 0)
    private fun attrSize(attr: Int): Int {
        val value = TypedValue()
        theme.resolveAttribute(attr, value, true)
        return TypedValue.complexToDimensionPixelSize(value.data, resources.displayMetrics)
    }
    protected fun prefs(): SharedPreferences = Prefs.of(this)
    protected fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        const val LP_MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        const val LP_WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
        private const val DIALOG_MODEL = "model"
        /** The subtitle of a provider or model row without a provider. */
        private const val NOT_SET = "Not set"
        private const val STATE_DIALOG = "dialog"
        private const val STATE_DIALOG_ARGS = "dialog_args"
        private const val STATE_DIALOG_DRAFTS = "dialog_drafts"
        /** Longest drafts (in characters, two bytes each) that are saved with an open dialog. */
        private const val MAX_DRAFT_CHARS = 100_000
    }
}
