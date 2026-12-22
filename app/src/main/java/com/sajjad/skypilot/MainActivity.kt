package com.sajjad.skypilot

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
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
import com.sajjad.skypilot.core.LiveVoiceEngine
import com.sajjad.skypilot.core.MemoryItem
import com.sajjad.skypilot.core.MemoryStore
import com.sajjad.skypilot.core.ScreenAgentService
import com.sajjad.skypilot.core.SpecialistStatus
import com.sajjad.skypilot.core.StepLog
import com.sajjad.skypilot.ui.FloatingHudController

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
        hudController = FloatingHudController(this) {
            agentLoop.stop("Stopped by user")
            voiceEngine.stopListening()
            voiceEngine.stopSpeaking()
        }
        agentClient = AgentClient(keyPool)
        agentLoop = AgentLoop(
            context = this,
            keyPool = keyPool,
            agentClient = agentClient,
            memoryStore = memoryStore,
            hudController = hudController,
            onSpeak = { text -> voiceEngine.speak(text) }
        )
        voiceEngine = LiveVoiceEngine(
            context = this,
            onTranscriptReady = { transcript ->
                hudController.showPill(transcript, "RUN", true)
                agentLoop.runGoal(transcript)
            },
            onBargeIn = {
                agentLoop.stop("Stopped by voice")
            }
        )

        refreshState()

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

    override fun onResume() {
        super.onResume()
        refreshState()
    }

    override fun onDestroy() {
        super.onDestroy()
        agentLoop.stop()
        voiceEngine.release()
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
        accessibilityConnected.value = ScreenAgentService.isConnected()
        keysState.value = keyPool.listKeys()
        memoryState.value = memoryStore.list()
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
            voiceEngine.startListening()
        } else {
            requestMicLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    @Composable
    private fun SkyPilotApp() {
        var selectedTab by remember { mutableIntStateOf(0) }

        val isRunning by agentLoop.isRunning.collectAsState()
        val silentMode by agentLoop.silentMode.collectAsState()
        val steps by agentLoop.steps.collectAsState()
        val statusLine by agentLoop.statusLine.collectAsState()
        val specialists by agentLoop.specialists.collectAsState()
        val isListening by voiceEngine.isListening.collectAsState()
        val partialTranscript by voiceEngine.partialTranscript.collectAsState()
        val voiceStatus by voiceEngine.voiceStatus.collectAsState()

        Scaffold(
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
                        steps = steps,
                        onToggleOrb = { toggleVoiceOrStop() },
                        onToggleSilent = { agentLoop.setSilentMode(!silentMode) },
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
                        keys = keysState.value,
                        memories = memoryState.value,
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
                            keyPool.addKey(label, provider, apiKey, model, baseUrl)
                            keysState.value = keyPool.listKeys()
                        },
                        onRemoveKey = { id ->
                            keyPool.removeKey(id)
                            keysState.value = keyPool.listKeys()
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
        steps: List<StepLog>,
        onToggleOrb: () -> Unit,
        onToggleSilent: () -> Unit,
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
                Column {
                    Text(
                        text = "SkyPilot",
                        color = TextPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = statusLine,
                        color = TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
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
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (silentMode) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                        contentDescription = "Silent Mode",
                        tint = if (silentMode) CyanAccent else TextMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (silentMode) "Silent" else "Voice",
                        color = if (silentMode) CyanAccent else TextMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            // Glowing Orb
            Box(
                modifier = Modifier
                    .size(116.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(orbColor.copy(alpha = 0.5f), BgSlate)
                        )
                    )
                    .border(2.5.dp, orbColor, CircleShape)
                    .clickable { onToggleOrb() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isRunning) Icons.Rounded.Stop else Icons.Rounded.Mic,
                    contentDescription = "Talk or Stop",
                    tint = TextPrimary,
                    modifier = Modifier.size(42.dp)
                )
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = if (partialTranscript.isNotBlank()) partialTranscript else voiceStatus,
                color = if (partialTranscript.isNotBlank()) CyanAccent else TextMuted,
                fontSize = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(14.dp))

            // Live step timeline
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
                                text = "Try: \"open camera and swipe to video\" or \"دوربین رو باز کن و برو روی ویدیو\"",
                                color = TextMuted,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                } else {
                    items(steps, key = { "${it.stepNumber}-${it.timestampMs}" }) { step ->
                        StepCard(step)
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
                    placeholder = { Text("Tell SkyPilot what to do...", color = TextMuted) },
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
                        imageVector = Icons.Rounded.Send,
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
                            fontWeight = FontWeight.SemiBold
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
                    text = "Specialists",
                    color = TextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (bestKey != null) {
                        "Active route: ${bestKey.provider.displayName} (${bestKey.label}) · $totalKeys key(s)"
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
                                text = "Steps: ${spec.stepCount} · Last: ${spec.lastLatencyMs} ms",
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
        keys: List<ApiKeyEntry>,
        memories: List<MemoryItem>,
        onOpenAccessibility: () -> Unit,
        onOpenOverlay: () -> Unit,
        onRequestMic: () -> Unit,
        onRequestNotif: () -> Unit,
        onAddKey: (String, ApiProvider, String, String, String) -> Unit,
        onRemoveKey: (String) -> Unit,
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

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text("Permissions", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }

            item { PermissionRow("Accessibility Service", accessibilityOk, onOpenAccessibility) }
            item { PermissionRow("Overlay (Floating Pill & Cursor)", overlayOk, onOpenOverlay) }
            item { PermissionRow("Microphone", micOk, onRequestMic) }
            item { PermissionRow("Notifications", notifOk, onRequestNotif) }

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
                Card(
                    colors = CardDefaults.cardColors(containerColor = SurfaceSlate),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, BorderSlate, RoundedCornerShape(12.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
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
                        }
                        Text(
                            text = if (healthy) "READY" else "COOLDOWN",
                            color = if (healthy) GreenOk else AmberWarn,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        IconButton(onClick = { onRemoveKey(key.id) }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Remove key", tint = TextMuted)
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
