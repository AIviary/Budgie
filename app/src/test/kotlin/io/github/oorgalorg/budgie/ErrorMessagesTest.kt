package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Short messages for the overlay and the picker (docs/specs/02-cloud-requests.md, "Error messages"). */
internal class ErrorMessagesTest {

    // --- Each rule by itself, in table order ---

    @Test fun `rule 1, a 401 or key wording`() {
        assertShown("API key rejected", ErrorMessages.cloud("Something odd", 401))
        for (text in listOf(
            "Incorrect API key provided: sk-proj-ab**********yz", "Unauthorized", "invalid x-api-key",
            "Authentication failed", "API key not valid. Please pass a valid API key.",
        )) assertShown(text, "API key rejected", ErrorMessages.cloud(text, null))
    }

    @Test fun `rule 1 keeps OpenAI's echo of the key off the screen`() {
        val echoed = "Incorrect API key provided: sk-proj-1234********************************wxyz. You can find your API key at https://platform.openai.com/account/api-keys."
        val shown = ErrorMessages.cloud(echoed, 401)
        assertShown("API key rejected", shown)
        assertTrue("sk-proj" !in shown.shown)
    }

    @Test fun `rule 2, a 403`() {
        assertShown("API key rejected", ErrorMessages.cloud("HTTP 403", 403))
        assertShown("API key rejected", ErrorMessages.cloud("", 403))
        assertShown("API key rejected", ErrorMessages.cloud("This key has been disabled", 403))
        assertShown("API key rejected", ErrorMessages.cloud("Permission denied on resource project", 403))
        assertShown("API key rejected", ErrorMessages.cloud("Missing credentials", 403))
        assertShown("Request had a moderation flag", ErrorMessages.cloud("Request had a moderation flag", 403))
    }

    @Test fun `insufficient about something else than the account is no credit problem`() {
        assertShown("insufficient audio data", ErrorMessages.cloud("insufficient audio data", 400))
        assertShown("No credit left on the API account", ErrorMessages.cloud("Insufficient Balance", 402))
    }

    @Test fun `rule 14, an untrusted certificate gets a plain message`() {
        val message = "The server's certificate isn't trusted by this phone"
        assertShown(
            message,
            ErrorMessages.cloud("java.security.cert.CertPathValidatorException: Trust anchor for certification path not found.", null),
        )
        assertShown(message, ErrorMessages.cloud("Hostname 192.168.1.5 not verified: certificate: sha256/abc", null))
        // A reset during the handshake is weak Wi-Fi, not the certificate.
        assertShown(
            "No connection",
            ErrorMessages.cloud("SSL handshake aborted: ssl=0x7b: I/O error during system call, Connection reset by peer", null),
        )
    }

    @Test fun `rule 3, a 429`() {
        assertShown("Rate limited, try again shortly", ErrorMessages.cloud("Too many requests", 429))
        assertShown("No credit left on the API account", ErrorMessages.cloud("Your account has insufficient funds", 429))
        assertShown("Rate limited, try again shortly", ErrorMessages.cloud("Billing quota hit; try again in 3s", 429))
    }

    @Test fun `rule 4, credit`() {
        assertShown("No credit left on the API account", ErrorMessages.cloud("Payment required", 402))
        assertShown("No credit left on the API account", ErrorMessages.cloud("Add credits to continue", 400))
        assertShown("No credit left on the API account", ErrorMessages.cloud("Check your billing settings", null))
        assertShown("No credit left on the API account", ErrorMessages.cloud("Monthly quota used up", null))
    }

    @Test fun `rule 5, rate limit wording without a status`() {
        assertShown("Rate limited, try again shortly", ErrorMessages.cloud("Rate limit exceeded for this key", null))
    }

    @Test fun `rule 6, a 413`() {
        assertShown("Recording too long for this provider", ErrorMessages.cloud("Request Entity Too Large", 413))
        assertShown("Recording too long for this provider", ErrorMessages.cloud("HTTP 413", 413))
    }

    @Test fun `rule 7, the model is named`() {
        assertShown("Model not found: check the model setting", ErrorMessages.cloud("Unknown model", 404))
        assertShown("Model not found: check the model setting", ErrorMessages.cloud("Model whisper-9 not found", 400))
        assertShown("Model not found: check the model setting", ErrorMessages.cloud("The model `x` does not exist", null))
    }

