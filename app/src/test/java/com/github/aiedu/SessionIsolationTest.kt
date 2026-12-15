package com.github.aiedu

import com.github.aiedu.data.ChatMessage
import com.github.aiedu.data.chatMessagesForSession
import com.github.aiedu.ui.AppDestination
import com.github.aiedu.ui.AppUiState
import com.github.aiedu.ui.forSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionIsolationTest {
    @Test
    fun switchingSessionClearsTransientConversationState() {
        val previous = AppUiState(
            activeSessionId = "old-session",
            selectedNode = "TH12_N1",
            destination = AppDestination.SETTINGS,
            input = "old question",
            attachedImageUri = "content://old-image",
            attachedImageLabel = "old image",
            turn = testTurn(),
            loading = true,
            bannerMessage = "old error",
            topicFocus = "old topic"
        )

        val next = previous.forSession("new-session", "TH12_N2")

        assertEquals("new-session", next.activeSessionId)
        assertEquals("TH12_N2", next.selectedNode)
        assertEquals(AppDestination.CHAT, next.destination)
        assertEquals("", next.input)
        assertNull(next.attachedImageUri)
        assertNull(next.attachedImageLabel)
        assertNull(next.turn)
        assertEquals(false, next.loading)
        assertNull(next.bannerMessage)
        assertNull(next.topicFocus)
    }

    @Test
    fun visibleMessagesAreRestrictedToTheActiveSession() {
        val messages = listOf(
            message("old-session", "old question"),
            message("new-session", "new question")
        )

        assertEquals(
            listOf("new question"),
            chatMessagesForSession(messages, "new-session").map { it.content }
        )
    }

    private fun message(sessionId: String, content: String) = ChatMessage(
        sessionId = sessionId,
        nodeId = "TH12_N1",
        role = "learner",
        content = content
    )

    private fun testTurn() = com.github.aiedu.data.LearningTurnResponse(
        prompt = "old reply",
        tier = "T1",
        targetNodeId = "TH12_N1",
        rootCauseNodeId = null,
        updatedMastery = 0.4,
        classification = null,
        errorCode = null,
        hintCount = 0,
        hintCap = 3
    )
}
