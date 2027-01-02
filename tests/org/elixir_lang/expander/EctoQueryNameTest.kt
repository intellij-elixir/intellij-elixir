package org.elixir_lang.expander

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.impl.LookupImpl
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl
import com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl.SelectionAndCaretMarkupApplyPolicy.UPDATE_DOCUMENT_AND_LEAVE_IT_DIRTY
import org.elixir_lang.code_insight.completion.chooseItem
import org.elixir_lang.code_insight.completion.shownLookup
import org.elixir_lang.code_insight.completion.shownLookupStrings
import org.elixir_lang.code_insight.gtduNavigationInInjectionAtCaret
import org.elixir_lang.code_insight.parameterInfoSignaturesAtCaret
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.ExpanderSourceRows.locationOf
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.CanonicallyNamed

/**
 * A name in an Ecto query is answered by the module of `Ecto.Query` that documents it, with "Run the expander" on. The
 * rows use the real Ecto of the Phoenix project [PhoenixRouterFixture.demo]; on a leg other than its lock's they assert
 * nothing.
 */
class EctoQueryNameTest : LegSdkFixtureTestCase() {
    fun testAFragmentInAWhere() = assertRow(
        """from(b in Book, where: fragment("lower(?)", b.title) == "x", select: count(b.id))""",
        "<caret>fragment(",
        "Ecto.Query.API.fragment/1",
    )

    fun testACountInASelect() = assertRow(
        """from(b in Book, where: fragment("lower(?)", b.title) == "x", select: count(b.id))""",
        "<caret>count(",
        "Ecto.Query.API.count/1",
    )

    fun testALikeInAWhere() =
        assertRow("""from(b in Book, where: like(b.title, "a%"), select: b)""", "<caret>like(", "Ecto.Query.API.like/2")

    fun testALikeInAPipedQuery() = assertRow(PIPED, "<caret>like(", "Ecto.Query.API.like/2")

    fun testACountInAPipedQuery() = assertRow(PIPED, "<caret>count(", "Ecto.Query.API.count/1")

    fun testAFieldInASelect() = assertRow(SELECTED, "<caret>field(", "Ecto.Query.API.field/2")

    /** Though the module imports a `coalesce/3`. */
    fun testACoalesceInASelectedAs() = assertRow(SELECTED, "<caret>coalesce(", "Ecto.Query.API.coalesce/2")

    fun testAnAvgInOverIsTheWindowsOne() = assertRow(OVER, "<caret>avg(", "Ecto.Query.WindowAPI.avg/1")

    fun testAnOverOfOneArgumentIsTheWindowsOne() = assertRow(OVER, "<caret>over(count", "Ecto.Query.WindowAPI.over/2")

    fun testACountPipedIntoOver() =
        assertRow("from(b in Book, select: count(b.id) |> over())", "<caret>count(", "Ecto.Query.WindowAPI.count/1")

    fun testAnOverPipedInto() =
        assertRow("from(b in Book, select: count(b.id) |> over())", "<caret>over(", "Ecto.Query.WindowAPI.over/2")

    fun testAFilterPipedIntoOverIsTheWindowsOne() =
        assertRow(FILTERED, "<caret>filter(", "Ecto.Query.WindowAPI.filter/2")

    fun testAnAvgPipedIntoAFilterIsTheApis() = assertRow(FILTERED, "<caret>avg(", "Ecto.Query.API.avg/1")

    fun testACountPipedThroughAPipeIntoOver() = assertRow(
        "from(b in Book, select: b.id |> count() |> over(:w))",
        "<caret>count(",
        "Ecto.Query.WindowAPI.count/1",
    )

    fun testACountInParenthesesPipedThroughAPipeIntoOver() = assertRow(
        "from(b in Book, select: b.id |> (count()) |> over(:w))",
        "<caret>count(",
        "Ecto.Query.WindowAPI.count/1",
    )

    fun testACountInTwoPairsOfParenthesesPipedThroughAPipeIntoOver() = assertRow(
        "from(b in Book, select: b.id |> ((count())) |> over(:w))",
        "<caret>count(",
        "Ecto.Query.WindowAPI.count/1",
    )

