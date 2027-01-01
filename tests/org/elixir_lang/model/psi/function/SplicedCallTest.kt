package org.elixir_lang.model.psi.function

import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.declaration.OverriddenDefaults
import org.elixir_lang.inspection.References
import org.elixir_lang.model.psi.MarkedSource
import org.elixir_lang.model.psi.assertAtEach
import org.elixir_lang.model.psi.assertGoesTo
import org.elixir_lang.model.psi.assertRenames
import org.elixir_lang.model.psi.assertUsageView

/**
 * A call with `unquote_splicing` in its arguments has as many as the list holds: known where the list is written there,
 * and otherwise any number from those written beside it up. Each row holds with Run the expander off and on.
 */
class SplicedCallTest : PlatformTestCase() {
    fun testASplicedVariableReachesAFunctionOfMoreArgumentsThanAreWritten() = assertReports(remote("T.f(unquote_splicing(args))", F2))

    fun testASplicedVariableAfterAnArgumentReachesAFunctionOfMore() =
        assertReports(remote("T.f(0, unquote_splicing(args))", "def f(a, b, c), do: {3, a, b, c}"))

    fun testASplicedVariableInALocalCallReachesAFunctionOfMore() = assertReports(own("f(unquote_splicing(args))", F2, caller = IMPORTING))

    fun testASplicedVariableAfterAnArgumentReachesAFunctionOfTwo() = assertReports(remote("T.f(0, unquote_splicing(args))", F2))

    fun testASplicedVariableIsNotReportedWhereItMayBeTheRightLength() = assertReports(remote("T.f(unquote_splicing(args))", F1, F2))

    fun testASplicedVariableInACallOfAnyNameReachesAFunctionOfMore() =
        assertReports(remote("T.unquote(name)(unquote_splicing(args))", F2))

    fun testACallWithNoSpliceIsNotReported() = assertReports(remote("T.f(1, 2)", F2))

    fun testADefinitionWhoseParametersAreSplicedIsNotReported() =
        assertReports(own("def g(unquote_splicing(args)), do: :ok", caller = "require M\n  M.m()"))

    fun testAListWrittenInPlaceOfTheRightLengthIsNotReported() {
        assertReports(remote("T.f(unquote_splicing([a, b]))", F2))
        assertReports(own("unquote(__MODULE__).f(unquote_splicing([a, b]))", F2))
    }

    fun testAListWrittenInPlaceOfTheWrongLengthIsReported() =
        assertReports(
            remote("T.f(unquote_splicing([a, b]))", F1),
            "T.f(unquote_splicing([a, b])): Only resolves to invalid results; defined as f/1",
        )

    fun testASplicedVariableAfterMoreArgumentsThanAnyFunctionTakesIsNotReported() =
        assertReports(remote("T.f(1, 2, unquote_splicing(rest))", F1))

    fun testASplicedVariableAfterTwoArgumentsIsNotReportedWhereOneFunctionTakesMore() =
        assertReports(remote(AFTER_TWO, F1, F3))

    fun testASplicedVariableAfterTwoArgumentsGoesToNoFunctionOfOne() {
        val splices = listOf("1, 2, unquote_splicing(rest)", "unquote_splicing([a, b | rest])", "1, unquote_splicing([a | rest])")

        for (call in splices.map { "f($it)" }) {
            val caret = call.replaceFirst("f", "<caret>f")

            myFixture.assertGoesTo(listOf(F3), remote("T.$call", F1, F3), "T.$caret")
            myFixture.assertGoesTo(listOf(F3), own(call, F1, F3, caller = IMPORTING), "  $caret")
            myFixture.assertGoesTo(listOf(F3), own("unquote(__MODULE__).$call", F1, F3), "MODULE__).$caret")
        }
    }

    fun testASplicedVariableAfterTwoArgumentsGoesThroughNoDelegationOfOne() {
        val target = "defmodule D do\n  $F1\n  $F3\nend\n\n"

        myFixture.assertGoesTo(
            listOf(F3),
            target + remote(AFTER_TWO, "defdelegate f(a), to: D", "defdelegate f(a, b, c), to: D"),
            "T.<caret>f(1, 2",
        )
    }

    fun testASplicedVariablesCallGoesThroughADelegationAndToTheFunctionTheEnclosingModuleImports() {
        val modules = "defmodule D do\n  $F1\nend\n\ndefmodule E do\n  $F2\nend\n\n"
        val body = lines(arrayOf("defdelegate f(a), to: D", "args = [1, 2]", "def go, do: f(unquote_splicing(args))"))

        myFixture.assertGoesTo(
            listOf(F1, F2), modules + "defmodule Outer do\n  import E\n\n  defmodule M do\n${body}  end\nend\n", "do: <caret>f(unq"
        )
    }

