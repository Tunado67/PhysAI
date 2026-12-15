package com.github.aiedu

import com.github.aiedu.data.engine.SocraticReplyFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SocraticReplyFormatterTest {
    @Test
    fun quickActionChipsAreClassifiedSeparatelyFromStudentAnswers() {
        assertEquals(
            SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE,
            SocraticReplyFormatter.quickActionIntent("Giải thích thêm")
        )
        assertEquals(
            SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE,
            SocraticReplyFormatter.quickActionIntent("Cho ví dụ")
        )
        assertEquals(
            SocraticReplyFormatter.QuickActionIntent.SLOW_DOWN,
            SocraticReplyFormatter.quickActionIntent("Giảng chậm lại phần này")
        )
        assertEquals(
            SocraticReplyFormatter.QuickActionIntent.CHECK_UNITS,
            SocraticReplyFormatter.quickActionIntent("Kiểm tra đơn vị")
        )
        assertEquals(
            SocraticReplyFormatter.QuickActionIntent.CHECK_UNITS,
            SocraticReplyFormatter.quickActionIntent("Kiểm tra")
        )
        assertEquals(null, SocraticReplyFormatter.quickActionIntent("Nội năng gồm hai dạng năng lượng"))
    }

    @Test
    fun explanationChipKeepsOneFocusedCheckQuestionWithoutRoboticEcho() {
        val reply = SocraticReplyFormatter.quickActionReply(
            intent = SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE,
            nodeId = "TH12_N1",
            nodeTitle = "Nội năng",
            concept = "Nội năng là tổng động năng chuyển động nhiệt và thế năng tương tác giữa các phân tử.",
            unitHint = "",
            activeProblemStatement = "Nội năng của một vật gồm những dạng năng lượng vi mô nào?"
        )

        assertTrue(reply.contains("Nói đơn giản"))
        assertTrue(reply.contains("thế năng tương tác"))
        assertEquals(1, reply.count { it == '?' })
        assertFalse(reply.contains("tách một bước suy luận nhỏ"))
        assertFalse(reply.contains("em vừa trả lời"))
    }

    @Test
    fun exampleChipUsesProblemContextAndAsksOnlyOneFollowUp() {
        val reply = SocraticReplyFormatter.quickActionReply(
            intent = SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE,
            nodeId = "GAS12_N2",
            nodeTitle = "Các định luật khí",
            concept = "Ở thể tích không đổi, áp suất tỉ lệ thuận với nhiệt độ tuyệt đối.",
            unitHint = "",
            activeProblemStatement = "Một bình kín chứa khí được đun nóng. Hãy giải thích áp suất thay đổi thế nào?"
        )

        assertTrue(reply.contains("Ví dụ trong bài này"))
        assertTrue(reply.contains("Một bình kín chứa khí được đun nóng"))
        assertEquals(1, reply.count { it == '?' })
    }

    @Test
    fun finalPromptKeepsAtMostOneQuestionAndAvoidsEchoTemplate() {
        val reply = SocraticReplyFormatter.finalizeNextPrompt(
            candidate = "Hãy xét đại lượng nào? Dùng dữ kiện nào? Vì sao?",
            activeProblemStatement = "Bài về nội năng.",
            latestAnswer = "Động năng và thế năng",
            nodeId = "TH12_N1",
            tier = "T3_MICRO_STEP_REMEDIAL",
            hintCount = 2,
            recentTutorPrompts = emptyList()
        )

        assertEquals(1, reply.count { it == '?' })
        assertFalse(reply.contains("em vừa trả lời"))
    }

    @Test
    fun solveRequestUsesOneFocusedStepForBalloonProblemContext() {
        val reply = SocraticReplyFormatter.stepOneReply(
            message = "Cách giải?",
            problemContext = "Khinh khí cầu chứa khí nóng hơn không khí ngoài, áp suất không đổi.",
            nodeId = "GAS12_N3"
        )

        assertNotNull(reply)
        assertEquals(3, reply!!.lines().size)
        assertEquals(1, reply.count { it == '?' })
        assertTrue(reply.contains("lực đẩy"))
        assertTrue(reply.contains("khối lượng riêng"))
        assertFalse(reply.contains("p ="))
        assertFalse(reply.contains("RAG"))
    }

    @Test
    fun solveIntentsAreFollowUpsNotAttemptedAnswers() {
        assertTrue(SocraticReplyFormatter.isSolveRequest("Hướng dẫn giải bài này"))
        assertTrue(SocraticReplyFormatter.isSolveRequest("cach giai?"))
        assertTrue(SocraticReplyFormatter.isSolveRequest("giải?\n[Đã đính kèm ảnh bài tập]"))
        assertFalse(SocraticReplyFormatter.isSolveRequest("Giải thích thêm"))
        assertFalse(SocraticReplyFormatter.isSolveRequest("Em nghĩ khí nóng nhẹ hơn"))
    }

    @Test
    fun imageSolveRequestGetsFirstLawSignGuidanceInsteadOfEcho() {
        val ocr = "Người ta thực hiện công 120 J để nén một khối khí trong xi-lanh, " +
            "khí tỏa nhiệt lượng 40 J ra môi trường. Tính độ biến thiên nội năng."
        val reply = SocraticReplyFormatter.stepOneReply(
            message = "giải?\n[Đã đính kèm ảnh bài tập]",
            problemContext = ocr,
            nodeId = "TH12_N1"
        )

        assertNotNull(reply)
        assertTrue(reply!!.contains("ΔU = A + Q"))
        assertTrue(reply.contains("công khí nhận"))
        assertTrue(reply.contains("nhiệt lượng khí nhận"))
        assertTrue(reply.contains("A, Q"))
        assertEquals(1, reply.count { it == '?' })
        assertFalse(reply.contains("80 J"))
    }

    @Test
    fun echoedModelReplyIsReplacedWithContextualGuidance() {
        val problem = "Khối khí bị nén và tỏa nhiệt; hãy tính độ biến thiên nội năng."
        val reply = SocraticReplyFormatter.finalizeNextPrompt(
            candidate = "Đúng rồi, giải?",
            activeProblemStatement = problem,
            latestAnswer = "giải?",
            nodeId = "TH12_N1",
            tier = "T1_ORIENTATION",
            hintCount = 0,
            recentTutorPrompts = listOf("Hệ đang xét là khối khí nào?")
        )

        assertTrue(reply.contains("ΔU = A + Q"))
        assertFalse(reply == "Đúng rồi, giải?")
    }

    @Test
    fun echoDetectionRejectsLongerRepliesThatOnlyRestateTheLearner() {
        assertTrue(
            SocraticReplyFormatter.isTrivialOrEchoedReply(
                candidate = "Đúng rồi, khí nóng nhẹ hơn không khí ngoài.",
                studentMessage = "Khí nóng nhẹ hơn không khí ngoài."
            )
        )
    }

    @Test
    fun quickActionRemainsSeparateFromSolveIntentAndUsesCurrentNode() {
        val action = SocraticReplyFormatter.quickActionIntent("Giải thích thêm")

        assertEquals(SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE, action)
        assertFalse(SocraticReplyFormatter.isSolveRequest("Giải thích thêm"))
        val reply = SocraticReplyFormatter.quickActionReply(
            intent = action!!,
            nodeId = "TH12_N1",
            nodeTitle = "Nội năng",
            concept = "Nguyên lí I cho ΔU bằng tổng công A và nhiệt lượng Q mà khí nhận.",
            unitHint = "",
            activeProblemStatement = "Khí bị nén và tỏa nhiệt ra môi trường."
        )
        assertTrue(reply.contains("ΔU"))
        assertEquals(1, reply.count { it == '?' })
    }

    @Test
    fun quickActionDoesNotGetReplacedByTheCurrentFirstLawStepPrompt() {
        val quickReply = SocraticReplyFormatter.quickActionReply(
            intent = SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE,
            nodeId = "TH12_N1",
            nodeTitle = "Nội năng",
            concept = "ΔU = A + Q, trong đó A và Q là năng lượng hệ nhận.",
            unitHint = "",
            activeProblemStatement = "Khối khí bị nén và tỏa nhiệt."
        )
        val reply = SocraticReplyFormatter.finalizeNextPrompt(
            candidate = quickReply,
            activeProblemStatement = "Khối khí bị nén và tỏa nhiệt.",
            latestAnswer = "A dương Q âm",
            nodeId = "TH12_N1",
            tier = "T1_ORIENTATION",
            hintCount = 0,
            recentTutorPrompts = listOf("A và Q mang dấu nào?"),
            recentConversation = listOf(
                SocraticReplyFormatter.ConversationTurn(true, "A và Q mang dấu nào?")
            ),
            applyFirstLawProgress = false
        )

        assertTrue(reply.contains("Nói đơn giản"))
    }

    @Test
    fun repeatedQuickActionCallsGenerateProgressiveRepliesInsteadOfReplayingHistory() {
        val intent = SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE
        val previousReplies = mutableListOf<String>()
        val question = "Vì sao nội năng giảm khi khối khí bị nén và tỏa nhiệt?"
        val generatedReplies = List(3) { index ->
            SocraticReplyFormatter.quickActionReply(
                intent = intent,
                nodeId = "TH12_N1",
                nodeTitle = "Nội năng",
                concept = question,
                unitHint = "",
                activeProblemStatement = "Khối khí bị nén và tỏa nhiệt ra môi trường.",
                sessionId = "active-session",
                latestUserQuestion = question,
                immediatelyPrecedingAssistantResponse = previousReplies.lastOrNull().orEmpty(),
                recentAssistantMessages = previousReplies.takeLast(6)
            ).also(previousReplies::add)
        }

        assertEquals(3, generatedReplies.distinct().size)
        generatedReplies.forEachIndexed { index, reply ->
            generatedReplies.take(index).forEach { prior ->
                assertFalse(SocraticReplyFormatter.isRepeatedAssistantReply(reply, prior))
            }
        }
        assertTrue(generatedReplies.all { it.contains("nội năng", ignoreCase = true) })
    }

    @Test
    fun repeatedRadioactiveUnitCheckUsesFreshContextInsteadOfReturningEarly() {
        val firstReply = SocraticReplyFormatter.quickActionReply(
            intent = SocraticReplyFormatter.QuickActionIntent.CHECK_UNITS,
            nodeId = "NUC12_N4",
            nodeTitle = "Hiện tượng phóng xạ",
            concept = "Định luật phóng xạ và chu kì bán rã",
            unitHint = "λ có đơn vị s⁻¹",
            activeProblemStatement = "Tính số hạt còn lại sau các chu kì bán rã.",
            sessionId = "active-session",
            latestUserQuestion = "Kiểm tra đơn vị của λ và t."
        )
        val secondReply = SocraticReplyFormatter.quickActionReply(
            intent = SocraticReplyFormatter.QuickActionIntent.CHECK_UNITS,
            nodeId = "NUC12_N4",
            nodeTitle = "Hiện tượng phóng xạ",
            concept = "Định luật phóng xạ và chu kì bán rã",
            unitHint = "λ có đơn vị s⁻¹",
            activeProblemStatement = "Tính số hạt còn lại sau các chu kì bán rã.",
            sessionId = "active-session",
            latestUserQuestion = "Kiểm tra đơn vị của λ và t.",
            immediatelyPrecedingAssistantResponse = firstReply,
            recentAssistantMessages = listOf(firstReply)
        )

        assertFalse(SocraticReplyFormatter.isRepeatedAssistantReply(secondReply, firstReply))
    }

    @Test
    fun brownianQuickActionsStayOnActiveTopicEvenWhenNodeIsInternalEnergy() {
        val topic = "Phân biệt chuyển động Brown và chuyển động nhiệt."
        val explanation = SocraticReplyFormatter.quickActionReply(
            intent = SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE,
            nodeId = "TH12_N1",
            nodeTitle = "Nội năng",
            concept = topic,
            unitHint = "",
            activeProblemStatement = topic
        )
        val example = SocraticReplyFormatter.quickActionReply(
            intent = SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE,
            nodeId = "TH12_N1",
            nodeTitle = "Nội năng",
            concept = topic,
            unitHint = "",
            activeProblemStatement = topic
        )

        assertTrue(explanation.contains("chuyển động Brown"))
        assertTrue(explanation.contains("chuyển động nhiệt"))
        assertFalse(explanation.contains("nội năng", ignoreCase = true))
        assertTrue(example.contains("hạt phấn"))
        assertTrue(example.contains("phân tử nước"))
        assertEquals(1, example.count { it == '?' })
        assertFalse(example.contains("nội năng", ignoreCase = true))
    }

    @Test
    fun radioactiveQuickActionsDifferFromThePreviousUnitCheckAndStaticSummary() {
        val unitCheck =
            "Trong N = N₀ · e^(-λt), tích λt phải không có đơn vị; vì vậy đơn vị của λ là nghịch đảo đơn vị thời gian. " +
                "Hai đại lượng t và T đã được đổi về cùng đơn vị chưa?"
        val staticSummary =
            "Định luật phóng xạ: N = N₀ · 2^(-t/T) = N₀ · e^(-λt), với λ = ln2/T."
        val common = mapOf(
            "nodeId" to "NUC12_N4",
            "nodeTitle" to "Hiện tượng phóng xạ",
            "concept" to "Định luật phóng xạ và chu kì bán rã",
            "unitHint" to "λ có đơn vị s⁻¹",
            "activeProblemStatement" to "Tính số hạt còn lại sau các chu kì bán rã."
        )

        val explanation = SocraticReplyFormatter.quickActionReply(
            intent = SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE,
            nodeId = common.getValue("nodeId"),
            nodeTitle = common.getValue("nodeTitle"),
            concept = common.getValue("concept"),
            unitHint = common.getValue("unitHint"),
            activeProblemStatement = common.getValue("activeProblemStatement"),
            sessionId = "session_nuc",
            latestUserQuestion = "Vì sao số hạt giảm theo định luật phóng xạ?",
            immediatelyPrecedingAssistantResponse = staticSummary,
            recentAssistantMessages = listOf(unitCheck, staticSummary)
        )
        val example = SocraticReplyFormatter.quickActionReply(
            intent = SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE,
            nodeId = common.getValue("nodeId"),
            nodeTitle = common.getValue("nodeTitle"),
            concept = common.getValue("concept"),
            unitHint = common.getValue("unitHint"),
            activeProblemStatement = common.getValue("activeProblemStatement"),
            sessionId = "session_nuc",
            latestUserQuestion = "Cho ví dụ số hạt còn lại sau vài chu kì",
            immediatelyPrecedingAssistantResponse = unitCheck,
            recentAssistantMessages = listOf(unitCheck, staticSummary, explanation)
        )

        assertFalse(SocraticReplyFormatter.isRepeatedAssistantReply(explanation, unitCheck))
        assertFalse(SocraticReplyFormatter.isRepeatedAssistantReply(explanation, staticSummary))
        assertFalse(SocraticReplyFormatter.isRepeatedAssistantReply(example, unitCheck))
        assertFalse(SocraticReplyFormatter.isRepeatedAssistantReply(example, staticSummary))
        assertTrue(explanation.contains("nhân với 1/2") || explanation.contains("dN/dt"))
        assertTrue(example.contains("hạt") && example.contains("chu kì"))
        assertFalse(example.startsWith("Định luật phóng xạ:"))
    }

    @Test
    fun magneticForceExplanationAndExampleUsePreciseTermsAndConcreteValues() {
        val explanation = SocraticReplyFormatter.quickActionReply(
            intent = SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE,
            nodeId = "MAG12_N2",
            nodeTitle = "Lực từ tác dụng lên đoạn dây dẫn mang dòng điện",
            concept = "quy tắc bàn tay trái",
            unitHint = "",
            activeProblemStatement = ""
        )
        val example = SocraticReplyFormatter.quickActionReply(
            intent = SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE,
            nodeId = "MAG12_N2",
            nodeTitle = "Lực từ tác dụng lên đoạn dây dẫn mang dòng điện",
            concept = "quy tắc bàn tay trái",
            unitHint = "",
            activeProblemStatement = ""
        )

        assertTrue(explanation.contains("F = BIl·sinθ"))
        assertTrue(explanation.contains("góc giữa vectơ cảm ứng từ B và chiều dòng điện"))
        assertTrue(explanation.contains("từ thông Φ = BS·cosα"))
        assertFalse(explanation.contains("lực từ thông", ignoreCase = true))
        assertTrue(example.contains("l = 0,2 m"))
        assertTrue(example.contains("I = 2 A"))
        assertTrue(example.contains("B = 0,5 T"))
        assertTrue(example.contains("vuông góc với chiều dòng điện"))
        assertEquals(1, example.count { it == '?' })
        assertTrue(
            SocraticReplyFormatter.isValidMagneticForceQuickActionReply(
                explanation,
                SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE
            )
        )
        assertTrue(
            SocraticReplyFormatter.isValidMagneticForceQuickActionReply(
                "Quy tắc bàn tay trái dùng để xác định chiều lực từ tác dụng lên dây dẫn mang dòng điện.",
                SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE
            )
        )
        assertFalse(
            SocraticReplyFormatter.isValidMagneticForceQuickActionReply(
                "Bàn tay trái giúp xác định chiều chuyển động của xe.",
                SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE
            )
        )
        assertTrue(
            SocraticReplyFormatter.isValidMagneticForceQuickActionReply(
                example,
                SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE
            )
        )
        assertFalse(
            SocraticReplyFormatter.isValidMagneticForceQuickActionReply(
                "Lực từ thông phụ thuộc vào độ vuông góc giữa hai yếu tố.",
                SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE
            )
        )
    }

    @Test
    fun multiTurnBalloonFlowAdvancesAfterDensityAnswerInsteadOfRepeatingQuestion() {
        val problem = "Một khinh khí cầu chứa không khí nóng ở 340 K, không khí ngoài ở 290 K. " +
            "Hãy xác định khối lượng tối đa của vỏ để cầu bay lên."
        val activeProblem = SocraticReplyFormatter.activeProblemStatement(
            priorLearnerMessages = listOf(problem, "Khí nóng nhẹ hơn không khí ngoài."),
            currentMessage = "Khí nóng nhẹ hơn không khí ngoài.",
            fallback = "Bài mẫu về khí lí tưởng"
        )
        val firstQuestion = SocraticReplyFormatter.stepOneReply(
            message = "cách giải?",
            problemContext = activeProblem,
            nodeId = "GAS12_N3"
        )!!
        val nextQuestion = SocraticReplyFormatter.finalizeNextPrompt(
            candidate = firstQuestion,
            activeProblemStatement = activeProblem,
            latestAnswer = "Khí nóng nhẹ hơn không khí ngoài.",
            nodeId = "GAS12_N3",
            tier = "T3_MICRO_STEP_REMEDIAL",
            hintCount = 2,
            recentTutorPrompts = listOf(firstQuestion)
        )

        assertTrue(activeProblem.contains("khối lượng tối đa của vỏ"))
        assertTrue(nextQuestion.contains("trọng lượng"))
        assertTrue(nextQuestion.contains("Lực đẩy"))
        assertEquals(1, nextQuestion.count { it == '?' })
        assertFalse(nextQuestion.contains("em vừa trả lời"))
        assertFalse(nextQuestion == firstQuestion)
    }

    @Test
    fun firstLawMultiTurnFlowConfirmsPartialAnswersAndNeverSpoilsTheResult() {
        val problem = "Người ta thực hiện công 120 J để nén một khối khí trong xi-lanh, " +
            "khí tỏa nhiệt lượng 40 J ra môi trường. Tính độ biến thiên nội năng."
        val history = mutableListOf<SocraticReplyFormatter.ConversationTurn>()

        fun reply(answer: String): String = SocraticReplyFormatter.finalizeNextPrompt(
            candidate = "Hệ đang xét là vật hay khối khí nào? Nhiệt độ mô tả trạng thái nhiệt ở mức nào?",
            activeProblemStatement = problem,
            latestAnswer = answer,
            nodeId = "TH12_N1",
            tier = "T1_ORIENTATION",
            hintCount = 0,
            recentTutorPrompts = history.filter { it.isTutor }.map { it.content },
            recentConversation = history
        )

        val firstAnswer = "cách giải?"
        val firstReply = reply(firstAnswer)
        assertTrue(firstReply.contains("ΔU = A + Q"))
        assertTrue(firstReply.contains("dấu"))
        assertConciseOnTopic(firstReply)
        history += SocraticReplyFormatter.ConversationTurn(false, firstAnswer)
        history += SocraticReplyFormatter.ConversationTurn(true, firstReply)

        val signsAnswer = "A nhận công nên dương, Q toả nhiệt nên âm?"
        assertTrue(SocraticReplyFormatter.isFirstLawProgressAnswer(problem, signsAnswer, "TH12_N1"))
        val signsReply = reply(signsAnswer)
        assertTrue(signsReply.contains("A > 0"))
        assertTrue(signsReply.contains("Q < 0"))
        assertTrue(signsReply.contains("A = +120 J"))
        assertTrue(signsReply.contains("Q = -40 J"))
        assertTrue(signsReply.contains("ΔU = A + Q"))
        assertConciseOnTopic(signsReply)
        history += SocraticReplyFormatter.ConversationTurn(false, signsAnswer)
        history += SocraticReplyFormatter.ConversationTurn(true, signsReply)

        val valuesAnswer = "đề bài cho 120j và 40j"
        assertTrue(SocraticReplyFormatter.isFirstLawProgressAnswer(problem, valuesAnswer, "TH12_N1"))
        val valuesReply = reply(valuesAnswer)
        assertTrue(valuesReply.contains("hai độ lớn"))
        assertTrue(valuesReply.contains("Gắn dấu"))
        assertTrue(valuesReply.contains("ΔU = A + Q"))
        assertConciseOnTopic(valuesReply)
    }

    @Test
    fun receivedWorkAndReleasedHeatAreRecognizedAsAnsweredDirections() {
        val problem = "Người ta thực hiện công 120 J để nén một khối khí trong xi-lanh, " +
            "khí tỏa nhiệt lượng 40 J ra môi trường. Tính độ biến thiên nội năng."
        val reply = SocraticReplyFormatter.firstLawProgressReply(
            problemContext = problem,
            latestAnswer = "nhận công toả nhiệt",
            nodeId = "TH12_N1",
            recentConversation = listOf(
                SocraticReplyFormatter.ConversationTurn(true, "A và Q mang dấu nào?")
            )
        )

        assertTrue(SocraticReplyFormatter.isFirstLawProgressAnswer(problem, "nhận công toả nhiệt", "TH12_N1"))
        assertTrue(reply!!.contains("A = +120 J"))
        assertTrue(reply.contains("Q = -40 J"))
        assertTrue(reply.contains("ΔU = A + Q"))
        assertEquals(1, reply.count { it == '?' })
    }

    @Test
    fun radioactiveExplainMoreFallbackExplainsVariablesAndEquivalentFormulaForms() {
        val reply = SocraticReplyFormatter.quickActionReply(
            intent = SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE,
            nodeId = "NUC12_N4",
            nodeTitle = "Hiện tượng phóng xạ",
            concept = "Công thức tính số hạt phóng xạ",
            unitHint = "",
            activeProblemStatement = "",
            latestUserQuestion = "Công thức tính số hạt phóng xạ",
            immediatelyPrecedingAssistantResponse =
                "N = N₀·2^(−t/T), trong đó N₀ là số hạt ban đầu."
        )

        assertTrue(reply.contains("N₀ là số hạt ban đầu"))
        assertTrue(reply.contains("N là số hạt chưa phân rã"))
        assertTrue(reply, reply.contains("N = N₀·2^(−t/T)"))
        assertTrue(reply.contains("N = N₀·e^(−λt)"))
        assertTrue(reply.contains("λ = ln2/T"))
        assertFalse(reply.contains("80 J"))
        assertFalse(reply.contains("chiều trao đổi năng lượng"))
    }

    private fun assertConciseOnTopic(reply: String) {
        val sentenceCount = reply.trim().split(Regex("""(?<=[.!?])\s+""")).size
        assertTrue("Reply must have at most 3 sentences: $reply", sentenceCount <= 3)
        assertTrue("Reply must stay on the first law: $reply", reply.contains("ΔU = A + Q"))
        assertFalse(reply.contains("80 J"))
        assertFalse(reply.contains("80j", ignoreCase = true))
        assertFalse(reply.contains("Hệ đang xét là vật hay khối khí nào"))
        assertFalse(reply.contains("Nhiệt độ mô tả trạng thái nhiệt"))
    }

    @Test
    fun firstLawProgressAcceptsMatchingMagnitudeFormattingButRejectsInventedValues() {
        val problem = "Khí nhận công 120 J và tỏa nhiệt lượng 40 J ra môi trường. Tính độ biến thiên nội năng."
        val history = listOf(
            SocraticReplyFormatter.ConversationTurn(true, "A và Q mang dấu nào?")
        )

        assertTrue(
            SocraticReplyFormatter.isFirstLawProgressAnswer(
                problem,
                "a = +120, q = -40",
                "TH12_N1",
                history
            )
        )
        assertTrue(
            SocraticReplyFormatter.isFirstLawProgressAnswer(
                problem,
                "Đề cho 120 và 40",
                "TH12_N1",
                history
            )
        )
        assertFalse(
            SocraticReplyFormatter.isFirstLawProgressAnswer(
                problem,
                "Đề cho 150 J và 30 J",
                "TH12_N1",
                history
            )
        )
    }

    @Test
    fun firstLawHintAsksForMissingDirectionInsteadOfAssumingSigns() {
        val reply = SocraticReplyFormatter.firstLawProgressReply(
            problemContext = "Khí trao đổi năng lượng bằng công và nhiệt. Tính ΔU = A + Q.",
            latestAnswer = "Em chưa rõ dấu",
            nodeId = "TH12_N1"
        )

        assertNotNull(reply)
        assertTrue(reply!!.contains("hệ nhận hay thực hiện công"))
        assertEquals(1, reply.count { it == '?' })
        assertFalse(reply.contains("A dương"))
        assertFalse(reply.contains("Q âm"))
    }
}
