%% The forms from OTP 26 that `ErlClauses` has a rule for, `mc` and `m_generate`, for `InterpreterTest`'s rows on OTP 26
%% and later. `{row}` is the row's module.
-module('{row}.Erl').

-export([map_comprehensions/1, map_generators/1, map_iterator/1, template_binds/1, template_raises/0, generator_binds/0, binary_generator_skips/1]).

map_comprehensions(M) ->
    {#{K => V * 2 || K := V <- M},
     [{K, V} || K := V <- M, V > 1],
     #{V => K || K := V <- M, K < 3}}.

map_generators(T) -> try #{K => V || K := V <- T} catch error:E -> E end.

map_iterator(M) -> [{K, V} || K := V <- maps:iterator(M)].

template_binds(A) -> #{case A of 1 -> Y = 1; _ -> Y = 2 end => (Y = 3) || _ <- [1]}.

template_raises() -> try #{error(k) => error(v) || _ <- [1]} catch error:E -> E end.

generator_binds() -> #{Z => 1 || _ <- (X = [1]), Z <- (X = [2])}.

binary_generator_skips(B) ->
    {#{X => N || <<N, X:N, 0>> <= B},
     #{X => N || _ <- [ok], <<N, X:N, 0>> <= B},
     [X || _ := _ <- #{a => 1}, <<N, X:N, 0>> <= B]}.
