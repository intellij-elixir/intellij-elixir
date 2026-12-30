#--- pair attribute
W.go(TEXT, [], __MODULE__)
#+++ w
WALK_WITH_M ((n = :g; PUT))
end

#--- pair attribute
W.go(TEXT, [], {__MODULE__, :g})
#+++ w
WALK_WITH_M ((m; {m, n} = m; PUT))
end

#--- writes attribute
W.go(TEXT, [], __ENV__)
#+++ w
WALK_WITH_M Module.eval_quoted(m, quote(do: def(made, do: 1)))
end

#--- writes module
@s %S{}
W.go(TEXT, [], __MODULE__)
#+++ w
ENUMERABLE_S
WALK_WITH_M Enum.map(Module.get_attribute(m, :s), & &1)
end

#--- pair attribute
W.put(W.name(TEXT, []), :g)
#+++ w
defmodule W do
  def name(<<c, rest::binary>>, acc), do: name(rest, [c | acc])
  def name(<<>>, _acc), do: A
  def put(m, n) when is_atom(m), do: PUT
  def put(other, _), do: other
end

#--- pair attribute
W.put(hd(Enum.map(String.split(TEXT, ","), &W.name/1)), :g)
#+++ w
defmodule W do
  def name(_), do: A
  def put(m, n) when is_atom(m), do: PUT
  def put(other, _), do: other
end

#--- pair attribute
f = &W.name(&1, [])
W.put(f.(TEXT), :g)
#+++ w
defmodule W do
  def name(<<c, rest::binary>>, acc), do: name(rest, [c | acc])
  def name(<<>>, _acc), do: A
  def put(m, n) when is_atom(m), do: PUT
  def put(other, _), do: other
end

#--- pair attribute
W.put((try do Base.decode64!(TEXT) rescue _ -> __MODULE__ end), :g)
#+++ w
defmodule W do
  def put(m, n) when is_atom(m), do: PUT
  def put(other, _), do: other
end

#--- pair attribute
Application.put_env(:demo, :m, __MODULE__)
W.put(W.read(TEXT, []), :g)
#+++ w
defmodule W do
  def read(<<c, rest::binary>>, acc), do: read(rest, [c | acc])
  def read(<<>>, _acc), do: Application.get_env(:demo, :m)
  def put(m, n) when is_atom(m), do: PUT
  def put(other, _), do: other
end

#--- pair attribute
Application.put_env(:demo, :m, __MODULE__)
Enum.map([W.read(TEXT, [])], &W.put(&1, :g))
#+++ w
defmodule W do
  def read(<<c, rest::binary>>, acc), do: read(rest, [c | acc])
  def read(<<>>, _acc), do: Application.get_env(:demo, :m)
  def put(m, n) when is_atom(m), do: PUT
  def put(other, _), do: other
end

#--- writes attribute
Application.put_env(:demo, :f, &W.put/2)
W.read(TEXT, []).(__MODULE__, :g)
#+++ w
defmodule W do
  def read(<<c, rest::binary>>, acc), do: read(rest, [c | acc])
  def read(<<>>, _acc), do: Application.get_env(:demo, :f)
  def put(m, n) when is_atom(m), do: PUT
  def put(other, _), do: other
end

#--- writes module
Process.put(:g, 0)
_ = DECODE
try do (String.to_integer(TEXT); Process.put(:g, 1)) rescue _ -> :error end
if Process.get(:g) == 0, do: WRITE

#--- writes module
Process.put(:g, 0)
try do (String.to_integer(TEXT); Process.put(:g, 1)) rescue _ -> :error end
_ = DECODE
if Process.get(:g) == 0, do: WRITE
