### Bug Fixes

- **The New Project and New Module wizards keep the files already in the location you choose, such as a cloned repository's `.git` and README, where they deleted everything there before running `mix new`; a location that already has a `mix.exs` is refused, with nothing written.** Refs [#4904](https://github.com/intellij-elixir/intellij-elixir/issues/4904).

### Threading / Platform Hygiene

- **Starting a process and reading an SDK's or WSL's files fail fast under a read lock, and checking an SDK's home, reading the paths an Elixir SDK is set up with, and refreshing a run's working directory or the wizard's new project are done off the EDT.** Refs [#4904](https://github.com/intellij-elixir/intellij-elixir/issues/4904).
