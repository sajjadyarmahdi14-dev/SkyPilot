package com.sajjad.skypilot.core

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

enum class ApiProvider(val id: String, val displayName: String, val defaultBaseUrl: String, val defaultModel: String) {
    GOOGLE_AI(
        id = "google_ai",
        displayName = "Google AI",
        defaultBaseUrl = "https://generativelanguage.googleapis.com",
        defaultModel = "gemini-2.0-flash"
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1/chat/completions",
        defaultModel = "google/gemini-2.0-flash-exp:free"
    ),
    GROQ(
        id = "groq",
        displayName = "Groq",
        defaultBaseUrl = "https://api.groq.com/openai/v1/chat/completions",
        defaultModel = "llama-3.3-70b-versatile"
    ),
    CUSTOM(
        id = "custom",
        displayName = "Custom",
        defaultBaseUrl = "https://api.openai.com/v1/chat/completions",
        defaultModel = "gpt-4o-mini"
    );

    companion object {
        fun fromId(id: String): ApiProvider {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: CUSTOM
        }
    }
}

data class DiscoveredModel(
    val id: String,
    val displayName: String = id,
    val isFree: Boolean = false,
    val supportsVision: Boolean = false,
    val score: Int = 0
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("displayName", displayName)
        put("isFree", isFree)
        put("supportsVision", supportsVision)
        put("score", score)
    }

    companion object {
        fun fromJson(obj: JSONObject): DiscoveredModel = DiscoveredModel(
            id = obj.optString("id", ""),
            displayName = obj.optString("displayName", obj.optString("id", "")),
            isFree = obj.optBoolean("isFree", false),
            supportsVision = obj.optBoolean("supportsVision", false),
            score = obj.optInt("score", 0)
        )
    }
}

data class KeyModelCandidate(
    val key: ApiKeyEntry,
    val modelId: String,
    val supportsVision: Boolean
)

data class ApiKeyEntry(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val provider: ApiProvider,
    val apiKey: String,
    val model: String = provider.defaultModel,
    val baseUrl: String = provider.defaultBaseUrl,
    val avgLatencyMs: Long = 0L,
    val successCount: Int = 0,
    val failCount: Int = 0,
    val cooldownUntilMs: Long = 0L,
    val lastError: String = "",
    val fallbackModels: List<DiscoveredModel> = emptyList()
) {
    fun isHealthy(nowMs: Long = System.currentTimeMillis()): Boolean {
        return apiKey.isNotBlank() && nowMs >= cooldownUntilMs
    }

    fun maskedKey(): String {
        val trimmed = apiKey.trim()
        return if (trimmed.length <= 8) "****" else "${trimmed.take(4)}...${trimmed.takeLast(4)}"
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("label", label)
        put("provider", provider.id)
        put("apiKey", apiKey)
        put("model", model)
        put("baseUrl", baseUrl)
        put("avgLatencyMs", avgLatencyMs)
        put("successCount", successCount)
        put("failCount", failCount)
        put("cooldownUntilMs", cooldownUntilMs)
        put("lastError", lastError)
        put("fallbackModels", JSONArray().apply {
            fallbackModels.forEach { put(it.toJson()) }
        })
    }

    companion object {
        fun fromJson(obj: JSONObject): ApiKeyEntry {
            val provider = ApiProvider.fromId(obj.optString("provider", ApiProvider.OPENROUTER.id))
            val fallbacks = mutableListOf<DiscoveredModel>()
            val arr = obj.optJSONArray("fallbackModels")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val parsed = DiscoveredModel.fromJson(m)
                    if (parsed.id.isNotBlank()) fallbacks.add(parsed)
                }
            }
            return ApiKeyEntry(
                id = obj.optString("id", UUID.randomUUID().toString()),
                label = obj.optString("label", provider.displayName),
                provider = provider,
                apiKey = obj.optString("apiKey", ""),
                model = obj.optString("model", provider.defaultModel).ifBlank { provider.defaultModel },
                baseUrl = obj.optString("baseUrl", provider.defaultBaseUrl).ifBlank { provider.defaultBaseUrl },
                avgLatencyMs = obj.optLong("avgLatencyMs", 0L),
                successCount = obj.optInt("successCount", 0),
                failCount = obj.optInt("failCount", 0),
                cooldownUntilMs = obj.optLong("cooldownUntilMs", 0L),
                lastError = obj.optString("lastError", ""),
                fallbackModels = fallbacks
            )
        }
    }
}

interface KeyPoolStorage {
    fun load(): String
    fun save(rawJson: String)
}

class InMemoryKeyPoolStorage(private var data: String = "[]") : KeyPoolStorage {
    override fun load(): String = data
    override fun save(rawJson: String) {
        data = rawJson
    }
}

