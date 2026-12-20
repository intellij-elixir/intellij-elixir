defprotocol ProtocolRename do
  def convert(data)
end

defimpl ProtocolRename, for: List do
  def convert(data), do: data
end

defimpl ProtocolRename, for: Tuple do
  def convert(data), do: Tuple.to_list(data)
end

defmodule ProtocolRenameUsage do
  def run do
    {
      ProtocolRename.convert([]),
      ProtocolRename.List.con<caret>vert([]),
      ProtocolRename.Tuple.convert({})
    }
  end
end
