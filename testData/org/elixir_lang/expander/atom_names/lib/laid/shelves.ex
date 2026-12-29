defmodule Laid.Shelves do
  def fetch_dust(shelf), do: shelf
  def dust(shelf), do: shelf

  defmacro defpath(name) do
    quote do
      def unquote(:"#{name}_path")(), do: "/#{unquote(name)}"
    end
  end

  defmacro defcare(name) do
    quote bind_quoted: [name: name] do
      def care(shelf), do: Laid.Shelves.unquote(name)(shelf)
      def fetched(shelf), do: Laid.Shelves.unquote(String.to_atom(Enum.join(["fetch", name], "_")))(shelf)
    end
  end

  def polish(shelf, _cloth), do: shelf
end

defmodule :shelf do
  defmacro build do
    quote do
      def shelf, do: :built
    end
  end
end

defmodule Laid.Library do
  use Plug.Builder
  require Laid.Shelves

  plug :lend

  Laid.Shelves.defpath(:book)
  Laid.Shelves.defcare(:dust)

  @doc "Lends one."
  def lend(book), do: book

  @doc "Lends to a connection."
  def lend(conn, _opts), do: conn

  def path, do: book_path()

  for name <- [:lend] do
    def again(conn), do: {unquote(name)(conn, []), unquote(name)(conn)}
  end
end

defmodule Laid.Keeping do
  defmacro defapplied(name) do
    quote do
      def applied(shelf), do: apply(Laid.Shelves, unquote(name), [shelf])
    end
  end

  defmacro defheaped(name, rest) do
    quote do
      def heaped(shelf), do: apply(Laid.Shelves, unquote(name), [shelf | unquote(rest)])
    end
  end

  defmacro defpiled(name) do
    quote do
      def piled(shelf, rest), do: apply(Laid.Shelves, unquote(name), [shelf | rest])
    end
  end

  defmacro defread(name) do
    quote do
      def read(map), do: Map.unquote(name)(map)
    end
  end

  defmacro defshown(name) do
    quote do
      def shown(number), do: Integer.unquote(name)(number)
    end
  end

  defmacro defraw(name) do
    quote do
      def raw(map), do: :maps.unquote(name)(map)
    end
  end

  defmacro defrawapplied(name) do
    quote do
      def raw_applied(map), do: apply(:maps, unquote(name), [map])
    end
  end

  defmacro defended(name) do
    quote do
      def ended(ref), do: Process.unquote(name)(ref)
    end
  end

  defmacro defcounted(name) do
    quote do
      def counted(list), do: unquote(name)(list)
    end
  end

  defmacro defcaptured(name) do
    quote do
      def captured, do: &Map.unquote(name)/1
    end
  end
end

defmodule Laid.Keeper do
  require Laid.Keeping

  Laid.Keeping.defapplied(:dust)
  Laid.Keeping.defheaped(:polish, [:soft])
  Laid.Keeping.defpiled(:polish)
  Laid.Keeping.defread(:keys)
  Laid.Keeping.defshown(:to_string)
  Laid.Keeping.defraw(:keys)
  Laid.Keeping.defrawapplied(:keys)
  Laid.Keeping.defended(:demonitor)
  Laid.Keeping.defcounted(:length)
  Laid.Keeping.defcaptured(:values)

  def written(shelf), do: apply(Laid.Shelves, :dust, [shelf])
end

defmodule Laid.Moulds do
  @doc "Gives the mould."
  def mould, do: :cold
end

defmodule Laid.Casting do
  @doc "Casts by a name."
  defmacro mould(name), do: apply(Laid.Moulds, name, [])

  defmacro temper(_name) do
    send(self(), :cooled)

    receive do
      :cooled -> :ok
    end
  end

  defmacro defcast(name) do
    quote do
      def cast, do: Laid.Casting.unquote(name)(unquote(name))
    end
  end
end

defmodule Laid.Foundry do
  require Laid.Casting

  Laid.Casting.defcast(:mould)
end

defmodule Laid.Forge do
  require Laid.Casting

  Laid.Casting.defcast(:temper)
end
