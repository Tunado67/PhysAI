package com.github.aiedu.data.engine

/**
 * Deterministic parser-based validator for mathematical expressions and LaTeX markup.
 * Checks balanced delimiters (`$`, `$$`, `\(`, `\)`, `\[`, `\]`, `{`, `}`, `(`, `)`, `[`, `]`),
 * LaTeX environment and command argument boundaries (`\frac`, `\sqrt`, `\text`, etc.),
 * and incomplete equations or unfinished derivations.
 */
object MathExpressionValidator {

    data class ValidationResult(
        val isValid: Boolean,
        val reason: String? = null
    )

    private enum class MathDelimiter {
        INLINE_DOLLAR,
        DISPLAY_DOLLAR,
        INLINE_PAREN,
        DISPLAY_BRACKET
    }

    private val TRAILING_OPERATOR_IN_MATH_REGEX = Regex(
        """(?:=|\\times|\\cdot|\\div|\\pm|\\le|\\ge|\\approx|\\neq|\\Rightarrow|\\implies|\\to|[+\-−*/^_<>])\s*$"""
    )

    private val TRAILING_INCOMPLETE_EQUATION_REGEX = Regex(
        """(?:^|[\s.,;:(])(?:[A-Za-zΑ-Ωα-ωΔΦλμρπθ]|\\[A-Za-z]+)(?:[_^](?:\{[^{}]*\}|[A-Za-z0-9]))?\s*(?:=|\\times|\\cdot|[+\-−*/^_])\s*$"""
    )

    private val BRACED_SINGLE_ARG_COMMANDS = setOf(
        "sqrt", "text", "mathrm", "operatorname", "mathbf", "mathit", "overline", "underline", "hat", "bar"
    )

    fun isValid(text: String): Boolean = validate(text).isValid

