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

    private fun names(spoken: String, enough: Boolean, phone: String = spoken) =
        suggestModels(spoken, phone, enough).let { it.first.name to it.second?.name }

    @Test fun `the models per language, with enough memory and with less`() {
        assertEquals("Parakeet Ultra" to "Parakeet 110M", names("en", true))
        assertEquals("Parakeet 110M" to "Parakeet Ultra", names("en", false))
        for (code in ModelLanguages.EUROPEAN.codes - "en") {
            assertEquals(code, "Parakeet Ultra" to "Whisper Small", names(code, true))
            assertEquals(code, "Whisper Base" to "Parakeet Ultra", names(code, false))
        }
        for (code in listOf("zh", "ja", "ko")) {
            assertEquals(code, "SenseVoice Small" to "Whisper Small", names(code, true))
            assertEquals(code, "SenseVoice Small" to "Whisper Base", names(code, false))
        }
        for (enough in listOf(true, false)) assertEquals("SenseVoice Small" to null, names("yue", enough))
        for (code in listOf("tr", "th", "ar", "")) {
            assertEquals(code, "Whisper Small" to "Whisper Base", names(code, true))
            assertEquals(code, "Whisper Base" to "Whisper Small", names(code, false))
        }
    }

    @Test fun `the phone's language changes only the second model, and stands in for a detected one`() {
        assertEquals("Parakeet Ultra" to "SenseVoice Small", names("en", true, phone = "ja"))
        for (spoken in languages - "") for (phone in languages) for (enough in listOf(true, false)) {
            assertEquals(names(spoken, enough).first, names(spoken, enough, phone).first)
        }
        assertEquals(names("de", true), names("", true, phone = "de"))
    }

    @Test fun `every suggestion is offered, knows the language, and has a true reason`() {
        for (spoken in languages) for (phone in languages) for (enough in listOf(true, false)) {
            val (first, second) = suggestModels(spoken, phone, enough)
            val language = spoken.ifEmpty { phone }
            for (model in listOfNotNull(first, second)) {
                assertTrue(model in offered)
                assertTrue("$language: ${model.name}", language.isEmpty() || language in model.languages.codes)
            }
            if (second == null) continue
            assertFalse(first == second)
            val larger = second.sizeMb > first.sizeMb
            when (val reason = (secondReason(first, second) as UiText.Res).id) {
                R.string.reason_more_accurate -> assertTrue(larger && second.accuracy < first.accuracy)
                R.string.reason_smaller -> assertTrue(!larger && second.accuracy > first.accuracy)
                else -> {
                    assertEquals(R.string.reason_more_languages, reason)
                    assertTrue(larger && second.languages.codes.size > first.languages.codes.size)
                }
            }
        }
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
        assertEquals(listOf("Whisper Small", "Parakeet Ultra"), offered.filter { !runsWell(it, enoughMemory = false) }.map { it.name })
        assertTrue(offered.all { runsWell(it, enoughMemory = true) })
    }

    @Test fun `the languages line names the language when the model knows it among many`() {
        fun line(name: String, spoken: String) = TestStrings.of(languagesText(MODEL_CATALOG.first { it.name == name }, spoken))
        assertEquals("25 European languages, including Spanish", line("Parakeet Ultra", "es"))
        assertEquals("25 European languages", line("Parakeet Ultra", "th"))
        assertEquals("99 languages, including Thai", line("Whisper Small", "th"))
        assertEquals("99 languages", line("Whisper Small", "yue"))
        assertEquals("English only", line("Parakeet 110M", "en"))
        assertEquals("Mandarin, Cantonese, Japanese, Korean and English", line("SenseVoice Small", "yue"))
        assertEquals(25, ModelLanguages.EUROPEAN.codes.size)
        assertEquals(99, ModelLanguages.WHISPER.codes.size)
        for (set in ModelLanguages.entries) assertTrue(set.name, languages.containsAll(set.codes))
    }
}
