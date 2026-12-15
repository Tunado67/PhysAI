package com.github.aiedu.data.engine

import com.github.aiedu.data.ResponseSource
import com.github.aiedu.data.TutorResponseValidation

object ConceptualQuestionHandler {
    fun hasDeterministicResponse(question: String): Boolean =
        isRightHandRuleTopic(question) || isMagneticFormulaQuestion(question)

    fun updateTurnMode(
        sessionState: SocraticSessionState,
        message: String,
        latestNonQuickActionLearnerMessage: String?,
        hasActiveNumericalProblem: Boolean,
        ruleCards: Collection<RagRuleCard> = emptyList(),
        isTopicFollowUp: Boolean? = null
    ) {
        if (isTopicFollowUp ?: SocraticReplyFormatter.isContextualFollowUp(message)) {
            if (sessionState.turnMode == SocraticTurnMode.CONCEPTUAL_QA) return
            val priorTopic = latestNonQuickActionLearnerMessage ?: return
            val matchedCard = matchRuleCard(priorTopic, ruleCards)
            if (isConceptualQuestion(priorTopic, hasActiveNumericalProblem, ruleCards)) {
                sessionState.turnMode = SocraticTurnMode.CONCEPTUAL_QA
                sessionState.activeConceptTopic = priorTopic
                sessionState.activeConceptRuleCard = matchedCard
            }
            return
        }

        val matchedCard = matchRuleCard(message, ruleCards)
        sessionState.turnMode = if (isConceptualQuestion(message, hasActiveNumericalProblem, ruleCards)) {
            SocraticTurnMode.CONCEPTUAL_QA
        } else {
            SocraticTurnMode.PROBLEM_SOLVING
        }
        if (sessionState.turnMode == SocraticTurnMode.CONCEPTUAL_QA) {
            sessionState.activeConceptTopic = message
            sessionState.activeConceptRuleCard = matchedCard
            sessionState.activeReferent = message
            sessionState.recentRelevantTurnIds.clear()
        } else {
            sessionState.activeConceptTopic = null
            sessionState.activeConceptRuleCard = null
            sessionState.activeReferent = null
        }
    }

    fun resetSocraticAttempt(sessionState: SocraticSessionState) {
        sessionState.currentTier = OnDeviceSocraticEngine.T1_ORIENTATION
        sessionState.hintsUsedOnIssue = 0
        sessionState.lastWasStruggling = false
    }

    fun isConceptualQuestion(
        message: String,
        hasActiveNumericalProblem: Boolean,
        ruleCards: Collection<RagRuleCard> = emptyList()
    ): Boolean {
        if (isRadioactiveDecayQuestion(message)) return true
        if (isMagneticFormulaQuestion(message)) return true
        if (hasActiveNumericalProblem) return false
        if (PhysicsTermResolver.resolve(message).isTemperatureKelvinContext &&
            !Regex("""\d""").containsMatchIn(message)
        ) {
            return true
        }
        val normalized = SocraticReplyFormatter.normalizeForIntent(message)
        return CONCEPTUAL_INTENTS.any(normalized::contains) ||
                "why" in normalized.split(' ') ||
                FIRST_LAW_TOPIC_MARKERS.any(normalized::contains) ||
                matchRuleCard(message, ruleCards) != null
    }

