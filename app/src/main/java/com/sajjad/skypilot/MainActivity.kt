package com.sajjad.skypilot

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.sajjad.skypilot.core.AgentClient
import com.sajjad.skypilot.core.AgentLoop
import com.sajjad.skypilot.core.ApiKeyEntry
import com.sajjad.skypilot.core.ApiKeyPool
import com.sajjad.skypilot.core.ApiProvider
import com.sajjad.skypilot.core.DiscoveredModel
import com.sajjad.skypilot.core.LiveVoiceEngine
import com.sajjad.skypilot.core.MemoryItem
import com.sajjad.skypilot.core.MemoryStore
import com.sajjad.skypilot.core.ScreenAgentService
import com.sajjad.skypilot.core.SfxEngine
import com.sajjad.skypilot.core.SkyPilotTileService
import com.sajjad.skypilot.core.SpecialistStatus
import com.sajjad.skypilot.core.StepLog
import com.sajjad.skypilot.core.WakeOnLan
import com.sajjad.skypilot.core.WolPcProfile
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.sajjad.skypilot.core.OrbState
import com.sajjad.skypilot.core.WakeWordService
import com.sajjad.skypilot.ui.ExpandableStepCard
import com.sajjad.skypilot.ui.FloatingHudController
import com.sajjad.skypilot.ui.LivingVoiceOrb
import com.sajjad.skypilot.ui.SelectableErrorCard
import com.sajjad.skypilot.ui.StarterChipsRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val BgSlate = Color(0xFF0A0F1A)
private val SurfaceSlate = Color(0xFF111827)
private val SurfaceElevated = Color(0xFF1A2333)
private val BorderSlate = Color(0xFF263348)
private val CyanAccent = Color(0xFF22D3EE)
private val CyanSoft = Color(0xFF0E7490)
private val TextPrimary = Color(0xFFF1F5F9)
private val TextMuted = Color(0xFF94A3B8)
private val GreenOk = Color(0xFF34D399)
private val AmberWarn = Color(0xFFFBBF24)
private val RedStop = Color(0xFFEF4444)

private val SkyPilotColorScheme = darkColorScheme(
    primary = CyanAccent,
    onPrimary = BgSlate,
    secondary = CyanSoft,
    background = BgSlate,
    surface = SurfaceSlate,
    onBackground = TextPrimary,
    onSurface = TextPrimary,
    outline = BorderSlate
)

class MainActivity : ComponentActivity() {

    private lateinit var keyPool: ApiKeyPool
    private lateinit var memoryStore: MemoryStore
    private lateinit var sfxEngine: SfxEngine
    private lateinit var hudController: FloatingHudController
    private lateinit var agentClient: AgentClient
    private lateinit var agentLoop: AgentLoop
    private lateinit var voiceEngine: LiveVoiceEngine

    private val micPermissionGranted = mutableStateOf(false)
    private val notifPermissionGranted = mutableStateOf(false)
    private val overlayGranted = mutableStateOf(false)
    private val accessibilityConnected = mutableStateOf(false)
    private val keysState = mutableStateOf<List<ApiKeyEntry>>(emptyList())
    private val memoryState = mutableStateOf<List<MemoryItem>>(emptyList())
    private val wolProfileState = mutableStateOf(WolPcProfile())
    private val discoveredModelsState = mutableStateOf<List<DiscoveredModel>>(emptyList())
    private val discoveryStatusState = mutableStateOf("")
    private val keyTestStatusMap = mutableStateOf<Map<String, String>>(emptyMap())
    private val floatingBubbleEnabled = mutableStateOf(true)

