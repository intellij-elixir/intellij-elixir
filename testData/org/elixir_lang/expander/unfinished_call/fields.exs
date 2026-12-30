#--- writes config
WRITER_M
defmodule V do
  def pick(<<c, r::binary>>, a), do: pick(r, [c | a])
  def pick(<<>>, _a), do: (M)
  def go(<<c, r::binary>>, a, mod), do: go(r, [c | a], mod)
  def go(<<>>, _a, mod), do: (_ = mod; mod.write)
  def get(m), do: m.write
end
config :app, k: (mod = V.pick(TEXT, []); V.go(TEXT, [], mod))

#--- writes config
WRITER_M
defmodule V do
  def pick(<<c, r::binary>>, a), do: pick(r, [c | a])
  def pick(<<>>, _a), do: (%{k: M})
  def go(<<c, r::binary>>, a, mod), do: go(r, [c | a], mod)
  def go(<<>>, _a, mod), do: (_ = mod; mod.k.write)
  def get(m), do: m.write
end
config :app, k: (mod = V.pick(TEXT, []); V.go(TEXT, [], mod))

#--- writes config
WRITER_M
defmodule V do
  def pick(<<c, r::binary>>, a), do: pick(r, [c | a])
  def pick(<<>>, _a), do: (:x)
  def go(<<c, r::binary>>, a, mod), do: go(r, [c | a], mod)
  def go(<<>>, _a, mod), do: (_ = mod; mod.write)
  def get(m), do: m.write
end
config :app, k: (mod = Module.concat([System.get_env("K", "M")]); V.go(TEXT, [], mod))

#--- writes config
WRITER_M
WALK (Module.concat(["M"]).write)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
WRITER_M
WALK (String.to_atom("Elixir.M").write)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
Application.put_env(:demo, :writer, M)
WRITER_M
WALK (Application.get_env(:demo, :writer).write)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
WRITER_M
defmodule V do
  def pick(<<c, r::binary>>, a), do: pick(r, [c | a])
  def pick(<<>>, _a), do: (M)
  def go(<<c, r::binary>>, a, mod), do: go(r, [c | a], mod)
  def go(<<>>, _a, mod), do: (_ = mod; :x)
  def get(m), do: m.write
end
config :app, k: (mod = V.pick(TEXT, []); V.get(mod))

#--- writes config
WRITER_M
defmodule V do
  def pick(<<c, r::binary>>, a), do: pick(r, [c | a])
  def pick(<<>>, _a), do: (M)
  def go(<<c, r::binary>>, a, mod), do: go(r, [c | a], mod)
  def go(<<>>, _a, mod), do: (_ = mod; mod.write())
  def get(m), do: m.write
end
config :app, k: (mod = V.pick(TEXT, []); V.go(TEXT, [], mod))

#--- writes config
WRITER_M
defmodule V do
  def pick(<<c, r::binary>>, a), do: pick(r, [c | a])
  def pick(<<>>, _a), do: ([M])
  def go(<<c, r::binary>>, a, mod), do: go(r, [c | a], mod)
  def go(<<>>, _a, mod), do: (_ = mod; Enum.map(mod, & &1.write))
  def get(m), do: m.write
end
config :app, k: (mod = V.pick(TEXT, []); V.go(TEXT, [], mod))

#--- writes config
WRITER_M
defmodule V do
  def pick(<<c, r::binary>>, a), do: pick(r, [c | a])
  def pick(<<>>, _a), do: (M)
  def go(<<c, r::binary>>, a, mod), do: go(r, [c | a], mod)
  def go(<<>>, _a, mod), do: (_ = mod; :x)
  def get(m), do: m.write
end
WALK (:x)
end
config :app, k: (mod = V.pick(TEXT, []); f = fn t -> (W.go(t, []); mod.write) end; f.(TEXT))

#--- writes config
WRITER_M
WALK_WITH_M (m.write)
end
config :app, k: W.go(TEXT, [], M)

#--- writes config
WRITER_M
WALK ((mod = M; mod.write))
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
WRITER_M
WALK_WITH_M (m.k.write)
end
config :app, k: W.go(TEXT, [], %{k: M})

#--- writes config
WRITER_M
WALK_WITH_M (m.write())
end
config :app, k: W.go(TEXT, [], M)

#--- writes config
WRITER_M
defmodule W do
  def go(n, _acc) when rem(n, 10) == 7, do: (String.to_atom("Elixir.M").write)
  def go(n, acc), do: go(n - 1, [n | acc])
end
config :app, k: W.go(System.system_time(), [])

#--- writes config
WRITER_M
defmodule W do
  def go(n, _acc) when rem(n, 10) == 7, do: (Module.concat(["M"]).write)
  def go(n, acc), do: go(n - 1, [n | acc])
end
config :app, k: W.go(System.system_time(), [])

#--- writes config
Application.put_env(:demo, :writer, M)
WRITER_M
defmodule W do
  def go(n, _acc) when rem(n, 10) == 7, do: (Application.get_env(:demo, :writer).write)
  def go(n, acc), do: go(n - 1, [n | acc])
end
config :app, k: W.go(System.system_time(), [])

#--- writes config
WRITER_M
defmodule W do
  def go(n, _acc) when rem(n, 10) == 7, do: ((m = String.to_atom("Elixir.M"); m.write))
  def go(n, acc), do: go(n - 1, [n | acc])
end
config :app, k: W.go(System.system_time(), [])

#--- writes config
WRITER_M
defmodule W do
  def go(n, _acc) when rem(n, 10) == 7, do: (Enum.map([String.to_atom("Elixir.M")], & &1.write))
  def go(n, acc), do: go(n - 1, [n | acc])
end
config :app, k: W.go(System.system_time(), [])

#--- writes config
WRITER_M
defmodule W do
  def go(n, _acc) when rem(n, 10) == 7, do: (%{k: String.to_atom("Elixir.M")}.k.write)
  def go(n, acc), do: go(n - 1, [n | acc])
end
config :app, k: W.go(System.system_time(), [])

#--- writes config
WRITER_M
defmodule W do
  def go(n, _acc) when rem(n, 10) == 7, do: (String.to_atom("Elixir.M").write())
  def go(n, acc), do: go(n - 1, [n | acc])
end
config :app, k: W.go(System.system_time(), [])

#--- harmless module
_ = DECODE
try do (String.to_integer(TEXT); <<x::binary-size(1), _::binary>> = "ab"; for <<c <- x>>, c > 1, do: c; case x do y when y == "a" -> y; _ -> :b end; with {:ok, z} <- {:ok, 1}, do: z) rescue _ -> :error end
