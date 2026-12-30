---
status: accepted
date: 2026-12-30
decision-makers: the plugin's maintainers
---

# The plugin starts no process the project can change in a project the platform doesn't trust

## What changed from 0028

* A folder that a wizard creates a project in counts as trusted from the wizard's first page, because IDEA's Project from Existing Sources wizard trusts it when it finishes, whatever was answered about it before. Under 0028 the folder was untrusted until then, so the wizard's SDK page offered no tool manager's pins in a folder nobody had trusted yet.
* Adding a folder to a trusted project records the folder as trusted, because the project's trust covers only its own root, and IDEA's Module from Existing Sources wizard trusts nothing when it finishes. 0028 said nothing about such a folder.
* The context says that the plugin checked trust nowhere before 0028. 0028 has it in the present tense.

## Context and Problem Statement

The problem, step by step:

* When a project is opened from a location the IDE doesn't trust, the platform asks first: "Trust Project" or "Preview in Safe Mode". Its question says that the IDE "provides features that may execute potentially malicious code from this folder" (`platform/platform-api/resources/messages/IdeBundle.properties`, `platform/platform-impl/src/com/intellij/ide/trustedProjects/TrustedProjectsDialog.kt`).
* Many of the plugin's processes run code or config that the project's files control:
  * `mix` evaluates the project's `mix.exs`, so the deps check (`mix deps`), Credo (`mix credo`), Dialyzer (`mix dialyzer`) and the formatter (`mix format`) all run project code;
  * a tool manager reads the project's config, which can set variables;
  * a run configuration starts the project's own code.
* Some of them start without a user action. The deps check runs `mix deps` when the project opens and again whenever its dependencies or its SDK Model change (`src/org/elixir_lang/mix/DepsCheckerService.kt`, `mix/PackageManager.kt`), and the tool manager scans run in the background.
* The platform's own features check trust before they run such a process. One that would start by itself is skipped in an untrusted project: language servers (`platform/lsp-impl/src/impl/LspClientManagerImpl.kt`), build-tool auto-import (`platform/external-system-impl/.../autoimport/ProjectAware.kt`) and startup run configurations (`platform/execution-impl/.../startup/ProjectStartupRunner.kt`). One the user starts asks the trust question first (`ExternalSystemTrustedProjectDialog.confirmLoadingUntrustedProject`, before a build-tool refresh or run). Git refuses every command in safe mode (`plugins/git4idea/src/git4idea/commands/GitHandler.java`).
* IDEA's Project from Existing Sources wizard trusts the folder it creates a project in when it finishes, whatever was answered about that folder before (`java/idea-ui/src/com/intellij/ide/impl/NewProjectUtil.kt`, `TrustedPaths.setProjectPathTrusted`).
* A project's trust covers its own root (`platform/platform-impl/src/com/intellij/ide/trustedProjects/impl/DefaultTrustedProjectsLocator.kt`), so a module added from a folder outside it, through IDEA's Module from Existing Sources wizard, isn't covered, and that wizard trusts nothing when it finishes.
* Before ADR 0028 the plugin checked trust nowhere, so a project previewed in safe mode still had its `mix.exs` evaluated when it opened.

This concerns every place the plugin starts a process, and the features that start one by themselves. When may the plugin start a process whose behaviour the project's files can change?

## Considered Options

* No such process starts in an untrusted project: one the plugin would start by itself is skipped, and one the user starts asks the platform's trust question first
* Only tool managers check trust, as ADR "A project uses at most one tool manager, chosen by the user, and adopting its environment is a second opt-in" requires
* No process checks trust

## Decision Outcome

Chosen option: "No such process starts in an untrusted project: one the plugin would start by itself is skipped, and one the user starts asks the platform's trust question first", because previewing a project in safe mode then runs none of its code through the plugin, as the platform's question promises, and the plugin follows the same rule as the platform's own features.

* A process whose behaviour the project's files can change starts only in a project the platform trusts (`TrustedProjects.isProjectTrusted`). That covers everything that runs `mix`, `elixir`, `erl`, `iex` or a tool manager in the project's folders or with its config, and Credo, Dialyzer and the formatter through them.
* The folder chosen in IDEA's Project from Existing Sources wizard counts as trusted from the wizard's first page, because finishing the wizard trusts it whatever was answered before. The wizard's pages may run such a process there, such as reading a tool manager's pins to offer it, even if the wizard is then cancelled.
* The folder chosen in IDEA's Module from Existing Sources wizard is trusted by that choice: the plugin records it as trusted with the platform (`TrustedProjects.setProjectTrusted`) at the wizard's first page, because the module it makes will run the project's processes there.
* In an untrusted project:
  * work the plugin would start by itself, such as the deps check and the tool manager scans, doesn't start, and what it would have answered is unknown (ADR "What the plugin can't know is a named unknown; suggesting features may use an uncertain answer, precise features never do");
  * a process the user starts, such as a run configuration, Reformat Code with `mix format`, Credo's inspection or "Configure from \<tool>", first asks the platform's trust question, and starts nothing if the user doesn't trust the project.
* Whether to start such a process is decided in one place, which every process start goes through (ADR "One owner per decision: every question the plugin answers is decided in one place").
* This record covers processes. What the plugin's own interpreter may evaluate is ADR "What code declares is known by expanding it as Elixir does, inside the IDE, without running it".

### Consequences

* Good, because a project previewed in safe mode runs none of its code through the plugin.
* Good, because the plugin's rule is the platform's, so a user who has trusted a project is asked nothing more by the plugin.
* Bad, because in safe mode the deps check, the tool manager offer and Mix's other answers are missing until the user trusts the project.
* Bad, because a feature the user starts in an untrusted project shows the platform's trust question first.
* Bad, because a Project from Existing Sources wizard cancelled after its SDK page has run a tool manager in a folder nobody trusted.
* Bad, because choosing a folder in Module from Existing Sources trusts it with no trust question, where linking a Gradle project from outside asks one.

### Confirmation

Tests assert that, in an untrusted project:

* opening it starts no process (no deps check and no tool manager scan);
* a run configuration, Reformat Code and Credo's inspection each ask the trust question, and start nothing when it is declined.

A test asserts that the Project from Existing Sources wizard, on a folder the platform doesn't trust yet, offers the tool manager on its SDK page, and that Module from Existing Sources, on an untrusted folder outside the project, records it as trusted at its first page.

Review rejects a process start that doesn't go through the one trust check.

### More Information

The platform's checks are in `TrustedProjects.isProjectTrusted` (`platform/platform-impl/src/com/intellij/ide/trustedProjects/TrustedProjects.kt`) and `ExternalSystemTrustedProjectDialog.confirmLoadingUntrustedProject`, and the wizard's trust at Create in `NewProjectUtil.kt` and `platform/platform-impl/src/com/intellij/ide/impl/TrustedPaths.kt`, read at `idea/261.27258.48`. At `d6f13f90fc` the plugin has no call to either.
