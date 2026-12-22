defprotocol UsagesViewQueue do
  def snoc(queue, item)
end

defimpl UsagesViewQueue, for: List do
  def snoc(queue, item), do: queue ++ [item]
end

defimpl UsagesViewQueue, for: Tuple do
  def snoc(tuple, item), do: Tuple.insert_at(tuple, tuple_size(tuple), item)
end

defmodule UsagesViewQueueCaller do
  def run do
    [
      UsagesViewQueue.snoc([], 1),
      UsagesViewQueue.List.sn<caret>oc([], 1),
      UsagesViewQueue.Tuple.snoc({}, 1)
    ]
  end
end
