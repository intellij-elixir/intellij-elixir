package org.elixir_lang.expander

import com.intellij.codeInsight.daemon.impl.HighlightInfo
import com.intellij.lang.documentation.DocumentationMarkup
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiFile
import org.elixir_lang.code_insight.parameterInfoSignaturesAtCaret
import org.elixir_lang.declaration.DistinctKeyScheme
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.documentation.PLAIN_LINE
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.ExpanderSourceRows.rows
import org.elixir_lang.inspection.References
import org.elixir_lang.language_level.ElixirLanguageFeature.UNDEFINED_VARIABLE_RAISES
import org.elixir_lang.model.psi.config.caret

/**
 * With Run the expander on, a call written in a `quote` is read in each module that injects the quote: what every one
 * of them reaches, plain where they agree and each marked where they don't, and nothing where none injects it.
 */
class QuoteUnionTest : LegSdkFixtureTestCase() {
    private lateinit var scheme: DistinctKeyScheme

    override fun setUpSdk(sdk: Sdk) {
        enableExpander(myFixture.testRootDisposable)
        myFixture.enableInspections(References::class.java)
        scheme = DistinctKeyScheme(myFixture.testRootDisposable)
    }

    fun testALocalCallIsTheDefinitionOfTheModuleThatUsesTheQuote() {
        add("u1.ex", using("U1", "def run, do: x(1)"))
        add("a1.ex", "defmodule A1 do\n  use U1\n  @doc \"Doc A1.x.\"\n  def x(a), do: {:a1, a}\nend\n")

        assertUsingModulesAt("u1.ex", "do: <caret>x(1)", "x(a) Doc A1.x.")
    }

    /** `A2` and `B2` define `x` differently, so each is offered, marked: Quick Doc renders the first. */
    fun testTwoModulesThatUseTheQuoteAndDefineTheNameDifferentlyAreEachOfferedMarked() {
        add("u2.ex", using("U2", "def run, do: x(1)"))
        add(
            "a2.ex",
            "defmodule A2 do\n  use U2\n  @doc \"Doc A2.x.\"\n  def x(a), do: {:a2, a}\nend\n\n" +
                "defmodule B2 do\n  use U2\n  @doc \"Doc B2.x.\"\n  def x(a, b \\\\ 0), do: {:b2, a, b}\nend\n",
        )

        assertEquals(
            rows("doc" to "x(a) Doc A2.x. PLAIN", "parameters" to "a | a, b \\\\ 0"),
            at("u2.ex", "do: <caret>x(1)", DOC, PARAMETERS),
        )
    }

    /** No module uses `U3`, so nothing is known of where `x(1)` runs, though `Other3` defines `x/1`. */
    fun testACallInAQuoteNoModuleInjectsIsNothingAndNoProblem() {
        add("u3.ex", using("U3", "def run, do: x(1)"))
        add("other3.ex", "defmodule Other3 do\n  @doc \"Doc Other3.x.\"\n  def x(a), do: a\nend\n")

        assertNothingAt("u3.ex", "do: <caret>x(1)")
    }

    fun testAPrivateFunctionOnlyTheUsingModuleDefinesIsItsDefinition() {
        add("u7.ex", using("U7", "def run, do: only_here(1)"))
        add("a7.ex", "defmodule A7 do\n  use U7\n  defp only_here(a), do: {:a7, a}\nend\n")

        assertEquals(rows("doc" to "only_here(a)"), at("u7.ex", "do: <caret>only_here(1)", DOC))
    }

    fun testACallInABeforeCompileQuoteIsTheDefinitionOfTheModuleThatNamesIt() {
        add("m13.ex", M13)
        add("a13.ex", "defmodule A13 do\n  @a :a13\n  @before_compile M13\n  @doc \"Doc A13.x.\"\n  def x(a), do: {:a13, a}\nend\n")

        assertUsingModulesAt("m13.ex", "do: <caret>x(1)", "x(a) Doc A13.x.")
    }

    /** The walk reads a module attribute in a `quote`, and finds none for either. */
    fun testAnAttributeInABeforeCompileQuoteAndOneItUnquotesAreDocumentedAsBefore() {
        add("m13.ex", M13)
        add("a13.ex", "defmodule A13 do\n  @a :a13\n  @before_compile M13\nend\n")

        assertEquals(
            rows("attribute" to rows("doc" to "none"), "unquoted" to rows("doc" to "none")),
            rows("attribute" to at("m13.ex", "attr, do: <caret>@a", DOC), "unquoted" to at("m13.ex", "unquote(<caret>@a)", DOC)),
        )
    }

    /**
     * `M14`'s quote sets `@before_compile` to `M14` and imports `T14` into a module `W14`'s quote uses `M14` in, which
     * `A14` uses: `merge(1)` in `M14.__before_compile__`'s quote is `T14`'s, through `A14`'s import.
     */
    fun testACallInABeforeCompileQuoteAQuoteNamesIsReadThroughTheModuleThatUsesThatQuote() {
        addTwoHop()
        add("a14.ex", "defmodule A14 do\n  use W14, :router\nend\n")

        assertEquals(rows("doc" to "merge(a) Doc T14.merge."), at("m14.ex", "do: <caret>merge(1)", DOC))
    }

