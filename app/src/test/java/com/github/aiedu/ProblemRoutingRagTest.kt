package com.github.aiedu

import com.github.aiedu.data.engine.KgDocument
import com.github.aiedu.data.engine.KgNode
import com.github.aiedu.data.engine.ConceptualQuestionHandler
import com.github.aiedu.data.engine.ProblemNodeRouter
import com.github.aiedu.data.engine.RagCorpus
import com.github.aiedu.data.engine.RagQuestion
import com.github.aiedu.data.engine.RagRetrieval
import com.github.aiedu.data.engine.RagRuleCard
import com.github.aiedu.data.engine.KnowledgeAssetLoader
import com.github.aiedu.data.engine.RagFormulaResponseMatcher
import com.github.aiedu.data.engine.SocraticReplyFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProblemRoutingRagTest {
    private val graph = KgDocument(nodes = listOf(
        KgNode("TH12_N1", title = "Nội năng và nhiệt động lực học", chapter = "Thermodynamics"),
        KgNode("GAS12_N1", title = "Phương trình trạng thái khí lí tưởng", chapter = "Ideal gas"),
        KgNode("GAS12_N2", title = "Các định luật khí", chapter = "Ideal gas"),
        KgNode("GAS12_N3", title = "Khối lượng riêng khí", chapter = "Ideal gas"),
        KgNode("EM12_N1", title = "Điện trường và điện thế", chapter = "Electromagnetism"),
        KgNode("NUC12_N1", title = "Phóng xạ hạt nhân", chapter = "Nuclear physics")
    ))

    @Test fun routesThermodynamicsGasElectromagnetismAndNuclearPrompts() {
        val router = ProblemNodeRouter(graph)
        assertEquals("GAS12_N2", router.match("khí lí tưởng, số mol, phương trình khí", "TH12_N1"))
        assertEquals("GAS12_N3", router.match("khối lượng riêng khí nóng, lực đẩy làm khinh khí cầu bay lên", "TH12_N1"))
        assertEquals("EM12_N1", router.match("điện trường và điện thế", "TH12_N1"))
        assertEquals("NUC12_N1", router.match("phóng xạ hạt nhân", "TH12_N1"))
        assertEquals("TH12_N1", router.match("nội năng và nhiệt động lực học", "TH12_N1"))
    }

    @Test fun retrievalReturnsMatchedNodeRuleAndQuestionIds() {
        val corpus = RagCorpus(
            ruleCardsByNode = mapOf("GAS12_N2" to RagRuleCard("RC_GAS12_N2", "GAS12_N2", "GAS", "Khí lí tưởng", "phương trình trạng thái", listOf("pV=nRT"), listOf("T tính bằng K"), listOf("đổi Celsius sang Kelvin"))),
            questionsByNode = mapOf("GAS12_N2" to listOf(RagQuestion("Q_GAS12_N2", "GAS12_N2", "GAS", "core", "Khí biến đổi trạng thái", listOf("xác định đại lượng giữ không đổi"))))
        )
        val result = corpus.retrieve(setOf("GAS12_N2"), "khí trạng thái nhiệt độ Kelvin", 2)
        assertEquals(listOf("RC_GAS12_N2", "Q_GAS12_N2"), result.recordIds)
        assertTrue(result.questions.single().keySteps.isNotEmpty())
    }

    @Test fun promptContextSelectsRelevantRuleAndQuestionFactsWithoutDumpingRecords() {
        val corpus = RagCorpus(
            ruleCardsByNode = mapOf(
                "TH12_N1" to RagRuleCard(
                    "RC_TH12_N1",
                    "TH12_N1",
                    "Thermodynamics",
                    "Nguyên lí I",
                    "ΔU = A + Q.",
                    listOf("ΔU, A, Q tính bằng J.", "U gồm động năng và thế năng vi mô."),
                    listOf("A dương khi hệ nhận công; Q âm khi hệ tỏa nhiệt."),
                    listOf("Không thay độ lớn dương khi chưa gán dấu.")
                )
            ),
            questionsByNode = mapOf(
                "TH12_N1" to listOf(
                    RagQuestion(
                        "Q_TH12_N1",
                        "TH12_N1",
                        "Thermodynamics",
                        "core",
                        "Một hệ nhận công và tỏa nhiệt; hãy xác định dấu.",
                        listOf("Xét chiều truyền nhiệt để xác định Q.", "Xét công tác dụng lên hệ để xác định A.")
                    )
                )
            )
        )

        val context = corpus.retrieve(
            setOf("TH12_N1"),
            "Hệ nhận công và tỏa nhiệt, xác định dấu A và Q",
            preferredNodeId = "TH12_N1"
        ).toPromptContext()

        assertTrue(context.lines().size in 1..2)
        assertTrue(context, context.contains("Q âm") || context.contains("xác định Q"))
        assertTrue(context, context.contains("A dương") || context.contains("xác định A"))
        assertFalse(context.contains("Một hệ nhận công"))
        assertFalse(context.contains("động năng"))
    }

    @Test fun bundledGraphRoutesGasThermodynamicsElectromagnetismAndNuclearProblems() {
        val (kg, _) = loadBundledAssets()
        val router = ProblemNodeRouter(kg)

        assertEquals("GAS12_N2", router.match("Khí lý tưởng có pV=nRT, hãy tìm số mol", "TH12_N1"))
        assertEquals("GAS12_N3", router.match("Khối lượng riêng của khí nóng làm khinh khí cầu bay lên", "TH12_N1"))
        assertEquals("TH12_N1", router.match("Khí nhận công và truyền nhiệt, áp dụng ΔU = A + Q", "GAS12_N2"))
        assertEquals("MAG12_N5", router.match("Từ thông biến thiên, dùng định luật Faraday tính suất điện động cảm ứng", "TH12_N1"))
        assertEquals("NUC12_N4", router.match("Chu kỳ bán rã và số hạt nhân phóng xạ còn lại", "TH12_N1"))
        assertEquals(
            "NUC12_N4",
            router.match("công thức số hạt phóng xạ còn lại", "TH12_N1")
        )
        assertEquals(
            "NUC12_N4",
            router.match(
                "Chuyển động Brown và nội năng. công thức tính số hạt còn lại phóng xạ",
                "TH12_N1"
            )
        )
    }

    @Test
    fun explicitMagnetismFormulaQueryOverridesThermalStateAndRejectsStaleFallback() {
        val (kg, rag) = loadBundledAssets()
        val question = "công thức liên quan đến từ trường"
        val nodeId = ProblemNodeRouter(kg).match(question, "TH12_N1")
        val card = ConceptualQuestionHandler.matchRuleCard(question, rag.ruleCardsByNode.values)
        val facts = ConceptualQuestionHandler.relevantFacts(question, card)
        val fallback = ConceptualQuestionHandler.fallbackReply(question, facts)
        val staleThermalReply =
            "Q > 0 khi hệ nhận nhiệt, Q < 0 khi hệ truyền nhiệt; A > 0 khi hệ nhận công. " +
                "Chuyển động Brown là chuyển động hỗn loạn của các hạt nhỏ lơ lửng."
        val reply = ConceptualQuestionHandler.sanitizeConceptualReply(
            question = question,
            generated = staleThermalReply,
            facts = facts,
            fallback = fallback
        )

        assertEquals("MAG12_N1", nodeId)
        assertEquals("MAG12_N1", card?.nodeId)
        assertTrue(
            ConceptualQuestionHandler.isConceptualQuestion(
                question,
                hasActiveNumericalProblem = false,
                ruleCards = rag.ruleCardsByNode.values
            )
        )
        assertTrue(reply.contains("F = BIl·sinθ"))
        assertTrue(reply.contains("F = |q|vB·sinθ"))
        assertTrue(reply.contains("Φ = BS·cosα"))
        assertTrue(reply.contains("e_c = −N·ΔΦ/Δt"))
        assertFalse(reply.contains("Q > 0"))
        assertFalse(reply.contains("A > 0"))
        assertFalse(reply.contains("Brown", ignoreCase = true))

        val repeatedReply = ConceptualQuestionHandler.avoidRepeatedReply(
            question,
            reply,
            previousAssistantReply = reply
        )
        val nextRepeatedReply = ConceptualQuestionHandler.avoidRepeatedReply(
            question,
            reply,
            previousAssistantReply = repeatedReply
        )
        assertFalse(repeatedReply.startsWith(reply))
        assertFalse(repeatedReply.contains(reply))
        assertFalse(repeatedReply == reply)
        assertFalse(nextRepeatedReply == repeatedReply)
    }

    @Test
    fun explicitMagneticConceptsRouteAwayFromTheSelectedThermalNode() {
        val (kg, _) = loadBundledAssets()
        val router = ProblemNodeRouter(kg)
        val prompts = mapOf(
            "cảm ứng từ" to "MAG12_N1",
            "lực từ" to "MAG12_N2",
            "lực Lorentz" to "MAG12_N3",
            "từ thông" to "MAG12_N4",
            "định luật Faraday" to "MAG12_N5"
        )

        for ((prompt, expectedNodeId) in prompts) {
            assertEquals(prompt, expectedNodeId, router.match(prompt, "TH12_N1"))
        }
    }

    @Test
    fun radioactiveDecayFollowUpStaysOnTheMatchedRadioactiveTopic() {
        val (kg, rag) = loadBundledAssets()
        val question = "công thức số hạt phóng xạ còn lại"
        val nodeId = ProblemNodeRouter(kg).match(question, "TH12_N1")
        assertEquals(
            "NUC12_N4",
            ConceptualQuestionHandler.matchRuleCard(question, rag.ruleCardsByNode.values)?.nodeId
        )
        val retrieval = rag.retrieve(
            setOf(nodeId, "NUC12_N1"),
            question,
            limit = 2,
            preferredNodeId = nodeId
        )
        val reply = SocraticReplyFormatter.quickActionReply(
            intent = SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE,
            nodeId = nodeId,
            nodeTitle = "Hiện tượng phóng xạ",
            concept = question,
            unitHint = retrieval.ruleCards.first().formulasAndUnits.first(),
            activeProblemStatement = question
        )

        assertEquals("NUC12_N4", nodeId)
        assertTrue(retrieval.ruleCards.any { it.id == "RC_NUC12_N4_01" })
        assertTrue(reply.contains("N = N₀·(1/2)^n") || reply.contains("dN/dt"))
        assertFalse(reply.contains("Số hạt chưa phân rã còn lại tuân theo"))
        assertFalse(reply.contains("Brown", ignoreCase = true))
        assertFalse(reply.contains("chuyển động nhiệt", ignoreCase = true))

        val example = SocraticReplyFormatter.quickActionReply(
            intent = SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE,
            nodeId = nodeId,
            nodeTitle = "Hiện tượng phóng xạ",
            concept = question,
            unitHint = retrieval.ruleCards.first().formulasAndUnits.first(),
            activeProblemStatement = question
        )
        assertTrue(example.contains("1000 hạt"))
        assertFalse(example.contains("Brown", ignoreCase = true))
        assertFalse(example.contains("chuyển động nhiệt", ignoreCase = true))
    }

    @Test
    fun formulaResponseGetsSaveReferenceEvenWhenGeneratedExponentIsIncomplete() {
        val card = RagRuleCard(
            id = "RC_NUC12_N4_01",
            nodeId = "NUC12_N4",
            chapter = "NUC",
            title = "Hiện tượng phóng xạ",
            summaryGdpt2018 = "Số hạt chưa phân rã giảm theo định luật phóng xạ.",
            formulasAndUnits = listOf("N = N₀·2^(−t/T) = N₀·e^(−λt); λ = ln2/T."),
            validityConditions = emptyList(),
            commonTraps = emptyList()
        )
        val corpus = RagCorpus(mapOf(card.nodeId to card), emptyMap())
        val retrieval = RagRetrieval(listOf(card), emptyList())
        val response = "N = N_0 · e^- t, nơi λ là hằng số phân rã."
        val references = RagFormulaResponseMatcher.match(
            retrieval = retrieval,
            relatedNodeIds = setOf(card.nodeId),
            corpus = corpus,
            text = response
        )

        assertTrue("The response should expose the save-formula action", references.isNotEmpty())
        assertEquals("NUC12_N4", references.single().nodeId)
        assertTrue("The saved canonical formula should retain lambda", references.single().formula.contains("λ"))
    }

    @Test fun heatedBalloonProblemKeepsItsGasNodeAcrossFollowUpsAndQuickActions() {
        val (kg, _) = loadBundledAssets()
        val router = ProblemNodeRouter(kg)
        val problem = "15595: Khinh khí cầu chứa khí nóng, áp suất 100 kPa, thể tích 2 m³, " +
            "nhiệt độ 300 K; so sánh khối lượng riêng để giải thích lực nâng."
        var activeNodeId = router.match(problem, "TH12_N1")

        assertEquals("GAS12_N3", activeNodeId)
        val followUps = listOf(
            "Em nghĩ năng lượng của nó là 150 J.",
            "cách giải?",
            "Giảng chậm lại phần này",
            "Cho ví dụ dễ hiểu hơn"
        )
        for (followUp in followUps) {
            activeNodeId = router.match(followUp, activeNodeId)
            assertTrue("Unexpected node for '$followUp': $activeNodeId", activeNodeId.startsWith("GAS12_"))
            assertFalse(activeNodeId == "MAG12_N4" || activeNodeId == "MAG12_N5")
        }

        assertEquals(
            "GAS12_N3",
            router.match("T = 300 K, p = 100 kPa, V = 2 m³, ρ = 1.2 kg/m³", "MAG12_N5")
        )
        assertEquals(
            "MAG12_N5",
            router.match("Đổi sang bài định luật Faraday và Lenz về từ thông biến thiên", activeNodeId)
        )
    }

    @Test fun heatedBalloonStepOneUsesLiftAndDensityInsteadOfInternalEnergy() {
        val (kg, _) = loadBundledAssets()
        val problem = "Một quả cầu thể tích 0,1 m³ làm bằng giấy có lỗ hở để làm nóng không khí " +
            "trong quả cầu tới 340 K. Không khí ngoài là 290 K, áp suất trong và ngoài là 100 kPa. " +
            "Không khí có khối lượng riêng 1,29 kg/m³ ở điều kiện chuẩn. Vỏ quả cầu phải có khối lượng " +
            "tối đa là bao nhiêu để quả cầu bay lên?"

        val nodeId = ProblemNodeRouter(kg).match(problem, "TH12_N1")
        val prompt = SocraticReplyFormatter.stepOneReply("cách làm?", problem, nodeId)

        assertEquals("GAS12_N3", nodeId)
        assertNotNull(prompt)
        assertTrue(prompt!!.contains("lực đẩy Archimedes"))
        assertTrue(prompt.contains("vỏ và khí nóng"))
        assertTrue(prompt.contains("khối lượng riêng"))
        assertTrue(prompt.contains("340 K"))
        assertTrue(prompt.contains("290 K"))
        assertTrue(prompt.contains("100 kPa"))
        assertTrue(prompt.contains("0,1 m³"))
        assertTrue(prompt.contains("1,29 kg/m³"))
        assertFalse(prompt.contains("nội năng", ignoreCase = true))
    }

    @Test fun gasQuantitiesKeepMagnetismOutOfRagResultsWhenGasNodeIsActive() {
        val (_, rag) = loadBundledAssets()
        val retrieval = rag.retrieve(
            setOf("GAS12_N2", "GAS12_N3", "MAG12_N4", "MAG12_N5", "TH12_N2"),
            "Khinh khí cầu, khí nóng ở 300 K, áp suất 100 kPa, thể tích 2 m³, " +
                "khối lượng riêng kg/m³; từ thông, Faraday và năng lượng J là nội dung cũ.",
            limit = 2,
            preferredNodeId = "GAS12_N3"
        )

        assertEquals("GAS12_N3", retrieval.ruleCards.first().nodeId)
        assertTrue(retrieval.ruleCards.all { !it.nodeId.startsWith("MAG12_") })
        assertTrue(retrieval.questions.all { !it.nodeId.startsWith("MAG12_") })
    }

    @Test fun bundledRagRetrievesNodeRuleCardsAndQuestionKeyStepsWithoutAnswers() {
        val (kg, rag) = loadBundledAssets()
        val cases = listOf(
            "GAS12_N2" to "khí lý tưởng pV nRT số mol Kelvin",
            "TH12_N1" to "nội năng khí nhận công truyền nhiệt",
            "MAG12_N5" to "từ thông biến thiên Faraday suất điện động",
            "NUC12_N4" to "phóng xạ chu kỳ bán rã số hạt còn lại"
        )

        for ((nodeId, query) in cases) {
            val result = rag.retrieve(setOf(nodeId), query, limit = 2, preferredNodeId = nodeId)
            assertNotNull("Missing rule card for $nodeId", result.ruleCards.firstOrNull())
            assertTrue("Missing rule-card id for $nodeId", result.recordIds.any { it.startsWith("RC_$nodeId") })
            assertTrue("Missing question for $nodeId", result.questions.isNotEmpty())
            assertTrue("Missing question id for $nodeId", result.recordIds.any { it.startsWith("Q_$nodeId") })
            assertTrue("Missing key steps for $nodeId", result.questions.any { it.keySteps.isNotEmpty() })
            val promptContext = result.toPromptContext()
            assertTrue(promptContext.lines().size in 1..2)
            assertFalse(result.questions.any { promptContext.contains(it.stem) })
            assertFalse(promptContext.contains("Common traps"))
            assertFalse(promptContext.contains("RAG question"))
            assertTrue("Prompt context should not contain answers", "answer" !in promptContext.lowercase())
        }
        assertTrue(kg.nodes.any { it.id == "GAS12_N2" })
    }

    @Test fun buoyancyRetrievalSelectsDensityAndIsobaricSnippetsOnly() {
        val (_, rag) = loadBundledAssets()
        val retrieval = rag.retrieve(
            setOf("GAS12_N1", "GAS12_N2", "GAS12_N3"),
            "Khinh khí cầu chứa khí nóng hơn không khí ngoài, áp suất không đổi, lực đẩy làm cầu bay lên",
            limit = 2,
            preferredNodeId = "GAS12_N3"
        )

        val context = retrieval.toPromptContext()
        assertTrue(retrieval.ruleCards.any { it.nodeId == "GAS12_N3" })
        assertTrue(context, context.contains("khối lượng riêng") || context.contains("mật độ"))
        assertTrue(
            context,
            context.contains("đẳng áp", ignoreCase = true) || context.contains("áp suất", ignoreCase = true)
        )
        assertTrue(context.lines().size in 1..2)
        assertFalse(context.contains("Q_GAS12"))
    }

    private fun loadBundledAssets(): Pair<KgDocument, com.github.aiedu.data.engine.RagCorpus> {
        val assetsDir = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.exists() }
        return KnowledgeAssetLoader.loadFromStreams(
            File(assetsDir, "knowledge_graph_vatli12.json").inputStream(),
            File(assetsDir, "rag_corpus_vatli12.jsonl").inputStream()
        )
    }
}
