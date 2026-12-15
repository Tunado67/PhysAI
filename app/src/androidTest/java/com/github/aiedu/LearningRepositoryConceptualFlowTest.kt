package com.github.aiedu

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.github.aiedu.data.ConnectionMode
import com.github.aiedu.data.LearningRepository
import com.github.aiedu.data.LearningTurnRequest
import com.github.aiedu.data.ResponseSource
import com.github.aiedu.data.engine.KnowledgeAssetLoader
import com.github.aiedu.data.engine.SmallLlmInference
import com.github.aiedu.data.local.AIEduDatabase
import com.github.aiedu.data.local.ChatMessageEntity
import com.github.aiedu.data.local.PreferencesStore
import com.github.aiedu.data.local.SecureSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LearningRepositoryConceptualFlowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var database: AIEduDatabase
    private lateinit var preferences: PreferencesStore
    private lateinit var repository: LearningRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, AIEduDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        preferences = PreferencesStore(context)
    }

    @After
    fun tearDown() = runBlocking {
        preferences.clearOfflineModel()
        database.close()
    }

    @Test
    fun brownianThenFirstLawReproducesNewTopicWithoutOldValidationContext() = runBlocking {
        configureModel()
        val prompts = mutableListOf<String>()
        val replies = ArrayDeque(
            listOf(
                "Chuyển động nhiệt là chuyển động hỗn loạn của các phân tử; chuyển động Brown là " +
                    "chuyển động giật cục của hạt nhỏ lơ lửng do các phân tử nước va chạm không cân bằng, " +
                    "trong khi các phân tử vẫn luôn chuyển động. " +
                    "Ví dụ: hạt phấn hoa trong nước rung lắc dưới kính hiển vi.",
                "Nguyên lí I nhiệt động lực học viết $\\Delta U = A + Q$. A > 0 khi hệ nhận công, A < 0 khi hệ thực hiện công; " +
                    "Q > 0 khi hệ nhận nhiệt và Q < 0 khi hệ truyền nhiệt."
            )
        )
        repository = newRepository(
            SmallLlmInference { _, prompt, _, _ ->
                prompts += prompt
                replies.removeFirst()
            }
        )

        val first = send("Sự khác biệt giữa chuyển động Brown và chuyển động nhiệt là gì?")
        val second = send("Nguyên lí I nhiệt động lực học là gì?")

        assertEquals(ResponseSource.LOCAL_LLM, first.responseSource)
        assertEquals(ResponseSource.LOCAL_LLM, second.responseSource)
        assertTrue(first.ragRecordIds.isNotEmpty())
        assertTrue(second.ragRecordIds.isNotEmpty())
        assertTrue(prompts.first().contains("Sự khác biệt giữa chuyển động Brown và chuyển động nhiệt là gì?"))
        assertTrue(prompts.last().contains("Nguyên lí I nhiệt động lực học là gì?"))
        assertTrue(prompts.last().contains("Ý định phản hồi: NEW_QUESTION"))
        assertFalse(prompts.last().contains("Chuyển động Brown"))
        assertTrue(second.prompt.contains("ΔU = A + Q"))
        assertTrue(second.prompt.contains("A > 0") && second.prompt.contains("A < 0"))
        assertTrue(second.prompt.contains("Q > 0") && second.prompt.contains("Q < 0"))
        assertEquals(0, replies.size)
    }

    @Test
    fun explicitWhyQuestionOnBrownianMotionRetainsHistoryAndCurrentIntent() = runBlocking {
        configureModel()
        val prompts = mutableListOf<String>()
        val firstReply = "Chuyển động Brown là chuyển động hỗn loạn của hạt nhỏ lơ lửng trong nước, " +
            "do các phân tử nước va chạm không cân bằng. Ví dụ: hạt phấn hoa rung lắc liên tục."
        val whyReply = "Các phân tử nước va chạm liên tục vào hạt phấn hoa lơ lửng; vì các va chạm " +
            "tức thời không cân bằng nên hạt đổi hướng liên tục."
        val replies = ArrayDeque(listOf(firstReply, whyReply))
        repository = newRepository(
            SmallLlmInference { _, prompt, _, _ ->
                prompts += prompt
                replies.removeFirst()
            }
        )

        val first = send("Chuyển động Brown là gì?", sessionId = "brownian-why-session")
        val followUp = send(
            "Tại sao chuyển động Brown xảy ra?",
            sessionId = "brownian-why-session"
        )

        assertEquals(ResponseSource.LOCAL_LLM, first.responseSource)
        assertEquals(ResponseSource.LOCAL_LLM, followUp.responseSource)
        assertTrue(followUp.ragRecordIds.isNotEmpty())
        assertTrue(prompts.last().contains("Ý định phản hồi: WHY_QUESTION"))
        assertTrue(prompts.last().contains("Tại sao chuyển động Brown xảy ra?"))
        assertTrue(prompts.last().contains(firstReply))
        assertTrue(followUp.prompt.contains("va chạm"))
        assertEquals(0, replies.size)
    }

    @Test
    fun thermodynamicsFollowUpAndNewPhysicsDomainsResolveThroughSendTurn() = runBlocking {
        configureModel()
        val prompts = mutableListOf<String>()
        repository = newRepository(
            SmallLlmInference { _, prompt, _, _ ->
                prompts += prompt
                when {
                    prompt.contains("Nguyên lí I nhiệt động lực học là gì?") ->
                        "Nguyên lí I viết ΔU = A + Q. A > 0 khi hệ nhận công, A < 0 khi hệ thực hiện công; " +
                            "Q > 0 khi hệ nhận nhiệt và Q < 0 khi hệ truyền nhiệt."
                    prompt.contains("Vậy nhiệt lượng có phải là nội năng không?") ->
                        "Không. Nhiệt lượng là năng lượng truyền giữa hệ và môi trường do chênh lệch nhiệt độ; " +
                            "nội năng là năng lượng vi mô bên trong hệ nên hai đại lượng không đồng nhất."
                    prompt.contains("Nguyên lí II nhiệt động lực học là gì?") ->
                        "Nguyên lí II xác định chiều diễn biến tự nhiên của các quá trình nhiệt và giới hạn chuyển hóa nhiệt thành công."
                    prompt.contains("So sánh nguyên lí I và nguyên lí II") ->
                        "Nguyên lí I, ΔU = A + Q, thể hiện bảo toàn năng lượng; nguyên lí II xác định chiều tự diễn biến " +
                            "của quá trình và giới hạn biến nhiệt thành công."
                    prompt.contains("Nhiệt động lực học là gì?") ->
                        "Nhiệt động lực học nghiên cứu trạng thái, năng lượng và sự biến đổi của các hệ vĩ mô."
                    prompt.contains("Từ trường là gì?") ->
                        "Từ trường là dạng vật chất gây lực từ lên nam châm, dòng điện và điện tích chuyển động."
                    prompt.contains("Phóng xạ là gì?") ->
                        "Số hạt chưa phân rã còn lại tại thời điểm t là N = N₀·2^(−t/T). N₀ là số hạt ban đầu, " +
                            "N là số hạt còn lại sau thời gian t; T là chu kì bán rã và λ = ln2/T."
                    else -> error("Unexpected integration prompt")
                }
            }
        )

        val firstLaw = send(
            "Nguyên lí I nhiệt động lực học là gì?",
            sessionId = "thermodynamics-transition"
        )
        val heatQuestion = send(
            "Vậy nhiệt lượng có phải là nội năng không?",
            sessionId = "thermodynamics-transition"
        )
        val secondLaw = send(
            "Nguyên lí II nhiệt động lực học là gì?",
            sessionId = "thermodynamics-transition"
        )
        val comparison = send(
            "So sánh nguyên lí I và nguyên lí II nhiệt động lực học.",
            sessionId = "thermodynamics-transition"
        )
        val thermodynamics = send(
            "Nhiệt động lực học là gì?",
            sessionId = "physics-domain-transition"
        )
        val magnetic = send(
            "Từ trường là gì?",
            sessionId = "physics-domain-transition"
        )
        val radioactive = send(
            "Phóng xạ là gì?",
            sessionId = "physics-domain-transition"
        )

        listOf(firstLaw, heatQuestion, secondLaw, comparison, thermodynamics, magnetic, radioactive)
            .forEach { assertEquals(ResponseSource.LOCAL_LLM, it.responseSource) }
        assertTrue(prompts[1].contains("Vậy nhiệt lượng có phải là nội năng không?"))
        assertTrue(prompts[1].contains(firstLaw.prompt))
        assertTrue(prompts[2].contains("Ý định phản hồi: NEW_QUESTION"))
        assertTrue(prompts[2].contains("Nguyên lí II nhiệt động lực học là gì?"))
        assertTrue(prompts[3].contains("So sánh nguyên lí I và nguyên lí II"))
        assertFalse(prompts[3].contains("Vậy nhiệt lượng có phải là nội năng không?"))
        assertTrue(prompts[5].contains("Từ trường là gì?"))
        assertFalse(prompts[5].contains("Nhiệt động lực học là gì?"))
        assertTrue(prompts[6].contains("Phóng xạ là gì?"))
        assertFalse(prompts[6].contains("Từ trường là gì?"))
        assertTrue(magnetic.ragRecordIds.isNotEmpty())
        assertTrue(radioactive.ragRecordIds.isNotEmpty())
    }

    @Test
    fun conceptualFollowUpsKeepTheirTopicAndNewQuestionsResetIt() = runBlocking {
        preferences.saveOfflineModel("qwen3-06b-int4.litertlm")
        preferences.setOfflineModelEnabled(true)
        val prompts = mutableListOf<String>()
        val replies = ArrayDeque(
            listOf(
                "Chuyển động Brown là chuyển động hỗn loạn của hạt nhỏ lơ lửng trong nước, do các phân tử nước va chạm không cân bằng. " +
                    "Ví dụ: hạt phấn hoa trong nước rung lắc liên tục.",
                "Ở vi mô, phân tử nước va chạm không cân bằng vào hạt phấn hoa lơ lửng trong nước, do lực tác động lệch nhau làm nó đổi hướng.",
                "Các phân tử nước va chạm không cân bằng với hạt phấn hoa nhỏ lơ lửng trong giọt nước, vì vậy hạt liên tục đổi hướng.",
                "Ví dụ: Chuyển động Brown của hạt phấn hoa nhỏ lơ lửng trong giọt nước xuất hiện do các phân tử nước va chạm không cân bằng.",
                "Xét một hạt phấn hoa lơ lửng: mỗi va chạm phân tử nước truyền xung lượng khác nhau, vì vậy hạt đổi hướng theo một quỹ đạo ngẫu nhiên.",
                "Nguyên lí I nhiệt động lực học viết ΔU = A + Q. A > 0 khi hệ nhận công, A < 0 khi hệ thực hiện công; " +
                    "Q > 0 khi hệ nhận nhiệt và Q < 0 khi hệ truyền nhiệt."
            )
        )
        repository = newRepository(
            SmallLlmInference { _, prompt, _, _ ->
                prompts += prompt
                replies.removeFirst()
            }
        )

        val first = send("Sự khác biệt giữa chuyển động Brown và chuyển động nhiệt là gì?")
        val explainMore = send("Giải thích thêm")
        val why = send("Vì sao?")
        val example = send("Cho ví dụ")
        val anotherExplainMore = send("Giải thích thêm")
        val unrelatedQuestion = send("Nguyên lí I nhiệt động lực học là gì?")

        listOf(first, explainMore, why, example, anotherExplainMore, unrelatedQuestion).forEach {
            assertEquals(ResponseSource.LOCAL_LLM, it.responseSource)
            assertEquals(ConnectionMode.ON_DEVICE, it.sourceMode)
            assertFalse(it.prompt.isBlank())
        }
        assertTrue(first.ragRecordIds.isNotEmpty())
        assertTrue(prompts[1].contains("Sự khác biệt giữa chuyển động Brown và chuyển động nhiệt là gì?"))
        assertTrue(prompts[2].contains("Sự khác biệt giữa chuyển động Brown và chuyển động nhiệt là gì?"))
        assertTrue(prompts[3].contains("Sự khác biệt giữa chuyển động Brown và chuyển động nhiệt là gì?"))
        assertTrue(prompts[4].contains("Sự khác biệt giữa chuyển động Brown và chuyển động nhiệt là gì?"))
        assertTrue(prompts.last().contains("Nguyên lí I nhiệt động lực học là gì?"))
        assertFalse(prompts.last().contains("Chuyển động Brown"))
        assertEquals(0, replies.size)
    }

    @Test
    fun consecutiveUnrelatedConceptsAndComparisonOwnIndependentTurnContexts() = runBlocking {
        configureModel()
        val prompts = mutableListOf<String>()
        repository = newRepository(
            SmallLlmInference { _, prompt, _, _ ->
                prompts += prompt
                when {
                    prompt.contains("Nguyên lí I nhiệt động lực học là gì?") ->
                        "Nguyên lí I nhiệt động lực học viết ΔU = A + Q. A > 0 khi hệ nhận công, A < 0 khi hệ thực hiện công; Q > 0 khi hệ nhận nhiệt và Q < 0 khi hệ truyền nhiệt."
                    prompt.contains("Từ trường là gì?") ->
                        "Từ trường là dạng vật chất gây lực từ lên nam châm, dòng điện và điện tích chuyển động."
                    prompt.contains("Phóng xạ là gì?") ->
                        "Phóng xạ là quá trình hạt nhân không bền tự phát phát ra bức xạ. Số hạt còn lại sau thời gian t là N = N₀·2^(−t/T)."
                    prompt.contains("So sánh nguyên lí I và nguyên lí II") ->
                        "Nguyên lí I bảo toàn năng lượng qua ΔU = A + Q, còn nguyên lí II xác định chiều tự diễn biến và giới hạn chuyển hóa nhiệt thành công."
                    else -> error("Unexpected consecutive-turn prompt")
                }
            }
        )

        val firstLaw = send("Nguyên lí I nhiệt động lực học là gì?", sessionId = "independent-concept-session")
        val magnetic = send("Từ trường là gì?", sessionId = "independent-concept-session")
        val radioactive = send("Phóng xạ là gì?", sessionId = "independent-concept-session")
        val comparison = send(
            "So sánh nguyên lí I và nguyên lí II nhiệt động lực học.",
            sessionId = "independent-concept-session"
        )

        listOf(firstLaw, magnetic, radioactive, comparison).forEach {
            assertEquals(ResponseSource.LOCAL_LLM, it.responseSource)
            assertFalse(it.turnId.isBlank())
        }
        assertTrue(prompts[1].contains("Từ trường là gì?"))
        assertFalse(prompts[1].contains("Nguyên lí I"))
        assertTrue(prompts[2].contains("Phóng xạ là gì?"))
        assertFalse(prompts[2].contains("Từ trường"))
        assertTrue(prompts[3].contains("Ý định phản hồi: COMPARE"))
    }

    @Test
    fun conceptualQuestionAfterCompletedNumericalProblemStartsWithFreshContext() = runBlocking {
        configureModel()
        val oldSession = "completed-numerical-session"
        database.chatDao().insert(
            ChatMessageEntity(
                sessionId = oldSession,
                nodeId = "TH12_N1",
                role = "learner",
                content = "Khối khí nhận công 120 J và tỏa nhiệt 40 J. Tính độ biến thiên nội năng.",
                createdAt = 1_000L
            )
        )
        database.chatDao().insert(
            ChatMessageEntity(
                sessionId = oldSession,
                nodeId = "TH12_N1",
                role = "tutor",
                content = "Hãy xác định dấu của công và nhiệt lượng trước khi tính.",
                createdAt = 1_001L
            )
        )
        database.chatDao().insert(
            ChatMessageEntity(
                sessionId = oldSession,
                nodeId = "TH12_N1",
                role = "learner",
                content = "80 J",
                createdAt = 1_002L
            )
        )
        database.chatDao().insert(
            ChatMessageEntity(
                sessionId = oldSession,
                nodeId = "TH12_N1",
                role = "tutor",
                content = "Chính xác! Độ biến thiên nội năng là 80 J. Em muốn thử bài khác không?",
                createdAt = 1_003L
            )
        )
        val prompts = mutableListOf<String>()
        repository = newRepository(
            SmallLlmInference { _, prompt, _, _ ->
                prompts += prompt
                "Chuyển động Brown là chuyển động hỗn loạn của hạt nhỏ lơ lửng trong nước, do các phân tử nước va chạm không cân bằng. " +
                    "Ví dụ: hạt phấn hoa trong nước rung lắc liên tục."
            }
        )

        val response = repository.sendTurn(
            LearningTurnRequest(
                sessionId = oldSession,
                nodeId = "TH12_N1",
                message = "Chuyển động Brown là gì?"
            )
        )

        assertEquals(ResponseSource.LOCAL_LLM, response.responseSource)
        assertTrue(response.ragRecordIds.isNotEmpty())
        assertTrue(prompts.single().contains("Chuyển động Brown là gì?"))
        assertFalse(prompts.single().contains("Khối khí nhận công 120 J"))
    }

    @Test
    fun deterministicConceptualAnswerIsNotReportedAsLocalLlm() = runBlocking {
        preferences.saveOfflineModel("qwen3-06b-int4.litertlm")
        preferences.setOfflineModelEnabled(true)
        var inferenceCalls = 0
        repository = newRepository(
            SmallLlmInference { _, _, _, _ ->
                inferenceCalls++
                "unexpected model response."
            }
        )

        val response = send("Quy tắc nắm tay phải là gì?")

        assertEquals(0, inferenceCalls)
        assertEquals(ResponseSource.RULE_BASED, response.responseSource)
        assertTrue(response.prompt.contains("ngón tay khum", ignoreCase = true))
    }

    @Test
    fun emptyLocalOutputFailsValidationInsteadOfReturningAFalseSuccess() = runBlocking {
        configureModel()
        repository = newRepository(SmallLlmInference { _, _, _, _ -> "" })

        val failure = runCatching { send("Chuyển động Brown là gì?") }.exceptionOrNull()

        assertTrue(failure is IllegalStateException)
        assertTrue(failure?.message.orEmpty().contains("empty_or_reasoning_only_output"))
    }

    @Test
    fun failedLocalInferenceCanOnlyReturnAnExplicitFallbackSource() = runBlocking {
        configureModel()
        repository = newRepository(
            inference = SmallLlmInference { _, _, _, _ -> error("inference unavailable") },
            localFirst = false
        )

        val response = send("Chuyển động Brown là gì?")

        assertEquals(ResponseSource.FALLBACK, response.responseSource)
        assertTrue(response.fallbackReason.orEmpty().contains("inference unavailable"))
    }

    private suspend fun configureModel() {
        preferences.saveOfflineModel("qwen3-06b-int4.litertlm")
        preferences.setOfflineModelEnabled(true)
    }

    private fun newRepository(
        inference: SmallLlmInference,
        localFirst: Boolean = true
    ): LearningRepository {
        val (kg, rag) = KnowledgeAssetLoader.loadFromAssets(context)
        return LearningRepository(
            appContext = context,
            db = database,
            settings = SecureSettings(context),
            preferences = preferences,
            kgDocument = kg,
            ragCorpus = rag,
            localFirstTutoring = localFirst,
            modelInference = inference
        )
    }

    private suspend fun send(
        message: String,
        sessionId: String = "conceptual-regression"
    ) = repository.sendTurn(
        LearningTurnRequest(
            sessionId = sessionId,
            nodeId = "TH12_N1",
            message = message
        )
    )
}
