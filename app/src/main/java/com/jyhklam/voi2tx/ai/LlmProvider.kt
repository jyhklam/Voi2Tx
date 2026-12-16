package com.jyhklam.voi2tx.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** Where an extraction runs. Local never leaves the phone; the others send the capture text out. */
enum class ProviderKind { LOCAL, OPENAI_COMPATIBLE, GEMINI, ANTHROPIC }

/**
 * One structured request, phrased for every kind of model: chat text plus a JSON schema for
 * providers with structured output, and a GBNF grammar for local models.
 */
data class StructuredPrompt(
    /** Short name of the output shape, sent where an API asks for one ("extraction", "answer"). */
    val name: String,
    val system: String,
    val user: String,
    val schema: JSONObject,
    val grammar: String,
    val maxLocalTokens: Int,
) {
    /** Qwen3 chat format with thinking switched off (the catalog's local models are all Qwen3). */
    fun chatMl(): String =
        "<|im_start|>system\n$system<|im_end|>\n" +
            "<|im_start|>user\n$user<|im_end|>\n" +
            "<|im_start|>assistant\n<think>\n\n</think>\n\n"
}

/**
 * Something that can turn a [StructuredPrompt] into raw model output. The output is always
 * checked by a strict parser ([ExtractionContract.parse], [AnswerContract.parse]); providers
 * only transport it.
 */
interface LlmProvider {
    val kind: ProviderKind
    /** True if the endpoint is the person's own server (topics marked Approved server may go there). */
    val selfHosted: Boolean
    /** Recorded with each proposal, e.g. "llama.cpp:qwen3-1.7b-q4_k_m@1" or "anthropic:claude-opus-5-5". */
    val ref: String
    suspend fun complete(prompt: StructuredPrompt, isCancelled: () -> Boolean): String

    suspend fun extract(req: ExtractionRequest, isCancelled: () -> Boolean): String = complete(ExtractionContract.structured(req), isCancelled)
}

/**
 * Privacy rule (R15): Private topics stay on the phone; Approved-server topics may also go to the
 * person's own server; Flexible topics may go to any provider the person chose.
 */
fun LlmProvider.mayReceive(policy: com.jyhklam.voi2tx.domain.PrivacyPolicy): Boolean = when (policy) {
    com.jyhklam.voi2tx.domain.PrivacyPolicy.FLEXIBLE -> true
    com.jyhklam.voi2tx.domain.PrivacyPolicy.APPROVED_SERVER -> kind == ProviderKind.LOCAL || selfHosted
    com.jyhklam.voi2tx.domain.PrivacyPolicy.PRIVATE -> kind == ProviderKind.LOCAL
}

class ProviderException(val category: String, message: String, val retryable: Boolean) : Exception(message)

// ---------- Local ----------

/** Runs the active local model with the output grammar; nothing leaves the phone. */
class LocalLlmProvider(
    private val model: LlmModel,
    override val ref: String,
) : LlmProvider {
    override val kind = ProviderKind.LOCAL
    override val selfHosted = true

    override suspend fun complete(prompt: StructuredPrompt, isCancelled: () -> Boolean): String = withContext(Dispatchers.Default) {
        try {
            model.generate(prompt.chatMl(), prompt.grammar, prompt.maxLocalTokens, isCancelled)
        } catch (e: LlmFailedException) {
            // A prompt too long for the context will not fit on a retry either.
            throw ProviderException("LOCAL_${e.code.uppercase()}", e.message ?: "", retryable = e.code != "too_long")
        }
    }
}

// ---------- HTTP transport ----------

data class HttpReply(val status: Int, val body: String)

/** Posts JSON. Swapped for a fake in tests. */
fun interface JsonPoster {
    fun post(url: String, headers: Map<String, String>, body: String): HttpReply
}

/** HTTPS only: capture text never travels in clear text. */
class UrlConnectionPoster(private val timeoutMillis: Int = 60_000) : JsonPoster {
    override fun post(url: String, headers: Map<String, String>, body: String): HttpReply {
        require(URI(url).scheme.equals("https", ignoreCase = true)) { "Only HTTPS endpoints are allowed" }
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = timeoutMillis
            conn.instanceFollowRedirects = false
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { s -> s.readBytes().toString(Charsets.UTF_8).take(MAX_REPLY) } ?: ""
            return HttpReply(status, text)
        } finally {
            conn.disconnect()
        }
    }

    private companion object {
        const val MAX_REPLY = 1_000_000
    }
}

