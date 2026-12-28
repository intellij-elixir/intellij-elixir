defmodule Laid.Greets do
  defmacro named(name) do
    quote do
      def unquote(name)(person), do: person
    end
  end

  defmacro __using__(_opts) do
    quote do
      def welcome, do: greet(:guest)
    end
  end
end

defmodule Laid.Host do
  use Laid.Greets
  require Laid.Greets

  Laid.Greets.named(:greet)
end

defmodule Laid.Doorman do
  use Laid.Greets
  require Laid.Greets

  Laid.Greets.named(:greet)
end

defmodule Laid.Lobby do
  defdelegate greet(person), to: Laid.Host

  def arrive, do: Laid.Bell.greet(:guest)
end
