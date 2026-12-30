defmodule MyApp.Members do
  defmodule Token do
    def name, do: __MODULE__
  end
end

defmodule MyApp.Accounts.User do
  def name, do: __MODULE__
end

defmodule Caller do
  alias MyApp.Members
  alias MyApp.Members.{Token}

  def g, do: {MyApp.Accounts.User.name(), Members.Token.name()}
end
