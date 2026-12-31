package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The models the setup assistant suggests, and the words in the model rows. */
class ModelSuggestionTest {
    private val offered = MODEL_CATALOG.filter { !it.legacy }
    private val languages = Prefs.LANGUAGES.map { it.first }

    private val under6 = PhoneMemory.UNDER_6_GB
    private val from6 = PhoneMemory.FROM_6_GB
    private val from12 = PhoneMemory.FROM_12_GB

    private fun names(spoken: String, memory: PhoneMemory, phone: String = spoken) =
        suggestModels(spoken, phone, memory).let { it.first.model.name to it.second?.model?.name }

    /** What the assistant shows of a suggestion: the model, why, and the red lines. */
    private fun Suggested.said() = listOf(model.name, reason?.shown) + issues.map { it.shown }

    @Test fun `the models when the phone has the same language`() {
        assertEquals("Parakeet Ultra" to "Parakeet 110M", names("en", from6))
        assertEquals("Parakeet 110M" to "Parakeet Ultra", names("en", under6))
        for (code in listOf("de", "fr", "es")) {
            assertEquals(code, "Parakeet Ultra" to "Canary 180M Flash", names(code, from6))
            assertEquals(code, "Canary 180M Flash" to "Parakeet Ultra", names(code, under6))
        }
        for (code in ModelLanguages.EUROPEAN.codes - ModelLanguages.CANARY.codes) for (memory in listOf(from6, from12)) {
            assertEquals(code, "Parakeet Ultra" to "Whisper Small", names(code, memory))
            assertEquals(code, "Whisper Base" to "Parakeet Ultra", names(code, under6))
        }
        for (code in listOf("zh", "ja", "ko")) {
            assertEquals(code, "SenseVoice Small" to "Whisper Small", names(code, from12))
            assertEquals(code, "SenseVoice Small" to "Whisper Small", names(code, from6))
            assertEquals(code, "SenseVoice Small" to "Whisper Base", names(code, under6))
        }
        assertEquals("SenseVoice Small" to null, names("yue", from6))
        assertEquals("SenseVoice Small" to "Qwen3-ASR 0.6B", names("yue", from12))
        for (code in listOf("hi", "tr", "th", "id", "ms", "ar")) {
            assertEquals(code, "Qwen3-ASR 0.6B" to "Whisper Small", names(code, from12))
            assertEquals(code, "Whisper Small" to "Qwen3-ASR 0.6B", names(code, from6))
            assertEquals("Qwen is too much for it", "Whisper Base" to "Whisper Small", names(code, under6))
        }
        for (code in listOf("sw", "")) for (memory in listOf(from6, from12)) {
            assertEquals(code, "Whisper Small" to "Whisper Base", names(code, memory))
            assertEquals(code, "Whisper Base" to "Whisper Small", names(code, under6))
        }
        assertEquals("detected: the phone's", names("de", from6), names("", from6, phone = "de"))
    }

    @Test fun `the first model knows both languages, unless only Whisper does`() {
        assertEquals("Parakeet Ultra" to "Parakeet 110M", names("en", from6, phone = "es"))
        assertEquals("Canary 180M Flash" to "Parakeet Ultra", names("en", under6, phone = "es"))
        for (memory in PhoneMemory.entries) assertEquals("SenseVoice Small" to "Parakeet Ultra", names("en", memory, phone = "ja"))
        assertEquals("Parakeet Ultra" to "Whisper Small", names("en", from6, phone = "hi"))
        assertEquals("Parakeet 110M" to "Whisper Base", names("en", under6, phone = "hi"))
        assertEquals("Qwen3-ASR 0.6B" to "Parakeet Ultra", names("en", from12, phone = "hi"))
        assertEquals("no model knows both", "Parakeet Ultra" to "Canary 180M Flash", names("de", from6, phone = "yue"))
    }

    @Test fun `each suggestion says why, and in red what speaks against it`() {
        fun said(spoken: String, memory: PhoneMemory, phone: String) = suggestModels(spoken, phone, memory).let { listOfNotNull(it.first.said(), it.second?.said()) }
        assertEquals(
            listOf(
                listOf("Parakeet Ultra", "Best model for English on this phone", "Doesn't support Hindi"),
                listOf("Whisper Small", "Supports both English and Hindi", "Only fair accuracy in English"),
            ),
            said("en", from6, "hi"),
        )
        assertEquals(
            listOf(
                listOf(
                    "Canary 180M Flash", "Best model for both English and Spanish on this phone",
                    "Can't detect which language you speak: change Your language in the settings each time you switch",
                ),
                listOf("Parakeet Ultra", "More accurate than the suggested model", "May be slow on this phone"),
            ),
            said("en", under6, "es"),
        )
        assertEquals(
            listOf(
                listOf("Parakeet Ultra", "Best model for German on this phone"),
                listOf("Canary 180M Flash", "Smaller download than the suggested model", "Less accurate than Parakeet Ultra"),
            ),
            said("de", from6, "de"),
        )
    }

