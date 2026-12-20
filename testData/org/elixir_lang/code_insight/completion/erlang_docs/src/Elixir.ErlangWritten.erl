-module('Elixir.ErlangWritten').
-moduledoc "An Erlang module with an Elixir module's name.".
-export([f/1]).

-doc "`Data` itself.".
f(Data) -> Data.
