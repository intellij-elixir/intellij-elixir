defmodule VariableUsages do
  def usage(function) do
    _ = %{(<caret>variable = function.()) => 1}
    IO.inspect(variable)
  end
end
