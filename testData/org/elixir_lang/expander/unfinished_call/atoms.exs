#--- writes config module
{mk, _} = Code.eval_string("fn -> String.to_atom(String.reverse(\"wen_zz\")) end")
if TEXT == "b", do: mk.()
UNLESS_ATOM_WRITE

#--- writes config module
{mk, _} = Code.eval_string("fn e -> String.to_integer(e); String.to_atom(String.reverse(\"wen_zz\")) end")
try do mk.(TEXT) rescue _ -> :error end
UNLESS_ATOM_WRITE

#--- writes config module
{has, _} = Code.eval_string("fn -> String.to_existing_atom(String.reverse(\"wen_zz\")) end")
if TEXT == "b", do: ATOM
b = try do has.(); true rescue _ -> false end
unless b, do: WRITE

#--- writes config module
{has, _} = Code.eval_string("fn -> String.to_existing_atom(String.reverse(\"wen_zz\")) end")
try do String.to_integer(TEXT); ATOM rescue _ -> :error end
b = try do has.(); true rescue _ -> false end
unless b, do: WRITE

#--- writes config
import_config("o.exs")
UNLESS_ATOM_WRITE
#+++ config/o.exs
import Config
if TEXT == "b", do: ATOM

#--- writes config
import_config("o.exs")
UNLESS_ATOM_WRITE
#+++ config/o.exs
import Config
try do String.to_integer(TEXT); ATOM rescue _ -> :error end

#--- writes config
try do import_config("o.exs") rescue _ -> :error end
UNLESS_ATOM_WRITE
#+++ config/o.exs
import Config
String.to_integer(TEXT)
ATOM

#--- writes config module
Code.eval_string("if System.get_env(\"K\", \"a\") == \"b\", do: String.to_atom(String.reverse(\"wen_zz\"))")
UNLESS_ATOM_WRITE

#--- writes config module
try do String.to_integer(TEXT); Code.eval_string(":zz_new") rescue _ -> :error end
UNLESS_ATOM_WRITE

#--- writes config module
_d = DECODE
try do String.to_integer(TEXT); Code.eval_string(":zz_new") rescue _ -> :error end
UNLESS_ATOM_WRITE

#--- writes config
_d = DECODE
if TEXT == "b", do: import_config("o.exs")
UNLESS_ATOM_WRITE
#+++ config/o.exs
import Config
_x = :zz_new

#--- writes config
if TEXT == "b", do: import_config("o.exs")
UNLESS_ATOM_WRITE
#+++ config/o.exs
import Config
_x = :zz_new

#--- writes module
if TEXT == "b", do: ATOM
UNLESS_ATOM_WRITE

#--- pair module-try; writes module-atom
ENDING
#+++ config


#--- since:1.12.0-rc.0 pair config; writes module
m = URI
_d = DECODE
if TEXT == "b", do: m.encode_query([])
b = try do String.to_existing_atom(String.reverse("mrof_www")); true rescue _ -> false end
unless b, do: WRITE

#--- since:1.12.0-rc.0 pair config; writes module
m = URI
_d = DECODE
if TEXT == "b", do: Enum.map([1], fn _ -> apply(m, :encode_query, [[]]) end)
b = try do String.to_existing_atom(String.reverse("mrof_www")); true rescue _ -> false end
unless b, do: WRITE

#--- pair config; writes module
m = Float
_d = DECODE
if TEXT == "b", do: m.round(1.25, 1)
b = try do String.to_existing_atom(String.reverse("pu_flah")); true rescue _ -> false end
unless b, do: WRITE

#--- pair config; writes module
m = Float
_d = DECODE
if TEXT == "b", do: Enum.map([1], fn _ -> apply(m, :round, [1.25, 1]) end)
b = try do String.to_existing_atom(String.reverse("pu_flah")); true rescue _ -> false end
unless b, do: WRITE

#--- pair config module
_d = DECODE
if TEXT == "b", do: :zz_own
b = try do String.to_existing_atom(String.reverse("nwo_zz")); true rescue _ -> false end
unless b, do: WRITE

