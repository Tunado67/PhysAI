package com.github.aiedu

import com.github.aiedu.data.LearningTurnResponse
import com.github.aiedu.data.engine.OnDeviceSocraticEngine
import com.github.aiedu.voice.VoiceTutorController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LearningStateTest {
    @Test
    fun responsePreservesTierHintCapAndSpoilerSafety() {
        val response = LearningTurnResponse(
            prompt = "Hãy xác định đại lượng đã biết trước.",
            tier = "T2",
            targetNodeId = "TH12_N1",
            rootCauseNodeId = "TH12_N1",
            updatedMastery = 0.62,
            classification = "CONCEPT_GAP",
            errorCode = "ERR_TH12_01_A",
            hintCount = 2,
            hintCap = 3,
            spoilerSafe = true
        )
        assertEquals("T2", response.tier)
        assertEquals(3, response.hintCap)
        assertTrue(response.spoilerSafe)
    }

    @Test
    fun antiSpoilerGuardBlocksDirectFinalAnswers() {
        val (_, blocked) = OnDeviceSocraticEngine.antiSpoilerGuard("Đáp án là: 150 J")
        assertTrue(blocked)
    }

    @Test
    fun voiceSentenceSplitterProducesNaturalChunks() {
        val sentences = VoiceTutorController.splitIntoSentences(
            "**Bước 1:** Kiểm tra `ΔU = A + Q`. Khí nhận nhiệt nên Q > 0; khí sinh công nên A < 0. Em thử thay dấu xem?"
        )
        assertTrue(sentences.size >= 2)
        assertTrue(sentences.none { it.contains("**") || it.contains("`") })
    }
}
