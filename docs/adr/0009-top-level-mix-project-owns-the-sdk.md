---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# The top-level Mix project owns the Elixir SDK Model; its apps share it

## Context and Problem Statement

"SDK" names two things: an **SDK Source** is an Elixir or Erlang install on disk, in its home folder, and an **SDK Model** is the IDE's record of an SDK Source in its SDK table, with a name, the Source's home, a version string and, for an Elixir SDK Model, the Erlang SDK Model it is paired with.

A Mix project is a folder with a `mix.exs`. An umbrella is one whose `project/0` sets `apps_path:` (Mix's own test), and its apps share its `_build`, `deps` and `mix.lock`: Mix's generator writes `build_path: "../../_build"`, `deps_path: "../../deps"` and `lockfile: "../../mix.lock"` into each app. Each app is also its own IDE module (see "Each Mix app is its own IDE module"), and an IDE module has an SDK Model, so each app could hold a different Elixir SDK Model from the one its umbrella is built with. IntelliJ IDEA stores an SDK Model per module or inherits the project's; the small IDEs have no module SDK screen and keep it on a facet. This concerns where the plugin writes and reads a module's Elixir SDK Model on each product. Which unit chooses an Elixir SDK Model, and where is it stored?

## Considered Options

* One SDK Model per top-level Mix project, stored where each product keeps it
* One store everywhere: a facet, on IntelliJ IDEA too
* Each place that sets an SDK Model fixed where it stands
* An SDK Model per app, umbrella apps included

## Decision Outcome

Chosen option: "One SDK Model per top-level Mix project, stored where each product keeps it", because it is the only option under which an umbrella's apps can't disagree with the one Elixir their shared build uses, and each product's own SDK Model screens keep working.

* A top-level Mix project (one that isn't an umbrella's app, including one inside another Mix project) chooses one Elixir SDK Model. An umbrella's apps use the umbrella's.
* On IntelliJ IDEA it is the module's SDK Model, or the project SDK it inherits; on the small IDEs, the module's Elixir facet.
* An app's own SDK Model field can't take a different SDK Model; the umbrella's is set on the umbrella.

### Consequences

* Good, because an umbrella is built with one Elixir, as Mix builds it, while each app keeps its own module.

### Confirmation

Tests set the umbrella's SDK Model and assert that every app has it, on IntelliJ IDEA and a small IDE, and that a different SDK Model on an app's own field is refused at Apply.
