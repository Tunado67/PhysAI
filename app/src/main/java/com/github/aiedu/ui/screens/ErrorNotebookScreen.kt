package com.github.aiedu.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.aiedu.data.ErrorEntry
import com.github.aiedu.ui.theme.MasteryHigh
import com.github.aiedu.ui.theme.MasteryLow
import com.github.aiedu.ui.theme.MasteryMid

@Composable
fun ErrorNotebookScreen(
    errors: List<ErrorEntry>,
    onPracticeError: (ErrorEntry) -> Unit,
    onToggleResolved: (ErrorEntry) -> Unit
) {
    var selectedCategory by remember { mutableStateOf("ALL") }
    var expandedErrorId by remember { mutableStateOf<Long?>(null) }
    val categories = listOf(
        "ALL" to "Tất cả (${errors.size})",
        "CONCEPT_GAP" to "Hổng khái niệm",
        "CONDITION_UNIT_SIGN" to "Điều kiện, đơn vị, dấu",
        "MATH_TRANSFORM" to "Biến đổi toán"
    )

    val filtered = remember(errors, selectedCategory) {
        if (selectedCategory == "ALL") errors
        else errors.filter { it.classification == selectedCategory }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                categories.forEach { (key, label) ->
                    FilterChip(
                        selected = selectedCategory == key,
                        onClick = { selectedCategory = key },
                        label = { Text(label) }
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = if (errors.isEmpty()) {
                            "Chưa có lỗi cần ôn tập."
                        } else {
                            "Không có lỗi trong nhóm này."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }

        items(filtered, key = { it.id }) { entry ->
            val catColor = when (entry.classification) {
                "CONCEPT_GAP" -> MasteryLow
                "CONDITION_UNIT_SIGN" -> MasteryMid
                else -> MaterialTheme.colorScheme.tertiary
            }

            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (entry.resolved) MasteryHigh.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Surface(
                                color = catColor.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = when (entry.classification) {
                                        "CONCEPT_GAP" -> "Hổng khái niệm"
                                        "CONDITION_UNIT_SIGN" -> "Điều kiện, đơn vị, dấu"
                                        "MATH_TRANSFORM" -> "Biến đổi toán"
                                        else -> "Lỗi khác"
                                    },
                                    color = catColor,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        if (entry.resolved) {
                            Surface(
                                color = MasteryHigh.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text(
                                    text = "Đã khắc phục",
                                    color = MasteryHigh,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    Text(
                        text = entry.message,
                        style = MaterialTheme.typography.bodyMedium
                    )

                    Text(
                        text = "Node ${entry.nodeId}" +
                            (entry.rootCauseNodeId?.let { " • Gốc: $it" } ?: ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Text(
                        text = if (expandedErrorId == entry.id) "Ẩn chẩn đoán" else "Chi tiết chẩn đoán",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable {
                            expandedErrorId = if (expandedErrorId == entry.id) null else entry.id
                        }
                    )
                    if (expandedErrorId == entry.id) {
                        Text(
                            text = "Phân loại: ${entry.classification}" +
                                (entry.errorCode?.let { " • Mã: $it" } ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onPracticeError(entry) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Ôn lỗi")
                        }
                        OutlinedButton(
                            onClick = { onToggleResolved(entry) },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(if (entry.resolved) "Mở lại" else "Đã hiểu")
                        }
                    }
                }
            }
        }
    }
}
