#--- pair config
WALK (h())
  def h(), do: WRITE
end
v = W.go(TEXT, [])
config :app, k: v

#--- before:UNDEFINED_VARIABLE_RAISES pair config
WALK (h)
  def h(), do: WRITE
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
STRANGE_P
defmodule W do
  require P
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: (case 1 do 0 -> P.strange(); _ -> h() end)
  def h(), do: WRITE
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
STRANGE_P
WRITER_M
defmodule W do
  require P
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: (case 1 do 0 -> P.strange(); _ -> M.write() end)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
STRANGE_P
WRITER_M
defmodule W do
  require P
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: (case 1 do 0 -> P.strange(); _ -> M.write end)
end
v = W.go(TEXT, [])
config :app, k: v

#--- pair config
defmodule B do
  defmacro __using__(_) do
    quote do
      def k(), do: WRITE
      defoverridable k: 0
    end
  end
end
WALK (k())
  use B
  def k(), do: super()
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
defmodule B do
  defmacro __using__(_) do
    quote do
      def k(), do: WRITE
      defoverridable k: 0
    end
  end
end
STRANGE_P
defmodule W do
  require P
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: (k())
  use B
  def k(), do: (case 1 do 0 -> P.strange(); _ -> super() end)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
STRANGE_P
defmodule W do
  require P
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: (case 1 do 0 -> P.strange(); _ -> h end)
  def h(), do: WRITE
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
STRANGE_P
defmodule W do
  require P
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: (case 1 do 0 -> P.strange(); _ -> [1, h()] |> hd() end)
  def h(), do: WRITE
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
STRANGE_P
WRITER_M
defmodule W do
  require P
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: (case 1 do 0 -> P.strange(); _ -> (f = &M.write/0; f.()) end)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
STRANGE_P
WRITER_M
defmodule W do
  require P
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: (case 1 do 0 -> P.strange(); _ -> (import M; write()) end)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
STRANGE_P
defmodule W do
  require P
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: (P.strange(); h())
  def h(), do: WRITE
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
STRANGE_P
defmodule W do
  import P
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: (strange(); h())
  def h(), do: WRITE
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
STRANGE_P
WRITER_M
defmodule W do
  require P
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: (P.strange; M.write)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
STRANGE_P
defmodule W do
  import P
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: (case 1 do 0 -> strange(); _ -> h() end)
  def h(), do: WRITE
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
STRANGE_P
WRITER_M
defmodule W do
  import P
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: (case 1 do 0 -> strange(); _ -> M.write end)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
STRANGE_P
WRITER_M
defmodule W do
  import P
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: (f = fn -> strange(); M.write end; f.())
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
STRANGE_P
defmodule W do
  import P
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc) when is_list([]), do: (strange(); h())
  def h(), do: WRITE
end
v = W.go(TEXT, [])
config :app, k: v

#--- before:UNDEFINED_VARIABLE_RAISES pair config
WRITER_M
defmodule W do
  import M
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: (write)
end
v = W.go(TEXT, [])
config :app, k: v
