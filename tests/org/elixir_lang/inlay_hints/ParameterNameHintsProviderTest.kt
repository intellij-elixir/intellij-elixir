package org.elixir_lang.inlay_hints

import com.intellij.codeInsight.hints.InlayGroup
import com.intellij.codeInsight.hints.declarative.InlayHintsProvider
import com.intellij.codeInsight.hints.declarative.InlayHintsProviderExtensionBean
import org.elixir_lang.declaration.OverriddenDefaults
import org.elixir_lang.declaration.QuotedGreet
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.documentation.addCompiledSource
import org.elixir_lang.expander.ExpanderSourceRows.withBeamLibrary
import org.elixir_lang.intellij_elixir.Quoter
import java.io.File
import kotlin.time.Duration.Companion.seconds

@Suppress("UnstableApiUsage")
class ParameterNameHintsProviderTest : InlayHintsTestCase() {
    override val providerId = "elixir.parameter.name"

    override fun provider(): InlayHintsProvider = ParameterNameHintsProvider()

    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
    }

    fun testItIsOnByDefault() = assertRegistered(enabledByDefault = true)

    fun testItIsAParameterHint() =
        assertEquals(InlayGroup.PARAMETERS_GROUP, InlayHintsProviderExtensionBean.EP.extensionList.single { it.providerId == providerId }.group)

    // Positions

    fun testEachPositionalArgumentIsNamed() = assertHints(definer("f(/*<# first: #>*/x, /*<# second: #>*/y)"))

    /** A name belongs to the argument after it, so a soft wrap before the argument takes the name along. */
    fun testANameStaysWithItsArgument() {
        assertHints(definer("f(first, /*<# second: #>*/x)"))

        assertFalse(myFixture.editor.inlayModel.getInlineElementsInRange(0, myFixture.editor.document.textLength).single().isRelatedToPrecedingText)
    }

    fun testADefaultIsStripped() = assertHints(definer("h(/*<# a: #>*/w, /*<# b: #>*/x, /*<# c: #>*/y)"))

    /** Elixir fills the last defaults first, so `h(x, y)` binds `a` and `c`. */
    fun testAnArgumentIsNamedByTheParameterTheDefaultsLeave() = assertHints(definer("h(/*<# a: #>*/x, /*<# c: #>*/y)"))

    /** A default a later clause declares is still a default (Elixir warns), so `m(x, y)` binds `a` and `c`. */
    fun testAnArgumentIsNamedByADefaultALaterClauseDeclares() = assertHints(
        """
        defmodule Definer do
          def m(a, b, c), do: {a, b, c}
          def m(a, b \\ 0, c), do: {a, b, c}

          def calls(x, y), do: m(/*<# a: #>*/x, /*<# c: #>*/y)
        end
        """
    )

    fun testAPipedArgumentIsNamedByTheParameterAfterTheOneThePipeFills() =
        assertHints(definer("x |> f(/*<# second: #>*/y)"))

    fun testAPipedCallWithSecondaryArgumentsNamesItsPrimaryArgumentsAtTheirPositions() =
        assertHints(definer("x |> g(/*<# a: #>*/y)(z)"))

    fun testADoBlockIsNotNamed() = assertHints(definer("f(/*<# first: #>*/x) do\n      :ok\n    end"))

    fun testATrailingKeywordListIsNotNamed() = assertHints(definer("f(/*<# first: #>*/x, second: y)"))

    fun testNoArgumentIsNamedAfterASplice() =
        assertHints(definer("quote do\n      f(unquote_splicing(/*<# expr: #>*/xs), y)\n    end"))

    /** How many parameters a head's splice gives is not known from its text, so no argument's parameter is. */
    fun testNoArgumentIsNamedInACallOfAHeadThatSplices() =
        assertHints(
            """
            defmodule Spliced do
              for rest <- [[quote(do: b), quote(do: c)]] do
                def f(a, unquote_splicing(/*<# expr: #>*/rest), last), do: {a, last}
              end

              def calls(x, y, z, w), do: f(x, y, z, w)
            end
            """
        )

    fun testNoArgumentIsNamedInAPipedSplice() =
        assertHints(definer("quote do\n      x |> f(unquote_splicing(/*<# expr: #>*/xs))\n    end"))

    fun testACallAtAnArityNoSignatureHasIsNotNamed() = assertHints(definer("f(x)"))

    fun testAPipedCallPastTheLastParameterIsNotNamed() = assertHints(definer("x |> f(y, z)"))

    /** `two/2` and `two/3`'s defaults both cover arity 2, so which one is called is not known. */
    fun testACallWithTwoSignaturesAtItsArityIsNotNamed() = assertHints(definer("two(x, y)"))

    /** `greet_all/2` starts with the call's name but is not what `greet(x, y)` calls. */
    fun testAFunctionWhoseNameOnlyStartsWithTheCallsIsNotCalled() = assertHints(
        """
        defmodule Greeter do
          def greet(name, greeting), do: {name, greeting}
          def greet_all(names, greeting), do: {names, greeting}

          def calls(x, y), do: greet(/*<# name: #>*/x, /*<# greeting: #>*/y)
        end
        """
    )

    // Names

    fun testAnArgumentWhoseTextIsTheNameIsNotNamed() = assertHints(definer("f(first, /*<# second: #>*/y)"))

    fun testAnArgumentInParenthesesWhoseTextIsTheNameIsNotNamed() =
        assertHints(definer("f((first), /*<# second: #>*/(y)) + f(((first)), /*<# second: #>*/((y)))"))

    fun testAnUnderscoreIsNotNamed() = assertHints(definer("u(x, /*<# b: #>*/y)"))

    /** Elixir records `_ignored` as `ignored`. */
    fun testAnUnderscoredNameIsNamedWithoutItsUnderscore() = assertHints(definer("v(/*<# ignored: #>*/x, /*<# b: #>*/y)"))

    /** Elixir records two tuple patterns as `arg1` and `arg2`, and that is the name Parameter Info shows. */
    fun testAnElixirGuessedNameIsNamed() = assertHints(definer("t(/*<# arg1: #>*/x, /*<# arg2: #>*/y)"))

    /** The name a pattern binds is what Elixir records. */
    fun testAPatternIsNamedByTheNameItBinds() = assertHints(definer("p(/*<# map: #>*/x, /*<# list: #>*/y)"))

    /** A head an unquote fragment writes, whose parameters aren't known, has names the plugin made up, so none is shown. */
    fun testAPlacedHeadWithUnknownParametersIsNotNamed() = assertHints(
        """
        defmodule Placed do
          args = [{:x, [], nil}]
          def unquote(:f)(unquote_splicing(/*<# expr: #>*/args)), do: :ok

          def calls(y), do: f(y)
        end
        """
    )

    /** `use Application` defines `stop/1` at `def stop(_state)`, which only the expander finds. */
    fun testAPlacedHeadIsNamedByItsOwnNamesWithTheExpanderOn() {
        enableExpander(module, testRootDisposable)

        doTestProvider(
            "test.ex",
            """
            defmodule Placed do
              use Application

              def calls(x), do: stop(/*<# state: #>*/x)
            end
            """.trimIndent(),
            provider(),
        )
    }

    fun testAFunctionAUseWritesWithADefaultIsNamedAtEachArity() = assertInjectedHints()

    fun testAFunctionAUseWritesWithADefaultIsNamedAtEachArityWithNoSource() = assertInjectedHints(source = false)

    /** The arity the default adds stays the `use`'s, and is one function with the user's `insert/2`. */
    fun testAFunctionOverADefaultIsNamedAtEachArity() = assertInjectedHints(INSERT_OVERRIDE)

    fun testAFunctionOverADefaultIsNamedAtEachArityWithNoSource() = assertInjectedHints(INSERT_OVERRIDE, source = false)

    /** The user's `f/2` is a function of its own, between the two arities left of the `use`'s. */
    fun testAFunctionBetweenTheAritiesOfAnotherIsNamedByItsOwnNames() = assertGapHints()

    fun testAFunctionBetweenTheAritiesOfAnotherIsNamedByItsOwnNamesWithNoSource() = assertGapHints(source = false)

    fun testACompiledFunctionBetweenTheAritiesOfAnotherIsNamedByItsOwnNames() {
        myFixture.addCompiledSource(
            "defmodule Gaps do\n  def f(a, b \\\\ 1, c \\\\ 2), do: {a, b, c}\n  defoverridable f: 2, f: 3\n" +
                "  def f(x, y), do: {x, y}\n  def f(x, y, z), do: {x, y, z}\nend",
            emptyList(),
        )
        myFixture.configureByText("test.ex", "defmodule Calling do\n  def calls(p, q, r), do: {Gaps.f(p), Gaps.f(p, q), Gaps.f(p, q, r)}\nend")

        assertEquals(listOf("a:", "x:", "y:", "a:", "b:", "c:"), textNodes().map { hint -> hint.joinToString("") { it.text } })
    }

    /** Each finished call is named by the one definition that takes its arity. */
    fun testAFunctionOverAUsesDefaultIsNamedByItsOwnNames() {
        disableExpander(testRootDisposable)
        assertProjectHints()
    }

    fun testAFunctionOverAUsesDefaultIsNamedByItsOwnNamesWithTheExpanderOn() {
        enableExpander(module, testRootDisposable)
        assertProjectHints()
    }

    /** One head a `quote` writes for two modules is one signature, so a call in the `quote` is named by it. */
    fun testAHeadTwoModulesInjectIsNamedWhereTheFirstDefinesAnotherArityWithTheExpanderOn() =
        assertHintsInQuote(first = QuotedGreet.OTHER_ARITY)

    fun testAHeadTwoModulesInjectIsNamedWhereTheSecondDefinesAnotherArityWithTheExpanderOn() =
        assertHintsInQuote(second = QuotedGreet.OTHER_ARITY)

    fun testAHeadTwoModulesInjectIsNamedWhereTheFirstWritesAClauseAboveItsUseWithTheExpanderOn() =
        assertHintsInQuote(first = QuotedGreet.CLAUSE, ownFirst = true)

    fun testAHeadTwoModulesInjectIsNamedWhereTheSecondWritesAClauseAboveItsUseWithTheExpanderOn() =
        assertHintsInQuote(second = QuotedGreet.CLAUSE, ownFirst = true)

    /** The call calls the function of one module and the other's default, whose names differ. */
    fun testACallOfADefaultThatOneOfTwoModulesOverridesIsNotNamedWithTheExpanderOn() =
        assertHintsInQuote(first = QuotedGreet.OVERRIDE, greet = QuotedGreet.OVERRIDABLE, expected = emptyList())

    fun testACallOfADefaultThatTheOtherOfTwoModulesOverridesIsNotNamedWithTheExpanderOn() =
        assertHintsInQuote(second = QuotedGreet.OVERRIDE, greet = QuotedGreet.OVERRIDABLE, expected = emptyList())

    private fun assertHintsInQuote(
        first: String = "",
        second: String = "",
        greet: String = QuotedGreet.ONE_ARITY,
        ownFirst: Boolean = false,
        expected: List<String> = listOf("name:"),
    ) {
        enableExpander(module, testRootDisposable)
        QuotedGreet.addInjecting(myFixture, first, second, ownFirst)
        myFixture.configureByText("test.ex", QuotedGreet.quoted("greet(x)", greet))

        assertEquals(expected, textNodes().map { hint -> hint.joinToString("") { it.text } })
    }

    private fun assertProjectHints() {
        myFixture.addFileToProject("items.ex", OverriddenDefaults.ITEMS)
        myFixture.addFileToProject("gaps.ex", OverriddenDefaults.GAPS)

        assertEquals(
            listOf(
                "Items.insert(1)" to "only:",
                "Items.insert(1, 2)" to "struct: opts:",
                "Gaps.f(1)" to "a:",
                "Gaps.f(1, 2)" to "x: y:",
                "Gaps.f(1, 2, 3)" to "a: b: c:",
            ).joinToString("\n"),
            listOf("Items.insert(1)", "Items.insert(1, 2)", "Gaps.f(1)", "Gaps.f(1, 2)", "Gaps.f(1, 2, 3)").joinToString("\n") { call ->
                myFixture.configureByText("test.ex", OverriddenDefaults.caller(call))

                (call to textNodes().joinToString(" ") { hint -> hint.joinToString("") { it.text } }).toString()
            },
        )
    }

    private fun assertGapHints(source: Boolean = true) = assertEquals(
        listOf("a:", "x:", "y:", "a:", "b:", "c:"),
        injectedHints(
            "def f(a, b \\\\ 1, c \\\\ 2), do: {a, b, c}",
            "defoverridable f: 2, f: 3\n  def f(x, y), do: {x, y}\n  def f(x, y, z), do: {x, y, z}",
            "{f(p), f(p, q), f(p, q, r)}",
            source,
        ),
    )

    private fun assertInjectedHints(override: String = "", source: Boolean = true) = assertEquals(
        listOf("struct:", "struct:", "opts:"),
        injectedHints("def insert(struct, opts \\\\ []), do: {struct, opts}", override, "{insert(p), insert(p, q)}", source),
    )

    /** The hints of [calls] in a module with [override] over the [definition] a compiled `use` writes. */
    private fun injectedHints(definition: String, override: String, calls: String, source: Boolean): List<String> {
        val library = "defmodule Injecting do\n  defmacro __using__(_) do\n    quote do\n      $definition\n    end\n  end\nend"
        enableExpander(module, testRootDisposable)
        myFixture.addCompiledSource(library, if (source) listOf(library) else emptyList())
        myFixture.configureByText("test.ex", "defmodule Injected do\n  use Injecting\n  $override\n  def calls(p, q, r), do: $calls\nend")

        return textNodes().map { hint -> hint.joinToString("") { it.text } }
    }

    // Typespecs

    /** A typespec's calls are types, the head of `@spec` and `@callback` included, not calls of the module's functions. */
    fun testATypespecIsNotNamed() = assertHints(
        """
        defmodule Specced do
          @callback f(integer, atom) :: :ok
          @spec f(integer, atom) :: :ok
          def f(first, second), do: {first, second}

          @type t :: g(integer)
          def g(a), do: a
        end
        """
    )

    /** A bitstring segment's `size(8)` is one of its options, not a call of the module's `size/1`. */
    fun testABitstringSegmentOptionIsNotNamed() = assertHints(
        """
        defmodule Segmented do
          def size(n), do: n

          def calls(x), do: <<x::size(8)>>
        end
        """
    )

    /** Ecto's `assoc` in a join names an association; it calls no `assoc/2` the module defines. */
    fun testAnEctoJoinAssocIsNotNamed() = assertHints(
        """
        defmodule Joined do
          def assoc(struct, name), do: {struct, name}

          def calls(p), do: from(c in Comment, join: a in assoc(p, :author))
        end
        """
    )

    /** A macro as a segment's option is called, unlike a built-in option. */
    fun testASegmentMacroIsNamed() = assertHints(
        """
        defmodule Units do
          defmacro int(bits), do: quote(do: signed-size(unquote(/*<# expr: #>*/bits)))
        end

        defmodule Wire do
          import Units

          def encode(n), do: <<n::int(/*<# bits: #>*/8)>>
        end
        """
    )

    /** An `unquote` in a typespec is a call, not a type. */
    fun testAnUnquoteInATypespecIsNamed() = assertHints(
        """
        defmodule Quoted do
          defmacro typed(return) do
            quote do
              @spec f(integer) :: unquote(/*<# expr: #>*/return)
            end
          end
        end
        """
    )

    // Recorded names

    /** On OTP 27+, an Erlang module's `Docs` chunk names its parameters as Erlang writes them. */
    fun testAnErlangDocsChunkNameIsNamedAsErlangWritesIt() =
        assertCallerHints("inlay_hints/docs_named/ebin/docs_named.beam", ":docs_named.in(/*<# Item: #>*/x, /*<# Q1: #>*/y)")

    /** Without a `Docs` chunk, the names are the ones the stub reads from the function's spec. */
    fun testAnErlangStubNameIsNamed() =
        assertCallerHints("inlay_hints/spec_named/ebin/spec_named.beam", ":spec_named.in(/*<# item: #>*/x, /*<# q1: #>*/y)")

    /** `pattern({X}, Y)` has no spec, so the stub keeps its first clause, whose first parameter is no name. */
    fun testAnErlangStubPatternIsNotNamed() =
        assertCallerHints("beam/decompiler/erlang_signature/erlang_signature.beam", ":erlang_signature.pattern(x, /*<# y: #>*/y1)")

    fun testAnErlangStubUnderscoreIsNotNamed() =
        assertCallerHints("beam/decompiler/erlang_signature/erlang_signature.beam", ":erlang_signature.underscore(x, /*<# value: #>*/y)")

    /** An Elixir `.beam` with debug info and no `Docs` chunk is named by its decompiled head. */
    fun testAnElixirDebugInfoHeadIsNamed() =
        assertCallerHints("beam/generated_arguments/ebin/Elixir.DebugDefaults.beam", "DebugDefaults.snoc(/*<# q: #>*/a, /*<# x: #>*/b)")

    fun testAnElixirDocsChunkNameIsNamed() =
        assertCallerHints("beam/generated_arguments/ebin/Elixir.DocsDefaults.beam", "DocsDefaults.snoc(/*<# q: #>*/a, /*<# x: #>*/b)")

    /** With neither debug info nor `Docs`, the names are made up from the arity, and none is shown. */
    fun testGeneratedNamesAreNotNamed() =
        assertCallerHints("beam/generated_arguments/ebin/Elixir.NoNamesDefaults.beam", "NoNamesDefaults.d(a)")

    // Calls without parentheses

    fun testACallWithoutParenthesesIsNotNamed() =
        assertHints(
            """
            defmodule Caller do
              use GenServer

              def run(x) do
                if x do
                  IO.puts "x"
                end
              end
            end
            """
        )

    /** The same calls with parentheses are named, so the calls above resolve. */
    fun testTheSameCallsWithParenthesesAreNamed() =
        assertHints(
            """
            defmodule Caller do
              use(/*<# module: #>*/GenServer)

              def(/*<# call: #>*/parenthesised(x), do: x)

              def run(x) do
                if(/*<# condition: #>*/x, do: IO.puts(/*<# item: #>*/"x"))
              end
            end
            """
        )

    private fun definer(call: String) =
        """
        defmodule Definer do
          def f(first, second), do: {first, second}
          def g(a), do: fn b -> {a, b} end
          def h(a, b \\ 1, c, d \\ 2), do: {a, b, c, d}
          def two(a, b), do: {a, b}
          def two(a, b, c \\ 1), do: {a, b, c}
          def u(_, b), do: b
          def v(_ignored, b), do: b
          def t({a}, {b}), do: {a, b}
          def p(%{} = map, [_ | _] = list), do: {map, list}

          def calls(x, y, z, w, xs) do
            $call
          end
        end
        """

    /**
     * Asserts the hints of [call], written in a function body, with a library of only [beam], under
     * `testData/org/elixir_lang`, so no decompiled `.ex` beside it is read instead.
     */
    private fun assertCallerHints(beam: String, call: String) =
        withBeamLibrary(project, module, testRootDisposable, "parameter-name-hints", File("testData/org/elixir_lang", beam)) {
            assertHints(
                """
                defmodule Caller do
                  def run(x, y, a, b, y1) do
                    $call
                  end
                end
                """
            )
        }

    private companion object {
        const val INSERT_OVERRIDE = "defoverridable insert: 2\n  def insert(mine, mine2), do: {mine, mine2}"
    }
}
