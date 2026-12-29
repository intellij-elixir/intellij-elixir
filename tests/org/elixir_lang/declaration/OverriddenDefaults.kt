package org.elixir_lang.declaration

import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import org.elixir_lang.documentation.addCompiledSource

/** Functions whose default arguments declare arities that another definition of the module replaces. */
internal object OverriddenDefaults {
    /** `Gaps.f/1` enters the first definition, `f/2` the second and `f/3` the third, under the first's docs. */
    val GAPS = """
        defmodule Gaps do
          @doc "Of the first."
          def f(a, b \\ 1, c \\ 2), do: {:three, a, b, c}
          defoverridable f: 2, f: 3

          @doc "Of two."
          def f(x, y), do: {:two, x, y}
          def f(x, y, z), do: {:three, x, y, z}
        end
    """.trimIndent() + "\n"

    /** `Items.insert/1` is its own, and `insert/2` the one the `use` injects. */
    val ITEMS = """
        defmodule Inserting do
          defmacro __using__(_) do
            quote do
              @doc "Of the use."
              def insert(struct, opts \\ []), do: {struct, opts}

              defoverridable insert: 1, insert: 2
            end
          end
        end

        defmodule Items do
          use Inserting

          @doc "Of its own."
          def insert(only), do: only
        end
    """.trimIndent() + "\n"

    /** A module whose `calls/0` is [call]. */
    fun caller(call: String): String = "defmodule Caller do\n  def calls, do: $call\nend\n"

    /** Where a module the caller calls is: in the project, or compiled, with its source attached or without. */
    enum class Place { PROJECT, COMPILED_WITH_SOURCE, COMPILED }

    /** Adds [GAPS] to [fixture] at [place]. */
    fun addGaps(fixture: CodeInsightTestFixture, place: Place) {
        when (place) {
            Place.PROJECT -> fixture.addFileToProject("gaps.ex", GAPS)
            Place.COMPILED_WITH_SOURCE -> fixture.addCompiledSource(GAPS)
            Place.COMPILED -> fixture.addCompiledSource(GAPS, sources = emptyList())
        }
    }
}
