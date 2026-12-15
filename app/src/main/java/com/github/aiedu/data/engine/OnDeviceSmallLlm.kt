package com.github.aiedu.data.engine

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.github.aiedu.data.offline.DeviceMemory
import com.github.aiedu.data.offline.OfflineModel
import com.github.aiedu.data.offline.OfflineModelCatalog
import com.github.aiedu.data.TurnDiagnosticContext
import com.github.aiedu.data.TurnDiagnostics
import java.io.File
import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeout

data class SmallLlmReadiness(
    val canRun: Boolean,
    val detail: String
)

fun interface SmallLlmInference {
    suspend fun generate(
        modelPath: String,
        prompt: String,
        model: OfflineModel?,
        diagnostics: TurnDiagnosticContext?
    ): String
}

class OnDeviceSmallLlm(private val context: Context) : SmallLlmInference {
    private val mutex = Mutex()
    private var loadedPath: String? = null
    private var engine: Engine? = null

    fun readiness(model: OfflineModel? = null, modelSizeBytes: Long = 0L): SmallLlmReadiness {
        val memory = deviceMemory()
        val requirements = OfflineModelCatalog.memoryRequirements(model, modelSizeBytes)
        if (memory.lowMemory || memory.totalRamMb < requirements.minTotalRamMb) {
            return SmallLlmReadiness(
                false,
                "Model này cần ít nhất ${requirements.minTotalRamMb} MB RAM tổng; gia sư local vẫn hoạt động bình thường."
            )
        }
        if (memory.availableRamMb < requirements.minAvailableRamMb) {
            return SmallLlmReadiness(
                false,
                "Model này cần ít nhất ${requirements.minAvailableRamMb} MB RAM trống; hãy đóng ứng dụng khác rồi thử lại."
            )
        }
        return SmallLlmReadiness(true, "Bộ nhớ thiết bị phù hợp cho suy luận local.")
    }

    fun deviceMemory(): DeviceMemory {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        return DeviceMemory(
            availableRamMb = (memory.availMem / BYTES_PER_MB).toInt(),
            totalRamMb = (memory.totalMem / BYTES_PER_MB).toInt(),
            lowMemory = memory.lowMemory
        )
    }

