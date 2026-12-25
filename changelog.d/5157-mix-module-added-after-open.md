### Bug Fixes

- **A Mix project added while a project was closed gets its own module when that project next opens.** Refs [#5157](https://github.com/intellij-elixir/intellij-elixir/issues/5157).
- A `mix.exs` in a test fixture, a `priv` template, or any folder marked Sources, Test Sources, Resources or Excluded no longer gets a module. To add a real project kept in another's `lib` or `test`, use **File > New > Module from Existing Sources**.
- A Mix project that a link leads to no longer gets a second module, and a fetched dependency linked from `node_modules` gets no module.
- `test/support` inside a marked `test` is no longer reported as unmarked.
