package com.github.aiedu.ui

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.github.aiedu.data.AppContainer
import com.github.aiedu.data.ByokConfig
import com.github.aiedu.data.ChatMessage
import com.github.aiedu.data.chatMessagesForSession
import com.github.aiedu.data.ConnectionMode
import com.github.aiedu.data.ConnectionStatus
import com.github.aiedu.data.ConversationSummary
import com.github.aiedu.data.ErrorEntry
import com.github.aiedu.data.FormulaMatcher
import com.github.aiedu.data.InterruptedLectureContext
import com.github.aiedu.data.LearningRepository
import com.github.aiedu.data.LearningTurnRequest
import com.github.aiedu.data.LearningTurnResponse
import com.github.aiedu.data.Mastery
import com.github.aiedu.data.PhysicsCurriculum
import com.github.aiedu.data.RagFormulaReference
import com.github.aiedu.data.SavedFormula
import com.github.aiedu.data.local.SecureSettings
import com.github.aiedu.data.local.OfflineModelSettings
import com.github.aiedu.data.offline.ModelDownloadProgress
import com.github.aiedu.data.offline.ModelDownloadStatus
import com.github.aiedu.data.offline.ModelDownloadUiState
import com.github.aiedu.data.offline.DeviceMemory
import com.github.aiedu.data.offline.OfflineModel
import com.github.aiedu.data.offline.OfflineModelCatalog
import com.github.aiedu.data.offline.OfflineModelCatalogSource
import com.github.aiedu.data.offline.OfflineModelDownloader
import com.github.aiedu.data.offline.ModelDownloadFileStore
import com.github.aiedu.voice.VoiceTutorController
import com.github.aiedu.voice.VoiceTutorUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class AppDestination {
    CHAT,
    GRAPH,
    ERRORS,
    FORMULAS,
    SETTINGS,
    BROWSE_MODELS
}

data class OfflineModelsUiState(
    val models: List<OfflineModel> = emptyList(),
    val memory: DeviceMemory = DeviceMemory(0, 0, true),
    val loading: Boolean = false,
    val message: String? = null,
    val download: ModelDownloadUiState = ModelDownloadUiState()
)

data class AppUiState(
    val activeSessionId: String = "session_${UUID.randomUUID().toString().take(8)}",
    val activeTurnId: String? = null,
    val selectedNode: String = "TH12_N1",
    val destination: AppDestination = AppDestination.CHAT,
    val input: String = "",
    val attachedImageUri: String? = null,
    val attachedImageLabel: String? = null,
    val turn: LearningTurnResponse? = null,
    val loading: Boolean = false,
    val testingConnection: Boolean = false,
    val offlineModelBusy: Boolean = false,
    val connectionStatus: ConnectionStatus = ConnectionStatus(),
    val bannerMessage: String? = null,
    val byok: ByokConfig = ByokConfig(),
    val offlineModelReadiness: String = "Đang kiểm tra bộ nhớ thiết bị.",
    val topicFocus: String? = null
)

