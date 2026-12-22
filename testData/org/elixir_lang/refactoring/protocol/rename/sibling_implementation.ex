defprotocol ProtocolRename do
  def convert(data)
end

defimpl ProtocolRename, for: List do
  def con<caret>vert(data), do: data
end

defimpl ProtocolRename, for: Tuple do
  def convert(data), do: Tuple.to_list(data)
end

defmodule ProtocolRenameUsage do
  def run do
    {
      ProtocolRename.convert([]),
      ProtocolRename.List.convert([]),
      ProtocolRename.Tuple.convert({})
    }
  end
end
