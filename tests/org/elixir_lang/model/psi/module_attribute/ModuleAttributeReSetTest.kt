package org.elixir_lang.model.psi.module_attribute

import org.elixir_lang.heex.reference.HeexHostTestCase
import org.elixir_lang.model.psi.MarkedSource
import org.elixir_lang.model.psi.assertNoNavigation
import org.elixir_lang.model.psi.assertNoRenameTarget
import org.elixir_lang.model.psi.assertRenames
import org.elixir_lang.model.psi.assertUsageView

/** An attribute a body writes more than once is one attribute, so Rename and Find Usages take every write and read of it. */
class ModuleAttributeReSetTest : HeexHostTestCase() {
    // --- In a module ---
    fun testRenameOfTwoWrites() = myFixture.assertRenames(LIMITS)

    fun testUsageViewFromTheFirstWrite() = myFixture.assertUsageView(
        MarkedSource(
            """
            defmodule Limits do
              @limit 10
              def small, do: @«limit»

              @«limit» 100
              def large, do: @«limit»
            end
            """.trimIndent()
        ),
        carets = listOf("@li<caret>mit 10\n", "small, do: @li<caret>mit")
    )

    fun testUsageViewFromTheSecondWrite() = myFixture.assertUsageView(
        MarkedSource(
            """
            defmodule Limits do
              @«limit» 10
              def small, do: @«limit»

              @limit 100
              def large, do: @«limit»
            end
            """.trimIndent()
        ),
        carets = listOf("@li<caret>mit 100\n", "large, do: @li<caret>mit")
    )

    fun testRenameTakesAReadAboveEveryWrite() = myFixture.assertRenames(READ_ABOVE)

    fun testAReadAboveEveryWriteHasNoRenameTarget() = myFixture.assertNoRenameTarget(READ_ABOVE.text, "early, do: @li<caret>mit")

