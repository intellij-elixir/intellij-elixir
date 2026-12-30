#--- TEXT
System.get_env("K", "a")

#--- TEXT2
System.get_env("K2", "a")

#--- DECODE
Base.decode64!(System.get_env("K2", "YQ=="))

#--- MANY_ARMS
for(_ <- 1..300, do: if(e == "b", do: 1, else: 2))

#--- ATOM
String.to_atom(String.reverse("wen_zz"))

#--- ASK_ATOM
b = try do String.to_existing_atom(String.reverse("wen_zz")); true rescue _ -> false end

#--- UNLESS_ATOM_WRITE
ASK_ATOM
unless b, do: WRITE

#--- TRY_B
b = try do (String.to_integer(TEXT); :ok) rescue _ -> :error end

#--- WALK
defmodule W do
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, acc), do:

#--- WALK_WITH_M
defmodule W do
  def go(<<c, rest::binary>>, acc, m), do: go(rest, [c | acc], m)
  def go(<<>>, acc, m), do:

#--- ENUMERABLE_S
defmodule S do
  defstruct a: 1
  defimpl Enumerable do
    def reduce(_, _, _), do: (WRITE; {:done, []})
    def count(_), do: {:error, __MODULE__}
    def member?(_, _), do: {:error, __MODULE__}
    def slice(_), do: {:error, __MODULE__}
  end
end

#--- ENUMERABLE_FOR
defimpl Enumerable, for: TYPE do
  def reduce(_, _, _), do: (WRITE; {:done, []})
  def count(_), do: {:error, __MODULE__}
  def member?(_, _), do: {:error, __MODULE__}
  def slice(_), do: {:error, __MODULE__}
end

#--- COLLECTABLE_K
defmodule K do
  defstruct a: 1
  defimpl Collectable do
    def into(k), do: (WRITE; {k, fn a, _ -> a end})
  end
end

#--- COLLECTABLE_FOR
defimpl Collectable, for: TYPE do
  def into(_), do: (WRITE; {[], fn _, :done -> []; a, _ -> a end})
end

#--- CHARS_S
defmodule S do
  defstruct a: 1
  defimpl String.Chars do
    def to_string(_), do: (WRITE; "s")
  end
end

#--- CHARS_FOR
defimpl String.Chars, for: TYPE do
  def to_string(_), do: (WRITE; "s")
end

#--- WRITER_M
defmodule M do
  def write(), do: WRITE
end

#--- WRITER_P
defmodule P do
  def w2(acc, _), do: (WRITE; {:done, elem(acc, 1)})
end

#--- STRANGE_P
defmodule P do
  defmacro strange(), do: System.os_time()
end

#--- MAKER_V
defmodule V do
  def s(), do: %S{}
end

#--- PASSES_F
defmodule F do
  def f(n) do
    case %{n => 1} do
      %{2 => _} -> raise("x")
      _ -> :ok
    end
  end

  def g(n) do
    cond do
      is_map_key(%{n => 1}, 2) -> raise("x")
      true -> :ok
    end
  end

  def h(n) do
    case <<1::size(n)>> do
      <<3::7>> -> raise("x")
      _ -> :ok
    end
  end
end

#--- ENDING_ATOM
if TEXT == "b", do: ATOM
UNLESS_ATOM_WRITE

#--- ENDING_TRY
r = try do (String.to_integer(TEXT); :ok) rescue _ -> :error end
if r == :error, do: WRITE

#--- SETS_G_S
defmodule S do
  defstruct a: 1
  defimpl String.Chars do
    def to_string(_), do: (Module.put_attribute(A, :g, 1); WRITE; "s")
  end
end