    fun matchRuleCard(question: String, ruleCards: Collection<RagRuleCard>): RagRuleCard? {
        if (question.isBlank()) return null
        val normalizedQuestion = normalizeConceptText(question)
        if (OUT_OF_GRAPH_CONCEPT_MARKERS.any(normalizedQuestion::contains)) {
            return null
        }
        if (isRadioactiveDecayQuestion(question)) {
            return ruleCards.firstOrNull { it.nodeId == "NUC12_N4" }
        }
        if (Regex("""\d""").containsMatchIn(question)) return null
        magneticNodeId(normalizedQuestion)?.let { nodeId ->
            return ruleCards.firstOrNull { it.nodeId == nodeId }
        }
        if (PhysicsTermResolver.resolve(question).isTemperatureKelvinContext) {
            val preferredNodeId = if ("nhiet dung rieng" in normalizedQuestion || "chuyen the" in normalizedQuestion) {
                "TH12_N2"
            } else {
                "GAS12_N1"
            }
            ruleCards.firstOrNull { it.nodeId == preferredNodeId }?.let { return it }
        }
        val queryTerms = normalizedQuestion.split(' ')
            .filter { it.length > 2 && it !in GENERIC_TOPIC_TERMS }
            .toSet()
        if (queryTerms.isEmpty()) return null

        return ruleCards.mapNotNull { card ->
            val searchableText = normalizeConceptText(
                listOf(card.title, card.summaryGdpt2018)
                    .plus(card.formulasAndUnits)
                    .plus(card.validityConditions)
                    .plus(card.commonTraps)
                    .joinToString(" ")
            )
            val cardTerms = searchableText.split(' ').toSet()
            val matches = queryTerms.count { it in cardTerms }
            val requiredMatches = if (queryTerms.size == 1) 1 else maxOf(2, (queryTerms.size * 0.6).toInt())
            val phraseMatch = normalizedQuestion in searchableText
            card.takeIf { phraseMatch || matches >= requiredMatches }
                ?.let { it to (matches + if (phraseMatch) queryTerms.size + 2 else 0) }
        }.maxByOrNull { it.second }?.first
    }

    fun relevantFacts(question: String, ruleCard: RagRuleCard?): List<String> {
        if (ruleCard == null) return emptyList()
        val facts = ruleCard.summaryGdpt2018
            .split(Regex("""(?<=[.!?])\s+"""))
            .map(String::trim)
            .filter(String::isNotBlank)
        if (isRadioactiveDecayQuestion(question)) {
            return facts.filter {
                val normalized = SocraticReplyFormatter.normalizeForIntent(it)
                "dinh luat phong xa" in normalized ||
                        "so hat da phan ra" in normalized ||
                        "chu ki ban ra" in normalized
            }.take(MAX_FACTS)
        }
        if (isBrownianQuestion(question)) {
            val brownianFact = facts.firstOrNull {
                "chuyen dong brown" in SocraticReplyFormatter.normalizeForIntent(it)
            }
            if (brownianFact != null) {
                if (!isBrownianThermalQuestion(question)) return listOf(brownianFact)
                val thermalFact = facts.firstOrNull {
                    "chuyen dong nhiet" in SocraticReplyFormatter.normalizeForIntent(it)
                }
                if (thermalFact != null) return listOf(thermalFact, brownianFact)
            }
        }
        if (isFirstLawQuestion(question)) {
            val lawFact = facts.firstOrNull {
                val normalized = SocraticReplyFormatter.normalizeForIntent(it)
                "δu" in normalized && "a" in normalized.split(' ') && "q" in normalized.split(' ')
            }
            val signFact = ruleCard.validityConditions.firstOrNull {
                "q > 0" in it.lowercase() && "a > 0" in it.lowercase()
            }
            return listOfNotNull(lawFact, signFact).take(MAX_FACTS)
        }
        val terms = SocraticReplyFormatter.normalizeForIntent(question)
            .split(' ')
            .filter { it.length > 2 }
            .toSet()
        val ranked = facts.mapIndexed { index, fact ->
            val factTerms = SocraticReplyFormatter.normalizeForIntent(fact)
                .split(' ')
                .toSet()
            Triple(fact, terms.count { it in factTerms }, index)
        }.filter { it.second > 0 }
            .sortedWith(compareByDescending<Triple<String, Int, Int>> { it.second }.thenBy { it.third })
            .take(MAX_FACTS)
            .map { it.first }
        return ranked.ifEmpty { facts.take(MAX_FACTS) }
    }

