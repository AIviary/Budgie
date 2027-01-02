package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which overlay message a cloud or local failure chooses (docs/specs/02-cloud-requests.md, "Error messages"). */
internal class ErrorMessagesTest {

    private val keyRejected = UiText(R.string.api_key_rejected)
    private val noCredit = UiText(R.string.no_credit_left_on_the)
    private val rateLimited = UiText(R.string.rate_limited_try_again_shortly)
    private val overloaded = UiText(R.string.provider_overloaded)
    private val modelMissing = UiText(R.string.model_not_found_check_the)
    private val notFound = UiText(R.string.not_found_404_check_the)
    private val noConnection = UiText(R.string.no_connection_short)

    @Test fun `rule 1, a 401 or key wording`() {
        assertEquals(keyRejected, ErrorMessages.cloud("Something odd", 401))
        for (text in listOf(
            "Incorrect API key provided: sk-proj-ab**********yz", "Unauthorized", "invalid x-api-key",
            "Authentication failed", "API key not valid. Please pass a valid API key.",
        )) assertEquals(text, keyRejected, ErrorMessages.cloud(text, null))
    }

    @Test fun `rule 1 keeps OpenAI's echo of the key off the screen`() {
        val echoed = "Incorrect API key provided: sk-proj-1234********************************wxyz. You can find your API key at https://platform.openai.com/account/api-keys."
        val shown = ErrorMessages.cloud(echoed, 401)
        assertEquals(keyRejected, shown)
        assertFalse("sk-proj" in shown.shown)
    }

    @Test fun `rule 2, a 403`() {
        assertEquals(keyRejected, ErrorMessages.cloud("HTTP 403", 403))
        assertEquals(keyRejected, ErrorMessages.cloud("", 403))
        assertEquals(keyRejected, ErrorMessages.cloud("This key has been disabled", 403))
        assertEquals(keyRejected, ErrorMessages.cloud("Permission denied on resource project", 403))
        assertEquals(keyRejected, ErrorMessages.cloud("Missing credentials", 403))
        assertEquals(UiText.Raw("Request had a moderation flag"), ErrorMessages.cloud("Request had a moderation flag", 403))
    }

    @Test fun `insufficient about something else than the account is no credit problem`() {
        assertEquals(UiText.Raw("insufficient audio data"), ErrorMessages.cloud("insufficient audio data", 400))
        assertEquals(noCredit, ErrorMessages.cloud("Insufficient Balance", 402))
    }

    @Test fun `rule 14, an untrusted certificate gets a plain message`() {
        assertEquals(
            UiText(R.string.the_servers_certificate_isnt_trusted),
            ErrorMessages.cloud("java.security.cert.CertPathValidatorException: Trust anchor for certification path not found.", null),
        )
        assertEquals(
            UiText(R.string.the_servers_certificate_isnt_trusted),
            ErrorMessages.cloud("Hostname 192.168.1.5 not verified: certificate: sha256/abc", null),
        )
        // A reset during the handshake is weak Wi-Fi, not the certificate.
        assertEquals(
            noConnection,
            ErrorMessages.cloud("SSL handshake aborted: ssl=0x7b: I/O error during system call, Connection reset by peer", null),
        )
    }

    @Test fun `rule 3, a 429`() {
        assertEquals(rateLimited, ErrorMessages.cloud("Too many requests", 429))
        assertEquals(noCredit, ErrorMessages.cloud("Your account has insufficient funds", 429))
        assertEquals(rateLimited, ErrorMessages.cloud("Billing quota hit; try again in 3s", 429))
    }

    @Test fun `rule 4, credit`() {
        assertEquals(noCredit, ErrorMessages.cloud("Payment required", 402))
        assertEquals(noCredit, ErrorMessages.cloud("Add credits to continue", 400))
        assertEquals(noCredit, ErrorMessages.cloud("Check your billing settings", null))
        assertEquals(noCredit, ErrorMessages.cloud("Monthly quota used up", null))
    }

    @Test fun `rule 5, rate limit wording without a status`() {
        assertEquals(rateLimited, ErrorMessages.cloud("Rate limit exceeded for this key", null))
    }

    @Test fun `rule 6, a 413`() {
        assertEquals(UiText(R.string.recording_too_long_for_this), ErrorMessages.cloud("Request Entity Too Large", 413))
        assertEquals(UiText(R.string.recording_too_long_for_this), ErrorMessages.cloud("HTTP 413", 413))
    }

    @Test fun `rule 7, the model is named`() {
        assertEquals(modelMissing, ErrorMessages.cloud("Unknown model", 404))
        assertEquals(modelMissing, ErrorMessages.cloud("Model whisper-9 not found", 400))
        assertEquals(modelMissing, ErrorMessages.cloud("The model `x` does not exist", null))
    }

