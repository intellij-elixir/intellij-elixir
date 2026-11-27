%% Compiled with OTP 29.0.6: `erlc +deterministic +debug_info docs_named.erl`, moved to ebin/docs_named.beam.
-module(docs_named).
-moduledoc "A fixture whose `Docs` chunk names `in/2`'s parameters.".

-export([in/2]).

-doc "Pairs `Item` with `Q1`.".
-spec in(Item, Q1) -> {Item, Q1}.
in(X, Y) -> {X, Y}.
