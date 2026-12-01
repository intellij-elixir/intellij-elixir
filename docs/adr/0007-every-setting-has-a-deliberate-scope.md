---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# Every setting has a deliberate scope

## Context and Problem Statement

The plugin stores settings at three scopes: application state, shared by every project on the machine; project files committed to version control (`.idea`, `.iml`); and the per-user `workspace.xml`. A setting's scope has been whatever its author picked: SDK Models are IDE-wide, a module's SDK Model is committed, the tool-manager opt-ins are per user, and the Experimental settings are IDE-wide. A surface at one scope that changes something at a wider one, such as a project's SDK Model chooser re-pairing an SDK Model that every project uses, changes other projects without the user seeing it. Which scope does each setting belong to, and where may it be changed?

## Considered Options

* Choose each setting's scope on purpose, change it only at that scope, and show it
* Leave each setting's scope to whoever adds it

## Decision Outcome

Chosen option: "Choose each setting's scope on purpose, change it only at that scope, and show it", because a change then reaches exactly the people it should, and team settings travel through version control while personal ones stay on the user's machine.

* Each setting is stored at the scope of the people a change should reach:
  * **IDE:** every project on this machine (application state);
  * **project:** everyone on the project (`.idea` and `.iml`, committed);
  * **user:** this user, this project (`workspace.xml`).
* It is changed only on a surface of its own scope. A narrower surface may assign it, or add a new complete one, but never change a wider one: a project's chooser assigns an IDE-wide SDK Model and never re-pairs it. A notice is the exception: it may change the setting it warns about, at that setting's own scope. So "Don't warn for this SDK" on a project's OTP-mismatch notice turns that warning off for the SDK Model in every project.
* Where it is set, its scope shows, as the platform marks per-project pages in Settings.
* Examples: SDK Models are IDE; a module's SDK Model is project; the tool-manager opt-ins are user; the Experimental settings are IDE.

### Consequences

* Good, because a user can tell from where a setting is shown who a change will affect.
* Bad, because existing settings have to be checked against this, and a setting that moves scope needs its stored value migrated.

### Confirmation

Review checks that each new or moved setting states its scope and where it is stored. Tests assert where a setting is written (application state, `.idea` or `workspace.xml`), and that no project-scoped surface changes an IDE-wide SDK Model, except a notice changing the setting it warns about.
