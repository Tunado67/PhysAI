package com.github.aiedu

import com.github.aiedu.data.FormulaMatcher
import com.github.aiedu.data.RagFormulaReference
import com.github.aiedu.data.ResponseSource
import com.github.aiedu.data.ResponseValidationContract
import com.github.aiedu.data.SavedFormula
import com.github.aiedu.data.TurnExecutionContext
import com.github.aiedu.data.TurnLifecycle
import com.github.aiedu.data.engine.ConceptualQuestionHandler
import com.github.aiedu.data.engine.ConversationTopicResolver
import com.github.aiedu.data.engine.KnowledgeAssetLoader
import com.github.aiedu.data.engine.MathExpressionValidator
import com.github.aiedu.data.engine.PhysicsTermResolver
import com.github.aiedu.data.engine.ProblemNodeRouter
import com.github.aiedu.data.engine.RagFormulaResponseMatcher
import com.github.aiedu.data.engine.SocraticReplyFormatter
import com.github.aiedu.data.engine.TopicTransition
import com.github.aiedu.data.engine.TutorResponseSanitizer
import com.github.aiedu.data.engine.TutorResponseValidator
import com.github.aiedu.data.responseValidationContract
import com.github.aiedu.ui.components.PhysicsMathText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SystemicAuditRegressionTest {

    private fun loadBundledAssets() = KnowledgeAssetLoader.loadFromStreams(
        File("src/main/assets/knowledge_graph_vatli12.json").inputStream(),
        File("src/main/assets/rag_corpus_vatli12.jsonl").inputStream()
    )

    // 1. Kelvin terminology and unit disambiguation
    @Test
    fun kelvinTerminologyAndUnitDisambiguation() {
        val kelvinRes = PhysicsTermResolver.resolve("Những lưu ý khi dùng độ K?")
        assertTrue(kelvinRes.isTemperatureKelvinContext)
        assertFalse(kelvinRes.isKilocalorieContext)
        assertTrue(PhysicsTermResolver.SymbolMeaning.KELVIN_TEMPERATURE in kelvinRes.resolvedSymbols)
        assertTrue(kelvinRes.promptGuidance.orEmpty().contains("không viết °K"))
        assertTrue(kelvinRes.promptGuidance.orEmpty().contains("273,15"))

        val kcalRes = PhysicsTermResolver.resolve("1 kcal bằng bao nhiêu jun?")
        assertFalse(kcalRes.isTemperatureKelvinContext)
        assertTrue(kcalRes.isKilocalorieContext)

        val boltzmannRes = PhysicsTermResolver.resolve("Hằng số Boltzmann k_B có giá trị bao nhiêu?")
        assertFalse(boltzmannRes.isTemperatureKelvinContext)
        assertTrue(PhysicsTermResolver.SymbolMeaning.BOLTZMANN_CONSTANT in boltzmannRes.resolvedSymbols)

        // Never globally replace every occurrence of K with Kelvin
        val nonTempK = PhysicsTermResolver.resolve("Động năng K của vật thay đổi thế nào?")
        assertFalse(nonTempK.isTemperatureKelvinContext)

        // Validator rejects Kelvin -> kcal semantic confusion
        val confused = TutorResponseValidator.validateWithProvenance(
            question = "Những lưu ý khi dùng độ K?",
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = "Độ K là viết tắt của kilocalorie (kcal), dùng để đo năng lượng.",
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = "Kelvin (K) là đơn vị đo nhiệt độ tuyệt đối trong hệ SI, viết là K, không viết °K.",
            fallbackSource = ResponseSource.FALLBACK
        )
        assertFalse(confused.candidateAccepted)
        assertEquals("factual_incorrectness", confused.rejectionReason)

        val validKelvin = TutorResponseValidator.validateWithProvenance(
            question = "Những lưu ý khi dùng độ K?",
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = "Kelvin (kí hiệu K, không viết °K) là đơn vị SI của nhiệt độ tuyệt đối với T(K) = t(°C) + 273,15, còn độ chênh ΔT(K) = Δt(°C).",
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = "Fallback",
            fallbackSource = ResponseSource.FALLBACK
        )
        assertTrue(validKelvin.candidateAccepted)
    }

    // 2. Kelvin -> unrelated new topic -> follow-up -> return to previous topic
    @Test
    fun topicSwitchingKelvinToUnrelatedToFollowUpAndBack() {
        val t1 = "Những lưu ý khi dùng độ K?"
        val r1 = ConversationTopicResolver.resolve(
            message = t1,
            previousUserMessage = null,
            activeTopicBefore = null,
            intent = SocraticReplyFormatter.classifyConversationIntent(t1)
        )
        assertEquals("temperature_scale", r1.currentTopicId)
        assertEquals(TopicTransition.NEW_TOPIC, r1.transition)

        val t2 = "Từ thông là gì?"
        val r2 = ConversationTopicResolver.resolve(
            message = t2,
            previousUserMessage = t1,
            activeTopicBefore = r1.resolvedTopic,
            intent = SocraticReplyFormatter.classifyConversationIntent(t2)
        )
        assertEquals("magnetic_flux", r2.currentTopicId)
        assertEquals(TopicTransition.NEW_TOPIC, r2.transition)
        assertFalse(r2.shouldPreserveTopicHistory)

        val t3 = "Giải thích thêm"
        val r3 = ConversationTopicResolver.resolve(
            message = t3,
            previousUserMessage = t2,
            activeTopicBefore = r2.resolvedTopic,
            intent = SocraticReplyFormatter.classifyConversationIntent(t3)
        )
        assertEquals(TopicTransition.FOLLOW_UP, r3.transition)
        assertEquals(t2, r3.resolvedTopic)
        assertEquals("magnetic_flux", r3.previousTopicId)

        val t4 = "Quay lại nhiệt độ Kelvin: T(K) và ΔT khác nhau thế nào?"
        val r4 = ConversationTopicResolver.resolve(
            message = t4,
            previousUserMessage = t3,
            activeTopicBefore = r3.resolvedTopic,
            intent = SocraticReplyFormatter.classifyConversationIntent(t4)
        )
        assertEquals("temperature_scale", r4.currentTopicId)
        assertEquals(TopicTransition.NEW_TOPIC, r4.transition)
        assertFalse(r4.shouldPreserveTopicHistory)
    }

    // 3. No stale RAG chunks across topic switches & explicit no-grounding state for out-of-KG
    @Test
    fun noStaleRagChunksAcrossTopicSwitchesAndOutOfKgNoGrounding() {
        val (kg, rag) = loadBundledAssets()
        val router = ProblemNodeRouter(kg)

        val kelvinNode = router.matchOrNull("Những lưu ý khi dùng độ K?")
        assertEquals("GAS12_N1", kelvinNode)
        val kelvinRag = rag.retrieve(setOf(kelvinNode!!), "Những lưu ý khi dùng độ K?", limit = 1, preferredNodeId = kelvinNode)
        assertTrue(kelvinRag.ruleCards.all { it.nodeId == "GAS12_N1" })

        val fluxNode = router.matchOrNull("Từ thông là gì?")
        assertEquals("MAG12_N4", fluxNode)
        val fluxRag = rag.retrieve(setOf(fluxNode!!), "Từ thông là gì?", limit = 1, preferredNodeId = fluxNode)
        assertTrue(fluxRag.ruleCards.all { it.nodeId == "MAG12_N4" })
        assertFalse(fluxRag.ruleCards.any { it.nodeId == "GAS12_N1" })

        // Out-of-KG topic must NOT attach a stale KG node
        assertNull(router.matchOrNull("Định luật II Newton là gì?"))
        assertNull(router.matchOrNull("Hiện tượng quang điện là gì?"))
        assertNull(ConceptualQuestionHandler.matchRuleCard("Định luật II Newton là gì?", rag.ruleCardsByNode.values))
    }

    // 4. SGK-grounded explanation vs unsupported knowledge & fabricated citations
    @Test
    fun sgkGroundedVsUnsupportedAndNoFabricatedCitations() {
        val fabricatedCitation = TutorResponseValidator.validateWithProvenance(
            question = "Định luật Faraday là gì?",
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = "Theo SGK Vật lí 12 trang 87, suất điện động cảm ứng tỉ lệ với tốc độ biến thiên từ thông.",
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = "Fallback",
            fallbackSource = ResponseSource.FALLBACK
        )
        assertFalse(fabricatedCitation.candidateAccepted)
        assertEquals("factual_incorrectness", fabricatedCitation.rejectionReason)

        // Out-of-KG no-grounding state rejects hallucinated KG topic answer
        val noGroundingContext = TurnExecutionContext(
            conversationId = "s",
            turnId = "t1",
            turnIndex = 0,
            currentUserMessage = "Giao thoa ánh sáng Young là gì?",
            previousRelevantMessages = emptyList(),
            requestedIntent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            classifiedIntent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            resolvedIntent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            semanticTopicId = null,
            curriculumNodeId = "NO_GROUNDING",
            chapterId = null,
            topicTransition = "NEW_TOPIC",
            relevantTopicContext = "Giao thoa ánh sáng Young là gì?",
            currentRagContext = emptyList(),
            requestedProvider = "LOCAL_LLM",
            selectedProvider = "LOCAL_LLM",
            actualResponseSource = ResponseSource.LOCAL_LLM,
            validationContract = ResponseValidationContract.NEW_CONCEPT,
            lifecycle = TurnLifecycle.VALIDATING,
            isGrounded = false
        )
        val hallucinatedKg = TutorResponseValidator.validateWithProvenance(
            question = "Giao thoa ánh sáng Young là gì?",
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = "Chuyển động Brown là chuyển động hỗn loạn của các hạt nhỏ lơ lửng trong chất lỏng.",
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = "Tư liệu hiện có chưa đề cập chủ đề này.",
            fallbackSource = ResponseSource.FALLBACK,
            turnContext = noGroundingContext
        )
        assertFalse(hallucinatedKg.candidateAccepted)
        assertEquals("unrelated_content", hallucinatedKg.rejectionReason)

        val extendedLabelled = TutorResponseValidator.validateWithProvenance(
            question = "Giao thoa ánh sáng Young là gì?",
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = "Kiến thức mở rộng: Giao thoa ánh sáng Young chứng tỏ ánh sáng có tính chất sóng, tạo ra các vân sáng và vân tối xen kẽ.",
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = "Fallback",
            fallbackSource = ResponseSource.FALLBACK,
            turnContext = noGroundingContext
        )
        assertTrue(extendedLabelled.candidateAccepted)
    }

    // 5. Complete and incomplete LaTeX expressions
    @Test
    fun completeAndIncompleteLatexExpressions() {
        // Complete inline math
        assertTrue(MathExpressionValidator.isValid("""Nhiệt lượng là \(Q = mc\Delta t\) với \(m\) tính bằng kg."""))
        // Complete display math
        assertTrue(MathExpressionValidator.isValid("""Công thức: \[pV = nRT\]"""))
        assertTrue(MathExpressionValidator.isValid("""$$\Delta U = A + Q$$"""))

        // Unbalanced braces
        assertFalse(MathExpressionValidator.isValid("""Công thức \(\frac{Q}{m\) bị thiếu ngoặc."""))
        assertFalse(MathExpressionValidator.isValid("""Ta có }\Delta U = A + Q{."""))

        // Unclosed \( / \[ delimiters
        assertFalse(MathExpressionValidator.isValid("""Công thức là \(Q = mc\Delta t."""))
        assertFalse(MathExpressionValidator.isValid("""Công thức là \[pV = nRT."""))
        assertFalse(MathExpressionValidator.isValid("""Đảo ngược \)\Delta U = A + Q\(."""))

        // Truncated equations & unfinished derivations
        assertFalse(MathExpressionValidator.isValid("""Áp dụng công thức \(F = \)"""))
        assertFalse(MathExpressionValidator.isValid("""Ta có \(\Delta U = A +\)"""))
        assertFalse(MathExpressionValidator.isValid("""Độ lớn lực từ là F = BIl. Ngoài ra ta có \Delta U = """))

        // Sanitizer must NOT silently strip broken trailing equation and accept partial output
        val sanitized = TutorResponseSanitizer.sanitizeWithProvenance(
            raw = "Độ lớn lực từ là F = BIl. Ngoài ra ta có F = ",
            fallback = "Độ lớn lực từ là F = BIl·sinθ.",
            candidateSource = ResponseSource.LOCAL_LLM,
            fallbackSource = ResponseSource.FALLBACK
        )
        assertFalse(sanitized.candidateAccepted)

        // Valid equations containing nested fractions, subscripts, superscripts, and Greek symbols
        val complexValid = """Phương trình trạng thái là \(\frac{p_1 V_{1}}{T_{1}} = \frac{p_2 V_{2}}{T_{2}}\) và động năng \(E_k = \frac{1}{2}mv^{2}\), với \(\lambda = \frac{\ln 2}{T}\)."""
        assertTrue(MathExpressionValidator.isValid(complexValid))
        val rendered = PhysicsMathText.toDisplayText("""\frac{p_1 V_1}{T_{1}} = \frac{p_2 V_2}{T_{2}}; \lambda = \frac{\ln 2}{T}""")
        assertTrue(rendered.contains("(p₁ V₁)/(T₁)"))
        assertTrue(rendered.contains("λ"))
    }

    // 6 & 7. Formula extraction repeated five times & idempotent saves
    @Test
    fun repeatedFormulaExtractionAndSavesAreIdempotent() {
        val (_, rag) = loadBundledAssets()
        val card = rag.ruleCardFor("TH12_N1")!!
        val retrieval = rag.retrieve(setOf("TH12_N1"), "Nguyên lí I nhiệt động lực học", limit = 1, preferredNodeId = "TH12_N1")

        val extractedAcrossFiveTurns = (1..5).flatMap {
            RagFormulaResponseMatcher.match(
                retrieval = retrieval,
                relatedNodeIds = setOf("TH12_N1"),
                corpus = rag,
                text = "Theo nguyên lí I: ΔU = A + Q, và có thể viết ΔU = Q + A."
            )
        }
        val deduplicated = FormulaMatcher.deduplicateReferences(extractedAcrossFiveTurns)
        assertEquals(1, deduplicated.size)

        // Repeated saves with formatting/whitespace variants produce one canonical key
        val variants = listOf(
            "ΔU = A + Q",
            "ΔU=A+Q",
            """\Delta U = A + Q""",
            "ΔU = Q + A",
            "  ΔU  =  A + Q  "
        )
        val keys = variants.map(FormulaMatcher::canonicalFormulaKey).toSet()
        assertEquals(1, keys.size)
    }

    // 8. Different formulas are not incorrectly merged
    @Test
    fun differentFormulasAreNotMerged() {
        assertNotEquals(
            FormulaMatcher.canonicalFormulaKey("Q = mcΔT"),
            FormulaMatcher.canonicalFormulaKey("Q = mcΔT + C")
        )
        assertNotEquals(
            FormulaMatcher.canonicalFormulaKey("p = F/S"),
            FormulaMatcher.canonicalFormulaKey("p = F*S")
        )
        assertNotEquals(
            FormulaMatcher.canonicalFormulaKey("A + B = C"),
            FormulaMatcher.canonicalFormulaKey("A - B = C")
        )
        assertNotEquals(
            FormulaMatcher.canonicalFormulaKey("N = N₀·2^(−t/T)"),
            FormulaMatcher.canonicalFormulaKey("N = N₀·e^(−λt)")
        )
    }

    // 9. Existing First Law of Thermodynamics and Brownian motion cases still work
    @Test
    fun firstLawAndBrownianMotionRegressionCheck() {
        val firstLaw = TutorResponseValidator.validateWithProvenance(
            question = "Nguyên lí I nhiệt động lực học là gì?",
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = "Nguyên lí I nhiệt động lực học: ΔU = A + Q. Theo quy ước, A > 0 khi hệ nhận công, A < 0 khi hệ thực hiện công; Q > 0 khi hệ nhận nhiệt, Q < 0 khi hệ truyền nhiệt.",
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = "Fallback",
            fallbackSource = ResponseSource.FALLBACK
        )
        assertTrue(firstLaw.candidateAccepted)

        val brownian = TutorResponseValidator.validateWithProvenance(
            question = "Chuyển động Brown là gì?",
            intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
            candidate = "Chuyển động Brown là chuyển động hỗn loạn của các hạt nhỏ lơ lửng trong chất lỏng hoặc chất khí do phân tử môi trường va chạm không cân bằng.",
            candidateSource = ResponseSource.LOCAL_LLM,
            previousAssistantReply = "",
            fallback = "Fallback",
            fallbackSource = ResponseSource.FALLBACK
        )
        assertTrue(brownian.candidateAccepted)
    }
}
