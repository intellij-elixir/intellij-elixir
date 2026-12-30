package org.elixir_lang.declaration

import com.intellij.testFramework.fixtures.CodeInsightTestFixture

/** A `quote` that writes `greet` and a use of it, which `First` and `Second` both inject. */
internal object QuotedGreet {
    /** An arity of `greet` that the `quote` doesn't write. */
    const val OTHER_ARITY = "def greet(name, title), do: {name, title}"

    const val ONE_ARITY = "def greet(name), do: name"

    /** A `greet` with a default, each of whose arities a module can override. */
    const val OVERRIDABLE = "def greet(name, title \\\\ nil), do: {name, title}\n      defoverridable greet: 1, greet: 2"

    /** An override of [OVERRIDABLE]'s lower arity. */
    const val OVERRIDE = "def greet(only), do: only"

    /** A clause of [ONE_ARITY]'s function that a module writes itself. */
    const val CLAUSE = "def greet(:admin), do: :admin"

    /** Adds `First` and `Second` to [fixture], with what each defines after its `use`, or before it where [ownFirst]. */
    fun addInjecting(fixture: CodeInsightTestFixture, first: String, second: String, ownFirst: Boolean = false) {
        for ((module, own) in listOf("First" to first, "Second" to second)) {
            val body = if (ownFirst) "$own\n  use Greets" else "use Greets\n  $own"
            fixture.addFileToProject("lib/${module.lowercase()}.ex", "defmodule $module do\n  $body\nend\n")
        }
    }

    /**
     * Adds `First` and `Second`, which each get a `greet(name)` from a macro of its own, and `Third`, which gets both, to
     * [fixture], each injected by the `quote`, which then writes no `greet`.
     */
    fun addSharing(fixture: CodeInsightTestFixture) {
        fixture.addFileToProject("lib/atoms.ex", injecting("Atoms", "def greet(name) when is_atom(name), do: name"))
        fixture.addFileToProject("lib/others.ex", injecting("Others", ONE_ARITY))
        for ((module, uses) in listOf("First" to "use Atoms", "Second" to "use Others", "Third" to "use Atoms\n  use Others")) {
            fixture.addFileToProject("lib/${module.lowercase()}.ex", "defmodule $module do\n  use Greets\n  $uses\nend\n")
        }
    }

    private fun injecting(module: String, greet: String): String =
        "defmodule $module do\n  defmacro __using__(_) do\n    quote do\n      $greet\n    end\n  end\nend\n"

    /** The module that writes the `quote`: [greet], and `run/1`, which is [run]. */
    fun quoted(run: String, greet: String = ONE_ARITY): String =
        "defmodule Greets do\n  defmacro __using__(_) do\n    quote do\n      $greet\n      def run(x), do: $run\n    end\n  end\nend\n"
}
