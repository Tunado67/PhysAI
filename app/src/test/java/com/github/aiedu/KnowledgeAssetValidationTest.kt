package com.github.aiedu

import com.github.aiedu.data.engine.KnowledgeAssetLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class KnowledgeAssetValidationTest {
    @Test
    fun legacyRagRecordsDefaultToVersionOne() {
        val rag = KnowledgeAssetLoader.parseRag(
            """{"id":"RC_TH12_N1_01","type":"rule_card","node_id":"TH12_N1","chapter":"THERM","title":"First law","summary_gdpt2018":"ΔU = A + Q"}"""
        )

        assertEquals(1, rag.ruleCardsByNode.getValue("TH12_N1").schemaVersion)
    }

    @Test
    fun duplicateAndUnsupportedRagRecordsFailFast() {
        val duplicate = """{"id":"R1","type":"rule_card","node_id":"TH12_N1","chapter":"THERM"}"""
        assertThrows(IllegalArgumentException::class.java) {
            KnowledgeAssetLoader.parseRag("$duplicate\n$duplicate")
        }
        assertThrows(IllegalArgumentException::class.java) {
            KnowledgeAssetLoader.parseRag("""{"id":"R2","type":"unknown","node_id":"TH12_N1"}""")
        }
    }

    @Test
    fun graphPrerequisitesMustExistAndBeAcyclic() {
        val missing = """{"nodes":[{"id":"TH12_N1","chapter":"THER","prerequisites":["TH12_N2"]}]}"""
        val cycle = """{"nodes":[{"id":"TH12_N1","chapter":"THER","prerequisites":["TH12_N2"]},{"id":"TH12_N2","chapter":"THER","prerequisites":["TH12_N1"]}]}"""

        assertThrows(IllegalArgumentException::class.java) { KnowledgeAssetLoader.parseKg(missing) }
        assertThrows(IllegalArgumentException::class.java) { KnowledgeAssetLoader.parseKg(cycle) }
    }
}