    fun testASplicedVariableAfterTwoArgumentsGoesToNoFunctionImportedAtOne() {
        val imports = arrayOf("import T, only: [f: 1]", "import U, only: [f: 3]")
        val call = own("f(1, 2, unquote_splicing(rest))", *imports)

        for (ofOneOrTwo in listOf(arrayOf(F_DEFAULT), arrayOf("defdelegate f(a, b \\\\ 1), to: D"))) {
            val modules = module("D", F2) + module("T", *ofOneOrTwo) + module("U", F3)

            myFixture.assertGoesTo(listOf(F3), modules + call, "  <caret>f(1, 2")
        }
        myFixture.assertGoesTo(
            listOf(F3),
            module("T", F_DEFAULT, F3) + own("f(1, 2, unquote_splicing(rest))", "import T, only: [f: 1, f: 3]"),
            "  <caret>f(1, 2"
        )
    }

    fun testASplicedVariableAfterTwoArgumentsIsNoUseOfAFunctionImportedAtOne() {
        myFixture.assertUsageView(IMPORTED_AT_ONE)
        myFixture.assertUsageView(IMPORTED_AT_ONE_AND_THREE, "1", "2")
    }

    fun testRenamingAFunctionImportedAtOneLeavesASplicedVariablesCallAfterTwoArguments() {
        myFixture.assertRenames(IMPORTED_AT_ONE)
        myFixture.assertRenames(IMPORTED_AT_ONE_AND_THREE, "1", "2")
    }

    fun testASplicedVariablesCallGoesToAFunctionImportedAtOne() = myFixture.assertGoesTo(
        listOf(F_DEFAULT),
        module("T", F_DEFAULT) + own("f(unquote_splicing(args))", "import T, only: [f: 1]"),
        "  <caret>f(unq"
    )

    fun testASplicedVariableAfterTwoArgumentsIsNotReportedWhereTheFunctionIsImportedAtOne() = assertReports(IMPORTED_AT_ONE.text)

    fun testASplicedVariablesCallIsReportedWhereTheImportLeavesItsNameOut() = assertReports(
        module("T", F1, "def g(a), do: a") + own("f(unquote_splicing(args))", "import T, only: [g: 1]"),
        "f(unquote_splicing(args)): Does not resolve to anything",
    )

    fun testASplicedVariableAfterTwoArgumentsIsAUseOfTheFunctionOfMoreAlone() = myFixture.assertUsageView(SPLICED_AFTER_TWO, "1", "2")

    fun testRenamingAFunctionOfOneLeavesASplicedVariablesCallAfterTwoArguments() = myFixture.assertRenames(SPLICED_AFTER_TWO, "1", "2")

    fun testASplicedVariableAfterMoreArgumentsThanAnyFunctionTakesIsOpenedAndNotRenamed() {
        myFixture.assertGoesTo(listOf(F1), remote(AFTER_TWO, F1), "T.<caret>f(1, 2")
        myFixture.assertAtEach("f/2 cannot be renamed: no f/2 can be called here; f/1 can", remote(AFTER_TWO, F1), "T.<caret>f(1, 2") {
            val failure = runCatching { myFixture.renameTargetAtCaret("renamed") }.exceptionOrNull()

            generateSequence(failure) { it.cause }.last().message
        }
    }

    fun testASplicedVariablesCallGoesToTheFunctionAtEachArity() {
        myFixture.assertGoesTo(listOf(F1, F2), remote("T.f(unquote_splicing(args))", F1, F2), "T.<caret>f(unq")
        myFixture.assertGoesTo(listOf(F1, F2), own("f(unquote_splicing(args))", F1, F2, caller = IMPORTING), "  <caret>f(unq")
        myFixture.assertGoesTo(listOf(F1, F2), own("unquote(__MODULE__).f(unquote_splicing(args))", F1, F2), "MODULE__).<caret>f(unq")
    }

    fun testASplicedVariablesCallFromOutsideGoesToNoPrivateFunction() =
        myFixture.assertGoesTo(listOf(F2), remote("T.f(unquote_splicing(args))", "defp f(a), do: {1, a}", F2), "T.<caret>f(unq")

    fun testASplicedVariablesCallFromOutsideIsNoUseOfAPrivateFunction() = myFixture.assertUsageView(ONE_PRIVATE, "1", "2")

