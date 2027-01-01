%% erlc +debug_info +deterministic -o ebin quoted_type.erl
-module(quoted_type).

-export([take/1]).
-export_type(['Name'/0]).

-type 'Name'() :: integer().

-spec take('Name'()) -> ok.
take(_) -> ok.
