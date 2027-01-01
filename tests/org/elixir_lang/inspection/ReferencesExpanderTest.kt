package org.elixir_lang.inspection

import com.intellij.codeInsight.daemon.impl.HighlightInfo
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.util.TextRange
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.ECTO_API_STUB
import org.elixir_lang.expander.ECTO_QUERY_STUB
import org.elixir_lang.expander.ExpanderSourceRows
import org.elixir_lang.expander.ExpanderSourceRows.withBeamLibrary
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.legBeam
import org.elixir_lang.expander.legLevel
import org.elixir_lang.language_level.ElixirLanguageFeature.FUNCTION_ERRORS_CONTINUE
import org.elixir_lang.language_level.ElixirLanguageFeature.UNDEFINED_FUNCTION_HINT_READS_MODULE_EXPORTS
import org.elixir_lang.language_level.ElixirLanguageFeature.UNREQUIRED_MACRO_CALLED_AS_FUNCTION
import org.elixir_lang.language_level.ElixirLanguageFeature.UNREQUIRED_MACRO_NAMED_IN_UNDEFINED_FUNCTION_HINT
import org.elixir_lang.language_level.atLanguageLevel
import org.elixir_lang.mix.sync.MixSyncTestHelpers.awaitMixDepsSyncs
import org.elixir_lang.psi.QualifiableAlias
import java.io.File

/**
 * With Run the expander on, the Elixir references inspection reports a call only where the expander is certain nothing
 * defines what it calls, and then as the compiler does; anywhere the expander can't be sure, it reports nothing.
 */
class ReferencesExpanderTest : LegSdkFixtureTestCase() {
    override fun setUpSdk(sdk: Sdk) {
        enableExpander(myFixture.testRootDisposable)
        myFixture.enableInspections(References::class.java)
        myFixture.addFileToProject("lib/known.ex", "defmodule Known do\n  def f(a), do: a\nend\n")
    }

    fun testAnUndefinedRemoteCallIsReported() =
        assertEquals(
            listOf("Known.missing(1): $UNRESOLVED"),
            reports("defmodule Caller do\n  def run, do: Known.missing(1)\nend"),
        )

    fun testAWrongArityNamesTheAritiesItsNameIsDefinedAt() =
        assertEquals(
            listOf("Known.f(): $INVALID; defined as f/1"),
            reports("defmodule Caller do\n  def run, do: Known.f()\nend"),
        )

    /** The function a quoted call reaches where it is injected, whose arity the list decides. */
    fun testASplicedCallOfAFunctionWhereItIsInjectedIsNotReported() =
        assertEmpty(reports("${inQuote("f(unquote_splicing(args))", "M", "(args)")}\n\ndefmodule C do\n  require M\n  def f(a, b), do: {a, b}\n  def go, do: M.m([1, 2])\nend"))

    /** The compilers add `module_info/0,1` and `__info__/1` to every module, and `behaviour_info/1` to a behaviour. */
    fun testASplicedCallOfWhatTheCompilersAddIsReportedOnlyAtAnArityTheyDoNotAdd() {
        myFixture.addFileToProject("lib/behaving.ex", "defmodule Behaving do\n  @callback f(term) :: term\nend\n")
        val added = listOf("Known.__info__(", "Known.module_info(", "Known.module_info(0, ", "Behaving.behaviour_info(")
        val notAdded = listOf("Known.module_info(0, 1, ", "Known.behaviour_info(")

        assertEquals(
            notAdded.map { "${it}unquote_splicing(args)): $UNRESOLVED" },
            reports(inQuote((added + notAdded).joinToString("\n") { "${it}unquote_splicing(args))" }, "M", "(args)")),
        )
    }

    fun testAnUndefinedLocalCallIsReported() =
        assertEquals(
            listOf("missing(1): $UNRESOLVED"),
            reports("defmodule Caller do\n  def run, do: missing(1)\nend"),
        )

    /** `if` expands its `else` first, and its `do` from the env before the `if`, whatever stops the expander in the `else`. */
    fun testACallThroughAnAliasBesideAStoppedElseIsNotReported() =
        assertEmpty(
            reports(
                "defmodule Example.C do\n  def parse_date(s), do: Calendar.ISO.parse_date(s)\nend\n\n" +
                    "defmodule Caller do\n  def f(x) do\n    if x do\n      alias Example.C, as: W\n      W.parse_date(\"2024-01-01\")\n" +
                    "    else\n      import String\n      ~D[2024-01-01 Example.C]\n    end\n  end\nend",
            ),
        )

    /** Elixir raises at a call in a module's body of a function the module defines below it. */
    fun testACallInAModuleBodyOfAFunctionDefinedBelowItIsReported() =
        assertEquals(
            listOf("snoc([], 1): $UNRESOLVED"),
            reports("defmodule Caller do\n  if true, do: snoc([], 1)\n\n  def snoc(queue, item), do: [item | queue]\nend"),
        )

    /** And at one of a function it defines above it. */
    fun testACallInAModuleBodyOfAFunctionDefinedAboveItIsReported() =
        assertEquals(
            listOf("snoc([], 1): $UNRESOLVED"),
            reports("defmodule Caller do\n  def snoc(queue, item), do: [item | queue]\n\n  @value snoc([], 1)\nend"),
        )

    /** And at one that a pipe hands its first argument. */
    fun testAPipedCallInAModuleBodyOfAFunctionDefinedInItIsReported() =
        assertEquals(
            listOf("snoc(1): $UNRESOLVED"),
            reports("defmodule Caller do\n  @value [] |> snoc(1)\n\n  def snoc(queue, item), do: [item | queue]\nend"),
        )

    /** And at one a macro's output makes in the body of the module that uses it. */
    fun testACallAQuoteRunsInAModuleBodyOfAFunctionDefinedInItIsReported() =
        assertEquals(
            listOf("snoc([], 1): $UNRESOLVED"),
            reports(
                "defmodule Gen do\n  defmacro __using__(_) do\n    quote do\n      if true, do: snoc([], 1)\n    end\n  end\nend\n\n" +
                    "defmodule Caller do\n  def snoc(queue, item), do: [item | queue]\n\n  use Gen\nend"
            ),
        )

    /** Elixir expands the whole body before it runs any of it, so it raises at the call before `defoverridable` can. */
    fun testACallInAModuleBodyPastARaisingStatementIsReported() =
        assertEquals(
            listOf("snoc([], 1): $UNRESOLVED"),
            reports("defmodule Caller do\n  defoverridable nope: 0\n  if true, do: snoc([], 1)\n\n  def snoc(queue, item), do: [item | queue]\nend"),
        )