    fun testACallInABeforeCompileQuoteAQuoteNamesIsNothingWhereNoModuleUsesThatQuote() {
        addTwoHop()
        add("a14.ex", "defmodule A14 do\nend\n")

        assertNothingAt("m14.ex", "do: <caret>merge(1)")
    }

    fun testACallInAQuoteAMultiAliasUseInjectsIsTheUsingModulesDefinition() {
        add(
            "p17.ex",
            using("P17.B", "def run_local, do: x(1)") + "\n" + using("P17.C", "def run_local_c, do: x(2)"),
        )
        add("a17.ex", "defmodule A17 do\n  use P17.{B, C}\n  @doc \"Doc A17.x.\"\n  def x(a), do: {:a17, a}\nend\n")

        assertUsingModulesAt("p17.ex", "run_local, do: <caret>x(1)", "x(a) Doc A17.x.")
    }

    /** `use unquote(m)` names no module the index can key. */
    fun testACallInAQuoteUsedThroughAnUnquotedModuleIsNothingAndNoProblem() {
        add(
            "u18.ex",
            using("U18", "def run_local, do: x(1)") +
                "\ndefmodule W18 do\n  defmacro __using__(_) do\n    m = U18\n\n    quote do\n      use unquote(m)\n    end\n  end\nend\n",
        )
        add("a18.ex", "defmodule A18 do\n  use W18\n  @doc \"Doc A18.x.\"\n  def x(a), do: {:a18, a}\nend\n")

        assertNothingAt("u18.ex", "do: <caret>x(1)")
    }

    /** The quote is `H19.code/0`'s, which `U19.__using__` calls: no module uses `H19`. */
    fun testACallInAQuoteAnotherModulesUsingReturnsIsNothingAndNoProblem() {
        add("h19.ex", "defmodule H19 do\n  def code do\n    quote do\n      def run_local, do: x(1)\n    end\n  end\nend\n")
        add("u19.ex", "defmodule U19 do\n  defmacro __using__(_), do: H19.code()\nend\n")
        add("a19.ex", "defmodule A19 do\n  use U19\n  @doc \"Doc A19.x.\"\n  def x(a), do: {:a19, a}\nend\n")

        assertNothingAt("h19.ex", "do: <caret>x(1)")
    }

    /** `x(1)` runs where `A31.m`'s quote is injected, `B31`, which `A31`'s expansion of the outer quote doesn't follow. */
    fun testACallInAQuoteNestedInTheInjectedQuoteIsNothingAndNoProblem() {
        add("u31.ex", using("U31", "defmacro m do\n        quote do\n          def run_local, do: x(1)\n        end\n      end"))
        add("a31.ex", "defmodule A31 do\n  use U31\nend\n")
        add("b31.ex", "defmodule B31 do\n  require A31\n  A31.m()\n  @doc \"Doc B31.x.\"\n  def x(a), do: {:b31, a}\nend\n")

        assertNothingAt("u31.ex", "do: <caret>x(1)")
    }

    fun testACallOnTheQuotesModuleIsTheUsingModulesDefinition() {
        add("u20.ex", using("U20", "def run, do: __MODULE__.f(1)"))
        add("a20.ex", "defmodule A20 do\n  use U20\n  @doc \"Doc A20.f.\"\n  def f(a), do: {:a20, a}\nend\n")

        assertUsingModulesAt("u20.ex", "__MODULE__.<caret>f(1)", "f(a) Doc A20.f.")
    }

    fun testASpecInAQuoteIsTheUsingModulesDefinition() {
        add("u22.ex", using("U22", "@spec x(integer) :: integer\n      def run_local, do: x(1)"))
        add("a22.ex", "defmodule A22 do\n  use U22\n  @doc \"Doc A22.x.\"\n  def x(a), do: a\nend\n")

        assertEquals(rows("doc" to "x(a) Doc A22.x."), at("u22.ex", "@spec <caret>x(integer)", DOC))
    }

    /** `A25` and `B25` each run the quote's `import T25`, so `y(1)` reaches `T25.y/1` in both: one plain definition. */
    fun testACallTheQuotesOwnImportBringsInIsItsDefinitionPlainWhereEveryUsingModuleAgrees() {
        add("t25.ex", "defmodule T25 do\n  @doc \"Doc T25.y.\"\n  def y(a), do: {:t25, a}\nend\n")
        add("u25.ex", using("U25", "import T25\n      def run_import, do: y(1)"))
        add("a25.ex", "defmodule A25 do\n  use U25\nend\n")
        add("b25.ex", "defmodule B25 do\n  use U25\nend\n")

        assertEquals(
            rows("doc" to "y(a) Doc T25.y.", "parameters" to "a"),
            at("u25.ex", "do: <caret>y(1)", DOC, PARAMETERS),
        )
    }