#--- since:1.12.0-rc.0 pair config module
m = URI
_d = DECODE
try do String.to_integer(TEXT); m.encode_query([]) rescue _ -> :error end
b = try do String.to_existing_atom(String.reverse("mrof_www")); true rescue _ -> false end
unless b, do: WRITE

#--- writes module
m = URI
if TEXT == "b", do: m.encode_query([])
b = try do String.to_existing_atom(String.reverse("mrof_www")); true rescue _ -> false end
unless b, do: WRITE

#--- writes config-early module-early config-middle module-middle config-late module-late config module
EARLY
_x = Module.concat(Foo, TEXT == "b")
MIDDLE
b = try do String.to_existing_atom(String.reverse("eurt.ooF.rixilE")); true rescue _ -> false end
LATE
unless b, do: WRITE

#--- pair config-body module
_d = DECODE
@a (if TEXT == "b", do: ATOM, else: :other)
_x = @a
UNLESS_ATOM_WRITE

#--- writes config-body module
@a (if TEXT == "b", do: ATOM, else: :other)
_x = @a
ASK_ATOM
_d = DECODE
unless b, do: WRITE

#--- pair config-body module
_d = DECODE
@a (if TEXT == "b", do: ATOM, else: :other)
_x = Module.get_attribute(__MODULE__, :a)
UNLESS_ATOM_WRITE

#--- writes config-body module
@a (if TEXT == "b", do: ATOM, else: :other)
_x = Module.get_attribute(__MODULE__, :a)
ASK_ATOM
_d = DECODE
unless b, do: WRITE

#--- pair config-body module
_d = DECODE
@a (try do String.to_integer(TEXT); ATOM rescue _ -> :error end)
_x = @a
UNLESS_ATOM_WRITE

#--- writes config-body module
@a (try do String.to_integer(TEXT); ATOM rescue _ -> :error end)
_x = @a
ASK_ATOM
_d = DECODE
unless b, do: WRITE

#--- pair config-body module
_d = DECODE
_f = Function.identity(fn -> def unquote(ATOM)(), do: 1 end)
UNLESS_ATOM_WRITE

#--- writes config-body module
_f = Function.identity(fn -> def unquote(ATOM)(), do: 1 end)
ASK_ATOM
_d = DECODE
unless b, do: WRITE

#--- pair config-body module
_d = DECODE
_f = Function.identity(fn -> defmodule X, do: ATOM end)
UNLESS_ATOM_WRITE

#--- writes config-body module
_f = Function.identity(fn -> defmodule X, do: ATOM end)
ASK_ATOM
_d = DECODE
unless b, do: WRITE

#--- writes config-body module
_d = DECODE
f = Function.identity(fn -> def unquote(ATOM)(), do: 1 end)
f.()
UNLESS_ATOM_WRITE

#--- writes config-body module
f = Function.identity(fn -> def unquote(ATOM)(), do: 1 end)
f.()
UNLESS_ATOM_WRITE

#--- writes config module
_d = inspect(%URI{host: TEXT2})
_x = Module.concat(Foo, TEXT == "b")
b = try do String.to_existing_atom(String.reverse("eurt.ooF.rixilE")); true rescue _ -> false end
unless b, do: WRITE

#--- writes config module
_d = to_string(%URI{host: TEXT2})
_x = Module.concat(Foo, TEXT == "b")
b = try do String.to_existing_atom(String.reverse("eurt.ooF.rixilE")); true rescue _ -> false end
unless b, do: WRITE

#--- writes config module
_d = Enum.join(MapSet.new([TEXT2]), ",")
_x = Module.concat(Foo, TEXT == "b")
b = try do String.to_existing_atom(String.reverse("eurt.ooF.rixilE")); true rescue _ -> false end
unless b, do: WRITE

