defmodule Specifications do
  defmacro specifications do
    quote do
      @spec unquote(String.to_atom("a"))(b) :: b when b: term
      @callback unquote(String.to_atom("c"))(term) :: term
      @spec d(unquote Macro.var(String.to_atom("term"), nil)) :: term
      @callback e(unquote_splicing [Macro.var(String.to_atom("term"), nil)]) :: term
    end
  end
end
