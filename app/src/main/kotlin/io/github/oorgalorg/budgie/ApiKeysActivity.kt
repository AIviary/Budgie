package io.github.oorgalorg.budgie

import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import androidx.core.content.edit
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** API keys of the hosted providers, and the address and key of a custom OpenAI-compatible server. */
class ApiKeysActivity : SettingsScreen() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The rows show the last characters of each key: keep them out of screenshots and recents.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        askedLocalNetwork = savedInstanceState?.getBoolean(STATE_ASKED_LOCAL_NETWORK) ?: false
        setScreen("API keys") {
            addView(sectionHeader("Hosted providers"))
            addView(keyRow(CloudProvider.OPENAI, "OpenAI API key"))
            addView(keyRow(CloudProvider.OPENROUTER, "OpenRouter API key"))
            addView(keyRow(CloudProvider.ANTHROPIC, "Anthropic API key"))
            addView(note(
                "The Anthropic key is for AI cleanup and translation with Claude; it doesn't transcribe. Create one in the " +
                    "Claude Console (platform.claude.com) under API keys."
            ))
            addView(keyRow(CloudProvider.GEMINI, "Gemini API key"))
            addView(note(
                "The Gemini key is for AI cleanup and translation with Google Gemini; it does not transcribe. " +
                    "Create a key in Google AI Studio (aistudio.google.com)."
            ))

            addView(sectionHeader("Custom server"))
            val addressRow = settingsRow("Server address", "", icon = R.drawable.ic_sym_link) { promptAddress() }
            val addressSub = addressRow.subtitle()
            onRefresh {
                val url = normalizeBaseUrl(prefs().getString(CUSTOM_BASE_URL_PREF, "").orEmpty())
                addressSub.visibility = View.VISIBLE
                addressSub.text = when {
                    url.isEmpty() -> "Not set"
                    url.startsWith("http://") -> "$url\nBlocked: Budgie only connects over https"
                    else -> url
                }
            }
            addView(addressRow)
            addView(keyRow(CloudProvider.CUSTOM, "API key (optional)"))
            addView(note(
                "Any OpenAI-compatible server, e.g. Groq (https://api.groq.com/openai/v1) or a Whisper " +
                    "server on your computer. Pick \"Custom\" as transcription or cleanup provider to use it."
            ))
        }
    }

    /**
     * Whether this visit to the screen has asked for the local network permission. The system's
     * question pauses and resumes the screen, so asking on every resume would ask again after "no".
     */
    private var askedLocalNetwork = false

    override fun onResume() {
        super.onResume()
        // A local address saved before the phone was updated to Android 17 was never asked about.
        if (!askedLocalNetwork) {
            askedLocalNetwork = true
            requestLocalNetworkFor(prefs().getString(CUSTOM_BASE_URL_PREF, "").orEmpty())
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_ASKED_LOCAL_NETWORK, askedLocalNetwork)
    }

    private fun keyRow(provider: CloudProvider, title: String) =
        settingsRow(title, "", icon = R.drawable.ic_sym_key) { promptApiKey(provider) }.also { row ->
            val sub = row.subtitle()
            onRefresh { sub.visibility = View.VISIBLE; sub.text = maskedKey(provider) }
        }

    private fun maskedKey(provider: CloudProvider): String {
        val key = prefs().getString(provider.keyPref, "") ?: ""
        return if (key.isBlank()) "Tap to set"
               else if (key.length > 7) "...${key.takeLast(4)}"
               else "...***"
    }

    /**
     * The saved key is never shown: the field starts empty and masks its input, the dialog can't
     * be screenshotted or recorded, and the keyboard is asked not to learn or autofill it.
     */
    private fun promptApiKey(provider: CloudProvider) {
        val saved = prefs().getString(provider.keyPref, "").orEmpty()
        val field = textField(if (saved.isBlank()) "Paste your API key" else "Saved key ${maskedKey(provider)} — leave empty to keep") {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            typeface = Typeface.DEFAULT // a password field would otherwise switch to monospace
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            isSingleLine = true
        }
        val input = field.input
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle("${provider.label} API key")
            .setView(dialogContent(field))
            .setPositiveButton("Save") { _, _ ->
                val key = input.text.toString().trim()
                if (key.isNotEmpty()) prefs().edit { putString(provider.keyPref, key) }
                refresh()
            }
            .setNegativeButton("Cancel", null)
        if (saved.isNotBlank()) {
            builder.setNeutralButton("Remove") { _, _ ->
                prefs().edit { remove(provider.keyPref) }
                refresh()
            }
        }
        // No tag: the dialog is closed with the screen, and the typed key is not kept anywhere.
        showDialog(builder.create().apply { window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE) })
    }

    private fun promptAddress() {
        val field = textField("Server address", placeholder = "https://api.groq.com/openai/v1") {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            setText(prefs().getString(CUSTOM_BASE_URL_PREF, ""))
        }
        val input = field.input
        input.doAfterTextChanged { field.error = null }
        val dialog = showDialog(MaterialAlertDialogBuilder(this)
            .setTitle("Server address")
            .setMessage("An https host, an address that ends in /v1, or a full /audio/transcriptions URL. Plain http is blocked.")
            .setView(dialogContent(field))
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create(), DIALOG_ADDRESS, null, input)
        // Set on the shown button: a listener given to the builder would close the dialog, and
        // with it the typed address, when the address is refused.
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.setOnClickListener {
            val address = input.text.toString().trim()
            if (normalizeBaseUrl(address).startsWith("http://", ignoreCase = true)) {
                field.error = CLEARTEXT_ADDRESS_MESSAGE
                return@setOnClickListener
            }
            prefs().edit { putString(CUSTOM_BASE_URL_PREF, address) }
            dialog.dismiss()
            requestLocalNetworkFor(address)
            refresh()
        }
    }

    override fun reopenDialog(tag: String, args: Bundle) =
        if (tag == DIALOG_ADDRESS) promptAddress() else super.reopenDialog(tag, args)

    private companion object {
        const val DIALOG_ADDRESS = "address"
        const val STATE_ASKED_LOCAL_NETWORK = "asked_local_network"
    }
}
