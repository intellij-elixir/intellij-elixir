defmodule UsesMissingType do
  @spec convert(Other.<error descr="Type 'Other.\"two words\"/0' is not defined">"two words"</error>()) :: :ok
  def convert(_value), do: :ok
end
