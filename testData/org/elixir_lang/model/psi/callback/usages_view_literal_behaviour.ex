defmodule UsagesViewLiteralBehaviour do
  @callback per<caret>form() :: any
end

defmodule UsagesViewLiteralImpl do
  @behaviour UsagesViewLiteralBehaviour

  def perform, do: :ok
end

defmodule UsagesViewLiteralOther do
  @behaviour UsagesViewLiteralBehaviour

  def perform, do: :other
end
