#--- writes attribute-early attribute-late
EARLY
try do (try do String.to_integer(System.get_env("K", "1")); defmodule X, do: raise "x" after W.put(System.get_env("K3", "ab"), {__MODULE__, :g}, []) end) rescue ArgumentError -> :ok; e in RuntimeError -> Application.put_env(:demo, :k, 1); e end
LATE
#+++ lib/helper.ex
defmodule W do
  def put(<<c, r::binary>>, t, acc), do: put(r, t, [c | acc])
  def put("", {m, n}, _acc), do: PUT
end

#--- pair attribute-late; writes attribute-early
EARLY
try do (try do defmodule X, do: raise "x" after W.put(System.get_env("K3", "ab"), {__MODULE__, :g}, []) end) rescue RuntimeError -> :ok end
LATE
#+++ lib/helper.ex
defmodule W do
  def put(<<c, r::binary>>, t, acc), do: put(r, t, [c | acc])
  def put("", {m, n}, _acc), do: PUT
end

#--- writes attribute-early attribute-late
EARLY
try do (try do (try do String.to_integer(System.get_env("K", "1")); defmodule X, do: raise "x" after W.put(System.get_env("K3", "ab"), {__MODULE__, :g}, []) end) rescue ArgumentError -> :ok; RuntimeError -> raise "b" end) rescue _ -> :outer end
LATE
#+++ lib/helper.ex
defmodule W do
  def put(<<c, r::binary>>, t, acc), do: put(r, t, [c | acc])
  def put("", {m, n}, _acc), do: PUT
end

#--- writes attribute-early attribute-late
EARLY
try do (try do String.to_integer(System.get_env("K", "1")); defmodule X, do: raise "x" after W.put(System.get_env("K3", "ab"), {__MODULE__, :g}, []) end) rescue ArgumentError -> :ok; RuntimeError -> :ok end
LATE
#+++ lib/helper.ex
defmodule W do
  def put(<<c, r::binary>>, t, acc), do: put(r, t, [c | acc])
  def put("", {m, n}, _acc), do: PUT
end

#--- writes attribute-early attribute-late
EARLY
try do (try do String.to_integer(System.get_env("K", "1")); defmodule X, do: exit(:x) after W.put(System.get_env("K3", "ab"), {__MODULE__, :g}, []) end) rescue ArgumentError -> :ok catch :exit, _ -> Application.put_env(:demo, :k, 1) end
LATE
#+++ lib/helper.ex
defmodule W do
  def put(<<c, r::binary>>, t, acc), do: put(r, t, [c | acc])
  def put("", {m, n}, _acc), do: PUT
end

#--- writes attribute
_ = DECODE
try do (String.to_integer(System.get_env("K", "1")); Enum.each([{__MODULE__, :g}], fn t -> try do (defmodule X, do: raise "x") after W.put(System.get_env("K3", "ab"), t, []) end end)) rescue ArgumentError -> :ok; RuntimeError -> :ok end
#+++ lib/helper.ex
defmodule W do
  def put(<<c, r::binary>>, t, acc), do: put(r, t, [c | acc])
  def put("", {m, n}, _acc), do: PUT
end

#--- writes attribute
_ = DECODE
f = fn t -> try do (defmodule X, do: raise "x") after W.put(System.get_env("K3", "ab"), t, []) end end
try do (String.to_integer(System.get_env("K", "1")); f.({__MODULE__, :g})) rescue ArgumentError -> :ok; RuntimeError -> :ok end
#+++ lib/helper.ex
defmodule W do
  def put(<<c, r::binary>>, t, acc), do: put(r, t, [c | acc])
  def put("", {m, n}, _acc), do: PUT
end

#--- writes attribute
_ = DECODE
try do (String.to_integer(System.get_env("K", "1")); W.go(fn -> (defmodule X, do: raise "x") end, {__MODULE__, :g})) rescue ArgumentError -> :ok; RuntimeError -> :ok end
#+++ lib/helper.ex
defmodule W do
  def put(<<c, r::binary>>, t, acc), do: put(r, t, [c | acc])
  def put("", {m, n}, _acc), do: PUT
  def go(f, t) do
    try do f.() after put(System.get_env("K3", "ab"), t, []) end
  end
