package io.github.oorgalorg.budgie

// When a denied microphone request leads to app info (docs/specs/07-main-screen-and-setup.md, §6.8).
// Pure; MicPermissionTest pins it. The bodies, and the Android-facing MicPermissionAsker both
// screens use, are PR 7's to write.

internal enum class MicAnswer { GRANTED, DENIED, BLOCKED, UNCLEAR }

/** [rationaleBefore] was noted before the request, [rationaleAfter] is read with the result. */
internal fun micAnswer(granted: Boolean, rationaleBefore: Boolean, rationaleAfter: Boolean): MicAnswer = TODO("PR 7")

/** What a screen remembers between requests; kept in its saved state, never in prefs. */
internal data class MicMemory(val blocked: Boolean = false, val unclear: Boolean = false)

internal enum class MicTap { NOTHING, REQUEST, OPEN_APP_INFO }

internal fun micTap(granted: Boolean, memory: MicMemory): MicTap = TODO("PR 7")

/** [message] is a toast; null for none. */
internal data class MicOutcome(val memory: MicMemory, val openAppInfo: Boolean, val message: String?)

/** [fromTap]: the request came from a tap on the row, not from the screen's own request on launch. */
internal fun micResult(answer: MicAnswer, memory: MicMemory, fromTap: Boolean): MicOutcome = TODO("PR 7")
