defmodule FooTest do
  defstruct []
end

defprotocol Proto do
  def name(thing)
end

defimpl Proto, for: FooTest do
  def name(_thing), do: "foo"
end
