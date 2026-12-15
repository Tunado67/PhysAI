package com.github.aiedu.ui.components

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.github.aiedu.data.FormulaMatcher
import com.github.aiedu.data.engine.MathExpressionValidator
import com.github.aiedu.ui.theme.FormulaBgDark
import com.github.aiedu.ui.theme.FormulaBgLight

@Composable
fun PhysicsFormattedText(
    text: String,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    highlightFormulas: List<String> = emptyList()
) {
    val formulaBg = if (isSystemInDarkTheme()) FormulaBgDark else FormulaBgLight
    val formulaColor = MaterialTheme.colorScheme.primary

    val annotated = remember(text, highlightFormulas, formulaBg, formulaColor, textColor) {
        val base = parsePhysicsMarkup(text, textColor, formulaBg, formulaColor)
        val ranges = PhysicsMathText.highlightRanges(base.text, highlightFormulas)
        buildAnnotatedString {
            append(base)
            ranges.forEach { range ->
                addStyle(
                    SpanStyle(
                        fontWeight = FontWeight.Bold,
                        color = formulaColor,
                        background = formulaBg
                    ),
                    range.first,
                    range.last + 1
                )
            }
        }
    }

    Text(text = annotated, modifier = modifier, color = textColor, style = style)
}

private fun parsePhysicsMarkup(
    source: String,
    textColor: Color,
    formulaBg: Color,
    formulaColor: Color
) = buildAnnotatedString {
    val text = PhysicsMathText.toDisplayText(source)
    var index = 0
    while (index < text.length) {
        when {
            text.startsWith("**", index) -> {
                val end = text.indexOf("**", index + 2)
                if (end >= 0) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = textColor)) {
                        append(text.substring(index + 2, end))
                    }
                    index = end + 2
                } else {
                    append(text[index++])
                }
            }

            text[index] == '`' -> {
                val end = text.indexOf('`', index + 1)
                if (end >= 0) {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                            color = formulaColor,
                            background = formulaBg
                        )
                    ) {
                        append(text.substring(index + 1, end))
                    }
                    index = end + 1
                } else {
                    append(text[index++])
                }
            }

            text[index] == '*' -> {
                val end = text.indexOf('*', index + 1)
                if (end >= 0) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = textColor)) {
                        append(text.substring(index + 1, end))
                    }
                    index = end + 1
                } else {
                    append(text[index++])
                }
            }

            else -> append(text[index++])
        }
    }
}

internal object PhysicsMathText {
    private val subscript = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
        '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
        '+' to '₊', '-' to '₋', 'i' to 'ᵢ', 'n' to 'ₙ'
    )
    private val superscript = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
        '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '+' to '⁺', '-' to '⁻', 'n' to 'ⁿ'
    )

    fun toDisplayText(source: String): String {
        var text = source
            .replace(Regex("""\$\$(.*?)\$\$""", RegexOption.DOT_MATCHES_ALL), "\n$1\n")
            .replace(Regex("""\\\[(.*?)\\\]""", RegexOption.DOT_MATCHES_ALL), "\n$1\n")
            .replace(Regex("""\\\((.*?)\\\)""", RegexOption.DOT_MATCHES_ALL), "$1")
            .replace(Regex("""(?<!\$)\$([^$\n]+)\$(?!\$)"""), "$1")

        text = replaceBracedCommand(text, "\\text") { it }
        text = replaceBracedCommand(text, "\\mathrm") { it }
        text = replaceBracedCommand(text, "\\operatorname") { it }
        text = text
            .replace("""\qquad""", "  ")
            .replace("""\quad""", " ")
            .replace("""\alpha""", "α")
            .replace("""\beta""", "β")
            .replace("""\gamma""", "γ")
            .replace("""\omega""", "ω")
            .replace("""\Omega""", "Ω")
            .replace("""\infty""", "∞")
            .replace("""\Delta""", "Δ")
            .replace("""\lambda""", "λ")
            .replace("""\Lambda""", "Λ")
            .replace("""\theta""", "θ")
            .replace("""\mu""", "μ")
            .replace("""\rho""", "ρ")
            .replace("""\pi""", "π")
            .replace("""\phi""", "φ")
            .replace("""\Phi""", "Φ")
            .replace("""\times""", "×")
            .replace("""\cdot""", "·")
            .replace("""\pm""", "±")
            .replace("""\le""", "≤")
            .replace("""\ge""", "≥")
            .replace("""\neq""", "≠")
            .replace("""\approx""", "≈")
            .replace("""\left""", "")
            .replace("""\right""", "")
            .replace("""\,""", " ")

        text = replaceFractions(text)
        text = replaceBracedCommand(text, "\\sqrt") { "√($it)" }
        text = Regex("""([_^])\{([^{}]+)\}""").replace(text) { match ->
            val mapping = if (match.groupValues[1] == "_") subscript else superscript
            match.groupValues[2].map { mapping[it] ?: it }.joinToString("")
        }
        text = Regex("""([_^])([A-Za-z0-9])""").replace(text) { match ->
            val mapping = if (match.groupValues[1] == "_") subscript else superscript
            mapping[match.groupValues[2][0]]?.toString() ?: match.groupValues[2]
        }
        return text
    }

    private fun replaceBracedCommand(
        input: String,
        command: String,
        transform: (String) -> String
    ): String {
        var current = input
        var iterations = 0
        while (iterations++ < 8) {
            val idx = current.indexOf(command)
            if (idx < 0) break
            var braceStart = idx + command.length
            while (braceStart < current.length && current[braceStart].isWhitespace()) braceStart++
            if (braceStart >= current.length || current[braceStart] != '{') break
            val braceEnd = MathExpressionValidator.findMatchingBraceEnd(current, braceStart) ?: break
            val inner = current.substring(braceStart + 1, braceEnd)
            current = current.substring(0, idx) + transform(inner) + current.substring(braceEnd + 1)
        }
        return current
    }

    private fun replaceFractions(input: String): String {
        var current = input
        var iterations = 0
        while (iterations++ < 8) {
            val idx = current.indexOf("\\frac")
            if (idx < 0) break
            var numStart = idx + "\\frac".length
            while (numStart < current.length && current[numStart].isWhitespace()) numStart++
            val numEnd = MathExpressionValidator.findMatchingBraceEnd(current, numStart) ?: break
            var denStart = numEnd + 1
            while (denStart < current.length && current[denStart].isWhitespace()) denStart++
            val denEnd = MathExpressionValidator.findMatchingBraceEnd(current, denStart) ?: break
            val num = current.substring(numStart + 1, numEnd)
            val den = current.substring(denStart + 1, denEnd)
            if ("\\frac" in num || "\\frac" in den) break
            current = current.substring(0, idx) + "($num)/($den)" + current.substring(denEnd + 1)
        }
        return current
    }

    fun highlightRanges(text: String, formulas: List<String>): List<IntRange> {
        val offsets = mutableListOf<Int>()
        val normalizedText = buildString {
            text.forEachIndexed { index, char ->
                if (char.isLetterOrDigit()) {
                    append(char.lowercaseChar())
                    offsets += index
                }
            }
        }
        if (normalizedText.isEmpty()) return emptyList()
        val ranges = mutableListOf<IntRange>()
        formulas.forEach { formula ->
            FormulaMatcher.normalizedFormulaForms(formula).forEach { candidate ->
                var start = normalizedText.indexOf(candidate)
                while (start >= 0) {
                    ranges += offsets[start]..offsets[start + candidate.lastIndex]
                    start = normalizedText.indexOf(candidate, start + candidate.length)
                }
            }
        }
        return ranges.distinct()
    }
}
