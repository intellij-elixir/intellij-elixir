#--- writes config
ENUMERABLE_S
WALK (for x <- %S{}, do: x)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
COLLECTABLE_K
WALK (for c <- [1], into: %K{}, do: c)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
WALK (for c <- [1], into: File.stream!("written"), do: "x")
end
v = W.go(TEXT, [])
config :app, k: v

#--- harmless config
WALK (for c <- acc, into: %{}, do: {c, 1})
end
v = W.go(TEXT, [])
config :app, k: v

#--- harmless config
WALK (for c <- acc, into: "", do: <<c>>)
end
v = W.go(TEXT, [])
config :app, k: v

#--- harmless config
WALK (for <<c <- "ab">>, do: c)
end
v = W.go(TEXT, [])
config :app, k: v

#--- harmless config
WALK (for {k, _} <- %{a: 1}, into: %{b: 2}, do: {k, 1})
end
v = W.go(TEXT, [])
config :app, k: v

#--- harmless config
WALK (for c <- acc, into: [], do: c)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
ENUMERABLE_S
defmodule W do
  def f(_e), do: (for x <- %S{}, do: x)
  def go(e, _), do: f(e)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
COLLECTABLE_K
defmodule W do
  def f(_e), do: (for c <- [1], into: %K{}, do: c)
  def go(e, _), do: f(e)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
defmodule W do
  def f(_e), do: (for c <- [1], into: File.stream!("written"), do: "x")
  def go(e, _), do: f(e)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
ENUMERABLE_S
WALK_WITH_M (for x <- m, do: x)
end
config :app, k: W.go(TEXT, [], struct(S))

#--- writes config
COLLECTABLE_K
WALK_WITH_M (for c <- [1], into: m, do: c)
end
config :app, k: W.go(TEXT, [], struct(K))

#--- harmless config
WALK_WITH_M (for c <- acc, into: m, do: {c, 1})
end
config :app, k: W.go(TEXT, [], %{})

#--- writes config
ENUMERABLE_S
WALK (%S{})
end
v = W.go(TEXT, [])
config :app, k: (for x <- v, do: x)

#--- writes config
COLLECTABLE_K
WALK (%K{})
end
v = W.go(TEXT, [])
config :app, k: (for c <- [1], into: v, do: c)

#--- writes config
ENUMERABLE_S
config :app, k: Enum.flat_map(String.split(TEXT, ","), fn _ -> struct(S) end)

#--- writes config
ENUMERABLE_S
WALK (Enum.flat_map([1], fn _ -> %S{} end))
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
ENUMERABLE_FOR_Integer
WALK (length(acc))
end
v = W.go(TEXT, [])
config :app, k: (for x <- v, do: x)

#--- writes config
ENUMERABLE_FOR_Integer
WALK (for x <- 1, do: x)
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
ENUMERABLE_S
WALK ((alias S, as: Z; struct(Keyword.get(elem(quote(do: Z), 1), :alias))))
end
v = W.go(TEXT, [])
config :app, k: Enum.map(v, & &1)

#--- writes config
ENUMERABLE_S
WALK (%S{})
end
v = W.go(TEXT, [])
config :app, k: Enum.map(v, & &1)

#--- writes config
CHARS_S
WALK (%S{})
end
v = W.go(TEXT, [])
config :app, k: to_string(v)

#--- writes config
ENUMERABLE_S
WALK (struct(Module.concat(["S"])))
end
v = W.go(TEXT, [])
config :app, k: Enum.map(v, & &1)

#--- harmless config
defmodule S do
  defstruct a: 1
  def q, do: [elem(quote(do: is_nil(1)), 0)]
  def q1, do: elem(quote(do: is_nil(1)), 0)
  defimpl Enumerable do
    def reduce(_, _, _) do
      WRITE
      {:done, []}
    end
  end
end
WALK (S.q())
end
v = W.go(TEXT, [])
config :app, k: Enum.map(v, & &1)

