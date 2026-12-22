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
import com.sajjad.skypilot.core.AppMatcher
import com.sajjad.skypilot.core.LaunchableAppCandidate
import com.sajjad.skypilot.core.SafetyGuard
import com.sajjad.skypilot.core.WakeEventType
import com.sajjad.skypilot.core.WakeWordMatcher
import com.sajjad.skypilot.core.ScreenAgentService
import com.sajjad.skypilot.core.SfxEngine
import com.sajjad.skypilot.core.WakeOnLan
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        pool.addKey("Backup", ApiProvider.GROQ, "gsk_backup_123456789012345")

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

    @Test
    fun discoverFreeModels_excludesLyriaMusicAudioImageVideoAndNonTextOutputs() {
        val openRouterJson = """
            {
              "data": [
                {
                  "id": "google/lyria-3-pro-preview:free",
                  "name": "Lyria 3 Pro",
                  "description": "Music generation model",
                  "pricing": {"prompt": "0", "completion": "0"},
                  "architecture": {"modality": "text->audio", "output_modalities": ["audio"]}
                },
                {
                  "id": "nvidia/nemotron-3.5-super-vl:free",
                  "name": "Nemotron VL Free",
                  "pricing": {"prompt": "0", "completion": "0"},
                  "architecture": {"modality": "text+image->text", "output_modalities": ["text"]}
                },
                {
                  "id": "google/gemma-4-26b-a4b-it:free",
                  "name": "Gemma 4 26B IT Free",
                  "pricing": {"prompt": "0", "completion": "0"},
                  "architecture": {"modality": "text+image->text", "output_modalities": ["text"]}
                },
                {
                  "id": "stability/sdxl-turbo:free",
                  "name": "SDXL Turbo",
                  "pricing": {"prompt": "0", "completion": "0"},
                  "architecture": {"modality": "text->image", "output_modalities": ["image"]}
                },
                {
                  "id": "openai/whisper-large:free",
                  "name": "Whisper Large",
                  "pricing": {"prompt": "0", "completion": "0"},
                  "architecture": {"modality": "audio->text", "output_modalities": ["text"]}
                }
              ]
            }
        """.trimIndent()

        val models = AgentClient.parseOpenRouterFreeModels(openRouterJson)
        assertFalse(models.any { it.id.contains("lyria") })
        assertFalse(models.any { it.id.contains("sdxl") })
        assertFalse(models.any { it.id.contains("whisper") })
        assertEquals("google/gemma-4-26b-a4b-it:free", models.first().id)
        assertTrue(models.first().supportsVision)
    }

    @Test
    fun extractOpenAiMessageText_handlesReasoningOnlyResponses() {
        val body = """
            {
              "choices": [
                {
                  "message": {
                    "content": "",
                    "reasoning": "Thinking... {\"say\":\"Hello\",\"action\":\"done\",\"agent\":\"chat\"}"
                  }
                }
              ]
            }
        """.trimIndent()
        val extracted = AgentClient.extractOpenAiMessageText(body)
        val parsed = AgentClient.parseDecision(extracted)
        assertEquals("done", parsed.action)
        assertEquals("Hello", parsed.say)
    }

    @Test
    fun formatHttpError_preservesFullMessageWithoutPrematureTruncation() {
        val longMsg = "Provider returned error: free tier model requires opt-in in OpenRouter privacy settings and does not support image_url payload"
        val body = "{\"error\":{\"message\":\"$longMsg\"}}"
        val formatted = AgentClient.formatHttpError(404, body)
        assertTrue(formatted.startsWith("HTTP 404: "))
        assertTrue(formatted.contains("image_url payload"))
    }

    @Test
    fun parseDecision_neverSurfacesJsonNullOrLiteralNullString() {
        val jsonWithNullSay = """{"say":null,"action":"open_app","app_name":"Camera","agent":"screen"}"""
        val d1 = AgentClient.parseDecision(jsonWithNullSay)
        assertEquals("open_app", d1.action)
        assertEquals("Camera", d1.app)
        assertFalse(d1.say.equals("null", ignoreCase = true))
        assertTrue(d1.say.isNotBlank())

        val jsonWithLiteralNull = """{"say":"null","tool":"ask","message":"Which app?"}"""
        val d2 = AgentClient.parseDecision(jsonWithLiteralNull)
        assertEquals("ask", d2.action)
        assertFalse(d2.say.equals("null", ignoreCase = true))
        assertTrue(d2.say.isNotBlank())

        val jsonWithEmptyAsk = """{"say":null,"action":"ask","agent":"chat"}"""
        val d3 = AgentClient.parseDecision(jsonWithEmptyAsk)
        assertEquals("ask", d3.action)
        assertFalse(d3.say.equals("null", ignoreCase = true))
        assertTrue(d3.say.isNotBlank())
    }

    @Test
    fun parseDecision_parsesBatchMultiActionSequence() {
        val raw = """
            {
              "say": "Opening camera and snapping a photo",
              "action": "batch",
              "agent": "screen",
              "steps": [
                {"action": "open_app", "app": "camera", "wait_ms": 800},
                {"action": "take_photo"}
              ]
            }
        """.trimIndent()
        val parsed = AgentClient.parseDecision(raw)
        assertEquals("batch", parsed.action)
        assertEquals(2, parsed.batch.size)
        assertEquals("open_app", parsed.batch[0].action)
        assertEquals("camera", parsed.batch[0].app)
        assertEquals(800L, parsed.batch[0].waitMs)
        assertEquals("take_photo", parsed.batch[1].action)
    }

    @Test
    fun parseDecision_keepsSingleActionAndScrollBackwardCompatible() {
        val scroll = AgentClient.parseDecision("""{"say":"Scrolling down","action":"scroll","direction":"up"}""")
        assertEquals("scroll", scroll.action)
        assertEquals("up", scroll.direction)
        assertTrue(scroll.batch.isEmpty())
    }

    @Test
    fun parseDecision_handlesSynonymKeysForToolAndApp() {
        val d = AgentClient.parseDecision("""{"tool":"open_app","target":"camera","message":"Opening camera"}""")
        assertEquals("open_app", d.action)
        assertEquals("camera", d.app)
        assertEquals("Opening camera", d.say)
    }

    @Test
    fun discoverFreeModels_ranksGemma4AboveNemotronAndGemma3() {
        val payload = """
            {
              "data": [
                {"id": "nvidia/nemotron-3.5-super-vl:free", "name": "Nemotron VL", "pricing": {"prompt":"0","completion":"0"}, "architecture": {"input_modalities":["text","image"],"output_modalities":["text"]}},
                {"id": "google/gemma-3-27b-it:free", "name": "Gemma 3 27B", "pricing": {"prompt":"0","completion":"0"}, "architecture": {"input_modalities":["text","image"],"output_modalities":["text"]}},
                {"id": "google/gemma-4-26b-a4b-it:free", "name": "Gemma 4 26B", "pricing": {"prompt":"0","completion":"0"}, "architecture": {"input_modalities":["text","image"],"output_modalities":["text"]}}
              ]
            }
        """.trimIndent()
        val ranked = AgentClient.parseOpenRouterFreeModels(payload)
        assertEquals(3, ranked.size)
        assertEquals("google/gemma-4-26b-a4b-it:free", ranked[0].id)
        assertTrue(ranked.indexOfFirst { it.id.contains("gemma-3") } < ranked.indexOfFirst { it.id.contains("nemotron") })
    }

    @Test
    fun appMatcher_fuzzyMatchesEnglishAndPersianAndPackages() {
        val apps = listOf(
            LaunchableAppCandidate(packageName = "com.instagram.android", label = "Instagram"),
            LaunchableAppCandidate(packageName = "org.telegram.messenger", label = "Telegram"),
            LaunchableAppCandidate(packageName = "com.termux", label = "Termux"),
            LaunchableAppCandidate(packageName = "com.android.camera2", label = "Camera")
        )
        assertEquals("org.telegram.messenger", AppMatcher.pickBestApp("tele", apps)?.packageName)
        assertEquals("com.termux", AppMatcher.pickBestApp("com.termux", apps)?.packageName)
        assertEquals("com.android.camera2", AppMatcher.pickBestApp("Camera", apps)?.packageName)
        assertNull(AppMatcher.pickBestApp("nonexistent_app_xyz", apps))
    }

    @Test
    fun wakeWordMatcher_detectsEnglishAndPersianWakeWords() {
        assertEquals(WakeEventType.WAKE, WakeWordMatcher.parse("Jarvis").type)
        assertEquals(WakeEventType.WAKE, WakeWordMatcher.parse("Hey Jarvis").type)
        assertEquals(WakeEventType.WAKE, WakeWordMatcher.parse("جارویس").type)
        assertEquals(WakeEventType.WAKE, WakeWordMatcher.parse("هی جارویس").type)
        assertEquals(WakeEventType.NONE, WakeWordMatcher.parse("hello world").type)
    }

    @Test
    fun wakeWordMatcher_extractsTrailingInlineCommands() {
        val en = WakeWordMatcher.parse("Hey Jarvis, open camera")
        assertEquals(WakeEventType.COMMAND, en.type)
        assertEquals("open camera", en.trailingCommand)

        val fa = WakeWordMatcher.parse("جارویس دوربین رو باز کن")
        assertEquals(WakeEventType.COMMAND, fa.type)
        assertEquals("دوربین رو باز کن", fa.trailingCommand)
    }

    @Test
    fun wakeWordMatcher_detectsCloseWordsBeforeWakeWords() {
        assertTrue(WakeWordMatcher.isCloseWord("Jarvis close"))
        assertTrue(WakeWordMatcher.isCloseWord("Jarvis stop"))
        assertTrue(WakeWordMatcher.isCloseWord("جارویس ببند"))
        assertTrue(WakeWordMatcher.isCloseWord("خاموش شو"))
        assertFalse(WakeWordMatcher.isWakeWord("Jarvis close"))
    }

    @Test
    fun wakeWordMatcher_normalizesZwnjAndArabicForms() {
        val res = WakeWordMatcher.parse("جارويس‌ببند")
        assertEquals(WakeEventType.CLOSE, res.type)
    }

    @Test
    fun safetyGuard_blocksPersianSensitiveActionsAndAllowsBenign() {
        val payDecision = AgentDecision(say = "Paying", action = "tap_label", label = "پرداخت")
        assertTrue(SafetyGuard.requiresConfirmationForDecision("بخر", payDecision))

        val benign = AgentDecision(say = "Opening", action = "open_app", app = "camera")
        assertFalse(SafetyGuard.requiresConfirmationForDecision("دوربین رو باز کن", benign))
    }
}
