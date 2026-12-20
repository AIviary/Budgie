package io.github.oorgalorg.budgie

import android.content.ComponentCallbacks2
import io.github.oorgalorg.budgie.Prefs.idleReleaseMinutes
import io.github.oorgalorg.budgie.Prefs.lazyModelLoad
import io.github.oorgalorg.budgie.Prefs.threadChoiceDefault
import io.github.oorgalorg.budgie.Prefs.liveTranscription
import io.github.oorgalorg.budgie.Prefs.maxRecordingMinutes
import io.github.oorgalorg.budgie.Prefs.releaseOnScreenOff
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CustomServerTest {
    @Test fun `normalizes custom API addresses`() {
        assertEquals("https://api.groq.com/openai/v1", normalizeBaseUrl("https://api.groq.com/openai/v1/"))
        assertEquals("http://192.168.1.10:8000/v1", normalizeBaseUrl(" http://192.168.1.10:8000 "))
        assertEquals("https://example.com/v1", normalizeBaseUrl("example.com"))
        assertEquals("http://pc:8000/v1", normalizeBaseUrl("http://pc:8000/v1/audio/transcriptions"))
        assertEquals("https://x.io/api/v1", normalizeBaseUrl("https://x.io/api/v1/chat/completions"))
        assertEquals("", normalizeBaseUrl("  "))
    }

    @Test fun `custom target uses the address and needs no key`() {
        val prefs = FakePrefs(
            "transcription_provider" to "custom",
            CUSTOM_BASE_URL_PREF to "pc.example.com:8000",
            "custom_transcription_model" to "Systran/faster-whisper-small",
        )
        val target = prefs.transcriptionTarget()
        assertEquals("https://pc.example.com:8000/v1", target.baseUrl)
        assertEquals("Systran/faster-whisper-small", target.model)
        assertTrue(target.isConfigured)
        assertFalse(FakePrefs("transcription_provider" to "custom").transcriptionTarget().isConfigured)
        assertEquals(
            listOf("custom API address"),
            missingSetup(true, AccessibilityState.RUNNING, false, false,
                FakePrefs("transcription_provider" to "custom").transcriptionTarget(), false,
                FakePrefs().postProcessingTarget())
        )
    }

    @Test fun `a plain http custom address is not configured`() {
        // Android refuses cleartext requests, so the address would only fail later with a vague error.
        val target = FakePrefs("transcription_provider" to "custom", CUSTOM_BASE_URL_PREF to "http://pc:8000")
            .transcriptionTarget()
        assertTrue(target.usesCleartext)
        assertFalse(target.isConfigured)
        assertEquals("https address for the custom server", target.missingSetup)
        assertEquals(
            "Plain http is blocked: use an https address",
            ErrorMessages.cloud("CLEARTEXT communication to pc not permitted by network security policy", null),
        )
    }

    @Test fun `local network addresses are recognised`() {
        for (local in listOf(
            "https://192.168.1.10:8000/v1", "https://10.0.0.2/v1", "https://172.20.1.1/v1", "https://169.254.3.4/v1",
            "https://100.101.102.103:8443/v1", "https://pc:8000/v1", "https://pc.local/v1", "https://box.tail1234.ts.net/v1",
            "https://[fd12::1]:8000/v1", "https://[fe80::1]/v1",
        )) assertTrue(local, looksLikeLocalNetwork(local))
        for (public in listOf(
            "https://api.groq.com/openai/v1", "https://172.32.0.1/v1", "https://100.128.0.1/v1", "https://8.8.8.8/v1",
            "https://localhost:8000/v1", "", "https://[2001:db8::1]/v1",
        )) assertFalse(public, looksLikeLocalNetwork(public))
        assertTrue(ErrorMessages.cloud("connect failed: EPERM (Operation not permitted)", null).startsWith("Local network access"))
    }

    @Test fun `cleanup errors keep their status code`() {
        assertEquals("API key rejected", ErrorMessages.cloud("Something odd", 401))
        assertEquals(401, PostProcessor.Result(null, "Something odd", 401).statusCode)
    }

    @Test fun `custom model list is not filtered`() {
        val json = """{"data":[{"id":"whisper-large-v3-turbo"},{"id":"llama-3.3-70b-versatile"}]}"""
        assertEquals(listOf("llama-3.3-70b-versatile", "whisper-large-v3-turbo"), OpenAiModels.parseIds(json))
    }
}

