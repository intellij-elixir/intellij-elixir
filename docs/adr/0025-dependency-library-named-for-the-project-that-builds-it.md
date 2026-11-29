---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# A Mix dependency's library is named for the Mix project that builds it

## Context and Problem Statement

The problem, step by step:

* A Mix project is defined by its top-level `mix.exs`.
* An IDE project can contain many Mix projects.
* The plugin registers each Mix project as an IDE module.
* A Mix project declares dependencies, which Mix fetches into the `deps/` folder beside its `mix.exs`.
* A `path:` dependency is fetched nowhere: its source stays where the path points (`Mix.SCM.Path`, `lib/mix/lib/mix/scm/path.ex`).
* Mix compiles every dependency into `lib/<app>` under the building project's build path (`_build/<env>` by default, moved by `build_path`), under that project's config (`lib/mix/lib/mix/dep/loader.ex`, `Mix.Project.deps_config`), so each project that depends on one `path:` folder builds its own copy.
* The plugin registers each dependency as a library of the Mix project's module (`src/org/elixir_lang/mix/sync/`).
* The IDE identifies a library by its name (`LibraryTable.getLibraryByName`), and a module's `.iml` refers to a library by that name.

So when two modules each depend on `phoenix`, perhaps at different versions, a library named only `phoenix` is one library to the IDE: it can't tell which module's `phoenix` is meant, and it holds both copies. The name has to carry something that tells them apart.

The obvious thing to add is the module's own folder, but that fails for an umbrella. Its apps have no `deps/` of their own: they share the umbrella root's, so a library named for an app's folder is one that nothing fills. What tells two copies apart is the Mix project that builds each: the one whose `deps/` it is fetched into and whose build path it is compiled into.

Mix decides which `deps/` a Mix project uses, but the plugin's own sites can disagree about it. For a Mix project inside another that isn't an umbrella's app, such as Phoenix's `installer/`, the dependency sync treats it as its own project (`src/org/elixir_lang/mix/watcher/Resolution.kt`, `owningProjectRoot`), while the deps check leaves it out (`MixEventClassifier.selectTopLevelMixRoots`).

This concerns the dependency sync, the deps check, and every site that finds a folder's Mix project. What does a dependency's library name carry, so that two modules' copies of one dependency stay two libraries?

## Considered Options

* Each library is named for its dependency and the Mix project that builds it
* Each library is named for its dependency and the root of the module that declares it
* Each library is named for its dependency alone, one per name in the whole IDE project
* A `path:` dependency has one library per source folder, shared by every project that depends on it
* A `path:` dependency whose folder is its own IDE module is a module dependency, and only other `path:` dependencies are libraries

## Decision Outcome

Chosen option: "Each library is named for its dependency and the Mix project that builds it", because a library then holds the copy Mix builds that project against, compiled under that project's config, and no project's dependencies reach another's.

* A dependency's library is named for the dependency and the root of the Mix project that builds it, the one whose `deps/` it is fetched into, through `scopedDepLibraryName` (`src/org/elixir_lang/mix/sync/MixDepsSyncService.kt`), for example `phoenix [installer]` for Phoenix's `installer/` project, with the root relative to the IDE project's base directory. Where two Mix projects share one `deps_path`, the building project still decides: an umbrella's apps build into the umbrella's build path (`build_path: "../../_build"`), so they share its libraries, while two other projects each build their own copy, so each has its own library.
* Which `deps/` holds a Mix project's dependencies is Mix's own answer, the project's `deps_path`: `deps` beside its `mix.exs` by default, and the umbrella root's for an umbrella's app, as Mix's generator writes it (`deps_path: "../../deps"`). So an umbrella's apps reference the umbrella's libraries, whether they are folders in one module or a module each, and a Mix project inside another that isn't an umbrella's app has libraries of its own.
* Mix projects with different `deps/` never share a library, even for the same dependency at the same version.
* A `path:` dependency is named the same way. Its library holds the path's source and the building project's `lib/<app>` under its build path (`_build/<env>` by default), so two projects that depend on one folder get two libraries. That holds even when the folder is an IDE module of its own; which copy then answers is ADR "Which copy of a module answers is decided once, by purpose, and a `.beam` and its source read the same".
* An `in_umbrella:` dependency names an app of the same umbrella, which is an IDE module (ADR "Each Mix app is its own IDE module, so code intelligence sees only what it declares"), so where each app is its own module it is a module dependency, and in an umbrella kept as one module it needs none; it is never a library.
* Which Mix project owns a folder is decided in one place, and these read it:
  * the dependency sync;
  * the deps check;
  * every other site.

  The deps check runs once per top-level Mix project, from its root and with its SDK Model, and leaves out only umbrella apps.

### Consequences

* Good, because two Mix projects in one window can use different versions of a dependency, and each resolves into its own.
* Good, because an umbrella and its apps resolve a dependency to one library.
* Good, because a project resolves a `path:` dependency into the copy it builds, under its own config.
* Bad, because a library's name carries its owner's folder, so moving a Mix project within the IDE project renames its libraries, and names written by older versions have to be found and removed under each earlier scheme (`WritePlanBuilder.kt`).
* Bad, because a `path:` dependency's folder that is also an IDE module is both that module's code and a library's source in each project that depends on it.

### Confirmation

Tests assert that:

* two roots declaring one dependency get two libraries (`MixDepsSyncServiceTest`);
* an umbrella's apps, as one module and as a module each, are wired to the umbrella's library (`MixDepsSyncServiceSingleModuleUmbrellaHeavyTest`, `MixDepsSyncServiceIsolationHeavyTest`);
* a nested project keeps its own `deps/` (`TransitiveResolutionTest`);
* two projects that depend on one `path:` folder get two libraries, each with its own project's build path, whether or not the folder is an IDE module;
* the deps check runs a nested project that isn't an umbrella's app with its own SDK Model.

Review rejects a site that works out a folder's owning Mix project for itself, such as by looking for a parent named `apps`.

### More Information

`mix new` run inside an umbrella's apps folder writes the app's `mix.exs` with `build_path: "../../_build"`, `deps_path: "../../deps"` and `lockfile: "../../mix.lock"` (`lib/mix/lib/mix/tasks/new.ex:366-369`, Elixir `v1.18.4`). Mix reads the build path from `MIX_BUILD_PATH`, then `build_path` (`Mix.Project.build_path`, `lib/mix/lib/mix/project.ex:691-692`).
