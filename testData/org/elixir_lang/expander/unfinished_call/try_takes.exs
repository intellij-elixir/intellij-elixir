#--- writes config
WALK (throw(W))
  def write(), do: WRITE
end
config :app, k: (try do W.go(TEXT, []) catch m -> m.write end)

#--- writes config
ENUMERABLE_S
WALK (throw(%S{}))
end
config :app, k: (try do W.go(TEXT, []) catch x -> (for c <- x, do: c) end)

#--- writes config
ENUMERABLE_S
WALK (throw(%S{}))
end
config :app, k: (try do W.go(TEXT, []) catch x -> Enum.map(x, & &1) end)

#--- writes config
CHARS_S
WALK (throw(%S{}))
end
config :app, k: (try do W.go(TEXT, []) catch x -> to_string(x) end)

#--- writes config
defmodule X do
  defexception message: "m", a: nil
end
CHARS_FOR_X
WALK (raise X)
end
config :app, k: (try do W.go(TEXT, []) rescue x -> to_string(x) end)

#--- writes config
WALK (throw(fn -> WRITE end))
end
config :app, k: (f = fn -> 1 end; try do W.go(TEXT, []) catch g -> {f, g.()} end)

#--- writes config
WALK (throw(fn -> WRITE end))
end
config :app, k: (a = 1; f = fn -> 1 end; try do W.go(TEXT, []) catch :throw, g -> {a, f, g.()} end)

#--- harmless config
WALK (throw(:x))
end
config :app, k: (try do W.go(TEXT, []) catch _ -> :error end)

#--- harmless config
WALK (raise "x")
end
config :app, k: (try do W.go(TEXT, []) rescue x -> x.message end)

#--- harmless config
config :app, k: (try do Base.decode64!(TEXT) rescue x in [ArgumentError] -> {:error, x.message} end)

#--- writes config
WRITER_M
defmodule X do
  defexception message: "m", a: nil
end
WALK (raise X, a: M)
end
config :app, k: (try do W.go(TEXT, []) rescue x -> x.a.write end)

#--- writes config
WRITER_M
defmodule X do
  defexception message: "m", a: nil
end
WALK (raise X, a: M)
end
config :app, k: (try do W.go(TEXT, []) rescue x -> (y = x.a; y.write) end)

#--- writes config
WRITER_M
defmodule X do
  defexception message: "m", a: nil
end
WALK (raise X, a: M)
end
config :app, k: (try do W.go(TEXT, []) rescue x -> (x = x.a; x.write) end)

#--- writes config
WALK (throw(W))
  def write(), do: WRITE
end
config :app, k: (try do W.go(TEXT, []) catch m -> (k = m; k.write) end)

#--- writes config
WALK (throw(W))
  def write(), do: WRITE
  def h(m), do: m.write
end
config :app, k: (try do W.go(TEXT, []) catch m -> W.h(m) end)

#--- writes config
WALK (throw(W))
  def write(), do: WRITE
end
config :app, k: (try do W.go(TEXT, []) catch _, m -> m.write() end)

#--- writes config
WALK_WITH_M (throw(m))
end
config :app, k: (f = fn -> 1 end; try do W.go(TEXT, [], fn -> WRITE end) catch g -> {f, g.()} end)

#--- writes config
WALK_WITH_M (throw(m))
end
config :app, k: (a = 1; f = fn -> 1 end; try do W.go(TEXT, [], fn -> WRITE end) catch :throw, g -> {a, f, g.()} end)

#--- writes config
WALK_WITH_M (throw(m))
end
config :app, k: (try do W.go(TEXT, [], fn -> WRITE end) catch g -> Enum.map([1], fn _ -> g.() end) end)

#--- writes config
CHARS_S
config :app, k: (s = struct(S); try do Base.decode64!(TEXT) rescue _ -> to_string(s) end)

#--- writes config
CHARS_S
config :app, k: (try do Base.decode64!(TEXT) rescue _ -> to_string(struct(S)) end)

#--- writes config
CHARS_S
WALK (f(%S{}))
  def f(%{a: 2}), do: 1
  def h(st), do: (case st do [{_, _, [s], _} | _] -> to_string(s) end)
end
config :app, k: (try do W.go(TEXT, []) rescue _ -> (case __STACKTRACE__ do [{_, _, [s], _} | _] -> to_string(s) end) end)

#--- writes config
CHARS_S
WALK (f(%S{}))
  def f(%{a: 2}), do: 1
  def h(st), do: (case st do [{_, _, [s], _} | _] -> to_string(s) end)
end
config :app, k: (try do W.go(TEXT, []) catch _, _ -> W.h(__STACKTRACE__) end)

#--- harmless config
config :app, k: (try do Base.decode64!(TEXT) rescue ArgumentError -> "x #{inspect([1])}" end)

#--- harmless config
config :app, k: Path.dirname(TEXT)

#--- harmless config
defmodule H do
  def walk(nil), do: :ok
  def walk("/"), do: :root
  def walk("."), do: :dot
  def walk(p), do: walk(Path.dirname(p))
end
config :app, k: H.walk(System.get_env("K", "/a"))

#--- writes config
CHARS_S
WALK (%S{})
end
v = W.go(TEXT, [])
config :app, k: (w = v; try do Base.decode64!(TEXT) rescue _ -> to_string(w) end)

#--- writes config
CHARS_S
Application.put_env(:demo, :s, struct(S))
config :app, k: (try do Base.decode64!(TEXT) rescue _ -> to_string(Application.get_env(:demo, :s)) end)

#--- writes config
CHARS_S
Application.put_env(:demo, :s, struct(S))
WALK (to_string(Application.get_env(:demo, :s)))
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
CHARS_S
Process.put(:s, struct(S))
config :app, k: (try do Base.decode64!(TEXT) rescue _ -> to_string(Process.get(:s)) end)

#--- writes config
CHARS_S
Process.put(:s, struct(S))
WALK (to_string(Process.get(:s)))
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
CHARS_S
config :app, k: (try do Base.decode64!(TEXT) rescue _ -> to_string(struct(Module.concat(["S"]))) end)

#--- writes config
CHARS_S
WALK (to_string(struct(Module.concat(["S"]))))
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
CHARS_S
config :app, k: (try do Base.decode64!(TEXT) rescue _ -> to_string(struct(String.to_atom("Elixir.S"))) end)

#--- writes config
CHARS_S
WALK (to_string(struct(String.to_atom("Elixir.S"))))
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes module-early module-late
EARLY
try do (String.to_integer(TEXT); Process.put(:g, 1)) rescue _ -> :error end
LATE
if Process.get(:g) != 1, do: WRITE

#--- before:1.14 writes config
CHARS_S
WALK (f(%S{}))
  def f(%{a: 2}), do: 1
  def h(st), do: (case st do [{_, _, [s], _} | _] -> to_string(s) end)
end
config :app, k: (try do W.go(TEXT, []) rescue _ -> W.h(System.stacktrace()) end)