class ErrorMessagesTest {
    @Test fun `maps common failures to short messages`() {
        assertEquals("API key rejected", ErrorMessages.cloud("Incorrect API key provided", 401))
        assertEquals("API key rejected", ErrorMessages.cloud("API key not valid. Please pass a valid API key.", null))
        assertEquals("Rate limited, try again shortly", ErrorMessages.cloud("x", 429))
        assertEquals("Server error (503)", ErrorMessages.cloud("HTTP 503", 503))
        assertEquals("Request timed out", ErrorMessages.cloud("timeout", null))
        assertEquals("No connection", ErrorMessages.cloud("Unable to resolve host \"api.openai.com\"", null))
        assertEquals("Model not found: check the model setting", ErrorMessages.cloud("The model `foo` does not exist", 404))
        assertEquals("Audio file is too short", ErrorMessages.cloud("Audio file is too short", 400))
        assertEquals("Recording too long for this provider", ErrorMessages.cloud("Payload Too Large", 413))
    }

    @Test fun `local errors name the cause, out of memory gets advice`() {
        assertEquals("Local transcription failed: boom", ErrorMessages.local(IllegalStateException("boom")))
        assertEquals("Local transcription failed: IllegalStateException", ErrorMessages.local(IllegalStateException()))
        assertEquals("Not enough memory: try a shorter recording or a smaller model", ErrorMessages.local(OutOfMemoryError()))
    }
}

class InsertTextTest {
    @Test fun `inserts at the caret and replaces a selection`() {
        assertEquals("Hello big world", insertAtCaret("Hello world", null, false, 6, 6, "big ")?.text)
        assertEquals("Hello there", insertAtCaret("Hello world", null, false, 6, 11, "there")?.text)
    }

    @Test fun `placeholder counts as empty`() {
        assertEquals("hi", insertAtCaret("Message", "Message", false, -1, -1, "hi")?.text)
        assertEquals("hi", insertAtCaret("Type here", null, true, 0, 0, "hi")?.text)
        assertEquals("hi", insertAtCaret("", null, false, -1, -1, "hi")?.text)
    }

    @Test fun `unknown caret in a non-empty field means paste instead`() {
        // Telegram reports its placeholder as text without hint info; guessing would keep it.
        assertNull(insertAtCaret("Message", null, false, -1, -1, "hi")?.text)
        assertNull(insertAtCaret("abc", null, false, 5, 5, "hi")?.text)
    }

    @Test fun `caret goes after the inserted text`() {
        assertEquals(Insertion("Hello big world", 10), insertAtCaret("Hello world", null, false, 6, 6, "big "))
        assertEquals(Insertion("Hello there", 11), insertAtCaret("Hello world", null, false, 11, 6, "there"))
        assertEquals(Insertion("hi", 2), insertAtCaret("Message", "Message", false, -1, -1, "hi"))
    }

    @Test fun `text only goes to the app the dictation started in`() {
        assertTrue(sameTargetApp("com.whatsapp", "com.whatsapp"))
        assertFalse(sameTargetApp("com.whatsapp", "org.telegram.messenger"))
        assertTrue(sameTargetApp(null, "com.whatsapp"))
        assertTrue(sameTargetApp("com.whatsapp", null))
    }
}

