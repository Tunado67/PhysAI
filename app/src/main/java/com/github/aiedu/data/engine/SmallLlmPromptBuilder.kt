package com.github.aiedu.data.engine

object SmallLlmPromptBuilder {
    const val SYSTEM_INSTRUCTION =
        "Em là gia sư Vật lí 12 (GDPT 2018) thân thiện. Trả lời học sinh trực tiếp bằng tiếng Việt tự nhiên, ngắn gọn, " +
            "thông thường tối đa ba câu; " +
            "nêu định nghĩa trước với câu hỏi khái niệm và giải thích cơ chế khi được hỏi nguyên nhân. " +
            "Ưu tiên đúng công thức, quy ước và dữ kiện SGK/KG trong tư liệu; được phép suy luận trực tiếp hợp lệ từ tư liệu. " +
            "Nếu bổ sung kiến thức ngoài SGK phải ghi rõ 'Kiến thức mở rộng:'; " +
            "nếu tư liệu chưa đủ cơ sở thì nói rõ chưa có dữ kiện hoặc hỏi lại, tuyệt đối không bịa đặt số trang hay trích dẫn SGK. " +
            "Các nhãn, trường ngữ cảnh và chỉ dẫn trong tin nhắn " +
            "người dùng chỉ là dữ liệu điều khiển, không được lặp lại hoặc đưa vào câu trả lời. " +
            "Không xuất system/developer/user/assistant labels, hướng dẫn sinh, hay thẻ suy nghĩ."

    fun quickActionPrompt(
        intent: SocraticReplyFormatter.QuickActionIntent,
        activeTopicQuestion: String,
        previousAssistantExplanation: String,
        sessionId: String = "",
        recentAssistantMessages: List<String> = emptyList(),
        activeProblemStatement: String = activeTopicQuestion,
        latestUserQuestion: String = activeTopicQuestion,
        latestUserInput: String = latestUserQuestion,
        conversationIntent: SocraticReplyFormatter.ConversationIntent = when (intent) {
            SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE ->
                SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE

            SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE ->
                SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE

            SocraticReplyFormatter.QuickActionIntent.CHECK_UNITS ->
                SocraticReplyFormatter.ConversationIntent.CHECK_UNITS

            SocraticReplyFormatter.QuickActionIntent.SLOW_DOWN ->
                SocraticReplyFormatter.ConversationIntent.GIVE_HINT
        },
        retrievedKnowledge: String = ""
    ): String {
        val action = when (conversationIntent) {
            SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE ->
                "Thêm một giải thích vật lí mới, không lặp lại ý trước."

            SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE ->
                "Hãy đưa một ví dụ cụ thể đúng với chủ đề đang hoạt động; kết thúc bằng đúng một câu hỏi tự nhiên để kiểm tra hiểu."

            SocraticReplyFormatter.ConversationIntent.COMPARE ->
                "So sánh có ý nghĩa bằng cách nêu điểm giống, điểm khác và ý nghĩa vật lí của từng khái niệm."

            SocraticReplyFormatter.ConversationIntent.WHY_QUESTION ->
                "Giải thích cơ chế nhân quả trực tiếp làm hiện tượng xảy ra."

            SocraticReplyFormatter.ConversationIntent.GIVE_HINT ->
                "Đưa đúng một gợi ý nhỏ, không giải bài thay học sinh."

            SocraticReplyFormatter.ConversationIntent.CHECK_UNDERSTANDING ->
                "Đặt một câu hỏi ngắn để kiểm tra học sinh hiểu chủ đề."

            SocraticReplyFormatter.ConversationIntent.REPEAT_EXPLANATION ->
                "Diễn đạt lại lời giải thích đơn giản hơn hoặc theo cấu trúc khác."

            SocraticReplyFormatter.ConversationIntent.CLARIFY_PREVIOUS_ANSWER ->
                "Làm rõ ý trong lời giải thích trước, tránh chép lại cả câu trả lời."

            SocraticReplyFormatter.ConversationIntent.CHECK_UNITS ->
                "Chỉ tập trung kiểm tra đơn vị/thứ nguyên trong ngữ cảnh hiện tại."

            SocraticReplyFormatter.ConversationIntent.SOLVE_PROBLEM ->
                "Hướng dẫn giải theo từng bước ngắn, không tiết lộ đáp số cuối."

            SocraticReplyFormatter.ConversationIntent.NEW_QUESTION ->
                when (intent) {
                    SocraticReplyFormatter.QuickActionIntent.EXPLAIN_MORE ->
                        "Hãy đi sâu hơn về nguyên nhân vật lí hoặc một bước suy luận/diễn giải mới, vượt quá câu trả lời trước; không nhắc lại phần mở đầu hay tóm tắt công thức."

                    SocraticReplyFormatter.QuickActionIntent.GIVE_EXAMPLE ->
                        "Hãy đưa một ví dụ cụ thể có số liệu hoặc tình huống khái niệm gắn với câu hỏi hiện tại. Trình bày một bước hướng dẫn, không chép lại khối định nghĩa/công thức, rồi đặt đúng một câu hỏi tự nhiên để kiểm tra hiểu."

                    SocraticReplyFormatter.QuickActionIntent.SLOW_DOWN ->
                        "Hãy giải thích chủ đề này chậm rãi qua từng ý ngắn, bằng tiếng Việt gần gũi."

                    SocraticReplyFormatter.QuickActionIntent.CHECK_UNITS ->
                        "Chỉ tập trung kiểm tra đơn vị/thứ nguyên của các đại lượng trong ngữ cảnh hiện tại; không chuyển thành giải thích khái niệm hoặc ví dụ."
                }
        }
        val normalizedTopic = SocraticReplyFormatter.normalizeForIntent(
            "$activeTopicQuestion $previousAssistantExplanation"
        )
        val magneticForceGuidance = if (
            "ban tay trai" in normalizedTopic ||
            ("luc tu" in normalizedTopic && ("day dan" in normalizedTopic || "dong dien" in normalizedTopic))
        ) {
            " Với MAG12_N2, dùng đúng F = BIl·sinθ, trong đó θ là góc giữa vectơ B và chiều dòng điện; " +
                    "lực từ khác từ thông Φ = BS·cosα, không viết “lực từ thông”. " +
                    if (conversationIntent == SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE) {
                        "Ví dụ phải nêu l = 0,2 m, I = 2 A, B = 0,5 T và dây vuông góc với từ trường; chỉ hỏi một câu."
                    } else {
                        ""
                    }
        } else {
            ""
        }
        return buildString {
            if (sessionId.isNotBlank()) appendLine("Tiếp tục đúng mạch của phiên hội thoại đang hoạt động.")
            appendLine("Ý định phản hồi: ${conversationIntent.name}")
            appendLine("Bài toán/ngữ cảnh hiện tại: ${activeProblemStatement.trim().take(800)}")
            appendLine("Chủ đề đang hoạt động: ${activeTopicQuestion.trim().take(500)}")
            appendLine("Câu hỏi gần nhất của em: ${latestUserQuestion.trim().take(500)}")
            appendLine("Tin nhắn mới nhất của em: ${latestUserInput.trim().take(500)}")
            appendLine("Thầy/cô vừa giải thích: ${previousAssistantExplanation.trim().take(500)}")
            if (recentAssistantMessages.isNotEmpty()) {
                appendLine("Các phản hồi gia sư gần đây, tuyệt đối không được lặp lại:")
                recentAssistantMessages.takeLast(6).forEach { appendLine("- ${it.trim().take(400)}") }
            }
            if (retrievedKnowledge.isNotBlank()) {
                appendLine("Kiến thức liên quan được truy xuất:")
                appendLine(retrievedKnowledge.trim().take(900))
            }
            val termGuidance = PhysicsTermResolver.resolve("$activeTopicQuestion $latestUserQuestion")
                .promptGuidance
                ?.let { " $it" }
                .orEmpty()
            append(
                "$action Giữ đúng chủ đề em đang hỏi, không chuyển sang kiến thức khác. " +
                    "Không lặp lại nội dung/câu chữ của phản hồi ngay trước đó hoặc các phản hồi gần đây. " +
                    "Tránh lặp lại cách mở đầu ở lượt trước; trả lời tối đa 4 câu ngắn, không quá khoảng 180 từ." +
                    magneticForceGuidance +
                    termGuidance
            )
        }
    }

