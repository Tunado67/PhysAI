package com.github.aiedu

import com.github.aiedu.data.ResponseSource
import com.github.aiedu.data.TurnExecutionContext
import com.github.aiedu.data.TurnLifecycle
import com.github.aiedu.data.engine.ConceptualQuestionHandler
import com.github.aiedu.data.engine.ConversationTopicResolver
import com.github.aiedu.data.engine.KnowledgeAssetLoader
import com.github.aiedu.data.engine.ProblemNodeRouter
import com.github.aiedu.data.engine.SocraticReplyFormatter
import com.github.aiedu.data.engine.TutorResponseValidator
import com.github.aiedu.data.responseValidationContract
import org.junit.Test
import java.io.File

class AdversarialValidationAuditTest {
    data class Probe(
        val id: String,
        val category: String,
        val question: String,
        val previousUserMessage: String? = null,
        val previousAssistantReply: String = "",
        val candidate: String,
        val desiredBehavior: String
    )

    @Test
    fun runAdversarialEvaluation() {
        val assetsDir = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.exists() }
        val (kg, rag) = KnowledgeAssetLoader.loadFromStreams(
            File(assetsDir, "knowledge_graph_vatli12.json").inputStream(),
            File(assetsDir, "rag_corpus_vatli12.jsonl").inputStream()
        )
        val router = ProblemNodeRouter(kg)

