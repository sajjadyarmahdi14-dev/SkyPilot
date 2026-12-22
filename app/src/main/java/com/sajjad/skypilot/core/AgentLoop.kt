package com.sajjad.skypilot.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.provider.MediaStore
import com.sajjad.skypilot.ui.FloatingHudController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class StepLog(
    val stepNumber: Int,
    val title: String,
    val detail: String,
    val action: String,
    val agent: String,
    val latencyMs: Long = 0L,
    val timestampMs: Long = System.currentTimeMillis()
)

data class SpecialistStatus(
    val id: String,
    val name: String,
    val status: String = "IDLE",
    val lastLatencyMs: Long = 0L,
    val stepCount: Int = 0
)

/**
 * Pure-JVM loop guard so AgentLoop never repeats the same (screenHash, actionSignature)
 * twice without progress.
 */
class LoopGuard(private val maxRepeats: Int = 2) {
    private val seen = mutableMapOf<String, Int>()

    fun recordAndCheckStuck(screenJson: String, decision: AgentDecision): Boolean {
        val screenHash = screenJson.hashCode()
        val actionSig = "${decision.action}|${decision.label}|${decision.app}|${decision.direction}|${decision.x},${decision.y}|${decision.text}"
        val key = "$screenHash::$actionSig"
        val count = (seen[key] ?: 0) + 1
        seen[key] = count
        return count >= maxRepeats
    }

    fun reset() {
        seen.clear()
    }
}

