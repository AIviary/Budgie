package io.github.oorgalorg.budgie

import android.content.DialogInterface
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType.TYPE_CLASS_TEXT
import android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
import android.text.InputType.TYPE_TEXT_VARIATION_URI
import android.view.View.IMPORTANT_FOR_AUTOFILL_NO
import android.view.WindowManager
import android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
import android.widget.LinearLayout
import androidx.core.content.edit
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * The API keys of the hosted providers and the custom server's address and key. A saved key is
 * never shown (only its last characters), the window is kept out of screenshots, and the key
 * dialog has no tag, so a typed key never goes into saved state.
 */
internal class ApiKeysActivity : SettingsScreen() {

    /** Whether this visit has asked for local network access; kept across a recreation. */
    private var localNetworkAsked = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        localNetworkAsked = state?.getBoolean(STATE_LOCAL_NETWORK_ASKED) ?: false
        setScreen("API keys") {
            addView(sectionHeader("Hosted providers"))
            for (provider in CloudProvider.entries.filter { it.fixedBaseUrl != null }) {
                addView(keyRow(provider))
                provider.keyNote?.let { addView(note(it)) }
            }
            addView(sectionHeader("Custom server"))
            addView(addressRow())
            addView(keyRow(CloudProvider.CUSTOM))
            CloudProvider.CUSTOM.keyNote?.let { addView(note(it)) }
        }
    }

    override fun onResume() {
        super.onResume()
        // The system's question pauses and resumes this screen: asking on every resume would ask
        // again right after "no".
        if (!localNetworkAsked) {
            localNetworkAsked = true
            requestLocalNetworkFor(storedAddress())
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_LOCAL_NETWORK_ASKED, localNetworkAsked)
    }

    override fun reopenDialog(tag: String, args: Bundle) {
        if (tag == DIALOG_ADDRESS) editAddress() else super.reopenDialog(tag, args)
    }

    private fun storedAddress(): String = prefs().getString(CUSTOM_BASE_URL_PREF, null).orEmpty()

    private fun savedKey(provider: CloudProvider): String = cleanApiKey(prefs().getString(provider.keyPref, null).orEmpty())

    // --- Keys ---

    /** A row whose subtitle shows [value], read again on every refresh. */
    private fun valueRow(title: String, icon: Int, value: () -> String, onClick: () -> Unit): LinearLayout =
        settingsRow(title, "", icon = icon, onClick = onClick).also { row ->
            val subtitle = row.subtitle()
            onRefresh {
                subtitle.isVisible = true
                subtitle.text = value()
            }
        }

    private fun keyRow(provider: CloudProvider): LinearLayout = valueRow(
        provider.keyTitle, R.drawable.ic_sym_key,
        value = { maskedKey(savedKey(provider)).ifEmpty { "Not set" } },
        onClick = { editKey(provider) },
    )

    /** The field starts empty and is never filled with the saved key; Save without typing keeps it. */
    private fun editKey(provider: CloudProvider) {
        val saved = savedKey(provider)
        val hint = if (saved.isEmpty()) "Paste your API key" else "Saved key ${maskedKey(saved)}: leave empty to keep it"
        val field = textField(hint) {
            imeOptions = IME_FLAG_NO_PERSONALIZED_LEARNING // keep the key out of the keyboard's memory
            importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
            // Masking comes last, and there is no setSingleLine: it would swap the password
            // transformation for its own and show the key. Password input is one line already.
            inputType = TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_PASSWORD
            typeface = Typeface.DEFAULT // a password field would otherwise switch to monospace
        }
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle("${provider.label} API key")
            .setView(dialogContent(field))
            .setPositiveButton("Save") { _, _ ->
                val typed = field.input.text.toString().trim()
                if (typed.isNotEmpty()) prefs().edit { putString(provider.keyPref, typed) }
                refresh()
            }
            .setNegativeButton("Cancel", null)
        if (saved.isNotEmpty()) {
            builder.setNeutralButton("Remove") { _, _ ->
                prefs().edit { remove(provider.keyPref) }
                refresh()
            }
        }
        val dialog = builder.create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        // No tag: a typed key must not be written to saved state.
        showDialog(dialog)
    }

    // --- The custom server address ---

    private fun addressRow(): LinearLayout = valueRow(
        "Server address", R.drawable.ic_sym_link,
        value = { addressSummary(storedAddress()) },
        onClick = { editAddress() },
    )

    /**
     * The address dialog, tagged so a rotation keeps it with what was typed. An address that can't
     * be saved keeps the dialog open with its reason under the field; one that would take the
     * saved key to another host asks first.
     */
    private fun editAddress() {
        val layout = textField("Server address", placeholder = "https://api.groq.com/openai/v1") {
            inputType = TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_URI
            setSingleLine()
            setText(storedAddress())
        }
        val input = layout.input
        input.doAfterTextChanged { layout.error = null }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Server address")
            .setMessage("An https host, an address that ends in /v1, or a full /audio/transcriptions URL. Plain http is blocked.")
            .setView(dialogContent(layout))
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            // Set here, not on the builder, so a refused address doesn't close the dialog.
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val typed = input.text.toString().trim()
                customAddressError(typed)?.let { reason ->
                    layout.error = reason
                    return@setOnClickListener
                }
                val stored = storedAddress()
                val keySaved = savedKey(CloudProvider.CUSTOM).isNotEmpty()
                if (customKeyNeedsConfirmation(stored, typed, keySaved)) {
                    // Back or a tap outside answers nothing: the address dialog stays as it is.
                    askAboutCustomKey(stored, typed) { removeKey ->
                        saveAddress(typed, removeKey)
                        dialog.dismiss()
                    }
                } else {
                    saveAddress(typed, removeKey = false)
                    dialog.dismiss()
                }
            }
        }
        showDialog(dialog, DIALOG_ADDRESS, null, input)
    }

    private fun saveAddress(address: String, removeKey: Boolean) {
        prefs().edit {
            if (address.isEmpty()) remove(CUSTOM_BASE_URL_PREF) else putString(CUSTOM_BASE_URL_PREF, address)
            if (removeKey) remove(CloudProvider.CUSTOM.keyPref)
        }
        requestLocalNetworkFor(address)
        refresh()
    }

    companion object {
        private const val DIALOG_ADDRESS = "address"
        private const val STATE_LOCAL_NETWORK_ASKED = "local_network_asked"
    }
}

/** A saved key as a row shows it: "…" and the last four characters, "…***" for a short key, "" for none. */
internal fun maskedKey(key: String): String = when {
    key.isEmpty() -> ""
    key.length > 7 -> "…" + key.takeLast(4)
    else -> "…***"
}

/** The address row's subtitle for the stored address as typed. */
internal fun addressSummary(stored: String): String {
    if (stored.isBlank()) return "Not set"
    val base = normalizeBaseUrl(stored)
    return when {
        base.isEmpty() -> "Not a valid address"
        base.startsWith("http://", ignoreCase = true) -> "$base\nBlocked: Budgie only connects over https"
        else -> base
    }
}
