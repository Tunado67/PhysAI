package com.github.aiedu.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.aiedu.data.local.OfflineModelSettings
import com.github.aiedu.data.offline.ModelCatalogFilter
import com.github.aiedu.data.offline.ModelDownloadStatus
import com.github.aiedu.data.offline.OfflineModel
import com.github.aiedu.data.offline.OfflineModelCatalog
import com.github.aiedu.data.offline.DeviceMemory
import com.github.aiedu.ui.OfflineModelsUiState
import java.io.File

@Composable
fun OfflineModelCatalogScreen(
    state: OfflineModelsUiState,
    modelSettings: OfflineModelSettings,
    modelBusy: Boolean,
    onBack: () -> Unit,
    onRefreshCatalog: (String) -> Unit,
    onDownload: (OfflineModel) -> Unit,
    onCancelDownload: () -> Unit,
    onEnableModel: (Boolean) -> Unit,
    onRemoveModel: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var remoteUrl by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(ModelCatalogFilter.ALL) }
    var atMost2B by remember { mutableStateOf(false) }
    var noLoginRequired by remember { mutableStateOf(false) }
    val installedId = modelSettings.modelPath
        .takeIf { modelSettings.hasModel }
        ?.let { File(it).nameWithoutExtension }
    val visibleModels = OfflineModelCatalog.filter(
        models = state.models,
        query = query,
        filter = selectedFilter,
        memory = state.memory,
        installedModelId = installedId,
        atMost2B = atMost2B,
        noLoginRequired = noLoginRequired
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            OutlinedButton(onClick = onBack, shape = RoundedCornerShape(12.dp)) {
                Text("Quay lại cài đặt")
            }
        }
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("Bộ nhớ thiết bị", fontWeight = FontWeight.Bold)
                    Text("RAM trống ${state.memory.availableRamMb} MB / tổng ${state.memory.totalRamMb} MB")
                    Text(
                        "Chỉ tải khi có Wi-Fi và đủ dung lượng. Model mới sẽ thay model đang đăng ký.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Tìm model") },
                singleLine = true
            )
        }
        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    ModelCatalogFilter.ALL to "Tất cả",
                    ModelCatalogFilter.SUITABLE to "Phù hợp máy này",
                    ModelCatalogFilter.INSTALLED to "Đã cài"
                ).forEach { (filter, label) ->
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { selectedFilter = filter },
                        label = { Text(label) }
                    )
                }
                FilterChip(
                    selected = atMost2B,
                    onClick = { atMost2B = !atMost2B },
                    label = { Text("<= 2B") }
                )
                FilterChip(
                    selected = noLoginRequired,
                    onClick = { noLoginRequired = !noLoginRequired },
                    label = { Text("Không cần đăng nhập") }
                )
            }
        }
        item {
            OutlinedTextField(
                value = remoteUrl,
                onValueChange = { remoteUrl = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("URL JSON danh mục (tùy chọn)") },
                singleLine = true
            )
            OutlinedButton(
                onClick = { onRefreshCatalog(remoteUrl) },
                enabled = remoteUrl.isNotBlank() && !state.loading,
                modifier = Modifier.padding(top = 6.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                if (state.loading) {
                    CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp), strokeWidth = 2.dp)
                }
                Text(if (state.loading) "Đang làm mới…" else "Làm mới danh mục")
            }
        }
        state.message?.let { message ->
            item {
                Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (state.models.isEmpty() && state.loading) {
            item { CircularProgressIndicator() }
        }
        if (visibleModels.isEmpty() && !state.loading) {
            item {
                Text("Không tìm thấy model phù hợp với bộ lọc.")
            }
        }
        items(visibleModels, key = { it.id }) { model ->
            ModelCatalogCard(
                model = model,
                memory = state.memory,
                isInstalled = model.id == installedId,
                isActive = model.id == installedId && modelSettings.enabled,
                busy = modelBusy,
                downloadState = state.download.takeIf {
                    it.modelId == model.id && (it.status != ModelDownloadStatus.COMPLETE || model.id == installedId)
                },
                onDownload = { onDownload(model) },
                onCancelDownload = onCancelDownload,
                onEnableModel = { onEnableModel(true) },
                onDisableModel = { onEnableModel(false) },
                onRemoveModel = onRemoveModel
            )
        }
    }
}