    fun testACountPipedThroughAPipeInParenthesesIntoOver() = assertRow(
        "from(b in Book, select: b.id |> (count() |> over(:w)))",
        "<caret>count(",
        "Ecto.Query.WindowAPI.count/1",
    )

    fun testACountPipedIntoOversFirstArgument() = assertRow(
        "from(b in Book, select: over(b.id |> count(), :w))",
        "<caret>count(",
        "Ecto.Query.WindowAPI.count/1",
    )

    fun testACountPipedIntoANestedOver() = assertRow(NESTED, "<caret>count(", "Ecto.Query.WindowAPI.count/1")

    /** A bare name a pipe gives an argument is a call, not a variable, though the module has its own `count/1`. */
    fun testABareCountPipedIntoIsTheApis() = assertRow(
        "from(b in Book, select: b.id |> count)",
        "|> <caret>count)",
        "Ecto.Query.API.count/1",
        definitions = "  def count(x), do: x",
    )

    fun testABareOverPipedIntoIsTheWindowsOne() =
        assertRow("from(b in Book, select: count(b.id) |> over)", "|> <caret>over)", "Ecto.Query.WindowAPI.over/2")

    fun testACountPipedIntoABareOverIsTheWindowsOne() = assertRow(
        "from(b in Book, select: count(b.id) |> over)",
        "<caret>count(b.id)",
        "Ecto.Query.WindowAPI.count/1",
    )

    /** The module's `where/3` is its own, as the `import` brings in only `where/2`. */
    fun testACallInAWhereTheImportLeavesOutIsTheModulesOwn() = assertRow(
        "where(1, 2, count(3))",
        "<caret>count(3",
        "Caller.count/1",
        imports = "import Ecto.Query, only: [where: 2]",
        definitions = "$STOP\n  def where(a, b, c), do: {a, b, c}\n  def count(x), do: x",
    )

    /** Ecto reads an unqualified `fragment` alone as its own. */
    fun testACallInAQualifiedFragmentSourceIsTheModulesOwn() = assertRow(
        "from(b in Sources.fragment(count(3)), select: b)",
        "<caret>count(3",
        "Caller.count/1",
        definitions = "$STOP\n  def count(x), do: x",
    )

    /** A project's `last` is no function of `Ecto.Query`, so the query around it still takes the name. */
    fun testACountInAQualifiedCallNamedAsAQueryFunctionIsTheApis() = assertRow(
        "from(b in Book, where: Shelf.Macros.last(count(b.id)) == 1)",
        "<caret>count(b.id",
        "Ecto.Query.API.count/1",
        definitions = "$STOP\n  def count(x), do: x",
    )

    /** A project's `over` is not Ecto's, so `count` in it is the API's before the window's. */
    fun testACountInAProjectsQualifiedOverIsTheApis() = assertRow(
        "from(b in Book, select: Shelf.Macros.over(count(b.id)))",
        "<caret>count(b.id",
        "Ecto.Query.API.count/1",
        definitions = "$STOP\n  def count(x), do: x",
    )

    /** A `where`'s first argument is the query, which Elixir runs: its `fragment` is the module's own. */
    fun testAFragmentAsAWheresQueryIsTheModulesOwn() = assertRow(
        "where(fragment(Book), [b], b.id == 1)",
        "<caret>fragment(Book",
        "Caller.fragment/1",
        definitions = "$STOP\n  def fragment(q), do: q",
    )

    fun testAMaxInOversSecondArgumentIsTheApis() = assertRow(NESTED, "<caret>max(", "Ecto.Query.API.max/1")

    fun testAnOperatorInAWhere() =
        assertRow("from(b in Book, where: b.pages + 1 == 2)", "<caret>== 2", "Ecto.Query.API.==/2")

    fun testALikeInADynamicUnderAPin() = assertRow(DYNAMIC, "<caret>like(", "Ecto.Query.API.like/2")

    fun testADynamicUnderAPinIsEctoQuerys() = assertRow(DYNAMIC, "<caret>dynamic(", "Ecto.Query.dynamic/2")

    fun testALikeInAJoinsOn() = assertRow(JOINED, "<caret>like(", "Ecto.Query.API.like/2")

    fun testAnAssocInAJoinIsNothing() = assertRow(JOINED, "<caret>assoc(", "none")