class PromptMigrationTest {
    @Test fun `old preset versions become the current presets`() {
        val oldDev = javaClass.classLoader!!.getResource("legacy_dev_prompt.txt")!!.readText()
        assertEquals(PostProcessor.DEV_PROMPT, PostProcessor.migratePrompt(oldDev))
        assertEquals(
            PostProcessor.SIMPLE_PROMPT,
            PostProcessor.migratePrompt("Clean up this speech-to-text transcript. Fix punctuation, capitalization, and obvious speech-to-text errors. Keep the original meaning. Return only the cleaned text.")
        )
        assertEquals(
            PostProcessor.SIMPLE_PROMPT,
            PostProcessor.migratePrompt("Clean up this speech-to-text transcript. Fix punctuation, capitalization, and obvious speech-to-text errors. Keep the original meaning and the original language: never translate. Return only the cleaned text.")
        )
        assertEquals(PostProcessor.SIMPLE_PROMPT, PostProcessor.migratePrompt("Clean up this speech-to-text transcript. Fix punctuation, capitalization, and obvious speech-to-text errors. When the speaker corrects themselves (for example \"at five, no wait, six\" or \"Tuesday, I mean Wednesday\"), keep only the correction: \"at six\", \"Wednesday\". When the speaker lists three or more items, steps or options, put each on its own line: numbered (1., 2., 3.) when the order matters or the speaker counts them, otherwise bulleted with \"- \". Keep everything else as ordinary sentences. Keep the original meaning and the original language: never translate. Return only the cleaned text."))
        assertEquals(PostProcessor.SIMPLE_PROMPT, PostProcessor.migratePrompt("Clean up this speech-to-text transcript. Fix punctuation, capitalization, and obvious speech-to-text errors. The recognizer's own punctuation is often wrong: a sentence that asks something ends with a question mark, even a casual or trailing question such as \"anything else I'm missing\". When the speaker corrects themselves (for example \"at five, no wait, six\" or \"Tuesday, I mean Wednesday\"), keep only the correction: \"at six\", \"Wednesday\". When the speaker lists three or more items, steps or options, put each on its own line: numbered (1., 2., 3.) when the order matters or the speaker counts them, otherwise bulleted with \"- \". A list that is part of a sentence or a question stays in it, separated by commas. Keep everything else as ordinary sentences. Keep the original meaning and the original language: never translate. Return only the cleaned text."))
        assertTrue("restarts a phrase" in PostProcessor.SIMPLE_PROMPT)
        assertTrue("question mark" in PostProcessor.SIMPLE_PROMPT)
        assertTrue("corrects themselves" in PostProcessor.SIMPLE_PROMPT)
        assertTrue("numbered" in PostProcessor.SIMPLE_PROMPT && "bulleted" in PostProcessor.SIMPLE_PROMPT)
        assertEquals("my own prompt", PostProcessor.migratePrompt("my own prompt"))
        assertNull(PostProcessor.migratePrompt(null))
        assertTrue("never translate" in PostProcessor.SIMPLE_PROMPT)
        assertEquals(PostProcessor.SIMPLE_PROMPT, PostProcessor.DEFAULT_PROMPT)
    }
}

class CatalogTest {
    @Test fun `every model says which languages it understands`() {
        assertTrue(MODEL_CATALOG.all { it.languages.isNotBlank() })
        assertTrue(MODEL_CATALOG.filter { "German" in it.languages }.map { it.name }.containsAll(listOf("Parakeet 0.6B", "Parakeet Ultra")))
    }

    @Test fun `loose-file models are pinned to a commit and sized correctly`() {
        for (model in MODEL_CATALOG.filter { it.files.isNotEmpty() }) {
            assertTrue(model.name, Regex("/resolve/[0-9a-f]{40}$").containsMatchIn(model.baseUrl!!))
            val mb = model.files.sumOf { it.size } / 1_000_000.0
            assertEquals(model.name, mb, model.sizeMb.toDouble(), 1.0)
        }
    }

