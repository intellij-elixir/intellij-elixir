# The `.beam` file beside this is `elixirc typed.ex -o .` of it.
defmodule SourceOfCompiled.Typed do
  @typedoc "See `visible/1` and `hidden/1`."
  @type t :: term

  def visible(x), do: hidden(x)

  defp hidden(x), do: x
end
