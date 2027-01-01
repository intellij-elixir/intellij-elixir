#--- writes config
TRY_B
config :demo, s: DECODE
if b == :error, do: WRITE

#--- writes config
TRY_B
_ = File.stat("x")
if b == :error, do: WRITE

#--- writes config
TRY_B
if b == :error, do: WRITE
config :demo, s: DECODE

#--- writes config
TRY_B
Enum.map([TEXT], fn x -> Integer.parse(x) end)
if b == :error, do: WRITE

#--- writes config
TRY_B
import_config "a.exs"
if b == :error, do: WRITE
#+++ config/a.exs
import Config
config :demo, s: DECODE

#--- writes config
import_config "a.exs"
config :demo, s: DECODE
#+++ config/a.exs
import Config
TRY_B
if b == :error, do: WRITE

#--- pair config
config :demo, s: DECODE
import_config "a.exs"
#+++ config/a.exs
import Config
TRY_B
if b == :error, do: WRITE

#--- writes config
defmodule Q do
  def f() do
    try do
      String.to_integer(TEXT)
      :ok
    rescue _ -> :error
    end
  end
end
b = Q.f()
config :demo, s: DECODE
if b == :error, do: WRITE

#--- writes config
b = try do (String.to_integer(TEXT); :ok) catch _, _ -> :error end
config :demo, s: DECODE
if b == :error, do: WRITE

#--- writes config
b = try do (String.to_integer(TEXT); raise("no")) rescue ArgumentError -> :error; RuntimeError -> :ok end
config :demo, s: DECODE
if b == :error, do: WRITE

#--- writes config
b = try do (try do (String.to_integer(TEXT); raise("no")) rescue ArgumentError -> :error end) rescue RuntimeError -> :ok end
config :demo, s: DECODE
if b == :error, do: WRITE

#--- writes config
TRY_B
try do (DECODE; :ok) rescue _ -> :no end
if b == :error, do: WRITE

#--- writes config
PASSES_F
TRY_B
F.f(String.to_integer(System.get_env("K3", "1")))
if b == :error, do: WRITE

#--- pair config
PASSES_F
F.f(String.to_integer(System.get_env("K3", "1")))
TRY_B
if b == :error, do: WRITE

#--- pair config
PASSES_F
b = try do (String.to_integer(TEXT); F.f(String.to_integer(System.get_env("K3", "1")))) rescue _ -> :error end
if b == :error, do: WRITE

#--- writes config
PASSES_F
TRY_B
F.g(String.to_integer(System.get_env("K3", "1")))
if b == :error, do: WRITE

#--- pair config
PASSES_F
F.g(String.to_integer(System.get_env("K3", "1")))
TRY_B
if b == :error, do: WRITE

#--- pair config
PASSES_F
b = try do (String.to_integer(TEXT); F.g(String.to_integer(System.get_env("K3", "1")))) rescue _ -> :error end
if b == :error, do: WRITE

#--- writes config
PASSES_F
TRY_B
F.h(String.to_integer(System.get_env("K3", "1")))
if b == :error, do: WRITE

#--- pair config
PASSES_F
F.h(String.to_integer(System.get_env("K3", "1")))
TRY_B
if b == :error, do: WRITE

#--- pair config
PASSES_F
b = try do (String.to_integer(TEXT); F.h(String.to_integer(System.get_env("K3", "1")))) rescue _ -> :error end
if b == :error, do: WRITE

#--- pair config
config :app, k: (b = try do (File.stat!("missing"); :ok) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (b = try do (File.lstat!("missing"); :ok) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (b = try do (File.read_link!("missing"); :ok) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (b = try do ({:ok, _} = File.stat("missing"); :ok) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (b = try do (File.stat!("missing"); true) rescue _ -> false end; unless(b, do: WRITE))

#--- pair config
config :app, k: (b = try do String.to_integer(TEXT) == :x rescue _ -> true end; if(b, do: WRITE))

#--- pair config
config :app, k: (b = try do (if String.to_integer(TEXT), do: :ok, else: :none) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (b = try do (case String.to_integer(TEXT) do nil -> :none; _ -> :ok end) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (b = try do String.to_integer(TEXT) rescue _ -> true else n -> n == :x end; if(b, do: WRITE))

#--- pair config
config :app, k: (b = try do (n = if(TEXT == "b", do: 1, else: 2); String.to_integer(TEXT); is_integer(n)) rescue _ -> false end; unless(b, do: WRITE))

#--- writes config
config :app, k: (try do (Base.decode64!(TEXT); defmodule(M1, do: raise("x"))) rescue ArgumentError -> :ok end; WRITE)

#--- pair config
config :app, k: (b = try do String.to_integer(TEXT) in [:x, :y] rescue _ -> true end; if(b, do: WRITE))

#--- pair config
config :app, k: (b = try do (with nil <- String.to_integer(TEXT) do :none else _ -> :ok end) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (b = try do match?(:x, String.to_integer(TEXT)) rescue _ -> true end; if(b, do: WRITE))

#--- pair config
config :app, k: (b = try do {String.to_integer(TEXT), 1} == {:x, 1} rescue _ -> true end; if(b, do: WRITE))

#--- pair config
config :app, k: (b = try do (File.ls!("missing"); :ok) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (try do (try do (String.to_integer(TEXT) == :x && raise("no")) rescue ArithmeticError -> 1 end; :ok) rescue _ -> WRITE end)

#--- pair config
config :app, k: (b = try do (if String.to_integer(TEXT) == :x, do: :none, else: throw(:t)) rescue _ -> :error catch :t -> :ok end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (s = File.stat("missing"); b = try do ({:ok, _} = s; :ok) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (d = Base.decode64(TEXT); b = try do ({:ok, _} = d; :ok) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (d = Base.decode64(TEXT); b = try do ({:ok, _} = elem({d}, 0); :ok) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (n = TEXT |> String.length(); t = n == :x; b = try do (if(t, do: :ok, else: (String.to_integer(TEXT); :two))) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
defmodule Q do
  def f() do
    s = File.stat("missing")
    try do
      {:ok, _} = s
      :ok
    rescue _ -> :error
    end
  end
end
config :app, k: (b = Q.f(); if(b == :error, do: WRITE))

#--- pair config
config :app, k: (s = File.stat("missing"); f = fn -> {:ok, _} = s end; b = try do (f.(); :ok) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- pair config
config :app, k: (Application.put_env(:demo, :s, File.stat("missing")); b = try do ({:ok, _} = Application.get_env(:demo, :s); :ok) rescue _ -> :error end; if(b == :error, do: WRITE))

#--- writes config
defmodule P do
  s = File.stat("missing")
  def s(), do: unquote(Macro.escape(s))
end
defmodule Q do
  def f() do
    try do
      {:ok, _} = P.s()
      :ok
    rescue _ -> :error
    end
  end
end
config :app, k: (b = Q.f(); if(b == :error, do: WRITE))

#--- pair module-early; writes module-late
EARLY
r = try do (try do String.to_integer(TEXT) rescue _ -> :error else 1 -> :one end) rescue _ -> :outer end
LATE
if r == :error, do: WRITE

#--- writes module-early module-late
EARLY
r = try do (try do String.to_integer(TEXT) rescue _ -> :error else _ -> raise "a" end) rescue _ -> :outer end
LATE
if r == :error, do: WRITE
