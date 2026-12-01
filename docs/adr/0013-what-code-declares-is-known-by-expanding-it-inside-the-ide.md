---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# What code declares is known by expanding it as Elixir does, inside the IDE, without running it

## Context and Problem Statement

The problem, step by step:

* Every code-intelligence feature needs to know what the code declares:
  * a module's functions;
  * its aliases;
  * its imports;
  * its variables.
* Elixir has no declaration syntax: `def` is a macro, and each of these is a product of macro expansion over one call AST.
* The PSI holds the calls before expansion, so it doesn't say what they declare.
* The older resolver walks the PSI anyway and classifies calls by name (`psi/scope/call_definition_clause/LegacyWalkSource.kt`), so it re-derives part of what expansion decides, and each feature filters its results its own way.
* So knowing exactly what the code declares means expanding it as Elixir does.

A running Elixir could expand the code exactly, through a compiler tracer, live expansion on a node, or a language server. But a running Elixir:

* needs a project that compiles;
* lags behind edits;
* runs project code when the project opens.

This concerns every code-intelligence feature, the lowering (`src/org/elixir_lang/lowering/`), the expander and its interpreter (`src/org/elixir_lang/expander/`), and the `CandidateSource` front end (`declaration/CandidateSource.kt`). What expands the code for code intelligence, where does it run, and do all features read one result?

## Considered Options

* One in-JVM port of Elixir's expander, over a typed lowering of the PSI
* A semantic model with an expander-shaped lexical layer, over index-first declaration facts
* An expander over the existing `Quotable.quote()` output
* An Elixir process at runtime, as one of:
  * `Code.string_to_quoted`;
  * a compiler tracer;
  * live expansion on a node;
  * a language server;
  * `Config.Reader` for config files.

## Decision Outcome

Chosen option: "One in-JVM port of Elixir's expander, over a typed lowering of the PSI", because it answers unsaved and broken code as it is typed, with nothing to start or keep in step. It also runs nothing from the project, and gives every feature one front end.

* The PSI is lowered to `ElixirAst`, a typed Elixir AST whose nodes point back at their PSI. Quoting is that lowering: `ElementLowering.quote(element)` is `lower(element).toOtp()`, so the parser tests check the same tree the expander reads.
* The expander ports Elixir's expansion clause for clause. A compiled module is read from its `.beam`'s debug info (`expander/CompiledModule.kt`). Compile-time code is evaluated by the plugin's own interpreter:
  * macros;
  * `use`;
  * module bodies;
  * config files.
* Every code-intelligence feature asks `CandidateSource`. None walks the PSI for an answer the front end gives.
* The shipped plugin starts no Elixir or Erlang node, compiler, quoter or language server for code intelligence, and never runs project code in a VM. What the interpreter can't evaluate stops, and its answer is unknown; it isn't handed to a VM.
* A compiler-backed source is deferred, not ruled out. `CandidateSource` and `Declaration` don't assume the expander is their only producer, so such a source could feed the same types.
* For code intelligence, Elixir runs only in tests, as:
  * the quoter;
  * the compiler;
  * the expander comparison.

### Consequences

* Good, because answers follow each keystroke, on code that doesn't compile, with no build and no process to manage.
* Good, because opening a project runs none of its code.
* Good, because the lowering's output is what a node would expand, so a compiler-backed source can be added later without a second front end.
* Bad, because the port had to be built before any feature gained from it, and it has to follow Elixir's expander as Elixir changes.
* Bad, because compile-time code the interpreter doesn't evaluate stops, where a real compiler would answer.

### Confirmation

Review rejects:

* a process start (`GeneralCommandLine`, `ProcessBuilder`, `OSProcessHandler`) under any of:
  * `lowering/`;
  * `expander/`;
  * `declaration/`;
  * `reference/`;
  * `code_insight/`;
  * `documentation/`;
  * `model/`;
* a feature that works out for itself what `CandidateSource` answers.

The parser tests compare the lowering's quoting with Elixir's parser, and the expander tests compare its expansion with Elixir's, statement by statement, on every supported release. The walk is deleted once every feature reads the expander.

### More Information

The compiler tracer events and the `Macro.Env` functions a live expansion would use are documented in Elixir's `lib/elixir/lib/code.ex` and `lib/elixir/lib/macro/env.ex`.
