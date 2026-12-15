package com.github.aiedu.data.engine

import java.text.Normalizer

import com.github.aiedu.data.ResponseSource
import com.github.aiedu.data.TutorResponseValidation

object SocraticReplyFormatter {
    data class ConversationTurn(
        val isTutor: Boolean,
        val content: String
    )

    enum class QuickActionIntent {
        EXPLAIN_MORE,
        GIVE_EXAMPLE,
        CHECK_UNITS,
        SLOW_DOWN
    }

    enum class ConversationIntent {
        NEW_QUESTION,
        EXPLAIN_MORE,
        GIVE_EXAMPLE,
        COMPARE,
        WHY_QUESTION,
        GIVE_HINT,
        CHECK_UNDERSTANDING,
        CHECK_UNITS,
        SOLVE_PROBLEM,
        REPEAT_EXPLANATION,
        CLARIFY_PREVIOUS_ANSWER
    }

    fun isSolveRequest(message: String): Boolean {
        val normalized = normalize(message.substringBefore('\n').substringBefore('['))
        return normalized in DIRECT_SOLVE_REQUESTS || SOLVE_REQUESTS.any(normalized::contains)
    }

    fun hasActiveNumericalProblem(
        priorLearnerMessages: List<String>,
        latestTutorPrompt: String? = null
    ): Boolean {
        val latestProblem = priorLearnerMessages.lastOrNull(::isNumericalProblemStatement) ?: return false
        if (priorLearnerMessages.lastOrNull() == latestProblem) return true
        val normalizedTutorPrompt = normalize(latestTutorPrompt.orEmpty())
        return '?' in latestTutorPrompt.orEmpty() &&
                NUMERICAL_TUTOR_CUES.any(normalizedTutorPrompt::contains)
    }

    internal fun normalizeForIntent(value: String): String = normalize(value)

    fun isTrivialOrEchoedReply(candidate: String, studentMessage: String = ""): Boolean {
        val withoutAcknowledgment = normalize(candidate)
            .replace(ACKNOWLEDGMENT_PREFIX, "")
            .trim()
        val replyWords = withoutAcknowledgment.split(' ').filter { it.length > 1 }
        if (replyWords.size <= 2) return true

        val studentWords = normalize(studentMessage)
            .split(' ')
            .filter { it.length > 1 }
            .toSet()
        if (studentWords.isEmpty() || replyWords.size > studentWords.size + 2) return false
        val overlap = replyWords.count { it in studentWords }.toDouble() / replyWords.size
        return replyWords.size >= 3 && overlap >= 0.85
    }

    fun classifyConversationIntent(message: String): ConversationIntent {
        val normalized = normalize(message.substringBefore('\n').substringBefore('['))
        val words = normalized.split(' ').filter(String::isNotBlank).toSet()
        return when {
            normalized in setOf("more", "again") -> ConversationIntent.EXPLAIN_MORE
            normalized in setOf("kiem tra", "check") -> ConversationIntent.CHECK_UNITS
            normalized in DIRECT_SOLVE_REQUESTS -> ConversationIntent.SOLVE_PROBLEM
            matchesAny(normalized, words, SOLVE_INTENT_MARKERS) ->
                ConversationIntent.SOLVE_PROBLEM

            matchesAny(normalized, words, COMPARE_MARKERS) ->
                ConversationIntent.COMPARE

            matchesAny(normalized, words, WHY_MARKERS) ->
                ConversationIntent.WHY_QUESTION

            matchesAny(normalized, words, GIVE_EXAMPLE_MARKERS) ->
                ConversationIntent.GIVE_EXAMPLE

            matchesAny(normalized, words, EXPLAIN_MORE_MARKERS) ->
                ConversationIntent.EXPLAIN_MORE

            matchesAny(normalized, words, GIVE_HINT_MARKERS) ->
                ConversationIntent.GIVE_HINT

            matchesAny(normalized, words, CHECK_UNITS_MARKERS) ->
                ConversationIntent.CHECK_UNITS

            matchesAny(normalized, words, CHECK_UNDERSTANDING_MARKERS) ->
                ConversationIntent.CHECK_UNDERSTANDING

            matchesAny(normalized, words, REPEAT_EXPLANATION_MARKERS) ->
                ConversationIntent.REPEAT_EXPLANATION

            matchesAny(normalized, words, CLARIFY_PREVIOUS_ANSWER_MARKERS) ->
                ConversationIntent.CLARIFY_PREVIOUS_ANSWER

            isSolveRequest(message) -> ConversationIntent.SOLVE_PROBLEM
            else -> ConversationIntent.NEW_QUESTION
        }
    }

    fun quickActionIntent(message: String): QuickActionIntent? =
        quickActionIntent(classifyConversationIntent(message))

    fun quickActionIntent(intent: ConversationIntent): QuickActionIntent? =
        when (intent) {
            ConversationIntent.EXPLAIN_MORE,
            ConversationIntent.WHY_QUESTION,
            ConversationIntent.CLARIFY_PREVIOUS_ANSWER -> QuickActionIntent.EXPLAIN_MORE

            ConversationIntent.GIVE_EXAMPLE -> QuickActionIntent.GIVE_EXAMPLE
            ConversationIntent.GIVE_HINT,
            ConversationIntent.CHECK_UNDERSTANDING,
            ConversationIntent.REPEAT_EXPLANATION -> QuickActionIntent.SLOW_DOWN

            ConversationIntent.CHECK_UNITS -> QuickActionIntent.CHECK_UNITS
            ConversationIntent.COMPARE -> null
            ConversationIntent.NEW_QUESTION,
            ConversationIntent.SOLVE_PROBLEM -> null
        }

    fun isConversationalCommand(message: String): Boolean =
        classifyConversationIntent(message) != ConversationIntent.NEW_QUESTION

    fun isContextualFollowUp(message: String): Boolean {
        val intent = classifyConversationIntent(message)
        if (intent == ConversationIntent.NEW_QUESTION) return false
        val normalized = normalize(message.substringBefore('\n').substringBefore('['))
        val intentMarkers = (
                EXPLAIN_MORE_MARKERS + GIVE_EXAMPLE_MARKERS + WHY_MARKERS + GIVE_HINT_MARKERS +
                        CHECK_UNDERSTANDING_MARKERS + CHECK_UNITS_MARKERS + REPEAT_EXPLANATION_MARKERS +
                        CLARIFY_PREVIOUS_ANSWER_MARKERS + SOLVE_INTENT_MARKERS + COMPARE_MARKERS
                ).distinct().sortedByDescending(String::length)
        val remaining = intentMarkers.fold(normalized) { text, marker ->
            text.replace(Regex("""\b${Regex.escape(marker)}\b"""), " ")
        }
        val meaningfulWords = remaining.split(' ').filter { word ->
            word.length > 2 && word !in FOLLOW_UP_FILLER_WORDS
        }
        return meaningfulWords.isEmpty()
    }

    fun shouldAssessStudentAttempt(message: String): Boolean =
        classifyConversationIntent(message) == ConversationIntent.NEW_QUESTION

    private fun matchesAny(normalized: String, words: Set<String>, markers: List<String>): Boolean =
        markers.any { marker ->
            if (' ' in marker) normalized.contains(marker) else marker in words
        }

