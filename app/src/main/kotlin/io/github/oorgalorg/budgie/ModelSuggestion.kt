package io.github.oorgalorg.budgie

import android.app.ActivityManager
import android.content.Context
import java.util.Locale

// Which models the setup assistant suggests, and the words for a model's languages and fit. Pure, except [hasEnoughMemory].

private const val ENOUGH_MEMORY_BYTES = 5_000_000_000L

/** Whether the large models run well on this phone. Read on the phone, and it stays there. */
internal fun Context.hasEnoughMemory(): Boolean {
    val info = ActivityManager.MemoryInfo()
    getSystemService(ActivityManager::class.java).getMemoryInfo(info)
    return info.totalMem >= ENOUGH_MEMORY_BYTES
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

internal data class ModelSuggestion(val first: Model, val second: Model?)

/**
 * The model for the [spoken] language ("" is detected: then the [phone]'s), and the next best one.
 * The first depends on the spoken language and the memory only.
 */
internal fun suggestModels(spoken: String, phone: String, enoughMemory: Boolean): ModelSuggestion {
    val language = spoken.ifEmpty { phone }
    val archive = when {
        language == "en" -> if (enoughMemory) PARAKEET_ULTRA else PARAKEET_110M
        language in ModelLanguages.SENSE_VOICE.codes -> SENSE_VOICE
        language in ModelLanguages.EUROPEAN.codes -> if (enoughMemory) PARAKEET_ULTRA else WHISPER_BASE
        else -> if (enoughMemory) WHISPER_SMALL else WHISPER_BASE
    }
    val first = MODEL_CATALOG.first { it.archive == archive }
    val second = MODEL_CATALOG
        // An unknown language needs a model that knows many.
        .filter { !it.legacy && it != first && if (language.isEmpty()) it.languages == ModelLanguages.WHISPER else language in it.languages.codes }
        // Of two equally good ones, the smaller download.
        .sortedBy { it.sizeMb }
        .maxByOrNull { score(it, phone, enoughMemory) }
    return ModelSuggestion(first, second)
}

/**
 * Accuracy counts most, and being slow costs less than the step up to Excellent. Also knowing the
 * phone's language decides between models that are close.
 */
private fun score(model: Model, phone: String, enoughMemory: Boolean): Int {
    val accuracy = when (model.accuracy) {
        Accuracy.EXCELLENT -> 5
        Accuracy.GOOD -> 2
        Accuracy.FAIR -> 1
        Accuracy.BASIC -> 0
    }
    return accuracy + (if (phone in model.languages.codes) 1 else 0) - (if (runsWell(model, enoughMemory)) 0 else 2)
}

/** Whisper Small (375 MB) and the 0.6B Parakeets are slow with little memory; the others are at most 240 MB. */
internal fun runsWell(model: Model, enoughMemory: Boolean): Boolean = enoughMemory || model.sizeMb < 300

internal fun fitText(model: Model, enoughMemory: Boolean): UiText =
    UiText(if (runsWell(model, enoughMemory)) R.string.fit_runs_well else R.string.fit_may_be_slow)

/** [spoken] is named when it is one of many the model knows. */
internal fun languagesText(model: Model, spoken: String): UiText {
    val including = model.languages.including
    return if (including == null || spoken !in model.languages.codes) UiText(model.languages.text)
    else UiText(including, Translation.languageName(spoken))
}

/** Why to pick [second] over [first]. */
internal fun secondReason(first: Model, second: Model): UiText = UiText(
    when {
        second.accuracy < first.accuracy -> R.string.reason_more_accurate
        second.sizeMb < first.sizeMb -> R.string.reason_smaller
        else -> R.string.reason_more_languages
    },
)

private const val PARAKEET_ULTRA = "sherpa-onnx-parakeet-ultra-int8"
private const val PARAKEET_110M = "sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8"
private const val SENSE_VOICE = "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17"
private const val WHISPER_BASE = "sherpa-onnx-whisper-base"
private const val WHISPER_SMALL = "sherpa-onnx-whisper-small"
