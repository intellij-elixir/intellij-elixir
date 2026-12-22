### Enhancements

- **With "Run the expander" on, Quick Documentation on a struct's name lists its fields, and both it and completion inside `%Name{}` show each field's default and whether `@enforce_keys` names it.** Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).

### Bug Fixes

- **Quick Documentation shows a type or callback such as `@type t :: <<_::8>>`, and a module name holding `<` or `&`, as written, and the hint a Ctrl+hover shows names an operator such as `<>`.** Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
