package com.evilknivel.phonewhisper

import org.junit.Assert.*
import org.junit.Test

class LiveSegmenterTest {

    @Test fun `short phrases wait for more speech, then go out together`() {
        val planner = LiveSegmenter.PartPlanner(minSamples = 48000)
        assertNull(planner.add(0 until 16000))
        assertNull(planner.add(24000 until 40000))
        assertEquals(listOf(0 until 16000, 24000 until 40000, 44000 until 60000), planner.add(44000 until 60000))
        assertNull(planner.rest())
    }

    @Test fun `a long phrase is a part on its own`() {
        val planner = LiveSegmenter.PartPlanner(minSamples = 48000)
        assertEquals(listOf(0 until 64000), planner.add(0 until 64000))
    }

    @Test fun `what is left at the end is the last part`() {
        val planner = LiveSegmenter.PartPlanner(minSamples = 48000)
        planner.add(0 until 8000)
        assertEquals(listOf(0 until 8000), planner.rest())
        assertNull(planner.add(IntRange.EMPTY))
    }

    @Test fun `parts are joined with spaces and capitalized after a sentence end`() {
        assertEquals("Hello there. How are you", LiveSegmenter.joinParts(listOf("Hello there.", "", " how are you")))
        assertEquals("one, two", LiveSegmenter.joinParts(listOf("one,", "two")))
        assertEquals("", LiveSegmenter.joinParts(emptyList()))
    }

    @Test fun `a part starts after the audio the part before it used`() {
        // The first part ended at sample 20000; padding reached back into it.
        assertEquals(listOf(20001..30000, 40000..50000), LiveSegmenter.startAfter(listOf(15000..30000, 40000..50000), 20000))
        assertEquals(listOf(40000..50000), LiveSegmenter.startAfter(listOf(10000..20000, 40000..50000), 20000))
        assertEquals(listOf(0..100), LiveSegmenter.startAfter(listOf(0..100), -1))
        assertEquals(emptyList<IntRange>(), LiveSegmenter.startAfter(listOf(0..100), 100))
    }

    @Test fun `a capital at a join is lowered only when the dictation also has the word in lower case`() {
        assertEquals("we walked to the park and then the dog ran and jumped",
            LiveSegmenter.joinParts(listOf("we walked to the park", "And then the dog ran and jumped")))
        // Without that evidence the capital stays, even where it is likely wrong.
        assertEquals("we went to the park And the dog ran",
            LiveSegmenter.joinParts(listOf("we went to the park", "And the dog ran")))
        // Names, "I" and German nouns keep their capital.
        assertEquals("we met Anna and I said hi", LiveSegmenter.joinParts(listOf("we met", "Anna and", "I said hi")))
        assertEquals("ich habe das Haus gesehen", LiveSegmenter.joinParts(listOf("ich habe das", "Haus gesehen")))
        // Acronyms aren't words in lower case.
        assertEquals("we use the NASA data", LiveSegmenter.joinParts(listOf("we use the", "NASA data")))
        // After a sentence end the capital stays.
        assertEquals("And so. And the end", LiveSegmenter.joinParts(listOf("And so.", "And the end")))
    }

    @Test fun `Chinese and Japanese parts are joined without a space`() {
        assertEquals("今天天气很好。我们去公园", LiveSegmenter.joinParts(listOf("今天天气很好。", "我们去公园")))
        assertEquals("今日はいい天気です", LiveSegmenter.joinParts(listOf("今日は", "いい天気です")))
        // Korean uses spaces, and so does a switch to Latin script.
        assertEquals("안녕하세요 반갑습니다", LiveSegmenter.joinParts(listOf("안녕하세요", "반갑습니다")))
        assertEquals("我用 Budgie", LiveSegmenter.joinParts(listOf("我用", "Budgie")))
    }
}
