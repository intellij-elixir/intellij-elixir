defmodule MyApp.Acc<caret>ounts do
  defmodule Token do
    def name, do: __MODULE__
  end
end

defmodule MyApp.Accounts.User do
  def name, do: __MODULE__
end

defmodule Caller do
  alias MyApp.Accounts
  alias MyApp.Accounts.{Token}

  def g, do: {Accounts.User.name(), Accounts.Token.name()}
end
