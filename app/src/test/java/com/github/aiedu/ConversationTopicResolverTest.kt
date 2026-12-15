package com.github.aiedu

import com.github.aiedu.data.engine.ConversationTopicResolver
import com.github.aiedu.data.engine.SocraticReplyFormatter
import com.github.aiedu.data.engine.TopicTransition
import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationTopicResolverTest {
    @Test
    fun distinguishesTopicContinuityFromIndependentQuestions() {
        val cases = listOf(
            Case(
                name = "Brownian explain-more command",
                previous = "Chuyển động Brown là gì?",
                current = "Giải thích thêm",
                transition = TopicTransition.FOLLOW_UP,
                currentTopicId = null,
                intent = SocraticReplyFormatter.ConversationIntent.EXPLAIN_MORE
            ),
            Case(
                name = "Brownian why question",
                previous = "Chuyển động Brown là gì?",
                current = "Tại sao chuyển động Brown xảy ra?",
                transition = TopicTransition.FOLLOW_UP,
                currentTopicId = "brownian_motion",
                intent = SocraticReplyFormatter.ConversationIntent.WHY_QUESTION
            ),
            Case(
                name = "Brownian example command",
                previous = "Chuyển động Brown là gì?",
                current = "Cho ví dụ",
                transition = TopicTransition.FOLLOW_UP,
                currentTopicId = null,
                intent = SocraticReplyFormatter.ConversationIntent.GIVE_EXAMPLE
            ),
            Case(
                name = "Brownian comparison to first law",
                previous = "Chuyển động nhiệt khác gì chuyển động Brown?",
                current = "Nguyên lí I nhiệt động lực học là gì?",
                transition = TopicTransition.NEW_TOPIC,
                currentTopicId = "thermodynamics_first_law",
                intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION
            ),
            Case(
                name = "First law to second law",
                previous = "Nguyên lí I nhiệt động lực học là gì?",
                current = "Nguyên lí II nhiệt động lực học là gì?",
                transition = TopicTransition.NEW_TOPIC,
                currentTopicId = "thermodynamics_second_law",
                intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION
            ),
            Case(
                name = "Thermodynamics to magnetic field",
                previous = "Nhiệt động lực học là gì?",
                current = "Từ trường là gì?",
                transition = TopicTransition.NEW_TOPIC,
                currentTopicId = "magnetic_field",
                intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION
            ),
            Case(
                name = "Magnetic field to radioactivity",
                previous = "Từ trường là gì?",
                current = "Phóng xạ là gì?",
                transition = TopicTransition.NEW_TOPIC,
                currentTopicId = "radioactivity",
                intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION
            ),
            Case(
                name = "Numerical solution to concept",
                previous = "Khối khí nhận công 120 J và tỏa nhiệt 40 J. Tính độ biến thiên nội năng.",
                current = "Nguyên lí I nhiệt động lực học là gì?",
                transition = TopicTransition.NEW_TOPIC,
                currentTopicId = "thermodynamics_first_law",
                intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION
            ),
            Case(
                name = "RAG answer to unrelated concept",
                previous = "Chuyển động Brown là gì?",
                current = "Nguyên lí I nhiệt động lực học là gì?",
                transition = TopicTransition.NEW_TOPIC,
                currentTopicId = "thermodynamics_first_law",
                intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION
            ),
            Case(
                name = "Same chapter with different concept",
                previous = "Chuyển động Brown là gì?",
                current = "Chuyển động nhiệt là gì?",
                transition = TopicTransition.NEW_TOPIC,
                currentTopicId = "thermal_motion",
                intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION
            ),
            Case(
                name = "Comparison between two new concepts",
                previous = "Chuyển động Brown là gì?",
                current = "So sánh nguyên lí I và nguyên lí II nhiệt động lực học.",
                transition = TopicTransition.NEW_COMPARISON,
                currentTopicId = "comparison:thermodynamics_first_law+thermodynamics_second_law",
                intent = SocraticReplyFormatter.ConversationIntent.COMPARE
            ),
            Case(
                name = "Difference between Brownian and thermal motion",
                previous = "Chuyển động Brown là gì?",
                current = "Sự khác biệt giữa chuyển động Brown và chuyển động nhiệt là gì?",
                transition = TopicTransition.NEW_COMPARISON,
                currentTopicId = "comparison:brownian_motion+thermal_motion",
                intent = SocraticReplyFormatter.ConversationIntent.COMPARE
            ),
            Case(
                name = "Context-dependent thermodynamics follow-up",
                previous = "Nguyên lí I nhiệt động lực học là gì?",
                current = "Vậy nhiệt lượng có phải là nội năng không?",
                transition = TopicTransition.FOLLOW_UP,
                currentTopicId = "thermodynamics_energy",
                intent = SocraticReplyFormatter.ConversationIntent.NEW_QUESTION,
                resolvedTopic = "Vậy nhiệt lượng có phải là nội năng không?"
            )
        )

        cases.forEach { case ->
            val resolution = ConversationTopicResolver.resolve(
                message = case.current,
                previousUserMessage = case.previous,
                activeTopicBefore = case.previous,
                intent = SocraticReplyFormatter.classifyConversationIntent(case.current)
            )
            assertEquals(case.name, case.transition, resolution.transition)
            assertEquals(case.name, case.currentTopicId, resolution.currentTopicId)
            assertEquals(case.name, case.intent,
                SocraticReplyFormatter.classifyConversationIntent(case.current))
            val expectedResolvedTopic = case.resolvedTopic ?: if (resolution.isFollowUp) {
                case.previous
            } else {
                case.current
            }
            assertEquals(case.name, expectedResolvedTopic, resolution.resolvedTopic)
        }
    }

    private data class Case(
        val name: String,
        val previous: String,
        val current: String,
        val transition: TopicTransition,
        val currentTopicId: String?,
        val intent: SocraticReplyFormatter.ConversationIntent,
        val resolvedTopic: String? = null
    )
}
