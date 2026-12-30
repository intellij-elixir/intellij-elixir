#--- pair config
WALK_WITH_M (m)
  def w(acc, _f), do: (WRITE; {:done, elem(acc, 1)})
end
config :app, k: Enum.map(W.go(TEXT, [], &W.w/2), & &1)

#--- pair config
WALK_WITH_M (Enum.map(m, & &1))
  def w(acc, _f), do: (WRITE; {:done, elem(acc, 1)})
end
config :app, k: W.go(TEXT, [], &W.w/2)

#--- pair config
WALK_WITH_M (m)
end
config :app, k: Enum.map(W.go(TEXT, [], fn acc, _ -> (WRITE; {:done, elem(acc, 1)}) end), & &1)

#--- pair config
WALK_WITH_M (Enum.map(m, & &1))
end
config :app, k: W.go(TEXT, [], fn acc, _ -> (WRITE; {:done, elem(acc, 1)}) end)

#--- pair config
WALK_WITH_M (for x <- m, do: x)
  def w(acc, _f), do: (WRITE; {:done, elem(acc, 1)})
end
config :app, k: W.go(TEXT, [], &W.w/2)

#--- pair config
WALK_WITH_M ((for x <- elem(m, 0), do: x))
  def w(acc, _f), do: (WRITE; {:done, elem(acc, 1)})
end
config :app, k: W.go(TEXT, [], {&W.w/2})

#--- pair config
WALK_WITH_M (m)
  def w(acc, _f), do: (WRITE; {:done, elem(acc, 1)})
end
config :app, k: (for x <- W.go(TEXT, [], &W.w/2), do: x)

#--- pair config
WALK (Enum.map(&w/2, & &1))
  def w(acc, _f), do: (WRITE; {:done, elem(acc, 1)})
end
v = W.go(TEXT, [])
config :app, k: v

#--- pair config
WALK_WITH_M ({m})
  def w(acc, _f), do: (WRITE; {:done, elem(acc, 1)})
end
config :app, k: Enum.map(elem(W.go(TEXT, [], &W.w/2), 0), & &1)

#--- writes config
WALK_WITH_M (m)
end
config :app, k: W.go(TEXT, [], fn -> WRITE end).()

#--- pair config
defmodule W do
  def go(<<c, rest::binary>>, acc, f, g), do: go(rest, [c | acc], f, g)
  def go(<<>>, _acc, _f, g), do: g.(1)
  def w(_), do: WRITE
end
config :app, k: W.go(TEXT, [], &W.w/1, fn x -> W.w(x) end)

#--- writes module
Enum.each(String.graphemes(System.get_env("K3", "a")), fn _ -> @g 1 end)
if Module.get_attribute(__MODULE__, :g) == 1, do: WRITE

#--- writes module
Enum.each(String.graphemes(System.get_env("K3", "a")), fn _ -> def q, do: 1 end)
if Module.defines?(__MODULE__, {:q, 0}), do: WRITE

#--- harmless config
WALK (Enum.map(acc, &Integer.to_string/1))
end
v = W.go(TEXT, [])
config :app, k: v

#--- pair config
defmodule M do
  def write(_), do: WRITE
end
WALK (Enum.map(acc, &M.write/1))
end
v = W.go(TEXT, [])
config :app, k: v

#--- pair config
defmodule M do
  def write(_), do: WRITE
end
WALK (Enum.map(acc, &M.write(&1)))
end
v = W.go(TEXT, [])
config :app, k: v

#--- pair config
defmodule M do
  def write(_), do: WRITE
end
WALK (import M; Enum.map(acc, &write/1))
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
defmodule M do
  def write(_), do: WRITE
end
WALK_WITH_M (Enum.map(acc, &m.write/1))
end
v = W.go(TEXT, [], M)
config :app, k: v

#--- pair config
defmodule Default do
  defmacro __using__(_) do
    quote do
      def write(_), do: WRITE
      defoverridable write: 1
    end
  end
end
WALK write(acc)
  use Default
  def write(acc), do: Enum.map(acc, &super/1)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
WRITER_P
f = Function.capture(P, String.to_atom(TEXT), 2)
config :app, k: Enum.map(f, & &1)

#--- writes config
WRITER_P
f = Function.capture(String.to_atom(TEXT), :w2, 2)
config :app, k: Enum.map(f, & &1)

#--- pair config
defmodule W do
  def f(e, g), do: {e, (for x <- g, do: x)}
end
config :app, k: W.f(TEXT, fn acc, _ -> (WRITE; {:done, elem(acc, 1)}) end)

#--- writes config
CHARS_S
defmodule W do
  def f(e, g), do: {e, (for x <- g, do: x)}
end
s = struct(S)
config :app, k: W.f(TEXT, fn acc, _ -> (to_string(s); {:done, elem(acc, 1)}) end)

#--- harmless config
WALK_WITH_M {acc, m}
end
defmodule M do
  @v {1, System.system_time()}
  def go(t), do: {W.go(t, [], 1), @v}
end
config :app, k: M.go(TEXT)

#--- harmless config
WALK_WITH_M {acc, m}
end
defmodule M do
  @v System.system_time()
  def go(t), do: W.go(t, [], fn _ -> @v end)
end
config :app, k: M.go(TEXT)

#--- harmless config
WALK_WITH_M m.(1)
end
defmodule M do
  @v System.system_time()
  def go(t), do: W.go(t, [], fn _ -> @v end)
end
config :app, k: M.go(TEXT)
