package org.elixir_lang.inspection

/** What a remote call of each private definition says, in `P`, in a file of its own. */
internal object PrivateRemoteCalls {
    const val P =
        "defmodule P do\n  def prim(a), do: a\n  defp priv(a, b), do: {a, b}\n  def mixed(a), do: a\n" +
            "  defp mixed(a, b, c), do: {a, b, c}\n  defp dflt(a, b \\\\ 1), do: {a, b}\n  defmacrop mac(a), do: a\n" +
            "  defguardp grd(a) when a > 0\n  defp zero, do: 0\n  defp alone_zz(a, b, c), do: {a, b, c}\nend\n"

    /** `P`'s own functions, which call its `priv/2` remotely too. */
    const val OWN_CALLS =
        "defmodule P do\n  def prim(a), do: a\n  defp priv(a, b), do: {a, b}\n  def named(x), do: P.priv(x, 1)\n" +
            "  def written(x) do\n    __MODULE__.priv x, 1\n  end\n  def captured, do: &__MODULE__.priv/2\nend\n"

    const val USED =
        "defmodule Injects do\n  defmacro __using__(_) do\n    quote do\n      defp injected(a), do: a\n    end\n  end\nend\n\n" +
            "defmodule U do\n  use Injects\nend\n"

    const val CALLBACK =
        "defmodule CB do\n  @callback priv(a :: term, b :: term) :: term\n  defp priv(a, b), do: {a, b}\nend\n"

    /** The message for a remote call of [definition], private, a name and arity, after [hint], what the compiler adds. */
    fun message(definition: String, hint: String = "."): String =
        "Only resolves to invalid results$hint $definition exists, but it's private"

    const val NEAR_PRIV = ". Did you mean: prim/1?"

    fun caller(call: String): String = "defmodule Caller do\n  def run do\n    $call\n  end\nend\n"
}