    fun fallbackReply(question: String, facts: List<String>): String {
        if (isRadioactiveDecayQuestion(question)) return RADIOACTIVE_DECAY_EXPLANATION
        if (isFirstLawQuestion(question)) return FIRST_LAW_EXPLANATION
        if (isRightHandRuleTopic(question)) return RIGHT_HAND_RULE_EXPLANATION
        if (isMagneticFormulaQuestion(question)) return MAGNETIC_FORMULAS_EXPLANATION
        if (isMagneticForceTopic(question, facts)) return MAGNETIC_FORCE_EXPLANATION
        if (!isBrownianQuestion(question)) return fallbackReply(facts)
        val brownianFact = facts.firstOrNull {
            "chuyen dong brown" in SocraticReplyFormatter.normalizeForIntent(it)
        }
            ?: "Chuyển động Brown là chuyển động hỗn loạn của các hạt nhỏ lơ lửng trong chất lỏng hoặc chất khí, do các phân tử môi trường va chạm không cân bằng."
        if (isBrownianThermalQuestion(question)) {
            val thermalFact = facts.firstOrNull {
                "chuyen dong nhiet" in SocraticReplyFormatter.normalizeForIntent(it)
            } ?: "Chuyển động nhiệt là chuyển động hỗn loạn không ngừng của các phân tử, nguyên tử cấu tạo nên vật."
            return "$thermalFact $brownianFact Ví dụ: hạt phấn hoa lơ lửng trong giọt nước rung lắc dưới kính hiển vi vì các phân tử nước va chạm không cân bằng; khi đun nóng, các phân tử nước chuyển động nhanh hơn."
        }
        return "Chuyển động Brown là chuyển động hỗn loạn của các hạt nhỏ lơ lửng trong chất lỏng hoặc chất khí. " +
                "Nguyên nhân là các phân tử môi trường va chạm không cân bằng vào hạt từ nhiều phía, làm hạt liên tục đổi hướng. " +
                "Ví dụ: hạt phấn hoa lơ lửng trong nước chuyển động giật cục dưới kính hiển vi."
    }

    fun sanitizeConceptualReply(
        question: String,
        generated: String?,
        facts: List<String>,
        fallback: String,
        intent: SocraticReplyFormatter.ConversationIntent =
            SocraticReplyFormatter.classifyConversationIntent(question)
    ): String = sanitizeConceptualReplyWithProvenance(
        question = question,
        intent = intent,
        generated = generated,
        facts = facts,
        fallback = fallback,
        candidateSource = ResponseSource.UNKNOWN,
        fallbackSource = ResponseSource.RULE_BASED
    ).text

    fun sanitizeConceptualReplyWithProvenance(
        question: String,
        intent: SocraticReplyFormatter.ConversationIntent =
            SocraticReplyFormatter.classifyConversationIntent(question),
        generated: String?,
        facts: List<String>,
        fallback: String,
        candidateSource: ResponseSource,
        fallbackSource: ResponseSource,
        turnContext: com.github.aiedu.data.TurnExecutionContext? = null
    ): TutorResponseValidation {
        val safeFallback = when {
            isRadioactiveDecayQuestion(question) -> RADIOACTIVE_DECAY_EXPLANATION
            isFirstLawQuestion(question) -> FIRST_LAW_EXPLANATION
            else -> fallbackReply(question, facts).ifBlank { fallback }
        }
        if (isRadioactiveDecayQuestion(question) || isFirstLawQuestion(question)) {
            return TutorResponseValidator.validateWithProvenance(
                question = question,
                intent = intent,
                candidate = generated,
                candidateSource = candidateSource,
                previousAssistantReply = "",
                fallback = safeFallback,
                fallbackSource = fallbackSource,
                turnContext = turnContext
            )
        }
        if (isRightHandRuleTopic(question)) return ruleBasedReply(RIGHT_HAND_RULE_EXPLANATION)
        if (isMagneticFormulaQuestion(question)) return ruleBasedReply(MAGNETIC_FORMULAS_EXPLANATION)
        val isMagneticForce = isMagneticForceTopic(question, facts)
        val topicFallback = if (isMagneticForce) {
            MAGNETIC_FORCE_EXPLANATION
        } else {
            safeFallback
        }
        val rawCandidate = TutorResponseSanitizer.stripReasoningBlocks(generated)
            ?: return fallbackValidation(topicFallback, fallbackSource, "empty_or_reasoning_only_output")
        val sanitized = TutorResponseSanitizer.sanitizeWithProvenance(
            raw = rawCandidate,
            fallback = topicFallback,
            candidateSource = candidateSource,
            fallbackSource = fallbackSource
        )
        if (sanitized.fallbackActivated) return sanitized
        val candidate = sanitized.text
        if (hasLowQualityFragment(candidate)) {
            return fallbackValidation(topicFallback, fallbackSource, "low_quality_conceptual_fragment")
        }
        if (isMagneticTopic(question) && hasThermalContent(candidate)) {
            return fallbackValidation(topicFallback, fallbackSource, "unrelated_thermal_content")
        }
        if (
            isMagneticForce &&
            !SocraticReplyFormatter.isValidMagneticForceQuickActionReply(
                candidate,
                SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE
            )
        ) {
            return fallbackValidation(topicFallback, fallbackSource, "invalid_magnetic_force_response")
        }
        return TutorResponseValidator.validateWithProvenance(
            question = question,
            intent = intent,
            candidate = candidate,
            candidateSource = sanitized.source,
            previousAssistantReply = "",
            fallback = topicFallback,
            fallbackSource = fallbackSource,
            turnContext = turnContext
        )
    }

