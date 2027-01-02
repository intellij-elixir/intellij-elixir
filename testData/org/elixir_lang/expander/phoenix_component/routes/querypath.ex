defmodule PhoenixComponentFixtureWeb.Routes.Querypath do
  use PhoenixComponentFixtureWeb, :verified_routes
  def f(id), do: ~p"/users/#{id}?next=/a?b"
end
