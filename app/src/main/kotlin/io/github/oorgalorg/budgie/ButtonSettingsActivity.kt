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
        setScreen(getString(R.string.button_and_hot_bar)) {
            addView(reportAsButton(valueRow(
                getString(R.string.floating_button), R.drawable.ic_sym_accessibility_new, { text(serviceRowSubtitle(service.shown(service.state()))) },
            ) { openDisclosure() }))
            val showOptions = listOf(
                Pair(Prefs.OVERLAY_KEYBOARD, getString(R.string.only_while_typing_in_a)),
                Pair(Prefs.OVERLAY_ALWAYS, getString(R.string.always)),
            )
            addView(choiceRow(
                getString(R.string.show_the_button), showOptions, R.drawable.ic_sym_touch_app,
                // Any value but "keyboard" shows the button always, as the service reads it.
                current = { if (prefs().overlayKeyboardOnly()) Prefs.OVERLAY_KEYBOARD else Prefs.OVERLAY_ALWAYS },
                onPick = { mode -> prefs().edit { put(Prefs.OVERLAY_MODE, mode) } },
            ))
            addView(note(
                getString(R.string.the_button_shows_while_a)
            ))
            val screens = OverlayDisplays.screens(this@ButtonSettingsActivity)
            val screenChoices = OverlayDisplays.choices(screens)
            if (screenChoices.size > 1) {
                addView(choiceRow(
                    getString(R.string.screen), screenChoices.map { (key, name) -> key to text(name) }, R.drawable.ic_sym_touch_app,
                    current = { prefs()[Prefs.BUTTON_DISPLAY] },
                    onPick = { name -> prefs().edit { put(Prefs.BUTTON_DISPLAY, name) } },
                    unknownLabel = getString(R.string.main_screen),
                ))
                addView(note(
                    getString(R.string.the_floating_button_shows_on)
                ))
            }
            addView(reportAsButton(navRow(getString(R.string.app_by_app), AppsActivity::class.java, R.drawable.ic_sym_tune) { text(AppFilter.from(prefs()).summary()) }))

            addView(sectionHeader(getString(R.string.hot_bar)))
            addView(note(
                getString(R.string.the_hot_bar_opens_when)
            ))
            addView(rememberRow(getString(R.string.remember_the_style_i_pick), R.drawable.ic_sym_auto_awesome, Prefs.REMEMBER_STYLE))
            addView(rememberRow(getString(R.string.remember_the_tone_i_pick), R.drawable.ic_sym_edit_note, Prefs.REMEMBER_TONE))
            addView(rememberRow(getString(R.string.remember_the_language_i_pick), R.drawable.ic_sym_translate, Prefs.REMEMBER_LANGUAGE))
            addView(note(
                getString(R.string.with_a_style_or_tone, getString(Remember.EVERYWHERE.label))
            ))
            val language = valueRow(getString(R.string.language_in_use), R.drawable.ic_sym_language, {
                getString(R.string.in_every_app_tap_to, text(UiText.Language(languageEverywhere().orEmpty())))
            }) {
                prefs().edit { put(Prefs.HOT_BAR_LANGUAGE, null) }
                refresh()
            }
            onRefresh { language.isVisible = languageEverywhere() != null }
            addView(language)
            val holdNames = listOf(getString(R.string.length_short), getString(R.string.size_normal), getString(R.string.length_long))
            addView(choiceRow(
                getString(R.string.hold_time), OverlaySizes.HOLD_CHOICES.zip(holdNames) { ms, name -> ms to "$name (${ms / 1000.0} s)" },
                R.drawable.ic_sym_timer,
                current = { OverlaySizes.holdMs(prefs()[Prefs.HOLD_MS]).toInt() },
                onPick = { ms -> prefs().edit { put(Prefs.HOLD_MS, ms) } },
            ))
            addView(note(
                getString(R.string.how_long_you_hold_the)
            ))
            val stepOptions = Perch.STEP_CHOICES.map { dp ->
                Pair(dp, when (dp) {
                    32 -> getString(R.string.short_32_dp)
                    56 -> getString(R.string.long_56_dp)
                    else -> getString(R.string.medium_40_dp)
                })
            }
            addView(choiceRow(
                getString(R.string.slide_distance), stepOptions, R.drawable.ic_sym_touch_app,
                current = { Perch.stepDp(prefs()[Prefs.PERCH_STEP_DP]) },
                onPick = { dp -> prefs().edit { put(Prefs.PERCH_STEP_DP, dp) } },
            ))
            addView(note(
                getString(R.string.how_far_you_slide_to)
            ))
            val sizeNames = listOf(getString(R.string.size_default), getString(R.string.large), getString(R.string.larger), getString(R.string.largest))
            addView(choiceRow(
                getString(R.string.text_size), Perch.TEXT_CHOICES.zip(sizeNames) { percent, name -> percent to "$name ($percent%)" },
                R.drawable.ic_sym_spellcheck, Prefs.PERCH_TEXT_PERCENT,
            ))
            addView(note(
                getString(R.string.the_size_of_the_hot)
            ))
            addView(reportAsButton(navRow(getString(R.string.styles_and_tones_on_it), CleanupPromptsActivity::class.java, R.drawable.ic_sym_auto_awesome) {
                text(CleanupPrompts.selectedStyleAndTone(prefs()))
            }))
            addView(reportAsButton(navRow(getString(R.string.languages_on_it), TranslationSettingsActivity::class.java, R.drawable.ic_sym_translate) {
                prefs().translationLanguages().joinToString(", ") { text(UiText.Language(it)) }.ifEmpty { getString(R.string.none_picked) }
            }))

            addView(sectionHeader(getString(R.string.look_of_the_button)))
            val sizeOptions = OverlaySizes.BUTTON_CHOICES.zip(listOf(getString(R.string.size_normal), getString(R.string.large), getString(R.string.extra_large))) { dp, name -> dp to getString(R.string.name_and_dp, name, dp) }
            addView(choiceRow(
                getString(R.string.button_size), sizeOptions, R.drawable.ic_sym_crop_free,
                current = { OverlaySizes.buttonDp(prefs()[Prefs.BUTTON_SIZE_DP]) },
                onPick = { dp -> prefs().edit { put(Prefs.BUTTON_SIZE_DP, dp) } },
            ))
            addView(note(getString(R.string.the_ring_around_the_button)))
            for (state in PaintedState.entries) addView(lookRow(state))
            addView(note(
                getString(R.string.the_ring_around_the_button_and)
            ))
            addView(switchRow(
                getString(R.string.outline), getString(R.string.a_thin_black_or_white),
                Prefs.BUTTON_OUTLINE, R.drawable.ic_sym_brightness_high,
            ))
            addView(switchRow(
                getString(R.string.show_the_state_in_words),
                getString(R.string.a_label_beside_the_button),
                Prefs.BUTTON_STATE_WORDS, R.drawable.ic_sym_spellcheck,
            ))
            addView(switchRow(
                getString(R.string.animations), getString(R.string.the_budgie_moves_and_the),
                Prefs.ANIMATIONS, R.drawable.ic_sym_auto_awesome,
            ))

            addView(sectionHeader(getString(R.string.feedback)))
            val vibrate = switchRow(getString(R.string.vibrate), getString(R.string.click_when_recording_starts_and), Prefs.HAPTICS, R.drawable.ic_sym_vibration)
            val vibrateNote = vibrate.subtitle()
            onRefresh {
                // Android mutes app vibrations under Battery Saver; without this the switch looks broken.
                val saving = getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
                vibrateNote.text = getString(if (saving) R.string.muted_while_battery_saver_is else R.string.click_when_recording_starts_and)
            }
            addView(vibrate)

            val glowOptions = listOf(0 to getString(R.string.off)) +
                OverlaySizes.GLOW_CHOICES.zip(listOf(getString(R.string.thin), getString(R.string.wide))) { dp, name -> dp to getString(R.string.name_and_dp, name, dp) }
            addView(choiceRow(
                getString(R.string.glowing_screen_edge), glowOptions, R.drawable.ic_sym_crop_free,
                current = { if (prefs()[Prefs.EDGE_GLOW]) OverlaySizes.glowDp(prefs()[Prefs.EDGE_GLOW_WIDTH_DP]) else 0 },
                onPick = { dp ->
                    prefs().edit {
                        put(Prefs.EDGE_GLOW, dp != 0)
                        if (dp != 0) put(Prefs.EDGE_GLOW_WIDTH_DP, dp)
                    }
                },
            ))
            addView(note(
                getString(R.string.while_recording_the_screen_edges)
            ))

            addView(sectionHeader(getString(R.string.if_the_button_disappears)))
            addView(reportAsButton(navRow(
                getString(R.string.keep_running), getString(R.string.background_and_battery_settings_for, getString(KeepRunningScreens.current().label)),
                KeepRunningActivity::class.java, R.drawable.ic_sym_battery_full,
            )))

            addView(sectionHeader(getString(R.string.how_the_text_gets_in)))
            addView(note(
                getString(R.string.on_android_13_and_later)
            ))
        }
    }

    /** A row with the button as it looks in [state]; a tap opens [pickLook]. */
    private fun lookRow(state: PaintedState): LinearLayout {
        val preview = buttonPreview()
        val row = reportAsButton(settingsRow(getString(state.title), " ", preview) { pickLook(state) })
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
        val name = color?.let { String.format(Locale.ROOT, "#%06X", it and 0xFFFFFF) } ?: getString(R.string.default_color)
        return getString(R.string.name_and_opacity, name, opacity)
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
        val brightness = percentSlider(getString(R.string.brightness), 0, (hsv[2] * 100).roundToInt())
        val opacity = percentSlider(getString(R.string.opacity), PaintedState.MIN_OPACITY, args.getInt(OPACITY))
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
                .setPositiveButton(getString(R.string.save)) { _, _ -> save(custom(), args.getInt(OPACITY)) }
                .setNegativeButton(getString(R.string.cancel), null)
                .setNeutralButton(getString(R.string.use_default)) { _, _ -> save(null, 100) }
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
        title, Remember.entries.map { it to getString(it.label) }, icon,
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
    }
}
