---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# An SDK Model is identified by its SDK Source's home, with versions read from the Source's own files, on the project's own machine

## Context and Problem Statement

"SDK" names two things, so this ADR uses two terms. An **SDK Source** is an Elixir or Erlang install on disk, in its home folder. An **SDK Model** is the IDE's record of an SDK Source in its SDK table: a name, the Source's home, a version string, and for an Elixir SDK Model, the Erlang SDK Model it is paired with. One Elixir SDK Source can have several SDK Models, one for each Erlang it is paired with.

The plugin keeps having to answer three questions about SDK Models:

* whether two of them record the same SDK Source, so it neither duplicates one nor merges two;
* which SDK Model matches the Source a tool manager such as mise pins for a project;
* which Elixir and OTP version a Source is, for the OTP-mismatch warning, for naming and for what the language allows.

The easy answer to each is a version string, from the SDK Model, from the tool manager, or from running `elixir --version`. A version string gives wrong answers, though:

* two different SDK Sources can have exactly the same version string, such as one Erlang release installed both by mise and by a package manager, or one Elixir version built for several OTP majors;
* a tool manager's pin can name `latest` or `1.20` rather than a version, so its text can't be matched to an SDK Model's version string; only the Source it resolves to can.

An SDK Model's name doesn't identify its Source either, since the user can rename it. Running `elixir` also needs an `erl` on the path, and can't happen under a lock. A related question is which Sources a project may use at all, since a WSL project can use only those in its own distribution.

This concerns registering SDK Models (`src/org/elixir_lang/sdk/SdkRegistrar.kt`), reading a Source's versions (`sdk/SdkVersionsFiller.kt`, `sdk/SdkVersionsStore.kt`), matching a tool manager's pin (`tool_manager/ToolManagerSdkChecker.kt`), and which SDK Models a project is offered (`sdk/SdkEnvironment.kt`). What identifies the SDK Source an SDK Model records, where does a Source's version come from, and from which machine are Sources offered?

## Considered Options

* SDK Models identified by their Source's home, versions read from the Source's own files, Sources from the project's machine
* SDK Models identified by version: an Elixir SDK Model matched by its version string, its Erlang by OTP major
* Versions from running the Source's `elixir`, or from a tool manager's or the home scan's version string
* A picker for the WSL distribution a Source comes from

## Decision Outcome

Chosen option: "SDK Models identified by their Source's home, versions read from the Source's own files, Sources from the project's machine", because the Source's home is what runs, so one Source is never mistaken for another, and every version comes from one reading of the Source.

* An Elixir SDK Model is identified by its Elixir Source's home and its Erlang SDK Model's Source home, compared WSL-aware (`SdkRegistrar.findElixirSdkByVariant`). An SDK Model saved before the Erlang home was recorded is matched by its Erlang SDK Model's name. An Erlang SDK Model is identified by its Source's home.
* A tool manager pins an Elixir Source and an Erlang Source. An Elixir SDK Model matches the pin when its Elixir Source's home is the pinned Elixir's and its paired Erlang SDK Model's home is the pinned Erlang's, the same two homes that identify it. Either home differing is a mismatch, even when the versions are equal.
* A Source's versions come from its own files: Elixir's from `lib/elixir/ebin/elixir.app`, the OTP major it was built for from `System.build_info/0` in `Elixir.System.beam`, and Erlang's from `releases/<N>/OTP_VERSION`. The plugin never runs a Source's `elixir` or `erl` to learn a version. No SDK Model's version, shown or stored, comes from a tool manager's string.
* A Source's versions are read off the lock into one application-level store, keyed by the Source's home. A Source is read, and watched for changes to its version files, only while a project that uses it is open or opening, or while the SDK settings touch it, so a Source on a machine no open project uses is never touched. On WSL, reading a Source in a stopped distribution starts it. Every version the plugin reasons with comes from the store. The home scan's version only orders the Sources it finds.
* A project is offered SDK Models for Sources on its own machine, inferred from the project's path through the platform's Eel machine, and no picker asks which. Where either machine can't be determined, the SDK Model is shown and validation decides. WSL is supported with Eel on, the default.
* Pairing and naming are covered by the ADRs "An Elixir SDK Model is saved only with its Erlang SDK Model, chosen on the Elixir SDK Model's own page" and "SDK Model names the plugin made follow their SDK Model, and renames are repaired when a project opens".

### Consequences

* Good, because projects that pin different Sources of one version each get their own SDK Model, and every SDK Model of one Source shows the version read from that Source's files, so two of them can never disagree about it.

### Confirmation

Tests register two Elixir SDK Models for one Elixir Source, paired with Erlang Sources of one OTP major, and assert that there are two SDK Models. Tests switch a mise config between Sources of one Elixir version built for different OTPs, and assert that the SDK Model for the pinned Source is offered. Tests close the last project that uses a Source and assert that its home is no longer read or watched. Review rejects a version taken from a subprocess, a tool manager's string, an SDK Model's name or the scan, and an SDK Model looked up by name or version where its Source's home is known.

### More Information

`System.build_info/0` exists from Elixir 1.6. OTP's version scheme is in `system/doc/system_principles/versions.xml` (erlang/otp). The version store came with #4109.
