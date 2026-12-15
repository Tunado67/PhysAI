package com.github.aiedu

import com.github.aiedu.data.ChatMessage
import com.github.aiedu.data.ChatMessageSpeaker
import com.github.aiedu.data.chatMessageSpeaker
import com.github.aiedu.data.chronologicalChatMessages
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatMessageOrderingTest {
    @Test
    fun chatTimelineUsesTimestampThenInsertionIdAndKeepsSenderRoles() {
        val laterTutor = message(id = 3, role = "tutor", createdAt = 200)
        val learner = message(id = 2, role = "learner", createdAt = 100)
        val openingTutor = message(id = 1, role = "tutor", createdAt = 100)

        val timeline = chronologicalChatMessages(listOf(laterTutor, learner, openingTutor))

        assertEquals(listOf(1L, 2L, 3L), timeline.map { it.id })
        assertEquals(ChatMessageSpeaker.TUTOR, chatMessageSpeaker(timeline[0].role))
        assertEquals(ChatMessageSpeaker.LEARNER, chatMessageSpeaker(timeline[1].role))
        assertEquals(ChatMessageSpeaker.TUTOR, chatMessageSpeaker(timeline[2].role))
    }

    private fun message(id: Long, role: String, createdAt: Long) = ChatMessage(
        id = id,
        sessionId = "session",
        nodeId = "TH12_N1",
        role = role,
        content = role,
        createdAt = createdAt
    )
}
