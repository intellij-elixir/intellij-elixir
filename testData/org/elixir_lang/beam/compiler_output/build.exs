# A module that writes its own `behaviour_info/1`, as a module with no `@callback` may, and calls it, so its `.beam`'s
# debug info lists it among the module's definitions; and an Erlang module that writes its own.
#
# Run from the repository root, naming the directory to write into; the checked-in beams were compiled with
# Elixir 1.20.4 on Erlang/OTP 29:
#
#     mise exec -- elixir testData/org/elixir_lang/beam/compiler_output/build.exs testData/org/elixir_lang/beam/compiler_output/ebin
source = """
defmodule OwnBehaviourInfo do
  def behaviour_info(:callbacks), do: [run: 0]
  def behaviour_info(_), do: :undefined

  def callbacks, do: behaviour_info(:callbacks)
end
"""

[{module, binary}] = Code.compile_string(source)
File.write!(Path.join(hd(System.argv()), "#{module}.beam"), binary)

forms =
  for form <- [
        "-module(own_behaviour_info).",
        "-export([behaviour_info/1]).",
        "behaviour_info(callbacks) -> [{run, 0}]; behaviour_info(_) -> undefined."
      ] do
    {:ok, tokens, _} = form |> String.to_charlist() |> :erl_scan.string()
    {:ok, parsed} = :erl_parse.parse_form(tokens)
    parsed
  end

{:ok, erlang_module, erlang_binary} = :compile.forms(forms)
File.write!(Path.join(hd(System.argv()), "#{erlang_module}.beam"), erlang_binary)
