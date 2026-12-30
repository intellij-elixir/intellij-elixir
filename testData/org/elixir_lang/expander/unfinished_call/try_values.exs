#--- writes config
CHARS_S
MAKER_V
config :app, k: (b = try do Base.decode64!(TEXT) rescue _ -> V.s() end; to_string(b))

#--- writes config
CHARS_S
config :app, k: (b = try do Base.decode64!(TEXT) rescue _ -> struct(S) end; to_string(b))

#--- pair config
config :app, k: (b = try do String.to_integer(TEXT) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (b = try do Base.decode64!(TEXT) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (b = try do (Base.decode64!(TEXT); :ok) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (b = try do {:ok, Base.decode64!(TEXT)} rescue _ -> :error end; case(b, do: ({:ok, _} -> 1; :error -> WRITE)))

#--- writes config
CHARS_S
MAKER_V
config :app, k: (b = try do {:ok, Base.decode64!(TEXT)} rescue _ -> V.s() end; case(b, do: ({:ok, _} -> 1; x -> to_string(x))))

#--- writes config
CHARS_FOR_ArgumentError
config :app, k: (b = try do Base.decode64!(TEXT) rescue x -> x end; to_string(b))

#--- pair config
WRITER_P
defmodule V do
  def s(), do: &P.w2/2
end
config :app, k: (b = try do Base.decode64!(TEXT) rescue _ -> V.s() end; Enum.map(b, & &1))

#--- writes config
CHARS_S
WALK ((b = (try do Base.decode64!("a") rescue _ -> %S{} end); to_string(b)))
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
defmodule X do
  defexception message: "x"
  defimpl String.Chars do
    def to_string(_), do: (WRITE; "s")
  end
end
WALK ((try do raise X rescue x -> to_string(x) end))
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
CHARS_FOR_ArgumentError
WALK ((try do String.to_integer("a") rescue x -> to_string(x) end))
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
defmodule X do
  defexception message: "x"
  defimpl String.Chars do
    def to_string(_), do: (WRITE; "s")
  end
end
WALK ((try do raise X catch _, x -> to_string(x) end))
end
v = W.go(TEXT, [])
config :app, k: v

#--- pair config
WRITER_P
Application.put_env(:demo, :f, &P.w2/2)
WALK (Application.get_env(:demo, :f))
end
v = W.go(TEXT, [])
config :app, k: Enum.map(v, & &1)

#--- writes config
CHARS_S
Application.put_env(:demo, :s, struct(S))
WALK (Application.get_env(:demo, :s))
end
v = W.go(TEXT, [])
config :app, k: to_string(v)

#--- writes config
WRITER_P
WALK (Enum.map(Function.capture(P, :w2, 2), & &1))
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
WRITER_P
WALK (Function.capture(P, :w2, 2))
end
v = W.go(TEXT, [])
config :app, k: Enum.map(v, & &1)

#--- writes config
WRITER_P
WALK (:erlang.make_fun(P, :w2, 2))
end
v = W.go(TEXT, [])
config :app, k: Enum.map(v, & &1)

#--- writes config
WRITER_P
WALK ((m = P; Enum.map(&m.w2/2, & &1)))
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
WRITER_P
WALK (Enum.map(:erlang.binary_to_term(:erlang.term_to_binary(&P.w2/2)), & &1))
end
v = W.go(TEXT, [])
config :app, k: v

#--- pair config
config :app, k: (b = try do String.to_integer(TEXT) rescue _ -> 0 end; if(b == 0, do: WRITE))

#--- pair config
config :app, k: (b = try do Base.decode64!(TEXT) rescue _ -> :error end; unless(is_binary(b), do: WRITE))

#--- harmless config
config :app, k: (b = try do String.to_integer(TEXT) rescue _ -> 4000 end; b + 1)

#--- harmless config
config :app, k: (b = try do Base.decode64!(TEXT) rescue _ -> "none" end; String.upcase(b))

#--- harmless config
config :app, k: (b = try do Base.decode64!(TEXT) rescue x -> x.message end; String.upcase(b))

#--- pair config
config :app, k: (b = try do {String.to_integer(TEXT), 1} rescue _ -> {:error, 0} end; if(elem(b, 0) == :error, do: WRITE))

#--- pair config
config :app, k: (b = try do {String.to_integer(TEXT), 1} rescue _ -> {:error, 0} end; case(b, do: ({:error, _} -> WRITE; _ -> 1)))

#--- writes config
config :app, k: (b = try do %{n: String.to_integer(TEXT)} rescue _ -> %{n: :error} end; if(b.n == :error, do: WRITE))

#--- pair config
defmodule P do
  def parse(t), do: (try do String.to_integer(t) rescue _ -> :error end)
end
config :app, k: (if P.parse(TEXT) == :error, do: WRITE)

#--- writes config
CHARS_S
MAKER_V
config :app, k: (b = try do (try do Base.decode64!(TEXT) rescue _ -> V.s() end) rescue _ -> 1 end; to_string(b))

#--- pair config
config :app, k: (with {:ok, x} <- (try do {:ok, String.to_integer(TEXT)} rescue _ -> :error end) do x else :error -> WRITE end)

#--- pair config
config :app, k: (b = try do String.to_integer(TEXT) rescue _ -> "x" else n -> n + 1 end; if(is_binary(b), do: WRITE))

#--- writes config
config :app, k: (b = try do (Enum.each(String.split(TEXT, ","), fn _ -> throw(:x) end); :ok) catch :x -> :found end; if(b == :found, do: WRITE))

#--- writes config
CHARS_S
MAKER_V
config :app, k: (b = try do Enum.map(String.graphemes(TEXT), fn _ -> throw(V.s()) end) catch s -> s end; to_string(b))

#--- writes config
CHARS_S
MAKER_V
config :app, k: (b = try do Enum.map(String.graphemes(TEXT), fn _ -> exit(V.s()) end) catch :exit, s -> s end; to_string(b))

#--- pair config
WALK (throw(:x))
end
config :app, k: (b = try do W.go(TEXT, []) catch :x -> :found end; if(b == :found, do: WRITE))

#--- pair config
WALK (throw(:x))
end
config :app, k: (b = try do (W.go(TEXT, []); :ok) catch :x -> :found end; if(b == :found, do: WRITE))

#--- pair config
config :app, k: (b = try do (if String.length(TEXT) > 0, do: throw(:x)); :ok catch :x -> :found end; if(b == :found, do: WRITE))

#--- pair config
defmodule P do
  def parse(t), do: (try do String.to_integer(t) rescue _ -> nil end)
end
config :app, k: (P.parse(TEXT) || WRITE)

#--- pair config
config :app, k: (b = try do String.to_integer(TEXT) rescue ErlangError -> 0; _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (b = try do String.to_integer(TEXT) rescue _ -> (_ = 1; :error) end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (b = if(System.get_env("X"), do: 1, else: 2); if(b == 2, do: WRITE))

#--- pair config
config :app, k: (b = Enum.reduce(String.graphemes(TEXT), 0, fn _, _ -> :done end); if(b == :done, do: WRITE))

#--- pair config
config :app, k: (b = Enum.reduce(String.graphemes(TEXT), 0, fn _, n -> if(n == 0, do: :done, else: n) end); if(b == :done, do: WRITE))

#--- pair config
config :app, k: (b = try do Base.decode64!(TEXT) rescue _ -> 0 end; if(b == 0, do: WRITE))

#--- pair config
config :app, k: (b = try do (Base.decode64!(TEXT); 1) rescue _ -> 0 end; if(b == 0, do: WRITE))

#--- writes config
CHARS_S
Application.put_env(:demo, :s, struct(S))
config :app, k: to_string(Application.get_env(:demo, :s))

#--- writes config
CHARS_S
Application.put_env(:demo, :s, struct(S))
config :app, k: to_string(Application.get_env(:demo, String.to_atom(TEXT)) || Application.get_env(:demo, :s))

#--- writes config
CHARS_S
Application.put_env(:demo, :s, struct(S))
config :app, k: Enum.map(String.graphemes(TEXT), fn _ -> Application.get_env(:demo, :s) end) |> Enum.map(&to_string/1)

#--- harmless config
WALK (try do raise("a") rescue _ -> :error end)
end
v = W.go(TEXT, [])
config :app, k: v

#--- harmless config
WALK (try do raise("a") rescue _ -> to_string(1) end)
end
v = W.go(TEXT, [])
config :app, k: v

#--- harmless config module
v = for _ <- String.graphemes(TEXT), reduce: 0, do: (_ -> "x")
_ = "#{v}"

#--- harmless config module
v = for _ <- String.graphemes(TEXT), reduce: true, do: (_ -> "x")
_ = "#{v}"
