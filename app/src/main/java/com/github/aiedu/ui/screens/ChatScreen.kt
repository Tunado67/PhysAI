package com.github.aiedu.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.aiedu.data.ChatMessage
import com.github.aiedu.data.ChatMessageSpeaker
import com.github.aiedu.data.FormulaMatcher
import com.github.aiedu.data.Mastery
import com.github.aiedu.data.PhysicsCurriculum
import com.github.aiedu.data.RagFormulaReference
import com.github.aiedu.data.SavedFormula
import com.github.aiedu.data.chatMessageSpeaker
import com.github.aiedu.data.chatMessagesForSession
import com.github.aiedu.data.chronologicalChatMessages
import com.github.aiedu.ui.AppUiState
import com.github.aiedu.ui.components.AppIcons
import com.github.aiedu.ui.components.PhysicsFormattedText
import com.github.aiedu.ui.theme.MasteryHigh
import com.github.aiedu.ui.theme.MasteryLow
import com.github.aiedu.ui.theme.MasteryMid
import com.github.aiedu.ui.theme.TierBadgeBg
import com.github.aiedu.voice.VoiceTutorMode
import com.github.aiedu.voice.VoiceTutorUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    ui: AppUiState,
    messages: List<ChatMessage>,
    masteryList: List<Mastery>,
    voiceState: VoiceTutorUiState,
    onInputChange: (String) -> Unit,
    onSend: (String?) -> Unit,
    onPickGallery: () -> Unit,
    onCaptureCamera: () -> Unit,
    onClearAttachment: () -> Unit,
    onQuickVoiceToText: () -> Unit,
    onOpenLiveVoiceTutor: () -> Unit,
    onToggleSpeakMessage: (ChatMessage) -> Unit,
    onInstallVietnameseTts: () -> Unit = {},
    onDismissTtsWarning: () -> Unit = {},
    onSaveFormula: (RagFormulaReference, Long) -> Unit = { _, _ -> },
    savedFormulas: List<SavedFormula> = emptyList()
) {
    val listState = rememberLazyListState()
    var showAttachSheet by remember { mutableStateOf(false) }

    val timeline = remember(messages, ui.activeSessionId) {
        chronologicalChatMessages(chatMessagesForSession(messages, ui.activeSessionId))
    }
    val activeNode = remember(ui.selectedNode) { PhysicsCurriculum.getNode(ui.selectedNode) }
    val nodeMastery = masteryList.firstOrNull { it.nodeId == ui.selectedNode }
    val latestTutorMsgId = remember(timeline) {
        timeline.lastOrNull { chatMessageSpeaker(it.role) == ChatMessageSpeaker.TUTOR }?.id
    }
    var showTurnDetails by remember(ui.turn) { mutableStateOf(false) }

    LaunchedEffect(timeline.lastOrNull()?.id, ui.loading) {
        if (timeline.isNotEmpty()) {
            listState.animateScrollToItem(timeline.lastIndex)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize()
    ) {
        // Active Node & Mastery mini-strip
        ActiveLessonBanner(
            nodeTitle = activeNode.title,
            nodeId = activeNode.id,
            mastery = nodeMastery
        )
        ui.turn?.takeIf { it.ragRecordIds.isNotEmpty() }?.let { turn ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp)
            ) {
                AssistChip(
                    onClick = { showTurnDetails = !showTurnDetails },
                    label = { Text(if (showTurnDetails) "Ẩn chi tiết lượt" else "Chi tiết lượt") },
                    shape = RoundedCornerShape(12.dp)
                )
                if (showTurnDetails) {
                    Text(
                        text = "Node ${turn.matchedNodeId} • RAG: ${turn.ragRecordIds.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, bottom = 4.dp)
                    )
                }
            }
        }

        if (!voiceState.ttsDiagnosticMessage.isNullOrBlank()) {
            Surface(
                color = MasteryMid.copy(alpha = 0.14f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = voiceState.ttsDiagnosticMessage,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.weight(1f)
                    )
                    if (voiceState.vietnameseVoiceMissing) {
                        Text(
                            text = "Cài giọng Việt",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable(onClick = onInstallVietnameseTts)
                        )
                    }
                    IconButton(onClick = onDismissTtsWarning, modifier = Modifier.size(22.dp)) {
                        Icon(AppIcons.Close, contentDescription = "Đóng cảnh báo", modifier = Modifier.size(14.dp))
                    }
                }
            }
        }

        ui.bannerMessage?.takeIf { it.isNotBlank() }?.let { message ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }

        // Chat Message Stream
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (timeline.isEmpty() && !ui.loading) {
                item(key = "empty_tutor_state") {
                    EmptyTutorState(onPickPrompt = onSend)
                }
            }

            items(timeline, key = { it.id }) { msg ->
                val isTutor = chatMessageSpeaker(msg.role) == ChatMessageSpeaker.TUTOR
                if (isTutor) {
                    TutorMessageBubble(
                        message = msg,
                        isLatestTutor = msg.id == latestTutorMsgId,
                        actionsEnabled = !ui.loading,
                        isSpeakingThis = voiceState.mode == VoiceTutorMode.AI_SPEAKING &&
                            voiceState.activeSpeakingMessageId == msg.id,
                        onToggleSpeak = { onToggleSpeakMessage(msg) },
                        onFollowUpClick = { prompt -> onSend(prompt) },
                        onSaveFormula = onSaveFormula,
                        savedFormulas = savedFormulas
                    )
                } else {
                    UserMessageBubble(
                        message = msg,
                        onSaveFormula = onSaveFormula,
                        savedFormulas = savedFormulas
                    )
                }
            }

            if (ui.loading) {
                item(key = "typing_indicator") {
                    TypingIndicatorBubble()
                }
            }
        }

        // Modern Bottom Composer Bar
        ChatComposerBar(
            input = ui.input,
            loading = ui.loading,
            attachedImageUri = ui.attachedImageUri,
            attachedImageLabel = ui.attachedImageLabel,
            onInputChange = onInputChange,
            onOpenAttach = { showAttachSheet = true },
            onClearAttachment = onClearAttachment,
            onMicClick = onQuickVoiceToText,
            onSendClick = { onSend(null) },
            onLiveVoiceClick = onOpenLiveVoiceTutor,
            modifier = Modifier.imePadding().navigationBarsPadding()
        )
    }

    if (showAttachSheet) {
        ModalBottomSheet(onDismissRequest = { showAttachSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Đính kèm ảnh bài tập Vật lí",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable {
                                showAttachSheet = false
                                onCaptureCamera()
                            },
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(AppIcons.Camera, contentDescription = "Chụp ảnh")
                            Text("Chụp đề bài", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable {
                                showAttachSheet = false
                                onPickGallery()
                            },
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(AppIcons.AddPhoto, contentDescription = "Thư viện")
                            Text("Chọn từ thư viện", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }
}

@Composable
private fun EmptyTutorState(onPickPrompt: (String?) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 52.dp, bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Bắt đầu từ điều bạn đang thắc mắc",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            text = "Hãy gửi câu hỏi hoặc chọn một gợi ý để cùng suy luận từng bước.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        listOf(
            "Giải thích thêm",
            "Cho ví dụ",
            "Kiểm tra đơn vị"
        ).forEach { prompt ->
            AssistChip(
                onClick = { onPickPrompt(prompt) },
                label = { Text(prompt) },
                shape = RoundedCornerShape(14.dp)
            )
        }
    }
}

@Composable
private fun ActiveLessonBanner(
    nodeTitle: String,
    nodeId: String,
    mastery: Mastery?
) {
    val prob = mastery?.probability ?: 0.35
    val masteryColor = when {
        prob >= 0.75 -> MasteryHigh
        prob >= 0.45 -> MasteryMid
        else -> MasteryLow
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "$nodeId • $nodeTitle",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { prob.toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth(0.85f)
                        .height(5.dp)
                        .clip(CircleShape),
                    color = masteryColor,
                    trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                )
            }
            Spacer(Modifier.width(12.dp))
            Surface(
                color = masteryColor.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(
                    text = "Thành thạo ${"%.0f".format(prob * 100)}%",
                    color = masteryColor,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun UserMessageBubble(
    message: ChatMessage,
    onSaveFormula: (RagFormulaReference, Long) -> Unit,
    savedFormulas: List<SavedFormula>
) {
    val cleanDisplay = remember(message.content) {
        message.content.replace(
            Regex("""\n?\[(?:Đã )?đính kèm [^\]]+\]""", RegexOption.IGNORE_CASE),
            ""
        ).trim()
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 6.dp, bottomStart = 20.dp, bottomEnd = 20.dp),
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (!message.attachmentUri.isNullOrBlank()) {
                    AttachmentThumbnail(
                        uriString = message.attachmentUri,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 160.dp)
                            .padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                }
                if (cleanDisplay.isNotEmpty()) {
                    PhysicsFormattedText(
                        text = cleanDisplay,
                        textColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        style = MaterialTheme.typography.bodyLarge,
                        highlightFormulas = message.ragFormulaRefs.map { it.formula }
                    )
                }
                if (message.ragFormulaRefs.isNotEmpty()) {
                    RagFormulaSaveChips(message.ragFormulaRefs, message.id, savedFormulas, onSaveFormula)
                }
            }
        }
    }
}

@Composable
private fun TutorMessageBubble(
    message: ChatMessage,
    isLatestTutor: Boolean,
    actionsEnabled: Boolean,
    isSpeakingThis: Boolean,
    onToggleSpeak: () -> Unit,
    onFollowUpClick: (String) -> Unit,
    onSaveFormula: (RagFormulaReference, Long) -> Unit,
    savedFormulas: List<SavedFormula>
) {
    val shortTier = remember(message.tier) {
        when {
            message.tier.orEmpty().startsWith("T1") -> "T1 • Định hướng"
            message.tier.orEmpty().startsWith("T2") -> "T2 • Phản ví dụ"
            message.tier.orEmpty().startsWith("T3") -> "T3 • Chia bước nhỏ"
            message.tier.orEmpty().startsWith("T4") -> "T4 • Tổng quát hóa"
            else -> "T1"
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // AI Avatar
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "AI",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp),
                tonalElevation = 1.dp,
                modifier = Modifier
                    .weight(1f)
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                        shape = RoundedCornerShape(topStart = 6.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp)
                    )
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Header row: pedagogical badges + speaker button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BadgePill(text = shortTier, bg = TierBadgeBg, fg = Color.White)
                            BadgePill(
                                text = message.targetNodeId ?: message.nodeId,
                                bg = MaterialTheme.colorScheme.secondaryContainer,
                                fg = MaterialTheme.colorScheme.onSurface
                            )
                            BadgePill(
                                text = "Gợi ý ${message.hintCount}/${message.hintCap}" +
                                    (message.rootCauseNodeId?.let { " • Gốc $it" } ?: ""),
                                bg = MaterialTheme.colorScheme.surfaceVariant,
                                fg = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        IconButton(
                            onClick = onToggleSpeak,
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = if (isSpeakingThis) AppIcons.Stop else AppIcons.Speaker,
                                contentDescription = if (isSpeakingThis) "Dừng đọc" else "Đọc câu trả lời",
                                tint = if (isSpeakingThis) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    PhysicsFormattedText(
                        text = message.content,
                        highlightFormulas = message.ragFormulaRefs.map { it.formula }
                    )

                    if (message.ragFormulaRefs.isNotEmpty()) {
                        RagFormulaSaveChips(
                            references = message.ragFormulaRefs,
                            messageId = message.id,
                            savedFormulas = savedFormulas,
                            onSaveFormula = onSaveFormula
                        )
                    }
                }
            }
        }

        // Quick Follow-Up Action Chips under latest AI message
        if (isLatestTutor) {
            Row(
                modifier = Modifier
                    .padding(start = 42.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "Giải thích thêm",
                    "Cho ví dụ",
                    "Kiểm tra đơn vị"
                ).forEach { chipText ->
                    AssistChip(
                        onClick = { onFollowUpClick(chipText) },
                        enabled = actionsEnabled,
                        label = { Text(chipText, style = MaterialTheme.typography.labelMedium) },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                        ),
                        shape = RoundedCornerShape(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun RagFormulaSaveChips(
    references: List<RagFormulaReference>,
    messageId: Long,
    savedFormulas: List<SavedFormula>,
    onSaveFormula: (RagFormulaReference, Long) -> Unit
) {
    val uniqueReferences = remember(references) { FormulaMatcher.deduplicateReferences(references) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        uniqueReferences.forEach { reference ->
            val isSaved = savedFormulas.any { it.matches(reference, messageId) }
            AssistChip(
                onClick = { if (!isSaved) onSaveFormula(reference, messageId) },
                enabled = !isSaved,
                label = {
                    Text(if (isSaved) "Đã lưu" else "Lưu công thức")
                },
                shape = RoundedCornerShape(12.dp)
            )
        }
    }
}

@Composable
private fun BadgePill(text: String, bg: Color, fg: Color) {
    Surface(color = bg, shape = RoundedCornerShape(8.dp)) {
        Text(
            text = text,
            color = fg,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun TypingIndicatorBubble() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Text("AI", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(16.dp)
        ) {
            Text(
                text = "Đang suy nghĩ…",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
            )
        }
    }
}

@Composable
private fun ChatComposerBar(
    input: String,
    loading: Boolean,
    attachedImageUri: String?,
    attachedImageLabel: String?,
    onInputChange: (String) -> Unit,
    onOpenAttach: () -> Unit,
    onClearAttachment: () -> Unit,
    onMicClick: () -> Unit,
    onSendClick: () -> Unit,
    onLiveVoiceClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        tonalElevation = 3.dp,
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AnimatedVisibility(visible = !attachedImageUri.isNullOrBlank()) {
                if (!attachedImageUri.isNullOrBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AttachmentThumbnail(
                            uriString = attachedImageUri,
                            modifier = Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = attachedImageLabel ?: "Ảnh bài tập đính kèm",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Sẽ gửi kèm lời giải thích của em",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = onClearAttachment) {
                            Icon(AppIcons.Close, contentDescription = "Gỡ ảnh")
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(onClick = onOpenAttach, enabled = !loading) {
                    Icon(
                        imageVector = AppIcons.AddPhoto,
                        contentDescription = "Đính kèm ảnh",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                OutlinedTextField(
                    value = input,
                    onValueChange = onInputChange,
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text(
                            text = "Nhập suy luận hoặc câu hỏi…",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    minLines = 1,
                    maxLines = 4,
                    shape = RoundedCornerShape(22.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = Color.Transparent
                    )
                )

                IconButton(onClick = onMicClick, enabled = !loading) {
                    Icon(
                        imageVector = AppIcons.Mic,
                        contentDescription = "Nói nhanh",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }

                val canSend = !loading && (input.isNotBlank() || !attachedImageUri.isNullOrBlank())
                FilledTonalIconButton(
                    onClick = onSendClick,
                    enabled = canSend
                ) {
                    Icon(AppIcons.Send, contentDescription = "Gửi")
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onLiveVoiceClick),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                shape = RoundedCornerShape(14.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(AppIcons.VoiceWave, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Giảng thoại · Có thể ngắt lời", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun AttachmentThumbnail(
    uriString: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, uriString) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(uriString)
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }.getOrNull()
        }
    }

    if (bitmap != null) {
        Image(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = "Ảnh bài tập",
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    } else {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = AppIcons.AddPhoto,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}
