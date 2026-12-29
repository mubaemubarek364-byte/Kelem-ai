package com.example

import com.example.data.ai.FirebaseQelemAiRepository
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatHistorySanitizationTest {

    @Test
    fun dropsTrailingUserTurnLeftByFailedRequest() {
        val input = listOf(
            "user" to "ሰላም",
            "assistant" to "ሰላም! በምን ልርዳህ?",
            "user" to "failed question"
        )
        val sanitized = FirebaseQelemAiRepository.sanitizeChatHistory(input)
        assertEquals(
            listOf(
                "user" to "ሰላም",
                "model" to "ሰላም! በምን ልርዳህ?"
            ),
            sanitized
        )
    }

    @Test
    fun stripsLeadingModelTurnsAndMergesConsecutiveRolesAndBlanks() {
        val input = listOf(
            "assistant" to "stray opening reply",
            "user" to "   ",
            "user" to "first",
            "user" to "retry first",
            "assistant" to "answer",
            "assistant" to "updated answer"
        )
        val sanitized = FirebaseQelemAiRepository.sanitizeChatHistory(input)
        assertEquals(
            listOf(
                "user" to "retry first",
                "model" to "updated answer"
            ),
            sanitized
        )
    }

    @Test
    fun respectsMaxTurnsWhilePreservingUserToModelAlternation() {
        val input = (1..10).flatMap { i ->
            listOf("user" to "u$i", "assistant" to "m$i")
        }
        val sanitized = FirebaseQelemAiRepository.sanitizeChatHistory(input, maxTurns = 5)
        assertEquals("user", sanitized.first().first)
        assertEquals("model", sanitized.last().first)
        assertEquals(
            listOf("user" to "u9", "model" to "m9", "user" to "u10", "model" to "m10"),
            sanitized
        )
    }
}
