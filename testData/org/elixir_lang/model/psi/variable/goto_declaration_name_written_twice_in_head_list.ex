defmodule Pairs do
  def same([{:eq, elem}, {:ins, elem} | rest]), do: {el<caret>em, rest}
end
