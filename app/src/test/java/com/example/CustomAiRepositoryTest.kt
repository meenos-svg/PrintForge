package com.example

import com.example.model.BooleanMode
import com.example.model.PartGeometry
import com.example.services.GeminiApiKeyPartRepository
import com.example.services.OpenAiCompatiblePartRepository
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CustomAiRepositoryTest {

    private lateinit var server: MockWebServer

    private val partJson = JSONObject()
        .put("partTitle", "Shelf bracket")
        .put("summary", "70 mm bracket with a 5 mm hole")
        .put(
            "parts",
            org.json.JSONArray()
                .put(JSONObject().put("name", "Bracket").put("type", "l_bracket").put("booleanMode", "SOLID").put("legA_mm", 70))
                .put(JSONObject().put("name", "Bore").put("type", "cylinder").put("booleanMode", "HOLE").put("diameter_mm", 5))
        ).toString()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    @Test
    fun geminiKeyRequestUsesHeaderSchemaAndParsesParts() {
        val reply = JSONObject().put(
            "candidates",
            org.json.JSONArray().put(
                JSONObject().put(
                    "content",
                    JSONObject().put(
                        "parts",
                        org.json.JSONArray()
                            .put(JSONObject().put("text", "thinking...").put("thought", true))
                            .put(JSONObject().put("text", partJson))
                    )
                )
            )
        )
        server.enqueue(MockResponse().setBody(reply.toString()))
        val repo = GeminiApiKeyPartRepository("my-key", "gemini-3.8-flash", baseUrl = server.url("/v1beta").toString())
        val result = runBlocking { repo.generatePartFromPrompt("70mm shelf bracket") }

        val req = server.takeRequest()
        assertEquals("/v1beta/models/gemini-3.8-flash:generateContent", req.path)
        assertEquals("my-key", req.getHeader("x-goog-api-key"))
        assertNull("key must not be in the URL", req.requestUrl?.queryParameter("key"))
        val body = JSONObject(req.body.readUtf8())
        assertEquals("application/json", body.getJSONObject("generationConfig").getString("responseMimeType"))
        assertEquals("OBJECT", body.getJSONObject("generationConfig").getJSONObject("responseSchema").getString("type"))

        assertEquals("Shelf bracket", result.title)
        assertEquals(2, result.generatedParts.size)
        assertEquals(70f, (result.generatedParts[0].geometry as PartGeometry.LBracket).legAMm)
        assertEquals(BooleanMode.HOLE, result.generatedParts[1].mode)
    }

    @Test
    fun openAiCompatibleUsesBearerKeyJsonModeAndStripsCodeFences() {
        val reply = JSONObject().put(
            "choices",
            org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", "```json\n$partJson\n```")))
        )
        server.enqueue(MockResponse().setBody(reply.toString()))
        val repo = OpenAiCompatiblePartRepository(server.url("/v1").toString(), "sk-test", "gpt-4o-mini")
        val result = runBlocking { repo.generatePartFromPrompt("bracket") }

        val req = server.takeRequest()
        assertEquals("/v1/chat/completions", req.path)
        assertEquals("Bearer sk-test", req.getHeader("Authorization"))
        val body = JSONObject(req.body.readUtf8())
        assertEquals("gpt-4o-mini", body.getString("model"))
        assertEquals("json_object", body.getJSONObject("response_format").getString("type"))
        assertEquals(2, result.generatedParts.size)
    }

    @Test
    fun localServerWithoutKeySendsNoAuthHeader() {
        server.enqueue(
            MockResponse().setBody(
                JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", partJson)))).toString()
            )
        )
        runBlocking { OpenAiCompatiblePartRepository(server.url("/v1/").toString(), "", "llama3.1").generatePartFromPrompt("x") }
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun rejectedKeyGivesReadableError() {
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":{"message":"API key not valid"}}"""))
        try {
            runBlocking { GeminiApiKeyPartRepository("bad", "gemini-3.8-flash", baseUrl = server.url("/v1beta").toString()).generatePartFromPrompt("x") }
            fail("expected an error")
        } catch (e: Exception) {
            assertTrue(e.message!!.contains("rejected"))
            assertTrue(e.message!!.contains("API key not valid"))
        }
    }
}