@Composable
private fun ModelCatalogCard(
    model: OfflineModel,
    memory: DeviceMemory,
    isInstalled: Boolean,
    isActive: Boolean,
    busy: Boolean,
    downloadState: com.github.aiedu.data.offline.ModelDownloadUiState?,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onEnableModel: () -> Unit,
    onDisableModel: () -> Unit,
    onRemoveModel: () -> Unit
) {
    val suitable = OfflineModelCatalog.isSuitable(model, memory)
    val status = downloadState?.status ?: ModelDownloadStatus.IDLE
    Card(shape = RoundedCornerShape(16.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(model.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                model.paramBillions?.let { size ->
                    "${OfflineModelCatalog.parameterSizeLabel(size)} · ${if (size <= 2.0) "<= 2B" else "> 2B"}"
                } ?: "Chưa rõ số tham số",
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                if (model.requiresLoginOrToken) "Cần tài khoản / Token" else "Không cần đăng nhập",
                color = if (model.requiresLoginOrToken) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
                style = MaterialTheme.typography.labelMedium
            )
            Text(
                buildString {
                    append("${formatSize(model.sizeBytes)} • RAM tổng tối thiểu ${model.minRamMb} MB")
                    model.minAvailableRamMb?.let { append(" • RAM trống tối thiểu $it MB") }
                    append(" • ${model.recommendedTier}")
                },
                style = MaterialTheme.typography.labelMedium
            )
            Text(model.notesVi, style = MaterialTheme.typography.bodySmall)
            model.stemSubjects?.takeIf { it.isNotEmpty() }?.let { subjects ->
                Text(
                    "STEM: ${subjects.joinToString(" · ")}",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            model.stemRecommendation?.let { recommendation ->
                Text(recommendation, style = MaterialTheme.typography.bodySmall)
            }
            Text(
                if (suitable) "Phù hợp với bộ nhớ hiện tại" else "Không khuyến nghị cho bộ nhớ hiện tại",
                color = if (suitable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelMedium
            )
            if (status == ModelDownloadStatus.DOWNLOADING) {
                val progress = downloadState?.progress
                LinearProgressIndicator(
                    progress = { (progress?.percent ?: 0) / 100f },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "${progress?.percent ?: 0}% • ${formatSize(progress?.downloadedBytes ?: 0L)} / " +
                        formatSize(progress?.totalBytes ?: model.sizeBytes),
                    style = MaterialTheme.typography.labelSmall
                )
            }
            downloadState?.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    status == ModelDownloadStatus.DOWNLOADING -> OutlinedButton(
                        onClick = onCancelDownload,
                        enabled = !busy,
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("Hủy tải") }
                    isInstalled && isActive -> OutlinedButton(
                        onClick = onDisableModel,
                        enabled = !busy,
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("Đang sử dụng · Tắt") }
                    isInstalled -> Button(
                        onClick = onEnableModel,
                        enabled = !busy && suitable,
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("Bật model") }
                    status == ModelDownloadStatus.PAUSED || status == ModelDownloadStatus.FAILED -> Button(
                        onClick = onDownload,
                        enabled = !busy,
                        shape = RoundedCornerShape(12.dp)
                    ) { Text(if (status == ModelDownloadStatus.PAUSED) "Tiếp tục tải" else "Thử tải lại") }
                    else -> Button(
                        onClick = onDownload,
                        enabled = !busy && suitable,
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("Tải & cài đặt") }
                }
                if (isInstalled) {
                    OutlinedButton(
                        onClick = onRemoveModel,
                        enabled = !busy,
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("Gỡ") }
                }
            }
        }
    }
}

private fun formatSize(bytes: Long): String =
    String.format(java.util.Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0))
