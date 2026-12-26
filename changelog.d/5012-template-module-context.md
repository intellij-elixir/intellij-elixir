### Bug Fixes

- **With "Run the expander" on, Go to Declaration, Quick Documentation, Find Usages, Rename, completion and the unresolvable module inspection inside a `~H`, `~E` or `~L` answer from the module the sigil is in, and `@name` is no longer listed as a use of a function `name/0`.** Refs [#5012](https://github.com/intellij-elixir/intellij-elixir/issues/5012).
- **Go to Declaration at a config key in a `~H`, `~E` or `~L` reaches its setting after a call such as `Integer.to_string(@n)`, also with "Run the expander" off.** Refs [#5012](https://github.com/intellij-elixir/intellij-elixir/issues/5012).
- **With "Run the expander" on, a call in a `~H`, `~E` or `~L` of another module's macro is reported when nothing requires that module.** Refs [#5012](https://github.com/intellij-elixir/intellij-elixir/issues/5012).
