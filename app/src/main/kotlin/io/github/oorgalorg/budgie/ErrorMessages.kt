package io.github.oorgalorg.budgie

/**
 * Short messages for the overlay and the model picker. A request's own error text can be long,
 * technical, or (OpenAI's 401) echo part of the key, so it is shown only when no rule applies.
 */
object ErrorMessages {
    private const val KEY_REJECTED = "API key rejected"
    private const val NO_CREDIT = "No credit left on the API account"
    private const val RATE_LIMITED = "Rate limited, try again shortly"
    private const val MAX_SHOWN = 120

    private val KEY_WORDING = listOf("incorrect api key", "unauthorized", "invalid x-api-key", "authentication", "api key not valid")
    private val CREDIT_WORDING = listOf("insufficient", "billing", "credit")
    private val RATE_WORDING = listOf("rate limit", "rate-limit", "retry in", "try again in")

    /**
     * The message for a cloud request that failed with [error] (the API's text, a network error or
     * a parser's) and, when the server answered, [statusCode]. The first rule that applies wins.
     */
    fun cloud(error: String?, statusCode: Int?): String {
        val raw = error.orEmpty()
        val lower = raw.lowercase()
        // The API said something of its own, not just the status that apiErrorMessage falls back to.
        val said = raw.isNotBlank() && raw != "HTTP $statusCode"
        fun mentions(words: List<String>) = words.any { it in lower }
        fun mentions(vararg words: String) = words.any { it in lower }
        return when {
            statusCode == 401 || mentions(KEY_WORDING) -> KEY_REJECTED
            // A region or moderation refusal is a 403 too; its own text says more than "key".
            statusCode == 403 ->
                if (!said || mentions("key", "permission", "credential")) KEY_REJECTED else raw.take(MAX_SHOWN)
            // OpenAI's empty account is a 429 about billing; Gemini's quota is a rate limit.
            statusCode == 429 ->
                if (mentions(CREDIT_WORDING) && !mentions(RATE_WORDING)) NO_CREDIT else RATE_LIMITED
            // "insufficient" alone counts on a 429 only: a server's "insufficient audio data" is no bill.
            statusCode == 402 || mentions("billing", "credit", "quota") -> NO_CREDIT
            mentions("rate limit") -> RATE_LIMITED
            statusCode == 413 -> "Recording too long for this provider"
            mentions("model") && (statusCode == 404 || mentions("not found", "does not exist")) ->
                "Model not found: check the model setting"
            statusCode == 404 -> "Not found (404): check the model and the server address"
            mentions("overloaded") || statusCode == 529 || statusCode == 503 -> "The provider is overloaded, try again shortly"
            statusCode != null && statusCode >= 500 -> "Server error ($statusCode)"
            mentions("timeout", "timed out") -> "Request timed out"
            mentions("resolves to a public address") -> RESOLVED_PUBLIC_MESSAGE
            mentions("cleartext") -> "Plain http is blocked: use an https address"
            mentions("eperm", "operation not permitted") ->
                "Local network access is off for Budgie: allow it in app info, under Permissions"
            // Not "handshake" alone: a connection reset during it ("SSL handshake aborted") is no certificate fault.
            statusCode == null && mentions("certpath", "trust anchor", "certificate") ->
                "The server's certificate isn't trusted by this phone"
            mentions("unable to resolve host", "failed to connect", "network", "connection") -> "No connection"
            raw.isBlank() -> "No transcript returned"
            else -> raw.take(MAX_SHOWN)
        }
    }

    /**
     * The model row's and the toast's text for a download that ended with [failure]; [kept] when
     * its partial data stays on the phone (docs/specs/04-models-and-downloads.md, "Error messages").
     */
    fun download(failure: DownloadFailure, kept: Boolean): String {
        // A: the user can go on now. B: the cause is on the other side, so later.
        val suffixA = if (kept) " Tap to continue." else " Try again."
        val suffixB = if (kept) " Tap to continue later." else " Try again later."
        return when (failure) {
            is DownloadFailure.NoSpace -> {
                val free = failure.freeBytes.coerceAtLeast(0) / MEGABYTE
                val others = if (failure.promisedBytes > 0) {
                    " Other downloads still need ${megabytesUp(failure.promisedBytes)} MB of it."
                } else {
                    ""
                }
                "Not enough storage: ${megabytesUp(failure.neededBytes)} MB needed, $free MB free.$others"
            }
            DownloadFailure.DiskFull -> "Storage is full.$suffixA"
            DownloadFailure.Offline -> "No connection.$suffixA"
            DownloadFailure.ConnectionLost -> "The connection was lost.$suffixA"
            is DownloadFailure.Http -> when (val code = failure.code) {
                404, 410 -> "The model file isn't on the server (HTTP $code)."
                401, 403 -> "The server refused the download (HTTP $code)."
                429 -> "The server is busy.$suffixB"
                in 500..599 -> "The server had a problem (HTTP $code).$suffixB"
                else -> "Download failed (HTTP $code).$suffixA"
            }
            DownloadFailure.Damaged -> "The download was damaged. Try again."
            DownloadFailure.InstallFailed -> "Couldn't install the model. Try again."
            DownloadFailure.CantStart -> "Downloads can't start right now. Try again later."
            DownloadFailure.TimeLimit -> "Android's daily time for downloads is used up.$suffixB"
            DownloadFailure.Unknown -> "Download failed.$suffixA"
        }
    }

    /** Decimal megabytes, as the rows show model sizes. */
    private const val MEGABYTE = 1_000_000L

    private fun megabytesUp(bytes: Long): Long = (bytes.coerceAtLeast(0) + MEGABYTE - 1) / MEGABYTE

    /** The message for a local transcription that threw [error]. */
    fun local(error: Throwable): String {
        if (error is OutOfMemoryError) return "Not enough memory: try a shorter recording or a smaller model"
        // An anonymous class has no simple name: the text never ends after the colon.
        val cause = listOf(error.message, error.javaClass.simpleName).firstOrNull { !it.isNullOrBlank() } ?: "unknown error"
        return "Local transcription failed: ${cause.take(80)}"
    }
}
