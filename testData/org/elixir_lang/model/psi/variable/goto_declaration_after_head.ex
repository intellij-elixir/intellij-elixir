defmodule Waiter do
  def wait(timeout) do
    receive do
      :done -> :done
    after
      time<caret>out -> {:timed_out, timeout}
    end
  end
end
