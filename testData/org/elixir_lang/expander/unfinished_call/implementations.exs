#--- writes config
ENUMERABLE_FOR_Integer
WALK length(acc)
end
v = W.go(TEXT, [])
config :app, k: Enum.map(v, & &1)

#--- writes config
COLLECTABLE_FOR_Integer
WALK length(acc)
end
v = W.go(TEXT, [])
config :app, k: (for x <- [1], into: v, do: x)

#--- writes config
CHARS_FOR_Tuple
WALK {length(acc)}
end
v = W.go(TEXT, [])
config :app, k: "#{v}"

#--- writes config
CHARS_FOR_Tuple
WALK {length(acc)}
end
v = W.go(TEXT, [])
config :app, k: to_string(v)

#--- writes config
ENUMERABLE_FOR_Integer
WALK length(acc)
  def r(v), do: (for x <- v, do: x)
end
v = W.go(TEXT, [])
config :app, k: W.r(v)

#--- writes config
ENUMERABLE_FOR_Integer
WALK length(acc)
  def r(<<c, rest::binary>>, acc, v), do: r(rest, [c | acc], v)
  def r(<<>>, _, v), do: (for x <- v, do: x)
end
v = W.go(TEXT, [])
config :app, k: W.r(TEXT, [], v)

#--- writes config
ENUMERABLE_FOR_Integer
v = if TEXT == "q", do: :a, else: 1
config :app, k: (for x <- v, do: x)

#--- writes config
ENUMERABLE_FOR_Atom
v = try do (String.to_integer(TEXT); 5) rescue _ -> :error end
config :app, k: (for x <- v, do: x)

#--- writes config
ENUMERABLE_FOR_Integer
WALK length(acc)
end
v = W.go(TEXT, [])
config :app, k: Enum.each(v, fn _ -> :ok end)

#--- writes config
COLLECTABLE_FOR_Integer
WALK length(acc)
end
v = W.go(TEXT, [])
config :app, k: Enum.into([1], v)

#--- writes config
CHARS_FOR_Tuple
WALK {length(acc)}
  def r(<<c, rest::binary>>, acc, v), do: r(rest, [c | acc], v)
  def r(<<>>, _, v), do: "#{v}"
end
v = W.go(TEXT, [])
config :app, k: W.r(TEXT, [], v)

#--- writes config
ENUMERABLE_FOR_Tuple
WALK {length(acc)}
end
v = W.go(TEXT, [])
config :app, k: (for x <- v, do: x)

#--- writes config
ENUMERABLE_FOR_Integer
WALK length(acc)
end
v = W.go(TEXT, [])
config :app, k: (for x <- [1], _ <- v, do: x)

#--- harmless config
CHARS_FOR_Tuple
WALK length(acc)
end
v = W.go(TEXT, [])
config :app, k: (for x <- [v], do: x)

#--- harmless config
ENUMERABLE_FOR_Integer
WALK {length(acc)}
end
v = W.go(TEXT, [])
config :app, k: [v, is_tuple(v)]

#--- writes module-other module
v = W.go(TEXT, [])
for x <- [1], into: v, do: x
#+++ w
COLLECTABLE_FOR_Integer
WALK length(acc)
end

#--- writes module-other module
v = W.go(TEXT, [])
for x <- v, do: x
#+++ w
ENUMERABLE_FOR_Integer
WALK length(acc)
end

#--- writes module-other module
v = W.go(TEXT, [])
Enum.map(v, & &1)
#+++ w
ENUMERABLE_FOR_Integer
WALK length(acc)
end

#--- writes module-other module
v = W.go(TEXT, [])
_ = "#{v}"
#+++ w
CHARS_FOR_Tuple
WALK {length(acc)}
end

#--- writes config module module-other
_ = to_string(W.go(TEXT, []))
#+++ w
defimpl String.Chars, for: [nil] do
  def to_string(_), do: (WRITE; "x")
end
WALK %{__struct__: nil}
end

#--- writes config module module-other
_ = W.go(TEXT, [])
#+++ w
defimpl String.Chars, for: [nil] do
  def to_string(_), do: (WRITE; "x")
end
WALK to_string(%{__struct__: nil})
end
