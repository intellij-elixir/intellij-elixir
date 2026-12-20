defmodule UsagesViewFragment do
  @callback ru<caret>n(term) :: term
end

defmodule UsagesViewFragmentImpl do
  @behaviour UsagesViewFragment

  args = [quote(do: b)]
  def run(a, unquote_splicing(args)), do: a
  def run(x), do: x
end

defmodule UsagesViewFragmentOther do
  @behaviour UsagesViewFragment

  def run(x), do: {:other, x}
end
