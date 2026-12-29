defmodule Laid.Shelf do
  require :shelf

  :shelf.build()

  def built, do: shelf()
end