    @Test fun `rule 8, a 404 that doesn't name the model`() {
        assertShown("Not found (404): check the model and the server address", ErrorMessages.cloud("Not Found", 404))
        assertShown("Not found (404): check the model and the server address", ErrorMessages.cloud("HTTP 404", 404))
    }

    @Test fun `rule 9, overload`() {
        assertShown("The provider is overloaded, try again shortly", ErrorMessages.cloud("HTTP 529", 529))
        assertShown("The provider is overloaded, try again shortly", ErrorMessages.cloud("Service Unavailable", 503))
        assertShown("The provider is overloaded, try again shortly", ErrorMessages.cloud("Servers are overloaded", null))
    }

    @Test fun `rule 10, other server errors`() {
        assertShown("Server error (500)", ErrorMessages.cloud("Internal error", 500))
        assertShown("Server error (504)", ErrorMessages.cloud("HTTP 504", 504))
    }

    @Test fun `rule 11, timeouts`() {
        assertShown("Request timed out", ErrorMessages.cloud("Timed out", null))
        assertShown("Request timed out", ErrorMessages.cloud("Read timeout", null))
    }

    @Test fun `rule 12, plain http`() {
        assertShown(
            "Plain http is blocked: use an https address",
            ErrorMessages.cloud("CLEARTEXT communication to pc not permitted by network security policy", null),
        )
        assertShown(
            RESOLVED_PUBLIC_MESSAGE,
            ErrorMessages.cloud("This name resolves to a public address. Use https.", null),
        )
    }

    @Test fun `rule 13, local network access`() {
        assertShown(
            "Local network access is off for Budgie: allow it in app info, under Permissions",
            ErrorMessages.cloud("connect failed: EPERM (Operation not permitted)", null),
        )
        assertShown(
            "Local network access is off for Budgie: allow it in app info, under Permissions",
            ErrorMessages.cloud("socket: operation not permitted", null),
        )
    }

    @Test fun `rule 15, no connection`() {
        for (text in listOf(
            "Unable to resolve host \"api.openai.com\": No address associated with hostname",
            "Failed to connect to api.openai.com/1.2.3.4:443", "Network is unreachable", "Connection reset",
        )) assertShown(text, "No connection", ErrorMessages.cloud(text, null))
    }

    @Test fun `rule 16, nothing at all`() {
        assertShown("No transcript returned", ErrorMessages.cloud(null, null))
        assertShown("No transcript returned", ErrorMessages.cloud("  ", 200))
    }

    @Test fun `rule 17, anything else is the text, at most 120 characters`() {
        assertShown("Audio shorter than 0.1 seconds", ErrorMessages.cloud("Audio shorter than 0.1 seconds", 400))
        assertShown("y".repeat(120), ErrorMessages.cloud("y".repeat(500), 400))
        assertShown(UNEXPECTED_RESPONSE, ErrorMessages.cloud(UNEXPECTED_RESPONSE, null))
        assertShown(UNEXPECTED_RESPONSE, ErrorMessages.cloud(UNEXPECTED_RESPONSE, 200))
    }

    @Test fun `local errors name the cause, out of memory gets advice`() {
        assertShown("Local transcription failed: boom", ErrorMessages.local(IllegalStateException("boom")))
        assertShown("Local transcription failed: IllegalStateException", ErrorMessages.local(IllegalStateException()))
        assertShown("Not enough memory: try a shorter recording or a smaller model", ErrorMessages.local(OutOfMemoryError()))
    }

    @Test fun `a local error without a message or a name is an unknown error`() {
        assertShown("Local transcription failed: IllegalArgumentException", ErrorMessages.local(IllegalArgumentException("  ")))
        assertShown("Local transcription failed: RuntimeException", ErrorMessages.local(RuntimeException("")))
        // An anonymous class has an empty simple name.
        val nameless = object : RuntimeException() {}
        assertEquals("", nameless.javaClass.simpleName)
        assertShown("Local transcription failed: unknown error", ErrorMessages.local(nameless))
        assertShown("Local transcription failed: unknown error", ErrorMessages.local(object : RuntimeException(" \n") {}))
        assertShown("Local transcription failed: " + "x".repeat(80), ErrorMessages.local(IllegalStateException("x".repeat(200))))
    }

    @Test fun `blocked plain http and local network access are explained`() {
        assertShown(
            "Plain http is blocked: use an https address",
            ErrorMessages.cloud("CLEARTEXT communication to pc not permitted by network security policy", null),
        )
        assertTrue(ErrorMessages.cloud("connect failed: EPERM (Operation not permitted)", null).shown.startsWith("Local network access"))
    }

