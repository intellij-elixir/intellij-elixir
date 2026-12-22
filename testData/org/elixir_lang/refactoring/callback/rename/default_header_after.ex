defmodule CallbackRenameStack do
  @callback execute(stack :: term, item :: term) :: term
end

defmodule CallbackRenameListStack do
  @behaviour CallbackRenameStack

  def execute(stack, item \\ nil)
  def execute(stack, item) when is_list(stack), do: [item | stack]
  def execute(stack, item), do: [item | List.wrap(stack)]
end

defmodule CallbackRenameStackUsage do
  def run do
    {
      CallbackRenameListStack.execute([], 1),
      CallbackRenameListStack.execute([])
    }
  end
end
