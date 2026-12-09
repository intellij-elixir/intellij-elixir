package org.elixir_lang.expander

import com.intellij.ide.impl.HeadlessDataManager
import org.elixir_lang.code_insight.completionStringsAtCaret
import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.location
import org.elixir_lang.code_insight.psiUsagesAtCaret
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.documentation.PLAIN_LINE
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.psi.ElixirFile

/**
 * With Run the expander on, a function defined in branches of a module-body `if` the expander can't choose is offered
 * to Go To with the line that the expander could not confirm it, and neither rename nor Find Usages starts from a call
 * of it; one defined in a branch the expander chooses is a definition like any other.
 */
class UnchosenBranchTest : ExpanderSettingTestCase() {
    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
        expanderOn()
    }

    /** req 0.5.17 `lib/req/steps.ex`: `&run_plug/1` (`:907`) with Plug absent, so the `else` branch (`:1210`) is chosen. */
    fun testACaptureOfReqsRunPlugGoesToItsHeadAndTheChosenBranchsClause() {
        myFixture.configureByText("steps.ex", REQ_STEPS)

        assertEquals(
            "go to [steps.ex:11, steps.ex:18] | rename [FunctionSymbol(Req.Steps.run_plug/1, macro=false)]",
            "go to ${goTo()} | rename ${myFixture.renameTargetsAtCaret()}",
        )
    }

    /** phoenix_live_view 1.2.12 `lib/phoenix_live_view/js.ex:241-242`, with `Jason.Encoder` defined, so the branch runs. */
    fun testAnImplInAChosenBranchIsDefinedAtAStatement() {
        myFixture.addFileToProject("lib/jason/encoder.ex", "defprotocol Jason.Encoder do\n  def encode(value, opts)\nend\n")
        myFixture.configureByText("js.ex", JS)

        assertEquals(
            listOf("Elixir.Jason.Encoder.Phoenix.LiveView.JS encode/2 ordered", "Elixir.Jason.Encoder.Phoenix.LiveView.JS __impl__/1 ordered"),
            implEntries(),
        )
    }

    /** req 0.5.17 `lib/req/finch.ex:228`, a call of `handle_finch_headers/1`, defined in both branches at `:283-287`. */
    fun testGoToFromACallOfAFunctionInUnchosenBranchesLandsOnEachClause() {
        myFixture.configureByText("finch.ex", REQ_FINCH)

        assertEquals(listOf("finch.ex:10", "finch.ex:8"), goTo())
    }

    fun testNeitherRenameNorFindUsagesStartsAtACallOfAFunctionInUnchosenBranches() {
        myFixture.configureByText("finch.ex", REQ_FINCH)

        assertEquals(
            "rename [] | find usages []",
            "rename ${myFixture.renameTargetsAtCaret()} | find usages ${myFixture.searchTargetsAtCaret(project)}",
        )
    }

    fun testQuickDocumentationAtACallOfAFunctionInUnchosenBranchesSaysTheExpanderCouldNotConfirmIt() {
        myFixture.configureByText("finch.ex", REQ_FINCH)
        val documentation = myFixture.quickDocumentationAtCaret(project).orEmpty()

        assertTrue("Expected the plain line, got: $documentation", PLAIN_LINE in documentation)
    }

    /** req 0.5.17 `lib/req/finch.ex:284`, a clause of `handle_finch_headers/1`, called at `:228`. */
    @Suppress("UnstableApiUsage")
    fun testFindUsagesFromAClauseInUnchosenBranchesListsItsCalls() {
        myFixture.configureByText("finch.ex", REQ_FINCH_AT_CLAUSE)

        assertEquals(
            listOf("finch.ex:3"),
            myFixture.psiUsagesAtCaret(project).filterNot { it.declaration }.map { lineAt(it.file, it.range.startOffset).location },
        )
    }

    fun testRenameFromAClauseInUnchosenBranchesRenamesItsCalls() {
        myFixture.configureByText("finch.ex", REQ_FINCH_AT_CLAUSE)
        myFixture.renameTargetAtCaret("handle_headers")

        assertEquals(
            listOf("    headers = handle_headers(headers)", "    defp handle_headers(headers), do: headers", "    defp handle_headers(headers), do: finch_fields_to_map(headers)"),
            myFixture.editor.document.text.lines().filter { "handle_" in it },
        )
    }

    /** req 0.5.17 `lib/req/finch.ex:228`, typing the call of `handle_finch_headers/1` in `Req.Finch`. */
    fun testCompletionInTheModuleOffersAFunctionInUnchosenBranches() {
        myFixture.configureByText("finch.ex", REQ_FINCH.replace("handle_finch<caret>_headers(headers)", "handle_fi<caret>"))

        val offered = myFixture.completionStringsAtCaret().orEmpty()

        assertTrue("Expected handle_finch_headers among $offered", "handle_finch_headers" in offered)
    }

    /** Go To's targets at the caret, each as `file:line`, sorted. */
    private fun goTo(): List<String> =
        myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { it.destinationLine().location }.sorted()

    /**
     * The table entries of `Jason.Encoder`'s impl for `Phoenix.LiveView.JS` in the open file's expansion, each as
     * `module name/arity` and whether it is ordered.
     */
    private fun implEntries(): List<String> =
        read {
            val file = myFixture.file as ElixirFile
            val inputs = (SdkInputs.getInstance(project).inputsFor(file) as SdkInputs.Answer.Ready).inputs

            ProjectModules.getInstance(project).expansion(file, inputs).modules.withNested()
                .filter { it.module == "Elixir.Jason.Encoder.Phoenix.LiveView.JS" }
                .flatMap { result ->
                    result.table.entries.map { (nameArity, entry) ->
                        "${result.module} ${nameArity.name}/${nameArity.arity} ${if (entry.ordered) "ordered" else "unordered"}"
                    }
                }
        }

    private companion object {
        val REQ_STEPS =
            """
            defmodule Req.Steps do
              def put_plug(request) do
                if request.options[:plug] do
                  %{request | adapter: &run_<caret>plug/1}
                else
                  request
                end
              end

              @doc step: :request
              def run_plug(request)

              if Code.ensure_loaded?(Plug.Test) do
                def run_plug(request) do
                  request
                end
              else
                def run_plug(_request) do
                  raise "Could not find plug dependency."
                end
              end
            end
            """.trimIndent()

        val JS =
            """
            defmodule Phoenix.LiveView.JS do
              defstruct ops: []

              def to_encodable(%Phoenix.LiveView.JS{} = js), do: js.ops

              if Code.ensure_loaded?(Jason.Encoder) do
                defimpl Jason.Encoder, for: Phoenix.LiveView.JS do
                  def encode(%Phoenix.LiveView.JS{} = js, opts) do
                    Jason.Encode.list(Phoenix.LiveView.JS.to_encodable(js), opts)
                  end
                end
              end
            end
            """.trimIndent()

        val REQ_FINCH =
            """
            defmodule Req.Finch do
              defp finch_stream_into_self(headers) do
                headers = handle_finch<caret>_headers(headers)
                headers
              end

              if Req.MixProject.legacy_headers_as_lists?() do
                defp handle_finch_headers(headers), do: headers
              else
                defp handle_finch_headers(headers), do: finch_fields_to_map(headers)
              end

              defp finch_fields_to_map(fields) do
                Enum.reduce(fields, %{}, fn {name, value}, acc ->
                  Map.update(acc, name, [value], &(&1 ++ [value]))
                end)
              end
            end
            """.trimIndent()

        /** [REQ_FINCH] with the caret on the `if` branch's clause instead of the call. */
        val REQ_FINCH_AT_CLAUSE = REQ_FINCH
            .replace("handle_finch<caret>_headers(headers)", "handle_finch_headers(headers)")
            .replace("defp handle_finch_headers(headers), do: headers", "defp handle_finch<caret>_headers(headers), do: headers")
    }
}
