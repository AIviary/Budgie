package io.github.oorgalorg.budgie

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import io.github.oorgalorg.budgie.Translation.Method.AI
import io.github.oorgalorg.budgie.Translation.Method.WHISPER
import io.github.oorgalorg.budgie.Translation.Pick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which languages are stored and offered, how they are translated, the prompt and the texts. */
internal class TranslationTest {

    // --- Method and pick ---

    @Test fun `with a provider its model translates into any language`() {
        for (target in listOf("en", "es", "ja")) {
            for (whisper in listOf(true, false)) {
                assertEquals(AI, Translation.method(target, aiConfigured = true, whisperInstalled = whisper))
            }
        }
    }

    @Test fun `without a provider only English with an installed Whisper can be translated`() {
        assertEquals(WHISPER, Translation.method("en", aiConfigured = false, whisperInstalled = true))
        for ((target, whisper) in listOf("en" to false, "es" to true, "es" to false)) {
            assertNull("$target, Whisper $whisper", Translation.method(target, aiConfigured = false, whisperInstalled = whisper))
        }
    }

    @Test fun `a pick with a provider needs no lookup`() {
        for (target in listOf("en", "fr")) {
            for (whisper in listOf(true, false, null)) {
                assertEquals(Pick.Use(AI), Translation.pick(target, aiConfigured = true, whisperInstalled = whisper))
            }
        }
    }

    @Test fun `without a provider another language is refused, whatever is installed`() {
        for (whisper in listOf(true, false, null)) {
            assertEquals(Pick.Refuse, Translation.pick("de", aiConfigured = false, whisperInstalled = whisper))
        }
    }

    @Test fun `without a provider English waits for the Whisper lookup`() {
        assertEquals(Pick.CheckWhisper, Translation.pick("en", aiConfigured = false, whisperInstalled = null))
        assertEquals(Pick.Use(WHISPER), Translation.pick("en", aiConfigured = false, whisperInstalled = true))
        assertEquals(Pick.Refuse, Translation.pick("en", aiConfigured = false, whisperInstalled = false))
    }

    // --- Names ---

    @Test fun `a language is named from the settings' list, an unknown code by itself`() {
        assertEquals(Prefs.LANGUAGES.first { it.first == "es" }.second, Translation.languageName("es"))
        assertEquals(Prefs.LANGUAGES.first { it.first == "ja" }.second, Translation.languageName("ja"))
        assertEquals("tlh", Translation.languageName("tlh"))
    }

    // --- Stored languages ---

    @Test fun `parse keeps the stored order`() {
        assertEquals(listOf("fr", "en", "es"), Translation.parse("fr,en,es"))
    }

    @Test fun `parse trims and skips empty pieces`() {
        assertEquals(listOf("es", "de"), Translation.parse("  es , ,de,,  "))
        assertEquals(emptyList<String>(), Translation.parse(""))
        assertEquals(emptyList<String>(), Translation.parse(" , "))
    }

    @Test fun `parse lowers upper case and drops repeats`() {
        assertEquals(listOf("fr", "it"), Translation.parse("FR,It,fr,iT"))
    }

    @Test fun `parse drops codes it doesn't know, and the detect entry`() {
        assertEquals(listOf("pl"), Translation.parse("xx,pl,klingon"))
        // The language list's "" means "detect", which is no target.
        assertEquals(listOf("nl"), Translation.parse(",nl"))
    }

    @Test fun `parse keeps at most six, and unknown codes take no slot`() {
        assertEquals(listOf("en", "de", "fr", "es", "it", "nl"), Translation.parse("en,de,fr,es,it,nl,pl,pt"))
        assertEquals(listOf("en", "de", "fr", "es", "it", "nl"), Translation.parse("zz,en,yy,de,fr,EN,es,it,qq,nl,pl"))
        assertEquals(6, Translation.MAX_LANGUAGES)
    }

    @Test fun `parse of nothing stored is empty`() {
        assertEquals(emptyList<String>(), Translation.parse(null))
    }

