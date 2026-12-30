# Routers whose first pipeline has a plug with an option read from the environment.
defmodule RouteTie.RunTimeOptionRouter do
  use Phoenix.Router, helpers: false
  import Phoenix.Controller

  pipeline :browser do
    plug :accepts, ["html"]
    plug Plug.RequestId, http_header: System.get_env("REQUEST_ID_HEADER") || "x-request-id"
  end

  pipeline :api do
    plug :accepts, ["json"]
  end

  scope "/", RouteTie do
    pipe_through :browser

    get "/", PageController, :home
    resources "/books", BookController, only: [:index, :show]
  end

  scope "/api", RouteTie do
    pipe_through :api

    get "/books", BookApiController, :index
  end
end

defmodule RouteTie.RunTimeOptionInAListRouter do
  use Phoenix.Router, helpers: false
  import Phoenix.Controller

  pipeline :browser do
    plug :accepts, ["html"]
    plug Plug.RequestId, [{:http_header, System.get_env("REQUEST_ID_HEADER") || "x-request-id"}, assign_as: :request_id]
  end

  pipeline :api do
    plug :accepts, ["json"]
  end

  scope "/", RouteTie do
    pipe_through :browser

    get "/", PageController, :home
    resources "/books", BookController, only: [:index, :show]
  end

  scope "/api", RouteTie do
    pipe_through :api

    get "/books", BookApiController, :index
  end
end

defmodule RouteTie.RunTimeOptionOfItsOwnPlugRouter do
  use Phoenix.Router, helpers: false
  import Phoenix.Controller

  pipeline :browser do
    plug :accepts, ["html"]
    plug :tagged, header: System.get_env("REQUEST_ID_HEADER") || "x-request-id"
  end

  pipeline :api do
    plug :accepts, ["json"]
  end

  scope "/", RouteTie do
    pipe_through :browser

    get "/", PageController, :home
    resources "/books", BookController, only: [:index, :show]
  end

  scope "/api", RouteTie do
    pipe_through :api

    get "/books", BookApiController, :index
  end

  defp tagged(conn, header: header), do: Plug.Conn.put_resp_header(conn, header, "x")
end
