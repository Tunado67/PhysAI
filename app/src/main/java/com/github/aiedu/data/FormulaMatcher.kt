package com.github.aiedu.data

object FormulaMatcher {
    fun normalizedText(value: String): String = toPlainText(value)
        .lowercase()
        .filter(Char::isLetterOrDigit)

    fun normalizedFormulaForms(formula: String): Set<String> {
        val plain = toPlainText(formula).lowercase()
        val base = plain.filter(Char::isLetterOrDigit)
        if (base.isBlank()) return emptySet()

        val forms = linkedSetOf(base)
        val equation = plain.split('=')
        if (equation.size >= 2) {
            val lhs = equation.first().filter(Char::isLetterOrDigit)
            val rhsTerms = equation[1].split('+')
                .map { it.filter(Char::isLetterOrDigit) }
                .filter(String::isNotEmpty)
            if (lhs.isNotEmpty() && rhsTerms.size == 2) {
                forms += lhs + rhsTerms.reversed().joinToString("")
                forms += lhs + rhsTerms.sorted().joinToString("")
            }
        }
        return forms.filter { it.length >= 4 }.toSet()
    }

    fun canonicalFormulaKey(formula: String): String {
        val plain = toPlainText(formula)
            .replace('−', '-')
            .replace('·', '*')
            .replace('×', '*')
            .lowercase()
            .filter { it.isLetterOrDigit() || it in CANONICAL_OPERATORS }
        if (plain.isBlank()) return normalizedText(formula)
        val sides = plain.split('=')
        if (sides.size == 2) {
            val lhs = sides[0]
            val rhs = sides[1]
            if ('+' in rhs && '-' !in rhs && '*' !in rhs && '/' !in rhs && '(' !in rhs) {
                val sortedTerms = rhs.split('+').filter(String::isNotEmpty).sorted()
                if (sortedTerms.size >= 2) {
                    return "$lhs=${sortedTerms.joinToString("+")}"
                }
            }
        }
        return plain
    }

    private val CANONICAL_OPERATORS = setOf('=', '+', '-', '*', '/', '^', '<', '>', '(', ')')

    fun deduplicateReferences(references: List<RagFormulaReference>): List<RagFormulaReference> =
        references.distinctBy { canonicalFormulaKey(it.formula) }

    fun extractFormulaCandidates(source: String): List<String> =
        source.split(Regex("""[;:,]"""))
            .flatMap { segment ->
                segment.trim()
                    .replace(Regex("""^(?:với|with)\s+""", RegexOption.IGNORE_CASE), "")
                    .replace(
                        Regex("""\s+(?:cho|với|đơn vị|khi|nếu|trong|where|for)\b.*$""", RegexOption.IGNORE_CASE),
                        ""
                    )
                    .trim()
                    .removeSuffix(".")
                    .let { equation ->
                        val sides = equation.split('=').map(String::trim)
                        if (sides.size > 1) {
                            sides.drop(1).map { rhs -> "${sides.first()} = $rhs" }
                        } else {
                            listOf(equation)
                        }
                    }
            }
            .filter { candidate ->
                candidate.any { it == '=' || it == '>' || it == '<' } &&
                        normalizedFormulaForms(candidate).isNotEmpty()
            }
            .distinct()

    private fun toPlainText(source: String): String {
        var text = source
            .replace(Regex("""\$\$(.*?)\$\$""", RegexOption.DOT_MATCHES_ALL), "$1")
            .replace("$", "")
            .replace(Regex("""\\(?:text|mathrm|operatorname)\{([^{}]*)\}"""), "$1")
            .replace(Regex("""\\frac\{([^{}]*)\}\{([^{}]*)\}"""), "$1/$2")
            .replace(Regex("""\\sqrt\{([^{}]*)\}"""), "sqrt$1")

        listOf(
            """\Delta""" to "δ",
            """\lambda""" to "λ",
            """\Lambda""" to "λ",
            """\theta""" to "θ",
            """\mu""" to "μ",
            """\rho""" to "ρ",
            """\pi""" to "π",
            """\times""" to "*",
            """\cdot""" to "*"
        ).forEach { (command, replacement) -> text = text.replace(command, replacement, ignoreCase = true) }
        val scriptCharacters = mapOf(
            '₀' to '0', '₁' to '1', '₂' to '2', '₃' to '3', '₄' to '4',
            '₅' to '5', '₆' to '6', '₇' to '7', '₈' to '8', '₉' to '9',
            '⁰' to '0', '¹' to '1', '²' to '2', '³' to '3', '⁴' to '4',
            '⁵' to '5', '⁶' to '6', '⁷' to '7', '⁸' to '8', '⁹' to '9'
        )
        text = text.map { scriptCharacters[it] ?: it }.joinToString("")
        return Regex("""\\[a-zA-Z]+""").replace(text, "")
            .replace(Regex("""[_^]\{([^{}]+)\}"""), "$1")
            .replace(Regex("""[_^]([A-Za-z0-9])"""), "$1")
            .replace("{", "")
            .replace("}", "")
    }
}
