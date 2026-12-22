package com.sajjad.skypilot.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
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

enum class OrbState {
    IDLE,
    LISTENING,
    THINKING,
    ACTING,
    DONE,
    ERROR
}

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
    val stepCount: Int = 0,
    val lastActivity: String = ""
)

class LoopGuard(private val maxRepeats: Int = 2) {
    private val seen = mutableMapOf<String, Int>()

    fun recordAndCheckStuck(screenJson: String, decision: AgentDecision): Boolean {
        val screenHash = screenJson.hashCode()
        val actionSig =
            "${decision.action}|${decision.label}|${decision.app}|${decision.direction}|${decision.shape}|${decision.x},${decision.y}|${decision.text}"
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
    private val conversationHistory = ArrayDeque<String>()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _orbState = MutableStateFlow(OrbState.IDLE)
    val orbState: StateFlow<OrbState> = _orbState.asStateFlow()

    private val _silentMode = MutableStateFlow(false)
    val silentMode: StateFlow<Boolean> = _silentMode.asStateFlow()

    private val _steps = MutableStateFlow<List<StepLog>>(emptyList())
    val steps: StateFlow<List<StepLog>> = _steps.asStateFlow()

    private val _statusLine = MutableStateFlow("Ready")
    val statusLine: StateFlow<String> = _statusLine.asStateFlow()

    private val _lastError = MutableStateFlow("")
    val lastError: StateFlow<String> = _lastError.asStateFlow()

    private val _specialists = MutableStateFlow(defaultSpecialists())
    val specialists: StateFlow<List<SpecialistStatus>> = _specialists.asStateFlow()

    fun setSilentMode(enabled: Boolean) {
        _silentMode.value = enabled
        sfxEngine.isMuted = enabled
    }

    fun setOrbState(state: OrbState) {
        if (!_isRunning.value || state == OrbState.LISTENING || state == OrbState.IDLE) {
            _orbState.value = state
        }
    }

    fun clearConversation() {
        conversationHistory.clear()
        _steps.value = emptyList()
        _lastError.value = ""
        _statusLine.value = "Ready"
        _orbState.value = OrbState.IDLE
    }

    fun stop(reason: String = "Stopped") {
        activeJob?.cancel()
        activeJob = null
        _isRunning.value = false
        _orbState.value = OrbState.IDLE
        _statusLine.value = reason
        resetSpecialistsIdle()
        hudController.clearHighlight()
        hudController.showPill(reason, "", false, 0, autoDismissMs = 2000L)
    }

    fun runGoal(rawGoal: String) {
        val goal = rawGoal.trim()
        if (goal.isEmpty()) return

        activeJob?.cancel()
        loopGuard.reset()
        _steps.value = emptyList()
        _lastError.value = ""
        _isRunning.value = true
        _orbState.value = OrbState.THINKING
        _statusLine.value = "Working on: $goal"
        sfxEngine.playWake()
        hudController.clearHighlight()
        hudController.showPill(goal, "LIVE", true, 1)

        activeJob = scope.launch {
            appendConversation("User: $goal")
            val history = conversationHistory.toList().toMutableList()
            var blockerAttempts = 0
            try {
                for (step in 1..MAX_AUTO_UI_ACTIONS) {
                    val service = ScreenAgentService.instance
                    _orbState.value = OrbState.THINKING

                    // Real parallel 4-agent context gathering
                    setMultipleSpecialistsWorking(
                        mapOf(
                            "screen" to "Reading UI tree",
                            "vision" to "Checking pixel sparsity",
                            "memory" to "Loading local memory",
                            "chat" to "Reading recent notifications"
                        )
                    )
                    hudController.showPill("Coordinating 4 agents...", "...", true, 4)

                    val gathered = coroutineScope {
                        val screenDeferred = async(Dispatchers.Main) {
                            val t0 = System.currentTimeMillis()
                            val json = service?.captureScreenJson()
                                ?: "{\"pkg\":\"\",\"app\":\"\",\"width\":0,\"height\":0,\"nodes\":[],\"note\":\"accessibility_disconnected\"}"
                            val ms = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                            val count = ScreenAgentService.countLabeledNodes(json)
                            updateSpecialist("screen", "WORKING", ms, "$count labeled nodes")
                            json
                        }
                        val memoryDeferred = async(Dispatchers.Default) {
                            val t0 = System.currentTimeMillis()
                            val mem = memoryStore.formatForPrompt()
                            val ms = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                            val summary = if (mem.isBlank()) "No saved facts" else "${mem.lines().size} memory lines"
                            updateSpecialist("memory", "WORKING", ms, summary)
                            mem
                        }
                        val notifDeferred = async(Dispatchers.Default) {
                            val t0 = System.currentTimeMillis()
                            val ntf = NotificationBuffer.formatForPrompt(limit = 6)
                            val ms = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                            val summary = if (ntf.isBlank()) "Inbox quiet" else "${ntf.lines().size} recent alerts"
                            updateSpecialist("chat", "WORKING", ms, summary)
                            ntf
                        }

                        val json = screenDeferred.await()
                        val visionDeferred = async(Dispatchers.Main) {
                            val t0 = System.currentTimeMillis()
                            val shot = service?.captureScreenBase64IfSparse(json, goal)
                            val ms = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                            val note = if (shot != null) "Attached 720p JPEG" else "Skipped (rich UI tree)"
                            updateSpecialist("vision", "WORKING", ms, note)
                            shot
                        }

                        GatheredContext(
                            screenJson = json,
                            screenshotBase64 = visionDeferred.await(),
                            memoryCtx = memoryDeferred.await(),
                            notifCtx = notifDeferred.await()
                        )
                    }

                    val visionTag = if (gathered.screenshotBase64 != null) " + Vision" else ""
                    hudController.showPill("Thinking$visionTag...", "...", true, activeAgentCount())

                    // Hedged Race across top 2 healthy keys/models with automatic failover
                    val callResult = agentClient.decideWithHedgedRace(
                        goal = goal,
                        screenJson = gathered.screenJson,
                        history = history,
                        memoryContext = gathered.memoryCtx,
                        notificationContext = gathered.notifCtx,
                        screenshotBase64 = gathered.screenshotBase64
                    )

                    val decision = callResult.decision
                    val latency = callResult.latencyMs
                    val modelShort = callResult.modelUsed.substringAfterLast('/')
                    val safeSay = sanitizeSay(decision.say)
                    val targetAgent = if (decision.agent in AGENT_IDS) decision.agent else "screen"
                    incrementSpecialist(targetAgent, latency, formatStepTitle(decision))

                    if (SafetyGuard.requiresConfirmationForDecision(goal, decision)) {
                        appendStep(
                            StepLog(
                                stepNumber = step,
                                title = "Confirmation needed",
                                detail = "Paused before sensitive action (${decision.action}). Confirm manually.",
                                action = "ask",
                                agent = targetAgent,
                                latencyMs = latency
                            )
                        )
                        _orbState.value = OrbState.ERROR
                        _statusLine.value = "Confirmation required before continuing."
                        sfxEngine.playError()
                        if (!_silentMode.value) onSpeak("Please confirm before I perform that sensitive action.")
                        hudController.showPill("Confirm action", "!", false, 0, autoDismissMs = 4500L)
                        hudController.showSpotlightAnswer(
                            goal,
                            "Safety check paused before '${decision.action}'. Please confirm manually.",
                            autoDismissMs = 6000L
                        )
                        break
                    }

                    if (decision.action !in setOf("done", "ask", "highlight", "coach_cue", "batch") &&
                        loopGuard.recordAndCheckStuck(gathered.screenJson, decision)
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
                                agent = targetAgent,
                                latencyMs = latency
                            )
                        )
                        _orbState.value = OrbState.ERROR
                        _statusLine.value = "Stopped to avoid repeating the same step."
                        sfxEngine.playError()
                        hudController.showPill("Stopped (no progress)", "!", false, 0, autoDismissMs = 3500L)
                        break
                    }

                    val labelSummary = formatStepTitle(decision)
                    val modelBadge = if (gathered.screenshotBase64 != null) " [vision: $modelShort]" else ""
                    val stepDetail = safeSay.ifBlank {
                        if (decision.action == "batch") "${decision.batch.size} batched actions ($modelShort)"
                        else "Executed ${decision.action} ($modelShort)"
                    }
                    appendStep(
                        StepLog(
                            stepNumber = step,
                            title = labelSummary + modelBadge,
                            detail = stepDetail,
                            action = decision.action,
                            agent = targetAgent,
                            latencyMs = latency
                        )
                    )
                    history.add("Step $step: $labelSummary -> $stepDetail")
                    _statusLine.value = stepDetail

                    if (decision.action == "done" || decision.action == "ask") {
                        val finalMsg = safeSay.ifBlank {
                            if (decision.action == "done") "Done." else "I didn't receive a clear answer. Please try again."
                        }
                        if (decision.action == "done") {
                            _orbState.value = OrbState.DONE
                            sfxEngine.playDone()
                        } else {
                            _orbState.value = OrbState.IDLE
                            sfxEngine.playTick()
                        }
                        if (!_silentMode.value) onSpeak(finalMsg)
                        val endBadge = if (decision.action == "done") "✓" else "?"
                        val endText = if (decision.action == "done") "Done · $finalMsg" else finalMsg
                        hudController.showPill(endText, endBadge, false, 0, autoDismissMs = 3000L)
                        appendConversation("Jarvis: $finalMsg")
                        hudController.showSpotlightAnswer(goal, finalMsg, autoDismissMs = 6000L)
                        break
                    }

                    _orbState.value = OrbState.ACTING
                    sfxEngine.playTick()
                    hudController.showPill(labelSummary, "RUN", true, activeAgentCount())
                    if (!_silentMode.value && step == 1 && safeSay.isNotBlank()) {
                        onSpeak(safeSay)
                    }

                    val executed = if (decision.action == "batch" && decision.batch.isNotEmpty()) {
                        executeBatch(goal, decision.batch, step, history)
                    } else {
                        executeAction(decision, step)
                    }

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
                val msg = e.message ?: "Agent error"
                _lastError.value = msg
                _orbState.value = OrbState.ERROR
                appendStep(
                    StepLog(
                        stepNumber = _steps.value.size + 1,
                        title = "Error",
                        detail = msg,
                        action = "ask",
                        agent = "screen"
                    )
                )
                _statusLine.value = "Error — view full details below"
                sfxEngine.playError()
                hudController.showPill("Error · Open Jarvis", "!", false, 0, autoDismissMs = 3500L)
            } finally {
                _isRunning.value = false
                resetSpecialistsIdle()
                if (_orbState.value == OrbState.THINKING || _orbState.value == OrbState.ACTING) {
                    _orbState.value = OrbState.DONE
                }
            }
        }
    }