    /** `|>` rebuilds `y()` as `y(z)`, which `A26` dispatches to the `import T26` the quote runs there, as without the pipe. */
    fun testAPipedCallTheQuotesOwnImportBringsInIsItsDefinition() {
        add("t26.ex", "defmodule T26 do\n  @doc \"Doc T26.y.\"\n  def y(a), do: {:t26, a}\nend\n")
        add("u26.ex", using("U26", "import T26\n      def run_import(z), do: z |> y()"))
        add("a26.ex", "defmodule A26 do\n  use U26\nend\n")

        assertEquals(
            rows("doc" to "y(a) Doc T26.y.", "parameters" to "a", "problems" to "none"),
            at("u26.ex", "z |> <caret>y()", DOC, PARAMETERS, PROBLEMS),
        )
    }

    /** `|>` rebuilds the bare `y` as `y(z)`, which `A29` dispatches to the `import T29` the quote runs there. */
    fun testACallPipedIntoABareNameTheQuotesOwnImportBringsInIsItsDefinition() {
        add("t29.ex", "defmodule T29 do\n  @doc \"Doc T29.y.\"\n  def y(a), do: {:t29, a}\nend\n")
        add("u29.ex", using("U29", "import T29\n      def run_import(z), do: z |> y"))
        add("a29.ex", "defmodule A29 do\n  use U29\nend\n")

        assertEquals(rows("doc" to "y(a) Doc T29.y.", "problems" to "none"), at("u29.ex", "z |> <caret>y", DOC, PROBLEMS))
    }

    /** `|>` rebuilds `y()` as `y(z)`, a local call of `A27`'s `y/1`. */
    fun testAPipedLocalCallIsTheDefinitionOfTheModuleThatUsesTheQuote() {
        add("u27.ex", using("U27", "def run(z), do: z |> y()"))
        add("a27.ex", "defmodule A27 do\n  use U27\n  @doc \"Doc A27.y.\"\n  def y(a), do: {:a27, a}\nend\n")

        assertEquals(
            rows("doc" to "y(a) Doc A27.y.", "parameters" to "a", "problems" to "none"),
            at("u27.ex", "z |> <caret>y()", DOC, PARAMETERS, PROBLEMS),
        )
    }

    /** `A33` runs the quote's `import List`, so `to_integer(x)` is `List.to_integer/1`, as the same code outside a quote is. */
    fun testAnInlinedFunctionTheQuotesOwnImportBringsInIsItsDefinition() {
        assertAsUnquoted(33, listOf("import List", "def run(x), do: to_integer(x)"), "do: <caret>to_integer(x)")
    }

    /** The quote's `alias List, as: L` makes `L.to_integer(x)` `List.to_integer/1` in `A35`, as outside a quote. */
    fun testAnInlinedFunctionOnAnAliasTheQuoteNamesIsItsDefinition() {
        assertAsUnquoted(35, listOf("alias List, as: L", "def run(x), do: L.to_integer(x)"), "L.<caret>to_integer(x)")
    }

    /** `&L.to_integer/1`, as [testAnInlinedFunctionOnAnAliasTheQuoteNamesIsItsDefinition]'s call. */
    fun testARemoteCaptureOfAnInlinedFunctionIsItsDefinition() {
        assertAsUnquoted(44, listOf("alias List, as: L", "def run, do: &L.to_integer/1"), "&L.<caret>to_integer/1")
    }

    /** `&to_integer/1`, as [testAnInlinedFunctionTheQuotesOwnImportBringsInIsItsDefinition]'s call. */
    fun testACaptureOfAnInlinedFunctionTheQuotesOwnImportBringsInIsItsDefinition() {
        assertAsUnquoted(45, listOf("import List", "def run, do: &to_integer/1"), "&<caret>to_integer/1")
    }

    /** `Process.demonitor/1` and `Port.demonitor/1` both compile to `:erlang.demonitor/1`, so the call is either, marked. */
    fun testAFunctionTwoModulesInlineAlikeIsEachMarked() {
        add("u43.ex", using("U43", "alias Process, as: P\n      def run(r), do: P.demonitor(r)"))
        add("a43.ex", "defmodule A43 do\n  use U43\nend\n")

        assertEquals(
            rows(
                "doc" to "demonitor(monitor_ref, options \\\\ []) PLAIN",
                "parameters" to "monitor_ref, options \\\\ [] | monitor_ref, options \\\\ []",
                "problems" to "none",
            ),
            at("u43.ex", "P.<caret>demonitor(r)", DOC, PARAMETERS, PROBLEMS),
        )
    }

