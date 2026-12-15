package com.github.aiedu.data.engine

import com.github.aiedu.data.FormulaMatcher
import com.github.aiedu.data.RagFormulaReference

object RagFormulaResponseMatcher {
    fun match(
        retrieval: RagRetrieval,
        relatedNodeIds: Set<String>,
        corpus: RagCorpus,
        text: String
    ): List<RagFormulaReference> {
        val normalizedText = FormulaMatcher.normalizedText(text)
        if (normalizedText.isBlank()) return emptyList()

        val cards = (retrieval.ruleCards + relatedNodeIds.mapNotNull(corpus::ruleCardFor))
            .distinctBy { it.id }
        val exactMatches = cards.flatMap { card ->
            card.formulasAndUnits.flatMap { sourceFormula ->
                FormulaMatcher.extractFormulaCandidates(sourceFormula).mapNotNull { formula ->
                    formula.takeIf { candidate ->
                        FormulaMatcher.normalizedFormulaForms(candidate).any(normalizedText::contains)
                    }?.let { RagFormulaReference(it, card.nodeId, card.id) }
                }
            }
        }.let(FormulaMatcher::deduplicateReferences)
        if (exactMatches.isNotEmpty() || !FORMULA_SYNTAX.containsMatchIn(text)) return exactMatches

        val activeCard = retrieval.ruleCards.firstOrNull { it.formulasAndUnits.isNotEmpty() }
            ?: relatedNodeIds.asSequence().mapNotNull(corpus::ruleCardFor)
                .firstOrNull { it.formulasAndUnits.isNotEmpty() }
            ?: return emptyList()
        val formula = activeCard.formulasAndUnits.asSequence()
            .flatMap { FormulaMatcher.extractFormulaCandidates(it).asSequence() }
            .maxByOrNull { candidate ->
                FormulaMatcher.normalizedText(candidate)
                    .toSet()
                    .count { it in normalizedText }
            }
            ?: return emptyList()
        return listOf(RagFormulaReference(formula, activeCard.nodeId, activeCard.id))
    }

    private val FORMULA_SYNTAX = Regex(
        """=|[A-Za-zΑ-ω]+[_^]\{?[A-Za-z0-9]+|\be\s*\^""",
        RegexOption.IGNORE_CASE
    )
}