    private fun ruleBasedReply(text: String) = TutorResponseValidation(
        text = text,
        source = ResponseSource.RULE_BASED,
        candidateAccepted = false,
        fallbackActivated = false,
        rejectionReason = "deterministic_rule_response"
    )

    private fun repeatedReplyRecovery(text: String) = TutorResponseValidation(
        text = text,
        source = ResponseSource.RULE_BASED,
        candidateAccepted = false,
        fallbackActivated = false,
        rejectionReason = "repeated_assistant_reply_recovered"
    )

    private fun fallbackValidation(text: String, source: ResponseSource, reason: String) = TutorResponseValidation(
        text = text,
        source = source,
        candidateAccepted = false,
        fallbackActivated = source == ResponseSource.FALLBACK,
        rejectionReason = reason
    )

    fun avoidRepeatedReply(
        question: String,
        reply: String,
        previousAssistantReply: String?,
        intent: SocraticReplyFormatter.ConversationIntent =
            SocraticReplyFormatter.classifyConversationIntent(question),
        facts: List<String> = emptyList()
    ): String = avoidRepeatedReplyWithProvenance(
        question = question,
        reply = reply,
        previousAssistantReply = previousAssistantReply,
        intent = intent,
        facts = facts,
        responseSource = ResponseSource.UNKNOWN
    ).text

