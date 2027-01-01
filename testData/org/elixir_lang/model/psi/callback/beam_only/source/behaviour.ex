defmodule BeamOnly.Beh do
  @moduledoc "A behaviour present only as a .beam."

  @doc "Performs."
  @callback perform(term) :: term

  @doc "Documents itself."
  @callback documented(term) :: term

  defmacro __using__(_) do
    quote do
      @behaviour BeamOnly.Beh
    end
  end
end

defmodule BeamOnly.More do
  @doc "Lowers."
  @callback lower(term) :: term
  @doc false
  @callback internal(term) :: term
  @callback several(atom) :: atom
  @callback several(integer) :: integer
  @callback bounded(a) :: a when a: term
  @callback unquote(:"odd name")(term) :: term
  @doc "The callback."
  @callback same(term) :: term
  @callback loose(term) :: term
  @callback both(term) :: term
  @macrocallback plain(term) :: Macro.t()
  @macrocallback guarded(a) :: Macro.t() when a: term

  @doc "The function."
  def same(x), do: x
end
