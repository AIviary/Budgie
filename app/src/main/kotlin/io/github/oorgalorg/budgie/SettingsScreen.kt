package io.github.oorgalorg.budgie

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType.TYPE_CLASS_TEXT
import android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RadioButton
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.view.updatePaddingRelative
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.R as MR
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.CollapsingToolbarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.github.oorgalorg.budgie.Prefs.geminiThinkingLevel
import java.text.Collator
import java.util.Locale

/**
 * Base of the settings screens (docs/specs/06-settings-and-prefs.md, "Settings screens: the
 * shared base"): the page with its collapsing title, the rows and their grouping into cards, the
 * refreshers, and the dialogs, which close with the screen and, when tagged, come back after it is
 * recreated. A screen builds its page in [buildScreen].
 */
abstract class SettingsScreen protected constructor() : AppCompatActivity() {

    /** False on the main screen, the app's root. */
    protected open val showsBackArrow: Boolean get() = true

    /** Run by [refresh]: each keeps one row (or a few views) current. Cleared when a page is rebuilt. */
    private val refreshers = mutableListOf<() -> Unit>()

    /** A dialog shown through [showDialog]; with a [tag] it is put in the saved state while it shows. */
    private class ShownDialog(val dialog: AlertDialog, val tag: String?, val args: Bundle?, val drafts: List<TextView>)

    private val dialogs = mutableListOf<ShownDialog>()

    // The current page's views, and what the page registered on the window's tree observer.
    private var page: LinearLayout? = null
    private var scroller: NestedScrollView? = null
    private var titleBar: AppBarLayout? = null
    private var titleText: CollapsingToolbarLayout? = null
    private var titleExpanded = true
    private var keyboardOpen = false
    private var layoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null
    private var focusListener: ViewTreeObserver.OnGlobalFocusChangeListener? = null
    /** The rows and group breaks the last [regroup] shaped; shapes change only when this does. */
    private var groupedRows: List<Row?> = emptyList()

    override fun onCreate(state: Bundle?) {
        // Before super: the window draws behind the system bars, and the page pads itself.
        enableEdgeToEdge()
        super.onCreate(state)
        buildScreen(state)
    }

    /** Called last by [onCreate]: a screen builds its page here. */
    protected open fun buildScreen(savedInstanceState: Bundle?) {}

    override fun onResume() {
        super.onResume()
        refresh()
    }

    /** The prefs whose lists this screen shows as rows; [rebuildIfStale] runs when one changes. */
    protected open val listPrefs: Set<String> get() = emptySet()

    /** Builds the page again if a list it shows was changed from elsewhere: an import, or a sync. */
    protected open fun rebuildIfStale() {}

    /** Posted: a change made on this screen rebuilds the page itself right after its write. */
    private val staleCheck = Runnable { if (!isDestroyed) rebuildIfStale() }