    /** The quote's `alias T36, as: X` makes `&X.f/1` capture `T36.f/1` in `A36`, not `A36`'s own `f/1`. */
    fun testARemoteCaptureOfAnAliasTheQuoteNamesIsThatModulesDefinition() {
        add("t36.ex", "defmodule T36 do\n  @doc \"Doc T36.f.\"\n  def f(a), do: {:t36, a}\nend\n")
        add("u36.ex", using("U36", "alias T36, as: X\n      def run, do: &X.f/1"))
        add("a36.ex", "defmodule A36 do\n  use U36\n  @doc \"Doc A36.f.\"\n  def f(a), do: {:a36, a}\nend\n")

        assertEquals(rows("doc" to "f(a) Doc T36.f.", "problems" to "none"), at("u36.ex", "&X.<caret>f/1", DOC, PROBLEMS))
    }

    /** `&X.f(&1)`, as [testARemoteCaptureOfAnAliasTheQuoteNamesIsThatModulesDefinition]'s `&X.f/1`. */
    fun testARemoteCaptureWithArgumentsOfAnAliasTheQuoteNamesIsThatModulesDefinition() {
        add("t40.ex", "defmodule T40 do\n  @doc \"Doc T40.f.\"\n  def f(a), do: {:t40, a}\nend\n")
        add("u40.ex", using("U40", "alias T40, as: X\n      def run, do: &X.f(&1)"))
        add("a40.ex", "defmodule A40 do\n  use U40\n  @doc \"Doc A40.f.\"\n  def f(a), do: {:a40, a}\nend\n")

        assertEquals(rows("doc" to "f(a) Doc T40.f.", "problems" to "none"), at("u40.ex", "&X.<caret>f(&1)", DOC, PROBLEMS))
    }

    /** `A37` runs the quote's `import T37`, so `&y/1` captures `T37.y/1`. */
    fun testACaptureTheQuotesOwnImportBringsInIsItsDefinition() {
        add("t37.ex", "defmodule T37 do\n  @doc \"Doc T37.y.\"\n  def y(a), do: {:t37, a}\nend\n")
        add("u37.ex", using("U37", "import T37\n      def run, do: &y/1"))
        add("a37.ex", "defmodule A37 do\n  use U37\nend\n")

        assertEquals(rows("doc" to "y(a) Doc T37.y.", "problems" to "none"), at("u37.ex", "&<caret>y/1", DOC, PROBLEMS))
    }

    /** `quote` records the `import T46` around it for `&y/1`, so `A46` captures `T46.y/1`, not its own `y/1`. */
    fun testACaptureOfAnImportAroundTheQuoteIsThatImportsDefinition() {
        add("t46.ex", "defmodule T46 do\n  @doc \"Doc T46.y.\"\n  def y(a), do: {:t46, a}\nend\n")
        add(
            "u46.ex",
            "defmodule U46 do\n  import T46\n\n  defmacro __using__(_) do\n    quote do\n      def run, do: &y/1\n    end\n  end\nend\n",
        )
        add("a46.ex", "defmodule A46 do\n  use U46\n  @doc \"Doc A46.y.\"\n  def y(a), do: {:a46, a}\nend\n")

        assertEquals(rows("doc" to "y(a) Doc T46.y.", "problems" to "none"), at("u46.ex", "&<caret>y/1", DOC, PROBLEMS))
    }

    /** `&y(&1)`, as [testACaptureTheQuotesOwnImportBringsInIsItsDefinition]'s `&y/1`. */
    fun testACaptureWithArgumentsTheQuotesOwnImportBringsInIsItsDefinition() {
        add("t41.ex", "defmodule T41 do\n  @doc \"Doc T41.y.\"\n  def y(a), do: {:t41, a}\nend\n")
        add("u41.ex", using("U41", "import T41\n      def run, do: &y(&1)"))
        add("a41.ex", "defmodule A41 do\n  use U41\nend\n")

        assertEquals(rows("doc" to "y(a) Doc T41.y.", "problems" to "none"), at("u41.ex", "&<caret>y(&1)", DOC, PROBLEMS))
    }

    /** `&y(&1, 2)` is an `fn` calling `y/2`, which `A47` runs through the quote's `import T47`. */
    fun testACaptureBuildingAnFnOfAnImportTheQuoteBringsInIsItsDefinition() {
        add("t47.ex", "defmodule T47 do\n  @doc \"Doc T47.y.\"\n  def y(a, b), do: {:t47, a, b}\nend\n")
        add("u47.ex", using("U47", "import T47\n      def run(x), do: Enum.map([x], &y(&1, 2))"))
        add("a47.ex", "defmodule A47 do\n  use U47\nend\n")

        assertEquals(rows("doc" to "y(a, b) Doc T47.y.", "problems" to "none"), at("u47.ex", "&<caret>y(&1, 2)", DOC, PROBLEMS))
    }

