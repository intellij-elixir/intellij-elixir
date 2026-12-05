defmodule Hook do
  defmacro __before_compile__(_env) do
    quote do
      defmodule Helper do
        def helper, do: :ok
      end
    end
  end
end

defmodule HookedTest do
  use ExUnit.Case
  @before_compile Hook

  test "hooked" do
    assert true
  end
end
