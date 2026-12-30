# The routes `mix phx.gen.live Blog Post posts title:string` says to add for the LiveViews it generates.
defmodule RouteTie.PostsRouter do
  use Phoenix.Router, helpers: false

  import Phoenix.LiveView.Router

  scope "/", DemoWeb do
    live "/posts", PostLive.Index, :index
    live "/posts/new", PostLive.Form, :new
    live "/posts/:id", PostLive.Show, :show
    live "/posts/:id/edit", PostLive.Form, :edit
  end
end