    fun testAFragmentInADistinct() = assertRow(
        """from(b in Book, distinct: fragment("lower(?)", b.title))""",
        "<caret>fragment(",
        "Ecto.Query.API.fragment/1",
    )

    fun testAFragmentInAGroupBy() = assertRow(
        """from(b in Book, group_by: fragment("lower(?)", b.title))""",
        "<caret>fragment(",
        "Ecto.Query.API.fragment/1",
    )

    fun testAFragmentInALock() = assertRow(
        """from(b in Book, lock: fragment("FOR UPDATE"))""",
        "<caret>fragment(",
        "Ecto.Query.API.fragment/1",
    )

    fun testALikeInAQuoteAnotherModuleInjects() {
        demo() ?: return
        injecting()
        held(demoFile("lib/shelf/injected.ex", "defmodule Shelf.Injected do\n  use Shelf.Injects\nend\n"))

        assertEquals("Ecto.Query.API.like/2", goTo("lib/shelf/injects.ex", """<caret>like(b.title, "q%")"""))
    }

    fun testALikeInAQuoteItsOwnModuleInjects() {
        demo() ?: return
        projectModules()
        demoFile(
            CALLER,
            "defmodule Caller do\n  import Ecto.Query\n\n  defmacrop books do\n    quote do\n" +
                "      from(b in Shelf.Book, where: like(b.title, \"r%\"))\n    end\n  end\n\n  def run, do: books()\nend\n",
        )

        assertEquals("Ecto.Query.API.like/2", goTo(CALLER, """<caret>like(b.title, "r%")"""))
    }

    fun testALikeInAQueryMacroNamedByUnquote() {
        demo() ?: return
        injecting()
        held(
            demoFile(
                "lib/shelf/injected.ex",
                "defmodule Shelf.Injected do\n  require Ecto.Query\n  require Shelf.Injects\n\n  def run, do: Shelf.Injects.by_unquote(:where)\nend\n",
            ),
        )

        assertEquals("Ecto.Query.API.like/2", goTo("lib/shelf/injects.ex", """<caret>like(b.title, "u%")"""))
    }

    fun testALikeInAQuoteNothingInjects() {
        demo() ?: return
        injecting()

        assertEquals("Ecto.Query.API.like/2", goTo("lib/shelf/injects.ex", """<caret>like(b.title, "n%")"""))
    }

    fun testACountWhereTheModuleDefinesItsOwn() = assertRow(
        "from(b in Book, select: count(b.id))",
        "<caret>count(b",
        "Ecto.Query.API.count/1",
        definitions = "  def count(x), do: x",
    )

    fun testACountWhereTheModuleImportsAProjectsMacro() = assertRow(
        "from(b in Book, select: count(b.id))",
        "<caret>count(b",
        "Ecto.Query.API.count/1",
        imports = "  import Ecto.Query\n  import Shelf.CountMacro",
    )

    fun testAProjectsMacroNamedAsAPrivateFunctionOfTheApisIsTheProjects() = assertRow(
        "from(b in Book, select: doc!(b.title))",
        "<caret>doc!(",
        "Shelf.DocMacro.doc!/1",
        imports = "  import Ecto.Query\n  import Shelf.DocMacro",
    )

    fun testAFragmentAsASource() = assertRow(
        """from(f in fragment("generate_series(1, 2)"), select: f)""",
        "<caret>fragment(",
        "Ecto.Query.API.fragment/1",
    )

    fun testAValuesAsASource() =
        assertRow("from(v in values(list, types), select: v)", "<caret>values(", "Ecto.Query.API.values/2")

    fun testACoalesceInAProjectsMacrosArgument() = assertRow(
        """from(b in Book, where: lower(coalesce(b.title, "")) == "x")""",
        "<caret>coalesce(",
        "Ecto.Query.API.coalesce/2",
    )

    fun testAProjectsMacroInAWhere() = assertRow(
        """from(b in Book, where: lower(b.title) == "x")""",
        "<caret>lower(",
        "Shelf.Macros.lower/1",
    )

    fun testAStructInASelect() =
        assertRow("from(b in Book, select: struct(b, [:id]))", "<caret>struct(", "Ecto.Query.API.struct/2")

    fun testAPinnedCallIsTheModulesOwn() =
        assertRow("from(b in Book, where: b.id == ^limit_of(1))", "<caret>limit_of(1)", "Caller.limit_of/1")

