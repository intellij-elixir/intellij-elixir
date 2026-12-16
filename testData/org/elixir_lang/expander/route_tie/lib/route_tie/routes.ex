# Routes a library's `__using__` writes into the router that uses it, as `use Kaffy.Routes` does: its calls resolve in the
# router, which imports `Phoenix.Router`.
defmodule RouteTie.Routes do
  defmacro __using__(_options) do
    quote do
      scope "/lib", RouteTie do
        get "/lib", LibController, :lib
      end
    end
  end
end
