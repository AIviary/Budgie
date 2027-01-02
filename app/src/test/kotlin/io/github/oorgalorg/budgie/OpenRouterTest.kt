package io.github.oorgalorg.budgie

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Model lists for the picker (docs/specs/02-cloud-requests.md). */
internal class OpenRouterTest {

    private fun idList(vararg ids: String) =
        JSONObject().put("data", JSONArray(ids.map { JSONObject().put("id", it) })).toString()

    // --- OpenRouter's public list, by output modality ---

    @Test fun `OpenRouter models are picked by output modality and sorted`() {
        val listing = """{"data": [
            {"id": "z/speech", "architecture": {"output_modalities": ["transcription"]}},
            {"id": "m/chat", "architecture": {"input_modalities": ["text"], "output_modalities": ["text"]}},
            {"id": "a/speech", "architecture": {"output_modalities": ["transcription", "text"]}},
            {"id": "m/chat", "architecture": {"output_modalities": ["text"]}}
        ]}"""
        assertEquals(listOf("a/speech", "z/speech"), OpenRouter.parseModels(listing, "transcription"))
        assertEquals(listOf("a/speech", "m/chat"), OpenRouter.parseModels(listing, "text"))
    }

    @Test fun `entries without modality information are kept`() {
        val listing = """{"data": [{"id": "y/one"}, {"id": "x/two", "architecture": {}}, {"id": "w/three", "architecture": null}]}"""
        assertEquals(listOf("w/three", "x/two", "y/one"), OpenRouter.parseModels(listing, "text"))
    }

    @Test fun `a JSON null id or modality is never the text null`() {
        val json = """
        {"data": [
            {"id": null, "architecture": {"output_modalities": ["text"]}},
            {"id": "a/model", "architecture": {"output_modalities": [null]}},
            {"id": "b/model", "architecture": {"output_modalities": [null, "text"]}},
            {"id": 7},
            {"id": "  "}
        ]}
        """
        assertEquals(listOf("b/model"), OpenRouter.parseModels(json, "text"))
        assertEquals(emptyList<String>(), OpenRouter.parseModels(json, "null"))
        val ids = """{"data": [{"id": null}, {"id": "whisper-1"}, {}, {"id": "gpt-4o-mini"}, {"id": "  "}]}"""
        assertEquals(listOf("gpt-4o-mini", "whisper-1"), OpenAiModels.parseIds(ids))
        assertEquals(listOf("whisper-1"), OpenAiModels.parseModels(ids, CloudTask.TRANSCRIPTION))
        assertEquals(listOf("gpt-4o-mini"), OpenAiModels.parseModels(ids, CloudTask.POST_PROCESSING))
    }

    @Test fun `a body that isn't a model list gives null`() {
        for (body in listOf("""{"models": []}""", """{"data": null}""", """{"data": {"id": "x"}}""", "not json", "[]", "")) {
            assertNull(body, OpenRouter.parseModels(body, "text"))
            assertNull(body, OpenAiModels.parseIds(body))
            assertNull(body, OpenAiModels.parseModels(body, CloudTask.POST_PROCESSING))
        }
        assertEquals(emptyList<String>(), OpenAiModels.parseIds("""{"data": []}"""))
    }

    // --- OpenAI's list, filtered by ID ---

    @Test fun `OpenAI speech models are the transcribe and whisper ones, without diarize`() {
        val listing = idList(
            "gpt-4o-transcribe", "gpt-4o-transcribe-diarize", "gpt-4o-mini-transcribe", "whisper-1", "o4-mini",
            "omni-moderation-latest", "gpt-4o-mini-tts",
        )
        assertEquals(
            listOf("gpt-4o-mini-transcribe", "gpt-4o-transcribe", "whisper-1"),
            OpenAiModels.parseModels(listing, CloudTask.TRANSCRIPTION),
        )
    }