    fun testAPinnedCountIsTheModulesOwn() = assertRow(
        "from(b in Book, where: b.id in ^count(list))",
        "^<caret>count(",
        "Caller.count/1",
        definitions = "  def count(list), do: length(list)",
    )

    fun testAPinnedSourceIsTheModulesOwn() =
        assertRow("from(b in Book, join: a in ^authors(q), on: true)", "^<caret>authors(q)", "Caller.authors/1")

    fun testACallAsASourceIsTheModulesOwn() =
        assertRow("from(b in books(), select: b.id)", "<caret>books(),", "Caller.books/0")

    fun testAFilterAsASourceIsTheModulesOwn() = assertRow(
        "where(filter(Book, params), [b], b.id == 1)",
        "<caret>filter(Book",
        "Caller.filter/2",
        definitions = "  def filter(q, _), do: q",
    )

    fun testASubqueryIsEctoQuerys() =
        assertRow("from(b in subquery(q), select: b.id)", "<caret>subquery(", "Ecto.Query.subquery/2")

    fun testAVariableNamedCountIsTheVariable() {
        demo() ?: return
        callerModule("from(count in Book, select: count)")

        val written = VfsUtilCore.loadText(file(CALLER)).substringBefore("select: count)")

        assertEquals(
            "caller.ex:${written.count { it == '\n' } + 1}",
            goTo(CALLER, "select: <caret>count)", ::locationOf),
        )
    }

    fun testALikeWithoutTheImportIsTheModulesOwn() = assertRow(
        "from(1, where: like(1, 2))",
        "<caret>like(1",
        "Caller.like/2",
        imports = "",
        definitions = "  def from(a, b), do: {a, b}\n  def like(a, b), do: {a, b}",
    )

    fun testANameNeitherModuleDefinesIsNothing() = assertRow("from(b in Book, where: nope(b.id))", "<caret>nope(", "none")

    fun testACallBesideAQueryIsKernels() =
        assertRow("{to_string(1), from(b in Book, select: b)}", "<caret>to_string(", "Kernel.to_string/1")

    fun testACallInAPinsArgumentInADefinitionIsNothing() {
        demo() ?: return
        callerModule("x", definitions = "  def r(x), do: from(b in Book, where: b.id == ^like(x, 1))")

        assertEquals("none", goTo(CALLER, "<caret>like(x, 1)"))
    }

    fun testACallInAnAttributesQueryIsNotEctos() {
        demo() ?: return
        callerModule("x", definitions = "  @q from(b in Book, where: b.id == ^like(1, 1))")

        val target = goTo(CALLER, "<caret>like(1, 1)")

        assertFalse(target, "Ecto.Query.API" in target)
    }

    fun testACoalesceOfThreeIsTheProjects() = assertRow(
        """from(b in Book, select: coalesce(b.title, "", "x"))""",
        "<caret>coalesce(",
        "Shelf.Macros.coalesce/3",
    )

    fun testAnIsNilInADynamicPastAStop() =
        assertStopped("dynamic(is_nil(as(:b).title))", "<caret>is_nil(as", "Ecto.Query.API.is_nil/1")

    fun testAnIsNilPipedIntoWherePastAStop() = assertStopped(
        "from(b in Book, as: :b) |> where(is_nil(as(:b).title))",
        "<caret>is_nil(as",
        "Ecto.Query.API.is_nil/1",
    )

    fun testAFragmentAsASourcePastAStop() =
        assertStopped("""from(f in fragment("select 1"), select: f)""", "<caret>fragment(", "Ecto.Query.API.fragment/1")

    fun testATypeInASourcesFragmentPastAStop() = assertStopped(
        """from(f in fragment("f(?)", type(^x, :integer)), select: f)""",
        "<caret>type(",
        "Ecto.Query.API.type/2",
    )

    fun testALikeInAWherePastAStop() = assertStopped(
        """from(b in Book, where: like(b.title, "a%"))""",
        "<caret>like(",
        "Ecto.Query.API.like/2",
    )

    fun testAFilterAsASourcePastAStopIsTheModulesOwn() =
        assertOwnFilter("from(b in filter(Book, params), select: b)")

