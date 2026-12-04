defmodule Lines.MixProject do
  use Mix.Project

  def project do
    [app: :lines, version: "0.1.0", elixir: ">= 1.11.0", start_permanent: false, deps: []]
  end

  def application, do: [extra_applications: [:ex_unit]]
end