    private suspend fun executeBatch(
        goal: String,
        subActions: List<AgentDecision>,
        step: Int,
        history: MutableList<String>
    ): Boolean {
        var allOk = true
        for ((idx, sub) in subActions.withIndex()) {
            if (SafetyGuard.requiresConfirmationForDecision(goal, sub)) {
                history.add("Batch paused before sensitive action '${sub.action}'")
                appendStep(
                    StepLog(
                        stepNumber = step,
                        title = "Batch paused (safety)",
                        detail = "Blocked sensitive action '${sub.action}' at sub-step ${idx + 1}.",
                        action = "ask",
                        agent = sub.agent
                    )
                )
                return false
            }
            val subTitle = formatStepTitle(sub)
            hudController.showPill(subTitle, "RUN", true, activeAgentCount())
            val ok = executeAction(sub, step)
            history.add("Batch ${idx + 1}/${subActions.size}: $subTitle -> ok=$ok")
            if (!ok && sub.action != "wait") {
                allOk = false
            }
            if (sub.waitMs > 0L) {
                delay(sub.waitMs.coerceIn(100L, 4000L))
            } else if (idx < subActions.lastIndex) {
                delay(320L)
            }
        }
        return allOk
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
            "open_app" -> launchAppFuzzy(decision.app.ifBlank { decision.label.ifBlank { decision.text } })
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
            "swipe", "scroll" -> {
                if (service == null) return false
                if (decision.direction.isNotBlank()) {
                    service.swipe(decision.direction, onSwipeVisual)
                } else if (decision.action == "scroll") {
                    service.swipe("up", onSwipeVisual)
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
                hudController.showHighlightRing(box, decision.label.ifBlank { sanitizeSay(decision.say) })
                true
            }
            "coach_cue" -> {
                val box = resolveCueBox(service, decision)
                hudController.showCoachingCue(0, 0, decision.label.ifBlank { sanitizeSay(decision.say) }, box)
                true
            }
            "wait" -> {
                delay(decision.waitMs.takeIf { it > 0L }?.coerceIn(100L, 4000L) ?: 700L)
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

        // Generic Android system intents (zero vendor hardcoding)
        val systemIntents = when {
            query in setOf("camera", "cam", "دوربین") -> listOf(
                Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
                Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            )
            query in setOf("settings", "تنظیمات") -> listOf(
                Intent(Settings.ACTION_SETTINGS)
            )
            query in setOf("dialer", "phone", "call", "تلفن", "شماره گیر") -> listOf(
                Intent(Intent.ACTION_DIAL)
            )
            query in setOf("gallery", "photos", "گالری", "عکسها", "عکس ها") -> listOf(
                Intent(Intent.ACTION_VIEW).apply { type = "image/*" }
            )
            else -> emptyList()
        }
        for (sysIntent in systemIntents) {
            try {
                sysIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(sysIntent)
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

        val candidates = apps.mapNotNull { info ->
            val launchIntent = pm.getLaunchIntentForPackage(info.packageName) ?: return@mapNotNull null
            val label = pm.getApplicationLabel(info).toString()
            LaunchableAppCandidate(label = label, packageName = info.packageName) to launchIntent
        }

        val best = AppMatcher.pickBestApp(query, candidates.map { it.first }) ?: return false
        val targetIntent = candidates.firstOrNull { it.first.packageName == best.packageName }?.second ?: return false

        return try {
            targetIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(targetIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun sanitizeSay(raw: String): String {
        val cleaned = raw.trim()
        return if (cleaned.equals("null", ignoreCase = true)) "" else cleaned
    }

    private fun formatStepTitle(d: AgentDecision): String = when (d.action) {
        "batch" -> "Batch (${d.batch.size} steps)"
        "open_app" -> "Open ${d.app.ifBlank { "app" }}"
        "open_url" -> "Open URL"
        "tap" -> if (d.label.isNotBlank()) "Tap \"${d.label}\"" else "Tap (${d.x}, ${d.y})"
        "tap_label" -> "Tap \"${d.label.ifBlank { d.text }}\""
        "long_press" -> "Long Press (${d.x}, ${d.y})"
        "double_tap" -> "Double Tap (${d.x}, ${d.y})"
        "swipe" -> if (d.direction.isNotBlank()) "Swipe ${d.direction}" else "Swipe"
        "scroll" -> "Scroll ${d.direction.ifBlank { "down" }}"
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

    private fun appendConversation(line: String) {
        conversationHistory.addLast(line.take(400))
        while (conversationHistory.size > MAX_CONVERSATION_MEMORY) {
            conversationHistory.removeFirst()
        }
    }

    private fun appendStep(step: StepLog) {
        _steps.value = _steps.value + step
    }

    private fun activeAgentCount(): Int {
        return _specialists.value.count { it.status == "WORKING" }.coerceAtLeast(if (_isRunning.value) 1 else 0)
    }

    private fun setMultipleSpecialistsWorking(activeActivities: Map<String, String>) {
        _specialists.value = _specialists.value.map {
            val activity = activeActivities[it.id]
            if (activity != null) it.copy(status = "WORKING", lastActivity = activity) else it.copy(status = "IDLE")
        }
    }

    private fun updateSpecialist(agentId: String, status: String, latencyMs: Long, activity: String) {
        _specialists.value = _specialists.value.map {
            if (it.id == agentId) {
                it.copy(status = status, lastLatencyMs = latencyMs, lastActivity = activity)
            } else {
                it
            }
        }
    }

    private fun incrementSpecialist(agentId: String, latencyMs: Long, activity: String) {
        _specialists.value = _specialists.value.map {
            if (it.id == agentId) {
                it.copy(
                    status = "WORKING",
                    lastLatencyMs = latencyMs,
                    stepCount = it.stepCount + 1,
                    lastActivity = activity
                )
            } else {
                it.copy(status = "IDLE")
            }
        }
    }

    private fun resetSpecialistsIdle() {
        _specialists.value = _specialists.value.map { it.copy(status = "IDLE") }
    }

    companion object {
        const val MAX_AUTO_UI_ACTIONS = 25
        const val MAX_CONVERSATION_MEMORY = 40
        const val SETTLE_DELAY_MS = 600L
        val BLOCKER_BACKOFF_MS = listOf(250L, 600L, 1100L)
        private val AGENT_IDS = setOf("screen", "vision", "memory", "chat")

        private fun defaultSpecialists() = listOf(
            SpecialistStatus(id = "screen", name = "Screen Pilot", lastActivity = "Waiting for screen tasks"),
            SpecialistStatus(id = "vision", name = "Vision & UI Analyst", lastActivity = "Sparse-UI pixel vision ready"),
            SpecialistStatus(id = "memory", name = "Memory & Context", lastActivity = "Local private memory ready"),
            SpecialistStatus(id = "chat", name = "Chat & Notifications", lastActivity = "Redacted buffer ready")
        )
    }
}
