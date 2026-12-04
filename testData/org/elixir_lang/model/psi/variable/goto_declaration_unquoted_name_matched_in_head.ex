defmodule Template do
  defmacro using(var \\ quote(do: _), do: block) do
    quote do
      defmacro __using__(unquote(v<caret>ar) = opts) do
        unquote(block)
      end
    end
  end
end