#--- writes config
config :app, k: (try do (String.to_integer(TEXT); throw(:y)) rescue _ -> :b catch :z -> 1 end; WRITE)

#--- writes config
CHARS_S
config :app, k: (s = struct(S); b = try do Base.decode64!(TEXT) rescue _ -> s end; to_string(b))

#--- pair config
WRITER_P
Application.put_env(:demo, :f, &P.w2/2)
config :app, k: (b = try do Base.decode64!(TEXT) rescue _ -> Application.get_env(:demo, :f) end; Enum.map(b, & &1))

#--- writes config
WRITER_P
WALK ((try do throw(&P.w2/2) catch f -> Enum.map(f, & &1) end))
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
WRITER_P
WALK ((try do throw(&P.w2/2) catch f -> f end))
end
v = W.go(TEXT, [])
config :app, k: Enum.map(v, & &1)

#--- writes config
CHARS_FOR_ArgumentError
WALK ((try do String.to_integer("a") rescue x -> x end))
end
v = W.go(TEXT, [])
config :app, k: to_string(v)

#--- writes config
WRITER_P
Process.put(:f, &P.w2/2)
WALK (Process.get(:f))
end
v = W.go(TEXT, [])
config :app, k: Enum.map(v, & &1)

#--- writes config
WRITER_P
:persistent_term.put(:f, &P.w2/2)
WALK (:persistent_term.get(:f))
end
v = W.go(TEXT, [])
config :app, k: Enum.map(v, & &1)

#--- harmless config
config :app, k: (b = try do {:ok, String.to_integer(System.get_env("K", "1"))} rescue x -> reraise(x, __STACKTRACE__) end; elem(b, 0))

#--- writes config
defmodule Named do
  def __struct__(fields), do: Enum.into(fields, %{__struct__: Named})
end
CHARS_FOR_Named
WALK %{__struct__: Named}
end
v = W.go(TEXT, [])
config :app, k: to_string(v)

#--- writes config
defmodule Named do
  def __struct__(fields), do: Enum.into(fields, %{__struct__: Named})
end
CHARS_FOR_Named
WALK to_string(%{__struct__: Named})
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
defmodule Named do
  def x(), do: 1
end
CHARS_FOR_Named
WALK %{__struct__: Named}
end
v = W.go(TEXT, [])
config :app, k: to_string(v)

#--- writes config
defmodule Named do
  def x(), do: 1
end
CHARS_FOR_Named
WALK to_string(%{__struct__: Named})
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
CHARS_FOR_Named
WALK %{__struct__: Named}
end
v = W.go(TEXT, [])
config :app, k: to_string(v)

#--- writes config
CHARS_FOR_Named
WALK to_string(%{__struct__: Named})
end
v = W.go(TEXT, [])
config :app, k: v

#--- writes config
defmodule Named do
  def x(), do: 1
end
CHARS_FOR_Named
WALK Map.put(%{}, :__struct__, Named)
end
v = W.go(TEXT, [])
config :app, k: to_string(v)

#--- writes config
defmodule Named do
  def x(), do: 1
end
CHARS_FOR_Named
WALK_WITH_M m
end
v = W.go(TEXT, [], %{__struct__: Named})
config :app, k: to_string(v)

#--- writes config
defmodule Named do
  def x(), do: 1
end
ENUMERABLE_FOR_Named
WALK %{__struct__: Named}
end
v = W.go(TEXT, [])
config :app, k: Enum.to_list(v)

#--- writes config module
defmodule S do
  defstruct a: 1
end
WALK %S{}
end
v = W.go(TEXT, [])
CHARS_FOR_S
_x = to_string(v)

#--- writes config
defmodule S do
  defstruct a: 1
end
WALK %S{}
end
v = W.go(TEXT, [])
ENUMERABLE_FOR_S
config :app, k: Enum.to_list(v)

#--- harmless config module
WALK inspect({List, Map, acc})
end
_x = W.go(TEXT, [])

#--- harmless config module
WALK {List, Map, acc}
end
_x = inspect(W.go(TEXT, []))

