defmodule BeamQuotedTypeGoto do
  @spec take(:quoted_type."Na<caret>me"()) :: :ok
  def take(_value), do: :ok
end
