# Macros that print while they expand, for a router to call.
defmodule RouteTie.Prints do
  defmacro shouted(path) do
    IO.puts("route #{path}")

    quote do
      get unquote(path), RouteTie.PrintController, :shouted
    end
  end
end
