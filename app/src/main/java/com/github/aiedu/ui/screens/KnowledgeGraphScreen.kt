package com.github.aiedu.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.aiedu.data.Mastery
import com.github.aiedu.data.PhysicsCurriculum
import com.github.aiedu.data.PhysicsNodeSpec
import com.github.aiedu.ui.theme.MasteryHigh
import com.github.aiedu.ui.theme.MasteryLow
import com.github.aiedu.ui.theme.MasteryMid

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KnowledgeGraphScreen(
    masteryList: List<Mastery>,
    activeNodeId: String,
    onSelectNode: (String, String?) -> Unit
) {
    val masteryMap = remember(masteryList) { masteryList.associateBy { it.nodeId } }
    val activeChapter = remember(activeNodeId) { PhysicsCurriculum.getNode(activeNodeId).chapter }
    var expandedChapters by remember(activeChapter) { mutableStateOf(setOf(activeChapter)) }
    var expandedUnits by remember { mutableStateOf(setOf<String>()) }
    var selectedUnit by remember { mutableStateOf<Pair<PhysicsNodeSpec, String?>?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        items(PhysicsCurriculum.chapters, key = { it.id }) { chapter ->
            val chapterNodes = PhysicsCurriculum.nodesInChapter(chapter.id)
            val avgMastery = chapterNodes.map {
                masteryMap[it.id]?.probability ?: PhysicsCurriculum.P_INIT
            }.average()
            val masteredCount = chapterNodes.count {
                (masteryMap[it.id]?.probability ?: PhysicsCurriculum.P_INIT) >= PhysicsCurriculum.MASTERY_THRESHOLD
            }
            val chapterColor = masteryColorFor(avgMastery)
            val isExpanded = chapter.id in expandedChapters

            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(
                    1.dp,
                    if (isExpanded) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                )
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                expandedChapters = if (isExpanded) {
                                    expandedChapters - chapter.id
                                } else {
                                    expandedChapters + chapter.id
                                }
                            }
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(chapter.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    chapter.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Surface(color = chapterColor.copy(alpha = 0.14f), shape = RoundedCornerShape(10.dp)) {
                                Text(
                                    "${"%.0f".format(avgMastery * 100)}%",
                                    color = chapterColor,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                        LinearProgressIndicator(
                            progress = { avgMastery.toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                            color = chapterColor,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                        Text(
                            "$masteredCount/${chapterNodes.size} mục thành thạo • ${if (isExpanded) "Thu gọn" else "Mở nhánh"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    AnimatedVisibility(visible = isExpanded) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            chapterNodes.forEachIndexed { index, spec ->
                                val probability = masteryMap[spec.id]?.probability ?: PhysicsCurriculum.P_INIT
                                val isCurrent = spec.id == activeNodeId
                                val isUnitExpanded = spec.id in expandedUnits

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier.width(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Box(
                                            Modifier
                                                .width(2.dp)
                                                .height(if (index == 0) 10.dp else 22.dp)
                                                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                                        )
                                        Box(
                                            Modifier
                                                .width(14.dp)
                                                .height(2.dp)
                                                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                                        )
                                    }
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { selectedUnit = spec to null },
                                        color = if (isCurrent) {
                                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        border = if (isCurrent) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(7.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    "${spec.id} • ${spec.level}",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                val color = masteryColorFor(probability)
                                                Text(
                                                    "${"%.0f".format(probability * 100)}%",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = color,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                            Text(spec.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                            if (spec.prerequisites.isNotEmpty()) {
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text("Tiên quyết:", style = MaterialTheme.typography.labelSmall)
                                                    spec.prerequisites.forEachIndexed { prerequisiteIndex, prerequisiteId ->
                                                        Text(
                                                            text = prerequisiteId + if (prerequisiteIndex < spec.prerequisites.lastIndex) " →" else "",
                                                            modifier = Modifier.clickable {
                                                                selectedUnit = PhysicsCurriculum.getNode(prerequisiteId) to null
                                                            },
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.primary,
                                                            fontWeight = FontWeight.SemiBold
                                                        )
                                                    }
                                                }
                                            }
                                            Row(
                                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                spec.knowledgeUnits.forEach { unit ->
                                                    Surface(
                                                        modifier = Modifier.clickable { selectedUnit = spec to unit },
                                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                                        shape = RoundedCornerShape(9.dp)
                                                    ) {
                                                        Text(
                                                            unit,
                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            maxLines = 1
                                                        )
                                                    }
                                                }
                                            }
                                            Text(
                                                text = if (isUnitExpanded) "Ẩn nhầm lẫn thường gặp" else "Xem nhầm lẫn thường gặp",
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable {
                                                        expandedUnits = if (isUnitExpanded) expandedUnits - spec.id else expandedUnits + spec.id
                                                    }
                                                    .padding(vertical = 3.dp),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            AnimatedVisibility(visible = isUnitExpanded && spec.misconceptions.isNotEmpty()) {
                                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    spec.misconceptions.forEach { misconception ->
                                                        Text(
                                                            "• $misconception",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selectedUnit?.let { (spec, unit) ->
        val probability = masteryMap[spec.id]?.probability ?: PhysicsCurriculum.P_INIT
        ModalBottomSheet(onDismissRequest = { selectedUnit = null }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    unit ?: spec.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text("${spec.id} • ${"%.0f".format(probability * 100)}% thành thạo", color = masteryColorFor(probability))
                LinearProgressIndicator(
                    progress = { probability.toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
                InspectorSection("Chương", spec.chapter)
                InspectorSection(
                    "Tiên quyết",
                    spec.prerequisites.takeIf { it.isNotEmpty() }?.joinToString(" → ")
                        ?: "Chưa có tiên quyết được khai báo."
                )
                InspectorSection(
                    "Khái niệm chính",
                    buildString {
                        if (!unit.isNullOrBlank()) appendLine(unit)
                        append(spec.keyConcept.ifBlank { spec.knowledgeUnits.firstOrNull().orEmpty() })
                    }.trim()
                )
                spec.validityConditions.takeIf { it.isNotEmpty() }?.let {
                    InspectorSection("Điều kiện áp dụng", it.joinToString("\n"))
                }
                spec.formulas.takeIf { it.isNotEmpty() }?.let {
                    InspectorSection("Công thức liên quan", it.joinToString("\n"))
                }
                spec.misconceptions.takeIf { it.isNotEmpty() }?.let {
                    InspectorSection("Nhầm lẫn cần lưu ý", it.joinToString("\n"))
                }
                Button(
                    onClick = {
                        selectedUnit = null
                        onSelectNode(spec.id, unit)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Hỏi gia sư về mục này")
                }
                OutlinedButton(
                    onClick = { selectedUnit = null },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Đóng")
                }
            }
        }
    }
}

@Composable
private fun InspectorSection(title: String, content: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        Text(content, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun masteryColorFor(prob: Double): Color = when {
    prob >= 0.75 -> MasteryHigh
    prob >= 0.45 -> MasteryMid
    else -> MasteryLow
}
