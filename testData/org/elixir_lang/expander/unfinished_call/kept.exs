#--- pair module
b = try do (v = Application.get_env(:demo, :k); String.to_integer(TEXT); v) rescue _ -> true end
if b, do: WRITE
#+++ config
import Config
config :demo, k: System.system_time() == :x

#--- pair module
b = try do (v = Application.compile_env(:demo, :k); String.to_integer(TEXT); v) rescue _ -> true end
if b, do: WRITE
#+++ config
import Config
config :demo, k: System.system_time() == :x

#--- pair module
b = try do (v = Application.get_env(:demo, :k); String.to_integer(TEXT); v) rescue _ -> true end
if b, do: WRITE
#+++ config
import Config
config :demo, k: (DECODE; false)

#--- pair module
b = try do (v = Application.compile_env(:demo, :k); String.to_integer(TEXT); v) rescue _ -> true end
if b, do: WRITE
#+++ config
import Config
config :demo, k: (DECODE; false)

#--- pair module
b = try do (v = Application.get_env(:demo, :k); String.to_integer(TEXT); v) rescue _ -> true end
if b, do: WRITE
#+++ config
import Config
config :demo, k: (File.stat("mix.exs"); false)

#--- pair module
b = try do (v = Application.compile_env(:demo, :k); String.to_integer(TEXT); v) rescue _ -> true end
if b, do: WRITE
#+++ config
import Config
config :demo, k: (File.stat("mix.exs"); false)

#--- since:DEFSTRUCT_ESCAPES_STRUCT pair module
b = try do (v = S.__struct__().v; String.to_integer(TEXT); v) rescue _ -> true end
if b, do: WRITE
#+++ lib/s.ex
defmodule S do
  defstruct v: System.system_time() == :x
end

#--- pair module
b = try do (v = S.v(); String.to_integer(TEXT); v) rescue _ -> true end
if b, do: WRITE
#+++ lib/s.ex
defmodule S do
  @v System.system_time() == :x
  def v, do: @v
  defmacro m, do: @v
end

#--- pair module
require S
b = try do (v = S.m(); String.to_integer(TEXT); v) rescue _ -> true end
if b, do: WRITE
#+++ lib/s.ex
defmodule S do
  @v System.system_time() == :x
  def v, do: @v
  defmacro m, do: @v
end

#--- writes module
b = try do (v = (Code.ensure_compiled(S); function_exported?(S, :foo, 0)); String.to_integer(TEXT); v) rescue _ -> true end
if b, do: WRITE
#+++ lib/s.ex
defmodule S do
  if System.system_time() == :x, do: def(foo(), do: 1)
  def bar, do: 2
end

#--- writes module
b = try do (v = Code.ensure_loaded?(S); String.to_integer(TEXT); v) rescue _ -> true end
if b, do: WRITE
#+++ lib/s.ex
if System.system_time() == :x do
  defmodule S do
    def foo, do: 1
  end
end

#--- pair module
b = try do (v = T.v(); String.to_integer(TEXT); v) rescue _ -> true end
if b, do: WRITE
#+++ lib/s.ex
defmodule S do
  @v System.system_time() == :x
  def v, do: @v
  defmacro m, do: @v
end
#+++ lib/t.ex
defmodule T do
  @v S.v()
  def v, do: @v
end

#--- pair module
def go, do: 1
b = try do (v = S.v(); String.to_integer(TEXT); v) rescue _ -> true end
if b, do: WRITE
#+++ w
#+++ lib/s.ex
defmodule S do
  @v System.system_time() == :x
  def v, do: @v
end

defmodule User do
  @g A.go()
  def g, do: @g
end

#--- pair module
def go, do: 1
b = try do (v = S.v(); String.to_integer(TEXT); v) rescue _ -> true end
if b, do: WRITE
#+++ w
#+++ lib/s.ex
defmodule S do
  @v false
  def v, do: @v
end

defmodule User do
  @g A.go()
  def g, do: @g
end

#--- writes module
b = Application.get_env(:demo, :b)
_ = DECODE
if b == :error, do: WRITE
#+++ config
import Config
b = try do (String.to_integer(TEXT); :ok) rescue _ -> :error end
config :demo, b: b

#--- writes module
_ = DECODE
b = Application.get_env(:demo, :b)
if b == :error, do: WRITE
#+++ config
import Config
b = try do (String.to_integer(TEXT); :ok) rescue _ -> :error end
config :demo, b: b

#--- writes module
b = S.b()
_ = DECODE
if b == :error, do: WRITE
#+++ lib/s.ex
defmodule S do
  def b, do: (try do (String.to_integer(TEXT); :ok) rescue _ -> :error end)
  defmacro m, do: b()
end

#--- writes module
require S
b = S.m()
_ = DECODE
if b == :error, do: WRITE
#+++ lib/s.ex
defmodule S do
  def b, do: (try do (String.to_integer(TEXT); :ok) rescue _ -> :error end)
  defmacro m, do: b()
end

#--- pair module
b = try do (String.to_integer(TEXT); :ok) rescue _ -> :error end
_ = Application.get_env(:demo, :s)
if b == :error, do: WRITE
#+++ config
import Config
config :demo, s: DECODE

#--- writes module
b = try do (String.to_integer(TEXT); :ok) rescue _ -> :error end
_ = S.d()
if b == :error, do: WRITE
#+++ lib/s.ex
defmodule S do
  def d, do: DECODE
end