    @Test fun `toggle appends a new code and removes a present one`() {
        assertEquals(listOf("es", "fr"), Translation.toggle(selected = listOf("es"), code = "fr"))
        assertEquals(listOf("es", "fr", "en"), Translation.toggle(listOf("es", "fr"), "en"))
        assertEquals(listOf("es", "en"), Translation.toggle(listOf("es", "fr", "en"), "fr"))
        assertEquals(emptyList<String>(), Translation.toggle(listOf("es"), "es"))
    }

    @Test fun `toggle leaves a full list unchanged when adding, and still removes from it`() {
        val full = listOf("en", "de", "fr", "es", "it", "nl")
        assertEquals(full, Translation.toggle(full, "pl"))
        assertEquals(listOf("en", "fr", "es", "it", "nl"), Translation.toggle(full, "de"))
    }

    // --- What is offered ---

    @Test fun `the spoken language is not offered`() {
        assertEquals(listOf("en", "es"), Translation.offered(listOf("de", "en", "es"), "de", aiConfigured = true))
        assertEquals(listOf("de", "en", "es"), Translation.offered(listOf("de", "en", "es"), "fr", aiConfigured = true))
    }

    @Test fun `with the language left to detection every picked language is offered`() {
        assertEquals(listOf("de", "en"), Translation.offered(listOf("de", "en"), "", aiConfigured = true))
    }

    @Test fun `without a provider only English is offered`() {
        assertEquals(listOf("en"), Translation.offered(listOf("de", "en", "es"), "", aiConfigured = false))
        assertEquals(listOf("en"), Translation.offered(listOf("de", "en", "es"), "de", aiConfigured = false))
        // English not picked, or English spoken: nothing.
        assertEquals(emptyList<String>(), Translation.offered(listOf("de", "es"), "", aiConfigured = false))
        assertEquals(emptyList<String>(), Translation.offered(listOf("de", "en"), "en", aiConfigured = false))
        assertEquals(emptyList<String>(), Translation.offered(emptyList(), "", aiConfigured = false))
    }

    @Test fun `the summary of nothing picked is empty`() {
        val nothing = Translation.Summary(offered = emptyList(), ownLanguage = null, needProvider = emptyList())
        assertEquals(nothing, Translation.summary(emptyList(), "", aiConfigured = true))
        assertEquals(nothing, Translation.summary(emptyList(), "de", aiConfigured = false))
    }

    @Test fun `with a provider the summary offers all but your own language`() {
        assertEquals(
            Translation.Summary(offered = listOf("es", "fr"), ownLanguage = null, needProvider = emptyList()),
            Translation.summary(listOf("es", "fr"), "", aiConfigured = true),
        )
        assertEquals(
            Translation.Summary(offered = listOf("es", "fr"), ownLanguage = "de", needProvider = emptyList()),
            Translation.summary(listOf("es", "de", "fr"), "de", aiConfigured = true),
        )
        // A spoken language that wasn't picked is not mentioned.
        assertEquals(
            Translation.Summary(offered = listOf("es"), ownLanguage = null, needProvider = emptyList()),
            Translation.summary(listOf("es"), "de", aiConfigured = true),
        )
    }

    @Test fun `without a provider the summary lists what needs one, apart from your own language`() {
        assertEquals(
            Translation.Summary(offered = listOf("en"), ownLanguage = "de", needProvider = listOf("it", "pl")),
            Translation.summary(listOf("it", "de", "en", "pl"), "de", aiConfigured = false),
        )
        assertEquals(
            Translation.Summary(offered = emptyList(), ownLanguage = "en", needProvider = listOf("es")),
            Translation.summary(listOf("en", "es"), "en", aiConfigured = false),
        )
        assertEquals(
            Translation.Summary(offered = emptyList(), ownLanguage = null, needProvider = listOf("es", "fr")),
            Translation.summary(listOf("es", "fr"), "", aiConfigured = false),
        )
    }

    // --- Messages ---

