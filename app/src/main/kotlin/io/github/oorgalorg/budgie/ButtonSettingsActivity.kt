package io.github.oorgalorg.budgie

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.PowerManager
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import io.github.oorgalorg.budgie.Prefs.overlayKeyboardOnly
import io.github.oorgalorg.budgie.Prefs.translationLanguages
import java.util.Locale
import kotlin.math.roundToInt

/** "Button and hot bar": the service, when the button shows, what the hot bar remembers, and feedback. */
internal class ButtonSettingsActivity : StatusScreen() {

    /** Battery Saver turned on or off from the shade while this screen is open: the Vibrate text follows. */
    private val powerSaveChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = refresh()
    }

    override fun buildScreen(savedInstanceState: Bundle?) {
        setScreen("Button and hot bar") {
            addView(reportAsButton(valueRow(
                "Floating button", R.drawable.ic_sym_accessibility_new, { serviceRowSubtitle(service.shown(service.state())) },
            ) { openDisclosure() }))
            val showOptions = listOf(
                Pair(Prefs.OVERLAY_KEYBOARD, "Only while typing in a text field"),
                Pair(Prefs.OVERLAY_ALWAYS, "Always"),
            )
            addView(choiceRow(
                "Show the button", showOptions, R.drawable.ic_sym_touch_app,
                // Any value but "keyboard" shows the button always, as the service reads it.
                current = { if (prefs().overlayKeyboardOnly()) Prefs.OVERLAY_KEYBOARD else Prefs.OVERLAY_ALWAYS },
                onPick = { mode -> prefs().edit { put(Prefs.OVERLAY_MODE, mode) } },
            ))
            addView(note(
                "The button shows while a text field is focused, even if you close the keyboard. It never shows " +
                    "over password fields or on the lock screen. While recording, transcribing or offering a " +
                    "retry, it stays visible. If it never shows in an app, choose \"Always\"."
            ))
            val screens = OverlayDisplays.screens(this@ButtonSettingsActivity)
            val screenChoices = OverlayDisplays.choices(screens)
            if (screenChoices.size > 1) {
                addView(choiceRow(
                    "Screen", screenChoices, R.drawable.ic_sym_touch_app,
                    current = { prefs()[Prefs.BUTTON_DISPLAY] },
                    onPick = { name -> prefs().edit { put(Prefs.BUTTON_DISPLAY, name) } },
                    unknownLabel = "Main screen",
                ))
                addView(note(
                    "The floating button shows on this screen. Drag moves it on that screen only. " +
                        "If that screen is gone, the button returns to the main screen."
                ))
            }
            addView(reportAsButton(navRow("App by app", AppsActivity::class.java, R.drawable.ic_sym_tune) { AppFilter.from(prefs()).summary() }))

            addView(sectionHeader("Hot bar"))
            addView(note(
                "The hot bar opens when you hold the button. Budgie can remember what you pick on it. " +
                    "Remembered picks apply when you hold the button, and to every dictation if cleanup is set to Always."
            ))
            addView(rememberRow("Remember the style I pick", R.drawable.ic_sym_auto_awesome, Prefs.REMEMBER_STYLE))
            addView(rememberRow("Remember the tone I pick", R.drawable.ic_sym_edit_note, Prefs.REMEMBER_TONE))
            addView(rememberRow("Remember the language I pick", R.drawable.ic_sym_translate, Prefs.REMEMBER_LANGUAGE))
            addView(note(
                "With \"${Remember.EVERYWHERE.label}\", a style or tone you pick also becomes the one on the Cleanup " +
                    "screen. As spoken always counts for one dictation."
            ))
            val language = valueRow("Language in use", R.drawable.ic_sym_language, {
                "${Translation.languageName(languageEverywhere().orEmpty())}, in every app. Tap to stop translating."
            }) {
                prefs().edit { put(Prefs.HOT_BAR_LANGUAGE, null) }
                refresh()
            }
            onRefresh { language.isVisible = languageEverywhere() != null }
            addView(language)
            val holdNames = listOf("Short", "Normal", "Long")
            addView(choiceRow(
                "Hold time", OverlaySizes.HOLD_CHOICES.zip(holdNames) { ms, name -> ms to "$name (${ms / 1000.0} s)" },
                R.drawable.ic_sym_timer,
                current = { OverlaySizes.holdMs(prefs()[Prefs.HOLD_MS]).toInt() },
                onPick = { ms -> prefs().edit { put(Prefs.HOLD_MS, ms) } },
            ))
            addView(note(
                "How long you hold the button before the hot bar opens. The ring around the button fills in this time."
            ))
            val stepOptions = Perch.STEP_CHOICES.map { dp ->
                Pair(dp, when (dp) {
                    32 -> "Short (32 dp)"
                    56 -> "Long (56 dp)"
                    else -> "Medium (40 dp)"
                })
            }
            addView(choiceRow(
                "Slide distance", stepOptions, R.drawable.ic_sym_touch_app,
                current = { Perch.stepDp(prefs()[Prefs.PERCH_STEP_DP]) },
                onPick = { dp -> prefs().edit { put(Prefs.PERCH_STEP_DP, dp) } },
            ))
            addView(note(
                "How far you slide to move to the next hot bar option. A longer slide is easier to stop on the name you want."
            ))
            val sizeNames = listOf("Default", "Large", "Larger", "Largest")
            addView(choiceRow(
                "Text size", Perch.TEXT_CHOICES.zip(sizeNames) { percent, name -> percent to "$name ($percent%)" },
                R.drawable.ic_sym_spellcheck, Prefs.PERCH_TEXT_PERCENT,
            ))
            addView(note(
                "The size of the hot bar text and the label beside the button. Larger rows show fewer options at a time. " +
                    "Slide on to see the others. Android's font size and Bold text settings also apply."
            ))
            addView(reportAsButton(navRow("Styles and tones on it", CleanupPromptsActivity::class.java, R.drawable.ic_sym_auto_awesome) {
                CleanupPrompts.selectedStyleAndTone(prefs())
            }))
            addView(reportAsButton(navRow("Languages on it", TranslationSettingsActivity::class.java, R.drawable.ic_sym_translate) {
                prefs().translationLanguages().joinToString(", ") { Translation.languageName(it) }.ifEmpty { "None picked" }
            }))

            addView(sectionHeader("Look of the button"))
            val sizeOptions = OverlaySizes.BUTTON_CHOICES.zip(listOf("Normal", "Large", "Extra large")) { dp, name -> dp to "$name ($dp dp)" }
            addView(choiceRow(
                "Button size", sizeOptions, R.drawable.ic_sym_crop_free,
                current = { OverlaySizes.buttonDp(prefs()[Prefs.BUTTON_SIZE_DP]) },
                onPick = { dp -> prefs().edit { put(Prefs.BUTTON_SIZE_DP, dp) } },
            ))
            addView(note("The ring around the button grows with it."))
            for (state in PaintedState.entries) addView(lookRow(state))
            addView(note(
                "The ring around the button and the glowing screen edge use these colors too, always solid. While Budgie " +
                    "transcribes or offers a retry, the button is solid and keeps its own colors. A recording with " +
                    "AI cleanup also shows a sparkle on the button."
            ))
            addView(switchRow(
                "Outline", "A thin black or white ring around the button, so you see it on any background.",
                Prefs.BUTTON_OUTLINE, R.drawable.ic_sym_brightness_high,
            ))
            addView(switchRow(
                "Show the state in words",
                "A label beside the button says Recording, Recording with cleanup, Working or Tap to retry.",
                Prefs.BUTTON_STATE_WORDS, R.drawable.ic_sym_spellcheck,
            ))
            addView(switchRow(
                "Animations", "The budgie moves and the hot bar unfolds. The ring that shows how long to hold always fills.",
                Prefs.ANIMATIONS, R.drawable.ic_sym_auto_awesome,
            ))

            addView(sectionHeader("Feedback"))
            val vibrate = switchRow("Vibrate", VIBRATE_NOTE, Prefs.HAPTICS, R.drawable.ic_sym_vibration)
            val vibrateNote = vibrate.subtitle()
            onRefresh {
                // Android mutes app vibrations under Battery Saver; without this the switch looks broken.
                val saving = getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
                vibrateNote.text = if (saving) VIBRATE_MUTED else VIBRATE_NOTE
            }
            addView(vibrate)

            val glowOptions = listOf(0 to "Off") +
                OverlaySizes.GLOW_CHOICES.zip(listOf("Thin", "Wide")) { dp, name -> dp to "$name ($dp dp)" }
            addView(choiceRow(
                "Glowing screen edge", glowOptions, R.drawable.ic_sym_crop_free,
                current = { if (prefs()[Prefs.EDGE_GLOW]) OverlaySizes.glowDp(prefs()[Prefs.EDGE_GLOW_WIDTH_DP]) else 0 },
                onPick = { dp ->
                    prefs().edit {
                        put(Prefs.EDGE_GLOW, dp != 0)
                        if (dp != 0) put(Prefs.EDGE_GLOW_WIDTH_DP, dp)
                    }
                },
            ))
            addView(note(
                "While recording, the screen edges glow in the button's color, so you see it even " +
                    "when your thumb covers the button."
            ))

            addView(sectionHeader("If the button disappears"))
            addView(reportAsButton(navRow(
                "Keep running", "Background and battery settings for ${KeepRunningScreens.current().label}",
                KeepRunningActivity::class.java, R.drawable.ic_sym_battery_full,
            )))

            addView(sectionHeader("How the text gets in"))
            addView(note(
                "On Android 13 and later, Budgie types the text into the focused field the way a keyboard does. " +
                    "Where that isn't possible, it writes the text at the cursor, and pastes it from the clipboard " +
                    "only as a last resort. Copied text is marked sensitive, so Android hides it in the clipboard " +
                    "preview. If you switch to another app or field while Budgie transcribes, the text is only " +
                    "copied. Text dictated in a password field is never typed or copied."
            ))
        }
    }

    /** A row with the button as it looks in [state]; a tap opens [pickLook]. */
    private fun lookRow(state: PaintedState): LinearLayout {
        val preview = buttonPreview()
        val row = reportAsButton(settingsRow(state.title, " ", preview) { pickLook(state) })
        val subtitle = row.subtitle()
        onRefresh {
            val color = state.customColor(prefs())
            val opacity = state.opacity(prefs())
            paint(preview, state, color, opacity)
            subtitle.text = lookText(color, opacity)
        }
        return row
    }

    private fun lookText(color: Int?, opacity: Int): String {
        val name = color?.let { String.format(Locale.ROOT, "#%06X", it and 0xFFFFFF) } ?: "Default color"
        return "$name, $opacity% opacity"
    }

    private fun buttonPreview() = ImageView(this).apply {
        setImageResource(R.drawable.ic_budgie)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        minimumWidth = dp(44)
        minimumHeight = dp(44)
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun paint(preview: ImageView, state: PaintedState, custom: Int?, opacity: Int) {
        val palette = OverlayColors.from(this)
        (preview.background as GradientDrawable).setColor(fillOf(state.tone, palette, custom))
        preview.setColorFilter(glyphOf(state.tone, palette, custom))
        preview.alpha = opacity / 100f
    }

    /**
     * Color and opacity for [state]. [args] holds what is picked so far, so a rotation keeps it: the
     * hue, saturation and brightness, whether they were touched (else the default stays), the opacity.
     */
    private fun pickLook(state: PaintedState, args: Bundle = lookArgs(state)) {
        val hsv = args.getFloatArray(HSV) ?: return
        val preview = buttonPreview()
        val chart = HueChartView(this)
        val brightness = percentSlider("Brightness", 0, (hsv[2] * 100).roundToInt())
        val opacity = percentSlider("Opacity", PaintedState.MIN_OPACITY, args.getInt(OPACITY))
        fun custom(): Int? = if (args.getBoolean(PICKED)) Color.HSVToColor(hsv) else null
        fun show() = paint(preview, state, custom(), args.getInt(OPACITY))
        fun colorPicked() {
            hsv[0] = chart.hue
            hsv[1] = chart.saturation
            hsv[2] = brightness.value / 100
            args.putBoolean(PICKED, true)
            show()
        }
        chart.show(hsv[0], hsv[1])
        chart.onPick = {
            // A dark color to start from would hide what the chart does.
            if (brightness.value == 0f) brightness.value = 100f
            colorPicked()
        }
        brightness.addOnChangeListener { _, _, fromUser -> if (fromUser) colorPicked() }
        opacity.addOnChangeListener { _, value, _ ->
            args.putInt(OPACITY, value.roundToInt())
            show()
        }
        show()
        val content = dialogContent().apply {
            addView(preview, LinearLayout.LayoutParams(dp(56), dp(56)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(16)
            })
            addView(chart, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(160)).apply { bottomMargin = dp(16) })
            for (slider in listOf(brightness, opacity)) {
                addView(note(slider.contentDescription.toString()).apply {
                    setPadding(0, 0, 0, 0)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
                addView(slider)
            }
        }
        fun save(color: Int?, percent: Int) {
            prefs().edit { state.save(this, color, percent) }
            refresh()
        }
        showDialog(
            MaterialAlertDialogBuilder(this)
                .setTitle(state.title)
                .setView(NestedScrollView(this).apply { addView(content) })
                .setPositiveButton("Save") { _, _ -> save(custom(), args.getInt(OPACITY)) }
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Use default") { _, _ -> save(null, 100) }
                .create(),
            DialogTags.BUTTON_LOOK, args,
        )
    }

    private fun lookArgs(state: PaintedState): Bundle {
        val hsv = FloatArray(3)
        val custom = state.customColor(prefs())
        Color.colorToHSV(fillOf(state.tone, OverlayColors.from(this), custom), hsv)
        return bundleOf(
            DialogTags.ARG_ID to state.name, HSV to hsv, PICKED to (custom != null), OPACITY to state.opacity(prefs()),
        )
    }

    private fun percentSlider(name: String, from: Int, now: Int) = Slider(this).apply {
        contentDescription = name
        valueFrom = from.toFloat()
        valueTo = 100f
        value = now.toFloat().coerceIn(valueFrom, valueTo)
        setLabelFormatter { "${it.roundToInt()}%" }
    }

    override fun reopenDialog(tag: String, args: Bundle) {
        if (tag != DialogTags.BUTTON_LOOK) return super.reopenDialog(tag, args)
        val state = PaintedState.entries.firstOrNull { it.name == args.getString(DialogTags.ARG_ID) } ?: return
        pickLook(state, args)
    }

    private fun rememberRow(title: String, icon: Int, pref: StringPref) = choiceRow(
        title, Remember.entries.map { it to it.label }, icon,
        current = { Remember.of(prefs()[pref]) }, onPick = { how -> prefs().edit { put(pref, how.stored) } },
    )

    /** The language every dictation is translated into, or null. */
    private fun languageEverywhere(): String? =
        prefs()[Prefs.HOT_BAR_LANGUAGE].takeIf { HotBar.languageMode(prefs()) == Remember.EVERYWHERE }

    override fun onResume() {
        // Registered only while the screen is in front.
        ContextCompat.registerReceiver(
            this, powerSaveChanges, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        super.onResume()
    }

    override fun onPause() {
        unregisterReceiver(powerSaveChanges)
        super.onPause()
    }

    private companion object Texts {
        const val HSV = "hsv"
        const val PICKED = "picked"
        const val OPACITY = "opacity"

        const val VIBRATE_NOTE = "Click when recording starts and stops, double pulse for AI cleanup, long buzz " +
            "when discarding. Battery Saver mutes it."
        const val VIBRATE_MUTED = "Muted while Battery Saver is on: Android silences app vibrations to save " +
            "battery. Turn Battery Saver off to feel the clicks again."
    }
}
