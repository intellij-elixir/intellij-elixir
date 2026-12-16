defmodule Walker do
  @moduledoc "Walks lists."

  @doc "Walks `list` into `acc`."
  def walk([], acc), do: acc
  def walk([head | tail], acc \\ []), do: walk(tail, [head | acc])
end