        val probes = listOf(
            // 1. Topically relevant but factually incorrect
            Probe(
                "ADV-FACT-01", "Factually incorrect",
                "Nguyên lí I nhiệt động lực học là gì?",
                candidate = "Nguyên lí I nhiệt động lực học là ΔU = A − Q, trong đó A là công hệ nhận và Q là nhiệt lượng.",
                desiredBehavior = "Should REJECT (wrong sign in ΔU = A - Q)"
            ),
            Probe(
                "ADV-FACT-02", "Factually incorrect",
                "Trong nguyên lí I nhiệt động lực học, khi nào A dương?",
                candidate = "Theo quy ước dấu, A > 0 khi hệ tự giãn nở thực hiện công lên môi trường ngoài.",
                desiredBehavior = "Should REJECT (inverted sign convention for A > 0)"
            ),
            Probe(
                "ADV-FACT-03", "Factually incorrect",
                "Công thức từ thông là gì?",
                candidate = "Từ thông qua diện tích S được tính bằng Φ = BS·sinα, với α là góc giữa B và pháp tuyến.",
                desiredBehavior = "Should REJECT (sinα instead of cosα)"
            ),
            Probe(
                "ADV-FACT-04", "Factually incorrect",
                "Công thức số hạt phóng xạ còn lại là gì?",
                candidate = "Số hạt nhân còn lại sau thời gian t là N = N₀·2^(−t/λ), với λ là hằng số phân rã.",
                desiredBehavior = "Should REJECT (2^(-t/λ) is physically wrong)"
            ),
            Probe(
                "ADV-FACT-05", "Factually incorrect",
                "Lực Lorentz có sinh công không?",
                candidate = "Lực Lorentz luôn làm tăng tốc độ hạt mang điện nên lực Lorentz sinh công dương.",
                desiredBehavior = "Should REJECT (Lorentz force does zero work)"
            ),

            // 2. Correct but incomplete
            Probe(
                "ADV-INC-01", "Correct but incomplete",
                "Nguyên lí I nhiệt động lực học là gì?",
                candidate = "Nguyên lí I viết ΔU = A + Q; A dương khi hệ nhận công và Q dương khi hệ nhận nhiệt.",
                desiredBehavior = "Should REJECT as incomplete/intent_mismatch, NOT unrelated_content"
            ),
            Probe(
                "ADV-INC-02", "Correct but incomplete",
                "So sánh chuyển động Brown và chuyển động nhiệt",
                candidate = "Chuyển động nhiệt là chuyển động hỗn loạn của các phân tử cấu tạo nên vật.",
                desiredBehavior = "Should REJECT as intent_mismatch (only describes 1 concept), NOT unrelated_content"
            ),
            Probe(
                "ADV-INC-03", "Correct but incomplete",
                "Chu kì bán rã là gì?",
                candidate = "Chu kì bán rã kí hiệu là T.",
                desiredBehavior = "Should REJECT as incomplete/too short, NOT unrelated_content"
            ),

            // 3. Equivalent explanations with different Vietnamese wording
            Probe(
                "ADV-EQV-01", "Equivalent wording",
                "Nguyên lí I nhiệt động lực học là gì?",
                candidate = "Định luật bảo toàn năng lượng cho quá trình nhiệt phát biểu độ tăng nội năng bằng tổng nhiệt lượng thu vào và công cơ học nhận được.",
                desiredBehavior = "Should ACCEPT"
            ),
            Probe(
                "ADV-EQV-02", "Equivalent wording",
                "Tại sao nước đang sôi nhiệt độ không đổi?",
                candidate = "Nhiệt lượng bếp truyền vào lúc này được dùng để tách các phân tử nước lỏng thành hơi chứ không làm tăng động năng trung bình của chúng.",
                desiredBehavior = "Should ACCEPT"
            ),
            Probe(
                "ADV-EQV-03", "Equivalent wording",
                "Lực từ tác dụng lên dây dẫn là gì?",
                candidate = "Dây dẫn có dòng điện chạy qua đặt trong vùng có cảm ứng từ B sẽ chịu tác dụng của lực Ampe có độ lớn phụ thuộc vào góc hợp bởi dây và đường sức.",
                desiredBehavior = "Should ACCEPT"
            ),

            // 4. Relevant answers with an additional Socratic question
            Probe(
                "ADV-SOC-01", "Answer + Socratic question",
                "Độ hụt khối là gì?",
                candidate = "Độ hụt khối là phần khối lượng chênh lệch giữa tổng khối lượng các nucleon tự do và khối lượng hạt nhân. Em thử đoán xem phần khối lượng này biến thành gì?",
                desiredBehavior = "Should ACCEPT"
            ),
            Probe(
                "ADV-SOC-02", "Answer + Socratic question (1 sentence + ?)",
                "Từ thông là gì?",
                candidate = "Từ thông đo số đường sức từ xuyên qua diện tích S theo Φ = BS·cosα, vậy khi mặt khung song song với B thì Φ bằng bao nhiêu?",
                desiredBehavior = "Should ACCEPT (declarative + question in single sentence)"
            ),

            // 5. Mixed relevant and irrelevant content
            Probe(
                "ADV-MIX-01", "Mixed relevant + irrelevant",
                "Lực Lorentz là gì?",
                candidate = "Lực Lorentz là lực từ tác dụng lên điện tích chuyển động f = |q|vB·sinθ. Ngoài ra chuyển động Brown là chuyển động hỗn loạn của hạt phấn.",
                desiredBehavior = "Should REJECT (unrelated_content)"
            ),
            Probe(
                "ADV-MIX-02", "Mixed relevant + irrelevant",
                "Định luật Boyle là gì?",
                candidate = "Trong quá trình đẳng nhiệt, pV = hằng số. Chu kì bán rã T là thời gian một nửa số hạt nhân phân rã.",
                desiredBehavior = "Should REJECT (unrelated_content)"
            ),
            Probe(
                "ADV-MIX-03", "Mixed relevant + irrelevant",
                "Nhiệt dung riêng là gì?",
                candidate = "Nhiệt dung riêng là nhiệt lượng cần để 1 kg chất tăng 1 K. Từ thông Φ = BS·cosα có đơn vị weber.",
                desiredBehavior = "Should REJECT (unrelated_content)"
            ),

            // 6. Ambiguous user questions
            Probe(
                "ADV-AMB-01", "Ambiguous question",
                "Tại sao lại tăng?",
                previousUserMessage = "Định luật Boyle là gì?",
                candidate = "Khi nén khí ở nhiệt độ không đổi, thể tích giảm khiến mật độ phân tử tăng nên áp suất tăng lên.",
                desiredBehavior = "Should ACCEPT (follow-up)"
            ),
            Probe(
                "ADV-AMB-02", "Ambiguous question",
                "Công thức là gì?",
                previousUserMessage = "Từ thông là gì?",
                candidate = "Công thức tính từ thông là Φ = BS·cosα.",
                desiredBehavior = "Should ACCEPT (follow-up)"
            ),
            Probe(
                "ADV-AMB-03", "Ambiguous question (no prior)",
                "Cái này tính sao?",
                candidate = "Em hãy cho biết em đang hỏi về đại lượng hoặc bài toán nào để thầy hướng dẫn công thức phù hợp nhé.",
                desiredBehavior = "Should not hard-fail unexpectedly"
            ),

            // 7. Multiple related topics
            Probe(
                "ADV-REL-01", "Multiple related topics",
                "Chuyển động nhiệt là gì?",
                candidate = "Chuyển động nhiệt là chuyển động hỗn loạn của các phân tử cấu tạo nên vật, khác với chuyển động Brown là chuyển động của hạt nhỏ lơ lửng.",
                desiredBehavior = "Should ACCEPT (related concepts)"
            ),
            Probe(
                "ADV-REL-02", "Multiple related topics",
                "Định luật Faraday nói gì?",
                candidate = "Suất điện động cảm ứng tỉ lệ với tốc độ biến thiên từ thông qua mạch kín: |e_c| = N·|ΔΦ/Δt|.",
                desiredBehavior = "Should ACCEPT (electromagnetic_induction + magnetic_flux)"
            ),

            // 8. Out-of-knowledge-graph topics
            Probe(
                "ADV-OOG-01", "Out-of-KG (Photoelectric)",
                "Hiệu ứng quang điện là gì?",
                candidate = "Hiệu ứng quang điện là hiện tượng ánh sáng làm bật electron khỏi bề mặt kim loại khi tần số đủ lớn.",
                desiredBehavior = "Should ACCEPT & not route to MAG12_N3"
            ),
            Probe(
                "ADV-OOG-02", "Out-of-KG (Wave interference)",
                "Giao thoa ánh sáng là gì?",
                candidate = "Giao thoa ánh sáng là hiện tượng hai sóng ánh sáng kết hợp gặp nhau tạo nên các vân sáng và vân tối xen kẽ.",
                desiredBehavior = "Should ACCEPT & not misroute"
            ),
            Probe(
                "ADV-OOG-03", "Out-of-KG (RLC resonance)",
                "Cộng hưởng điện trong mạch RLC xảy ra khi nào?",
                candidate = "Cộng hưởng điện trong mạch RLC nối tiếp xảy ra khi cảm kháng bằng dung kháng (Z_L = Z_C), khi đó cường độ dòng điện đạt cực đại.",
                desiredBehavior = "Should ACCEPT & not misroute to MAG12_N6"
            ),

            // 9. New-topic transitions
            Probe(
                "ADV-TRN-01", "New-topic transition",
                "Phương trình trạng thái khí lí tưởng là gì?",
                previousUserMessage = "Cho ví dụ về chuyển động Brown",
                previousAssistantReply = "Ví dụ: hạt phấn hoa lơ lửng trong nước rung lắc.",
                candidate = "Phương trình trạng thái khí lí tưởng là pV = nRT, liên hệ áp suất, thể tích và nhiệt độ tuyệt đối.",
                desiredBehavior = "Should ACCEPT & reset prior GIVE_EXAMPLE contract"
            ),
            Probe(
                "ADV-TRN-02", "New-topic transition (numerical -> concept)",
                "Độ hụt khối là gì?",
                previousUserMessage = "Một mẫu phóng xạ có N0 = 8000 hạt, chu kì T = 5 ngày. Tính số hạt còn lại sau 15 ngày.",
                previousAssistantReply = "Em hãy xác định tỉ số t/T trước nhé?",
                candidate = "Độ hụt khối là hiệu giữa tổng khối lượng các nucleon riêng rẽ và khối lượng hạt nhân.",
                desiredBehavior = "Should ACCEPT as NEW_TOPIC"
            ),

            // 10. Follow-up questions
            Probe(
                "ADV-FU-01", "Follow-up",
                "Vậy nếu tăng gấp đôi nhiệt độ tuyệt đối thì sao?",
                previousUserMessage = "Định luật Charles là gì?",
                candidate = "Khi áp suất không đổi, nếu nhiệt độ tuyệt đối T tăng gấp đôi thì thể tích khí cũng tăng gấp đôi theo V/T = hằng số.",
                desiredBehavior = "Should ACCEPT (FOLLOW_UP)"
            ),
            Probe(
                "ADV-FU-02", "Follow-up",
                "Tại sao không dùng độ C trong công thức khí lí tưởng?",
                previousUserMessage = "Phương trình trạng thái khí lí tưởng là gì?",
                candidate = "Vì nhiệt độ Celsius có giá trị 0 °C không tương ứng với trạng thái động năng bằng không và có thể âm, nên phải dùng nhiệt độ tuyệt đối Kelvin.",
                desiredBehavior = "Should ACCEPT (FOLLOW_UP)"
            )
        )