    fun testAFilterAsAWheresSourcePastAStopIsTheModulesOwn() =
        assertOwnFilter("where(filter(Book, params), [b], b.id == 1)")

    fun testAFilterPipedIntoAWheresSourcePastAStopIsTheModulesOwn() =
        assertOwnFilter("where(Book |> filter(params), [b], b.id == 1)", "<caret>filter(params")

    fun testAFilterInASubquerySourcePastAStopIsTheModulesOwn() =
        assertOwnFilter("from(b in subquery(filter(Book, params)), select: b)")

    fun testAFilterInAModulesCallSourcePastAStopIsTheModulesOwn() =
        assertOwnFilter("from(b in visible(filter(Book, params)), select: b)")

    fun testAFilterInAJoinsSubqueryPastAStopIsTheModulesOwn() =
        assertOwnFilter("from(a in Book, join: s in subquery(filter(Book, params)), on: true)")

    fun testAFilterInAJoinsValuesPastAStopIsTheModulesOwn() =
        assertOwnFilter("from(a in Book, join: v in values(filter(Book, params), types), on: true)")

    fun testAFilterInAFromsValuesPastAStopIsTheModulesOwn() =
        assertOwnFilter("from(v in values(filter(Book, params), types), select: v)")

    fun testAFilterInAFromsOneArgumentValuesPastAStopIsTheModulesOwn() =
        assertOwnFilter("from(v in values(filter(Book, params)), select: v)")

    fun testACountInAJoinsOneArgumentValuesPastAStopIsTheModulesOwn() = assertRow(
        "from(a in Book, join: v in values(count(a.id)), on: true)",
        "<caret>count(a",
        "Caller.count/1",
        definitions = "$STOP\n  def count(x), do: x",
    )

    fun testACountInAJoinsFragmentPastAStop() = assertStopped(
        """from(a in Book, join: f in fragment("f(?)", count(a.id)), on: true)""",
        "<caret>count(",
        "Ecto.Query.API.count/1",
    )

    fun testValuesAsAJoinsSourcePastAStop() = assertStopped(
        "from(a in Book, join: v in values(list, types), on: true)",
        "<caret>values(",
        "Ecto.Query.API.values/2",
    )

    fun testALikeInParentheses() =
        assertRow("""from(b in Book, where: (like(b.title, "a%")))""", "<caret>like(", "Ecto.Query.API.like/2")

    fun testACountInParentheses() =
        assertRow("from(b in Book, select: (count(b.id)))", "<caret>count(", "Ecto.Query.API.count/1")

    fun testAFragmentAsASourceInParenthesesPastAStop() = assertStopped(
        """from((f in fragment("select 1")), select: f)""",
        "<caret>fragment(",
        "Ecto.Query.API.fragment/1",
    )

    fun testAFilterAsASourceInParenthesesPastAStopIsTheModulesOwn() =
        assertOwnFilter("from((b in filter(Book, params)), where: b.id == 1)")

    /** `field/2`, private in `Ecto.Query`, ends no walk out of its arguments. Ecto's modules are stubs, on every leg. */
    fun testAnAsInAPrivateFunctionsArgumentIsTheApis() {
        enableExpander(testRootDisposable)
        myFixture.addFileToProject("lib/ecto/query.ex", ECTO_QUERY_STUB)
        myFixture.addFileToProject("lib/ecto/query/api.ex", ECTO_API_STUB)
        caller("defmodule Caller do\n  import Ecto.Query\n  def run, do: where(Book, field(as(:b), ^:id) == 1)\nend")

        assertEquals("Ecto.Query.API.as/1", goTo(CALLER, "<caret>as("))
    }

    fun testACountInAQueryInATildeH() {
        demo() ?: return
        (myFixture as CodeInsightTestFixtureImpl).setSelectionAndCaretMarkupApplyPolicy(UPDATE_DOCUMENT_AND_LEAVE_IT_DIRTY)
        projectModules()
        demoFile(
            CALLER,
            "defmodule Host do\n  use DemoWeb, :html\n  @debug_heex_annotations false\n  import Ecto.Query\n" +
                "  alias Shelf.Book\n\n  def render(assigns) do\n    ~H\"\"\"\n" +
                "    <p>{from(b in Book, select: count(b.id))}</p>\n    \"\"\"\n  end\nend\n",
        )
        myFixture.caret(file(CALLER), "select: <caret>count(")
        withWarmUpsInTheBackground { myFixture.gtduNavigationInInjectionAtCaret() }

        assertEquals(
            "Ecto.Query.API.count/1",
            destinationsAtCaret(::definitionAt, myFixture.gtduNavigationInInjectionAtCaret()),
        )
    }

