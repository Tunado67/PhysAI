package com.github.aiedu.data

import com.github.aiedu.data.engine.SocraticReplyFormatter

internal object StudentAttemptEvaluator {
    fun evaluateFirstLawAttempt(
        nodeId: String,
        message: String,
        problemContext: String,
        recentConversation: List<SocraticReplyFormatter.ConversationTurn>
    ): Boolean? {
        if (!SocraticReplyFormatter.isFirstLawProblem(problemContext, nodeId)) return null

        if (SocraticReplyFormatter.isFirstLawProgressAnswer(
                problemContext,
                message,
                nodeId,
                recentConversation
            )
        ) {
            return true
        }
        if (SocraticReplyFormatter.isAwaitingFirstLawFinalResult(problemContext, nodeId, recentConversation) ||
            hasConsistentArithmeticEquation(message) ||
            Regex("""(?:=|<|>|≤|≥)""").containsMatchIn(message)
        ) {
            return false
        }
        return null
    }

    fun isFirstLawSignError(
        nodeId: String,
        message: String,
        problemContext: String,
        recentConversation: List<SocraticReplyFormatter.ConversationTurn>
    ): Boolean =
        SocraticReplyFormatter.isFirstLawProblem(problemContext, nodeId) &&
            !SocraticReplyFormatter.isFirstLawProgressAnswer(
                problemContext,
                message,
                nodeId,
                recentConversation
            ) &&
            (SocraticReplyFormatter.isContradictoryFirstLawAnswer(problemContext, message, nodeId) ||
                hasConsistentArithmeticEquation(message))

    fun firstLawSignErrorCategory(
        nodeId: String,
        message: String,
        problemContext: String,
        recentConversation: List<SocraticReplyFormatter.ConversationTurn>
    ): String? =
        if (isFirstLawSignError(nodeId, message, problemContext, recentConversation)) {
            "CONDITION_UNIT_SIGN"
        } else {
            null
        }

    fun hasConsistentArithmeticEquation(message: String): Boolean {
        val parts = message
            .replace('−', '-')
            .replace('×', '*')
            .replace('÷', '/')
            .replace(Regex("""(?<=\d),(?=\d)"""), ".")
            .split('=')
            .map(String::trim)
            .filter(String::isNotEmpty)
        if (parts.size < 2) return false

        val numericResults = parts.mapNotNull(::evaluateNumericExpression)
        return numericResults.size >= 2 &&
            numericResults.zipWithNext().all { (left, right) ->
                kotlin.math.abs(left - right) <= maxOf(0.01, kotlin.math.abs(left) * 0.0001)
            }
    }

    private fun evaluateNumericExpression(raw: String): Double? {
        val expression = raw
            .replace(Regex("""\s*[a-zA-Z°ΔδΩ]+\s*$"""), "")
            .trim()
        if (expression.isEmpty() || expression.any { it !in "0123456789.+-*/() " }) return null
        return runCatching {
            val parser = ArithmeticParser(expression)
            parser.parse().takeIf { parser.isAtEnd() }
        }.getOrNull()
    }

    private class ArithmeticParser(private val source: String) {
        private var position = 0

        fun parse(): Double {
            val result = expression()
            skipSpaces()
            return result
        }

        fun isAtEnd(): Boolean = position == source.length

        private fun expression(): Double {
            var value = term()
            while (true) {
                skipSpaces()
                value = when {
                    consume('+') -> value + term()
                    consume('-') -> value - term()
                    else -> return value
                }
            }
        }

        private fun term(): Double {
            var value = factor()
            while (true) {
                skipSpaces()
                value = when {
                    consume('*') -> value * factor()
                    consume('/') -> value / factor()
                    else -> return value
                }
            }
        }

        private fun factor(): Double {
            skipSpaces()
            if (consume('+')) return factor()
            if (consume('-')) return -factor()
            if (consume('(')) {
                val value = expression()
                skipSpaces()
                require(consume(')'))
                return value
            }

            val start = position
            while (position < source.length &&
                (source[position].isDigit() || source[position] == '.')
            ) {
                position++
            }
            require(position > start)
            return source.substring(start, position).toDouble()
        }

        private fun consume(char: Char): Boolean {
            if (position >= source.length || source[position] != char) return false
            position++
            return true
        }

        private fun skipSpaces() {
            while (position < source.length && source[position].isWhitespace()) position++
        }
    }
}
