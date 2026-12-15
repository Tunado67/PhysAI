package com.github.aiedu.data

import android.content.Context
import android.net.Uri
import android.util.Log
import com.github.aiedu.BuildConfig
import com.github.aiedu.data.engine.KgDocument
import com.github.aiedu.data.engine.ConceptualQuestionHandler
import com.github.aiedu.data.engine.ConversationTopicResolver
import com.github.aiedu.data.engine.IntentCompatibilityPolicy
import com.github.aiedu.data.engine.LocalFirstTutoringPolicy
import com.github.aiedu.data.engine.MathExpressionValidator
import com.github.aiedu.data.engine.NodeBktState
import com.github.aiedu.data.engine.OnDeviceDiagnosticEngine
import com.github.aiedu.data.engine.OnDeviceProblemImageTextExtractor
import com.github.aiedu.data.engine.OnDeviceSmallLlm
import com.github.aiedu.data.engine.SmallLlmInference
import com.github.aiedu.data.offline.DeviceMemory
import com.github.aiedu.data.offline.OfflineModel
import com.github.aiedu.data.offline.OfflineModelCatalogParser
import com.github.aiedu.data.engine.OnDeviceSocraticEngine
import com.github.aiedu.data.engine.ProblemNodeRouter
import com.github.aiedu.data.engine.RagCorpus
import com.github.aiedu.data.engine.RagFormulaResponseMatcher
import com.github.aiedu.data.engine.RagRetrieval
import com.github.aiedu.data.engine.KnowledgeRetriever
import com.github.aiedu.data.engine.LegacyCorpusRetriever
import com.github.aiedu.data.engine.RetrievalRequest
import com.github.aiedu.data.engine.SocraticReplyFormatter
import com.github.aiedu.data.engine.SocraticTurnMode
import com.github.aiedu.data.engine.SmallLlmPromptBuilder
import com.github.aiedu.data.engine.SocraticSessionState
import com.github.aiedu.data.engine.TutorResponseSanitizer
import com.github.aiedu.data.engine.TutorResponseValidator
import com.github.aiedu.data.local.OfflineModelSettings
import com.github.aiedu.data.chronologicalChatMessages
import com.github.aiedu.data.local.AIEduDatabase
import com.github.aiedu.data.local.ChatMessageEntity
import com.github.aiedu.data.local.ErrorEntity
import com.github.aiedu.data.local.MasteryEntity
import com.github.aiedu.data.local.SavedFormulaEntity
import com.github.aiedu.data.local.PreferencesStore
import com.github.aiedu.data.local.SecureSettings
import com.github.aiedu.data.local.toDomain
import com.github.aiedu.data.remote.ByokConversationTurn
import com.github.aiedu.data.remote.ByokLlmClient
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.io.File
import java.util.UUID