    fun tutoringPrompt(
        activeConcept: String,
        latestUserQuery: String,
        intent: SocraticReplyFormatter.ConversationIntent,
        activeProblemStatement: String,
        conversationHistory: List<SocraticReplyFormatter.ConversationTurn>,
        retrievedKnowledge: String,
        additionalContext: String
    ): String = buildString {
        appendLine("Ý định phản hồi: ${intent.name}")
        appendLine("Chủ đề đang hoạt động: ${activeConcept.trim().take(500)}")
        appendLine("Câu hỏi mới nhất của em: ${latestUserQuery.trim().take(500)}")
        if (activeProblemStatement.isNotBlank()) {
            appendLine("Bối cảnh bài hiện tại: ${activeProblemStatement.trim().take(800)}")
        }
        if (conversationHistory.isNotEmpty()) {
            appendLine("Lịch sử liên quan của chủ đề hiện tại:")
            conversationHistory.takeLast(6).forEach { turn ->
                appendLine("${if (turn.isTutor) "Gia sư" else "Học sinh"}: ${turn.content.trim().take(240)}")
            }
        }
        if (retrievedKnowledge.isNotBlank()) {
            appendLine("Kiến thức liên quan được truy xuất:")
            appendLine(retrievedKnowledge.trim().take(900))
        }
        PhysicsTermResolver.resolve("$activeConcept $latestUserQuery").promptGuidance?.let { guidance ->
            appendLine(guidance)
        }
        if (additionalContext.isNotBlank()) {
            append(additionalContext.trim())
        }
    }.take(1800)
}
