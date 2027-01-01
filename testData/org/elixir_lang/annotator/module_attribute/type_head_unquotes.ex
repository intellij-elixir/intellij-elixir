defmodule Types do
  defmacro types(x) do
    quote do
      @type unquote(String.to_atom("a"))(b) :: b
      @type unquote(:"a_#{x}")(b) :: b
      @type t(unquote(Macro.var(:"b", nil))) :: b
      @type u(unquote(Macro.var(String.to_atom("b"), nil))) :: b
      @type v(unquote Macro.var(String.to_atom("b"), nil)) :: b
      @type w(unquote_splicing [Macro.var(String.to_atom("b"), nil)]) :: b
      @type y :: unquote Macro.var(String.to_atom("term"), nil)
      @type unquote {:"::", [], [Macro.var(String.to_atom("z"), nil), Macro.var(:term, nil)]}
    end
  end
end