    suspend fun importModel(uri: Uri): String = withContext(Dispatchers.IO) {
        val name = queryDisplayName(uri)
        require(name.endsWith(".litertlm", ignoreCase = true)) {
            "Chọn model LiteRT-LM có đuôi .litertlm; GGUF chưa được runtime này hỗ trợ."
        }

        val directory = File(context.filesDir, MODEL_DIRECTORY)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Không thể tạo thư mục lưu model.")
        }
        val destination = File(directory, "model_${System.currentTimeMillis()}.litertlm")
        val temporary = File(directory, "${destination.name}.partial")
        try {
            val availableBytes = directory.usableSpace
            if (availableBytes < MIN_FREE_SPACE_BYTES) {
                throw IOException("Không đủ dung lượng trống để nhập model.")
            }
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Không thể đọc model đã chọn.")
            input.use { source ->
                temporary.outputStream().buffered().use { output ->
                    val buffer = ByteArray(COPY_BUFFER_SIZE)
                    var copied = 0L
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        copied += read
                        if (copied > MAX_MODEL_BYTES) {
                            throw IOException("Model vượt quá giới hạn 5 GB.")
                        }
                        if (directory.usableSpace < read + MIN_FREE_SPACE_BYTES) {
                            throw IOException("Không còn đủ dung lượng trống để hoàn tất nhập model.")
                        }
                        output.write(buffer, 0, read)
                    }
                    if (copied == 0L) throw IOException("Model đã chọn rỗng.")
                    if (directory.usableSpace < MIN_FREE_SPACE_BYTES) {
                        throw IOException("Không còn đủ dung lượng trống để hoàn tất nhập model.")
                    }
                }
            }
            if (!temporary.renameTo(destination)) {
                throw IOException("Không thể hoàn tất lưu model.")
            }
            destination.absolutePath
        } catch (error: Exception) {
            temporary.delete()
            destination.delete()
            throw error
        }
    }

    override suspend fun generate(
        modelPath: String,
        prompt: String,
        model: OfflineModel?,
        diagnostics: TurnDiagnosticContext?
    ): String = mutex.withLock {
        withContext(Dispatchers.IO) {
            val modelFile = File(modelPath)
            val modelId = modelFile.nameWithoutExtension
            val initializationStartedAt = SystemClock.elapsedRealtime()
            val needsInitialization = loadedPath != modelFile.absolutePath
            diagnostics?.let {
                TurnDiagnostics.logModelInitialization(
                    context,
                    it,
                    modelId,
                    if (needsInitialization) "initializing" else "already_initialized"
                )
            }
            try {
                require(modelFile.isFile && modelFile.extension.equals("litertlm", ignoreCase = true)) {
                    "Model local không còn hợp lệ."
                }
                if (needsInitialization) {
                    val readiness = readiness(model, modelFile.length())
                    check(readiness.canRun) { readiness.detail }
                } else {
                    check(!deviceMemory().lowMemory) {
                        "Thiết bị đang thiếu bộ nhớ; gia sư cục bộ sẽ dùng phản hồi dự phòng."
                    }
                }
                if (needsInitialization) {
                    engine?.close()
                    engine = null
                    loadedPath = null
                    val initializedEngine = Engine(
                        EngineConfig(
                            modelPath = modelFile.absolutePath,
                            backend = Backend.CPU(),
                            maxNumTokens = MAX_CONTEXT_TOKENS,
                            cacheDir = context.cacheDir.absolutePath
                        )
                    )
                    initializedEngine.initialize()
                    engine = initializedEngine
                    loadedPath = modelFile.absolutePath
                    diagnostics?.let {
                        TurnDiagnostics.logModelInitialization(
                            context,
                            it,
                            modelId,
                            "initialized",
                            TurnDiagnostics.elapsedMs(initializationStartedAt)
                        )
                    }
                } else {
                    diagnostics?.let {
                        TurnDiagnostics.logModelInitialization(
                            context,
                            it,
                            modelId,
                            "ready_reused",
                            TurnDiagnostics.elapsedMs(initializationStartedAt)
                        )
                    }
                }
            } catch (error: Exception) {
                diagnostics?.let {
                    TurnDiagnostics.logModelInitialization(
                        context,
                        it,
                        modelId,
                        "failed",
                        TurnDiagnostics.elapsedMs(initializationStartedAt),
                        error
                    )
                }
                throw error
            }

            val currentEngine = checkNotNull(engine) { "Model local chưa được khởi tạo." }
            val config = ConversationConfig(
                systemInstruction = Contents.of(SmallLlmPromptBuilder.SYSTEM_INSTRUCTION),
                samplerConfig = SamplerConfig(topK = 30, topP = 0.9, temperature = 0.5),
                thinkingConfig = ThinkingConfig(enableThinking = false)
            )
            val invocationStartedAt = SystemClock.elapsedRealtime()
            diagnostics?.let { TurnDiagnostics.logModelInvocation(context, it, "started") }
            try {
                val response = currentEngine.createConversation(config).use { conversation ->
                    withTimeout(INFERENCE_TIMEOUT_MS) {
                        conversation.sendMessage(prompt).toString().trim().take(MAX_RESPONSE_CHARACTERS)
                    }
                }
                check(response.isNotBlank()) { "Model local không tạo được phản hồi." }
                diagnostics?.let {
                    TurnDiagnostics.logModelInvocation(
                        context,
                        it,
                        "completed",
                        TurnDiagnostics.elapsedMs(invocationStartedAt),
                        response.length
                    )
                }
                response
            } catch (error: TimeoutCancellationException) {
                runCatching {
                    engine?.close()
                    engine = null
                    loadedPath = null
                }
                diagnostics?.let {
                    TurnDiagnostics.logModelInvocation(
                        context,
                        it,
                        "failed",
                        TurnDiagnostics.elapsedMs(invocationStartedAt),
                        error = error
                    )
                }
                throw error
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                runCatching {
                    engine?.close()
                    engine = null
                    loadedPath = null
                }
                diagnostics?.let {
                    TurnDiagnostics.logModelInvocation(
                        context,
                        it,
                        "failed",
                        TurnDiagnostics.elapsedMs(invocationStartedAt),
                        error = error
                    )
                }
                throw error
            }
        }
    }

    suspend fun unload() = mutex.withLock {
        withContext(Dispatchers.IO) {
            engine?.close()
            engine = null
            loadedPath = null
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) return cursor.getString(index)
                }
            }
        return uri.lastPathSegment.orEmpty()
    }

    companion object {
        private const val MODEL_DIRECTORY = "offline-models"
        private const val COPY_BUFFER_SIZE = 64 * 1024
        private const val MAX_MODEL_BYTES = 5_000_000_000L
        private const val MIN_FREE_SPACE_BYTES = 128L * 1024 * 1024
        private const val MAX_CONTEXT_TOKENS = 1536
        private const val MAX_RESPONSE_CHARACTERS = 2400
        private const val INFERENCE_TIMEOUT_MS = 90_000L
        private const val BYTES_PER_MB = 1024L * 1024L
    }
}
