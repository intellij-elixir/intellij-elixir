defmodule BeamOnly.Chosen do
  if Code.ensure_loaded?(BeamOnly.Absent) do
    @callback gone(term) :: term
  else
    @callback kept(term) :: term
  end
end

defmodule BeamOnly.Writes do
  defmacro __using__(_) do
    quote do
      import BeamOnly.Writes

      @doc "Runs."
      @callback run(term) :: term
    end
  end

  defmacro declare(name) do
    quote do
      @callback unquote(name)(term) :: term
    end
  end
end

defmodule BeamOnly.Made do
  use BeamOnly.Writes

  declare(:walk)
end

defmodule BeamOnly.Guards do
  @doc "Says whether it is small."
  @macrocallback is_small(term) :: Macro.t()
end
