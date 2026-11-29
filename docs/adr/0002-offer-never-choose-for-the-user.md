---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# The plugin offers, and never chooses for the user

## Context and Problem Statement

"SDK" names two things: an **SDK Source** is an Elixir or Erlang install on disk, in its home folder, and an **SDK Model** is the IDE's record of an SDK Source in its SDK table, with a name, the Source's home, a version string and, for an Elixir SDK Model, the Erlang SDK Model it is paired with.

Setting up an Elixir project involves choices: which Elixir SDK Model, which Erlang SDK Model it runs on, and which project or module gets it. When the plugin made such choices silently, users ended up with SDK Models they hadn't picked and couldn't tell why. Setup should still take as few steps as possible. This concerns any code that fills in a choice, such as the SDK Model chooser, the SDK Model pages, the wizards' SDK Model step. What may the plugin decide on the user's behalf?

## Considered Options

* Offer the best fit, preselected where the user sees it and can change it
* Assign silently when the choice seems clear
* Set the best guess without asking, with a balloon to change it
* Preselect nothing

## Decision Outcome

Chosen option: "Offer the best fit, preselected where the user sees it and can change it", because it keeps the common case to one click while nothing is saved that the user hasn't seen.

* A field may open with the best existing fit already selected, as long as it is on screen, the user can change it, and nothing is saved until the user confirms. Examples: the newest registered Erlang SDK Model whose OTP major matches, on a new Elixir SDK Model's page; the newest working Elixir SDK Model on the chooser's Project SDK row.
* Nothing the user hasn't seen is saved: no SDK Model is assigned, paired or created behind their back.
* An offer never creates anything: a Detected install offered in a list becomes an SDK Model only when the user picks it.
* A value that follows from something the user already chose, or from Mix's own layout, is not a choice: the plugin applies it and says so where it matters. Examples: a new Mix project gets its module as opening the project would give it; an umbrella app uses its umbrella's SDK Model; an SDK Model reference broken by a rename is repaired; a name the plugin made follows the SDK Model it names.

### Consequences

* Good, because the user stays in control, and preselection still makes the right answer obvious.
* Bad, because even when only one SDK Model fits, as on a machine with a single Elixir SDK Model, code intelligence waits until the user confirms the offer.

### Confirmation

Tests open each choosing surface and assert that the offer is selected but nothing is saved until OK or Apply, and that Cancel leaves the project unchanged.
