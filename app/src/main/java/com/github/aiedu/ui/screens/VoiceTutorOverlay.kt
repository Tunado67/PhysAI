package com.github.aiedu.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.github.aiedu.data.PhysicsCurriculum
import com.github.aiedu.ui.components.AppIcons
import com.github.aiedu.voice.VoiceTutorMode
import com.github.aiedu.voice.VoiceTutorUiState
import kotlin.math.sin

@Composable
fun VoiceTutorOverlay(
    nodeId: String,
    voiceState: VoiceTutorUiState,
    onDismiss: () -> Unit,
    onInterruptAndListen: () -> Unit,
    onStopListeningAndSubmit: () -> Unit,
    onResumeLecture: () -> Unit,
    onReplayLatest: () -> Unit,
    onToggleHandsFreeBargeIn: (Boolean) -> Unit,
    onManualSubmit: (String) -> Unit,
    onInstallVietnameseTts: () -> Unit = {}
) {
    val node = remember(nodeId) { PhysicsCurriculum.getNode(nodeId) }
    var manualInput by remember { mutableStateOf("") }

    val stateAccent = when (voiceState.mode) {
        VoiceTutorMode.AI_SPEAKING -> Color(0xFF4F8DFD)
        VoiceTutorMode.INTERRUPTED -> Color(0xFFF97316)
        VoiceTutorMode.LISTENING -> Color(0xFF22C55E)
        VoiceTutorMode.THINKING -> Color(0xFFF59E0B)
        VoiceTutorMode.IDLE -> Color(0xFF94A3B8)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF0A0F1C), Color(0xFF121A2E), Color(0xFF0A0F1C))
                    )
                )
                .padding(horizontal = 20.dp, vertical = 18.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Top Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Surface(
                        color = stateAccent.copy(alpha = 0.20f),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(stateAccent)
                            )
                            Text(
                                text = voiceState.mode.label,
                                color = Color.White,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = AppIcons.Close,
                            contentDescription = "Đóng giảng bài thoại",
                            tint = Color.White
                        )
                    }
                }

                // Topic + Hands-free Barge-in switch
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${node.id} • ${node.title}",
                        color = Color(0xFF9FB4D6),
                        style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.Center
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Tự ngắt lời bằng giọng nói",
                            color = Color(0xFFCBD5E1),
                            style = MaterialTheme.typography.labelMedium
                        )
                        Switch(
                            checked = voiceState.handsFreeBargeIn,
                            onCheckedChange = onToggleHandsFreeBargeIn
                        )
                    }
                }

                // Animated Audio Waveform Orb (Tap to Interrupt)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    AudioWaveformOrb(
                        mode = voiceState.mode,
                        audioLevel = voiceState.audioLevel,
                        accent = stateAccent,
                        onTap = {
                            when (voiceState.mode) {
                                VoiceTutorMode.AI_SPEAKING -> onInterruptAndListen()
                                VoiceTutorMode.LISTENING -> onStopListeningAndSubmit()
                                VoiceTutorMode.IDLE, VoiceTutorMode.INTERRUPTED -> onInterruptAndListen()
                                VoiceTutorMode.THINKING -> Unit
                            }
                        }
                    )

                    Text(
                        text = voiceState.statusHint,
                        color = Color(0xFF94A3B8),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center
                    )

                    if (!voiceState.ttsDiagnosticMessage.isNullOrBlank()) {
                        Surface(
                            color = Color(0xFFF59E0B).copy(alpha = 0.16f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = voiceState.ttsDiagnosticMessage,
                                    color = Color(0xFFFDE68A),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.weight(1f)
                                )
                                if (voiceState.vietnameseVoiceMissing) {
                                    OutlinedButton(onClick = onInstallVietnameseTts) {
                                        Text("Cài giọng Việt", color = Color.White, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }

                // Transcript / Current Spoken Sentence / Interrupted Context Card
                Surface(
                    color = Color(0xFF1B243B),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (voiceState.interruptedContext != null) {
                            Surface(
                                color = Color(0xFFF59E0B).copy(alpha = 0.16f),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(
                                    text = "Đã ngắt tại: \"${voiceState.interruptedContext.interruptedSentence}\"",
                                    color = Color(0xFFFCD34D),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }

                        val displayBody = when (voiceState.mode) {
                            VoiceTutorMode.LISTENING ->
                                voiceState.partialTranscript.ifBlank { "Mời em nói câu hỏi hoặc suy luận của mình…" }
                            VoiceTutorMode.THINKING ->
                                voiceState.partialTranscript.ifBlank { "Đang xử lí câu hỏi của em…" }
                            else ->
                                voiceState.currentSentence.ifBlank { "Nhấn 'Nghe giảng' hoặc 'Ngắt lời & Hỏi' để tương tác." }
                        }

                        Text(
                            text = displayBody,
                            color = Color.White,
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Start
                        )
                    }
                }

                // Action Controls + Fallback Question Input
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        when (voiceState.mode) {
                            VoiceTutorMode.AI_SPEAKING -> {
                                Button(
                                    onClick = onInterruptAndListen,
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444)),
                                    shape = RoundedCornerShape(16.dp)
                                ) {
                                    Icon(AppIcons.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Ngắt lời & Hỏi ngay")
                                }
                            }
                            VoiceTutorMode.LISTENING -> {
                                Button(
                                    onClick = onStopListeningAndSubmit,
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E)),
                                    shape = RoundedCornerShape(16.dp)
                                ) {
                                    Icon(AppIcons.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Gửi câu hỏi")
                                }
                            }
                            VoiceTutorMode.IDLE, VoiceTutorMode.INTERRUPTED -> {
                                Button(
                                    onClick = onInterruptAndListen,
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3B82F6)),
                                    shape = RoundedCornerShape(16.dp)
                                ) {
                                    Icon(AppIcons.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Nói / Trả lời")
                                }
                                if (voiceState.interruptedContext?.remainingText?.isNotBlank() == true) {
                                    OutlinedButton(
                                        onClick = onResumeLecture,
                                        shape = RoundedCornerShape(16.dp)
                                    ) {
                                        Text("Giảng tiếp", color = Color.White)
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = onReplayLatest,
                                        shape = RoundedCornerShape(16.dp)
                                    ) {
                                        Text("Nghe lại", color = Color.White)
                                    }
                                }
                            }
                            VoiceTutorMode.THINKING -> {
                                OutlinedButton(
                                    onClick = {},
                                    enabled = false,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(16.dp)
                                ) {
                                    Text("Đang tổng hợp gợi ý Socratic…", color = Color(0xFFCBD5E1))
                                }
                            }
                        }
                    }

                    // Reliable text fallback inside overlay (useful on emulators without microphone)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = manualInput,
                            onValueChange = { manualInput = it },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("Hoặc gõ câu hỏi ngắt lời tại đây…", color = Color(0xFF64748B)) },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = stateAccent,
                                unfocusedBorderColor = Color(0xFF334155)
                            )
                        )
                        IconButton(
                            onClick = {
                                val txt = manualInput.trim()
                                if (txt.isNotEmpty()) {
                                    manualInput = ""
                                    onManualSubmit(txt)
                                }
                            },
                            enabled = manualInput.isNotBlank() && voiceState.mode != VoiceTutorMode.THINKING
                        ) {
                            Icon(AppIcons.Send, contentDescription = "Gửi", tint = stateAccent)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioWaveformOrb(
    mode: VoiceTutorMode,
    audioLevel: Float,
    accent: Color,
    onTap: () -> Unit
) {
    val smoothedLevel by animateFloatAsState(
        targetValue = audioLevel.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 90),
        label = "waveformLevel"
    )

    Box(
        modifier = Modifier
            .size(180.dp)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.12f))
            .clickable(onClick = onTap),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.34f
            val pulseRadius = baseRadius + (smoothedLevel * size.minDimension * 0.14f)

            drawCircle(
                color = accent.copy(alpha = 0.22f),
                radius = pulseRadius,
                center = center
            )

            // 9-bar animated equalizer inside the orb
            val barCount = 9
            val barWidth = 8.dp.toPx()
            val spacing = 6.dp.toPx()
            val totalWidth = barCount * barWidth + (barCount - 1) * spacing
            val startX = (size.width - totalWidth) / 2f

            for (i in 0 until barCount) {
                val distFromCenter = kotlin.math.abs(i - barCount / 2)
                val harmonic = sin((i + 1) * 0.9f + smoothedLevel * 6f).let { kotlin.math.abs(it) }
                val factor = when (mode) {
                    VoiceTutorMode.IDLE -> 0.18f
                    VoiceTutorMode.THINKING -> 0.28f + 0.22f * harmonic
                    else -> (0.22f + smoothedLevel * (0.85f - distFromCenter * 0.10f) + 0.15f * harmonic)
                        .coerceIn(0.18f, 1f)
                }
                val barHeight = size.height * 0.42f * factor
                val x = startX + i * (barWidth + spacing)
                val y = (size.height - barHeight) / 2f

                drawRoundRect(
                    color = accent,
                    topLeft = Offset(x, y),
                    size = Size(barWidth, barHeight),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                )
            }
        }
    }
}
