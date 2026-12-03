defmodule RaiseTest do
  use ExUnit.Case

  test "before" do
    assert true
  end

  raise "x"

  test "after" do
    assert true
  end
end