    /** `&X.f(&1, 2)` is an `fn` calling `T48.f/2` in `A48`, though `A48` defines an `f/2` of its own. */
    fun testACaptureBuildingAnFnOfAnAliasTheQuoteNamesIsThatModulesDefinition() {
        add("t48.ex", "defmodule T48 do\n  @doc \"Doc T48.f.\"\n  def f(a, b), do: {:t48, a, b}\nend\n")
        add("u48.ex", using("U48", "alias T48, as: X\n      def run(x), do: Enum.map([x], &X.f(&1, 2))"))
        add("a48.ex", "defmodule A48 do\n  use U48\n  @doc \"Doc A48.f.\"\n  def f(a, b), do: {:a48, a, b}\nend\n")

        assertEquals(rows("doc" to "f(a, b) Doc T48.f.", "problems" to "none"), at("u48.ex", "&X.<caret>f(&1, 2)", DOC, PROBLEMS))
    }

    /** `&(y(&1) + 1)`, an operator's capture, is an `fn` whose `y/1` is the quote's `import T49`'s. */
    fun testACallInAnOperatorsCaptureIsTheDefinitionTheQuotesImportBringsIn() {
        add("t49.ex", "defmodule T49 do\n  @doc \"Doc T49.y.\"\n  def y(a), do: a\nend\n")
        add("u49.ex", using("U49", "import T49\n      def run(x), do: Enum.map([x], &(y(&1) + 1))"))
        add("a49.ex", "defmodule A49 do\n  use U49\nend\n")

        assertEquals(rows("doc" to "y(a) Doc T49.y.", "problems" to "none"), at("u49.ex", "&(<caret>y(&1) + 1)", DOC, PROBLEMS))
    }

    /** `&[y(&1)]`, a list's capture, is an `fn` whose `y/1` is the quote's `import T50`'s. */
    fun testACallInAListsCaptureIsTheDefinitionTheQuotesImportBringsIn() {
        add("t50.ex", "defmodule T50 do\n  @doc \"Doc T50.y.\"\n  def y(a), do: a\nend\n")
        add("u50.ex", using("U50", "import T50\n      def run(x), do: Enum.map([x], &[y(&1)])"))
        add("a50.ex", "defmodule A50 do\n  use U50\nend\n")

        assertEquals(rows("doc" to "y(a) Doc T50.y.", "problems" to "none"), at("u50.ex", "&[<caret>y(&1)]", DOC, PROBLEMS))
    }

    /** `&{&1, y(&2)}`, a pair's capture, is an `fn` whose `y/1` is the quote's `import T51`'s. */
    fun testACallInAPairsCaptureIsTheDefinitionTheQuotesImportBringsIn() {
        add("t51.ex", "defmodule T51 do\n  @doc \"Doc T51.y.\"\n  def y(a), do: a\nend\n")
        add("u51.ex", using("U51", "import T51\n      def run, do: &{&1, y(&2)}"))
        add("a51.ex", "defmodule A51 do\n  use U51\nend\n")

        assertEquals(rows("doc" to "y(a) Doc T51.y.", "problems" to "none"), at("u51.ex", "&{&1, <caret>y(&2)}", DOC, PROBLEMS))
    }

    /** `@x y(1)` sets `@x` to what `y/1`, the quote's `import T53`'s, returns in `A53`. */
    fun testACallInAnAttributesValueIsTheDefinitionTheQuotesImportBringsIn() {
        add("t53.ex", "defmodule T53 do\n  @doc \"Doc T53.y.\"\n  def y(a), do: a\nend\n")
        add("u53.ex", using("U53", "import T53\n      @x y(1)\n      def run, do: @x"))
        add("a53.ex", "defmodule A53 do\n  use U53\nend\n")

        assertEquals(rows("doc" to "y(a) Doc T53.y.", "problems" to "none"), at("u53.ex", "@x <caret>y(1)", DOC, PROBLEMS))
    }

    /**
     * Where an undefined variable is a call, before Elixir 1.15, a bare `y` is `y()`, `T54.y/0` through the quote's
     * `import T54` in `A54`.
     */
    fun testABareNameThatIsNoVariableIsTheDefinitionTheQuotesImportBringsIn() {
        if (UNDEFINED_VARIABLE_RAISES.isSufficient(legLevel())) return
        add("t54.ex", "defmodule T54 do\n  @doc \"Doc T54.y.\"\n  def y, do: :t54\nend\n")
        add("u54.ex", using("U54", "import T54\n      def run, do: y"))
        add("a54.ex", "defmodule A54 do\n  use U54\nend\n")

        assertEquals(rows("doc" to "y() Doc T54.y.", "problems" to "none"), at("u54.ex", "do: <caret>y", DOC, PROBLEMS))
    }

    /** `&Map.get(&1, :key)` in a quote is `Map.get/2`, as the same capture outside a quote is. */
    fun testACaptureBuildingAnFnOfARemoteFunctionIsItsDefinition() {
        assertAsUnquoted(52, listOf("def run(xs), do: Enum.map(xs, &Map.get(&1, :key))"), "&Map.<caret>get(&1, :key)")
    }

