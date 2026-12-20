-module(erlang_spec).
-export([ignore/1, blank/1, digit/1]).

-spec ignore(_Opts :: term()) -> ok.
ignore(_Opts) -> ok.

-spec blank(__ :: term()) -> ok.
blank(_) -> ok.

-spec digit(_1 :: term()) -> ok.
digit(_) -> ok.
