package com.github.aiedu.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.github.aiedu.data.ByokConfig
import com.github.aiedu.data.ConnectionMode
import com.github.aiedu.data.ConnectionStatus
import com.github.aiedu.data.local.OfflineModelSettings
import com.github.aiedu.ui.theme.MasteryHigh
import java.io.File

@Composable
fun SettingsScreen(
    config: ByokConfig,
    connectionStatus: ConnectionStatus,
    testingConnection: Boolean,
    offlineModelSettings: OfflineModelSettings,
    offlineModelBusy: Boolean,
    offlineModelReadiness: String,
    bannerMessage: String?,
    onSaveAndTest: (ByokConfig) -> Unit,
    onImportOfflineModel: () -> Unit,
    onBrowseOfflineModels: () -> Unit,
    onOfflineModelEnabledChange: (Boolean) -> Unit,
    onRemoveOfflineModel: () -> Unit
) {
    var provider by remember(config) { mutableStateOf(config.provider) }
    var baseUrl by remember(config) { mutableStateOf(config.baseUrl) }
    var model by remember(config) { mutableStateOf(config.model) }
    var apiKey by remember(config) { mutableStateOf(config.apiKey) }

    val statusColor = when (connectionStatus.mode) {
        ConnectionMode.ON_DEVICE -> MasteryHigh
        ConnectionMode.BYOK_DIRECT -> MaterialTheme.colorScheme.primary
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = statusColor.copy(alpha = 0.10f)),
                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(color = statusColor, shape = RoundedCornerShape(8.dp)) {
                            Text(
                                text = if (connectionStatus.mode == ConnectionMode.BYOK_DIRECT) "BYOK" else "Offline",
                                color = MaterialTheme.colorScheme.onPrimary,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Text(
                        text = if (testingConnection) {
                            bannerMessage ?: "Đang lưu và kiểm tra kết nối BYOK…"
                        } else {
                            bannerMessage ?: connectionStatus.detail
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Offline LLM (tùy chọn)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = "Model chạy hoàn toàn trên thiết bị. Chỉ nhập model LiteRT-LM (.litertlm); GGUF chưa được runtime này hỗ trợ.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (offlineModelSettings.hasModel) {
                            "Model: ${File(offlineModelSettings.modelPath).name}"
                        } else {
                            "Chưa có model được nhập."
                        },
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        text = offlineModelReadiness,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Dùng model local", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = offlineModelSettings.enabled,
                            enabled = offlineModelSettings.hasModel && !offlineModelBusy,
                            onCheckedChange = onOfflineModelEnabledChange
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onImportOfflineModel,
                            enabled = !offlineModelBusy,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(if (offlineModelBusy) "Đang nhập model…" else "Nhập model")
                        }
                        OutlinedButton(
                            onClick = onBrowseOfflineModels,
                            enabled = !offlineModelBusy,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Duyệt & tải model")
                        }
                        if (offlineModelSettings.hasModel) {
                            OutlinedButton(
                                onClick = onRemoveOfflineModel,
                                enabled = !offlineModelBusy,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Gỡ")
                            }
                        }
                    }
                    Text(
                        text = "Danh mục có model gọn và model STEM 2B–4B; model lớn chỉ bật khi đủ RAM tổng và RAM trống. " +
                            "Nếu thiếu bộ nhớ hoặc model không tải được, ứng dụng giữ Socratic + RAG cục bộ.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Nhà cung cấp (tùy chọn)", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !provider.contains("Gemini", ignoreCase = true),
                        onClick = {
                            provider = "OpenAI-compatible"
                            if (baseUrl.contains("generativelanguage")) {
                                baseUrl = "https://api.openai.com/v1/"
                                model = "gpt-4o-mini"
                            }
                        },
                        label = { Text("Tương thích OpenAI") }
                    )
                    FilterChip(
                        selected = provider.contains("Gemini", ignoreCase = true),
                        onClick = {
                            provider = "Gemini"
                            baseUrl = "https://generativelanguage.googleapis.com/v1beta/"
                            if (model.startsWith("gpt")) model = "gemini-2.0-flash"
                        },
                        label = { Text("Google Gemini") }
                    )
                }
            }
        }

        item {
            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Địa chỉ API") },
                singleLine = true
            )
        }

        item {
            OutlinedTextField(
                value = model,
                onValueChange = { model = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Model") },
                singleLine = true
            )
        }

        item {
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("API key (để trống = Offline)") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true
            )
        }

        item {
            Button(
                onClick = {
                    onSaveAndTest(
                        ByokConfig(
                            provider = provider,
                            baseUrl = baseUrl,
                            model = model,
                            apiKey = apiKey
                        )
                    )
                },
                enabled = !testingConnection,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                if (testingConnection) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                        Text("Đang lưu & kiểm tra BYOK…")
                    }
                } else {
                    Text("Lưu & kiểm tra kết nối")
                }
            }
        }
    }
}