    @Test fun `rule 8, a 404 that doesn't name the model`() {
        assertEquals(notFound, ErrorMessages.cloud("Not Found", 404))
        assertEquals(notFound, ErrorMessages.cloud("HTTP 404", 404))
    }

    @Test fun `rule 9, overload`() {
        assertEquals(overloaded, ErrorMessages.cloud("HTTP 529", 529))
        assertEquals(overloaded, ErrorMessages.cloud("Service Unavailable", 503))
        assertEquals(overloaded, ErrorMessages.cloud("Servers are overloaded", null))
    }

    @Test fun `rule 10, other server errors`() {
        assertEquals(UiText(R.string.server_error, 500), ErrorMessages.cloud("Internal error", 500))
        assertEquals(UiText(R.string.server_error, 504), ErrorMessages.cloud("HTTP 504", 504))
    }

    @Test fun `rule 11, timeouts`() {
        assertEquals(UiText(R.string.request_timed_out), ErrorMessages.cloud("Timed out", null))
        assertEquals(UiText(R.string.request_timed_out), ErrorMessages.cloud("Read timeout", null))
    }

    @Test fun `rule 12, plain http`() {
        assertEquals(
            UiText(R.string.plain_http_is_blocked),
            ErrorMessages.cloud("CLEARTEXT communication to pc not permitted by network security policy", null),
        )
        assertEquals(
            UiText(R.string.this_name_resolves_to_a),
            ErrorMessages.cloud("This name resolves to a public address. Use https.", null),
        )
    }

    @Test fun `rule 13, local network access`() {
        assertEquals(
            UiText(R.string.local_network_access_is_off),
            ErrorMessages.cloud("connect failed: EPERM (Operation not permitted)", null),
        )
        assertEquals(
            UiText(R.string.local_network_access_is_off),
            ErrorMessages.cloud("socket: operation not permitted", null),
        )
    }

    @Test fun `rule 15, no connection`() {
        for (text in listOf(
            "Unable to resolve host \"api.openai.com\": No address associated with hostname",
            "Failed to connect to api.openai.com/1.2.3.4:443", "Network is unreachable", "Connection reset",
        )) assertEquals(text, noConnection, ErrorMessages.cloud(text, null))
    }

    @Test fun `rule 16, nothing at all`() {
        assertEquals(UiText(R.string.no_transcript_returned), ErrorMessages.cloud(null, null))
        assertEquals(UiText(R.string.no_transcript_returned), ErrorMessages.cloud("  ", 200))
    }

    @Test fun `rule 17, anything else is the text, at most 120 characters`() {
        assertEquals(UiText.Raw("Audio shorter than 0.1 seconds"), ErrorMessages.cloud("Audio shorter than 0.1 seconds", 400))
        assertEquals(UiText.Raw("y".repeat(120)), ErrorMessages.cloud("y".repeat(500), 400))
        assertEquals(UiText(R.string.unexpected_response), ErrorMessages.cloud(UNEXPECTED_RESPONSE, null))
        assertEquals(UiText(R.string.unexpected_response), ErrorMessages.cloud(UNEXPECTED_RESPONSE, 200))
    }

    @Test fun `local errors name the cause, out of memory gets advice`() {
        assertEquals(
            UiText(R.string.local_transcription_failed, UiText.Raw("boom")),
            ErrorMessages.local(IllegalStateException("boom")),
        )
        assertEquals(
            UiText(R.string.local_transcription_failed, UiText.Raw("IllegalStateException")),
            ErrorMessages.local(IllegalStateException()),
        )
        assertEquals(UiText(R.string.not_enough_memory_try_a), ErrorMessages.local(OutOfMemoryError()))
    }

    @Test fun `a local error without a message or a name is an unknown error`() {
        assertEquals(
            UiText(R.string.local_transcription_failed, UiText.Raw("IllegalArgumentException")),
            ErrorMessages.local(IllegalArgumentException("  ")),
        )
        assertEquals(
            UiText(R.string.local_transcription_failed, UiText.Raw("RuntimeException")),
            ErrorMessages.local(RuntimeException("")),
        )
        val nameless = object : RuntimeException() {}
        assertEquals(
            UiText(R.string.local_transcription_failed, UiText(R.string.unknown_error)),
            ErrorMessages.local(nameless),
        )
        assertEquals(
            UiText(R.string.local_transcription_failed, UiText(R.string.unknown_error)),
            ErrorMessages.local(object : RuntimeException(" \n") {}),
        )
        assertEquals(
            UiText(R.string.local_transcription_failed, UiText.Raw("x".repeat(80))),
            ErrorMessages.local(IllegalStateException("x".repeat(200))),
        )
    }

