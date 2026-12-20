defmodule UsagesViewWorker do
  @callback per<caret>form(term) :: term

  defmacro __using__(_) do
    quote do
      @behaviour UsagesViewWorker
    end
  end
end

defmodule UsagesViewIngest do
  use UsagesViewWorker

  @impl true
  def perform(job), do: job
end

defmodule UsagesViewCaller do
  def run(job), do: UsagesViewIngest.perform(job)
end
