package org.elixir_lang.expander

/**
 * The struct other modules build `%A{}` from where `A` stops, or overrides or deletes its struct, after its `defstruct`:
 * the fields `defstruct` gave are an error at a `%A{}` that compiles.
 */
class StructOverrideTest : ExpanderTestCase() {
    fun testAStructThatMayHaveChangedGivesNoFields() {
        val level = legLevel()
        val present = CASES.mapNotNull { (name, code) ->
            val file = Expander.expandFile(lower(code, level), Env.empty(level, legKernel), level, legExports, legStructs, NO_APP_ENV)
            val struct = LoadedModules.struct(file.modules.single { it.module == "Elixir.A" })

            name.takeIf { struct is ModuleStruct.Present }
        }

        // A macro called in a body whose code isn't known: to doubt each such body would cost every Ecto schema its struct.
        assertEquals(listOf("override by a macro in a body whose code isn't known"), present)
    }

    private companion object {
        const val RECV = "(:erlang.send(:erlang.self(), :decline); receive do :decline -> false after 0 -> false end)"
        const val STOP = "  if $RECV do\n    defmacro f, do: 1\n  end\n  def f, do: 2\n"
        const val OVERRIDE = "  defoverridable __struct__: 0, __struct__: 1\n  def __struct__, do: %{__struct__: __MODULE__, y: 1}\n" +
            "  def __struct__(kv), do: Enum.reduce(kv, __struct__(), fn {k, v}, s -> %{s | k => v} end)\n"

        val CASES = listOf(
            "later clause" to "defmodule A do\n  defstruct [:x]\n${STOP}end",
            "stacktrace" to "defmodule A do\n  defstruct [:x]\n  if $RECV do\n    def g, do: __STACKTRACE__\n  end\nend",
            "override, followed" to "defmodule A do\n  defstruct [:x]\n${OVERRIDE}end",
            "override behind an unfollowed if" to "defmodule A do\n  defstruct [:x]\n  if not $RECV do\n${OVERRIDE}  end\nend",
            "override after a stop" to "defmodule A do\n  defstruct [:x]\n$STOP${OVERRIDE}end",
            "deleted after a stop" to "defmodule A do\n  defstruct [:x]\n$STOP" +
                "  Module.delete_definition(__MODULE__, {:__struct__, 0})\n  Module.delete_definition(__MODULE__, {:__struct__, 1})\nend",
            "override after a stop in the body's expansion" to "defmodule Z do\n  defstruct [:x]\n${OVERRIDE}end\n" +
                "defmodule A do\n  defstruct [:x]\n  @one %Z{y: 1}\n  def one, do: @one\n${OVERRIDE}end",
            "override by a callback after a stop" to "defmodule H do\n  defmacro __before_compile__(_) do\n    quote do\n${OVERRIDE}    end\n  end\nend\n" +
                "defmodule A do\n  @before_compile H\n  defstruct [:x]\n${STOP}end",
            "override by a callback" to "defmodule H do\n  defmacro __before_compile__(_) do\n    quote do\n${OVERRIDE}    end\n  end\nend\n" +
                "defmodule A do\n  @before_compile H\n  defstruct [:x]\nend",
            "override through Code.eval_quoted" to "defmodule A do\n  defstruct [:x]\n" +
                "  Code.eval_quoted(quote do\n$OVERRIDE  end, [], __ENV__)\nend",
            "override by a function not followed" to "defmodule G do\n  def go(env) do\n    $RECV\n    Code.eval_quoted(quote do\n$OVERRIDE    end, [], env)\n  end\nend\n" +
                "defmodule A do\n  defstruct [:x]\n  G.go(__ENV__)\nend",
            "override by a function not followed, in the last callback" to "defmodule G do\n  def go(env) do\n    $RECV\n" +
                "    Code.eval_quoted(quote do\n$OVERRIDE    end, [], env)\n  end\nend\n" +
                "defmodule H do\n  defmacro __before_compile__(_), do: quote(do: G.go(__ENV__))\nend\n" +
                "defmodule A do\n  @before_compile H\n  defstruct [:x]\nend",
            "override after a nested module's stop, in the last callback" to "defmodule H do\n  defmacro __before_compile__(_) do\n    quote do\n" +
                "      defmodule N do\n$STOP      end\n$OVERRIDE    end\n  end\nend\n" +
                "defmodule A do\n  @before_compile H\n  defstruct [:x]\nend",
            "override by a macro in a body whose code isn't known" to "defmodule M do\n  defmacro give do\n" +
                "    Module.eval_quoted(__CALLER__.module, quote do\n$OVERRIDE    end)\n    :ok\n  end\nend\n" +
                "defmodule A do\n  require M\n  defstruct [:x]\n  body = if $RECV, do: nil, else: quote(do: M.give())\n  def g, do: unquote(body)\nend",
            "override past a stop in a body the last callback defines" to "defmodule M do\n  defmacro stop(), do: if($RECV, do: nil, else: :ok)\n" +
                "  defmacro give do\n    Module.eval_quoted(__CALLER__.module, quote do\n$OVERRIDE    end)\n    :ok\n  end\nend\n" +
                "defmodule H do\n  defmacro __before_compile__(_) do\n    quote do\n      require M\n      def g do\n        M.stop()\n        M.give()\n      end\n    end\n  end\nend\n" +
                "defmodule A do\n  @before_compile H\n  defstruct [:x]\nend",
            "deleted behind an unfollowed if" to "defmodule A do\n  defstruct [:x]\n  if not $RECV do\n" +
                "    Module.delete_definition(__MODULE__, {:__struct__, 0})\n    Module.delete_definition(__MODULE__, {:__struct__, 1})\n  end\nend",
        )
    }
}
