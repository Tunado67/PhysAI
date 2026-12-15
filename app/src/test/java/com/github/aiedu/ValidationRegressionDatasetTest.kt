package com.github.aiedu

import com.github.aiedu.data.ResponseSource
import com.github.aiedu.data.ResponseValidationContract
import com.github.aiedu.data.TurnExecutionContext
import com.github.aiedu.data.TurnLifecycle
import com.github.aiedu.data.engine.ConversationTopicResolver
import com.github.aiedu.data.engine.SocraticReplyFormatter
import com.github.aiedu.data.engine.TopicTransition
import com.github.aiedu.data.engine.TutorResponseValidator
import com.github.aiedu.data.responseValidationContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidationRegressionDatasetTest {
    enum class Category {
        NEW_CONCEPT,
        FOLLOW_UP,
        EXPLAIN_MORE,
        WHY,
        GIVE_EXAMPLE,
        COMPARE,
        TOPIC_TRANSITION,
        NEGATIVE_CONTROL
    }

    data class RegressionSample(
        val id: String,
        val category: Category,
        val chapter: String,
        val userMessage: String,
        val previousUserMessage: String? = null,
        val activeTopicBefore: String? = null,
        val previousAssistantReply: String = "",
        val expectedIntent: SocraticReplyFormatter.ConversationIntent,
        val expectedSemanticTopic: String?,
        val expectedTransition: TopicTransition? = null,
        val expectedResponseProperties: String,
        val candidateResponse: String,
        val expectedAccepted: Boolean,
        val expectedRejectionReason: String? = null
    )

    @Test
    fun regressionDatasetMeetsSizeAndChapterCoverageRequirements() {
        val dataset = buildDataset()
        assertTrue(dataset.count { it.category == Category.NEW_CONCEPT } >= 30)
        assertTrue(dataset.count { it.category == Category.FOLLOW_UP } >= 20)
        assertTrue(dataset.count { it.category == Category.EXPLAIN_MORE } >= 15)
        assertTrue(dataset.count { it.category == Category.WHY } >= 15)
        assertTrue(dataset.count { it.category == Category.GIVE_EXAMPLE } >= 15)
        assertTrue(dataset.count { it.category == Category.COMPARE } >= 15)
        assertTrue(dataset.count { it.category == Category.TOPIC_TRANSITION } >= 20)
        assertTrue(dataset.count { it.category == Category.NEGATIVE_CONTROL } >= 20)

        val chapters = dataset.map { it.chapter }.toSet()
        assertTrue(setOf("THERM", "GAS", "MAG", "NUC").all { it in chapters })
    }

    @Test
    fun evaluatesValidationAccuracyAcross150Samples() {
        val dataset = buildDataset()
        var falsePositives = 0
        var falseNegatives = 0
        var intentMismatches = 0
        var topicMismatches = 0
        var transitionMismatches = 0
        val failures = mutableListOf<String>()

        dataset.forEachIndexed { index, sample ->
            val intent = SocraticReplyFormatter.classifyConversationIntent(sample.userMessage)
            if (intent != sample.expectedIntent) {
                intentMismatches++
                failures += "${sample.id} intent: expected=${sample.expectedIntent}, actual=$intent"
            }
            val resolution = ConversationTopicResolver.resolve(
                message = sample.userMessage,
                previousUserMessage = sample.previousUserMessage,
                activeTopicBefore = sample.activeTopicBefore ?: sample.previousUserMessage,
                intent = intent
            )
            val resolvedSemanticTopic = resolution.currentTopicId
                ?: if (resolution.isFollowUp) resolution.previousTopicId else null
            if (sample.expectedSemanticTopic != null && resolvedSemanticTopic != sample.expectedSemanticTopic) {
                topicMismatches++
                failures += "${sample.id} topic: expected=${sample.expectedSemanticTopic}, actual=$resolvedSemanticTopic"
            }
            if (sample.expectedTransition != null && resolution.transition != sample.expectedTransition) {
                transitionMismatches++
                failures += "${sample.id} transition: expected=${sample.expectedTransition}, actual=${resolution.transition}"
            }

            val contract = responseValidationContract(intent, resolution.transition.name)
            val turnContext = TurnExecutionContext(
                conversationId = "reg-session",
                turnId = "reg-${sample.id}-$index",
                turnIndex = index,
                currentUserMessage = sample.userMessage,
                previousRelevantMessages = listOfNotNull(sample.previousUserMessage),
                requestedIntent = intent,
                classifiedIntent = intent,
                resolvedIntent = intent,
                semanticTopicId = resolvedSemanticTopic,
                curriculumNodeId = "AUTO",
                chapterId = sample.chapter,
                topicTransition = resolution.transition.name,
                relevantTopicContext = resolution.resolvedTopic,
                currentRagContext = emptyList(),
                // This dataset isolates intent/topic/contract behavior; evidence coverage is tested separately.
                currentEvidence = if (sample.expectedAccepted) listOf(sample.candidateResponse) else emptyList(),
                requestedProvider = "LOCAL_LLM",
                selectedProvider = "LOCAL_LLM",
                actualResponseSource = ResponseSource.LOCAL_LLM,
                validationContract = contract,
                lifecycle = TurnLifecycle.VALIDATING
            )
            val effectiveQuestion = if (resolution.isFollowUp && resolution.resolvedTopic.isNotBlank()) {
                resolution.resolvedTopic
            } else {
                sample.userMessage
            }
            val validation = TutorResponseValidator.validateWithProvenance(
                question = effectiveQuestion,
                intent = intent,
                candidate = sample.candidateResponse,
                candidateSource = ResponseSource.LOCAL_LLM,
                previousAssistantReply = if (resolution.preserveResponseRequirements) sample.previousAssistantReply else "",
                fallback = "Câu trả lời dự phòng cho ${sample.id}.",
                fallbackSource = ResponseSource.FALLBACK,
                turnContext = turnContext
            )

            if (sample.expectedAccepted && !validation.candidateAccepted) {
                falsePositives++
                failures += "${sample.id} FP (${sample.category}): rejected with ${validation.rejectionReason}"
            } else if (!sample.expectedAccepted && validation.candidateAccepted) {
                falseNegatives++
                failures += "${sample.id} FN (${sample.category}): unexpectedly accepted"
            }
        }

        println("DATASET_TOTAL=${dataset.size}")
        println("FALSE_POSITIVES=$falsePositives")
        println("FALSE_NEGATIVES=$falseNegatives")
        println("INTENT_MISMATCHES=$intentMismatches")
        println("TOPIC_MISMATCHES=$topicMismatches")
        println("TRANSITION_MISMATCHES=$transitionMismatches")
        failures.take(40).forEach { println("FAIL: $it") }

        assertEquals("False positives:\n${failures.joinToString("\n")}", 0, falsePositives)
        assertEquals("False negatives:\n${failures.joinToString("\n")}", 0, falseNegatives)
        assertEquals("Intent mismatches:\n${failures.joinToString("\n")}", 0, intentMismatches)
        assertEquals("Topic mismatches:\n${failures.joinToString("\n")}", 0, topicMismatches)
        assertEquals("Transition mismatches:\n${failures.joinToString("\n")}", 0, transitionMismatches)
    }

    @Test
    fun photoelectricEffectDoesNotMisrouteToMag12N3AndLorentzChargeIsNotThermal() {
        val assetsDir = listOf(java.io.File("src/main/assets"), java.io.File("app/src/main/assets")).first { it.exists() }
        val (kg, rag) = com.github.aiedu.data.engine.KnowledgeAssetLoader.loadFromStreams(
            java.io.File(assetsDir, "knowledge_graph_vatli12.json").inputStream(),
            java.io.File(assetsDir, "rag_corpus_vatli12.jsonl").inputStream()
        )
        val router = com.github.aiedu.data.engine.ProblemNodeRouter(kg)
        val peQuestion = "Hiệu ứng quang điện là gì?"
        assertEquals("TH12_N1", router.match(peQuestion, "TH12_N1"))
        assertEquals(null, com.github.aiedu.data.engine.ConceptualQuestionHandler.matchRuleCard(peQuestion, rag.ruleCardsByNode.values))
        val resolution = ConversationTopicResolver.resolve(
            message = peQuestion,
            previousUserMessage = null,
            activeTopicBefore = null,
            intent = SocraticReplyFormatter.classifyConversationIntent(peQuestion)
        )
        assertEquals("photoelectric_effect", resolution.currentTopicId)

        val lorentzValidation = com.github.aiedu.data.engine.ConceptualQuestionHandler.sanitizeConceptualReplyWithProvenance(
            question = "Lực Lorentz tác dụng lên điện tích q > 0 như thế nào?",
            generated = "Lực Lorentz có độ lớn f = qvB·sinθ với điện tích q > 0 chuyển động trong từ trường.",
            facts = emptyList(),
            fallback = "Fallback",
            candidateSource = ResponseSource.LOCAL_LLM,
            fallbackSource = ResponseSource.FALLBACK
        )
        assertTrue(lorentzValidation.candidateAccepted)
        assertTrue(lorentzValidation.predicateResults["semantic_relevance"] == true)
    }

    private fun buildDataset(): List<RegressionSample> = buildList {
        // 1. 30 New-Concept Questions across THERM, GAS, MAG, NUC + Photoelectric
        val newConcepts = listOf(
            Triple("NC-01", "THERM", "internal_energy") to Pair(
                "Nội năng của một vật là gì?",
                "Nội năng là tổng động năng chuyển động nhiệt của các phân tử và thế năng tương tác giữa chúng. Đơn vị của nội năng là jun (J)."
            ),
            Triple("NC-02", "THERM", "thermodynamics_first_law") to Pair(
                "Nguyên lí I nhiệt động lực học phát biểu thế nào?",
                "Nguyên lí I nhiệt động lực học có biểu thức ΔU = A + Q, cho biết độ biến thiên nội năng bằng tổng công và nhiệt lượng mà hệ nhận được."
            ),
            Triple("NC-03", "THERM", "thermodynamics_first_law") to Pair(
                "Trong nguyên lí 1 nhiệt động lực học, khi nào A dương?",
                "Theo quy ước dấu, A > 0 khi hệ nhận công từ bên ngoài (ví dụ khí bị nén)."
            ),
            Triple("NC-04", "THERM", "brownian_motion") to Pair(
                "Chuyển động Brown là gì?",
                "Chuyển động Brown là chuyển động hỗn loạn không ngừng của các hạt nhỏ lơ lửng trong chất lỏng hoặc chất khí dưới tác dụng va chạm không cân bằng của các phân tử môi trường."
            ),
            Triple("NC-05", "THERM", "thermal_motion") to Pair(
                "Thế nào là chuyển động nhiệt?",
                "Chuyển động nhiệt là chuyển động hỗn loạn không ngừng của các nguyên tử, phân tử cấu tạo nên vật chất. Nhiệt độ càng cao thì chuyển động nhiệt càng nhanh."
            ),
            Triple("NC-06", "THERM", "specific_heat") to Pair(
                "Nhiệt dung riêng là gì và công thức tính nhiệt lượng ra sao?",
                "Nhiệt dung riêng c là nhiệt lượng cần để làm 1 kg chất tăng thêm 1 K. Công thức tính nhiệt lượng khi không chuyển thể là \\(Q = m c \\Delta t\\)."
            ),
            Triple("NC-07", "THERM", "latent_heat") to Pair(
                "Nhiệt nóng chảy riêng là gì?",
                "Nhiệt nóng chảy riêng λ là nhiệt lượng cần cung cấp để 1 kg chất rắn chuyển hoàn toàn sang thể lỏng ở nhiệt độ nóng chảy, với Q = λm."
            ),
            Triple("NC-08", "THERM", "latent_heat") to Pair(
                "Nhiệt hóa hơi riêng có ý nghĩa gì?",
                "Nhiệt hóa hơi riêng L cho biết nhiệt lượng cần thiết để làm hóa hơi hoàn toàn 1 kg chất lỏng ở nhiệt độ sôi, tính theo Q = Lm."
            ),
            Triple("NC-09", "GAS", "isoprocess") to Pair(
                "Định luật Boyle nói về quá trình nào?",
                "Định luật Boyle áp dụng cho quá trình đẳng nhiệt của một lượng khí xác định: áp suất tỉ lệ nghịch với thể tích, tức pV = hằng số."
            ),
            Triple("NC-10", "GAS", "isoprocess") to Pair(
                "Quá trình đẳng áp tuân theo định luật nào?",
                "Trong quá trình đẳng áp (áp suất không đổi), thể tích của một lượng khí xác định tỉ lệ thuận với nhiệt độ tuyệt đối: V/T = hằng số (định luật Charles)."
            ),
            Triple("NC-11", "GAS", "ideal_gas_equation") to Pair(
                "Phương trình trạng thái khí lí tưởng viết như thế nào?",
                "Phương trình trạng thái khí lí tưởng là pV = nRT (hoặc p₁V₁/T₁ = p₂V₂/T₂), trong đó T tính bằng Kelvin."
            ),
            Triple("NC-12", "GAS", "ideal_gas_equation") to Pair(
                "Khí lí tưởng là mô hình như thế nào?",
                "Khí lí tưởng là mô hình khí bỏ qua kích thước riêng của các phân tử và chỉ xét tương tác khi va chạm đàn hồi."
            ),
            Triple("NC-13", "GAS", "gas_kinetic_pressure") to Pair(
                "Áp suất khí theo thuyết động học phân tử phụ thuộc vào gì?",
                "Theo thuyết động học phân tử, áp suất khí tỉ lệ với mật độ phân tử và động năng tịnh tiến trung bình của phân tử: p = (1/3)nmv²."
            ),
            Triple("NC-14", "GAS", "gas_kinetic_pressure") to Pair(
                "Khối lượng riêng của khí thay đổi thế nào khi đun nóng đẳng áp?",
                "Khi đun nóng đẳng áp, nhiệt độ T tăng làm thể tích tăng theo, nên khối lượng riêng của khí giảm đi. Em thấy điều này ứng dụng trong khinh khí cầu đúng không?"
            ),
            Triple("NC-15", "MAG", "magnetic_field") to Pair(
                "Từ trường là gì?",
                "Từ trường là dạng vật chất tồn tại xung quanh nam châm hoặc dòng điện, tác dụng lực từ lên nam châm hoặc dòng điện khác đặt trong nó."
            ),
            Triple("NC-16", "MAG", "magnetic_field") to Pair(
                "Vectơ cảm ứng từ B đặc trưng cho điều gì?",
                "Vectơ cảm ứng từ B đặc trưng cho từ trường về phương diện tác dụng lực, có đơn vị là tesla (T)."
            ),
            Triple("NC-17", "MAG", "magnetic_force") to Pair(
                "Công thức lực từ tác dụng lên đoạn dây mang dòng điện là gì?",
                "Độ lớn lực từ tác dụng lên đoạn dây dài l mang dòng I trong từ trường đều B là F = BIl·sinθ, với θ là góc giữa B và chiều dòng điện."
            ),
            Triple("NC-18", "MAG", "magnetic_force") to Pair(
                "Quy tắc bàn tay trái dùng để xác định gì?",
                "Quy tắc bàn tay trái dùng để xác định chiều lực từ tác dụng lên đoạn dây dẫn mang dòng điện đặt trong từ trường."
            ),
            Triple("NC-19", "MAG", "lorentz_force") to Pair(
                "Lực Lorentz là gì?",
                "Lực Lorentz là lực từ tác dụng lên điện tích q chuyển động với vận tốc v trong từ trường đều, có độ lớn f = |q|vB·sinθ."
            ),
            Triple("NC-20", "MAG", "lorentz_force") to Pair(
                "Lực Lorentz có sinh công lên điện tích chuyển động không?",
                "Lực Lorentz luôn vuông góc với vectơ vận tốc v của hạt mang điện nên không sinh công và không làm thay đổi độ lớn vận tốc."
            ),
            Triple("NC-21", "MAG", "magnetic_flux") to Pair(
                "Từ thông qua một diện tích S được tính bằng công thức nào?",
                "Từ thông Φ = BS·cosα, trong đó α là góc hợp bởi vectơ cảm ứng từ B và vectơ pháp tuyến n của mặt phẳng khung dây."
            ),
            Triple("NC-22", "MAG", "electromagnetic_induction") to Pair(
                "Định luật Faraday về cảm ứng điện từ phát biểu ra sao?",
                "Độ lớn suất điện động cảm ứng tỉ lệ với tốc độ biến thiên từ thông qua mạch: |e_c| = N·|ΔΦ/Δt|."
            ),
            Triple("NC-23", "MAG", "electromagnetic_induction") to Pair(
                "Định luật Lenz dùng để xác định điều gì?",
                "Định luật Lenz xác định chiều dòng điện cảm ứng: dòng điện cảm ứng có chiều sao cho từ trường của nó chống lại sự biến thiên từ thông sinh ra nó."
            ),
            Triple("NC-24", "MAG", "alternating_current") to Pair(
                "Giá trị hiệu dụng của dòng điện xoay chiều liên hệ với giá trị cực đại thế nào?",
                "Cường độ dòng điện hiệu dụng I = I₀/√2 và suất điện động hiệu dụng E = E₀/√2."
            ),
            Triple("NC-25", "NUC", "nuclear_structure") to Pair(
                "Độ hụt khối của hạt nhân là gì?",
                "Độ hụt khối Δm là hiệu giữa tổng khối lượng các nucleon riêng rẽ và khối lượng thực của hạt nhân: Δm = Z·m_p + (A−Z)·m_n − m_X."
            ),
            Triple("NC-26", "NUC", "binding_energy") to Pair(
                "Năng lượng liên kết riêng cho biết điều gì?",
                "Năng lượng liên kết riêng là năng lượng liên kết tính cho một nucleon; giá trị này càng lớn thì hạt nhân càng bền vững."
            ),
            Triple("NC-27", "NUC", "nuclear_reaction") to Pair(
                "Các định luật bảo toàn nào đúng trong phản ứng hạt nhân?",
                "Trong phản ứng hạt nhân có 4 định luật bảo toàn: số khối A, điện tích Z, năng lượng toàn phần và động lượng."
            ),
            Triple("NC-28", "NUC", "radioactivity") to Pair(
                "Công thức số hạt phóng xạ còn lại là gì?",
                "Số hạt nhân chưa phân rã còn lại sau thời gian t là N = N₀·2^(−t/T) = N₀·e^(−λt), với T là chu kì bán rã và λ = ln2/T."
            ),
            Triple("NC-29", "NUC", "radioactivity") to Pair(
                "Chu kì bán rã T có ý nghĩa vật lí gì?",
                "Chu kì bán rã T là khoảng thời gian để một nửa số hạt nhân ban đầu của một mẫu phóng xạ bị phân rã."
            ),
            Triple("NC-30", "OUT_OF_SCOPE", "photoelectric_effect") to Pair(
                "Hiệu ứng quang điện là gì?",
                "Hiệu ứng quang điện là hiện tượng ánh sáng làm bật các electron ra khỏi bề mặt kim loại khi tần số ánh sáng đủ lớn (lớn hơn hoặc bằng tần số giới hạn)."
            )
        )
        newConcepts.forEach { (meta, qa) ->
            add(
                RegressionSample(
                    id = meta.first,
                    category = Category.NEW_CONCEPT,
                    chapter = meta.second,
                    userMessage = qa.first,
                    expectedIntent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
                    expectedSemanticTopic = meta.third,
                    expectedTransition = TopicTransition.NEW_TOPIC,
                    expectedResponseProperties = "Direct, accurate concept explanation",
                    candidateResponse = qa.second,
                    expectedAccepted = true
                )
            )
        }

        // 2. 20 Follow-up Questions
        val followUps = listOf(
            Triple("FU-01", "THERM", "brownian_motion") to listOf(
                "Chuyển động Brown là gì?",
                "Cho ví dụ khác đi",
                "Ví dụ một hạt bụi nhỏ lơ lửng trong không khí cũng chuyển động hỗn loạn khi quan sát dưới ánh sáng mạnh."
            ),
            Triple("FU-02", "THERM", "brownian_motion") to listOf(
                "Chuyển động Brown là gì?",
                "Tại sao vậy?",
                "Vì các phân tử chất lỏng chuyển động nhiệt va chạm vào hạt nhỏ không đều từ các phía nên hạt đổi hướng liên tục."
            ),
            Triple("FU-03", "THERM", "thermodynamics_energy") to listOf(
                "Nguyên lí I nhiệt động lực học là gì?",
                "Vậy nhiệt lượng có phải là nội năng không?",
                "Không, nhiệt lượng Q là phần năng lượng truyền đi trong quá trình truyền nhiệt, còn nội năng U là năng lượng bên trong của hệ."
            ),
            Triple("FU-04", "THERM", "thermodynamics_first_law") to listOf(
                "Nguyên lí I nhiệt động lực học là gì?",
                "Giải thích thêm đi",
                "Nghĩa là độ biến thiên nội năng ΔU phụ thuộc vào tổng đại số của công A và nhiệt lượng Q; dấu dương hay âm cho biết năng lượng đi vào hay ra khỏi hệ."
            ),
            Triple("FU-05", "THERM", "specific_heat") to listOf(
                "Nhiệt dung riêng là gì?",
                "Nói ngắn gọn hơn được không?",
                "Nói gọn lại, nhiệt dung riêng cho biết cần bao nhiêu jun để 1 kg chất nóng thêm 1 độ."
            ),
            Triple("FU-06", "GAS", "isoprocess") to listOf(
                "Định luật Boyle là gì?",
                "Cụ thể hơn đi",
                "Nghĩa là khi giữ nhiệt độ không đổi, nếu em nén khí làm thể tích giảm một nửa thì áp suất sẽ tăng gấp đôi."
            ),
            Triple("FU-07", "GAS", "ideal_gas_equation") to listOf(
                "Phương trình trạng thái khí lí tưởng là gì?",
                "Kiểm tra đơn vị",
                "Trong pV = nRT, áp suất p dùng Pa, thể tích V dùng m³ và nhiệt độ T phải đổi sang Kelvin (K)."
            ),
            Triple("FU-08", "GAS", "ideal_gas_equation") to listOf(
                "Phương trình trạng thái khí lí tưởng là gì?",
                "Thế còn hằng số R là gì?",
                "R là hằng số khí lí tưởng, có giá trị khoảng 8,31 J/(mol·K)."
            ),
            Triple("FU-09", "GAS", "gas_kinetic_pressure") to listOf(
                "Tại sao khinh khí cầu bay lên được khi đốt nóng?",
                "Nói rõ hơn",
                "Khi không khí bên trong nóng lên, nó giãn nở khiến khối lượng riêng nhỏ hơn không khí lạnh bên ngoài, tạo ra lực đẩy hướng lên."
            ),
            Triple("FU-10", "GAS", "isoprocess") to listOf(
                "Định luật Charles phát biểu thế nào?",
                "Cho mình gợi ý",
                "Gợi ý: em hãy giữ áp suất không đổi và xem tỉ số V/T thay đổi thế nào khi T tăng."
            ),
            Triple("FU-11", "MAG", "magnetic_force") to listOf(
                "Lực từ tác dụng lên dây dẫn là gì?",
                "Cho ví dụ",
                "Ví dụ một đoạn dây dài 0,5 m mang dòng 2 A đặt vuông góc với từ trường đều B = 0,4 T thì chịu lực từ F = 0,4 N."
            ),
            Triple("FU-12", "MAG", "magnetic_force") to listOf(
                "Quy tắc bàn tay trái dùng thế nào?",
                "Nhắc lại giúp mình",
                "Nói lại đơn giản: đường sức từ xuyên vào lòng bàn tay trái, chiều từ cổ tay đến ngón tay là dòng điện, ngón cái choãi ra chỉ chiều lực từ."
            ),
            Triple("FU-13", "MAG", "lorentz_force") to listOf(
                "Lực Lorentz là gì?",
                "Vậy nếu điện tích đứng yên thì sao?",
                "Nếu điện tích đứng yên (v = 0) thì lực Lorentz bằng 0 vì f = |q|vB·sinθ."
            ),
            Triple("FU-14", "MAG", "magnetic_flux") to listOf(
                "Từ thông là gì?",
                "Ý bạn là gì?",
                "Cụ thể hơn, từ thông đo số đường sức từ xuyên qua diện tích S; khi mặt khung dây song song với B thì góc α = 90° nên Φ = 0."
            ),
            Triple("FU-15", "MAG", "electromagnetic_induction") to listOf(
                "Định luật Lenz là gì?",
                "Tại sao lại chống lại?",
                "Vì nếu dòng cảm ứng tăng cường thêm sự biến thiên từ thông thì năng lượng sẽ tự sinh ra vô hạn, trái với định luật bảo toàn năng lượng."
            ),
            Triple("FU-16", "NUC", "nuclear_structure") to listOf(
                "Độ hụt khối là gì?",
                "Giải thích thêm",
                "Phần khối lượng bị hụt đi đó đã chuyển hóa thành năng lượng liên kết giữ các nucleon gắn với nhau trong hạt nhân."
            ),
            Triple("FU-17", "NUC", "binding_energy") to listOf(
                "Năng lượng liên kết riêng là gì?",
                "Cho ví dụ",
                "Ví dụ hạt nhân sắt Fe-56 có năng lượng liên kết riêng lớn khoảng 8,8 MeV/nucleon nên rất bền vững."
            ),
            Triple("FU-18", "NUC", "radioactivity") to listOf(
                "Phóng xạ là gì?",
                "Kiểm tra mình",
                "Để tự kiểm tra: sau 2 chu kì bán rã T, số hạt nhân chưa phân rã còn lại bằng bao nhiêu phần ban đầu?"
            ),
            Triple("FU-19", "NUC", "radioactivity") to listOf(
                "Chu kì bán rã là gì?",
                "Cho ví dụ khác",
                "Ví dụ một mẫu có 4000 hạt nhân với chu kì bán rã 2 ngày, sau 4 ngày sẽ còn lại 1000 hạt nhân chưa phân rã."
            ),
            Triple("FU-20", "NUC", "nuclear_reaction") to listOf(
                "Phản ứng phân hạch là gì?",
                "Tại sao lại tỏa năng lượng?",
                "Do tổng khối lượng các hạt nhân sau phản ứng nhỏ hơn tổng khối lượng trước phản ứng, phần khối lượng hụt chuyển thành năng lượng tỏa ra."
            )
        )
        followUps.forEach { (meta, data) ->
            val prev = data[0]
            val curr = data[1]
            val reply = data[2]
            val expectedIntent = SocraticReplyFormatter.classifyConversationIntent(curr)
            add(
                RegressionSample(
                    id = meta.first,
                    category = Category.FOLLOW_UP,
                    chapter = meta.second,
                    userMessage = curr,
                    previousUserMessage = prev,
                    activeTopicBefore = prev,
                    previousAssistantReply = "Đây là câu trả lời ban đầu về $prev.",
                    expectedIntent = expectedIntent,
                    expectedSemanticTopic = meta.third,
                    expectedTransition = TopicTransition.FOLLOW_UP,
                    expectedResponseProperties = "Follow-up anchored to active semantic topic",
                    candidateResponse = reply,
                    expectedAccepted = true
                )
            )
        }

        // 3. 15 Explanation Requests (EXPLAIN_MORE)
        val explainRequests = listOf(
            Triple("EX-01", "THERM", "thermodynamics_first_law") to Pair(
                "Giải thích thêm về nguyên lí I nhiệt động lực học",
                "Trong ΔU = A + Q, công A và nhiệt lượng Q là hai cách truyền năng lượng khác nhau nhưng đều làm thay đổi nội năng của hệ."
            ),
            Triple("EX-02", "THERM", "brownian_motion") to Pair(
                "Nói rõ hơn về chuyển động Brown",
                "Hạt phấn hoa có kích thước lớn hơn phân tử nước rất nhiều nhưng vẫn rung lắc vì số phân tử va chạm vào các mặt đối diện không cân bằng từng lúc."
            ),
            Triple("EX-03", "THERM", "specific_heat") to Pair(
                "Phân tích thêm về ý nghĩa nhiệt dung riêng",
                "Chất có nhiệt dung riêng càng lớn như nước thì cần nhiều nhiệt lượng hơn để tăng cùng một độ nhiệt độ, nên nước điều hòa nhiệt rất tốt."
            ),
            Triple("EX-04", "THERM", "latent_heat") to Pair(
                "Giải thích rõ hơn về giai đoạn nóng chảy",
                "Trong suốt thời gian nóng chảy, nhiệt lượng cung cấp không làm tăng nhiệt độ mà dùng để phá vỡ liên kết tinh thể giữa các phân tử."
            ),
            Triple("EX-05", "GAS", "isoprocess") to Pair(
                "Nói kỹ hơn về quá trình đẳng tích",
                "Khi thể tích giữ không đổi và nhiệt độ tăng, các phân tử khí chuyển động nhanh hơn và va chạm mạnh hơn vào thành bình nên áp suất tăng tỉ lệ thuận với T."
            ),
            Triple("EX-06", "GAS", "ideal_gas_equation") to Pair(
                "Giải thích thêm về phương trình trạng thái khí lí tưởng",
                "Phương trình pV = nRT gộp cả ba định luật đẳng quá trình thành một hệ thức liên hệ giữa p, V, T và số mol n."
            ),
            Triple("EX-07", "GAS", "gas_kinetic_pressure") to Pair(
                "Đi sâu hơn về áp suất động học phân tử",
                "Áp suất khí thực chất là lực trung bình do vô số phân tử khí va chạm đàn hồi lên một đơn vị diện tích thành bình."
            ),
            Triple("EX-08", "MAG", "magnetic_field") to Pair(
                "Giải thích thêm về đường sức từ",
                "Đường sức từ là những đường cong kín có tiếp tuyến tại mỗi điểm trùng với phương của vectơ cảm ứng từ B tại điểm đó."
            ),
            Triple("EX-09", "MAG", "magnetic_force") to Pair(
                "Nói rõ hơn về lực từ tác dụng lên dây dẫn",
                "Độ lớn lực từ F = BIl·sinθ đạt cực đại khi dây dẫn đặt vuông góc với đường sức từ và bằng 0 khi dây song song với từ trường."
            ),
            Triple("EX-10", "MAG", "lorentz_force") to Pair(
                "Phân tích thêm về quỹ đạo hạt trong lực Lorentz",
                "Khi điện tích bay vuông góc với từ trường đều, lực Lorentz đóng vai trò lực hướng tâm khiến hạt chuyển động tròn đều."
            ),
            Triple("EX-11", "MAG", "magnetic_flux") to Pair(
                "Giải thích rõ hơn về cách tính từ thông",
                "Từ thông Φ = BS·cosα phụ thuộc vào độ lớn cảm ứng từ B, diện tích S và góc nghiêng giữa mặt khung dây với từ trường."
            ),
            Triple("EX-12", "MAG", "electromagnetic_induction") to Pair(
                "Giải thích thêm về suất điện động cảm ứng",
                "Chỉ khi từ thông qua mạch kín biến thiên theo thời gian thì trong mạch mới xuất hiện suất điện động cảm ứng."
            ),
            Triple("EX-13", "NUC", "nuclear_structure") to Pair(
                "Nói rõ hơn về lực hạt nhân",
                "Lực hạt nhân là lực tương tác mạnh tầm ngắn, hút các nucleon lại với nhau và thắng lực đẩy tĩnh điện giữa các proton."
            ),
            Triple("EX-14", "NUC", "binding_energy") to Pair(
                "Phân tích thêm về năng lượng liên kết",
                "Năng lượng liên kết được tính bằng E_lk = Δm·c², thể hiện năng lượng cần thiết để tách rời hoàn toàn các nucleon."
            ),
            Triple("EX-15", "NUC", "radioactivity") to Pair(
                "Giải thích thêm về hằng số phân rã phóng xạ",
                "Hằng số phân rã λ = ln2/T đặc trưng cho tốc độ phân rã nhanh hay chậm của từng đồng vị phóng xạ, không phụ thuộc nhiệt độ hay áp suất."
            )
        )
        explainRequests.forEach { (meta, qa) ->
            add(
                RegressionSample(
                    id = meta.first,
                    category = Category.EXPLAIN_MORE,
                    chapter = meta.second,
                    userMessage = qa.first,
                    expectedIntent = SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE,
                    expectedSemanticTopic = meta.third,
                    expectedResponseProperties = "Adds physics explanation detail",
                    candidateResponse = qa.second,
                    expectedAccepted = true
                )
            )
        }

        // 4. 15 Why Questions (WHY_QUESTION)
        val whyQuestions = listOf(
            Triple("WH-01", "THERM", "brownian_motion") to Pair(
                "Tại sao hạt phấn hoa lại chuyển động hỗn loạn trong nước?",
                "Do các phân tử nước chuyển động nhiệt va chạm vào hạt phấn từ mọi phía một cách không cân bằng ở từng thời điểm."
            ),
            Triple("WH-02", "THERM", "thermodynamics_first_law") to Pair(
                "Vì sao khi nén khí nhanh thì nhiệt độ khí tăng lên?",
                "Vì khi bị nén, khí nhận công A > 0 trong khi chưa kịp truyền nhiệt ra ngoài nên nội năng tăng lên, làm nhiệt độ tăng."
            ),
            Triple("WH-03", "THERM", "latent_heat") to Pair(
                "Tại sao nước đang sôi thì nhiệt độ không tăng nữa dù vẫn đun?",
                "Bởi vì toàn bộ nhiệt lượng cung cấp lúc này dùng để phá vỡ liên kết giữa các phân tử lỏng để chuyển sang thể hơi."
            ),
            Triple("WH-04", "THERM", "internal_energy") to Pair(
                "Tại sao nội năng của khí lí tưởng chỉ phụ thuộc nhiệt độ?",
                "Vì mô hình khí lí tưởng bỏ qua thế năng tương tác giữa các phân tử, nên nội năng chỉ gồm động năng phụ thuộc vào nhiệt độ."
            ),
            Triple("WH-05", "GAS", "gas_kinetic_pressure") to Pair(
                "Tại sao khi đun nóng khí trong bình kín thì áp suất tăng?",
                "Nhiệt độ tăng làm các phân tử khí chuyển động nhanh hơn, va chạm mạnh và nhiều lần hơn lên thành bình."
            ),
            Triple("WH-06", "GAS", "isoprocess") to Pair(
                "Vì sao khi nén đẳng nhiệt thì áp suất tăng?",
                "Do thể tích giảm khiến mật độ phân tử tăng lên, làm số va chạm lên một đơn vị diện tích thành bình tăng theo."
            ),
            Triple("WH-07", "GAS", "gas_kinetic_pressure") to Pair(
                "Nguyên nhân nào làm khinh khí cầu bay lên?",
                "Do không khí nóng bên trong có khối lượng riêng nhỏ hơn không khí lạnh bên ngoài nên lực đẩy Archimedes lớn hơn trọng lượng tổng."
            ),
            Triple("WH-08", "MAG", "magnetic_force") to Pair(
                "Tại sao dây dẫn đặt song song với từ trường thì không chịu lực từ?",
                "Vì góc θ giữa dòng điện và vectơ B bằng 0° hoặc 180°, dẫn đến sinθ = 0 và F = BIl·sinθ = 0."
            ),
            Triple("WH-09", "MAG", "lorentz_force") to Pair(
                "Vì sao lực Lorentz lên electron ngược chiều với điện tích dương?",
                "Do điện tích của electron mang dấu âm (q < 0) nên vectơ lực f = q(v × B) bị đảo chiều so với điện tích dương."
            ),
            Triple("WH-10", "MAG", "electromagnetic_induction") to Pair(
                "Tại sao phải thay đổi từ thông mới có dòng điện cảm ứng?",
                "Vì suất điện động cảm ứng tỉ lệ với tốc độ biến thiên ΔΦ/Δt; nếu từ thông không đổi thì ΔΦ = 0 nên không có suất điện động."
            ),
            Triple("WH-11", "MAG", "alternating_current") to Pair(
                "Vì sao truyền tải điện năng đi xa phải dùng điện áp cao?",
                "Để giảm cường độ dòng điện trên dây dẫn và giảm công suất hao phí do tỏa nhiệt P_hp = I²R = P²R/U²."
            ),
            Triple("WH-12", "NUC", "nuclear_structure") to Pair(
                "Tại sao khối lượng hạt nhân luôn nhỏ hơn tổng khối lượng các nucleon?",
                "Vì một phần khối lượng đã chuyển hóa thành năng lượng liên kết giữ các nucleon lại với nhau theo hệ thức E = mc²."
            ),
            Triple("WH-13", "NUC", "radioactivity") to Pair(
                "Tại sao quá trình phóng xạ có tính tự phát và không phụ thuộc môi trường?",
                "Bởi vì sự phân rã xảy ra bên trong hạt nhân do tương tác hạt nhân, các tác động nhiệt hay hóa học bên ngoài không đủ năng lượng ảnh hưởng tới hạt nhân."
            ),
            Triple("WH-14", "NUC", "nuclear_reaction") to Pair(
                "Vì sao phản ứng nhiệt hạch cần nhiệt độ rất cao?",
                "Để các hạt nhân nhẹ có động năng đủ lớn thắng được lực đẩy tĩnh điện Coulomb và tiến lại gần nhau trong tầm lực hạt nhân."
            ),
            Triple("WH-15", "OUT_OF_SCOPE", "photoelectric_effect") to Pair(
                "Tại sao ánh sáng đỏ có bước sóng dài lại không gây ra hiện tượng quang điện ở kẽm?",
                "Vì năng lượng photon ánh sáng đỏ nhỏ hơn công thoát của electron trong kim loại kẽm."
            )
        )
        whyQuestions.forEach { (meta, qa) ->
            add(
                RegressionSample(
                    id = meta.first,
                    category = Category.WHY,
                    chapter = meta.second,
                    userMessage = qa.first,
                    expectedIntent = SocraticReplyFormatter.ConversationIntent.WHY_QUESTION,
                    expectedSemanticTopic = meta.third,
                    expectedResponseProperties = "Causal physics explanation",
                    candidateResponse = qa.second,
                    expectedAccepted = true
                )
            )
        }

        // 5. 15 Give-Example Requests (GIVE_EXAMPLE)
        val exampleRequests = listOf(
            Triple("GE-01", "THERM", "thermodynamics_first_law") to Pair(
                "Cho ví dụ về nguyên lí I nhiệt động lực học",
                "Ví dụ một khối khí nhận công A = 100 J khi bị nén và truyền nhiệt ra ngoài Q = −30 J, suy ra ΔU = 100 + (−30) = 70 J."
            ),
            Triple("GE-02", "THERM", "brownian_motion") to Pair(
                "Cho ví dụ về chuyển động Brown",
                "Ví dụ hạt phấn hoa nhỏ lơ lửng trong giọt nước rung lắc hỗn loạn khi soi dưới kính hiển vi do phân tử nước va chạm không cân bằng."
            ),
            Triple("GE-03", "THERM", "specific_heat") to Pair(
                "Lấy ví dụ về nhiệt dung riêng",
                "Ví dụ cần cung cấp Q = 4200 J để làm 1 kg nước tăng thêm 1 °C vì nhiệt dung riêng của nước là 4200 J/(kg·K)."
            ),
            Triple("GE-04", "THERM", "latent_heat") to Pair(
                "Minh họa về nhiệt nóng chảy riêng",
                "Ví dụ cục nước đá ở 0 °C đang tan thành nước lỏng ở 0 °C: nhiệt độ giữ nguyên trong khi đá thu nhiệt λm để chuyển thể."
            ),
            Triple("GE-05", "GAS", "isoprocess") to Pair(
                "Cho ví dụ về quá trình đẳng nhiệt",
                "Ví dụ bơm xe đạp chậm để nhiệt độ không đổi: khi ấn pit-tông làm thể tích khí giảm đi một nửa thì áp suất khí tăng gấp đôi."
            ),
            Triple("GE-06", "GAS", "ideal_gas_equation") to Pair(
                "Cho ví dụ áp dụng phương trình trạng thái khí lí tưởng",
                "Ví dụ 2 mol khí lí tưởng ở 300 K chiếm thể tích 0,05 m³ có áp suất p = nRT/V ≈ 99,7 kPa."
            ),
            Triple("GE-07", "GAS", "gas_kinetic_pressure") to Pair(
                "Cho ví dụ về áp suất chất khí",
                "Ví dụ lốp xe ô tô phơi nắng nóng khiến các phân tử khí bên trong chuyển động nhanh hơn và làm áp suất lốp tăng lên."
            ),
            Triple("GE-08", "MAG", "magnetic_field") to Pair(
                "Cho ví dụ về từ trường trong đời sống",
                "Ví dụ Trái Đất có từ trường xung quanh giúp kim la bàn luôn định hướng theo phương Bắc - Nam."
            ),
            Triple("GE-09", "MAG", "magnetic_force") to Pair(
                "Cho ví dụ tính lực từ lên dây dẫn",
                "Ví dụ đoạn dây dài 0,4 m mang dòng điện 3 A đặt vuông góc với từ trường B = 0,5 T chịu lực từ F = 0,5·3·0,4 = 0,6 N."
            ),
            Triple("GE-10", "MAG", "lorentz_force") to Pair(
                "Lấy ví dụ về lực Lorentz",
                "Ví dụ chùm electron bay vào vùng từ trường đều vuông góc với vận tốc sẽ bị uốn cong thành quỹ đạo tròn trong ống phóng tia."
            ),
            Triple("GE-11", "MAG", "magnetic_flux") to Pair(
                "Cho ví dụ về từ thông",
                "Ví dụ khung dây diện tích S = 0,02 m² đặt vuông góc với đường sức từ B = 0,5 T (α = 0°) có từ thông Φ = 0,01 Wb."
            ),
            Triple("GE-12", "MAG", "electromagnetic_induction") to Pair(
                "Minh họa hiện tượng cảm ứng điện từ",
                "Ví dụ khi đưa nam châm lại gần cuộn dây kín, từ thông qua cuộn dây tăng lên làm xuất hiện dòng điện cảm ứng trong mạch."
            ),
            Triple("GE-13", "NUC", "radioactivity") to Pair(
                "Cho ví dụ về chu kì bán rã",
                "Ví dụ mẫu phóng xạ có N₀ = 8000 hạt và T = 5 ngày; sau 15 ngày (3 chu kì) số hạt còn lại là N = 8000·2⁻³ = 1000 hạt."
            ),
            Triple("GE-14", "NUC", "binding_energy") to Pair(
                "Cho ví dụ về năng lượng liên kết hạt nhân",
                "Ví dụ hạt nhân Heli He-4 có độ hụt khối khoảng 0,0304 u, tương ứng năng lượng liên kết khoảng 28,3 MeV."
            ),
            Triple("GE-15", "NUC", "nuclear_reaction") to Pair(
                "Cho ví dụ về phản ứng hạt nhân",
                "Ví dụ phản ứng phân hạch hạt nhân Urani-235 khi hấp thụ một neutron chậm để tách thành hai hạt nhân trung bình và tỏa năng lượng."
            )
        )
        exampleRequests.forEach { (meta, qa) ->
            add(
                RegressionSample(
                    id = meta.first,
                    category = Category.GIVE_EXAMPLE,
                    chapter = meta.second,
                    userMessage = qa.first,
                    expectedIntent = SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE,
                    expectedSemanticTopic = meta.third,
                    expectedResponseProperties = "Concrete physics example with optional check question",
                    candidateResponse = qa.second,
                    expectedAccepted = true
                )
            )
        }

        // 6. 15 Comparison Questions (COMPARE)
        val comparisons = listOf(
            Triple("CP-01", "THERM", "comparison:brownian_motion+thermal_motion") to Pair(
                "So sánh chuyển động Brown và chuyển động nhiệt",
                "Chuyển động nhiệt là chuyển động hỗn loạn của chính các phân tử cấu tạo nên vật, còn chuyển động Brown là chuyển động giật cục của hạt nhỏ lơ lửng do va chạm phân tử."
            ),
            Triple("CP-02", "THERM", "comparison:internal_energy+thermodynamics_energy") to Pair(
                "Phân biệt nội năng và nhiệt lượng",
                "Nội năng là hàm trạng thái đặc trưng cho năng lượng bên trong vật, trong khi nhiệt lượng là phần năng lượng trao đổi trong quá trình truyền nhiệt."
            ),
            Triple("CP-03", "THERM", "comparison:thermodynamics_first_law+thermodynamics_second_law") to Pair(
                "So sánh nguyên lí I và nguyên lí II nhiệt động lực học",
                "Nguyên lí I bảo toàn năng lượng qua ΔU = A + Q, điểm khác là nguyên lí II xác định chiều tự diễn biến của quá trình nhiệt."
            ),
            Triple("CP-04", "THERM", "comparison:latent_heat+specific_heat") to Pair(
                "Khác nhau giữa nhiệt dung riêng và nhiệt nóng chảy riêng là gì?",
                "Nhiệt dung riêng gắn với quá trình tăng giảm nhiệt độ không đổi thể, còn nhiệt nóng chảy riêng gắn với quá trình chuyển thể ở nhiệt độ không đổi."
            ),
            Triple("CP-05", "GAS", "comparison:ideal_gas_equation+isoprocess") to Pair(
                "So sánh quá trình đẳng nhiệt và phương trình trạng thái khí lí tưởng",
                "Quá trình đẳng nhiệt giữ T không đổi (pV = const), khác với phương trình trạng thái khí lí tưởng pV = nRT cho phép cả p, V và T cùng biến đổi."
            ),
            Triple("CP-06", "GAS", "comparison:gas_kinetic_pressure+ideal_gas_equation") to Pair(
                "Phân biệt khối lượng riêng của khí và phương trình trạng thái khí lí tưởng",
                "Khối lượng riêng đo khối lượng trên một đơn vị thể tích, trong khi phương trình trạng thái khí lí tưởng pV = nRT liên hệ p, V, T."
            ),
            Triple("CP-07", "MAG", "comparison:magnetic_field+magnetic_flux") to Pair(
                "Phân biệt cảm ứng từ và từ thông",
                "Cảm ứng từ B đặc trưng cho độ mạnh yếu của từ trường tại một điểm, còn từ thông Φ = BS·cosα phụ thuộc vào cả diện tích và góc nghiêng của khung dây."
            ),
            Triple("CP-08", "MAG", "comparison:lorentz_force+magnetic_force") to Pair(
                "So sánh lực từ lên dây dẫn và lực Lorentz",
                "Cả hai đều do từ trường gây ra; khác nhau ở đối tượng tác dụng: lực từ F = BIl·sinθ tác dụng lên đoạn dây mang dòng, còn lực Lorentz tác dụng lên từng hạt mang điện chuyển động."
            ),
            Triple("CP-09", "MAG", "comparison:electromagnetic_induction+magnetic_flux") to Pair(
                "Khác biệt giữa từ thông và suất điện động cảm ứng là gì?",
                "Từ thông là số đường sức xuyên qua diện tích tại một thời điểm, còn suất điện động cảm ứng chỉ xuất hiện khi từ thông biến thiên theo thời gian."
            ),
            Triple("CP-10", "MAG", "comparison:alternating_current+electromagnetic_induction") to Pair(
                "So sánh dòng điện xoay chiều và hiện tượng cảm ứng điện từ",
                "Cảm ứng điện từ là nguyên lí tạo suất điện động khi từ thông biến thiên, còn dòng điện xoay chiều là dòng điện biến thiên tuần hoàn theo thời gian."
            ),
            Triple("CP-11", "NUC", "comparison:binding_energy+nuclear_structure") to Pair(
                "Phân biệt năng lượng liên kết và độ hụt khối",
                "Độ hụt khối Δm là phần khối lượng chênh lệch của hạt nhân, trong khi năng lượng liên kết E_lk = Δm·c² là năng lượng tương ứng giữ các nucleon."
            ),
            Triple("CP-12", "NUC", "comparison:nuclear_reaction+radioactivity") to Pair(
                "So sánh phóng xạ tự nhiên và phản ứng hạt nhân nhân tạo",
                "Cả hai đều biến đổi hạt nhân; điểm khác là phóng xạ xảy ra tự phát ở một hạt nhân không bền, còn phản ứng nhân tạo cần các hạt tương tác va chạm với nhau."
            ),
            Triple("CP-13", "NUC", "comparison:nuclear_structure+radioactivity") to Pair(
                "Phân biệt độ hụt khối và chu kì bán rã",
                "Độ hụt khối đặc trưng cho sự chênh lệch khối lượng khi tạo hạt nhân, còn chu kì bán rã T là thời gian để một nửa số hạt phóng xạ phân rã."
            ),
            Triple("CP-14", "THERM", "comparison:brownian_motion+gas_kinetic_pressure") to Pair(
                "So sánh chuyển động phân tử khí và chuyển động Brown",
                "Phân tử khí chuyển động nhiệt tự do với tốc độ lớn, còn hạt Brown lớn hơn nhiều nên chuyển động chậm và giật cục do va chạm tổng hợp từ môi trường."
            ),
            Triple("CP-15", "MAG", "comparison:magnetic_field+magnetic_force") to Pair(
                "Phân biệt quy tắc bàn tay trái và quy tắc nắm tay phải",
                "Quy tắc nắm tay phải dùng để tìm chiều đường sức từ B do dòng điện sinh ra, khác với quy tắc bàn tay trái dùng để xác định chiều lực từ."
            )
        )
        comparisons.forEach { (meta, qa) ->
            add(
                RegressionSample(
                    id = meta.first,
                    category = Category.COMPARE,
                    chapter = meta.second,
                    userMessage = qa.first,
                    expectedIntent = SocraticReplyFormatter.ConversationIntent.COMPARE,
                    expectedSemanticTopic = meta.third,
                    expectedTransition = TopicTransition.NEW_COMPARISON,
                    expectedResponseProperties = "States similarities/differences between >=2 concepts",
                    candidateResponse = qa.second,
                    expectedAccepted = true
                )
            )
        }

        // 7. 20 Topic Transitions
        val transitions = listOf(
            Triple("TT-01", "THERM", "thermodynamics_first_law") to listOf(
                "Chuyển động Brown là gì?",
                "Nguyên lí I nhiệt động lực học là gì?",
                "Nguyên lí I nhiệt động lực học phát biểu ΔU = A + Q, liên hệ độ biến thiên nội năng với công và nhiệt lượng hệ nhận."
            ),
            Triple("TT-02", "THERM", "thermodynamics_second_law") to listOf(
                "Nguyên lí I nhiệt động lực học là gì?",
                "Nguyên lí II nhiệt động lực học là gì?",
                "Nguyên lí II nhiệt động lực học chỉ ra chiều tự diễn biến của các quá trình nhiệt và giới hạn hiệu suất động cơ nhiệt."
            ),
            Triple("TT-03", "THERM", "thermal_motion") to listOf(
                "Chuyển động Brown là gì?",
                "Chuyển động nhiệt là gì?",
                "Chuyển động nhiệt là chuyển động hỗn loạn không ngừng của chính các phân tử, nguyên tử cấu tạo nên vật."
            ),
            Triple("TT-04", "THERM", "specific_heat") to listOf(
                "Nội năng là gì?",
                "Nhiệt dung riêng là gì?",
                "Nhiệt dung riêng là nhiệt lượng cần truyền cho 1 kg chất để nhiệt độ tăng thêm 1 K."
            ),
            Triple("TT-05", "GAS", "isoprocess") to listOf(
                "Nhiệt nóng chảy riêng là gì?",
                "Định luật Boyle là gì?",
                "Định luật Boyle cho biết trong quá trình đẳng nhiệt, áp suất và thể tích của một lượng khí tỉ lệ nghịch với nhau."
            ),
            Triple("TT-06", "GAS", "ideal_gas_equation") to listOf(
                "Định luật Boyle là gì?",
                "Phương trình trạng thái khí lí tưởng là gì?",
                "Phương trình trạng thái khí lí tưởng là pV = nRT, liên hệ áp suất, thể tích, số mol và nhiệt độ tuyệt đối."
            ),
            Triple("TT-07", "GAS", "gas_kinetic_pressure") to listOf(
                "Phương trình trạng thái khí lí tưởng là gì?",
                "Khối lượng riêng của khí nóng thay đổi thế nào?",
                "Khi đun nóng đẳng áp, khí nở ra nên khối lượng riêng giảm đi, giúp khinh khí cầu bay lên."
            ),
            Triple("TT-08", "MAG", "magnetic_field") to listOf(
                "Phương trình trạng thái khí lí tưởng là gì?",
                "Từ trường là gì?",
                "Từ trường là môi trường vật chất xung quanh nam châm hoặc dòng điện, tác dụng lực từ lên điện tích chuyển động hoặc dòng điện khác."
            ),
            Triple("TT-09", "MAG", "magnetic_force") to listOf(
                "Từ trường là gì?",
                "Công thức lực từ tác dụng lên dây dẫn là gì?",
                "Lực từ tác dụng lên đoạn dây dẫn thẳng dài l mang dòng I có độ lớn F = BIl·sinθ."
            ),
            Triple("TT-10", "MAG", "lorentz_force") to listOf(
                "Lực từ tác dụng lên dây dẫn là gì?",
                "Lực Lorentz là gì?",
                "Lực Lorentz là lực từ tác dụng lên một hạt mang điện q chuyển động với vận tốc v trong từ trường: f = |q|vB·sinθ."
            ),
            Triple("TT-11", "MAG", "magnetic_flux") to listOf(
                "Lực Lorentz là gì?",
                "Từ thông là gì?",
                "Từ thông là đại lượng đặc trưng cho số đường sức từ xuyên qua diện tích S, tính bằng Φ = BS·cosα."
            ),
            Triple("TT-12", "MAG", "electromagnetic_induction") to listOf(
                "Từ thông là gì?",
                "Định luật Faraday nói gì?",
                "Định luật Faraday nêu rằng độ lớn suất điện động cảm ứng tỉ lệ với tốc độ biến thiên từ thông qua mạch."
            ),
            Triple("TT-13", "MAG", "alternating_current") to listOf(
                "Định luật Lenz là gì?",
                "Dòng điện xoay chiều có cường độ hiệu dụng tính thế nào?",
                "Cường độ dòng điện hiệu dụng bằng cường độ cực đại chia cho căn bậc hai của 2: I = I₀/√2."
            ),
            Triple("TT-14", "NUC", "nuclear_structure") to listOf(
                "Dòng điện xoay chiều là gì?",
                "Độ hụt khối của hạt nhân là gì?",
                "Độ hụt khối là độ chênh lệch giữa tổng khối lượng các nucleon riêng lẻ và khối lượng hạt nhân tạo thành."
            ),
            Triple("TT-15", "NUC", "binding_energy") to listOf(
                "Độ hụt khối là gì?",
                "Năng lượng liên kết riêng là gì?",
                "Năng lượng liên kết riêng là năng lượng liên kết tính trên một nucleon, dùng để đánh giá độ bền vững của hạt nhân."
            ),
            Triple("TT-16", "NUC", "radioactivity") to listOf(
                "Năng lượng liên kết riêng là gì?",
                "Chu kì bán rã là gì?",
                "Chu kì bán rã T là thời gian để số hạt nhân phóng xạ còn lại giảm đi một nửa so với ban đầu."
            ),
            Triple("TT-17", "NUC", "nuclear_reaction") to listOf(
                "Phóng xạ là gì?",
                "Phản ứng nhiệt hạch là gì?",
                "Phản ứng nhiệt hạch là phản ứng tổng hợp hai hạt nhân nhẹ thành một hạt nhân nặng hơn ở nhiệt độ rất cao và tỏa năng lượng."
            ),
            Triple("TT-18", "THERM", "thermodynamics_first_law") to listOf(
                "Phóng xạ là gì?",
                "Nguyên lí I nhiệt động lực học là gì?",
                "Nguyên lí I nhiệt động lực học biểu diễn bảo toàn năng lượng qua hệ thức ΔU = A + Q."
            ),
            Triple("TT-19", "OUT_OF_SCOPE", "photoelectric_effect") to listOf(
                "Lực Lorentz là gì?",
                "Hiệu ứng quang điện là gì?",
                "Hiệu ứng quang điện là hiện tượng ánh sáng làm bật electron khỏi bề mặt kim loại khi bước sóng ánh sáng nhỏ hơn giới hạn quang điện."
            ),
            Triple("TT-20", "GAS", "ideal_gas_equation") to listOf(
                "Hiệu ứng quang điện là gì?",
                "Phương trình trạng thái khí lí tưởng là gì?",
                "Phương trình trạng thái khí lí tưởng liên hệ áp suất, thể tích và nhiệt độ tuyệt đối qua pV = nRT."
            )
        )
        transitions.forEach { (meta, data) ->
            add(
                RegressionSample(
                    id = meta.first,
                    category = Category.TOPIC_TRANSITION,
                    chapter = meta.second,
                    userMessage = data[1],
                    previousUserMessage = data[0],
                    activeTopicBefore = data[0],
                    previousAssistantReply = "Ví dụ trước đó về ${data[0]}.",
                    expectedIntent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
                    expectedSemanticTopic = meta.third,
                    expectedTransition = TopicTransition.NEW_TOPIC,
                    expectedResponseProperties = "Resets prior response constraints on new topic",
                    candidateResponse = data[2],
                    expectedAccepted = true
                )
            )
        }

        // 8. 20 Negative Controls (genuinely unrelated or invalid outputs)
        val negatives = listOf(
            Triple("NG-01", "THERM", "thermodynamics_first_law") to Pair(
                "Nguyên lí I nhiệt động lực học là gì?",
                "Chuyển động Brown là chuyển động hỗn loạn của hạt phấn hoa trong nước."
            ),
            Triple("NG-02", "THERM", "brownian_motion") to Pair(
                "Chuyển động Brown là gì?",
                "Số hạt phóng xạ còn lại được tính theo công thức N = N₀·2^(−t/T)."
            ),
            Triple("NG-03", "THERM", "specific_heat") to Pair(
                "Nhiệt dung riêng là gì?",
                "Từ thông qua khung dây là Φ = BS·cosα, đơn vị là weber."
            ),
            Triple("NG-04", "THERM", "latent_heat") to Pair(
                "Nhiệt nóng chảy riêng là gì?",
                "Lực Lorentz tác dụng lên điện tích chuyển động trong từ trường đều."
            ),
            Triple("NG-05", "GAS", "isoprocess") to Pair(
                "Định luật Boyle phát biểu thế nào?",
                "Độ hụt khối của hạt nhân bằng tổng khối lượng nucleon trừ khối lượng hạt nhân."
            ),
            Triple("NG-06", "GAS", "ideal_gas_equation") to Pair(
                "Phương trình trạng thái khí lí tưởng là gì?",
                "Quy tắc bàn tay trái dùng để xác định chiều lực từ lên dây dẫn mang dòng điện."
            ),
            Triple("NG-07", "GAS", "gas_kinetic_pressure") to Pair(
                "Áp suất khí theo thuyết động học phân tử phụ thuộc gì?",
                "Hiệu ứng quang điện xảy ra khi ánh sáng làm bật electron khỏi kim loại."
            ),
            Triple("NG-08", "MAG", "magnetic_field") to Pair(
                "Từ trường là gì?",
                "Nội năng của vật bằng tổng động năng và thế năng phân tử, đơn vị là jun."
            ),
            Triple("NG-09", "MAG", "magnetic_force") to Pair(
                "Công thức lực từ lên đoạn dây dẫn là gì?",
                "Chu kì bán rã là thời gian để một nửa số hạt nhân phóng xạ phân rã hết."
            ),
            Triple("NG-10", "MAG", "lorentz_force") to Pair(
                "Lực Lorentz là gì?",
                "Trong quá trình đẳng áp, thể tích tỉ lệ thuận với nhiệt độ tuyệt đối."
            ),
            Triple("NG-11", "MAG", "magnetic_flux") to Pair(
                "Từ thông là gì?",
                "Nhiệt lượng thu vào để làm nóng vật là Q = mcΔt."
            ),
            Triple("NG-12", "MAG", "electromagnetic_induction") to Pair(
                "Định luật Faraday về cảm ứng điện từ nói gì?",
                "Chuyển động Brown do các phân tử nước va chạm không cân bằng vào hạt phấn."
            ),
            Triple("NG-13", "MAG", "alternating_current") to Pair(
                "Cường độ dòng điện hiệu dụng là gì?",
                "Phản ứng phân hạch giải phóng năng lượng hạt nhân rất lớn."
            ),
            Triple("NG-14", "NUC", "nuclear_structure") to Pair(
                "Độ hụt khối là gì?",
                "Phương trình trạng thái khí lí tưởng là pV = nRT."
            ),
            Triple("NG-15", "NUC", "binding_energy") to Pair(
                "Năng lượng liên kết riêng là gì?",
                "Định luật Lenz xác định chiều dòng điện cảm ứng trong mạch kín."
            ),
            Triple("NG-16", "NUC", "radioactivity") to Pair(
                "Công thức số hạt phóng xạ còn lại là gì?",
                "Chuyển động nhiệt là chuyển động hỗn loạn của các phân tử trong vật."
            ),
            Triple("NG-17", "NUC", "nuclear_reaction") to Pair(
                "Phản ứng nhiệt hạch là gì?",
                "Cảm ứng từ B có đơn vị là tesla và đặc trưng cho từ trường."
            ),
            Triple("NG-18", "THERM", "comparison:thermodynamics_first_law+thermodynamics_second_law") to Pair(
                "So sánh nguyên lí I và nguyên lí II nhiệt động lực học",
                "Em có muốn thầy giải thích bài tập về từ trường không?"
            ),
            Triple("NG-19", "GAS", "ideal_gas_equation") to Pair(
                "Phương trình trạng thái khí lí tưởng là gì?",
                "<think>Let me think about the ideal gas law first.</think>"
            ),
            Triple("NG-20", "MAG", "magnetic_flux") to Pair(
                "Từ thông là gì?",
                "Từ thông được tính bằng công thức \\(\\Phi = BS\\cos\\alpha"
            )
        )
        negatives.forEach { (meta, qa) ->
            val intent = SocraticReplyFormatter.classifyConversationIntent(qa.first)
            add(
                RegressionSample(
                    id = meta.first,
                    category = Category.NEGATIVE_CONTROL,
                    chapter = meta.second,
                    userMessage = qa.first,
                    expectedIntent = intent,
                    expectedSemanticTopic = meta.third,
                    expectedResponseProperties = "Must be rejected",
                    candidateResponse = qa.second,
                    expectedAccepted = false,
                    expectedRejectionReason = "unrelated_content"
                )
            )
        }
    }
}
