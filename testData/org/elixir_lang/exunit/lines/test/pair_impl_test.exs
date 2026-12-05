defprotocol PairProto do
  def f(x)
end

defimpl PairProto, for: Atom do
  def f(x), do: x

  defmodule OneTest do
    use ExUnit.Case

    test "pair one" do
      assert true
    end
  end

  defmodule OtherTest do
    use ExUnit.Case

    test "pair other" do
      assert true
    end
  end
end