    fun testCompletionInASelectOffersTheApisCount() {
        demo() ?: return
        callerModule("from(b in Book, select: cou)")

        assertEquals(COUNTS, offered("select: cou<caret>)", "count"))
    }

    fun testCompletionInAWhereInsertsFragmentsParameters() {
        demo() ?: return
        callerModule("""from(b in Book, where: like(b.title, "a%") and fra)""")

        assertEquals(listOf("Ecto.Query.API.fragment/1"), offered("and fra<caret>)", "fragment"))
        assertInserted("fragment", """and fragment(fragments))""")
    }

    fun testCompletionInAWhereOffersTheProjectsMacro() {
        demo() ?: return
        callerModule("from(b in Book, where: low)")

        assertEquals(listOf("Shelf.Macros.lower/1"), offered("where: low<caret>)", "lower"))
        assertInserted("lower", "where: lower(x))")
    }

    fun testCompletionUnderAPinOffersTheModulesOwn() {
        demo() ?: return
        callerModule("from(b in Book, where: b.id == ^lim)")

        assertEquals(listOf("Caller.limit_of/1"), offered("^lim<caret>)", "limit_of"))
    }

    fun testCompletionBelowAnUnfinishedQueryOffersTheApisCount() {
        demo() ?: return
        callerModule(
            "from(b in Book, select: cou)",
            definitions = "  def earlier do\n    from(b in Book, where: b.id == 1\n  end",
        )

        assertEquals(COUNTS, offered("select: cou<caret>)", "count"))
    }

    fun testCompletionPastALineThatDoesNotCompileOffersTheApisCount() {
        demo() ?: return
        callerModule("from(b in Book, select: cou)", definitions = STOP)

        assertEquals(COUNTS, offered("select: cou<caret>)", "count"))
    }

    fun testCompletionInASourcePastAStopOffersTheModulesOwn() {
        demo() ?: return
        callerModule("from(b in my_sc)", definitions = "$STOP\n  def my_scope(q), do: q")

        assertEquals(listOf("Caller.my_scope/1"), offered("my_sc<caret>)", "my_scope"))
    }

    fun testCompletionAfterAnAliasSourceOffersNoneOfEctos() = assertNoneOfEctos("from(b in Book )", "Book <caret>)")

    fun testCompletionAfterAnAliasSourcePastAStopOffersNoneOfEctos() =
        assertNoneOfEctos("from(b in Book )", "Book <caret>)", STOP)

    fun testCompletionAfterAStringSourceOffersNoneOfEctos() =
        assertNoneOfEctos("""from(b in "books" )""", "\"books\" <caret>)")

    fun testCompletionAfterAStringSourcePastAStopOffersNoneOfEctos() =
        assertNoneOfEctos("""from(b in "books" )""", "\"books\" <caret>)", STOP)

    fun testCompletionAfterAWheresSourceOffersNoneOfEctos() = assertNoneOfEctos("where(Book )", "where(Book <caret>)")

    fun testCompletionAfterAWheresSourcePastAStopOffersNoneOfEctos() =
        assertNoneOfEctos("where(Book )", "where(Book <caret>)", STOP)

    fun testCompletionAfterAnOperatorOffersNoneOfEctos() = assertNoneOfEctos("where(Book |)", "where(Book |<caret>)")

    fun testCompletionAfterAnOperatorPastAStopOffersNoneOfEctos() =
        assertNoneOfEctos("where(Book |)", "where(Book |<caret>)", STOP)

    fun testParameterInfoOfACountListsTheApisHeads() {
        demo() ?: return
        callerModule("from(b in Book, select: count(")
        myFixture.caret(file(CALLER), "select: count(<caret>")

        assertEquals(listOf("<no parameters>", "value", "value, atom"), myFixture.parameterInfoSignaturesAtCaret())
    }