    fun quickActionReply(
        intent: QuickActionIntent,
        nodeId: String,
        nodeTitle: String,
        concept: String,
        unitHint: String,
        activeProblemStatement: String,
        sessionId: String = "",
        latestUserQuestion: String = concept,
        immediatelyPrecedingAssistantResponse: String = "",
        recentAssistantMessages: List<String> = emptyList(),
        conversationIntent: ConversationIntent = when (intent) {
            QuickActionIntent.EXPLAIN_MORE -> ConversationIntent.EXPLAIN_MORE
            QuickActionIntent.GIVE_EXAMPLE -> ConversationIntent.GIVE_EXAMPLE
            QuickActionIntent.CHECK_UNITS -> ConversationIntent.CHECK_UNITS
            QuickActionIntent.SLOW_DOWN -> ConversationIntent.GIVE_HINT
        }
    ): String {
        val activeTopic = latestUserQuestion.ifBlank { concept }
        val keyConcept = activeTopic.trim().take(220).trimEnd('.', ' ', '\n')
            .ifBlank { "Mình tập trung vào chủ đề $nodeTitle." }
        val normalizedTopic = normalize("$concept $activeProblemStatement $activeTopic")
        val isBrownianAndThermalMotion =
            "chuyen dong brown" in normalizedTopic || ("brown" in normalizedTopic && "nhiet" in normalizedTopic)
        val isSecondLawThermodynamicsTopic = listOf(
            "nguyen li ii", "nguyen ly ii", "nguyen li thu hai", "nguyen ly thu hai",
            "second law"
        ).any(normalizedTopic::contains)
        val isFirstLawThermodynamicsTopic = !isSecondLawThermodynamicsTopic && listOf(
            "nguyen li 1", "nguyen ly 1", "nguyen li i", "nguyen ly i",
            "nguyen tac 1", "nguyen ly thu nhat",
            "nguyen li thu nhat", "first law", "delta u"
        ).any(normalizedTopic::contains)
        val isRadioactiveDecay = nodeId == "NUC12_N4" || listOf(
            "phong xa", "so hat con lai", "so hat nhan con lai", "hang so phan ra",
            "chu ki ban ra", "chu ky ban ra"
        ).any(normalizedTopic::contains)
        val isLeftHandRule =
            "ban tay trai" in normalizedTopic || "quy tac ban tay trai" in normalizedTopic
        val isMagneticForceOnConductor = nodeId == "MAG12_N2"
        val recentReplies = (recentAssistantMessages + immediatelyPrecedingAssistantResponse)
            .filter(String::isNotBlank)
        val conversationStyleReply = conversationStyleReply(
            conversationIntent = conversationIntent,
            concept = keyConcept,
            normalizedTopic = normalizedTopic,
            activeProblemStatement = activeProblemStatement,
            previousExplanation = immediatelyPrecedingAssistantResponse,
            recentReplies = recentReplies
        )
        if (conversationStyleReply != null) return conversationStyleReply
        val checkQuestion = when {
            isRadioactiveDecay ->
                "Sau một chu kì bán rã, số hạt chưa phân rã còn lại bằng bao nhiêu phần ban đầu?"

            isMagneticForceOnConductor ->
                "Với dây vuông góc với từ trường, góc θ bằng bao nhiêu?"

            isLeftHandRule ->
                "Ngón cái choãi ra chỉ chiều của lực từ hay chiều dòng điện?"

            isBrownianAndThermalMotion ->
                "Trong ví dụ này, chuyển động nào là chuyển động của các phân tử nước?"

            nodeId == "TH12_N1" ->
                "Nội năng có tính đến thế năng tương tác giữa các phân tử không?"

            nodeId == "GAS12_N3" ->
                "Trong bài này, khí nóng hay không khí ngoài có khối lượng riêng nhỏ hơn?"

            else -> "Trong ý này, đại lượng nào đang thay đổi?"
        }

        val defaultReply = when (intent) {
            QuickActionIntent.EXPLAIN_MORE ->
                if (isMagneticForceOnConductor) {
                    "Độ lớn lực từ tác dụng lên đoạn dây thẳng dài l mang dòng điện I trong từ trường đều là F = BIl·sinθ, " +
                            "với θ là góc giữa vectơ cảm ứng từ B và chiều dòng điện. Lực từ khác với từ thông Φ = BS·cosα."
                } else if (isRadioactiveDecay) {
                    "Số hạt chưa phân rã còn lại tuân theo N = N₀·2^(−t/T) = N₀·e^(−λt), trong đó T là chu kì bán rã " +
                            "và λ = ln2/T. Sau mỗi khoảng thời gian T, số hạt còn lại giảm đi một nửa. $checkQuestion"
                } else if (isLeftHandRule) {
                    "Đặt bàn tay trái sao cho các đường sức từ đi vào lòng bàn tay; chiều từ cổ tay đến các ngón tay là chiều dòng điện quy ước. " +
                            "Ngón cái choãi ra vuông góc với các ngón tay sẽ chỉ chiều lực từ tác dụng lên dây dẫn."
                } else if (isBrownianAndThermalMotion) {
                    "Nói đơn giản, chuyển động nhiệt là sự hỗn loạn không ngừng của chính các phân tử, nguyên tử cấu tạo nên vật. " +
                            "Còn chuyển động Brown là chuyển động hỗn loạn quan sát được ở hạt nhỏ lơ lửng trong chất lỏng hoặc khí, " +
                            "do các phân tử môi trường va chạm không cân bằng. $checkQuestion"
                } else {
                    "Nói đơn giản, $keyConcept. $checkQuestion"
                }

            QuickActionIntent.SLOW_DOWN ->
                if (isRadioactiveDecay) {
                    "Mình đi từng ý nhé: N₀ là số hạt ban đầu; t/T cho biết đã trải qua bao nhiêu chu kì bán rã. " +
                            "Mỗi chu kì, số hạt chưa phân rã giảm còn một nửa, nên N = N₀·2^(−t/T). $checkQuestion"
                } else {
                    "Mình đi chậm từng ý nhé: $keyConcept. $checkQuestion"
                }

            QuickActionIntent.GIVE_EXAMPLE -> {
                val example = when {
                    isRadioactiveDecay ->
                        "Ví dụ: mẫu có N₀ = 8000 hạt và T = 5 ngày. Sau t = 15 ngày đã qua 3 chu kì bán rã, " +
                                "nên số hạt chưa phân rã còn lại là N = 8000·2⁻³ = 1000 hạt."

                    isMagneticForceOnConductor ->
                        "Ví dụ: một đoạn dây thẳng dài l = 0,2 m nằm giữa hai cực nam châm, mang dòng điện I = 2 A; " +
                                "từ trường đều B = 0,5 T vuông góc với chiều dòng điện (θ = 90°). Lực từ tác dụng lên dây có độ lớn bao nhiêu?"

                    isLeftHandRule ->
                        "Đặt một đoạn dây có dòng điện giữa hai cực nam châm sao cho đường sức từ đi vào lòng bàn tay trái, " +
                                "còn dòng điện chạy từ cổ tay về phía các ngón tay. Ngón cái choãi ra sẽ chỉ chiều lực từ đẩy đoạn dây."

                    isBrownianAndThermalMotion ->
                        "Dưới kính hiển vi, hạt phấn hoa lơ lửng trong giọt nước rung lắc vì các phân tử nước va chạm không cân bằng; đó là chuyển động Brown. " +
                                "Khi đun nóng, chính các phân tử nước chuyển động nhanh hơn; đó là chuyển động nhiệt."

                    isFirstLawThermodynamicsTopic ->
                        "Một khối khí nhận công A = +120 J do bị nén, đồng thời truyền ra ngoài Q = −40 J. Theo ΔU = A + Q, " +
                                "độ biến thiên nội năng là ΔU = (+120) + (−40) = +80 J, nên nội năng của khí tăng 80 J."

                    nodeId == "GAS12_N3" ->
                        "Cùng một thể tích, khí nóng nhẹ hơn không khí ngoài thì có khối lượng riêng nhỏ hơn."

                    activeProblemStatement.isNotBlank() ->
                        "Ví dụ trong bài này: ${
                            activeProblemStatement.trim().substringBefore('?').take(140).trimEnd('.', ' ')
                        }."

                    else ->
                        "Một ví dụ đơn giản của $nodeTitle là xét $keyConcept."
                }
                if (isMagneticForceOnConductor) example else "$example ${checkQuestion}"
            }

            QuickActionIntent.CHECK_UNITS -> {
                if (isRadioactiveDecay) {
                    "Trong N = N₀·e^(−λt), tích λt phải không có đơn vị; vì vậy đơn vị của λ là nghịch đảo đơn vị thời gian. " +
                            "Hai đại lượng t và T đã được đổi về cùng đơn vị chưa?"
                } else {
                    val hint = unitHint.trim().take(160).trimEnd('.', ' ')
                        .ifBlank { "Hãy ghi đơn vị SI bên cạnh đại lượng cần tìm." }
                    "$hint. Đại lượng cần tìm có đơn vị SI nào?"
                }
            }
        }
        val contextualCandidates = when {
            isRadioactiveDecay && intent == QuickActionIntent.EXPLAIN_MORE -> listOf(
                "Mỗi chu kì T, số hạt còn lại được nhân với 1/2; N₀ là số hạt ban đầu và N là số hạt chưa phân rã sau thời gian t. " +
                        "Sau n = t/T chu kì, phép nhân lặp cho N = N₀·(1/2)^n; thay n = t/T ta được N = N₀·2^(−t/T). " +
                        "Dạng mũ liên tục tương đương là N = N₀·e^(−λt), với λ = ln2/T.",
            )

            isRadioactiveDecay && intent == QuickActionIntent.GIVE_EXAMPLE -> listOf(
                "Ví dụ: mẫu có 8000 hạt, chu kì bán rã 5 ngày. Sau 15 ngày đã qua 3 chu kì, nên lần lượt còn 4000, 2000 rồi 1000 hạt; em thử dự đoán sau 20 ngày còn bao nhiêu?",
                "Ví dụ: một mẫu có 6400 hạt và chu kì bán rã 4 giờ. Sau 8 giờ, em áp dụng phép chia đôi hai lần: 6400 → 3200 → 1600 hạt. Em đã dùng bao nhiêu chu kì bán rã?"
            )

            else -> emptyList()
        }
        val progressiveCandidates = when (intent) {
            QuickActionIntent.EXPLAIN_MORE -> listOf(
                "Nhìn sâu hơn vào $keyConcept: hãy lần theo chuỗi nguyên nhân vật lí, đại lượng thay đổi rồi hệ quả quan sát được. Đâu là mắt xích đầu tiên trong chuỗi ấy?",
                "Một cách kiểm tra cách hiểu về $keyConcept là dự đoán điều gì đổi khi ta thay đổi một yếu tố nhưng giữ các yếu tố còn lại nguyên. Yếu tố nào trong bài đang chi phối kết quả?",
                "Ngoài việc nhớ kết luận về $keyConcept, hãy giải thích vì sao kết luận đó đúng trong tình huống này. Dữ kiện nào của bài hỗ trợ lập luận ấy?",
                "Hãy nối dữ kiện trong bài với $keyConcept theo từng bước thay vì nhảy thẳng đến kết luận. Bước trung gian nào đang giải thích sự thay đổi?",
                "Xét $keyConcept ở cấp độ mô hình: yếu tố nào gây ra hiện tượng, và hiện tượng đó dẫn đến kết quả nào trong bài?",
                "Đổi góc nhìn một chút: nếu điều kiện quan trọng trong bài yếu đi, điều gì sẽ thay đổi trước tiên theo $keyConcept?"
            )

            QuickActionIntent.GIVE_EXAMPLE -> listOf(
                "Với tình huống “${
                    activeProblemStatement.trim().take(100)
                }”, hãy chọn một dữ kiện cụ thể, nối nó với $keyConcept rồi dự đoán bước kế tiếp. Em sẽ bắt đầu từ dữ kiện nào?",
                "Thử một tình huống gần với $keyConcept: giữ nguyên cách lập luận nhưng thay đổi một điều kiện của bài. Em dự đoán kết luận sẽ đổi theo hướng nào?",
                "Hãy biến $keyConcept thành ví dụ bằng ba bước: nêu dữ kiện, chọn mối liên hệ phù hợp, rồi giải thích hệ quả. Bước nào em muốn thử trước?",
                "Tạo một trường hợp đơn giản cho $keyConcept bằng cách chỉ xét một yếu tố thay đổi. Từ dữ kiện đó, em sẽ dự đoán điều gì?",
                "Lấy một chi tiết trong bài làm ví dụ cho $keyConcept; giải thích chi tiết ấy đóng vai trò gì trước khi tính hay kết luận.",
                "Thử kể lại một tình huống đời thường minh họa $keyConcept, rồi chỉ ra đại lượng nào đóng vai trò giống dữ kiện trong bài."
            )