    fun avoidRepeatedReplyWithProvenance(
        question: String,
        reply: String,
        previousAssistantReply: String?,
        intent: SocraticReplyFormatter.ConversationIntent =
            SocraticReplyFormatter.classifyConversationIntent(question),
        facts: List<String> = emptyList(),
        responseSource: ResponseSource
    ): TutorResponseValidation {
        if (!SocraticReplyFormatter.isRepeatedAssistantReply(reply, previousAssistantReply.orEmpty())) {
            return TutorResponseValidation(
                text = reply,
                source = responseSource,
                candidateAccepted = responseSource != ResponseSource.FALLBACK,
                fallbackActivated = responseSource == ResponseSource.FALLBACK
            )
        }
        val previous = previousAssistantReply.orEmpty()
        val normalizedPrevious = normalizeConceptText(previous)
        val unseenFact = facts.firstOrNull { fact ->
            val normalizedFact = normalizeConceptText(fact)
            normalizedFact.isNotBlank() &&
                    normalizedFact !in normalizedPrevious &&
                    !SocraticReplyFormatter.isRepeatedAssistantReply(fact, previous)
        }
        if (unseenFact != null && intent == SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE) {
            return repeatedReplyRecovery(unseenFact)
        }
        if (isMagneticFormulaQuestion(question)) {
            val followUp = MAGNETIC_FORMULA_FOLLOW_UPS.firstOrNull {
                normalizeConceptText(it) !in normalizedPrevious
            }
            if (followUp != null) return repeatedReplyRecovery(followUp)
        }
        val normalizedQuestion = normalizeConceptText(question)
        val replacement = when {
            isBrownianThermalQuestion(question) -> when (intent) {
                SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE ->
                    "Nhìn sâu hơn vào cơ chế: các phân tử nước va chạm hạt lơ lửng từ mọi phía; chênh lệch va chạm tức thời làm hạt đổi hướng."

                SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE ->
                    "Ví dụ: hạt phấn hoa lơ lửng trong nước chuyển động giật cục vì các phân tử nước va chạm không cân bằng; chuyển động của phân tử nước là chuyển động nhiệt."

                SocraticReplyFormatter.ConversationIntent.WHY_QUESTION ->
                    "Các phân tử chất lỏng chuyển động nhiệt và va chạm liên tục với hạt lơ lửng. Va chạm không cân bằng theo từng thời điểm khiến hạt liên tục đổi hướng."

                SocraticReplyFormatter.ConversationIntent.REPEAT_EXPLANATION ->
                    "Nói ngắn gọn: phân tử nước va vào hạt nhỏ không đều từ các phía, làm hạt rung lắc; phân tử nước cũng đang chuyển động nhiệt."

                else ->
                    "Cụ thể, hạt nhỏ là vật ta quan sát; các phân tử môi trường va chạm vào nó và gây chuyển động Brown."
            }

            intent == SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE ->
                if (
                    listOf("nguyen li 1", "nguyen ly 1", "nhiet dong luc hoc", "first law", "delta u")
                        .any(normalizedQuestion::contains)
                ) {
                    "Khí bị nén nên nhận A = +120 J, đồng thời tỏa nhiệt Q = −40 J. Từ ΔU = A + Q, nội năng tăng ΔU = +80 J."
                } else {
                    "Ví dụ cụ thể cho $question: xác định điều kiện ban đầu, đại lượng thay đổi và hệ quả vật lí; sau đó đối chiếu với quy tắc vừa nêu."
                }

            intent == SocraticReplyFormatter.ConversationIntent.WHY_QUESTION ->
                "Nguyên nhân là quá trình vật lí làm thay đổi đại lượng trong câu hỏi; hãy lần theo tác động trực tiếp trước khi xét hệ quả."

            intent == SocraticReplyFormatter.ConversationIntent.GIVE_HINT ->
                "Gợi ý: tách hiện tượng thành điều kiện ban đầu, tác động vật lí và kết quả quan sát được; bắt đầu từ tác động trực tiếp."

            intent == SocraticReplyFormatter.ConversationIntent.COMPARE ->
                "So sánh theo hai trục: nội dung vật lí giống nhau và khác nhau, sau đó nêu ý nghĩa của sự phân biệt đó."

            intent == SocraticReplyFormatter.ConversationIntent.CHECK_UNDERSTANDING ->
                "Để tự kiểm tra, hãy nêu bằng lời mối liên hệ chính của chủ đề và một điều kiện cần để áp dụng."

            intent == SocraticReplyFormatter.ConversationIntent.REPEAT_EXPLANATION ->
                "Nói theo cách khác: hãy tách ý chính thành nguyên nhân, quá trình xảy ra và kết quả; mỗi phần chỉ cần một câu ngắn."

            intent == SocraticReplyFormatter.ConversationIntent.CLARIFY_PREVIOUS_ANSWER ->
                "Cụ thể hơn, ý cốt lõi là phân biệt nguyên nhân trực tiếp với hiện tượng quan sát được; hai điều đó liên quan nhưng không đồng nhất."

            else -> unseenFact
                ?: "Mình sẽ diễn đạt lại ý này theo một cách khác, tập trung vào nguyên nhân và hệ quả vật lí."
        }
        val finalReplacement = if (SocraticReplyFormatter.isRepeatedAssistantReply(replacement, previous)) {
            "Để thầy/cô hỗ trợ đúng trọng tâm hơn, em đang muốn hỏi thêm về bước biến đổi, đơn vị hay ví dụ áp dụng nào?"
        } else {
            replacement
        }
        return repeatedReplyRecovery(finalReplacement)
    }

