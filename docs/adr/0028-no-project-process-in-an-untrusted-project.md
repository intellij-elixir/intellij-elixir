---
status: superseded by 0031
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# The plugin starts no process the project can change in a project the platform doesn't trust

> **Superseded by [ADR 0031](0031-no-project-process-in-an-untrusted-project.md).** Kept as a record of the earlier decision.

## Context and Problem Statement

The problem, step by step:

* When a project is opened from a location the IDE doesn't trust, the platform asks first: "Trust Project" or "Preview in Safe Mode". Its question says that the IDE "provides features that may execute potentially malicious code from this folder" (`platform/platform-api/resources/messages/IdeBundle.properties`, `platform/platform-impl/src/com/intellij/ide/trustedProjects/TrustedProjectsDialog.kt`).
* Many of the plugin's processes run code or config that the project's files control:
  * `mix` evaluates the project's `mix.exs`, so the deps check (`mix deps`), Credo (`mix credo`), Dialyzer (`mix dialyzer`) and the formatter (`mix format`) all run project code;
  * a tool manager reads the project's config, which can set variables;
  * a run configuration starts the project's own code.
* Some of them start without a user action. The deps check runs `mix deps` when the project opens and again whenever its dependencies or its SDK Model change (`src/org/elixir_lang/mix/DepsCheckerService.kt`, `mix/PackageManager.kt`), and the tool manager scans run in the background.
* The platform's own features check trust before they run such a process. One that would start by itself is skipped in an untrusted project: language servers (`platform/lsp-impl/src/impl/LspClientManagerImpl.kt`), build-tool auto-import (`platform/external-system-impl/.../autoimport/ProjectAware.kt`) and startup run configurations (`platform/execution-impl/.../startup/ProjectStartupRunner.kt`). One the user starts asks the trust question first (`ExternalSystemTrustedProjectDialog.confirmLoadingUntrustedProject`, before a build-tool refresh or run). Git refuses every command in safe mode (`plugins/git4idea/src/git4idea/commands/GitHandler.java`).
* The plugin checks trust nowhere, so a project previewed in safe mode still has its `mix.exs` evaluated when it opens.

This concerns every place the plugin starts a process, and the features that start one by themselves. When may the plugin start a process whose behaviour the project's files can change?

## Considered Options

* No such process starts in an untrusted project: one the plugin would start by itself is skipped, and one the user starts asks the platform's trust question first
* Only tool managers check trust, as ADR "A project uses at most one tool manager, chosen by the user, and adopting its environment is a second opt-in" requires
* No process checks trust

## Decision Outcome

Chosen option: "No such process starts in an untrusted project: one the plugin would start by itself is skipped, and one the user starts asks the platform's trust question first", because previewing a project in safe mode then runs none of its code through the plugin, as the platform's question promises, and the plugin follows the same rule as the platform's own features.

* A process whose behaviour the project's files can change starts only in a project the platform trusts (`TrustedProjects.isProjectTrusted`). That covers everything that runs `mix`, `elixir`, `erl`, `iex` or a tool manager in the project's folders or with its config, and Credo, Dialyzer and the formatter through them.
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

### Confirmation

Tests assert that, in an untrusted project:

* opening it starts no process (no deps check and no tool manager scan);
* a run configuration, Reformat Code and Credo's inspection each ask the trust question, and start nothing when it is declined.

Review rejects a process start that doesn't go through the one trust check.

### More Information

The platform's checks are in `TrustedProjects.isProjectTrusted` (`platform/platform-impl/src/com/intellij/ide/trustedProjects/TrustedProjects.kt`) and `ExternalSystemTrustedProjectDialog.confirmLoadingUntrustedProject`, read at `idea/261.27258.48`. At `d6f13f90fc` the plugin has no call to either.
