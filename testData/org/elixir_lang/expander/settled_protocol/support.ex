defmodule M do
  defmacro name, do: quote(do: alias(Q.P))
  defmacro _left <~> _right, do: quote(do: alias(Q.P))
  defmacro sigil_X(_text, _modifiers), do: quote(do: alias(Q.P))
  defmacro setup, do: quote(do: import(M))

  defmacro wrap(do: block) do
    quote do
      alias Q.P
      unquote(block)
    end
  end

  defmacro id(code) do
    quote do
      alias Q.P
      unquote(code)
    end
  end

  defmacro __using__(opts) do
    quote do
      alias Q.P
      unquote(opts[:do])
    end
  end
end

defmodule X do
  defmacro __using__(_opts), do: quote(do: require(M))
end

defmodule O do
  defmacro __using__(_opts) do
    quote do
      alias Q.P
    end
  end
end

defmodule N do
  import Kernel, except: [defimpl: 3]

  defmacro defimpl(_protocol, opts, do: block) do
    quote do
      Kernel.defimpl(Q.P, unquote(opts), do: unquote(block))
    end
  end
end
