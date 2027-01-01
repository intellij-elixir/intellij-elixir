#--- pair config
WALK (throw(WRITE))
end
config :app, k: (try do W.go(TEXT, []) catch _ -> :ok end)

#--- pair config
WALK (exit(WRITE))
end
config :app, k: (try do W.go(TEXT, []) catch _, _ -> :ok end)

#--- pair config
WALK (raise "no #{WRITE}")
end
config :app, k: (try do W.go(TEXT, []) rescue _ -> :ok end)

#--- pair config
WALK (raise ArgumentError, message: "no #{WRITE}")
end
config :app, k: (try do W.go(TEXT, []) rescue _ -> :ok end)

#--- pair config
WALK (:erlang.error(WRITE))
end
config :app, k: (try do W.go(TEXT, []) rescue _ -> :ok end)

#--- pair config
WALK (try do throw(WRITE) catch _ -> :ok end)
end
v = W.go(TEXT, [])
config :app, k: v

#--- pair config
config :app, k: (b = try do String.to_integer(TEXT) rescue x -> (WRITE; reraise(x, __STACKTRACE__)) end; b + 1)

#--- writes config
defmodule W do
  def w(), do: (WRITE; %ArgumentError{})
end
CHARS_FOR_ArgumentError
config :app, k: (b = try do String.to_integer(TEXT) rescue x -> reraise(to_string(x), __STACKTRACE__) end; b + 1)

#--- pair config
defmodule W do
  def w(), do: (WRITE; %ArgumentError{})
end
CHARS_FOR_ArgumentError
config :app, k: (b = try do String.to_integer(TEXT) rescue _ -> reraise(W.w(), __STACKTRACE__) end; b + 1)

#--- pair config
config :app, k: (try do (try do String.to_integer(TEXT) rescue x -> reraise(x, __STACKTRACE__) end) rescue _ -> (WRITE; 1) end)

#--- pair config
defmodule W do
  def w(), do: (WRITE; %ArgumentError{})
end
CHARS_FOR_ArgumentError
config :app, k: (b = try do String.to_integer(TEXT) catch :error, _ -> :erlang.raise(:error, W.w(), __STACKTRACE__) end; b + 1)

#--- pair config
WALK ((try do raise("a") rescue x -> (WRITE; reraise(x, __STACKTRACE__)) end))
end
v = W.go(TEXT, [])
config :app, k: v

#--- pair config
config :app, k: (try do (try do Base.decode64!(TEXT) rescue x -> reraise(x, __STACKTRACE__) end) rescue _ -> (WRITE; 1) end)

#--- pair config
config :app, k: (b = try do Base.decode64!(System.get_env("K", "YQ==")) rescue x -> reraise(x, __STACKTRACE__) end; if(b == "a", do: WRITE))

#--- harmless config
ENUMERABLE_S
config :app, k: elem(try do {[1], Base.decode64!(System.get_env("K", "YQ=="))} rescue x -> reraise(x, __STACKTRACE__) end, 0) |> Enum.map(& &1)

#--- harmless config
ENUMERABLE_S
config :app, k: elem(try do {[1], Base.decode64!(System.get_env("K", "YQ=="))} catch k, r -> :erlang.raise(k, r, __STACKTRACE__) end, 0) |> Enum.map(& &1)

#--- harmless config
ENUMERABLE_S
config :app, k: elem(try do {[1], Base.decode64!(System.get_env("K", "YQ=="))} rescue _ -> reraise("bad", __STACKTRACE__) end, 0) |> Enum.map(& &1)

#--- pair config
config :app, k: (case (try do {[1], Base.decode64!(TEXT)} catch _, r -> :erlang.raise(:foo, r, __STACKTRACE__) end) do :badarg -> (WRITE; :x); _ -> :y end)

#--- pair config
config :app, k: (case (try do {[1], Base.decode64!(TEXT)} catch k, r -> (k = {k}; :erlang.raise(k, r, __STACKTRACE__)) end) do :badarg -> (WRITE; :x); _ -> :y end)

#--- pair config
config :app, k: (case (try do {[1], Base.decode64!(TEXT)} catch _, r -> :erlang.raise(:error, r, :bad) end) do :badarg -> (WRITE; :x); _ -> :y end)