    private val requestMicLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        micPermissionGranted.value = granted
        if (granted) {
            voiceEngine.startListening()
        }
    }

    private val requestNotifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notifPermissionGranted.value = granted
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        keyPool = ApiKeyPool.fromContext(this)
        memoryStore = MemoryStore.fromContext(this)
        sfxEngine = SfxEngine(isMuted = false)
        hudController = FloatingHudController(
            context = this,
            onTapStop = {
                agentLoop.stop("Stopped by user")
                voiceEngine.stopListening()
                voiceEngine.stopSpeaking()
            },
            onTapSpeak = {
                toggleVoiceOrStop()
            },
            onFollowUp = { _ ->
                if (micPermissionGranted.value) {
                    agentLoop.setOrbState(OrbState.LISTENING)
                    voiceEngine.startListening()
                }
            },
            onSubmitCommand = { cmd ->
                agentLoop.runGoal(cmd)
            }
        )
        agentClient = AgentClient(keyPool)
        agentLoop = AgentLoop(
            context = this,
            keyPool = keyPool,
            agentClient = agentClient,
            memoryStore = memoryStore,
            hudController = hudController,
            sfxEngine = sfxEngine,
            onSpeak = { text -> voiceEngine.speak(text) }
        )
        voiceEngine = LiveVoiceEngine(
            context = this,
            onTranscriptReady = { transcript ->
                hudController.showPill(transcript, "RUN", true, 1)
                agentLoop.runGoal(transcript)
                WakeWordService.resumeAfterCommand(this@MainActivity)
            },
            onBargeIn = {
                agentLoop.stop("Stopped by voice")
            }
        )

        WakeWordService.listener = object : WakeWordService.WakeListener {
            override fun onWakeWord() {
                runOnUiThread {
                    sfxEngine.playWake()
                    hudController.setBubbleListening(true)
                    agentLoop.setOrbState(OrbState.LISTENING)
                    hudController.showPill("Listening...", "LIVE", true, 0)
                    if (micPermissionGranted.value) {
                        WakeWordService.pauseForActiveCommand(this@MainActivity)
                        voiceEngine.startListening()
                    }
                }
            }

            override fun onWakeWithCommand(command: String) {
                runOnUiThread {
                    sfxEngine.playWake()
                    hudController.setBubbleListening(false)
                    agentLoop.runGoal(command)
                }
            }

            override fun onCloseWord(phrase: String) {
                runOnUiThread {
                    sfxEngine.playTick()
                    voiceEngine.stopListening()
                    voiceEngine.stopSpeaking()
                    hudController.setBubbleListening(false)
                    hudController.hideSpotlight()
                    hudController.hideCommandBar()
                    hudController.hidePill()
                    agentLoop.stop("Closed")
                }
            }
        }

        refreshState()
        handleWakeIntent(intent)

        setContent {
            MaterialTheme(colorScheme = SkyPilotColorScheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = BgSlate
                ) {
                    SkyPilotApp()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleWakeIntent(intent)
    }

    private fun handleWakeIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(SkyPilotTileService.EXTRA_START_VOICE, false) == true) {
            intent.removeExtra(SkyPilotTileService.EXTRA_START_VOICE)
            window?.decorView?.postDelayed({ toggleVoiceOrStop() }, 200L)
        }
    }

    override fun onResume() {
        super.onResume()
        hudController.setAppInForeground(true)
        refreshState()
    }

    override fun onPause() {
        super.onPause()
        hudController.setAppInForeground(false)
    }

    override fun onDestroy() {
        super.onDestroy()
        agentLoop.stop()
        voiceEngine.release()
        if (WakeWordService.listener != null) WakeWordService.listener = null
        hudController.release()
    }

    private fun refreshState() {
        micPermissionGranted.value = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        notifPermissionGranted.value = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        overlayGranted.value = Settings.canDrawOverlays(this)
        if (overlayGranted.value && floatingBubbleEnabled.value) {
            hudController.showFloatingBubble()
        } else {
            hudController.hideFloatingBubble()
        }
        accessibilityConnected.value = ScreenAgentService.isConnected()
        keysState.value = keyPool.listKeys()
        memoryState.value = memoryStore.list()
        wolProfileState.value = WakeOnLan.loadProfile(this)
    }

    private fun toggleVoiceOrStop() {
        if (agentLoop.isRunning.value) {
            agentLoop.stop("Stopped")
            voiceEngine.stopSpeaking()
            return
        }
        if (voiceEngine.isListening.value) {
            voiceEngine.stopListening()
            return
        }
        if (micPermissionGranted.value) {
            sfxEngine.playWake()
            voiceEngine.startListening()
        } else {
            requestMicLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun searchModels(
        provider: ApiProvider,
        apiKey: String,
        baseUrl: String,
        autoPick: Boolean,
        onPicked: (String) -> Unit
    ) {
        discoveryStatusState.value = "Searching ${provider.displayName}..."
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val found = agentClient.discoverFreeModels(provider, apiKey, baseUrl)
                withContext(Dispatchers.Main) {
                    discoveredModelsState.value = found
                    if (found.isEmpty()) {
                        discoveryStatusState.value = "No matching models found."
                    } else {
                        val best = found.first()
                        val visionTag = if (best.supportsVision) "Vision" else "Text"
                        discoveryStatusState.value = "Found ${found.size} models · Best: ${best.id} ($visionTag)"
                        if (autoPick) {
                            onPicked(best.id)
                            // Also update existing keys for this provider so auto-rotation uses the fresh list
                            keyPool.listKeys().filter { it.provider == provider }.forEach { k ->
                                keyPool.updateDiscoveredModels(k.id, found, autoPickBest = true)
                            }
                            keysState.value = keyPool.listKeys()
                            sfxEngine.playDone()
                            Toast.makeText(this@MainActivity, "Picked ${best.id}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    discoveryStatusState.value = "Discovery failed: ${e.message?.take(80) ?: "error"}"
                    sfxEngine.playError()
                }
            }
        }
    }

    @Composable
    private fun SkyPilotApp() {
        var selectedTab by remember { mutableIntStateOf(0) }

        val isRunning by agentLoop.isRunning.collectAsState()
        val silentMode by agentLoop.silentMode.collectAsState()
        val steps by agentLoop.steps.collectAsState()
        val statusLine by agentLoop.statusLine.collectAsState()
        val lastError by agentLoop.lastError.collectAsState()
        val orbState by agentLoop.orbState.collectAsState()
        val wakeActive by WakeWordService.isActive.collectAsState()
        val selectedVoice by voiceEngine.selectedVoiceName.collectAsState()
        val specialists by agentLoop.specialists.collectAsState()
        val isListening by voiceEngine.isListening.collectAsState()
        val partialTranscript by voiceEngine.partialTranscript.collectAsState()
        val voiceStatus by voiceEngine.voiceStatus.collectAsState()

        Scaffold(
            modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
            containerColor = BgSlate,
            bottomBar = {
                NavigationBar(
                    containerColor = SurfaceSlate,
                    tonalElevation = 0.dp
                ) {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = { Icon(Icons.Rounded.Home, contentDescription = "Home") },
                        label = { Text("Home") },
                        colors = navColors()
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = "Agents") },
                        label = { Text("Agents") },
                        colors = navColors()
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = {
                            refreshState()
                            selectedTab = 2
                        },
                        icon = { Icon(Icons.Rounded.Settings, contentDescription = "Setup") },
                        label = { Text("Setup") },
                        colors = navColors()
                    )
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (selectedTab) {
                    0 -> HomeTab(
                        isRunning = isRunning,
                        isListening = isListening,
                        silentMode = silentMode,
                        partialTranscript = partialTranscript,
                        voiceStatus = voiceStatus,
                        statusLine = statusLine,
                        lastError = lastError,
                        orbState = orbState,
                        wakeActive = wakeActive,
                        onToggleWakeWord = { enable ->
                            if (enable) {
                                if (micPermissionGranted.value) WakeWordService.start(this@MainActivity)
                                else requestMicLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                WakeWordService.stop(this@MainActivity)
                            }
                        },
                        steps = steps,
                        onToggleOrb = { toggleVoiceOrStop() },
                        onToggleSilent = { agentLoop.setSilentMode(!silentMode) },
                        onPreviewSpotlight = {
                            if (overlayGranted.value) {
                                sfxEngine.playDone()
                                hudController.showSpotlightAnswer(
                                    "Jarvis · جارویس",
                                    "Pixel Vision + Free-Model Auto-Discovery ready over any app. Supports Copy, Follow-Up, and RTL Persian text."
                                )
                            } else {
                                Toast.makeText(this@MainActivity, "Enable Overlay permission in Setup first", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onSubmitGoal = { text ->
                            agentLoop.runGoal(text)
                            keysState.value = keyPool.listKeys()
                        }
                    )
                    1 -> AgentsTab(
                        specialists = specialists,
                        bestKey = keyPool.getBestHealthyKey(),
                        totalKeys = keysState.value.size
                    )
                    2 -> SetupTab(
                        accessibilityOk = accessibilityConnected.value,
                        overlayOk = overlayGranted.value,
                        micOk = micPermissionGranted.value,
                        notifOk = notifPermissionGranted.value,
                        sfxMuted = silentMode,
                        floatingBubbleEnabled = floatingBubbleEnabled.value,
                        selectedVoice = selectedVoice,
                        keyTestResults = keyTestStatusMap.value,
                        wolProfile = wolProfileState.value,
                        keys = keysState.value,
                        memories = memoryState.value,
                        discoveredModels = discoveredModelsState.value,
                        discoveryStatus = discoveryStatusState.value,
                        onToggleSfxMute = { muted -> agentLoop.setSilentMode(muted) },
                        onToggleFloatingBubble = { enabled ->
                            floatingBubbleEnabled.value = enabled
                            if (enabled && overlayGranted.value) {
                                hudController.showFloatingBubble()
                            } else {
                                hudController.hideFloatingBubble()
                            }
                        },
                        onSaveWol = { profile ->
                            WakeOnLan.saveProfile(this@MainActivity, profile)
                            wolProfileState.value = profile
                            Toast.makeText(this@MainActivity, "PC profile saved", Toast.LENGTH_SHORT).show()
                        },
                        onSendWol = { profile ->
                            if (!WakeOnLan.isValidMac(profile.macAddress)) {
                                Toast.makeText(this@MainActivity, "Enter a valid MAC (e.g. AA:BB:CC:DD:EE:FF)", Toast.LENGTH_SHORT).show()
                            } else {
                                WakeOnLan.saveProfile(this@MainActivity, profile)
                                wolProfileState.value = profile
                                CoroutineScope(Dispatchers.IO).launch {
                                    val result = WakeOnLan.sendMagicPacket(profile)
                                    withContext(Dispatchers.Main) {
                                        val msg = result.getOrElse { it.message ?: "WOL failed" }
                                        if (result.isSuccess) sfxEngine.playDone() else sfxEngine.playError()
                                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        },
                        onSearchModels = { provider, apiKey, baseUrl, autoPick, onPicked ->
                            searchModels(provider, apiKey, baseUrl, autoPick, onPicked)
                        },
                        onOpenAccessibility = {
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        onOpenOverlay = {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:$packageName")
                            )
                            startActivity(intent)
                        },
                        onRequestMic = {
                            requestMicLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        onRequestNotif = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                requestNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onAddKey = { label, provider, apiKey, model, baseUrl ->
                            val fallbacks = discoveredModelsState.value.take(12)
                            keyPool.addKey(label, provider, apiKey, model, baseUrl, fallbacks)
                            keysState.value = keyPool.listKeys()
                        },
                        onRemoveKey = { id ->
                            keyPool.removeKey(id)
                            keysState.value = keyPool.listKeys()
                        },
                        onTestKey = { key ->
                            keyTestStatusMap.value = keyTestStatusMap.value + (key.id to "Testing...")
                            CoroutineScope(Dispatchers.IO).launch {
                                val result = agentClient.testKey(key)
                                withContext(Dispatchers.Main) {
                                    keysState.value = keyPool.listKeys()
                                    val prefix = if (result.ok) "OK" else "FAIL"
                                    keyTestStatusMap.value = keyTestStatusMap.value + (key.id to "$prefix: ${result.message}")
                                    if (result.ok) sfxEngine.playDone() else sfxEngine.playError()
                                }
                            }
                        },
                        onAddMemory = { text ->
                            memoryStore.add(text)
                            memoryState.value = memoryStore.list()
                        },
                        onDeleteMemory = { id ->
                            memoryStore.delete(id)
                            memoryState.value = memoryStore.list()
                        }
                    )
                }
            }
        }
    }

    @Composable
    private fun navColors() = NavigationBarItemDefaults.colors(
        selectedIconColor = BgSlate,
        selectedTextColor = CyanAccent,
        indicatorColor = CyanAccent,
        unselectedIconColor = TextMuted,
        unselectedTextColor = TextMuted
    )

    @Composable
    private fun HomeTab(
        isRunning: Boolean,
        isListening: Boolean,
        silentMode: Boolean,
        partialTranscript: String,
        voiceStatus: String,
        statusLine: String,
        lastError: String,
        orbState: OrbState,
        wakeActive: Boolean,
        onToggleWakeWord: (Boolean) -> Unit,
        steps: List<StepLog>,
        onToggleOrb: () -> Unit,
        onToggleSilent: () -> Unit,
        onPreviewSpotlight: () -> Unit,
        onSubmitGoal: (String) -> Unit
    ) {
        var inputText by remember { mutableStateOf("") }
        val orbColor by animateColorAsState(
            targetValue = when {
                isRunning -> RedStop
                isListening -> CyanAccent
                else -> CyanSoft
            },
            label = "orbColor"
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Jarvis",
                            color = TextPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(CyanSoft.copy(alpha = 0.35f))
                                .border(1.dp, CyanAccent.copy(alpha = 0.7f), RoundedCornerShape(999.dp))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("جارویس · v3.0.0", color = CyanAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Text(
                        text = statusLine,
                        color = TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(SurfaceElevated)
                            .border(1.dp, BorderSlate, RoundedCornerShape(999.dp))
                            .clickable { onPreviewSpotlight() }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Visibility,
                            contentDescription = "Preview Spotlight",
                            tint = CyanAccent,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Spotlight", color = CyanAccent, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (silentMode) CyanSoft.copy(alpha = 0.35f) else SurfaceElevated)
                            .border(
                                1.dp,
                                if (silentMode) CyanAccent else BorderSlate,
                                RoundedCornerShape(999.dp)
                            )
                            .clickable { onToggleSilent() }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (silentMode) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = "Silent Mode",
                            tint = if (silentMode) CyanAccent else TextMuted,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (silentMode) "Silent" else "SFX",
                            color = if (silentMode) CyanAccent else TextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            val haptics = LocalHapticFeedback.current
            LivingVoiceOrb(
                state = if (isRunning && orbState == OrbState.IDLE) OrbState.THINKING else orbState,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleOrb()
                }
            )

            Spacer(Modifier.height(6.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (wakeActive) GreenOk.copy(alpha = 0.2f) else SurfaceElevated)
                        .border(1.dp, if (wakeActive) GreenOk else BorderSlate, RoundedCornerShape(999.dp))
                        .clickable { onToggleWakeWord(!wakeActive) }
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = if (wakeActive) "● Wake: "جارویس" ON" else "○ Wake: "جارویس" OFF",
                        color = if (wakeActive) GreenOk else TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            StarterChipsRow(onPick = { prompt ->
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onSubmitGoal(prompt)
            })

                        Spacer(Modifier.height(10.dp))

            Text(
                text = if (partialTranscript.isNotBlank()) partialTranscript else voiceStatus,
                color = if (partialTranscript.isNotBlank()) CyanAccent else TextMuted,
                fontSize = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            if (lastError.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                SelectableErrorCard(
                    errorText = lastError,
                    onDismiss = { agentLoop.clearConversation() }
                )
            }

                        Spacer(Modifier.height(12.dp))

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (steps.isEmpty()) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = SurfaceSlate),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Say \"جارویس\" or \"Jarvis\" anytime — or \"جارویس ببند\" to close. Unlimited natural chat + Pixel Vision ready.",
                                color = TextMuted,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                } else {
                    items(steps, key = { "${it.stepNumber}-${it.timestampMs}" }) { step ->
                        ExpandableStepCard(step)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = { Text("Ask Jarvis (جارویس)...", color = TextMuted) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CyanAccent,
                        unfocusedBorderColor = BorderSlate,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedContainerColor = SurfaceSlate,
                        unfocusedContainerColor = SurfaceSlate
                    )
                )
                Spacer(Modifier.width(8.dp))
                IconButton(
                    onClick = {
                        val goal = inputText.trim()
                        if (goal.isNotEmpty()) {
                            inputText = ""
                            onSubmitGoal(goal)
                        }
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(CyanAccent)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Send",
                        tint = BgSlate
                    )
                }
            }
        }
    }

    @Composable
    private fun StepCard(step: StepLog) {
        Card(
            colors = CardDefaults.cardColors(containerColor = SurfaceSlate),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, BorderSlate, RoundedCornerShape(12.dp))
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(CyanSoft.copy(alpha = 0.35f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${step.stepNumber}",
                        color = CyanAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = step.title,
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        if (step.latencyMs > 0L) {
                            Text(
                                text = "${step.latencyMs} ms",
                                color = CyanAccent,
                                fontSize = 11.sp
                            )
                        }
                    }
                    if (step.detail.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = step.detail,
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun AgentsTab(
        specialists: List<SpecialistStatus>,
        bestKey: ApiKeyEntry?,
        totalKeys: Int
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(
                    text = "Agents · جارویس",
                    color = TextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (bestKey != null) {
                        "Parallel route: ${bestKey.provider.displayName} (${bestKey.model}) · $totalKeys key(s)"
                    } else {
                        "No healthy API keys configured — add one in Setup."
                    },
                    color = TextMuted,
                    fontSize = 13.sp
                )
            }

            items(specialists, key = { it.id }) { spec ->
                val icon: ImageVector = when (spec.id) {
                    "screen" -> Icons.Rounded.Smartphone
                    "vision" -> Icons.Rounded.Visibility
                    "code" -> Icons.Rounded.Code
                    "memory" -> Icons.Rounded.Memory
                    else -> Icons.Rounded.Psychology
                }
                val isWorking = spec.status == "WORKING"

                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceSlate),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            if (isWorking) CyanAccent else BorderSlate,
                            RoundedCornerShape(14.dp)
                        )
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(SurfaceElevated),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(icon, contentDescription = spec.name, tint = CyanAccent)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = spec.name,
                                color = TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${spec.lastActivity.ifBlank { "Idle" }} · ${spec.lastLatencyMs} ms",
                                color = TextMuted,
                                fontSize = 12.sp
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (isWorking) CyanAccent.copy(alpha = 0.2f) else SurfaceElevated
                                )
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = spec.status,
                                color = if (isWorking) CyanAccent else TextMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun SetupTab(
        accessibilityOk: Boolean,
        overlayOk: Boolean,
        micOk: Boolean,
        notifOk: Boolean,
        sfxMuted: Boolean,
        floatingBubbleEnabled: Boolean,
        selectedVoice: String,
        keyTestResults: Map<String, String>,
        wolProfile: WolPcProfile,
        keys: List<ApiKeyEntry>,
        memories: List<MemoryItem>,
        discoveredModels: List<DiscoveredModel>,
        discoveryStatus: String,
        onToggleSfxMute: (Boolean) -> Unit,
        onToggleFloatingBubble: (Boolean) -> Unit,
        onSaveWol: (WolPcProfile) -> Unit,
        onSendWol: (WolPcProfile) -> Unit,
        onSearchModels: (ApiProvider, String, String, Boolean, (String) -> Unit) -> Unit,
        onOpenAccessibility: () -> Unit,
        onOpenOverlay: () -> Unit,
        onRequestMic: () -> Unit,
        onRequestNotif: () -> Unit,
        onAddKey: (String, ApiProvider, String, String, String) -> Unit,
        onRemoveKey: (String) -> Unit,
        onTestKey: (ApiKeyEntry) -> Unit,
        onAddMemory: (String) -> Unit,
        onDeleteMemory: (String) -> Unit
    ) {
        var newLabel by remember { mutableStateOf("") }
        var newApiKey by remember { mutableStateOf("") }
        var newModel by remember { mutableStateOf(ApiProvider.GOOGLE_AI.defaultModel) }
        var newBaseUrl by remember { mutableStateOf(ApiProvider.GOOGLE_AI.defaultBaseUrl) }
        var selectedProvider by remember { mutableStateOf(ApiProvider.GOOGLE_AI) }
        var providerMenuOpen by remember { mutableStateOf(false) }
        var newMemoryText by remember { mutableStateOf("") }

        var pcName by remember(wolProfile.name) { mutableStateOf(wolProfile.name) }
        var pcMac by remember(wolProfile.macAddress) { mutableStateOf(wolProfile.macAddress) }
        var pcBroadcast by remember(wolProfile.broadcastIp) { mutableStateOf(wolProfile.broadcastIp) }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text("Permissions & Audio", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }

            item { PermissionRow("Accessibility Service (Pixel Vision)", accessibilityOk, onOpenAccessibility) }
            item { PermissionRow("Overlay (Pill, Cursor & Spotlight)", overlayOk, onOpenOverlay) }
            item { PermissionRow("Microphone", micOk, onRequestMic) }
            item { PermissionRow("Notifications", notifOk, onRequestNotif) }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceSlate),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, BorderSlate, RoundedCornerShape(12.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (sfxMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = "SFX Mute",
                            tint = CyanAccent
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(if (sfxMuted) "Silent Chimes Only (Skydive Mode)" else "Voice Reply Enabled", color = TextPrimary, fontSize = 14.sp)
                            Text("TTS Voice: $selectedVoice · Toggle to silence narration", color = TextMuted, fontSize = 11.sp)
                        }
                        Switch(
                            checked = sfxMuted,
                            onCheckedChange = onToggleSfxMute,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = BgSlate,
                                checkedTrackColor = CyanAccent
                            )
                        )
                    }
                }
            }


            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceSlate),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, BorderSlate, RoundedCornerShape(12.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = "Floating Mic Bubble",
                            tint = CyanAccent
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Floating Mic Bubble", color = TextPrimary, fontSize = 14.sp)
                            Text("Draggable edge trigger to wake SkyPilot over any app", color = TextMuted, fontSize = 11.sp)
                        }
                        Switch(
                            checked = floatingBubbleEnabled,
                            onCheckedChange = onToggleFloatingBubble,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = BgSlate,
                                checkedTrackColor = CyanAccent
                            )
                        )
                    }
                }
            }

            item {
                Spacer(Modifier.height(6.dp))
                Text("Wake-on-LAN PC Link", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceSlate),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, BorderSlate, RoundedCornerShape(14.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Computer, contentDescription = null, tint = CyanAccent)
                            Spacer(Modifier.width(8.dp))
                            Text("102-byte Magic Packet Sender", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedTextField(
                            value = pcName,
                            onValueChange = { pcName = it },
                            label = { Text("PC Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = pcMac,
                            onValueChange = { pcMac = it },
                            label = { Text("MAC (AA:BB:CC:DD:EE:FF)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = pcBroadcast,
                            onValueChange = { pcBroadcast = it },
                            label = { Text("Broadcast IP") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    onSaveWol(WolPcProfile(name = pcName, macAddress = pcMac, broadcastIp = pcBroadcast))
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Save PC", color = CyanAccent)
                            }
                            Button(
                                onClick = {
                                    onSendWol(WolPcProfile(name = pcName, macAddress = pcMac, broadcastIp = pcBroadcast))
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = CyanAccent, contentColor = BgSlate),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Wake PC", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(6.dp))
                Text("Multi-Key API Pool", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }

            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceSlate),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, BorderSlate, RoundedCornerShape(14.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box {
                            OutlinedButton(
                                onClick = { providerMenuOpen = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Provider: ${selectedProvider.displayName}", color = CyanAccent)
                            }
                            DropdownMenu(
                                expanded = providerMenuOpen,
                                onDismissRequest = { providerMenuOpen = false }
                            ) {
                                ApiProvider.entries.forEach { provider ->
                                    DropdownMenuItem(
                                        text = { Text(provider.displayName) },
                                        onClick = {
                                            selectedProvider = provider
                                            newModel = provider.defaultModel
                                            newBaseUrl = provider.defaultBaseUrl
                                            providerMenuOpen = false
                                        }
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = newLabel,
                            onValueChange = { newLabel = it },
                            label = { Text("Label (e.g. Primary Gemini)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = newApiKey,
                            onValueChange = { newApiKey = it },
                            label = { Text("API Key") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = newModel,
                            onValueChange = { newModel = it },
                            label = { Text("Model") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    onSearchModels(selectedProvider, newApiKey, newBaseUrl, false) { picked ->
                                        newModel = picked
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp), tint = CyanAccent)
                                Spacer(Modifier.width(4.dp))
                                Text("Search Free Models", color = CyanAccent, fontSize = 11.sp, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    onSearchModels(selectedProvider, newApiKey, newBaseUrl, true) { picked ->
                                        newModel = picked
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp), tint = GreenOk)
                                Spacer(Modifier.width(4.dp))
                                Text("Auto-Pick Best Free", color = GreenOk, fontSize = 11.sp, maxLines = 1)
                            }
                        }

                        if (discoveryStatus.isNotBlank()) {
                            Text(
                                text = discoveryStatus,
                                color = TextMuted,
                                fontSize = 11.sp
                            )
                        }

                        if (discoveredModels.isNotEmpty()) {
                            discoveredModels.take(4).forEach { m ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(SurfaceElevated)
                                        .clickable { newModel = m.id }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = m.id,
                                        color = TextPrimary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = buildString {
                                            if (m.supportsVision) append("VISION ")
                                            if (m.isFree) append("FREE")
                                        }.trim(),
                                        color = if (m.supportsVision) CyanAccent else GreenOk,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        Button(
                            onClick = {
                                if (newApiKey.isNotBlank()) {
                                    onAddKey(newLabel, selectedProvider, newApiKey, newModel, newBaseUrl)
                                    newLabel = ""
                                    newApiKey = ""
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = CyanAccent, contentColor = BgSlate),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Add Key to Pool", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            items(keys, key = { it.id }) { key ->
                val healthy = key.isHealthy()
                val testNote = keyTestResults[key.id].orEmpty()
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceSlate),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, if (healthy) BorderSlate else AmberWarn.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${key.label} · ${key.provider.displayName}",
                                    color = TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "${key.maskedKey()} · ${key.model} · ${key.avgLatencyMs} ms",
                                    color = TextMuted,
                                    fontSize = 12.sp
                                )
                                if (key.fallbackModels.isNotEmpty()) {
                                    Text(
                                        text = "${key.fallbackModels.size} fallback model(s) ready",
                                        color = CyanAccent,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                            Text(
                                text = when { !healthy -> "COOLDOWN"; key.lastError.isNotBlank() -> "ERROR"; else -> "READY" },
                                color = when { !healthy -> AmberWarn; key.lastError.isNotBlank() -> RedStop; else -> GreenOk },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            IconButton(onClick = { onRemoveKey(key.id) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Remove key", tint = TextMuted)
                            }
                        }

                        if (testNote.isNotBlank()) {
                            SelectionContainer {
                                Text(
                                    text = testNote,
                                    color = if (testNote.startsWith("OK:")) GreenOk else RedStop,
                                    fontSize = 11.sp
                                )
                            }
                        } else if (key.lastError.isNotBlank()) {
                            SelectionContainer {
                                Text(
                                    text = "Last error: ${key.lastError}",
                                    color = AmberWarn,
                                    fontSize = 11.sp
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = { onTestKey(key) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Test Key", color = CyanAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(6.dp))
                Text("Local Memory", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = newMemoryText,
                        onValueChange = { newMemoryText = it },
                        placeholder = { Text("Save a preference or note...", color = TextMuted) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            if (newMemoryText.isNotBlank()) {
                                onAddMemory(newMemoryText)
                                newMemoryText = ""
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = CyanAccent, contentColor = BgSlate)
                    ) {
                        Text("Save")
                    }
                }
            }

            items(memories, key = { it.id }) { item ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceSlate),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(item.text, color = TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        IconButton(onClick = { onDeleteMemory(item.id) }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete memory", tint = TextMuted)
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    @Composable
    private fun PermissionRow(title: String, granted: Boolean, onGrant: () -> Unit) {
        Card(
            colors = CardDefaults.cardColors(containerColor = SurfaceSlate),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, if (granted) GreenOk.copy(alpha = 0.4f) else BorderSlate, RoundedCornerShape(12.dp))
                .clickable { if (!granted) onGrant() }
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                    contentDescription = title,
                    tint = if (granted) GreenOk else AmberWarn
                )
                Spacer(Modifier.width(10.dp))
                Text(title, color = TextPrimary, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text(
                    text = if (granted) "ON" else "ENABLE",
                    color = if (granted) GreenOk else CyanAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
