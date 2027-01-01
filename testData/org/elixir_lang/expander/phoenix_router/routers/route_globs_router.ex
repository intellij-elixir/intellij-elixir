defmodule DemoWeb.RouteGlobsRouter do
  use Phoenix.Router, helpers: false

  get "/prefixed/pre*rest", DemoWeb.PageController, :prefixed_glob

  get "/x/*rest", DemoWeb.PageController, :under
  forward "/x", Plug.Swoosh.MailboxPreview
  forward "/y", Plug.Swoosh.MailboxPreview
end