    fun testParameterInfoOfAFromsValuesAsItIsTypedListsTheApisHeads() {
        demo() ?: return
        callerModule("from(v in values(")
        myFixture.caret(file(CALLER), "v in values(<caret>")

        assertEquals(listOf("values, types"), myFixture.parameterInfoSignaturesAtCaret())
    }

    fun testCompletionInAFromsValuesAsItIsTypedOffersNoneOfEctos() =
        assertNoneOfEctos("from(v in values())", "values(<caret>", STOP)

    fun testCompletionInAJoinsValuesAsItIsTypedOffersNoneOfEctos() =
        assertNoneOfEctos("from(a in Book, join: v in values(), on: true)", "values(<caret>", STOP)

    /** The Phoenix project with the expander on, `null` on a leg other than its lock's. */
    private fun demo(): PhoenixRouterFixture.Compiled? = phoenixDemo()?.also { enableExpander(testRootDisposable) }

    private fun projectModules() {
        demoFile(
            "lib/shelf/book.ex",
            "defmodule Shelf.Book do\n  use Ecto.Schema\n\n  schema \"books\" do\n    field :title, :string\n" +
                "    field :pages, :integer\n    belongs_to :author, Shelf.Author\n  end\nend\n",
        )
        demoFile(
            "lib/shelf/author.ex",
            "defmodule Shelf.Author do\n  use Ecto.Schema\n\n  schema \"authors\" do\n    field :title, :string\n  end\nend\n",
        )
        demoFile(
            "lib/shelf/macros.ex",
            "defmodule Shelf.Macros do\n  defmacro lower(x), do: quote(do: fragment(\"lower(?)\", unquote(x)))\n\n" +
                "  defmacro coalesce(a, b, c) do\n    quote do: coalesce(coalesce(unquote(a), unquote(b)), unquote(c))\n" +
                "  end\nend\n",
        )
        demoFile("lib/shelf/doc_macro.ex", "defmodule Shelf.DocMacro do\n  defmacro doc!(x), do: x\nend\n")
        demoFile(
            "lib/shelf/count_macro.ex",
            "defmodule Shelf.CountMacro do\n  defmacro count(_x), do: quote(do: fragment(\"users_macro_ran\"))\nend\n",
        )
    }

    /** A module that writes queries in `quote`s. */
    private fun injecting() {
        projectModules()
        demoFile(
            "lib/shelf/injects.ex",
            """
            defmodule Shelf.Injects do
              import Ecto.Query

              defmacro __using__(_) do
                quote do
                  import Ecto.Query

                  def injected_query, do: from(b in Shelf.Book, where: like(b.title, "q%"))
                end
              end

              defmacro by_unquote(fun) do
                quote do
                  Ecto.Query.unquote(fun)(Shelf.Book, [b], like(b.title, "u%"))
                end
              end

              defmacro never_used do
                quote do
                  Ecto.Query.from(b in Shelf.Book, where: like(b.title, "n%"))
                end
              end
            end
            """,
        )
    }

    /** The project's modules, then `Caller` whose `run` is [body], with [definitions] above it. */
    private fun callerModule(body: String, imports: String = IMPORTS, definitions: String = "") {
        projectModules()
        demoFile(
            CALLER,
            listOf(
                "defmodule Caller do",
                imports,
                "  alias Shelf.Book",
                "  def limit_of(n), do: n",
                "  def books, do: Book",
                "  def authors(q), do: q",
                "  def visible(q), do: q",
                definitions,
                "  def run(x, q, list, types, params) do",
                "    $body",
                "  end",
                "end",
            ).joinToString("\n"),
        )
    }

    private fun assertRow(
        body: String,
        marked: String,
        expected: String,
        imports: String = IMPORTS,
        definitions: String = "",
    ) {
        demo() ?: return
        callerModule(body, imports, definitions)

        assertEquals(expected, goTo(CALLER, marked))
    }

    /** [assertRow] below a line the expander can't pass, in a module that excepts `Kernel.is_nil/1` and has its own. */
    private fun assertStopped(body: String, marked: String, expected: String) = assertRow(
        body,
        marked,
        expected,
        imports = "$IMPORTS\n  import Kernel, except: [is_nil: 1]",
        definitions = "$STOP\n  def is_nil(x), do: x",
    )

