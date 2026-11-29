---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# Rename never breaks code: it rewrites what keeps every call working, or refuses and says why

## Context and Problem Statement

The problem, step by step:

* The easy rename changes a declaration's name and every reference to it.
* In Elixir, some declarations form a family, one function together with its implementations, overrides or targets:
  * a protocol function;
  * a `@callback`;
  * a `defoverridable` set;
  * a delegation.
* The members are tied by sharing one name: an implementation or override is defined with the function's name, and a delegation without `as:` calls its target by its own.
* So renaming one member alone breaks code, sometimes in a way that still compiles:
  * on Elixir 1.20.4, renaming a `defdelegate` head but not its target compiles with a warning, then raises `UndefinedFunctionError`;
  * renaming one override of a `defoverridable` function fails with "no super defined".

A new name can break code too: `g-h` writes a head that never compiles.

Nor can every declaration be edited. These can't be:

* declarations in compiled code;
* declarations in library or SDK Source code;
* functions a macro generates.

This concerns rename's validator (`src/org/elixir_lang/model/psi/ElixirRenameTarget.kt`), its usage search (`model/psi/ElixirRenameUsageSearcher.kt`), and the set it shares with Find Usages (`model/psi/ElixirUsageQueries.kt`). When may a rename go ahead, and what does it rewrite, so that it never breaks code?

## Considered Options

* Rename completes only where every call still reaches the same function, and is otherwise refused with a reason
* Every rename that already completed still completes, with a reach check refusing only what it finds incomplete
* A delegation whose target can't be renamed refuses the rename, rather than gaining `as:`
* A new name that needs quotes is written quoted (`def unquote(:"g-h")(x)`)

## Decision Outcome

Chosen option: "Rename completes only where every call still reaches the same function, and is otherwise refused with a reason", because a refused rename costs a manual edit, while a wrong one corrupts code in ways that may show only at run time.

* A rename either rewrites every use that resolves to the function, or it is refused with a reason by the one validator, `ElixirRenameTarget.validator`. A use the plugin can't be sure of is left for the user to change.
* These are refused:
  * a declaration in compiled code, or in a library or SDK Source file outside every content root (`isInLibrary && !isInContent`);
  * a function declared by a macro call the rename can't rewrite (`quote`, `Mix.Generator.embed_template`, `defexception`), naming the macro;
  * a new function name that `def name(...)` doesn't take unquoted (`InspectAtom.localCall(name) != name`);
  * a rename from a call that no definition covers, naming the arities that can be called there.

  Scratch and loose files still rename.
* A family renames as one, and if any member is refused, the whole rename is refused. There is one exception: a delegation with no `as:` whose target isn't found, or can't be renamed. That delegation gains `as: :<old>`, and its target keeps its name. Each such delegation in a chain gains its own. Where a delegation's options aren't a keyword list, the rename is refused.
* Find Usages lists the whole family. Rename rewrites the same set, except a member it leaves on its old name to keep code working. Its preview says which member, and why.
* Suppose an umbrella app calls a sibling app that its `mix.exs` doesn't list. That call resolves in no feature (ADR "Each Mix app is its own IDE module, so code intelligence sees only what it declares"), so a rename leaves it alone.

### Consequences

* Good, because a rename never rewrites only some of the uses that resolve to the function, and every refusal says why.
* Bad, because some renames that a fuller rewrite could complete are refused, such as a definition inside a `quote`, and the user makes those edits by hand.

### Confirmation

Review checks that only `ElixirRenameTarget.validator` decides whether a rename may go ahead. For each family and each refusal case, tests assert either the refusal and its reason, or the full rewrite with any `as:` added. They also assert that Find Usages lists the whole family, and that the preview names each member left on its old name, with the reason.
