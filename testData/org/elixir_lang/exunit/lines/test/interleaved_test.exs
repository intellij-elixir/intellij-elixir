defmodule OuterTest do
  use ExUnit.Case

  test "outer before" do
    assert true
  end

  defmodule InnerTest do
    use ExUnit.Case

    test "inner" do
      assert true
    end
  end

  test "outer after" do
    assert true
  end
end
