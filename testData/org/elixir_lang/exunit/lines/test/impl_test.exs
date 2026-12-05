defprotocol ImplProto do
  def f(x)
end

defimpl ImplProto, for: [Atom, Integer] do
  def f(x), do: x

  defmodule InnerTest do
    use ExUnit.Case

    test "impl inner" do
      assert true
    end
  end
end

defmodule ImplOtherTest do
  use ExUnit.Case

  test "impl other" do
    assert true
  end
end
