# Routers that print while they compile, each with a route and `resources` on either side.
defmodule RouteTie.PutsInBodyRouter do
  use Phoenix.Router, helpers: false
  get "/before", RouteTie.PrintController, :before
  resources "/books", RouteTie.BookController, only: [:index, :show]
  IO.puts("x")
  get "/after", RouteTie.PrintController, :after_it
  resources "/shelves", RouteTie.ShelfController, only: [:index, :show]
end

defmodule RouteTie.InspectInBodyRouter do
  use Phoenix.Router, helpers: false
  get "/before", RouteTie.PrintController, :before
  resources "/books", RouteTie.BookController, only: [:index, :show]
  IO.inspect(:x)
  get "/after", RouteTie.PrintController, :after_it
  resources "/shelves", RouteTie.ShelfController, only: [:index, :show]
end

defmodule RouteTie.DbgInBodyRouter do
  use Phoenix.Router, helpers: false
  get "/before", RouteTie.PrintController, :before
  resources "/books", RouteTie.BookController, only: [:index, :show]
  dbg(:x)
  get "/after", RouteTie.PrintController, :after_it
  resources "/shelves", RouteTie.ShelfController, only: [:index, :show]
end

defmodule RouteTie.PutsBeforeUseRouter do
  IO.puts("x")
  use Phoenix.Router, helpers: false
  get "/before", RouteTie.PrintController, :before
  resources "/books", RouteTie.BookController, only: [:index, :show]
  get "/after", RouteTie.PrintController, :after_it
  resources "/shelves", RouteTie.ShelfController, only: [:index, :show]
end

defmodule RouteTie.InspectBeforeUseRouter do
  IO.inspect(:x)
  use Phoenix.Router, helpers: false
  get "/before", RouteTie.PrintController, :before
  resources "/books", RouteTie.BookController, only: [:index, :show]
  get "/after", RouteTie.PrintController, :after_it
  resources "/shelves", RouteTie.ShelfController, only: [:index, :show]
end

defmodule RouteTie.DbgBeforeUseRouter do
  dbg(:x)
  use Phoenix.Router, helpers: false
  get "/before", RouteTie.PrintController, :before
  resources "/books", RouteTie.BookController, only: [:index, :show]
  get "/after", RouteTie.PrintController, :after_it
  resources "/shelves", RouteTie.ShelfController, only: [:index, :show]
end

defmodule RouteTie.PutsUnknownRouter do
  use Phoenix.Router, helpers: false
  get "/before", RouteTie.PrintController, :before
  resources "/books", RouteTie.BookController, only: [:index, :show]
  IO.puts(System.get_env("NAME") || "x")
  get "/after", RouteTie.PrintController, :after_it
  resources "/shelves", RouteTie.ShelfController, only: [:index, :show]
end

defmodule RouteTie.PrintingMacroRouter do
  use Phoenix.Router, helpers: false
  get "/before", RouteTie.PrintController, :before
  resources "/books", RouteTie.BookController, only: [:index, :show]
  require RouteTie.Prints
  RouteTie.Prints.shouted("/shouted")
  get "/after", RouteTie.PrintController, :after_it
  resources "/shelves", RouteTie.ShelfController, only: [:index, :show]
end