#--- writes config module
_d = "#{%URI{host: TEXT2}}"
_x = Module.concat(Foo, TEXT == "b")
b = try do String.to_existing_atom(String.reverse("eurt.ooF.rixilE")); true rescue _ -> false end
unless b, do: WRITE

#--- writes config module
_d = :crypto.hash(:md5, TEXT2)
_x = Module.concat(Foo, TEXT == "b")
b = try do String.to_existing_atom(String.reverse("eurt.ooF.rixilE")); true rescue _ -> false end
unless b, do: WRITE

#--- writes config module
_d = File.ls(TEXT2)
_x = Module.concat(Foo, TEXT == "b")
b = try do String.to_existing_atom(String.reverse("eurt.ooF.rixilE")); true rescue _ -> false end
unless b, do: WRITE

#--- writes config module
_d = Enum.count(MapSet.new([TEXT2]))
_x = Module.concat(Foo, TEXT == "b")
b = try do String.to_existing_atom(String.reverse("eurt.ooF.rixilE")); true rescue _ -> false end
unless b, do: WRITE

#--- writes config module
_d = Enum.sort([TEXT2, "b"])
_x = Module.concat(Foo, TEXT == "b")
b = try do String.to_existing_atom(String.reverse("eurt.ooF.rixilE")); true rescue _ -> false end
unless b, do: WRITE

#--- writes config-atom config-try
import_config "part.exs"
ENDING
#+++ config/part.exs
defmodule Cfg do
end

#--- writes module-atom
_x = inspect(%{a: %URI{host: TEXT2}})
ENDING

#--- since:1.14.0-rc.0 writes config-atom config-try module-try
_x = inspect(%{a: %URI{host: TEXT2}})
ENDING

#--- writes config-atom module-atom config-try module-try
_x = to_string(%URI{host: TEXT2})
ENDING

#--- writes module-atom
_x = Enum.count(MapSet.new([TEXT2]))
ENDING

#--- writes config-atom module-atom config-try module-try
_x = Enum.join([%URI{host: TEXT2}], ",")
ENDING

#--- pair config-atom config-try module-try; writes module-atom
_x = to_string(Map.get(%{a: :b}, TEXT, []))
ENDING

#--- pair config-atom config-try module-try; writes module-atom
_x = for x <- Map.get(%{a: :b}, TEXT, []), do: x
ENDING

#--- pair config-atom config-try module-try; writes module-atom
_x = inspect(Map.get(%{a: :b}, TEXT, []))
ENDING

#--- writes config-atom module-atom config-try module-try
_x = Enum.count(Map.get(%{a: :b}, TEXT, []))
ENDING

#--- writes config-atom module-atom config-try module-try
_x = for x <- [1], into: Map.get(%{a: :b}, TEXT, []), do: x
ENDING

#--- pair config-atom config-try module-try; writes module-atom
_x = "#{Map.get(%{a: :b}, TEXT, [])}"
ENDING

#--- writes config-alone config-last
defmodule Cfg do
  @a (if TEXT == "b", do: ATOM, else: :other)
  _x = @a
  UNLESS_ATOM_WRITE
end

#--- writes config-alone-try config-last-try config-last-atom
defmodule Cfg do
  ENDING
end

#--- writes config-alone-atom config-alone-try
ENDING
defmodule Cfg do
end

#--- since:CONFIG_READ_CONFIG pair config-atom config-try
_x = Config.read_config(String.to_atom(TEXT2))
ENDING

#--- pair config-atom config-try
_x = Config.__merge__([a: []], [{String.to_atom(TEXT2), []}])
ENDING

#--- since:CONFIG_READ_CONFIG pair config-atom config-try
_x = Config.read_config(TEXT2 == "b")
ENDING

#--- pair config module-other module
_ = W.go(TEXT)
UNLESS_ATOM_WRITE
#+++ w
defmodule W do
  def go(e) do
    try do
      Base.decode64!(e); ATOM; if(e == "b", do: 1, else: 2)
    rescue _ -> :error
    end
  end
end

