package org.elixir_lang

import com.intellij.codeInsight.TargetElementUtil
import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret

/** A caret just after a name steps back onto it, its `?` or `!` included. */
class TargetElementEvaluatorTest : PlatformTestCase() {
    fun testAQuestionMarkEndingANameIsPartOfIt() = assertStepsBack("valid?<caret>(x)")

    fun testABangEndingANameIsPartOfIt() = assertStepsBack("push!<caret>(x)")

    fun testACharLiteralsQuestionMarkIsNotPartOfAName() = assertKeeps("[?<caret>(]")

    fun testABangOperatorIsNotPartOfAName() = assertKeeps("!<caret>(x)")

    fun testGoToJustAfterANameEndingInAQuestionMarkReachesTheDefinition() {
        configure("valid?<caret>(x)")

        assertEquals(listOf("def valid?(x), do: x"), myFixture.gotoDeclarationLinesAtCaret().map { it.trim() })
    }

    private fun assertStepsBack(expression: String) = assertAdjusts(expression, -1)

    private fun assertKeeps(expression: String) = assertAdjusts(expression, 0)

    private fun assertAdjusts(expression: String, by: Int) {
        configure(expression)
        val offset = myFixture.editor.caretModel.offset

        assertEquals(offset + by, TargetElementUtil.adjustOffset(myFixture.file, myFixture.editor.document, offset))
    }

    private fun configure(expression: String) {
        myFixture.configureByText(
            "adjust.ex",
            "defmodule M do\n  def valid?(x), do: x\n  def push!(x), do: x\n  def g(x), do: $expression\nend\n"
        )
    }
}
