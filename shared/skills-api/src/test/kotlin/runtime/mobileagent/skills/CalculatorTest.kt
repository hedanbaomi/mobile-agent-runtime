// SPDX-FileCopyrightText: 2026 mobileAgentRuntime contributors
// SPDX-License-Identifier: AGPL-3.0-only

package runtime.mobileagent.skills

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class CalculatorTest {
    @Test
    fun respectsGroupingLeftAssociativityAndUnarySigns() {
        mapOf(
            "8 / 4 / 2" to 1.0,
            "9 - 3 - 2" to 4.0,
            "-(1 + 2) * -4 / 3" to 4.0,
            "1 - (-2 * -(3 + 4))" to -13.0,
            "2 * - - .5 + 1." to 2.0,
            "2\t+\n3 * 4" to 14.0,
        ).forEach { (formula, expected) -> assertEquals(expected, Calculator.eval(formula), formula) }
    }

    @Test
    fun acceptsMobileKeyboardSymbolsAndAppliesPercentToOneOperandOnly() {
        mapOf(
            "２００×１２．５％" to 25.0,
            "（１５０＋３０）÷３" to 60.0,
            "−12.5% × 80" to -10.0,
            "２００＊（１－２５％）／２" to 75.0,
            "80 * (10 + 15) %" to 20.0,
            "200 * (1 + 10%)" to 220.0,
            "1 + 25%" to 1.25,
        ).forEach { (formula, expected) -> assertEquals(expected, Calculator.eval(formula), 1e-12, formula) }
    }

    @Test
    fun neverSplicesNumbersOrEvaluatesAnIncompleteOrAmbiguousExpression() {
        listOf(
            "", " ", "+", "1 2 + 3", "１　２", "1 .2", "3..4", ".", "2(3)", "(2)3", "1+", "()", "1+()",
            ")1(", "(2", "2)", "3%2", "%4", "5%%", "2×÷3", "1e4", "1,000", "sqrt(4)", "2~3",
        ).forEach { formula ->
            assertThrows(IllegalArgumentException::class.java, { Calculator.eval(formula) }, formula)
        }
    }

    @Test
    fun rejectsZeroDivisorsAndNonFiniteIntermediateValues() {
        val large = "9".repeat(200)
        listOf("1/0", "0/0", "3÷−０", "7/(3-3)", large + large, "($large*$large)*0").forEach { formula ->
            assertThrows(IllegalArgumentException::class.java) { Calculator.eval(formula) }
        }
    }

    @Test
    fun advertisedLengthAlsoBoundsEvaluationAndDeepInputDoesNotUseRecursiveCalls() {
        val parameters = Json.parseToJsonElement(BuiltinTools.calculator.parametersJson).jsonObject
        val expression = parameters.getValue("properties").jsonObject.getValue("expression").jsonObject
        val limit = expression.getValue("maxLength").jsonPrimitive.int
        assertEquals(4096, limit)
        val groups = (limit - 2) / 2
        assertEquals(12.0, Calculator.eval("(".repeat(groups) + "12" + ")".repeat(groups)))
        assertEquals(-1.0, Calculator.eval("-".repeat(limit - 1) + "1"))
        assertThrows(IllegalArgumentException::class.java) { Calculator.eval("1" + " ".repeat(limit)) }
        assertThrows(IllegalArgumentException::class.java) { Calculator.eval("(".repeat(limit - 1) + "1") }
    }
}
