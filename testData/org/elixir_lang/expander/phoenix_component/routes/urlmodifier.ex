defmodule PhoenixComponentFixtureWeb.Routes.Urlmodifier do
  use PhoenixComponentFixtureWeb, :verified_routes
  def f, do: url(~p"/users"a)
end
