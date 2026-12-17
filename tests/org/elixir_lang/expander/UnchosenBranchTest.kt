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
            listOf("encode/2 statement", "__impl__/1 statement"),
            entries("Elixir.Jason.Encoder.Phoenix.LiveView.JS"),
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

    /**
     * req 0.5.17 `lib/req/finch.ex:228`, typing the call of `handle_finch_headers/1` in `Req.Finch`: the one item, it is
     * inserted.
     */
    fun testCompletionInTheModuleOffersAFunctionInUnchosenBranches() {
        myFixture.configureByText("finch.ex", REQ_FINCH.replace("handle_finch<caret>_headers(headers)", "handle_fi<caret>"))
        myFixture.completionStringsAtCaret()

        assertEquals("headers = handle_finch_headers(headers)", myFixture.editor.document.text.lines().first { "headers = " in it }.trim())
    }

    /**
     * req 0.5.17 `lib/req/request.ex:468`, `&Req.Fields.new_without_normalize/1`, whose bodiless head is at a statement
     * of `lib/req/fields.ex` (`:9`) and whose clauses are in both branches of `if @legacy?` (`:11-21`).
     */
    fun testACaptureOfAFunctionWithABodilessHeadAndClausesInUnchosenBranchesIsNavigableOnly() {
        myFixture.addFileToProject("lib/req/fields.ex", REQ_FIELDS)
        myFixture.configureByText("request.ex", REQ_REQUEST)
        val documentation = myFixture.quickDocumentationAtCaret(project).orEmpty()

        assertEquals(
            "go to [fields.ex:12, fields.ex:16, fields.ex:9] | rename [] | find usages [] | could not confirm true",
            "go to ${goTo()} | rename ${myFixture.renameTargetsAtCaret()} | " +
                "find usages ${myFixture.searchTargetsAtCaret(project)} | could not confirm ${PLAIN_LINE in documentation}",
        )
    }

    /**
     * A `defdelegate` on each branch of a module-body `if` the expander can't choose, as req's `@legacy?` is, is
     * unchosen, while one at a statement of the same body is not.
     */
    fun testADelegationOnEachBranchTheExpanderCannotChooseIsUnchosen() {
        myFixture.configureByText("headers.ex", DELEGATING_HEADERS)

        assertEquals(listOf("g/1 statement", "f/1 unchosen"), entries("Elixir.Headers"))
    }

    /** Go To's targets at the caret, each as `file:line`, sorted. */
    private fun goTo(): List<String> =
        myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { it.destinationLine().location }.sorted()

    /** The table entries of [module] in the open file's expansion, each as `name/arity position`. */
    private fun entries(module: String): List<String> =
        read {
            val file = myFixture.file as ElixirFile
            val inputs = (SdkInputs.getInstance(project).inputsFor(file) as SdkInputs.Answer.Ready).inputs

            ProjectModules.getInstance(project).expansion(file, inputs).modules.withNested()
                .filter { it.module == module }
                .flatMap { result ->
                    result.table.entries.map { (nameArity, entry) ->
                        "${nameArity.name}/${nameArity.arity} ${entry.position.name.lowercase()}"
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

        val DELEGATING_HEADERS =
            """
            defmodule Headers do
              @legacy? Req.MixProject.legacy_headers_as_lists?()

              defdelegate g(x), to: List, as: :wrap

              if @legacy? do
                defdelegate f(x), to: List, as: :wrap
              else
                defdelegate f(x), to: Enum, as: :to_list
              end
            end
            """.trimIndent()

        val REQ_FIELDS =
            """
            defmodule Req.Fields do
              @moduledoc false
              # Conveniences for working with HTTP Fields, i.e. HTTP Headers and HTTP Trailers.

              @legacy? Req.MixProject.legacy_headers_as_lists?()

              # Legacy behaviour previously used in Req.Request.new.
              # I plan to use Req.Fields.new, i.e. normalize.
              def new_without_normalize(enumerable)

              if @legacy? do
                def new_without_normalize(enumerable) do
                  Enum.to_list(enumerable)
                end
              else
                def new_without_normalize(enumerable) do
                  Map.new(enumerable, fn {key, value} ->
                    {key, List.wrap(value)}
                  end)
                end
              end
            end
            """.trimIndent()

        val REQ_REQUEST =
            """
            defmodule Req.Request do
              def new(options \\ []) do
                options =
                  options
                  |> Keyword.validate!([:method, :url, :headers, :body, :adapter, :options])
                  |> Keyword.update(:url, URI.new!(""), &URI.parse/1)
                  |> Keyword.update(:headers, Req.Fields.new([]), &Req.Fields.new_without<caret>_normalize/1)
                  |> Keyword.update(:options, %{}, &Map.new/1)

                struct!(__MODULE__, options)
              end
            end
            """.trimIndent()

        /** [REQ_FINCH] with the caret on the `if` branch's clause instead of the call. */
        val REQ_FINCH_AT_CLAUSE = REQ_FINCH
            .replace("handle_finch<caret>_headers(headers)", "handle_finch_headers(headers)")
            .replace("defp handle_finch_headers(headers), do: headers", "defp handle_finch<caret>_headers(headers), do: headers")
    }
}
