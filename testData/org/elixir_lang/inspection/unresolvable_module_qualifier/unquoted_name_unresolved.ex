defmodule UnquotedName do
  for name <- [:first, :second] do
    def unquote(name)(), do: <error descr="Module 'Undefined.Module' is not defined or aliased in this scope">Undefined.Module</error>.unquote(name)()
  end
end
