package io.github.oorgalorg.budgie

import android.app.ActivityManager
import android.content.Context
import java.util.Locale

// Which models the setup assistant suggests and why, and the words for a model's languages and fit. Pure, except [phoneMemory].

/** The phone's memory, by the size it is sold as. A phone reports less than that, so the limits are lower. */
internal enum class PhoneMemory(val minBytes: Long) {
    UNDER_6_GB(0), FROM_6_GB(5_000_000_000), FROM_12_GB(10_000_000_000);

    companion object {
        fun of(totalBytes: Long): PhoneMemory = entries.last { totalBytes >= it.minBytes }
    }
}

/** Read on the phone, and it stays there. */
internal fun Context.phoneMemory(): PhoneMemory {
    val info = ActivityManager.MemoryInfo()
    getSystemService(ActivityManager::class.java).getMemoryInfo(info)
    return PhoneMemory.of(info.totalMem)
}

/** The [Prefs.LANGUAGES] code for the phone's language, or "" when the list lacks it. */
internal fun dictationLanguage(phone: Locale): String {
    val code = when (val language = phone.language) {
        // The codes Java used before, which Android still gives.
        "iw" -> "he"
        "in" -> "id"
        "ji" -> "yi"
        "nb" -> "no"
        "fil" -> "tl"
        "zh" -> if (phone.country == "HK" || phone.country == "MO") "yue" else "zh"
        else -> language
    }
    return code.takeIf { known -> Prefs.LANGUAGES.any { it.first == known } }.orEmpty()
}

/** What the assistant's language step shows: the stored choice, else a first run's phone language. */
internal fun proposedLanguage(stored: String?, setupDone: Boolean, phone: String): String =
    stored ?: if (setupDone) "" else phone

/** A model the assistant suggests: why ([reason]), and what speaks against it ([issues], shown in red). */
internal data class Suggested(val model: Model, val reason: UiText?, val issues: List<UiText>)

internal data class ModelSuggestion(val first: Suggested, val second: Suggested?)

/**
 * The model for the [spoken] language ("" is detected: then the [phone]'s), and another one.
 *
 * First: the most accurate model that runs well and knows both languages. If only Whisper knows both,
 * the most accurate one for the spoken language instead.
 * Second: a model that knows both, if the first doesn't; else a more accurate one that may be slow
 * here; else the next step down.
 */
internal fun suggestModels(spoken: String, phone: String, memory: PhoneMemory): ModelSuggestion {
    val language = spoken.ifEmpty { phone }
    val known = MODEL_CATALOG.filter {
        // An unknown language needs a model that knows many.
        !it.legacy && if (language.isEmpty()) it.languages == ModelLanguages.WHISPER else language in it.languages.codes
    }
    val fits = known.filter { runsWell(it, memory) }
    val both = fits.filter { phone in it.languages.codes }
    val first = both.filter { it.family != ModelFamily.WHISPER }.best() ?: fits.best()!!
    val second = both.takeIf { first !in it }?.best()
        // One step above the phone's memory is slow; two could be too much for it.
        ?: known.filter { it.accuracy < first.accuracy && neededMemory(it).ordinal <= memory.ordinal + 1 }.best()
        ?: (fits - first).let { rest -> rest.filter { neededMemory(it) < PhoneMemory.FROM_12_GB }.best() ?: rest.best() }

    val other = phone.takeIf { it.isNotEmpty() && it != language }
    fun suggested(model: Model, reason: UiText?) = Suggested(model, reason, issues(model, language, other, memory, first))
    return ModelSuggestion(
        suggested(first, when {
            language.isEmpty() -> null
            other != null && other in first.languages.codes -> UiText(R.string.reason_best_for_both, UiText.Language(language), UiText.Language(other))
            else -> UiText(R.string.reason_best_for, UiText.Language(language))
        }),
        second?.let { suggested(it, secondReason(first, it, language, other)) },
    )
}

/** The most accurate; of equally accurate ones, the smallest download. */
private fun List<Model>.best(): Model? = minWithOrNull(compareBy({ it.accuracy }, { it.sizeMb }))

private fun secondReason(first: Model, second: Model, language: String, other: String?): UiText = when {
    other != null && other in second.languages.codes && other !in first.languages.codes ->
        UiText(R.string.reason_supports_both, UiText.Language(language), UiText.Language(other))
    second.accuracy < first.accuracy -> UiText(R.string.reason_better)
    second.sizeMb < first.sizeMb -> UiText(R.string.reason_smaller_download)
    else -> UiText(R.string.reason_knows_more_languages)
}

private fun issues(model: Model, language: String, other: String?, memory: PhoneMemory, first: Model): List<UiText> = listOfNotNull(
    if (other != null && other !in model.languages.codes) UiText(R.string.issue_not_supported, UiText.Language(other)) else null,
    when {
        language.isNotEmpty() && model.accuracy == Accuracy.FAIR -> UiText(R.string.issue_fair, UiText.Language(language))
        language.isNotEmpty() && model.accuracy == Accuracy.BASIC -> UiText(R.string.issue_basic, UiText.Language(language))
        model.accuracy > first.accuracy -> UiText(R.string.issue_less_accurate, first.name)
        else -> null
    },
    if (model.family == ModelFamily.CANARY && other != null && other in model.languages.codes) UiText(R.string.issue_one_language) else null,
    if (runsWell(model, memory)) null else UiText(R.string.fit_may_be_slow),
)

/** By size: Whisper Small (375 MB) and the 0.6B Parakeets need 6 GB, Qwen3-ASR (987 MB, 2.8 GB while it runs) 12 GB. */
private fun neededMemory(model: Model): PhoneMemory = when {
    model.sizeMb < 300 -> PhoneMemory.UNDER_6_GB
    model.sizeMb < 900 -> PhoneMemory.FROM_6_GB
    else -> PhoneMemory.FROM_12_GB
}

internal fun runsWell(model: Model, memory: PhoneMemory): Boolean = neededMemory(model) <= memory

internal fun fitText(model: Model, memory: PhoneMemory): UiText =
    UiText(if (runsWell(model, memory)) R.string.fit_runs_well else R.string.fit_may_be_slow)

/** [spoken] is named when it is one of many the model knows. */
internal fun languagesText(model: Model, spoken: String): UiText {
    val including = model.languages.including
    return if (including == null || spoken !in model.languages.codes) UiText(model.languages.text)
    else UiText(including, Translation.languageName(spoken))
}
