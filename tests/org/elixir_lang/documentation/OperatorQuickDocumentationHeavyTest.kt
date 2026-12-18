package org.elixir_lang.documentation

import org.elixir_lang.expander.ExpanderSourceRows.withExpanderSwitch
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.legLevel
import org.elixir_lang.language_level.ElixirLanguageFeature.STEP_OPERATOR
import org.elixir_lang.model.psi.config.caret

/**
 * Quick Documentation with the caret inside an infix operator documents the Kernel macro the operator names, as it does
 * at a call's name, on the walk and on the expander alike. The caret sits inside the token, so that each row reads the
 * operator rule alone and not the space before it.
 */
class OperatorQuickDocumentationHeavyTest : LegSdkFixtureTestCase() {
    fun testABinaryConcatenationDocumentsKernelsConcatenation() = assertDocumented(CONCATENATION, "Concatenates two binaries")

    /** The `..` of `first..last` is `Kernel.../2`. */
    fun testARangeDocumentsKernelsRange() = assertDocumented(RANGE, RANGE_DOC)

    /** A stepped range is parsed with the unstepped range as its first operand, which names `..`/2 as it always has. */
    fun testARangeInASteppedRangeDocumentsKernelsRange() = assertDocumented(STEPPED_RANGE, RANGE_DOC)

    /**
     * Elixir parses `first..last//step` as one call of `Kernel`'s `..//`/3, so the step's `/` documents it, from Elixir 1.12,
     * which added it; before, nothing.
     */
    fun testASteppedRangesStepDocumentsKernelsRangeStep() = assertDocumented(STEP, rangeStepDoc())

    fun testABinaryConcatenationDocumentsKernelsConcatenationWithTheExpanderOn() =
        assertDocumented(CONCATENATION, "Concatenates two binaries", expanderOn = true)

    fun testARangeDocumentsKernelsRangeWithTheExpanderOn() = assertDocumented(RANGE, RANGE_DOC, expanderOn = true)

    fun testARangeInASteppedRangeDocumentsKernelsRangeWithTheExpanderOn() =
        assertDocumented(STEPPED_RANGE, RANGE_DOC, expanderOn = true)

    fun testASteppedRangesStepDocumentsKernelsRangeStepWithTheExpanderOn() =
        assertDocumented(STEP, rangeStepDoc(), expanderOn = true)

    private fun rangeStepDoc(): String? = RANGE_STEP_DOC.takeIf { STEP_OPERATOR.isSufficient(legLevel()) }

    /**
     * What Quick Documentation shows at the caret [line] marks, in `Caller`'s body, is [expected], or nothing where it is
     * `null`, with the expander answering as [expanderOn] says.
     */
    private fun assertDocumented(line: String, expected: String?, expanderOn: Boolean = false) {
        caller("defmodule Caller do\n  ${line.replace("<caret>", "")}\nend")
        myFixture.caret(CALLER, line)

        val documentation = documentation(expanderOn)

        if (expected == null) {
            assertNull(documentation)
        } else {
            assertTrue("Expected \"$expected\", got: $documentation", documentation?.contains(expected) == true)
        }
    }

    private fun documentation(expanderOn: Boolean): String? =
        if (expanderOn) withExpanderSwitch { myFixture.quickDocumentationAtCaret(project) } else myFixture.quickDocumentationAtCaret(project)

    private companion object {
        /** Every Elixir the plugin supports words `..`/2's doc so, though its first sentence differs. */
        const val RANGE_DOC = "the range will be increasing from"
        const val RANGE_STEP_DOC = "Creates a range from <code><code>first</code></code> to <code><code>last</code></code> with"
        const val CONCATENATION = "def f(b), do: \"a\" <<caret>> b"
        const val RANGE = "def f(arity), do: Enum.to_list(1.<caret>.arity)"
        const val STEPPED_RANGE = "def f(arity), do: Enum.to_list(1.<caret>.arity//1)"
        const val STEP = "def f(arity), do: Enum.to_list(1..arity/<caret>/1)"
    }
}
