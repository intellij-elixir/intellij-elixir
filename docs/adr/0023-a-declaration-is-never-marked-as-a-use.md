---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# A declaration is never marked as a use, and each navigable kind uses the platform's Symbol API

## Context and Problem Statement

The problem, step by step:

* An Elixir function's `def` clauses are its declarations. Every place that names it is a use: a call, and also a capture such as `&fun/1`, an MFA tuple, an `import only:` entry or a `@spec`.
* Navigation features have to tell a declaration from a use: Ctrl+Click on a use goes to its declarations, and Ctrl+Click on a declaration shows its usages.
* The platform learns where the uses are from the plugin: the plugin marks each use with a *reference*, an object that resolves to the declarations the use refers to. In the platform's classic model a reference is a `PsiReference`.
* The plugin gave every declaration one too, resolving to the declaration itself, so the IDE took a declaration for a use. Ctrl+Click on a `def` navigated to itself instead of showing usages, and Find Usages listed `@spec` under "Function call".

The platform's Symbol API gives declarations and uses separate objects: the plugin marks a declaration with a `PsiSymbolDeclaration` and a use with a reference, a `PsiSymbolReference`. Moving to it doesn't fix the problem by itself. At the caret, the platform takes a reference if there is one, and a declaration only if there isn't (`referencedData ?: declaredData` in `targetSymbols`, `platform/lang-impl/src/com/intellij/model/psi/impl/targets.kt`). So a reference left on a declaration, even one that resolves to nothing, still wins, and Ctrl+Click never reaches the declaration.

This concerns every kind of name the plugin navigates (functions, modules, module attributes, config keys and the rest), their providers, and their registrations in `resources/META-INF/plugin.xml`. How does the plugin mark declarations and uses so the IDE can always tell them apart?

## Considered Options

* The Symbol API: declarations and uses as separate objects, with a reference only at a use
* Classic references, with none returned for a declaration
* Classic references, with the declaration dropped from its own resolve results
* Classic references, with the target corrected in `TargetElementEvaluator`

## Decision Outcome

Chosen option: "The Symbol API: declarations and uses as separate objects, with a reference only at a use", because the platform then tells a declaration from a use by itself, for every navigation feature at once. The classic options each fix one symptom: returning no reference for a declaration breaks the features that read that reference, such as Go to Super Method; dropping the declaration from its own results still shows no usages for a multi-clause function; and correcting `TargetElementEvaluator` patches only Ctrl+Click.

* Each navigable kind of name is a Symbol:
  * a `psi.declarationProvider` gives its declarations;
  * a `psi.symbolReferenceProvider` gives its uses;
  * Find Usages and rename share one query (`model/psi/ElixirUsageQueries.kt`).
* A provider returns a reference only at a use, never at a declaration. It fires only inside the container it serves.
* A reference finds its declarations where every other feature asks, as the ADR "One owner per decision: every question the plugin answers is decided in one place" requires; a provider resolves nothing itself.
* `TargetElementEvaluator` and `DefinitionsScopedSearch` stay only for Go to Implementation, which has no Symbol API counterpart.

### Consequences

* Good, because Ctrl+Click on a declaration shows its usages, and a new kind of name gets the same behaviour from the platform by adding its two providers.
* Bad, because Go to Implementation stays on classic extension points, so two models remain to maintain.

### Confirmation

Tests assert that `searchTargets(file, offset)` returns exactly one target at each declaration caret a change adds. Tests probe through `targetSymbols` or `searchTargets`, never `targetDeclarationAndReferenceSymbols`, which maps declarations and references separately and hides shadowing. Review rejects a reference provider that can fire over a declaration, and a provider that resolves a use itself.

### More Information

The IntelliJ Platform SDK describes the model in "Declarations and References" and "Symbols" (JetBrains/intellij-sdk-docs, `topics/reference_guide/custom_language_support/`). The platform wraps classic references the same way in `Psi2SymbolReference` (`platform/lang-impl/src/com/intellij/model/psi/impl/`).

Go to Implementation still has no Symbol API form: on JetBrains/intellij-community `master` at `9c2549b21e40` (2026-11-29), `GotoImplementationAction` and `ImplementationSearcher` (`platform/lang-impl/src/com/intellij/codeInsight/navigation/`) work on `PsiElement`s through `TargetElementUtil` and `DefinitionsScopedSearch`. When the platform adds one, the classic hooks for it can go.
