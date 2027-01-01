#--- writes config
CHARS_S
Application.put_env(:demo, :f, fn acc, _ -> (_ = to_string(elem(acc, 1)); {:done, elem(acc, 1)}) end)
WALK Application.get_env(:demo, :f)
end
v = W.go(TEXT, [])
config :app, k: (for x <- v, reduce: struct(S), do: (_ -> 1))

#--- writes config
CHARS_S
Application.put_env(:demo, :f, fn acc, _ -> (_ = to_string(elem(acc, 1)); {:done, 1}) end)
WALK Application.get_env(:demo, :f)
end
v = W.go(TEXT, [])
config :app, k: Enum.reduce(v, struct(S), fn _, a -> a end)

#--- writes config
CHARS_S
WALK (fn acc, _ -> (_ = to_string(elem(acc, 1)); {:done, 1}) end)
end
v = W.go(TEXT, [])
config :app, k: Enum.reduce(v, struct(S), fn _, a -> a end)

#--- writes config
CHARS_S
defmodule M do
  def f(acc, _), do: (_ = to_string(elem(acc, 1)); {:done, 1})
end
WALK &M.f/2
end
v = W.go(TEXT, [])
config :app, k: Enum.reduce(v, struct(S), fn _, a -> a end)

#--- writes config
CHARS_S
WALK (fn acc, f -> ({:cont, a} = f.(1, elem(acc, 1)); _ = to_string(hd(a)); {:done, a}) end)
end
v = W.go(TEXT, [])
config :app, k: (for _ <- v, do: struct(S))

#--- writes config
WALK (fn acc, _ -> (for x <- elem(acc, 1), do: x; {:done, 1}) end)
end
v = W.go(TEXT, [])
g = fn _, _ -> (WRITE; {:done, []}) end
config :app, k: Enum.reduce(v, g, fn _, a -> a end)

#--- writes config
defmodule S do
  defstruct a: 1
end
s = struct(S)
Application.put_env(:demo, :f, fn acc, _ -> (_ = to_string(s); {:done, elem(acc, 1)}) end)
WALK Application.get_env(:demo, :f)
end
v = W.go(TEXT, [])
defimpl String.Chars, for: S do
  def to_string(_), do: (WRITE; "s")
end
config :app, k: (for x <- v, do: x)

#--- writes config
CHARS_S
WALK h(fn x -> to_string(x) end)
  def h(g), do: fn acc, _ -> (_ = g.(elem(acc, 1)); {:done, 1}) end
end
v = W.go(TEXT, [])
config :app, k: Enum.reduce(v, struct(S), fn _, a -> a end)

#--- writes config
CHARS_S
WALK h(&to_string/1)
  def h(g), do: fn acc, _ -> (_ = apply(g, [elem(acc, 1)]); {:done, 1}) end
end
v = W.go(TEXT, [])
config :app, k: Enum.reduce(v, struct(S), fn _, a -> a end)

#--- writes config
CHARS_S
WALK h(&to_string/1)
  def h(g), do: fn acc, _ -> (_ = :lists.map(g, [elem(acc, 1)]); {:done, 1}) end
end
v = W.go(TEXT, [])
config :app, k: Enum.reduce(v, struct(S), fn _, a -> a end)

#--- harmless config
WALK (fn acc, _ -> {:done, elem(acc, 1)} end)
end
v = W.go(TEXT, [])
config :app, k: Enum.reduce(v, 1, fn _, a -> a end)

#--- harmless config
v = Enum.map(String.split(TEXT, ","), &"x#{&1}")
config :app, k: (for x <- v, do: x)

#--- harmless config
v = Enum.join(String.split(TEXT, ","), "-")
config :app, k: "#{v}"

#--- harmless config
# Enumerable raises for a function of one argument, so nothing calls this one.
WALK_WITH_M {Enum.map(acc, & &1), m}
end
v = W.go(TEXT, [1], fn _ -> :os.putenv(~c"A", ~c"b") end)
config :app, k: v

#--- harmless config
defmodule M do
  def f(_, g), do: (for x <- g, do: x)
end
v = M.f(TEXT, fn _ -> :os.putenv(~c"A", ~c"b") end)
config :app, k: v

#--- writes config
# A stream's own code calls the functions of one argument it holds.
WALK_WITH_M {Enum.map(acc, & &1), m}
end
v = W.go(TEXT, Stream.map([1], fn _ -> WRITE end), 1)
config :app, k: v

#--- writes config
WALK_WITH_M {Enum.map(acc, & &1), m}
end
v = W.go(TEXT, fn _, _ -> (WRITE; {:done, []}) end, 1)
config :app, k: v
