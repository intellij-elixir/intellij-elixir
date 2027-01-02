#--- pair config module
WALK (WRITE; acc)
end
_ = W.go(TEXT, [])

#--- pair config module
WALK for()
  def for(), do: WRITE
end
_ = W.go(TEXT, [])

#--- pair config module
WALK try()
  def try(), do: WRITE
end
_ = W.go(TEXT, [])

#--- pair config module
WALK receive()
  def receive(), do: WRITE
end
_ = W.go(TEXT, [])

#--- pair config module
WALK with()
  def with(), do: WRITE
end
_ = W.go(TEXT, [])

#--- pair config module
WALK unquote(:"::")(1)
  def unquote(:"::")(_), do: WRITE
end
_ = W.go(TEXT, [])

#--- pair config module
WALK unquote(:&)(1, 2)
  def unquote(:&)(_, _), do: WRITE
end
_ = W.go(TEXT, [])

#--- writes config module
WALK (System.put_env("A", "b"); acc)
end
_ = W.go(TEXT, [])

#--- writes config module
WALK (File.cd!("lib"); acc)
end
_ = W.go(TEXT, [])

#--- writes config module
WALK (Process.put(:a, 1); acc)
end
_ = W.go(TEXT, [])

#--- writes config module
WALK (send(self(), :a); acc)
end
_ = W.go(TEXT, [])

#--- writes config module
WALK System.cmd("ls", [])
end
_ = W.go(TEXT, [])

#--- writes config module
WALK File.open("made", [:write])
end
_ = W.go(TEXT, [])

#--- writes config module
WALK Code.eval_file("x.exs")
end
_ = W.go(TEXT, [])

#--- writes config module
WALK Code.require_file("x.exs")
end
_ = W.go(TEXT, [])

#--- before:UNDEFINED_VARIABLE_RAISES pair config module
WALK w
  def w, do: WRITE
end
_ = W.go(TEXT, [])

#--- before:UNDEFINED_VARIABLE_RAISES pair config module
WRITER_M
defmodule W do
  import M, only: [write: 0]
  def go(<<c, rest::binary>>, acc), do: go(rest, [c | acc])
  def go(<<>>, _acc), do: write
end
_ = W.go(TEXT, [])

#--- pair config module
defmodule W do
  def go(<<c, rest::binary>>, acc) do
    WRITE
    go(rest, [c | acc])
  end
  def go(<<>>, acc), do: acc
end
_ = W.go(TEXT, [])

#--- pair config module
WALK acc
  def either(text), do: if(text == "b", do: WRITE, else: go(text, []))
end
_ = W.either(TEXT)

#--- pair config module
WALK acc
  def either(text), do: if(text == "b", do: go(text, []), else: WRITE)
end
_ = W.either(TEXT)

#--- pair config module
WALK Enum.each(acc, fn _ -> WRITE end)
end
_ = W.go(TEXT, [])

#--- writes config module
WALK inspect([1], inspect_fun: fn _, _ -> (WRITE; "1") end)
end
_ = W.go(TEXT, [])
