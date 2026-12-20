package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Test

/** The order of the checks in [ErrorMessages.cloud]: which message wins when several apply. */
class ErrorMessagesOrderTest {
    private val overloaded = "The provider is overloaded, try again shortly"
    private val rateLimited = "Rate limited, try again shortly"
    private val noCredit = "No credit left on the API account"

    @Test fun `overload statuses are not a plain server error`() {
        assertEquals(overloaded, ErrorMessages.cloud("Overloaded", 529))
        assertEquals(overloaded, ErrorMessages.cloud("HTTP 529", 529))
        assertEquals(overloaded, ErrorMessages.cloud("The model is overloaded. Please try again later.", 503))
        assertEquals(overloaded, ErrorMessages.cloud("HTTP 503", 503))
        assertEquals(overloaded, ErrorMessages.cloud("The engine is currently overloaded", 500))
        assertEquals(overloaded, ErrorMessages.cloud("Overloaded", null))
        assertEquals("Server error (500)", ErrorMessages.cloud("Internal error", 500))
        assertEquals("Server error (502)", ErrorMessages.cloud("HTTP 502", 502))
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
        assertEquals("API key rejected", ErrorMessages.cloud("HTTP 403", 403))
        assertEquals("API key rejected", ErrorMessages.cloud(null, 403))
        assertEquals("API key rejected", ErrorMessages.cloud("Your API key was reported as leaked.", 403))
        assertEquals("API key rejected", ErrorMessages.cloud("You don't have permission to use this model", 403))
        assertEquals(
            "Country, region, or territory not supported",
            ErrorMessages.cloud("Country, region, or territory not supported", 403),
        )
        assertEquals("Your input was flagged", ErrorMessages.cloud("Your input was flagged", 403))
        assertEquals(120, ErrorMessages.cloud("x".repeat(300), 403).length)
        // 401 is always the key, whatever the text.
        assertEquals("API key rejected", ErrorMessages.cloud("Country not supported", 401))
    }

    @Test fun `a 404 names the model only when the text does`() {
        val model = "Model not found: check the model setting"
        val either = "Not found (404): check the model and the API address"
        assertEquals(model, ErrorMessages.cloud("The model `foo` does not exist", 404))
        assertEquals(model, ErrorMessages.cloud("model: claude-foo", 404))
        assertEquals(model, ErrorMessages.cloud("models/foo is not found for API version v1beta", 404))
        assertEquals(model, ErrorMessages.cloud("The model foo was not found", 400))
        assertEquals(either, ErrorMessages.cloud("HTTP 404", 404))
        assertEquals(either, ErrorMessages.cloud("Not Found", 404))
    }

    @Test fun `key wording wins over the status`() {
        assertEquals("API key rejected", ErrorMessages.cloud("API key not valid. Please pass a valid API key.", 400))
        assertEquals("API key rejected", ErrorMessages.cloud("invalid x-api-key", 500))
    }
}
