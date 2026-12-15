package com.github.aiedu

import com.github.aiedu.data.StudentAttemptEvaluator
import com.github.aiedu.data.FormulaMatcher
import com.github.aiedu.ui.components.PhysicsMathText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhysicsFormulaAndAttemptTest {
    @Test
    fun recognizesConsistentSignedFirstLawEquationWithoutFalseError() {
        assertTrue(StudentAttemptEvaluator.hasConsistentArithmeticEquation("ΔU = Q + A = -40 + 120 = 80 J"))
        assertFalse(StudentAttemptEvaluator.hasConsistentArithmeticEquation("ΔU = Q + A = -40 + 120 = 60 J"))
    }

    @Test
    fun convertsLatexDelimitersCommandsAndFractionsToReadablePhysicsText() {
        val rendered = PhysicsMathText.toDisplayText(
            """$$\Delta U = \frac{Q}{m} + \text{A}^2;\quad N = N_0 \cdot e^{-\lambda t}$$"""
        )

        assertFalse(rendered.contains("$"))
        assertFalse(rendered.contains("\\Delta"))
        assertTrue(rendered.contains("Δ U"))
        assertTrue(rendered.contains("(Q)/(m)"))
        assertTrue(rendered.contains("A²"))
        assertTrue(rendered.contains("N₀"))
        assertTrue(rendered.contains("·"))
        assertTrue(rendered.contains("λ"))
        assertFalse(rendered.contains("\\lambda"))
    }

    @Test
    fun preservesUnsupportedOrMalformedLatexInsteadOfDroppingItsSymbols() {
        assertEquals(
            """\unknown{x}""",
            PhysicsMathText.toDisplayText("""\unknown{x}""")
        )
        assertEquals(
            """\frac{\frac{a}{b}}{c}""",
            PhysicsMathText.toDisplayText("""\frac{\frac{a}{b}}{c}""")
        )
        assertEquals("\$\$x", PhysicsMathText.toDisplayText("\$\$x"))
    }

    @Test
    fun locatesRagFormulaWithinAWorkedAnswer() {
        val range = PhysicsMathText.highlightRanges(
            "Theo công thức ΔU = Q + A, ta có kết quả.",
            listOf("""\Delta U = Q + A""")
        ).single()

        assertEquals("ΔU = Q + A", "Theo công thức ΔU = Q + A, ta có kết quả.".substring(range.first, range.last + 1))
    }

    @Test
    fun matchesEquivalentOrderForTheFirstLawFormula() {
        val answer = FormulaMatcher.normalizedText("ΔU = Q + A = -40 + 120 = 80 J")
        val source = "ΔU = A + Q; ΔU, A, Q tính bằng J."
        val candidates = FormulaMatcher.extractFormulaCandidates(source)
            .flatMap(FormulaMatcher::normalizedFormulaForms)

        assertTrue(candidates.any(answer::contains))
    }

    @Test
    fun matchesSubscriptsAcrossRagAndLatexNotation() {
        val answer = FormulaMatcher.normalizedText("""$\frac{V_1}{T_1} = \frac{V_2}{T_2}$""")
        val candidates = FormulaMatcher.normalizedFormulaForms("V₁/T₁ = V₂/T₂")

        assertTrue(candidates.any(answer::contains))
    }

    @Test
    fun extractsEachEquivalentDecayEquationFromAnEquationChain() {
        val candidates = FormulaMatcher.extractFormulaCandidates(
            "N = N₀·2^(−t/T) = N₀·e^(−λt); λ = ln2/T."
        )

        assertTrue(candidates.any { it.contains("N₀·e^(−λt)") })
        assertTrue(candidates.any { it == "λ = ln2/T" })
    }
}
