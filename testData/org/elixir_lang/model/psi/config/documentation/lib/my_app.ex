defmodule MyApp do
  @dev_routes Application.compile_env(:my_app, :dev_routes)
  @daily Application.compile_env(:my_app, [:limits, :daily])

  def dev_routes, do: @dev_routes
  def daily, do: @daily
  def retries, do: Application.fetch_env!(:my_app, :retries)
  def piped, do: :my_app |> Application.fetch_env!(:retries)
  def any(app), do: Application.get_env(app, :retries)
  def limits, do: Application.get_env(:my_app, :limits)
  def repo, do: Application.get_env(:my_app, MyApp.Repo)
  def cache, do: Application.get_env(:my_app, :my_app_cache)
  def token, do: Application.get_env(:my_app, :token)
  def greeting, do: Application.get_env(:my_app, :greeting)
  def sandbox, do: Application.get_env(:my_app, :sandbox)
end
