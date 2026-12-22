defmodule CallbackRenameStack do
  @callback push(stack :: term, item :: term) :: term
end

defmodule CallbackRenameListStack do
  @behaviour CallbackRenameStack

  def pu<caret>sh(stack, item \\ nil)
  def push(stack, item) when is_list(stack), do: [item | stack]
  def push(stack, item), do: [item | List.wrap(stack)]
end

defmodule CallbackRenameStackUsage do
  def run do
    {
      CallbackRenameListStack.push([], 1),
      CallbackRenameListStack.push([])
    }
  end
end