    @Test fun `OpenAI chat models leave out audio, embeddings and the like`() {
        val listing = idList(
            "gpt-4o-mini", "gpt-4o-mini-transcribe", "whisper-1", "gpt-4o-mini-tts", "o4-mini", "text-embedding-3-small",
            "gpt-4o-realtime-preview", "dall-e-3", "gpt-4.1-nano", "gpt-4o-audio-preview", "gpt-image-1",
            "gpt-4o-search-preview", "gpt-3.5-turbo-instruct", "omni-moderation-latest", "o3", "gpt-4o-mini",
        )
        assertEquals(
            listOf("gpt-4.1-nano", "gpt-4o-mini", "o3", "o4-mini"),
            OpenAiModels.parseModels(listing, CloudTask.POST_PROCESSING),
        )
    }

    @Test fun `OpenAI models that only work with the Responses API are left out`() {
        val listing = idList(
            "o1-pro", "gpt-5-pro", "o3-pro-2025-06-10", "o3-deep-research", "o4-mini-deep-research", "gpt-5-codex",
            "codex-mini-latest", "gpt-4o-mini", "o4-mini", "gpt-5-mini", "gpt-5", "o3-mini",
        )
        assertEquals(
            listOf("gpt-4o-mini", "gpt-5", "gpt-5-mini", "o3-mini", "o4-mini"),
            OpenAiModels.parseModels(listing, CloudTask.POST_PROCESSING),
        )
    }

    @Test fun `a custom server's list is every id, unfiltered`() {
        val listing = idList("whisper-large-v3-turbo", "llama-3.3-70b-versatile", "whisper-large-v3-turbo", "o1-pro")
        assertEquals(listOf("llama-3.3-70b-versatile", "o1-pro", "whisper-large-v3-turbo"), OpenAiModels.parseIds(listing))
    }

    // --- Fetching, against canned replies ---

    private class Fetched(val models: List<String>?, val error: UiText?, val url: String?, val headers: okhttp3.Headers?, val timeoutMs: Long?)

    private fun clientAnswering(status: Int, reply: String, seen: MutableList<okhttp3.Interceptor.Chain>) =
        OkHttpClient.Builder().addInterceptor { chain ->
            seen += chain
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("x")
                .body(ResponseBody.create(null, reply)).build()
        }.build()

    private fun fetch(status: Int, reply: String, start: (OkHttpClient, (List<String>?, UiText?) -> Unit) -> Unit): Fetched {
        val seen = Collections.synchronizedList(mutableListOf<okhttp3.Interceptor.Chain>())
        val answers = Collections.synchronizedList(mutableListOf<Pair<List<String>?, UiText?>>())
        val done = CountDownLatch(1)
        start(clientAnswering(status, reply, seen)) { models, error -> answers += models to error; done.countDown() }
        assertTrue("no callback", done.await(10, TimeUnit.SECONDS))
        Thread.sleep(50)
        assertEquals("exactly one callback", 1, answers.size)
        val chain = seen.singleOrNull()
        return Fetched(
            answers[0].first, answers[0].second, chain?.request()?.url?.toString(), chain?.request()?.headers,
            chain?.call()?.timeout()?.timeoutNanos()?.let { TimeUnit.NANOSECONDS.toMillis(it) },
        )
    }

    private val openRouterListing = """{"data": [{"id": "b/chat", "architecture": {"output_modalities": ["text"]}},
        {"id": "a/speech", "architecture": {"output_modalities": ["transcription"]}}]}"""

    @Test fun `OpenRouter's list is fetched without a key, within 15 seconds`() {
        val got = fetch(200, openRouterListing) { client, cb -> OpenRouter.listModels("transcription", client, cb) }
        assertEquals(listOf("a/speech"), got.models)
        assertNull(got.error)
        assertEquals("https://openrouter.ai/api/v1/models?output_modalities=transcription", got.url)
        assertNull(got.headers!!["Authorization"])
        assertEquals(15_000L, got.timeoutMs)
    }

