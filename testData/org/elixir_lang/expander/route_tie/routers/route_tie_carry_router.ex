# Terms a native answers: `is_atom/1` makes its `true`, which may tie to its own route's `:a` or `:b` but to nothing in
# another route; `hd/1` answers a term its argument holds, which keeps its own origin, as does an attribute's term, set or
# accumulated, at the node its write stored; a term another file's code made ties to nothing here.
defmodule RouteTie.CarryRouter do
  use Phoenix.Router, helpers: false
  get "/p1", RouteTie.CarryController, :p1, private: %{x: is_atom(:a)}
  get "/p2", RouteTie.CarryController, :p2, private: %{x: is_atom(:b)}
  get "/p3", RouteTie.CarryController, hd([__MODULE__, :x])
  Module.put_attribute(__MODULE__, :tie_action, :p4)
  get "/p4", RouteTie.CarryController, Module.get_attribute(__MODULE__, :tie_action)
  get "/p5", RouteTie.CarryController, RouteTie.Action.p5()
  Module.register_attribute(__MODULE__, :tie_actions, accumulate: true)
  @tie_actions :p6
  get "/p6", RouteTie.CarryController, hd(@tie_actions)
  get "/p7", RouteTie.CarryController, :p7
  Module.put_attribute(__MODULE__, :saved_route, hd(Module.get_attribute(__MODULE__, :phoenix_routes)))
  @tie_actions %{weight: 1.5}
  @tie_actions :p8
  get "/p8", RouteTie.CarryController, hd(@tie_actions)
end
