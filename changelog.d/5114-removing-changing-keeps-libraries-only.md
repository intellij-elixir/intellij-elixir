### Bug Fixes

- **Removing or changing `deps_path:` removes the libraries only the old deps folder gave.** Refs [#5114](https://github.com/intellij-elixir/intellij-elixir/issues/5114).
- **Deleting a `path:` dependency in the deps folder removes its library even when no source folder of it was imported.** Refs [#5115](https://github.com/intellij-elixir/intellij-elixir/issues/5115).
- **A `path:` dependency in the deps folder whose `mix.exs` writes its `app:` as an attribute is imported as the one library its declaration names, so a library named for its folder no longer appears.** Refs [#5115](https://github.com/intellij-elixir/intellij-elixir/issues/5115).
- **Mix projects are found as apps whichever order the folders are walked in when one project's `deps_path:` holds another.** Refs [#5116](https://github.com/intellij-elixir/intellij-elixir/issues/5116).
- **A dependency from a `subdir:`, or a `path:` dependency a project declares under another name, whose `mix.exs` writes its `app:` as an attribute reads its own app's config.** Refs [#5117](https://github.com/intellij-elixir/intellij-elixir/issues/5117).
- **Resolving the dependencies of a project whose dependencies form layered diamonds no longer takes exponential time and memory.**