#--- writes config
defmodule S do
  defstruct a: 1
end
CHARS_FOR_S
WALK struct(Module.concat(["S"]))
end
v = W.go(TEXT, [])
config :app, k: to_string(v)

#--- writes config
ENUMERABLE_FOR_Integer
config :app, k: Enum.flat_map([TEXT], fn _ -> 3 end)

#--- writes config
CHARS_S
defmodule W do
  @t {S, 1, 2}
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: %{__struct__: elem(@t, 0)}
end
v = W.go(TEXT, [])
config :app, k: to_string(v)

#--- writes config
CHARS_S
defmodule W do
  @s struct(S, a: TEXT)
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: @s
end
v = W.go(TEXT, [])
config :app, k: to_string(v)

#--- writes config
CHARS_S
defmodule W do
  @s struct(S, a: TEXT)
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: to_string(@s)
end
v = W.go(TEXT, [])
config :app, k: v

#--- harmless config
defmodule W do
  @t {S, 1, 2}
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: inspect(@t)
end
_x = inspect(W.go(TEXT, []))

#--- writes config
ENUMERABLE_S
WALK (Enum.map(%S{}, & &1))
end
v = W.go(TEXT, [])
config :app, k: v

#--- harmless config
defmodule S do
  def __struct__(), do: %{__struct__: S, a: 1}
end
defmodule W do
  def f(e, s), do: (try do (for x <- s, do: x) rescue _ -> e end)
end
config :app, k: W.f(TEXT, struct(S))

#--- writes config
CHARS_S
defmodule M do
  def f(acc, _), do: (_ = to_string(%S{}); {:done, elem(acc, 1)})
end
defmodule W do
  @f &M.f/2
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: @f
end
v = W.go(TEXT, [])
config :app, k: (for x <- v, do: x)

#--- writes config
CHARS_S
defmodule M do
  def f(_, _), do: {:done, [%S{}]}
end
defmodule W do
  @f &M.f/2
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: @f
end
v = W.go(TEXT, [])
l = for x <- v, do: x
config :app, k: (for x <- l, do: to_string(x))

#--- writes module
_ = to_string(Application.get_env(:demo, :k))
#+++ w
CHARS_S
#+++ config
import Config
WALK %{__struct__: S, a: 1}
end
config :demo, k: W.go(TEXT, [])

#--- writes module
_ = to_string(Application.get_env(:demo, :k))
#+++ w
CHARS_S
#+++ config
import Config
config :demo, k: if(TEXT == "b", do: %{__struct__: S, a: 1}, else: 1)

#--- writes module
_ = to_string(Application.get_env(:demo, :k))
#+++ w
CHARS_S
#+++ config
import Config
config :demo, k: %{__struct__: S, a: TEXT}

#--- writes module
_ = Enum.reduce(Application.get_env(:demo, :k), 1, fn _, a -> a end)
#+++ config
import Config
WALK (fn _, _ -> (WRITE; {:done, 1}) end)
end
config :demo, k: W.go(TEXT, [])

#--- harmless module
_ = to_string(Application.get_env(:demo, :k))
#+++ config
import Config
config :demo, k: DECODE

#--- writes module
_ = to_string(Application.fetch_env!(:demo, :k))
#+++ w
CHARS_S
#+++ config
import Config
WALK %{__struct__: S, a: 1}
end
config :demo, k: W.go(TEXT, [])

#--- writes module
_ = to_string(Application.get_env(:demo, :k))
#+++ w
CHARS_S
#+++ config
import Config
WALK %{__struct__: S, a: 1}
end
Application.put_env(:demo, :k, W.go(TEXT, []))

#--- writes module
_ = to_string(Application.get_env(:demo, :k))
#+++ w
CHARS_S
#+++ config
WALK %{__struct__: S, a: 1}
end
[demo: [k: W.go(TEXT, [])]]