    /**
     * `U57.__using__` writes `import unquote(m)` and `f(1)` once for each module, so in `A57` its `a/0` calls `T57.f/1`
     * and its `b/0` `S57.f/1`: each is offered, marked.
     */
    fun testACallAQuoteWritesOnceForEachImportIsEachImportsDefinitionMarked() {
        add("t57.ex", "defmodule T57 do\n  @doc \"Doc T57.f.\"\n  def f(a), do: {:t57, a}\nend\n")
        add("s57.ex", "defmodule S57 do\n  @doc \"Doc S57.f.\"\n  def f(a, b \\\\ 0), do: {:s57, a, b}\nend\n")
        add(
            "u57.ex",
            "defmodule U57 do\n  defmacro __using__(_) do\n    for {n, m} <- [a: T57, b: S57] do\n      quote do\n" +
                "        def unquote(n)() do\n          import unquote(m)\n          f(1)\n        end\n      end\n    end\n  end\nend\n",
        )
        add("a57.ex", "defmodule A57 do\n  use U57\nend\n")

        assertEquals(
            rows("doc" to "f(a) Doc T57.f. PLAIN", "parameters" to "a | a, b \\\\ 0"),
            at("u57.ex", "<caret>f(1)", DOC, PARAMETERS),
        )
    }

    /**
     * `Twice58.twice/1` writes its argument in `a/0`, after `import T58`, and in `b/0`, after `import S58`, so the `f(1)`
     * `U58`'s quote passes it calls `T58.f/1` and `S58.f/1` in `A58`: each is offered, marked.
     */
    fun testACallAMacroWritesTwiceIsEachPlacesDefinitionMarked() {
        add("t58.ex", "defmodule T58 do\n  @doc \"Doc T58.f.\"\n  def f(a), do: {:t58, a}\nend\n")
        add("s58.ex", "defmodule S58 do\n  @doc \"Doc S58.f.\"\n  def f(a, b \\\\ 0), do: {:s58, a, b}\nend\n")
        add(
            "twice58.ex",
            "defmodule Twice58 do\n  defmacro twice(x) do\n    quote do\n" +
                "      def a do\n        import T58\n        unquote(x)\n      end\n\n" +
                "      def b do\n        import S58\n        unquote(x)\n      end\n    end\n  end\nend\n",
        )
        add(
            "u58.ex",
            "defmodule U58 do\n  defmacro __using__(_) do\n    quote do\n      require Twice58\n      Twice58.twice(f(1))\n" +
                "    end\n  end\nend\n",
        )
        add("a58.ex", "defmodule A58 do\n  use U58\nend\n")

        assertEquals(
            rows("doc" to "f(a) Doc T58.f. PLAIN", "parameters" to "a | a, b \\\\ 0"),
            at("u58.ex", "<caret>f(1)", DOC, PARAMETERS),
        )
    }

    /**
     * Where an undefined variable is a call, before Elixir 1.15, `U59.__using__`'s quote binds `y` in `A59`'s `a/0`, and in
     * its `b/0` the bare `y` is `T59.y/0`: offered, marked.
     */
    fun testABareNameAQuoteBindsInOneRunAndCallsInAnotherIsMarked() {
        if (UNDEFINED_VARIABLE_RAISES.isSufficient(legLevel())) return
        add("t59.ex", "defmodule T59 do\n  @doc \"Doc T59.y.\"\n  def y, do: :t59\nend\n")
        add(
            "u59.ex",
            "defmodule U59 do\n  defmacro __using__(_) do\n    for {n, bind} <- [a: quote(do: y = 1), b: quote(do: import(T59))] do\n" +
                "      quote do\n        def unquote(n)() do\n          unquote(bind)\n          y\n        end\n      end\n    end\n" +
                "  end\nend\n",
        )
        add("a59.ex", "defmodule A59 do\n  use U59\nend\n")

        assertEquals(rows("doc" to "y() Doc T59.y. PLAIN", "problems" to "none"), at("u59.ex", "\n          <caret>y\n", DOC, PROBLEMS))
    }

    /**
     * Where an undefined variable is a call, before Elixir 1.15, `Twice60.twice/1` writes its argument `y` as an `fn`'s
     * parameter and then alone, so in `A60` one copy binds `y` and the next is `T60.y/0`: offered, marked.
     */
    fun testABareNameAMacroBindsAndThenCallsIsMarked() {
        if (UNDEFINED_VARIABLE_RAISES.isSufficient(legLevel())) return
        add("t60.ex", "defmodule T60 do\n  @doc \"Doc T60.y.\"\n  def y, do: :t60\nend\n")
        add(
            "twice60.ex",
            "defmodule Twice60 do\n  defmacro twice(x) do\n    quote do\n      def run do\n" +
                "        fn unquote(x) -> :ok end\n        unquote(x)\n      end\n    end\n  end\nend\n",
        )
        add(
            "u60.ex",
            "defmodule U60 do\n  defmacro __using__(_) do\n    quote do\n      import T60\n      require Twice60\n" +
                "      Twice60.twice(y)\n    end\n  end\nend\n",
        )
        add("a60.ex", "defmodule A60 do\n  use U60\nend\n")

        assertEquals(rows("doc" to "y() Doc T60.y. PLAIN", "problems" to "none"), at("u60.ex", "twice(<caret>y)", DOC, PROBLEMS))
    }

