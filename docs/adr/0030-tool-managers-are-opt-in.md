---
status: accepted
date: 2026-12-26
decision-makers: the plugin's maintainers
---

# A project uses at most one tool manager, chosen by the user, and adopting its environment is a second opt-in

## What changed from 0027

* No tool manager is chosen until the user chooses. 0027 had None as the default, so a user who chose None looked the same as one who hadn't chosen yet, and was offered the tool manager again at each open. None is now a choice that ends the offers.
* The notice ends with "Don't ask again", which stops it. 0027 ended it with "Not now", which left no way to stop it.
* A version that the user's global config sets counts for the offer, as a parent folder's does, because the tool manager uses it for the project too.
* The tool manager's own trust command runs when the user clicks to trust a config, also before a tool manager is chosen. 0027 allowed only the detection and the pin listing before the choice, which ruled it out.
* A tool manager can be chosen in Project Structure's add, which saves the choice once the module is in the project, and in the status bar's SDK popup. 0027 had Project Structure's add show the opt-ins disabled.
* The SDK Model chooser preselects "Use \<tool>" only where the pinned versions are installed, because an SDK Model can't be made from an install that isn't there.

## Context and Problem Statement

The problem, step by step:

* A tool manager such as mise reads a config file in the project's folders, such as `mise.toml`, that pins the Elixir and Erlang installs (SDK Sources) a folder uses, and can set environment variables for the folder.
* The plugin can ask a tool manager for its pins, to offer SDK Models (the IDE's records of SDK Sources) and to check the configured ones against them (`src/org/elixir_lang/tool_manager/ToolManagerSdkChecker.kt`). Asking runs the tool manager's executable in the project's folders, where it reads the project's config. Detecting that a tool manager is installed starts nothing: the plugin looks for its program on the `PATH`.
* The plugin can also apply a tool manager's environment to the processes it starts (`ToolManagerProcessEnvironment.kt`, and the JPS build through `jps-shared/src/org/elixir_lang/jps/shared/tool_manager/`):
  * run configurations;
  * builds;
  * the formatter;
  * Credo;
  * Dialyzer;
  * Mix tasks;
  * the deps check.
* The platform asks once whether to trust a project opened from an unknown location ("Trust Project" or "Preview in Safe Mode"), and its own features that run project-influenced tools do so only in a trusted project: git (`plugins/git4idea/src/git4idea/commands/GitHandler.java`), language servers (`platform/lsp-impl/src/impl/LspClientManagerImpl.kt`), build-tool import (`platform/external-system-impl/.../autoimport/ProjectAware.kt`) and startup run configurations (`platform/execution-impl/.../startup/ProjectStartupRunner.kt`).
* Those variables come from the project's configuration, so applying them puts whatever that configuration sets into every one of those processes, which is a security concern.
* So using a tool manager wherever a project has pins set up would configure the project's SDK Models from those pins, and apply the project's variables to the plugin's processes, without the user asking for either. A project having pins set up is not the user choosing them for the IDE.

mise is the first tool manager the plugin supports, so how another is added is decided here too. Two can read the same config file and still answer differently: asdf reads only `.tool-versions`, while mise reads `.tool-versions`, its own `mise.toml` (which overrides `.tool-versions` in the same folder) and its parent folders' configs, and each installs into its own folders. So where both are installed, which one a project uses can't be worked out from the files.

This concerns the Tool Managers settings page, the SDK Model chooser's opt-ins, every process the plugin starts, and the code that adds a tool manager. When does the plugin use a tool manager, and when its environment?

## Considered Options

* One tool manager per project, chosen by the user and none until they choose, each detected one offered with a notice and a chooser row, and adopting its environment a second opt-in
* As above, but several tool managers may be on at once, in an order the user sets, the first that answers winning
* As above, but with no setting: every detected tool manager is read, and the user is asked whenever they disagree
* As above, but a detected tool manager is offered only in the SDK Model chooser
* As above, but the chooser alone reads the pins and offers them, with no notice
* As above, but a detected tool manager is only marked on the Tool Managers settings page
* As above, but whether to offer is decided by reading the config file's text, with no tool manager run before one is chosen
* As above, but offered wherever the project has a tool manager's config file, with no pins read before one is chosen
* The plugin sets up the project's SDK Model by itself where the choice is clear
* Only mise is supported, with no tool manager interface

## Decision Outcome

Chosen option: "One tool manager per project, chosen by the user and none until they choose, each detected one offered with a notice and a chooser row, and adopting its environment a second opt-in", because the plugin then configures SDK Models from one answer the user chose, even where two tool managers read the same file, it applies a project's environment only where the user has asked, it offers a tool manager only where that tool manager's own answer says the project pins Elixir and Erlang, a user whose project pins its SDK Sources is one click from using them, and another tool manager can be added without changing callers.

* Each project uses at most one tool manager, chosen per user and per project (`ToolManagerSettings`), and none until the user chooses. The plugin configures SDK Models from the chosen tool manager's pins, watches them for changes and checks the configured SDK Models against them, and does none of these with any other. It is chosen:
  * on Settings > Languages & Frameworks > Elixir > Tool Managers, "Tool manager for this project": None, or one of the installed tool managers. Nothing is selected there until the user has chosen; None is a choice too, and no tool manager is offered after it;
  * with a "Use \<tool>" row in the SDK Model chooser;
  * with the "Use \<tool>" row in the status bar's SDK popup;
  * by accepting the offer below.
* While the user hasn't chosen, and only in a project the platform trusts (`TrustedProjects.isProjectTrusted`), the plugin may run each tool manager only to detect that it is installed and to read the project's pins (`mise ls --current`), so that it can decide whether to offer it. It configures nothing from those pins and applies no environment. When the user clicks to trust a config that the tool manager refuses, the plugin also runs the tool manager's own trust command on it (`mise trust`). In a project opened in safe mode it runs no tool manager and makes no offer.
* While the user hasn't chosen, each installed tool manager whose pins for the project, from its own config, a parent folder's or the user's global one, set up Elixir and Erlang is offered:
  * a notice when the project opens that names the pins, such as "mise specifies Elixir 1.20.4 and Erlang 29.0.6 for this project." (or "mise and asdf specify ..."). For a tool manager with an environment, its first action is "Use \<tool> with its environment" and its second "Use \<tool>". A tool manager with no environment has only "Use \<tool>". The notice ends with "Don't ask again". Where the project has no Elixir SDK Model, these actions go on its "no Elixir SDK" notice instead, ahead of "Choose Elixir SDK...";
  * a "Use \<tool>" entry, naming the pins, for each pinned row in the SDK Model chooser, preselected where the pinned versions are installed.

  Choosing one makes it this project's tool manager for this user, then configures the SDK Models from its pins ("Configure from \<tool>"). Only "Use \<tool> with its environment", or the environment's own box, turns its environment on. "Don't ask again" stops the notice for this user in this project, and nothing else: the chooser and the "no Elixir SDK" notice still offer the tool manager. Closed any other way, the notice offers again the next time the project opens.
* A tool manager's environment is a separate opt-in ("Use mise's environment for Mix and the build" on the page and in the chooser, or the notice's first action), applied only while that tool manager is the project's choice (`ToolManagerSettingsState.appliesEnvironment`). Only a tool manager that sets project variables has one; asdf sets none.
* Each opt-in changes only when the user's choice is committed:
  * a control shows the current setting;
  * choosing None, or unticking the environment, turns it off;
  * a choice made while adding a module is saved once the module is in the project, so cancelling Project Structure saves nothing.
* The choices are saved per user in the project's workspace file, not in the shared `.idea`, since applying an environment fails every launch on a machine without that tool manager.
* Every tool manager implements `ElixirToolManager` and is listed in `BuiltInToolManagers` (`ToolManagerRegistry.kt`); one that applies an environment is also listed in `builtInToolManagerEnvironments` (`jps-shared/.../ToolManagerEnvironment.kt`), which the JPS build reads. Callers go through these and name no implementation. mise is the first implementation.
* This record doesn't decide which tool managers the plugin offers beyond mise; asdf is the example of a second one that reads the same config file.
* Finding installs on disk is not using a tool manager. The scan for Detected SDK Sources looks in a tool manager's install folders, as it does in other installers' folders, whether or not that tool manager is chosen.

### Consequences

* Good, because no SDK Model is configured from a tool manager's pins, and no project-set variable reaches a process, without the user's choice.
* Good, because the offer appears only where the tool manager itself says the project pins Elixir and Erlang, including pins it inherits from a parent folder or the user's global config.
* Good, because the plugin runs a tool manager before opt-in only where the user has already trusted the project, as the platform's own features do.
* Good, because a project's pins come from the one tool manager the user chose, even where two read the same config file.
* Good, because a second tool manager is one implementation and a registry entry.
* Bad, because a user whose project already pins its SDK Sources with mise still has to accept the offer once before the plugin uses those pins.
* Bad, because a project whose pins set up Elixir and Erlang shows one more notice each time it opens, until the user chooses a tool manager or None for it, or picks "Don't ask again".
* Bad, because in a trusted project the plugin runs the tool manager in the project's folders, where it reads the project's config, before the user has chosen one.

### Confirmation

Tests assert that:

* with no opt-in, no environment is applied to a process or to the JPS build (`tests/org/elixir_lang/tool_manager/ToolManagerProcessEnvironmentTest.kt`, `jps-builder/tests/org/elixir_lang/jps/builder/tool_manager/EnvironmentTest.java`);
* the environment opt-in applies nothing while its tool manager isn't the project's choice;
* Project Structure's add, with a "Use \<tool>" entry picked, saves the tool manager and the environment box's value on OK, and nothing on Cancel;
* while the user hasn't chosen, the only tool manager processes started are the detection, the pin listing and, on the user's click, the trust command, and no SDK Model is configured from the pins;
* in a project opened in safe mode, no tool manager process starts and no offer is made;
* the notice's "Use \<tool>" and the chooser's "Use \<tool>" entry make that tool manager the project's choice, and not its environment, only when picked, and the notice's "Use \<tool> with its environment" turns both on;
* with two tool managers detected, the notice and the chooser offer each, and once one is chosen the other is neither run nor offered;
* after "Don't ask again" the notice isn't shown in that project, and the chooser still offers the tool manager;
* after None is chosen no tool manager is offered.

Review rejects a site that configures SDK Models from a tool manager's pins, watches them or applies its environment, other than the project's chosen one's, a tool manager run while the user hasn't chosen other than the detection, the pin listing and the trust command on the user's click, or one that doesn't check the project is trusted, and a caller that names a tool manager's implementation outside the registries.

### More Information

2026-12-30: corrected how the plugin detects that a tool manager is installed. It looks for the program on the `PATH` (`isInstalled`, `src/org/elixir_lang/tool_manager/ElixirToolManager.kt`), where this record said that it ran `mise --version`.