    fun validate(text: String): ValidationResult {
        if (text.isBlank()) return ValidationResult(true)

        val mathStack = ArrayDeque<Pair<MathDelimiter, Int>>()
        val groupStack = ArrayDeque<Char>()
        val envStack = ArrayDeque<String>()

        var i = 0
        while (i < text.length) {
            val ch = text[i]

            if (ch == '\\') {
                if (i + 1 >= text.length) {
                    return ValidationResult(false, "trailing_backslash")
                }
                val next = text[i + 1]
                when (next) {
                    '(' -> {
                        if (mathStack.isNotEmpty()) return ValidationResult(false, "nested_math_delimiter")
                        mathStack.addLast(MathDelimiter.INLINE_PAREN to i + 2)
                        i += 2
                        continue
                    }
                    ')' -> {
                        val top = mathStack.lastOrNull()
                        if (top?.first != MathDelimiter.INLINE_PAREN) {
                            return ValidationResult(false, "unmatched_inline_paren_close")
                        }
                        val content = text.substring(top.second, i)
                        validateMathBlockContent(content)?.let { return ValidationResult(false, it) }
                        mathStack.removeLast()
                        i += 2
                        continue
                    }
                    '[' -> {
                        if (mathStack.isNotEmpty()) return ValidationResult(false, "nested_math_delimiter")
                        mathStack.addLast(MathDelimiter.DISPLAY_BRACKET to i + 2)
                        i += 2
                        continue
                    }
                    ']' -> {
                        val top = mathStack.lastOrNull()
                        if (top?.first != MathDelimiter.DISPLAY_BRACKET) {
                            return ValidationResult(false, "unmatched_display_bracket_close")
                        }
                        val content = text.substring(top.second, i)
                        validateMathBlockContent(content)?.let { return ValidationResult(false, it) }
                        mathStack.removeLast()
                        i += 2
                        continue
                    }
                    '{', '}', '$', '\\', ',', ';', ':', '!', ' ' -> {
                        i += 2
                        continue
                    }
                    else -> {
                        if (next.isLetter()) {
                            var cmdEnd = i + 1
                            while (cmdEnd < text.length && text[cmdEnd].isLetter()) cmdEnd++
                            val cmd = text.substring(i + 1, cmdEnd)
                            when (cmd) {
                                "left", "right" -> {
                                    val afterSpace = skipWhitespace(text, cmdEnd)
                                    if (afterSpace >= text.length) {
                                        return ValidationResult(false, "incomplete_left_right_command")
                                    }
                                    i = afterSpace + 1
                                    continue
                                }
                                "frac" -> {
                                    val firstArgStart = skipWhitespace(text, cmdEnd)
                                    val firstArgEnd = findMatchingBraceEnd(text, firstArgStart)
                                        ?: return ValidationResult(false, "incomplete_frac_numerator")
                                    val secondArgStart = skipWhitespace(text, firstArgEnd + 1)
                                    findMatchingBraceEnd(text, secondArgStart)
                                        ?: return ValidationResult(false, "incomplete_frac_denominator")
                                }
                                in BRACED_SINGLE_ARG_COMMANDS -> {
                                    var argStart = skipWhitespace(text, cmdEnd)
                                    if (cmd == "sqrt" && argStart < text.length && text[argStart] == '[') {
                                        val optEnd = text.indexOf(']', argStart + 1)
                                        if (optEnd < 0) return ValidationResult(false, "unclosed_sqrt_root_bracket")
                                        argStart = skipWhitespace(text, optEnd + 1)
                                    }
                                    findMatchingBraceEnd(text, argStart)
                                        ?: return ValidationResult(false, "incomplete_command_argument_$cmd")
                                }
                                "begin" -> {
                                    val argStart = skipWhitespace(text, cmdEnd)
                                    val argEnd = findMatchingBraceEnd(text, argStart)
                                        ?: return ValidationResult(false, "incomplete_begin_environment")
                                    envStack.addLast(text.substring(argStart + 1, argEnd).trim())
                                }
                                "end" -> {
                                    val argStart = skipWhitespace(text, cmdEnd)
                                    val argEnd = findMatchingBraceEnd(text, argStart)
                                        ?: return ValidationResult(false, "incomplete_end_environment")
                                    val envName = text.substring(argStart + 1, argEnd).trim()
                                    if (envStack.isEmpty() || envStack.removeLast() != envName) {
                                        return ValidationResult(false, "mismatched_environment_$envName")
                                    }
                                }
                            }
                            i = cmdEnd
                            continue
                        }
                        i += 2
                        continue
                    }
                }
            }

            if (ch == '$') {
                val isDouble = i + 1 < text.length && text[i + 1] == '$'
                val delim = if (isDouble) MathDelimiter.DISPLAY_DOLLAR else MathDelimiter.INLINE_DOLLAR
                val top = mathStack.lastOrNull()
                if (top?.first == delim) {
                    val content = text.substring(top.second, i)
                    validateMathBlockContent(content)?.let { return ValidationResult(false, it) }
                    mathStack.removeLast()
                } else if (top != null) {
                    return ValidationResult(false, "mismatched_dollar_delimiter")
                } else {
                    mathStack.addLast(delim to (i + if (isDouble) 2 else 1))
                }
                i += if (isDouble) 2 else 1
                continue
            }

            when (ch) {
                '{' -> groupStack.addLast('{')
                '}' -> if (groupStack.isEmpty() || groupStack.removeLast() != '{') {
                    return ValidationResult(false, "unbalanced_brace")
                }
                '(' -> groupStack.addLast('(')
                ')' -> if (groupStack.isEmpty() || groupStack.removeLast() != '(') {
                    return ValidationResult(false, "unbalanced_parenthesis")
                }
                '[' -> groupStack.addLast('[')
                ']' -> if (groupStack.isEmpty() || groupStack.removeLast() != '[') {
                    return ValidationResult(false, "unbalanced_bracket")
                }
            }
            i++
        }

        if (mathStack.isNotEmpty()) return ValidationResult(false, "unclosed_math_delimiter")
        if (groupStack.isNotEmpty()) return ValidationResult(false, "unclosed_group_delimiter")
        if (envStack.isNotEmpty()) return ValidationResult(false, "unclosed_latex_environment")

        val trimmed = text.trimEnd()
        if (TRAILING_INCOMPLETE_EQUATION_REGEX.containsMatchIn(trimmed)) {
            return ValidationResult(false, "incomplete_equation")
        }

        return ValidationResult(true)
    }

    private fun validateMathBlockContent(content: String): String? {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return "empty_math_block"
        if (TRAILING_OPERATOR_IN_MATH_REGEX.containsMatchIn(trimmed)) {
            return "incomplete_math_expression"
        }
        return null
    }

    private fun skipWhitespace(text: String, start: Int): Int {
        var idx = start
        while (idx < text.length && text[idx].isWhitespace()) idx++
        return idx
    }

    internal fun findMatchingBraceEnd(text: String, openBraceIndex: Int): Int? {
        if (openBraceIndex >= text.length || text[openBraceIndex] != '{') return null
        var depth = 0
        var i = openBraceIndex
        while (i < text.length) {
            if (text[i] == '\\') {
                i += 2
                continue
            }
            if (text[i] == '{') depth++
            else if (text[i] == '}') {
                depth--
                if (depth == 0) return i
            }
            i++
        }
        return null
    }
}
