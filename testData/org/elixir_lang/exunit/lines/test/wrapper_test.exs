defmodule WrapperTest do
  defmodule InnerTest do
    use ExUnit.Case

    test "wrapped" do
      assert true
    end
  end
end