    @Test fun `overload statuses are not a plain server error`() {
        assertEquals(overloaded, ErrorMessages.cloud("Overloaded", 529))
        assertEquals(overloaded, ErrorMessages.cloud("HTTP 529", 529))
        assertEquals(overloaded, ErrorMessages.cloud("The model is overloaded. Please try again later.", 503))
        assertEquals(overloaded, ErrorMessages.cloud("HTTP 503", 503))
        assertEquals(overloaded, ErrorMessages.cloud("The engine is currently overloaded", 500))
        assertEquals(overloaded, ErrorMessages.cloud("Overloaded", null))
        assertEquals(UiText(R.string.server_error, 500), ErrorMessages.cloud("Internal error", 500))
        assertEquals(UiText(R.string.server_error, 502), ErrorMessages.cloud("HTTP 502", 502))
    }

    @Test fun `a 429 about quota is a rate limit unless the account is empty`() {
        // Gemini: RESOURCE_EXHAUSTED.
        assertEquals(
            rateLimited,
            ErrorMessages.cloud(
                "You exceeded your current quota, please check your plan and billing details. For more information " +
                    "on this error, head to: https://ai.google.dev/gemini-api/docs/rate-limits. Please retry in 23.6s.",
                429,
            ),
        )
        assertEquals(rateLimited, ErrorMessages.cloud("Resource has been exhausted (e.g. check quota).", 429))
        assertEquals(rateLimited, ErrorMessages.cloud("Rate limit reached for gpt-4o-mini. Please try again in 20s.", 429))
        assertEquals(rateLimited, ErrorMessages.cloud("HTTP 429", 429))
        // OpenAI: insufficient_quota.
        assertEquals(
            noCredit,
            ErrorMessages.cloud("You exceeded your current quota, please check your plan and billing details.", 429),
        )
        assertEquals(noCredit, ErrorMessages.cloud("Insufficient credits", 429))
    }

    @Test fun `credit problems without a 429`() {
        assertEquals(noCredit, ErrorMessages.cloud("x", 402))
        assertEquals(noCredit, ErrorMessages.cloud("Your credit balance is too low to access the Anthropic API.", 400))
        assertEquals(noCredit, ErrorMessages.cloud("Quota exceeded", null))
        assertEquals(rateLimited, ErrorMessages.cloud("Rate limit exceeded", null))
    }

    @Test fun `a 403 is the key only when the text says so or says nothing`() {
        assertEquals(keyRejected, ErrorMessages.cloud("HTTP 403", 403))
        assertEquals(keyRejected, ErrorMessages.cloud(null, 403))
        assertEquals(keyRejected, ErrorMessages.cloud("Your API key was reported as leaked.", 403))
        assertEquals(keyRejected, ErrorMessages.cloud("You don't have permission to use this model", 403))
        assertEquals(
            UiText.Raw("Country, region, or territory not supported"),
            ErrorMessages.cloud("Country, region, or territory not supported", 403),
        )
        assertEquals(UiText.Raw("Your input was flagged"), ErrorMessages.cloud("Your input was flagged", 403))
        assertEquals(UiText.Raw("x".repeat(120)), ErrorMessages.cloud("x".repeat(300), 403))
        // 401 is always the key, whatever the text.
        assertEquals(keyRejected, ErrorMessages.cloud("Country not supported", 401))
    }

    @Test fun `a 404 names the model only when the text does`() {
        assertEquals(modelMissing, ErrorMessages.cloud("The model `foo` does not exist", 404))
        assertEquals(modelMissing, ErrorMessages.cloud("model: claude-foo", 404))
        assertEquals(modelMissing, ErrorMessages.cloud("models/foo is not found for API version v1beta", 404))
        assertEquals(modelMissing, ErrorMessages.cloud("The model foo was not found", 400))
        assertEquals(notFound, ErrorMessages.cloud("HTTP 404", 404))
        assertEquals(notFound, ErrorMessages.cloud("Not Found", 404))
    }

    @Test fun `key wording wins over the status`() {
        assertEquals(keyRejected, ErrorMessages.cloud("API key not valid. Please pass a valid API key.", 400))
        assertEquals(keyRejected, ErrorMessages.cloud("invalid x-api-key", 500))
    }

    @Test fun `Budgie's own request errors map to their resources`() {
        assertEquals(UiText(R.string.error_not_set_up), ErrorMessages.cloud(NOT_SET_UP, null))
        assertEquals(UiText(R.string.error_invalid_server_address), ErrorMessages.cloud("Invalid server address", null))
        assertEquals(UiText(R.string.error_empty_response), ErrorMessages.cloud("Empty response", null))
        assertEquals(UiText(R.string.error_claude_declined), ErrorMessages.cloud("Claude declined to process this text", null))
    }
}
