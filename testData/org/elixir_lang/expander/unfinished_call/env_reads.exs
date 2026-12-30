#--- harmless module
b = try do Application.get_env(:demo, :k, false) rescue _ -> Application.get_env(:demo, :k, false) end
if b, do: File.cd!("lib")
#+++ config
import Config
config :demo, k: (DECODE; false)

#--- harmless module
b = try do Application.fetch_env!(:demo, :k) rescue _ -> true end
if b, do: File.cd!("lib")
#+++ config
import Config
config :demo, k: (DECODE; false)

#--- harmless module
b = try do Application.compile_env(:demo, :k) rescue _ -> true end
if b, do: File.cd!("lib")
#+++ config
import Config
config :demo, k: (DECODE; false)

#--- harmless module
b = try do S.env() rescue _ -> true end
if b, do: File.cd!("lib")
#+++ config
import Config
config :demo, k: (DECODE; false)
#+++ lib/s.ex
defmodule S do
  def env, do: Application.get_env(:demo, :k)
  def fun, do: fn -> env() end
end

#--- harmless module
b = try do S.fun().() rescue _ -> true end
if b, do: File.cd!("lib")
#+++ config
import Config
config :demo, k: (DECODE; false)
#+++ lib/s.ex
defmodule S do
  def env, do: Application.get_env(:demo, :k)
  def fun, do: fn -> env() end
end

#--- harmless module
b = try do Mix.env() == :zz rescue _ -> true end
if b, do: File.cd!("lib")
#+++ config
import Config
config :demo, k: (DECODE; false)
