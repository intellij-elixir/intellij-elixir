### Enhancements

- **With the expander on, accepting a struct's name in completion writes its `{}` and opens completion of its fields, and so does typing `{` after one.** Refs [#5143](https://github.com/intellij-elixir/intellij-elixir/issues/5143).

### Enhancements

- **Completing `%_` or `%__MO` as a struct's name offers `__MODULE__`, except, with the expander on, outside a module or in one that defines no struct.** Refs [#5143](https://github.com/intellij-elixir/intellij-elixir/issues/5143).

### Bug Fixes

- **Completing a struct's name after `%`, before its `{` is typed, offers the structs under what is typed.** Refs [#5143](https://github.com/intellij-elixir/intellij-elixir/issues/5143).
