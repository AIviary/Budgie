package io.github.oorgalorg.budgie

/**
 * Short messages for the overlay and the model picker. A request's own error text can be long,
 * technical, or (OpenAI's 401) echo part of the key, so it is shown only when no rule applies.
 */
internal object ErrorMessages {
    private val KEY_REJECTED: UiText = UiText(R.string.api_key_rejected)
    private val NO_CREDIT: UiText = UiText(R.string.no_credit_left_on_the)
    private val RATE_LIMITED: UiText = UiText(R.string.rate_limited_try_again_shortly)
    private const val MAX_SHOWN = 120

    /** What Budgie's own network code reports, in English for the log and the rules below. */
    private val OWN = mapOf(
        NOT_SET_UP to R.string.error_not_set_up,
        "Invalid server address" to R.string.error_invalid_server_address,
        "Invalid model or server address" to R.string.error_invalid_model_or_server_address,
        "The API key contains invalid characters" to R.string.error_api_key_characters,
        "The redirect leaves the allowed host class" to R.string.error_redirect_refused,
        UNREADABLE_BODY to R.string.error_response_unreadable,
        "The transcript was cut off (too long)" to R.string.error_transcript_cut_off,
        "The result was cut off (too long)" to R.string.error_result_cut_off,
        "No choices in response" to R.string.error_empty_response,
        "Empty response" to R.string.error_empty_response,
        "API error" to R.string.error_api_error,
        "Blocked by the provider's content filter" to R.string.error_content_filter,
        "Claude declined to process this text" to R.string.error_claude_declined,
        "Gemini declined to process this text" to R.string.error_gemini_declined,
        "Gemini doesn't support this language" to R.string.error_gemini_language,
        "Gemini transcription failed" to R.string.error_gemini_transcription_failed,
        "Gemini could not process the recording" to R.string.error_gemini_recording,
        "Gemini file upload did not start" to R.string.error_gemini_upload_start,
        "Gemini file upload returned no file" to R.string.error_gemini_upload_no_file,
    )

    private val KEY_WORDING = listOf("incorrect api key", "unauthorized", "invalid x-api-key", "authentication", "api key not valid")
    private val CREDIT_WORDING = listOf("insufficient", "billing", "credit")
    private val RATE_WORDING = listOf("rate limit", "rate-limit", "retry in", "try again in")

