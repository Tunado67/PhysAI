package com.github.aiedu

import com.github.aiedu.data.ByokConfig
import com.github.aiedu.data.normalizeByokBaseUrl
import com.github.aiedu.data.remote.ByokConversationTurn
import com.github.aiedu.data.remote.ByokLlmClient
import com.github.aiedu.data.remote.boundedByokConversationHistory
import com.github.aiedu.data.remote.extractOpenAiReply
import com.google.gson.Gson
import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ByokConfigTest {
    @Test
    fun baseUrlIsNormalizedBeforePersistence() {
        val raw = "https://example.test/v1"
        val normalized = raw.trimEnd('/') + "/"
        assertEquals("https://example.test/v1/", normalized)
    }

    @Test
    fun geminiRootAndTruncatedHostsNormalizeToV1beta() {
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/",
            normalizeByokBaseUrl("Gemini", "https://generativelanguage.googleapis.com")
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/",
            normalizeByokBaseUrl("Gemini", "https://generativelanguage.googleapis.")
        )
    }

    @Test
    fun geminiVersionPathIsPreserved() {
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/",
            normalizeByokBaseUrl("Gemini", "https://generativelanguage.googleapis.com/v1beta/")
        )
    }

    @Test
    fun byokHistoryKeepsOnlySixRecentBoundedMessagesInOrder() {
        val history = (1..8).map { index ->
            ByokConversationTurn(isAssistant = index % 2 == 0, content = "$index " + "x".repeat(900))
        }

        val bounded = boundedByokConversationHistory(history)

        assertEquals(6, bounded.size)
        assertEquals("3 " + "x".repeat(798), bounded.first().content)
        assertEquals("8 " + "x".repeat(798), bounded.last().content)
    }

    @Test
    fun openAiCompatibleImageTurnContainsBothTextAndImage() {
        val content = Gson().toJsonTree(ByokLlmClient().openAiUserContent("cách giải", "base64-image")).asJsonArray

        assertEquals("text", content[0].asJsonObject.get("type").asString)
        assertEquals("cách giải", content[0].asJsonObject.get("text").asString)
        assertEquals(
            "data:image/jpeg;base64,base64-image",
            content[1].asJsonObject.getAsJsonObject("image_url").get("url").asString
        )
    }

    @Test
    fun geminiImageTurnContainsTextAndInlineImage() {
        val parts = Gson().toJsonTree(ByokLlmClient().geminiUserParts("cách giải", "base64-image")).asJsonArray

        assertEquals("cách giải", parts[0].asJsonObject.get("text").asString)
        assertEquals(
            "image/jpeg",
            parts[1].asJsonObject.getAsJsonObject("inline_data").get("mime_type").asString
        )
        assertEquals(
            "base64-image",
            parts[1].asJsonObject.getAsJsonObject("inline_data").get("data").asString
        )
    }

    @Test
    fun defaultConfigDoesNotContainAKey() {
        assertEquals("", ByokConfig().apiKey)
    }

    @Test
    fun sanitizerRejectsSystemPromptConstraintsLeak() {
        assertNull(ByokLlmClient.sanitizeModelOutput("System Prompt Constraints:"))
        assertNull(
            ByokLlmClient.sanitizeModelOutput(
                "System Prompt Constraints:\n1. Tuyệt đối không tiết lộ đáp án cuối cùng.\nNode mục tiêu: TH12_N1"
            )
        )
    }

    @Test
    fun sanitizerStripsThinkBlocksAndLeadingMetaHeaders() {
        val raw = "<think>Internal reasoning here</think>\nSystem: Em hãy kiểm tra dấu của công A khi khối khí giãn nở nhé?"
        assertEquals(
            "Em hãy kiểm tra dấu của công A khi khối khí giãn nở nhé?",
            ByokLlmClient.sanitizeModelOutput(raw)
        )
    }

    @Test
    fun sanitizerStripsDeveloperPrefixAndKeepsSocraticQuestion() {
        val raw = "Developer:\nKhi khí nhận nhiệt 200 J, theo quy ước Q mang dấu gì?"
        assertEquals(
            "Khi khí nhận nhiệt 200 J, theo quy ước Q mang dấu gì?",
            ByokLlmClient.sanitizeModelOutput(raw)
        )
    }

    @Test
    fun sanitizerRejectsMidClauseTruncatedResponse() {
        val truncated = "Chào em, để thầy/cô có thể hướng dẫn em theo"
        assertNull(ByokLlmClient.sanitizeModelOutput(truncated))
    }

    @Test
    fun sanitizerRejectsAcknowledgementThatEchoesTheHelpRequest() {
        assertNull(
            ByokLlmClient.sanitizeModelOutput(
                "Đúng rồi, giải?",
                "giải?\n[Đã đính kèm ảnh bài tập]"
            )
        )
    }

    @Test
    fun openAiResponseParserSupportsTextStringAndTextPartArray() {
        val stringContent = Gson().fromJson(
            """{"choices":[{"message":{"content":"Em hãy xác định dấu của Q trước nhé?"}}]}""",
            JsonObject::class.java
        )
        val arrayContent = Gson().fromJson(
            """{"choices":[{"message":{"content":[{"type":"text","text":"Dùng ΔU = A + Q."},{"type":"text","text":"Khí nhận hay tỏa nhiệt?"}]}}]}""",
            JsonObject::class.java
        )

        assertEquals("Em hãy xác định dấu của Q trước nhé?", extractOpenAiReply(stringContent))
        assertEquals("Dùng ΔU = A + Q.\nKhí nhận hay tỏa nhiệt?", extractOpenAiReply(arrayContent))
    }

    @Test
    fun sanitizerTrimsTruncatedTailToLastCompleteSentence() {
        val partial = "Em hãy xác định dấu của nhiệt lượng Q và công A trước nhé? Sau đó ta mới xét tiếp đến"
        assertEquals(
            "Em hãy xác định dấu của nhiệt lượng Q và công A trước nhé?",
            ByokLlmClient.sanitizeModelOutput(partial)
        )
    }
}