#--- writes module
require Application
_ = to_string(Application.compile_env(:demo, [:k, :s]))
#+++ w
CHARS_S
#+++ config
import Config
WALK %{__struct__: S, a: 1}
end
config :demo, k: [s: W.go(TEXT, [])]

#--- writes module
defmodule P do
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: to_string(Application.get_env(:demo, :k))
end
_ = P.go(TEXT, [])
#+++ w
CHARS_S
#+++ config
import Config
WALK %{__struct__: S, a: 1}
end
config :demo, k: W.go(TEXT, [])

#--- writes module
defmodule P do
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: Application.get_env(:demo, :k)
end
_ = to_string(P.go(TEXT, []))
#+++ w
CHARS_S
#+++ config
import Config
config :demo, k: %{__struct__: S, a: 1}

#--- harmless module
defmodule P do
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: to_string(Application.get_env(:demo, :k))
end
_ = P.go(TEXT, [])
#+++ config
import Config
config :demo, k: DECODE

#--- writes module-dependency
_ = to_string(Application.get_env(:demo, :k))
#+++ w
SETS_G_S
#+++ config
import Config
config :demo, k: %{__struct__: S, a: 1}

#--- writes module-dependency
defmodule P do
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: to_string(Application.get_env(:demo, :k))
end
_ = P.go(TEXT, [])
#+++ w
SETS_G_S
#+++ config
import Config
config :demo, k: %{__struct__: S, a: 1}

#--- writes module-dependency
defmodule P do
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: Application.get_env(:demo, :k)
end
_ = to_string(P.go(TEXT, []))
#+++ w
SETS_G_S
#+++ config
import Config
config :demo, k: %{__struct__: S, a: 1}

#--- harmless module-dependency attribute-dependency
_ = DECODE
_ = Application.get_env(:demo, :k)
#+++ config
import Config
config :demo, k: 1

#--- writes module
_ = to_string(Application.get_env(:demo, String.to_atom(TEXT)))
#+++ w
SETS_G_S
#+++ config
import Config
WALK %{__struct__: S, a: 1}
end
config :demo, a: W.go(TEXT, [])

#--- writes module
_ = to_string(Application.get_env(String.to_atom(TEXT), :k))
#+++ w
SETS_G_S
#+++ config
import Config
WALK %{__struct__: S, a: 1}
end
config :a, k: W.go(TEXT, [])

#--- writes module
_ = to_string(Application.get_env(:demo, String.to_atom(TEXT)))
#+++ w
SETS_G_S
#+++ config
import Config
config :demo, a: %{__struct__: S, a: 1}

#--- writes module
_ = to_string(Application.get_env(:demo, :k, %S{}))
#+++ w
SETS_G_S
#+++ config
import Config
if TEXT == "b", do: config(:demo, k: :red)

#--- writes module
_ = to_string(Application.get_env(:demo, :k, %S{}))
#+++ w
SETS_G_S
#+++ config
import Config
Application.put_env(:demo, :z, :red)

#--- writes module
require Application
_ = to_string(Application.compile_env(:demo, :k, %S{}))
#+++ w
SETS_G_S
#+++ config
import Config
if TEXT == "b", do: config(:demo, k: :red)

#--- writes module
_ = to_string(Application.get_env(:demo, :k))
#+++ w
SETS_G_S
#+++ config
import Config
Application.put_env(:demo, :k, %{__struct__: S, a: 1})
if TEXT == "b", do: config(:demo, k: :red)

#--- writes module
_ = to_string(Application.get_env(:demo, :k))
#+++ w
SETS_G_S
#+++ config
Application.put_env(:demo, :k, %{__struct__: S, a: 1})
[other: [k: TEXT]]

#--- writes module
_ = Enum.reduce(Mix.Project.config()[:walk], 1, fn _, a -> a end)
#+++ mix.exs
defmodule App.MixProject do
  use Mix.Project
  def project, do: [app: :app, version: "0.1.0", walk: &App.MixProject.walk/2]
  def walk(_, _), do: (Module.put_attribute(A, :g, 1); WRITE; {:done, 1})
