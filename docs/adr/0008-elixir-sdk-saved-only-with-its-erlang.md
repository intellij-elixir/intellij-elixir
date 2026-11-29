---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# An Elixir SDK Model is saved only with its Erlang SDK Model, chosen on the Elixir SDK Model's own page

## Context and Problem Statement

"SDK" names two things: an **SDK Source** is an Elixir or Erlang install on disk, in its home folder, and an **SDK Model** is the IDE's record of an SDK Source in its SDK table, with a name, the Source's home, a version string and, for an Elixir SDK Model, the Erlang SDK Model it is paired with.

An Elixir install runs on an Erlang/OTP install, so the plugin's Elixir SDK Model depends on an Erlang SDK Model: a dependent SDK Model type since 2017 (`21cac486ac`, `12aa9c02c0`), with the pairing keyed on the Erlang SDK Source's home (`be6ef29afc`). Adding an Elixir SDK Model used to open a separate Erlang dialog straight after the install was picked, which confused users, and some routes saved an Elixir SDK Model with no Erlang at all, which then broke code insight. This concerns the Elixir SDK Model type, its page on Project Structure > SDKs and on the small IDEs' Settings, and every route that adds an Elixir SDK Model. How is an Elixir SDK Model paired, and what stops it being saved unpaired?

## Considered Options

* The Erlang choice on the Elixir SDK Model's own page, with saving refused until it is made
* A separate Erlang step before the page

## Decision Outcome

Chosen option: "The Erlang choice on the Elixir SDK Model's own page, with saving refused until it is made", because the pairing is then chosen where the SDK Model is edited, with no extra dialog, and an unpaired SDK Model can't be saved on any route.

* Every route that adds an Elixir SDK Model ends on its page, with no Erlang dialog. Its "Internal Erlang SDK" field is the platform's SDK Model field: registered Erlang SDK Models, the add-from-disk actions and Detected installs.
* The field offers the newest registered Erlang SDK Model whose OTP major matches the one the Elixir was built with, preselected. With none, it is empty, outlined in red, with "An Erlang SDK must be chosen." under it.
* Apply and OK are refused, with that sentence, while a new or edited Elixir SDK Model has no Erlang SDK Model. An Erlang SDK Model made in the field is saved before the Elixir SDK Model, or in the same write.
* An existing SDK Model is changed only on its own page. A chooser or field assigns an SDK Model, or adds a new complete one, and never re-pairs one.

### Consequences

* Good, because one check refuses an unpaired SDK Model on every host.

### Confirmation

Tests add an Elixir SDK Model on each route and assert that no Erlang dialog opens, that Apply is refused with the field empty, and that the saved SDK Model is paired, with its Erlang saved first.
