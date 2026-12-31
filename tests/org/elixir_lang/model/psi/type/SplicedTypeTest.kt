package org.elixir_lang.model.psi.type

import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret
import org.elixir_lang.inspection.UnresolvableType
import org.elixir_lang.model.psi.MarkedSource
import org.elixir_lang.model.psi.assertAtEach
import org.elixir_lang.model.psi.assertGoesTo
import org.elixir_lang.model.psi.assertRenames
import org.elixir_lang.model.psi.assertUsageView

/**
 * A type with `unquote_splicing` in its arguments has as many as the list holds: known where the list is written there, and
 * otherwise any number from those written beside it up. Each row holds with Run the expander off and on.
 */
class SplicedTypeTest : PlatformTestCase() {
    fun testASplicedVariableReachesATypeOfMoreArgumentsThanAreWritten() = assertReports("t(unquote_splicing(args))", T2)

    fun testAListWrittenInPlaceOfTheRightLengthIsNotReported() = assertReports("t(unquote_splicing([a, b]))", T2)

    fun testAListWrittenInPlaceOfTheWrongLengthIsReportedAtItsOwnArity() = assertReports("t(unquote_splicing([a, b]))", T1, report = "t" to "t/2")

    fun testASplicedVariablesTypeDefinedAtNoArityIsReportedWithNone() = assertReports("nope(unquote_splicing(args))", T1, report = "nope" to "nope")

    fun testATypeWhoseParametersAreSplicedIsNotReported() =
        assertReports("t(unquote_splicing(args))", "@type t(unquote_splicing([quote(do: a)])) :: [term]")

    fun testWhatAnUnquoteGivesIsNotReported() {
        assertEachReports(own("{unquote(a), unquote(b)}", T1), emptyList())
        assertEachReports(own("{unquote_splicing(args)}", T1), emptyList())
    }

    fun testABuiltInTypeOfASplicedVariableIsNotReported() =
        assertEachReports(own("list(unquote_splicing(args))", T1), emptyList())

    fun testASplicedVariablesTypeGoesToTheTypeAtEachArity() {
        assertGoesToBoth(remote("T.t(unquote_splicing(args))", T1, T2), "T.<caret>t(unq")
        assertGoesToBoth(own("t(unquote_splicing(args))", T1, T2), ":: <caret>t(unq")
    }

    fun testAListWrittenInPlaceGoesToTheTypeOfItsLength() {
        myFixture.assertGoesTo(listOf(T2), remote("T.t(unquote_splicing([a, b]))", T1, T2), "T.<caret>t(unq")
        myFixture.assertGoesTo(listOf(T2), own("t(unquote_splicing([a, b]))", T1, T2), ":: <caret>t(unq")
    }

    fun testASplicedVariableAfterTwoArgumentsGoesToNoTypeOfOne() {
        for (use in listOf("t(atom(), atom(), unquote_splicing(rest))", "t(unquote_splicing([a, b | rest]))")) {
            val caret = use.replaceFirst("t", "<caret>t")

            myFixture.assertGoesTo(listOf(T3), remote("T.$use", T1, T3), "T.$caret")
            myFixture.assertGoesTo(listOf(T3), own(use, T1, T3), ":: $caret")
        }
    }

    fun testASplicedVariableAfterMoreArgumentsThanAnyTypeTakesIsNotReported() =
        assertReports("t(atom(), atom(), unquote_splicing(rest))", T1)

    fun testASplicedVariableAfterTwoArgumentsIsAUseOfTheTypeOfMoreAlone() {
        for (source in SPLICED_AFTER_TWO) myFixture.assertUsageView(source, "1", "2")
    }

    fun testRenamingATypeOfOneLeavesASplicedVariablesUseAfterTwoArguments() {
        for (source in SPLICED_AFTER_TWO) myFixture.assertRenames(source, "1", "2")
    }

    /** A nested module's code sees the types of the module around it only where it has none of the name. */
    fun testASplicedVariablesTypeGoesToTheInnermostModulesTypes() {
        val nested = "defmodule Outer do\n  @type t(a, b, c) :: {a, b, c}\n\n" + own("t(unquote_splicing(args))", T1, T2).prependIndent("  ") + "\nend\n"

        assertGoesToBoth(nested, ":: <caret>t(unq")
    }

