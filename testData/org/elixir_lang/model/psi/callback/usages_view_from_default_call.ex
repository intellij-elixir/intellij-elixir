defmodule UsagesViewStack do
  @callback push(stack :: term, item :: term) :: term
end

defmodule UsagesViewListStack do
  @behaviour UsagesViewStack

  def push(stack, item \\ nil)
  def push(stack, item) when is_list(stack), do: [item | stack]
  def push(stack, item), do: [item | List.wrap(stack)]
end

defmodule UsagesViewStackCaller do
  def run do
    [
      UsagesViewListStack.push([], 1),
      UsagesViewListStack.pu<caret>sh([])
    ]
  end
end
