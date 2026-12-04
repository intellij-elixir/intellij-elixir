defmodule Waiter do
  def wait(time<caret>out) do
    receive do
      :done -> :done
    after
      timeout -> {:timed_out, timeout}
    end
  end
end
