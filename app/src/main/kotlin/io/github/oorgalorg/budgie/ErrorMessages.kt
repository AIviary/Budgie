package io.github.oorgalorg.budgie

/** Short, readable messages for the overlay instead of raw HTTP or exception text. */
object ErrorMessages {
    fun cloud(error: String?, statusCode: Int?): String {
        val raw = error.orEmpty()
        val lower = raw.lowercase()
        // What the API itself said, if anything: apiErrorMessage gives "HTTP <code>" for a body without one.
        val said = raw.isNotBlank() && raw != "HTTP $statusCode"
        val keyText = "incorrect api key" in lower || "unauthorized" in lower ||
            "invalid x-api-key" in lower || "authentication" in lower || "api key not valid" in lower
        val creditText = "insufficient" in lower || "billing" in lower || "credit" in lower
        val rateText = "rate limit" in lower || "rate-limit" in lower || "retry in" in lower || "try again in" in lower
        return when {
            statusCode == 401 || keyText -> "API key rejected"
            // A 403 is not always the key (unsupported region, moderation): keep what the API said.
            statusCode == 403 ->
                if (!said || "key" in lower || "permission" in lower || "credential" in lower) "API key rejected"
                else raw.take(120)
            // Gemini's rate limit is a 429 that talks about quota (and billing): waiting is the answer.
            // OpenAI's empty account is a 429 too, without any rate limit wording.
            statusCode == 429 ->
                if (creditText && !rateText) "No credit left on the API account" else "Rate limited, try again shortly"
            statusCode == 402 || creditText || "quota" in lower -> "No credit left on the API account"
            "rate limit" in lower -> "Rate limited, try again shortly"
            statusCode == 413 -> "Recording too long for this provider"
            "model" in lower && (statusCode == 404 || "not found" in lower || "does not exist" in lower) ->
                "Model not found: check the model setting"
            // A custom server with a wrong base path answers 404 too.
            statusCode == 404 -> "Not found (404): check the model and the server address"
            // Before the general 5xx: Anthropic's overload is 529, Gemini's and OpenAI's 503.
            "overloaded" in lower || statusCode == 529 || statusCode == 503 ->
                "The provider is overloaded, try again shortly"
            statusCode != null && statusCode >= 500 -> "Server error ($statusCode)"
            "timeout" in lower || "timed out" in lower -> "Request timed out"
            // Android's refusal of an http:// address ("CLEARTEXT communication … not permitted").
            "cleartext" in lower -> "Plain http is blocked: use an https address"
            // Android 17 without ACCESS_LOCAL_NETWORK: the socket is refused with EPERM.
            "eperm" in lower || "operation not permitted" in lower ->
                "Local network access is off for Budgie: allow it in app info, under Permissions"
            "unable to resolve host" in lower || "failed to connect" in lower || "network" in lower ||
                "connection" in lower -> "No connection"
            raw.isBlank() -> "No transcript returned"
            else -> raw.take(120)
        }
    }

    private fun local(error: String?): String =
        "Local transcription failed: ${error.orEmpty().ifBlank { "unknown error" }.take(80)}"

    fun local(error: Throwable): String =
        if (error is OutOfMemoryError) "Not enough memory: try a shorter recording or a smaller model"
        else local(error.message ?: error.javaClass.simpleName)
}
