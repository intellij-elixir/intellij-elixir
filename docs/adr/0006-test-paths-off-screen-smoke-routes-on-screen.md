---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# Every path is tested without the screen; the screen proves each route works

## Context and Problem Statement

The plugin's tests come in two kinds. Tests through the IDE's test fixtures call a feature's own code (resolve, completion, Find Usages, highlighting) without a screen: they are fast, precise, and can cover every path and variation. On-screen tests launch an IDE and drive it as the user does: they are slow, since each launches a full IDE (headless by default), but they are the only ones that show a real route reaches a working outcome. A test of SDK Model setup once passed by reading the project model while the editor still had no working SDK Model, and a fixture test couldn't have caught it either, because the fixture sets up its own SDK Model. This concerns the tests of every user-facing feature. Which kind of test proves what?

## Considered Options

* Every path without the screen, through the feature's own code; an on-screen smoke test for each route
* Every route and variation on screen
* Model-level assertions only

## Decision Outcome

Chosen option: "Every path without the screen, through the feature's own code; an on-screen smoke test for each route", because each kind then proves what only it can: every path quickly, and every route end to end.

* Every path and variation of a feature is tested without the screen, through the feature's own code (the IDE's test fixtures), not by reading the state it leaves.
* An on-screen test is a smoke test: it drives one route the way the user does and asserts that the feature works at its end ("does Find Usages work?"), not every variation. For SDK Model setup, the end is a showing editor where a standard-library call resolves into the Elixir SDK Source and an Erlang call (`:lists`) resolves into the paired Erlang SDK Model's Source.
* Each route that reaches a feature gets a smoke test. One test may carry several, as long as each failure is reported on its own.
* A screen test is added for a gap only a screen shows, such as a dialog's Cancel or a field's red outline. The most general test is preferred where more would add little.

### Consequences

* Good, because variations are tested fast and in full, while each route is still shown to work for the user.
* Bad, because an on-screen test is slow and launches a full IDE, so smoke tests are grouped into as few launches as their failures can still be told apart in.

### Confirmation

Review checks that a feature's paths have fixture tests through its own code, that each route has an on-screen smoke test ending in the feature's outcome, and that no screen test repeats a variation a fixture test already covers.