fun AppUiState.forSession(sessionId: String, nodeId: String = selectedNode): AppUiState =
    copy(
        activeSessionId = sessionId,
        activeTurnId = null,
        selectedNode = nodeId,
        destination = AppDestination.CHAT,
        input = "",
        attachedImageUri = null,
        attachedImageLabel = null,
        turn = null,
        loading = false,
        bannerMessage = null,
        topicFocus = null
    )

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(
    appContext: Context,
    private val repository: LearningRepository,
    private val secureSettings: SecureSettings
) : ViewModel() {

    private val _ui = MutableStateFlow(
        AppUiState(
            byok = secureSettings.read(),
            offlineModelReadiness = repository.smallLlmReadiness().detail
        )
    )
    private val pendingFormulaSaves = ConcurrentHashMap.newKeySet<String>()
    val ui: StateFlow<AppUiState> = _ui.asStateFlow()
    private val catalogSource = OfflineModelCatalogSource(appContext.applicationContext)
    private val modelDownloader = OfflineModelDownloader(
        ModelDownloadFileStore(appContext.applicationContext.filesDir)
    )
    private val _offlineModels = MutableStateFlow(
        OfflineModelsUiState(memory = repository.deviceMemory())
    )
    val offlineModels: StateFlow<OfflineModelsUiState> = _offlineModels.asStateFlow()
    private var modelDownloadJob: Job? = null

    val mastery: StateFlow<List<Mastery>> = repository.mastery
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val errors: StateFlow<List<ErrorEntry>> = repository.errors
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val savedFormulas: StateFlow<List<SavedFormula>> = repository.savedFormulas
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val offlineModelSettings: StateFlow<OfflineModelSettings> = repository.offlineModelSettings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OfflineModelSettings())

    val messages: StateFlow<List<ChatMessage>> = _ui
        .map { it.activeSessionId }
        .flatMapLatest { sid -> repository.observeSessionMessages(sid) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val conversations: StateFlow<List<ConversationSummary>> = repository.allChatMessages
        .map { all ->
            all.groupBy { it.sessionId }
                .map { (sid, msgs) ->
                    val last = msgs.last()
                    ConversationSummary(
                        sessionId = sid,
                        nodeId = last.nodeId,
                        preview = last.content.replace("\n", " ").take(58),
                        updatedAt = last.createdAt
                    )
                }
                .sortedByDescending { it.updatedAt }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val voiceController = VoiceTutorController(appContext) { spokenText, interruptedCtx ->
        handleVoiceUtterance(spokenText, interruptedCtx)
    }

    val voiceState: StateFlow<VoiceTutorUiState> = voiceController.state

    init {
        loadBundledOfflineModelCatalog()
        viewModelScope.launch {
            repository.ensureSeeded()
            val status = repository.testConnection(_ui.value.byok)
            _ui.update { it.copy(connectionStatus = status) }
        }
    }

    fun navigate(dest: AppDestination) {
        if (dest != AppDestination.CHAT) {
            voiceController.stopAllAudio()
        }
        _ui.update { it.copy(destination = dest, bannerMessage = null) }
    }

    private fun loadBundledOfflineModelCatalog() {
        viewModelScope.launch {
            _offlineModels.update { it.copy(loading = true, message = null) }
            try {
                val catalog = catalogSource.loadBundled()
                _offlineModels.update {
                    it.copy(
                        models = catalog,
                        memory = repository.deviceMemory(),
                        loading = false
                    )
                }
            } catch (error: Exception) {
                _offlineModels.update {
                    it.copy(loading = false, message = error.message ?: "Không đọc được danh mục model mặc định.")
                }
            }
        }
    }

    fun refreshOfflineModelCatalog(remoteUrl: String) {
        if (_offlineModels.value.loading) return
        viewModelScope.launch {
            _offlineModels.update { it.copy(loading = true, message = null) }
            try {
                val catalog = catalogSource.refresh(remoteUrl)
                _offlineModels.update {
                    it.copy(
                        models = catalog,
                        memory = repository.deviceMemory(),
                        loading = false,
                        message = "Đã cập nhật danh mục model."
                    )
                }
            } catch (_: Exception) {
                _offlineModels.update {
                    it.copy(
                        loading = false,
                        message = "Không tải được danh mục từ xa; vẫn dùng danh mục có sẵn. " +
                            "Kiểm tra URL HTTPS và kết nối mạng."
                    )
                }
            }
        }
    }

    fun downloadOfflineModel(model: OfflineModel) {
        if (modelDownloadJob?.isActive == true) return
        val memory = repository.deviceMemory()
        if (!OfflineModelCatalog.isSuitable(model, memory)) {
            val requirements = OfflineModelCatalog.memoryRequirements(model)
            val warning =
                "Không thể tải model an toàn: cần ít nhất ${requirements.minTotalRamMb} MB RAM tổng " +
                    "và ${requirements.minAvailableRamMb} MB RAM trống."
            _offlineModels.update {
                it.copy(
                    memory = memory,
                    download = ModelDownloadUiState(
                        modelId = model.id,
                        status = ModelDownloadStatus.FAILED,
                        message = warning
                    )
                )
            }
            _ui.update { it.copy(bannerMessage = warning) }
            return
        }
        _offlineModels.update {
            it.copy(
                download = ModelDownloadUiState(
                    modelId = model.id,
                    progress = ModelDownloadProgress(0, model.sizeBytes),
                    status = ModelDownloadStatus.DOWNLOADING
                )
            )
        }
        modelDownloadJob = viewModelScope.launch {
            try {
                val downloadedFile = modelDownloader.download(model) { progress ->
                    _offlineModels.update { state ->
                        state.copy(
                            download = state.download.copy(
                                modelId = model.id,
                                progress = progress,
                                status = ModelDownloadStatus.DOWNLOADING,
                                message = null
                            )
                        )
                    }
                }
                repository.registerDownloadedOfflineModel(downloadedFile.absolutePath)
                _offlineModels.update {
                    it.copy(
                        download = it.download.copy(
                            status = ModelDownloadStatus.COMPLETE,
                            message = "Đã tải và đăng ký model. Có thể bật model trong thẻ này."
                        )
                    )
                }
                _ui.update { it.copy(bannerMessage = "Đã tải model ${model.name} vào bộ nhớ riêng của ứng dụng.") }
            } catch (error: kotlinx.coroutines.CancellationException) {
                _offlineModels.update {
                    it.copy(
                        download = it.download.copy(
                            status = ModelDownloadStatus.PAUSED,
                            message = "Đã tạm dừng. Có thể tiếp tục tải."
                        )
                    )
                }
                throw error
            } catch (error: Exception) {
                _offlineModels.update {
                    it.copy(
                        download = it.download.copy(
                            status = ModelDownloadStatus.FAILED,
                            message = error.message ?: "Không thể tải model."
                        )
                    )
                }
            }
        }
    }

    fun cancelOfflineModelDownload() {
        modelDownloadJob?.cancel()
        modelDownloadJob = null
        _offlineModels.update { state ->
            if (state.download.status == ModelDownloadStatus.DOWNLOADING) {
                state.copy(
                    download = state.download.copy(
                        status = ModelDownloadStatus.PAUSED,
                        message = "Đã tạm dừng. Có thể tiếp tục tải."
                    )
                )
            } else {
                state
            }
        }
    }

    fun input(value: String) {
        _ui.update { it.copy(input = value) }
    }

    fun attachImage(uriString: String, label: String = "Ảnh bài tập") {
        _ui.update {
            it.copy(
                attachedImageUri = uriString,
                attachedImageLabel = label
            )
        }
    }

    fun clearAttachment() {
        _ui.update { it.copy(attachedImageUri = null, attachedImageLabel = null) }
    }

    fun startNewConversation(nodeId: String = _ui.value.selectedNode) {
        val newSession = "session_${UUID.randomUUID().toString().take(8)}"
        voiceController.stopAllAudio()
        _ui.update { it.forSession(newSession, nodeId) }
    }

    fun openConversation(summary: ConversationSummary) {
        voiceController.stopAllAudio()
        _ui.update { it.forSession(summary.sessionId, summary.nodeId) }
    }

    fun selectNodeAndStartLesson(nodeId: String, topicFocus: String? = null) {
        startNewConversation(nodeId)
        if (!topicFocus.isNullOrBlank()) {
            _ui.update { it.copy(topicFocus = topicFocus) }
        }
        send(quickFollowUp = "Giải thích thêm")
    }

    fun practiceError(error: ErrorEntry) {
        val targetNode = error.rootCauseNodeId ?: error.nodeId
        val newSession = "remedial_${UUID.randomUUID().toString().take(8)}"
        voiceController.stopAllAudio()
        _ui.update {
            it.forSession(newSession, targetNode).copy(
                topicFocus = buildString {
                    append("Luyện lại lỗi ${error.errorCode ?: error.classification} tại node $targetNode.")
                    append(" Câu trả lời trước: ${error.message.take(240)}")
                }
            )
        }
    }

    fun importOfflineModel(uri: Uri) {
        if (_ui.value.offlineModelBusy) return
        _ui.update {
            it.copy(
                offlineModelBusy = true,
                bannerMessage = "Đang nhập model local vào bộ nhớ riêng của ứng dụng…"
            )
        }
        viewModelScope.launch {
            try {
                repository.importOfflineModel(uri)
                _ui.update {
                    it.copy(
                        offlineModelBusy = false,
                        bannerMessage = "Đã nhập model LiteRT-LM. Bật model trong phần Offline LLM để sử dụng."
                    )
                }
            } catch (error: Exception) {
                _ui.update {
                    it.copy(
                        offlineModelBusy = false,
                        bannerMessage = error.message ?: "Không thể nhập model local."
                    )
                }
            }
        }
    }

    fun setOfflineModelEnabled(enabled: Boolean) {
        val readiness = repository.smallLlmReadiness()
        _ui.update { it.copy(offlineModelReadiness = readiness.detail) }
        viewModelScope.launch {
            try {
                repository.setOfflineModelEnabled(enabled)
                _ui.update {
                    it.copy(
                        bannerMessage = if (enabled) "Đã bật suy luận local." else "Đã tắt suy luận local."
                    )
                }
            } catch (error: Exception) {
                _ui.update {
                    it.copy(
                        bannerMessage = error.message ?: "Không thể cập nhật cấu hình model local.",
                        offlineModelReadiness = repository.smallLlmReadiness().detail
                    )
                }
            }
        }
    }

    fun removeOfflineModel() {
        viewModelScope.launch {
            try {
                repository.removeOfflineModel()
                _ui.update { it.copy(bannerMessage = "Đã gỡ model local khỏi ứng dụng.") }
                _offlineModels.update { it.copy(download = ModelDownloadUiState()) }
            } catch (error: Exception) {
                _ui.update {
                    it.copy(bannerMessage = error.message ?: "Không thể gỡ model local.")
                }
            }
        }
    }

    fun toggleErrorResolved(error: ErrorEntry) {
        viewModelScope.launch {
            repository.resolveError(error.id, !error.resolved)
        }
    }

    fun saveFormula(reference: RagFormulaReference, turnMessageId: Long) {
        val saveKey = listOf(
            turnMessageId,
            FormulaMatcher.canonicalFormulaKey(reference.formula)
        ).joinToString("|")
        if (!pendingFormulaSaves.add(saveKey)) return
        viewModelScope.launch {
            try {
                repository.saveFormula(reference, turnMessageId)
            } catch (error: Exception) {
                _ui.update {
                    it.copy(bannerMessage = error.message ?: "Không thể lưu công thức.")
                }
            } finally {
                pendingFormulaSaves.remove(saveKey)
            }
        }
    }

    fun removeFormula(formula: SavedFormula) {
        viewModelScope.launch {
            repository.removeFormula(formula)
        }
    }

    fun send(quickFollowUp: String? = null) {
        if (_ui.value.loading) return
        val state = _ui.value
        val rawText = (quickFollowUp ?: state.input).trim()
        val finalMessage = when {
            rawText.isNotEmpty() && state.attachedImageUri != null ->
                "$rawText\n[Đã đính kèm ảnh bài tập: ${state.attachedImageLabel ?: "ảnh bài tập"}]"
            rawText.isNotEmpty() -> rawText
            state.attachedImageUri != null ->
                "Em gửi ảnh bài tập để thầy/cô hướng dẫn từng bước. Hãy đọc đề trong ảnh đính kèm."
            else -> return
        }

        val attachedUri = state.attachedImageUri
        if (quickFollowUp == null) {
            _ui.update { it.copy(input = "", attachedImageUri = null, attachedImageLabel = null) }
        }

        submitTurnInternal(
            message = finalMessage,
            attachmentUri = attachedUri,
            interruptedContext = null,
            speakReplyInOverlay = false
        )
    }

    fun openLiveVoiceTutor() {
        val activeMessages = chatMessagesForSession(messages.value, _ui.value.activeSessionId)
        val latestTutor = activeMessages.lastOrNull { it.role == "tutor" }?.content
            ?: PhysicsCurriculum.getNode(_ui.value.selectedNode).t1Orientation
        voiceController.openOverlay(initialTextToSpeak = latestTutor)
    }

    private fun handleVoiceUtterance(
        spokenText: String,
        interruptedCtx: InterruptedLectureContext?
    ) {
        submitTurnInternal(
            message = spokenText,
            attachmentUri = null,
            interruptedContext = interruptedCtx,
            speakReplyInOverlay = true
        )
    }

    private fun submitTurnInternal(
        message: String,
        attachmentUri: String?,
        interruptedContext: InterruptedLectureContext?,
        speakReplyInOverlay: Boolean
    ) {
        if (_ui.value.loading) return
        val state = _ui.value
        val requestSessionId = state.activeSessionId
        val requestTurnId = UUID.randomUUID().toString()
        _ui.update {
            it.copy(
                loading = true,
                activeTurnId = requestTurnId,
                bannerMessage = null
            )
        }
        viewModelScope.launch {
            try {
                if (speakReplyInOverlay) {
                    voiceController.setThinkingState()
                }

                val spec = PhysicsCurriculum.getNode(state.selectedNode)
                val response = repository.sendTurn(
                    LearningTurnRequest(
                        sessionId = state.activeSessionId,
                        nodeId = state.selectedNode,
                        turnId = requestTurnId,
                        questionId = spec.sampleQuestionId,
                        message = message,
                        tier = state.turn?.tier ?: "T1_ORIENTATION",
                        hintCount = state.turn?.hintCount ?: 0,
                        topicFocus = state.topicFocus,
                        attachmentUri = attachmentUri,
                        interruptedContext = interruptedContext
                    ),
                    onByokStatus = { notice ->
                        _ui.update { current ->
                            if (
                                current.activeSessionId == requestSessionId &&
                                current.activeTurnId == requestTurnId
                            ) {
                                current.copy(bannerMessage = notice)
                            } else {
                                current
                            }
                        }
                    }
                )

                val statusDetail = when (response.sourceMode) {
                    ConnectionMode.BYOK_DIRECT -> "BYOK Direct • ${state.byok.model}"
                    ConnectionMode.ON_DEVICE -> if (state.byok.apiKey.isNotBlank()) "BYOK vẫn bật • lượt này dùng local fallback" else "On-Device Offline • BKT & Socratic cục bộ"
                }

                _ui.update { current ->
                    if (current.activeSessionId != requestSessionId) {
                        current
                    } else if (current.activeTurnId != requestTurnId) {
                    current
                    } else current.copy(
                        loading = false,
                    activeTurnId = null,
                        turn = response,
                        selectedNode = response.matchedNodeId,
                        connectionStatus = ConnectionStatus(
                            mode = if (state.byok.apiKey.isNotBlank()) ConnectionMode.BYOK_DIRECT else response.sourceMode,
                            detail = statusDetail
                        ),
                        bannerMessage = response.fallbackReason
                    )
                }

                if (
                    _ui.value.activeSessionId == requestSessionId &&
                    speakReplyInOverlay &&
                    voiceState.value.isOverlayOpen
                ) {
                    voiceController.startLecture(response.prompt, autoListenOnFinish = true)
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                _ui.update {
                    if (it.activeSessionId == requestSessionId) it.copy(loading = false) else it
                }
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Learning turn failed (${error.javaClass.simpleName})")
                val reason = error.message?.let { message ->
                    val apiKey = state.byok.apiKey.trim()
                    val redacted = if (apiKey.isNotBlank()) {
                        message.replace(apiKey, "[đã ẩn]")
                    } else {
                        message
                    }
                    redacted
                        .replace(Regex("""(?i)([?&]key=)[^&\s"'<>]+"""), "$1[đã ẩn]")
                        .replace(Regex("""(?i)(bearer\s+)[^\s,;"']+"""), "$1[đã ẩn]")
                }
                    ?.take(240)
                    .orEmpty()
                _ui.update { current ->
                    if (current.activeSessionId != requestSessionId) {
                        current
                    } else current.copy(
                        loading = false,
                        bannerMessage = "Không thể hoàn tất lượt học: ${
                            reason.ifBlank { "lỗi không xác định" }
                        }"
                    )
                }
            }
        }
    }

    fun saveByokAndTest(config: ByokConfig) {
        if (_ui.value.testingConnection) return
        _ui.update {
            it.copy(
                testingConnection = true,
                bannerMessage = "Đang lưu cấu hình BYOK an toàn…"
            )
        }
        viewModelScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    secureSettings.write(config)
                    secureSettings.read()
                }
                _ui.update { it.copy(byok = saved, bannerMessage = "Đã lưu. Đang kiểm tra kết nối…") }
                val status = repository.testConnection(saved)
                _ui.update {
                    it.copy(
                        testingConnection = false,
                        connectionStatus = status,
                        bannerMessage = status.detail
                    )
                }
            } catch (error: Exception) {
                val reason = error.message
                    ?.replace(config.apiKey.trim(), "[đã ẩn]")
                    ?.take(240)
                    .orEmpty()
                _ui.update {
                    it.copy(
                        testingConnection = false,
                        bannerMessage = "Không thể lưu hoặc kiểm tra cấu hình BYOK: ${
                            reason.ifBlank { "lỗi không xác định" }
                        }"
                    )
                }
            }
        }
    }

    fun testCurrentConnection(config: ByokConfig) {
        saveByokAndTest(config)
    }

    override fun onCleared() {
        super.onCleared()
        voiceController.release()
    }
}

class AppViewModelFactory(
    private val appContext: Context,
    private val repository: LearningRepository,
    private val settings: SecureSettings
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        AppViewModel(appContext.applicationContext, repository, settings) as T
}

private const val TAG = "AppViewModel"
