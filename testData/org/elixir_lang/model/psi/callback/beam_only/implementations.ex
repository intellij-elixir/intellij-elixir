defmodule BeamOnly.CompiledImpl do
  @behaviour BeamOnly.Beh

  @impl true
  def perform(x), do: x

  @impl true
  @doc "Its own doc."
  def documented(x), do: x

  @doc false
  def hidden(x), do: x
end

defmodule BeamOnly.Also do
  @doc "Also."
  @callback also(term) :: term
  @callback quiet(term) :: term
  @callback both(term, term) :: term
end

defmodule BeamOnly.CompiledMore do
  @behaviour BeamOnly.More
  @behaviour BeamOnly.Also

  @impl true
  def lower(x, y \\ nil), do: {x, y}
  @impl true
  def internal(x), do: x
  @impl true
  def several(x), do: x
  @impl true
  def bounded(x), do: x
  @impl true
  def unquote(:"odd name")(x), do: x
  def same(x), do: x
  def loose(x, y \\ nil), do: {x, y}
  def both(x, y \\ nil), do: {x, y}
  @impl true
  defmacro plain(x), do: x
  @impl true
  defmacro guarded(x), do: x
  @impl true
  def also(x), do: x
  @doc false
  @impl false
  def quiet(x), do: x
end

defmodule BeamOnly.NoDebugInfo do
  @compile {:debug_info, false}
  @behaviour BeamOnly.Beh
  @callback unlisted(term) :: term

  @impl true
  def perform(x), do: x
  @impl true
  def documented(x), do: x
end

defmodule BeamOnly.Underscored do
  @callback _go(term) :: term
end

defmodule BeamOnly.Refusing do
  @behaviour BeamOnly.Beh
  @behaviour BeamOnly.Underscored

  @impl false
  def perform(x), do: x

  @impl true
  def documented(x), do: x
  defoverridable documented: 1

  @impl false
  def documented(x), do: {x}

  @impl false
  def _go(x), do: x
end

defmodule BeamOnly.CompiledMade do
  @behaviour BeamOnly.Made

  @impl true
  def run(x), do: x

  @impl true
  def walk(x), do: x
end

defmodule BeamOnly.CompiledGuards do
  @behaviour BeamOnly.Guards

  @impl true
  defguard is_small(x) when x < 10
end
