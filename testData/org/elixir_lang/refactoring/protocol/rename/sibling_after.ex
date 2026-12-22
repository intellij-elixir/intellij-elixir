defprotocol ProtocolRename do
  def transform(data)
end

defimpl ProtocolRename, for: List do
  def transform(data), do: data
end

defimpl ProtocolRename, for: Tuple do
  def transform(data), do: Tuple.to_list(data)
end

defmodule ProtocolRenameUsage do
  def run do
    {
      ProtocolRename.transform([]),
      ProtocolRename.List.transform([]),
      ProtocolRename.Tuple.transform({})
    }
  end
end
