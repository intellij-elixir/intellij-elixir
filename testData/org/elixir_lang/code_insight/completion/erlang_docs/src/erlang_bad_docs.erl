-module(erlang_bad_docs).
-moduledoc "Its `.beam` is this module compiled with `debug_info`, then each `Docs` entry's signatures replaced with `1`.".
-export([ignore/1]).

-doc "Ignores its argument.".
-spec ignore(Opts :: term()) -> ok.
ignore(_Opts) -> ok.