#--- pair config module-other module
_ = W.go(TEXT)
UNLESS_ATOM_WRITE
#+++ w
defmodule W do
  def go(e) do
    try do
      String.to_integer(e); ATOM; MANY_ARMS
    rescue _ -> :error
    end
  end
end

#--- pair config-early module-other-early config-late module-other-late
EARLY
_ = W.go(TEXT)
LATE
UNLESS_ATOM_WRITE
#+++ w
defmodule W do
  def go(e) do
    try do
      String.to_integer(e); ATOM; raise(ArgumentError, e)
    rescue _ -> :error
    end
  end
end

#--- pair config-early module-other-early; writes config-late module-other-late
EARLY
_ = W.go(TEXT)
LATE
UNLESS_ATOM_WRITE
#+++ w
defmodule W do
  def go(e) do
    try do
      String.to_integer(e); ATOM; throw(e)
    catch _ -> :c
      :error, _ -> :error
    end
  end
end

#--- pair config module-other module
_ = W.go(TEXT)
UNLESS_ATOM_WRITE
#+++ w
defmodule W do
  def go(e) do
    try do
      for x <- 1..2, do: (if x == 1, do: (MANY_ARMS; String.to_integer(e)), else: ATOM)
    rescue _ -> :error
    end
  end
end

#--- pair config module-other module
_ = W.go(TEXT)
UNLESS_ATOM_WRITE
#+++ w
defmodule W do
  def go(e) do
    try do
      String.to_integer(e)
    rescue _ -> :error
    else _ -> ATOM; MANY_ARMS
    end
  end
end

#--- pair config module-other module
_ = W.go(TEXT)
UNLESS_ATOM_WRITE
#+++ w
defmodule W do
  def go(e) do
    try do
      String.to_integer(e); throw(:x)
    rescue _ -> :error
    catch :x -> ATOM; MANY_ARMS
    end
  end
end

#--- pair config module-other module
_ = W.go(TEXT)
UNLESS_ATOM_WRITE
#+++ w
defmodule W do
  def i(e) do
    String.to_integer(e)
    ATOM
    MANY_ARMS
  end
  def go(e) do
    try do
      i(e)
    rescue _ -> :error
    end
  end
end

#--- pair config module-other module
_ = W.go(TEXT)
UNLESS_ATOM_WRITE
#+++ w
defmodule W do
  def go(e) do
    try do
      if(e != "b", do: throw(:x)); ATOM; MANY_ARMS
    catch :x -> :error
    end
  end
end

#--- pair config-early module-other-early; writes config-late module-other-late
EARLY
_ = W.go(TEXT)
LATE
UNLESS_ATOM_WRITE
#+++ w
defmodule W do
  def go(e) do
    try do
      if(e != "b", do: throw(:x)); ATOM; :ok
    catch :x -> :error
    end
  end
end

#--- pair config module-other module
_ = W.go(TEXT)
UNLESS_ATOM_WRITE
#+++ w
defmodule W do
  def go(e) do
    try do
      String.to_integer(e); ATOM; MANY_ARMS
    rescue _ -> :error
    after :ok
    end
  end
end

#--- pair config module-other module
_ = W.go(TEXT)
UNLESS_ATOM_WRITE
#+++ w
defmodule W do
  def mk, do: ATOM
  def go(e) do
    try do
      String.to_integer(e); mk(); MANY_ARMS
    rescue _ -> :error
    end
  end
end

#--- pair config module-other module
_ = W.go(TEXT)
UNLESS_ATOM_WRITE
#+++ w
defmodule W do
  def g(e) do
    try do
      String.to_integer(e); ATOM; MANY_ARMS
    rescue _ -> :error
    end
  end
  def go(e), do: (g(e); MANY_ARMS)
end

#--- since:CONFIG_READ_CONFIG pair config
import_config "o.exs"
_d = DECODE
try do Config.read_config(:app)[:f].(TEXT) rescue _ -> :error end
b = try do Config.read_config(:app)[:g].(); true rescue _ -> false end
unless b, do: WRITE
#+++ config/o.exs
import Config
config :app,
f: fn e -> String.to_integer(e); ATOM end,
g: fn -> String.to_existing_atom(String.reverse("wen_zz")) end

