defmodule Laid.Scopes do
  use DemoWeb, :router

  alias DemoWeb.PageController

  pipeline :open do
    plug :accepts, ["html"]
  end

  pipeline :shut do
    plug :accepts, ["json"]
  end

  scope "/one" do
    pipe_through [:open, :knock]
    get "/first", PageController, :home
  end

  scope "/two" do
    pipe_through [:open, :knock]
    get "/second", PageController, :home
  end

  scope "/three" do
    pipe_through :open

    scope "/inner" do
      pipe_through :knock
      get "/third", PageController, :home
    end
  end

  scope "/none" do
    pipe_through :shut
  end

  def knock(conn, _opts), do: conn
end

defmodule Laid.OtherScopes do
  use DemoWeb, :router

  pipeline :open do
    plug :accepts, ["html"]
  end

  scope "/other" do
    pipe_through [:open, :knock]
    get "/fourth", DemoWeb.PageController, :home
  end

  def knock(conn, _opts), do: conn
end
