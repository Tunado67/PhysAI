package com.github.aiedu.data.offline

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import java.util.Locale
import kotlin.math.roundToInt

data class OfflineModel(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val minRamMb: Int,
    val recommendedTier: String,
    val downloadUrl: String,
    val sha256: String? = null,
    val notesVi: String,
    val paramBillions: Double? = null,
    val requiresLoginOrToken: Boolean = true,
    val minAvailableRamMb: Int? = null,
    val stemSubjects: List<String>? = null,
    val stemRecommendation: String? = null
)

data class DeviceMemory(
    val availableRamMb: Int,
    val totalRamMb: Int,
    val lowMemory: Boolean
)

data class ModelMemoryRequirements(
    val minTotalRamMb: Int,
    val minAvailableRamMb: Int
)

enum class ModelCatalogFilter {
    ALL,
    SUITABLE,
    INSTALLED
}

object OfflineModelCatalogParser {
    private val gson = Gson()

    fun parse(json: String): List<OfflineModel> {
        val entries = try {
            JsonParser.parseString(json).asJsonArray
        } catch (error: JsonParseException) {
            throw IllegalArgumentException("Danh mục model không đúng định dạng JSON.", error)
        } catch (error: IllegalStateException) {
            throw IllegalArgumentException("Danh mục model phải là một mảng JSON.", error)
        }

        val models = entries.map { entry ->
            require(entry.isJsonObject) { "Mỗi model trong danh mục phải là một đối tượng JSON." }
            val loginFlag = entry.asJsonObject.get("requiresLoginOrToken")
            require(loginFlag != null && loginFlag.isJsonPrimitive && loginFlag.asJsonPrimitive.isBoolean) {
                "Mỗi model phải khai báo requiresLoginOrToken là true hoặc false."
            }
            gson.fromJson(entry, OfflineModel::class.java)
        }
        require(models.isNotEmpty()) { "Danh mục model đang trống." }
        require(models.map { it.id }.toSet().size == models.size) { "Danh mục có mã model trùng nhau." }
        models.forEach(::validate)
        return models
    }

    private fun validate(model: OfflineModel) {
        require(model.id.matches(Regex("[a-zA-Z0-9._-]{1,80}"))) { "Mã model không hợp lệ." }
        require(model.name.isNotBlank()) { "Tên model không được để trống." }
        require(model.sizeBytes in 1L..MAX_MODEL_BYTES) { "Dung lượng model không hợp lệ." }
        require(model.minRamMb > 0) { "Mức RAM tối thiểu không hợp lệ." }
        require(model.minAvailableRamMb == null || model.minAvailableRamMb > 0) {
            "Mức RAM trống tối thiểu không hợp lệ."
        }
        require(model.stemSubjects == null || model.stemSubjects.all(String::isNotBlank)) {
            "Danh sách môn STEM của model không hợp lệ."
        }
        require(model.stemRecommendation == null || model.stemRecommendation.isNotBlank()) {
            "Gợi ý STEM của model không được để trống."
        }
        require(model.recommendedTier.isNotBlank() && model.notesVi.isNotBlank()) {
            "Thông tin gợi ý model không được để trống."
        }
        require(model.paramBillions == null || (model.paramBillions.isFinite() && model.paramBillions > 0.0)) {
            "Số tham số của model không hợp lệ."
        }
        val url = java.net.URL(model.downloadUrl)
        require(url.protocol == "https" && url.host.isNotBlank() && url.path.endsWith(".litertlm", ignoreCase = true)) {
            "Đường dẫn model phải là HTTPS và trỏ tới tệp .litertlm."
        }
        require(model.sha256.isNullOrBlank() || model.sha256.matches(Regex("[a-fA-F0-9]{64}"))) {
            "Mã SHA-256 của model không hợp lệ."
        }
    }

    private const val MAX_MODEL_BYTES = 5_000_000_000L
}

object OfflineModelCatalog {
    private const val MIN_DEVICE_RAM_MB = 3072
    private const val MIN_AVAILABLE_RAM_MB = 1200

