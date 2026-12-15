package com.github.aiedu.data.remote

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.net.Uri
import com.github.aiedu.data.ByokConfig
import com.github.aiedu.data.InterruptedLectureContext
import com.github.aiedu.data.normalizeByokBaseUrl
import com.github.aiedu.data.engine.KgNode
import com.github.aiedu.data.engine.OnDeviceSocraticEngine
import com.github.aiedu.data.engine.RagRuleCard
import com.github.aiedu.data.engine.RagQuestion
import com.github.aiedu.data.engine.RagRetrieval
import com.github.aiedu.data.engine.SocraticReplyFormatter
import com.github.aiedu.data.engine.TutorResponseSanitizer
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.UnknownHostException
import java.net.SocketTimeoutException
import android.util.Base64

data class ByokConversationTurn(
    val isAssistant: Boolean,
    val content: String
)

data class ByokReplyResult(
    val reply: String?,
    val failureReason: String? = null,
    val httpStatusCode: Int? = null
)

internal class ByokHttpException(
    val statusCode: Int,
    message: String
) : IOException(message)

fun boundedByokConversationHistory(history: List<ByokConversationTurn>): List<ByokConversationTurn> =
    history.takeLast(6)
        .map { it.copy(content = it.content.trim().take(800)) }
        .filter { it.content.isNotBlank() }

class ByokLlmClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build(),
    private val gson: Gson = Gson(),
    private val retryDelay: suspend (Long) -> Unit = { delay(it) }
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun isGemini(config: ByokConfig): Boolean =
        config.provider.contains("gemini", ignoreCase = true) ||
            config.baseUrl.contains("generativelanguage.googleapis.com", ignoreCase = true)

    suspend fun encodeImage(context: Context, uriString: String): String = withContext(Dispatchers.IO) {
        val uri = Uri.parse(uriString)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Không thể mở ảnh đính kèm")
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("Ảnh đính kèm không hợp lệ hoặc không hỗ trợ")
        }

        var sample = 1
        while (bounds.outWidth / sample > 1280 || bounds.outHeight / sample > 1280) {
            sample *= 2
        }
        val imageStream = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Không thể đọc lại ảnh đính kèm")
        val bitmap = imageStream.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw IOException("Không thể giải mã ảnh đính kèm")
        val scaled = if (bitmap.width > 1280 || bitmap.height > 1280) {
            val ratio = minOf(1280f / bitmap.width, 1280f / bitmap.height)
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt(), (bitmap.height * ratio).toInt(), true)
        } else bitmap
        try {
            ByteArrayOutputStream().use { out ->
                if (!scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)) {
                    throw IOException("Không thể nén ảnh đính kèm")
                }
                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            }
        } finally {
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
        }
    }

    suspend fun generateSocraticReply(
        config: ByokConfig,
        targetNode: KgNode,
        ruleCard: RagRuleCard?,
        tier: String,
        hintCount: Int,
        diagnosedCategory: String?,
        diagnosedSymptom: String?,
        studentMessage: String,
        interruptedContext: InterruptedLectureContext?,
        imageBase64: String? = null,
        ragQuestions: List<RagQuestion> = emptyList(),
        ragRetrieval: RagRetrieval? = null,
        problemContext: String = "",
        activeProblemStatement: String = problemContext,
        latestAnswer: String = studentMessage,
        focusedGuidance: String? = null,
        quickActionIntent: SocraticReplyFormatter.QuickActionIntent? = null,
        conversationIntent: SocraticReplyFormatter.ConversationIntent? = null,
        conversationHistory: List<ByokConversationTurn> = emptyList(),
        sessionId: String = "",
        latestUserQuestion: String = latestAnswer,
        immediatelyPrecedingAssistantResponse: String = "",
        recentAssistantMessages: List<String> = emptyList(),
        onStatus: ((String) -> Unit)? = null
    ): ByokReplyResult = withContext(Dispatchers.IO) {
        if (config.apiKey.isBlank()) {
            return@withContext ByokReplyResult(null, "Chưa nhập API key")
        }

        val recentHistory = boundedByokConversationHistory(conversationHistory)
        val systemPrompt = buildString {
            appendLine("Bạn là gia sư Vật lí 12 (chương trình GDPT 2018) theo phương pháp Socratic.")
            appendLine("Node mục tiêu: ${targetNode.id} - ${targetNode.title} (${targetNode.chapter}).")
            if (problemContext.isNotBlank()) {
                appendLine("Ngữ cảnh đề/OCR ngắn gọn: ${problemContext.take(1800)}")
            }
            if (activeProblemStatement.isNotBlank()) {
                appendLine("Bài toán đang làm (giữ làm ngữ cảnh chính qua các lượt): ${activeProblemStatement.take(1800)}")
            }
            SocraticReplyFormatter.firstLawProblemFacts(
                "$activeProblemStatement\n$problemContext",
                targetNode.id
            )?.let { appendLine("Các giá trị có dấu theo đề: $it") }
            appendLine("Câu trả lời mới nhất của học sinh: ${latestAnswer.take(800)}")
            if (quickActionIntent != null) {
                if (sessionId.isNotBlank()) appendLine("Tiếp tục đúng mạch của phiên hội thoại đang hoạt động.")
                appendLine("Câu hỏi gần nhất của học sinh trước thao tác nhanh: ${latestUserQuestion.take(800)}")
                appendLine("Phản hồi gia sư ngay trước thao tác: ${immediatelyPrecedingAssistantResponse.take(800)}")
                if (recentAssistantMessages.isNotEmpty()) {
                    appendLine("Các phản hồi gia sư gần đây, không được lặp lại:")
                    recentAssistantMessages.takeLast(6).forEach {
                        appendLine("- ${it.trim().take(400)}")
                    }
                }
            }
            if (recentHistory.isNotEmpty()) {
                appendLine("Hội thoại gần đây (tối đa 6 tin nhắn, theo thứ tự):")
                recentHistory.forEach { turn ->
                    appendLine("${if (turn.isAssistant) "Gia sư" else "Học sinh"}: ${turn.content.take(240)}")
                }
            }
            val progress = SocraticReplyFormatter.firstLawSubstep(
                problemContext = "$activeProblemStatement\n$problemContext",
                latestAnswer = latestAnswer,
                nodeId = targetNode.id,
                recentConversation = recentHistory.map {
                    SocraticReplyFormatter.ConversationTurn(it.isAssistant, it.content)
                }
            )
            if (progress != null) appendLine("Tiến độ bước hiện tại: $progress")
            if (imageBase64 != null || studentMessage.contains("[Đính kèm")) {
                appendLine("Đọc trực tiếp ảnh để lấy dữ kiện cần cho node mục tiêu; không yêu cầu học sinh gõ lại đề và không phân loại lại chủ đề.")
            }
            val ragContext = ragRetrieval?.toPromptContext()
                ?: RagRetrieval(listOfNotNull(ruleCard), ragQuestions, studentMessage).toPromptContext()
            if (ragContext.isNotBlank()) {
                appendLine("Dùng tối đa 1–2 mẩu RAG liên quan; không liệt kê công thức khác hoặc chép câu hỏi mẫu:")
                appendLine(ragContext.take(1400))
            }
            if (!focusedGuidance.isNullOrBlank()) {
                appendLine("Định hướng bắt buộc cho bước kế tiếp, dựa trên nội dung đề thực tế:")
                appendLine(focusedGuidance)
                appendLine("Hãy diễn đạt lại tự nhiên, bám đúng dữ kiện và ý vật lí này; không thay bằng câu hỏi chung về nội năng hay nhiệt độ.")
            }
            appendLine("Tầng Socratic: $tier (gợi ý $hintCount/${OnDeviceSocraticEngine.MAX_HINTS}).")
            if (quickActionIntent != null) {
                appendLine("Đây là yêu cầu trợ giúp (${quickActionIntent.name}), không phải câu trả lời của học sinh.")
                appendLine("- Giữ nguyên node, tầng Socratic và số gợi ý hiện tại; không chẩn đoán đúng/sai, không quay về bước mở đầu.")
                when (conversationIntent) {
                    SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE ->
                        appendLine("- Bổ sung một ý giải thích vật lí mới, không lặp lại câu trả lời trước.")
                    SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE ->
                        appendLine("- Đưa ví dụ cụ thể, đúng chủ đề đang hoạt động.")
                    SocraticReplyFormatter.ConversationIntent.WHY_QUESTION ->
                        appendLine("- Giải thích cơ chế nhân quả trực tiếp làm hiện tượng xảy ra.")
                    SocraticReplyFormatter.ConversationIntent.GIVE_HINT ->
                        appendLine("- Đưa một gợi ý nhỏ, không xử lý như câu trả lời của học sinh.")
                    SocraticReplyFormatter.ConversationIntent.CHECK_UNDERSTANDING ->
                        appendLine("- Hỏi một câu ngắn để kiểm tra hiểu biết về đúng chủ đề.")
                    SocraticReplyFormatter.ConversationIntent.REPEAT_EXPLANATION ->
                        appendLine("- Diễn đạt lại đơn giản hơn hoặc đổi cấu trúc, không lặp nguyên văn.")
                    SocraticReplyFormatter.ConversationIntent.CLARIFY_PREVIOUS_ANSWER ->
                        appendLine("- Làm rõ ý trong phản hồi trước bằng một diễn giải cụ thể, không chép lại.")
                    SocraticReplyFormatter.ConversationIntent.CHECK_UNITS ->
                        appendLine("- Chỉ kiểm tra đơn vị/thứ nguyên trong ngữ cảnh hiện tại.")
                    SocraticReplyFormatter.ConversationIntent.COMPARE ->
                        appendLine("- So sánh theo điểm giống, điểm khác và ý nghĩa vật lí của từng khái niệm.")
                    SocraticReplyFormatter.ConversationIntent.SOLVE_PROBLEM ->
                        appendLine("- Hướng dẫn giải từng bước ngắn, không tiết lộ đáp số cuối.")
                    SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
                    null -> Unit
                }
                when (quickActionIntent) {
                    SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE ->
                        appendLine("- Phải bổ sung chiều sâu khái niệm/vật lí hoặc một bước suy luận mới vượt quá phản hồi ngay trước; không lặp lại tóm tắt mở đầu hay khối công thức.")
                    SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE ->
                        appendLine("- Phải đưa ví dụ cụ thể có số liệu hoặc tình huống khái niệm, hoặc một thiết lập ví dụ Socratic gắn với câu hỏi hiện tại; không lặp khối định nghĩa công thức.")
                    SocraticReplyFormatter.QuickActionIntent.CHECK_UNITS ->
                        appendLine("- Chỉ kiểm tra đơn vị/thứ nguyên trong ngữ cảnh hiện tại; không trả lời như yêu cầu giải thích thêm hay đưa ví dụ.")
                    SocraticReplyFormatter.QuickActionIntent.SLOW_DOWN ->
                        appendLine("- Chia ý hiện tại thành các bước ngắn, không lặp nguyên phản hồi trước.")
                }
                appendLine("- Tuyệt đối không lặp lại phản hồi gia sư ngay trước hoặc các câu trả lời gia sư gần đây; nếu nội dung dự định quá giống, hãy chọn một góc giải thích/ví dụ khác.")
                appendLine("- Kết thúc bằng đúng một câu hỏi kiểm tra nhỏ, khác câu hỏi vừa hỏi trong lịch sử.")
            }
            if (!diagnosedCategory.isNullOrBlank()) {
                appendLine("Chẩn đoán cục bộ: $diagnosedCategory — ${diagnosedSymptom.orEmpty()}.")
            }
            appendLine("Yêu cầu phản hồi:")
            appendLine("- Dùng bài toán đang làm, câu trả lời mới nhất và lịch sử trợ giảng để xác định bước kế tiếp; không hỏi lại câu đã được trả lời.")
            appendLine("- Trạng thái Socratic hiện tại là $tier với $hintCount gợi ý đã dùng; tiếp tục từ đúng trạng thái này, không quay về câu hỏi mở đầu chung.")
            appendLine("- Trả lời tiếng Việt trong 2 câu ngắn (tối đa 3 câu, khoảng 45 từ): một câu xác nhận/correction, một câu hỏi cụ thể.")
            appendLine("- Nếu hỏi định nghĩa ký hiệu, giải thích đúng ký hiệu được hỏi thật ngắn rồi chỉ hỏi một câu kiểm tra; không thêm ví dụ hay câu hỏi phụ nếu không được yêu cầu.")
            appendLine("- Kết thúc bằng một câu hoàn chỉnh; chỉ đặt tối đa một câu hỏi Socratic.")
            appendLine("- Không tiết lộ đáp án cuối cùng, kết quả số hay lời giải trọn vẹn.")
            appendLine("- Chỉ dùng dữ kiện đề, hội thoại và mẩu RAG đã cung cấp; không tự thêm số, công thức hoặc giả định. Nếu thiếu premise, hỏi một câu làm rõ thay vì đoán.")
            appendLine("- Không hỏi meta hoặc nhiều ý; luôn nối tiếp đúng bước và số liệu của bài toán đang làm.")
            appendLine("- Nếu học sinh đã nêu dấu hoặc chiều nhận/tỏa, không hỏi lại chiều đó; xác nhận ngắn và chuyển sang bước kế tiếp.")
            appendLine("- Đối chiếu hướng năng lượng với nguyên văn bài toán đang làm ở trên; không nói đề thiếu chiều công/nhiệt khi đề đã nêu nén/giãn nở, nhận/thực hiện công, nhận nhiệt hoặc tỏa/truyền nhiệt ra ngoài. Nếu chỉ một chiều chưa rõ, chỉ hỏi về chiều còn thiếu.")
            appendLine("- Không dùng câu đệm như \"Mình ghi nhận bước mới...\"; hỏi trực tiếp một việc cụ thể trong bài.")
            appendLine("- Không lặp lại tiêu đề hệ thống hay hướng dẫn prompt.")
            if (interruptedContext != null) {
                appendLine("- Học sinh vừa ngắt lời lúc bạn đang giảng câu: \"${interruptedContext.interruptedSentence}\". Hãy giải đáp ngắn gọn thắc mắc vừa nêu rồi nối lại mạch hướng dẫn.")
            }
        }

        var failureReason: String? = null
        var failureHttpStatusCode: Int? = null
        val rawText = try {
            if (isGemini(config)) {
                callGeminiWithRetry(
                    config = config,
                    systemPrompt = systemPrompt,
                    userMessage = studentMessage,
                    imageBase64 = imageBase64,
                    conversationHistory = recentHistory,
                    onStatus = onStatus
                )
            } else {
                callOpenAiCompatible(config, systemPrompt, studentMessage, imageBase64, recentHistory)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            failureHttpStatusCode = (error as? ByokHttpException)?.statusCode
            failureReason = when (error) {
                is java.net.SocketTimeoutException -> "Hết thời gian chờ"
                is java.net.UnknownHostException -> "Không có kết nối mạng hoặc không tìm thấy máy chủ"
                is ByokHttpException -> when (error.statusCode) {
                    503 -> "Gemini quá tải (HTTP 503) sau 2 lần thử lại; đang dùng gia sư cục bộ."
                    429 -> "Gemini giới hạn yêu cầu (HTTP 429) sau 2 lần thử lại; đang dùng gia sư cục bộ."
                    else -> error.message?.takeIf { it.startsWith("HTTP ") } ?: "Lỗi mạng khi gọi BYOK"
                }
                is IOException -> error.message?.takeIf { it.startsWith("HTTP ") }
                    ?: "Lỗi mạng khi gọi BYOK"
                else -> "Lỗi kết nối BYOK"
            }
            null
        }

        val sanitized = sanitizeModelOutput(rawText, studentMessage) ?: return@withContext ByokReplyResult(
            reply = null,
            failureReason = failureReason ?: if (rawText.isNullOrBlank()) {
                    "Model không trả về nội dung"
                } else {
                    "Phản hồi BYOK chưa hoàn chỉnh hoặc không hợp lệ"
                },
            httpStatusCode = failureHttpStatusCode
        )
        val (guarded, blocked) = OnDeviceSocraticEngine.antiSpoilerGuard(sanitized)
        if (blocked) {
            ByokReplyResult(
                null,
                "Phản hồi BYOK bị bộ lọc an toàn Socratic chặn",
                failureHttpStatusCode
            )
        } else {
            ByokReplyResult(guarded, httpStatusCode = failureHttpStatusCode)
        }
    }

    private suspend fun callGeminiWithRetry(
        config: ByokConfig,
        systemPrompt: String,
        userMessage: String,
        imageBase64: String?,
        conversationHistory: List<ByokConversationTurn>,
        onStatus: ((String) -> Unit)?
    ): String? {
        val backoffsMs = longArrayOf(600L, 1500L)
        for (retryIndex in 0..backoffsMs.size) {
            try {
                return callGemini(config, systemPrompt, userMessage, imageBase64, conversationHistory)
            } catch (error: ByokHttpException) {
                if (error.statusCode !in RETRYABLE_GEMINI_STATUS_CODES || retryIndex == backoffsMs.size) {
                    throw error
                }
                val statusDescription = if (error.statusCode == 503) "đang quá tải" else "đang giới hạn yêu cầu"
                onStatus?.invoke(
                    "Gemini $statusDescription (HTTP ${error.statusCode}); đang thử lại " +
                        "(${retryIndex + 1}/${backoffsMs.size})…"
                )
                retryDelay(backoffsMs[retryIndex])
            }
        }
        error("Gemini retry loop ended unexpectedly")
    }

    suspend fun inferNodeIdFromImage(
        config: ByokConfig,
        studentMessage: String,
        imageBase64: String,
        graphNodes: List<KgNode>
    ): String? = withContext(Dispatchers.IO) {
        if (config.apiKey.isBlank() || graphNodes.isEmpty()) return@withContext null
        val validIds = graphNodes.map { it.id }.toSet()
        val nodeList = graphNodes.joinToString("\n") { "${it.id}: ${it.title} (${it.chapter})" }
        val routingPrompt = buildString {
            appendLine("Đọc đề bài trong ảnh và chọn đúng một node_id phù hợp nhất với nội dung vật lí.")
            appendLine("Tin nhắn học sinh: $studentMessage")
            appendLine("Chỉ chọn trong danh sách sau:")
            appendLine(nodeList)
            appendLine("Chỉ trả về chính xác node_id, không giải thích.")
        }
        val raw = runCatching {
            if (isGemini(config)) {
                callGemini(config, routingPrompt, studentMessage, imageBase64)
            } else {
                callOpenAiCompatible(config, routingPrompt, studentMessage, imageBase64)
            }
        }.getOrNull()?.trim()
        raw?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it in validIds }
    }

    suspend fun testConnection(config: ByokConfig): Result<String> = withContext(Dispatchers.IO) {
        if (config.apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Chưa nhập API key"))
        }
        try {
            val reply = if (isGemini(config)) {
                callGemini(config, "Trả lời ngắn gọn 1 từ: OK.", "Ping")
            } else {
                callOpenAiCompatible(config, "Trả lời ngắn gọn 1 từ: OK.", "Ping")
            }
            if (reply.isNullOrBlank()) error("Không nhận được phản hồi từ model")
            Result.success("Đã kết nối ${config.provider} • model ${config.model}")
        } catch (error: SocketTimeoutException) {
            Result.failure(IllegalStateException("Kết nối hết thời gian chờ. Hãy thử lại hoặc kiểm tra mạng."))
        } catch (error: UnknownHostException) {
            Result.failure(IllegalStateException("Không có kết nối Internet hoặc không tìm thấy máy chủ của nhà cung cấp."))
        } catch (error: Exception) {
            val message = error.message
                ?.replace(config.apiKey.trim(), "[đã ẩn]")
                ?.replace(Regex("""(?i)([?&]key=)[^&\s"'<>]+"""), "$1[đã ẩn]")
                ?.take(240)
                .orEmpty()
            Result.failure(IllegalStateException(message.ifBlank { "Không thể hoàn tất kiểm tra kết nối." }))
        }
    }

    private fun callOpenAiCompatible(
        config: ByokConfig,
        systemPrompt: String,
        userMessage: String,
        imageBase64: String? = null,
        conversationHistory: List<ByokConversationTurn> = emptyList()
    ): String? {
        val base = config.baseUrl.trim().ifBlank { "https://api.openai.com/v1/" }.trimEnd('/')
        val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"

        val historyMessages = conversationHistory.map { turn ->
            mapOf(
                "role" to if (turn.isAssistant) "assistant" else "user",
                "content" to turn.content
            )
        }
        val bodyMap = mapOf(
            "model" to config.model.ifBlank { "gpt-4o-mini" },
            "messages" to listOf(mapOf("role" to "system", "content" to systemPrompt)) +
                historyMessages + listOf(mapOf("role" to "user", "content" to openAiUserContent(userMessage, imageBase64))),
            "temperature" to 0.4,
            "max_tokens" to 512
        )

        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.apiKey.trim()}")
            .post(gson.toJson(bodyMap).toRequestBody(jsonMedia))
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw responseFailure(response, config.apiKey)
            val json = gson.fromJson(response.body?.string().orEmpty(), JsonObject::class.java)
            return json?.let(::extractOpenAiReply)
        }
    }

    private fun callGemini(
        config: ByokConfig,
        systemPrompt: String,
        userMessage: String,
        imageBase64: String? = null,
        conversationHistory: List<ByokConversationTurn> = emptyList()
    ): String? {
        val model = config.model.ifBlank { "gemini-2.0-flash" }.removePrefix("models/")
        val base = normalizeByokBaseUrl(config.provider, config.baseUrl).trimEnd('/')
        val url = "$base/models/$model:generateContent?key=${config.apiKey.trim()}"
        val geminiHistory = conversationHistory.dropWhile { it.isAssistant }

        val payload = mapOf(
            "systemInstruction" to mapOf("parts" to listOf(mapOf("text" to systemPrompt))),
            "contents" to geminiHistory.map { turn ->
                mapOf(
                    "role" to if (turn.isAssistant) "model" else "user",
                    "parts" to listOf(mapOf("text" to turn.content))
                )
            } + listOf(
                mapOf(
                    "role" to "user",
                    "parts" to geminiUserParts(userMessage, imageBase64)
                )
            ),
            "generationConfig" to mapOf(
                "temperature" to 0.4,
                "maxOutputTokens" to 512
            )
        )

        val request = Request.Builder()
            .url(url)
            .post(gson.toJson(payload).toRequestBody(jsonMedia))
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw responseFailure(response, config.apiKey)
            val json = gson.fromJson(response.body?.string().orEmpty(), JsonObject::class.java)
            val parts = json?.getAsJsonArray("candidates")
                ?.firstOrNull()?.asJsonObject
                ?.getAsJsonObject("content")
                ?.getAsJsonArray("parts")
                ?: return null

            // Skip Gemini thinking parts (`thought == true`) and join all real text parts
            val sb = StringBuilder()
            for (el in parts) {
                val partObj = el.asJsonObject
                val isThought = runCatching { partObj.get("thought")?.asBoolean == true }.getOrDefault(false)
                if (!isThought) {
                    val txt = runCatching { partObj.get("text")?.asString }.getOrNull()
                    if (!txt.isNullOrBlank()) sb.append(txt)
                }
            }
            return sb.toString().ifBlank { null }
        }
    }

    internal fun openAiUserContent(userMessage: String, imageBase64: String?): Any =
        if (imageBase64 == null) {
            userMessage
        } else {
            listOf(
                mapOf("type" to "text", "text" to userMessage),
                mapOf("type" to "image_url", "image_url" to mapOf("url" to "data:image/jpeg;base64,$imageBase64"))
            )
        }

    internal fun geminiUserParts(userMessage: String, imageBase64: String?): List<Map<String, Any>> =
        buildList {
            add(mapOf("text" to userMessage))
            if (imageBase64 != null) {
                add(mapOf("inline_data" to mapOf("mime_type" to "image/jpeg", "data" to imageBase64)))
            }
        }

    private fun responseFailure(response: okhttp3.Response, apiKey: String): IOException {
        val body = response.body?.string().orEmpty()
        val errorMessage = runCatching {
            val json = gson.fromJson(body, JsonObject::class.java)
            val error = json?.get("error")
            when {
                error?.isJsonObject == true -> error.asJsonObject.get("message")?.asString
                error?.isJsonPrimitive == true -> error.asString
                else -> null
            }
        }.getOrNull()
        val snippet = (errorMessage ?: body)
            .replace(apiKey.trim(), "[đã ẩn]")
            .replace(Regex("""(?i)([?&]key=)[^&\s"'<>]+"""), "$1[đã ẩn]")
            .replace(Regex("""(?i)(bearer\s+)[^\s,;"']+"""), "$1[đã ẩn]")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(240)
        val detail = if (snippet.isBlank()) "" else ": $snippet"
        return ByokHttpException(response.code, "HTTP ${response.code}$detail")
    }

    companion object {
        private val RETRYABLE_GEMINI_STATUS_CODES = setOf(429, 503)

        private val LEADING_META_HEADER_REGEX = Regex(
            """^\s*(?:[#*>\-]+\s*)?(?:system\s*prompt\s*constraints|system\s*prompt|system\s*instructions?|developer\s*prompt|system|developer|assistant|tutor|prompt\s*constraints|constraints|instructions|quy\s*tắc\s*bắt\s*buộc|yêu\s*cầu\s*phản\s*hồi)\s*:?\s*""",
            RegexOption.IGNORE_CASE
        )

        private val SCAFFOLDING_LINE_REGEX = Regex(
            """^\s*(?:[-*•]|\d+\.)?\s*(?:node\s*mục\s*tiêu|tầng\s*socratic|chẩn\s*đoán\s*cục\s*bộ|tuyệt\s*đối\s*không\s*tiết\s*lộ|không\s*tiết\s*lộ\s*đáp\s*án|không\s*lặp\s*lại\s*tiêu\s*đề|bạn\s*là\s*gia\s*sư\s*vật\s*lí\s*12)(?=$|[\s:.,;!?]).*""",
            RegexOption.IGNORE_CASE
        )

        private val BOILERPLATE_CONTAINS = listOf(
            "system prompt constraints",
            "system prompt:",
            "developer prompt",
            "quy tắc bắt buộc:",
            "tuyệt đối không tiết lộ",
            "node mục tiêu:",
            "tầng socratic:",
            "chẩn đoán cục bộ:"
        )

        /**
         * Strips model reasoning tags and echoed system/developer prompt headers.
         * Returns null if the remaining text is empty or prompt-scaffolding boilerplate
         * so callers cleanly fall back to the on-device Socratic hint.
         */
        fun sanitizeModelOutput(raw: String?): String? {
            return sanitizeModelOutput(raw, "")
        }

        fun sanitizeModelOutput(raw: String?, studentMessage: String): String? {
            if (raw.isNullOrBlank()) return null

            var text = TutorResponseSanitizer.stripReasoningBlocks(raw) ?: return null
            if (text.isEmpty()) return null
            if (TutorResponseSanitizer.isInternalReasoningDraft(text)) return null

            val cleanedLines = text.lines()
                .map { line ->
                    var cur = line
                    while (true) {
                        val stripped = LEADING_META_HEADER_REGEX.replaceFirst(cur, "")
                        if (stripped == cur) break
                        cur = stripped
                    }
                    cur.trimEnd()
                }
                .filterNot { line -> SCAFFOLDING_LINE_REGEX.matches(line) }
                .dropWhile { it.isBlank() }

            text = cleanedLines.joinToString("\n").trim()
            if (text.length < 12) return null

            val lower = text.lowercase()
            if (BOILERPLATE_CONTAINS.any { it in lower }) {
                return null
            }

            // Reject truncated header-only outputs like "Response:" or "Gợi ý:"
            if (text.endsWith(":") && text.lines().size == 1 && text.length < 48) {
                return null
            }

            val complete = ensureCompleteSentence(text) ?: return null
            return complete.takeUnless {
                SocraticReplyFormatter.isTrivialOrEchoedReply(it, studentMessage)
            }
        }

        private val TERMINAL_PUNCTUATION = setOf('.', '?', '!', '…')

        /**
         * Ensures the model output does not end mid-clause (e.g., "...hướng dẫn em theo").
         * If there is a complete sentence before a truncated tail, trims to that sentence;
         * otherwise returns null so the caller falls back to a complete on-device Socratic hint.
         */
        fun ensureCompleteSentence(text: String): String? {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.last() in TERMINAL_PUNCTUATION) return trimmed

            val lastTerminalIdx = trimmed.indexOfLast { it in TERMINAL_PUNCTUATION }
            if (lastTerminalIdx >= 20) {
                return trimmed.substring(0, lastTerminalIdx + 1).trim()
            }
            return null
        }
    }

}

internal fun extractOpenAiReply(json: JsonObject): String? {
    val content = json.getAsJsonArray("choices")
        ?.firstOrNull()
        ?.takeIf { it.isJsonObject }
        ?.asJsonObject
        ?.getAsJsonObject("message")
        ?.get("content")
        ?: return null

    val text = when {
        content.isJsonPrimitive -> content.asString
        content.isJsonArray -> content.asJsonArray.mapNotNull { part ->
            when {
                part.isJsonPrimitive -> part.asString
                part.isJsonObject -> part.asJsonObject.get("text")
                    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString
                else -> null
            }
        }.joinToString("\n")
        else -> null
    }
    return text?.trim()?.ifBlank { null }
}
