package com.sajjad.skypilot.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class MemoryItem(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

interface MemoryStorage {
    fun load(): String
    fun save(rawJson: String)
}

class InMemoryStoreStorage(private var data: String = "[]") : MemoryStorage {
    override fun load(): String = data
    override fun save(rawJson: String) {
        data = rawJson
    }
}

class SharedPrefsMemoryStorage(context: Context) : MemoryStorage {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): String = prefs.getString(KEY_ITEMS, "[]") ?: "[]"

    override fun save(rawJson: String) {
        prefs.edit().putString(KEY_ITEMS, rawJson).apply()
    }

    companion object {
        private const val PREFS_NAME = "skypilot_memory"
        private const val KEY_ITEMS = "memory_items"
    }
}

class MemoryStore(
    private val storage: MemoryStorage,
    private val maxItems: Int = 50
) {
    private val lock = Any()
    private val items = mutableListOf<MemoryItem>()

    init {
        reload()
    }

    fun reload() {
        synchronized(lock) {
            items.clear()
            try {
                val arr = JSONArray(storage.load())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val text = obj.optString("text", "").trim()
                    if (text.isNotEmpty()) {
                        items.add(
                            MemoryItem(
                                id = obj.optString("id", UUID.randomUUID().toString()),
                                text = text,
                                createdAtMs = obj.optLong("createdAtMs", 0L)
                            )
                        )
                    }
                }
            } catch (_: Exception) {
                // Keep empty list if storage is malformed.
            }
        }
    }

    private fun persistLocked() {
        val arr = JSONArray()
        for (item in items) {
            arr.put(JSONObject().apply {
                put("id", item.id)
                put("text", item.text)
                put("createdAtMs", item.createdAtMs)
            })
        }
        storage.save(arr.toString())
    }

    fun list(): List<MemoryItem> = synchronized(lock) { items.toList() }

    fun add(rawText: String): MemoryItem? {
        val cleaned = SafetyGuard.redact(rawText.trim())
        if (cleaned.isEmpty()) return null
        val item = MemoryItem(text = cleaned)
        synchronized(lock) {
            items.add(0, item)
            if (items.size > maxItems) {
                items.subList(maxItems, items.size).clear()
            }
            persistLocked()
        }
        return item
    }

    fun update(id: String, newText: String): Boolean {
        val cleaned = SafetyGuard.redact(newText.trim())
        if (cleaned.isEmpty()) return false
        synchronized(lock) {
            val idx = items.indexOfFirst { it.id == id }
            if (idx < 0) return false
            items[idx] = items[idx].copy(text = cleaned)
            persistLocked()
            return true
        }
    }

    fun delete(id: String): Boolean {
        synchronized(lock) {
            val removed = items.removeAll { it.id == id }
            if (removed) persistLocked()
            return removed
        }
    }

    fun clear() {
        synchronized(lock) {
            items.clear()
            persistLocked()
        }
    }

    fun formatForPrompt(limit: Int = 8): String {
        return synchronized(lock) {
            items.take(limit).joinToString("\n") { "- ${it.text}" }
        }
    }

    companion object {
        fun fromContext(context: Context): MemoryStore = MemoryStore(SharedPrefsMemoryStorage(context))
        fun inMemory(): MemoryStore = MemoryStore(InMemoryStoreStorage())
    }
}