    @Test fun `prune keeps only the files the recognizer loads`() = TestModels.withDir(
        "sherpa-onnx-whisper-base.en",
        listOf("base.en-encoder.onnx", "base.en-encoder.int8.onnx", "base.en-decoder.onnx",
            "base.en-decoder.int8.onnx", "base.en-tokens.txt", ModelDownloader.INSTALLED_MARKER),
    ) { dir ->
        File(dir, "test_wavs").mkdirs()
        File(dir, "test_wavs/0.wav").writeText("x")

        ModelDownloader.pruneUnusedFiles(dir)

        assertEquals(
            setOf("base.en-encoder.int8.onnx", "base.en-decoder.int8.onnx", "base.en-tokens.txt", ModelDownloader.INSTALLED_MARKER),
            dir.list()!!.toSet()
        )
    }
}

class LevelTest {
    @Test fun `silence is zero and loud audio saturates`() {
        assertEquals(0f, MicLevel.of(ByteArray(640), 640), 0f)
        val loud = ByteArray(640) { if (it % 2 == 1) 0x40 else 0 } // 0x4000 = half scale
        assertEquals(1f, MicLevel.of(loud, loud.size), 0f)
    }

    @Test fun `loudness puts a speaking voice well up the scale`() {
        fun levelAt(db: Double) = (Math.pow(10.0, db / 20) * 8.5).toFloat()
        assertEquals(0f, MicLevel.loudness(0f), 0f)
        assertEquals(0f, MicLevel.loudness(levelAt(-60.0)), 0f) // a quiet room
        assertEquals(0.8f, MicLevel.loudness(levelAt(-30.0)), 0.01f) // a normal voice
        assertEquals(1f, MicLevel.loudness(1f), 0f)
        assertTrue(MicLevel.loudness(levelAt(-40.0)) < MicLevel.loudness(levelAt(-35.0)))
    }
}

class LanguageTest {
    @Test fun `cloud requests carry the language only when one is set`() {
        fun json(language: String) = org.json.JSONObject(
            okio.Buffer().also { TranscriberClient.openRouterBody(ByteArray(4), "m", language).writeTo(it) }.readUtf8()
        )
        assertEquals("de", json("de").getString("language"))
        assertFalse(json("").has("language"))
    }

    @Test fun `whisper transcribes in the chosen or detected language instead of translating`() {
        TestModels.withDir("sherpa-onnx-whisper-small", listOf("small-encoder.int8.onnx", "small-decoder.int8.onnx", "small-tokens.txt")) { dir ->
            val auto = LocalTranscriber.detectModelConfig(dir, 2)!!.modelConfig.whisper
            assertEquals("", auto.language)
            assertEquals("transcribe", auto.task)
            assertEquals("de", LocalTranscriber.detectModelConfig(dir, 2, "de")!!.modelConfig.whisper.language)
        }
    }

    @Test fun `the English-only Whisper is only kept for existing installs`() {
        val legacy = MODEL_CATALOG.filter { it.legacy }
        assertEquals(listOf("sherpa-onnx-whisper-base.en"), legacy.map { it.archive })
        assertTrue(MODEL_CATALOG.filter { !it.legacy && it.name.startsWith("Whisper") }.all { it.languages == "99 languages" })
    }
}

class CleanupModeTest {
    @Test fun `old on-off switch maps to the new cleanup modes`() {
        with(Prefs) {
            assertEquals(Prefs.CLEANUP_ALWAYS, FakePrefs("use_post_processing" to true).cleanupMode())
            assertEquals(Prefs.CLEANUP_HOLD, FakePrefs("use_post_processing" to false).cleanupMode())
            assertEquals(Prefs.CLEANUP_HOLD, FakePrefs().cleanupMode())
            assertEquals(Prefs.CLEANUP_NEVER, FakePrefs(Prefs.CLEANUP_MODE to "never", "use_post_processing" to true).cleanupMode())
        }
    }

