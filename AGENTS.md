# AGENTS.md

Guidance for coding agents, and anyone else, changing this repository: the IntelliJ Elixir plugin. Contributors' setup, building and testing are in [CONTRIBUTING.md](CONTRIBUTING.md), and this file doesn't repeat them.

## Before you decide something

Read the [Architecture Decision Records](docs/adr/README.md). They record how the plugin is meant to work and why, and each one's index line says when to read it. A change that goes against an accepted ADR either follows it or adds a new ADR that supersedes it, as `docs/adr/README.md` explains.

## Layout

- `src/` holds the hand-written plugin code, `tests/` the JUnit suite (not `test/`), and `testUI/kotlin` the IDE UI tests. `jps-shared/` and `jps-builder/` are the build-process modules.
- `gen/` holds only generated files: the parsers and PSI from GrammarKit (every `.bnf` under `src/`), the lexers from JFlex, and `IdentifierTables.kt` from `src/org/elixir_lang/annotator/unicode_security/generate.exs`. Never edit them by hand. Regenerate them as [CONTRIBUTING.md](CONTRIBUTING.md#grammarkit-parser--psi-generation) describes, and resolve a conflict in `gen/` by regenerating, not by merging.
- `resources/org/elixir_lang/unicode_util/graphemes-*.tsv` and its `NOTICE.md` are generated too, by `src/org/elixir_lang/unicode_util/generate.exs`. Don't edit them by hand.
- The repository uses LF line endings.

## Building and testing

- Use the Gradle wrapper. `test` runs `tests/`, `check` runs `test` and `:jps-builder:test`, and `testUI` runs the UI tests ([CONTRIBUTING.md](CONTRIBUTING.md#test-tasks)).
- `mise.toml` pins the Elixir and Erlang/OTP the tests use. Override it with both `-PelixirVersion` and `-PotpVersion`.
- A test run counts only if Gradle reports how many tests it executed. Keep Gradle's exit status: redirect its output to a file rather than piping it.

## Code

- Before comparing two paths, or taking one relative to another, normalise both with `FileUtil.toSystemIndependentName()`. Paths from different sources can use different separators on Windows.
- Comments state only what the code can't: a non-obvious constraint or gotcha. Don't restate the code, record a rejected alternative, or refer to plans or tickets, because comments must stand on their own.

## Commits and pull requests

- Commit messages stand on their own, with no references to plans or internal documents. Put code, identifiers and class names in backticks.
- Every pull request adds a fragment under `changelog.d/`, not an edit to `CHANGELOG.md`, unless `CONTRIBUTING.md` exempts it ([CONTRIBUTING.md](CONTRIBUTING.md#changelog), format in [changelog.d/README.md](changelog.d/README.md)). The fold writes it into `## [Unreleased]`, where users read it as the release's "What's New".
