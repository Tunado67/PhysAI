package com.github.aiedu

import com.github.aiedu.data.engine.LocalFirstTutoringPolicy
import com.github.aiedu.data.engine.SocraticReplyFormatter.ConversationIntent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalFirstTutoringPolicyTest {
    @Test
    fun localFirstModeRequiresModelForConceptualAndRequestedFollowUpIntents() {
        val requiredIntents = listOf(
            ConversationIntent.EXPLAIN_MORE,
            ConversationIntent.GIVE_EXAMPLE,
            ConversationIntent.WHY_QUESTION
        )

        requiredIntents.forEach { intent ->
            assertTrue(
                intent.name,
                LocalFirstTutoringPolicy.requiresLocalModel(
                    enabled = true,
                    intent = intent,
                    isConceptualQuestion = false
                )
            )
        }
        assertTrue(
            LocalFirstTutoringPolicy.requiresLocalModel(
                enabled = true,
                intent = ConversationIntent.NEW_QUESTION,
                isConceptualQuestion = true
            )
        )
        assertFalse(
            LocalFirstTutoringPolicy.requiresLocalModel(
                enabled = true,
                intent = ConversationIntent.NEW_QUESTION,
                isConceptualQuestion = true,
                hasDeterministicConceptualResponse = true
            )
        )
        assertFalse(
            LocalFirstTutoringPolicy.requiresLocalModel(
                enabled = false,
                intent = ConversationIntent.NEW_QUESTION,
                isConceptualQuestion = true
            )
        )
    }

    @Test
    fun configuredByokKeyIsNotRoutedWhenLocalModelIsRequired() {
        assertFalse(LocalFirstTutoringPolicy.shouldRouteByok("preserved-key", true))
        assertTrue(LocalFirstTutoringPolicy.shouldRouteByok("preserved-key", false))
        assertFalse(LocalFirstTutoringPolicy.shouldRouteByok("", false))
    }
}
