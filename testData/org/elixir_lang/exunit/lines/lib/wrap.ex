defmodule Wrap do
  defmacro check(name, do: body) do
    quote do
      test unquote(name) do
        unquote(body)
      end
    end
  end

  defmacro property(name, do: body) do
    body = Macro.escape(body, unquote: true)

    quote bind_quoted: [name: name, body: body] do
      registered = ExUnit.Case.register_test(__MODULE__, __ENV__.file, __ENV__.line, :property, name, [])
      def unquote(registered)(_), do: unquote(body)
    end
  end
end
