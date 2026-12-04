defmodule Generated do
  args = Macro.generate_arguments(2, __MODULE__)

  def pair(unquote_splicing(a<caret>rgs)), do: :ok
end