    fun buildPrompt(
        question: String,
        facts: List<String>,
        retrievedKnowledge: String = "",
        conversationHistory: List<SocraticReplyFormatter.ConversationTurn> = emptyList(),
        intent: SocraticReplyFormatter.ConversationIntent =
            SocraticReplyFormatter.classifyConversationIntent(question),
        broadTopic: String? = null,
        semanticConceptId: String? = null,
        activeReferent: String? = null,
        previousQuestion: String? = null,
        previousAssistantExplanation: String? = null,
        latestUserQuestion: String = question
    ): String = buildString {
        appendLine("Ý định phản hồi: ${intent.name}")
        broadTopic?.takeIf(String::isNotBlank)?.let { appendLine("CURRENT TOPIC: $it") }
        semanticConceptId?.takeIf(String::isNotBlank)?.let { appendLine("CURRENT CONCEPT: ${it.uppercase()}") }
        activeReferent?.takeIf(String::isNotBlank)?.let { appendLine("CURRENT REFERENT: $it") }
        previousQuestion?.takeIf { it.isNotBlank() && it != latestUserQuestion }?.let {
            appendLine("PREVIOUS QUESTION: ${it.trim().take(300)}")
        }
        previousAssistantExplanation?.takeIf(String::isNotBlank)?.let {
            appendLine("PREVIOUS EXPLANATION: ${it.trim().take(320)}")
        }
        appendLine("CURRENT QUESTION: ${latestUserQuestion.trim().take(400)}")
        if (!semanticConceptId.isNullOrBlank() || !activeReferent.isNullOrBlank()) {
            val targetLabel = semanticConceptId?.uppercase() ?: activeReferent.orEmpty()
            appendLine("INSTRUCTION: Continue answering about $targetLabel. Do not switch to another unrelated concept.")
        }
        appendLine("Chủ đề đang hoạt động: ${activeReferent?.takeIf(String::isNotBlank) ?: question}")
        appendLine("Câu hỏi mới nhất của em: $latestUserQuestion")
        if (conversationHistory.isNotEmpty()) {
            appendLine("Lịch sử liên quan của chủ đề hiện tại:")
            conversationHistory.takeLast(6).forEach { turn ->
                appendLine("${if (turn.isTutor) "Gia sư" else "Học sinh"}: ${turn.content.trim().take(240)}")
            }
        }
        if (facts.isNotEmpty()) {
            appendLine("Thông tin từ thẻ kiến thức liên quan:")
            facts.take(MAX_FACTS).forEach { appendLine(it) }
        }
        if (retrievedKnowledge.isNotBlank()) {
            appendLine("Thông tin RAG liên quan:")
            appendLine(retrievedKnowledge.trim().take(900))
        }
        if (facts.isEmpty() && retrievedKnowledge.isBlank()) {
            appendLine(
                "Chủ đề này chưa có dữ kiện SGK/KG trong tư liệu cục bộ. " +
                        "Không bịa trích dẫn hay số trang SGK. Nếu bổ sung kiến thức vật lí phổ thông, " +
                        "ghi rõ 'Kiến thức mở rộng:'; nếu không đủ cơ sở, hãy nêu rõ tư liệu hiện có chưa đề cập hoặc hỏi lại."
            )
        }
        if (isBrownianQuestion(question)) {
            appendLine(
                "Với chuyển động Brown, nêu định nghĩa, giải thích rõ các phân tử chất lỏng hoặc chất khí va chạm " +
                        "không cân bằng vào hạt nhỏ lơ lửng khiến hạt đổi hướng, rồi cho ví dụ hạt phấn hoa trong nước. " +
                        "Đây là yêu cầu nội dung; không chép lại chỉ dẫn này."
            )
        }
        when (intent) {
            SocraticReplyFormatter.ConversationIntent.WHY_QUESTION ->
                appendLine("Tập trung trả lời nguyên nhân trực tiếp của câu hỏi hiện tại.")

            SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE ->
                appendLine("Đưa một ví dụ cụ thể gắn với câu hỏi hiện tại.")

            SocraticReplyFormatter.ConversationIntent.COMPARE ->
                appendLine("Nêu rõ điểm giống, điểm khác và ý nghĩa vật lí; không giải thích một khái niệm đơn lẻ.")

            SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE ->
                appendLine("Bổ sung một ý giải thích mới, không lặp lại câu trả lời trước.")

            else -> Unit
        }
        if (isMagneticForceTopic(question, facts)) {
            appendLine(
                "Với MAG12_N2, nêu rõ F = BIl·sinθ và θ là góc giữa vectơ cảm ứng từ B với chiều dòng điện. " +
                        "Phân biệt lực từ với từ thông Φ = BS·cosα; tuyệt đối không viết cụm “lực từ thông”."
            )
        }
        if (isRightHandRuleTopic(question)) {
            appendLine(
                "Với quy tắc nắm tay phải, giải thích trong hai câu: dây thẳng (ngón cái theo I, " +
                        "ngón khum chỉ chiều B); ống dây (ngón khum theo dòng điện, ngón cái chỉ cực Bắc " +
                        "và chiều B bên trong)."
            )
        }
        PhysicsTermResolver.resolve(question).promptGuidance?.let { guidance ->
            appendLine(guidance)
        }
    }

