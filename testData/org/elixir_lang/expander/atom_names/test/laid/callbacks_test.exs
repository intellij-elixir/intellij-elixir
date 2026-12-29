defmodule Laid.ConnCase do
  use ExUnit.CaseTemplate

  using do
    quote do
      import Laid.ConnCase
    end
  end

  def register_and_log_in_user(context), do: context
end

defmodule Laid.Callbacks do
  def remote(context), do: context
end

defmodule Laid.CallbacksTest do
  use Laid.ConnCase

  setup_all :once
  setup :register_and_log_in_user
  setup :one
  setup [:two, :three]
  setup {Laid.Callbacks, :remote}

  describe "books" do
    setup :create_book

    test "lists", %{} do
      assert true
    end
  end

  defp once(context), do: context
  defp one(context), do: context
  defp two(context), do: context
  defp three(context), do: context
  defp create_book(context), do: context
end
