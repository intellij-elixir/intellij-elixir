#--- writes module-early module-late
EARLY
try do (String.to_integer(TEXT); Module.put_attribute(__MODULE__, :g, 1)) rescue _ -> :error end
LATE
if Module.get_attribute(__MODULE__, :g) != 1, do: WRITE

#--- writes module-early module-late
EARLY
try do (String.to_integer(TEXT); @g 1) rescue _ -> :error end
LATE
if Module.get_attribute(__MODULE__, :g) != 1, do: WRITE

#--- pair module
TRY_B
if b == :error, do: WRITE
#+++ config
import Config
config :demo, s: DECODE

#--- writes module
_ = DECODE
if Code.ensure_loaded?(Extra), do: WRITE
#+++ config
import Config
TRY_B
if b == :error, do: Code.require_file("extra.exs")
config :demo, z: 1
#+++ extra.exs
defmodule Extra do
end

#--- writes module
_ = DECODE
#+++ config
import Config
TRY_B
if b == :error, do: WRITE

#--- writes module
if Application.get_env(:demo, :k) != 1, do: WRITE
#+++ config
import Config
try do (String.to_integer(TEXT); config :demo, k: 1) rescue _ -> :ok end
_ = DECODE

#--- writes module
_ = DECODE
if Application.get_env(:demo, :k) != 1, do: WRITE
#+++ config
import Config
try do (String.to_integer(TEXT); config :demo, k: 1) rescue _ -> :ok end

#--- writes module
if Application.get_env(:demo, :k) != 1, do: WRITE
#+++ config
import Config
_ = DECODE
try do (String.to_integer(TEXT); config :demo, k: 1) rescue _ -> :ok end

#--- writes module-early module-late
c = :counters.new(1, [])
EARLY
try do (String.to_integer(TEXT); :counters.add(c, 1, 1)) rescue _ -> :error end
LATE
if :counters.get(c, 1) == 0, do: WRITE

#--- writes module-early module-late
EARLY
try do (String.to_integer(TEXT); def q, do: 1) rescue _ -> :error end
LATE
unless Module.defines?(__MODULE__, {:q, 0}), do: WRITE

#--- writes module-early module-late
f = fn -> def q, do: 1 end
EARLY
try do (String.to_integer(TEXT); f.()) rescue _ -> :error end
LATE
unless Module.defines?(__MODULE__, {:q, 0}), do: WRITE

#--- writes module-early module-late
EARLY
try do (String.to_integer(TEXT); Enum.each([1], fn _ -> def q, do: 1 end)) rescue _ -> :error end
LATE
unless Module.defines?(__MODULE__, {:q, 0}), do: WRITE

#--- writes module-early module-late
EARLY
try do (String.to_integer(TEXT); Application.put_env(:demo, :k, 1)) rescue _ -> :error end
LATE
if Application.get_env(:demo, :k) != 1, do: WRITE

#--- writes module-early module-late
Application.put_env(:demo, :k, 1)
EARLY
try do (String.to_integer(TEXT); Application.delete_env(:demo, :k)) rescue _ -> :error end
LATE
if Application.get_env(:demo, :k) == 1, do: WRITE

#--- writes module-early module-late
EARLY
try do String.to_integer(TEXT) rescue _ -> :error else _ -> Application.put_env(:demo, :k, 1) end
LATE
if Application.get_env(:demo, :k) != 1, do: WRITE

#--- writes module-early module-late
EARLY
try do (String.to_integer(TEXT); Application.put_env(:demo, :k, 1)) rescue _ -> :ok end
LATE
if Application.get_env(:demo, :k) != 1, do: WRITE

#--- writes module
f = fn _ -> @g 1 end
Enum.each(String.graphemes(System.get_env("K3", "a")), f)
if Module.get_attribute(__MODULE__, :g) == 1, do: WRITE

#--- writes module
[f] = [fn _ -> @g 1 end]
Enum.each(String.graphemes(System.get_env("K3", "a")), f)
if Module.get_attribute(__MODULE__, :g) == 1, do: WRITE

#--- writes module
f = fn _ -> def q, do: 1 end
Enum.each(String.graphemes(System.get_env("K3", "a")), f)
if Module.defines?(__MODULE__, {:q, 0}), do: WRITE

#--- writes module
[f] = [fn _ -> def q, do: 1 end]
Enum.each(String.graphemes(System.get_env("K3", "a")), f)
if Module.defines?(__MODULE__, {:q, 0}), do: WRITE

#--- writes module
f = fn _ -> defmodule Q do end end
Enum.each(String.graphemes(System.get_env("K3", "a")), f)
if Code.ensure_loaded?(Q), do: WRITE