    // A field: SharedPreferences holds its listeners weakly.
    private val listListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key in listPrefs) window.decorView.post(staleCheck)
    }

    override fun onStart() {
        super.onStart()
        if (listPrefs.isEmpty()) return
        // Rebuild a changed list. Do not refresh here: [onResume] does that once.
        rebuildIfStale()
        prefs().registerOnSharedPreferenceChangeListener(listListener)
    }

    override fun onStop() {
        if (listPrefs.isNotEmpty()) prefs().unregisterOnSharedPreferenceChangeListener(listListener)
        super.onStop()
    }

    override fun onDestroy() {
        dropTreeListeners()
        // A dialog left open would leak its window (rotation, dark mode, a resize).
        for (shown in dialogs) shown.dialog.dismiss()
        dialogs.clear()
        super.onDestroy()
    }

    /** The dialog the last [showDialog] call added; lets [onPostCreate] find the one it reopened. */
    private var lastShown: ShownDialog? = null

    /** Saves the last tagged dialog that shows: its tag, arguments and draft texts. */
    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        val open = dialogs.lastOrNull { it.tag != null && it.dialog.isShowing } ?: return
        val texts = open.drafts.map { it.text.toString() }
        // Saved state has a size limit. Past it no dialog is saved at all: reopening it with its
        // stored values would quietly drop what was typed or pasted.
        if (!DialogState.draftsFit(texts)) return
        state.putString(DialogState.KEY_TAG, open.tag)
        open.args?.let { state.putBundle(DialogState.KEY_ARGS, it) }
        state.putStringArrayList(DialogState.KEY_DRAFTS, ArrayList(texts))
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        val tag = savedInstanceState?.getString(DialogState.KEY_TAG) ?: return
        lastShown = null
        reopenDialog(tag, savedInstanceState.getBundle(DialogState.KEY_ARGS) ?: Bundle())
        // The dialog object itself, not a position in the list: showDialog prunes closed dialogs first.
        val reopened = lastShown?.takeIf { it.tag == tag } ?: return
        lastShown = null
        val texts = savedInstanceState.getStringArrayList(DialogState.KEY_DRAFTS) ?: return
        for ((field, text) in reopened.drafts.zip(texts)) {
            // An equal text is left alone, so the field's watchers don't see an edit.
            if (field.text.toString() == text) continue
            field.text = text
            (field as? EditText)?.setSelection(text.length)
        }
    }

    // --- Dialogs ---

    /**
     * Every dialog of a settings screen is shown here, so it is dismissed in [onDestroy]. With a
     * [tag] it comes back after the screen is recreated ([reopenDialog]), with the texts of
     * [drafts] restored. Window flags are left alone: a FLAG_SECURE dialog stays secure.
     */
    protected fun showDialog(
        dialog: AlertDialog, tag: String? = null, args: Bundle? = null, vararg drafts: TextView,
    ): AlertDialog {
        dialogs.removeAll { !it.dialog.isShowing }
        // A model list that arrives after the screen closed has nowhere to show.
        if (isFinishing || isDestroyed) return dialog
        val shown = ShownDialog(dialog, tag, args, drafts.toList())
        dialogs += shown
        lastShown = shown
        dialog.show()
        return dialog
    }

    /** Shows the dialog saved under [tag] again; screens handle their own tags and pass the rest on. */
    protected open fun reopenDialog(tag: String, args: Bundle) {
        if (tag != DialogTags.MODEL) return
        val taskName = args.getString(DialogTags.ARG_TASK)
        val task = CloudTask.entries.firstOrNull { it.name == taskName } ?: return
        pickModel(task, args.getString(DialogTags.ARG_TITLE).orEmpty())
    }

    /** A single-choice dialog: a pick calls [picked] with its index, closes and refreshes. */
    protected fun chooseOne(title: String, labels: List<String>, checked: Int, picked: (Int) -> Unit) {
        chooseOne(title, labels, checked, descriptions = null, message = null, picked)
    }

    /**
     * A single-choice dialog: a pick calls [picked] with its index, closes and refreshes.
     * [descriptions], when given, sit under each label. [message] sits above the list.
     */
    protected fun chooseOne(
        title: String, labels: List<String>, checked: Int,
        descriptions: List<String>?, message: String?,
        picked: (Int) -> Unit,
    ) {
        val choices = MaterialAlertDialogBuilder(this).setTitle(title)
        if (message != null) choices.setMessage(message)
        if (descriptions == null) {
            choices.setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                picked(which)
                dialog.dismiss()
                refresh()
            }
        } else {
            lateinit var dialog: AlertDialog
            choices.setView(describedChoices(labels, descriptions, checked) { which ->
                picked(which)
                dialog.dismiss()
                refresh()
            })
            choices.setNegativeButton(CANCEL) { _, _ -> }
            dialog = choices.create()
            showDialog(dialog)
            insetDescribedDialog(dialog)
            return
        }
        choices.setNegativeButton(CANCEL) { _, _ -> }
        showDialog(choices.create())
    }

    /** Radio rows with a label and a description, for a [chooseOne] that needs both. */
    private fun describedChoices(
        labels: List<String>, descriptions: List<String>, checked: Int, picked: (Int) -> Unit,
    ): View {
        // The custom panel has no side padding. 24 dp plus the row's 8 dp matches the 32 dp notes.
        val list = vertical(0).apply { updatePaddingRelative(start = dp(24)) }
        labels.forEachIndexed { index, label ->
            val radio = MaterialRadioButton(this).also {
                it.isClickable = false
                it.isFocusable = false
                it.isChecked = index == checked
            }
            val heading = TextView(this).apply {
                setTextAppearance(MR.style.TextAppearance_Material3_BodyLarge)
                setTextColor(attrColor(MR.attr.colorOnSurface))
                text = label
            }
            val detail = TextView(this).apply {
                setTextAppearance(MR.style.TextAppearance_Material3_BodyMedium)
                setTextColor(attrColor(MR.attr.colorOnSurfaceVariant))
                updatePadding(top = dp(2))
                text = descriptions[index]
            }
            val texts = vertical(0).apply {
                addView(heading)
                addView(detail)
            }
            val row = LinearLayout(this).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = dp(64)
                setPadding(dp(8), dp(10), dp(8), dp(10))
                addView(texts, LinearLayout.LayoutParams(0, LP_WRAP, 1f))
                addView(radio, LinearLayout.LayoutParams(LP_WRAP, LP_WRAP).apply { marginStart = dp(12) })
                isClickable = true
                isFocusable = true
                setOnClickListener { picked(index) }
            }
            markCheckable(row, CheckableKind.RADIO, index == checked)
            list.addView(row)
        }
        // Cap the list so Cancel stays on screen in landscape or split screen.
        return CappedScroll(this, dp(360)).apply {
            addView(list)
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP)
        }
    }

    /** Title and note already have 24 dp. Add 8 dp at the start so they match the 32 dp settings notes. */
    private fun insetDescribedDialog(dialog: AlertDialog) {
        val extra = dp(8)
        dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.let {
            it.updatePaddingRelative(start = it.paddingStart + extra)
        }
        dialog.findViewById<TextView>(android.R.id.message)?.let {
            it.updatePaddingRelative(start = it.paddingStart + extra)
        }
    }

    // --- Page ---

    /**
     * Builds or replaces the page: [content] fills a scrolling column under a large collapsing
     * title; [bottomBar], if any, stays below it. [keepPosition] reopens a rebuilt page where it
     * was, title bar included; otherwise it starts at the top with the title expanded.
     */
    protected fun setScreen(
        title: String, bottomBar: View? = null, keepPosition: Boolean = false, content: LinearLayout.() -> Unit,
    ) {
        val oldScrollY = scroller?.scrollY ?: 0
        val expandTitle = !keepPosition || titleExpanded
        dropTreeListeners()
        refreshers.clear()
        groupedRows = emptyList()

        val column = vertical(0).apply {
            updatePadding(top = dp(4), bottom = dp(32))
            content()
        }
        val scroll = NestedScrollView(this).apply {
            clipToPadding = false
            addView(column, ViewGroup.LayoutParams(LP_MATCH, LP_WRAP))
        }
        val surface = attrColor(MR.attr.colorSurfaceContainer)
        val toolbar = MaterialToolbar(this)
        if (showsBackArrow) {
            toolbar.setNavigationIcon(R.drawable.ic_sym_arrow_back)
            toolbar.navigationContentDescription = getString(R.string.back)
            toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
        val collapsing = CollapsingToolbarLayout(this, null, MR.attr.collapsingToolbarLayoutLargeStyle).apply {
            this.title = title
            setContentScrimColor(surface)
            setStatusBarScrimColor(surface)
            setBackgroundColor(surface)
            addView(toolbar, CollapsingToolbarLayout.LayoutParams(LP_MATCH, themeSize(androidx.appcompat.R.attr.actionBarSize)).apply {
                collapseMode = CollapsingToolbarLayout.LayoutParams.COLLAPSE_MODE_PIN
            })
        }
        val bar = AppBarLayout(this).apply {
            setBackgroundColor(surface)
            addView(collapsing, AppBarLayout.LayoutParams(LP_MATCH, themeSize(MR.attr.collapsingToolbarLayoutLargeSize)).apply {
                scrollFlags = AppBarLayout.LayoutParams.SCROLL_FLAG_SCROLL or
                    AppBarLayout.LayoutParams.SCROLL_FLAG_EXIT_UNTIL_COLLAPSED or
                    AppBarLayout.LayoutParams.SCROLL_FLAG_SNAP
            })
            addOnOffsetChangedListener { appBar, offset -> titleExpanded = -offset < appBar.totalScrollRange / 2 }
        }
        val coordinator = CoordinatorLayout(this).apply {
            addView(bar, CoordinatorLayout.LayoutParams(LP_MATCH, LP_WRAP))
            addView(scroll, CoordinatorLayout.LayoutParams(LP_MATCH, LP_MATCH).apply {
                behavior = AppBarLayout.ScrollingViewBehavior()
            })
        }
        val frame = vertical(0).apply {
            addView(coordinator, LinearLayout.LayoutParams(LP_MATCH, 0, 1f))
            bottomBar?.let { addView(it, LinearLayout.LayoutParams(LP_MATCH, LP_WRAP)) }
        }
        padForInsets(frame, bar, scroll, bottomBar)
        setContentView(frame)
        page = column
        scroller = scroll
        titleBar = bar
        titleText = collapsing
        titleExpanded = expandTitle
        bar.setExpanded(expandTitle, false)
        if (keepPosition) scroll.post { scroll.scrollTo(0, oldScrollY) }
        watchTree(frame)
    }

    /** Changes the page's title in place: no rebuild, so TalkBack's focus stays where it is. */
    protected fun retitle(title: String) {
        titleText?.title = title
        // The pane title too, where a page set one, or TalkBack keeps the old one (round-2 review).
        // Android announces it only when it changes.
        val root = findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0)
        if (root != null && root.accessibilityPaneTitle != null) ViewCompat.setAccessibilityPaneTitle(root, title)
    }

    /**
     * System bars and cutouts pad the sides and the title bar's top; the larger of the navigation
     * bar and the keyboard pads the bottom bar, or else the page.
     */
    private fun padForInsets(frame: View, bar: View, scroll: View, bottomBar: View?) {
        val barBottom = bottomBar?.paddingBottom ?: 0
        ViewCompat.setOnApplyWindowInsetsListener(frame) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.updatePadding(left = bars.left, right = bars.right)
            bar.updatePadding(top = bars.top)
            val bottom = maxOf(bars.bottom, keyboard.bottom)
            if (bottomBar != null) bottomBar.updatePadding(bottom = barBottom + bottom)
            else scroll.updatePadding(bottom = bottom)
            val opened = insets.isVisible(WindowInsetsCompat.Type.ime())
            if (opened && !keyboardOpen) view.post { revealFocusedField() }
            keyboardOpen = opened
            // Applied here in full, so nothing below pads for the same bars again.
            WindowInsetsCompat.CONSUMED
        }
    }

    /** Groups rows after each layout pass, and keeps a focused field above the keyboard. */
    private fun watchTree(root: View) {
        val observer = root.viewTreeObserver
        val layout = ViewTreeObserver.OnGlobalLayoutListener { regroup() }
        val focus = ViewTreeObserver.OnGlobalFocusChangeListener { _, _ ->
            if (keyboardOpen) root.post { revealFocusedField() }
        }
        observer.addOnGlobalLayoutListener(layout)
        observer.addOnGlobalFocusChangeListener(focus)
        layoutListener = layout
        focusListener = focus
    }

    /** The window's observer outlives a page, so a rebuilt page must take its listeners off. */
    private fun dropTreeListeners() {
        val observer = window?.decorView?.viewTreeObserver
        if (observer != null && observer.isAlive) {
            layoutListener?.let { observer.removeOnGlobalLayoutListener(it) }
            focusListener?.let { observer.removeOnGlobalFocusChangeListener(it) }
        }
        layoutListener = null
        focusListener = null
    }

    /**
     * Scrolls the focused field of the page, with its label, above the keyboard (16 dp to spare).
     * The title collapses first: expanded, it pushes the page's end off screen, and the field
     * would seem to be in view when it isn't.
     */
    private fun revealFocusedField() {
        val scroll = scroller ?: return
        val column = page ?: return
        val focused = currentFocus as? EditText ?: return
        if (!column.contains(focused)) return
        titleBar?.setExpanded(false, false)
        scroll.post {
            val target = generateSequence(focused.parent) { it.parent }.filterIsInstance<TextInputLayout>().firstOrNull() ?: focused
            val shown = Rect()
            if (!scroll.getGlobalVisibleRect(shown)) return@post
            val window = Rect().also { scroll.getWindowVisibleDisplayFrame(it) }
            val visibleTop = maxOf(shown.top, window.top)
            val visibleBottom = minOf(shown.bottom - scroll.paddingBottom, window.bottom)
            val at = IntArray(2).also { target.getLocationOnScreen(it) }
            val margin = dp(16)
            val top = at[1] - margin
            val bottom = at[1] + target.height + margin
            val dy = when {
                bottom > visibleBottom -> minOf(bottom - visibleBottom, top - visibleTop)
                top < visibleTop -> top - visibleTop
                else -> 0
            }
            if (dy != 0) scroll.smoothScrollBy(0, dy)
        }
    }

    private fun ViewGroup.contains(view: View): Boolean =
        generateSequence(view.parent) { it.parent }.any { it === this }

    /**
     * Gives each visible row its card shape: rounder corners where its group starts and ends.
     * Plain LinearLayouts are looked through (the model list, the prompt container); any other
     * visible view ends a group. Runs after a layout pass, not before each draw.
     */
    private fun regroup() {
        val column = page ?: return
        val items = ArrayList<Row?>()
        collectRows(column, items)
        if (items == groupedRows) return
        groupedRows = items
        // Read once per regroup, and only when some row's card changes.
        val surface by lazy(LazyThreadSafetyMode.NONE) { attrColor(MR.attr.colorSurfaceBright) }
        val highlight by lazy(LazyThreadSafetyMode.NONE) {
            ColorStateList.valueOf(attrColor(androidx.appcompat.R.attr.colorControlHighlight))
        }
        rowShapes(items).forEachIndexed { i, shape ->
            val row = items[i]
            if (shape == null || row == null) return@forEachIndexed
            val look = CardLook(shape, row.isClickable)
            if (row.cardLook == look) return@forEachIndexed
            row.background = cardFor(look, surface) { highlight }
            row.cardLook = look
        }
    }

    private fun collectRows(parent: ViewGroup, into: MutableList<Row?>) {
        for (child in parent.children) {
            if (child.visibility != View.VISIBLE) continue
            when {
                child is Row -> into += child
                child.javaClass == LinearLayout::class.java -> collectRows(child as LinearLayout, into)
                else -> into += null
            }
        }
    }

    /** A row's card: [look]'s corners filled with [surface], with a ripple of [highlight] when clickable. */
    private fun cardFor(look: CardLook, surface: Int, highlight: () -> ColorStateList): Drawable {
        val outer = dp(20).toFloat()
        val inner = dp(4).toFloat()
        val top = if (look.shape.first) outer else inner
        val bottom = if (look.shape.last) outer else inner
        val corners = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
        fun fill() = GradientDrawable().apply {
            cornerRadii = corners
            setColor(surface)
        }
        if (!look.clickable) return fill()
        return RippleDrawable(highlight(), fill(), fill())
    }

    /** What [cardFor] built a row's background from; a row whose look is unchanged keeps its drawable. */
    private data class CardLook(val shape: RowShape, val clickable: Boolean)

    /** Runs every refresher: on resume and after each change. Screens add their own work and call super. */
    open fun refresh() {
        // A copy: a refresher may add a row, which registers another.
        for (update in refreshers.toList()) update()
    }

    /** Registers [update] with [refresh]; a value costly to read is read once per refresh, not per row. */
    protected fun onRefresh(update: () -> Unit) {
        refreshers += update
    }

    /** How many refreshers the page has now, for [refreshersFrom]. */
    protected fun refresherCount(): Int = refreshers.size

    /** The refreshers registered since [from], so a list refill can drop only those. */
    protected fun refreshersFrom(from: Int): List<() -> Unit> =
        if (from in 0..refreshers.size) refreshers.subList(from, refreshers.size).toList() else emptyList()

    /** Drops [updates] from [refresh], when a list is filled again without a full page rebuild. */
    protected fun dropRefreshers(updates: List<() -> Unit>) {
        refreshers.removeAll { candidate -> updates.any { it === candidate } }
    }

    // Rows: each returns the row; the caller adds it.

    /**
     * A row of the page; [regroup] recognises rows by this class. A switch row takes every touch
     * itself ([takesAllTouches]), so dragging the switch's thumb can't change it behind the row's back.
     */
    private class Row(context: Context) : LinearLayout(context) {
        lateinit var texts: LinearLayout
        lateinit var subtitleView: TextView
        var takesAllTouches = false
        /** The look of the card [regroup] last gave this row. */
        var cardLook: CardLook? = null

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = takesAllTouches || super.onInterceptTouchEvent(ev)
    }

    /**
     * Title, subtitle (hidden while empty), an optional [icon] before them and [widget] after them.
     * Clickable and focusable only with [onClick].
     */
    protected fun settingsRow(
        title: String, subtitle: String, widget: View? = null, icon: Int? = null, onClick: (() -> Unit)? = null,
    ): LinearLayout {
        val row = Row(this)
        row.gravity = android.view.Gravity.CENTER_VERTICAL
        row.minimumHeight = dp(64)
        row.setPadding(dp(16), dp(14), dp(16), dp(14))
        row.layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
            setMargins(dp(16), dp(1), dp(16), dp(1))
        }
        if (icon != null) {
            val glyph = ImageView(this).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(attrColor(androidx.appcompat.R.attr.colorPrimary))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            row.addView(glyph, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(16) })
        }
        val heading = TextView(this).apply {
            setTextAppearance(MR.style.TextAppearance_Material3_BodyLarge)
            setTextColor(attrColor(MR.attr.colorOnSurface))
            text = title
        }
        val detail = TextView(this).apply {
            setTextAppearance(MR.style.TextAppearance_Material3_BodyMedium)
            setTextColor(attrColor(MR.attr.colorOnSurfaceVariant))
            updatePadding(top = dp(2))
            text = subtitle
            visibility = if (subtitle.isEmpty()) View.GONE else View.VISIBLE
        }
        row.texts = vertical(0).apply {
            addView(heading)
            addView(detail)
        }
        row.subtitleView = detail
        row.addView(row.texts, LinearLayout.LayoutParams(0, LP_WRAP, 1f))
        widget?.let { row.addView(it, LinearLayout.LayoutParams(LP_WRAP, LP_WRAP).apply { marginStart = dp(12) }) }
        if (onClick != null) {
            row.isClickable = true
            row.isFocusable = true
            row.setOnClickListener { onClick() }
        }
        return row
    }

    /** Puts [icon] at the start of a row from [settingsRow]. A missing icon leaves the name alone. */
    protected fun LinearLayout.showAppIcon(icon: Drawable?) {
        if (icon == null) return
        addView(ImageView(this@SettingsScreen).apply {
            setImageDrawable(icon)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, 0, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(16) })
    }

    /** The subtitle view of a row made by [settingsRow]. */
    protected fun LinearLayout.subtitle(): TextView = (this as Row).subtitleView

    /** The column holding a row's title and subtitle (the model rows add a progress bar there). */
    protected fun LinearLayout.textColumn(): LinearLayout = (this as Row).texts

    /** A row with a switch: a tap sets the opposite of [get], then refreshes. */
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
        (row as Row).takesAllTouches = true
        onRefresh {
            val on = get()
            switch.isChecked = on
            markCheckable(row, CheckableKind.SWITCH, on)
        }
        return row
    }

    /** A [toggleRow] for a Boolean pref, with the pref's declared default. */
    protected fun switchRow(title: String, subtitle: String, pref: BooleanPref, icon: Int? = null): LinearLayout =
        toggleRow(title, subtitle, icon, get = { prefs()[pref] }) { on -> prefs().edit { put(pref, on) } }

    /**
     * The subtitle names the current choice ([unknownLabel] for a value that isn't offered); a tap
     * opens a single-choice dialog. [current] is read once per refresh and once per tap.
     */
    protected fun <T> choiceRow(title: String,
        options: List<Pair<T, String>>, icon: Int? = null, current: () -> T, onPick: (T) -> Unit,
        unknownLabel: String = "",
        descriptions: List<String>? = null, message: String? = null,
    ): LinearLayout {
        val row = settingsRow(title, "", icon = icon) {
            val now = current()
            chooseOne(
                title, options.map { it.second }, options.indexOfFirst { it.first == now },
                descriptions = descriptions, message = message,
            ) { index ->
                onPick(options[index].first)
            }
        }
        val label = row.subtitle()
        onRefresh {
            val now = current()
            label.text = options.firstOrNull { it.first == now }?.second ?: unknownLabel
            label.visibility = if (label.text.isEmpty()) View.GONE else View.VISIBLE
        }
        return row
    }

    /** [choiceRow] bound to [pref]: reads it for the subtitle and writes a pick. */
    protected fun <T> choiceRow(title: String, options: List<Pair<T, String>>, icon: Int?, pref: Pref<T>): LinearLayout =
        choiceRow(title, options, icon, current = { prefs()[pref] }, onPick = { picked -> prefs().edit { put(pref, picked) } })

    /** [Prefs.LANGUAGES] without detection, named and sorted in the app's language. */
    protected fun languageRows(): List<Pair<String, String>> {
        val order = Collator.getInstance(Locale.forLanguageTag(getString(R.string.app_language)))
        return Prefs.LANGUAGES.map { it.first }.filter { it.isNotEmpty() }.map { it to text(UiText.Language(it)) }
            .sortedWith { a, b -> order.compare(a.second, b.second) }
    }

    /** What "Your language" offers. */
    protected fun spokenLanguages(): List<Pair<String, String>> = listOf("" to getString(R.string.detect_automatically)) + languageRows()

    /** A row whose subtitle shows [value], read again on every refresh. */
    protected fun valueRow(title: String, icon: Int, value: () -> String, onClick: () -> Unit): LinearLayout =
        settingsRow(title, "", icon = icon, onClick = onClick).also { showValue(it, value) }

    /** [navRow] whose subtitle shows [value], read again on every refresh. */
    protected fun navRow(title: String, screen: Class<out SettingsScreen>, icon: Int, value: () -> String): LinearLayout =
        navRow(title, "", screen, icon).also { showValue(it, value) }

    private fun showValue(row: LinearLayout, value: () -> String) {
        val subtitle = row.subtitle()
        onRefresh {
            subtitle.text = value()
            subtitle.isVisible = subtitle.text.isNotEmpty()
        }
    }

    /** A row with a trailing chevron that opens [screen]. */
    protected fun navRow(title: String, subtitle: String, screen: Class<out SettingsScreen>, icon: Int? = null): LinearLayout {
        val chevron = ImageView(this).apply {
            setImageResource(R.drawable.ic_sym_chevron_right)
            imageTintList = ColorStateList.valueOf(attrColor(MR.attr.colorOnSurfaceVariant))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        return settingsRow(title, subtitle, chevron, icon) { startActivity(Intent(this, screen)) }
    }

    /**
     * The row reports itself to accessibility as a switch or a radio button, checked or not, so
     * TalkBack reads it in one stop; the switch or radio inside it is hidden from accessibility.
     */
    protected fun markCheckable(row: View, kind: CheckableKind, checked: Boolean) {
        val existing = row.accessibilityDelegate as? CheckableDelegate
        if (existing != null) {
            existing.kind = kind
            existing.checked = checked
            return
        }
        row.accessibilityDelegate = CheckableDelegate(kind, checked)
        (row as? ViewGroup)?.let { setInnerChecksHidden(it, hidden = true) }
    }

    /**
     * Undoes [markCheckable]: the row reports itself as a plain clickable row again, and the switches and
     * radios inside it are visible to accessibility again (still not focusable: the row takes the
     * taps). For a row whose check goes away, such as a model row while its radio is hidden.
     * Does nothing to a row that was never marked.
     */
    protected fun clearCheckable(row: View) {
        if (row.accessibilityDelegate !is CheckableDelegate) return
        row.accessibilityDelegate = null
        (row as? ViewGroup)?.let { setInnerChecksHidden(it, hidden = false) }
    }

    private fun setInnerChecksHidden(group: ViewGroup, hidden: Boolean) {
        for (child in group.children) {
            if (child is CompoundButton) {
                child.importantForAccessibility =
                    if (hidden) View.IMPORTANT_FOR_ACCESSIBILITY_NO else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                child.isFocusable = false
            } else if (child is ViewGroup) {
                setInnerChecksHidden(child, hidden)
            }
        }
    }

    private class CheckableDelegate(var kind: CheckableKind, var checked: Boolean) : View.AccessibilityDelegate() {
        private val className: String
            get() = when (kind) {
                CheckableKind.SWITCH -> Switch::class.java.name
                CheckableKind.RADIO -> RadioButton::class.java.name
            }

        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = className
            info.isCheckable = true
            setNodeChecked(info, checked)
        }

        /** The click event carries the new state too, so TalkBack announces it after a double tap. */
        override fun onInitializeAccessibilityEvent(host: View, event: AccessibilityEvent) {
            super.onInitializeAccessibilityEvent(host, event)
            event.className = className
            event.isChecked = checked
        }
    }

    // --- Cloud rows ---

    /** The providers of [task]; with none stored that offers it, nothing is checked and it says "Not set". */
    protected fun providerRow(task: CloudTask, title: String): LinearLayout = choiceRow(
        title, task.providers.map { Pair(it, it.label) }, R.drawable.ic_sym_dns,
        current = { prefs().cloudTarget(task).provider },
        // Only offered providers can be picked; the type allows null for the "Not set" state.
        onPick = { provider ->
            if (provider != null) forgettingStaleThinkingLevel(task) { prefs().edit { putString(task.providerPref, provider.prefValue) } }
        },
        unknownLabel = getString(R.string.not_set),
    )

    protected fun modelRow(task: CloudTask, title: String): LinearLayout {
        val row = settingsRow(title, "", icon = R.drawable.ic_sym_memory) { pickModel(task, title) }
        val model = row.subtitle()
        onRefresh {
            val target = prefs().cloudTarget(task)
            model.text = if (target.provider == null) getString(R.string.not_set) else target.model
            model.visibility = View.VISIBLE
        }
        return row
    }

    /**
     * The model picker: a field with the current model, a status line and the list of model IDs,
     * which starts with the presets and, where [modelListSource] says so, is replaced by the
     * provider's own list. Tagged, so it comes back with the typed ID after a rotation.
     */
    protected fun pickModel(task: CloudTask, title: String) {
        val target = prefs().cloudTarget(task)
        val provider = target.provider ?: return toast(getString(R.string.pick_provider_first))
        val placeholder = if (provider == CloudProvider.OPENROUTER) "provider/model" else "model"
        val idField = textField(getString(R.string.model_id), placeholder) {
            isSingleLine = true
            setText(target.model)
        }
        val status = TextView(this).apply {
            setTextAppearance(MR.style.TextAppearance_Material3_BodySmall)
            setTextColor(attrColor(MR.attr.colorOnSurfaceVariant))
            updatePadding(top = dp(8), bottom = dp(4))
            // TalkBack announces "Loading…" and then how it went.
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }
        fun say(message: String?) {
            status.text = message.orEmpty()
            status.visibility = if (message == null) View.GONE else View.VISIBLE
        }

        var allIds = task.presets(provider)
        var edited = false
        val adapter = ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, allIds.toMutableList())
        fun showIds() {
            val query = idField.input.text.toString().trim()
            val matching = if (!edited || query.isEmpty()) allIds
                else allIds.filter { it.contains(query, ignoreCase = true) }.ifEmpty { allIds }
            adapter.clear()
            adapter.addAll(matching)
        }
        // 300 dp where the dialog has the room, less in landscape or split screen (or with the
        // keyboard up), so the field and the buttons stay on screen.
        val ids = FittedList(this, dp(PICKER_LIST_DP)).apply {
            this.adapter = adapter
            setOnItemClickListener { _, _, position, _ ->
                val id = adapter.getItem(position) ?: return@setOnItemClickListener
                idField.input.setText(id)
                idField.input.setSelection(id.length)
            }
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP)
        }
        // Only an edit filters, so the whole list shows when the dialog opens.
        idField.input.doAfterTextChanged {
            edited = true
            showIds()
        }

        when (val source = modelListSource(target, task)) {
            ModelListSource.PresetsOnly -> say(null)
            is ModelListSource.Unavailable -> say(unavailableMessage(source.reason))
            is ModelListSource.Fetch -> {
                say(getString(R.string.loading_models, provider.label))
                val arrived: (List<String>?, UiText?) -> Unit = { models, error ->
                    runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        when {
                            models.isNullOrEmpty() -> say(getString(
                                R.string.model_list_load_failed, error?.let(::text) ?: getString(R.string.model_list_empty),
                            ))
                            else -> {
                                allIds = models
                                say(null)
                                showIds()
                            }
                        }
                    }
                }
                if (source.kind == ModelListKind.OPENROUTER_PUBLIC) OpenRouter.listModels(task.outputModality, callback = arrived)
                else OpenAiModels.listModels(target, task, callback = arrived)
            }
        }

        val picker = MaterialAlertDialogBuilder(this).setTitle("$title (${provider.label})")
        picker.setView(dialogContent(idField, status, ids))
        picker.setPositiveButton(getString(R.string.save)) { _, _ ->
            val typed = idField.input.text.toString().trim()
            forgettingStaleThinkingLevel(task) {
                prefs().edit { putString(task.modelPref(provider), typed.ifEmpty { task.defaultModel(provider) }) }
            }
            refresh()
        }
        picker.setNeutralButton(getString(R.string.size_default)) { _, _ ->
            forgettingStaleThinkingLevel(task) { prefs().edit { remove(task.modelPref(provider)) } }
            refresh()
        }
        picker.setNegativeButton(CANCEL) { _, _ -> }
        val args = bundleOf(DialogTags.ARG_TASK to task.name, DialogTags.ARG_TITLE to title)
        showDialog(picker.create(), DialogTags.MODEL, args, idField.input)
    }

    private fun unavailableMessage(reason: ModelListBlock): String = getString(
        when (reason) {
            ModelListBlock.NO_PROVIDER -> R.string.pick_provider_first
            ModelListBlock.NEEDS_KEY -> R.string.set_openai_key_for_models
            ModelListBlock.NEEDS_ADDRESS -> R.string.set_server_address
            ModelListBlock.NEEDS_HTTPS -> R.string.set_https_server_address
        }
    )

    /**
     * Runs [change], a write of the provider or model of [task], and forgets the picked Gemini
     * thinking level when [thinkingLevelGoesStale] says the cleanup model changed.
     */
    protected fun forgettingStaleThinkingLevel(task: CloudTask, change: () -> Unit) {
        val before = prefs().postProcessingTarget()
        change()
        if (thinkingLevelGoesStale(task, before, prefs().postProcessingTarget())) {
            prefs().edit { remove(Prefs.GEMINI_THINKING_LEVEL) }
        }
    }

    /**
     * "Gemini thinking", shown while the cleanup model is a Gemini one with thinking levels. The
     * model's lowest level is its default, so picking it stores nothing.
     */
    protected fun geminiThinkingRow(): LinearLayout {
        fun levelsNow(): Pair<String, List<String>> {
            val target = prefs().postProcessingTarget()
            val levels = if (target.provider == CloudProvider.GEMINI) PostProcessor.geminiThinkingLevels(target.model) else emptyList()
            return Pair(target.model, levels)
        }
        val row = settingsRow(getString(R.string.gemini_thinking), "", icon = R.drawable.ic_sym_auto_awesome) {
            val (model, levels) = levelsNow()
            if (levels.isEmpty()) return@settingsRow
            val resolved = PostProcessor.resolveGeminiThinkingLevel(model, prefs().geminiThinkingLevel())
            chooseOne(getString(R.string.gemini_thinking), levels.map { text(PostProcessor.geminiThinkingLabel(it, model)) }, levels.indexOf(resolved)) { i ->
                prefs().edit {
                    if (i == 0) remove(Prefs.GEMINI_THINKING_LEVEL) else put(Prefs.GEMINI_THINKING_LEVEL, levels[i])
                }
            }
        }
        val level = row.subtitle()
        onRefresh {
            val (model, levels) = levelsNow()
            row.visibility = if (levels.isEmpty()) View.GONE else View.VISIBLE
            val resolved = PostProcessor.resolveGeminiThinkingLevel(model, prefs().geminiThinkingLevel())
            level.text = resolved?.let { text(PostProcessor.geminiThinkingLabel(it, model)) }.orEmpty()
            level.visibility = if (level.text.isEmpty()) View.GONE else View.VISIBLE
        }
        return row
    }

    // --- The model row of the Speech to text list and the assistant's model step ---

    /**
     * Builds [model]'s row and hands its parts to [rows], which keeps them current and takes their
     * taps (docs/specs/07-main-screen-and-setup.md, "The model row"). Only the binder's
     * [RowStyle.LIST] has a delete button. While the radio shows, the row reads as a radio button
     * with its state, in one stop; otherwise as a plain button.
     */
    internal fun modelRowView(rows: ModelRowBinder, model: Model, suggested: Suggested? = null): LinearLayout {
        // Icon buttons keep a touch target of at least 48 dp.
        fun iconButton(styleAttr: Int) = MaterialButton(this, null, styleAttr).also {
            it.minWidth = dp(48)
            it.minHeight = dp(48)
        }
        val radio = MaterialRadioButton(this).also {
            // The row takes the taps; the radio only shows the state.
            it.isClickable = false
            it.isFocusable = false
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val action = iconButton(MR.attr.materialIconButtonFilledTonalStyle)
        val delete = if (rows.style != RowStyle.LIST) null else iconButton(MR.attr.materialIconButtonStyle).also {
            it.setIconResource(R.drawable.ic_sym_delete)
            it.iconTint = ColorStateList.valueOf(attrColor(MR.attr.colorOnSurfaceVariant))
        }
        // The buttons and the radio side by side at the row's end, centred vertically.
        val ends = LinearLayout(this).also { box ->
            box.gravity = android.view.Gravity.CENTER_VERTICAL
            listOfNotNull(action, delete, radio).forEach(box::addView)
        }
        val row = settingsRow(model.name, "", ends)
        row.isFocusable = true
        val progress = LinearProgressIndicator(this).also {
            it.trackThickness = dp(4)
            it.visibility = View.GONE
            // The subtitle says "Downloading: N%" already.
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        row.textColumn().addView(progress, LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply { topMargin = dp(8) })

        fun reportCheck() {
            if (radio.isVisible) {
                markCheckable(row, CheckableKind.RADIO, radio.isChecked)
            } else {
                clearCheckable(row)
                radio.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                reportAsButton(row)
            }
        }
        // A download's end can check another row without a refresh of the screen.
        radio.setOnCheckedChangeListener { _, _ -> reportCheck() }
        rows.bind(model, ModelRowBinder.Views(row, row.subtitle(), progress, radio, action, delete), suggested)
        reportCheck()
        onRefresh {
            rows.update(model)
            reportCheck()
        }
        return row
    }

    /**
     * TalkBack reads [row] as a button. For the rows of the main screen and the assistant that
     * open or do something; [markCheckable] replaces it on a row that gains a check. Returns [row].
     */
    protected fun <V : View> reportAsButton(row: V): V = row.apply {
        if (accessibilityDelegate !== ButtonRole) accessibilityDelegate = ButtonRole
    }

    private object ButtonRole : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = Button::class.java.name
        }
    }

    // --- Keep running ---

    /**
     * The detected maker's steps, numbered, each subtitle set on every refresh from its status;
     * then the maker's recents note, if any, and the closing note (docs/specs/08-phone-makers.md).
     */
    protected fun LinearLayout.addKeepRunningSteps() {
        val entry = KeepRunningScreens.current()
        entry.steps.forEachIndexed { index, step ->
            // Starts with the how-to, so the subtitle is visible before the first refresh.
            val stepRow = settingsRow(title = "${index + 1}. ${getString(step.title)}", subtitle = getString(step.howTo)) {
                KeepRunningScreens.open(this@SettingsScreen, step)
            }
            val howToLine = stepRow.subtitle()
            // Read on every refresh, so coming back from the system screen shows the new state.
            onRefresh { howToLine.text = text(KeepRunning.subtitle(KeepRunningScreens.status(this@SettingsScreen, step), step.howTo)) }
            addView(stepRow)
        }
        KeepRunning.recentsNote(entry.recentsLock)?.let { addView(note(getString(it))) }
        addView(note(text(KeepRunning.closingNote(entry.label))))
    }

    // --- The cleanup example ---

    /** What the style in question makes of the example; it goes into [exampleBar], and [addExample] fills it. */
    protected fun exampleText(): TextView = TextView(this).apply {
        setTextAppearance(MR.style.TextAppearance_Material3_BodyMedium)
        setTextColor(attrColor(MR.attr.colorOnPrimaryContainer))
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    /** Below the page, so the result stays in sight whichever setting is changed. */
    protected fun exampleBar(result: TextView): View = vertical(dp(32), dp(12)).apply {
        setBackgroundColor(attrColor(MR.attr.colorPrimaryContainer))
        // Never more than about a third of a small or sideways screen.
        addView(CappedScroll(this@SettingsScreen, resources.displayMetrics.heightPixels * 35 / 100).apply { addView(result) })
    }

    /** The spoken example; [result] follows on every refresh. [settings] is null for a saved prompt. */
    protected fun LinearLayout.addExample(result: TextView, settings: () -> CleanupSettings?) {
        val said = note("")
        addView(said)
        onRefresh {
            val shown = settings()
            val text = if (shown == null) getString(R.string.a_saved_prompt_is_sent_as)
                else getString(R.string.you_get, StyleExample.result(shown))
            // Set only when it changed, or TalkBack reads it again on every refresh.
            if (result.text.toString() != text) result.text = text
            val sentence = getString(R.string.example_you_say, StyleExample.said(shown ?: CleanupSettings()))
            said.text = sentence
            said.isVisible = shown != null
        }
    }

    // --- Views and helpers ---

    protected fun note(text: String): TextView = TextView(this).apply {
        setTextAppearance(MR.style.TextAppearance_Material3_BodySmall)
        setTextColor(attrColor(MR.attr.colorOnSurfaceVariant))
        setPadding(dp(32), dp(8), dp(32), dp(8))
        this.text = text
    }

    protected fun sectionHeader(title: String): TextView = TextView(this).apply {
        setTextAppearance(MR.style.TextAppearance_Material3_TitleSmall)
        setTextColor(attrColor(androidx.appcompat.R.attr.colorPrimary))
        setPadding(dp(32), dp(24), dp(32), dp(8))
        text = title
        ViewCompat.setAccessibilityHeading(this, true)
    }

    /**
     * An outlined field: [label] floats above it, [placeholder] shows while it is empty. (A hint
     * on the EditText itself would be drawn over the label.)
     */
    protected fun textField(
        label: String, placeholder: String? = null, field: TextInputEditText.() -> Unit = {},
    ): TextInputLayout {
        val outlined = TextInputLayout(this, null, MR.attr.textInputOutlinedStyle)
        outlined.hint = label
        outlined.placeholderText = placeholder
        // The layout's context carries the outlined style's theme overlay.
        val editor = TextInputEditText(outlined.context).apply(field)
        outlined.addView(editor, LinearLayout.LayoutParams(LP_MATCH, LP_WRAP))
        return outlined
    }

    protected val TextInputLayout.input: TextInputEditText get() = editText as TextInputEditText

    /** Masked, kept out of the keyboard's memory and autofill; starts with [draft], never with the saved key. */
    protected fun TextInputEditText.asKeyField(draft: String = "") {
        imeOptions = IME_FLAG_NO_PERSONALIZED_LEARNING
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        // Masking last, and no setSingleLine after it, which would show the key. A password field is one line.
        inputType = TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_PASSWORD
        // Not the monospace a password field would switch to.
        typeface = Typeface.DEFAULT
        setText(draft)
        setSelection(draft.length)
    }

    protected fun storedAddress(): String = prefs().getString(CUSTOM_BASE_URL_PREF, null).orEmpty()

    protected fun savedKey(provider: CloudProvider): String = cleanApiKey(prefs().getString(provider.keyPref, null).orEmpty())

    /** A dialog's custom view: [views] stacked with the dialog's side padding. */
    protected fun dialogContent(vararg views: View): LinearLayout =
        vertical(dp(24), dp(8)).apply { views.forEach(::addView) }

    /** A rounded fill, for cards that aren't rows. */
    protected fun rounded(color: Int, radiusDp: Int): Drawable = GradientDrawable().apply {
        cornerRadius = dp(radiusDp).toFloat()
        setColor(color)
    }

    protected fun vertical(padH: Int, padV: Int = padH): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(padH, padV, padH, padV)
    }

    protected fun dp(n: Int): Int = (n * resources.displayMetrics.density + 0.5f).toInt()

    protected fun hasPerm(p: String): Boolean =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    /** A color of the theme (wallpaper colors where the phone has them); never a fixed value. */
    protected fun attrColor(attr: Int): Int = MaterialColors.getColor(this, attr, javaClass.simpleName)

    /** A dimension of the theme, such as the toolbar's height. */
    private fun themeSize(attr: Int): Int {
        val value = TypedValue()
        theme.resolveAttribute(attr, value, true)
        return value.getDimension(resources.displayMetrics).toInt()
    }

    protected fun prefs(): SharedPreferences = Prefs.of(this)

    /**
     * Asks for the microphone with [requestCode], one of the `REQUEST_MIC_*` codes: the result
     * handler tells a tap on a row ([REQUEST_MIC_ROW]) from the request a screen makes by itself.
     */
    protected fun requestMicrophone(requestCode: Int) =
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), requestCode)

    protected fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    protected fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.no_browser_installed))
        }
    }

    // --- Custom server: its key and the local-network permission ---

    /**
     * Asks before the custom key goes to another server ([customKeyNeedsConfirmation] decides
     * when): [decided] gets true for "Remove key", false for "Keep key". Back or a tap outside
     * calls nothing, so nothing is saved. No tag: a recreated screen shows the address again,
     * not this question. Returns the dialog, so a caller can tell whether it is still open.
     */
    protected fun askAboutCustomKey(oldAddress: String, newAddress: String, decided: (removeKey: Boolean) -> Unit): AlertDialog {
        val oldHost = customAddressHost(oldAddress).orEmpty()
        val newHost = customAddressHost(newAddress)
        return showDialog(MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.remove_the_saved_api_key))
            .setMessage(if (newHost == null) getString(R.string.keep_key_same_server, oldHost) else getString(R.string.keep_key_new_server, oldHost, newHost))
            .setPositiveButton(getString(R.string.remove_key)) { _, _ -> decided(true) }
            .setNegativeButton(getString(R.string.keep_key)) { _, _ -> decided(false) }
            .create())
    }

    /**
     * Android 17 blocks connections into the local network without `ACCESS_LOCAL_NETWORK`. Asked
     * for when a custom server address that looks local is saved, not before anyone needs it.
     */
    protected fun requestLocalNetworkFor(rawAddress: String) {
        if (Build.VERSION.SDK_INT < 37 || !looksLikeLocalNetwork(normalizeBaseUrl(rawAddress))) return
        if (hasPerm(Manifest.permission.ACCESS_LOCAL_NETWORK)) return
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_LOCAL_NETWORK), REQUEST_LOCAL_NETWORK)
    }

    /**
     * A list [tallest] pixels tall, or less when its parent offers less (a dialog in landscape or split
     * screen): it keeps its height while a filter shortens it, and never pushes the dialog off screen.
     */
    private class FittedList(context: Context, private val tallest: Int) : ListView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cappedHeight(heightMeasureSpec, tallest), MeasureSpec.EXACTLY))
        }
    }

    companion object Layout {
        const val LP_MATCH: Int = LinearLayout.LayoutParams.MATCH_PARENT
        const val LP_WRAP: Int = LinearLayout.LayoutParams.WRAP_CONTENT

        /** Permission request codes, one per request, so each result is matched to the request that asked. */
        const val REQUEST_MIC_ON_LAUNCH: Int = 1
        const val REQUEST_NOTIFICATIONS: Int = 2
        const val REQUEST_LOCAL_NETWORK: Int = 3
        const val REQUEST_MIC_ROW: Int = 4

        private const val PICKER_LIST_DP = 300
        private const val CANCEL = R.string.cancel
    }
}

