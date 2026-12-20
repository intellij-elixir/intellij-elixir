defprotocol GotoImplementationProtocol do
  def perform(value)
end

defimpl GotoImplementationProtocol, for: Atom do
  def perform(_value), do: :ok
end

defmodule Caller do
  alias GotoImplementationProtocol, as: SC

  def call(x), do: S<caret>C.perform(x)
end
