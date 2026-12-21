package io.github.oorgalorg.budgie

import android.app.Activity
import android.content.Intent

/**
 * Starts the first of [intents] that opens; `ActivityNotFoundException` and `SecurityException`
 * move on to the next. If none opens, shows [failure] as a long toast and returns false. Adds no
 * flags (docs/specs/08-phone-makers.md, "startFirst"). PR 8 (tests prep): the implementer's.
 */
fun Activity.startFirst(intents: List<Intent>, failure: String): Boolean = TODO("PR 8")