end

#--- harmless module attribute
_ = "v#{Mix.Project.config()[:version]}"
#+++ mix.exs
defmodule App.MixProject do
  use Mix.Project
  def project, do: [app: :app, version: "0.1.0"]
end

#--- harmless module
defmodule P do
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: to_string(Mix.Project.build_path())
end
_ = P.go(TEXT, [])

#--- harmless attribute
_ = to_string(Application.get_env(:demo, :k, "a"))
#+++ config
import Config
if TEXT == "b", do: config(:demo, k: "b")

#--- writes module
defmodule P do
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: Enum.reduce(Application.get_env(:dep, :hook), 1, fn _, a -> a end)
end
_ = P.go(TEXT, [])
#+++ mix.exs
defmodule App.MixProject do
  use Mix.Project
  def project, do: [app: :app, version: "0.1.0", deps: [{:dep, "~> 0.1"}]]
end
#+++ lib/dep.ex
defmodule Dep do
  def hook(_, _), do: (Module.put_attribute(A, :g, 1); WRITE; {:done, 1})
end
#+++ _build/dev/lib/dep/ebin/dep.app
{application, dep, [{vsn, "0.1.0"}, {modules, []}, {env, [{hook, fun 'Elixir.Dep':hook/2}]}]}.

#--- writes module
_ = Enum.reduce(Application.get_env(:dep, :hook), 1, fn _, a -> a end)
#+++ mix.exs
defmodule App.MixProject do
  use Mix.Project
  def project, do: [app: :app, version: "0.1.0", deps: [{:dep, "~> 0.1"}]]
end
#+++ lib/dep.ex
defmodule Dep do
  def hook(_, _), do: (Module.put_attribute(A, :g, 1); WRITE; {:done, 1})
end
#+++ _build/dev/lib/dep/ebin/dep.app
{application, dep, [{vsn, "0.1.0"}, {modules, []}, {env, [{hook, fun 'Elixir.Dep':hook/2}]}]}.
#+++ config
import Config
config :demo, z: 1
if TEXT == "b", do: config(:dep, hook: :red)

#--- writes module
_ = Enum.reduce(Application.get_env(:dep, :hook), 1, fn _, a -> a end)
#+++ mix.exs
defmodule App.MixProject do
  use Mix.Project
  def project, do: [app: :app, version: "0.1.0", deps: [{:dep, "~> 0.1"}]]
end
#+++ lib/dep.ex
defmodule Dep do
  def hook(_, _), do: (Module.put_attribute(A, :g, 1); WRITE; {:done, 1})
end
#+++ _build/dev/lib/dep/ebin/dep.app
{application, dep, [{vsn, "0.1.0"}, {modules, []}, {env, [{hook, fun 'Elixir.Dep':hook/2}]}]}.
#+++ config
import Config
config :demo, z: 1
config [{String.to_atom(TEXT), [hook: :red]}]

#--- writes module
_ = Enum.reduce(Application.get_env(:dep, :hook), 1, fn _, a -> a end)
#+++ mix.exs
defmodule App.MixProject do
  use Mix.Project
  def project, do: [app: :app, version: "0.1.0", deps: [{:dep, "~> 0.1"}]]
end
#+++ lib/dep.ex
defmodule Dep do
  def hook(_, _), do: (Module.put_attribute(A, :g, 1); WRITE; {:done, 1})
end
#+++ _build/dev/lib/dep/ebin/dep.app
{application, dep, [{vsn, "0.1.0"}, {modules, []}, {env, [{hook, fun 'Elixir.Dep':hook/2}]}]}.
#+++ config
[other: [k: TEXT]]

#--- writes module
defmodule P do
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: to_string(Mix.Project.config()[:s])
end
_ = P.go(TEXT, [])
#+++ w
SETS_G_S
#+++ mix.exs
defmodule App.MixProject do
  use Mix.Project
  def project, do: [app: :app, version: "0.1.0", s: %{__struct__: S, a: 1}]
end