    fun testRenamingAPrivateFunctionLeavesASplicedVariablesCallFromOutside() = myFixture.assertRenames(ONE_PRIVATE, "1", "2")

    fun testASplicedVariableAfterTwoArgumentsGoesToNoDefinitionOverriddenAtEveryArityItMayHave() {
        val first = "def f(a, b \\\\ 1, c \\\\ 2), do: {:three, a, b, c}"
        val two = "def f(x, y), do: {:two, x, y}"
        val three = "def f(x, y, z), do: {:three, x, y, z}"

        fun gaps(call: String) = OverriddenDefaults.GAPS + "\n" + macro(call)

        myFixture.assertGoesTo(listOf(two, three), gaps("Gaps.f(1, 2, unquote_splicing(rest))"), "Gaps.<caret>f(")
        myFixture.assertGoesTo(listOf(first, two, three), gaps("Gaps.f(1, unquote_splicing(rest))"), "Gaps.<caret>f(")
    }

    fun testASplicedVariablesCallGoesToNoDefinitionOverriddenAtEveryArityItsImportBringsIn() {
        for ((arity, user) in listOf(1 to "def f(x), do: {:own, x}", 2 to "def f(x, y), do: {:own, x, y}")) {
            val module = module("T", F_DEFAULT, "defoverridable f: 1, f: 2", user)

            myFixture.assertGoesTo(
                listOf(user), module + own("f(unquote_splicing(args))", "import T, only: [f: $arity]"), "  <caret>f(unq"
            )
        }
    }

    fun testASplicedVariablesCallGoesToNoHeadWithASpliceOverriddenAtEveryArityItsImportBringsIn() {
        val head = "def f(a, unquote_splicing(rest)), do: {1, a}"
        val user = "def f(x), do: {:own, x}"
        val module = module("T", "rest = []", head, "defoverridable f: 1", user)

        myFixture.assertGoesTo(
            listOf(user), module + own("f(unquote_splicing(args))", "import T, only: [f: 1]"), "  <caret>f(unq"
        )
    }

    fun testASplicedVariablesCallIsAUseOfTheDefinitionThatOverridesEveryArityItsImportBringsIn() =
        myFixture.assertUsageView(OVERRIDDEN_AT_TWO)

    fun testACallAtAnArityTheImportLeavesOutGoesToTheDefinitionOfTheArityItBringsIn() {
        val two = module("T", F_DEFAULT, "defoverridable f: 1, f: 2", "def f(x, y), do: {:own, x, y}")

        for (call in listOf("f(1, 2)", "f(1, 2, unquote_splicing(rest))")) {
            myFixture.assertGoesTo(listOf(F_DEFAULT), two + own(call, "import T, only: [f: 1]"), "  <caret>f(1, 2")
        }

        val user = "def f(x, y \\\\ 0), do: {:own, x, y}"
        val three = module("T", "def f(a, b \\\\ 1, c \\\\ 2), do: {:three, a, b, c}", "defoverridable f: 1, f: 2, f: 3", user)
        myFixture.assertGoesTo(listOf(user), three + own("f(1, 2)", "import T, only: [f: 1]"), "  <caret>f(1, 2")
    }

    fun testASplicedVariablesCallGoesToAFunctionFromATemplateOfUnknownArguments() {
        val render = "EEx.function_from_string(:def, :render, \"<%= a %>\", args)"

        myFixture.assertGoesTo(
            listOf(render), remote("T.render(unquote_splicing(args))", "require EEx", "args = [:a]", render), "T.<caret>render(unq"
        )
    }

    fun testAListWrittenInPlaceGoesToTheFunctionOfItsLength() {
        myFixture.assertGoesTo(listOf(F2), remote("T.f(unquote_splicing([a, b]))", F1, F2), "T.<caret>f(unq")
        myFixture.assertGoesTo(listOf(F2), own("unquote(__MODULE__).f(unquote_splicing([a, b]))", F1, F2), "MODULE__).<caret>f(unq")
        myFixture.assertGoesTo(listOf(F2), own("f(unquote_splicing([a, b]))", F1, F2, caller = IMPORTING), "  <caret>f(unq")
    }

    fun testASplicedVariablesCallIsAUseOfTheFunctionAtEachArity() {
        for (splice in listOf(OF_ONE, OF_TWO)) myFixture.assertUsageView(MarkedSource(remote("T.«~f»(unquote_splicing(args))", *splice)))
    }

    fun testRenamingTheFunctionAtEitherArityRenamesASplicedVariablesCall() {
        for (splice in listOf(OF_ONE, OF_TWO)) myFixture.assertRenames(MarkedSource(remote("T.«~f»(unquote_splicing(args))", *splice)))
    }

