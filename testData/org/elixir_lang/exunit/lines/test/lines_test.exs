defmodule LinesTest do
  use ExUnit.Case
  import Wrap

  test "plain" do
    assert true
  end

  describe "group" do
    test "inside" do
      assert true
    end
  end

  describe "empty" do
  end

  for n <- [1, 2] do
    test "gen #{n}" do
      assert unquote(n) > 0
    end
  end

  check "wrapped" do
    assert true
  end

  property "prop" do
    :ok
  end

  test "one", do: assert(true); test "two", do: assert(true)
end
