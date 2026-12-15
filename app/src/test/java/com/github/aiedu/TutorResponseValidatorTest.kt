package com.github.aiedu

import com.github.aiedu.data.engine.ConceptualQuestionHandler
import com.github.aiedu.data.engine.SocraticReplyFormatter
import com.github.aiedu.data.engine.TutorResponseValidator
import com.github.aiedu.data.engine.IntentCompatibilityPolicy
import com.github.aiedu.data.engine.IntentCompatibility
import com.github.aiedu.data.engine.InferenceMode
import com.github.aiedu.data.engine.LocalFirstInferencePolicy
import com.github.aiedu.data.engine.ProviderHealthMonitor
import com.github.aiedu.data.ResponseSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TutorResponseValidatorTest {
    @Test
    fun explicitComparisonRequiresMeaningfulDifferences() {
        val question = "So sánh nguyên lí I và nguyên lí II nhiệt động lực học."
        val fallback = "Nguyên lí I bảo toàn năng lượng qua ΔU = A + Q, còn nguyên lí II giới hạn chiều và hiệu suất biến đổi nhiệt thành công."
        val valid = "Nguyên lí I thể hiện bảo toàn năng lượng qua ΔU = A + Q; điểm khác là nguyên lí II xác định chiều tự diễn biến và giới hạn chuyển hóa nhiệt thành công."
        val contrast =
            "Chuyển động nhiệt mô tả chuyển động hỗn loạn của các phân tử, trong khi chuyển động Brown là " +
                "chuyển động hỗn loạn của hạt phấn hoa lơ lửng do các phân tử nước va chạm không cân bằng."
        val rejected = "Hai nguyên lí đều thuộc nhiệt động lực học."

        val accepted = TutorResponseValidator.validateWithProvenance(
            question = question,
            intent = SocraticReplyFormatter.ConversationIntent.COMPARE,
            candidate = valid,
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = fallback,
            fallbackSource = ResponseSource.FALLBACK
        )
        val acceptedContrast = TutorResponseValidator.validateWithProvenance(
            question = "Sự khác biệt giữa chuyển động Brown và chuyển động nhiệt là gì?",
            intent = SocraticReplyFormatter.ConversationIntent.COMPARE,
            candidate = contrast,
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = contrast,
            fallbackSource = ResponseSource.FALLBACK
        )
        val incompatible = TutorResponseValidator.validateWithProvenance(
            question = question,
            intent = SocraticReplyFormatter.ConversationIntent.COMPARE,
            candidate = rejected,
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = fallback,
            fallbackSource = ResponseSource.FALLBACK
        )

        assertTrue(accepted.candidateAccepted)
        assertTrue(acceptedContrast.candidateAccepted)
        assertFalse(incompatible.candidateAccepted)
        assertEquals("intent_mismatch", incompatible.rejectionReason)
    }
    @Test
    fun intentPolicyAcceptsCompatibleStyleAndRejectsQuestionOnlyReply() {
        val compatible = IntentCompatibilityPolicy.classify(
            SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE,
            "Nguyên lí I nhiệt động lực học",
            "Nghĩa là nội năng phụ thuộc vào công và nhiệt lượng mà hệ trao đổi."
        )
        val incompatible = IntentCompatibilityPolicy.classify(
            SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE,
            "Chuyển động Brown",
            "Em hãy cho biết hôm nay có bao nhiêu bài tập?"
        )
        assertTrue(
            compatible.compatibility == IntentCompatibility.COMPATIBLE ||
                compatible.compatibility == IntentCompatibility.COMPATIBLE_STYLE
        )
        assertEquals(IntentCompatibility.INCOMPATIBLE, incompatible.compatibility)
    }

    @Test
    fun localFirstPolicyPreservesConceptualIntentPrecedence() {
        assertEquals(
            InferenceMode.LOCAL,
            LocalFirstInferencePolicy.precedence(
                InferenceMode.API,
                SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
                isConceptualQuestion = true
            )
        )
        assertEquals(
            InferenceMode.API,
            LocalFirstInferencePolicy.precedence(
                InferenceMode.API,
                SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
                isConceptualQuestion = false
            )
        )
    }

    @Test
    fun providerHealthOpensAndRecoversAfterSuccess() {
        ProviderHealthMonitor.resetForTests()
        repeat(3) { ProviderHealthMonitor.recordApiFailure() }
        assertFalse(ProviderHealthMonitor.canTryApi())
        ProviderHealthMonitor.recordApiSuccess()
        assertTrue(ProviderHealthMonitor.canTryApi())
    }
    @Test
    fun provenanceFollowsAcceptedCandidateAndExplicitFallbackSelection() {
        val fallback = "Hợp lực tác dụng lên vật làm vật có gia tốc."
        val accepted = TutorResponseValidator.validateFinalResponseWithProvenance(
            question = "Định luật II Newton",
            candidate = "Theo định luật II Newton, hợp lực bằng khối lượng nhân gia tốc.",
            candidateSource = ResponseSource.LOCAL_LLM,
            fallback = fallback,
            fallbackSource = ResponseSource.FALLBACK
        )
        val rejected = TutorResponseValidator.validateFinalResponseWithProvenance(
            question = "Định luật II Newton",
            candidate = "Chuyển động Brown do phân tử nước va chạm không cân bằng.",
            candidateSource = ResponseSource.LOCAL_LLM,
            fallback = fallback,
            fallbackSource = ResponseSource.FALLBACK
        )

        assertEquals(ResponseSource.LOCAL_LLM, accepted.source)
        assertTrue(accepted.candidateAccepted)
        assertFalse(accepted.fallbackActivated)
        assertEquals(ResponseSource.FALLBACK, rejected.source)
        assertFalse(rejected.candidateAccepted)
        assertTrue(rejected.fallbackActivated)
        assertEquals(fallback, rejected.text)
    }

    @Test
    fun finalGateRejectsMalformedMathAndUnrelatedConceptsOnProblemTurns() {
        val fallback = "Bước tiếp theo, hãy xác định dấu của công mà khí nhận."
        val malformedMath = "Thay số vào \\(\\frac{Q}{m rồi tính."
        val unrelated = "Trong bài này, chuyển động Brown làm các hạt lơ lửng đổi hướng."

        assertEquals(
            fallback,
            TutorResponseValidator.validateFinalResponse(
                question = "Khối khí nhận công 120 J.",
                candidate = malformedMath,
                fallback = fallback
            )
        )
        assertEquals(
            fallback,
            TutorResponseValidator.validateFinalResponse(
                question = "Khối khí nhận công 120 J.",
                candidate = unrelated,
                fallback = fallback
            )
        )
    }

    @Test
    fun explainMoreMustAddInformationBeyondThePreviousAnswer() {
        val previous = "ΔU = A + Q, trong đó A là công hệ nhận và Q là nhiệt lượng hệ nhận."
        val fallback =
            "Khi A và Q trái dấu, chúng bù trừ một phần; ΔU phụ thuộc phần năng lượng nhận còn lại sau khi tính phần truyền ra."

        assertEquals(
            fallback,
            TutorResponseValidator.validate(
                question = "Nguyên lí I nhiệt động lực học",
                intent = SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE,
                candidate = previous,
                previousAssistantReply = previous,
                fallback = fallback
            )
        )
        assertTrue(
            TutorResponseValidator.validate(
                question = "Nguyên lí I nhiệt động lực học",
                intent = SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE,
                candidate = fallback,
                previousAssistantReply = previous,
                fallback = previous
            ).contains("bù trừ")
        )
    }

    @Test
    fun exampleMustBeAboutTheActiveConcept() {
        val fallback =
            "Ví dụ: hạt phấn hoa lơ lửng trong nước chuyển động giật cục vì các phân tử nước va chạm không cân bằng."
        val unrelatedExample =
            "Ví dụ: một khối khí nhận công A = +120 J và truyền nhiệt Q = −40 J."

        assertEquals(
            fallback,
            TutorResponseValidator.validate(
                question = "Chuyển động Brown là gì?",
                intent = SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE,
                candidate = unrelatedExample,
                previousAssistantReply = "",
                fallback = fallback
            )
        )
    }

    @Test
    fun whyQuestionRequiresTheBrownianCollisionMechanism() {
        val fallback =
            "Các phân tử nước va chạm không cân bằng vào hạt phấn, vì vậy hạt liên tục đổi hướng."
        val nameOnly = "Chuyển động Brown là chuyển động hỗn loạn của hạt nhỏ."

        assertEquals(
            fallback,
            TutorResponseValidator.validate(
                question = "Vì sao hạt phấn chuyển động Brown?",
                intent = SocraticReplyFormatter.ConversationIntent.WHY_QUESTION,
                candidate = nameOnly,
                previousAssistantReply = "",
                fallback = fallback
            )
        )
    }

    @Test
    fun brownianExplanatoryFollowUpsDoNotNeedToRepeatTheInitialExample() {
        val topic = "Chuyển động Brown là gì?"
        val previous =
            "Chuyển động Brown là chuyển động hỗn loạn của hạt nhỏ lơ lửng trong nước, do các phân tử nước va chạm không cân bằng. " +
                "Ví dụ: hạt phấn hoa trong nước rung lắc liên tục."
        val explainMore =
            "Ở vi mô, phân tử nước va chạm không cân bằng vào hạt phấn hoa lơ lửng trong nước, do lực tác động lệch nhau làm nó đổi hướng."
        val why =
            "Các phân tử nước va chạm không cân bằng với hạt phấn hoa nhỏ lơ lửng trong giọt nước, vì vậy hạt liên tục đổi hướng."
        val example =
            "Ví dụ: Chuyển động Brown của hạt phấn hoa nhỏ lơ lửng trong giọt nước xuất hiện do các phân tử nước va chạm không cân bằng."

        for ((intent, candidate) in listOf(
            SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE to explainMore,
            SocraticReplyFormatter.ConversationIntent.WHY_QUESTION to why,
            SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE to example
        )) {
            val result = TutorResponseValidator.validateWithProvenance(
                question = topic,
                intent = intent,
                candidate = candidate,
                candidateSource = ResponseSource.LOCAL_LLM,
                previousAssistantReply = previous,
                fallback = previous,
                fallbackSource = ResponseSource.FALLBACK
            )

            assertTrue("$intent: ${result.rejectionReason}", result.candidateAccepted)
            assertEquals(ResponseSource.LOCAL_LLM, result.source)
        }
    }

    @Test
    fun firstLawValidationAcceptsEquivalentSignWordingButRejectsMissingConventions() {
        val question = "Nguyên lí I nhiệt động lực học là gì?"
        val fallback =
            "Nguyên lí I viết ΔU = A + Q. A > 0 khi hệ nhận công, A < 0 khi hệ thực hiện công; " +
                "Q > 0 khi hệ nhận nhiệt và Q < 0 khi hệ truyền nhiệt."
        val equivalentWording =
            "Nguyên lí I viết ΔU = A + Q. A dương khi hệ nhận công, A âm khi hệ thực hiện công; " +
                "Q dương khi hệ nhận nhiệt, Q âm khi hệ truyền nhiệt ra ngoài."
        val latexWording =
            "Nguyên lí I viết $\\Delta U = A + Q$. A dương khi hệ nhận công, A âm khi hệ thực hiện công; " +
                "Q dương khi hệ nhận nhiệt, Q âm khi hệ truyền nhiệt ra ngoài."
        val incomplete = "Nguyên lí I viết ΔU = A + Q; A dương khi hệ nhận công và Q dương khi hệ nhận nhiệt."

        val accepted = TutorResponseValidator.validateWithProvenance(
            question = question,
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = equivalentWording,
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = fallback,
            fallbackSource = ResponseSource.FALLBACK
        )
        val acceptedLatex = TutorResponseValidator.validateWithProvenance(
            question = question,
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = latexWording,
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = fallback,
            fallbackSource = ResponseSource.FALLBACK
        )
        val rejected = TutorResponseValidator.validateWithProvenance(
            question = question,
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = incomplete,
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = fallback,
            fallbackSource = ResponseSource.FALLBACK
        )

        assertTrue(accepted.candidateAccepted)
        assertEquals(ResponseSource.LOCAL_LLM, accepted.source)
        assertTrue(acceptedLatex.candidateAccepted)
        assertEquals(ResponseSource.LOCAL_LLM, acceptedLatex.source)
        assertFalse(rejected.candidateAccepted)
        assertEquals("intent_mismatch", rejected.rejectionReason)
        assertEquals("NEW_QUESTION", rejected.expectedIntent)
    }

    @Test
    fun radioactiveExplainMoreCanExplainTheConceptWithoutRepeatingTheFullFormula() {
        val question = "Công thức tính số hạt phóng xạ còn lại"
        val previous =
            "Số hạt còn lại được tính bằng N = N₀·2^(−t/T). N₀ là số hạt ban đầu, còn T là chu kì bán rã."
        val candidate =
            "Chu kì bán rã cho biết thời gian để số hạt nhân chưa phân rã giảm còn một nửa; vì vậy tỉ lệ giảm tiếp theo giữ nguyên."
        val validation = TutorResponseValidator.validateWithProvenance(
            question = question,
            intent = SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE,
            candidate = candidate,
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = previous,
            fallback = previous,
            fallbackSource = ResponseSource.FALLBACK
        )

        assertTrue(validation.rejectionReason.orEmpty(), validation.candidateAccepted)
        assertEquals(ResponseSource.LOCAL_LLM, validation.source)
    }

    @Test
    fun responseAttributionFollowsTheActualCandidateSource() {
        val reply = "Định luật II Newton cho biết hợp lực bằng khối lượng nhân gia tốc."
        val api = TutorResponseValidator.validateFinalResponseWithProvenance(
            question = "Định luật II Newton",
            candidate = reply,
            candidateSource = ResponseSource.BYOK_LLM,
            fallback = "Hợp lực làm vật có gia tốc.",
            fallbackSource = ResponseSource.FALLBACK
        )
        val local = TutorResponseValidator.validateFinalResponseWithProvenance(
            question = "Định luật II Newton",
            candidate = reply,
            candidateSource = ResponseSource.LOCAL_LLM,
            fallback = "Hợp lực làm vật có gia tốc.",
            fallbackSource = ResponseSource.FALLBACK
        )

        assertEquals(ResponseSource.BYOK_LLM, api.source)
        assertEquals(ResponseSource.LOCAL_LLM, local.source)
    }

    @Test
    fun incompatibleConceptualExampleIsStillRejectedAsAnIntentMismatch() {
        val fallback =
            "Ví dụ: hạt phấn hoa lơ lửng trong nước chuyển động vì các phân tử nước va chạm không cân bằng."
        val result = TutorResponseValidator.validateWithProvenance(
            question = "Chuyển động Brown là gì?",
            intent = SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE,
            candidate = "Ví dụ: một khối khí nhận công A = +120 J và truyền nhiệt Q = −40 J.",
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = fallback,
            fallbackSource = ResponseSource.FALLBACK
        )

        assertFalse(result.candidateAccepted)
        assertEquals(ResponseSource.FALLBACK, result.source)
        assertEquals("unrelated_content", result.rejectionReason)
    }

    @Test
    fun malformedRadioactiveFormulaFromModelOrFallbackIsRejectedBySameGate() {
        val question = "Công thức tính số hạt phóng xạ"
        val fallback = ConceptualQuestionHandler.fallbackReply(question, emptyList())
        val malformed = "N = N₀·2^(−t/λ). N₀ là số hạt ban đầu, N là số hạt còn lại."

        val rejectedModelText = TutorResponseValidator.validate(
            question = question,
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = malformed,
            previousAssistantReply = "",
            fallback = fallback
        )
        val checkedFallback = TutorResponseValidator.validate(
            question = question,
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = fallback,
            previousAssistantReply = "",
            fallback = fallback
        )

        assertEquals(fallback, rejectedModelText)
        assertEquals(fallback, checkedFallback)
        assertTrue(checkedFallback.contains("N = N₀·2^(−t/T)"))
        assertFalse(checkedFallback.contains("2^(−t/λ)"))
    }

    @Test
    fun directBrownianDefinitionIsKeptInsteadOfAQuestionOnlyReply() {
        val fallback = ConceptualQuestionHandler.fallbackReply("Chuyển động Brown là gì?", emptyList())
        val questionOnly = "Em có biết các phân tử nước đang va chạm với vật nào không?"

        val reply = TutorResponseValidator.validate(
            question = "Chuyển động Brown là gì?",
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = questionOnly,
            previousAssistantReply = "",
            fallback = fallback
        )

        assertEquals(fallback, reply)
        assertTrue(reply.indexOf("Chuyển động Brown là") < reply.indexOf("Ví dụ:"))
        assertFalse(reply.trim().endsWith("?"))
    }
}
