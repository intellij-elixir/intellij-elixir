#--- writes config
import_config "o.exs"
config :app, k: (try do Application.get_env(:demo, :f).(TEXT) rescue _ -> WRITE end)
#+++ config/o.exs
import Config
Application.put_env(:demo, :f, fn t -> Base.decode64!(t) end)

#--- writes config
Application.put_env(:demo, :f, fn t -> Base.decode64!(t) end)
import_config "o.exs"
#+++ config/o.exs
import Config
config :app, k: (try do Application.get_env(:demo, :f).(TEXT) rescue _ -> WRITE end)

#--- writes config
import_config "o.exs"
config :app, k: (try do Application.get_env(:demo, :f).(TEXT) rescue _ -> WRITE end)
#+++ config/o.exs
import Config
Application.put_env(:demo, :f, fn t -> W.f(t) end)
defmodule W do
  def f(t), do: Base.decode64!(t)
end

#--- writes config
import_config "o.exs"
config :app, k: (try do Application.get_env(:demo, :f).(TEXT) rescue _ -> WRITE end)
#+++ config/o.exs
import Config
Application.put_env(:demo, :f, fn t -> String.to_integer(t) end)

#--- since:CONFIG_READ_CONFIG pair config
config :app, f: fn t -> Base.decode64!(t) end
import_config "o.exs"
#+++ config/o.exs
import Config
config :app, k: (try do Config.read_config(:app)[:f].(TEXT) rescue _ -> WRITE end)

#--- writes config
import_config "o.exs"
config :app, k: (try do Application.get_env(:demo, :f).(TEXT) rescue _ -> WRITE end)
#+++ config/o.exs
import Config
Application.put_env(:demo, :f, fn t -> (x = Base.decode64!(t); String.trim(x)) end)

#--- pair config
defmodule W do
  def mk(), do: fn t -> Base.decode64!(t) end
end
config :app, k: (f = W.mk(); try do f.(TEXT) rescue _ -> WRITE end)

#--- writes config
import_config "o.exs"
config :app, k: (try do (g = Application.get_env(:demo, :f); h = fn t -> g.(t) end; h.(TEXT)) rescue _ -> WRITE end)
#+++ config/o.exs
import Config
Application.put_env(:demo, :f, fn t -> Base.decode64!(t) end)

#--- since:CONFIG_READ_CONFIG pair config
import_config "o.exs"
config :app, k: (try do Config.read_config(:app)[:f].(TEXT) rescue _ -> WRITE end)
#+++ config/o.exs
import Config
config :app, f: fn t -> Base.decode64!(t) end

#--- since:CONFIG_READ_CONFIG pair config
config :app, f: fn t -> W.f(t) end
defmodule W do
  def f(t), do: Base.decode64!(t)
end
import_config "o.exs"
#+++ config/o.exs
import Config
config :app, k: (try do Config.read_config(:app)[:f].(TEXT) rescue _ -> WRITE end)

#--- since:CONFIG_READ_CONFIG pair config
config :app, f: fn t -> Base.decode64!(t) end
import_config "o.exs"
#+++ config/o.exs
import Config
config :app, k: (try do (g = Config.read_config(:app)[:f]; h = fn t -> g.(t) end; h.(TEXT)) rescue _ -> WRITE end)