    @Test fun `every suggestion is offered, knows the language, and tells the truth`() {
        for (spoken in languages) for (phone in languages) for (memory in PhoneMemory.entries) {
            val (first, second) = suggestModels(spoken, phone, memory)
            val language = spoken.ifEmpty { phone }
            assertTrue("$spoken $phone", runsWell(first.model, memory))
            for (it in listOfNotNull(first, second)) {
                assertTrue(it.model in offered)
                assertTrue("$language: ${it.model.name}", language.isEmpty() || language in it.model.languages.codes)
                val ids = it.issues.map { issue -> (issue as UiText.Res).id }
                assertEquals(phone.isNotEmpty() && phone !in it.model.languages.codes, R.string.issue_not_supported in ids)
                assertEquals(!runsWell(it.model, memory), R.string.fit_may_be_slow in ids)
            }
            if (second == null) continue
            val (a, b) = first.model to second.model
            assertFalse(a == b)
            when (val reason = (second.reason as UiText.Res).id) {
                R.string.reason_supports_both -> assertTrue(phone in b.languages.codes && phone !in a.languages.codes)
                R.string.reason_better -> assertTrue(b.accuracy < a.accuracy)
                R.string.reason_smaller_download -> assertTrue(b.sizeMb < a.sizeMb)
                else -> {
                    assertEquals(R.string.reason_knows_more_languages, reason)
                    assertTrue("$spoken $phone $memory", b.languages.codes.size > a.languages.codes.size)
                }
            }
        }
    }

    @Test fun `a phone reports less memory than it is sold with`() {
        assertEquals(under6, PhoneMemory.of(4_100_000_000))
        assertEquals(from6, PhoneMemory.of(5_600_000_000))
        assertEquals("8 GB", from6, PhoneMemory.of(8_589_934_592))
        assertEquals(from12, PhoneMemory.of(11_500_000_000))
    }

    @Test fun `the phone's language as a dictation language`() {
        fun of(language: String, country: String = "") = dictationLanguage(Locale.Builder().setLanguage(language).setRegion(country).build())
        assertEquals("de", of("de", "AT"))
        assertEquals("zh", of("zh", "TW"))
        assertEquals("yue", of("zh", "HK"))
        assertEquals("yue", of("zh", "MO"))
        assertEquals("he", of("iw"))
        assertEquals("id", of("in"))
        assertEquals("no", of("nb"))
        assertEquals("tl", of("fil"))
        assertEquals("a language no model knows", "", of("ga"))
    }

    @Test fun `the language step proposes the phone's language only on a first run`() {
        assertEquals("de", proposedLanguage(null, setupDone = false, phone = "de"))
        assertEquals("", proposedLanguage(null, setupDone = true, phone = "de"))
        assertEquals("fr", proposedLanguage("fr", setupDone = false, phone = "de"))
        assertEquals("detection stays picked", "", proposedLanguage("", setupDone = false, phone = "de"))
    }

    @Test fun `the large models may be slow with less memory`() {
        fun slow(memory: PhoneMemory) = offered.filter { !runsWell(it, memory) }.map { it.name }
        assertEquals(listOf("Whisper Small", "Parakeet Ultra", "Qwen3-ASR 0.6B"), slow(under6))
        assertEquals(listOf("Qwen3-ASR 0.6B"), slow(from6))
        assertEquals(emptyList<String>(), slow(from12))
    }

    @Test fun `the languages line names the language when the model knows it among many`() {
        fun line(name: String, spoken: String) = TestStrings.of(languagesText(MODEL_CATALOG.first { it.name == name }, spoken))
        assertEquals("25 European languages, including Spanish", line("Parakeet Ultra", "es"))
        assertEquals("25 European languages", line("Parakeet Ultra", "th"))
        assertEquals("99 languages, including Thai", line("Whisper Small", "th"))
        assertEquals("99 languages", line("Whisper Small", "yue"))
        assertEquals("English only", line("Parakeet 110M", "en"))
        assertEquals("Mandarin, Cantonese, Japanese, Korean and English", line("SenseVoice Small", "yue"))
        assertEquals("English, German, French and Spanish", line("Canary 180M Flash", "de"))
        assertEquals("30 languages, including Hindi", line("Qwen3-ASR 0.6B", "hi"))
        assertEquals(30, ModelLanguages.QWEN.codes.size)
        assertEquals(25, ModelLanguages.EUROPEAN.codes.size)
        assertEquals(99, ModelLanguages.WHISPER.codes.size)
        for (set in ModelLanguages.entries) assertTrue(set.name, languages.containsAll(set.codes))
    }
}