            QuickActionIntent.CHECK_UNITS -> listOf(
                "Đối chiếu đơn vị của từng đại lượng trong $keyConcept với đơn vị SI tương ứng; sau khi thay vào quan hệ đang dùng, đơn vị kết quả còn phù hợp không?",
                "Tách phép tính thành các đại lượng và ghi đơn vị cạnh từng giá trị trước khi tính. Đại lượng nào trong bài cần đổi đơn vị trước?",
                "Kiểm tra thứ nguyên bằng cách xét đơn vị của vế trái và vế phải trong công thức em chọn. Hai vế có cùng thứ nguyên không?",
                "Trước khi thay số, hãy viết riêng đơn vị của đại lượng cần tìm và suy ngược từ công thức. Đơn vị thu được có khớp yêu cầu bài không?",
                "Rà từng phép đổi đơn vị trong dữ kiện của $keyConcept; có đại lượng thời gian, độ dài hay nhiệt độ nào chưa về cùng hệ không?",
                "Thử bỏ các con số và chỉ giữ đơn vị trong phép tính. Kết quả thứ nguyên còn đúng với đại lượng cần tìm không?"
            )

            QuickActionIntent.SLOW_DOWN -> listOf(
                "Mình tách $keyConcept thành từng ý: xác định điều đã biết, nêu quy tắc liên quan, rồi mới suy ra điều cần tìm. Em đã xác định dữ kiện nào?",
                "Đi từng bước nhé: trước hết chọn đại lượng cần theo dõi; sau đó xem yếu tố nào làm nó đổi; cuối cùng nối điều đó với câu hỏi của bài. Ta bắt đầu từ đại lượng nào?",
                "Đọc tình huống thành ba phần: điều kiện ban đầu, quá trình đang diễn ra và kết quả cần giải thích. Phần nào trong $keyConcept em muốn làm rõ trước?",
                "Ta chỉ làm bước đầu tiên của $keyConcept trước: gạch chân dữ kiện đã cho và xác định đại lượng được hỏi. Em thấy hai phần đó là gì?",
                "Mình chưa cần tính ngay. Trước hết hãy gọi tên quy tắc phù hợp với $keyConcept; sau đó mới xem dữ kiện nào áp dụng được.",
                "Chia lập luận thành các câu ngắn: điều kiện nào đã biết, điều gì thay đổi, rồi kết quả nào cần giải thích. Bước giữa đang nói về điều gì?"
            )
        }
        val candidates = contextualCandidates + listOf(defaultReply) + progressiveCandidates
        val start = if (candidates.size <= 1) 0 else {
            Math.floorMod("$sessionId:${intent.name}:${recentReplies.size}".hashCode(), candidates.size)
        }
        val orderedCandidates = if (recentReplies.isEmpty()) {
            candidates
        } else if (contextualCandidates.isNotEmpty()) {
            val contextualStart = Math.floorMod(
                "$sessionId:${intent.name}:${recentReplies.size}".hashCode(),
                contextualCandidates.size
            )
            contextualCandidates.indices
                .map { contextualCandidates[(contextualStart + it) % contextualCandidates.size] } +
                    candidates.drop(contextualCandidates.size)
        } else {
            candidates.indices
                .map { candidates[(start + it) % candidates.size] }
        }
        val selected = orderedCandidates
            .firstOrNull { candidate ->
                recentReplies.none { isRepeatedAssistantReply(candidate, it) }
            }
        return selected ?: when (intent) {
            QuickActionIntent.EXPLAIN_MORE ->
                "Nhìn sâu hơn vào $keyConcept: hãy theo dõi nguyên nhân làm đại lượng thay đổi, thay vì chỉ đọc công thức. Điều gì trong mô hình khiến sự thay đổi đó xảy ra?"

            QuickActionIntent.GIVE_EXAMPLE ->
                "Hãy thử áp dụng $keyConcept vào một tình huống mới trong bài: xác định dữ kiện, chọn mối liên hệ phù hợp rồi tự dự đoán điều gì sẽ thay đổi."

            QuickActionIntent.CHECK_UNITS ->
                "Kiểm tra thứ nguyên của từng vế trong công thức liên quan đến $keyConcept; hai vế có cùng đơn vị không?"

            QuickActionIntent.SLOW_DOWN -> defaultReply
        }
    }

    fun isRepeatedAssistantReply(candidate: String, previous: String): Boolean {
        val candidateText = normalize(candidate)
        val previousText = normalize(previous)
        if (candidateText.isBlank() || previousText.isBlank()) return false
        val candidateSignatures = extractPhysicsSignatures(candidate)
        val previousSignatures = extractPhysicsSignatures(previous)
        if ((candidateSignatures.isNotEmpty() || previousSignatures.isNotEmpty()) &&
            candidateSignatures != previousSignatures
        ) {
            return false
        }
        if (candidateText == previousText) return true
        val candidateWords = candidateText.split(' ').filter { it.length > 1 }.toSet()
        val previousWords = previousText.split(' ').filter { it.length > 1 }.toSet()
        if (minOf(candidateWords.size, previousWords.size) < 10) return false
        val overlap = candidateWords.intersect(previousWords).size.toDouble() /
                minOf(candidateWords.size, previousWords.size)
        return overlap >= 0.82
    }

    private fun extractPhysicsSignatures(text: String): Set<String> =
        PHYSICS_SIGNATURE_REGEX.findAll(text)
            .map { match ->
                match.value.lowercase()
                    .replace('−', '-')
                    .replace('·', '*')
                    .replace('×', '*')
                    .replace(",", ".")
                    .replace(Regex("""\s+"""), "")
            }
            .filter { it.length >= 2 || it.any(Char::isDigit) }
            .toSet()

    private val PHYSICS_SIGNATURE_REGEX = Regex(
        """[A-Za-zΑ-Ωα-ωΔΦλμρπθ0-9_]+\s*(?:[=<>≤≥+\-−*/^·×])\s*[A-Za-zΑ-Ωα-ωΔΦλμρπθ0-9_.,()^{}\\]+|\b\d+(?:[.,]\d+)?\s*(?:[A-Za-z°Ωμ]+(?:/[A-Za-z0-9·*]+)?)\b"""
    )

    fun isValidMagneticForceQuickActionReply(
        reply: String,
        intent: QuickActionIntent
    ): Boolean {
        val normalized = normalize(reply)
        if ("luc tu thong" in normalized) return false
        val compact = normalized.replace(" ", "")
        return when (intent) {
            QuickActionIntent.EXPLAIN_MORE -> {
                val leftHandRuleDefinesForceDirection =
                    "ban tay trai" in normalized &&
                            "luc tu" in normalized &&
                            ("chieu luc tu" in normalized || "chieu cua luc tu" in normalized ||
                                    "xac dinh chieu" in normalized)
                leftHandRuleDefinesForceDirection ||
                        (("fbilsin" in compact || "luc tu" in normalized || "ban tay trai" in normalized) &&
                                ("dong dien" in normalized || "tu truong" in normalized || "cam ung tu" in normalized))
            }

            QuickActionIntent.GIVE_EXAMPLE ->
                ("luc tu" in normalized || "fbilsin" in compact || "day dan" in normalized) &&
                        Regex("""\d""").containsMatchIn(reply)

            QuickActionIntent.CHECK_UNITS,
            QuickActionIntent.SLOW_DOWN -> true
        }
    }

    fun activeProblemStatement(
        priorLearnerMessages: List<String>,
        currentMessage: String,
        fallback: String
    ): String {
        val messages = priorLearnerMessages + currentMessage
        return messages.lastOrNull(::looksLikeProblemStatement)
            ?: fallback
    }

    fun stepOneReply(message: String, problemContext: String, nodeId: String): String? {
        if (!isSolveRequest(message)) return null

        val context = normalize("$message $problemContext")
        val isFirstLawEnergyProblem =
            (nodeId == "TH12_N1" || "noi nang" in context || "delta u" in context) &&
                    listOf("nen", "cong", "toa nhiet", "nhiet thoat", "nhiet luong").any(context::contains)
        if (isFirstLawEnergyProblem) {
            val normalizedProblem = normalize(problemContext)
            val statedDirections = buildList {
                if ("nen" in normalizedProblem) add("khí bị nén")
                else if (firstLawWorkSign(normalizedProblem) == -1) add("khí thực hiện công")
                else if (firstLawWorkSign(normalizedProblem) == 1) add("khí nhận công")
                if (hasHeatReleaseDirection(normalizedProblem)) add("nhiệt truyền ra ngoài")
                else if (firstLawHeatSign(normalizedProblem) == 1) add("khí nhận nhiệt")
            }.joinToString(" và ")
            val contextCue = statedDirections.takeIf { it.isNotBlank() }
                ?.let { "Dựa vào dữ kiện $it trong đề, " }
                ?: "Dựa vào chiều trao đổi năng lượng trong đề, "
            return "Bước 1: dùng nguyên lí I, ΔU = A + Q, trong đó A là công khí nhận và Q là nhiệt lượng khí nhận. " +
                    "${contextCue}A, Q lần lượt mang dấu nào trước khi em thay số?"
        }

        if (nodeId == "MAG12_N4") {
            return magneticFluxFallback(problemContext)
        }

        val isBuoyancyProblem =
            "khinh khi cau" in context ||
                    "bay len" in context ||
                    "luc day" in context ||
                    ("khi nong" in context && ("ap suat" in context || "khi ngoai" in context))

        if (isBuoyancyProblem && nodeId.startsWith("GAS12_")) {
            val temperatures = Regex("""\d+(?:[.,]\d+)?\s*K\b""", RegexOption.IGNORE_CASE)
                .findAll(problemContext)
                .map { it.value }
                .toList()
            val pressure = Regex("""\d+(?:[.,]\d+)?\s*kPa\b""", RegexOption.IGNORE_CASE)
                .find(problemContext)?.value
            val volume = Regex("""\d+(?:[.,]\d+)?\s*m(?:\^?3|³)""", RegexOption.IGNORE_CASE)
                .find(problemContext)?.value
            val standardDensity = Regex(
                """\d+(?:[.,]\d+)?\s*kg\s*/\s*m(?:\^?3|³)""",
                RegexOption.IGNORE_CASE
            ).find(problemContext)?.value
            val dataLine = buildList {
                if (temperatures.size >= 2) add("T trong/ngoài lần lượt là ${temperatures[0]} và ${temperatures[1]}")
                if (pressure != null) add("cùng áp suất $pressure")
                if (volume != null) add("V = $volume")
                if (standardDensity != null) add("mốc khối lượng riêng chuẩn là $standardDensity")
            }.takeIf { it.isNotEmpty() }?.joinToString(", ")
            val contextCue = dataLine?.let { "Dựa vào dữ kiện $it, " }.orEmpty()
            return "Bước 1: để quả cầu vừa cất cánh, lực đẩy Archimedes của không khí ngoài phải cân bằng hoặc vượt tổng trọng lượng vỏ và khí nóng bên trong.\n" +
                    contextCue +
                    "hãy so sánh khối lượng riêng (hoặc khối lượng trong cùng thể tích) của khí nóng bên trong với khí mát bên ngoài.\n" +
                    "Dựa trên chênh lệch đó, khí nào nhẹ hơn và nó có thể đỡ một vỏ nặng hơn hay nhẹ hơn?"
        }

        return "Bước 1: xác định đại lượng cần tìm và điều kiện vật lí quyết định quá trình trong đề.\n" +
                "Đại lượng nào được giữ không đổi, và đại lượng nào em cần so sánh trước?"
    }

    fun serviceUnavailableFallback(nodeId: String, problemContext: String, fallback: String): String =
        if (nodeId == "MAG12_N4") magneticFluxFallback(problemContext) else fallback

    private fun magneticFluxFallback(problemContext: String): String {
        val turns = Regex("""(\d+(?:[.,]\d+)?)\s*(?:vòng|turns?)""", RegexOption.IGNORE_CASE)
            .find(problemContext)?.groupValues?.get(1)
        val interval = Regex("""(\d+(?:[.,]\d+)?)\s*(?:s|giây)\b""", RegexOption.IGNORE_CASE)
            .find(problemContext)?.groupValues?.get(1)
        val fluxRange = Regex(
            """từ\s*(\d+(?:[.,]\d+)?)\s*(?:đến|tới)\s*(?:giá trị\s*)?(\d+(?:[.,]\d+)?(?:\s*[×x·.]?\s*10\s*\^?\s*[-−]?\s*\d+)?)\s*Wb""",
            RegexOption.IGNORE_CASE
        ).find(problemContext)

        val facts = buildList {
            turns?.let { add("N = $it vòng") }
            interval?.let { add("Δt = $it s") }
            fluxRange?.let { add("từ thông mỗi vòng tăng từ ${it.groupValues[1]} đến ${it.groupValues[2]} Wb") }
        }
        val context = facts.takeIf { it.isNotEmpty() }?.joinToString(", ")
            ?.let { "Theo dữ kiện $it, " }
            ?: "Trong bài từ thông qua cuộn dây biến thiên, "
        return "Bước 1: ${context}hãy xác định ΔΦ của mỗi vòng rồi áp dụng |ε| = N·|ΔΦ|/Δt. " +
                "Em sẽ tính độ biến thiên từ thông trước hay thay các đại lượng vào biểu thức?"
    }

    fun isFirstLawProgressAnswer(
        problemContext: String,
        message: String,
        nodeId: String,
        recentConversation: List<ConversationTurn> = emptyList()
    ): Boolean {
        if (!isFirstLawProblem(problemContext, nodeId)) return false
        if (hasContradictoryFirstLawClaim(problemContext, message)) return false
        if (isCorrectFirstLawResult(problemContext, message)) return true

        val correctSubstitution = hasCorrectSignedSubstitution(problemContext, message)
        return when (activeFirstLawQuestion(recentConversation)) {
            FirstLawQuestion.FINAL_RESULT -> {
                if (correctSubstitution) {
                    val alreadySubmittedSubstitution = recentConversation.any {
                        !it.isTutor && hasCorrectSignedSubstitution(problemContext, it.content)
                    }
                    return !alreadySubmittedSubstitution
                }
                if (hasExplicitArithmeticClaim(message)) return false
                hasCorrectFirstLawSigns(problemContext, message) ||
                        matchesProblemMagnitudes(problemContext, message)
            }

            FirstLawQuestion.SIGNED_SUBSTITUTION, FirstLawQuestion.SIGNS -> {
                if (correctSubstitution) return true
                if (hasExplicitArithmeticClaim(message)) return false
                hasCorrectFirstLawSigns(problemContext, message) ||
                        matchesProblemMagnitudes(problemContext, message)
            }

            null -> {
                if (correctSubstitution) return true
                if (hasExplicitArithmeticClaim(message)) return false
                hasCorrectFirstLawSigns(problemContext, message) ||
                        matchesProblemMagnitudes(problemContext, message)
            }
        }
    }

    fun isAwaitingFirstLawFinalResult(
        problemContext: String,
        nodeId: String,
        recentConversation: List<ConversationTurn>
    ): Boolean =
        isFirstLawProblem(problemContext, nodeId) &&
                activeFirstLawQuestion(recentConversation) == FirstLawQuestion.FINAL_RESULT

    fun firstLawSubstep(
        problemContext: String,
        latestAnswer: String,
        nodeId: String,
        recentConversation: List<ConversationTurn>
    ): String? {
        if (!isFirstLawProblem(problemContext, nodeId)) return null
        val answer = normalize(latestAnswer)
        val expectedResult = expectedFirstLawResult(problemContext)
        if (expectedResult != null &&
            isCorrectFirstLawResult(problemContext, latestAnswer) &&
            !hasContradictoryFirstLawClaim(problemContext, latestAnswer)
        ) {
            return firstLawCompletion(problemContext, expectedResult)
        }
        if (hasCorrectSignedSubstitution(problemContext, latestAnswer)) {
            return "Bước 3/3: các giá trị đã có dấu đúng; học sinh tự tính ΔU, không nêu tổng."
        }
        if (hasCorrectFirstLawSigns(problemContext, latestAnswer)) {
            val facts = firstLawProblemFacts(problemContext, nodeId)
            if (activeFirstLawQuestion(recentConversation) == FirstLawQuestion.FINAL_RESULT) {
                return "Bước 3/3: dấu đã được xác nhận; dùng ${facts ?: "các giá trị có dấu"} để tính ΔU, không hỏi lại chiều nhận/tỏa."
            }
            return "Bước 2/3: dấu đúng; yêu cầu thay ${facts ?: "các giá trị có dấu"} vào ΔU = A + Q và tự tính."
        }
        when (activeFirstLawQuestion(recentConversation)) {
            FirstLawQuestion.FINAL_RESULT -> {
                return "Hãy kiểm tra phép tính trong ΔU = A + Q và ghi kết quả cuối cùng bằng J."
            }

            FirstLawQuestion.SIGNED_SUBSTITUTION -> {
                if (matchesProblemMagnitudes(problemContext, latestAnswer)) {
                    return "Đúng, em đã nhận ra hai độ lớn. Hãy gắn dấu cho A và Q rồi viết phép thay vào ΔU = A + Q."
                }
                return "Hãy gắn dấu cho từng dữ kiện của A và Q rồi viết phép thay vào ΔU = A + Q."
            }

            FirstLawQuestion.SIGNS, null -> Unit
        }
        return when {
            isSolveRequest(latestAnswer) ->
                "Bước 1/3: xác định dấu của công A và nhiệt lượng Q theo chiều nhận hay tỏa."

            hasCorrectSignedSubstitution(problemContext, latestAnswer) ->
                "Bước 3/3: học sinh đã gắn dấu và thay số; yêu cầu tự tính, không nêu tổng."

            hasCorrectFirstLawSigns(problemContext, latestAnswer) ->
                "Bước 2/3: gắn dấu vào các dữ kiện A và Q; tiếp đó học sinh tự tính ΔU."

            matchesProblemMagnitudes(problemContext, latestAnswer) ->
                "Bước 2/3: xác nhận hai độ lớn, yêu cầu gắn dấu cho A và Q rồi thay vào ΔU = A + Q."

            answer.contains("80 j") || answer.contains("80j") ->
                "Bước 3/3: học sinh đã nêu một kết quả; chỉ hỏi kiểm tra dấu và đơn vị, không nhắc lại số."

            recentConversation.any { it.isTutor && normalize(it.content).contains("delta u a q") } ->
                "Tiếp tục từ bước gần nhất trong lịch sử; không quay lại câu hỏi mở đầu."

            else ->
                "Tiếp tục giải bài ΔU = A + Q từ dữ kiện hiện có, không chuyển sang định nghĩa khác."
        }
    }

    fun firstLawProgressReply(
        problemContext: String,
        latestAnswer: String,
        nodeId: String,
        recentConversation: List<ConversationTurn> = emptyList()
    ): String? {
        if (!isFirstLawProblem(problemContext, nodeId)) return null
        val lastTutorReply = recentConversation.lastOrNull { it.isTutor }?.content
        if (lastTutorReply?.let(::isFirstLawCompletionReply) == true &&
            !isSolveRequest(latestAnswer) &&
            !isCorrectFirstLawResult(problemContext, latestAnswer)
        ) {
            return null
        }

        val expectedResult = expectedFirstLawResult(problemContext)
        if (expectedResult != null &&
            isCorrectFirstLawResult(problemContext, latestAnswer) &&
            !hasContradictoryFirstLawClaim(problemContext, latestAnswer)
        ) {
            return firstLawCompletion(problemContext, expectedResult)
        }
        if (hasContradictoryFirstLawClaim(problemContext, latestAnswer)) {
            return "Có vẻ dấu trong phép thay chưa khớp với chiều nhận hoặc tỏa năng lượng. Em kiểm tra lại dấu của A và Q trong ΔU = A + Q nhé."
        }

        if (isSolveRequest(latestAnswer)) {
            return "Ta dùng ΔU = A + Q: công khí nhận lấy dấu dương, nhiệt khí tỏa ra lấy dấu âm. " +
                    "Trong đề này, A và Q mang dấu nào?"
        }
        if (hasCorrectSignedSubstitution(problemContext, latestAnswer)) {
            return "Đúng rồi, em đã gắn dấu cho A và Q. " +
                    "Tự tính tổng trong ΔU = A + Q; em được bao nhiêu J?"
        }
        if (hasCorrectFirstLawSigns(problemContext, latestAnswer)) {
            if (activeFirstLawQuestion(recentConversation) == FirstLawQuestion.FINAL_RESULT) {
                return signedDirectionFollowUp(problemContext, nodeId)
            }
            return signedSubstitutionPrompt(problemContext, nodeId)
        }
        if (matchesProblemMagnitudes(problemContext, latestAnswer)) {
            val values = extractJValues(latestAnswer).take(2).ifEmpty {
                numericLiterals(latestAnswer).take(2).map(::formatJoules)
            }
            if (values.size == 2) {
                return "Đúng, hai độ lớn là ${values[0]} J và ${values[1]} J. " +
                        "Gắn dấu cho A và Q rồi thay vào ΔU = A + Q; em viết được phép tính nào?"
            }
        }

        when (activeFirstLawQuestion(recentConversation)) {
            FirstLawQuestion.FINAL_RESULT -> {
                return "Hãy kiểm tra phép tính trong ΔU = A + Q và ghi kết quả cuối cùng bằng J."
            }

            FirstLawQuestion.SIGNED_SUBSTITUTION -> {
                return "Hãy gắn dấu cho từng dữ kiện của A và Q rồi viết phép thay vào ΔU = A + Q."
            }

            FirstLawQuestion.SIGNS, null -> Unit
        }

        val answerValues = extractJValues(latestAnswer)
        val answerHasTwoMagnitudes = matchesProblemMagnitudes(problemContext, latestAnswer)
        val hasSigns = hasCorrectFirstLawSigns(problemContext, latestAnswer)
        if (answerHasTwoMagnitudes && !hasSigns) {
            val values = if (answerValues.size >= 2) {
                answerValues.take(2)
            } else {
                numericLiterals(latestAnswer).take(2).map(::formatJoules)
            }
            return "Đúng, đề cho ${values[0]} J công nhận và ${values[1]} J nhiệt tỏa ra. " +
                    "Gắn dấu cho A và Q rồi thay vào ΔU = A + Q; em viết được phép tính nào?"
        }
        if (numericLiterals(latestAnswer).size >= 2) {
            return "Hai giá trị này chưa khớp với dữ kiện đề; em kiểm tra lại chúng nhé?"
        }

        if (answerValues.size == 1 && recentConversation.any {
                it.isTutor && normalize(it.content).contains("duoc bao nhieu")
            }
        ) {
            return "Em đã tự tính ra một giá trị. " +
                    "ΔU mang dấu nào và kết quả cần ghi bằng đơn vị gì?"
        }

        if (answerHasTwoMagnitudes) {
            return "Đúng, em đã nhận ra hai độ lớn trong đề. " +
                    "Công nhận và nhiệt tỏa ra mang dấu nào trong ΔU = A + Q?"
        }

        return missingFirstLawDirectionPrompt(problemContext)
    }

    fun firstLawProblemFacts(problemContext: String, nodeId: String): String? {
        if (!isFirstLawProblem(problemContext, nodeId)) return null
        val signs = expectedFirstLawSigns(problemContext) ?: return null
        val values = extractJValues(problemContext).take(2)
        if (values.size != 2) return null
        val work = values[0].replace(',', '.').toDoubleOrNull() ?: return null
        val heat = values[1].replace(',', '.').toDoubleOrNull() ?: return null
        val signedWork = if (signs.first > 0) "+${formatJoules(work)}" else "-${formatJoules(work)}"
        val signedHeat = if (signs.second > 0) "+${formatJoules(heat)}" else "-${formatJoules(heat)}"
        return "A = $signedWork J; Q = $signedHeat J"
    }

    private fun signedSubstitutionPrompt(problemContext: String, nodeId: String): String {
        val normalized = normalize(problemContext)
        val signs = expectedFirstLawSigns(problemContext)
        val facts = firstLawProblemFacts(problemContext, nodeId)
        val assignmentPrompt = facts?.let { "Hãy ghi $it rồi thay vào ΔU = A + Q" }
            ?: "Hãy gắn dấu cho công và nhiệt lượng rồi thay vào ΔU = A + Q"
        return "${firstLawSignAcknowledgement(problemContext, normalized, signs)} " +
                "$assignmentPrompt; em viết được phép tính nào?"
    }

    private fun signedDirectionFollowUp(problemContext: String, nodeId: String): String {
        val normalized = normalize(problemContext)
        val signs = expectedFirstLawSigns(problemContext)
        val acknowledgement = firstLawSignAcknowledgement(problemContext, normalized, signs)
        val facts = firstLawProblemFacts(problemContext, nodeId)
            ?: return "$acknowledgement Hãy thay vào ΔU = A + Q rồi tự tính; em được bao nhiêu J?"
        return "$acknowledgement Với $facts, hãy thay vào ΔU = A + Q rồi tự tính; em được bao nhiêu J?"
    }

    private fun firstLawSignAcknowledgement(
        problemContext: String,
        normalizedProblem: String = normalize(problemContext),
        signs: Pair<Int, Int>? = expectedFirstLawSigns(problemContext)
    ): String {
        val workDirection = when {
            signs?.first == 1 && "nen" in normalizedProblem -> "khí bị nén"
            signs?.first == 1 -> "khí nhận công"
            else -> "khí thực hiện công"
        }
        val heatDirection = if (signs?.second == -1) "tỏa nhiệt" else "khí nhận nhiệt"
        val workSign = if (signs?.first == 1) ">" else "<"
        val heatSign = if (signs?.second == 1) ">" else "<"
        return "Đúng rồi: $workDirection nên A $workSign 0, $heatDirection nên Q $heatSign 0."
    }

    fun finalizeNextPrompt(
        candidate: String,
        activeProblemStatement: String,
        latestAnswer: String,
        nodeId: String,
        tier: String,
        hintCount: Int,
        recentTutorPrompts: List<String>,
        recentConversation: List<ConversationTurn> = emptyList(),
        applyFirstLawProgress: Boolean = true
    ): String = finalizeNextPromptWithProvenance(
        candidate = candidate,
        activeProblemStatement = activeProblemStatement,
        latestAnswer = latestAnswer,
        nodeId = nodeId,
        tier = tier,
        hintCount = hintCount,
        recentTutorPrompts = recentTutorPrompts,
        recentConversation = recentConversation,
        applyFirstLawProgress = applyFirstLawProgress,
        candidateSource = ResponseSource.UNKNOWN
    ).text

    fun finalizeNextPromptWithProvenance(
        candidate: String,
        activeProblemStatement: String,
        latestAnswer: String,
        nodeId: String,
        tier: String,
        hintCount: Int,
        recentTutorPrompts: List<String>,
        recentConversation: List<ConversationTurn> = emptyList(),
        applyFirstLawProgress: Boolean = true,
        candidateSource: ResponseSource
    ): TutorResponseValidation {
        val firstLawReply = if (applyFirstLawProgress) {
            firstLawProgressReply(
                activeProblemStatement,
                latestAnswer,
                nodeId,
                recentConversation
            )
        } else null
        if (firstLawReply != null) {
            if (recentTutorPrompts.none { wasQuestionAlreadyAsked(firstLawReply, it) }) {
                return ruleBasedValidation(limitSentences(firstLawReply), "deterministic_first_law_step")
            }
            val advancedReply = when {
                isCorrectFirstLawResult(activeProblemStatement, latestAnswer) ->
                    firstLawCompletion(activeProblemStatement, expectedFirstLawResult(activeProblemStatement)!!)

                hasCorrectSignedSubstitution(activeProblemStatement, latestAnswer) ->
                    "Em đã thay đúng các giá trị có dấu; hãy tự tính tổng trong ΔU = A + Q và ghi đơn vị J."

                activeFirstLawQuestion(recentConversation) == FirstLawQuestion.SIGNS ->
                    signedSubstitutionPrompt(activeProblemStatement, nodeId)

                hasCorrectFirstLawSigns(activeProblemStatement, latestAnswer) ->
                    signedSubstitutionPrompt(activeProblemStatement, nodeId)

                else ->
                    firstLawReply
            }
            return ruleBasedValidation(limitSentences(advancedReply), "deterministic_first_law_step")
        }

        val trimmed = candidate.trim()
        val repeatsQuestion = recentTutorPrompts.any { wasQuestionAlreadyAsked(trimmed, it) }
        val normalizedCandidate = normalize(trimmed)
        val genericQuestion = GENERIC_QUESTIONS.any(normalizedCandidate::contains)
        val trivialOrEchoed = isTrivialOrEchoedReply(trimmed, latestAnswer)
        if (!repeatsQuestion && !genericQuestion && !trivialOrEchoed) {
            return generatedValidation(limitSentences(keepOneQuestion(trimmed)), candidateSource)
        }

        val rejectionReason = when {
            repeatsQuestion -> "repeated_tutor_question"
            genericQuestion -> "generic_tutor_question"
            else -> "trivial_or_echoed_output"
        }

        if (isSolveRequest(latestAnswer)) {
            val firstStep = stepOneReply(latestAnswer, activeProblemStatement, nodeId)
            if (firstStep != null && recentTutorPrompts.none { wasQuestionAlreadyAsked(firstStep, it) }) {
                return ruleBasedValidation(firstStep, rejectionReason)
            }
        }

        val normalizedContext = normalize(activeProblemStatement)
        val isBuoyancyProblem = nodeId.startsWith("GAS12_") &&
                ("khinh khi cau" in normalizedContext || "luc day" in normalizedContext || "bay len" in normalizedContext)
        val alreadyComparedDensities = recentTutorPrompts.any {
            val normalized = normalize(it)
            "khoi luong rieng" in normalized || "mat do" in normalized
        }
        if (isBuoyancyProblem && alreadyComparedDensities) {
            return ruleBasedValidation(
                chooseNonRepeatedPrompt(
                    listOf(
                        "Đúng hướng rồi. Lực đẩy của không khí ngoài cần cân bằng hoặc vượt tổng trọng lượng nào?",
                        "Em đã so sánh khối lượng riêng; giờ tổng trọng lượng nào cần đối chiếu với lực đẩy?"
                    ),
                    recentTutorPrompts
                ), rejectionReason
            )
        }
        if (isBuoyancyProblem) {
            return ruleBasedValidation(
                chooseNonRepeatedPrompt(
                    listOf(
                        "Trong bài khinh khí cầu, khí nóng hay không khí ngoài có khối lượng riêng nhỏ hơn?",
                        "Dựa vào nhiệt độ trong và ngoài, bên nào có mật độ khí nhỏ hơn?"
                    ),
                    recentTutorPrompts
                ),
                rejectionReason
            )
        }

        return ruleBasedValidation(
            chooseNonRepeatedPrompt(
                listOf(
                    "Mình sẽ tiếp tục từ thông tin mới nhất em vừa nêu.",
                    "Ta chuyển sang phần còn thiếu dựa trên bước em vừa làm."
                ),
                recentTutorPrompts
            ),
            rejectionReason
        )
    }

    private fun generatedValidation(text: String, source: ResponseSource) = TutorResponseValidation(
        text = text,
        source = source,
        candidateAccepted = source != ResponseSource.FALLBACK,
        fallbackActivated = source == ResponseSource.FALLBACK
    )

    private fun ruleBasedValidation(text: String, reason: String? = null) = TutorResponseValidation(
        text = text,
        source = ResponseSource.RULE_BASED,
        candidateAccepted = false,
        fallbackActivated = false,
        rejectionReason = reason
    )

    fun isFirstLawProblem(problemContext: String, nodeId: String): Boolean {
        val normalized = normalize(problemContext)
        val hasWorkAndHeat = "cong" in normalized &&
                ("toa nhiet" in normalized || "nhiet luong" in normalized || "nhiet thoat" in normalized)
        val hasFirstLawFormula = Regex("""Δ\s*U\s*=\s*A\s*\+\s*Q""", RegexOption.IGNORE_CASE)
            .containsMatchIn(problemContext)
        return hasFirstLawFormula || (nodeId == "TH12_N1" && hasWorkAndHeat)
    }

    fun isContradictoryFirstLawAnswer(
        problemContext: String,
        message: String,
        nodeId: String
    ): Boolean =
        isFirstLawProblem(problemContext, nodeId) &&
                hasContradictoryFirstLawClaim(problemContext, message)

    private fun isFirstLawCompletionReply(message: String): Boolean {
        val normalized = normalize(message)
        return normalized.startsWith("chinh xac") &&
                Regex("""Δ\s*U""", RegexOption.IGNORE_CASE).containsMatchIn(message) &&
                Regex("""=\s*[+-]?\d""").containsMatchIn(message)
    }

    private fun hasCorrectFirstLawSigns(problemContext: String, message: String): Boolean {
        val expectedSigns = expectedFirstLawSigns(problemContext) ?: return false
        val normalized = normalize(message)
        val workSign = claimedFirstLawSign(message, 'A')
        val heatSign = claimedFirstLawSign(message, 'Q')
        val workClaim = workSign == expectedSigns.first ||
                (workSign == null && (
                        if (expectedSigns.first > 0) "nhan cong" in normalized
                        else "sinh cong" in normalized || "thuc hien cong" in normalized
                        ))
        val heatClaim = heatSign == expectedSigns.second ||
                (heatSign == null && (
                        if (expectedSigns.second > 0) "nhan nhiet" in normalized
                        else "toa nhiet" in normalized || "nhiet thoat" in normalized || "truyen nhiet ra" in normalized
                        ))
        return workClaim && heatClaim
    }

    private fun claimedFirstLawSign(message: String, symbol: Char): Int? {
        signedAssignment(message, symbol)?.let { return it.first }

        val comparison = Regex(
            """(?<![\p{L}\p{N}_])$symbol\s*([<>≤≥])\s*([+-]?\d+(?:[.,]\d+)?)""",
            RegexOption.IGNORE_CASE
        ).find(message)
        if (comparison != null &&
            comparison.groupValues[2].replace(',', '.').toDoubleOrNull() == 0.0
        ) {
            return when (comparison.groupValues[1]) {
                ">", "≥" -> 1
                "<", "≤" -> -1
                else -> null
            }
        }

        val normalized = normalize(message)
        val mentions = Regex("""\b${symbol.lowercase()}\b""").findAll(normalized)
        for (mention in mentions) {
            val nextVariable = Regex("""\b[aq]\b""")
                .find(normalized, mention.range.last + 1)
                ?.range
                ?.first
                ?: normalized.length
            val segment = normalized.substring(mention.range.last + 1, minOf(nextVariable, mention.range.last + 49))
            val sign = Regex("""\b(duong|am)\b""").find(segment)?.groupValues?.get(1)
            when (sign) {
                "duong" -> return 1
                "am" -> return -1
            }
        }
        return null
    }

    private fun signedAssignment(message: String, symbol: Char): Pair<Int, Double>? {
        val match = Regex(
            """(?<![+=])\b$symbol\s*=\s*([+-]?)\s*(\d+(?:[.,]\d+)?)""",
            RegexOption.IGNORE_CASE
        ).find(message) ?: return null
        val value = match.groupValues[2].replace(',', '.').toDoubleOrNull() ?: return null
        val sign = if (match.groupValues[1] == "-") -1 else 1
        return sign to value
    }

    private fun expectedFirstLawSigns(problemContext: String): Pair<Int, Int>? {
        val normalized = normalize(problemContext)
        val workSign = firstLawWorkSign(normalized) ?: return null
        val heatSign = firstLawHeatSign(normalized) ?: return null
        return workSign to heatSign
    }

    private fun firstLawWorkSign(normalizedProblem: String): Int? = when {
        "nen" in normalizedProblem || "nhan cong" in normalizedProblem -> 1
        "sinh cong" in normalizedProblem || "khi thuc hien cong" in normalizedProblem -> -1
        else -> null
    }

    private fun firstLawHeatSign(normalizedProblem: String): Int? = when {
        hasHeatReleaseDirection(normalizedProblem) -> -1
        "nhan nhiet" in normalizedProblem || "thu nhiet" in normalizedProblem -> 1
        else -> null
    }

    private fun hasHeatReleaseDirection(normalizedProblem: String): Boolean =
        "toa nhiet" in normalizedProblem ||
                "nhiet thoat" in normalizedProblem ||
                "truyen nhiet ra" in normalizedProblem ||
                Regex("""\btruyen ra (?:ben ngoai|ngoai|moi truong)\b""")
                    .containsMatchIn(normalizedProblem)

    private fun missingFirstLawDirectionPrompt(problemContext: String): String {
        val normalized = normalize(problemContext)
        val workKnown = firstLawWorkSign(normalized) != null
        val heatKnown = firstLawHeatSign(normalized) != null
        return when {
            !workKnown && !heatKnown ->
                "Đề chưa nêu chiều của công và truyền nhiệt; hệ nhận hay thực hiện công, nhận hay tỏa nhiệt?"

            !workKnown ->
                "Đề đã nêu chiều truyền nhiệt; khí bị nén, hay tự thực hiện công lên môi trường?"

            else ->
                "Đề đã nêu chiều của công; khí nhận nhiệt hay tỏa nhiệt ra môi trường?"
        }
    }

    private fun hasContradictoryFirstLawClaim(problemContext: String, message: String): Boolean {
        val expectedSigns = expectedFirstLawSigns(problemContext) ?: return false
        val workAssignment = signedAssignment(message, 'A')
        val heatAssignment = signedAssignment(message, 'Q')
        if (workAssignment != null && workAssignment.first != expectedSigns.first) return true
        if (heatAssignment != null && heatAssignment.first != expectedSigns.second) return true
        val claimedWorkSign = claimedFirstLawSign(message, 'A')
        val claimedHeatSign = claimedFirstLawSign(message, 'Q')
        if (claimedWorkSign != null && claimedWorkSign != expectedSigns.first) return true
        if (claimedHeatSign != null && claimedHeatSign != expectedSigns.second) return true
        val expectedValues = extractJValues(problemContext).take(2).mapNotNull {
            it.replace(',', '.').toDoubleOrNull()
        }
        if (expectedValues.size == 2 &&
            (workAssignment?.second?.let { it != expectedValues[0] } == true ||
                    heatAssignment?.second?.let { it != expectedValues[1] } == true)
        ) return true
        val statesFirstLawFormula = Regex(
            """(?:Δ\s*U|delta\s*U)\s*=\s*(?:A|Q)\b""",
            RegexOption.IGNORE_CASE
        )
            .containsMatchIn(message)
        val hasCorrectFormula = Regex(
            """(?:Δ\s*U|delta\s*U)\s*=\s*(?:A\s*\+\s*Q|Q\s*\+\s*A)\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(message)
        return statesFirstLawFormula && !hasCorrectFormula
    }

    private fun hasExplicitArithmeticClaim(message: String): Boolean =
        Regex("""\d\s*[+\-*/]\s*\(?\s*[+-]?\d""").containsMatchIn(message)

    private enum class FirstLawQuestion {
        SIGNS,
        SIGNED_SUBSTITUTION,
        FINAL_RESULT
    }

    private fun activeFirstLawQuestion(
        recentConversation: List<ConversationTurn>
    ): FirstLawQuestion? {
        val lastTutorPrompt = recentConversation.lastOrNull { it.isTutor }?.content ?: return null
        val prompt = normalize(lastTutorPrompt)
        return when {
            listOf("tu tinh", "bao nhieu j", "duoc bao nhieu").any(prompt::contains) ->
                FirstLawQuestion.FINAL_RESULT

            listOf("viet duoc phep tinh nao", "gan dau", "viet phep thay").any(prompt::contains) ->
                FirstLawQuestion.SIGNED_SUBSTITUTION

            "dau" in prompt && ("a" in prompt || "q" in prompt) ->
                FirstLawQuestion.SIGNS

            else -> null
        }
    }

    private fun expectedFirstLawResult(problemContext: String): Double? {
        val normalized = normalize(problemContext)
        val values = extractJValues(problemContext).take(2).mapNotNull {
            it.replace(',', '.').toDoubleOrNull()
        }
        if (values.size != 2) return null
        val workSign = firstLawWorkSign(normalized) ?: return null
        val heatSign = firstLawHeatSign(normalized) ?: return null
        return workSign.toDouble() * values[0] + heatSign.toDouble() * values[1]
    }

    private fun isCorrectFirstLawResult(problemContext: String, message: String): Boolean {
        val expected = expectedFirstLawResult(problemContext) ?: return false
        val candidate = finalNumericResult(message) ?: return false
        return kotlin.math.abs(candidate - expected) <= maxOf(0.01, kotlin.math.abs(expected) * 0.0001)
    }

    private fun finalNumericResult(message: String): Double? {
        val explicitResult = Regex(
            """(?:Δ\s*U|delta\s*U)\s*=\s*([+-]?\d+(?:[.,]\d+)?)\s*(?:j|joules?)?(?=\s*(?:$|[,;.!?]))""",
            RegexOption.IGNORE_CASE
        ).find(message)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()
        if (explicitResult != null) return explicitResult

        val normalizedSigns = message.replace('−', '-').replace(Regex("""(?<=\d),(?=\d)"""), ".")
        val equalsParts = normalizedSigns.split('=')
        if (equalsParts.size > 1) {
            val rightValue = numericLiterals(equalsParts.last()).singleOrNull() ?: return null
            val leftExpression = equalsParts.dropLast(1).last().trim()
            if (Regex("""Δ\s*U""", RegexOption.IGNORE_CASE).containsMatchIn(leftExpression)) return rightValue
            if (leftExpression.isBlank()) return rightValue
            val leftValue = evaluateFirstLawExpression(leftExpression) ?: return null
            return rightValue.takeIf {
                kotlin.math.abs(leftValue - rightValue) <= maxOf(0.01, kotlin.math.abs(leftValue) * 0.0001)
            }
        }

        return numericLiterals(normalizedSigns).singleOrNull()
    }

    private fun numericLiterals(text: String): List<Double> =
        Regex(
            """(?<![\p{L}\d])([+-]?\d+(?:\.\d+)?)\s*(?:J|joules?)?(?![\p{L}\d])""",
            RegexOption.IGNORE_CASE
        ).findAll(text).mapNotNull { it.groupValues[1].toDoubleOrNull() }.toList()

    private fun evaluateFirstLawExpression(expression: String): Double? {
        val match = Regex(
            """^\s*(?:Δ\s*U\s*=\s*)?([+-]?\d+(?:[.,]\d+)?)\s*([+-])\s*\(?\s*([+-]?\d+(?:[.,]\d+)?)\s*\)?\s*(?:J|joules?)?\s*$""",
            RegexOption.IGNORE_CASE
        ).matchEntire(expression) ?: return null
        val first = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val second = match.groupValues[3].replace(',', '.').toDoubleOrNull() ?: return null
        return when (match.groupValues[2]) {
            "+" -> first + second
            else -> first - second
        }
    }

    private fun hasCorrectSignedSubstitution(problemContext: String, message: String): Boolean {
        val expectedValues = extractJValues(problemContext).take(2).mapNotNull {
            it.replace(',', '.').toDoubleOrNull()
        }
        if (expectedValues.size != 2) return false
        val expectedSigns = expectedFirstLawSigns(problemContext) ?: return false
        val work = signedAssignment(message, 'A')
        val heat = signedAssignment(message, 'Q')
        if (work != null || heat != null) {
            return hasCorrectSignedAssignments(problemContext, message)
        }
        val expressions = message.split('=').mapNotNull(::evaluateFirstLawExpression)
        val expectedResult = expectedFirstLawResult(problemContext) ?: return false
        return expressions.any { result ->
            kotlin.math.abs(result - expectedResult) <= maxOf(0.01, kotlin.math.abs(result) * 0.0001)
        } || evaluateFirstLawExpression(message)?.let { result ->
            kotlin.math.abs(result - expectedResult) <= maxOf(0.01, kotlin.math.abs(result) * 0.0001)
        } == true
    }

    private fun hasCorrectSignedAssignments(problemContext: String, message: String): Boolean {
        val expectedValues = extractJValues(problemContext).take(2).mapNotNull {
            it.replace(',', '.').toDoubleOrNull()
        }
        if (expectedValues.size != 2) return false
        val expectedSigns = expectedFirstLawSigns(problemContext) ?: return false
        val work = signedAssignment(message, 'A') ?: return false
        val heat = signedAssignment(message, 'Q') ?: return false
        return work.first == expectedSigns.first &&
                heat.first == expectedSigns.second &&
                work.second == expectedValues[0] &&
                heat.second == expectedValues[1]
    }

    private fun matchesProblemMagnitudes(problemContext: String, message: String): Boolean {
        val expected = extractJValues(problemContext).take(2).mapNotNull {
            it.replace(',', '.').toDoubleOrNull()
        }
        if (expected.size != 2) return false

        val stated = extractJValues(message).take(2).mapNotNull {
            it.replace(',', '.').toDoubleOrNull()
        }.ifEmpty {
            numericLiterals(message).take(2)
        }
        return stated.size == 2 && stated.zip(expected).all { (actual, source) ->
            kotlin.math.abs(actual - source) <= maxOf(0.01, kotlin.math.abs(source) * 0.0001)
        }
    }

    private fun firstLawCompletion(problemContext: String, result: Double): String {
        val values = extractJValues(problemContext).take(2)
        val work = values.getOrNull(0)?.replace(',', '.')?.toDoubleOrNull()
            ?: return "Chính xác! ΔU = ${formatJoules(result)} J. Em muốn thử bài khác hay hỏi thêm về nguyên lí I?"
        val heat = values.getOrNull(1)?.replace(',', '.')?.toDoubleOrNull()
            ?: return "Chính xác! ΔU = ${formatJoules(result)} J. Em muốn thử bài khác hay hỏi thêm về nguyên lí I?"
        val expectedSigns = expectedFirstLawSigns(problemContext)
            ?: return "Chính xác! ΔU = ${formatJoules(result)} J. Em muốn thử bài khác hay hỏi thêm về nguyên lí I?"
        val workValue = formatJoules(work)
        val heatValue = formatJoules(heat)
        val signedWork = if (expectedSigns.first > 0) "+$workValue" else "−$workValue"
        val signedHeat = if (expectedSigns.second > 0) "+$heatValue" else "−$heatValue"
        val operation = if (expectedSigns.second > 0) "$workValue + $heatValue" else "$workValue - $heatValue"
        val outcome = when {
            result > 0 -> "nội năng tăng thêm ${formatJoules(result)} J"
            result < 0 -> "nội năng giảm ${formatJoules(kotlin.math.abs(result))} J"
            else -> "nội năng không đổi"
        }
        return "Chính xác! Ta có A = $signedWork J, Q = $signedHeat J nên ΔU = $operation = ${formatJoules(result)} J " +
                "($outcome).\n" +
                "Em muốn thử bài khác hay hỏi thêm về nguyên lí I?"
    }

    private fun formatJoules(value: Double): String =
        if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

    private fun extractJValues(text: String): List<String> =
        Regex("""(\d+(?:[.,]\d+)?)\s*(?:j|joules?)\b""", RegexOption.IGNORE_CASE)
            .findAll(text)
            .map { it.groupValues[1] }
            .toList()

    private fun limitSentences(value: String, maximum: Int = 3): String {
        val sentences = value.trim().split(Regex("""(?<=[.!?])\s+"""))
        return sentences.take(maximum).joinToString(" ")
    }

    private fun keepOneQuestion(value: String): String {
        val firstQuestion = value.indexOf('?')
        if (firstQuestion < 0) return value
        val secondQuestion = value.indexOf('?', firstQuestion + 1)
        return if (secondQuestion < 0) value else value.substring(0, firstQuestion + 1)
    }

    private fun wasQuestionAlreadyAsked(candidate: String, prior: String): Boolean {
        val candidateQuestion = questionText(candidate)
        val priorQuestion = questionText(prior)
        if (similarPrompt(candidateQuestion, priorQuestion)) return true
        val candidateStem = normalize(candidate.substringBefore('?').substringBefore('.'))
        val priorStem = normalize(prior.substringBefore('?').substringBefore('.'))
        return similarPrompt(candidateStem, priorStem)
    }

    private fun similarPrompt(candidate: String, prior: String): Boolean {
        if (candidate.isBlank() || prior.isBlank()) return false
        if (candidate == prior || candidate.contains(prior) || prior.contains(candidate)) return true
        val candidateWords = candidate.split(' ').filter { it.length > 2 }.toSet()
        val priorWords = prior.split(' ').filter { it.length > 2 }.toSet()
        if (candidateWords.size < 5 || priorWords.size < 5) return false
        return candidateWords.intersect(priorWords).size.toDouble() /
                minOf(candidateWords.size, priorWords.size) >= 0.9
    }

    private fun chooseNonRepeatedPrompt(candidates: List<String>, recentTutorPrompts: List<String>): String =
        candidates.firstOrNull { candidate ->
            recentTutorPrompts.none { wasQuestionAlreadyAsked(candidate, it) }
        }?.let { limitSentences(it) }
            ?: "Ta sẽ tiếp tục từ thông tin mới nhất em vừa nêu."

    private fun questionText(value: String): String =
        normalize(value.substringBeforeLast('?').takeIf { '?' in value }.orEmpty())

    private fun looksLikeProblemStatement(value: String): Boolean {
        val normalized = normalize(value)
        val asksForOutcome = listOf(
            "tinh",
            "tim",
            "bao nhieu",
            "xac dinh",
            "hay so sanh",
            "giai thich",
            "bai toan"
        ).any(normalized::contains)
        return value.length >= 80 && asksForOutcome ||
                Regex("""\d""").containsMatchIn(value) &&
                listOf("tinh", "tim", "bao nhieu", "the tich", "nhiet do").any(normalized::contains)
    }

    private fun isNumericalProblemStatement(value: String): Boolean {
        if (!looksLikeProblemStatement(value)) return false
        val normalized = normalize(value)
        return Regex("""\d""").containsMatchIn(value) ||
                listOf("tinh", "tim", "bao nhieu", "gia tri", "do bien thien").any(normalized::contains)
    }

    private fun normalize(value: String): String =
        Normalizer.normalize(value.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace('đ', 'd')
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()

    private fun conversationStyleReply(
        conversationIntent: ConversationIntent,
        concept: String,
        normalizedTopic: String,
        activeProblemStatement: String,
        previousExplanation: String,
        recentReplies: List<String>
    ): String? {
        val brownian = "brown" in normalizedTopic &&
                ("nhiet" in normalizedTopic || "chuyen dong" in normalizedTopic)
        val secondLaw = listOf(
            "nguyen li ii", "nguyen ly ii", "nguyen li thu hai", "nguyen ly thu hai",
            "second law"
        ).any(normalizedTopic::contains)
        val firstLaw = !secondLaw && listOf(
            "nguyen li 1", "nguyen ly 1", "nguyen li i", "nguyen ly i", "nguyen tac 1",
            "nguyen li thu nhat", "nguyen ly thu nhat",
            "first law", "delta u"
        ).any(normalizedTopic::contains) ||
                ("noi nang" in normalizedTopic && "nen" in normalizedTopic && "toa nhiet" in normalizedTopic)
        val topic = concept.trim().take(180).trimEnd('.', '?', ' ')
            .ifBlank { "chủ đề đang học" }
        val candidates = when (conversationIntent) {
            ConversationIntent.EXPLAIN_MORE -> when {
                brownian -> listOf(
                    "Điểm sâu hơn là chuyển động Brown là dấu hiệu quan sát được của va chạm vi mô: hạt phấn hoa đổi hướng vì lực do các phân tử nước tác dụng tức thời không cân bằng. " +
                            "Còn chuyển động nhiệt là chuyển động hỗn loạn của chính các phân tử nước.",
                    "Khác biệt nằm ở đối tượng: chuyển động nhiệt mô tả từng phân tử cấu tạo nên chất lỏng; chuyển động Brown là đường đi giật cục của hạt nhỏ lơ lửng do các va chạm phân tử."
                )

                firstLaw -> listOf(
                    "Nội năng trong ΔU = A + Q thay đổi theo tổng đại số của A và Q; dấu của từng đại lượng cho biết năng lượng truyền vào hay ra trước khi cộng. " +
                            "Em có thể giải thích vì sao hai đại lượng trái dấu bù trừ nhau không?",
                    "Nếu A và Q trái dấu, chúng bù trừ một phần: độ biến thiên nội năng phụ thuộc phần năng lượng nhận vào còn lại sau khi tính năng lượng truyền ra."
                )

                else -> emptyList()
            }

            ConversationIntent.GIVE_EXAMPLE -> when {
                brownian -> listOf(
                    "Thả một hạt phấn hoa lơ lửng trong giọt nước: dưới kính hiển vi, hạt phấn chuyển động giật cục do các va chạm phân tử nước không cân bằng (chuyển động Brown). " +
                            "Khi đun nóng, chính các phân tử nước chuyển động nhanh hơn; đó là chuyển động nhiệt. Em xác định được hạt nào chuyển động Brown không?"
                )

                firstLaw -> listOf(
                    "Một khối khí nhận công A = +120 J do bị nén, đồng thời truyền ra ngoài Q = −40 J. Theo ΔU = A + Q, " +
                            "độ biến thiên nội năng là ΔU = (+120) + (−40) = +80 J, nên nội năng của khí tăng 80 J."
                )

                else -> emptyList()
            }

            ConversationIntent.WHY_QUESTION -> listOf(
                when {
                    brownian ->
                        "Hạt phấn hoa bị va chạm liên tục bởi các phân tử nước đang chuyển động nhiệt. Ở mỗi thời điểm, số va chạm và động lượng từ các phía không cân bằng, nên hạt phấn đổi hướng liên tục."

                    firstLaw ->
                        "Nội năng thay đổi vì hệ trao đổi năng lượng với môi trường: công tác dụng lên hệ và nhiệt hệ nhận được cộng đại số theo ΔU = A + Q. Dấu âm biểu thị năng lượng truyền ra khỏi hệ."

                    else ->
                        "Nguyên nhân nằm ở cách $topic làm thay đổi đại lượng đang xét; hãy nối điều kiện ban đầu với tương tác hoặc quá trình trực tiếp gây ra hiện tượng."
                }
            )

            ConversationIntent.GIVE_HINT -> listOf(
                if (brownian) {
                    "Gợi ý: hãy phân biệt hạt phấn hoa đang quan sát với các phân tử nước xung quanh; va chạm của đối tượng nào tạo ra chuyển động giật cục?"
                } else {
                    "Gợi ý: bắt đầu từ $topic, xác định đại lượng nào thay đổi và điều kiện vật lí nào chi phối thay đổi đó."
                }
            )

            ConversationIntent.CHECK_UNDERSTANDING -> listOf(
                if (brownian) {
                    "Để tự kiểm tra: trong chuyển động Brown, vật nào là hạt quan sát được và vật nào đang chuyển động nhiệt?"
                } else {
                    "Em thử nói lại ý chính của $topic bằng một câu và nêu điều kiện áp dụng quan trọng nhất nhé."
                }
            )

            ConversationIntent.REPEAT_EXPLANATION -> listOf(
                if (brownian) {
                    "Nói ngắn gọn: phân tử nước chuyển động hỗn loạn; chúng va chạm không đều vào hạt phấn nên hạt phấn cũng rung lắc. Chuyển động của phân tử là chuyển động nhiệt, còn chuyển động của hạt phấn là Brown."
                } else {
                    "Nói ngắn gọn hơn: $topic. ${
                        previousExplanation.substringBefore('?').takeIf { it.isNotBlank() }.orEmpty()
                    }"
                        .trim()
                }
            )

            ConversationIntent.CLARIFY_PREVIOUS_ANSWER -> listOf(
                if (brownian) {
                    "Cụ thể, “không cân bằng” nghĩa là các va chạm từ mọi phía không triệt tiêu nhau đúng tại từng khoảnh khắc; vì thế hạt phấn có hợp lực tức thời và đổi hướng."
                } else {
                    "Cụ thể, ý của câu trước là: $topic. Phần cần giữ riêng là nguyên nhân vật lí, không chỉ tên gọi hay công thức."
                }
            )

            ConversationIntent.COMPARE -> listOf(
                "So sánh hai khái niệm theo điểm giống, điểm khác và ý nghĩa vật lí; nêu rõ điều kiện hoặc đại lượng thể hiện sự phân biệt."
            )

            ConversationIntent.NEW_QUESTION,
            ConversationIntent.CHECK_UNITS,
            ConversationIntent.SOLVE_PROBLEM -> emptyList()
        }
        return candidates.firstOrNull { candidate ->
            recentReplies.none { isRepeatedAssistantReply(candidate, it) }
        }
    }

    private val EXPLAIN_MORE_MARKERS = listOf(
        "explain more", "explain further", "give me more details", "more details",
        "tell me more", "elaborate", "giai thich them", "noi ro hon", "noi ky hon",
        "giai thich ro hon", "phan tich them", "di sau hon", "more details"
    )
    private val GIVE_EXAMPLE_MARKERS = listOf(
        "give an example", "give me an example", "for example", "example", "another example",
        "cho vi du", "vi du", "minh hoa", "lay vi du"
    )
    private val COMPARE_MARKERS = listOf(
        "compare", "so sanh", "phan biet", "khac nhau", "khac biet", "diem giong", "diem khac"
    )
    private val WHY_MARKERS = listOf(
        "why", "tai sao", "vi sao", "vi ly do gi", "nguyen nhan", "ly do nao"
    )
    private val GIVE_HINT_MARKERS = listOf(
        "give me a hint", "give a hint", "hint", "help me", "cho minh goi y", "cho goi y",
        "goi y cho", "goi y", "giang cham lai", "noi cham lai"
    )
    private val CHECK_UNDERSTANDING_MARKERS = listOf(
        "check my understanding", "quiz me", "test me", "kiem tra minh", "kiem tra toi",
        "hoi minh", "em hieu dung khong"
    )
    private val CHECK_UNITS_MARKERS = listOf("check units", "check the units", "kiem tra don vi")
    private val REPEAT_EXPLANATION_MARKERS = listOf(
        "repeat that", "repeat it", "say that again", "again please", "one more time",
        "nhac lai", "noi lai", "giai thich lai", "lap lai", "noi ngan gon", "ngan gon hon"
    )
    private val CLARIFY_PREVIOUS_ANSWER_MARKERS = listOf(
        "clarify that", "what do you mean", "i dont understand", "i do not understand",
        "can you clarify", "lam ro y", "y ban la gi", "chua ro", "noi ro y"
    )
    private val SOLVE_INTENT_MARKERS = listOf("solve this", "solve the problem", "work it out", "giai bai")
    private val FOLLOW_UP_FILLER_WORDS = setOf(
        "about", "again", "can", "could", "does", "dont", "explain", "for", "give", "help",
        "how", "i", "it", "me", "more", "of", "please", "that", "the", "this", "to", "what",
        "why", "with", "you", "your", "them", "one", "time", "details", "further", "better",
        "minh", "em", "cho", "giup", "giai", "thich", "them", "noi", "ro", "hon", "tai", "sao",
        "vi", "du", "goi", "y", "kiem", "tra", "lai", "nua", "phan", "nay", "ve", "cua", "la",
        "nguyen", "nhan", "hien", "tuong", "gi", "vay", "the", "con", "khac", "nhe", "duoc",
        "khong", "cu", "ngan", "gon", "don", "gian", "chi", "tiet", "nhu", "nao", "ay", "do",
        "kia", "day"
    )

    private val SOLVE_REQUESTS = listOf(
        "cach giai",
        "cach lam",
        "cach tinh",
        "huong dan giai",
        "huong dan em giai",
        "giai bai nay",
        "lam bai nay the nao",
        "lam the nao",
        "bat dau tu dau",
        "chi cach lam",
        "how do i solve",
        "how to solve",
        "solve",
        "solve this",
        "solve the problem",
        "work it out"
    )

    private val DIRECT_SOLVE_REQUESTS = setOf(
        "solve",
        "solve problem",
        "giai",
        "giai bai",
        "giai giup",
        "giai giup em",
        "giup",
        "giup em",
        "huong dan"
    )

    private val ACKNOWLEDGMENT_PREFIX =
        Regex("""^(?:dung roi|dung vay|chinh xac|tot lam|ok|okay)\s*[,!.:;-]*\s*""")

    private val GENERIC_QUESTIONS = listOf(
        "dai luong nao da biet dai luong nao can tim",
        "em co the neu du kien va kiem tra mot dieu kien",
        "em se bat dau tu dau",
        "hay tu kiem tra mot buoc nho hon",
        "ap dung dieu kien lien quan vao mot vi du don gian",
        "chon mot dai luong hoac dieu kien can kiem tra truoc",
        "kiem tra mot dieu kien don vi hoac dau"
    )

    private val NUMERICAL_TUTOR_CUES = listOf(
        "delta u",
        "he dang xet",
        "dai luong trang thai",
        "thay so",
        "don vi",
        "tinh tiep",
        "bao nhieu",
        "dau cua",
        "cong khi",
        "nhiet luong"
    )
}
