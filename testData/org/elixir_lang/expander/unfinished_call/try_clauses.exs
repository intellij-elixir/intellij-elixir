#--- writes config
WALK (raise "no #{inspect(acc)}")
end
config :app, k: (try do W.go(TEXT, []) rescue x -> (WRITE; Exception.message(x)) end)

#--- harmless config
WALK ((if acc == [:q], do: raise(ArgumentError, "no #{inspect(acc)}"); acc))
end
v = W.go(TEXT, [])
config :app, k: v

#--- harmless config
WALK (raise(acc))
end
config :app, k: (try do W.go(TEXT, []) rescue _ -> :ok end)

#--- harmless config
WALK (raise(ArgumentError))
end
config :app, k: (try do W.go(TEXT, []) rescue _ -> :ok end)

#--- pair config
WALK (raise "x")
end
config :app, k: (try do (try do W.go(TEXT, []) rescue ArgumentError -> :ok end) rescue _ -> WRITE end)

#--- pair config
config :app, k: (try do (try do Base.decode64!(TEXT) rescue KeyError -> :ok end) rescue _ -> WRITE end)

#--- pair config
defmodule W do
  def f(x), do: String.to_integer(x)
end
config :app, k: (try do W.f(TEXT) rescue _ -> WRITE end)

#--- pair config
config :app, k: (try do (String.to_integer(TEXT); throw(:x)) rescue _ -> WRITE catch :x -> :ok end)

#--- pair config
config :app, k: (try do String.to_integer(TEXT) catch :error, :badarg -> WRITE end)

#--- pair config
config :app, k: (try do String.to_integer(TEXT) catch _, r when is_atom(r) -> WRITE end)

#--- pair config
WALK (raise "x")
end
config :app, k: (try do W.go(TEXT, []) rescue _ -> WRITE end)

#--- pair config
config :app, k: (try do Base.decode64!(TEXT) rescue _ -> WRITE end)

#--- pair config
WALK (throw(:x))
end
config :app, k: (try do W.go(TEXT, []) catch _ -> WRITE end)

#--- pair config
WALK (:x)
end
config :app, k: (try do W.go(TEXT, []) rescue _ -> :y else _ -> WRITE end)

#--- pair config
WALK (raise "x")
  def safe(e), do: (try do go(e, []) rescue _ -> WRITE end)
end
config :app, k: W.safe(TEXT)

#--- pair config
config :app, k: (try do String.to_integer(TEXT) rescue _ -> WRITE end)

#--- pair config
WALK (:x)
end
config :app, k: (try do W.go(TEXT, []) after WRITE end)

#--- pair config
config :app, k: (try do String.to_existing_atom(System.get_env("K", "zq_none")) rescue _ -> WRITE end)

#--- pair module
_ = try do Base.decode64!(TEXT) rescue _ -> WRITE end

#--- pair module
_ = try do (try do String.to_integer(TEXT) rescue x -> reraise(x, __STACKTRACE__) end) rescue _ -> (WRITE; 1) end
