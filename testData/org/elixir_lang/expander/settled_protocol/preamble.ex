defprotocol P do
  def f(x)
end

defprotocol Q.P do
  def f(x)
end

defprotocol R.P do
  def f(x)
end

defprotocol Q.R.P do
  def f(x)
end

defmodule Here do
  defstruct []
end

defmodule There do
  defstruct []
end

