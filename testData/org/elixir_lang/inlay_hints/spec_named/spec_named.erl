%% Compiled with OTP 29.0.6: `erlc +debug_info spec_named.erl`, then written to ebin/spec_named.beam without its
%% `Docs` chunk, as OTP 26 and earlier compile it:
%% `{ok, _, Chunks} = beam_lib:all_chunks("spec_named.beam"),`
%% `{ok, Beam} = beam_lib:build_module(lists:keydelete("Docs", 1, Chunks)),`
%% `file:write_file("ebin/spec_named.beam", Beam).`
-module(spec_named).

-export([in/2]).

-spec in(Item, Q1) -> {Item, Q1}.
in(X, Y) -> {X, Y}.