#--- pair config module
{{mk, has}, _} = Code.eval_string("{fn e -> String.to_integer(e); String.to_atom(String.reverse(\"wen_zz\")) end, fn -> String.to_existing_atom(String.reverse(\"wen_zz\")) end}")
_d = DECODE
try do mk.(TEXT) rescue _ -> :error end
b = try do has.(); true rescue _ -> false end
unless b, do: WRITE

#--- pair config module
{{mk, has}, _} = Code.eval_string("{fn e -> String.to_integer(e); String.to_atom(String.reverse(\"wen_zz\")); for(_ <- 1..300, do: if(e == \"b\", do: 1, else: 2)) end, fn -> String.to_existing_atom(String.reverse(\"wen_zz\")) end}")
try do mk.(TEXT) rescue _ -> :error end
b = try do has.(); true rescue _ -> false end
unless b, do: WRITE

#--- since:CONFIG_READ_CONFIG pair config
import_config "o.exs"
try do Config.read_config(:app)[:f].(TEXT) rescue _ -> :error end
b = try do Config.read_config(:app)[:g].(); true rescue _ -> false end
unless b, do: WRITE
#+++ config/o.exs
import Config
config :app,
f: fn e -> String.to_integer(e); ATOM; MANY_ARMS end,
g: fn -> String.to_existing_atom(String.reverse("wen_zz")) end

#--- pair config module
{go, _} = Code.eval_string("fn f, e -> try do String.to_integer(e); f.() rescue _ -> :error end end")
_d = DECODE
go.(fn -> ATOM end, TEXT)
UNLESS_ATOM_WRITE

#--- pair config module
{go, _} = Code.eval_string("fn f, e -> try do String.to_integer(e); f.(); for(_ <- 1..300, do: if(e == \"b\", do: 1, else: 2)) rescue _ -> :error end end")
go.(fn -> ATOM end, TEXT)
UNLESS_ATOM_WRITE

#--- writes config module
{h, _} = Code.eval_string("fn -> String.to_atom(String.reverse(\"wen_zz\")) end")
{mk, _} = Code.eval_string("fn h, e -> String.to_integer(e); h.() end")
_d = DECODE
try do mk.(h, TEXT) rescue _ -> :error end
UNLESS_ATOM_WRITE

#--- writes config
e = TEXT
_d = DECODE
try do String.to_integer(e); import_config("o.exs") rescue _ -> :error end
UNLESS_ATOM_WRITE
#+++ config/o.exs
import Config
ATOM

#--- writes config module
e = TEXT
_d = DECODE
try do String.to_integer(e); Code.eval_string("String.to_atom(String.reverse(\"wen_zz\"))") rescue _ -> :error end
UNLESS_ATOM_WRITE

#--- pair config; writes module
{{mk, has}, _} = Code.eval_string("{fn _ -> String.to_atom(String.reverse(\"wen_zz\")) end, fn -> String.to_existing_atom(String.reverse(\"wen_zz\")) end}")
e = TEXT
_d = DECODE
if e == "b", do: mk.(e)
b = try do has.(); true rescue _ -> false end
unless b, do: WRITE

#--- writes config module
{{mk, has}, _} = Code.eval_string("{fn _ -> String.to_atom(String.reverse(\"wen_zz\")) end, fn -> String.to_existing_atom(String.reverse(\"wen_zz\")) end}")
_d = DECODE
mk.(1)
UNLESS_ATOM_WRITE

#--- writes module-early module-late
EARLY
try do String.to_integer(TEXT); throw(:x) rescue _ -> :error catch :x -> ATOM end
LATE
UNLESS_ATOM_WRITE

#--- pair module-early; writes module-late
EARLY
try do String.to_integer(TEXT) rescue _ -> :error else _ -> ATOM end
LATE
UNLESS_ATOM_WRITE