    /** `import T61, only: [f: 1]` in a quote brings in `T61.f/1` alone, as the same `import` outside a quote does. */
    fun testACallAQuotesImportLimitsWithOnlyIsWhatTheSameImportBringsInUnquoted() {
        add("t61.ex", "defmodule T61 do\n  @doc \"Doc T61.f.\"\n  def f(a), do: a\n  def f(a, b), do: {a, b}\nend\n")
        assertAsUnquoted(61, listOf("import T61, only: [f: 1]", "def run, do: f(1)"), "do: <caret>f(1)")
    }

    /** `import T62, except: [f: 2]` in a quote leaves `T62.f/2` out, as the same `import` outside a quote does. */
    fun testACallAQuotesImportLimitsWithExceptIsWhatTheSameImportBringsInUnquoted() {
        add("t62.ex", "defmodule T62 do\n  @doc \"Doc T62.f.\"\n  def f(a), do: a\n  def f(a, b), do: {a, b}\nend\n")
        assertAsUnquoted(62, listOf("import T62, except: [f: 2]", "def run, do: f(1)"), "do: <caret>f(1)")
    }

    /** `import T63, only: [m: 1]` in a quote brings in the macro `T63.m/1` alone, as the same `import` outside a quote does. */
    fun testAMacroAQuotesImportLimitsIsWhatTheSameImportBringsInUnquoted() {
        add("t63.ex", "defmodule T63 do\n  @doc \"Doc T63.m.\"\n  defmacro m(a), do: a\n  defmacro m(a, b), do: {a, b}\nend\n")
        assertAsUnquoted(63, listOf("import T63, only: [m: 1]", "def run, do: m(1)"), "do: <caret>m(1)")
    }

    /** `A64`'s own `import T64, only: [f: 1]`, before its `use`, brings in `T64.f/1` alone for the quote's `f(1)`. */
    fun testACallAnInjectorsImportLimitsIsWhatTheSameImportBringsInUnquoted() {
        add("t64.ex", "defmodule T64 do\n  @doc \"Doc T64.f.\"\n  def f(a), do: a\n  def f(a, b), do: {a, b}\nend\n")
        add("u64.ex", using("U64", "def run, do: f(1)"))
        add("a64.ex", "defmodule A64 do\n  import T64, only: [f: 1]\n  use U64\nend\n")
        add("b64.ex", "defmodule B64 do\n  import T64, only: [f: 1]\n  def run, do: f(1)\nend\n")

        assertAsUnquoted("u64.ex", "b64.ex", "do: <caret>f(1)")
    }

    /** `&f/1` under the quote's `import T65, only: [f: 1]` captures `T65.f/1`, as the same capture outside a quote does. */
    fun testACaptureAQuotesImportLimitsIsWhatTheSameImportBringsInUnquoted() {
        add("t65.ex", "defmodule T65 do\n  @doc \"Doc T65.f.\"\n  def f(a), do: a\n  def f(a, b), do: {a, b}\nend\n")
        assertAsUnquoted(65, listOf("import T65, only: [f: 1]", "def run, do: &f/1"), "&<caret>f/1")
    }

    /** `M14` and `W14`, whose `router/0` quote uses `M14`, a quote that `use W14, :router` injects. */
    private fun addTwoHop() {
        add("t14.ex", "defmodule T14 do\n  @doc \"Doc T14.merge.\"\n  def merge(a), do: {:t14, a}\nend\n")
        add(
            "m14.ex",
            "defmodule M14 do\n  defmacro __using__(_) do\n    quote do\n      import T14\n      @before_compile unquote(__MODULE__)\n    end\n  end\n\n" +
                "  defmacro __before_compile__(_env) do\n    quote do\n      def run_local, do: merge(1)\n    end\n  end\nend\n",
        )
        add(
            "w14.ex",
            "defmodule W14 do\n  def router do\n    quote do\n      use M14\n    end\n  end\n\n" +
                "  defmacro __using__(which) when is_atom(which), do: apply(__MODULE__, which, [])\nend\n",
        )
    }

    /**
     * [lines] in `U[n]`'s quote, which `A[n]` uses, and in `B[n]`'s body: at [marked], the quoted call gives what the
     * unquoted one does.
     */
    private fun assertAsUnquoted(n: Int, lines: List<String>, marked: String) {
        add("u$n.ex", using("U$n", lines.joinToString("\n      ")))
        add("a$n.ex", "defmodule A$n do\n  use U$n\nend\n")
        add("b$n.ex", "defmodule B$n do\n  ${lines.joinToString("\n  ")}\nend\n")

        assertAsUnquoted("u$n.ex", "b$n.ex", marked)
    }