/** A configured remote provider. The API key lives in [SecretStore], never here. */
data class RemoteConfig(
    val kind: ProviderKind,
    /** Base URL for OpenAI-compatible endpoints (e.g. https://api.openai.com/v1); ignored otherwise. */
    val baseUrl: String,
    val model: String,
    val selfHosted: Boolean,
)

/** Shared request and error handling for the remote providers. */
abstract class RemoteProvider(
    protected val config: RemoteConfig,
    protected val apiKey: String?,
    private val http: JsonPoster,
) : LlmProvider {
    override val kind get() = config.kind
    override val selfHosted get() = config.selfHosted
    override val ref get() = "${config.kind.name.lowercase()}:${config.model}"

    protected abstract fun request(prompt: StructuredPrompt): Triple<String, Map<String, String>, JSONObject>
    protected abstract fun answer(reply: JSONObject): String

    override suspend fun complete(prompt: StructuredPrompt, isCancelled: () -> Boolean): String = withContext(Dispatchers.IO) {
        val (url, headers, body) = request(prompt)
        val reply = try {
            http.post(url, headers, body.toString())
        } catch (e: IllegalArgumentException) {
            throw ProviderException("CONFIG", e.message ?: "Bad endpoint", retryable = false)
        } catch (e: IOException) {
            throw ProviderException("NETWORK", e.message ?: "Network error", retryable = true)
        }
        if (isCancelled()) throw LlmCancelledException()
        when (reply.status) {
            in 200..299 -> {}
            401, 403 -> throw ProviderException("AUTH", "The provider rejected the API key", retryable = false)
            404 -> throw ProviderException("CONFIG", "Model or endpoint not found", retryable = false)
            400, 422 -> throw ProviderException("REQUEST", errorText(reply.body), retryable = false)
            408, 429, in 500..599 -> throw ProviderException("BUSY", "Provider busy (${reply.status})", retryable = true)
            else -> throw ProviderException("HTTP_${reply.status}", errorText(reply.body), retryable = false)
        }
        val json = runCatching { JSONObject(reply.body) }.getOrElse {
            throw ProviderException("FORMAT", "The provider's reply was not JSON", retryable = true)
        }
        answer(json)
    }

    private fun errorText(body: String): String = runCatching {
        val o = JSONObject(body)
        o.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() } ?: o.optString("message")
    }.getOrNull()?.takeIf { it.isNotBlank() }?.take(300) ?: "Request rejected"

    protected fun format(message: String): Nothing = throw ProviderException("FORMAT", message, retryable = true)
}

/** OpenAI's Chat Completions shape, also served by Ollama, LM Studio, vLLM and others. */
class OpenAiCompatibleProvider(config: RemoteConfig, apiKey: String?, http: JsonPoster) : RemoteProvider(config, apiKey, http) {
    override fun request(prompt: StructuredPrompt): Triple<String, Map<String, String>, JSONObject> {
        val body = JSONObject()
            .put("model", config.model)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", prompt.system))
                    .put(JSONObject().put("role", "user").put("content", prompt.user)),
            )
            .put(
                "response_format",
                JSONObject().put("type", "json_schema").put(
                    "json_schema",
                    JSONObject().put("name", prompt.name).put("strict", true)
                        .put("schema", prompt.schema),
                ),
            )
        val headers = apiKey?.takeIf { it.isNotBlank() }?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()
        return Triple(config.baseUrl.trimEnd('/') + "/chat/completions", headers, body)
    }

    override fun answer(reply: JSONObject): String {
        val choice = reply.optJSONArray("choices")?.optJSONObject(0) ?: format("No choices in the reply")
        val message = choice.optJSONObject("message") ?: format("No message in the reply")
        if (!message.isNull("refusal") && message.optString("refusal").isNotBlank()) {
            throw ProviderException("REFUSED", "The model declined", retryable = false)
        }
        return message.optString("content").takeIf { it.isNotBlank() } ?: format("Empty reply")
    }
}

