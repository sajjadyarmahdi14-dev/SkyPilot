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
    val shape: String = "",
    val radius: Int = 160,
    val agent: String = "screen"
)

data class AgentCallResult(
    val decision: AgentDecision,
    val keyUsed: ApiKeyEntry,
    val modelUsed: String,
    val latencyMs: Long
)

class AgentClient(
    private val keyPool: ApiKeyPool,
    private val httpClient: OkHttpClient = defaultHttpClient()
) {

    /**
     * Discovers free/available models directly from the provider's live `/models` endpoint,
     * ranking vision-capable + fast reasoning models first.
     */
    fun discoverFreeModels(
        provider: ApiProvider,
        apiKey: String,
        baseUrl: String = provider.defaultBaseUrl
    ): List<DiscoveredModel> {
        val url = buildModelsUrl(provider, apiKey, baseUrl)
        val reqBuilder = Request.Builder().url(url).get()
        if (provider != ApiProvider.GOOGLE_AI && apiKey.isNotBlank()) {
            reqBuilder.addHeader("Authorization", "Bearer ${apiKey.trim()}")
        }
        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw HttpStatusException(response.code, extractErrorMessage(response.code, body))
            }
            return when (provider) {
                ApiProvider.OPENROUTER -> parseOpenRouterFreeModels(body)
                ApiProvider.GOOGLE_AI -> parseGoogleAiModels(body)
                ApiProvider.GROQ, ApiProvider.CUSTOM -> parseOpenAiModels(body)
            }
        }
    }

    suspend fun decideWithHedgedRace(
        goal: String,
        screenJson: String,
        history: List<String>,
        memoryContext: String = "",
        notificationContext: String = "",
        screenshotBase64: String? = null,
        hedgeDelayMs: Long = ApiKeyPool.DEFAULT_HEDGE_DELAY_MS
    ): AgentCallResult {
        val preferVision = !screenshotBase64.isNullOrBlank()
        val userPrompt = buildUserPrompt(goal, screenJson, history, memoryContext, notificationContext, preferVision)
        return try {
            keyPool.raceTopTwo(hedgeDelayMs = hedgeDelayMs) { key ->
                val modelId = if (preferVision) {
                    key.fallbackModels.firstOrNull { it.supportsVision }?.id ?: key.model
                } else {
                    key.model
                }
                executeSingle(key, modelId, userPrompt, screenshotBase64)
            }
        } catch (_: Exception) {
            decide(goal, screenJson, history, memoryContext, notificationContext, screenshotBase64)
        }
    }

    fun decide(
        goal: String,
        screenJson: String,
        history: List<String>,
        memoryContext: String = "",
        notificationContext: String = "",
        screenshotBase64: String? = null
    ): AgentCallResult {
        val preferVision = !screenshotBase64.isNullOrBlank()
        val candidates = keyPool.getRoutingCandidates(preferVision = preferVision)
        if (candidates.isEmpty()) {
            throw IOException("No API keys configured. Add a key in the Setup tab.")
        }

        val userPrompt = buildUserPrompt(goal, screenJson, history, memoryContext, notificationContext, preferVision)
        var lastError: Exception? = null

        for (candidate in candidates) {
            try {
                return executeSingle(candidate.key, candidate.modelId, userPrompt, screenshotBase64)
            } catch (e: Exception) {
                lastError = e
                keyPool.rotateModelForKey(candidate.key.id, preferVision = preferVision)
            }
        }

        throw IOException(
            "All API keys and fallback models failed. Last error: ${lastError?.message ?: "unknown"}",
            lastError
        )
    }

    private fun executeSingle(
        key: ApiKeyEntry,
        modelId: String,
        userPrompt: String,
        screenshotBase64: String?
    ): AgentCallResult {
        val startMs = System.currentTimeMillis()
        try {
            val rawResponse = when (key.provider) {
                ApiProvider.GOOGLE_AI -> callGeminiNative(key, modelId, userPrompt, screenshotBase64)
                ApiProvider.OPENROUTER, ApiProvider.GROQ, ApiProvider.CUSTOM ->
                    callOpenAiCompatible(key, modelId, userPrompt, screenshotBase64)
            }
            val latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val decision = parseDecision(rawResponse)
            keyPool.recordSuccess(key.id, latencyMs)
            return AgentCallResult(
                decision = decision,
                keyUsed = key,
                modelUsed = modelId,
                latencyMs = latencyMs
            )
        } catch (e: HttpStatusException) {
            keyPool.recordFailure(key.id, e.code, e.message ?: "HTTP ${e.code}")
            throw e
        } catch (e: SocketTimeoutException) {
            keyPool.recordFailure(key.id, null, "Request timeout")
            throw e
        } catch (e: Exception) {
            keyPool.recordFailure(key.id, null, e.message ?: "Request failed")
            throw e
        }
    }

    private fun callOpenAiCompatible(
        key: ApiKeyEntry,
        modelId: String,
        userPrompt: String,
        screenshotBase64: String?
    ): String {
        val userContent: Any = if (!screenshotBase64.isNullOrBlank()) {
            JSONArray().apply {
                put(JSONObject().apply {
                    put("type", "text")
                    put("text", userPrompt)
                })
                put(JSONObject().apply {
                    put("type", "image_url")
                    put("image_url", JSONObject().apply {
                        put("url", "data:image/jpeg;base64,$screenshotBase64")
                    })
                })
            }
        } else {
            userPrompt
        }

        val payload = JSONObject().apply {
            put("model", modelId)
            put("temperature", 0.1)
            put("max_tokens", 360)
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", SYSTEM_PROMPT)
                })
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", userContent)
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

    private fun callGeminiNative(
        key: ApiKeyEntry,
        modelId: String,
        userPrompt: String,
        screenshotBase64: String?
    ): String {
        val cleanBase = key.baseUrl.trimEnd('/')
        val cleanModel = modelId.removePrefix("models/")
        val url = "$cleanBase/v1beta/models/$cleanModel:generateContent?key=${key.apiKey}"

        val partsArray = JSONArray().apply {
            put(JSONObject().put("text", userPrompt))
            if (!screenshotBase64.isNullOrBlank()) {
                put(JSONObject().apply {
                    put("inline_data", JSONObject().apply {
                        put("mime_type", "image/jpeg")
                        put("data", screenshotBase64)
                    })
                })
            }
        }

        val payload = JSONObject().apply {
            put("system_instruction", JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().put("text", SYSTEM_PROMPT)))
            })
            put("contents", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("parts", partsArray)
            }))
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.1)
                put("maxOutputTokens", 360)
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
        notificationContext: String,
        hasScreenshot: Boolean
    ): String {
        val safeGoal = SafetyGuard.redact(goal)
        val safeScreen = SafetyGuard.redact(screenJson)
        val sb = StringBuilder()
        sb.append("USER_GOAL: ").append(safeGoal).append('\n')
        if (hasScreenshot) {
            sb.append("PIXEL_VISION: Live JPEG screenshot attached. Use visual layout + pixel coordinates when UI-tree nodes are sparse.\n")
        }
        if (history.isNotEmpty()) {
            sb.append("RECENT_STEPS:\n")
            history.takeLast(6).forEach { sb.append("- ").append(it).append('\n') }
        }
        if (memoryContext.isNotBlank()) {
            sb.append("MEMORY:\n").append(SafetyGuard.redact(memoryContext)).append('\n')
        }
        if (notificationContext.isNotBlank()) {
            sb.append("RECENT_NOTIFICATIONS_AND_EMAILS:\n").append(SafetyGuard.redact(notificationContext)).append('\n')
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
        val VALID_ACTIONS = setOf(
            "tap", "tap_label", "long_press", "double_tap",
            "swipe", "drag", "type", "press_enter",
            "open_app", "open_url", "back", "home", "recents",
            "draw_shape", "take_photo", "switch_camera",
            "termux_exec", "highlight", "coach_cue",
            "wait", "done", "ask"
        )
        private val VALID_AGENTS = setOf("screen", "chat", "code", "memory")

        private val BRACKET_TAG_REGEX = Regex("""\[[A-Za-z0-9_:\-/ ]{2,40}\]""")
        private val CODE_FENCE_REGEX = Regex("""```(?:json)?\s*|\s*```""", RegexOption.IGNORE_CASE)

        val SYSTEM_PROMPT = """
            You are SkyPilot v2.1, a universal, screen-first Android autonomous agent supporting English and Persian (Farsi).
            Reply with ONLY a single valid JSON object matching this exact schema (no markdown, no prose, no tags):
            {"say":"short human text","action":"tap|tap_label|long_press|double_tap|swipe|drag|type|press_enter|open_app|open_url|back|home|recents|draw_shape|take_photo|switch_camera|termux_exec|highlight|coach_cue|wait|done|ask","x":0,"y":0,"x2":0,"y2":0,"direction":"","text":"","label":"","app":"","shape":"","radius":160,"agent":"screen|chat|code|memory"}
            Universal Rules:
            - Operate ANY app generically by combining LIVE_SCREEN_JSON node bounds and attached live pixel screenshots (scaled to the screen's width/height).
            - On sparse or custom-canvas UIs (video editors, games, sketch apps), locate buttons visually in the screenshot and return exact (x,y) coordinates for tap/long_press/drag/swipe.
            - Prefer "tap_label" when a clear text/contentDescription node exists; otherwise use "tap" with (x,y).
            - Prefer "open_app" with "app" when target app is not open yet, or "open_url" with "text" set to the URL.
            - Use "draw_shape" with "shape" ("circle"|"square"|"triangle"|"heart"|"star"|"line") and center (x,y) inside drawing surfaces.
            - Use "termux_exec" with "text" containing the shell command to run inside Termux (agent="code").
            - Use "highlight" or "coach_cue" with "label" and (x,y) to point the user to any element without tapping it.
            - For email/notification questions, answer immediately with action="done" using RECENT_NOTIFICATIONS_AND_EMAILS.
            - Keep "say" brief, natural, in the user's language (English or Persian), with zero JSON or bracket tags.
        """.trimIndent()

        fun buildModelsUrl(provider: ApiProvider, apiKey: String, baseUrl: String): String {
            return when (provider) {
                ApiProvider.OPENROUTER -> "https://openrouter.ai/api/v1/models"
                ApiProvider.GOOGLE_AI -> "${baseUrl.trimEnd('/')}/v1beta/models?key=${apiKey.trim()}"
                ApiProvider.GROQ -> "https://api.groq.com/openai/v1/models"
                ApiProvider.CUSTOM -> {
                    val trimmed = baseUrl.trimEnd('/')
                    when {
                        trimmed.endsWith("/chat/completions") ->
                            trimmed.removeSuffix("/chat/completions") + "/models"
                        trimmed.endsWith("/models") -> trimmed
                        else -> "$trimmed/models"
                    }
                }
            }
        }

        /**
         * Parses OpenRouter `GET /api/v1/models` JSON, keeping ONLY `:free` or zero-priced models,
         * and ranking vision-capable + fast models first.
         */
        fun parseOpenRouterFreeModels(rawJson: String): List<DiscoveredModel> {
            val out = mutableListOf<DiscoveredModel>()
            val arr = try {
                JSONObject(rawJson).optJSONArray("data") ?: return emptyList()
            } catch (_: Exception) {
                return emptyList()
            }

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                if (id.isEmpty()) continue

                val pricing = obj.optJSONObject("pricing")
                val promptPrice = pricing?.optString("prompt", "")?.toDoubleOrNull()
                val completionPrice = pricing?.optString("completion", "")?.toDoubleOrNull()
                val isFree = id.endsWith(":free", ignoreCase = true) ||
                    (promptPrice == 0.0 && completionPrice == 0.0)
                if (!isFree) continue

                val arch = obj.optJSONObject("architecture")
                val modality = arch?.optString("modality", "").orEmpty().lowercase()
                val inputModalities = arch?.optJSONArray("input_modalities")?.toString().orEmpty().lowercase()
                val supportsVision = modality.contains("image") ||
                    inputModalities.contains("image") ||
                    ApiKeyPool.isLikelyVisionModel(id)

                val score = scoreModel(id, supportsVision, isFree = true)
                val name = obj.optString("name", id).ifBlank { id }
                out.add(
                    DiscoveredModel(
                        id = id,
                        displayName = name,
                        isFree = true,
                        supportsVision = supportsVision,
                        score = score
                    )
                )
            }
            return out.sortedByDescending { it.score }
        }

        /**
         * Parses Google AI `GET /v1beta/models` JSON, keeping `generateContent`-capable `gemini-*` models.
         */
        fun parseGoogleAiModels(rawJson: String): List<DiscoveredModel> {
            val out = mutableListOf<DiscoveredModel>()
            val arr = try {
                JSONObject(rawJson).optJSONArray("models") ?: return emptyList()
            } catch (_: Exception) {
                return emptyList()
            }

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val rawName = obj.optString("name", "").trim()
                val id = rawName.removePrefix("models/")
                if (!id.lowercase().startsWith("gemini-")) continue

                val methods = obj.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                if (!methods.contains("generateContent")) continue

                val displayName = obj.optString("displayName", id).ifBlank { id }
                val supportsVision = true
                val score = scoreModel(id, supportsVision = supportsVision, isFree = true)
                out.add(
                    DiscoveredModel(
                        id = id,
                        displayName = displayName,
                        isFree = true,
                        supportsVision = supportsVision,
                        score = score
                    )
                )
            }
            return out.sortedByDescending { it.score }
        }

        /**
         * Parses standard OpenAI-compatible `GET /models` JSON (Groq / Custom).
         */
        fun parseOpenAiModels(rawJson: String): List<DiscoveredModel> {
            val out = mutableListOf<DiscoveredModel>()
            val arr = try {
                JSONObject(rawJson).optJSONArray("data") ?: return emptyList()
            } catch (_: Exception) {
                return emptyList()
            }

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                if (id.isEmpty()) continue
                val lower = id.lowercase()
                if (lower.contains("whisper") || lower.contains("embed") || lower.contains("tts") || lower.contains("guard")) {
                    continue
                }
                val supportsVision = ApiKeyPool.isLikelyVisionModel(id)
                val isFree = lower.contains(":free")
                val score = scoreModel(id, supportsVision = supportsVision, isFree = isFree)
                out.add(
                    DiscoveredModel(
                        id = id,
                        displayName = id,
                        isFree = isFree,
                        supportsVision = supportsVision,
                        score = score
                    )
                )
            }
            return out.sortedByDescending { it.score }
        }

        private fun scoreModel(id: String, supportsVision: Boolean, isFree: Boolean): Int {
            val lower = id.lowercase()
            var score = 0
            if (isFree) score += 20
            if (supportsVision) score += 50
            if (lower.contains("flash")) score += 25
            if (lower.contains("gemini-2")) score += 15
            if (lower.contains("pro")) score += 10
            if (lower.contains("llama-3.3") || lower.contains("qwen") || lower.contains("r1")) score += 8
            if (lower.contains("mini") || lower.contains("lite")) score += 5
            if (lower.contains("thinking") || lower.contains("experimental")) score += 2
            return score
        }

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
            return trimmed.replace(Regex("""\s+"""), " ").trim().take(280)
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
                val action = when (rawAction) {
                    "enter" -> "press_enter"
                    in VALID_ACTIONS -> rawAction
                    else -> "ask"
                }
                val rawAgent = obj.optString("agent", "screen").trim().lowercase()
                val agent = if (rawAgent in VALID_AGENTS) rawAgent else "screen"
                val say = sanitizeSay(obj.optString("say", ""))

                AgentDecision(
                    say = say.ifBlank {
                        when (action) {
                            "done" -> "Done."
                            "open_app" -> "Opening app."
                            "open_url" -> "Opening link."
                            "tap", "tap_label" -> "Tapping."
                            "long_press" -> "Holding."
                            "double_tap" -> "Double tapping."
                            "swipe" -> "Swiping."
                            "drag" -> "Dragging."
                            "type" -> "Typing."
                            "press_enter" -> "Submitting."
                            "draw_shape" -> "Drawing shape."
                            "take_photo" -> "Taking photo."
                            "switch_camera" -> "Switching camera."
                            "termux_exec" -> "Running command in Termux."
                            "highlight", "coach_cue" -> "Highlighting element."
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
                    shape = obj.optString("shape", "").trim().lowercase(),
                    radius = obj.optInt("radius", 160).coerceIn(24, 600),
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
