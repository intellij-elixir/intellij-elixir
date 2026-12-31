package org.elixir_lang.inlay_hints

import com.intellij.codeInsight.hints.declarative.InlayHintsProvider
import com.intellij.codeInsight.hints.declarative.PsiPointerInlayActionNavigationHandler
import com.intellij.codeInsight.hints.declarative.PsiPointerInlayActionPayload
import com.intellij.codeInsight.hints.declarative.SymbolPointerInlayActionPayload
import com.intellij.codeInsight.hints.declarative.impl.DeclarativeInlayHintsPassFactory
import com.intellij.openapi.application.ReadAction
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.expanderAnswersChanged
import org.elixir_lang.declaration.expanderFlagOn
import org.elixir_lang.junit.HANG_LIMIT
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.junit.read
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.language_level.elixir
import org.elixir_lang.model.psi.module.ModuleSymbol
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import java.util.concurrent.Callable

@Suppress("UnstableApiUsage")
class ModuleAttributeValueHintsProviderTest : InlayHintsTestCase() {
    override val providerId = "elixir.module.attribute.value"

    override fun provider(): InlayHintsProvider = ModuleAttributeValueHintsProvider()

    override fun tearDown() {
        try {
            ElixirLanguageLevelResolver.overrideLanguageLevel(project, null)
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    fun testItIsOnByDefault() = assertRegistered(enabledByDefault = true)

    fun testALiteralShowsAsWritten() = assertHints(
        """
        defmodule Timeouts do
          @timeout 5000
          @m Foo
          @config [key: 1]
          @atom :a
          @map %{a: "b"}

          def timeout, do: @timeout/*<# 5000 #>*/
          def new, do: %@m/*<# Foo #>*/{}
          def key, do: @config/*<# [key: 1] #>*/[:key]
          def atom, do: @atom/*<# :a #>*/
          def map, do: @map/*<# %{a: "b"} #>*/
        end
        """
    )

    /** With Run the expander on, a value that isn't a literal shows as `inspect/1` writes the value it reads. */
    fun testWhatIsNotALiteralShowsItsValueOnlyWithTheExpander() = assertExpanderHints(
        """
        defmodule Values do
          @negative -1
          @sigil ~w(a b)
          @sum 1 + 2
          @map Map.put(%{}, :a, 1)
          @capture &String.upcase/1
          @range 1..3
          @float 1 / 4

          def negative, do: @negative/*<# -1 #>*/
          def sigil, do: @sigil/*<# ["a", "b"] #>*/
          def sum, do: @sum/*<# 3 #>*/
          def map, do: @map/*<# %{a: 1} #>*/
          def capture, do: @capture/*<# &String.upcase/1 #>*/
          def range, do: @range/*<# 1..3 #>*/
          def float, do: @float/*<# 0.25 #>*/
        end
        """
    )

    /** A value the expansion doesn't know, as where the module doesn't compile or reads its environment, shows nothing. */
    fun testAnUnknownValueShowsNothing() = assertHints(
        """
        defmodule Unknown do
          @call f(1)

          def call, do: @call
        end

        defmodule Environment do
          @home System.get_env("HOME")

          def home, do: @home
        end
        """
    )

    fun testAMapWithAKeyStillWithoutItsValueShowsNothing() = assertHints(
        """
        defmodule Unfinished do
          @map %{a: 1, b: }

          def map, do: @map
        end
        """
    )

    fun testAnUpdateWithAKeyStillWithoutItsValueShowsNothing() = assertHints(
        """
        defmodule Unfinished do
          @map Map.new(a: 0, b: 0)
          @updated %{@map | a: 1, b: }

          def updated, do: @updated
        end
        """
    )

    fun testAnAccumulatingAttributeShowsItsValueOnlyWithTheExpander() = assertExpanderHints(
        """
        defmodule Values do
          Module.register_attribute(__MODULE__, :acc, accumulate: true)
          @acc 1

          def acc, do: @acc/*<# [1] #>*/
          def sum, do: Enum.sum(@acc/*<# [1] #>*/)
          def bound, do: (x = @acc/*<# [1] #>*/; x)
          def call, do: length(@acc/*<# [1] #>*/)
        end
        """
    )

    fun testAnAttributeAPipedCallRegistersToAccumulateShowsItsValueOnlyWithTheExpander() = assertExpanderHints(
        """
        defmodule Values do
          __MODULE__ |> Module.register_attribute(:acc, accumulate: true)
          @acc 1

          def acc, do: @acc/*<# [1] #>*/
        end
        """
    )

    fun testARegistrationInABlockAccumulates() = assertAccumulates(
        REGISTRATION,
        "for _ <- [1], do: $REGISTRATION",
        "if true, do: $REGISTRATION",
        "unless false, do: $REGISTRATION",
        "case 1 do\n    1 -> $REGISTRATION\n  end"
    )

    fun testARegistrationInAnExpressionAccumulates() = assertAccumulates(
        ":ok = $REGISTRATION",
        "_ = $REGISTRATION",
        "[ok: $REGISTRATION]",
        "{:ok, $REGISTRATION}",
        "List.wrap($REGISTRATION)",
        "true && $REGISTRATION",
        "if $REGISTRATION, do: :ok",
        "unless $REGISTRATION, do: :ok",
        "case $REGISTRATION do\n    _ -> :ok\n  end",
        "@done $REGISTRATION",
        "$REGISTRATION |> List.wrap()"
    )

    /** Elixir gives `[2, 1]`: the expander reads no value here, and `2` alone would be wrong. */
    fun testARegistrationInAnInterpolationOrAWithShowsNothing() =
        assertEach(arrayOf("\"#{$REGISTRATION}\"", "with :ok <- $REGISTRATION, do: :ok")) {
            assertHints(valuesBelow(it, "2").replace(INLAY, ""))
        }

    fun testARegistrationInAnExpressionAUseInjectsAccumulates() =
        assertExpanderHints(valuesBelowUse(":ok = $REGISTRATION", "[2, 1]"))

    fun testARegistrationInAFunctionAUseInjectsAccumulatesNothing() =
        assertHints(valuesBelowUse("def register, do: $REGISTRATION", "2"))

    fun testARegistrationOfAParenthesizedAtomAccumulates() =
        assertAccumulates("Module.register_attribute(__MODULE__, (:acc), accumulate: true)")

    fun testARegistrationTheBodyDoesNotRunAccumulatesNothing() = assertAccumulatesNothing(
        "def register, do: $REGISTRATION",
        "_ = quote do: $REGISTRATION",
        "defmodule Nested do\n    :ok = $REGISTRATION\n  end"
    )

    fun testARegistrationBelowTheReadAccumulatesNothing() = assertHints(
        """
        defmodule Values do
          @acc 1
          @acc 2

          def acc, do: @acc/*<# 2 #>*/
          :ok = $REGISTRATION
        end
        """
    )

    fun testARegistrationOfAnotherKindAccumulatesNothing() = assertAccumulatesNothing(
        ":ok = Module.register_attribute(__MODULE__, :acc, accumulate: false)",
        ":ok = Module.register_attribute(__MODULE__, :other, accumulate: true)"
    )

    /** Elixir gives `[2, 1]`: the capture's `&1` names the attribute, which is not read. */
    fun testARegistrationThroughACaptureIsNotSeen() =
        assertAccumulatesNothing("Enum.each([:acc], &Module.register_attribute(__MODULE__, &1, accumulate: true))")

    fun testAReadInANestedModuleShowsNoValueOfAnOuterAccumulatingAttribute() = assertExpanderHints(
        """
        defmodule Outer do
          Module.register_attribute(__MODULE__, :step, accumulate: true)
          @step :a
          @step :b

          defmodule Inner do
            def step, do: @step/*<# nil #>*/
          end
        end
        """
    )

    /** `Inner`'s `@limit` is the one its `use` writes, which `Outer` registers nothing of. */
    fun testAnAttributeTheUseOfANestedModuleWritesShowsItsValue() = assertHints(
        """
        defmodule Plain do
          defmacro __using__(_) do
            quote do
              @limit 10
            end
          end
        end

        defmodule Outer do
          Module.register_attribute(__MODULE__, :limit, accumulate: true)

          defmodule Inner do
            use Plain

            def limit, do: @limit/*<# 10 #>*/
          end
        end
        """
    )

    /** `Inner` has its own `@step`, and `Using`, whose `use` registers and writes one, its own `@limit`. */
    fun testAnAccumulatingAttributeOfANestedModuleShowsItsValueOnlyWithTheExpander() = assertExpanderHints(
        """
        defmodule Registers do
          defmacro __using__(_) do
            quote do
              Module.register_attribute(__MODULE__, :limit, accumulate: true)
              @limit 1
            end
          end
        end

        defmodule Outer do
          @step :b
          @limit 5

          defmodule Inner do
            Module.register_attribute(__MODULE__, :step, accumulate: true)

            def step, do: @step/*<# [] #>*/
          end

          defmodule Using do
            use Registers

            def limit, do: @limit/*<# [1] #>*/
          end
        end
        """
    )

    /** A literal shows as written, even where the expander reads another value. */
    fun testALiteralShowsAsWrittenWhereTheExpanderReadsAnother() = assertHints(
        """
        defmodule Put do
          @x 1
          Module.put_attribute(__MODULE__, :x, 3)

          def x, do: @x/*<# 1 #>*/
        end
        """
    )

    /** A read logged once per value of a `for` shows its value only where every one agrees. */
    fun testAReadLoggedWithOneValueShowsIt() = assertExpanderHints(
        """
        defmodule Each do
          for name <- [:a, :b] do
            @value 1 + 2
            def unquote(name)(), do: @value/*<# 3 #>*/
          end
        end
        """
    )

    fun testAReadLoggedWithTwoValuesShowsNothing() = assertHints(
        """
        defmodule Each do
          for {name, value} <- [a: 1, b: 2] do
            @value value
            def unquote(name)(), do: @value
          end
        end
        """
    )

    fun testAReadInTheModuleBodyShowsItsValueOnlyWithTheExpander() = assertExpanderHints(
        """
        defmodule Body do
          @a 1 + 1
          @b @a/*<# 2 #>*/ + 1

          def b, do: @b/*<# 3 #>*/
        end
        """
    )

    fun testALongValueIsCutToThirtyNineCharactersAndAnEllipsis() {
        val shown = "\"" + "a".repeat(38) + Typography.ellipsis

        assertExpanderHints(longValue("\"a\" <> \"${"a".repeat(49)}\"", shown.take(30), shown.drop(30)))
    }

    fun testADeclarationShowsNothing() = assertHints(
        """
        defmodule Declared do
          @timeout 5000
          @timeout 6000
          @timeout(7000)
        end
        """
    )

    fun testAQuotedLiteralAcrossLinesShowsNothing() = assertHints(
        """
        defmodule Multiline do
          @heredoc ${"\"\"\""}
          text
          ${"\"\"\""}
          @charlist 'a
          b'
          @atom :"a
          b"

          def heredoc, do: @heredoc
          def charlist, do: @charlist
          def atom, do: @atom
        end
        """
    )

    fun testSpacesInQuotedContentsShowAsWritten() = assertHints(
        """
        defmodule Spaced do
          @string "x   y"
          @atom :"a   b"

          def string, do: @string/*<# "x   y" #>*/
          def atom, do: @atom/*<# :"a   b" #>*/
        end
        """
    )

    fun testFortyCharactersShowInFull() {
        val value = "\"" + "a".repeat(38) + "\""

        assertLongValueShows(value, value.take(30), value.drop(30))
    }

    fun testFortyOneCharactersShowThirtyNineAndAnEllipsis() {
        val value = "\"" + "a".repeat(39) + "\""
        val shown = value.take(39) + Typography.ellipsis

        assertLongValueShows(value, shown.take(30), shown.drop(30))
    }

    /** The platform cuts a text node by UTF-16 length, so a character outside the BMP counts twice. */
    fun testCharactersOutsideTheBmpAreNotCut() {
        val value = "\"" + "\uD835\uDC9C".repeat(16) + "\""

        assertLongValueShows(value, value.take(29), value.drop(29))
    }

    fun testAMultiLineListShowsOnOneLineWithoutComments() = assertHints(
        """
        defmodule Listed do
          @list [
            # first
            1,
            2 # second
          ]

          def list, do: @list/*<# [ 1, 2 ] #>*/
        end
        """
    )

    fun testForShowsItsModule() = assertHints(
        """
        defimpl Inspect, for: Tuple do
          def inspect(_, _), do: @for/*<# Tuple #>*/
          def module, do: @(for)/*<# Tuple #>*/
        end
        """
    )

    fun testForWithoutForShowsTheEnclosingModule() = assertHints(
        """
        defmodule Outer do
          defimpl Inspect do
            def inspect(_, _), do: @for/*<# Outer #>*/
          end
        end
        """
    )

    fun testForAsAnOperandShowsItsModule() = assertHints(
        """
        defimpl Inspect, for: Tuple do
          def inspect(term, _) do
            if term == @for/*<# Tuple #>*/ do
              "{}"
            end
          end
        end
        """
    )

    fun testForWithAForListShowsNothing() = assertHints(
        """
        defimpl Inspect, for: [Tuple, List] do
          def inspect(_, _), do: @for
        end
        """
    )

    fun testForOfAVariableShowsNothing() = assertHints(
        """
        for target <- [Tuple, List] do
          defimpl Inspect, for: target do
            def inspect(_, _), do: @for
          end
        end
        """
    )

    fun testForOfAnUnquoteFragmentShowsNothing() = assertHints(
        """
        for target <- [Tuple, List] do
          defimpl Inspect, for: unquote(target) do
            def inspect(_, _), do: @for
          end
        end
        """
    )

    fun testForOfAnAtomShowsItsModuleAsElixirWritesIt() = assertHints(
        """
        defimpl Inspect, for: :"target name" do
          def inspect(_, _), do: @for/*<# :"target name" #>*/
        end

        defimpl Inspect, for: :"Elixir.Target Name" do
          def inspect(_, _), do: @for/*<# :"Elixir.Target Name" #>*/
        end

        defimpl Inspect, for: :queue do
          def inspect(_, _), do: @for/*<# :queue #>*/
        end

        defimpl Inspect, for: :"Elixir.Tuple" do
          def inspect(_, _), do: @for/*<# Tuple #>*/
        end
        """
    )

    fun testProtocolShowsItsProtocol() = assertHints(
        """
        defimpl Inspect, for: Tuple do
          def inspect(_, _), do: @protocol/*<# Inspect #>*/
          def protocol, do: @(protocol)/*<# Inspect #>*/
        end
        """
    )

    fun testEveryWayToWriteAReadShows() = assertHints(
        """
        defmodule Timeouts do
          @timeout 5000

          def one, do: @timeout/*<# 5000 #>*/
          def two, do: @ timeout/*<# 5000 #>*/
          def three, do: @(timeout)/*<# 5000 #>*/
          def four, do: @timeout()/*<# 5000 #>*/
        end
        """
    )

    /** A read in a `quote` reads the module the code is injected into, so its value isn't known here. */
    fun testAReadInAQuoteShowsNothing() = assertHints(
        """
        defmodule Lib do
          @timeout 5000

          defmacro __using__(_) do
            quote do
              def timeout, do: @timeout
            end
          end
        end
        """
    )

    fun testAnUnquotedReadInAQuoteShowsItsValue() = assertHints(
        """
        defmodule Lib do
          @timeout 5000

          defmacro __using__(_) do
            quote do
              def timeout, do: unquote(@timeout/*<# 5000 #>*/)
            end
          end
        end
        """
    )

    fun testAnUnquotedReadInAQuoteShowsTheValueOutsideTheQuote() = assertHints(
        """
        defmodule Lib do
          @timeout 5000

          defmacro build do
            quote do
              @timeout 6000
              def timeout, do: unquote(@timeout/*<# 5000 #>*/)
            end
          end
        end
        """
    )

    fun testAnUnquotedReadInAQuoteShowsTheValueItsUnquoteSets() = assertHints(
        """
        defmodule Lib do
          @timeout 5000

          quote do
            @timeout 7000

            unquote(
              if true do
                @timeout 6000
                @timeout/*<# 6000 #>*/
              end
            )
          end
        end
        """
    )

    fun testReadsOfTheMicroSignShow() = assertMicroSignReadsShow("1.14.0")

    fun testReadsOfTheMicroSignShowBefore1_14() = assertMicroSignReadsShow("1.13.0")

    fun testAReadOpensItsDeclaration() = eachExpander {
        assertOpensDeclaration(
            """
            defmodule Timeouts do
              @timeout 5000

              def timeout, do: @timeout
            end
            """,
            "@timeout 5000",
        )
    }

    fun testAValueOpensItsDeclaration() {
        enableExpander(module, testRootDisposable)

        assertOpensDeclaration(
            """
            defmodule Sums do
              @sum 1 + 2

              def sum, do: @sum
            end
            """,
            "@sum 1 + 2",
        )
    }

    /** An accumulating attribute has no one declaration to open. */
    fun testAnAccumulatingValueOpensNothing() {
        enableExpander(module, testRootDisposable)

        assertEquals(
            TextNode("[1]", null),
            onlyNode(
                """
                defmodule Values do
                  Module.register_attribute(__MODULE__, :acc, accumulate: true)
                  @acc 1

                  def acc, do: @acc
                end
                """
            )
        )
    }

    /** Once the expander's answers change, an open editor's hints are collected again, though no PSI changed. */
    fun testAChangeOfTheExpandersAnswersCollectsHintsAgain() {
        enableExpander(module, testRootDisposable)
        myFixture.configureByText("test.ex", "defmodule Sums do\n  @sum 1 + 2\n\n  def sum, do: @sum\nend\n")
        myFixture.doHighlighting()

        val factory = DeclarativeInlayHintsPassFactory()
        // The factory asserts a background thread.
        fun collects(): Boolean =
            onPooledThread(HANG_LIMIT.inWholeMilliseconds) {
                read { factory.createHighlightingPass(myFixture.file, myFixture.editor) != null }
            }

        assertFalse("collected again with nothing changed", collects())
        expanderAnswersChanged(project, "a test")
        assertTrue("not collected again once the expander's answers changed", collects())
    }

    fun testForOpensItsModule() = assertOpensModule(
        """
        defmodule Target do
        end

        defimpl Inspect, for: Target do
          def inspect(_, _), do: @for
        end
        """,
        "Target"
    )

    fun testProtocolOpensItsProtocol() = assertOpensModule(
        """
        defprotocol Describe do
          def describe(term)
        end

        defimpl Describe, for: Tuple do
          def describe(_), do: @protocol
        end
        """,
        "Describe"
    )

    fun testAnUnresolvedForOpensNothing() = eachExpander {
        assertEquals(
            TextNode("Missing.Module", null),
            onlyNode(
                """
                defimpl Inspect, for: Missing.Module do
                  def inspect(_, _), do: @for
                end
                """
            )
        )
    }

    /** Asserts the one hint over [text] opens the declaration written [declaration]. */
    private fun assertOpensDeclaration(text: String, declaration: String) {
        val actionData = onlyNode(text).actionData!!

        assertEquals(PsiPointerInlayActionNavigationHandler.HANDLER_ID, actionData.handlerId)
        assertEquals(
            declaration,
            ReadAction.nonBlocking(Callable {
                ((actionData.payload as PsiPointerInlayActionPayload).pointer.element as AtUnqualifiedNoParenthesesCall<*>).text
            }).executeSynchronously()
        )
    }

    private fun assertOpensModule(text: String, module: String) = eachExpander {
        val node = onlyNode(text)
        val actionData = node.actionData!!

        assertEquals(module, node.text)
        assertEquals(SymbolNavigationHandler.HANDLER_ID, actionData.handlerId)
        assertEquals(
            module,
            ReadAction.nonBlocking(Callable {
                ((actionData.payload as SymbolPointerInlayActionPayload).pointer.dereference() as ModuleSymbol).moduleName
            }).executeSynchronously()
        )
    }

    /** Asserts the provider gives the hints [on] marks with the expander on, and none of them with it off. */
    private fun assertExpanderHints(on: String) = eachExpander {
        doTestProvider("test.ex", (if (expanderFlagOn()) on else on.replace(INLAY, "")).trimIndent(), provider())
    }

    /** Asserts a read below each of [registrations] and two writes shows both values, only with the expander on. */
    private fun assertAccumulates(vararg registrations: String) =
        assertEach(registrations) { assertExpanderHints(valuesBelow(it, "[2, 1]")) }

    /** Asserts a read below each of [registrations] and two writes shows the second's value. */
    private fun assertAccumulatesNothing(vararg registrations: String) =
        assertEach(registrations) { assertHints(valuesBelow(it, "2")) }

    /** [check] of each of [registrations], so one that fails hides no other. */
    private fun assertEach(registrations: Array<out String>, check: (String) -> Unit) {
        val failures = registrations.mapNotNull { registration ->
            runCatching { check(registration) }.exceptionOrNull()?.let { "$registration: $it" }
        }

        assertEquals("", failures.joinToString("\n"))
    }

    private fun valuesBelow(registration: String, hint: String) =
        "defmodule Values do\n  $registration\n  @acc 1\n  @acc 2\n\n  def acc, do: @acc/*<# $hint #>*/\nend"

    /** [valuesBelow] a `use` that injects [injected]. */
    private fun valuesBelowUse(injected: String, hint: String) =
        "defmodule Registers do\n  defmacro __using__(_) do\n    quote do\n      $injected\n    end\n  end\nend\n\n" +
            valuesBelow("use Registers", hint)

    /** Asserts a read of an attribute set to [value] shows as the text [nodes]. */
    private fun assertLongValueShows(value: String, vararg nodes: String) = assertHints(longValue(value, *nodes))

    /** A read of an attribute set to [value], marked to show as the text [nodes]. */
    private fun longValue(value: String, vararg nodes: String) =
        """
        defmodule Long do
          @long $value

          def long, do: @long/*<# ${nodes.joinToString("|")} #>*/
        end
        """

    /** Asserts reads of the micro sign show at Elixir [version]. */
    private fun assertMicroSignReadsShow(version: String) {
        ElixirLanguageLevelResolver.overrideLanguageLevel(project, elixir(version))

        assertHints(
            "defmodule Timeouts do\n  @µ 5000\n\n  def one, do: @µ/*<# 5000 #>*/\n  def two, do: @µ/*<# 5000 #>*/\nend\n"
        )
    }

    /** The one text node of the one hint over [text]. */
    private fun onlyNode(text: String): TextNode {
        myFixture.configureByText("test.ex", text.trimIndent())

        return textNodes().single().single()
    }
}

/** A call that registers `@acc` to accumulate. */
private const val REGISTRATION = "Module.register_attribute(__MODULE__, :acc, accumulate: true)"

/** A hint as a test's text marks it. */
private val INLAY = Regex("""/\*<#.*?#>\*/""")
