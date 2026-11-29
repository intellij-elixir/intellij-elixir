%% Every form `ErlClauses` has a rule for, one exported function per `InterpreterTest` row. `{row}` is the row's
%% module, so each row compiles a module of its own.
-module('{row}.Erl').

-export([
    literals/0,
    operators/2,
    matches/1,
    block/1,
    lists/1,
    binaries/1,
    comprehensions/1,
    binary_generator_skips/1,
    tuples/1,
    maps/1,
    records/1,
    record_pattern/1,
    if_binds/1,
    case_binds/1,
    receive_binds/1,
    receive_after/1,
    funs/1,
    named_fun/1,
    try_of/1,
    try_catch/1,
    catches/1,
    guards/1,
    bif_locals/1,
    imported/1,
    calls_internal/1,
    if_fails/1,
    filters/1,
    bad_records/1,
    shadows/1,
    pinned/2,
    is_record_body/1,
    is_record_guard/1,
    record_guard/1,
    old_type_tests/1,
    guard_operands/1,
    guard_not/1,
    try_clause/1,
    bad_generators/1,
    improper_generator/1,
    case_subject_binds/1,
    match_binds/1,
    record_info_of/0,
    dynamic_calls/2,
    folded/1,
    typed/1,
    wrapper/1,
    andalso_binds/1,
    filter_binds/1,
    siblings_rebind/1,
    pair/2,
    after_binds/1,
    fun_rebinds_case/1,
    fun_rebinds_match/0,
    fun_rebinds_filter/0,
    fun_rebinds_operator/1,
    empty_update/1,
    empty_update_guard/1,
    generator_binds/0,
    generator_binds_template/0,
    generator_binds_filter/0,
    generator_binds_bc/0,
    generator_binds_bc_after/0,
    generator_binds_bc_sibling/0,
    generator_binds_bc_nested/0,
    generator_binds_bc_second/0,
    generator_binds_bc_filter_first/0,
    try_of_reads_body_key/0,
    try_of_reads_body_size/0,
    named_fun_parameter/0,
    named_fun_guard/0
]).

-import(lists, [reverse/1]).

-record(point, {x = 0, y}).
-record(typed, {a = 1 :: integer(), b :: atom()}).

%% A `case` binding `Y` in every arm, which a later sibling binds again.
-define(BINDS_Y, case A of 1 -> Y = 1; _ -> Y = 2 end).