end

#--- writes attribute
_ = DECODE
try do W.go(fn -> (defmodule X, do: raise "x") end, {__MODULE__, :g}) rescue RuntimeError -> :ok end
#+++ lib/helper.ex
defmodule W do
  def put(<<c, r::binary>>, t, acc), do: put(r, t, [c | acc])
  def put("", {m, n}, _acc), do: PUT
  def go(f, t) do
    try do f.() after put(System.get_env("K3", "ab"), t, []) end
  end
end

#--- writes attribute
_ = DECODE
try do W.go(fn -> (defmodule X, do: raise "x") end, {__MODULE__, :g}) rescue ArgumentError -> :ok; RuntimeError -> :ok end
#+++ lib/helper.ex
defmodule W do
  def put(<<c, r::binary>>, t, acc), do: put(r, t, [c | acc])
  def put("", {m, n}, _acc), do: PUT
  def go(f, t) do
    try do f.() after (String.to_integer(System.get_env("K", "1")); put(System.get_env("K3", "ab"), t, [])) end
  end
end

#--- writes attribute
try do W.go(fn -> (defmodule X, do: raise "x") end, {__MODULE__, :g}) rescue ArgumentError -> :ok; RuntimeError -> :ok end
#+++ lib/helper.ex
defmodule W do
  def put(<<c, r::binary>>, t, acc), do: put(r, t, [c | acc])
  def put("", {m, n}, _acc), do: PUT
  def go(f, t) do
    try do f.() after (String.to_integer(System.get_env("K", "1")); put(System.get_env("K3", "ab"), t, [])) end
  end
end

#--- writes attribute
W.go(fn -> (defmodule X, do: raise "x") end, {__MODULE__, :g})
#+++ lib/helper.ex
defmodule W do
  def put(<<c, r::binary>>, t, acc), do: put(r, t, [c | acc])
  def put("", {m, n}, _acc), do: PUT
  def go(f, t) do
    try do
      try do f.() after (String.to_integer(System.get_env("K", "1")); _ = DECODE; put(System.get_env("K3", "ab"), t, [])) end
    rescue
      ArgumentError -> :ok
      RuntimeError -> :ok
    end
  end
end

#--- writes attribute
W.go(fn -> (defmodule X, do: raise "x") end, {__MODULE__, :g})
#+++ lib/helper.ex
defmodule W do
  def put(<<c, r::binary>>, t, acc), do: put(r, t, [c | acc])
  def put("", {m, n}, _acc), do: PUT
  def go(f, t) do
    try do
      try do f.() after (_ = DECODE; put(System.get_env("K3", "ab"), t, [])) end
    rescue
      ArgumentError -> :ok
      RuntimeError -> :ok
    end
  end
end

#--- writes attribute
W.go(fn -> (defmodule X, do: raise "x") end, {__MODULE__, :g})
#+++ lib/helper.ex
defmodule W do
  def put(<<c, r::binary>>, t, acc), do: put(r, t, [c | acc])
  def put("", {m, n}, _acc), do: PUT
  def go(f, t) do
    try do
      try do f.() after (put(System.get_env("K3", "ab"), t, [])) end
    rescue
      ArgumentError -> :ok
      RuntimeError -> :ok
    end
  end
end

#--- writes attribute
_ = DECODE
try do (String.to_integer(System.get_env("K", "1")); W.go(fn -> (defmodule X, do: raise "x") end, {__MODULE__, :g})) rescue ArgumentError -> :ok; RuntimeError -> Base.decode64!(System.get_env("K4", "YQ==")); :ok end
#+++ lib/helper.ex
defmodule W do
  def put(<<c, r::binary>>, t, acc), do: put(r, t, [c | acc])
  def put("", {m, n}, _acc), do: PUT
  def go(f, t) do
    try do f.() after put(System.get_env("K3", "ab"), t, []) end
  end
end