    fun testRenameTakesAReadByKeyAndAReadInTheNextWrite() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Keyed do
              @«limit» [a: 1]
              def key, do: @«limit»[:a]
              @«limit» Keyword.put(@«limit», :b, 2)
              def both, do: @«limit»
              def pattern(@«limit»), do: :ok
            end
            """.trimIndent()
        )
    )

    fun testRenameTakesAWriteInAnIf() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Extends do
              @«limit» [:gzip]

              if Code.ensure_loaded?(:zstd) do
                @«limit» [:zstd | @«limit»]
              end

              def all, do: @«limit»
            end
            """.trimIndent()
        )
    )

    // --- Around a quote ---
    fun testRenameTakesAReadAQuoteIsGiven() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Given do
              @«limit» [5]

              defmacro __using__(_) do
                quote bind_quoted: [value: @«limit»] do
                  def bound, do: unquote(value)
                end
              end

              defmacro spliced do
                quote do
                  [unquote_splicing(@«limit»)]
                end
              end

              @«limit» [6]
              def limit, do: @«limit»
            end
            """.trimIndent()
        )
    )

    fun testRenameLeavesTheAttributeAQuoteWrites() = myFixture.assertRenames(QUOTE_WRITES, "", "1", "2")

    fun testAReadAboveTheWriteOfItsQuoteNavigatesNowhere() =
        myFixture.assertNoNavigation(QUOTE_WRITES.text, "values = @li<caret>mit", "built, do: @li<caret>mit")

    fun testAReadAboveTheWriteOfItsQuoteHasNoRenameTarget() =
        myFixture.assertNoRenameTarget(QUOTE_WRITES.text, "values = @li<caret>mit", "built, do: @li<caret>mit")

    fun testRenameLeavesTheAttributeAUsingWrites() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Used do
              @«limit» 1

              defmacro __using__(_) do
                quote do
                  @«1:limit» 2
                  def injected, do: @«1:limit»
                end
              end

              def own, do: @«limit»
            end
            """.trimIndent()
        ),
        "",
        "1"
    )

    /** Which modules a `quote` lands in isn't asked. */
    fun testRenameOfAUsingsAttributeLeavesTheUsingModulesRead() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Lib do
              defmacro __using__(_) do
                quote do
                  @«limit» 2
                  def injected, do: @«limit»
                end
              end
            end

            defmodule User do
              use Lib
              def read, do: @limit
            end
            """.trimIndent()
        ),
        carets = listOf("@li<caret>mit 2", "read, do: @li<caret>mit")
    )

    fun testRenameLeavesAReadOfTheValueAUseGives() = myFixture.assertRenames(
        MarkedSource(
            """
            $LIB

            defmodule User do
              use Lib
              def given, do: @limit
              @«limit» 2
              def own, do: @«limit»
            end
            """.trimIndent()
        )
    )

    fun testRenameLeavesANestedModulesReadOfTheValueAUseGives() = myFixture.assertRenames(
        MarkedSource(
            """
            $LIB

            defmodule User do
              @«limit» 5
              def own, do: @«limit»

              defmodule Inner do
                use Lib
                def given, do: @limit
              end
            end
            """.trimIndent()
        )
    )

    fun testRenameTakesAReadInAQuoteInsideAnUnquote() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Built do
              defmacro build(names) do
                quote do
                  @«limit» 1

                  unquote(
                    for name <- names do
                      quote do
                        def unquote(name)(), do: @«limit»
                      end
                    end
                  )
                end
              end
            end
            """.trimIndent()
        ),
        carets = listOf("@li<caret>mit 1")
    )

    fun testRenameTakesAReadInAQuoteTheModuleRuns() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Iso do
              @«limit» ?-

              [match, read] =
                quote do
                  [<<y, @«limit», m>>, {y, m, @«limit»}]
                end

              def parse(unquote(match)), do: unquote(read)

              @«limit» ?:
              def later, do: @«limit»
            end
            """.trimIndent()
        )
    )

    fun testRenameTakesAReadInAPrivateMacrosQuote() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Mint do
              @«limit» 1

              defmacrop above(x) do
                quote do
                  unquote(x) > @«limit»
                end
              end

              def one(x), do: above(x)

              @«limit» 2
              def two(x), do: above(x)
            end
            """.trimIndent()
        )
    )

    /** Which modules a `quote` lands in isn't asked. */
    fun testRenameTakesAReadInAPublicMacrosQuote() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Reads do
              @«limit» 1

              defmacro read do
                quote do
                  @«limit»
                end
              end
            end
            """.trimIndent()
        ),
        carets = listOf("@li<caret>mit 1")
    )

    // --- In bodies side by side ---
    fun testRenameInAModuleCreateBody() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Creates do
              @«limit» 5

              Module.create(
                Creates.Made,
                quote do
                  @«1:limit» 7
                  def limit, do: @«1:limit»
                  @«1:limit» 8
                  def later, do: @«1:limit»
                end,
                Macro.Env.location(__ENV__)
              )

              def limit, do: @«limit»
            end
            """.trimIndent()
        ),
        "",
        "1"
    )

    fun testRenameInAnImplementation() = myFixture.assertRenames(
        MarkedSource(
            """
            defprotocol Proto do
              def limit(x)
            end

            defmodule Implements do
              @«limit» 1
              def early, do: @«limit»

              defimpl Proto do
                @«1:limit» 2
                def limit(_), do: @«1:limit» + other()
                @«1:limit» 3
                def other, do: @«1:limit»
              end
            end
            """.trimIndent()
        ),
        "",
        "1"
    )

    fun testRenameStaysInItsModule() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Outer do
              @«limit» 1

              defmodule Inner do
                @«1:limit» 2
                def inner, do: @«1:limit»
              end

              def outer, do: @«limit»
            end

            defmodule Second do
              @«2:limit» 3
              def second, do: @«2:limit»
            end
            """.trimIndent()
        ),
        "",
        "1",
        "2"
    )

    fun testRenameTakesANestedModulesReadAboveItsWrite() = myFixture.assertRenames(NESTED_ABOVE, "", "1")

    fun testANestedModulesReadAboveItsWriteNavigatesNowhere() =
        myFixture.assertNoNavigation(NESTED_ABOVE.text, "above, do: @li<caret>mit")

    fun testANestedModulesReadAboveItsWriteHasNoRenameTarget() =
        myFixture.assertNoRenameTarget(NESTED_ABOVE.text, "above, do: @li<caret>mit")

    fun testRenameTakesANestedModulesReadInItsOneWrite() = myFixture.assertRenames(NESTED_IN_ITS_WRITE)

    fun testUsageViewTakesANestedModulesReadInItsOneWrite() = myFixture.assertUsageView(NESTED_IN_ITS_WRITE)

    fun testRenameTakesTheReadOfANestedModuleThatWritesNone() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Outer do
              @«limit» 1

              defmodule Inner do
                def inner, do: @«limit»
              end

              def own, do: @«limit»
              @«limit» 2
            end
            """.trimIndent()
        )
    )

    fun testRenameLeavesTheAttributeANestedModuleSetsByACall() = myFixture.assertRenames(NESTED_CALLS)

    fun testAReadOfTheAttributeANestedModuleSetsByACallNavigatesNowhere() =
        myFixture.assertNoNavigation(NESTED_CALLS.text, *NESTED_CALL_READS)

    fun testAReadOfTheAttributeANestedModuleSetsByACallHasNoRenameTarget() =
        myFixture.assertNoRenameTarget(NESTED_CALLS.text, *NESTED_CALL_READS)

    fun testRenameLeavesTheAttributeTheUseOfANestedModuleAboveRegisters() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Lib do
              defmacro __using__(_) do
                quote do
                  Module.register_attribute(__MODULE__, :limit, accumulate: true)
                end
              end
            end

            defmodule Outer do
              defmodule Inner do
                use Lib
                def registered, do: @limit
              end

              @«limit» 1
              def own, do: @«limit»
            end
            """.trimIndent()
        )
    )

    fun testRenameLeavesTheAttributeTheUseOfANestedModulePuts() = myFixture.assertRenames(NESTED_USE_PUTS)

    fun testUsageViewLeavesTheAttributeTheUseOfANestedModulePuts() = myFixture.assertUsageView(NESTED_USE_PUTS)

    fun testAReadOfTheAttributeTheUseOfANestedModulePutsNavigatesNowhere() =
        myFixture.assertNoNavigation(NESTED_USE_PUTS.text, "inner, do: @st<caret>ep", "matched, do: @st<caret>ep")

    fun testAReadOfTheAttributeTheUseOfANestedModulePutsHasNoRenameTarget() =
        myFixture.assertNoRenameTarget(NESTED_USE_PUTS.text, "inner, do: @st<caret>ep", "matched, do: @st<caret>ep")

    fun testRenameLeavesTheAttributeANestedModulePutsInAMatch() = myFixture.assertRenames(NESTED_MATCH_PUTS)

    fun testUsageViewLeavesTheAttributeANestedModulePutsInAMatch() = myFixture.assertUsageView(NESTED_MATCH_PUTS)

    fun testAReadOfTheAttributeANestedModulePutsInAMatchNavigatesNowhere() =
        myFixture.assertNoNavigation(NESTED_MATCH_PUTS.text, "inner, do: @st<caret>ep")

    fun testAReadOfTheAttributeANestedModulePutsInAMatchHasNoRenameTarget() =
        myFixture.assertNoRenameTarget(NESTED_MATCH_PUTS.text, "inner, do: @st<caret>ep")

    fun testRenameTakesTheReadOfANestedModuleWhoseOwnBodySetsNone() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Outer do
              @«limit» 1

              defmodule Inner do
                def put, do: Module.put_attribute(__MODULE__, :limit, 2)

                defmacro __using__(_) do
                  quote do
                    Module.put_attribute(__MODULE__, :limit, 3)
                  end
                end

                def inner, do: @«limit»
              end
            end
            """.trimIndent()
        )
    )

    // --- What is no attribute ---
    fun testRenameLeavesAnAssignAndADocumentationExample() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Page do
              @doc $DOC
              Reads the limit.

                  iex> @limit
                  5
              $DOC
              @«limit» 5

              def render(assigns) do
                ~H'''
                <p title={@limit}>{@limit}</p>
                '''
              end

              def limit, do: @«limit»
            end
            """.trimIndent()
        )
    )

    // --- The atoms ---
    fun testRenameTakesARegister() = myFixture.assertRenames(STEPS)

    fun testUsageViewTakesARegister() = myFixture.assertUsageView(
        MarkedSource(
            """
            defmodule Steps do
              Module.register_attribute(__MODULE__, :«step», accumulate: true)

              @step :fetch
              @«step» :store
              def steps, do: @«step»
            end
            """.trimIndent()
        ),
        carets = listOf("@st<caret>ep :fetch")
    )

    fun testARegistersAtomHasNoRenameTarget() = myFixture.assertNoRenameTarget(STEPS.text, ":st<caret>ep,")

    fun testRenameTakesARegisterInAnIf() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Steps do
              if true do
                Module.register_attribute(__MODULE__, :«~step», accumulate: true)
              end

              @«step» :fetch
              def steps, do: @«step»
            end
            """.trimIndent()
        )
    )

    fun testRenameTakesARegisterOfAQuotedAtom() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Steps do
              Module.register_attribute(__MODULE__, :"«~step»", accumulate: true)
              @«step» :fetch
              def steps, do: @«step»
            end
            """.trimIndent()
        )
    )

    fun testRenameTakesARegisterThatPersists() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Steps do
              Module.register_attribute(__MODULE__, :«~step», persist: true)
              @«step» :fetch
            end
            """.trimIndent()
        )
    )

    fun testRenameTakesAPut() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Mode do
              @«mode» :dev
              if System.get_env("CI"), do: Module.put_attribute(__MODULE__, :«~mode», :ci)
              def mode, do: @«mode»
            end
            """.trimIndent()
        )
    )

    fun testRenameTakesAPipedPut() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Mode do
              @«mode» :dev
              __MODULE__ |> Module.put_attribute(:«~mode», :ci)
              def mode, do: @«mode»
            end
            """.trimIndent()
        )
    )

    fun testRenameTakesAPutToAParenthesizedModule() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Mode do
              @«mode» :dev
              Module.put_attribute((__MODULE__), :«~mode», :ci)
              def mode, do: @«mode»
            end
            """.trimIndent()
        )
    )

    fun testRenameTakesTheAtomsInAQuote() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Registers do
              defmacro __using__(_) do
                quote do
                  Module.register_attribute(__MODULE__, :«~limit», accumulate: true)
                  Module.put_attribute(__MODULE__, :«~limit», 1)
                  @«limit» 2
                  def limits, do: @«limit»
                end
              end
            end
            """.trimIndent()
        )
    )

    fun testRenameTakesParenthesizedAtoms() = myFixture.assertRenames(PARENTHESIZED_ATOMS)

    fun testUsageViewTakesParenthesizedAtoms() = myFixture.assertUsageView(PARENTHESIZED_ATOMS)

    fun testRenameTakesARegisterInAMatch() = myFixture.assertRenames(MATCHED_REGISTER)

    fun testUsageViewTakesARegisterInAMatch() = myFixture.assertUsageView(MATCHED_REGISTER)

    fun testRenameLeavesAnotherModulesAtom() = myFixture.assertRenames(
        MarkedSource(
            """
            defmodule Registers do
              @«limit» 1

              defmacro __using__(_) do
                quote do
                  Module.register_attribute(__MODULE__, :limit, accumulate: true)
                end
              end

              Module.put_attribute(Other, :limit, 3)
              def own, do: @«limit»
            end
            """.trimIndent()
        )
    )

    private companion object {
        const val DOC = "\"\"\""

        /** Nested modules that set their own `@limit` with no `@limit` of theirs, above and below the outer module's. */
        val NESTED_CALLS = MarkedSource(
            """
            defmodule Outer do
              defmodule RegistersAbove do
                Module.register_attribute(__MODULE__, :limit, accumulate: true)
                def registers_above, do: @limit
              end

              defmodule PutsAbove do
                Module.put_attribute(__MODULE__, :limit, 2)
                def puts_above, do: @limit
              end

              @«limit» 1

              defmodule RegistersBelow do
                Module.register_attribute(__MODULE__, :limit, accumulate: true)
                def registers_below, do: @limit
              end

              defmodule PutsBelow do
                Module.put_attribute(__MODULE__, :limit, 2)
                def puts_below, do: @limit
              end

              defmodule PipesBelow do
                __MODULE__ |> Module.put_attribute(:limit, 2)
                def pipes_below, do: @limit
              end

              def own, do: @«limit»
            end
            """.trimIndent()
        )
        val NESTED_CALL_READS = listOf("registers_above", "puts_above", "registers_below", "puts_below", "pipes_below")
            .map { "$it, do: @li<caret>mit" }
            .toTypedArray()

        /** Nested modules whose `use` puts their `@step`, below the outer module's. */
        val NESTED_USE_PUTS = MarkedSource(
            """
            defmodule Sets do
              defmacro __using__(_) do
                quote do
                  Module.put_attribute(__MODULE__, :step, 5)
                end
              end
            end

            defmodule SetsInAMatch do
              defmacro __using__(_) do
                quote do
                  :ok = Module.put_attribute(__MODULE__, :step, 5)
                end
              end
            end

            defmodule Outer do
              @«=step» 1

              defmodule Inner do
                use Sets
                def inner, do: @step
              end

              defmodule Matched do
                use SetsInAMatch
                def matched, do: @step
              end

              def outer, do: @«step»
            end
            """.trimIndent()
        )

        /** A nested module that puts its `@step` in a match, below the outer module's. */
        val NESTED_MATCH_PUTS = MarkedSource(
            """
            defmodule Outer do
              @«=step» 1

              defmodule Inner do
                :ok = Module.put_attribute(__MODULE__, :step, 5)
                def inner, do: @step
              end

              def outer, do: @«step»
            end
            """.trimIndent()
        )

        val PARENTHESIZED_ATOMS = MarkedSource(
            """
            defmodule Steps do
              Module.register_attribute(__MODULE__, (:«~step»), persist: true)
              Module.register_attribute(__MODULE__, ((:«~step»)), persist: true)
              @«=step» 1
              Module.put_attribute(__MODULE__, (:«~step»), 2)
              Module.put_attribute(__MODULE__, ((:«~step»)), 3)
              __MODULE__ |> Module.put_attribute((:«~step»), 4)
              def step, do: @«step»
            end
            """.trimIndent()
        )

        val MATCHED_REGISTER = MarkedSource(
            """
            defmodule Steps do
              :ok = Module.register_attribute(__MODULE__, :«~step», accumulate: true)
              @«=step» 1
              def step, do: @«step»
            end
            """.trimIndent()
        )

        /** A module whose `use` writes `@limit` in the module that has it. */
        const val LIB = """defmodule Lib do
              defmacro __using__(_) do
                quote do
                  @limit 1
                end
              end
            end"""

        val LIMITS = MarkedSource(
            """
            defmodule Limits do
              @«limit» 10
              def small, do: @«limit»

              @«limit» 100
              def large, do: @«limit»
            end
            """.trimIndent()
        )

        val READ_ABOVE = MarkedSource(
            """
            defmodule Above do
              def early, do: @«~limit»
              @«limit» 1
              def late, do: @«limit»
            end
            """.trimIndent()
        )

        val QUOTE_WRITES = MarkedSource(
            """
            defmodule Stack do
              @«limit» 1

              defmacro push(x) do
                quote do
                  if values = @«1~limit» do
                    @«1:limit» [unquote(x) | values]
                  end
                end
              end

              defmacro build do
                quote do
                  def built, do: @«2~limit»
                  @«2:limit» nil
                end
              end

              def own, do: @«limit»
            end
            """.trimIndent()
        )

        /** A nested module whose one `@limit` reads the value it has put, below an outer module's `@limit`. */
        val NESTED_IN_ITS_WRITE = MarkedSource(
            """
            defmodule Outer do
              @limit 10
              def outer, do: @limit

              defmodule Inner do
                Module.put_attribute(__MODULE__, :«~limit», 5)
                @«=limit» @«limit» + 1
                def inner, do: @«limit»
              end
            end
            """.trimIndent()
        )

        val NESTED_ABOVE = MarkedSource(
            """
            defmodule Outer do
              @«limit» 1
              def outer, do: @«limit»

              defmodule Inner do
                def above, do: @«1~limit»
                @«1:limit» 2
                def below, do: @«1:limit»
              end
            end
            """.trimIndent()
        )

        val STEPS = MarkedSource(
            """
            defmodule Steps do
              Module.register_attribute(__MODULE__, :«~step», accumulate: true)

              @«step» :fetch
              @«step» :store
              def steps, do: @«step»
            end
            """.trimIndent()
        )
    }
}