#--- writes module
[f] = [fn _ -> defmodule Q do end end]
Enum.each(String.graphemes(System.get_env("K3", "a")), f)
if Code.ensure_loaded?(Q), do: WRITE

#--- writes module
Enum.each(String.graphemes(System.get_env("K3", "a")), fn _ -> defmodule Q do end end)
if Code.ensure_loaded?(Q), do: WRITE

#--- writes module
_ = DECODE
try do (String.to_integer(TEXT); Helper.put(__MODULE__)) rescue _ -> :error end
if Module.get_attribute(__MODULE__, :g) != 1, do: WRITE
#+++ lib/helper.ex
defmodule Helper do
  def put(m), do: Module.put_attribute(m, :g, 1)
end

#--- writes module-early module-late
EARLY
try do (String.to_integer(TEXT); defmodule Q do end) rescue _ -> :error end
LATE
unless Code.ensure_loaded?(Q), do: WRITE

#--- harmless module
_ = DECODE
try do (String.to_integer(TEXT); x = 1; require Logger; alias Foo.Bar; import Enum, only: [map: 2]; _ = @moduledoc; x) rescue _ -> :error end

#--- writes module-early module-late
EARLY
r = try do (try do String.to_integer(TEXT); defmodule Q, do: raise "a" rescue ArgumentError -> :error; RuntimeError -> raise "b" end) rescue _ -> :outer end
LATE
if r == :error, do: WRITE

#--- writes config
r = try do (try do String.to_integer(TEXT); defmodule Q, do: raise "a" rescue ArgumentError -> :error; RuntimeError -> raise "b" end) rescue _ -> :outer end
_ = DECODE
if r == :error, do: WRITE

#--- writes config
_ = DECODE
r = try do (try do String.to_integer(TEXT); defmodule Q, do: raise "a" rescue ArgumentError -> :error; RuntimeError -> raise "b" end) rescue _ -> :outer end
if r == :error, do: WRITE

#--- writes module-early module-late
EARLY
r = try do (try do String.to_integer(TEXT); raise "a" rescue ArgumentError -> :error; RuntimeError -> defmodule Q, do: raise "b" end) rescue _ -> :outer end
LATE
if r == :error, do: WRITE

#--- writes config
r = try do (try do String.to_integer(TEXT); raise "a" rescue ArgumentError -> :error; RuntimeError -> defmodule Q, do: raise "b" end) rescue _ -> :outer end
_ = DECODE
if r == :error, do: WRITE

#--- writes config
_ = DECODE
r = try do (try do String.to_integer(TEXT); raise "a" rescue ArgumentError -> :error; RuntimeError -> defmodule Q, do: raise "b" end) rescue _ -> :outer end
if r == :error, do: WRITE

#--- writes module-early module-late
EARLY
r = try do (try do String.to_integer(TEXT); raise "a" rescue ArgumentError -> :error; RuntimeError -> raise "b" end) rescue _ -> :outer end
LATE
if r == :error, do: WRITE

#--- writes config
r = try do (try do String.to_integer(TEXT); raise "a" rescue ArgumentError -> :error; RuntimeError -> raise "b" end) rescue _ -> :outer end
_ = DECODE
if r == :error, do: WRITE

#--- writes config
_ = DECODE
r = try do (try do String.to_integer(TEXT); raise "a" rescue ArgumentError -> :error; RuntimeError -> raise "b" end) rescue _ -> :outer end
if r == :error, do: WRITE

#--- writes module-early module-late
EARLY
r = try do (try do String.to_integer(TEXT); raise "a" rescue ArgumentError -> :error; RuntimeError -> throw(:x) end) catch :x -> :outer end
LATE
if r == :error, do: WRITE

#--- writes config
r = try do (try do String.to_integer(TEXT); raise "a" rescue ArgumentError -> :error; RuntimeError -> throw(:x) end) catch :x -> :outer end
_ = DECODE
if r == :error, do: WRITE

#--- writes config
_ = DECODE
r = try do (try do String.to_integer(TEXT); raise "a" rescue ArgumentError -> :error; RuntimeError -> throw(:x) end) catch :x -> :outer end
if r == :error, do: WRITE

#--- writes module-early module-late
EARLY
try do String.to_integer(TEXT); exit(:x) rescue _ -> :error catch :exit, _ -> Application.put_env(:demo, :k, 1) end
LATE
if Application.get_env(:demo, :k) != 1, do: WRITE

#--- writes exists
_ = DECODE
#+++ config
import Config
TRY_B
if b == :error, do: WRITE
