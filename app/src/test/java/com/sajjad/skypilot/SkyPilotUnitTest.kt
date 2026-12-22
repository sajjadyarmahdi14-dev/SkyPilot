package com.sajjad.skypilot

import com.sajjad.skypilot.core.AgentClient
import com.sajjad.skypilot.core.AgentDecision
import com.sajjad.skypilot.core.ApiKeyPool
import com.sajjad.skypilot.core.ApiProvider
import com.sajjad.skypilot.core.DiscoveredModel
import com.sajjad.skypilot.core.DrawShapes
import com.sajjad.skypilot.core.LiveVoiceEngine
import com.sajjad.skypilot.core.LoopGuard
import com.sajjad.skypilot.core.MemoryStore
import com.sajjad.skypilot.core.SafetyGuard
import com.sajjad.skypilot.core.ScreenAgentService
import com.sajjad.skypilot.core.SfxEngine
import com.sajjad.skypilot.core.WakeOnLan
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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
    fun parseDecision_handlesNewV2Actions() {
        val draw = AgentClient.parseDecision(
            """{"say":"Drawing a heart","action":"draw_shape","shape":"heart","x":540,"y":960,"radius":180,"agent":"screen"}"""
        )
        assertEquals("draw_shape", draw.action)
        assertEquals("heart", draw.shape)
        assertEquals(180, draw.radius)

        val termux = AgentClient.parseDecision(
            """{"say":"Running ls","action":"termux_exec","text":"ls -la","agent":"code"}"""
        )
        assertEquals("termux_exec", termux.action)
        assertEquals("ls -la", termux.text)
        assertEquals("code", termux.agent)

        val cue = AgentClient.parseDecision(
            """{"say":"Tap here","action":"coach_cue","label":"SING HERE","x":300,"y":400,"agent":"screen"}"""
        )
        assertEquals("coach_cue", cue.action)
        assertEquals("SING HERE", cue.label)

        val enterAlias = AgentClient.parseDecision(
            """{"say":"Submitting","action":"enter","agent":"screen"}"""
        )
        assertEquals("press_enter", enterAlias.action)
    }

    @Test
    fun discoverFreeModels_filtersAndRanksOpenRouterVisionFirst() {
        val openRouterJson = """
            {
              "data": [
                {
                  "id": "openai/gpt-4o",
                  "name": "GPT-4o",
                  "pricing": {"prompt": "0.0000025", "completion": "0.00001"},
                  "architecture": {"modality": "text+image->text"}
                },
                {
                  "id": "meta-llama/llama-3.3-70b-instruct:free",
                  "name": "Llama 3.3 Free",
                  "pricing": {"prompt": "0", "completion": "0"},
                  "architecture": {"modality": "text->text"}
                },
                {
                  "id": "google/gemini-2.0-flash-exp:free",
                  "name": "Gemini 2.0 Flash Free",
                  "pricing": {"prompt": "0", "completion": "0"},
                  "architecture": {"modality": "text+image->text"}
                }
              ]
            }
        """.trimIndent()

        val models = AgentClient.parseOpenRouterFreeModels(openRouterJson)
        assertEquals(2, models.size)
        assertEquals("google/gemini-2.0-flash-exp:free", models[0].id)
        assertTrue(models[0].isFree)
        assertTrue(models[0].supportsVision)
        assertEquals("meta-llama/llama-3.3-70b-instruct:free", models[1].id)
        assertFalse(models[1].supportsVision)
    }

    @Test
    fun discoverFreeModels_parsesGoogleAiGenerateContentModels() {
        val googleJson = """
            {
              "models": [
                {
                  "name": "models/text-embedding-004",
                  "displayName": "Embedding",
                  "supportedGenerationMethods": ["embedContent"]
                },
                {
                  "name": "models/gemini-1.5-pro",
                  "displayName": "Gemini 1.5 Pro",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-2.0-flash",
                  "displayName": "Gemini 2.0 Flash",
                  "supportedGenerationMethods": ["generateContent"]
                }
              ]
            }
        """.trimIndent()

        val models = AgentClient.parseGoogleAiModels(googleJson)
        assertEquals(2, models.size)
        assertEquals("gemini-2.0-flash", models[0].id)
        assertTrue(models[0].supportsVision)
        assertEquals("gemini-1.5-pro", models[1].id)
    }

    @Test
    fun pixelVision_triggersOnSparseTreeOrVisualQuestion() {
        val sparseJson = """
            {"pkg":"com.example.editor","nodes":[{"text":"Export"},{"cls":"View"},{"cls":"View"}]}
        """.trimIndent()
        val richJson = """
            {"pkg":"com.example.mail","nodes":[
              {"text":"Inbox"},{"text":"Starred"},{"text":"Sent"},
              {"text":"Drafts"},{"text":"Search"},{"text":"Compose"}
            ]}
        """.trimIndent()

        assertEquals(1, ScreenAgentService.countLabeledNodes(sparseJson))
        assertTrue(ScreenAgentService.shouldAttachScreenshot(sparseJson, "split clip"))

        assertEquals(6, ScreenAgentService.countLabeledNodes(richJson))
        assertFalse(ScreenAgentService.shouldAttachScreenshot(richJson, "open drafts"))
        assertTrue(ScreenAgentService.shouldAttachScreenshot(richJson, "what do you see?"))
        assertTrue(ScreenAgentService.shouldAttachScreenshot(richJson, "این چیه؟"))
    }

    @Test
    fun apiKeyPool_rotatesModelsAndPrioritizesVisionCandidates() {
        val pool = ApiKeyPool.inMemory()
        val key = pool.addKey(
            label = "OR Free",
            provider = ApiProvider.OPENROUTER,
            apiKey = "sk-or-test-1234567890",
            model = "meta-llama/llama-3.3-70b-instruct:free",
            fallbackModels = listOf(
                DiscoveredModel("meta-llama/llama-3.3-70b-instruct:free", isFree = true, supportsVision = false, score = 28),
                DiscoveredModel("google/gemini-2.0-flash-exp:free", isFree = true, supportsVision = true, score = 110)
            )
        )

        val visionCandidates = pool.getRoutingCandidates(preferVision = true)
        assertEquals("google/gemini-2.0-flash-exp:free", visionCandidates.first().modelId)
        assertTrue(visionCandidates.first().supportsVision)

        val rotated = pool.rotateModelForKey(key.id, preferVision = true)
        assertEquals("google/gemini-2.0-flash-exp:free", rotated)
        assertEquals("google/gemini-2.0-flash-exp:free", pool.listKeys().first().model)
    }

    @Test
    fun drawShapes_generatesClosedGeometryForSupportedShapes() {
        for (shape in listOf("circle", "square", "triangle", "heart", "star")) {
            val pts = DrawShapes.buildPoints(shape, cx = 500f, cy = 800f, radius = 150f)
            assertTrue("Expected >= 4 points for $shape", pts.size >= 4)
            assertEquals(pts.first().x, pts.last().x, 1.0f)
            assertEquals(pts.first().y, pts.last().y, 1.0f)
        }
        val line = DrawShapes.buildPoints("line", cx = 500f, cy = 800f, radius = 100f)
        assertEquals(2, line.size)
        assertEquals(400f, line[0].x, 0.1f)
        assertEquals(600f, line[1].x, 0.1f)
    }

    @Test
    fun sfxEngine_synthesizesNonEmptyPcmAndRespectsMute() {
        val pcm = SfxEngine.synthesizeTonePcm(freqHz = 440.0, durationMs = 50)
        assertTrue(pcm.size > 1000)
        assertTrue(pcm.any { it.toInt() != 0 })

        val engine = SfxEngine(isMuted = true)
        engine.playWake()
        engine.playTick()
        engine.playDone()
        engine.playError()
        assertTrue(engine.isMuted)
    }

    @Test
    fun wakeOnLan_validatesMacAndBuildsExact102ByteMagicPacket() {
        assertTrue(WakeOnLan.isValidMac("AA:BB:CC:DD:EE:FF"))
        assertFalse(WakeOnLan.isValidMac("ZZ:BB:CC:DD:EE:FF"))
        val packet = WakeOnLan.buildMagicPacket("AA:BB:CC:DD:EE:FF")
        assertEquals(102, packet.size)
        for (i in 0 until 6) assertEquals(0xFF.toByte(), packet[i])
    }

    @Test
    fun apiKeyPool_raceTopTwoPrefersFastBackupWhenPrimaryStalls() = runBlocking {
        val pool = ApiKeyPool.inMemory()
        val primary = pool.addKey("Primary", ApiProvider.GOOGLE_AI, "AIzaSyPrimary12345678901234")
        val backup = pool.addKey("Backup", ApiProvider.GROQ, "gsk_backup_123456789012345")

        val winner = pool.raceTopTwo(hedgeDelayMs = 40L) { key ->
            if (key.id == primary.id) {
                delay(600L)
                "primary"
            } else {
                delay(15L)
                "backup"
            }
        }
        assertEquals("backup", winner)
    }

    @Test
    fun safetyGuard_redactsSecretsChecksBenignDismissAndBlocksDestructive() {
        val sample = "key=sk-1234567890abcdefg password: mySecretPass otp: 482910 card 4111-1111-1111-1111"
        val redacted = SafetyGuard.redact(sample)
        assertFalse(redacted.contains("sk-1234567890abcdefg"))
        assertFalse(redacted.contains("mySecretPass"))
        assertFalse(redacted.contains("482910"))
        assertFalse(redacted.contains("4111-1111-1111-1111"))
        assertTrue(redacted.contains("[hidden]"))

        assertTrue(SafetyGuard.isBenignDismissLabel("Dismiss"))
        assertTrue(SafetyGuard.isBenignDismissLabel("بعداً"))
        for (blocked in listOf("Pay", "Delete", "Password", "Post", "Send", "پرداخت", "حذف", "رمز", "انتشار", "ارسال")) {
            assertFalse(SafetyGuard.isBenignDismissLabel(blocked))
            assertTrue(SafetyGuard.requiresConfirmation(blocked))
        }
    }

    @Test
    fun loopGuard_preventsRepeatingIdenticalScreenAndAction() {
        val guard = LoopGuard(maxRepeats = 2)
        val screen = """{"pkg":"com.example.cam","nodes":[{"text":"Video"}]}"""
        val decision = AgentDecision(say = "Tapping Video", action = "tap", label = "Video", x = 300, y = 900)
        assertFalse(guard.recordAndCheckStuck(screen, decision))
        assertTrue(guard.recordAndCheckStuck(screen, decision))
    }

    @Test
    fun memoryStore_supportsCrudAndRedaction() {
        val store = MemoryStore.inMemory()
        val added = store.add("Remember my key sk-1234567890abcdefg")
        assertNotNull(added)
        val id = added!!.id
        assertFalse(added.text.contains("sk-1234567890abcdefg"))
        assertTrue(store.update(id, "Prefer silent mode"))
        assertTrue(store.delete(id))
    }

    @Test
    fun voiceBargeIn_detectsEnglishAndPersianStopPhrases() {
        assertTrue(LiveVoiceEngine.isBargeInPhrase("stop"))
        assertTrue(LiveVoiceEngine.isBargeInPhrase("بایست"))
        assertTrue(LiveVoiceEngine.isBargeInPhrase("صبر کن"))
        assertFalse(LiveVoiceEngine.isBargeInPhrase("open camera"))
    }
}
