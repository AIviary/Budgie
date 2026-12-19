package com.evilknivel.phonewhisper

/** Short, readable messages for the overlay instead of raw HTTP or exception text. */
object ErrorMessages {
    fun cloud(error: String?, statusCode: Int?): String {
        val raw = error.orEmpty()
        val lower = raw.lowercase()
        return when {
            statusCode == 401 || statusCode == 403 || "incorrect api key" in lower || "unauthorized" in lower ||
                "invalid x-api-key" in lower || "authentication" in lower || "api key not valid" in lower ->
                "API key rejected"
            statusCode == 402 || "insufficient" in lower || "quota" in lower || "credits" in lower ||
                "credit balance" in lower ->
                "No credit left on the API account"
            statusCode == 429 || "rate limit" in lower -> "Rate limited, try again shortly"
            statusCode == 413 -> "Recording too long for this provider"
            statusCode == 404 || "model" in lower && ("not found" in lower || "does not exist" in lower) ->
                "Model not found: check the model setting"
            statusCode != null && statusCode >= 500 -> "Server error ($statusCode)"
            "overloaded" in lower -> "The provider is overloaded, try again shortly"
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

    fun local(error: String?): String =
        "Local transcription failed: ${error.orEmpty().ifBlank { "unknown error" }.take(80)}"

    fun local(error: Throwable): String =
        if (error is OutOfMemoryError) "Not enough memory: try a shorter recording or a smaller model"
        else local(error.message ?: error.javaClass.simpleName)
}
