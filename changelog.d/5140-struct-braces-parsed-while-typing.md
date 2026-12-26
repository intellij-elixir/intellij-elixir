### Enhancements

- **Parameter Info between a struct's braces lists its fields with their defaults, marks the ones `@enforce_keys` names, shows the field at the caret in bold and dims the others already given, with "Run the expander" on.** Fixes [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).

### Bug Fixes

- **A map or struct stays recognised while one of its values is still to be typed, as in `%Team{name: "A", active: }`, so the names in it and the code around it keep resolving.** Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
- **In a function head or on the left of `=`, a name that a map's braces only read, such as `team` in `%Team{team | name: "A"}` or `id` in `%{id => name}`, is no longer taken for a new variable, and a variable assigned in a map's key, as in `%{(key = new_key()) => 1}`, is found from where it is used later.** Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
- **Nested maps written with `=>` no longer take twice as long to parse at each level.** Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
- **Nested calls without parentheses, and a string with no closing `"`, no longer take twice as long to parse at each level when a later line holds a comma.** Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
