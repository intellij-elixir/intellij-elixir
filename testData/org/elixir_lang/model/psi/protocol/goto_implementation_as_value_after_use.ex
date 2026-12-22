defprotocol GotoImplementationProtocol do
  def perform(value)
end

defimpl GotoImplementationProtocol, for: Atom do
  def perform(_value), do: :ok
end

defmodule Caller do
  use GenServer
  alias GotoImplementationProtocol, as: S<caret>C

  def call(x), do: SC.perform(x)
end
