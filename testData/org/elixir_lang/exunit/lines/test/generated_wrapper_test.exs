defmodule GeneratedWrapperTest do
  defmodule InnerTest do
    use ExUnit.Case
    import Wrap

    check "generated" do
      assert true
    end
  end
end

defmodule UnwrappedGeneratedTest do
  use ExUnit.Case
  import Wrap

  check "unwrapped" do
    assert true
  end
end

defmodule BesideGeneratedTest do
  use ExUnit.Case

  test "beside" do
    assert true
  end
end
