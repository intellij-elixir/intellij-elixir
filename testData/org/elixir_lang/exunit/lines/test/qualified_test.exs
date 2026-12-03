defmodule QualifiedTest do
  use ExUnit.Case
  require Wrap

  Wrap.check "wrapped" do
    assert true
  end

  ExUnit.Case.test "qualified" do
    assert true
  end

  ExUnit.Case.describe "qualified group" do
    test "inside" do
      assert true
    end
  end
end

Module.create(
  CreatedTest,
  quote do
  end,
  Macro.Env.location(__ENV__)
)