class SharedPrefsKeyPoolStorage(context: Context) : KeyPoolStorage {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): String = prefs.getString(KEY_POOL_JSON, "[]") ?: "[]"

    override fun save(rawJson: String) {
        prefs.edit().putString(KEY_POOL_JSON, rawJson).apply()
    }

    companion object {
        private const val PREFS_NAME = "skypilot_key_pool"
        private const val KEY_POOL_JSON = "keys_json"
    }
}

class ApiKeyPool(
    private val storage: KeyPoolStorage,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val lock = Any()
    private val entries = mutableListOf<ApiKeyEntry>()

    init {
        reload()
    }

    fun reload() {
        synchronized(lock) {
            entries.clear()
            val raw = storage.load()
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    entries.add(ApiKeyEntry.fromJson(obj))
                }
            } catch (_: Exception) {
                // Keep empty pool if persisted JSON is malformed.
            }
        }
    }

    private fun persistLocked() {
        val arr = JSONArray()
        for (entry in entries) {
            arr.put(entry.toJson())
        }
        storage.save(arr.toString())
    }

    fun listKeys(): List<ApiKeyEntry> = synchronized(lock) { entries.toList() }

    fun addKey(
        label: String,
        provider: ApiProvider,
        apiKey: String,
        model: String = provider.defaultModel,
        baseUrl: String = provider.defaultBaseUrl,
        fallbackModels: List<DiscoveredModel> = emptyList()
    ): ApiKeyEntry {
        val cleanKey = apiKey.trim()
        val entry = ApiKeyEntry(
            label = label.trim().ifBlank { "${provider.displayName} Key" },
            provider = provider,
            apiKey = cleanKey,
            model = model.trim().ifBlank { provider.defaultModel },
            baseUrl = baseUrl.trim().ifBlank { provider.defaultBaseUrl },
            fallbackModels = fallbackModels
        )
        synchronized(lock) {
            entries.add(entry)
            persistLocked()
        }
        return entry
    }

    fun removeKey(id: String) {
        synchronized(lock) {
            entries.removeAll { it.id == id }
            persistLocked()
        }
    }

    fun clearCooldown(id: String) {
        synchronized(lock) {
            val idx = entries.indexOfFirst { it.id == id }
            if (idx >= 0) {
                entries[idx] = entries[idx].copy(cooldownUntilMs = 0L, lastError = "")
                persistLocked()
            }
        }
    }

    fun updateDiscoveredModels(id: String, models: List<DiscoveredModel>, autoPickBest: Boolean = false) {
        synchronized(lock) {
            val idx = entries.indexOfFirst { it.id == id }
            if (idx < 0) return
            val old = entries[idx]
            val best = models.firstOrNull()
            entries[idx] = old.copy(
                fallbackModels = models.take(12),
                model = if (autoPickBest && best != null) best.id else old.model
            )
            persistLocked()
        }
    }

    fun rotateModelForKey(id: String, preferVision: Boolean = false): String? {
        synchronized(lock) {
            val idx = entries.indexOfFirst { it.id == id }
            if (idx < 0) return null
            val old = entries[idx]
            val pool = old.fallbackModels
            if (pool.isEmpty()) return null

            val ordered = if (preferVision) {
                pool.sortedByDescending { if (it.supportsVision) 1000 + it.score else it.score }
            } else {
                pool
            }
            val currentIdx = ordered.indexOfFirst { it.id == old.model }
            val next = if (currentIdx < 0 || currentIdx + 1 >= ordered.size) {
                ordered[0]
            } else {
                ordered[currentIdx + 1]
            }
            if (next.id == old.model && ordered.size == 1) return null
            entries[idx] = old.copy(model = next.id, cooldownUntilMs = 0L)
            persistLocked()
            return next.id
        }
    }

    fun getRoutingChain(): List<ApiKeyEntry> {
        val now = clock()
        return synchronized(lock) {
            val nonEmpty = entries.filter { it.apiKey.isNotBlank() }
            val healthy = nonEmpty.filter { it.isHealthy(now) }.sortedWith(
                compareBy<ApiKeyEntry>(
                    { if (it.avgLatencyMs > 0L) 0 else 1 },
                    { if (it.avgLatencyMs > 0L) it.avgLatencyMs else Long.MAX_VALUE },
                    { it.failCount }
                )
            )
            val cooling = nonEmpty.filterNot { it.isHealthy(now) }.sortedBy { it.cooldownUntilMs }
            healthy + cooling
        }
    }

    /**
     * Builds an ordered failover list of (key, modelId) pairs across BOTH saved keys
     * and discovered free models. When [preferVision] is true, vision-capable models
     * are prioritized first.
     */
    fun getRoutingCandidates(preferVision: Boolean = false): List<KeyModelCandidate> {
        val chain = getRoutingChain()
        val candidates = mutableListOf<KeyModelCandidate>()
        for (key in chain) {
            val discoveredMatch = key.fallbackModels.firstOrNull { it.id == key.model }
            val primaryVision = discoveredMatch?.supportsVision ?: isLikelyVisionModel(key.model)
            val perKey = mutableListOf<KeyModelCandidate>()
            perKey.add(KeyModelCandidate(key = key, modelId = key.model, supportsVision = primaryVision))
            for (fb in key.fallbackModels) {
                if (fb.id != key.model) {
                    perKey.add(KeyModelCandidate(key = key, modelId = fb.id, supportsVision = fb.supportsVision))
                }
            }
            if (preferVision) {
                candidates.addAll(perKey.sortedByDescending { if (it.supportsVision) 1 else 0 })
            } else {
                candidates.addAll(perKey)
            }
        }
        return if (preferVision) {
            candidates.sortedByDescending { if (it.supportsVision) 1 else 0 }
        } else {
            candidates
        }
    }

    fun getBestHealthyKey(): ApiKeyEntry? {
        val now = clock()
        return getRoutingChain().firstOrNull { it.isHealthy(now) }
    }

    fun recordSuccess(id: String, latencyMs: Long) {
        val safeLatency = latencyMs.coerceAtLeast(1L)
        synchronized(lock) {
            val idx = entries.indexOfFirst { it.id == id }
            if (idx < 0) return
            val old = entries[idx]
            val newAvg = if (old.avgLatencyMs <= 0L) {
                safeLatency
            } else {
                ((old.avgLatencyMs * 7L) + (safeLatency * 3L)) / 10L
            }
            entries[idx] = old.copy(
                avgLatencyMs = newAvg,
                successCount = old.successCount + 1,
                cooldownUntilMs = 0L,
                lastError = ""
            )
            persistLocked()
        }
    }

    fun recordFailure(id: String, httpCode: Int?, errorMessage: String) {
        val now = clock()
        val cooldownMs = when {
            httpCode == 429 -> 60_000L
            httpCode != null && httpCode in 500..599 -> 30_000L
            errorMessage.contains("timeout", ignoreCase = true) -> 20_000L
            httpCode == 401 || httpCode == 403 -> 300_000L
            else -> 15_000L
        }
        synchronized(lock) {
            val idx = entries.indexOfFirst { it.id == id }
            if (idx < 0) return
            val old = entries[idx]
            entries[idx] = old.copy(
                failCount = old.failCount + 1,
                cooldownUntilMs = now + cooldownMs,
                lastError = errorMessage.take(120)
            )
            persistLocked()
        }
    }

    suspend fun <T> raceTopTwo(
        hedgeDelayMs: Long = DEFAULT_HEDGE_DELAY_MS,
        block: suspend (ApiKeyEntry) -> T
    ): T {
        val chain = getRoutingChain()
        if (chain.isEmpty()) {
            throw IllegalStateException("No API keys configured. Add a key in the Setup tab.")
        }
        if (chain.size == 1) {
            return block(chain[0])
        }

        val primary = chain[0]
        val secondary = chain[1]
        return coroutineScope {
            val winner = CompletableDeferred<T>()
            val remaining = AtomicInteger(2)
            val errors = mutableListOf<Throwable>()
            val errLock = Any()

            val primaryJob = launch(Dispatchers.IO) {
                try {
                    val result = block(primary)
                    winner.complete(result)
                } catch (e: Throwable) {
                    synchronized(errLock) { errors.add(e) }
                    if (remaining.decrementAndGet() == 0 && !winner.isCompleted) {
                        winner.completeExceptionally(e)
                    }
                }
            }

            val secondaryJob = launch(Dispatchers.IO) {
                delay(hedgeDelayMs.coerceAtLeast(0L))
                if (winner.isCompleted) return@launch
                try {
                    val result = block(secondary)
                    winner.complete(result)
                } catch (e: Throwable) {
                    synchronized(errLock) { errors.add(e) }
                    if (remaining.decrementAndGet() == 0 && !winner.isCompleted) {
                        val firstErr = synchronized(errLock) { errors.firstOrNull() } ?: e
                        winner.completeExceptionally(firstErr)
                    }
                }
            }

            try {
                winner.await()
            } finally {
                primaryJob.cancel()
                secondaryJob.cancel()
            }
        }
    }

    companion object {
        const val DEFAULT_HEDGE_DELAY_MS = 1200L

        fun isLikelyVisionModel(modelId: String): Boolean {
            val lower = modelId.lowercase()
            return listOf("gemini", "vision", "vl", "gpt-4o", "claude-3", "pixtral", "llava").any { lower.contains(it) }
        }

        fun fromContext(context: Context): ApiKeyPool = ApiKeyPool(SharedPrefsKeyPoolStorage(context))
        fun inMemory(clock: () -> Long = { System.currentTimeMillis() }): ApiKeyPool =
            ApiKeyPool(InMemoryKeyPoolStorage(), clock)
    }
}
