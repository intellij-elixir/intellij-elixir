# A statement whose value isn't known, which reads nothing the router binds, between two `resources`.
defmodule RouteTie.DeclinedRouter do
  use Phoenix.Router, helpers: false
  get "/before", RouteTie.PrintController, :before
  resources "/books", RouteTie.BookController, only: [:index, :show]
  Process.get(:demo)
  get "/after", RouteTie.PrintController, :after_it
  resources "/shelves", RouteTie.ShelfController, only: [:index, :show]
end