    fun fallbackReply(facts: List<String>): String =
        facts.take(MAX_FACTS).joinToString("\n") { "• $it" }
            .ifBlank { "Mình chưa tìm thấy thông tin phù hợp trong tư liệu hiện có." }

    private fun isBrownianQuestion(question: String): Boolean =
        "brown" in SocraticReplyFormatter.normalizeForIntent(question)

    private fun isBrownianThermalQuestion(question: String): Boolean {
        val normalized = SocraticReplyFormatter.normalizeForIntent(question)
        return "brown" in normalized && "nhiet" in normalized &&
                ("chuyen dong" in normalized || "phan biet" in normalized || "so sanh" in normalized)
    }

    private fun isFirstLawQuestion(question: String): Boolean {
        val normalized = SocraticReplyFormatter.normalizeForIntent(question)
        return FIRST_LAW_TOPIC_MARKERS.any(normalized::contains) &&
                !listOf(
                    "nguyen li 2", "nguyen ly 2", "nguyen li ii", "nguyen ly ii",
                    "nguyen li thu hai", "nguyen ly thu hai",
                    "nguyen tac 2", "second law"
                ).any(normalized::contains)
    }

    private fun isRadioactiveDecayQuestion(question: String): Boolean {
        val normalized = normalizeConceptText(question)
        return RADIOACTIVE_DECAY_MARKERS.any(normalized::contains)
    }

    private fun isMagneticForceTopic(question: String, facts: List<String>): Boolean {
        val normalized = SocraticReplyFormatter.normalizeForIntent(question)
        return "ban tay trai" in normalized ||
                ("luc tu" in normalized && ("day dan" in normalized || "dong dien" in normalized)) ||
                facts.any { it.contains("F = BIl", ignoreCase = true) }
    }

    private fun isMagneticTopic(question: String): Boolean =
        magneticNodeId(question) != null

    private fun isMagneticFormulaQuestion(question: String): Boolean {
        val normalized = SocraticReplyFormatter.normalizeForIntent(question)
        return isMagneticTopic(question) && "cong thuc" in normalized
    }

    private fun magneticNodeId(question: String): String? {
        val normalized = SocraticReplyFormatter.normalizeForIntent(question)
        return when {
            "luc lorentz" in normalized -> "MAG12_N3"
            listOf(
                "dinh luat faraday", "dinh luat lenz", "suat dien dong cam ung", "faraday", "lenz"
            ).any(normalized::contains) -> "MAG12_N5"

            listOf("tu thong", "cam ung dien tu").any(normalized::contains) -> "MAG12_N4"
            listOf("luc tu", "luc ampe").any(normalized::contains) -> "MAG12_N2"
            listOf("tu truong", "cam ung tu").any(normalized::contains) -> "MAG12_N1"
            else -> null
        }
    }

    private fun hasThermalContent(reply: String): Boolean {
        val normalized = SocraticReplyFormatter.normalizeForIntent(reply)
        return "brown" in normalized ||
                "chuyen dong nhiet" in normalized ||
                "nhiet luong" in normalized ||
                Regex("""\b[QA]\s*>\s*0\b""").containsMatchIn(reply)
    }

    private fun isRightHandRuleTopic(question: String): Boolean =
        "nam tay phai" in SocraticReplyFormatter.normalizeForIntent(question)

    private fun hasLowQualityFragment(reply: String): Boolean {
        val normalized = SocraticReplyFormatter.normalizeForIntent(reply)
        return "cau hoi:" in normalized ||
                "ban hieu chua" in normalized ||
                "hat nho roi vao nuoc chay" in normalized ||
                "minh tiep tuc tu y vua roi nhe" in normalized ||
                "xet dai luong nao tiep theo" in normalized
    }

    private fun normalizeConceptText(value: String): String =
        SocraticReplyFormatter.normalizeForIntent(value)
            .replace(Regex("""\blen\s+xo\b"""), "lenz")

