---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# Each Mix app is its own IDE module, so code intelligence sees only what it declares

## Context and Problem Statement

Code intelligence is scoped to a file's module: an alias resolves within that module, its dependencies and its own libraries (`src/org/elixir_lang/reference/resolver/ScopeUtil.kt`, `narrowedScope`). An umbrella's apps can be plain folders in the umbrella's module, where each app's code sees every app's dependencies, or a module each, where it sees what its own `mix.exs` declares. Mix doesn't reliably provide an undeclared dependency. Runs on Elixir 1.11.4, 1.18.4 and 1.20.4 (2026-11-28) found it never available from an app's own folder. From the umbrella root, 1.11 provides it with a "does not depend on" warning; 1.18 only when its modules compiled earlier in the same command, silently; 1.20.4 only in a clean build, for a path dependency declared by an app that compiled earlier. A dependency of a declared dependency was always available. This concerns how modules are made at open and while a project is open, and how their dependencies are wired. Should an umbrella's apps be their own modules?

## Considered Options

* A module per app as the default, with an existing single-module umbrella offered the split and allowed to keep its layout
* Always a module per app, splitting an existing single-module umbrella without asking
* Keep both layouts, with the offer also warning, on Elixir 1.15 and later, that Mix no longer provides undeclared dependencies reliably

## Decision Outcome

Chosen option: "A module per app as the default, with an existing single-module umbrella offered the split and allowed to keep its layout", because code intelligence then shows what each app can rely on whatever order Mix compiles in, while a layout that still builds isn't changed without asking.

* Opening a project, or a `mix.exs` appearing while it is open, gives each Mix app its own module without asking. A `mix.exs` inside a marked or ignored folder, or inside a Mix project's `priv`, isn't a new Mix project, so test fixtures, dependencies and templates there never become modules.
* An existing umbrella whose apps are plain folders in its module is offered the split once: "`hub` is an umbrella app; its child apps `alpha` and `beta` are currently configured as plain subfolders in `hub`'s IDE module. For the most accurate code intelligence, we recommend that child apps are configured with their own IDE modules.", with "Configure child app modules", "Leave as they are" and "Learn more". The answer is remembered. "Learn more" opens the plugin's user documentation on umbrella layouts, which lands with the balloon.
* An app that appears under an umbrella kept as one module stays a folder there.

### Consequences

* Good, because an undeclared dependency shows as unresolved in the app that uses it, before Mix fails on it.
* Bad, because a user who keeps one module sees every app's dependencies, wider than any build of a single app provides.

### More Information

Elixir's guide "Dependencies and umbrella projects" said that dependencies between umbrella apps "must still be explicitly defined" (https://elixir.hexdocs.pm/1.18.4/dependencies-and-umbrella-projects.html). The guide was last published with Elixir 1.18. It went in a rewrite of the Mix & OTP guides (elixir-lang/elixir#14637, `ce64fc364`), whose only reason is "Skip the discussion on umbrellas". No change to Mix's behaviour came with it. Umbrellas are now described in `Mix.Project`'s docs, which say the apps "share the same configuration and the same dependencies" (https://mix.hexdocs.pm/Mix.Project.html#module-umbrella-projects), and which no longer say that dependencies must be declared.

The guide's advice still holds, and Mix has grown stricter since it was written. Elixir 1.15 began pruning each app's code path to the dependencies it declares, and removed the "does not depend on" warning. Elixir 1.19 stopped loading compiled modules automatically. So on current Elixir an undeclared dependency is available in fewer builds than on 1.18, and never from the app's own folder.

### Confirmation

Tests open an umbrella and assert a module per app; add `apps/new_app/mix.exs`, `test/fixtures/x/mix.exs` and `priv/templates/x/mix.exs` while it is open and assert that only the first becomes a module; and open a single-module umbrella and assert the offer.
