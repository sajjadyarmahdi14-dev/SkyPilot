package com.sajjad.skypilot.core

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

data class AgentDecision(
    val say: String,
    val action: String,
    val x: Int = 0,
    val y: Int = 0,
    val x2: Int = 0,
    val y2: Int = 0,
    val direction: String = "",
    val text: String = "",
    val label: String = "",
    val app: String = "",
    val agent: String = "screen"
)

data class AgentCallResult(
    val decision: AgentDecision,
    val keyUsed: ApiKeyEntry,
    val latencyMs: Long
)

class AgentClient(
    private val keyPool: ApiKeyPool,
    private val httpClient: OkHttpClient = defaultHttpClient()
) {

    fun decide(
        goal: String,
        screenJson: String,
        history: List<String>,
        memoryContext: String = "",
        notificationContext: String = ""
    ): AgentCallResult {
        val chain = keyPool.getRoutingChain()
        if (chain.isEmpty()) {
            throw IOException("No API keys configured. Add a key in the Setup tab.")
        }

        val userPrompt = buildUserPrompt(goal, screenJson, history, memoryContext, notificationContext)
        var lastError: Exception? = null

        for (key in chain) {
            val startMs = System.currentTimeMillis()
            try {
                val rawResponse = when (key.provider) {
                    ApiProvider.GOOGLE_AI -> callGeminiNative(key, userPrompt)
                    ApiProvider.OPENROUTER, ApiProvider.GROQ, ApiProvider.CUSTOM -> callOpenAiCompatible(key, userPrompt)
                }
                val latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                val decision = parseDecision(rawResponse)
                keyPool.recordSuccess(key.id, latencyMs)
                return AgentCallResult(decision = decision, keyUsed = key, latencyMs = latencyMs)
            } catch (e: HttpStatusException) {
                keyPool.recordFailure(key.id, e.code, e.message ?: "HTTP ${e.code}")
                lastError = e
            } catch (e: SocketTimeoutException) {
                keyPool.recordFailure(key.id, null, "Request timeout")
                lastError = e
            } catch (e: Exception) {
                keyPool.recordFailure(key.id, null, e.message ?: "Request failed")
                lastError = e
            }
        }

        throw IOException(
            "All API keys failed. Last error: ${lastError?.message ?: "unknown"}",
            lastError
        )
    }

    private fun callOpenAiCompatible(key: ApiKeyEntry, userPrompt: String): String {
        val payload = JSONObject().apply {
            put("model", key.model)
            put("temperature", 0.1)
            put("max_tokens", 320)
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", SYSTEM_PROMPT)
                })
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", userPrompt)
                })
            })
        }

        val requestBuilder = Request.Builder()
            .url(key.baseUrl)
            .addHeader("Authorization", "Bearer ${key.apiKey}")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))

        if (key.provider == ApiProvider.OPENROUTER) {
            requestBuilder.addHeader("HTTP-Referer", "https://github.com/skypilot-android")
            requestBuilder.addHeader("X-Title", "SkyPilot Android")
        }

        httpClient.newCall(requestBuilder.build()).execute().use { response ->
            val bodyText = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw HttpStatusException(response.code, extractErrorMessage(response.code, bodyText))
            }
            val json = JSONObject(bodyText)
            val choices = json.optJSONArray("choices")
            val message = choices?.optJSONObject(0)?.optJSONObject("message")
            return message?.optString("content").orEmpty()
        }
    }

    private fun callGeminiNative(key: ApiKeyEntry, userPrompt: String): String {
        val cleanBase = key.baseUrl.trimEnd('/')
        val url = "$cleanBase/v1beta/models/${key.model}:generateContent?key=${key.apiKey}"

        val payload = JSONObject().apply {
            put("system_instruction", JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().put("text", SYSTEM_PROMPT)))
            })
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
            }))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.1)
                put("maxOutputTokens", 320)
                put("responseMimeType", "application/json")
            })
        }

        val request = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val bodyText = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw HttpStatusException(response.code, extractErrorMessage(response.code, bodyText))
            }
            val json = JSONObject(bodyText)
            val candidates = json.optJSONArray("candidates")
            val content = candidates?.optJSONObject(0)?.optJSONObject("content")
            val parts = content?.optJSONArray("parts")
            return parts?.optJSONObject(0)?.optString("text").orEmpty()
        }
    }

    private fun buildUserPrompt(
        goal: String,
        screenJson: String,
        history: List<String>,
        memoryContext: String,
        notificationContext: String
    ): String {
        val safeGoal = SafetyGuard.redact(goal)
        val safeScreen = SafetyGuard.redact(screenJson)
        val sb = StringBuilder()
        sb.append("USER_GOAL: ").append(safeGoal).append('\n')
        if (history.isNotEmpty()) {
            sb.append("RECENT_STEPS:\n")
            history.takeLast(6).forEach { sb.append("- ").append(it).append('\n') }
        }
        if (memoryContext.isNotBlank()) {
            sb.append("MEMORY:\n").append(SafetyGuard.redact(memoryContext)).append('\n')
        }
        if (notificationContext.isNotBlank()) {
            sb.append("RECENT_NOTIFICATIONS:\n").append(SafetyGuard.redact(notificationContext)).append('\n')
        }
        sb.append("LIVE_SCREEN_JSON:\n").append(safeScreen)
        return sb.toString()
    }

    private fun extractErrorMessage(code: Int, body: String): String {
        return try {
            val obj = JSONObject(body)
            val errObj = obj.optJSONObject("error")
            val msg = errObj?.optString("message")?.ifBlank { null }
                ?: obj.optString("message").ifBlank { null }
                ?: "HTTP $code"
            "HTTP $code: ${msg.take(100)}"
        } catch (_: Exception) {
            "HTTP $code"
        }
    }

    private class HttpStatusException(val code: Int, message: String) : IOException(message)

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val VALID_ACTIONS = setOf(
            "tap", "swipe", "type", "enter", "open_app", "back", "home", "wait", "done", "ask"
        )
        private val VALID_AGENTS = setOf("screen", "chat", "code", "memory")

        private val BRACKET_TAG_REGEX = Regex("""\[[A-Za-z0-9_:\-/ ]{2,40}\]""")
        private val CODE_FENCE_REGEX = Regex("""```(?:json)?\s*|\s*```""", RegexOption.IGNORE_CASE)

        val SYSTEM_PROMPT = """
            You are SkyPilot, a fast, screen-first Android autonomous agent supporting English and Persian (Farsi).
            Reply with ONLY a single valid JSON object matching this exact schema (no markdown, no prose, no tags):
            {"say":"short human text","action":"tap|swipe|type|enter|open_app|back|home|wait|done|ask","x":0,"y":0,"x2":0,"y2":0,"direction":"","text":"","label":"","app":"","agent":"screen|chat|code|memory"}
            Rules:
            - Prefer action "open_app" with "app" (e.g. "Camera", "Notes") when target app is not open yet.
            - Prefer "label" on "tap" when a visible node has matching text or contentDescription; include center (x, y) too.
            - Use "swipe" with direction ("left"|"right"|"up"|"down") or exact (x,y)->(x2,y2) when switching modes or scrolling.
            - Use "type" with "text", then "enter" if submission is needed.
            - Stop with "done" once the goal is visibly achieved, or "ask" if essential info or user confirmation is needed.
            - Keep "say" brief, natural, in the user's language (English or Persian), with zero JSON or bracket tags.
        """.trimIndent()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        fun sanitizeSay(raw: String): String {
            var cleaned = raw
            cleaned = CODE_FENCE_REGEX.replace(cleaned, " ")
            cleaned = BRACKET_TAG_REGEX.replace(cleaned, " ")
            val trimmed = cleaned.trim()
            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                return "Done."
            }
            return trimmed.replace(Regex("""\s+"""), " ").trim().take(240)
        }

        fun extractJsonObject(raw: String): String? {
            val cleaned = CODE_FENCE_REGEX.replace(raw, "").trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return cleaned.substring(start, end + 1)
        }

        fun parseDecision(rawResponse: String): AgentDecision {
            val jsonCandidate = extractJsonObject(rawResponse)
                ?: return AgentDecision(
                    say = sanitizeSay(rawResponse).ifBlank { "I couldn't parse a screen action." },
                    action = "ask",
                    agent = "chat"
                )

            return try {
                val obj = JSONObject(jsonCandidate)
                val rawAction = obj.optString("action", "ask").trim().lowercase()
                val action = if (rawAction in VALID_ACTIONS) rawAction else "ask"
                val rawAgent = obj.optString("agent", "screen").trim().lowercase()
                val agent = if (rawAgent in VALID_AGENTS) rawAgent else "screen"
                val say = sanitizeSay(obj.optString("say", ""))

                AgentDecision(
                    say = say.ifBlank {
                        when (action) {
                            "done" -> "Done."
                            "open_app" -> "Opening app."
                            "tap" -> "Tapping."
                            "swipe" -> "Swiping."
                            "type" -> "Typing."
                            else -> "Working on it."
                        }
                    },
                    action = action,
                    x = obj.optInt("x", 0),
                    y = obj.optInt("y", 0),
                    x2 = obj.optInt("x2", 0),
                    y2 = obj.optInt("y2", 0),
                    direction = obj.optString("direction", "").trim().lowercase(),
                    text = obj.optString("text", ""),
                    label = obj.optString("label", "").trim(),
                    app = obj.optString("app", "").trim(),
                    agent = agent
                )
            } catch (_: Exception) {
                AgentDecision(
                    say = sanitizeSay(rawResponse).ifBlank { "Invalid response format." },
                    action = "ask",
                    agent = "chat"
                )
            }
        }
    }
}
