---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# What the plugin can't know is a named unknown; suggesting features may use an uncertain answer, precise features never do

## Context and Problem Statement

The problem, step by step:

* Elixir's answer sometimes depends on what the IDE can't see:
  * what is loaded on the compiling node;
  * which of several copies of a module Elixir loads;
  * code past a macro the expander can't expand, or past where its walk stopped;
  * an index still being built.
* The expander names each such reason (`src/org/elixir_lang/declaration/Uncertain.kt`; `Located.Unknown` and `Located.Several` in `expander/ProjectModules.kt`; `Expansion.Unported` and `Expansion.Opaque`), so an uncertain answer can be told from a certain one.
* An IDE always faces unknowns, and on real projects many modules stop somewhere, so a feature that answers nothing whenever it is unsure loses most of its answers.
* A feature that uses an uncertain answer is sometimes wrong, and a wrong answer's harm differs by feature:
  * a wrong place to go costs a click;
  * a wrong rename edits code;
  * a wrong "undefined" mark accuses correct code.

How an owner's cheaper form answers "unknown" is covered by "One owner per decision"; this decision covers what each feature does with an unknown.

This concerns every feature that reads a resolved answer (`declaration/Resolved.kt`, `declaration/Feature.kt`). What does a feature do with an answer the plugin can't be sure of?

## Considered Options

* Each feature by the harm a wrong answer does: suggesting features use an uncertain answer, marked as such; precise features act only on a certain one
* Correct-or-nothing for every feature, closing the unknowns by porting more of Elixir
* The legacy resolver's answer wherever the expander stops

## Decision Outcome

Chosen option: "Each feature by the harm a wrong answer does: suggesting features use an uncertain answer, marked as such; precise features act only on a certain one", because a suggestion is worth more than nothing, while nothing that edits or accuses code rests on a guess.

* An answer that depends on what the IDE can't see is a named unknown with its reason, never a guess.
* While indices are being built, a lookup answers unknown, never "absent", and that answer is not cached.
* For what other files and later code see, the expander assumes the project compiles: a raise it can't be sure of is assumed not to happen. A raise computed from known inputs still counts.
* Suggesting features take an uncertain answer. Where a module has several copies, each is offered. An uncertain answer is never presented as more certain than it is: an uncertain Quick Documentation entry carries a line saying so, and a navigation target built from one gives no rename or search target. The suggesting features are:
  * completion;
  * navigation;
  * Quick Documentation;
  * Parameter Info;
  * highlighting colours.
* Precise features act only on a certain answer: rename and Find Usages edit or list only certain uses, and show uncertain ones apart. The `inspection/References` warning, and any "undefined" or "unresolved" mark, comes only from a certain absence, and a call that is valid or can't be decided is not rejected (`declaration/RejectedCall.kt` answers `null`, "do not report").
* Whether a feature takes an uncertain answer is decided at one site, `Feature.takesUncertain`, read by `Resolved.takes`. A feature whose rule isn't stated there takes none.

### Consequences

* Good, because the suggesting features keep answering on code the expander can't fully follow.
* Bad, because rename and Find Usages leave out uses the plugin can't be sure of, so a rename can leave such a use for the user to change.
* Bad, because assuming the project compiles can give a wrong answer about code that doesn't, such as a module that declined code redefines.

### Confirmation

Review checks that a new source of uncertainty is named rather than answered with a guess, and that a feature's rule is stated in `Feature.takesUncertain` and nowhere else. Each feature's tests pin an uncertain case: offered and marked in a suggesting feature (as `tests/org/elixir_lang/model/psi/function/UncertainNavigationTest.kt` does for navigation), and left out of a precise one.
