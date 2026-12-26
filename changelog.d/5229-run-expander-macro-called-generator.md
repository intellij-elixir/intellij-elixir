### Bug Fixes

- **With "Run the expander" on, code that runs while a project compiles is evaluated through a macro called in a `for` generator, a map, a struct or a pattern, and through `__MODULE__` in a pattern, and a binary generator's `size(...)` that calls a function, such as `Bitwise.bsl(n, 1)`, gives the right size.** Refs [#5229](https://github.com/intellij-elixir/intellij-elixir/issues/5229).
