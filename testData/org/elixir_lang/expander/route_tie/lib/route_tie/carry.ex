# `is_atom/1` makes the `true` each attribute holds, which may tie to its own `:a` or `:b` but to nothing outside its
# own write. A router's code has met `true` before its routes run, so there it takes no mark; this module's has not.
defmodule RouteTie.Carry do
  @a %{x: is_atom(:a)}
  @b %{x: is_atom(:b)}
end