    /** That `filter` in [body], past a stop, is the module's own. */
    private fun assertOwnFilter(body: String, marked: String = "<caret>filter(Book") = assertRow(
        body,
        marked,
        "Caller.filter/2",
        definitions = "$STOP\n  def filter(q, _), do: q",
    )

    private fun goTo(path: String, marked: String, render: (PsiElement) -> String = ::definitionAt): String {
        myFixture.caret(file(path), marked)

        return destinationsAtCaret(render)
    }

    /** The module, name and arity of the definition clause [element] is in. */
    private fun definitionAt(element: PsiElement): String {
        val clause = generateSequence(element) { it.parent }.filterIsInstance<Call>()
            .firstOrNull { CallDefinitionClause.`is`(it) } ?: return "no definition at `${element.text.lines().first()}`"
        val nameArity = CallDefinitionClause.writtenNameArityInterval(clause, ResolveState.initial())!!
        val module = (CallDefinitionClause.enclosingModularMacroCall(clause) as CanonicallyNamed).canonicalName()

        return "$module.${nameArity.name}/${nameArity.arityInterval.maximum}"
    }

    /** The definitions completion offers as [name] at [marked] in the caller. */
    private fun offered(marked: String, name: String): List<String> {
        myFixture.caret(file(CALLER), marked)

        return myFixture.shownLookup().items
            .filter { it.lookupString == name }
            .map(::definitionOf)
            .sorted()
    }

    private fun definitionOf(item: LookupElement): String =
        read { item.psiElement?.let(::definitionAt) ?: "no definition" }

    /** That accepting the item [name] of the open lookup leaves [written] in the file. */
    private fun assertInserted(name: String, written: String) {
        myFixture.chooseItem(null, name)

        assertTrue(myFixture.editor.document.text, written in myFixture.editor.document.text)
    }

    private fun assertNoneOfEctos(body: String, marked: String, definitions: String = "") {
        demo() ?: return
        callerModule(body, definitions = definitions)
        myFixture.caret(file(CALLER), marked)
        myFixture.shownLookupStrings()
        val offered = (myFixture.lookup as? LookupImpl)?.items.orEmpty().map(::definitionOf)

        assertEquals(
            emptyList<String>(),
            offered.filter { it.startsWith("Ecto.Query.API.") || it.startsWith("Ecto.Query.WindowAPI.") },
        )
    }

    private companion object {
        const val IMPORTS = "  import Ecto.Query\n  import Shelf.Macros, only: [lower: 1, coalesce: 3]"
        const val STOP = "  def stop, do: %NoSuchStruct{a: 1}"
        const val PIPED = """Book |> where([b], like(b.title, "a%")) |> select([b], count(b.id))"""
        const val SELECTED = """from(b in Book, select: {field(b, ^x), selected_as(coalesce(b.title, ""), :t)})"""
        const val OVER = "from(b in Book, select: {over(avg(b.pages), :w), over(count(b.id))}, windows: [w: [order_by: b.id]])"
        const val FILTERED = "from(b in Book, select: avg(b.pages) |> filter(b.pages > 1) |> over(:w))"
        const val NESTED = "from(b in Book, select: count(b.id) |> over(order_by: max(b.pages)))"
        const val DYNAMIC = """from(b in Book, where: ^dynamic([b], like(b.title, "a%")))"""
        const val JOINED = """from(b in Book, join: a in assoc(b, :author), on: like(a.title, "a%"))"""
        val COUNTS = listOf("Ecto.Query.API.count/0", "Ecto.Query.API.count/1", "Ecto.Query.API.count/2")
    }
}

/** The macros of `Ecto.Query` that stand for Ecto's own, and its private `field/2`. */
internal val ECTO_QUERY_STUB = """
    defmodule Ecto.Query do
      defmacro from(expr, kw \\ []) do
        _ = {expr, kw}
        nil
      end

      defmacro where(query, binding \\ [], expr) do
        _ = {query, binding, expr}
        nil
      end

      defp field(map, name), do: {map, name}
    end
""".trimIndent() + "\n"

internal val ECTO_API_STUB = """
    defmodule Ecto.Query.API do
      def as(binding), do: binding
      def field(map, field), do: {map, field}
      def fragment(fragments), do: fragments
      def count(value), do: value
    end
""".trimIndent() + "\n"
