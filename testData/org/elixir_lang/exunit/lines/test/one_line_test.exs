defmodule OneLineTest do
  use ExUnit.Case

  defmodule Helper do def name, do: :ok end; test "a", do: assert(true)
  x = 1; test "b", do: assert(true)
end