    /** At [marked], the quoted call in [quoted] gives a definition, what the same code outside a quote, in [unquoted], gives. */
    private fun assertAsUnquoted(quoted: String, unquoted: String, marked: String) {
        val expected = at(unquoted, marked, DOC, PARAMETERS, PROBLEMS)
        assertFalse(expected, expected.startsWith(rows("doc" to "none")))
        assertEquals(expected, at(quoted, marked, DOC, PARAMETERS, PROBLEMS))
    }

    /** At [marked] in [path], the using module's definition: documented [doc], with parameter `a`, highlighted as a function call. */
    private fun assertUsingModulesAt(path: String, marked: String, doc: String) =
        assertEquals(
            rows("doc" to doc, "parameters" to "a", "highlighting" to "ELIXIR_FUNCTION_CALL"),
            at(path, marked, DOC, PARAMETERS, HIGHLIGHTING),
        )

    /** Nothing at [marked] in [path]: no documentation, parameters, highlighting or references problem. */
    private fun assertNothingAt(path: String, marked: String) =
        assertEquals(
            rows("doc" to "none", "parameters" to "none", "highlighting" to "none", "problems" to "none"),
            at(path, marked, DOC, PARAMETERS, HIGHLIGHTING, PROBLEMS),
        )

    /**
     * What each of [features] gives at [marked] in `lib/[path]`, each project file's expansion held first: Quick Doc's
     * title, then each "Doc ..." sentence and `PLAIN` for the plain line; Parameter Info's signatures; the keys the call's
     * name is highlighted with; and the references inspection's problems there.
     */
    private fun at(path: String, marked: String, vararg features: String): String {
        files.forEach(::held)
        myFixture.caret("lib/$path", marked)
        val offset = myFixture.editor.caretModel.offset
        val name by lazy(LazyThreadSafetyMode.NONE) { myFixture.file.findElementAt(offset)!!.textLength }
        val highlights by lazy(LazyThreadSafetyMode.NONE) { myFixture.doHighlighting() }

        return rows(
            *features.map { feature ->
                feature to when (feature) {
                    DOC -> documentation()
                    PARAMETERS -> parameters(offset)
                    HIGHLIGHTING -> highlighting(highlights, offset, name)
                    PROBLEMS -> problems(highlights, offset, name)
                    else -> error(feature)
                }
            }.toTypedArray()
        )
    }

    private fun documentation(): String {
        val documentation = myFixture.quickDocumentationAtCaret(project).orEmpty()
        if (documentation.isEmpty()) return "none"
        val title = documentation.substringAfter(DocumentationMarkup.DEFINITION_START, "")
            .substringBefore(DocumentationMarkup.DEFINITION_END)
            .lines()
            .map(StringUtil::unescapeXmlEntities)
            .firstOrNull { it.isNotEmpty() && !it.startsWith("<i>module</i>") }

        return (listOfNotNull(title) + DOC_SENTENCE.findAll(documentation).map { it.value }.distinct() +
            listOfNotNull("PLAIN".takeIf { PLAIN_LINE in documentation })).joinToString(" ")
    }

    /** Parameter Info inside the parentheses after the name at [offset], or none where no parentheses follow it on its line. */
    private fun parameters(offset: Int): String {
        val text = myFixture.editor.document.charsSequence
        val open = (offset until text.length).takeWhile { text[it] != '\n' }.firstOrNull { text[it] == '(' } ?: return "none"
        myFixture.editor.caretModel.moveToOffset(open + 1)

        return try {
            myFixture.parameterInfoSignaturesAtCaret().joinToString(" | ").ifEmpty { "none" }
        } finally {
            myFixture.editor.caretModel.moveToOffset(offset)
        }
    }

    private fun highlighting(highlights: List<HighlightInfo>, offset: Int, length: Int): String =
        scheme.keysAt(highlights.filter { it.inspectionToolId == null }, offset, length)
            .map { it.externalName }
            .sorted()
            .joinToString(" ")
            .ifEmpty { "none" }

    private fun problems(highlights: List<HighlightInfo>, offset: Int, length: Int): String =
        highlights
            .filter { it.inspectionToolId == "ElixirReferences" && it.startOffset < offset + length && offset < it.endOffset }
            .joinToString(" | ") { it.description }
            .ifEmpty { "none" }

    private val files = ArrayList<PsiFile>()

    /** [text] as the project's `lib/[path]`, indexed. */
    private fun add(path: String, text: String) {
        files += caller(text, "lib/$path")
    }

    private companion object {
        const val DOC = "doc"
        const val PARAMETERS = "parameters"
        const val HIGHLIGHTING = "highlighting"
        const val PROBLEMS = "problems"

        val DOC_SENTENCE = Regex("""Doc [A-Za-z0-9.]+[a-z]\.""")

        /** `M13`, whose `__before_compile__` quote calls `x(1)` and reads `@a` as code and unquoted. */
        const val M13 = "defmodule M13 do\n  @a :m13\n\n  defmacro __before_compile__(_env) do\n    quote do\n" +
            "      def run_local, do: x(1)\n      def attr, do: @a\n      def uattr, do: unquote(@a)\n    end\n  end\nend\n"
    }
}