    fun testAListWrittenInPlaceIsAUseOfTheFunctionOfItsLengthAlone() = myFixture.assertUsageView(IN_PLACE, "1", "2")

    fun testRenamingAFunctionRenamesACallWhoseListIsOfItsLengthAlone() = myFixture.assertRenames(IN_PLACE, "1", "2")

    /** The references inspection's reports in [text] are [reports], with Run the expander off and on. */
    private fun assertReports(text: String, vararg reports: String) {
        myFixture.enableInspections(References::class.java)

        myFixture.assertAtEach(reports.toList(), text, "defmodule <caret>M do") {
            myFixture.doHighlighting().filter { it.inspectionToolId == "ElixirReferences" }.map { "${it.text}: ${it.description}" }
        }
    }

    private companion object {
        const val F1 = "def f(a), do: {1, a}"
        const val F2 = "def f(a, b), do: {2, a, b}"
        const val F3 = "def f(a, b, c), do: {3, a, b, c}"
        const val AFTER_TWO = "T.f(1, 2, unquote_splicing(rest))"
        const val IMPORTING = "import M\n  def go, do: m()"
        val OF_ONE = arrayOf("def «=f»(a), do: {1, a}", F2)
        val OF_TWO = arrayOf(F1, "def «=f»(a, b), do: {2, a, b}")
        val IN_PLACE = MarkedSource(
            remote("T.«2:f»(unquote_splicing([a, b]))", "def «1=f»(a), do: {1, a}", "def «2=f»(a, b), do: {2, a, b}"),
        )

        val SPLICED_AFTER_TWO = MarkedSource(
            remote(
                "T.«1:f»(1)\n      T.«2:f»(1, 2, unquote_splicing(rest))",
                "def «1=f»(a), do: {1, a}",
                "def «2=f»(a, b, c), do: {3, a, b, c}",
            ),
        )

        val ONE_PRIVATE = MarkedSource(
            remote(
                "T.«2:f»(unquote_splicing(args))",
                "defp «1=f»(a), do: {1, a}",
                "def «2=f»(a, b), do: {2, a, b}",
                "def g, do: «1:f»(0)",
            ),
        )

        val OVERRIDDEN_AT_TWO = MarkedSource(
            module(
                "T",
                F_DEFAULT,
                "defoverridable f: 1, f: 2",
                "def «=f»(x, y), do: {:own, x, y}",
            ) + own("«:f»(unquote_splicing(args))", "import T, only: [«:f»: 2]"),
        )

        const val F_DEFAULT = "def f(a, b \\\\ 1), do: {1, a, b}"

        val IMPORTED_AT_ONE = MarkedSource(
            module("T", "def «=f»(a, b \\\\ 1), do: {1, a, b}") + own(
                "«f»(0)\n      f(1, 2, unquote_splicing(rest))",
                "import T, only: [«f»: 1]",
                caller = "require M\n  $F3\n  def go, do: M.m()",
            ),
        )

        val IMPORTED_AT_ONE_AND_THREE = MarkedSource(
            module("T", "def «1=f»(a, b \\\\ 1), do: {1, a, b}") + module("U", "def «2=f»(a, b, c), do: {3, a, b, c}") + own(
                "«1:f»(0)\n      «2:f»(1, 2, unquote_splicing(rest))",
                "import T, only: [«1:f»: 1]",
                "import U, only: [«2:f»: 3]",
            ),
        )

        fun module(name: String, vararg functions: String): String = "defmodule $name do\n${lines(functions)}end\n\n"

        /** `T`, which has [functions], and `M`, whose macro quotes [call]. */
        fun remote(call: String, vararg functions: String): String =
            "defmodule T do\n${lines(functions)}end\n\n" + macro(call) + "\n\ndefmodule C do\n  require M\n  def go, do: M.m()\nend\n"

        /** `M`, which has [functions] and a macro that quotes [call], and `C`, whose body is [caller]. */
        fun own(call: String, vararg functions: String, caller: String = "require M\n  def go, do: M.m()"): String =
            macro(call, lines(functions)) + "\n\ndefmodule C do\n  $caller\nend\n"

        fun lines(functions: Array<out String>): String = functions.joinToString("") { "  $it\n" }

        fun macro(call: String, functions: String = ""): String =
            "defmodule M do\n$functions  defmacro m do\n    {name, args} = {:f, [1, 2]}\n    {a, b, rest} = {1, 2, [3]}\n\n    quote do\n      $call\n    end\n  end\nend"
    }
}