    /** A macro that raises ends the expansion there, before Elixir gets to the call. */
    fun testACallInAModuleBodyPastAMacroThatRaisesIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reports(
                "defmodule Boom do\n  defmacro boom, do: raise(\"boom\")\nend\n\n" +
                    "defmodule Caller do\n  require Boom\n  Boom.boom()\n  if true, do: snoc([], 1)\n\n  def snoc(queue, item), do: [item | queue]\nend"
            ),
        )

    /**
     * Before 1.15 a bodiless head raises while the module's definitions are stored, which ends it where the expander
     * can't say what it defines, before Elixir checks its local calls.
     */
    fun testAnUndefinedLocalCallBesideABodilessHeadIsReportedFromElixir115() =
        assertEquals(
            if (FUNCTION_ERRORS_CONTINUE.isSufficient(legLevel())) listOf("missing(1): $UNRESOLVED") else emptyList(),
            reports("defmodule Caller do\n  def head(x)\n  def run, do: missing(1)\nend"),
        )

    /** A raise in the module body ends it before its definitions are stored. */
    fun testAnUndefinedLocalCallInAModuleWhoseBodyRaisesIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reports("defmodule Caller do\n  def run, do: missing(1)\n  defoverridable nope: 0\nend"),
        )

    /** A call of a function its own module defines is not reported where the module's body raised after defining it. */
    fun testACallOfASiblingInAModuleWhoseBodyRaisesIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reports("defmodule Caller do\n  def f(a), do: a\n  def run, do: f(1)\n  def qualified, do: Caller.f(1)\n  defoverridable nope: 0\nend"),
        )

    /** A half-typed name, an undefined variable, leaves a call of a function its module defines unreported. */
    fun testACallOfASiblingInAModuleWithAnUndefinedVariableIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reports("defmodule Caller do\n  def f(a), do: a\n  def run, do: f(1)\n  def qualified, do: Caller.f(1)\n  def go, do: su\nend")
                .filterNot { it.startsWith("su:") },
        )

    /** A module with a half-typed name, an undefined variable, may compile once it is typed, so a call from another file is not reported. */
    fun testACallIntoAModuleWithAnUndefinedVariableFromAnotherFileIsNotReported() =
        assertEquals(emptyList<String>(), reportsInto("def go, do: su"))

    /** A module whose body raised after defining a function may compile once fixed, so a call of it from another file is not reported. */
    fun testACallIntoAModuleWhoseBodyRaisesFromAnotherFileIsNotReported() =
        assertEquals(emptyList<String>(), reportsInto("defoverridable nope: 0"))

    /** A module whose body raised expanding it held nothing, but may compile once fixed, so a call of it from another file is not reported. */
    fun testACallIntoAModuleThatRaisedExpandingItsBodyFromAnotherFileIsNotReported() =
        assertEquals(emptyList<String>(), reportsInto("undefined()"))

    /** The reports on `Sums.sum(1, 2)` in `Caller`, where `lib/sums.ex` defines `Sums.sum/2` with [after] after it. */
    private fun reportsInto(after: String): List<String> {
        myFixture.addFileToProject("lib/sums.ex", "defmodule Sums do\n  def sum(a, b), do: a + b\n  $after\nend\n")

        return reports("defmodule Caller do\n  def run, do: Sums.sum(1, 2)\nend")
    }

    /** `Ecto.Query`, not its `API`, decides how many arguments `fragment` takes. */
    fun testAFragmentInAQueryIsNotReported() =
        assertEquals(
            emptyList<String>(),
            queryReports("from(b in Book, where: fragment(\"lower(?)\", b.title))", "fragment("),
        )

    fun testAnOverOfOneArgumentInAQueryIsNotReported() =
        assertEquals(emptyList<String>(), queryReports("from(b in Book, select: over(count(b.id)))", "over("))

    fun testABareNamePipedIntoInAQueryIsNotReported() =
        assertEquals(emptyList<String>(), queryReports("from(b in Book, select: b.id |> count)", "count"))

    /** An `import` that brings in only `fragment/2` leaves the count of a `fragment/3` to `Ecto.Query`. */
    fun testAFragmentAnImportLeavesOutIsNotReported() {
        myFixture.addFileToProject(
            "lib/sql.ex",
            "defmodule Sql do\n  def fragment(a, b \\\\ nil, c \\\\ nil), do: {a, b, c}\nend\n",
        )

        assertEquals(
            emptyList<String>(),
            queryReports(
                "from(b in Book, where: fragment(\"a\", b.title, b.id))",
                "fragment(",
                imports = "import Ecto.Query\n  import Sql, only: [fragment: 2]",
            ),
        )
    }

    /** The head of a `defdelegate` of `fragment/1` takes no `fragment` of three, so its count is still `Ecto.Query`'s. */
    fun testAFragmentTheModulesOwnDelegationLeavesToEctoIsNotReported() =
        assertEquals(emptyList<String>(), delegatedFragmentReports("fragment(a)"))

    /** A delegation that takes the call's arguments is what Elixir calls, so `Ecto.Query`'s count stays wrong. */
    fun testAFragmentADelegationTakesLeavesEctosCountWrong() {
        delegatedFragmentReports("fragment(a, b, c)")

        val ectos = ExpanderSourceRows.candidates(myFixture.file, FRAGMENT_OF_THREE).lines()
            .filter { it.startsWith("Ecto.Query.API.fragment/1 ") }
        assertTrue("$ectos", ectos.isNotEmpty() && ectos.all { "WRONG_ARITY" in it })
    }

    /** The reports on a `fragment` of three arguments in a query, in a module that writes `defdelegate` [head]. */
    private fun delegatedFragmentReports(head: String): List<String> {
        myFixture.addFileToProject(
            "lib/other.ex",
            "defmodule Other do\n  def fragment(a, b \\\\ nil, c \\\\ nil), do: {a, b, c}\nend\n",
        )

        return queryReports(
            "from(b in Book, where: $FRAGMENT_OF_THREE)",
            "fragment(",
            imports = "import Ecto.Query\n  defdelegate $head, to: Other",
        )
    }

    /** The reports on the calls starting [call] in [query], with stubs for Ecto's modules. */
    private fun queryReports(query: String, call: String, imports: String = "import Ecto.Query"): List<String> {
        myFixture.addFileToProject("lib/ecto/query.ex", ECTO_QUERY_STUB)
        myFixture.addFileToProject("lib/ecto/query/api.ex", ECTO_API_STUB)
        myFixture.addFileToProject(
            "lib/ecto/query/window_api.ex",
            "defmodule Ecto.Query.WindowAPI do\n  def over(window_function, window_name), do: {window_function, window_name}\nend\n",
        )

        return reports("defmodule Caller do\n  $imports\n  def run, do: $query\nend")
            .filter { it.startsWith(call) }
    }

    /** `import Foo, only: [Foo, g: 1]` raises, as `only:` takes a keyword list, so the expansion stops there. */
    fun testACallPastAStopIsNotReported() {
        myFixture.addFileToProject("lib/foo.ex", "defmodule Foo do\n  def g(x), do: x\nend\n")

        assertEquals(
            emptyList<String>(),
            reports("defmodule Stopped do\n  import Foo, only: [Foo, g: 1]\n\n  def run, do: nowhere(1)\nend"),
        )
    }

    /** req 0.5.17 `lib/req/finch.ex:228`, a call of a function defined in each branch of an `if` at `:283-287`. */
    fun testACallOfAFunctionDefinedInBranchesTheExpanderCannotChooseIsNotReported() {
        myFixture.addFileToProject("mix.exs", REQ_MIX_PROJECT)

        assertEquals(
            emptyList<String>(),
            reports(
                "defmodule Req.Finch do\n  defp finch_stream_into_self(headers) do\n    headers = handle_finch_headers(headers)\n    headers\n  end\n\n" +
                    "  if Req.MixProject.legacy_headers_as_lists?() do\n    defp handle_finch_headers(headers), do: headers\n  else\n" +
                    "    defp handle_finch_headers(headers), do: finch_fields_to_map(headers)\n  end\n\n" +
                    "  defp finch_fields_to_map(fields), do: Map.new(fields)\nend"
            ),
        )
    }

    fun testAFunctionAnUnquotedNameDefinesIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reports("defmodule Unquoted do\n  for n <- [:a, :b], do: def unquote(n)(), do: 1\n\n  def run, do: a()\nend"),
        )

    /** `lib/` is compiled as `:dev`, but a module may define a function only under the env `test/` runs in. */
    fun testAFunctionDefinedUnderAnotherMixEnvIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reportsFromTest("defmodule InLib do\n  if Mix.env() == :test, do: def(test_only, do: 1)\nend\n", "InLib.test_only()"),
        )

    /** A module body reads what the code before its `defmodule` bound, which may hold an env the expander assumed. */
    fun testAFunctionDefinedUnderAnEnvReadBeforeItsModuleIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reportsFromTest(
                "env = Mix.env()\n\ndefmodule InLib do\n  if env == :test, do: def(test_only, do: 1)\nend\n",
                "InLib.test_only()",
            ),
        )

    /** A nested module's body reads what its outer module's body bound before it. */
    fun testAFunctionDefinedUnderAnEnvItsOuterModuleReadIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reportsFromTest(
                "defmodule Outer do\n  env = Mix.env()\n\n  defmodule InLib do\n    if env == :test, do: def(test_only, do: 1)\n  end\nend\n",
                "Outer.InLib.test_only()",
            ),
        )

    /** Which of two `defmodule`s runs may turn on the env. */
    fun testAFunctionOnlyTheOtherEnvsModuleDefinesIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reportsFromTest(
                "if Mix.env() == :test do\n  defmodule InLib do\n    def test_only, do: 1\n  end\nelse\n  defmodule InLib do\n  end\nend\n",
                "InLib.test_only()",
            ),
        )

    /** A module body may call a module defined before it, whose definitions turned on the env. */
    fun testAFunctionDefinedOnWhatAnEarlierModuleDefinesUnderAnEnvIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reportsFromTest(
                "defmodule Env do\n  if Mix.env() == :test, do: def(test?, do: true), else: def(test?, do: false)\nend\n\n" +
                    "defmodule InLib do\n  if Env.test?(), do: def(test_only, do: 1)\nend\n",
                "InLib.test_only()",
            ),
        )

    /** `lib/` is compiled as `:dev`, but a file may define a module only under the env `test/` runs in. */
    fun testAModuleDefinedUnderAnotherMixEnvIsNotReported() =
        assertEquals(emptyList<String>(), reportsFromTest(TEST_ONLY, "TestOnly.f()"))

    /** The file's expansion assumed the env, so what it leaves undefined isn't known from `lib/` either. */
    fun testAModuleDefinedUnderAnAssumedMixEnvIsNotReportedFromLib() {
        myFixture.addFileToProject("lib/in_lib.ex", TEST_ONLY)

        assertEquals(emptyList<String>(), reports("defmodule Caller do\n  def run, do: TestOnly.f()\nend"))
    }

    /** A file that assumed nothing defines the same in every env, so a module it leaves undefined is missing from `test/`. */
    fun testAModuleAFileThatAssumedNothingLeavesUndefinedIsReportedFromTest() =
        assertEquals(
            listOf("InLib.NeverDefined.f(): $UNRESOLVED"),
            reportsFromTest("defmodule InLib do\nend\n", "InLib.NeverDefined.f()"),
        )

    fun testWhatTheCompilersAddIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reports("defmodule Caller do\n  def all, do: Known.module_info()\n  def functions, do: Known.__info__(:functions)\nend"),
        )

    /** A call a `quote` returns runs in the module the code is injected into, which may define it. */
    fun testAQuotedCallIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reports(
                """
                defmodule Using do
                  defmacro __using__(_) do
                    quote do
                      def k(x), do: x
                      def f(y), do: k(y)
                      def g(y), do: __MODULE__.k(y)
                    end
                  end
                end
                """
            ),
        )

    /** A `@spec` names its function before its `::` is typed too. */
    fun testAnUnfinishedSpecOfAnUndefinedFunctionIsReported() =
        assertEquals(
            listOf("f(integer): $UNRESOLVED"),
            reports("defmodule Caller do\n  @spec f(integer)\n  def g(a), do: a\nend"),
        )

    fun testAnUnfinishedSpecAtAnArityNothingDefinesNamesTheAritiesItsNameIsDefinedAt() =
        assertEquals(
            listOf("f(integer): $INVALID; defined as f/2"),
            reports("defmodule Caller do\n  @spec f(integer)\n  def f(a, b), do: a + b\nend"),
        )

    fun testAnUnfinishedSpecOfADefinedFunctionIsNotReported() =
        assertEquals(emptyList<String>(), reports("defmodule Caller do\n  @spec f(integer)\n  def f(a), do: a\nend"))

    /** A `@spec` a `quote` returns specifies a function of the module the code is injected into, or one it defines. */
    fun testAQuotedSpecificationIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reports(
                """
                defmodule Using do
                  defmacro __using__(_) do
                    quote do
                      @spec k(term) :: term
                      def k(x), do: x
                    end
                  end

                  defmacro generate do
                    quote do
                      defmodule Generated do
                        @spec f(integer) :: integer
                        def f(x), do: x
                      end
                    end
                  end
                end
                """
            ),
        )

    /** A private function is no function a remote call reaches, so the compiler names the public ones near it instead. */
    fun testAPrivateFunctionCalledRemotelyNamesTheNearPublicOnes() {
        myFixture.addFileToProject("lib/p.ex", "defmodule P do\n  def prim(a), do: a\n  defp priv(a, b), do: {a, b}\nend\n")

        assertEquals(
            listOf("P.priv(1, 2): ${PrivateRemoteCalls.message("priv/2", PrivateRemoteCalls.NEAR_PRIV)}"),
            reports("defmodule Caller do\n  def run, do: P.priv(1, 2)\nend"),
        )
    }

    fun testARemoteCallToAPrivateFunctionSaysItIsPrivate() {
        myFixture.addFileToProject("lib/private.ex", PrivateRemoteCalls.P)

        assertEquals(
            listOf("P.alone_zz(1, 2, 3): ${PrivateRemoteCalls.message("alone_zz/3")}"),
            reports(PrivateRemoteCalls.caller("P.alone_zz(1, 2, 3)")),
        )
    }

    fun testAPrivateArityIsNamedAfterThePublicOnes() {
        myFixture.addFileToProject("lib/private.ex", PrivateRemoteCalls.P)

        assertEquals(
            listOf("P.mixed(1, 2, 3): ${PrivateRemoteCalls.message("mixed/3", "; defined as mixed/1.")}"),
            reports(PrivateRemoteCalls.caller("P.mixed(1, 2, 3)")),
        )
    }

    fun testEachPrivateKindSaysItIsPrivate() {
        myFixture.addFileToProject("lib/private.ex", PrivateRemoteCalls.P)

        assertEquals(
            listOf(
                "P.mac(1): ${PrivateRemoteCalls.message("mac/1")}",
                "P.grd(1): ${PrivateRemoteCalls.message("grd/1")}",
            ),
            listOf("P.mac(1)", "P.grd(1)").flatMap { reports(PrivateRemoteCalls.caller(it)) },
        )
    }

    fun testAPrivateHeadWithDefaultsIsNamedAtTheArityCalled() {
        myFixture.addFileToProject("lib/private.ex", PrivateRemoteCalls.P)

        assertEquals(
            listOf(
                "P.dflt(1): ${PrivateRemoteCalls.message("dflt/1")}",
                "P.dflt(1, 2): ${PrivateRemoteCalls.message("dflt/2")}",
            ),
            listOf("P.dflt(1)", "P.dflt(1, 2)").flatMap { reports(PrivateRemoteCalls.caller(it)) },
        )
    }

    fun testAPrivateFunctionCalledWithNoArgumentsSaysItIsPrivate() {
        myFixture.addFileToProject("lib/private.ex", PrivateRemoteCalls.P)

        assertEquals(
            listOf(
                "P.zero(): ${PrivateRemoteCalls.message("zero/0")}",
                "P.zero: ${PrivateRemoteCalls.message("zero/0")}",
            ),
            listOf("P.zero()", "P.zero").flatMap { reports(PrivateRemoteCalls.caller(it)) },
        )
    }

    fun testAPrivateFunctionAUseInjectsSaysItIsPrivate() {
        myFixture.addFileToProject("lib/private.ex", PrivateRemoteCalls.USED)

        assertEquals(
            listOf("U.injected(1): ${PrivateRemoteCalls.message("injected/1")}"),
            reports(PrivateRemoteCalls.caller("U.injected(1)")),
        )
    }

    /** The walk takes the callback as the call's candidate, so only the expander tells. */
    fun testAPrivateFunctionBesideACallbackSaysItIsPrivate() {
        myFixture.addFileToProject("lib/private.ex", PrivateRemoteCalls.CALLBACK)

        assertEquals(
            listOf("CB.priv(1, 2): ${PrivateRemoteCalls.message("priv/2")}"),
            reports(PrivateRemoteCalls.caller("CB.priv(1, 2)")),
        )
    }

    fun testEachFormOfARemoteUseSaysItIsPrivate() {
        myFixture.addFileToProject("lib/private.ex", PrivateRemoteCalls.P)

        assertEquals(
            listOf(
                "P.priv(2): ${PrivateRemoteCalls.message("priv/2", PrivateRemoteCalls.NEAR_PRIV)}",
                "P.priv 1, 2: ${PrivateRemoteCalls.message("priv/2", PrivateRemoteCalls.NEAR_PRIV)}",
                "&P.priv/2: ${PrivateRemoteCalls.message("priv/2", PrivateRemoteCalls.NEAR_PRIV)}",
                "P.priv(&1, &2): ${PrivateRemoteCalls.message("priv/2", PrivateRemoteCalls.NEAR_PRIV)}",
            ),
            listOf("1 |> P.priv(2)", "P.priv 1, 2", "&P.priv/2", "&P.priv(&1, &2)").flatMap { reports(PrivateRemoteCalls.caller(it)) },
        )
    }

    fun testAQualifiedCallInItsOwnModuleSaysItIsPrivate() =
        assertEquals(
            listOf(
                "P.priv(x, 1): ${PrivateRemoteCalls.message("priv/2", PrivateRemoteCalls.NEAR_PRIV)}",
                "__MODULE__.priv x, 1: ${PrivateRemoteCalls.message("priv/2", PrivateRemoteCalls.NEAR_PRIV)}",
                "&__MODULE__.priv/2: ${PrivateRemoteCalls.message("priv/2", PrivateRemoteCalls.NEAR_PRIV)}",
            ),
            reports(PrivateRemoteCalls.OWN_CALLS),
        )

    fun testAnUnrequiredRemoteMacroCallNamesTheRequireItNeeds() =
        assertNamesTheRequire("Mod.mac(1)", "defmodule Caller do\n  def run, do: Mod.mac(1)\nend")

    /** In the module body Elixir raises where in a function it warns, with the same hint. */
    fun testAnUnrequiredRemoteMacroCallInTheModuleBodyNamesTheRequireItNeeds() =
        assertNamesTheRequire("Mod.mac(1)", "defmodule Caller do\n  Mod.mac(1)\nend")

    /** Before 1.13 Elixir reads an unrequired module's macros only where it is loaded, so the capture is a miss. */
    fun testAnUnrequiredCaptureOfARemoteMacroNamesTheRequireItNeedsFromElixir113() =
        assertNamesTheRequire("&Mod.mac/1", "defmodule Caller do\n  def run, do: &Mod.mac/1\nend", ::reportedFromElixir113)

    /** A capture of `&1` to `&N` in order is the capture at that arity, so before 1.13 it too is a miss. */
    fun testAnUnrequiredSequentialCaptureOfARemoteMacroNamesTheRequireItNeedsFromElixir113() =
        assertNamesTheRequire("Mod.mac(&1)", "defmodule Caller do\n  def run, do: &Mod.mac(&1)\nend", ::reportedFromElixir113)

    /** A capture requires even the module it is in, which isn't loaded while it compiles, so before 1.13 too. */
    fun testACaptureOfTheModulesOwnMacroNamesTheRequireItNeeds() =
        assertEquals(
            listOf("&__MODULE__.mac/1: $INVALID${requireHint("Caller")}"),
            reports("defmodule Caller do\n  defmacro mac(x), do: x\n  def run, do: &__MODULE__.mac/1\nend"),
        )

    /**
     * A capture whose arguments aren't `&1` to `&N` in order is an `fn` whose body calls the macro, and a call needs no
     * `require` of its own module.
     */
    fun testANonSequentialCaptureOfTheModulesOwnMacroIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reports("defmodule Caller do\n  defmacro mac(x, y), do: {x, y}\n  def run, do: &Caller.mac(&2, &1)\nend"),
        )

    fun testARequiredRemoteMacroCallIsNotReported() =
        assertEquals(emptyList<String>(), reportsWithMod("defmodule Caller do\n  require Mod\n  def run, do: Mod.mac(1)\nend"))

    /** Elixir decides the `require` of code a `quote` returns where the `quote` is injected. */
    fun testARemoteMacroCallAQuoteReturnsIsNotReported() =
        assertEquals(emptyList<String>(), reportsWithMod(inQuote("Mod.mac(1)")))

    /** Elixir dispatches a remote call in the env its receiver leaves, so a `require` in the receiver counts. */
    fun testARemoteMacroCallWhoseReceiverRequiresItsModuleIsNotReported() =
        assertEquals(emptyList<String>(), reportsWithMod("defmodule Caller do\n  def run, do: (require Mod).mac(1)\nend"))

    /** A receiver that is a macro call leaves the env its expansion leaves, so a `require` the macro returns counts. */
    fun testARemoteMacroCallWhoseReceiverIsAMacroReturningTheRequireIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reportsWithMod(
                "defmodule Provider do\n  defmacro receiver, do: quote(do: require Mod)\nend\n\n" +
                    "defmodule Caller do\n  require Provider\n  def run, do: (Provider.receiver()).mac(1)\nend"
            ),
        )

    /** What a `quote` unquotes runs where the `quote` is written, so it needs its `require` there. */
    fun testAnUnrequiredRemoteMacroCallAQuoteUnquotesNamesTheRequireItNeeds() =
        assertNamesTheRequire("Mod.mac(1)", "defmodule Caller do\n  def run, do: quote(do: unquote(Mod.mac(1)))\nend")

    /** [source], with [MOD] in the project, reports [call] with the hint to `require Mod`, as [expected] has it. */
    private fun assertNamesTheRequire(call: String, source: String, expected: (String) -> List<String> = { listOf(it) }) =
        assertEquals(expected("$call: $INVALID${requireHint("Mod")}"), reportsWithMod(source))

    /** [source]'s reports with [MOD] in the project. */
    private fun reportsWithMod(source: String): List<String> {
        myFixture.addFileToProject("lib/mod.ex", MOD)

        return reports(source)
    }

    /** `__MODULE__` in a `quote` is the module the code is injected into, so nothing near in the macro's is named. */
    fun testACallOnTheModuleAQuoteIsInjectedIntoNamesNothingOfTheMacrosModule() =
        assertNamesNothingOfTheMacrosModule("__MODULE__.fooo()", "def run, do: Caller.m()")

    /** `__MODULE__` in a module a `quote` writes is that module, so nothing near in the macro's is named. */
    fun testACallOnAModuleAQuoteWritesNamesNothingOfTheMacrosModule() =
        assertNamesNothingOfTheMacrosModule("defmodule Elixir.Generated do\n  def run, do: __MODULE__.fooo()\nend", "Caller.m()")

    /** Elixir warns where [injection] injects [body], "... is undefined or private", and names nothing near. */
    private fun assertNamesNothingOfTheMacrosModule(body: String, injection: String) {
        myFixture.addFileToProject("lib/user.ex", "defmodule User do\n  require Caller\n  $injection\nend\n")

        assertEquals(
            listOf("__MODULE__.fooo(): $UNRESOLVED"),
            reports(inQuote(body).replace("defmodule Caller do\n", "defmodule Caller do\n  def foo, do: 1\n\n")),
        )
    }

    /** A `@callback` is no function, so the compiler names the functions near it instead. */
    fun testANameOnlyACallbackDeclaresNamesTheNearFunctions() {
        myFixture.addFileToProject("lib/b.ex", "defmodule B do\n  @callback cb(term) :: term\n  def cbx(a), do: a\nend\n")

        assertEquals(
            listOf("B.cb(1): $UNRESOLVED. Did you mean: cbx/1?"),
            reports("defmodule Caller do\n  def run, do: B.cb(1)\nend"),
        )
    }

    fun testADeprecatedFunctionIsNotNamed() {
        myFixture.addFileToProject(
            "lib/mr.ex",
            "defmodule Mr do\n  @deprecated \"use new2\"\n  def new(), do: 1\n  def new2(), do: 2\nend\n",
        )

        assertEquals(
            listOf("Mr.neww(): $UNRESOLVED. Did you mean: new2/0?"),
            reports("defmodule Caller do\n  def run, do: Mr.neww()\nend"),
        )
    }

    fun testEachArityOfANearNameIsNamed() {
        myFixture.addFileToProject(
            "lib/mr2.ex",
            "defmodule Mr2 do\n  def get(m, k), do: {m, k}\n  def get(m, k, d), do: {m, k, d}\nend\n",
        )

        assertEquals(
            listOf("Mr2.gett(1, 2): $UNRESOLVED. Did you mean: get/2, get/3?"),
            reports("defmodule Caller do\n  def run, do: Mr2.gett(1, 2)\nend"),
        )
    }

    /** Elixir's answer is `1`: the module is there once the file's top has run, wherever its name's parent is. */
    fun testACallOfAModuleItsOwnFileCreatesIsNotReported() {
        myFixture.addFileToProject("lib/maker.ex", MAKER)
        val creating = listOf(
            "$CREATE\n\n",
            "defmodule A do\n  $CREATE\nend\n\n",
            "defmodule Gen do\nend\n\n$CREATE\n\n",
            "Maker.defmock(Gen.Thing)\n\n",
        )

        assertEquals(emptyMap<String, List<String>>(), creating.associateWith { everyReport("$it$CALLS_THING") }.filterValues { it.isNotEmpty() })
    }

    fun testACallOfAModuleItsOwnFileCreatesUnderAnotherFilesModuleIsNotReported() {
        myFixture.addFileToProject("lib/gen.ex", "defmodule Gen do\nend\n")

        assertEmpty(everyReport("$CREATE\n\n$CALLS_THING"))
    }

    fun testACallOfAMockItsOwnFileDefinesIsReportedOnlyWhereTheMockSkipsTheCallback() {
        myFixture.addFileToProject("lib/mox.ex", MOX)
        val api = "defmodule Api do\n  @callback x() :: integer\n  @callback z() :: integer\n  @optional_callbacks z: 0\nend\n\n"
        val calls = "defmodule B do\n  def y, do: {Gen.Thing.x(), Gen.Thing.z()}\nend"
        val undefined = listOf("Gen.Thing.z(): $UNRESOLVED")
        val expected = mapOf("" to emptyList(), ", skip_optional_callbacks: true" to undefined, ", skip_optional_callbacks: [z: 0]" to undefined)

        assertEquals(expected, expected.mapValues { (skip, _) -> everyReport("${api}Mox.defmock(Gen.Thing, for: Api$skip)\n\n$calls") })
    }

    /** Also where the file's run assumed a read of the application's environment finds its key. */
    fun testACallOfAModuleNearOneItsOwnFileCreatesIsReported() {
        declareDemo()
        val nothing = "$CREATE\n\n${CALLS_THING.replace("Thing", "Nothing")}"

        assertEquals(
            List(2) { listOf("Gen.Nothing.x(): $UNRESOLVED", "Gen.Nothing: $UNRESOLVED") },
            listOf(nothing, "$ASSUMES\n$nothing").map(::everyReport),
        )
    }

    /** `App.Router`'s callback creates `App.Router.Helpers`, in another file, whether or not the asker's own run assumed something. */
    fun testACallOfAModuleAnotherFilesCallbackCreatesIsNotReported() {
        declareDemo()
        myFixture.addFileToProject("lib/routing.ex", ROUTING)
        myFixture.addFileToProject("lib/router.ex", "defmodule App.Router do\n  use Routing\nend\n")
        val calls = "defmodule B do\n  alias App.Router.Helpers, as: Routes\n  def y, do: Routes.x()\nend"

        assertEquals(List(2) { emptyList<String>() }, listOf(calls, "$ASSUMES\n$calls").map(::everyReport))
    }

    /** The file's own run created the module, so what its callback defined is offered there. */
    fun testANearNameOfAModuleABeforeCompileCallbackCreatesInTheCallersFileIsNamed() =
        assertEquals(
            listOf("Created.FromBeforeCompile.Helpers.helpr(): $UNRESOLVED. Did you mean: helper/0?"),
            reports(
                """
                defmodule Created.Definer do
                  defmacro __using__(_) do
                    quote do
                      @before_compile Created.Definer
                      Module.register_attribute(__MODULE__, :names, accumulate: true)
                    end
                  end

                  defmacro __before_compile__(env) do
                    names = Module.get_attribute(env.module, :names)
                    defs = for name <- names, do: quote(do: def(unquote(name)(), do: unquote(name)))
                    Module.create(Module.concat(env.module, Helpers), quote(do: (unquote_splicing(defs))), line: env.line, file: env.file)
                    :ok
                  end
                end

                defmodule Created.FromBeforeCompile do
                  use Created.Definer
                  @names :helper

                  def run, do: Created.FromBeforeCompile.Helpers.helpr()
                end
                """,
            ),
        )

    fun testWhatTheCompilerAddsToAnElixirModuleIsNotNamed() =
        assertEquals(
            listOf("String.module_inf(): $UNRESOLVED"),
            reports("defmodule Caller do\n  def run, do: String.module_inf()\nend"),
        )

    /** A configured project reaches OTP's `.beam`s through its Elixir SDK's Erlang code paths, which the leg's SDK lacks. */
    fun testAnErlangModulesModuleInfoIsNamed() {
        assertEquals(
            listOf(":lists.module_inf(): $UNRESOLVED. Did you mean: module_info/0, module_info/1?"),
            withBeamLibrary(project, module, myFixture.testRootDisposable, "stdlib", legBeam("lists")!!) {
                reports("defmodule Caller do\n  def run, do: :lists.module_inf()\nend")
            },
        )
    }

    /** Before 1.18 the compiler lists a module's exports by name then arity, macros among the functions. */
    fun testAMacroAndFunctionsOfOneNameAreOrderedAsTheReleaseOrdersThem() {
        myFixture.addFileToProject(
            "lib/m.ex",
            """
            defmodule M do
              def m(_), do: 1
              def m(_, _), do: 2
              def m(_, _, _), do: 3
              defmacro m(_, _, _, _), do: 4
              defmacro m(_, _, _, _, _), do: 5
              defmacro m(_, _, _, _, _, _), do: 6
            end
            """.trimIndent(),
        )

        assertEquals(
            listOf(
                "M.m(): $INVALID; defined as " +
                    if (UNDEFINED_FUNCTION_HINT_READS_MODULE_EXPORTS.isSufficient(legLevel())) {
                        "m/4, m/5, m/6, m/1, m/2"
                    } else {
                        "m/1, m/2, m/3, m/4, m/5"
                    },
            ),
            reports("defmodule Caller do\n  def run, do: M.m()\nend"),
        )
    }

    fun testInfoAndBehaviourInfoAreNamedBefore118() {
        myFixture.addFileToProject("lib/beh.ex", "defmodule Beh do\n  @callback cb(integer) :: term\n  def real(a), do: a\nend\n")
        val before118 = !UNDEFINED_FUNCTION_HINT_READS_MODULE_EXPORTS.isSufficient(legLevel())

        assertEquals(
            listOf(
                "Beh.__infoo__(1): $UNRESOLVED" + if (before118) ". Did you mean: __info__/1?" else "",
                "Beh.behaviour_infoo(1): $UNRESOLVED" + if (before118) ". Did you mean: behaviour_info/1?" else "",
            ),
            reports("defmodule Caller do\n  def info, do: Beh.__infoo__(1)\n  def behaviour, do: Beh.behaviour_infoo(1)\nend"),
        )
    }

    /** Before 1.14 the compiler wrote a name as `Code.Identifier.inspect_as_function/1` did. */
    fun testAnOperatorIsNamedAsTheReleaseWritesIt() {
        myFixture.addFileToProject(
            "lib/q.ex",
            "defmodule Q do\n  def unquote(:\"**\")(a, b), do: {a, b}\n  def unquote(:\"//\")(a, b), do: {a, b}\nend\n",
        )
        val (power, step) =
            when (legLevel().elixir.minor) {
                11 -> "\"**\"" to "\"//\""
                12 -> "\"**\"" to "//"
                13 -> "**" to "//"
                else -> "**" to "\"//\""
            }

        assertEquals(
            listOf(
                "Q.*(1, 2): $UNRESOLVED. Did you mean: $power/2?",
                "Q./(1, 2): $UNRESOLVED. Did you mean: $step/2?",
            ),
            reports("defmodule Caller do\n  def power, do: Q.*(1, 2)\n  def step, do: Q./(1, 2)\nend"),
        )
    }

    /** `alias` is a special form at 1 and 2 arguments, though its declaration writes only its second. */
    fun testASpecialFormIsNamedAtEveryArityItTakes() =
        assertEquals(
            listOf("alias(A, B, C): $INVALID; defined as alias/1, alias/2"),
            reports("defmodule U do\n  def run, do: alias(A, B, C)\nend"),
        )

    // An alias is asked for its whole module name, from the expander's one answer for it.

    fun testAMissingModuleUnderAKnownNamespaceIsReported() =
        assertEquals(
            listOf("Known.Missing: $UNRESOLVED"),
            aliasReports("defmodule Caller do\n  def run, do: Known.Missing.f()\nend"),
        )

    fun testAMissingModuleUnderAnAliasedNamespaceIsReported() =
        assertEquals(
            listOf("Known.Missing: $UNRESOLVED"),
            aliasReports("defmodule Caller do\n  alias Known\n\n  def run, do: Known.Missing.f()\nend"),
        )

    fun testAMissingModuleUnderANamespaceAliasedAsIsReported() =
        assertEquals(
            listOf("K.Missing: $UNRESOLVED"),
            aliasReports("defmodule Caller do\n  alias Known, as: K\n\n  def run, do: K.Missing.f()\nend"),
        )

    /** Pins: the expander reads the whole name from the env, so `Refd` is `NS.Referenced` over the alias before it. */
    fun testAModuleUnderANamespaceAliasedAsOverAnAliasIsNotReported() {
        myFixture.addFileToProject(
            "lib/referenced.ex",
            "defmodule NS.Referenced do\nend\n\ndefmodule NS.Referenced.Sub do\n  def f, do: 1\nend\n"
        )

        assertEmpty(
            aliasReports("defmodule Caller do\n  alias NS.Referenced\n  alias Referenced, as: Refd\n\n  def run, do: Refd.Sub.f()\nend")
        )
    }

    fun testAMissingModuleUnderANamespaceAliasedAsOverAnAliasIsReported() {
        myFixture.addFileToProject("lib/referenced.ex", "defmodule NS.Referenced do\nend\n")

        assertEquals(
            listOf("Refd.Missing: $UNRESOLVED"),
            aliasReports("defmodule Caller do\n  alias NS.Referenced\n  alias Referenced, as: Refd\n\n  def run, do: Refd.Missing.f()\nend")
        )
    }

    /** An alias a `quote` writes is in the env of the code after it in that `quote`, not of the code around the `quote`. */
    fun testAnAliasAQuoteWritesIsReadInTheQuote() {
        myFixture.addRepo()

        assertEmpty(aliasReports(inQuote("alias MyApp.Repo\nRepo")))
    }

    fun testACallOnAnAliasAQuoteWritesIsReadInTheQuote() {
        myFixture.addRepo()

        assertEmpty(reports(inQuote("alias MyApp.Repo\nRepo.insert!(1)")))
    }

    /** No env aliases `Missing`, and no `alias` in the `quote` names it, so it is the module `Missing`, which is absent. */
    fun testACallOnAnAliasNothingAliasesInAQuoteIsReported() {
        assertEquals(
            listOf("Missing.f(): $UNRESOLVED"),
            reports(inQuote("Missing.f()"))
        )
    }

    fun testAnAliasNothingAliasesInAQuoteIsReported() {
        assertEquals(
            listOf("Missing: $UNRESOLVED"),
            aliasReports(inQuote("Missing"))
        )
    }

    /** The `as:` name an `alias` in the `quote` gives is read in each injection, as the name it makes is. */
    fun testAnAliasAQuoteGivesWithAsIsReadInTheQuote() {
        myFixture.addRepo()

        assertEmpty(aliasReports(inQuote("alias MyApp.Repo, as: R\nR")))
    }

    /** A `require` with `as:` gives a name as an `alias` does, so `R` is read in each injection. */
    fun testAnAliasAQuoteGivesWithRequireAsIsReadInTheQuote() {
        myFixture.addRepo()

        assertEmpty(aliasReports(inQuote("require MyApp.Repo, as: R\nR")))
    }

    /**
     * Pins: a `require` without `as:` gives no name. Before 1.16 it removes the alias keyed by its module, which only
     * undoes one the `quote` gave before it, so `Missing` is still the module `Missing`.
     */
    fun testACallOnANameARequireWithoutAsInAQuoteNamesIsReported() {
        assertEquals(listOf("Missing.f(): $UNRESOLVED"), reports(inQuote("require Missing\nMissing.f()")))
    }

    /** Pins: an `import` gives no name, and before 1.16 removes one as a `require` without `as:` does. */
    fun testACallOnANameAnImportInAQuoteNamesIsReported() {
        assertEquals(listOf("Missing.f(): $UNRESOLVED"), reports(inQuote("import Missing\nMissing.f()")))
    }

    /** An `alias` of a module rooted at `Elixir.` with one segment aliases it to itself, which gives no name. */
    fun testACallOnANameAnAliasOfItselfInAQuoteNamesIsReported() {
        assertEquals(listOf("Missing.f(): $UNRESOLVED"), reports(inQuote("alias Elixir.Missing\nMissing.f()")))
    }

    /** `alias Foo.{:"Elixir.Other"}` aliases `Foo.Other` as `Other`, which gives `Missing` no name. */
    fun testACallOnANameAnAtomMemberOfAGroupInAQuoteDoesNotNameIsReported() {
        assertEquals(listOf("Missing.f(): $UNRESOLVED"), reports(inQuote("alias Foo.{:\"Elixir.Other\"}\nMissing.f()")))
    }

    /** An atom member's name is its own, `Other` for `:"Elixir.Other"`, whatever module the group's base is. */
    fun testACallOnANameAnAtomMemberOfAGroupOfAnUnreadableBaseDoesNotNameIsReported() {
        assertEquals(
            listOf("Missing.f(): $UNRESOLVED"),
            reports(inQuote("alias unquote(module).{A, :\"Elixir.Other\"}\nMissing.f()", parameters = "(module)"))
        )
    }

    fun testACallOnANameAnAtomMemberOfAGroupOfAnUnreadableBaseNamesIsNotReported() {
        assertEmpty(reports(inQuote("alias unquote(module).{:\"Elixir.Missing\"}\nMissing.f()", parameters = "(module)")))
    }

    /** `Tools.{:Missing}` joins the atom to the base as `Tools.{:"Elixir.Missing"}` does, so it names `Missing` too. */
    fun testACallOnANameAnAtomMemberWithoutElixirOfAGroupOfAnUnreadableBaseNamesIsNotReported() {
        assertEmpty(reports(inQuote("alias unquote(module).{:Missing}\nMissing.f()", parameters = "(module)")))
    }

    /**
     * A name a nested `quote` quotes is expanded where the outermost `quote` is, and an `alias` that `quote` writes
     * before it names it in each injection.
     */
    fun testACallOnAnAliasTheOuterQuoteWritesIsReadInANestedQuote() {
        myFixture.addRepo()

        assertEmpty(reports(inQuote("alias MyApp.Repo\nquote do\n  Repo.insert!(1)\nend")))
    }

    /** An `import` without `as:` gives no name whatever its module, so one the `quote` can't read gives none either. */
    fun testACallOnANameAnImportOfAnUnreadableModuleInAQuoteNamesIsReported() {
        for (version in listOf("1.15.0", "1.16.0")) {
            assertEquals(
                version,
                listOf("Missing.f(): $UNRESOLVED"),
                atLanguageLevel(project, version) {
                    reports(inQuote("import unquote(module)\nMissing.f()", parameters = "(module)"))
                },
            )
        }
    }

    /** What an `alias` in the `quote` names through an `unquote` can't be read, so any alias after it may be its name. */
    fun testAnAliasAfterAnUnreadableAliasInAQuoteIsNotReported() {
        assertEmpty(aliasReports(inQuote("alias unquote(module)\nRepo", parameters = "(module)")))
    }

    /** An `alias` is read where its scope reaches: not in the next function of the `quote`. */
    fun testAnAliasInAnotherFunctionOfAQuoteIsNotRead() {
        myFixture.addRepo()

        assertEquals(
            listOf("Missing: $UNRESOLVED"),
            aliasReports(inQuote("def first do\n  alias MyApp.Repo, as: Missing\n  :ok\nend\n\ndef second, do: Missing.f()"))
        )
    }

    /** An `alias` is read where its scope reaches: not after the `fn` it is in. */
    fun testAnAliasInAnAnonymousFunctionOfAQuoteIsNotReadAfterIt() {
        myFixture.addRepo()

        assertEquals(
            listOf("Missing: $UNRESOLVED"),
            aliasReports(inQuote("f = fn -> alias MyApp.Repo, as: Missing end\nMissing.f()"))
        )
    }

    /** Pins: an `alias` in the scope around the name is read inside a function of it. */
    fun testAnAliasAnEnclosingScopeGivesIsReadInTheQuote() {
        myFixture.addRepo()

        assertEmpty(aliasReports(inQuote("alias MyApp.Repo, as: R\nf = fn -> R.f() end")))
    }

    /** A `defmodule` in the `quote` gives the name its first segment makes, as an `alias` does: `Child` is `Outer.Child`. */
    fun testAModuleAQuoteDefinesIsReadInTheQuote() {
        assertEmpty(aliasReports(inQuote("defmodule Child do\n  def f, do: 1\nend\nChild")))
    }

    fun testACallOnAModuleAQuoteDefinesIsNotReported() {
        assertEmpty(reports(inQuote("defmodule Child do\n  def f, do: 1\nend\nChild.f()")))
    }

    fun testAModuleAQuoteDefinesDoesNotGiveAnotherNameInTheQuote() {
        assertEquals(
            listOf("Missing: $UNRESOLVED"),
            aliasReports(inQuote("defmodule Child do\nend\nMissing"))
        )
    }

    /** A `defprotocol` in the `quote` gives the name its first segment makes, as a `defmodule` does. */
    fun testAProtocolAQuoteDefinesIsReadInTheQuote() {
        assertEmpty(aliasReports(inQuote("defprotocol Child do\n  def f(x)\nend\nChild")))
    }

    /** A `defimpl` defines a module whose name is computed, so it gives no name: `Missing` is still reported. */
    fun testAnImplementationAQuoteDefinesGivesNoName() {
        myFixture.addFileToProject("lib/proto.ex", "defprotocol Proto do\n  def f(x)\nend\n")

        assertEquals(
            listOf("Missing: $UNRESOLVED"),
            aliasReports(inQuote("defimpl Proto, for: BitString do\n  def f(x), do: x\nend\nMissing"))
        )
    }

    /** `alias Foo.{A, B}` in the `quote` gives `A` and `B`, and only those: `Missing` is still reported. */
    fun testAnAliasOfMembersInAQuoteGivesTheMembersNames() {
        myFixture.addFileToProject("lib/foo.ex", "defmodule Foo.A do\nend\n\ndefmodule Foo.B do\nend\n")

        assertEquals(
            listOf("Missing: $UNRESOLVED"),
            aliasReports(inQuote("alias Foo.{A, B}\nA\nB\nMissing"))
        )
    }

    /** A qualified member gives its last segment: `alias Foo.{A.C}` gives `C`. */
    fun testAnAliasOfAQualifiedMemberInAQuoteGivesItsLastSegment() {
        myFixture.addFileToProject("lib/foo.ex", "defmodule Foo.A.C do\nend\n")

        assertEquals(
            listOf("Missing: $UNRESOLVED"),
            aliasReports(inQuote("alias Foo.{A.C}\nC\nMissing"))
        )
    }

    /** An `Elixir.`-rooted name is the module it says, whatever an `alias` that can't be read gave a name. */
    fun testAnElixirRootedAliasAfterAnUnreadableAliasInAQuoteIsReported() {
        assertEquals(
            listOf("Elixir.Missing: $UNRESOLVED"),
            aliasReports(inQuote("alias unquote(module)\nElixir.Missing.f()", parameters = "(module)"))
        )
    }

    /** Each member of `alias Foo.{Foo, Bar}` is `Foo` and then the member: the base is read before the first member's alias. */
    fun testAMemberAfterAMemberThatAliasesTheBaseIsNotReported() {
        myFixture.addFileToProject(
            "lib/foo.ex",
            "defmodule Foo.Foo do\nend\n\ndefmodule Foo.Bar do\nend\n"
        )

        assertEmpty(aliasReports("defmodule Caller do\n  alias Foo.{Foo, Bar}\nend"))
    }

    /** Pins: the module a directive names is read in the env the directive is entered in, before its `as:` name. */
    fun testTheModuleAnAliasAsNamesIsReadBeforeTheName() {
        myFixture.addFileToProject("lib/foo_bar.ex", "defmodule Foo.Bar do\nend\n")

        assertEmpty(aliasReports("defmodule Caller do\n  alias Foo.Bar, as: Foo\nend"))
    }

    /** Pins: a `require` names its module in the env it is entered in, as an `alias` does. */
    fun testTheModuleARequireAsNamesIsReadBeforeTheName() {
        myFixture.addFileToProject("lib/foo_bar.ex", "defmodule Foo.Bar do\nend\n")

        assertEmpty(aliasReports("defmodule Caller do\n  require Foo.Bar, as: Foo\nend"))
    }

    /** Elixir needs no module `Foo` for `Foo.Bar.f()` to run. */
    fun testAModuleUnderNoNamespaceModuleIsNotReported() {
        myFixture.addFileToProject("lib/foo_bar.ex", "defmodule Foo.Bar do\n  def f, do: 1\nend\n")

        assertEmpty(aliasReports("defmodule Caller do\n  def run, do: Foo.Bar.f()\nend"))
    }

    fun testTheTargetOfAnAsAliasIsReportedAndItsNameIsNot() =
        assertEquals(
            listOf("Known.Gone: $UNRESOLVED"),
            aliasReports("defmodule Caller do\n  alias Known.Gone, as: G\nend"),
        )

    fun testAMissingModuleAliasIsReported() =
        assertEquals(listOf("Missing: $UNRESOLVED"), aliasReports("defmodule Caller do\n  alias Missing\nend"))

    fun testAMissingModuleStructIsReported() =
        assertEquals(listOf("Missing: $UNRESOLVED"), aliasReports("defmodule Caller do\n  def run, do: %Missing{}\nend"))

    /** What the type is is the expander's to say: it is recorded here as it stands, and never as held. */
    fun testAMissingModuleInATypeIsReported() =
        assertEquals(listOf("Missing: $UNRESOLVED"), aliasReports("defmodule Caller do\n  @type t :: Missing.t()\nend"))

    fun testTheBaseOfAMultiAliasOfAHeldModuleIsNotReported() {
        myFixture.addFileToProject("lib/nowhere_a.ex", "defmodule Nowhere.A do\nend\n")

        assertEmpty(aliasReports("defmodule Caller do\n  alias Nowhere.{A}\nend"))
    }

    /** `Foo.BitString` and `Foo.Elixir` are what the members name, and `Foo` has neither. */
    fun testMembersOfAMultiAliasNamedBitStringAndElixirAreReportedWhenTheirModulesAreMissing() {
        myFixture.addFileToProject("lib/foo.ex", "defmodule Foo do\nend\n")

        assertEquals(
            listOf("BitString: $UNRESOLVED", "Elixir: $UNRESOLVED"),
            aliasReports("defmodule Caller do\n  alias Foo.{BitString, Elixir}\nend"),
        )
    }

    fun testMembersOfAMultiAliasNamedBitStringAndElixirAreNotReportedWhenTheirModulesAreHeld() {
        myFixture.addFileToProject("lib/foo_bit_string.ex", "defmodule Foo.BitString do\nend\n\ndefmodule Foo.Elixir do\nend\n")

        assertEmpty(aliasReports("defmodule Caller do\n  alias Foo.{BitString, Elixir}\nend"))
    }

    /** `Foo` is `My.Foo` there, so the member names `My.Foo.Missing`, not `Foo.Missing`. */
    fun testAMemberOfAMultiAliasIsNamedUnderTheModuleItsQualifierAliases() {
        myFixture.addFileToProject("lib/my_foo.ex", "defmodule My.Foo do\nend\n")

        assertEquals(
            listOf("Missing: $UNRESOLVED"),
            aliasReports("defmodule Caller do\n  alias My.Foo\n  alias Foo.{Missing}\nend"),
        )
    }

    fun testAMemberOfAMultiAliasWhoseModuleIsHeldUnderItsQualifiersAliasIsNotReported() {
        myFixture.addFileToProject("lib/my_foo.ex", "defmodule My.Foo do\nend\n\ndefmodule My.Foo.Held do\nend\n")

        assertEmpty(aliasReports("defmodule Caller do\n  alias My.Foo\n  alias Foo.{Held}\nend"))
    }

    /** A `quote`'s `__MODULE__` is its caller's, so the module `alias __MODULE__.{Sub}` names is not known. */
    fun testAMemberOfAMultiAliasUnderModuleInAQuoteIsNotReported() {
        assertEmpty(aliasReports(inQuote("alias __MODULE__.{Sub}", module = "L")))
    }

    fun testAQualifiedMemberOfAMultiAliasUnderModuleInAQuoteIsNotReported() {
        assertEmpty(
            aliasReports(inQuote("alias __MODULE__.{Sub.Deep}", module = "L"))
        )
    }

    /** `B.Missing` of `alias Foo.{B.Missing}` is `Foo.B.Missing`, which is absent whatever `Foo` and `Foo.B` hold. */
    fun testAQualifiedMemberOfAMultiAliasIsNamedUnderItsQualifier() {
        myFixture.addFileToProject("lib/foo.ex", "defmodule Foo do\nend\n\ndefmodule Foo.B do\nend\n")

        assertEquals(
            listOf("B.Missing: $UNRESOLVED"),
            aliasReports("defmodule Caller do\n  alias Foo.{B.Missing}\nend"),
        )
    }

    fun testAnUndefinedModuleUnderTheCurrentModuleIsReported() =
        assertEquals(
            listOf("__MODULE__.Nope: $UNRESOLVED"),
            aliasReports("defmodule Caller do\n  def run, do: __MODULE__.Nope.f()\nend"),
        )

    /** The quote's code runs in the module it is injected into, so `__MODULE__` there may name a module that defines `Sub`. */
    fun testAModuleUnderTheCurrentModuleInADefmacrosQuoteIsNotReported() =
        assertEmpty(
            aliasReports(inQuote("def run, do: __MODULE__.Sub.helper(1)", module = "L")),
        )

    /** The expander reads what the `use` adds, so an undefined module after it is reported and the one it aliases is not. */
    fun testAnAliasAUseAddsIsNotReportedAndAnUndefinedModuleAfterItIs() {
        myFixture.addConnCase()

        assertEquals(
            listOf("Missing: $UNRESOLVED"),
            aliasReports(
                "defmodule MyApp.RepoTest do\n  use MyApp.ConnCase\n\n  def test do\n    Repo.insert!(%{})\n    Missing.f()\n  end\nend",
            ),
        )
    }

    /** A `use` in a `quote` is not expanded where the macro is, so the alias it adds where the macro is called may name the head. */
    fun testAnAliasAUseInAQuoteMayAddIsNotReported() {
        myFixture.addConnCase()

        assertEmpty(aliasReports(inQuote("use MyApp.ConnCase\nRepo.insert!(%{})")))
    }

    /** A macro of a module a `require` in the `quote` names may add an alias where the macro is called. */
    fun testAnAliasARequiredModulesMacroInAQuoteMayAddIsNotReported() =
        assertEmpty(aliasReports(inQuote("require Known\nKnown.m()\nRepo.insert!(%{})")))

    /** A remote call to a module no `require` names is a function call, which adds no alias. */
    fun testAnAliasAfterACallToAModuleNoRequireNamesInAQuoteIsReported() =
        assertEquals(
            listOf("Missing: $UNRESOLVED"),
            aliasReports(inQuote("Known.f(1)\nMissing.insert!(%{})")),
        )

    /** A call to a local macro after an `import` in the `quote` may be the imported macro, which may add an alias. */
    fun testAnAliasAfterALocalCallFollowingAnImportInAQuoteIsNotReported() =
        assertEmpty(aliasReports(inQuote("import Known\nf(1)\nRepo.insert!(%{})")))

    /** A call to a `Kernel` macro with no `import` in scope adds no alias. */
    fun testAnAliasAfterAKernelMacroInAQuoteIsReported() =
        assertEquals(
            listOf("Missing: $UNRESOLVED"),
            aliasReports(inQuote("if true, do: 1\nMissing.insert!(%{})")),
        )

    /** What an undefined module's `__using__` would have added is unknown, so so is what the alias after it names. */
    fun testAUseOfAnUndefinedModuleIsReportedAndAnAliasAfterItIsNot() =
        assertEquals(listOf("Undefined.Case: $UNRESOLVED"), usingReports("Undefined.Case"))

    /** `test/` runs in another `MIX_ENV` than `lib/` is compiled in. */
    fun testAUseOfAModuleDefinedUnderAnotherMixEnvIsNotReported() {
        myFixture.addFileToProject("lib/in_lib.ex", TEST_ONLY)
        PsiTestUtil.addSourceRoot(module, myFixture.tempDirFixture.findOrCreateDir("test"), true)

        assertEmpty(usingReports("TestOnly", "test/support/caller.ex"))
        assertEmpty(usingReports("TestOnly"))
    }

    fun testAUseOfAModuleTheExpanderStopsInIsNotReported() {
        myFixture.addFileToProject("lib/stops.ex", "defmodule Stops do\n  def d, do: ~D[2024-01-01 Example.C]\n\n  defmacro __using__(_), do: nil\nend\n")
        myFixture.addFileToProject("lib/stops_first.ex", "defmodule StopsFirst do\n  @d ~D[2024-01-01 Example.C]\n\n  defmacro __using__(_), do: nil\nend\n")

        assertEmpty(usingReports("Stops"))
        assertEmpty(usingReports("StopsFirst"))
    }

    /** One whose `__using__` adds no alias, and one with none, so what the alias after either names is known. */
    fun testAUseOfAModuleHeldOnlyAsABeamIsNotReported() {
        val expander = "testData/org/elixir_lang/expander"

        withBeamLibrary(project, module, myFixture.testRootDisposable, "injecting_use", File(expander, "injecting_use/Elixir.InjectingUse.beam")) {
            assertEquals(listOf("Repo: $UNRESOLVED"), usingReports("InjectingUse"))
        }
        withBeamLibrary(project, module, myFixture.testRootDisposable, "deprecated_copy", File(expander, "deprecated_copy/Elixir.DeprecatedCopy.beam")) {
            assertEquals(listOf("Repo: $UNRESOLVED"), usingReports("DeprecatedCopy"))
        }
    }

    /** [reports] on the aliases of a module that uses [module], then names another. */
    private fun usingReports(module: String, path: String = CALLER): List<String> =
        reports("defmodule Caller do\n  use $module\n\n  def run, do: Repo.insert!(%{})\nend", path, aliases = true)

    fun testACallThroughARequireAsNameIsNotReported() {
        val text = "defmodule Caller do\n  require Known, as: M\n\n  def run, do: M.f(1)\nend"

        assertEmpty(aliasReports(text))
        assertEmpty(reports(text))
    }

    fun testACallThroughARequireAsNameOfAModuleRelativeAliasIsNotReported() {
        myFixture.addFileToProject("lib/sub.ex", "defmodule Foo.Sub do\n  def f, do: 1\nend\n")
        val text = "defmodule Foo do\n  require __MODULE__.Sub, as: M\n\n  def run, do: M.f()\nend"

        assertEmpty(aliasReports(text))
        assertEmpty(reports(text))
    }

    /** `BitString` is the type of `<<...>>`, which no module declares. */
    fun testABitStringImplementationIsNotReported() =
        assertEmpty(
            aliasReports("defprotocol P do\n  def f(x)\nend\n\ndefimpl P, for: BitString do\n  def f(x), do: x\nend"),
        )

    fun testAnElixirPrefixedBitStringImplementationIsNotReported() =
        assertEmpty(
            aliasReports("defprotocol P do\n  def f(x)\nend\n\ndefimpl P, for: Elixir.BitString do\n  def f(x), do: x\nend"),
        )

    /** A module the expander is sure is missing is reported after an opaque call. */
    fun testAMissingModuleAfterAnOpaqueCallIsReported() {
        myFixture.addFileToProject("lib/opaque.ex", OPAQUE)

        assertEquals(
            listOf("Missing: $UNRESOLVED"),
            aliasReports("defmodule Caller do\n  require Opaque\n\n  def a, do: Opaque.m()\n  def run, do: Missing.f()\nend"),
        )
    }

    /** The inspection's reports on [call], made from `test/`, where `lib/in_lib.ex` holds [lib]. */
    private fun reportsFromTest(lib: String, call: String): List<String> {
        myFixture.addFileToProject("lib/in_lib.ex", lib)
        PsiTestUtil.addSourceRoot(module, myFixture.tempDirFixture.findOrCreateDir("test"), true)

        return reports("defmodule Caller do\n  def run, do: $call\nend", "test/support/caller.ex")
    }

    /**
     * The inspection's reports on calls in [text], or on its aliases where [aliases], written at [path], each as
     * `<reported text>: <message>`.
     */
    private fun reports(text: String, path: String = CALLER, aliases: Boolean = false): List<String> {
        caller(text, path)
        myFixture.configureFromTempProjectFile(path)

        return myFixture.doHighlighting()
            .filter { it.inspectionToolId == "ElixirReferences" && isAlias(it) == aliases }
            .map { "${it.text}: ${it.description}" }
    }

    /** [reports] on the aliases in [text]. */
    private fun aliasReports(text: String): List<String> = reports(text, aliases = true)

    /** Gives the project the dependency `:demo`, not compiled, whose sync changes roots, which highlighting doesn't allow. */
    private fun declareDemo() {
        myFixture.addFileToProject("deps/demo/README", "")
        awaitMixDepsSyncs(project)
    }

    /** [reports] on the calls in [text], then on its aliases. */
    private fun everyReport(text: String): List<String> = reports(text) + aliasReports(text)

    /** [body], one statement a line, in a `quote` that the macro `m` of [module], taking [parameters], returns. */
    private fun inQuote(body: String, module: String = "Caller", parameters: String = ""): String =
        "defmodule $module do\n  defmacro m$parameters do\n    quote do\n      ${body.replace("\n", "\n      ")}\n    end\n  end\nend"

    /** What the leg's compiler adds to an undefined function's message when [module] has a macro `mac/1`. */
    private fun requireHint(module: String): String =
        if (UNREQUIRED_MACRO_NAMED_IN_UNDEFINED_FUNCTION_HINT.isSufficient(legLevel())) {
            ". However, there is a macro with the same name and arity. Be sure to require $module if you intend to invoke this macro"
        } else {
            "; you must require $module before invoking the macro $module.mac/1"
        }

    /** [report] on a leg whose compiler reads an unrequired module's macros for a capture, else nothing. */
    private fun reportedFromElixir113(report: String): List<String> =
        listOfNotNull(report.takeIf { UNREQUIRED_MACRO_CALLED_AS_FUNCTION.isSufficient(legLevel()) })

    private fun isAlias(report: HighlightInfo): Boolean =
        PsiTreeUtil.findElementOfClassAtRange(myFixture.file, report.startOffset, report.endOffset, QualifiableAlias::class.java)
            ?.textRange == TextRange(report.startOffset, report.endOffset)

    private companion object {
        /** A macro whose output the expander can't tell, so a call of it is opaque. */
        const val OPAQUE = "defmodule Opaque do\n  defmacro m, do: Code.string_to_quoted!(System.get_env(\"OPAQUE\") || \"nil\")\nend\n"
        const val CREATE = "Module.create(Gen.Thing, quote(do: def(x, do: 1)), Macro.Env.location(__ENV__))"
        const val CALLS_THING = "defmodule B do\n  def y, do: Gen.Thing.x()\nend"
        const val MAKER = "defmodule Maker do\n  def defmock(name) do\n    " +
            "Module.create(name, quote(do: def(x, do: 1)), Macro.Env.location(__ENV__))\n    name\n  end\nend\n"

        /** The run assumes that the key is there: [declareDemo]'s app has no `.app` to say, so the read may raise. */
        const val ASSUMES = "Application.fetch_env!(:demo, :mode)\n"

        /** A router's `@before_compile`, which creates its `Helpers`. */
        const val ROUTING = "defmodule Routing do\n  defmacro __using__(_) do\n    quote do\n      @before_compile Routing\n    end\n  end\n\n" +
            "  defmacro __before_compile__(env) do\n    Routing.Helpers.define(env)\n    nil\n  end\nend\n\n" +
            "defmodule Routing.Helpers do\n  def define(env) do\n    code = quote(do: def(x, do: 1))\n" +
            "    Module.create(Module.concat(env.module, Helpers), code, line: env.line, file: env.file)\n  end\nend\n"

        /** Mox 1.2.0's `defmock/2` and every function of Mox it calls. */
        const val MOX = """defmodule Mox do
  def defmock(name, options) when is_atom(name) and is_list(options) do
    behaviours =
      case Keyword.fetch(options, :for) do
        {:ok, mocks} -> List.wrap(mocks)
        :error -> raise ArgumentError, ":for option is required on defmock"
      end

    skip_optional_callbacks = Keyword.get(options, :skip_optional_callbacks, [])
    moduledoc = Keyword.get(options, :moduledoc, false)

    doc_header = generate_doc_header(moduledoc)
    compile_header = generate_compile_time_dependency(behaviours)
    callbacks_to_skip = validate_skip_optional_callbacks!(behaviours, skip_optional_callbacks)
    mock_funs = generate_mock_funs(behaviours, callbacks_to_skip)

    define_mock_module(name, behaviours, doc_header ++ compile_header ++ mock_funs)

    name
  end

  defp validate_module!(behaviour) do
    ensure_compiled!(behaviour)
  end

  defp validate_behaviour!(behaviour) do
    if function_exported?(behaviour, :behaviour_info, 1) do
      behaviour
    else
      raise ArgumentError,
            "module #{inspect(behaviour)} is not a behaviour, please pass a behaviour to :for"
    end
  end

  defp generate_doc_header(moduledoc) do
    [
      quote do
        @moduledoc unquote(moduledoc)
      end
    ]
  end

  defp generate_compile_time_dependency(behaviours) do
    for behaviour <- behaviours do
      behaviour
      |> validate_module!()
      |> validate_behaviour!()

      quote do
        @behaviour unquote(behaviour)
        unquote(behaviour).module_info(:module)
      end
    end
  end

  defp generate_mock_funs(behaviours, callbacks_to_skip) do
    for behaviour <- behaviours,
        {fun, arity} <- behaviour.behaviour_info(:callbacks),
        {fun, arity} not in callbacks_to_skip do
      args = 0..arity |> Enum.drop(1) |> Enum.map(&Macro.var(:"arg#{&1}", Elixir))

      quote do
        def unquote(fun)(unquote_splicing(args)) do
          Mox.__dispatch__(__MODULE__, unquote(fun), unquote(arity), unquote(args))
        end
      end
    end
  end

  defp validate_skip_optional_callbacks!(behaviours, skip_optional_callbacks) do
    all_optional_callbacks =
      for behaviour <- behaviours,
          {fun, arity} <- behaviour.behaviour_info(:optional_callbacks) do
        {fun, arity}
      end

    case skip_optional_callbacks do
      false ->
        []

      true ->
        all_optional_callbacks

      skip_list when is_list(skip_list) ->
        for callback <- skip_optional_callbacks, callback not in all_optional_callbacks do
          raise ArgumentError,
                "all entries in :skip_optional_callbacks must be an optional callback in one " <>
                  "of the behaviours specified in :for. #{inspect(callback)} was not in the " <>
                  "list of all optional callbacks: #{inspect(all_optional_callbacks)}"
        end

        skip_list

      _ ->
        raise ArgumentError, ":skip_optional_callbacks is required to be a list or boolean"
    end
  end

  defp define_mock_module(name, behaviours, body) do
    info =
      quote do
        def __mock_for__ do
          unquote(behaviours)
        end
      end

    Module.create(name, [info | body], Macro.Env.location(__ENV__))
  end

  defp ensure_compiled!(mod) do
    if function_exported?(Code, :ensure_compiled!, 1) do
      Code.ensure_compiled!(mod)
    else
      case Code.ensure_compiled(mod) do
        {:module, mod} ->
          mod

        {:error, reason} ->
          raise ArgumentError,
                "could not load module #{inspect(mod)} due to reason #{inspect(reason)}"
      end
    end
  end
end
"""
        const val MOD = "defmodule Mod do\n  defmacro mac(x), do: x\nend\n"
        const val TEST_ONLY = "if Mix.env() == :test do\n  defmodule TestOnly do\n    def f, do: 1\n  end\nend\n"
        /** req 0.5.17 `mix.exs`, as far as `lib/req/finch.ex` reads it. */
        const val REQ_MIX_PROJECT =
            "defmodule Req.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :req]\n\n" +
                "  def legacy_headers_as_lists? do\n    Application.get_env(:req, :legacy_headers_as_lists, false)\n  end\nend\n"
        const val FRAGMENT_OF_THREE = "fragment(\"a\", b.title, b.id)"
        const val UNRESOLVED = "Does not resolve to anything"
        const val INVALID = "Only resolves to invalid results"
    }
}
