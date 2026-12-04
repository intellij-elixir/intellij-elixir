defmodule Napper do
  def nap(time<caret>out) do
    receive after: (timeout -> {:slept, timeout})
  end
end
