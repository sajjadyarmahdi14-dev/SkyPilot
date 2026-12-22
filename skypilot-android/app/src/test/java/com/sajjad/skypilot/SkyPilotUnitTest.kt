package com.sajjad.skypilot

import com.sajjad.skypilot.core.AgentClient
import com.sajjad.skypilot.core.AgentDecision
import com.sajjad.skypilot.core.ApiKeyPool
import com.sajjad.skypilot.core.ApiProvider
import com.sajjad.skypilot.core.LiveVoiceEngine
import com.sajjad.skypilot.core.LoopGuard
import com.sajjad.skypilot.core.MemoryStore
import com.sajjad.skypilot.core.SafetyGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyPilotUnitTest {

    @Test
    fun parseDecision_handlesSwipeAndStripsFencesAndTags() {
        val raw = """
            ```json
            {"say":"[OPENCAMERA] Switching to video mode","action":"swipe","direction":"left","agent":"screen"}
            ```
        """.trimIndent()
        val parsed = AgentClient.parseDecision(raw)
        assertEquals("swipe", parsed.action)
        assertEquals("left", parsed.direction)
        assertEquals("screen", parsed.agent)
        assertFalse(parsed.say.contains("[OPENCAMERA]"))
        assertEquals("Switching to video mode", parsed.say)
    }

    @Test
    fun parseDecision_handlesTapOpenAppAndDone() {
        val tap = AgentClient.parseDecision(
            """{"say":"Tapping Video","action":"tap","label":"Video","x":540,"y":1820,"agent":"screen"}"""
        )
        assertEquals("tap", tap.action)
        assertEquals("Video", tap.label)
        assertEquals(540, tap.x)
        assertEquals(1820, tap.y)

        val open = AgentClient.parseDecision(
            """{"say":"Opening Camera","action":"open_app","app":"Camera","agent":"screen"}"""
        )
        assertEquals("open_app", open.action)
        assertEquals("Camera", open.app)

        val done = AgentClient.parseDecision(
            """{"say":"Video mode is ready.","action":"done","agent":"screen"}"""
        )
        assertEquals("done", done.action)
        assertEquals("Video mode is ready.", done.say)
    }

    @Test
    fun apiKeyPool_ranksLowestLatencyHealthyFirstAndAppliesCooldown() {
        var now = 1_000L
        val pool = ApiKeyPool.inMemory(clock = { now })

        val slow = pool.addKey("Slow OR", ApiProvider.OPENROUTER, "sk-slow-1234567890")
        val fast = pool.addKey("Fast Gemini", ApiProvider.GOOGLE_AI, "AIzaSyFastKey123456789012345")
        val backup = pool.addKey("Backup Groq", ApiProvider.GROQ, "gsk_backup_123456789012345")

        pool.recordSuccess(slow.id, 900L)
        pool.recordSuccess(fast.id, 220L)
        pool.recordSuccess(backup.id, 450L)

        assertEquals(fast.id, pool.getBestHealthyKey()?.id)

        // HTTP 429 puts fast key in cooldown, promoting backup key
        pool.recordFailure(fast.id, 429, "HTTP 429 rate limited")
        assertEquals(backup.id, pool.getBestHealthyKey()?.id)

        val chain = pool.getRoutingChain()
        assertEquals(3, chain.size)
        assertEquals(backup.id, chain[0].id)
        assertEquals(slow.id, chain[1].id)
        assertEquals(fast.id, chain[2].id)

        // After 61 seconds, cooldown expires and fast key returns to the top
        now += 61_000L
        assertEquals(fast.id, pool.getBestHealthyKey()?.id)
    }

    @Test
    fun safetyGuard_redactsSecretsAndChecksLuhnAndDestructiveActions() {
        val sample = "key=sk-1234567890abcdefg password: mySecretPass otp: 482910 card 4111-1111-1111-1111"
        val redacted = SafetyGuard.redact(sample)
        assertFalse(redacted.contains("sk-1234567890abcdefg"))
        assertFalse(redacted.contains("mySecretPass"))
        assertFalse(redacted.contains("482910"))
        assertFalse(redacted.contains("4111-1111-1111-1111"))
        assertTrue(redacted.contains("[hidden]"))

        assertTrue(SafetyGuard.isValidLuhn("4111111111111111"))
        assertFalse(SafetyGuard.isValidLuhn("4111111111111112"))

        assertTrue(SafetyGuard.requiresConfirmation("pay \$50 now"))
        assertTrue(SafetyGuard.requiresConfirmation("لطفاً پرداخت را انجام بده"))
        assertTrue(SafetyGuard.requiresConfirmation("حذف حساب کاربری"))
        assertFalse(SafetyGuard.requiresConfirmation("open camera and swipe to video"))
    }

    @Test
    fun loopGuard_preventsRepeatingIdenticalScreenAndAction() {
        val guard = LoopGuard(maxRepeats = 2)
        val screen = """{"pkg":"com.example.cam","nodes":[{"text":"Video"}]}"""
        val decision = AgentDecision(say = "Tapping Video", action = "tap", label = "Video", x = 300, y = 900)

        assertFalse(guard.recordAndCheckStuck(screen, decision))
        assertTrue(guard.recordAndCheckStuck(screen, decision))

        val changedScreen = """{"pkg":"com.example.cam","nodes":[{"text":"Record"}]}"""
        assertFalse(guard.recordAndCheckStuck(changedScreen, decision))
    }

    @Test
    fun memoryStore_supportsCrudAndRedaction() {
        val store = MemoryStore.inMemory()
        val added = store.add("Remember my key sk-1234567890abcdefg")
        assertNotNull(added)
        val id = added!!.id
        assertFalse(added.text.contains("sk-1234567890abcdefg"))
        assertTrue(added.text.contains("[hidden]"))
        assertEquals(1, store.list().size)

        assertTrue(store.update(id, "Prefer silent mode"))
        assertEquals("Prefer silent mode", store.list().first().text)

        assertTrue(store.delete(id))
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun voiceBargeIn_detectsEnglishAndPersianStopPhrases() {
        assertTrue(LiveVoiceEngine.isBargeInPhrase("stop"))
        assertTrue(LiveVoiceEngine.isBargeInPhrase("Jarvis wait"))
        assertTrue(LiveVoiceEngine.isBargeInPhrase("بایست"))
        assertTrue(LiveVoiceEngine.isBargeInPhrase("صبر کن"))
        assertTrue(LiveVoiceEngine.isBargeInPhrase("جارویس"))
        assertFalse(LiveVoiceEngine.isBargeInPhrase("open camera and swipe to video"))
    }
}
