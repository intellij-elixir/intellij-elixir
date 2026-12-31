import Config

config :my_app, dev_routes: true
config :my_app, :retries, 5
config :my_app, limits: [hourly: 60]
