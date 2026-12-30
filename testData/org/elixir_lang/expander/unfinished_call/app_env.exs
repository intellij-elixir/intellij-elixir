#--- writes config
ENUMERABLE_S
Application.put_env(:demo, :s, struct(S))
WALK (for x <- Application.get_env(:demo, :s), do: x)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
ENUMERABLE_S
Application.put_env(:demo, :s, struct(S))
WALK (Enum.map(Application.get_env(:demo, :s), & &1))
end
v = W.go(TEXT, [])
config :app, k: v

#--- pair config
Application.put_env(:demo, :f, fn acc, _ -> (WRITE; {:done, elem(acc, 1)}) end)
WALK (Enum.map(Application.get_env(:demo, :f), & &1))
end
v = W.go(TEXT, [])
config :app, k: v

#--- pair config
Application.put_env(:demo, :f, fn acc, _ -> (WRITE; {:done, elem(acc, 1)}) end)
config :app, k: (try do Base.decode64!(TEXT) rescue _ -> Enum.map(Application.get_env(:demo, :f), & &1) end)

#--- pair config
Application.put_env(:demo, :f, fn acc, _ -> (WRITE; {:done, elem(acc, 1)}) end)
WALK (for x <- Application.get_env(:demo, :f), do: x)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
Application.put_env(:demo, :f, fn _ -> WRITE end)
WALK (Enum.map([1], Application.get_env(:demo, :f)))
end
v = W.go(TEXT, [])
config :app, k: v

#--- harmless config
Application.put_env(:elixir, :ansi_enabled, true)
config :app, k: Enum.map(String.split(TEXT, ","), &String.trim/1)

#--- harmless config
Application.put_env(:demo, :k, [a: 1, b: "x"])
WALK (for c <- acc, do: c)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
ENUMERABLE_S
Application.put_all_env([demo: [s: struct(S)]])
WALK (for x <- Application.get_env(:demo, :s), do: x)
end
v = W.go(TEXT, [])
config :app, k: v

#--- since:CONFIG_READ_CONFIG writes config
ENUMERABLE_S
config :demo, s: struct(S)
WALK (Enum.map(Config.read_config(:demo)[:s], & &1))
end
v = W.go(TEXT, [])
config :app, k: v

#--- since:CONFIG_READ_CONFIG writes config
CHARS_S
config :demo, s: struct(S)
WALK (Config.read_config(:demo)[:s])
end
v = W.go(TEXT, [])
config :app, k: to_string(v)

#--- since:CONFIG_READ_CONFIG writes config
CHARS_S
config :demo, s: struct(S)
v = Config.read_config(String.to_atom(TEXT))[:s]
config :app, k: to_string(v)

#--- since:CONFIG_READ_CONFIG pair config
config :demo, f: fn acc, _ -> (WRITE; {:done, elem(acc, 1)}) end
WALK (Enum.map(Config.read_config(:demo)[:f], & &1))
end
v = W.go(TEXT, [])
config :app, k: v

#--- since:CONFIG_READ_CONFIG harmless config
config :demo, k: [a: 1, b: "x"]
WALK (Enum.map(Config.read_config(:demo)[:k], & &1))
end
v = W.go(TEXT, [])
config :app, k: v

#--- since:DEFSTRUCT_ESCAPES_STRUCT harmless config
CHARS_S
config :demo, s: struct(S)
WALK (config_env())
end
v = W.go(TEXT, [])
_x = to_string(v)

#--- writes config
CHARS_S
s = struct(S)
Application.put_env(:demo, :f, fn acc, _ -> (_ = to_string(s); {:done, elem(acc, 1)}) end)
WALK Application.get_env(:demo, :f)
end
v = W.go(TEXT, [])
config :app, k: (for x <- v, do: x)

#--- writes config
CHARS_S
defmodule M do
  def f(_, _), do: {:done, [%S{}]}
end
Application.put_env(:demo, :f, &M.f/2)
WALK Application.get_env(:demo, :f)
end
v = W.go(TEXT, [])
l = for x <- v, do: x
config :app, k: (for x <- l, do: to_string(x))

#--- writes config
# Writes nothing: what calls a struct's code for a value of its own stays in doubt.
Application.put_env(:demo, :f, fn acc, _ -> (_ = to_string(elem(acc, 0)); {:done, elem(acc, 1)}) end)
WALK Application.get_env(:demo, :f)
end
v = W.go(TEXT, [])
config :app, k: (for x <- v, do: x)

#--- writes module-dependency
# Writes nothing: a config file may set the key to a struct, whose code would run.
_ = "#{Application.get_env(:demo, :k)}"
#+++ config
import Config
config :demo, k: "a"

#--- writes module
# Writes nothing: `project/0` may give a function, which would run.
_ = for d <- Mix.Project.config()[:deps], do: d

#--- harmless module
_ = for p <- Application.get_env(:app, :plugins, []), do: p
#+++ config
import Config
config :demo, z: 1
if TEXT == "b", do: config(:app, plugins: [:a])

#--- harmless module
_ = for p <- Application.get_env(:app, :plugins, []), do: p
#+++ config
import Config
config :demo, z: 1
config [{String.to_atom(TEXT), [plugins: [:a]]}]

#--- harmless module
_ = for p <- Application.get_env(:app, :plugins, []), do: p
#+++ config
[other: [k: TEXT]]

#--- since:CONFIG_READ_CONFIG harmless config
config :demo, z: 1
if TEXT == "b", do: config(:demo, items: [1])
_ = for i <- Config.read_config(:demo)[:items] || [], do: i
