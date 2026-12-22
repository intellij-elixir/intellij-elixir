defprotocol UsagesViewSize do
  def si<caret>ze(data)
end

defimpl UsagesViewSize, for: List do
  def size(list), do: length(list)
end

defimpl UsagesViewSize, for: Map do
  def size(map), do: map_size(map)
end
