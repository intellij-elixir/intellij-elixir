---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# Structure enforces a rule, not an allow list

## Context and Problem Statement

The problem, step by step:

* Many of the plugin's rules cover every case of something. For example:
  * every feature states whether it takes an uncertain answer;
  * every macro of every supported Elixir is classified;
  * every consumer of a declaration handles each of its forms;
  * no caller is left on a replaced API.
* The cases keep growing after a rule is written: Elixir releases add macros, a declaration gains a form, new code calls an old API.
* A rule holds for a new case only if something fails until the new case follows it.
* The easy way to state which cases a rule covers is a list of the names it covers or exempts, or a suppression where its check fires.
* Nothing fails when a new name should join a list, so a new case slips past the rule unnoticed.

So a rule kept by a list holds only for the cases its author foresaw. A list of Elixir's special forms kept beside the expander, for example, would still be wrong for a user macro that expands to the same shape. A suppression fails in the same way over time: it outlives the reason it was added for.

The code's own structure can instead fail where a new case needs a decision: a type the compiler checks for exhaustiveness, or a test that enumerates the language rather than the code.

This concerns all of the plugin's code and its tests. How is a rule over every case enforced, so that a case added later can't slip past it?

## Considered Options

* Enforce the rule by structure, with a list of names only as a last resort
* Keep a list of the names the rule covers or exempts
* Suppress the check where it fires

## Decision Outcome

Chosen option: "Enforce the rule by structure, with a list of names only as a last resort", because a structure fails at the place that needs a decision as soon as a new case appears, while a list stays silent until someone remembers it.

* An API that is no longer to be called is deleted or made private, not left beside a list of the callers that still use it. When it is replaced, all its callers move in the same change.
* A set of cases is a sealed type or enum, matched by an exhaustive `when` with no `else`, so a new variant fails to compile at every consumer until each handles it (`Feature` in `src/org/elixir_lang/declaration/Feature.kt`; `Uncertain` in `Resolved.takes`). An enum gains a variant in the change that first builds it (`Form` in `declaration/Declaration.kt`), so no variant waits unused behind a suppression.
* A rule over the language is checked by a coverage test that enumerates the language, not the code. `tests/org/elixir_lang/elixir_surface/MacroRoleSurfaceTest.kt` reads the macros of every supported Elixir and fails on one that isn't classified.
* A behaviour is decided by a structural fact, such as the dispatch arm a call goes to or what a call resolves to, never by a call's name.
* A committed record of what the code answers, such as a golden file of every case's outcome, is not an allow list, as long as nothing reads it to skip an assertion.
* A list of names is used only where no structure can enforce the rule, and only once the maintainers have agreed to it. The internal-API allowlist is one such list (see "The plugin builds against its oldest supported platform").

### Consequences

* Good, because a new case is caught by the compiler or a test where it needs handling, so a rule doesn't depend on anyone remembering a list.
* Bad, because a new variant of a sealed type touches every consumer at once, and a coverage test over the language fails on each new Elixir release until its new macros are classified.

### Confirmation

Review rejects:

* a new list of names that decides behaviour or exempts a case from a check;
* a suppression standing in for a change the structure needs;
* an `else` branch over a sealed type or enum whose variants each need their own decision.

The coverage tests over the language run against every supported Elixir.
