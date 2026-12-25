### Bug Fixes

- **Find Usages and Rename of a module, or of the name an `alias ... as:` gives it, now reach its uses in `~H`, `~L` and `~E`, in HEEx, LEEx and EEx templates, in component tags such as `<Badge.show>`, and by full name in `iex>` examples.** Refs [#5159](https://github.com/intellij-elixir/intellij-elixir/issues/5159).
- **In a template file, `__MODULE__` and an aliased name are now read as in the module that compiles it, so a top-level module of the same name no longer claims the use, and Go To Declaration goes to the right one.** Refs [#5159](https://github.com/intellij-elixir/intellij-elixir/issues/5159).
