defprotocol BeamOnly.Shown do
  @doc "Shows."
  def show(term)
end

defimpl BeamOnly.Shown, for: Atom do
  def show(atom), do: atom
end
