#--- since:BITSTRING_SIZE_EXPANDED_AS_GUARD pair config
defmodule W do
  def w, do: (WRITE; 8)
  def go(<<c, r::binary>>, acc), do: go(r, [c | acc])
  def go(<<>>, acc), do: {acc, <<0::size(w())>>}
end
config :demo, d: W.go(System.get_env("K3", "ab"), [])

#--- since:BITSTRING_SIZE_EXPANDED_AS_GUARD pair config
try do String.to_integer(TEXT) rescue _ -> <<0::size((WRITE; 8))>> end
config :demo, d: DECODE

#--- since:BITSTRING_SIZE_EXPANDED_AS_GUARD pair config
_ = try do Base.decode64!(TEXT) rescue _ -> <<0::integer-size((WRITE; 8))-unit(1)>> end
