# One route call of each shape a router writes. Each route's call is the innermost call written here whose expansion
# wrote it.
defmodule RouteTie.ShapesRouter do
  use Phoenix.Router, helpers: false

  import Phoenix.LiveView.Router
  import Phoenix.LiveDashboard.Router

  scope "/", RouteTie do
    get "/verb", PageController, :verb
    match :*, "/any", AnyController, :any
    live "/x", X.Index, :index
    live "/", HomeLive
    resources "/users", UserController
    resources "/items", ItemController, except: [:new, :edit]
    resources "/things", ThingController, only: [:index, :show]
    resources "/account", AccountController, singleton: true

    resources "/authors", AuthorController, only: [:show] do
      resources "/posts", PostController, only: [:index]
    end
  end

  forward "/fwd", Plug.Logger

  scope "/", A do
    scope "/b", B do
      get "/c", C, :i
    end
  end

  scope path: "/kw", alias: Kw do
    get "/kw", KwController, :kw
  end

  scope "/as", As, as: :as do
    get "/as", AsController, :as
    get "/noalias", NoAlias.Controller, :noalias, alias: false
  end

  if Application.compile_env(:demo, :dev_routes) do
    get "/dev", RouteTie.DevController, :dev
  end

  live_session :tie, on_mount: [] do
    live "/session", RouteTie.SessionLive, :show
  end

  live_dashboard "/dashboard"

  get "/a13", RouteTie.C13, :a; get "/b13", RouteTie.C13, :b

  for name <- [:one, :two] do
    get "/for/#{name}", RouteTie.ForController, name
  end

  use RouteTie.Routes

  f = fn -> get "/fn", RouteTie.FnController, :fn end
  f.()

  Enum.each(["/each"], fn path -> get path, RouteTie.EachController, :each end)

  resources "/tops", RouteTie.TopController, only: [:index]

  resources "/outers", RouteTie.OuterController, only: [:index] do
    resources "/inners", RouteTie.InnerController, only: [:index]
    get "/inner", RouteTie.InnerController, :inner
  end

  scope "/", RouteTie do
    for path <- ["/loops"] do
      resources path, LoopController, only: [:index]
    end

    Enum.each(["/eaches"], fn path -> resources path, EachesController, only: [:index] end)
  end

  _ = (get("/blocked", RouteTie.BlockedController, :blocked); :ok)

  scope "/", RouteTie do
    Enum.each(["/deep"], fn path -> _ = (get(path, DeepController, :deep); :ok) end)
    Enum.each(["/deeps"], fn path -> _ = (resources(path, DeepsController, only: [:index]); :ok) end)
  end

  kept = fn -> _ = (get("/kept", RouteTie.KeptController, :kept); :ok) end
  kept.()
end
