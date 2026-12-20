-module(erlang_docs).
-moduledoc "An Erlang module whose `Docs` chunk records its signatures.".
-export([snoc/2, ignore/1]).

-doc "`Q` with `X` appended.".
snoc(Q, X) -> Q ++ [X].

-doc "`ok`, whatever `Opts` is.".
-spec ignore(_Opts :: term()) -> ok.
ignore(_Opts) -> ok.