    fun memoryRequirements(model: OfflineModel?, modelSizeBytes: Long = model?.sizeBytes ?: 0L) =
        if (model != null) {
            ModelMemoryRequirements(
                minTotalRamMb = maxOf(MIN_DEVICE_RAM_MB, model.minRamMb),
                minAvailableRamMb = maxOf(MIN_AVAILABLE_RAM_MB, model.minAvailableRamMb ?: MIN_AVAILABLE_RAM_MB)
            )
        } else {
            val sizeRequirements = when {
                modelSizeBytes >= 4_000_000_000L -> ModelMemoryRequirements(14_336, 6_144)
                modelSizeBytes >= 2_300_000_000L -> ModelMemoryRequirements(10_240, 4_096)
                modelSizeBytes >= 1_600_000_000L -> ModelMemoryRequirements(8_192, 3_072)
                modelSizeBytes >= 1_000_000_000L -> ModelMemoryRequirements(6_144, 2_500)
                modelSizeBytes >= 600_000_000L -> ModelMemoryRequirements(4_096, 1_800)
                else -> ModelMemoryRequirements(MIN_DEVICE_RAM_MB, MIN_AVAILABLE_RAM_MB)
            }
            ModelMemoryRequirements(
                minTotalRamMb = maxOf(MIN_DEVICE_RAM_MB, sizeRequirements.minTotalRamMb),
                minAvailableRamMb = maxOf(MIN_AVAILABLE_RAM_MB, sizeRequirements.minAvailableRamMb)
            )
        }

    fun isSuitable(model: OfflineModel, memory: DeviceMemory): Boolean {
        val requirements = memoryRequirements(model)
        return !memory.lowMemory &&
            memory.totalRamMb >= requirements.minTotalRamMb &&
            memory.availableRamMb >= requirements.minAvailableRamMb
    }

    fun parameterSizeLabel(paramBillions: Double): String =
        if (paramBillions < 0.5) {
            "${(paramBillions * 1000).roundToInt()}M"
        } else {
            "${String.format(Locale.ROOT, "%.1f", paramBillions).trimEnd('0').trimEnd('.')}B"
        }

    fun filter(
        models: List<OfflineModel>,
        query: String,
        filter: ModelCatalogFilter,
        memory: DeviceMemory,
        installedModelId: String?,
        atMost2B: Boolean = false,
        noLoginRequired: Boolean = false
    ): List<OfflineModel> {
        val normalizedQuery = query.trim()
        return models.filter { model ->
            val matchesQuery = normalizedQuery.isBlank() ||
                model.name.contains(normalizedQuery, ignoreCase = true) ||
                model.notesVi.contains(normalizedQuery, ignoreCase = true) ||
                model.id.contains(normalizedQuery, ignoreCase = true)
            val matchesParameterSize = !atMost2B || model.paramBillions?.let {
                it <= MAX_FILTER_PARAMETERS_BILLIONS
            } == true
            val matchesLoginRequirement = !noLoginRequired || !model.requiresLoginOrToken
            matchesQuery && matchesParameterSize && matchesLoginRequirement && when (filter) {
                ModelCatalogFilter.ALL -> true
                ModelCatalogFilter.SUITABLE -> isSuitable(model, memory)
                ModelCatalogFilter.INSTALLED -> model.id == installedModelId
            }
        }
    }

    private const val MAX_FILTER_PARAMETERS_BILLIONS = 2.0
}

data class ModelDownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long
) {
    val percent: Int
        get() = if (totalBytes <= 0L) 0 else
            ((downloadedBytes.coerceAtMost(totalBytes) * 100) / totalBytes).toInt()
}

enum class ModelDownloadStatus {
    IDLE,
    DOWNLOADING,
    PAUSED,
    FAILED,
    COMPLETE
}

data class ModelDownloadUiState(
    val modelId: String? = null,
    val progress: ModelDownloadProgress = ModelDownloadProgress(0, 0),
    val status: ModelDownloadStatus = ModelDownloadStatus.IDLE,
    val message: String? = null
)
