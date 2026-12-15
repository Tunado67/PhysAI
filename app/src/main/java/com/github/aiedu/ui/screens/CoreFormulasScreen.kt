package com.github.aiedu.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.aiedu.data.PhysicsCurriculum
import com.github.aiedu.data.SavedFormula
import com.github.aiedu.ui.components.AppIcons
import com.github.aiedu.ui.components.PhysicsFormattedText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoreFormulasScreen(
    formulas: List<SavedFormula>,
    onRemove: (SavedFormula) -> Unit
) {
    var selectedFormula by remember { mutableStateOf<SavedFormula?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (formulas.isEmpty()) {
            item {
                Text(
                    text = "Chưa có công thức được lưu.",
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        items(formulas, key = { it.key }) { formula ->
            Card(
                modifier = Modifier.fillMaxWidth().clickable { selectedFormula = formula },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PhysicsFormattedText(
                            text = "$$${formula.formula}$$",
                            style = MaterialTheme.typography.titleMedium,
                            highlightFormulas = listOf(formula.formula)
                        )
                        Text(
                            text = "${formula.nodeId} • Nhấn để xem giải thích",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { onRemove(formula) }) {
                        Icon(AppIcons.Close, contentDescription = "Xóa công thức đã lưu")
                    }
                }
            }
        }
    }

    selectedFormula?.let { formula ->
        val node = remember(formula.nodeId) { PhysicsCurriculum.getNode(formula.nodeId) }
        val matchingMetadata = node.formulaMetadata.filter {
            it.contains(formula.formula, ignoreCase = true)
        }.ifEmpty { node.formulaMetadata }

        ModalBottomSheet(onDismissRequest = { selectedFormula = null }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(node.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                PhysicsFormattedText(
                    text = "$$${formula.formula}$$",
                    style = MaterialTheme.typography.headlineSmall,
                    highlightFormulas = listOf(formula.formula)
                )
                FormulaDetailSection(
                    "Ký hiệu và đơn vị SI",
                    matchingMetadata.joinToString("\n").ifBlank {
                        "Tham chiếu dữ liệu công thức cục bộ của ${formula.nodeId}: ${formula.formula}"
                    }
                )
                FormulaDetailSection(
                    "Khái niệm",
                    node.keyConcept.ifBlank { "Mối quan hệ vật lí được mô tả bởi công thức này." }
                )
                FormulaDetailSection(
                    "Điều kiện áp dụng",
                    node.validityConditions.joinToString("\n").ifBlank {
                        "Xác định đúng mô hình vật lí và kiểm tra điều kiện của đề bài trước khi thay số."
                    }
                )
                FormulaDetailSection(
                    "Cách áp dụng",
                    node.exampleSteps.takeIf { it.isNotEmpty() }?.mapIndexed { index, step ->
                        "${index + 1}. $step"
                    }?.joinToString("\n") ?: listOf(
                        "Liệt kê đại lượng đã biết và đại lượng cần tìm.",
                        "Đổi các đại lượng về đơn vị SI rồi chọn biểu thức phù hợp.",
                        "Thay số, kiểm tra dấu và đơn vị của kết quả."
                    ).joinToString("\n")
                )
                FormulaDetailSection(
                    "Dấu và lỗi đơn vị cần tránh",
                    node.commonTraps.joinToString("\n").ifBlank {
                        "Giữ nhất quán quy ước dấu; đổi nhiệt độ sang kelvin khi dùng định luật khí; kiểm tra thứ nguyên hai vế."
                    }
                )
                FormulaDetailSection("Ví dụ áp dụng", node.sampleQuestionStem)
            }
        }
    }
}

@Composable
private fun FormulaDetailSection(title: String, content: String) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(content, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
