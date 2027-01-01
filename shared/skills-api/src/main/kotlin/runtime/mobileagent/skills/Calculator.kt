// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.skills

/** Four-function decimal input. A postfix percent always divides its operand by 100. */
object Calculator {
    internal const val MAX_EXPRESSION_CHARS = 4_096

    fun eval(expression: String): Double {
        require(expression.length in 1..MAX_EXPRESSION_CHARS) { "Expected 1 to $MAX_EXPRESSION_CHARS characters" }
        val text = buildString(expression.length) {
            for (c in expression) append(
                when (c) {
                    in '０'..'９', '＋', '－', '＊', '／', '．', '（', '）', '％' -> c - 0xfee0
                    '×' -> '*'
                    '÷' -> '/'
                    '−' -> '-'
                    else -> c
                },
            )
        }
        return Parser(text).parse()
    }

    /** Explicit stacks keep deeply grouped expressions off the host thread's call stack. */
    private class Parser(private val text: String) {
        private val numbers = ArrayDeque<Double>()
        private val operators = ArrayDeque<Char>()
        private var cursor = 0

        fun parse(): Double {
            var needOperand = true
            var percentAllowed = false
            while (cursor < text.length) {
                val token = text[cursor++]
                if (token.isWhitespace()) continue
                if (needOperand) {
                    when (token) {
                        '+' -> continue
                        '-' -> {
                            operators.addLast(NEGATE)
                            continue
                        }
                        '(' -> {
                            operators.addLast(token)
                            continue
                        }
                        in '0'..'9', '.' -> numbers.addLast(number())
                        else -> errorAtCursor("Expected a number or (")
                    }
                } else {
                    when (token) {
                        '+', '-', '*', '/' -> {
                            reduce(precedence(token))
                            operators.addLast(token)
                            needOperand = true
                            continue
                        }
                        ')' -> {
                            reduce(1)
                            if (operators.removeLastOrNull() != '(') errorAtCursor("Unmatched )")
                        }
                        '%' -> {
                            if (!percentAllowed) errorAtCursor("Repeated percent")
                            numbers.addLast(numbers.removeLast() / 100.0)
                            percentAllowed = false
                            continue
                        }
                        else -> errorAtCursor("Expected an operator")
                    }
                }
                // Here a literal or parenthesized operand has just ended.
                while (operators.lastOrNull() == NEGATE) {
                    operators.removeLast()
                    numbers.addLast(-numbers.removeLast())
                }
                needOperand = false
                percentAllowed = true
            }
            require(!needOperand) { "Expected a number" }
            reduce(1)
            require(operators.isEmpty()) { "Missing )" }
            return numbers.single()
        }

        private fun number(): Double {
            val start = cursor - 1
            while (cursor < text.length && (text[cursor] in '0'..'9' || text[cursor] == '.')) cursor++
            val value = text.substring(start, cursor).toDoubleOrNull()
                ?: throw IllegalArgumentException("Invalid number at position ${start + 1}")
            return finite(value)
        }

        private fun reduce(minimum: Int) {
            while (operators.isNotEmpty() && precedence(operators.last()) >= minimum) {
                val right = numbers.removeLast()
                val left = numbers.removeLast()
                val result = when (operators.removeLast()) {
                    '+' -> left + right
                    '-' -> left - right
                    '*' -> left * right
                    '/' -> {
                        require(right != 0.0) { "Cannot divide by zero" }
                        left / right
                    }
                    else -> error("Unexpected calculator operator")
                }
                numbers.addLast(finite(result))
            }
        }

        private fun errorAtCursor(reason: String): Nothing =
            throw IllegalArgumentException("$reason at position $cursor")
    }

    private const val NEGATE = '~'

    private fun precedence(op: Char): Int = when (op) {
        '*', '/' -> 2
        '+', '-' -> 1
        else -> 0
    }

    private fun finite(value: Double): Double {
        require(value.isFinite()) { "Number is outside the supported range" }
        return value
    }
}
