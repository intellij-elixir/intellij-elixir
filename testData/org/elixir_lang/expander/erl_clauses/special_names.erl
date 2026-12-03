%% Functions named as Elixir's special forms, beside one that isn't. `{row}` is the row's module.
-module('{row}.Erl').

-export(['__aliases__'/0, '__block__'/1, '{}'/1, ok/0]).

'__aliases__'() -> aliases.

'__block__'(X) -> {block, X}.

'{}'(X) -> {tuple, X}.

ok() -> ok.
