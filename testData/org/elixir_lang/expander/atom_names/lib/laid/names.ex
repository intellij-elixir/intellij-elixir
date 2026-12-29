defmodule Laid.Paths do
  defmacro defpaths(name) do
    quote bind_quoted: [name: name] do
      def unquote(:"#{name}_path")(), do: "/#{unquote(name)}"
      def unquote(String.to_atom(Enum.join(["fetch", name], "_")))(), do: unquote(name)
    end
  end
end

defmodule Laid.Option do
  defmacro __using__(opts) do
    name = Keyword.fetch!(opts, :name)

    quote do
      def unquote(name)(), do: unquote(name)
    end
  end
end

defmodule Laid.WritesPlug do
  defmacro __using__(_opts) do
    quote do
      plug :from_quote
      defp from_quote(conn, _opts), do: conn
    end
  end
end

defmodule Laid.Names do
  use Laid.Option, name: :foo

  require Laid.Paths
  require Record

  Laid.Paths.defpaths(:book)
  Record.defrecord :user, name: nil

  def called, do: foo()
  def made, do: user(name: "a")
  def fetched, do: fetch_book()
end

defmodule Laid.UsesQuote do
  use Plug.Builder
  use Laid.WritesPlug

  def other, do: send(self(), :from_quote)
end