    fun testASplicedVariablesTypeIsAUseOfTheTypeAtEachArity() {
        for (source in SPLICED) myFixture.assertUsageView(source)
    }

    fun testRenamingTheTypeAtEitherArityRenamesASplicedVariablesUse() {
        for (source in SPLICED) myFixture.assertRenames(source)
    }

    fun testAListWrittenInPlaceIsAUseOfTheTypeOfItsLengthAlone() {
        for (source in IN_PLACE) myFixture.assertUsageView(source, "1", "2")
    }

    fun testRenamingATypeRenamesAUseWhoseListIsOfItsLengthAlone() {
        for (source in IN_PLACE) myFixture.assertRenames(source, "1", "2")
    }

    /** Go to Declaration at [caret] in [text] goes to [T1] and [T2], in either order. */
    private fun assertGoesToBoth(text: String, caret: String) =
        myFixture.assertAtEach(listOf(T1, T2), text, caret) { myFixture.gotoDeclarationLinesAtCaret().sorted() }

    /** [use] of one of [types], with a qualifier and without, is reported as [report], the text and the type that isn't defined. */
    private fun assertReports(use: String, vararg types: String, report: Pair<String, String>? = null) {
        assertEachReports(remote("T.$use", *types), listOfNotNull(report?.let { (text, type) -> "$text: Type 'T.$type' is not defined" }))
        assertEachReports(own(use, *types), listOfNotNull(report?.let { (text, type) -> "$text: Type '$type' is not defined" }))
    }

    private fun assertEachReports(text: String, reports: List<String>) {
        myFixture.enableInspections(UnresolvableType::class.java)

        myFixture.assertAtEach(reports, text, "defmodule <caret>M do") {
            myFixture.doHighlighting().filter { it.inspectionToolId == "UnresolvableType" }.map { "${it.text}: ${it.description}" }
        }
    }

    private companion object {
        const val T1 = "@type t(a) :: [a]"
        const val T2 = "@type t(a, b) :: {a, b}"
        const val T3 = "@type t(a, b, c) :: {a, b, c}"
        const val SPLICED_LIST = "args = [quote(do: atom), quote(do: atom)]"

        val SPLICED = listOf(arrayOf("@type «=t»(a) :: [a]", T2), arrayOf(T1, "@type «=t»(a, b) :: {a, b}")).flatMap { types ->
            listOf(
                MarkedSource(remote("T.«~t»(unquote_splicing(args))", *types)),
                MarkedSource(own("«~t»(unquote_splicing(args))", *types)),
            )
        }
        val IN_PLACE = arrayOf("@type «1=t»(a) :: [a]", "@type «2=t»(a, b) :: {a, b}").let { types ->
            listOf(
                MarkedSource(remote("T.«2:t»(unquote_splicing([a, b]))", *types)),
                MarkedSource(own("«2:t»(unquote_splicing([a, b]))", *types)),
            )
        }

        val SPLICED_AFTER_TWO = arrayOf("@type «1=t»(a) :: [a]", "@type «2=t»(a, b, c) :: {a, b, c}").let { types ->
            listOf(
                MarkedSource(remote("{T.«1:t»(atom()), T.«2:t»(atom(), atom(), unquote_splicing(rest))}", *types)),
                MarkedSource(own("{«1:t»(atom()), «2:t»(atom(), atom(), unquote_splicing(rest))}", *types)),
            )
        }

        /** `T`, which has [types], and `M`, whose macro quotes a `@spec` that gives [use]. */
        fun remote(use: String, vararg types: String): String =
            "defmodule T do\n${lines(types)}end\n\n" +
                "defmodule M do\n  defmacro m do\n    $SPLICED_LIST\n    [a, b] = args\n    rest = [a]\n\n" +
                "    quote do\n      @spec go() :: $use\n      def go, do: 1\n    end\n  end\nend\n"

        /** `M`, which has [types] and a `@spec` that gives [use]. */
        fun own(use: String, vararg types: String): String =
            "defmodule M do\n${lines(types)}  $SPLICED_LIST\n  [a, b] = args\n  rest = [a]\n\n  @spec go() :: $use\n  def go, do: 1\nend\n"

        fun lines(types: Array<out String>): String = types.joinToString("") { "  $it\n" }
    }
}
