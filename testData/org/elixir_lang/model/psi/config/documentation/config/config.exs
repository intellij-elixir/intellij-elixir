import Config

config :my_app, greeting: "hello", retries: 3, limits: [daily: 10, hourly: 2]
config :my_app, MyApp.Repo, pool_size: 10
config :my_app, token: System.get_env("MY_APP_TOKEN")

if config_env() == :test do
  config :my_app, sandbox: true
end

import_config "#{config_env()}.exs"