    @Test fun `OpenAI's list is fetched with the key and filtered`() {
        val target = CloudTarget(CloudProvider.OPENAI, "sk-4", "gpt-4o-mini")
        val got = fetch(200, idList("whisper-1", "gpt-4o-mini", "o1-pro")) { client, cb ->
            OpenAiModels.listModels(target, CloudTask.POST_PROCESSING, client, cb)
        }
        assertEquals(listOf("gpt-4o-mini"), got.models)
        assertEquals("https://api.openai.com/v1/models", got.url)
        assertEquals("Bearer sk-4", got.headers!!["Authorization"])
        assertEquals(15_000L, got.timeoutMs)
    }

    @Test fun `a custom server's list is fetched unfiltered, with its key if there is one`() {
        val keyless = CloudTarget(CloudProvider.CUSTOM, "", "m", "https://pc.example:8000/v1")
        val got = fetch(200, idList("my-whisper", "my-llm")) { client, cb ->
            OpenAiModels.listModels(keyless, CloudTask.TRANSCRIPTION, client, cb)
        }
        assertEquals(listOf("my-llm", "my-whisper"), got.models)
        assertEquals("https://pc.example:8000/v1/models", got.url)
        assertNull(got.headers!!["Authorization"])
        val keyed = CloudTarget(CloudProvider.CUSTOM, "gsk-4", "m", "https://api.groq.com/openai/v1")
        val withKey = fetch(200, idList("x")) { client, cb -> OpenAiModels.listModels(keyed, CloudTask.TRANSCRIPTION, client, cb) }
        assertEquals("Bearer gsk-4", withKey.headers!!["Authorization"])
    }

    @Test fun `errors reach the picker as short messages`() {
        val target = CloudTarget(CloudProvider.OPENAI, "sk-wrong", "gpt-4o-mini")
        val rejected = fetch(401, """{"error": {"message": "Incorrect API key provided: sk-wr***ng"}}""") { client, cb ->
            OpenAiModels.listModels(target, CloudTask.POST_PROCESSING, client, cb)
        }
        assertNull(rejected.models)
        assertEquals(UiText(R.string.api_key_rejected), rejected.error)
        val down = fetch(503, "") { client, cb -> OpenRouter.listModels("text", client, cb) }
        assertNull(down.models)
        assertEquals(UiText(R.string.provider_overloaded), down.error)
    }

    @Test fun `an unreadable list is an unexpected response`() {
        val target = CloudTarget(CloudProvider.CUSTOM, "", "m", "https://pc.example/v1")
        val custom = fetch(200, "<html>Welcome</html>") { client, cb -> OpenAiModels.listModels(target, CloudTask.TRANSCRIPTION, client, cb) }
        assertNull(custom.models)
        assertEquals(UiText(R.string.unexpected_response), custom.error)
        val openRouter = fetch(200, """{"models": []}""") { client, cb -> OpenRouter.listModels("text", client, cb) }
        assertNull(openRouter.models)
        assertEquals(UiText(R.string.unexpected_response), openRouter.error)
    }

    @Test fun `a list request that can't be built says why, once`() {
        val seen = Collections.synchronizedList(mutableListOf<okhttp3.Interceptor.Chain>())
        val client = clientAnswering(500, "{}", seen)
        val answers = mutableListOf<Pair<List<String>?, UiText?>>()
        val badHost = CloudTarget(CloudProvider.CUSTOM, "", "m", "https://bad host.example/v1")
        OpenAiModels.listModels(badHost, CloudTask.TRANSCRIPTION, client) { models, error -> answers += models to error }
        val badKey = CloudTarget(CloudProvider.CUSTOM, "gsk\u0001", "m", "https://pc.example/v1")
        OpenAiModels.listModels(badKey, CloudTask.TRANSCRIPTION, client) { models, error -> answers += models to error }
        Thread.sleep(50)
        assertEquals(
            listOf(null to UiText.Raw("Invalid server address"), null to UiText.Raw("The API key contains invalid characters")),
            answers,
        )
        assertEquals(0, seen.size)
    }
}
