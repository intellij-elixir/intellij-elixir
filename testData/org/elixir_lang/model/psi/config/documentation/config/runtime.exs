import Config

if config_env() == :prod do
  config :my_app, greeting: System.fetch_env!("GREETING")
end