/** Google's Gemini API (generateContent with a JSON schema). */
class GeminiProvider(config: RemoteConfig, apiKey: String?, http: JsonPoster) : RemoteProvider(config, apiKey, http) {
    override fun request(prompt: StructuredPrompt): Triple<String, Map<String, String>, JSONObject> {
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt.system))))
            .put(
                "contents",
                JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt.user)))),
            )
            .put(
                "generationConfig",
                JSONObject().put("responseMimeType", "application/json")
                    .put("responseJsonSchema", prompt.schema),
            )
        val url = "https://generativelanguage.googleapis.com/v1beta/models/${encode(config.model)}:generateContent"
        return Triple(url, mapOf("x-goog-api-key" to (apiKey ?: "")), body)
    }

    override fun answer(reply: JSONObject): String {
        val candidate = reply.optJSONArray("candidates")?.optJSONObject(0) ?: format("No candidates in the reply")
        if (candidate.optString("finishReason") in setOf("SAFETY", "PROHIBITED_CONTENT", "BLOCKLIST", "RECITATION")) {
            throw ProviderException("REFUSED", "The model declined", retryable = false)
        }
        val parts = candidate.optJSONObject("content")?.optJSONArray("parts") ?: format("No content in the reply")
        return (0 until parts.length()).joinToString("") { parts.optJSONObject(it)?.optString("text").orEmpty() }
            .takeIf { it.isNotBlank() } ?: format("Empty reply")
    }
}

/** Anthropic's Messages API with structured output (output_config.format). */
class AnthropicProvider(config: RemoteConfig, apiKey: String?, http: JsonPoster) : RemoteProvider(config, apiKey, http) {
    override fun request(prompt: StructuredPrompt): Triple<String, Map<String, String>, JSONObject> {
        val body = JSONObject()
            .put("model", config.model)
            .put("max_tokens", 16_000)
            .put("system", prompt.system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt.user)))
            .put(
                "output_config",
                JSONObject().put("format", JSONObject().put("type", "json_schema").put("schema", prompt.schema)),
            )
        val headers = mutableMapOf("x-api-key" to (apiKey ?: ""), "anthropic-version" to API_VERSION)
        // Models that can decline on safety grounds retry on a fallback model inside the same call.
        if (config.model in FALLBACK_MODELS) {
            headers["anthropic-beta"] = "server-side-fallback-2026-07-01"
            body.put("fallbacks", "default")
        }
        return Triple("https://api.anthropic.com/v1/messages", headers, body)
    }

    override fun answer(reply: JSONObject): String {
        if (reply.optString("stop_reason") == "refusal") throw ProviderException("REFUSED", "The model declined", retryable = false)
        if (reply.optString("stop_reason") == "max_tokens") format("The reply was cut off")
        val content = reply.optJSONArray("content") ?: format("No content in the reply")
        return (0 until content.length()).mapNotNull { content.optJSONObject(it) }
            .filter { it.optString("type") == "text" }
            .joinToString("") { it.optString("text") }
            .takeIf { it.isNotBlank() } ?: format("Empty reply")
    }

    companion object {
        const val API_VERSION = "2026-10-21"
        const val SUGGESTED_MODEL = "claude-opus-5-5"
        private val FALLBACK_MODELS = setOf("claude-fable-5-2", "claude-fable-5-1", "claude-opus-5-5", "claude-opus-5", "claude-sonnet-5-5")
    }
}

private fun encode(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

/** Builds the provider for a remote configuration. */
fun remoteProvider(config: RemoteConfig, apiKey: String?, http: JsonPoster = UrlConnectionPoster()): LlmProvider = when (config.kind) {
    ProviderKind.OPENAI_COMPATIBLE -> OpenAiCompatibleProvider(config, apiKey, http)
    ProviderKind.GEMINI -> GeminiProvider(config, apiKey, http)
    ProviderKind.ANTHROPIC -> AnthropicProvider(config, apiKey, http)
    ProviderKind.LOCAL -> error("Local models are not remote")
}