    @Test fun `a 401 is the key even when the text says nothing about it`() {
        assertShown("API key rejected", ErrorMessages.cloud("Something odd", 401))
    }

    // The order of the checks in ErrorMessages.cloud: which message wins when several apply.

    private val overloaded = "The provider is overloaded, try again shortly"
    private val rateLimited = "Rate limited, try again shortly"
    private val noCredit = "No credit left on the API account"

    @Test fun `overload statuses are not a plain server error`() {
        assertShown(overloaded, ErrorMessages.cloud("Overloaded", 529))
        assertShown(overloaded, ErrorMessages.cloud("HTTP 529", 529))
        assertShown(overloaded, ErrorMessages.cloud("The model is overloaded. Please try again later.", 503))
        assertShown(overloaded, ErrorMessages.cloud("HTTP 503", 503))
        assertShown(overloaded, ErrorMessages.cloud("The engine is currently overloaded", 500))
        assertShown(overloaded, ErrorMessages.cloud("Overloaded", null))
        assertShown("Server error (500)", ErrorMessages.cloud("Internal error", 500))
        assertShown("Server error (502)", ErrorMessages.cloud("HTTP 502", 502))
    }

    @Test fun `a 429 about quota is a rate limit unless the account is empty`() {
        // Gemini: RESOURCE_EXHAUSTED.
        assertShown(
            rateLimited,
            ErrorMessages.cloud(
                "You exceeded your current quota, please check your plan and billing details. For more information " +
                    "on this error, head to: https://ai.google.dev/gemini-api/docs/rate-limits. Please retry in 23.6s.",
                429,
            ),
        )
        assertShown(rateLimited, ErrorMessages.cloud("Resource has been exhausted (e.g. check quota).", 429))
        assertShown(rateLimited, ErrorMessages.cloud("Rate limit reached for gpt-4o-mini. Please try again in 20s.", 429))
        assertShown(rateLimited, ErrorMessages.cloud("HTTP 429", 429))
        // OpenAI: insufficient_quota.
        assertShown(
            noCredit,
            ErrorMessages.cloud("You exceeded your current quota, please check your plan and billing details.", 429),
        )
        assertShown(noCredit, ErrorMessages.cloud("Insufficient credits", 429))
    }

    @Test fun `credit problems without a 429`() {
        assertShown(noCredit, ErrorMessages.cloud("x", 402))
        assertShown(noCredit, ErrorMessages.cloud("Your credit balance is too low to access the Anthropic API.", 400))
        assertShown(noCredit, ErrorMessages.cloud("Quota exceeded", null))
        assertShown(rateLimited, ErrorMessages.cloud("Rate limit exceeded", null))
    }

    @Test fun `a 403 is the key only when the text says so or says nothing`() {
        assertShown("API key rejected", ErrorMessages.cloud("HTTP 403", 403))
        assertShown("API key rejected", ErrorMessages.cloud(null, 403))
        assertShown("API key rejected", ErrorMessages.cloud("Your API key was reported as leaked.", 403))
        assertShown("API key rejected", ErrorMessages.cloud("You don't have permission to use this model", 403))
        assertShown(
            "Country, region, or territory not supported",
            ErrorMessages.cloud("Country, region, or territory not supported", 403),
        )
        assertShown("Your input was flagged", ErrorMessages.cloud("Your input was flagged", 403))
        assertEquals(120, ErrorMessages.cloud("x".repeat(300), 403).shown.length)
        // 401 is always the key, whatever the text.
        assertShown("API key rejected", ErrorMessages.cloud("Country not supported", 401))
    }

    @Test fun `a 404 names the model only when the text does`() {
        val model = "Model not found: check the model setting"
        val either = "Not found (404): check the model and the server address"
        assertShown(model, ErrorMessages.cloud("The model `foo` does not exist", 404))
        assertShown(model, ErrorMessages.cloud("model: claude-foo", 404))
        assertShown(model, ErrorMessages.cloud("models/foo is not found for API version v1beta", 404))
        assertShown(model, ErrorMessages.cloud("The model foo was not found", 400))
        assertShown(either, ErrorMessages.cloud("HTTP 404", 404))
        assertShown(either, ErrorMessages.cloud("Not Found", 404))
    }

    @Test fun `key wording wins over the status`() {
        assertShown("API key rejected", ErrorMessages.cloud("API key not valid. Please pass a valid API key.", 400))
        assertShown("API key rejected", ErrorMessages.cloud("invalid x-api-key", 500))
    }
}
