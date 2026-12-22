package com.sajjad.skypilot.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.sajjad.skypilot.ui.FloatingHudController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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

class LoopGuard(private val maxRepeats: Int = 2) {
    private val seen = mutableMapOf<String, Int>()

    fun recordAndCheckStuck(screenJson: String, decision: AgentDecision): Boolean {
        val screenHash = screenJson.hashCode()
        val actionSig = "${decision.action}|${decision.label}|${decision.app}|${decision.direction}|${decision.shape}|${decision.x},${decision.y}|${decision.text}"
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
    private val sfxEngine: SfxEngine,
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
        sfxEngine.isMuted = enabled
    }

    fun stop(reason: String = "Stopped") {
        activeJob?.cancel()
        activeJob = null
        _isRunning.value = false
        _statusLine.value = reason
        resetSpecialistsIdle()
        hudController.clearHighlight()
        hudController.showPill(reason, "", false, activeAgentCount())
    }

    fun runGoal(rawGoal: String) {
        val goal = rawGoal.trim()
        if (goal.isEmpty()) return

        activeJob?.cancel()
        loopGuard.reset()
        _steps.value = emptyList()
        _isRunning.value = true
        _statusLine.value = "Starting: $goal"
        sfxEngine.playWake()
        hudController.clearHighlight()
        hudController.showPill(goal, "0/$MAX_STEPS", true, 1)

        activeJob = scope.launch {
            val history = mutableListOf<String>()
            var blockerAttempts = 0
            try {
                for (step in 1..MAX_STEPS) {
                    val service = ScreenAgentService.instance

                    // Parallel multi-agent context gathering: Screen Pilot + Memory + Chat (Notifications/Emails)
                    setMultipleSpecialistsWorking(setOf("screen", "memory", "chat"))
                    hudController.showPill("Gathering screen + context...", "$step/$MAX_STEPS", true, activeAgentCount())

                    val (screenJson, screenshotBase64, memoryCtx, notifCtx) = coroutineScope {
                        val screenDeferred = async(Dispatchers.Main) {
                            service?.captureScreenJson()
                                ?: "{\"pkg\":\"\",\"app\":\"\",\"width\":0,\"height\":0,\"nodes\":[],\"note\":\"accessibility_disconnected\"}"
                        }
                        val memoryDeferred = async(Dispatchers.Default) {
                            memoryStore.formatForPrompt()
                        }
                        val notifDeferred = async(Dispatchers.Default) {
                            NotificationBuffer.formatForPrompt(limit = 6)
                        }
                        val json = screenDeferred.await()
                        val shot = if (service != null) {
                            service.captureScreenBase64IfSparse(json, goal)
                        } else {
                            null
                        }
                        GatheredContext(json, shot, memoryDeferred.await(), notifDeferred.await())
                    }

                    val visionTag = if (screenshotBase64 != null) " + Vision" else ""
                    hudController.showPill("Thinking$visionTag...", "$step/$MAX_STEPS", true, activeAgentCount())

                    // Hedged Race with automatic vision model preference + key/model failover
                    val callResult = agentClient.decideWithHedgedRace(
                        goal = goal,
                        screenJson = screenJson,
                        history = history,
                        memoryContext = memoryCtx,
                        notificationContext = notifCtx,
                        screenshotBase64 = screenshotBase64
                    )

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
                        sfxEngine.playError()
                        onSpeak("Please confirm before I perform that sensitive action.")
                        hudController.showPill("Confirm action", "$step/$MAX_STEPS", false, 0)
                        hudController.showSpotlightAnswer(goal, "Safety check paused before '${decision.action}'. Please confirm manually.")
                        break
                    }

                    if (decision.action !in setOf("done", "ask", "highlight", "coach_cue") &&
                        loopGuard.recordAndCheckStuck(screenJson, decision)
                    ) {
                        if (service != null && blockerAttempts < BLOCKER_BACKOFF_MS.size) {
                            val dismissed = service.dismissBenignBlocker { x, y -> hudController.animateTap(x, y) }
                            if (dismissed != null) {
                                val waitMs = BLOCKER_BACKOFF_MS[blockerAttempts]
                                blockerAttempts++
                                history.add("Step $step self-heal: dismissed benign popup '$dismissed'")
                                delay(waitMs)
                                continue
                            }
                        }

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
                        sfxEngine.playError()
                        hudController.showPill("Stopped (no progress)", "$step/$MAX_STEPS", false, 0)
                        break
                    }

                    val labelSummary = formatStepTitle(decision)
                    val modelInfo = if (screenshotBase64 != null) " [vision: ${callResult.modelUsed.substringAfterLast('/')}]" else ""
                    appendStep(
                        StepLog(
                            stepNumber = step,
                            title = labelSummary + modelInfo,
                            detail = decision.say,
                            action = decision.action,
                            agent = decision.agent,
                            latencyMs = latency
                        )
                    )
                    history.add("Step $step: $labelSummary -> ${decision.say}")
                    _statusLine.value = decision.say
                    hudController.showPill(labelSummary, "$step/$MAX_STEPS", true, activeAgentCount())

                    if (decision.action == "done" || decision.action == "ask") {
                        if (decision.action == "done") sfxEngine.playDone() else sfxEngine.playTick()
                        if (!_silentMode.value) onSpeak(decision.say)
                        hudController.showPill(decision.say, "$step/$MAX_STEPS", false, 0)
                        hudController.showSpotlightAnswer(goal, decision.say)
                        break
                    }

                    sfxEngine.playTick()
                    if (!_silentMode.value && step == 1 && decision.say.isNotBlank()) {
                        onSpeak(decision.say)
                    }

                    val executed = executeAction(decision, step)
                    if (!executed && decision.action != "wait") {
                        history.add("Step $step note: action '${decision.action}' reported false")
                        if (service != null && blockerAttempts < BLOCKER_BACKOFF_MS.size) {
                            val dismissed = service.dismissBenignBlocker { x, y -> hudController.animateTap(x, y) }
                            if (dismissed != null) {
                                delay(BLOCKER_BACKOFF_MS[blockerAttempts])
                                blockerAttempts++
                            }
                        }
                    }

                    delay(SETTLE_DELAY_MS)
                }
            } catch (e: Exception) {
                val msg = e.message?.take(140) ?: "Agent error"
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
                sfxEngine.playError()
                hudController.showPill(msg, "", false, 0)
            } finally {
                _isRunning.value = false
                resetSpecialistsIdle()
            }
        }
    }

    private data class GatheredContext(
        val screenJson: String,
        val screenshotBase64: String?,
        val memoryCtx: String,
        val notifCtx: String
    )

    private suspend fun executeAction(decision: AgentDecision, step: Int): Boolean {
        val service = ScreenAgentService.instance
        val onTapVisual: (Float, Float) -> Unit = { x, y -> hudController.animateTap(x, y) }
        val onSwipeVisual: (Float, Float, Float, Float) -> Unit = { x1, y1, x2, y2 ->
            hudController.animateSwipe(x1, y1, x2, y2)
        }

        return when (decision.action) {
            "open_app" -> launchAppFuzzy(decision.app)
            "open_url" -> openUrl(decision.text.ifBlank { decision.label })
            "tap" -> {
                if (service == null) return false
                if (decision.label.isNotBlank()) {
                    val tappedLabel = service.tapLabel(decision.label, onTapVisual)
                    if (tappedLabel) true else if (decision.x > 0 || decision.y > 0) {
                        service.tap(decision.x.toFloat(), decision.y.toFloat(), onTapVisual)
                    } else false
                } else {
                    service.tap(decision.x.toFloat(), decision.y.toFloat(), onTapVisual)
                }
            }
            "tap_label" -> service?.tapLabel(decision.label.ifBlank { decision.text }, onTapVisual) ?: false
            "long_press" -> service?.longPress(decision.x.toFloat(), decision.y.toFloat(), 650L, onTapVisual) ?: false
            "double_tap" -> service?.doubleTap(decision.x.toFloat(), decision.y.toFloat(), onTapVisual) ?: false
            "swipe" -> {
                if (service == null) return false
                if (decision.direction.isNotBlank()) {
                    service.swipe(decision.direction, onSwipeVisual)
                } else {
                    service.swipe(
                        decision.x.toFloat(),
                        decision.y.toFloat(),
                        decision.x2.toFloat(),
                        decision.y2.toFloat(),
                        280L,
                        onSwipeVisual
                    )
                }
            }
            "drag" -> service?.drag(
                decision.x.toFloat(),
                decision.y.toFloat(),
                decision.x2.toFloat(),
                decision.y2.toFloat(),
                650L,
                onSwipeVisual
            ) ?: false
            "type" -> service?.typeText(decision.text) ?: false
            "press_enter" -> service?.pressEnter() ?: false
            "back" -> service?.performGlobalBack() ?: false
            "home" -> service?.performGlobalHome() ?: false
            "recents" -> service?.performGlobalRecents() ?: false
            "draw_shape" -> {
                if (service == null) return false
                val (dcx, dcy) = service.screenCenter()
                val cx = if (decision.x > 0) decision.x.toFloat() else dcx
                val cy = if (decision.y > 0) decision.y.toFloat() else dcy
                val shapeName = decision.shape.ifBlank { decision.label.ifBlank { "circle" } }
                service.drawShape(shapeName, cx, cy, decision.radius.toFloat(), 750L, onTapVisual)
            }
            "take_photo" -> service?.takePhoto(onTapVisual) ?: false
            "switch_camera" -> service?.switchCamera(onTapVisual) ?: false
            "termux_exec" -> runInTermux(decision.text.ifBlank { decision.label })
            "highlight" -> {
                val box = resolveCueBox(service, decision)
                hudController.showHighlightRing(box, decision.label.ifBlank { decision.say })
                true
            }
            "coach_cue" -> {
                val box = resolveCueBox(service, decision)
                hudController.showCoachingCue(step, MAX_STEPS, decision.label.ifBlank { decision.say }, box)
                true
            }
            "wait" -> {
                delay(700L)
                true
            }
            else -> false
        }
    }

    private fun resolveCueBox(service: ScreenAgentService?, decision: AgentDecision): RectF {
        if (service != null && decision.label.isNotBlank()) {
            val found = service.findNodeBoundsByLabel(decision.label)
            if (found != null) return found
        }
        val cx = if (decision.x > 0) decision.x.toFloat() else 540f
        val cy = if (decision.y > 0) decision.y.toFloat() else 960f
        val r = 72f
        return RectF(cx - r, cy - r, cx + r, cy + r)
    }

    private suspend fun runInTermux(command: String): Boolean {
        val cleanCmd = command.trim()
        if (cleanCmd.isEmpty()) return false
        val launched = launchAppFuzzy("com.termux")
        if (!launched) return false
        delay(950L)
        val service = ScreenAgentService.instance ?: return false
        val typed = service.typeText(cleanCmd)
        delay(180L)
        val entered = service.pressEnter()
        return typed || entered
    }

    private fun openUrl(rawUrl: String): Boolean {
        val url = rawUrl.trim()
        if (url.isEmpty()) return false
        val normalized = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun launchAppFuzzy(requestedApp: String): Boolean {
        val query = requestedApp.trim().lowercase()
        if (query.isEmpty()) return false

        if (query == "camera" || query == "دوربین") {
            val camIntent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(camIntent)
                return true
            } catch (_: Exception) {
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
                pkg == query -> 110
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
        "open_url" -> "Open URL"
        "tap" -> if (d.label.isNotBlank()) "Tap \"${d.label}\"" else "Tap (${d.x}, ${d.y})"
        "tap_label" -> "Tap \"${d.label.ifBlank { d.text }}\""
        "long_press" -> "Long Press (${d.x}, ${d.y})"
        "double_tap" -> "Double Tap (${d.x}, ${d.y})"
        "swipe" -> if (d.direction.isNotBlank()) "Swipe ${d.direction}" else "Swipe"
        "drag" -> "Drag"
        "type" -> "Type \"${d.text.take(28)}\""
        "press_enter" -> "Press Enter"
        "back" -> "Back"
        "home" -> "Home"
        "recents" -> "Recents"
        "draw_shape" -> "Draw ${d.shape.ifBlank { "shape" }}"
        "take_photo" -> "Take Photo"
        "switch_camera" -> "Switch Camera"
        "termux_exec" -> "Termux: ${d.text.take(24)}"
        "highlight" -> "Highlight \"${d.label.take(20)}\""
        "coach_cue" -> "Cue: ${d.label.take(20)}"
        "wait" -> "Wait"
        "done" -> "Done"
        "ask" -> "Question"
        else -> d.action
    }

    private fun appendStep(step: StepLog) {
        _steps.value = _steps.value + step
    }

    private fun activeAgentCount(): Int {
        return _specialists.value.count { it.status == "WORKING" }.coerceAtLeast(if (_isRunning.value) 1 else 0)
    }

    private fun setMultipleSpecialistsWorking(activeIds: Set<String>) {
        _specialists.value = _specialists.value.map {
            if (it.id in activeIds) it.copy(status = "WORKING") else it.copy(status = "IDLE")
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

    companion object {
        const val MAX_STEPS = 10
        const val SETTLE_DELAY_MS = 650L
        val BLOCKER_BACKOFF_MS = listOf(250L, 600L, 1100L)

        private fun defaultSpecialists() = listOf(
            SpecialistStatus(id = "screen", name = "Screen Pilot"),
            SpecialistStatus(id = "chat", name = "Chat"),
            SpecialistStatus(id = "code", name = "Code / Termux"),
            SpecialistStatus(id = "memory", name = "Memory")
        )
    }
}