class LearningRepository(
    private val appContext: Context,
    private val db: AIEduDatabase,
    private val settings: SecureSettings,
    private val preferences: PreferencesStore,
    private val kgDocument: KgDocument,
    private val ragCorpus: RagCorpus,
    private val byokClient: ByokLlmClient = ByokLlmClient(),
    private val localFirstTutoring: Boolean = BuildConfig.LOCAL_FIRST_TUTORING,
    private val modelInference: SmallLlmInference? = null,
    private val knowledgeRetriever: KnowledgeRetriever = LegacyCorpusRetriever(ragCorpus)
) {
    private val gson = Gson()
    private val socraticEngine = OnDeviceSocraticEngine(kgDocument)
    private val sessionStates = ConcurrentHashMap<String, SocraticSessionState>()
    private val smallLlm = OnDeviceSmallLlm(appContext.applicationContext)
    private val latestTurnIdsBySession = ConcurrentHashMap<String, String>()

    @Volatile
    private var bundledOfflineModels: Map<String, OfflineModel>? = null

    val mastery: Flow<List<Mastery>> = db.masteryDao().observeAll().map { list ->
        list.map { it.toDomain() }
    }

    val errors: Flow<List<ErrorEntry>> = db.errorDao().observeAll().map { list ->
        list.map { it.toDomain() }
    }

    val allChatMessages: Flow<List<ChatMessage>> = db.chatDao().observeAll().map { list ->
        chronologicalChatMessages(list.map { it.toDomain() })
    }

    val savedFormulas: Flow<List<SavedFormula>> = db.savedFormulaDao().observeAll().map { list ->
        list.map { it.toDomain() }
    }
    val offlineModelSettings: Flow<OfflineModelSettings> = preferences.offlineModelSettings

    fun observeSessionMessages(sessionId: String): Flow<List<ChatMessage>> =
        db.chatDao().observeSession(sessionId).map { list ->
            chronologicalChatMessages(list.map { it.toDomain() })
        }

    suspend fun ensureSeeded() {
        val existing = db.masteryDao().getAllOnce()
        val existingIds = existing.map { it.nodeId }.toSet()
        val missing = kgDocument.nodes.filter { it.id !in existingIds }
        if (missing.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val defaults = kgDocument.metadata.bktDefaults
            db.masteryDao().upsertAll(
                missing.map { node ->
                    MasteryEntity(
                        nodeId = node.id,
                        probability = defaults.pInit,
                        attempts = 0,
                        hintsUsed = 0,
                        updatedAt = now,
                        correctCount = 0,
                        title = node.title,
                        chapter = node.chapter,
                        level = node.level,
                        threshold = node.masteryThreshold ?: defaults.masteryThreshold
                    )
                }
            )
            preferences.cacheGraph(gson.toJson(kgDocument.nodes.map { it.id }))
        }
    }

    suspend fun testConnection(config: ByokConfig): ConnectionStatus {
        if (config.apiKey.isBlank()) {
            return ConnectionStatus(
                mode = ConnectionMode.ON_DEVICE,
                detail = "Không thể kiểm tra kết nối: chưa nhập API key. Đang dùng On-Device Socratic & RAG cục bộ."
            )
        }

        val byokPing = byokClient.testConnection(config)
        return if (byokPing.isSuccess) {
            ConnectionStatus(
                mode = ConnectionMode.BYOK_DIRECT,
                detail = byokPing.getOrNull() ?: "BYOK Direct sẵn sàng"
            )
        } else {
            ConnectionStatus(
                mode = ConnectionMode.ON_DEVICE,
                detail = "BYOK chưa phản hồi (${byokPing.exceptionOrNull()?.message ?: "offline"}). Đang dùng On-Device Socratic & RAG cục bộ."
            )
        }
    }

    fun smallLlmReadiness() = smallLlm.readiness()

    fun deviceMemory(): DeviceMemory = smallLlm.deviceMemory()

    suspend fun importOfflineModel(uri: Uri): OfflineModelSettings {
        val previous = preferences.offlineModelSettings.first()
        val path = smallLlm.importModel(uri)
        smallLlm.unload()
        preferences.saveOfflineModel(path)
        deleteImportedModel(previous.modelPath)
        return OfflineModelSettings(modelPath = path, enabled = false)
    }

    suspend fun registerDownloadedOfflineModel(path: String): OfflineModelSettings {
        val candidate = File(path).canonicalFile
        val modelDirectory = File(appContext.filesDir, "offline-models").canonicalFile
        require(
            candidate.parentFile == modelDirectory &&
                    candidate.isFile &&
                    candidate.extension.equals("litertlm", ignoreCase = true)
        ) { "Tệp model tải về không hợp lệ." }
        val previous = preferences.offlineModelSettings.first()
        smallLlm.unload()
        preferences.saveOfflineModel(candidate.absolutePath)
        if (previous.modelPath != candidate.absolutePath) deleteImportedModel(previous.modelPath)
        return OfflineModelSettings(modelPath = candidate.absolutePath, enabled = false)
    }

    suspend fun setOfflineModelEnabled(enabled: Boolean) {
        if (enabled) {
            val settings = preferences.offlineModelSettings.first()
            require(settings.hasModel && File(settings.modelPath).isFile) {
                "Hãy nhập một model .litertlm trước khi bật suy luận offline."
            }
            val model = offlineModelFor(settings.modelPath)
            val readiness = smallLlm.readiness(model, File(settings.modelPath).length())
            check(readiness.canRun) { readiness.detail }
        } else {
            smallLlm.unload()
        }
        preferences.setOfflineModelEnabled(enabled)
    }

    suspend fun removeOfflineModel() {
        val settings = preferences.offlineModelSettings.first()
        smallLlm.unload()
        preferences.clearOfflineModel()
        deleteImportedModel(settings.modelPath)
    }

    private data class SmallLlmGeneration(
        val reply: String? = null,
        val rawCandidate: String? = null,
        val failureReason: String? = null,
        val responseSource: ResponseSource? = null
    )

    private class LocalFirstGenerationException(
        message: String,
        cause: Throwable? = null
    ) : IllegalStateException(message, cause)

    private suspend fun generateSmallLlmReply(
        request: LearningTurnRequest,
        node: PhysicsNodeSpec,
        tier: String,
        hintCount: Int,
        errorContext: String?,
        retrieval: RagRetrieval,
        activeProblemStatement: String,
        latestAnswer: String,
        recentConversation: List<SocraticReplyFormatter.ConversationTurn>,
        quickActionIntent: SocraticReplyFormatter.QuickActionIntent? = null,
        conversationIntent: SocraticReplyFormatter.ConversationIntent =
            SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
        activeTopicQuestion: String = activeProblemStatement,
        previousAssistantExplanation: String = "",
        sessionId: String = request.sessionId,
        recentAssistantMessages: List<String> = emptyList(),
        latestUserQuestion: String = latestAnswer,
        requireLocalOutput: Boolean = false,
        turnDiagnostics: TurnDiagnosticContext
    ): SmallLlmGeneration {
        val modelSettings = preferences.offlineModelSettings.first()
        val promptContext = turnDiagnostics.copy(
            activeNodeId = node.id,
            activeTopic = activeTopicQuestion,
            conversationHistoryCount = if (quickActionIntent != null) {
                recentAssistantMessages.size
            } else {
                recentConversation.size
            },
            retrievedChunkIds = retrieval.recordIds
        )
        if (!modelSettings.enabled) {
            TurnDiagnostics.logModelSkipped(appContext, promptContext, "local model disabled")
            if (requireLocalOutput) {
                failLocalFirst(promptContext, "model_disabled", "LiteRT-LM is disabled in offline model settings.")
            }
            return SmallLlmGeneration()
        }
        if (!modelSettings.hasModel) {
            TurnDiagnostics.logModelSkipped(appContext, promptContext, "no local model configured")
            val reason = "Chưa có model LiteRT-LM được cấu hình."
            if (requireLocalOutput) failLocalFirst(promptContext, "model_missing", reason)
            return SmallLlmGeneration(failureReason = reason)
        }

        val ragSnippet = retrieval.toPromptContext(maxChars = 900)
        val prompt = if (quickActionIntent != null) {
            SmallLlmPromptBuilder.quickActionPrompt(
                intent = quickActionIntent,
                activeTopicQuestion = activeTopicQuestion,
                previousAssistantExplanation = previousAssistantExplanation,
                sessionId = sessionId,
                recentAssistantMessages = recentAssistantMessages,
                activeProblemStatement = activeProblemStatement,
                latestUserQuestion = latestUserQuestion,
                latestUserInput = turnDiagnostics.userQuery,
                conversationIntent = conversationIntent,
                retrievedKnowledge = ragSnippet
            )
        } else {
            val additionalContext = buildString {
                appendLine("Môn học: Vật lí. Chủ đề node: ${node.title}.")
                appendLine("Bước Socratic: $tier; số gợi ý: $hintCount/${OnDeviceSocraticEngine.MAX_HINTS}.")
                if (activeProblemStatement.isNotBlank()) {
                    appendLine("Bài hiện tại: ${activeProblemStatement.take(700)}")
                }
                SocraticReplyFormatter.firstLawProblemFacts(activeProblemStatement, node.id)?.let {
                    appendLine("Dữ kiện có dấu của bài: $it.")
                }
                val recentTurns = recentConversation.takeLast(6)
                SocraticReplyFormatter.firstLawSubstep(
                    problemContext = activeProblemStatement,
                    latestAnswer = latestAnswer,
                    nodeId = node.id,
                    recentConversation = recentTurns
                )?.let { appendLine("Bước đang làm là $it.") }
                request.topicFocus?.let { appendLine("Mình cần tập trung vào ${it.take(240)}.") }
                if (!errorContext.isNullOrBlank()) appendLine("Điểm em cần sửa là ${errorContext.take(240)}.")
            }
            SmallLlmPromptBuilder.tutoringPrompt(
                activeConcept = activeTopicQuestion,
                latestUserQuery = turnDiagnostics.userQuery,
                intent = conversationIntent,
                activeProblemStatement = activeProblemStatement,
                conversationHistory = recentConversation,
                retrievedKnowledge = ragSnippet,
                additionalContext = "$additionalContext\nEm vừa trả lời: ${latestAnswer.take(500)}\n" +
                        "Chỉ dựa vào bài, cuộc trò chuyện và tài liệu trên. Nếu thiếu dữ kiện hoặc chưa rõ chiều/quy ước, " +
                        "hãy hỏi một câu ngắn để làm rõ; nếu đã rõ, đưa ra bước tiếp theo bằng tối đa hai câu ngắn. " +
                        "Không tự thêm số, giả định hay đáp số cuối."
            )
        }.take(1800)

        TurnDiagnostics.logPromptSummary(appContext, promptContext, prompt)
        return try {
            val generated = generateWithSmallLlm(
                modelSettings.modelPath,
                prompt,
                offlineModelFor(modelSettings.modelPath),
                promptContext
            )
            TurnDiagnostics.logInferenceCandidates(
                appContext,
                promptContext,
                rawCandidate = generated,
                parsedCandidate = TutorResponseSanitizer.stripReasoningBlocks(generated)
            )
            SmallLlmGeneration(
                reply = generated,
                rawCandidate = generated,
                responseSource = ResponseSource.LOCAL_LLM
            )
        } catch (error: TimeoutCancellationException) {
            val reason = "LiteRT-LM inference timed out after 90 seconds."
            if (requireLocalOutput) failLocalFirst(promptContext, "inference_timeout", reason, error)
            SmallLlmGeneration(failureReason = reason)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Offline model generation failed (${error.javaClass.simpleName})")
            val reason = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
            if (requireLocalOutput) {
                failLocalFirst(promptContext, "inference_exception", reason, error)
            }
            SmallLlmGeneration(
                failureReason = "Model offline chưa chạy được ($reason); đang dùng Socratic và RAG cục bộ."
            )
        }
    }

    private suspend fun generateSmallLlmConceptualReply(
        question: String,
        intent: SocraticReplyFormatter.ConversationIntent,
        facts: List<String>,
        fallback: String,
        retrieval: RagRetrieval,
        turnDiagnostics: TurnDiagnosticContext,
        conversationHistory: List<SocraticReplyFormatter.ConversationTurn>,
        requireLocalOutput: Boolean,
        turnContext: TurnExecutionContext? = null,
        previousQuestion: String? = null,
        previousAssistantExplanation: String? = null
    ): SmallLlmGeneration {
        val modelSettings = preferences.offlineModelSettings.first()
        val promptContext = turnDiagnostics.copy(
            activeTopic = question,
            retrievedChunkIds = retrieval.recordIds
        )
        if (!modelSettings.enabled) {
            TurnDiagnostics.logModelSkipped(appContext, promptContext, "local model disabled")
            if (requireLocalOutput) {
                failLocalFirst(promptContext, "model_disabled", "LiteRT-LM is disabled in offline model settings.")
            }
            return SmallLlmGeneration(reply = fallback, responseSource = ResponseSource.RULE_BASED)
        }
        if (!modelSettings.hasModel) {
            TurnDiagnostics.logModelSkipped(appContext, promptContext, "no local model configured")
            val reason = "Chưa có model LiteRT-LM được cấu hình."
            if (requireLocalOutput) failLocalFirst(promptContext, "model_missing", reason)
            return SmallLlmGeneration(
                reply = fallback,
                failureReason = reason,
                responseSource = ResponseSource.RULE_BASED
            )
        }

        return try {
            val prompt = ConceptualQuestionHandler.buildPrompt(
                question = question,
                facts = facts,
                retrievedKnowledge = retrieval.toPromptContext(maxChars = 900),
                conversationHistory = conversationHistory,
                intent = intent,
                broadTopic = turnContext?.broadTopic,
                semanticConceptId = turnContext?.semanticTopicId,
                activeReferent = turnContext?.activeReferent,
                previousQuestion = previousQuestion,
                previousAssistantExplanation = previousAssistantExplanation,
                latestUserQuestion = question
            ).take(1800)
            TurnDiagnostics.logPromptSummary(appContext, promptContext, prompt)
            val generated = generateWithSmallLlm(
                modelSettings.modelPath,
                prompt,
                offlineModelFor(modelSettings.modelPath),
                promptContext
            )
            TurnDiagnostics.logInferenceCandidates(
                appContext,
                promptContext,
                rawCandidate = generated,
                parsedCandidate = TutorResponseSanitizer.stripReasoningBlocks(generated)
            )
            SmallLlmGeneration(
                reply = generated,
                rawCandidate = generated,
                responseSource = ResponseSource.LOCAL_LLM
            )
        } catch (error: TimeoutCancellationException) {
            val reason = "LiteRT-LM inference timed out after 90 seconds."
            if (requireLocalOutput) failLocalFirst(promptContext, "inference_timeout", reason, error)
            SmallLlmGeneration(reply = fallback, failureReason = reason, responseSource = ResponseSource.FALLBACK)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "Offline conceptual response failed (${error.javaClass.simpleName})")
            val reason = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
            if (requireLocalOutput) {
                failLocalFirst(promptContext, "inference_exception", reason, error)
            }
            SmallLlmGeneration(
                reply = fallback,
                failureReason = "Model offline chưa chạy được ($reason); đang dùng phần giải thích từ RAG cục bộ.",
                responseSource = ResponseSource.FALLBACK
            )
        }
    }

    private suspend fun generateWithSmallLlm(
        modelPath: String,
        prompt: String,
        model: OfflineModel?,
        diagnostics: TurnDiagnosticContext
    ): String {
        val inference = modelInference ?: smallLlm
        val initial = inference.generate(modelPath, prompt, model, diagnostics)
        val stripped = TutorResponseSanitizer.stripReasoningBlocks(initial).orEmpty()
        if (stripped.isNotBlank() && !MathExpressionValidator.isValid(stripped)) {
            val retryPrompt = "$prompt\n\nLưu ý: Công thức toán học hoặc LaTeX trước đó bị cắt dở hoặc thiếu ngoặc. " +
                    "Hãy viết lại đầy đủ, đóng đủ ngoặc và hoàn chỉnh biểu thức."
            val retried = runCatching {
                inference.generate(modelPath, retryPrompt.take(1800), model, diagnostics)
            }.getOrNull()
            if (!retried.isNullOrBlank()) {
                val retriedStripped = TutorResponseSanitizer.stripReasoningBlocks(retried).orEmpty()
                if (retriedStripped.isNotBlank() && MathExpressionValidator.isValid(retriedStripped)) {
                    return retried
                }
            }
        }
        return initial
    }

    private fun failLocalFirst(
        turn: TurnDiagnosticContext,
        stage: String,
        reason: String,
        cause: Throwable? = null
    ): Nothing {
        TurnDiagnostics.logLocalFirstFailure(
            appContext,
            turn,
            stage,
            reason
        )
        throw LocalFirstGenerationException(
            "Không thể tạo câu trả lời bằng LiteRT-LM ($stage): $reason",
            cause
        )
    }

    private suspend fun offlineModelFor(path: String): OfflineModel? {
        val modelId = File(path).nameWithoutExtension
        bundledOfflineModels?.let { return it[modelId] }
        val catalog = withContext(Dispatchers.IO) {
            appContext.assets.open("offline_model_catalog.json").bufferedReader().use { reader ->
                OfflineModelCatalogParser.parse(reader.readText()).associateBy { it.id }
            }
        }
        bundledOfflineModels = catalog
        return catalog[modelId]
    }

    private fun deleteImportedModel(path: String) {
        if (path.isBlank()) return
        val modelDirectory = File(appContext.filesDir, "offline-models").canonicalFile
        val candidate = File(path).canonicalFile
        if (candidate.parentFile == modelDirectory && candidate.extension.equals("litertlm", ignoreCase = true)) {
            candidate.delete()
        }
    }

    suspend fun sendTurn(
        turnRequest: LearningTurnRequest,
        onByokStatus: ((String) -> Unit)? = null
    ): LearningTurnResponse {
        val config = settings.read()
        val turnId = turnRequest.turnId.ifBlank { UUID.randomUUID().toString() }
        latestTurnIdsBySession[turnRequest.sessionId] = turnId
        val priorMessages = db.chatDao().getSessionOnce(turnRequest.sessionId)
        val latestTutorMessage = priorMessages.lastOrNull { it.role == "tutor" }
        val conversationIntent = SocraticReplyFormatter.classifyConversationIntent(turnRequest.message)
        val quickActionIntent = SocraticReplyFormatter.quickActionIntent(turnRequest.message)
        val priorLearnerMessages = priorMessages.filter { it.role == "learner" }
        val previousUserMessage = priorLearnerMessages.lastOrNull()?.content
        val activeTopicBefore = sessionStates[turnRequest.sessionId]?.activeConceptTopic
            ?: priorLearnerMessages.lastOrNull {
                !SocraticReplyFormatter.isContextualFollowUp(it.content)
            }?.content
        val topicResolution = ConversationTopicResolver.resolve(
            message = turnRequest.message,
            previousUserMessage = previousUserMessage,
            activeTopicBefore = activeTopicBefore,
            intent = conversationIntent
        )
        val previousAssistantForTopic = latestTutorMessage?.takeIf {
            topicResolution.shouldPreserveTopicHistory
        }
        val previousAssistantForValidation = latestTutorMessage?.content?.takeIf {
            topicResolution.preserveResponseRequirements
        }
        val resolvedSemanticTopicId = topicResolution.currentTopicId
            ?: if (topicResolution.isFollowUp) topicResolution.previousTopicId else null
        var turnDiagnostics = TurnDiagnosticContext(
            turnId = turnId,
            userQuery = turnRequest.message,
            detectedIntent = conversationIntent.name,
            conversationId = turnRequest.sessionId,
            turnIndex = priorLearnerMessages.size,
            newConversation = priorMessages.isEmpty(),
            quickActionIntent = quickActionIntent?.name,
            activeNodeId = turnRequest.nodeId,
            activeTopic = topicResolution.resolvedTopic,
            previousUserQuery = previousUserMessage,
            previousResponseIntent = latestTutorMessage?.content?.let {
                IntentCompatibilityPolicy.inferResponseIntent(it).name
            },
            requestedIntent = conversationIntent.name,
            resolvedIntent = conversationIntent.name,
            activeTopicBefore = topicResolution.activeTopicBefore,
            resolvedTopic = topicResolution.resolvedTopic,
            resolvedReferent = topicResolution.resolvedReferent,
            activeBroadTopic = topicResolution.broadTopic,
            previousTopicId = topicResolution.previousTopicId,
            currentTopicId = resolvedSemanticTopicId,
            topicTransition = topicResolution.transition.name,
            preserveResponseRequirements = topicResolution.preserveResponseRequirements,
            expectedValidationContract = responseValidationContract(
                conversationIntent,
                topicResolution.transition.name
            ).name,
            secretsToRedact = listOf(config.apiKey)
        )
        var turnExecutionContext = TurnExecutionContext(
            conversationId = turnRequest.sessionId,
            turnId = turnId,
            turnIndex = priorLearnerMessages.size,
            currentUserMessage = turnRequest.message,
            previousRelevantMessages = priorLearnerMessages.takeLast(6).map { it.content },
            requestedIntent = conversationIntent,
            classifiedIntent = conversationIntent,
            resolvedIntent = conversationIntent,
            semanticTopicId = resolvedSemanticTopicId,
            curriculumNodeId = turnRequest.nodeId,
            chapterId = null,
            topicTransition = topicResolution.transition.name,
            relevantTopicContext = topicResolution.resolvedTopic,
            currentRagContext = emptyList(),
            requestedProvider = if (localFirstTutoring) "LOCAL_LLM" else "AUTO",
            selectedProvider = "PENDING",
            actualResponseSource = ResponseSource.UNKNOWN,
            validationContract = responseValidationContract(
                conversationIntent,
                topicResolution.transition.name
            ),
            lifecycle = TurnLifecycle.RESOLVED,
            activeReferent = topicResolution.resolvedReferent,
            broadTopic = topicResolution.broadTopic,
            isCoreferenceFollowUp = topicResolution.isCoreferenceFollowUp
        )
        TurnDiagnostics.logTurnStarted(appContext, turnDiagnostics)
        TurnDiagnostics.logLifecycle(appContext, turnDiagnostics, TurnLifecycle.RESOLVED.name)
        val isContextualRequest = topicResolution.isFollowUp &&
                (SocraticReplyFormatter.isContextualFollowUp(turnRequest.message) ||
                        topicResolution.isCoreferenceFollowUp ||
                        quickActionIntent != null)
        val hadActiveNumericalProblem = SocraticReplyFormatter.hasActiveNumericalProblem(
            priorLearnerMessages.map { it.content },
            latestTutorMessage?.content
        )
        val currentIsConceptualQuestion = (topicResolution.isCoreferenceFollowUp && !hadActiveNumericalProblem) ||
                (!isContextualRequest &&
                        ConceptualQuestionHandler.isConceptualQuestion(
                            turnRequest.message,
                            hasActiveNumericalProblem = false,
                            ruleCards = ragCorpus.ruleCardsByNode.values
                        ))
        val currentIsNewNumericalProblem =
            SocraticReplyFormatter.hasActiveNumericalProblem(listOf(turnRequest.message))
        if (currentIsNewNumericalProblem && conversationIntent == SocraticReplyFormatter.ConversationIntent.NEW_QUESTION) {
            turnExecutionContext = turnExecutionContext.copy(
                validationContract = ResponseValidationContract.NUMERICAL_PROBLEM
            )
            turnDiagnostics = turnDiagnostics.copy(
                expectedValidationContract = ResponseValidationContract.NUMERICAL_PROBLEM.name
            )
        }
        val hasActiveNumericalProblem = hadActiveNumericalProblem &&
                !currentIsConceptualQuestion &&
                !currentIsNewNumericalProblem
        val preserveTopicHistory = topicResolution.shouldPreserveTopicHistory ||
                (hadActiveNumericalProblem && !currentIsConceptualQuestion && !currentIsNewNumericalProblem)
        val activeTopicStartIndex = priorMessages.indexOfLast { message ->
            message.role == "learner" &&
                    !SocraticReplyFormatter.isContextualFollowUp(message.content) &&
                    ConversationTopicResolver.resolveSemanticTopics(message.content).isNotEmpty()
        }.let { idx ->
            if (idx >= 0) idx else priorMessages.indexOfLast { message ->
                message.role == "learner" && !SocraticReplyFormatter.isContextualFollowUp(message.content)
            }
        }
        val relevantPriorMessages = if (preserveTopicHistory && activeTopicStartIndex >= 0) {
            priorMessages.drop(activeTopicStartIndex)
        } else {
            emptyList()
        }
        val conversationHistory = relevantPriorMessages.takeLast(6).mapNotNull { message ->
            when (message.role) {
                "learner" -> ByokConversationTurn(isAssistant = false, content = message.content)
                "tutor" -> ByokConversationTurn(isAssistant = true, content = message.content)
                else -> null
            }
        }
        val recentConversation = conversationHistory.map { turn ->
            SocraticReplyFormatter.ConversationTurn(
                isTutor = turn.isAssistant,
                content = turn.content
            )
        }
        val latestUserQuestion = relevantPriorMessages
            .filter { it.role == "learner" }
            .lastOrNull { !SocraticReplyFormatter.isContextualFollowUp(it.content) }
            ?.content
            ?: turnRequest.message
        val recentAssistantMessages = relevantPriorMessages
            .filter { it.role == "tutor" }
            .takeLast(6)
            .map { it.content }
        val recentTutorPrompts = relevantPriorMessages
            .filter { it.role == "tutor" }
            .takeLast(3)
            .map { it.content }
        val priorContext = relevantPriorMessages
            .filter { it.role == "learner" }
            .filterNot { SocraticReplyFormatter.isContextualFollowUp(it.content) }
            .takeLast(1)
            .joinToString("\n") { it.content.take(500) }
            .take(1800)
        val followUpImageUri = if (turnRequest.attachmentUri == null) {
            relevantPriorMessages
                .lastOrNull { it.role == "learner" && !it.attachmentUri.isNullOrBlank() }
                ?.attachmentUri
        } else {
            null
        }
        val imageUri = turnRequest.attachmentUri ?: followUpImageUri
        ensureSeeded()
        val learnerMessageId = db.chatDao().insert(
            ChatMessageEntity(
                sessionId = turnRequest.sessionId,
                nodeId = turnRequest.nodeId,
                role = "learner",
                content = turnRequest.message,
                createdAt = System.currentTimeMillis(),
                attachmentUri = turnRequest.attachmentUri
            )
        )
        val recognizedImageText = OnDeviceProblemImageTextExtractor.extract(appContext, imageUri).orEmpty()
        val routingQuery = listOf(turnRequest.message, recognizedImageText, priorContext)
            .filter { it.isNotBlank() }
            .joinToString("\n")
            .take(3000)
        val router = ProblemNodeRouter(kgDocument)
        val currentMessageDirectMatch = router.matchOrNull(
            text = turnRequest.message,
            currentNodeId = turnRequest.nodeId
        )
        val currentMessageRoutedId = currentMessageDirectMatch ?: turnRequest.nodeId
        val textRoutedId = if (currentMessageRoutedId != turnRequest.nodeId) {
            currentMessageRoutedId
        } else {
            router.match(text = routingQuery, currentNodeId = turnRequest.nodeId)
        }
        val isConceptualQuestion = !hasActiveNumericalProblem && currentIsConceptualQuestion
        val deterministicConceptualResponse =
            isConceptualQuestion && ConceptualQuestionHandler.hasDeterministicResponse(turnRequest.message)
        val localFirstForTurn = LocalFirstTutoringPolicy.requiresLocalModel(
            enabled = localFirstTutoring,
            intent = conversationIntent,
            isConceptualQuestion = isConceptualQuestion,
            hasDeterministicConceptualResponse = deterministicConceptualResponse
        )
        val byokAllowed = LocalFirstTutoringPolicy.shouldRouteByok(
            apiKey = config.apiKey,
            localModelRequired = localFirstForTurn
        )
        turnExecutionContext = turnExecutionContext.copy(
            requestedProvider = if (localFirstForTurn) "LOCAL_LLM" else "AUTO",
            selectedProvider = if (localFirstForTurn) "LOCAL_LLM" else if (byokAllowed) "BYOK_LLM" else "LOCAL_LLM"
        )
        TurnDiagnostics.logRoutingPolicy(
            appContext,
            turnDiagnostics,
            localFirst = localFirstForTurn,
            byokRoutingEnabled = byokAllowed
        )
        val matchedConceptRuleCard = if (
            !isContextualRequest &&
            !hasActiveNumericalProblem
        ) {
            ConceptualQuestionHandler.matchRuleCard(
                turnRequest.message,
                ragCorpus.ruleCardsByNode.values
            )
        } else {
            null
        }
        var byokFailureReason: String? = null
        var byokFailureStatusCode: Int? = null
        val imageBase64 = if (imageUri != null && byokAllowed) {
            try {
                byokClient.encodeImage(appContext, imageUri)
            } catch (error: java.io.IOException) {
                byokFailureReason = "Không thể chuẩn bị ảnh đính kèm cho BYOK: ${error.message ?: "lỗi đọc ảnh"}"
                null
            } catch (error: SecurityException) {
                byokFailureReason = "Không có quyền đọc ảnh đính kèm cho BYOK"
                null
            } catch (error: IllegalArgumentException) {
                byokFailureReason = "Địa chỉ ảnh đính kèm không hợp lệ"
                null
            }
        } else {
            null
        }
        val imageRoutedId = if (
            imageBase64 != null &&
            !SocraticReplyFormatter.isContextualFollowUp(turnRequest.message)
        ) {
            byokClient.inferNodeIdFromImage(config, routingQuery, imageBase64, kgDocument.nodes)
        } else {
            null
        }
        val routedId = if (isContextualRequest) {
            sessionStates[turnRequest.sessionId]?.activeConceptRuleCard?.nodeId
                ?: latestTutorMessage?.nodeId
                ?: router.matchOrNull(topicResolution.resolvedTopic)
                ?: turnRequest.nodeId
        } else if (matchedConceptRuleCard != null) {
            matchedConceptRuleCard.nodeId
        } else if (
            textRoutedId != turnRequest.nodeId ||
            recognizedImageText.isNotBlank()
        ) {
            textRoutedId
        } else {
            imageRoutedId ?: textRoutedId
        }
        val request = turnRequest.copy(nodeId = routedId)
        turnDiagnostics = turnDiagnostics.copy(
            activeNodeId = routedId,
            activeTopic = topicResolution.resolvedTopic,
                resolvedReferent = topicResolution.resolvedReferent,
                activeBroadTopic = topicResolution.broadTopic,
            previousTopicNodeId = topicResolution.activeTopicBefore?.let {
                ConceptualQuestionHandler.matchRuleCard(it, ragCorpus.ruleCardsByNode.values)?.nodeId
            },
            currentTopicNodeId = routedId,
            conversationHistoryCount = recentConversation.size
        )
        turnExecutionContext = turnExecutionContext.copy(
            curriculumNodeId = routedId,
            lifecycle = TurnLifecycle.CONTEXT_BUILT
        )
        TurnDiagnostics.logNodeRouted(appContext, turnDiagnostics)
        TurnDiagnostics.logTopicResolution(appContext, turnDiagnostics)
        TurnDiagnostics.logLifecycle(appContext, turnDiagnostics, TurnLifecycle.CONTEXT_BUILT.name)
        val spec = PhysicsCurriculum.getNode(request.nodeId)
        val activeProblemStatement = SocraticReplyFormatter.activeProblemStatement(
            priorLearnerMessages = relevantPriorMessages
                .filter { it.role == "learner" }
                .map { it.content },
            currentMessage = request.message,
            fallback = recognizedImageText.ifBlank { spec.sampleQuestionStem }
        )
        val problemContext = listOf(activeProblemStatement, priorContext, recognizedImageText)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString("\n")
        db.chatDao().updateNodeAndFormulaRefs(
            id = learnerMessageId,
            nodeId = request.nodeId,
            ragFormulaRefsJson = null
        )

        // Hydrate on-device DiagnosticEngine from Room mastery state
        val persistedMastery = db.masteryDao().getAllOnce().associate { entity ->
            entity.nodeId to NodeBktState(
                nodeId = entity.nodeId,
                chapter = entity.chapter,
                title = entity.title,
                pMastery = entity.probability,
                threshold = entity.threshold,
                attempts = entity.attempts,
                correctCount = entity.correctCount,
                lastUpdatedEpochMs = entity.updatedAt
            )
        }
        val diagnosticEngine = OnDeviceDiagnosticEngine(kgDocument, persistedMastery)
        val sessionState = sessionStates.getOrPut(request.sessionId) {
            SocraticSessionState().also { restored ->
                latestTutorMessage?.let { latest ->
                    socraticEngine.restoreSessionState(
                        sessionState = restored,
                        tier = latest.tier,
                        hintCount = latest.hintCount,
                        questionId = request.questionId,
                        targetNodeId = latest.targetNodeId ?: latest.nodeId,
                        errorCode = latest.errorCode
                    )
                }
            }
        }
        ConceptualQuestionHandler.updateTurnMode(
            sessionState = sessionState,
            message = request.message,
            latestNonQuickActionLearnerMessage = priorLearnerMessages
                .lastOrNull { !SocraticReplyFormatter.isContextualFollowUp(it.content) }
                ?.content,
            hasActiveNumericalProblem = hasActiveNumericalProblem,
            ruleCards = ragCorpus.ruleCardsByNode.values,
            isTopicFollowUp = topicResolution.isFollowUp
        )

        if (isConceptualQuestion) {
            if (topicResolution.isAmbiguousReferent) {
                val clarification = "Em đang muốn hỏi tên, biểu thức hay đơn vị của khái niệm vật lí nào? " +
                        "Hãy nêu rõ tên đại lượng hoặc hiện tượng để thầy/cô giải thích chính xác nhé."
                val currentMastery = diagnosticEngine.getMastery(request.nodeId)
                return LearningTurnResponse(
                    prompt = clarification,
                    tier = OnDeviceSocraticEngine.T1_ORIENTATION,
                    targetNodeId = request.nodeId,
                    matchedNodeId = request.nodeId,
                    rootCauseNodeId = null,
                    rootCauseTitle = null,
                    updatedMastery = currentMastery,
                    isMastered = diagnosticEngine.isMastered(request.nodeId),
                    classification = null,
                    errorCode = null,
                    hintCount = 0,
                    hintCap = OnDeviceSocraticEngine.MAX_HINTS,
                    spoilerSafe = true,
                    sourceMode = ConnectionMode.ON_DEVICE,
                    ragRecordIds = emptyList(),
                    fallbackReason = "ambiguous_referent",
                    turnId = turnId,
                    responseSource = ResponseSource.RULE_BASED
                )
            }
            val isOutOfGraphTopic = topicResolution.currentTopicId == "photoelectric_effect" ||
                    (!isContextualRequest &&
                            matchedConceptRuleCard == null &&
                            currentMessageDirectMatch == null &&
                            recognizedImageText.isBlank() &&
                            imageRoutedId == null &&
                            topicResolution.currentTopicId != "temperature_scale")
            val isGrounded = !isOutOfGraphTopic
            val targetNode = if (isGrounded) {
                kgDocument.nodes.firstOrNull { it.id == request.nodeId }
            } else {
                null
            }
            val retrievalNodeIds = if (!isGrounded) {
                emptySet()
            } else {
                linkedSetOf(request.nodeId).apply {
                    addAll(targetNode?.prerequisites.orEmpty())
                }
            }
            val effectiveRetrievalQuery = if (isContextualRequest) {
                listOfNotNull(topicResolution.resolvedReferent, topicResolution.resolvedTopic, request.message)
                    .filter(String::isNotBlank)
                    .distinct()
                    .joinToString("\n")
            } else {
                request.message
            }
            val retrieval = if (!isGrounded) {
                com.github.aiedu.data.engine.RagRetrieval(emptyList(), emptyList(), effectiveRetrievalQuery)
            } else {
                val adapted = knowledgeRetriever.retrieve(
                    RetrievalRequest(
                        nodeIds = retrievalNodeIds,
                        query = effectiveRetrievalQuery,
                        limit = 1,
                        preferredNodeId = request.nodeId
                    )
                )
                adapted.legacyRetrieval ?: ragCorpus.retrieve(
                    retrievalNodeIds,
                    effectiveRetrievalQuery,
                    limit = 1,
                    preferredNodeId = request.nodeId
                )
            }
            val resolvedBroadTopic = topicResolution.broadTopic
                ?: ConversationTopicResolver.broadTopicFor(topicResolution.resolvedTopicIds, request.nodeId)
            turnExecutionContext = turnExecutionContext.copy(
                currentRagContext = retrieval.recordIds,
                currentEvidence = retrieval.toPromptContext(maxChars = 900).takeIf(String::isNotBlank)?.let(::listOf).orEmpty(),
                relevantTopicContext = topicResolution.resolvedTopic,
                curriculumNodeId = if (isGrounded) request.nodeId else "NO_GROUNDING",
                isGrounded = retrieval.recordIds.isNotEmpty(),
                activeReferent = topicResolution.resolvedReferent ?: topicResolution.resolvedTopic,
                broadTopic = resolvedBroadTopic
            )
            turnDiagnostics = turnDiagnostics.copy(
                resolvedReferent = topicResolution.resolvedReferent ?: topicResolution.resolvedTopic,
                activeBroadTopic = resolvedBroadTopic,
                grounded = isGrounded,
                effectiveRetrievalQuery = effectiveRetrievalQuery,
                retrievedChunkIds = retrieval.recordIds,
                retrievedChunkScores = retrieval.recordScores,
                validatorEvidence = retrieval.toPromptContext(maxChars = 900)
            )
            val ruleCard = if (!isGrounded) {
                null
            } else {
                sessionState.activeConceptRuleCard?.takeIf { it.nodeId == request.nodeId }
                    ?: matchedConceptRuleCard?.takeIf { it.nodeId == request.nodeId }
                    ?: retrieval.ruleCards.firstOrNull { it.nodeId == request.nodeId }
                    ?: retrieval.ruleCards.firstOrNull()
            }
            val effectiveTopicQuestion = if (isContextualRequest) {
                topicResolution.resolvedReferent ?: topicResolution.resolvedTopic
            } else {
                request.message
            }
            val facts = ConceptualQuestionHandler.relevantFacts(effectiveTopicQuestion, ruleCard)
            val promptEvidence = listOf(retrieval.toPromptContext(maxChars = 900), facts.joinToString(" "))
                .filter(String::isNotBlank)
                .joinToString(" ")
            turnExecutionContext = turnExecutionContext.copy(
                currentRagContext = (retrieval.recordIds + listOfNotNull(ruleCard?.id)).distinct(),
                currentEvidence = promptEvidence.take(1600).takeIf(String::isNotBlank)?.let(::listOf).orEmpty(),
                isGrounded = promptEvidence.isNotBlank()
            )
            turnDiagnostics = turnDiagnostics.copy(
                retrievedChunkIds = (retrieval.recordIds + listOfNotNull(ruleCard?.id)).distinct(),
                validatorEvidence = promptEvidence.take(1600),
                grounded = promptEvidence.isNotBlank()
            )
            val fallback = ConceptualQuestionHandler.fallbackReply(effectiveTopicQuestion, facts)
            val localGeneration = if (deterministicConceptualResponse) {
                TurnDiagnostics.logModelSkipped(
                    appContext,
                    turnDiagnostics,
                    "deterministic conceptual response"
                )
                SmallLlmGeneration(reply = fallback, responseSource = ResponseSource.RULE_BASED)
            } else {
                generateSmallLlmConceptualReply(
                    question = request.message,
                    intent = conversationIntent,
                    facts = facts,
                    fallback = fallback,
                    retrieval = retrieval,
                    turnDiagnostics = turnDiagnostics,
                    conversationHistory = recentConversation,
                    requireLocalOutput = localFirstForTurn,
                    turnContext = turnExecutionContext,
                    previousQuestion = topicResolution.activeTopicBefore,
                    previousAssistantExplanation = previousAssistantForTopic?.content
                        ?: sessionState.previousAssistantExplanation
                )
            }
            turnExecutionContext = turnExecutionContext.copy(lifecycle = TurnLifecycle.VALIDATING)
            turnDiagnostics = turnDiagnostics.copy(
                rawCandidate = localGeneration.rawCandidate ?: localGeneration.reply,
                parsedCandidate = localGeneration.reply?.let { TutorResponseSanitizer.stripReasoningBlocks(it) }
            )
            TurnDiagnostics.logLifecycle(appContext, turnDiagnostics, TurnLifecycle.VALIDATING.name)
            turnDiagnostics = turnDiagnostics.copy(
                validatorMethod = "ConceptualQuestionHandler.sanitizeConceptualReplyWithProvenance -> TutorResponseValidator.validateWithProvenance"
            )
            val validation = ConceptualQuestionHandler.sanitizeConceptualReplyWithProvenance(
                question = request.message,
                intent = conversationIntent,
                generated = localGeneration.reply,
                facts = facts,
                fallback = fallback,
                candidateSource = localGeneration.responseSource ?: ResponseSource.RULE_BASED,
                fallbackSource = ResponseSource.FALLBACK,
                turnContext = turnExecutionContext
            )
            TurnDiagnostics.logValidation(appContext, turnDiagnostics, validation)
            turnExecutionContext = turnExecutionContext.copy(
                lifecycle = if (validation.candidateAccepted) TurnLifecycle.ACCEPTED else TurnLifecycle.REJECTED,
                actualResponseSource = validation.source
            )
            TurnDiagnostics.logLifecycle(
                appContext,
                turnDiagnostics,
                turnExecutionContext.lifecycle.name
            )
            var responseValidation = validation
            if (
                latestTurnIdsBySession[request.sessionId] == turnId &&
                localFirstForTurn &&
                validation.rejectionReason !in setOf("insufficient_evidence", "deterministic_rule_response") &&
                (validation.source != ResponseSource.LOCAL_LLM || !validation.candidateAccepted)
            ) {
                failLocalFirst(
                    turnDiagnostics,
                    "response_validation",
                    validation.rejectionReason ?: "Conceptual response was not accepted as local output."
                )
            }
            if (validation.fallbackActivated) {
                TurnDiagnostics.logFallback(
                    appContext,
                    turnDiagnostics,
                    localGeneration.failureReason
                        ?: validation.rejectionReason
                        ?: "candidate_rejected_by_response_validation"
                )
            }
            responseValidation = ConceptualQuestionHandler.avoidRepeatedReplyWithProvenance(
                question = request.message,
                reply = validation.text,
                previousAssistantReply = previousAssistantForValidation,
                intent = conversationIntent,
                facts = facts,
                responseSource = validation.source
            )
            if (
                latestTurnIdsBySession[request.sessionId] == turnId &&
                localFirstForTurn &&
                validation.rejectionReason !in setOf("insufficient_evidence", "deterministic_rule_response") &&
                (responseValidation.source != ResponseSource.LOCAL_LLM || !responseValidation.candidateAccepted)
            ) {
                val retryGeneration = generateSmallLlmConceptualReply(
                    question = "${request.message}\n(Lưu ý: Tránh lặp lại câu trả lời trước; hãy bổ sung ý mới, công thức hoặc ví dụ khác.)",
                    intent = conversationIntent,
                    facts = facts,
                    fallback = fallback,
                    retrieval = retrieval,
                    turnDiagnostics = turnDiagnostics,
                    conversationHistory = recentConversation,
                    requireLocalOutput = true,
                    turnContext = turnExecutionContext,
                    previousQuestion = topicResolution.activeTopicBefore,
                    previousAssistantExplanation = previousAssistantForTopic?.content
                        ?: sessionState.previousAssistantExplanation
                )
                val retryValidated = ConceptualQuestionHandler.sanitizeConceptualReplyWithProvenance(
                    question = request.message,
                    intent = conversationIntent,
                    generated = retryGeneration.reply,
                    facts = facts,
                    fallback = fallback,
                    candidateSource = retryGeneration.responseSource ?: ResponseSource.RULE_BASED,
                    fallbackSource = ResponseSource.FALLBACK,
                    turnContext = turnExecutionContext
                )
                val retryNonRepeated = ConceptualQuestionHandler.avoidRepeatedReplyWithProvenance(
                    question = request.message,
                    reply = retryValidated.text,
                    previousAssistantReply = previousAssistantForValidation,
                    intent = conversationIntent,
                    facts = facts,
                    responseSource = retryValidated.source
                )
                if (retryNonRepeated.source == ResponseSource.LOCAL_LLM && retryNonRepeated.candidateAccepted) {
                    responseValidation = retryNonRepeated
                } else {
                    failLocalFirst(
                        turnDiagnostics,
                        "repeated_response_guard",
                        retryNonRepeated.rejectionReason ?: "Conceptual response was replaced by a non-local candidate."
                    )
                }
            }
            val reply = TutorResponseSanitizer.avoidRepeatedOpening(
                currentReply = responseValidation.text,
                previousAssistantReply = previousAssistantForTopic?.content
            )
            val responseSource = responseValidation.source
            val (safePrompt, _) = OnDeviceSocraticEngine.antiSpoilerGuard(reply)

            if (latestTurnIdsBySession[request.sessionId] == turnId) {
                sessionState.turnMode = SocraticTurnMode.CONCEPTUAL_QA
                sessionState.activeConceptTopic = topicResolution.resolvedTopic
                sessionState.activeConceptRuleCard = ruleCard
                sessionState.activeBroadTopic = resolvedBroadTopic
                sessionState.activeConceptId = resolvedSemanticTopicId ?: sessionState.activeConceptId
                sessionState.activeReferent = topicResolution.resolvedReferent ?: topicResolution.resolvedTopic
                sessionState.previousUserIntent = conversationIntent.name
                sessionState.previousAssistantExplanation = safePrompt
                if (!topicResolution.shouldPreserveTopicHistory) {
                    sessionState.recentRelevantTurnIds.clear()
                }
                sessionState.recentRelevantTurnIds.add(turnId)
                ConceptualQuestionHandler.resetSocraticAttempt(sessionState)
            }
            val currentMastery = diagnosticEngine.getMastery(request.nodeId)
            if (latestTurnIdsBySession[request.sessionId] == turnId) db.chatDao().insert(
                ChatMessageEntity(
                    sessionId = request.sessionId,
                    nodeId = request.nodeId,
                    role = "tutor",
                    content = safePrompt,
                    createdAt = System.currentTimeMillis(),
                    tier = OnDeviceSocraticEngine.T1_ORIENTATION,
                    targetNodeId = request.nodeId,
                    hintCount = 0,
                    hintCap = OnDeviceSocraticEngine.MAX_HINTS,
                    spoilerSafe = true,
                    sourceMode = ConnectionMode.ON_DEVICE.label,
                    ragFormulaRefsJson = gson.toJson(
                        matchMentionedRagFormulas(retrieval, retrievalNodeIds, safePrompt)
                    )
                )
            )
            turnExecutionContext = turnExecutionContext.copy(lifecycle = TurnLifecycle.PERSISTED)
            TurnDiagnostics.logLifecycle(appContext, turnDiagnostics, TurnLifecycle.PERSISTED.name)
            TurnDiagnostics.logFinalResponse(
                appContext,
                turnDiagnostics,
                responseSource,
                safePrompt,
                responseValidation.fallbackActivated || responseSource == ResponseSource.FALLBACK,
                localGeneration.failureReason
            )
            return LearningTurnResponse(
                prompt = safePrompt,
                tier = OnDeviceSocraticEngine.T1_ORIENTATION,
                targetNodeId = request.nodeId,
                matchedNodeId = request.nodeId,
                rootCauseNodeId = null,
                rootCauseTitle = null,
                updatedMastery = currentMastery,
                isMastered = diagnosticEngine.isMastered(request.nodeId),
                classification = null,
                errorCode = null,
                hintCount = 0,
                hintCap = OnDeviceSocraticEngine.MAX_HINTS,
                spoilerSafe = true,
                sourceMode = ConnectionMode.ON_DEVICE,
                ragRecordIds = retrieval.recordIds,
                fallbackReason = localGeneration.failureReason,
                turnId = turnId,
                responseSource = responseSource
            )
        }

        if (
            quickActionIntent != null &&
            conversationIntent != SocraticReplyFormatter.ConversationIntent.SOLVE_PROBLEM
        ) {
            val activeTargetId = previousAssistantForTopic?.targetNodeId ?: request.nodeId
            val targetKgNode = kgDocument.nodes.firstOrNull { it.id == activeTargetId }
                ?: kgDocument.nodes.first()
            val retrievalNodeIds = linkedSetOf(request.nodeId, activeTargetId)
                .apply {
                    addAll(kgDocument.nodes.firstOrNull { it.id == request.nodeId }?.prerequisites.orEmpty())
                    addAll(targetKgNode.prerequisites)
                }
            val latestStudentAnswer = if (SocraticReplyFormatter.isContextualFollowUp(request.message)) {
                latestUserQuestion.ifBlank { request.message }
            } else {
                request.message
            }
            val conceptualFollowUp =
                sessionState.turnMode == SocraticTurnMode.CONCEPTUAL_QA
            val retrievalQuery = if (conceptualFollowUp) {
                listOf(sessionState.activeConceptTopic.orEmpty(), request.message)
                    .filter(String::isNotBlank)
                    .joinToString("\n")
            } else {
                listOf(problemContext, latestStudentAnswer)
                    .filter { it.isNotBlank() }
                    .joinToString("\n")
            }
            val retrieval = ragCorpus.retrieve(
                retrievalNodeIds,
                retrievalQuery,
                limit = 2,
                preferredNodeId = request.nodeId
            )
            turnExecutionContext = turnExecutionContext.copy(
                currentRagContext = retrieval.recordIds,
                currentEvidence = retrieval.toPromptContext(maxChars = 900).takeIf(String::isNotBlank)?.let(::listOf).orEmpty(),
                isGrounded = retrieval.recordIds.isNotEmpty()
            )
            turnDiagnostics = turnDiagnostics.copy(
                effectiveRetrievalQuery = retrievalQuery,
                retrievedChunkIds = retrieval.recordIds,
                retrievedChunkScores = retrieval.recordScores,
                validatorEvidence = retrieval.toPromptContext(maxChars = 900),
                grounded = true
            )
            val ruleCard = sessionState.activeConceptRuleCard
                ?: retrieval.ruleCards.firstOrNull { it.nodeId == request.nodeId }
                ?: retrieval.ruleCards.firstOrNull()
            val nodeSpec = PhysicsCurriculum.getNode(request.nodeId)
            val concept = sessionState.activeConceptTopic?.takeIf { conceptualFollowUp }
                ?: request.topicFocus?.takeIf { it.isNotBlank() }
                ?: latestStudentAnswer.takeIf {
                    !SocraticReplyFormatter.isContextualFollowUp(it)
                }
                ?: ruleCard?.summaryGdpt2018?.substringBefore(". ")
                ?: targetKgNode.coreConceptsAndConditions.firstOrNull().orEmpty()
            val unitHint = ruleCard?.formulasAndUnits
                ?.firstOrNull {
                    it.contains("đơn vị", ignoreCase = true) || it.contains(
                        "tính bằng",
                        ignoreCase = true
                    )
                }
                ?: ruleCard?.formulasAndUnits?.firstOrNull().orEmpty()
            val quickActionProblemContext = if (conceptualFollowUp) {
                sessionState.activeConceptTopic.orEmpty()
            } else {
                recognizedImageText.takeIf { it.isNotBlank() }
                    ?: activeProblemStatement.takeIf { it != nodeSpec.sampleQuestionStem }
            }
                ?: retrieval.questions.firstOrNull()?.stem.orEmpty()
            val localReply = SocraticReplyFormatter.quickActionReply(
                intent = quickActionIntent,
                nodeId = request.nodeId,
                nodeTitle = nodeSpec.title,
                concept = concept,
                unitHint = unitHint,
                activeProblemStatement = quickActionProblemContext,
                sessionId = request.sessionId,
                latestUserQuestion = latestStudentAnswer,
                immediatelyPrecedingAssistantResponse = previousAssistantForTopic?.content.orEmpty(),
                recentAssistantMessages = recentAssistantMessages,
                conversationIntent = conversationIntent
            )
            var replyCandidate = localReply
            var responseSource = ResponseSource.QUICK_ACTION_TEMPLATE
            var activeMode = ConnectionMode.ON_DEVICE
            if (
                byokAllowed &&
                (imageUri == null || imageBase64 != null)
            ) {
                TurnDiagnostics.logByokInvocation(appContext, turnDiagnostics, "started")
                val byokReply = byokClient.generateSocraticReply(
                    config = config,
                    targetNode = targetKgNode,
                    ruleCard = ruleCard,
                    tier = sessionState.currentTier,
                    hintCount = sessionState.hintsUsedOnIssue,
                    diagnosedCategory = null,
                    diagnosedSymptom = null,
                    studentMessage = request.message,
                    interruptedContext = null,
                    imageBase64 = imageBase64,
                    ragQuestions = retrieval.questions,
                    ragRetrieval = retrieval,
                    problemContext = problemContext,
                    activeProblemStatement = activeProblemStatement,
                    latestAnswer = latestStudentAnswer,
                    focusedGuidance = localReply,
                    quickActionIntent = quickActionIntent,
                    conversationIntent = conversationIntent,
                    conversationHistory = conversationHistory,
                    sessionId = request.sessionId,
                    latestUserQuestion = latestStudentAnswer,
                    immediatelyPrecedingAssistantResponse = previousAssistantForTopic?.content.orEmpty(),
                    recentAssistantMessages = recentAssistantMessages,
                    onStatus = onByokStatus
                )
                TurnDiagnostics.logByokInvocation(
                    appContext,
                    turnDiagnostics,
                    if (byokReply.reply.isNullOrBlank()) "failed" else "completed",
                    outputChars = byokReply.reply?.length,
                    failureReason = byokReply.failureReason
                )
                byokFailureReason = byokReply.failureReason
                byokFailureStatusCode = byokReply.httpStatusCode
                if (!byokReply.reply.isNullOrBlank()) {
                    replyCandidate = byokReply.reply
                    activeMode = ConnectionMode.BYOK_DIRECT
                    responseSource = ResponseSource.BYOK_LLM
                } else if (byokFailureStatusCode in RETRYABLE_BYOK_STATUS_CODES) {
                    replyCandidate = SocraticReplyFormatter.serviceUnavailableFallback(
                        request.nodeId,
                        problemContext,
                        replyCandidate
                    )
                    responseSource = ResponseSource.FALLBACK
                }
            }

            val localGeneration = if (
                activeMode == ConnectionMode.ON_DEVICE &&
                byokFailureStatusCode !in RETRYABLE_BYOK_STATUS_CODES
            ) {
                generateSmallLlmReply(
                    request = request,
                    node = nodeSpec,
                    tier = sessionState.currentTier,
                    hintCount = sessionState.hintsUsedOnIssue,
                    errorContext = previousAssistantForTopic?.errorCategory,
                    retrieval = retrieval,
                    activeProblemStatement = quickActionProblemContext,
                    latestAnswer = latestStudentAnswer,
                    recentConversation = recentConversation,
                    quickActionIntent = quickActionIntent,
                    conversationIntent = conversationIntent,
                    activeTopicQuestion = if (conceptualFollowUp) {
                        sessionState.activeConceptTopic.orEmpty()
                    } else {
                        latestStudentAnswer
                    },
                    previousAssistantExplanation = previousAssistantForTopic?.content.orEmpty(),
                    sessionId = request.sessionId,
                    recentAssistantMessages = recentAssistantMessages,
                    latestUserQuestion = latestStudentAnswer,
                    requireLocalOutput = localFirstForTurn,
                    turnDiagnostics = turnDiagnostics.copy(
                        activeTopic = if (conceptualFollowUp) {
                            sessionState.activeConceptTopic.orEmpty()
                        } else latestStudentAnswer,
                        retrievedChunkIds = retrieval.recordIds
                    )
                )
            } else {
                SmallLlmGeneration()
            }
            localGeneration.reply?.let {
                val sanitized = TutorResponseSanitizer.sanitizeWithProvenance(
                    raw = it,
                    fallback = replyCandidate,
                    candidateSource = localGeneration.responseSource ?: responseSource,
                    fallbackSource = ResponseSource.FALLBACK
                )
                replyCandidate = sanitized.text
                responseSource = sanitized.source
                if (sanitized.fallbackActivated) {
                    if (localFirstForTurn) {
                        failLocalFirst(
                            turnDiagnostics,
                            "sanitizer_rejection",
                            sanitized.rejectionReason ?: "Generated local output was rejected by the sanitizer."
                        )
                    }
                    TurnDiagnostics.logFallback(
                        appContext,
                        turnDiagnostics,
                        sanitized.rejectionReason ?: "sanitizer_rejection"
                    )
                }
            }
            if (localGeneration.failureReason != null) {
                responseSource = ResponseSource.FALLBACK
                TurnDiagnostics.logFallback(appContext, turnDiagnostics, localGeneration.failureReason)
            }
            var localReplacementReason: String? = null
            replyCandidate = if (conceptualFollowUp) {
                val sanitized = TutorResponseSanitizer.sanitizeWithProvenance(
                    raw = replyCandidate,
                    fallback = localReply,
                    candidateSource = responseSource,
                    fallbackSource = ResponseSource.FALLBACK
                )
                responseSource = sanitized.source
                if (sanitized.fallbackActivated) {
                    localReplacementReason = sanitized.rejectionReason ?: "sanitizer_rejection"
                    if (localFirstForTurn && latestTurnIdsBySession[request.sessionId] == turnId) {
                        failLocalFirst(
                            turnDiagnostics,
                            "sanitizer_rejection",
                            sanitized.rejectionReason ?: "Generated local output was rejected by the sanitizer."
                        )
                    }
                    TurnDiagnostics.logFallback(
                        appContext,
                        turnDiagnostics,
                        sanitized.rejectionReason ?: "sanitizer_rejection"
                    )
                }
                sanitized.text
            } else {
                val finalized = SocraticReplyFormatter.finalizeNextPromptWithProvenance(
                    candidate = replyCandidate,
                    activeProblemStatement = problemContext,
                    latestAnswer = latestStudentAnswer,
                    nodeId = request.nodeId,
                    tier = sessionState.currentTier,
                    hintCount = sessionState.hintsUsedOnIssue,
                    recentTutorPrompts = recentTutorPrompts,
                    recentConversation = recentConversation,
                    applyFirstLawProgress = false,
                    candidateSource = responseSource
                )
                if (finalized.rejectionReason != null) {
                    localReplacementReason = finalized.rejectionReason
                }
                responseSource = finalized.source
                finalized.text
            }
            if (
                request.nodeId == "MAG12_N2" &&
                !SocraticReplyFormatter.isValidMagneticForceQuickActionReply(replyCandidate, quickActionIntent)
            ) {
                localReplacementReason = "invalid_magnetic_force_response"
                replyCandidate = localReply
                responseSource = ResponseSource.QUICK_ACTION_TEMPLATE
            }
            if (
                quickActionIntent != SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE &&
                (
                        SocraticReplyFormatter.isRepeatedAssistantReply(
                            replyCandidate,
                            previousAssistantForValidation.orEmpty()
                        ) ||
                                (
                                        topicResolution.preserveResponseRequirements &&
                                                recentAssistantMessages.any {
                                                    SocraticReplyFormatter.isRepeatedAssistantReply(replyCandidate, it)
                                                }
                                        )
                        )
            ) {
                localReplacementReason = "repeated_assistant_reply"
                replyCandidate = localReply
                responseSource = ResponseSource.QUICK_ACTION_TEMPLATE
            }
            if (conceptualFollowUp) {
                val activeTopic = sessionState.activeConceptTopic ?: latestStudentAnswer
                val nonRepeated = ConceptualQuestionHandler.avoidRepeatedReplyWithProvenance(
                    question = activeTopic,
                    reply = replyCandidate,
                    previousAssistantReply = previousAssistantForValidation.takeUnless {
                        quickActionIntent == SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE
                    },
                    intent = conversationIntent,
                    facts = ConceptualQuestionHandler.relevantFacts(activeTopic, ruleCard),
                    responseSource = responseSource
                )
                if (nonRepeated.rejectionReason != null) {
                    localReplacementReason = nonRepeated.rejectionReason
                }
                replyCandidate = nonRepeated.text
                responseSource = nonRepeated.source
            }
            val validation = TutorResponseValidator.validateWithProvenance(
                question = if (topicResolution.isFollowUp) {
                    topicResolution.resolvedTopic
                } else {
                    request.message
                },
                intent = conversationIntent,
                candidate = replyCandidate,
                candidateSource = responseSource,
                previousAssistantReply = previousAssistantForValidation.orEmpty(),
                fallback = localReply,
                fallbackSource = ResponseSource.FALLBACK,
                turnContext = turnExecutionContext
            )
            val validationDiag = turnDiagnostics.copy(
                rawCandidate = localGeneration.rawCandidate ?: localGeneration.reply ?: replyCandidate,
                parsedCandidate = replyCandidate,
                validatorMethod = "TutorResponseValidator.validateWithProvenance"
            )
            TurnDiagnostics.logValidation(appContext, validationDiag, validation)
            replyCandidate = validation.text
            responseSource = validation.source
            if (
                latestTurnIdsBySession[request.sessionId] == turnId &&
                localFirstForTurn &&
                (validation.source != ResponseSource.LOCAL_LLM || !validation.candidateAccepted)
            ) {
                failLocalFirst(
                    turnDiagnostics,
                    "response_validation",
                    validation.rejectionReason
                        ?: localReplacementReason
                        ?: "local_output_not_accepted:${validation.source.name}"
                )
            }
            if (validation.fallbackActivated && localGeneration.failureReason == null) {
                TurnDiagnostics.logFallback(
                    appContext,
                    turnDiagnostics,
                    validation.rejectionReason ?: "candidate_rejected_by_response_validation"
                )
            }
            replyCandidate = TutorResponseSanitizer.avoidRepeatedOpening(
                currentReply = replyCandidate,
                previousAssistantReply = previousAssistantForTopic?.content
            )
            val (safePrompt, _) = OnDeviceSocraticEngine.antiSpoilerGuard(replyCandidate)
            val ragFormulaRefs = matchMentionedRagFormulas(retrieval, retrievalNodeIds, safePrompt)
            db.chatDao().updateNodeAndFormulaRefs(
                id = learnerMessageId,
                nodeId = request.nodeId,
                ragFormulaRefsJson = null
            )
            if (latestTurnIdsBySession[request.sessionId] == turnId) db.chatDao().insert(
                ChatMessageEntity(
                    sessionId = request.sessionId,
                    nodeId = request.nodeId,
                    role = "tutor",
                    content = safePrompt,
                    createdAt = System.currentTimeMillis(),
                    tier = sessionState.currentTier,
                    targetNodeId = activeTargetId,
                    rootCauseNodeId = latestTutorMessage?.rootCauseNodeId,
                    hintCount = sessionState.hintsUsedOnIssue,
                    hintCap = OnDeviceSocraticEngine.MAX_HINTS,
                    spoilerSafe = true,
                    errorCode = latestTutorMessage?.errorCode,
                    errorCategory = latestTutorMessage?.errorCategory,
                    sourceMode = activeMode.label,
                    ragFormulaRefsJson = gson.toJson(ragFormulaRefs)
                )
            )
            val currentMastery = diagnosticEngine.getMastery(request.nodeId)
            val fallbackReason = localGeneration.failureReason
                ?: if (byokAllowed && activeMode == ConnectionMode.ON_DEVICE) {
                    byokFailureReason
                        ?: "BYOK chưa trả lời được; lượt này dùng gia sư cục bộ. Cấu hình vẫn được giữ và sẽ thử lại ở lượt sau."
                } else null
            turnExecutionContext = turnExecutionContext.copy(lifecycle = TurnLifecycle.PERSISTED)
            TurnDiagnostics.logLifecycle(appContext, turnDiagnostics, TurnLifecycle.PERSISTED.name)
            TurnDiagnostics.logFinalResponse(
                appContext,
                turnDiagnostics,
                responseSource,
                safePrompt,
                validation.fallbackActivated || responseSource == ResponseSource.FALLBACK,
                fallbackReason
            )
            return LearningTurnResponse(
                prompt = safePrompt,
                tier = sessionState.currentTier,
                targetNodeId = activeTargetId,
                matchedNodeId = request.nodeId,
                rootCauseNodeId = latestTutorMessage?.rootCauseNodeId,
                rootCauseTitle = latestTutorMessage?.rootCauseNodeId
                    ?.let { kgDocument.nodes.firstOrNull { node -> node.id == it }?.title },
                updatedMastery = currentMastery,
                isMastered = diagnosticEngine.isMastered(request.nodeId),
                classification = latestTutorMessage?.errorCategory,
                errorCode = latestTutorMessage?.errorCode,
                hintCount = sessionState.hintsUsedOnIssue,
                hintCap = OnDeviceSocraticEngine.MAX_HINTS,
                spoilerSafe = true,
                sourceMode = activeMode,
                ragRecordIds = retrieval.recordIds,
                fallbackReason = fallbackReason,
                turnId = turnId,
                responseSource = responseSource
            )
        }

        // Handle Barge-in interruption without penalizing BKT
        val isSolveRequest = SocraticReplyFormatter.isSolveRequest(request.message)
        if (request.interruptedContext != null || isSolveRequest) {
            val targetId = request.nodeId
            val targetKgNode = kgDocument.nodes.firstOrNull { it.id == targetId } ?: kgDocument.nodes.first()
            val retrievalNodeIds = linkedSetOf(targetId).apply { addAll(targetKgNode.prerequisites) }
            val retrievalQuery = listOf(problemContext, request.message).filter { it.isNotBlank() }.joinToString("\n")
            val retrieval = ragCorpus.retrieve(
                retrievalNodeIds,
                retrievalQuery,
                limit = 2,
                preferredNodeId = request.nodeId
            )
            turnExecutionContext = turnExecutionContext.copy(
                currentRagContext = retrieval.recordIds,
                currentEvidence = retrieval.toPromptContext(maxChars = 900).takeIf(String::isNotBlank)?.let(::listOf).orEmpty(),
                isGrounded = retrieval.recordIds.isNotEmpty()
            )
            turnDiagnostics = turnDiagnostics.copy(
                effectiveRetrievalQuery = retrievalQuery,
                retrievedChunkIds = retrieval.recordIds,
                retrievedChunkScores = retrieval.recordScores,
                validatorEvidence = retrieval.toPromptContext(maxChars = 900),
                grounded = true
            )
            val learnerFormulaRefs = matchMentionedRagFormulas(retrieval, retrievalNodeIds, request.message)
            db.chatDao().updateNodeAndFormulaRefs(
                id = learnerMessageId,
                nodeId = request.nodeId,
                ragFormulaRefsJson = gson.toJson(learnerFormulaRefs)
            )
            val ruleCard = retrieval.ruleCards.firstOrNull { it.nodeId == request.nodeId }
                ?: retrieval.ruleCards.firstOrNull()

            val focusedReply = SocraticReplyFormatter.stepOneReply(
                request.message,
                problemContext,
                request.nodeId
            )
            var replyCandidate = focusedReply ?: request.interruptedContext?.let { interrupted ->
                buildLocalBargeInReply(
                    spec,
                    ruleCard?.validityConditions?.firstOrNull(),
                    interrupted,
                    request.message
                )
            } ?: OnDeviceSocraticEngine.SAFE_FALLBACK_PROMPT
            replyCandidate = enrichOfflineReply(
                studentMessage = request.message,
                socraticMessage = replyCandidate,
                spec = spec,
                retrieval = retrieval,
                activeProblemStatement = problemContext,
                latestAnswer = request.message,
                tier = sessionState.currentTier,
                hintCount = sessionState.hintsUsedOnIssue,
                recentTutorPrompts = recentTutorPrompts,
                recentConversation = recentConversation
            )
            val groundedFallback = replyCandidate
            var responseSource = ResponseSource.RULE_BASED
            var activeMode = ConnectionMode.ON_DEVICE

            if (byokAllowed && (imageUri == null || imageBase64 != null)) {
                TurnDiagnostics.logByokInvocation(appContext, turnDiagnostics, "started")
                val byokReply = byokClient.generateSocraticReply(
                    config = config,
                    targetNode = targetKgNode,
                    ruleCard = ruleCard,
                    tier = sessionState.currentTier,
                    hintCount = sessionState.hintsUsedOnIssue,
                    diagnosedCategory = null,
                    diagnosedSymptom = null,
                    studentMessage = request.message,
                    interruptedContext = request.interruptedContext,
                    imageBase64 = imageBase64,
                    ragRetrieval = retrieval,
                    problemContext = problemContext,
                    activeProblemStatement = activeProblemStatement,
                    latestAnswer = request.message,
                    focusedGuidance = focusedReply,
                    conversationHistory = conversationHistory,
                    onStatus = onByokStatus
                )
                TurnDiagnostics.logByokInvocation(
                    appContext,
                    turnDiagnostics,
                    if (byokReply.reply.isNullOrBlank()) "failed" else "completed",
                    outputChars = byokReply.reply?.length,
                    failureReason = byokReply.failureReason
                )
                byokFailureReason = byokReply.failureReason
                byokFailureStatusCode = byokReply.httpStatusCode
                if (!byokReply.reply.isNullOrBlank()) {
                    replyCandidate = byokReply.reply
                    activeMode = ConnectionMode.BYOK_DIRECT
                    responseSource = ResponseSource.BYOK_LLM
                } else if (byokFailureStatusCode in RETRYABLE_BYOK_STATUS_CODES) {
                    replyCandidate = SocraticReplyFormatter.serviceUnavailableFallback(
                        request.nodeId,
                        problemContext,
                        replyCandidate
                    )
                    responseSource = ResponseSource.FALLBACK
                }
            }

            val localGeneration = if (
                activeMode == ConnectionMode.ON_DEVICE &&
                byokFailureStatusCode !in RETRYABLE_BYOK_STATUS_CODES
            ) {
                generateSmallLlmReply(
                    request = request,
                    node = spec,
                    tier = sessionState.currentTier,
                    hintCount = sessionState.hintsUsedOnIssue,
                    errorContext = latestTutorMessage?.errorCategory,
                    retrieval = retrieval,
                    activeProblemStatement = problemContext,
                    latestAnswer = request.message,
                    recentConversation = recentConversation,
                    turnDiagnostics = turnDiagnostics.copy(
                        activeTopic = request.topicFocus?.takeIf { it.isNotBlank() } ?: request.message,
                        retrievedChunkIds = retrieval.recordIds
                    ),
                    requireLocalOutput = localFirstForTurn
                )
            } else {
                SmallLlmGeneration()
            }
            localGeneration.reply?.let {
                val sanitized = TutorResponseSanitizer.sanitizeWithProvenance(
                    raw = it,
                    fallback = replyCandidate,
                    candidateSource = localGeneration.responseSource ?: responseSource,
                    fallbackSource = ResponseSource.FALLBACK
                )
                replyCandidate = sanitized.text
                responseSource = sanitized.source
                if (sanitized.fallbackActivated) {
                    if (localFirstForTurn) {
                        failLocalFirst(
                            turnDiagnostics,
                            "sanitizer_rejection",
                            sanitized.rejectionReason ?: "Generated local output was rejected by the sanitizer."
                        )
                    }
                    TurnDiagnostics.logFallback(
                        appContext,
                        turnDiagnostics,
                        sanitized.rejectionReason ?: "sanitizer_rejection"
                    )
                }
            }
            if (localGeneration.failureReason != null) {
                responseSource = ResponseSource.FALLBACK
                TurnDiagnostics.logFallback(appContext, turnDiagnostics, localGeneration.failureReason)
            }
            val finalized = SocraticReplyFormatter.finalizeNextPromptWithProvenance(
                candidate = replyCandidate,
                activeProblemStatement = problemContext,
                latestAnswer = request.message,
                nodeId = request.nodeId,
                tier = sessionState.currentTier,
                hintCount = sessionState.hintsUsedOnIssue,
                recentTutorPrompts = recentTutorPrompts,
                recentConversation = recentConversation,
                candidateSource = responseSource
            )
            replyCandidate = finalized.text
            responseSource = finalized.source
            val validation = TutorResponseValidator.validateFinalResponseWithProvenance(
                question = "$problemContext\n${request.message}",
                candidate = replyCandidate,
                candidateSource = responseSource,
                fallback = groundedFallback,
                fallbackSource = ResponseSource.FALLBACK,
                turnContext = turnExecutionContext
            )
            TurnDiagnostics.logValidation(
                appContext,
                turnDiagnostics.copy(
                    rawCandidate = localGeneration.rawCandidate ?: localGeneration.reply ?: replyCandidate,
                    parsedCandidate = replyCandidate,
                    validatorMethod = "TutorResponseValidator.validateFinalResponseWithProvenance"
                ),
                validation
            )
            replyCandidate = validation.text
            responseSource = validation.source
            if (validation.fallbackActivated && localGeneration.failureReason == null) {
                TurnDiagnostics.logFallback(
                    appContext,
                    turnDiagnostics,
                    validation.rejectionReason ?: "candidate_rejected_by_response_validation"
                )
            }
            replyCandidate = TutorResponseSanitizer.avoidRepeatedOpening(
                currentReply = replyCandidate,
                previousAssistantReply = latestTutorMessage?.content
            )
            val (safePrompt, _) = OnDeviceSocraticEngine.antiSpoilerGuard(replyCandidate)
            val ragFormulaRefs = matchMentionedRagFormulas(retrieval, retrievalNodeIds, safePrompt)
            val currentMastery = diagnosticEngine.getMastery(request.nodeId)

            if (latestTurnIdsBySession[request.sessionId] == turnId) db.chatDao().insert(
                ChatMessageEntity(
                    sessionId = request.sessionId,
                    nodeId = request.nodeId,
                    role = "tutor",
                    content = safePrompt,
                    createdAt = System.currentTimeMillis(),
                    tier = sessionState.currentTier,
                    targetNodeId = targetId,
                    rootCauseNodeId = null,
                    hintCount = sessionState.hintsUsedOnIssue,
                    hintCap = OnDeviceSocraticEngine.MAX_HINTS,
                    spoilerSafe = true,
                    sourceMode = activeMode.label
                )
            )

            val fallbackReason = localGeneration.failureReason
                ?: if (byokAllowed && activeMode == ConnectionMode.ON_DEVICE) {
                    byokFailureReason
                        ?: "BYOK chưa trả lời được; lượt này dùng gia sư cục bộ. Cấu hình vẫn được giữ và sẽ thử lại ở lượt sau."
                } else null
            turnExecutionContext = turnExecutionContext.copy(lifecycle = TurnLifecycle.PERSISTED)
            TurnDiagnostics.logLifecycle(appContext, turnDiagnostics, TurnLifecycle.PERSISTED.name)
            TurnDiagnostics.logFinalResponse(
                appContext,
                turnDiagnostics,
                responseSource,
                safePrompt,
                validation.fallbackActivated || responseSource == ResponseSource.FALLBACK,
                fallbackReason
            )
            return LearningTurnResponse(
                prompt = safePrompt,
                tier = sessionState.currentTier,
                targetNodeId = targetId,
                matchedNodeId = request.nodeId,
                rootCauseNodeId = null,
                rootCauseTitle = targetKgNode.title,
                updatedMastery = currentMastery,
                isMastered = diagnosticEngine.isMastered(request.nodeId),
                classification = null,
                errorCode = null,
                hintCount = sessionState.hintsUsedOnIssue,
                hintCap = OnDeviceSocraticEngine.MAX_HINTS,
                spoilerSafe = true,
                sourceMode = activeMode,
                ragRecordIds = retrieval.recordIds,
                fallbackReason = fallbackReason,
                turnId = turnId,
                responseSource = responseSource
            )
        }

        // Standard Socratic Turn: Evaluate + Run On-Device Diagnostic & Socratic Engines
        check(SocraticReplyFormatter.shouldAssessStudentAttempt(request.message)) {
            "A conversational command must not enter the student-attempt pipeline."
        }
        val assessment = evaluateStudentAttempt(
            request.nodeId,
            request.message,
            problemContext,
            recentConversation
        )
        val isCorrect = assessment == true
        val diagAttempt = diagnosticEngine.processAttempt(
            questionId = request.questionId.ifBlank { spec.sampleQuestionId },
            askedNodeId = request.nodeId,
            studentAnswer = request.message,
            isCorrect = isCorrect,
            hintsUsed = sessionState.hintsUsedOnIssue,
            assessmentEligible = assessment != null
        )
        val routeToAskedNode = (
                diagAttempt.rootCauseNodeId != null &&
                        (diagAttempt.diagnosis?.matchedBy != "misconception_rule" ||
                                diagAttempt.diagnosis.matchedNodeId != diagAttempt.rootCauseNodeId)
                )
        val socraticDiagnosis = if (routeToAskedNode) {
            diagAttempt.copy(
                rootCauseNodeId = null,
                rootCauseTitle = null,
                diagnosis = diagnosticEngine.classifyError(request.nodeId, request.nodeId, request.message)
            )
        } else {
            diagAttempt
        }
        val firstLawErrorCategory = StudentAttemptEvaluator.firstLawSignErrorCategory(
            nodeId = request.nodeId,
            message = request.message,
            problemContext = problemContext,
            recentConversation = recentConversation
        )
        val diagnosisForTurn = if (firstLawErrorCategory != null) {
            val signMisconception = kgDocument.nodes
                .firstOrNull { it.id == request.nodeId }
                ?.misconceptions
                ?.firstOrNull { it.category == firstLawErrorCategory }
            val diagnosis = socraticDiagnosis.diagnosis
            if (diagnosis != null && signMisconception != null) {
                socraticDiagnosis.copy(
                    diagnosis = diagnosis.copy(
                        errorCode = signMisconception.code,
                        category = signMisconception.category,
                        symptom = signMisconception.symptom
                    )
                )
            } else {
                socraticDiagnosis
            }
        } else {
            socraticDiagnosis
        }
        val socraticStep = socraticEngine.step(
            diagnosticResult = diagnosisForTurn,
            isCorrect = isCorrect,
            sessionState = sessionState,
            studentAnswer = request.message,
            activeProblemStatement = problemContext,
            recentConversation = recentConversation
        )

        // Persist updated BKT mastery in Room
        val updatedState = diagnosticEngine.stateNodes.getValue(request.nodeId)
        if (assessment != null) {
            db.masteryDao().upsert(
                MasteryEntity(
                    nodeId = request.nodeId,
                    probability = updatedState.pMastery,
                    attempts = updatedState.attempts,
                    hintsUsed = socraticStep.hintsUsedOnIssue,
                    updatedAt = System.currentTimeMillis(),
                    correctCount = updatedState.correctCount,
                    title = updatedState.title,
                    chapter = updatedState.chapter,
                    level = spec.level,
                    threshold = updatedState.threshold
                )
            )
        }

        // Persist diagnosed error to Room error_log
        if (!isCorrect && diagnosisForTurn.diagnosis != null) {
            db.errorDao().insert(
                ErrorEntity(
                    nodeId = request.nodeId,
                    classification = diagnosisForTurn.diagnosis.category,
                    errorCode = diagnosisForTurn.diagnosis.errorCode,
                    message = request.message,
                    rootCauseNodeId = diagAttempt.rootCauseNodeId ?: socraticStep.targetNodeId,
                    createdAt = System.currentTimeMillis()
                )
            )
        }

        val targetId = socraticStep.targetNodeId
        val targetKgNode = kgDocument.nodes.firstOrNull { it.id == targetId } ?: kgDocument.nodes.first()
        val retrievalNodeIds = linkedSetOf(request.nodeId)
            .apply {
                addAll(kgDocument.nodes.firstOrNull { it.id == request.nodeId }?.prerequisites.orEmpty())
                add(targetId)
                addAll(targetKgNode.prerequisites)
            }
        val retrievalQuery = listOf(problemContext, request.message).filter { it.isNotBlank() }.joinToString("\n")
        val retrieval = ragCorpus.retrieve(
            retrievalNodeIds,
            retrievalQuery,
            limit = 2,
            preferredNodeId = request.nodeId
        )
        turnExecutionContext = turnExecutionContext.copy(
            currentRagContext = retrieval.recordIds,
            currentEvidence = retrieval.toPromptContext(maxChars = 900).takeIf(String::isNotBlank)?.let(::listOf).orEmpty(),
            isGrounded = retrieval.recordIds.isNotEmpty()
        )
        turnDiagnostics = turnDiagnostics.copy(
            effectiveRetrievalQuery = retrievalQuery,
            retrievedChunkIds = retrieval.recordIds,
            retrievedChunkScores = retrieval.recordScores,
            validatorEvidence = retrieval.toPromptContext(maxChars = 900),
            grounded = true,
            resolvedReferent = topicResolution.resolvedReferent ?: topicResolution.resolvedTopic,
            activeBroadTopic = topicResolution.broadTopic
        )
        val learnerFormulaRefs = matchMentionedRagFormulas(retrieval, retrievalNodeIds, request.message)
        db.chatDao().updateNodeAndFormulaRefs(
            id = learnerMessageId,
            nodeId = request.nodeId,
            ragFormulaRefsJson = gson.toJson(learnerFormulaRefs)
        )
        val ruleCard = retrieval.ruleCards.firstOrNull { it.nodeId == request.nodeId }
            ?: retrieval.ruleCards.firstOrNull()

        // Enrich with RAG / Quick-chip guidance when offline, or call BYOK Direct if configured & online
        val focusedReply = if (
            socraticStep.reachedHintLimit ||
            (imageUri != null && recognizedImageText.isBlank())
        ) {
            null
        } else {
            SocraticReplyFormatter.stepOneReply(request.message, problemContext, request.nodeId)
        }
        var replyCandidate = focusedReply ?: enrichOfflineReply(
            studentMessage = request.message,
            socraticMessage = socraticStep.assistantMessage,
            spec = PhysicsCurriculum.getNode(targetId),
            retrieval = retrieval,
            activeProblemStatement = activeProblemStatement,
            latestAnswer = request.message,
            tier = socraticStep.tier,
            hintCount = socraticStep.hintsUsedOnIssue,
            recentTutorPrompts = recentTutorPrompts,
            recentConversation = recentConversation
        )
        if (focusedReply != null) {
            replyCandidate = SocraticReplyFormatter.finalizeNextPrompt(
                candidate = replyCandidate,
                activeProblemStatement = problemContext,
                latestAnswer = request.message,
                nodeId = request.nodeId,
                tier = socraticStep.tier,
                hintCount = socraticStep.hintsUsedOnIssue,
                recentTutorPrompts = recentTutorPrompts,
                recentConversation = recentConversation
            )
        }
        val groundedFallback = replyCandidate
        var responseSource = ResponseSource.RULE_BASED
        var activeMode = ConnectionMode.ON_DEVICE

        if (
            byokAllowed &&
            !socraticStep.reachedHintLimit &&
            (imageUri == null || imageBase64 != null)
        ) {
            TurnDiagnostics.logByokInvocation(appContext, turnDiagnostics, "started")
            val byokReply = byokClient.generateSocraticReply(
                config = config,
                targetNode = targetKgNode,
                ruleCard = ruleCard,
                tier = socraticStep.tier,
                hintCount = socraticStep.hintsUsedOnIssue,
                diagnosedCategory = socraticStep.category,
                diagnosedSymptom = diagnosisForTurn.diagnosis?.symptom,
                studentMessage = request.message,
                interruptedContext = null,
                imageBase64 = imageBase64,
                ragQuestions = retrieval.questions,
                ragRetrieval = retrieval,
                problemContext = problemContext,
                activeProblemStatement = activeProblemStatement,
                latestAnswer = request.message,
                focusedGuidance = focusedReply,
                conversationHistory = conversationHistory,
                onStatus = onByokStatus
            )
            TurnDiagnostics.logByokInvocation(
                appContext,
                turnDiagnostics,
                if (byokReply.reply.isNullOrBlank()) "failed" else "completed",
                outputChars = byokReply.reply?.length,
                failureReason = byokReply.failureReason
            )
            byokFailureReason = byokReply.failureReason
            byokFailureStatusCode = byokReply.httpStatusCode
            if (!byokReply.reply.isNullOrBlank()) {
                replyCandidate = byokReply.reply
                activeMode = ConnectionMode.BYOK_DIRECT
                responseSource = ResponseSource.BYOK_LLM
            } else if (byokFailureStatusCode in RETRYABLE_BYOK_STATUS_CODES) {
                replyCandidate = SocraticReplyFormatter.serviceUnavailableFallback(
                    request.nodeId,
                    problemContext,
                    replyCandidate
                )
                responseSource = ResponseSource.FALLBACK
            }
        }

        val localGeneration = if (
            activeMode == ConnectionMode.ON_DEVICE &&
            !socraticStep.reachedHintLimit &&
            byokFailureStatusCode !in RETRYABLE_BYOK_STATUS_CODES
        ) {
            generateSmallLlmReply(
                request = request,
                node = PhysicsCurriculum.getNode(targetId),
                tier = socraticStep.tier,
                hintCount = socraticStep.hintsUsedOnIssue,
                errorContext = listOfNotNull(
                    socraticStep.errorCode,
                    socraticStep.category,
                    diagnosisForTurn.diagnosis?.symptom
                )
                    .joinToString(" • "),
                retrieval = retrieval,
                activeProblemStatement = problemContext,
                latestAnswer = request.message,
                recentConversation = recentConversation,
                turnDiagnostics = turnDiagnostics.copy(
                    activeTopic = request.topicFocus?.takeIf { it.isNotBlank() } ?: request.message,
                    retrievedChunkIds = retrieval.recordIds
                )
            )
        } else {
            SmallLlmGeneration()
        }
        localGeneration.reply?.let {
            val sanitized = TutorResponseSanitizer.sanitizeWithProvenance(
                raw = it,
                fallback = replyCandidate,
                candidateSource = localGeneration.responseSource ?: responseSource,
                fallbackSource = ResponseSource.FALLBACK
            )
            replyCandidate = sanitized.text
            responseSource = sanitized.source
            if (sanitized.fallbackActivated) {
                if (localFirstForTurn) {
                    failLocalFirst(
                        turnDiagnostics,
                        "sanitizer_rejection",
                        sanitized.rejectionReason ?: "Generated local output was rejected by the sanitizer."
                    )
                }
                TurnDiagnostics.logFallback(
                    appContext,
                    turnDiagnostics,
                    sanitized.rejectionReason ?: "sanitizer_rejection"
                )
            }
        }
        if (localGeneration.failureReason != null) {
            responseSource = ResponseSource.FALLBACK
            TurnDiagnostics.logFallback(appContext, turnDiagnostics, localGeneration.failureReason)
        }
        val finalized = SocraticReplyFormatter.finalizeNextPromptWithProvenance(
            candidate = replyCandidate,
            activeProblemStatement = problemContext,
            latestAnswer = request.message,
            nodeId = request.nodeId,
            tier = socraticStep.tier,
            hintCount = socraticStep.hintsUsedOnIssue,
            recentTutorPrompts = recentTutorPrompts,
            recentConversation = recentConversation,
            candidateSource = responseSource
        )
        replyCandidate = finalized.text
        responseSource = finalized.source
        val validation = TutorResponseValidator.validateFinalResponseWithProvenance(
            question = "$problemContext\n${request.message}",
            candidate = replyCandidate,
            candidateSource = responseSource,
            fallback = groundedFallback,
            fallbackSource = ResponseSource.FALLBACK,
            turnContext = turnExecutionContext
        )
        TurnDiagnostics.logValidation(
            appContext,
            turnDiagnostics.copy(
                rawCandidate = localGeneration.rawCandidate ?: localGeneration.reply ?: replyCandidate,
                parsedCandidate = replyCandidate,
                validatorMethod = "TutorResponseValidator.validateFinalResponseWithProvenance"
            ),
            validation
        )
        replyCandidate = validation.text
        responseSource = validation.source
        if (
            latestTurnIdsBySession[request.sessionId] == turnId &&
            localFirstForTurn &&
            (validation.source != ResponseSource.LOCAL_LLM || !validation.candidateAccepted)
        ) {
            failLocalFirst(
                turnDiagnostics,
                "response_validation",
                validation.rejectionReason
                    ?: finalized.rejectionReason
                    ?: "local_output_not_accepted:${validation.source.name}"
            )
        }
        if (validation.fallbackActivated && localGeneration.failureReason == null) {
            TurnDiagnostics.logFallback(
                appContext,
                turnDiagnostics,
                validation.rejectionReason ?: "candidate_rejected_by_response_validation"
            )
        }
        val (safePrompt, _) = OnDeviceSocraticEngine.antiSpoilerGuard(replyCandidate)
        val ragFormulaRefs = matchMentionedRagFormulas(retrieval, retrievalNodeIds, safePrompt)

        if (latestTurnIdsBySession[request.sessionId] == turnId) db.chatDao().insert(
            ChatMessageEntity(
                sessionId = request.sessionId,
                nodeId = request.nodeId,
                role = "tutor",
                content = safePrompt,
                createdAt = System.currentTimeMillis(),
                tier = socraticStep.tier,
                targetNodeId = targetId,
                rootCauseNodeId = diagAttempt.rootCauseNodeId,
                hintCount = socraticStep.hintsUsedOnIssue,
                hintCap = socraticStep.maxHints,
                spoilerSafe = true,
                errorCode = socraticStep.errorCode,
                errorCategory = socraticStep.category,
                sourceMode = activeMode.label,
                ragFormulaRefsJson = gson.toJson(ragFormulaRefs)
            )
        )

        val fallbackReason = localGeneration.failureReason
            ?: if (byokAllowed && activeMode == ConnectionMode.ON_DEVICE) {
                byokFailureReason
                    ?: "BYOK chưa trả lời được; lượt này dùng gia sư cục bộ. Cấu hình vẫn được giữ và sẽ thử lại ở lượt sau."
            } else null
        turnExecutionContext = turnExecutionContext.copy(lifecycle = TurnLifecycle.PERSISTED)
        TurnDiagnostics.logLifecycle(appContext, turnDiagnostics, TurnLifecycle.PERSISTED.name)
        TurnDiagnostics.logFinalResponse(
            appContext,
            turnDiagnostics,
            responseSource,
            safePrompt,
            validation.fallbackActivated || responseSource == ResponseSource.FALLBACK,
            fallbackReason
        )
        return LearningTurnResponse(
            prompt = safePrompt,
            tier = socraticStep.tier,
            targetNodeId = targetId,
            matchedNodeId = request.nodeId,
            rootCauseNodeId = diagAttempt.rootCauseNodeId,
            rootCauseTitle = diagAttempt.rootCauseTitle,
            updatedMastery = diagAttempt.pMasteryAfter,
            isMastered = diagAttempt.isMastered,
            classification = socraticStep.category,
            errorCode = socraticStep.errorCode,
            hintCount = socraticStep.hintsUsedOnIssue,
            hintCap = socraticStep.maxHints,
            spoilerSafe = true,
            sourceMode = activeMode,
            ragRecordIds = retrieval.recordIds,
            fallbackReason = fallbackReason,
            turnId = turnId,
            responseSource = responseSource
        )
    }

    suspend fun resolveError(id: Long, resolved: Boolean) {
        db.errorDao().setResolved(id, resolved)
    }

    suspend fun saveFormula(reference: RagFormulaReference, turnMessageId: Long) {
        val dao = db.savedFormulaDao()
        dao.upsertIdempotent(
            SavedFormulaEntity(
                canonicalKey = FormulaMatcher.canonicalFormulaKey(reference.formula),
                formula = reference.formula,
                nodeId = reference.nodeId,
                sourceId = reference.sourceId,
                savedAt = System.currentTimeMillis(),
                turnMessageId = turnMessageId
            )
        )
    }

    suspend fun removeFormula(formula: SavedFormula) {
        db.savedFormulaDao().deleteByCanonicalKey(formula.canonicalKey)
    }

    private fun matchMentionedRagFormulas(
        retrieval: RagRetrieval,
        relatedNodeIds: Set<String>,
        text: String
    ): List<RagFormulaReference> =
        RagFormulaResponseMatcher.match(retrieval, relatedNodeIds, ragCorpus, text)

    private fun evaluateStudentAttempt(
        nodeId: String,
        message: String,
        problemContext: String,
        recentConversation: List<SocraticReplyFormatter.ConversationTurn>
    ): Boolean? {
        StudentAttemptEvaluator.evaluateFirstLawAttempt(
            nodeId = nodeId,
            message = message,
            problemContext = problemContext,
            recentConversation = recentConversation
        )?.let { return it }
        val lower = message.lowercase().trim()
        val kgNode = kgDocument.nodes.firstOrNull { it.id == nodeId }
        val hasMisconceptionHit = kgNode?.misconceptions?.any { rule ->
            rule.keywords.any { kw -> kw.isNotBlank() && lower.contains(kw.lowercase()) }
        } == true
        if (hasMisconceptionHit) return false

        return null
    }

    private fun enrichOfflineReply(
        studentMessage: String,
        socraticMessage: String,
        spec: PhysicsNodeSpec,
        retrieval: RagRetrieval,
        activeProblemStatement: String,
        latestAnswer: String,
        tier: String,
        hintCount: Int,
        recentTutorPrompts: List<String>,
        recentConversation: List<SocraticReplyFormatter.ConversationTurn>
    ): String {
        val lower = studentMessage.lowercase()
        val prompt = when {
            lower.contains("chậm lại") -> {
                val ruleCard = retrieval.ruleCards.firstOrNull()
                val formula = ruleCard?.formulasAndUnits?.firstOrNull() ?: spec.formulas.firstOrNull().orEmpty()
                "Mình đi chậm lại từng bước nhé. Công thức nền của **${spec.title}**: `$formula`. $socraticMessage"
            }

            lower.contains("ví dụ") -> {
                val ruleCard = retrieval.ruleCards.firstOrNull()
                val trap = ruleCard?.commonTraps?.firstOrNull()
                    ?: spec.validityConditions.firstOrNull().orEmpty()
                "Ví dụ thực tế cho **${spec.title}**: lưu ý bẫy thường gặp là *$trap*. $socraticMessage"
            }

            lower.contains("kiểm tra đơn vị") -> {
                val ruleCard = retrieval.ruleCards.firstOrNull()
                val cond = ruleCard?.validityConditions?.firstOrNull()
                    ?: spec.validityConditions.firstOrNull().orEmpty()
                "Kiểm tra điều kiện & đơn vị SI: $cond. $socraticMessage"
            }

            else -> socraticMessage
        }
        return SocraticReplyFormatter.finalizeNextPrompt(
            candidate = prompt,
            activeProblemStatement = activeProblemStatement,
            latestAnswer = latestAnswer,
            nodeId = spec.id,
            tier = tier,
            hintCount = hintCount,
            recentTutorPrompts = recentTutorPrompts,
            recentConversation = recentConversation
        )
    }

    private fun buildLocalBargeInReply(
        spec: PhysicsNodeSpec,
        condition: String?,
        ctx: InterruptedLectureContext,
        question: String
    ): String {
        val formula = spec.formulas.firstOrNull().orEmpty()
        return "Mình dừng lại giải đáp ngay câu hỏi \"$question\" của em nhé: " +
                "Ở đoạn \"${ctx.interruptedSentence.take(80)}\", ý chính thuộc bài ${spec.title}" +
                (if (formula.isNotBlank()) " (`$formula`). " else ". ") +
                (if (!condition.isNullOrBlank()) "Điều kiện cần nhớ là: $condition. " else "") +
                "Em thấy điểm vừa rồi đã rõ hơn chưa để mình tiếp tục?"
    }

    private companion object {
        const val TAG = "LearningRepository"
        val RETRYABLE_BYOK_STATUS_CODES = setOf(429, 503)
    }
}
