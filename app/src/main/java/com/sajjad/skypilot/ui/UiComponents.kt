package com.sajjad.skypilot.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sajjad.skypilot.core.OrbState
import com.sajjad.skypilot.core.StepLog

object SkyPalette {
    val Bg = Color(0xFF060A13)
    val Surface = Color(0xFF0E1626)
    val SurfaceAlt = Color(0xFF152036)
    val Border = Color(0xFF1E2D47)
    val Cyan = Color(0xFF22D3EE)
    val Blue = Color(0xFF3B82F6)
    val Emerald = Color(0xFF10B981)
    val Amber = Color(0xFFF59E0B)
    val Red = Color(0xFFEF4444)
    val Text = Color(0xFFF1F5F9)
    val Muted = Color(0xFF94A3B8)
}

@Composable
fun LivingVoiceOrb(
    state: OrbState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "sky_orb")
    val durationMs = when (state) {
        OrbState.LISTENING -> 650
        OrbState.THINKING -> 900
        OrbState.ACTING -> 750
        else -> 1900
    }
    val breath by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMs, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_breath"
    )
    val ringAlpha by infiniteTransition.animateFloat(
        initialValue = 0.16f,
        targetValue = 0.48f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_alpha"
    )

    val primaryColor = when (state) {
        OrbState.LISTENING -> SkyPalette.Red
        OrbState.THINKING -> SkyPalette.Blue
        OrbState.ACTING -> SkyPalette.Cyan
        OrbState.DONE -> SkyPalette.Emerald
        OrbState.ERROR -> SkyPalette.Amber
        OrbState.IDLE -> SkyPalette.Cyan
    }
    val icon = when (state) {
        OrbState.LISTENING -> Icons.Rounded.Stop
        OrbState.THINKING -> Icons.Rounded.AutoAwesome
        OrbState.ACTING -> Icons.Rounded.TouchApp
        OrbState.DONE -> Icons.Rounded.CheckCircle
        OrbState.ERROR -> Icons.Rounded.ErrorOutline
        OrbState.IDLE -> Icons.Rounded.Mic
    }

    Box(
        modifier = modifier
            .size(168.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        // Outer ambient halo
        Box(
            modifier = Modifier
                .size(160.dp)
                .scale(breath)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(
                            primaryColor.copy(alpha = ringAlpha * 0.65f),
                            Color.Transparent
                        )
                    )
                )
        )
        // Middle breathing ring
        Box(
            modifier = Modifier
                .size(132.dp)
                .scale(0.98f + (breath - 1f) * 0.5f)
                .clip(CircleShape)
                .border(1.5.dp, primaryColor.copy(alpha = ringAlpha), CircleShape)
        )
        // Core glowing glass orb
        Box(
            modifier = Modifier
                .size(110.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(
                            primaryColor.copy(alpha = 0.40f),
                            SkyPalette.Surface
                        )
                    )
                )
                .border(2.dp, primaryColor.copy(alpha = 0.90f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = "Voice orb",
                tint = Color.White,
                modifier = Modifier.size(44.dp)
            )
        }
    }
}

@Composable
fun StarterChipsRow(
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val chips = listOf(
        "Open camera",
        "Take a photo",
        "What's on my screen?",
        "Open settings",
        "Draw a heart",
        "سلام جارویس"
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        chips.forEach { prompt ->
            Surface(
                color = SkyPalette.Surface,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, SkyPalette.Border),
                modifier = Modifier.clickable { onPick(prompt) }
            ) {
                Text(
                    text = prompt,
                    color = SkyPalette.Text,
                    fontSize = 12.sp,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                )
            }
        }
    }
}

@Composable
fun ExpandableStepCard(
    step: StepLog,
    modifier: Modifier = Modifier
) {
    var expanded by remember(step.timestampMs, step.stepNumber) { mutableStateOf(false) }
    val isError = step.title.startsWith("Error") || step.title.startsWith("Loop")
    val isDone = step.action == "done"
    val accent = when {
        isError -> SkyPalette.Red
        isDone -> SkyPalette.Emerald
        step.title.contains("[vision:") -> SkyPalette.Blue
        else -> SkyPalette.Cyan
    }
    val actionIcon = when (step.action) {
        "done" -> Icons.Rounded.CheckCircle
        "batch" -> Icons.Rounded.PlayArrow
        "highlight", "coach_cue" -> Icons.Rounded.Visibility
        "ask" -> if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.AutoAwesome
        else -> Icons.Rounded.TouchApp
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded },
        color = SkyPalette.Surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, if (isError) SkyPalette.Red.copy(alpha = 0.5f) else SkyPalette.Border)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = actionIcon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = step.title,
                        color = SkyPalette.Text,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.5.sp,
                        maxLines = if (expanded) 4 else 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!expanded && step.detail.isNotBlank() && !step.detail.equals("null", ignoreCase = true)) {
                        Text(
                            text = step.detail,
                            color = SkyPalette.Muted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (step.latencyMs > 0L) {
                    Text(
                        text = "${step.latencyMs}ms",
                        color = accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = "Toggle details",
                    tint = SkyPalette.Muted,
                    modifier = Modifier.size(18.dp)
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    SelectionContainer {
                        Text(
                            text = step.detail.ifBlank { "No additional details." },
                            color = SkyPalette.Muted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Agent: ${step.agent} · Action: ${step.action}",
                        color = accent.copy(alpha = 0.85f),
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}

@Composable
fun SelectableErrorCard(
    errorText: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color(0xFF231018),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, SkyPalette.Red.copy(alpha = 0.65f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = SkyPalette.Red,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Full error details (long-press to copy)",
                    color = Color(0xFFFCA5A5),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Dismiss error",
                    tint = SkyPalette.Muted,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable(onClick = onDismiss)
                )
            }
            Spacer(Modifier.height(6.dp))
            SelectionContainer {
                Text(
                    text = errorText,
                    color = Color(0xFFFEE2E2),
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
        }
    }
}
