package io.github.oorgalorg.budgie

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.core.content.edit
import io.github.oorgalorg.budgie.Prefs.language
import io.github.oorgalorg.budgie.Prefs.translationLanguages

/**
 * The target languages offered on the arc when the button is held, in the order they were picked,
 * and the provider and model that translate (the ones AI cleanup uses).
 */
class TranslationSettingsActivity : SettingsScreen() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setScreen("Translation") {
            val status = settingsRow("How it works", "")
            val statusSub = status.subtitle()
            onRefresh {
                statusSub.visibility = View.VISIBLE
                statusSub.text = statusText()
            }
            addView(status)

            addView(sectionHeader("Translation service"))
            addView(providerRow(CloudTask.POST_PROCESSING, "Cleanup and translation provider"))
            addView(modelRow(CloudTask.POST_PROCESSING, "Cleanup and translation model"))
            addView(geminiThinkingRow())
            addView(note(
                "These rows change the same service as AI cleanup. Google Gemini, Claude and the other " +
                    "providers clean up and translate with the model you pick here. Add the API key " +
                    "under More settings, then API keys."
            ))

            addView(sectionHeader("Languages on the arc"))
            addView(note(
                "Pick up to ${Translation.MAX_LANGUAGES}. They appear in this order around the button. " +
                    "Your own language (set on the main screen) is left out."
            ))
            for ((code, name) in Prefs.LANGUAGES.filter { it.first.isNotEmpty() }) {
                addView(toggleRow(
                    name, "",
                    get = { code in prefs().translationLanguages() },
                ) { on ->
                    val current = prefs().translationLanguages()
                    val updated = Translation.toggle(current, code)
                    if (on && updated == current) {
                        Toast.makeText(this@TranslationSettingsActivity,
                            "At most ${Translation.MAX_LANGUAGES} languages fit on the arc", Toast.LENGTH_SHORT).show()
                    }
                    prefs().edit { putString(Prefs.TRANSLATION_LANGUAGES, updated.joinToString(",")) }
                })
            }
        }
    }

    private fun statusText(): String {
        val selected = prefs().translationLanguages()
        val order = if (selected.isEmpty()) "No languages picked yet."
            else "On the arc: " + selected.joinToString(", ") { Translation.languageName(it) } + "."
        val spoken = prefs().language().takeIf { it.isNotEmpty() }?.let { " from ${Translation.languageName(it)}" }.orEmpty()
        val method = when {
            prefs().postProcessingTarget().isConfigured ->
                "The cleanup and translation model translates$spoken into the language you pick."
            LocalTranscriber.whisperTranslators(this).isNotEmpty() ->
                "No cleanup and translation provider is set up, so only English is offered: an installed Whisper model " +
                    "translates offline. Add an API key to translate into other languages."
            else ->
                "Needs a cleanup and translation provider (API key), or Whisper Base or Small for English only."
        }
        return "Hold the button until the ring is full, slide your thumb onto a language and let go. " +
            "Your dictation is transcribed as usual, then translated.\n\n$method\n\n$order"
    }
}
