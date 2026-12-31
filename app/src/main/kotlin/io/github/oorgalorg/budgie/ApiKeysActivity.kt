package io.github.oorgalorg.budgie

import android.content.DialogInterface
import android.os.Bundle
import android.text.InputType.TYPE_CLASS_TEXT
import android.text.InputType.TYPE_TEXT_VARIATION_URI
import android.view.WindowManager
import android.widget.LinearLayout
import androidx.core.content.edit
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
        setScreen(getString(R.string.ai_services)) {
            addView(note(getString(R.string.add_a_services_key_once)))
            addView(sectionHeader(getString(R.string.hosted_providers)))
            for (provider in CloudProvider.entries.filter { it.fixedBaseUrl != null }) {
                addView(keyRow(provider))
                provider.keyNote?.let { addView(note(getString(it))) }
            }
            addView(sectionHeader(getString(R.string.custom_server)))
            addView(addressRow())
            addView(keyRow(CloudProvider.CUSTOM))
            CloudProvider.CUSTOM.keyNote?.let { addView(note(getString(it))) }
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
        if (tag == DialogTags.ADDRESS) editAddress() else super.reopenDialog(tag, args)
    }

    // --- Keys ---

    private fun keyRow(provider: CloudProvider): LinearLayout = valueRow(
        if (provider.keyRequired) getString(R.string.named_api_key, provider.label) else getString(R.string.api_key_optional), R.drawable.ic_sym_key,
        value = { maskedKey(savedKey(provider)).ifEmpty { getString(R.string.not_set) } },
        onClick = { editKey(provider) },
    )

    /** The field starts empty and is never filled with the saved key; Save without typing keeps it. */
    private fun editKey(provider: CloudProvider) {
        val saved = savedKey(provider)
        val hint = if (saved.isEmpty()) getString(R.string.paste_your_api_key) else getString(R.string.saved_key_leave_empty_to, maskedKey(saved))
        val field = textField(hint) { asKeyField() }
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.named_api_key, provider.label))
            .setView(dialogContent(field))
            .setPositiveButton(getString(R.string.save)) { _, _ ->
                val typed = field.input.text.toString().trim()
                if (typed.isNotEmpty()) prefs().edit { putString(provider.keyPref, typed) }
                refresh()
            }
            .setNegativeButton(getString(R.string.cancel), null)
        if (saved.isNotEmpty()) {
            builder.setNeutralButton(getString(R.string.remove)) { _, _ ->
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
        getString(R.string.server_address), R.drawable.ic_sym_link,
        value = { text(addressSummary(storedAddress())) },
        onClick = { editAddress() },
    )

    /**
     * The address dialog, tagged so a rotation keeps it with what was typed. An address that can't
     * be saved keeps the dialog open with its reason under the field; one that would take the
     * saved key to another host asks first.
     */
    private fun editAddress() {
        val layout = textField(getString(R.string.server_address), placeholder = "https://api.groq.com/openai/v1") {
            inputType = TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_URI
            setSingleLine()
            setText(storedAddress())
        }
        val input = layout.input
        fun showLanWarning() {
            layout.helperText = lanHttpWarning(input.text.toString())?.let(::getString)
        }
        showLanWarning()
        input.doAfterTextChanged {
            layout.error = null
            showLanWarning()
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.server_address))
            .setMessage(getString(R.string.an_https_host_an_address))
            .setView(dialogContent(layout))
            .setPositiveButton(getString(R.string.save), null)
            .setNegativeButton(getString(R.string.cancel), null)
            .create()
        dialog.setOnShowListener {
            // Set here, not on the builder, so a refused address doesn't close the dialog.
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val typed = input.text.toString().trim()
                customAddressError(typed)?.let { reason ->
                    layout.error = getString(reason)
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
        showDialog(dialog, DialogTags.ADDRESS, null, input)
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
internal fun addressSummary(stored: String): UiText {
    if (stored.isBlank()) return UiText(R.string.not_set)
    val base = normalizeBaseUrl(stored)
    return when {
        base.isEmpty() -> UiText(R.string.not_a_valid_address)
        base.startsWith("http://", ignoreCase = true) &&
            typedHostClass(customAddressHost(base).orEmpty()) == HostClass.PUBLIC ->
            UiText(R.string.blocked_budgie_only_connects_to, base)
        else -> listOfNotNull(UiText.Raw(base), lanHttpWarning(base)?.let { UiText(it) }).joined("\n")
    }
}
