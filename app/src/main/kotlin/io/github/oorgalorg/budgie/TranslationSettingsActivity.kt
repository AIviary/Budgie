package io.github.oorgalorg.budgie

import android.os.Bundle
import android.util.Log
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.isVisible
import io.github.oorgalorg.budgie.Prefs.translationLanguages
import kotlin.concurrent.thread

/**
 * The Translation screen: how it works, the service it shares with cleanup, and the target languages
 * in the order the Perch offers them (docs/specs/11-perch.md).
 */
class TranslationSettingsActivity :
    SettingsScreen() {

    /** The last answer of the Whisper lookup; null until one came. */
    private var whisperFound: Boolean? = null
    /** Main thread: only the newest lookup may write its answer. */
    private var lookupGeneration = 0
    private var statusText: TextView? = null

    override fun buildScreen(savedInstanceState: Bundle?) {
        setScreen(title = "Translation") {
            val howItWorks = settingsRow("How it works", "", icon = R.drawable.ic_sym_info)
            statusText = howItWorks.subtitle()
            // The row is built with an empty subtitle, which it hides: fill it at once.
            showStatus()
            onRefresh {
                showStatus()
                // Each refresh asks again (a model may have been installed meanwhile), only without a provider.
                if (!prefs().postProcessingTarget().isConfigured) lookUpWhisper()
            }
            addView(howItWorks)

            addView(sectionHeader("Languages"))
            addView(note("Pick up to 6. Budgie offers them in this order when you hold the button. Your own language (set under Speech to text) is left out."))
            Prefs.LANGUAGES.forEach { (code, name) ->
                // The list's "" entry means detection, which is no target.
                if (code.isEmpty()) return@forEach
                addView(toggleRow(name, "", get = { prefs().translationLanguages().contains(code) }) { on -> switchLanguage(code, on) })
            }

            addView(sectionHeader("Translated by"))
            addView(reportAsButton(navRow("Service and model", CleanupPromptsActivity::class.java, R.drawable.ic_sym_auto_awesome) {
                val target = prefs().postProcessingTarget()
                val using = target.provider?.let { "${it.label}, ${target.model}" } ?: "No service picked"
                "$using. The same as for cleanup, and set there."
            }))
        }
    }

    /** Writes the toggled list (which also drops codes this version doesn't know); a full list refuses one more. */
    private fun switchLanguage(code: String, on: Boolean) {
        val before = prefs().translationLanguages()
        val after = Translation.toggle(before, code)
        if (after == before) {
            // The row reads the pref again on refresh, so it stays off.
            if (on) toast("Only ${Translation.MAX_LANGUAGES} languages fit: switch one off first")
            return
        }
        prefs().edit { put(Prefs.TRANSLATION_LANGUAGES, after.joinToString(",")) }
    }

    private fun showStatus() {
        val view = statusText ?: return
        val prefs = prefs()
        val aiConfigured = prefs.postProcessingTarget().isConfigured
        view.text = Translation.statusText(
            prefs.translationLanguages(), prefs[Prefs.LANGUAGE], aiConfigured, whisperFound.takeUnless { aiConfigured },
        )
        // A row hides an empty subtitle when it is built; the status always has text.
        view.isVisible = view.text.isNotEmpty()
    }

    /** Reads the model folders on a background thread; nothing on the main thread does. */
    private fun lookUpWhisper() {
        val generation = ++lookupGeneration
        val context = applicationContext
        thread(name = "Budgie:whisper-lookup") {
            val found = try {
                LocalTranscriber.whisperTranslators(context).isNotEmpty()
            } catch (t: Throwable) {
                Log.w("Budgie", "Looking for a Whisper model failed", t)
                false
            }
            runOnUiThread {
                if (isDestroyed || generation != lookupGeneration) return@runOnUiThread
                whisperFound = found
                showStatus()
            }
        }
    }
}