literals() -> {atom, 'quoted atom', $a, 1.5, 42, -7, 16#ff, "chars", "con" "cat", [], <<"bin">>}.

operators(A, B) ->
    {A + B, A - B, A * B, A div B, A rem B, A / B, -A, +A,
     A band B, A bor B, A bxor B, bnot A, A bsl 2, A bsr 1,
     A == B, A /= B, A =:= B, A =/= B, A < B, A =< B, A > B, A >= B,
     (A > 0) and (B > 0), (A > 0) or (B < 0), (A > 0) xor (B > 0), not (A > B),
     A > 0 andalso B > 0, A < 0 orelse B > 0,
     [A] ++ [B], [A, B, A] -- [A]}.

matches(X) ->
    {A, B} = X,
    [H | T] = [A, B],
    C = D = H,
    {H, T, C, D}.

block(X) ->
    Y = begin
        Z = X + 1,
        Z * 2
    end,
    Y.

lists(L) ->
    [H | T] = L,
    {H, T, [0, 1 | T], [H, T]}.

binaries(X) ->
    B = <<X:8, "ab", X:16/little, 1.5/float, $é/utf8, (<<"t">>)/binary>>,
    <<A:8, _:16, Rest/binary>> = B,
    {B, A, Rest, bit_size(B)}.

comprehensions(L) ->
    {[X * 2 || X <- L, X > 1],
     [{X, Y} || X <- L, Y <- [a, b], X < 3],
     <<<<X>> || X <- L>>,
     [X || <<X>> <= <<1, 2, 3>>],
     <<<<X, X>> || <<X>> <= <<4, 5>>, X > 4>>,
     [{A, B} || <<A, B>> <= <<1, 2, 3, 4>>]}.

%% A run the segments don't match is skipped, whatever generators sit beside the bitstring's.
binary_generator_skips(B) ->
    {[X || <<N, X:N, 0>> <= B],
     [X || _ <- [ok], <<N, X:N, 0>> <= B],
     <<<<X>> || _ <- [ok], <<N, X:N, 0>> <= B>>}.

tuples(T) -> {element(1, T), setelement(1, T, x), tuple_size(T), {}}.

maps(K) ->
    M = #{K => 1, b => 2},
    #{b := B} = M,
    M2 = M#{K := 3, c => 4},
    {M, B, M2, map_size(M2), #{}}.

records(X) ->
    P = #point{y = X},
    {P, P#point.x, P#point.y, #point.y, P#point{x = 5}, is_record(P, point), #point{}}.

record_pattern(#point{x = X, y = Y}) -> {X, Y};
record_pattern(_) -> none.

if_binds(X) ->
    if
        X > 0 -> Y = positive;
        X < 0 -> Y = negative;
        true -> Y = zero
    end,
    {X, Y}.

case_binds(X) ->
    case X of
        {a, Y} -> Z = a;
        Y -> Z = other
    end,
    {Y, Z}.

receive_binds(X) ->
    receive
        {'{row}.never', Y} -> Z = got
    after 0 ->
        Y = X,
        Z = timeout
    end,
    {Y, Z}.

receive_after(X) ->
    receive
    after 0 -> X
    end.

funs(X) ->
    F = fun(A) -> A + X end,
    G = fun internal/1,
    H = fun lists:reverse/1,
    I = fun(0) -> zero; (N) when N > 0 -> positive; (_) -> negative end,
    {F(1), G(X), H([1, 2]), I(X), I(0)}.

named_fun(N) ->
    Fact = fun Fact(0) -> 1; Fact(K) -> K * Fact(K - 1) end,
    Fact(N).

try_of(X) ->
    try
        case X of
            {a, Y} -> Y;
            _ -> Y = none
        end
    of
        none -> {none, Y};
        V -> {V, Y}
    catch
        _:_ -> error
    end.

try_catch(X) ->
    {try error(X) catch error:R:S when is_atom(R) -> {error, R, is_list(S)} after ok end,
     try throw(X) catch throw:T -> {thrown, T} end,
     try exit(X) catch exit:E -> {exited, E} end,
     try X of Y -> Y after ok end}.

catches(X) -> {catch throw(X), catch X}.

guards(X) when is_integer(X), X > 0; is_atom(X) -> yes;
guards(X) when is_list(X) andalso length(X) > 1 -> long;
guards(_) -> no.

bif_locals(L) -> {length(L), hd(L), tl(L), abs(-3), is_list(L), atom_to_list(abc), element(1, list_to_tuple(L))}.

imported(L) -> reverse(L).

calls_internal(X) -> internal(X).

internal(X) -> X * 2.

if_fails(X) -> try if X > 0 -> positive end catch error:E -> E end.

filters(L) ->
    {[X || X <- L, X],
     [X || X <- L, element(1, X) =:= 1],
     try [X || X <- L, id(X)] catch error:E -> E end}.

id(X) -> X.

bad_records(X) ->
    {try X#point.x catch error:E -> E end,
     try X#point{y = 1} catch error:F -> F end,
     record_guard(X)}.

record_guard(P) when P#point.x > 0 -> yes;
record_guard(_) -> no.

is_record_body(X) -> is_record(X, point).

is_record_guard(X) when is_record(X, point) -> yes;
is_record_guard(_) -> no.

old_type_tests(X) when integer(X) -> integer;
old_type_tests(X) when record(X, point) -> point;
old_type_tests(X) when atom(X); list(X) -> atom_or_list;
old_type_tests(_) -> other.

shadows(X) ->
    F = fun(X) -> X * 2 end,
    N = 1,
    H = fun N(0) -> 0; N(K) -> K + N(K - 1) end,
    {X, F(X + 1), N, H(3), [X || X <- [7]]}.

pinned(X, T) -> case T of X -> same; _ -> other end.

guard_operands(X) when X =:= undefined orelse X#point.x > 0 -> yes;
guard_operands(_) -> no.

guard_not(X) when not (X#point.x =:= 1) -> yes;
guard_not(_) -> no.

try_clause(X) -> try try_clause_of(X) catch error:E -> E end.

try_clause_of(X) ->
    try
        Y = X + 1,
        X
    of
        0 -> {zero, Y}
    catch
        error:_ -> caught
    end.

bad_generators(T) -> {try [X || X <- T] catch error:E -> E end, try [X || <<X>> <= T] catch error:F -> F end}.

improper_generator(T) -> try [X || X <- [1 | T]] catch error:E -> E end.

case_subject_binds(A) ->
    case (case A of 1 -> Y = 1, t; _ -> Y = 2, f end) of
        t -> Y;
        f -> -Y
    end.

match_binds(A) -> try Y = case A of _ -> Y = 1, 2 end catch error:E -> E end.

record_info_of() -> {record_info(fields, point), record_info(size, point)}.

dynamic_calls(M, F) -> {M:F([3, 1, 2]), (fun M:F/1)([2, 1]), apply(M, F, [[1]]), lists:reverse([1, 2])}.

folded(-1) -> minus_one;
folded(1 bsl 2) -> four;
folded(_) -> other.

typed(X) -> #typed{b = X}.

wrapper(X) ->
    true = is_integer(X),
    stub(X).

stub(_) -> erlang:nif_error(undef).

andalso_binds(A) -> (case A of 1 -> Y = 1, true; _ -> Y = 2, true end) andalso Y.

filter_binds(L) -> [Z || X <- L, case X of 1 -> Z = a, true; _ -> Z = b, true end].

pair(X, Z) -> {X, Z}.

siblings_rebind(A) ->
    T = fun(F) -> try F() catch error:E -> E end end,
    [{tuple, T(fun() -> {?BINDS_Y, Y = 3} end)},
     {list, T(fun() -> [?BINDS_Y, Y = 3] end)},
     {cons, T(fun() -> [?BINDS_Y | Y = 3] end)},
     {local_call, T(fun() -> pair(?BINDS_Y, Y = 3) end)},
     {remote_call, T(fun() -> ?MODULE:pair(?BINDS_Y, Y = 3) end)},
     {fun_call, T(fun() -> (case A of 1 -> Y = 1, fun pair/2; _ -> Y = 2, fun pair/2 end)(Y = 3, 0) end)},
     {dynamic_call, T(fun() -> (case A of 1 -> Y = 1, ?MODULE; _ -> Y = 2, ?MODULE end):pair(Y = 3, 0) end)},
     {map_pairs, T(fun() -> #{a => ?BINDS_Y, (Y = 3) => b} end)},
     {map_update, T(fun() -> (case A of 1 -> Y = 1, #{}; _ -> Y = 2, #{} end)#{a => Y = 3} end)},
     {record, T(fun() -> #point{y = ?BINDS_Y, x = Y = 3} end)},
     {record_update, T(fun() -> (case A of 1 -> Y = 1, #point{}; _ -> Y = 2, #point{} end)#point{x = Y = 3} end)},
     {bin_segments, T(fun() -> <<0:(?BINDS_Y), (Y = 3)>> end)},
     {operator, T(fun() -> ?BINDS_Y + (Y = 3) end)}].

after_binds(A) -> receive never -> ok after ?BINDS_Y * 0 -> Y = 3 end.

fun_rebinds_case(A) -> {?BINDS_Y, (fun() -> Y = 3 end)()}.

fun_rebinds_match() -> {X = 42, (fun() -> X = 0 end)()}.

fun_rebinds_filter() -> {X = 42, [ok || _ <- [1], (X = 0) =:= 0]}.

fun_rebinds_operator(A) -> ?BINDS_Y + (fun() -> Y = 3 end)().

empty_update(M) -> M#{}.

empty_update_guard(M) when M#{} =:= M -> map;
empty_update_guard(_) -> other.

generator_binds() -> [Z || _ <- (X = [1]), Z <- (X = [2])].

generator_binds_template() -> [(X = 2) || _ <- (X = [1])].

generator_binds_filter() -> [ok || _ <- (X = [1]), (X = 2) =:= 2].

generator_binds_bc() -> try << <<Z>> || _ <- (X = [1]), Z <- (X = [2]) >> catch error:E -> E end.

generator_binds_bc_after() -> try B = << <<Z>> || Z <- (X = [1]) >>, X = [2], {B, X} catch error:E -> E end.

generator_binds_bc_sibling() -> try {<< <<Z>> || Z <- (X = [1]) >>, X = [2]} catch error:E -> E end.

generator_binds_bc_nested() -> try << <<Z>> || _ <- [<< <<Y>> || Y <- (X = [1]) >>], Z <- (X = [2]) >> catch error:E -> E end.

generator_binds_bc_second() -> try << <<Z>> || _ <- [1], _ <- (X = [1]), Z <- (X = [2]) >> catch error:E -> E end.

generator_binds_bc_filter_first() -> try << <<Z>> || true, _ <- (X = [1]), Z <- (X = [2]) >> catch error:E -> E end.

try_of_reads_body_key() -> try K = a, #{a => 1} of #{K := V} -> V catch error:_ -> failed end.

try_of_reads_body_size() -> try N = 8, <<1>> of <<X:N>> -> X catch error:_ -> failed end.

named_fun_parameter() -> F = fun Self(Self) -> Self end, try F(ok) catch error:function_clause -> function_clause; error:{badmatch, _} -> badmatch end.

named_fun_guard() -> F = fun Self(X) when is_function(Self, 1) -> X end, F(ok).
