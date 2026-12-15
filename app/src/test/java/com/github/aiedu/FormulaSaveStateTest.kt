package com.github.aiedu

import com.github.aiedu.data.RagFormulaReference
import com.github.aiedu.data.FormulaMatcher
import com.github.aiedu.data.SavedFormula
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormulaSaveStateTest {
    @Test
    fun formulaIsSavedOnlyForTheExactFormulaAndTurn() {
        val reference = RagFormulaReference(
            formula = "Q = mcΔT",
            nodeId = "TH12_N1",
            sourceId = "RAG_TH12_N1_01"
        )
        val saved = SavedFormula(
            formula = reference.formula,
            nodeId = reference.nodeId,
            sourceId = reference.sourceId,
            savedAt = 1,
            turnMessageId = 42
        )

        assertTrue(saved.matches(reference, 42))
        assertFalse(saved.matches(reference, 43))
        assertFalse(
            saved.matches(
                reference.copy(formula = "Q = mcΔT + C"),
                42
            )
        )
        assertFalse(
            saved.matches(
                reference.copy(sourceId = "other-source"),
                42
            )
        )
    }

    @Test
    fun legacySavedFormulaDoesNotMarkAnyTurnSaved() {
        val reference = RagFormulaReference("Q = mcΔT", "TH12_N1", "RAG_TH12_N1_01")
        val legacySaved = SavedFormula(
            formula = reference.formula,
            nodeId = reference.nodeId,
            sourceId = reference.sourceId,
            savedAt = 1
        )

        assertFalse(legacySaved.matches(reference, 42))
    }

    @Test
    fun duplicateFormulaVariantsCollapseToOneSaveActionAndMatchIdempotently() {
        val references = listOf(
            RagFormulaReference("N = N₀·e^(−λt)", "NUC12_N4", "RAG_NUC12_N4"),
            RagFormulaReference("N=N_0 · e^(-λt)", "NUC12_N4", "RAG_NUC12_N4")
        )

        assertEquals(1, FormulaMatcher.deduplicateReferences(references).size)

        val firstSave = SavedFormula(
            formula = references.first().formula,
            nodeId = references.first().nodeId,
            sourceId = references.first().sourceId,
            savedAt = 1,
            turnMessageId = 42
        )
        assertTrue(firstSave.matches(references.last(), 42))
        assertFalse(firstSave.matches(references.last(), 43))
    }
}
