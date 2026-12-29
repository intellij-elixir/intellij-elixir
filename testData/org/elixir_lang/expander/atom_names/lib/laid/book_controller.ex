defmodule Laid.BookController do
  use DemoWeb, :controller

  plug :load_book when action in [:show]

  action_fallback :fallback

  def show(conn, _params), do: render(conn, :show)

  def fallback(conn, _error), do: conn

  defp load_book(conn, _opts), do: conn
end