    @Test fun `each pick has its message and duration`() {
        assertEquals(UiText(R.string.translating_into, UiText.Language("es")) to 2000L, Translation.pickMessage("es", AI))
        assertEquals(UiText(R.string.translating_into, UiText.Language("en")) to 2000L, Translation.pickMessage("en", AI))
        assertEquals(
            UiText(R.string.translating_into_with_whisper_on, UiText.Language("en")) to 2000L,
            Translation.pickMessage("en", WHISPER),
        )
        assertEquals(
            UiText(R.string.to_translate_set_up_an) to 4000L,
            Translation.pickMessage("fr", null),
        )
    }

    // --- The prompt ---

    @Test fun `a prompt of your own is wrapped, with the translation first and last`() {
        val own = "Fix typos. Never translate."
        val prompt = Translation.prompt(own, "de", "es")
        val parts = prompt.split("\n\n")
        assertEquals(3, parts.size)
        assertTrue(Translation.languageName("de") in parts[0] && Translation.languageName("es") in parts[0])
        assertEquals(own, parts[1])
        assertTrue(Translation.languageName("de") in parts[2] && Translation.languageName("es") in parts[2])
        assertTrue(parts[2].endsWith("."))
    }

    @Test fun `without a source language the prompt names none`() {
        val own = "Tidy it up."
        val withSource = Translation.prompt(own, "de", "fr")
        val without = Translation.prompt(own, "", "fr")
        assertEquals(3, without.split("\n\n").size)
        assertEquals(own, without.split("\n\n")[1])
        assertTrue(Translation.languageName("fr") in without)
        assertFalse(Translation.languageName("de") in without)
        assertTrue(without.length < withSource.length)
        assertFalse(" from " in without)
    }

    @Test fun `a preset opens with the translation and closes with it`() {
        for (preset in listOf(PostProcessor.SIMPLE_PROMPT, PostProcessor.DEV_PROMPT)) {
            val prompt = Translation.prompt(preset, "de", "es")
            val parts = prompt.split("\n\n")
            assertTrue(Translation.languageName("de") in parts.first() && Translation.languageName("es") in parts.first())
            assertTrue(Translation.languageName("de") in parts.last() && Translation.languageName("es") in parts.last())
            assertTrue(parts.last().endsWith("."))
        }
    }

    @Test fun `a preset goes in without its rule to keep the language`() {
        for (preset in listOf(PostProcessor.SIMPLE_PROMPT, PostProcessor.DEV_PROMPT)) {
            val kept = PostProcessor.withoutKeepLanguageRule(preset)
            assertNotEquals(preset, kept)
            val prompt = Translation.prompt(preset, "", "es")
            assertTrue("\n\n$kept\n\n" in prompt)
            val gone = preset.split("\n", ". ").map { it.trim() }.filter { it.length > 12 && it !in kept }
            assertTrue(gone.isNotEmpty())
            for (piece in gone) assertFalse(piece, piece in prompt)
        }
    }

    // --- The Translation screen and the main screen ---

    private fun names(vararg codes: String) = codes.map(UiText::Language).joined(", ")
    private fun status(vararg parts: UiText) = parts.toList().joined("\n\n")
    private val howTo = UiText(R.string.hold_the_button_until_the)

    @Test fun `with a provider the status says its model translates, from your language if set`() {
        assertEquals(
            status(
                howTo,
                UiText(R.string.your_cleanup_and_translation_model_translates, UiText.Language("de")),
                listOf(UiText(R.string.offered, names("es", "fr"))).joined(" "),
            ),
            Translation.statusText(listOf("es", "fr"), "de", aiConfigured = true, whisperInstalled = null),
        )
        assertEquals(
            status(
                howTo,
                UiText(R.string.your_cleanup_and_translation_model),
                UiText(R.string.no_languages_picked_yet),
            ),
            Translation.statusText(emptyList(), "", aiConfigured = true, whisperInstalled = false),
        )
    }