    /**
     * The message for a cloud request that failed with [error] (the API's text, a network error or
     * a parser's) and, when the server answered, [statusCode]. The first rule that applies wins.
     */
    fun cloud(error: String?, statusCode: Int?): UiText {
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
                if (!said || mentions("key", "permission", "credential")) KEY_REJECTED else UiText.Raw(raw.take(MAX_SHOWN))
            // OpenAI's empty account is a 429 about billing; Gemini's quota is a rate limit.
            statusCode == 429 ->
                if (mentions(CREDIT_WORDING) && !mentions(RATE_WORDING)) NO_CREDIT else RATE_LIMITED
            // "insufficient" alone counts on a 429 only: a server's "insufficient audio data" is no bill.
            statusCode == 402 || mentions("billing", "credit", "quota") -> NO_CREDIT
            mentions("rate limit") -> RATE_LIMITED
            statusCode == 413 -> UiText(R.string.recording_too_long_for_this)
            mentions("model") && (statusCode == 404 || mentions("not found", "does not exist")) ->
                UiText(R.string.model_not_found_check_the)
            statusCode == 404 -> UiText(R.string.not_found_404_check_the)
            mentions("overloaded") || statusCode == 529 || statusCode == 503 -> UiText(R.string.provider_overloaded)
            statusCode != null && statusCode >= 500 -> UiText(R.string.server_error, statusCode)
            mentions("timeout", "timed out") -> UiText(R.string.request_timed_out)
            mentions("resolves to a public address") -> UiText(R.string.this_name_resolves_to_a)
            raw == UNEXPECTED_RESPONSE -> UiText(R.string.unexpected_response)
            mentions("cleartext") -> UiText(R.string.plain_http_is_blocked)
            mentions("eperm", "operation not permitted") ->
                UiText(R.string.local_network_access_is_off)
            // Not "handshake" alone: a connection reset during it ("SSL handshake aborted") is no certificate fault.
            statusCode == null && mentions("certpath", "trust anchor", "certificate") ->
                UiText(R.string.the_servers_certificate_isnt_trusted)
            mentions("unable to resolve host", "failed to connect", "network", "connection") -> UiText(R.string.no_connection_short)
            raw.isBlank() -> UiText(R.string.no_transcript_returned)
            raw.startsWith(MODEL_DECLINED) -> UiText(R.string.error_model_declined, raw.removePrefix(MODEL_DECLINED))
            else -> OWN[raw]?.let { UiText(it) } ?: UiText.Raw(raw.take(MAX_SHOWN))
        }
    }

    /**
     * The model row's and the toast's text for a download that ended with [failure]; [kept] when
     * its partial data stays on the phone (docs/specs/04-models-and-downloads.md, "Error messages").
     */
    fun download(failure: DownloadFailure, kept: Boolean): UiText {
        // A: the user can go on now. B: the cause is on the other side, so later.
        val suffixA: UiText = if (kept) UiText(R.string.tap_to_continue) else UiText(R.string.try_again)
        val suffixB: UiText = if (kept) UiText(R.string.tap_to_continue_later) else UiText(R.string.try_again_later)
        return when (failure) {
            is DownloadFailure.NoSpace -> {
                val free = failure.freeBytes.coerceAtLeast(0) / MEGABYTE
                listOfNotNull(
                    UiText(R.string.not_enough_storage_mb_needed, megabytesUp(failure.neededBytes), free),
                    if (failure.promisedBytes > 0) UiText(R.string.other_downloads_still_need_mb, megabytesUp(failure.promisedBytes)) else null,
                ).joined(" ")
            }
            DownloadFailure.DiskFull -> listOf(UiText(R.string.storage_is_full), suffixA).joined(" ")
            DownloadFailure.Offline -> listOf(UiText(R.string.no_connection), suffixA).joined(" ")
            DownloadFailure.ConnectionLost -> listOf(UiText(R.string.the_connection_was_lost), suffixA).joined(" ")
            is DownloadFailure.Http -> when (val code = failure.code) {
                404, 410 -> UiText(R.string.the_model_file_isnt_on, code)
                401, 403 -> UiText(R.string.the_server_refused_the_download, code)
                429 -> listOf(UiText(R.string.the_server_is_busy), suffixB).joined(" ")
                in 500..599 -> listOf(UiText(R.string.the_server_had_a_problem, code), suffixB).joined(" ")
                else -> listOf(UiText(R.string.download_failed_http, code), suffixA).joined(" ")
            }
            DownloadFailure.Damaged -> UiText(R.string.the_download_was_damaged_try)
            DownloadFailure.InstallFailed -> UiText(R.string.couldnt_install_the_model_try)
            DownloadFailure.CantStart -> UiText(R.string.downloads_cant_start_right_now)
            DownloadFailure.TimeLimit -> listOf(UiText(R.string.androids_daily_time_for_downloads), suffixB).joined(" ")
            DownloadFailure.Unknown -> listOf(UiText(R.string.download_failed), suffixA).joined(" ")
        }
    }

    /** Decimal megabytes, as the rows show model sizes. */
    private const val MEGABYTE = 1_000_000L

    private fun megabytesUp(bytes: Long): Long = (bytes.coerceAtLeast(0) + MEGABYTE - 1) / MEGABYTE

    /** The message for a local transcription that threw [error]. */
    fun local(error: Throwable): UiText {
        if (error is OutOfMemoryError) return UiText(R.string.not_enough_memory_try_a)
        // An anonymous class has no simple name: the text never ends after the colon.
        val cause = listOf(error.message, error.javaClass.simpleName).firstOrNull { !it.isNullOrBlank() } ?.take(80)
        return UiText(R.string.local_transcription_failed, cause?.let(UiText::Raw) ?: UiText(R.string.unknown_error))
    }
}