    @Test fun `the skip-cleanup chip is offered only for Always`() {
        with(Prefs) {
            assertTrue(RadialMenu.skipCleanupOnArc(FakePrefs(Prefs.CLEANUP_MODE to "always").cleanupMode()))
            assertFalse(RadialMenu.skipCleanupOnArc(FakePrefs(Prefs.CLEANUP_MODE to "hold").cleanupMode()))
            assertFalse(RadialMenu.skipCleanupOnArc(FakePrefs(Prefs.CLEANUP_MODE to "never").cleanupMode()))
        }
    }

    @Test fun `hold mode without a key does not block setup, always mode does`() {
        val noKey = FakePrefs().postProcessingTarget()
        val target = FakePrefs("api_key" to "k").transcriptionTarget()
        assertEquals(emptyList<String>(), missingSetup(true, AccessibilityState.RUNNING, false, false, target, false, noKey))
        assertEquals(listOf("OpenAI API key for cleanup"), missingSetup(true, AccessibilityState.RUNNING, false, false, target, true, noKey))
    }
}

class RecordingLimitTest {
    @Test fun `limit defaults to 10 minutes and 0 turns it off`() {
        assertEquals(10, FakePrefs().maxRecordingMinutes())
        assertEquals(600_000L, recordingLimitMs(10))
        assertEquals(null, recordingLimitMs(0))
        assertTrue(10 in Prefs.MAX_RECORDING_CHOICES && 0 in Prefs.MAX_RECORDING_CHOICES)
    }

    @Test fun `warning comes 30 seconds before the limit`() {
        assertEquals(570_000L, recordingWarningMs(600_000L))
        assertEquals(90_000L, recordingWarningMs(120_000L))
        assertEquals(null, recordingWarningMs(60_000L))
    }
}

class IdleAndMemoryTest {
    @Test fun `nextFrameDelayMs returns 0 during motion and sleeps during rest`() {
        val frames = floatArrayOf(0f, 0f, 0.5f, -8f, 0.7f, 0f, 1f, 0f)
        assertEquals(0L, BudgieView.nextFrameDelayMs(0L, 1000L, frames))
        assertEquals(0L, BudgieView.nextFrameDelayMs(250L, 1000L, frames))
        assertEquals(300L, BudgieView.nextFrameDelayMs(700L, 1000L, frames))
        assertEquals(100L, BudgieView.nextFrameDelayMs(1900L, 1000L, frames))
    }

    @Suppress("DEPRECATION")
    @Test fun `shouldTrimModels ignores UI hidden and trims on real pressure`() {
        assertFalse(shouldTrimModels(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertFalse(shouldTrimModels(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertTrue(shouldTrimModels(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertTrue(shouldTrimModels(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertTrue(shouldTrimModels(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertTrue(shouldTrimModels(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Test fun `model release prefs keep the new defaults`() {
        val empty = FakePrefs()
        assertEquals(5, empty.idleReleaseMinutes())
        assertFalse(empty.releaseOnScreenOff())
        assertTrue(empty.lazyModelLoad())
        assertTrue(empty.liveTranscription())

        assertTrue(FakePrefs(Prefs.RELEASE_ON_SCREEN_OFF to true).releaseOnScreenOff())
        assertFalse(FakePrefs(Prefs.LAZY_MODEL_LOAD to false).lazyModelLoad())
        assertFalse(FakePrefs(Prefs.LIVE_TRANSCRIPTION to false).liveTranscription())
        assertEquals(0, FakePrefs(Prefs.IDLE_RELEASE_MINUTES to 0).idleReleaseMinutes())
    }

    @Test fun `thread default label follows the install fallback`() {
        assertEquals(LocalTranscriber.DEFAULT_THREADS.coerceIn(1, 6), FakePrefs().threadChoiceDefault(6))
        assertEquals(
            LocalTranscriber.defaultThreadsForInstall(6),
            FakePrefs(Prefs.INSTALL_THREAD_DEFAULT to true).threadChoiceDefault(6),
        )
        assertEquals(3, LocalTranscriber.defaultThreadsForInstall(6))
    }
}