    private const val MAX_FACTS = 2
    private const val RIGHT_HAND_RULE_EXPLANATION =
        "Với dây dẫn thẳng, đặt ngón cái theo chiều dòng điện quy ước I; các ngón tay khum quanh dây chỉ chiều đường sức từ B. " +
                "Với ống dây, khum các ngón theo chiều dòng điện qua các vòng dây; ngón cái chỉ cực Bắc và chiều của B bên trong ống dây."
    private const val MAGNETIC_FORCE_EXPLANATION =
        "Độ lớn lực từ tác dụng lên đoạn dây thẳng dài l mang dòng điện I trong từ trường đều là " +
                "F = BIl·sinθ, với θ là góc giữa vectơ cảm ứng từ B và chiều dòng điện. " +
                "Quy tắc bàn tay trái xác định chiều của lực từ; từ thông là đại lượng khác, Φ = BS·cosα."
    private const val MAGNETIC_FORMULAS_EXPLANATION =
        "Các công thức thường gặp liên quan đến từ trường:\n" +
                "• Dây dẫn thẳng dài l mang dòng I trong từ trường đều: F = BIl·sinθ; θ là góc giữa chiều dòng điện và B.\n" +
                "• Điện tích q chuyển động tốc độ v trong từ trường đều: F = |q|vB·sinθ; θ là góc giữa v và B.\n" +
                "• Từ thông qua diện tích S: Φ = BS·cosα; α là góc giữa B và pháp tuyến của mặt diện tích.\n" +
                "• Cuộn dây N vòng: e_c = −N·ΔΦ/Δt (suất điện động cảm ứng trung bình)."
    private const val RADIOACTIVE_DECAY_EXPLANATION =
        "Số hạt chưa phân rã còn lại tại thời điểm t được tính bằng N = N₀·2^(−t/T) = N₀·e^(−λt). " +
                "N₀ là số hạt ban đầu, N là số hạt còn lại sau thời gian t; T là chu kì bán rã, tức thời gian để số hạt còn một nửa. " +
                "λ là hằng số phân rã, với λ = ln2/T. " +
                "Khi dùng t/T, t và T phải cùng đơn vị; trong e^(−λt), tích λt không có đơn vị."
    private const val FIRST_LAW_EXPLANATION =
        "Nguyên lí I nhiệt động lực học: ΔU = A + Q, trong đó ΔU là độ biến thiên nội năng, A là công hệ nhận và Q là nhiệt lượng hệ nhận. " +
                "Theo quy ước dấu, A > 0 khi hệ nhận công và A < 0 khi hệ thực hiện công; Q > 0 khi hệ nhận nhiệt và Q < 0 khi hệ truyền nhiệt ra ngoài."
    private val FIRST_LAW_TOPIC_MARKERS = listOf(
        "nguyen li 1", "nguyen ly 1", "nguyen li i", "nguyen ly i",
        "nguyen li thu nhat", "nguyen ly thu nhat",
        "nguyen tac 1", "first law", "delta u"
    )
    private val MAGNETIC_FORMULA_FOLLOW_UPS = listOf(
        "Kiểm tra góc: θ trong công thức lực từ lên dây được đo giữa chiều dòng điện và vectơ B.",
        "Đối chiếu góc α của Φ = BS·cosα: góc này được đo với pháp tuyến của mặt diện tích.",
        "Em muốn thử áp dụng công thức lực từ lên dây, lực Lorentz hay tính từ thông trước?"
    )
    private val GENERIC_TOPIC_TERMS = setOf(
        "quy", "tac", "dinh", "luat", "hien", "tuong", "chuyen", "dong",
        "la", "gi", "the", "nao", "nhu", "cua", "ve", "va", "mot", "nguyen", "ly",
        "nhung", "luu", "dung", "khi", "biet", "hieu"
    )
    private val CONCEPTUAL_INTENTS = listOf(
        "phan biet",
        "so sanh",
        "la gi",
        "la nhu the nao",
        "tai sao",
        "vi sao",
        "khac nhau the nao",
        "khac nhau gi",
        "co phai",
        "luu y",
        "quy uoc"
    )
    private val RADIOACTIVE_DECAY_MARKERS = listOf(
        "phong xa", "so hat phong xa con lai", "so hat nhan phong xa con lai",
        "so hat con lai do phong xa", "so hat con lai", "so hat nhan con lai",
        "hang so phan ra", "chu ki ban ra", "chu ky ban ra", "phan ra phong xa"
    )
    private val OUT_OF_GRAPH_CONCEPT_MARKERS = listOf(
        "quang dien", "hieu ung quang dien", "hien tuong quang dien",
        "gioi han quang dien", "cong thoat", "photon"
    )
}