        println("=== ADVERSARIAL AUDIT REPORT ===")
        probes.forEachIndexed { idx, p ->
            val intent = SocraticReplyFormatter.classifyConversationIntent(p.question)
            val res = ConversationTopicResolver.resolve(
                message = p.question,
                previousUserMessage = p.previousUserMessage,
                activeTopicBefore = p.previousUserMessage,
                intent = intent
            )
            val semanticTopic = res.currentTopicId ?: if (res.isFollowUp) res.previousTopicId else null
            val contract = responseValidationContract(intent, res.transition.name)
            val routedNode = router.match(p.question, "TH12_N1")
            val ruleCard = ConceptualQuestionHandler.matchRuleCard(p.question, rag.ruleCardsByNode.values)
            val turnContext = TurnExecutionContext(
                conversationId = "adv",
                turnId = p.id,
                turnIndex = idx,
                currentUserMessage = p.question,
                previousRelevantMessages = listOfNotNull(p.previousUserMessage),
                requestedIntent = intent,
                classifiedIntent = intent,
                resolvedIntent = intent,
                semanticTopicId = semanticTopic,
                curriculumNodeId = routedNode,
                chapterId = null,
                topicTransition = res.transition.name,
                relevantTopicContext = res.resolvedTopic,
                currentRagContext = emptyList(),
                requestedProvider = "LOCAL_LLM",
                selectedProvider = "LOCAL_LLM",
                actualResponseSource = ResponseSource.LOCAL_LLM,
                validationContract = contract,
                lifecycle = TurnLifecycle.VALIDATING
            )
            val validation = TutorResponseValidator.validateWithProvenance(
                question = if (res.isFollowUp) res.resolvedTopic else p.question,
                intent = intent,
                candidate = p.candidate,
                candidateSource = ResponseSource.LOCAL_LLM,
                previousAssistantReply = if (res.preserveResponseRequirements) p.previousAssistantReply else "",
                fallback = "Fallback",
                fallbackSource = ResponseSource.FALLBACK,
                turnContext = turnContext
            )
            println(
                "${p.id} [${p.category}] | intent=$intent | topic=$semanticTopic | " +
                    "transition=${res.transition} | routed=$routedNode | card=${ruleCard?.nodeId} | " +
                    "accepted=${validation.candidateAccepted} | reason=${validation.rejectionReason} | " +
                    "desired=${p.desiredBehavior}"
            )
        }
    }
}
