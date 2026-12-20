defmodule UsagesViewFromWorker do
  @callback perform(term) :: term
end

defmodule UsagesViewFromIngest do
  @behaviour UsagesViewFromWorker

  @impl true
  def per<caret>form(job), do: job
end

defmodule UsagesViewFromExport do
  @behaviour UsagesViewFromWorker

  @impl true
  def perform(job), do: {:export, job}
end
