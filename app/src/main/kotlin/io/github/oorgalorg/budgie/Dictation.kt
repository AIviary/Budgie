package io.github.oorgalorg.budgie

/** Data kept for a retry after a failed transcription or post-processing step. */
internal sealed class RetryPayload {
    class Audio(val pcm: ByteArray) : RetryPayload()
    class Text(val text: String) : RetryPayload()
}

/**
 * The live dictation, held by [DictationState]: `enter` (main thread) and `setPending` (worker
 * threads) write it, both under that class's lock. Session IDs drop late callbacks.
 * [Inserting] has no retry payload, so a hold during insert cannot insert the text twice.
 */
internal sealed class Dictation {
    object Idle : Dictation()
    data class Recording(val sessionId: Long) : Dictation()
    data class Transcribing(
        val sessionId: Long,
        val payload: RetryPayload? = null,
        val isPolishing: Boolean = false,
    ) : Dictation()
    data class Inserting(val sessionId: Long) : Dictation()
    data class Retry(val payload: RetryPayload) : Dictation()

    /** True while a recording or its transcription still needs the native models. */
    val holdsNative: Boolean
        get() = this is Recording || this is Transcribing || this is Inserting

    /** True while the overlay must stay visible, including a retry offer. */
    val overlayBusy: Boolean
        get() = this !is Idle

    val recording: Boolean get() = this is Recording
    val retrying: Boolean get() = this is Retry
    val polishing: Boolean get() = this is Transcribing && isPolishing

    /** A recording kept for a retry goes when the phone is out of memory if it is above [OUT_OF_MEMORY_FLOOR_BYTES]; a text stays. */
    val dropsWhenOutOfMemory: Boolean
        get() = this is Retry && payload is RetryPayload.Audio && payload.pcm.size > OUT_OF_MEMORY_FLOOR_BYTES

    companion object {
        /** 5 MB, about 2.7 min of 16 kHz mono PCM16: a smaller recording frees too little to give up the speech. */
        const val OUT_OF_MEMORY_FLOOR_BYTES = 5 * 1024 * 1024
    }
}

/** True when [next] is a legal successor of this dictation. */
internal fun Dictation.canEnter(next: Dictation): Boolean {
    if (this == next) return true
    return when (this) {
        is Dictation.Idle -> next is Dictation.Recording
        is Dictation.Recording -> next is Dictation.Transcribing || next is Dictation.Idle
        is Dictation.Transcribing -> next is Dictation.Transcribing || next is Dictation.Inserting ||
            next is Dictation.Retry || next is Dictation.Idle
        is Dictation.Inserting -> next is Dictation.Idle
        is Dictation.Retry -> next is Dictation.Transcribing || next is Dictation.Idle
    }
}
