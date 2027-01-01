package org.elixir_lang.model.psi.config

/** `Late`, whose macros and `use` the expander can't run, as each sends a message, and `LateAlias`, whose macro aliases `Other.Repo` too. */
internal const val LATE =
    "defmodule Late do\n  defmacro late do\n    send(self(), :late)\n    :ok\n  end\n\n" +
        "  defmacro late(arg) do\n    send(self(), :late)\n    arg\n  end\n\n" +
        "  defmacro __using__(_) do\n    send(self(), :late)\n    :ok\n  end\nend\n\n" +
        "defmodule LateAlias do\n  defmacro late do\n    send(self(), :late)\n" +
        "    {:alias, [], [{:__aliases__, [alias: false], [:Other, :Repo]}]}\n  end\nend\n"