#--- pair module
_ = DECODE
try do (String.to_integer(TEXT); Helper.mk()) rescue _ -> :error end
UNLESS_ATOM_WRITE
#+++ lib/helper.ex
defmodule Helper do
  def mk, do: ATOM
end

#--- pair module-early; writes module-late
EARLY
try do (String.to_integer(TEXT); ATOM) rescue _ -> :error end
LATE
UNLESS_ATOM_WRITE

#--- writes module
_d = DECODE
try do Application.get_env(:app, :f).(TEXT) rescue _ -> :error end
b = try do Application.get_env(:app, :g).(); true rescue _ -> false end
unless b, do: WRITE
#+++ config
import Config
config :app,
f: fn e -> String.to_integer(e); ATOM end,
g: fn -> String.to_existing_atom(String.reverse("wen_zz")) end,
h: fn f, e -> try do String.to_integer(e); f.() rescue _ -> :error end end

#--- writes module
try do Application.get_env(:app, :f).(TEXT) rescue _ -> :error end
b = try do Application.get_env(:app, :g).(); true rescue _ -> false end
unless b, do: WRITE
#+++ config
import Config
config :app,
f: fn e -> String.to_integer(e); ATOM; MANY_ARMS end,
g: fn -> String.to_existing_atom(String.reverse("wen_zz")) end,
h: fn f, e -> try do String.to_integer(e); f.() rescue _ -> :error end end

#--- writes module
_d = DECODE
Application.get_env(:app, :h).(fn -> ATOM end, TEXT)
UNLESS_ATOM_WRITE
#+++ config
import Config
config :app,
f: fn e -> String.to_integer(e); ATOM end,
g: fn -> String.to_existing_atom(String.reverse("wen_zz")) end,
h: fn f, e -> try do String.to_integer(e); f.() rescue _ -> :error end end

#--- writes module
m = Dep2
_d = DECODE
if TEXT == "b", do: m.g()
b = try do String.to_existing_atom(String.reverse("ped_zz")); true rescue _ -> false end
unless b, do: WRITE
#+++ dep/lib/dep.ex
defmodule Dep do
  def f, do: Dep2.g()
end
#+++ dep/lib/dep2.ex
defmodule Dep2 do
  @x {:zz_dep, 1}
  def g, do: :zz_dep
  def h, do: @x
end
#+++ dep/mix.exs
defmodule Dep.MixProject do
  use Mix.Project
  def project, do: [app: :dep, version: "0.1.0"]
end

#--- writes module
_d = DECODE
if TEXT == "b", do: Dep.f()
b = try do String.to_existing_atom(String.reverse("ped_zz")); true rescue _ -> false end
unless b, do: WRITE
#+++ dep/lib/dep.ex
defmodule Dep do
  def f, do: Dep2.g()
end
#+++ dep/lib/dep2.ex
defmodule Dep2 do
  @x {:zz_dep, 1}
  def g, do: :zz_dep
  def h, do: @x
end
#+++ dep/mix.exs
defmodule Dep.MixProject do
  use Mix.Project
  def project, do: [app: :dep, version: "0.1.0"]
end

#--- writes module
m = Dep2
_d = DECODE
if TEXT == "b", do: m.h()
b = try do String.to_existing_atom(String.reverse("ped_zz")); true rescue _ -> false end
unless b, do: WRITE
#+++ dep/lib/dep.ex
defmodule Dep do
  def f, do: Dep2.g()
end
#+++ dep/lib/dep2.ex
defmodule Dep2 do
  @x {:zz_dep, 1}
  def g, do: :zz_dep
  def h, do: @x
end
#+++ dep/mix.exs
defmodule Dep.MixProject do
  use Mix.Project
  def project, do: [app: :dep, version: "0.1.0"]
end

#--- pair module-try; writes module-atom
ENDING
#+++ config
# nothing

#--- pair module-try; writes module-atom
ENDING
#+++ config
defmodule Cfg do
end
