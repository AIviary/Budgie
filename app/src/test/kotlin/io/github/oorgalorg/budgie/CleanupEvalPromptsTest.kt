package io.github.oorgalorg.budgie

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * scripts/cleanup_eval/run.py tests the prompts in prompts.json on a real model. This keeps them
 * equal to what the app sends. After changing a prompt, run this test with
 * `BUDGIE_WRITE_EVAL_PROMPTS=1` to write the file again.
 */
class CleanupEvalPromptsTest {
    // The tests run in app/, or in the project folder from some IDEs.
    private val file = listOf("../scripts/cleanup_eval/prompts.json", "scripts/cleanup_eval/prompts.json")
        .map(::File).first { it.isFile }

    private fun current(): Map<String, String> =
        (CleanupStyle.entries.associate { it.id to it.settings } + ("rewrite" to CleanupSettings(Wording.REWRITE)) +
            ("compact_minimal" to CleanupStyle.COMPACT.settings.copy(wording = Wording.MINIMAL)) + tones())
            .mapValues { (_, settings) -> CleanupComposer.compose(settings) }

    /** Each tone with the style that keeps the words and the one that may change them. */
    private fun tones() = (Tone.entries - Tone.MINE).flatMap { tone ->
        listOf(CleanupStyle.EVERYDAY, CleanupStyle.POLISHED).map { "${it.id}_${tone.stored}" to it.settings.copy(tone = tone) }
    }

    @Test fun `the evaluated prompts are the app's`() {
        val stored = JSONObject(file.readText(Charsets.UTF_8))
        val hint = Vocabulary.parse("{terms}").promptHint("{terms}")
        if (System.getenv("BUDGIE_WRITE_EVAL_PROMPTS") == "1") {
            stored.put("note", PostProcessor.TRANSCRIPT_NOTE).put("hint", hint)
            for (old in stored.getJSONObject("prompts").keys().asSequence().toList()) if (old != "before") stored.getJSONObject("prompts").remove(old)
            for ((name, text) in current()) stored.getJSONObject("prompts").put(name, text)
            file.writeText(stored.toString(1) + "\n", Charsets.UTF_8)
        }
        assertEquals(PostProcessor.TRANSCRIPT_NOTE, stored.getString("note"))
        assertEquals(hint, stored.getString("hint"))
        for ((name, text) in current()) assertEquals(name, text, stored.getJSONObject("prompts").optString(name))
    }
}
