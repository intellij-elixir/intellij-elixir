---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# Which copy of a module answers is decided once, by purpose, and a `.beam` and its source read the same

## Context and Problem Statement

The problem, step by step:

* An Elixir module is written once, in a source file, and Mix compiles it to a `.beam` for each Mix env it builds, under `_build/dev` and `_build/test`.
* The plugin reads a `.beam` by decompiling it, so to the plugin a `.beam` is another copy of its module.
* A dependency's library holds both its source in `deps/` and its `.beam`s, and an Elixir SDK Model's roots hold Elixir's `.beam`s and their source. Mix also writes a consolidated copy of each protocol, and a stale library can still hold a copy of an SDK Source module.
* So one module's name finds several copies, and each feature that asks about the module reads one of them.
* Features need different copies. Navigation wants the source, which the user can read. Expansion must read what Elixir loads, and Elixir compiles against the SDK Source's and the dependencies' `.beam`s, not their source.
* So one copy for every feature fails: with the expander on, Go to Declaration on `String.split/2`, and Go to Declaration and Quick Documentation on a dependency's function, landed in the decompiled `.beam` rather than the source.

Letting each feature choose fails too: if several places choose, an alias and an atom naming one module can reach different copies.

Nor can a compiled module simply answer from its `.beam`, since a `.beam` can document differently from its source, giving its `@spec` in place of the heads, or generated names such as `split(x0, x1)`.

This concerns the module-resolution entry (`src/org/elixir_lang/reference/resolver/Module.kt`), the call-definition preference step (`declaration/Preferred.kt`), Quick Documentation and Parameter Info. Which of a module's copies does each feature read, and how does a compiled module's answer relate to its source's?

## Considered Options

* One entry chooses the copy for each purpose, and a compiled module whose source is present answers from that source, in one shape
* Source first for every purpose, expansion included
* The call-definition preference step also prefers source, then the caller's module
* Each documentation source keeps its own shape

## Decision Outcome

Chosen option: "One entry chooses the copy for each purpose, and a compiled module whose source is present answers from that source, in one shape", because a module then answers the same however it is written, and each feature reads the copy its purpose needs.

* A module name becomes its copies in `resolver.Module`, whether it is written as an alias or as an atom.
* Navigation (`resolvePreferred`) prefers, in this order:
  * valid copies;
  * source over decompiled;
  * the caller's IDE module.
* Expansion (`resolveLoadable`) keeps what Elixir would load:
  * project content from source, and a `.beam` built from a source in project content is that source's copy, not a second one;
  * a library or SDK Source module from its `.beam`, falling back to source while it has none;
  * a module's own `.beam` over its consolidated copy;
  * the SDK Source's copy over a stale library's;
  * the asker's Mix env: `test` for test sources, `dev` otherwise.

  Where more than one copy survives, expansion answers `Unreadable`.
* When the entry keeps several copies of one module, every feature answers the same way. The features are:
  * Go To;
  * Find Usages;
  * Quick Documentation;
  * completion;
  * Parameter Info;
  * rename;
  * inspections;
  * inlay hints;
  * highlighting.

  They answer:
  * Where Elixir has one answer, every feature takes it: the project's copy over a dependency's, since that is the one Elixir loads.
  * Where Elixir has none, every feature keeps every copy. Elixir has none for two copies:
    * in one project;
    * in two dependencies;
    * in two umbrella apps.

    A feature that offers targets offers each; a feature that shows one answer shows each copy's, or says there are several. None takes the first.
* The entry is the only site that decides which copies stand. Neither a feature nor the call-definition preference step narrows them a second time, and a site that takes the first of several moves onto the entry.
* Where a compiled module's source is present, navigation lands in it, and Quick Documentation and Parameter Info read its heads.
* Quick Documentation has one shape from source and `.beam` alike, in this order:
  * Elixir's signature, merged across clauses as `compile_doc` merges it;
  * any `@spec`;
  * each clause's head as written.

  Parameter Info uses Elixir's signature names.
* Quick Documentation lists the arities the use can reach. Inside the module, that is every arity. From outside, it is the public arities that aren't `@doc false`, plus the one used, as IEx's `h` does.

### Consequences

* Good, because an alias and an atom naming one module reach the same copy, and a function's documentation is the same wherever its docs come from.
* Bad, because the Mix env rule ignores a project's `MIX_ENV` or `preferred_envs` override, so expansion may read another env's build.

### Confirmation

Review rejects any new site that chooses a module's copy for navigation or expansion outside `resolver.Module`. Tests ask from `lib` and from `test` with both envs built. They also check a library with both a `.beam` and source against one with source only. Tests assert that Quick Documentation and Parameter Info give the same answer for a function read from its source and from its `.beam`.

### More Information

Elixir's signature rule is `build_signature/2` and `merge_signatures/3` in `lib/elixir/lib/module.ex` (elixir-lang/elixir `648b2a949`). Issues: #4602, #4603, #4610.