    @Test fun `without a provider the status says what translates once the lookup answered`() {
        val offeredEn = listOf(UiText(R.string.offered, names("en"))).joined(" ")
        assertEquals(
            status(howTo, UiText(R.string.no_cleanup_and_translation_provider), offeredEn),
            Translation.statusText(listOf("en"), "", aiConfigured = false, whisperInstalled = true),
        )
        assertEquals(
            status(howTo, UiText(R.string.translation_needs_a_cleanup_and), offeredEn),
            Translation.statusText(listOf("en"), "", aiConfigured = false, whisperInstalled = false),
        )
        // Until the lookup answers, that paragraph is left out.
        assertEquals(
            status(howTo, offeredEn),
            Translation.statusText(listOf("en"), "", aiConfigured = false, whisperInstalled = null),
        )
    }

    @Test fun `the languages paragraph names your own language and those that need a provider`() {
        assertEquals(
            status(
                howTo,
                UiText(R.string.translation_needs_a_cleanup_and),
                listOf(
                    UiText(R.string.offered, names("en")),
                    UiText(R.string.is_your_own_language_so, UiText.Language("de")),
                    UiText(R.string.these_need_a_provider, names("it", "pl")),
                ).joined(" "),
            ),
            Translation.statusText(listOf("it", "de", "en", "pl"), "de", aiConfigured = false, whisperInstalled = false),
        )
        assertEquals(
            status(
                howTo,
                UiText(R.string.no_cleanup_and_translation_provider),
                listOf(
                    UiText(R.string.none_of_them_is_offered),
                    UiText(R.string.these_need_a_provider, names("es", "fr")),
                ).joined(" "),
            ),
            Translation.statusText(listOf("es", "fr"), "", aiConfigured = false, whisperInstalled = true),
        )
        assertEquals(
            status(
                howTo,
                UiText(R.string.your_cleanup_and_translation_model_translates, UiText.Language("en")),
                listOf(
                    UiText(R.string.none_of_them_is_offered),
                    UiText(R.string.is_your_own_language_so, UiText.Language("en")),
                ).joined(" "),
            ),
            Translation.statusText(listOf("en"), "en", aiConfigured = true, whisperInstalled = null),
        )
    }

    @Test fun `the main screen lists only the offered codes`() {
        assertEquals(
            UiText(R.string.hold_the_button_then_slide),
            Translation.mainSubtitle(emptyList(), "", aiConfigured = true),
        )
        assertEquals(
            UiText(R.string.hold_the_button_then_slide_inward),
            Translation.mainSubtitle(listOf("de", "es"), "", aiConfigured = false),
        )
        assertEquals(
            UiText(R.string.hold_the_button_then_slide_inward_offered, "ES · FR"),
            Translation.mainSubtitle(listOf("es", "de", "fr"), "de", aiConfigured = true),
        )
        assertEquals(
            UiText(R.string.hold_the_button_then_slide_inward_offered, "EN"),
            Translation.mainSubtitle(listOf("es", "en"), "", aiConfigured = false),
        )
    }

    // --- Which Whisper can translate (the names, without metadata) ---

    private fun whisperAt(encoder: String) = OfflineRecognizerConfig(
        modelConfig = OfflineModelConfig(whisper = OfflineWhisperModelConfig(encoder = encoder, decoder = "unused")),
    )

    @Test fun `an English-only Whisper name means it can't translate`() {
        // The files don't exist, so there is no metadata: the names decide.
        assertFalse(LocalTranscriber.isMultilingualWhisper(whisperAt("/nowhere/whisper-x/tiny.en-encoder.int8.onnx")))
        assertFalse(LocalTranscriber.isMultilingualWhisper(whisperAt("/nowhere/sherpa-onnx-whisper-tiny.en/encoder.onnx")))
    }

    @Test fun `a multilingual Whisper name can translate, and a config without Whisper can't`() {
        assertTrue(LocalTranscriber.isMultilingualWhisper(whisperAt("/nowhere/sherpa-onnx-whisper-small/small-encoder.int8.onnx")))
        assertFalse(LocalTranscriber.isMultilingualWhisper(OfflineRecognizerConfig()))
    }
}
