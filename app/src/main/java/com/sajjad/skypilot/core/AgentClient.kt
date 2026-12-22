package com.sajjad.skypilot.core

import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Locale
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
    val agent: String = "screen",
    val waitMs: Long = 0L,
    val batch: List<AgentDecision> = emptyList()
)

data class AgentCallResult(
    val decision: AgentDecision,
    val keyUsed: ApiKeyEntry,
    val modelUsed: String,
    val latencyMs: Long
)

data class KeyTestResult(
    val ok: Boolean,
    val httpCode: Int?,
    val latencyMs: Long,
    val message: String
)

class AgentClient(
    private val keyPool: ApiKeyPool,
    private val httpClient: OkHttpClient = defaultHttpClient()
) {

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
                throw HttpStatusException(response.code, formatHttpError(response.code, body))
            }
            return when (provider) {
                ApiProvider.OPENROUTER -> parseOpenRouterFreeModels(body)
                ApiProvider.GOOGLE_AI -> parseGoogleAiModels(body)
                ApiProvider.GROQ, ApiProvider.CUSTOM -> parseOpenAiModels(body)
            }
        }
    }

    fun testKey(key: ApiKeyEntry): KeyTestResult {
        val startMs = System.currentTimeMillis()
        val pingPrompt = """Reply ONLY JSON: {"say":"OK","action":"done","agent":"chat"}"""
        return try {
            val raw = when (key.provider) {
                ApiProvider.GOOGLE_AI -> callGeminiNative(key, key.model, pingPrompt, null)
                ApiProvider.OPENROUTER, ApiProvider.GROQ, ApiProvider.CUSTOM ->
                    callOpenAiCompatible(key, key.model, pingPrompt, null)
            }
            val latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            keyPool.recordSuccess(key.id, latencyMs)
            val preview = sanitizeSay(parseDecision(raw).say).ifBlank { "OK" }
            KeyTestResult(
                ok = true,
                httpCode = 200,
                latencyMs = latencyMs,
                message = "HTTP 200 · ${latencyMs} ms · $preview"
            )
        } catch (e: HttpStatusException) {
            val latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val msg = e.message ?: "HTTP ${e.code}"
            keyPool.recordFailure(key.id, e.code, msg, latencyMs)
            KeyTestResult(ok = false, httpCode = e.code, latencyMs = latencyMs, message = msg)
        } catch (e: SocketTimeoutException) {
            val latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val msg = "Timeout after ${latencyMs} ms"
            keyPool.recordFailure(key.id, null, msg, latencyMs)
            KeyTestResult(ok = false, httpCode = null, latencyMs = latencyMs, message = msg)
        } catch (e: Exception) {
            val latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            val msg = e.message ?: "Request failed"
            keyPool.recordFailure(key.id, null, msg, latencyMs)
            KeyTestResult(ok = false, httpCode = null, latencyMs = latencyMs, message = msg)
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
                executeSingleWithFallback(key, modelId, userPrompt, screenshotBase64)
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
                return executeSingleWithFallback(candidate.key, candidate.modelId, userPrompt, screenshotBase64)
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

    private fun executeSingleWithFallback(
        key: ApiKeyEntry,
        modelId: String,
        userPrompt: String,
        screenshotBase64: String?
    ): AgentCallResult {
        return try {
            executeSingle(key, modelId, userPrompt, screenshotBase64)
        } catch (e: HttpStatusException) {
            val canRetryTextOnly = !screenshotBase64.isNullOrBlank() && e.code in setOf(400, 404, 422)
            if (canRetryTextOnly) {
                executeSingle(key, modelId, userPrompt, null)
            } else {
                throw e
            }
        }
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
            val latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            keyPool.recordFailure(key.id, e.code, e.message ?: "HTTP ${e.code}", latencyMs)
            throw e
        } catch (e: SocketTimeoutException) {
            val latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            keyPool.recordFailure(key.id, null, "Request timeout (${latencyMs} ms)", latencyMs)
            throw e
        } catch (e: Exception) {
            val latencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            keyPool.recordFailure(key.id, null, e.message ?: "Request failed", latencyMs)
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
            put("max_tokens", 400)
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
            requestBuilder.addHeader("X-Title", "Jarvis (جارویس) Android")
        }

        httpClient.newCall(requestBuilder.build()).execute().use { response ->
            val bodyText = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw HttpStatusException(response.code, formatHttpError(response.code, bodyText))
            }
            val extracted = extractOpenAiMessageText(bodyText)
            if (extracted.isBlank()) {
                throw IOException("Empty model response for $modelId")
            }
            return extracted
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
                put("maxOutputTokens", 400)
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
                throw HttpStatusException(response.code, formatHttpError(response.code, bodyText))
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
        val sb = StringBuilder()
        sb.append("GOAL: ").append(SafetyGuard.redact(goal)).append('\n')
        if (hasScreenshot) {
            sb.append("VISION: Screenshot attached. Use pixel (x,y) if UI nodes are sparse.\n")
        }
        if (history.isNotEmpty()) {
            sb.append("STEPS:\n")
            history.takeLast(5).forEach { sb.append("- ").append(it).append('\n') }
        }
        if (memoryContext.isNotBlank()) {
            sb.append("MEMORY:\n").append(SafetyGuard.redact(memoryContext)).append('\n')
        }
        if (notificationContext.isNotBlank()) {
            sb.append("NOTIFICATIONS:\n").append(SafetyGuard.redact(notificationContext)).append('\n')
        }
        sb.append("SCREEN:\n").append(SafetyGuard.redact(screenJson))
        return sb.toString()
    }

    private class HttpStatusException(val code: Int, message: String) : IOException(message)

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val VALID_ACTIONS = setOf(
            "tap", "tap_label", "long_press", "double_tap",
            "swipe", "drag", "scroll", "type", "press_enter",
            "open_app", "open_url", "back", "home", "recents",
            "draw_shape", "take_photo", "switch_camera",
            "termux_exec", "highlight", "coach_cue",
            "wait", "batch", "done", "ask"
        )
        private val VALID_AGENTS = setOf("screen", "vision", "chat", "memory", "code")

        private val EXCLUDED_NON_CHAT_TOKENS = listOf(
            "lyria", "music", "audio", "tts", "whisper", "speech",
            "embed", "embedding", "rerank", "moderation", "guard",
            "imagen", "image-gen", "dall-e", "flux", "sdxl", "stable-diffusion",
            "video", "veo", "sora"
        )

        private val BRACKET_TAG_REGEX = Regex("""\[[A-Za-z0-9_:\-/ ]{2,40}\]""")
        private val CODE_FENCE_REGEX = Regex("""```(?:json)?\s*|\s*```""", RegexOption.IGNORE_CASE)

        val SYSTEM_PROMPT = """
            You are Jarvis (جارویس) v3.0, a fast universal Android agent (EN/FA). Output ONLY one JSON object, never null for "say".
            Actions: tap, tap_label, long_press, double_tap, swipe, drag, scroll, type, press_enter, open_app, open_url, back, home, recents, draw_shape, take_photo, switch_camera, termux_exec, highlight, coach_cue, wait, batch, done, ask.
            Single: {"say":"...","action":"...","x":0,"y":0,"x2":0,"y2":0,"direction":"","text":"","label":"","app":"","shape":"","radius":160,"wait_ms":0,"agent":"screen|vision|chat|memory|code"}
            Batch (preferred for multi-step goals): {"say":"Opening camera and taking photo.","action":"batch","steps":[{"action":"open_app","app":"Camera"},{"action":"wait","wait_ms":900},{"action":"take_photo"}]}
            Examples:
            "open camera" -> {"say":"Opening camera.","action":"open_app","app":"Camera","agent":"screen"}
            "tap Video" -> {"say":"Tapping Video.","action":"tap_label","label":"Video","agent":"screen"}
            "hey" -> {"say":"Hello! How can I help you?","action":"done","agent":"chat"}
        """.trimIndent()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectionPool(ConnectionPool(5, 30, TimeUnit.SECONDS))
            .retryOnConnectionFailure(true)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(24, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        fun formatHttpError(code: Int, body: String): String {
            return try {
                val obj = JSONObject(body)
                val errObj = obj.optJSONObject("error")
                val msg = optNonNullString(errObj ?: JSONObject(), "message")
                    .ifBlank { optNonNullString(obj, "message") }
                    .ifBlank { body.trim().ifBlank { "HTTP $code" } }
                "HTTP $code: ${msg.take(380)}"
            } catch (_: Exception) {
                val clean = body.trim().replace(Regex("""\s+"""), " ")
                if (clean.isNotBlank()) "HTTP $code: ${clean.take(380)}" else "HTTP $code"
            }
        }

        fun extractOpenAiMessageText(bodyText: String): String {
            return try {
                val json = JSONObject(bodyText)
                val choices = json.optJSONArray("choices") ?: return ""
                val message = choices.optJSONObject(0)?.optJSONObject("message") ?: return ""
                val content = optNonNullString(message, "content")
                if (content.isNotEmpty()) return content

                val reasoning = optNonNullString(message, "reasoning", "reasoning_content")
                if (reasoning.isNotEmpty()) {
                    extractJsonObject(reasoning)?.let { return it }
                    return reasoning
                }
                ""
            } catch (_: Exception) {
                ""
            }
        }

        fun optNonNullString(obj: JSONObject, vararg keys: String): String {
            for (key in keys) {
                if (!obj.has(key) || obj.isNull(key)) continue
                val value = obj.optString(key, "").trim()
                if (value.isNotEmpty() && !value.equals("null", ignoreCase = true)) {
                    return value
                }
            }
            return ""
        }

        fun isExcludedNonChatModel(id: String, name: String = "", description: String = ""): Boolean {
            val combined = "$id $name $description".lowercase(Locale.ROOT)
            return EXCLUDED_NON_CHAT_TOKENS.any { token -> combined.contains(token) }
        }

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

        fun parseOpenRouterFreeModels(rawJson: String): List<DiscoveredModel> {
            val out = mutableListOf<DiscoveredModel>()
            val arr = try {
                JSONObject(rawJson).optJSONArray("data") ?: return emptyList()
            } catch (_: Exception) {
                return emptyList()
            }

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = optNonNullString(obj, "id")
                if (id.isEmpty()) continue
                val name = optNonNullString(obj, "name").ifBlank { id }
                val description = optNonNullString(obj, "description")

                if (isExcludedNonChatModel(id, name, description)) continue

                val arch = obj.optJSONObject("architecture")
                val outputModalities = arch?.optJSONArray("output_modalities")
                if (outputModalities != null && outputModalities.length() > 0) {
                    var hasTextOutput = false
                    for (j in 0 until outputModalities.length()) {
                        if (outputModalities.optString(j).equals("text", ignoreCase = true)) {
                            hasTextOutput = true
                            break
                        }
                    }
                    if (!hasTextOutput) continue
                }

                val modality = arch?.optString("modality", "").orEmpty().lowercase(Locale.ROOT)
                if (modality.contains("->") && !modality.substringAfter("->").contains("text")) {
                    continue
                }

                val pricing = obj.optJSONObject("pricing")
                val promptPrice = pricing?.optString("prompt", "")?.toDoubleOrNull()
                val completionPrice = pricing?.optString("completion", "")?.toDoubleOrNull()
                val isFree = id.endsWith(":free", ignoreCase = true) ||
                    (promptPrice == 0.0 && completionPrice == 0.0)
                if (!isFree) continue

                val inputModalities = arch?.optJSONArray("input_modalities")?.toString().orEmpty().lowercase(Locale.ROOT)
                val supportsVision = modality.contains("image") ||
                    inputModalities.contains("image") ||
                    ApiKeyPool.isLikelyVisionModel(id)

                val score = scoreModel(id, supportsVision, isFree = true)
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

        fun parseGoogleAiModels(rawJson: String): List<DiscoveredModel> {
            val out = mutableListOf<DiscoveredModel>()
            val arr = try {
                JSONObject(rawJson).optJSONArray("models") ?: return emptyList()
            } catch (_: Exception) {
                return emptyList()
            }

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val rawName = optNonNullString(obj, "name")
                val id = rawName.removePrefix("models/")
                val displayName = optNonNullString(obj, "displayName").ifBlank { id }
                val description = optNonNullString(obj, "description")

                if (!id.lowercase(Locale.ROOT).startsWith("gemini-")) continue
                if (isExcludedNonChatModel(id, displayName, description)) continue

                val methods = obj.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                if (!methods.contains("generateContent")) continue

                out.add(
                    DiscoveredModel(
                        id = id,
                        displayName = displayName,
                        isFree = true,
                        supportsVision = true,
                        score = scoreModel(id, supportsVision = true, isFree = true)
                    )
                )
            }
            return out.sortedByDescending { it.score }
        }

        fun parseOpenAiModels(rawJson: String): List<DiscoveredModel> {
            val out = mutableListOf<DiscoveredModel>()
            val arr = try {
                JSONObject(rawJson).optJSONArray("data") ?: return emptyList()
            } catch (_: Exception) {
                return emptyList()
            }

            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = optNonNullString(obj, "id")
                if (id.isEmpty() || isExcludedNonChatModel(id)) continue

                val supportsVision = ApiKeyPool.isLikelyVisionModel(id)
                val isFree = id.lowercase(Locale.ROOT).contains(":free")
                out.add(
                    DiscoveredModel(
                        id = id,
                        displayName = id,
                        isFree = isFree,
                        supportsVision = supportsVision,
                        score = scoreModel(id, supportsVision = supportsVision, isFree = isFree)
                    )
                )
            }
            return out.sortedByDescending { it.score }
        }

        private fun scoreModel(id: String, supportsVision: Boolean, isFree: Boolean): Int {
            val lower = id.lowercase(Locale.ROOT)
            var score = 0
            if (isFree) score += 20
            if (supportsVision) score += 45
            if (lower.contains("gemma-4")) score += 34
            else if (lower.contains("gemma-3")) score += 28
            else if (lower.contains("gemma")) score += 24
            if (lower.contains("gemini")) score += 26
            if (lower.contains("flash")) score += 18
            if (lower.contains("qwen") && lower.contains("vl")) score += 24
            else if (lower.contains("qwen")) score += 14
            if (lower.contains("llama")) score += 16
            if (lower.contains("mistral")) score += 14
            if (lower.contains("gemini-2")) score += 10
            if (lower.contains("it") || lower.contains("instruct")) score += 6
            if (lower.contains("nemotron")) score -= 12
            return score
        }

        fun sanitizeSay(raw: String): String {
            var cleaned = raw
            cleaned = CODE_FENCE_REGEX.replace(cleaned, " ")
            cleaned = BRACKET_TAG_REGEX.replace(cleaned, " ")
            val trimmed = cleaned.trim()
            if (trimmed.equals("null", ignoreCase = true)) return ""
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

        private fun parseSingleObject(obj: JSONObject): AgentDecision {
            val rawAction = optNonNullString(obj, "action", "tool", "type").lowercase(Locale.ROOT)
            val action = when (rawAction) {
                "enter" -> "press_enter"
                in VALID_ACTIONS -> rawAction
                else -> "ask"
            }
            val rawAgent = optNonNullString(obj, "agent").lowercase(Locale.ROOT)
            val agent = if (rawAgent in VALID_AGENTS) rawAgent else "screen"
            val sayRaw = optNonNullString(
                obj, "say", "message", "question", "reply", "answer", "reason", "summary"
            )
            val say = sanitizeSay(sayRaw)

            val batchSteps = mutableListOf<AgentDecision>()
            val stepsArr = obj.optJSONArray("steps") ?: obj.optJSONArray("actions")
            if (stepsArr != null) {
                for (i in 0 until stepsArr.length().coerceAtMost(8)) {
                    val stepObj = stepsArr.optJSONObject(i) ?: continue
                    batchSteps.add(parseSingleObject(stepObj))
                }
            }

            val finalAction = if (batchSteps.isNotEmpty() && action == "ask") "batch" else action

            return AgentDecision(
                say = say.ifBlank {
                    when (finalAction) {
                        "done" -> "Done."
                        "ask" -> "Could you clarify what you'd like me to do?"
                        "batch" -> "Running ${batchSteps.size} steps."
                        "open_app" -> "Opening app."
                        "open_url" -> "Opening link."
                        "tap", "tap_label" -> "Tapping."
                        "long_press" -> "Holding."
                        "double_tap" -> "Double tapping."
                        "swipe", "scroll" -> "Swiping."
                        "drag" -> "Dragging."
                        "type" -> "Typing."
                        "press_enter" -> "Submitting."
                        "draw_shape" -> "Drawing shape."
                        "take_photo" -> "Taking photo."
                        "switch_camera" -> "Switching camera."
                        "termux_exec" -> "Running command in Termux."
                        "highlight", "coach_cue" -> "Highlighting element."
                        "wait" -> "Waiting."
                        else -> "Working on it."
                    }
                },
                action = finalAction,
                x = obj.optInt("x", 0),
                y = obj.optInt("y", 0),
                x2 = obj.optInt("x2", 0),
                y2 = obj.optInt("y2", 0),
                direction = optNonNullString(obj, "direction").lowercase(Locale.ROOT),
                text = optNonNullString(obj, "text", "command", "url"),
                label = optNonNullString(obj, "label", "element", "target_label"),
                app = optNonNullString(obj, "app", "app_name", "package", "target"),
                shape = optNonNullString(obj, "shape").lowercase(Locale.ROOT),
                radius = obj.optInt("radius", 160).coerceIn(24, 600),
                agent = agent,
                waitMs = obj.optLong("wait_ms", 0L).coerceIn(0L, 5000L),
                batch = batchSteps
            )
        }

        fun parseDecision(rawResponse: String): AgentDecision {
            val jsonCandidate = extractJsonObject(rawResponse)
                ?: return AgentDecision(
                    say = sanitizeSay(rawResponse).ifBlank { "I couldn't parse a screen action." },
                    action = "ask",
                    agent = "chat"
                )

            return try {
                parseSingleObject(JSONObject(jsonCandidate))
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