class AgentLoop(
    private val context: Context,
    private val keyPool: ApiKeyPool,
    private val agentClient: AgentClient,
    private val memoryStore: MemoryStore,
    private val hudController: FloatingHudController,
    private val onSpeak: (String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeJob: Job? = null
    private val loopGuard = LoopGuard(maxRepeats = 2)

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _silentMode = MutableStateFlow(false)
    val silentMode: StateFlow<Boolean> = _silentMode.asStateFlow()

    private val _steps = MutableStateFlow<List<StepLog>>(emptyList())
    val steps: StateFlow<List<StepLog>> = _steps.asStateFlow()

    private val _statusLine = MutableStateFlow("Ready")
    val statusLine: StateFlow<String> = _statusLine.asStateFlow()

    private val _specialists = MutableStateFlow(defaultSpecialists())
    val specialists: StateFlow<List<SpecialistStatus>> = _specialists.asStateFlow()

    fun setSilentMode(enabled: Boolean) {
        _silentMode.value = enabled
    }

    fun stop(reason: String = "Stopped") {
        activeJob?.cancel()
        activeJob = null
        _isRunning.value = false
        _statusLine.value = reason
        resetSpecialistsIdle()
        hudController.showPill(reason, "", false)
    }

    fun runGoal(rawGoal: String) {
        val goal = rawGoal.trim()
        if (goal.isEmpty()) return

        activeJob?.cancel()
        loopGuard.reset()
        _steps.value = emptyList()
        _isRunning.value = true
        _statusLine.value = "Starting: $goal"
        hudController.showPill(goal, "0/$MAX_STEPS", true)

        activeJob = scope.launch {
            val history = mutableListOf<String>()
            try {
                for (step in 1..MAX_STEPS) {
                    val screenJson = ScreenAgentService.instance?.captureScreenJson()
                        ?: "{\"pkg\":\"\",\"app\":\"\",\"width\":0,\"height\":0,\"nodes\":[],\"note\":\"accessibility_disconnected\"}"

                    setSpecialistWorking("screen", 0L)
                    hudController.showPill("Reading screen...", "$step/$MAX_STEPS", true)

                    val callResult = withContext(Dispatchers.IO) {
                        agentClient.decide(
                            goal = goal,
                            screenJson = screenJson,
                            history = history,
                            memoryContext = memoryStore.formatForPrompt(),
                            notificationContext = NotificationBuffer.formatForPrompt()
                        )
                    }

                    val decision = callResult.decision
                    val latency = callResult.latencyMs
                    incrementSpecialist(decision.agent, latency)

                    if (SafetyGuard.requiresConfirmationForDecision(goal, decision)) {
                        appendStep(
                            StepLog(
                                stepNumber = step,
                                title = "Confirmation needed",
                                detail = "Blocked risky action (${decision.action}). Confirm manually.",
                                action = "ask",
                                agent = decision.agent,
                                latencyMs = latency
                            )
                        )
                        _statusLine.value = "Confirmation required before continuing."
                        playChime(done = false)
                        onSpeak("Please confirm before I perform that sensitive action.")
                        hudController.showPill("Confirm action", "$step/$MAX_STEPS", false)
                        break
                    }

                    if (decision.action != "done" && decision.action != "ask" &&
                        loopGuard.recordAndCheckStuck(screenJson, decision)
                    ) {
                        appendStep(
                            StepLog(
                                stepNumber = step,
                                title = "Loop prevented",
                                detail = "Screen did not change after repeating ${decision.action}.",
                                action = "ask",
                                agent = decision.agent,
                                latencyMs = latency
                            )
                        )
                        _statusLine.value = "Stopped to avoid repeating the same step."
                        playChime(done = false)
                        hudController.showPill("Stopped (no progress)", "$step/$MAX_STEPS", false)
                        break
                    }

                    val labelSummary = formatStepTitle(decision)
                    appendStep(
                        StepLog(
                            stepNumber = step,
                            title = labelSummary,
                            detail = decision.say,
                            action = decision.action,
                            agent = decision.agent,
                            latencyMs = latency
                        )
                    )
                    history.add("Step $step: $labelSummary -> ${decision.say}")
                    _statusLine.value = decision.say
                    hudController.showPill(labelSummary, "$step/$MAX_STEPS", true)

                    if (decision.action == "done" || decision.action == "ask") {
                        playChime(done = decision.action == "done")
                        onSpeak(decision.say)
                        hudController.showPill(decision.say, "$step/$MAX_STEPS", false)
                        break
                    }

                    if (_silentMode.value) {
                        playTick()
                    } else if (step == 1 && decision.say.isNotBlank()) {
                        onSpeak(decision.say)
                    }

                    val executed = executeAction(decision)
                    if (!executed && decision.action != "wait") {
                        history.add("Step $step note: action '${decision.action}' reported false")
                    }

                    delay(SETTLE_DELAY_MS)
                }
            } catch (e: Exception) {
                val msg = e.message?.take(120) ?: "Agent error"
                appendStep(
                    StepLog(
                        stepNumber = _steps.value.size + 1,
                        title = "Error",
                        detail = msg,
                        action = "ask",
                        agent = "screen"
                    )
                )
                _statusLine.value = msg
                playChime(done = false)
                hudController.showPill(msg, "", false)
            } finally {
                _isRunning.value = false
                resetSpecialistsIdle()
            }
        }
    }

    private suspend fun executeAction(decision: AgentDecision): Boolean {
        val service = ScreenAgentService.instance
        return when (decision.action) {
            "open_app" -> launchAppFuzzy(decision.app)
            "tap" -> {
                if (service == null) return false
                val onVisual: (Float, Float) -> Unit = { x, y -> hudController.animateTap(x, y) }
                if (decision.label.isNotBlank()) {
                    val tappedLabel = service.tapLabel(decision.label, onVisual)
                    if (tappedLabel) true else if (decision.x > 0 || decision.y > 0) {
                        service.tap(decision.x.toFloat(), decision.y.toFloat(), onVisual)
                    } else false
                } else {
                    service.tap(decision.x.toFloat(), decision.y.toFloat(), onVisual)
                }
            }
            "swipe" -> {
                if (service == null) return false
                val onVisual: (Float, Float, Float, Float) -> Unit = { x1, y1, x2, y2 ->
                    hudController.animateSwipe(x1, y1, x2, y2)
                }
                if (decision.direction.isNotBlank()) {
                    service.swipe(decision.direction, onVisual)
                } else {
                    service.swipe(
                        decision.x.toFloat(),
                        decision.y.toFloat(),
                        decision.x2.toFloat(),
                        decision.y2.toFloat(),
                        280L,
                        onVisual
                    )
                }
            }
            "type" -> service?.typeText(decision.text) ?: false
            "enter" -> service?.pressEnter() ?: false
            "back" -> service?.performGlobalBack() ?: false
            "home" -> service?.performGlobalHome() ?: false
            "wait" -> {
                delay(700L)
                true
            }
            else -> false
        }
    }

    private fun launchAppFuzzy(requestedApp: String): Boolean {
        val query = requestedApp.trim().lowercase()
        if (query.isEmpty()) return false

        // Direct camera intent shortcut for reliable launch across OEMs
        if (query == "camera" || query == "دوربین") {
            val camIntent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(camIntent)
                return true
            } catch (_: Exception) {
                // Fall through to PackageManager scan.
            }
        }

        val pm = context.packageManager
        val apps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
        }

        val bestMatch = apps.mapNotNull { info ->
            val launchIntent = pm.getLaunchIntentForPackage(info.packageName) ?: return@mapNotNull null
            val label = pm.getApplicationLabel(info).toString().lowercase()
            val pkg = info.packageName.lowercase()
            val score = when {
                label == query -> 100
                label.startsWith(query) -> 80
                label.contains(query) -> 60
                pkg.contains(query) -> 40
                else -> 0
            }
            if (score > 0) Triple(score, info.packageName, launchIntent) else null
        }.maxByOrNull { it.first } ?: return false

        return try {
            bestMatch.third.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(bestMatch.third)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun formatStepTitle(d: AgentDecision): String = when (d.action) {
        "open_app" -> "Open ${d.app.ifBlank { "app" }}"
        "tap" -> if (d.label.isNotBlank()) "Tap \"${d.label}\"" else "Tap (${d.x}, ${d.y})"
        "swipe" -> if (d.direction.isNotBlank()) "Swipe ${d.direction}" else "Swipe"
        "type" -> "Type \"${d.text.take(28)}\""
        "enter" -> "Press Enter"
        "back" -> "Back"
        "home" -> "Home"
        "wait" -> "Wait"
        "done" -> "Done"
        "ask" -> "Question"
        else -> d.action
    }

    private fun appendStep(step: StepLog) {
        _steps.value = _steps.value + step
    }

    private fun setSpecialistWorking(agentId: String, latencyMs: Long) {
        _specialists.value = _specialists.value.map {
            if (it.id == agentId) it.copy(status = "WORKING", lastLatencyMs = if (latencyMs > 0) latencyMs else it.lastLatencyMs)
            else it.copy(status = "IDLE")
        }
    }

    private fun incrementSpecialist(agentId: String, latencyMs: Long) {
        _specialists.value = _specialists.value.map {
            if (it.id == agentId) it.copy(status = "WORKING", lastLatencyMs = latencyMs, stepCount = it.stepCount + 1)
            else it.copy(status = "IDLE")
        }
    }

    private fun resetSpecialistsIdle() {
        _specialists.value = _specialists.value.map { it.copy(status = "IDLE") }
    }

    private fun playTick() {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 45)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 55)
            tone.release()
        } catch (_: Exception) {
        }
    }

    private fun playChime(done: Boolean) {
        try {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60)
            tone.startTone(
                if (done) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_NACK,
                110
            )
            tone.release()
        } catch (_: Exception) {
        }
    }

    companion object {
        const val MAX_STEPS = 10
        const val SETTLE_DELAY_MS = 650L

        private fun defaultSpecialists() = listOf(
            SpecialistStatus(id = "screen", name = "Screen Pilot"),
            SpecialistStatus(id = "chat", name = "Chat"),
            SpecialistStatus(id = "code", name = "Code / Termux"),
            SpecialistStatus(id = "memory", name = "Memory")
        )
    }
}