/**
 * The height a view at most [cap] pixels tall takes from [heightSpec]: [cap] when the parent sets no
 * limit, else the smaller of [cap] and what the parent offers, so a dialog never runs off screen.
 */
internal fun cappedHeight(heightSpec: Int, cap: Int): Int {
    val offered = View.MeasureSpec.getSize(heightSpec)
    return if (View.MeasureSpec.getMode(heightSpec) == View.MeasureSpec.UNSPECIFIED) cap else minOf(cap, offered)
}

/** A scroll that wraps its content but is at most [cap] pixels tall, and at most what its parent offers. */
internal class CappedScroll(context: Context, private val cap: Int) : NestedScrollView(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cappedHeight(heightMeasureSpec, cap), MeasureSpec.AT_MOST))
    }
}

/** Android 16 replaced the boolean checked state with a three-state one; older versions have only the boolean. */
private fun setNodeChecked(info: AccessibilityNodeInfo, checked: Boolean) {
    if (Build.VERSION.SDK_INT >= 36) {
        info.setChecked(if (checked) AccessibilityNodeInfo.CHECKED_STATE_TRUE else AccessibilityNodeInfo.CHECKED_STATE_FALSE)
    } else {
        @Suppress("DEPRECATION")
        info.isChecked = checked
    }
}
