defmodule BeamOnly.Before115 do
  @behaviour BeamOnly.Beh

  @impl true
  def perform(x), do: x

  @impl true
  def documented(x), do: x
end
