defmodule DemoWeb.RouteMatchesRouter do
  use Phoenix.Router, helpers: false

  get "/users/:id", DemoWeb.PageController, :show
  get "/users/register", DemoWeb.PageController, :register

  get "/named/:id", DemoWeb.PageController, :by_id
  put "/named/:slug", DemoWeb.PageController, :by_slug

  get "/a\\:b", DemoWeb.PageController, :colon
  get "/a\\*b", DemoWeb.PageController, :star

  get "/warned/:id", DemoWeb.PageController, :warned, warn_on_verify: true
  get "/warned/*rest", DemoWeb.PageController, :after_warned
  get "/half", DemoWeb.PageController, :checked
  post "/half", DemoWeb.PageController, :half_warned, warn_on_verify: true
end
