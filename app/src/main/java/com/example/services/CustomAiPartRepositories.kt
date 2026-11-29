package com.example.services

import com.example.model.AiPartResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

private val JSON_MEDIA = "application/json".toMediaType()

private val aiHttp: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()
}

/** Pulls a readable message out of an error body from either API style. */
private fun apiErrorMessage(code: Int, body: String): String {
    val msg = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull()
    return when {
        code == 401 || code == 403 -> "API key was rejected (HTTP $code)${msg?.let { ": $it" } ?: ""}"
        code == 404 -> "Model or URL not found (HTTP 404)${msg?.let { ": $it" } ?: ""}"
        code == 429 -> "Rate limit or quota reached (HTTP 429)${msg?.let { ": $it" } ?: ""}"
        else -> "AI request failed (HTTP $code)${msg?.let { ": $it" } ?: ""}"
    }
}

/**
 * Calls the Gemini API directly with the user's own API key (from aistudio.google.com/apikey),
 * using the same structured-output schema as the built-in Firebase generator.
 */
class GeminiApiKeyPartRepository(
    private val apiKey: String,
    private val model: String,
    private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
    private val http: OkHttpClient = aiHttp
) : AiPartRepository {

    override suspend fun generatePartFromPrompt(prompt: String): AiPartResult = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) throw IllegalStateException("Enter your Gemini API key first.")
        val modelId = model.trim().removePrefix("models/").ifBlank { DEFAULT_MODEL }
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", AiPartJson.SYSTEM_PROMPT))))
            .put(
                "contents",
                JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt))))
            )
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("responseSchema", AiPartJson.geminiResponseSchema())
                    .put("temperature", 0.25)
            )
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/models/$modelId:generateContent")
            .header("x-goog-api-key", apiKey.trim())
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()
        http.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException(apiErrorMessage(resp.code, text))
            val candidate = JSONObject(text).optJSONArray("candidates")?.optJSONObject(0)
                ?: throw IllegalStateException("Gemini returned no answer (the prompt may have been blocked).")
            val parts = candidate.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
            // Skip "thought" parts some models include; join the answer text.
            val answer = (0 until parts.length())
                .mapNotNull { parts.optJSONObject(it) }
                .filterNot { it.optBoolean("thought", false) }
                .joinToString("") { it.optString("text") }
            if (answer.isBlank()) throw IllegalStateException("Gemini returned an empty response.")
            AiPartJson.parseResult(answer)
        }
    }

    companion object {
        const val DEFAULT_MODEL = "gemini-3.8-flash"
    }
}

/**
 * Calls any OpenAI-compatible Chat Completions endpoint: OpenAI, OpenRouter, or a local server
 * such as Ollama / LM Studio on your network (e.g. http://192.168.1.50:11434/v1). The key is
 * optional for local servers.
 */
class OpenAiCompatiblePartRepository(
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val http: OkHttpClient = aiHttp
) : AiPartRepository {

    override suspend fun generatePartFromPrompt(prompt: String): AiPartResult = withContext(Dispatchers.IO) {
        val base = baseUrl.trim().trimEnd('/')
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            throw IllegalStateException("Base URL must start with http:// or https:// (e.g. https://api.openai.com/v1).")
        }
        if (model.isBlank()) throw IllegalStateException("Enter a model name (e.g. gpt-4o-mini or llama3.1).")
        val body = JSONObject()
            .put("model", model.trim())
            .put("temperature", 0.25)
            .put("response_format", JSONObject().put("type", "json_object"))
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", AiPartJson.SYSTEM_PROMPT + " " + AiPartJson.jsonFormatInstructions))
                    .put(JSONObject().put("role", "user").put("content", prompt))
            )
        val request = Request.Builder()
            .url("$base/chat/completions")
            .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer ${apiKey.trim()}") }
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()
        http.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IOException(apiErrorMessage(resp.code, text))
            val content = JSONObject(text).optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content").orEmpty()
            if (content.isBlank()) throw IllegalStateException("The AI returned an empty response.")
            AiPartJson.parseResult(content)
        }
    }
}
