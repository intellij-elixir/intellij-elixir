---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# Experimental work ships behind its own setting, off by default when its failure could break what users rely on

## Context and Problem Statement

The problem, step by step:

* Some work changes how the plugin answers, rather than adding something beside it. For example, the plugin's code intelligence is moving from the old walk (`LegacyWalkSource` and the processors under `src/org/elixir_lang/psi/scope/`) to a port of Elixir's expander (`src/org/elixir_lang/expander/`).
* Work like that is delivered a piece at a time: features move over one by one, across many releases.
* Until it is finished, the new code can give different answers from the old one, and can have gaps.
* Everyone who updates the plugin gets each release. If each piece is on for everyone as it lands, every gap reaches every user, and the only way back is another release.
* Holding all the work back until it is finished means it gets no real use, so its gaps are found late.

So the plugin needs a way to land unfinished work in releases, to let the users who want it try it and report back, and to leave everyone else's experience as it was.

The work doesn't always run only where a feature asks for it. Other code can run it too: for the expander, the config readers (`src/org/elixir_lang/model/psi/config/KeyAtom.kt`) and route completion in `~p` (`src/org/elixir_lang/code_insight/completion/contributor/VerifiedRoute.kt`). A choice read only at the features would leave those running.

This concerns how risky or experimental work is delivered, the plugin's Experimental settings page, and every site that runs such work. How does unfinished work land in releases without its gaps reaching users who didn't ask for it?

## Considered Options

* Its own setting, off by default when its failure could break what users rely on, removed when the work replaces the old path
* The new work on by default, with a setting to turn it off
* No setting: each piece is on for everyone as it lands
* A registry key or a platform experimental-feature entry

## Decision Outcome

Chosen option: "Its own setting, off by default when its failure could break what users rely on, removed when the work replaces the old path", because a gap that could break existing features then reaches only the users who turned the work on, who can turn it off at once without a new release, while everyone else keeps what they had.

* Each piece of experimental work has one checkbox on Settings > Languages & Frameworks > Elixir > Experimental Settings (`src/org/elixir_lang/settings/ElixirExperimentalSettingsConfigurable.kt`). Its label says what it does, and is the name used everywhere else it is mentioned. For the expander, that is "Run the expander".
* Its default depends on what its failure would do. Work that changes how existing features answer, and so could break them, is off by default, as "Run the expander" is. Work whose failure breaks no existing feature may be on by default, as "Enable automatic Mix deps checking" is: a failed check leaves every feature working. Either way, the user can turn it off on the same page.
* One function reads the setting, and every site that may run the work asks it, not only the features. For the expander, that function is `expanderPathOn()` in `src/org/elixir_lang/declaration/Feature.kt`. With the setting off, the work doesn't run at all.
* An index may serve the work, and depend on the setting, only if both of these hold, so that its stored data always matches the setting:
  * its version includes the setting's value, so the platform rebuilds it at startup when the value differs from the one it was built with (`FileBasedIndexImpl.registerIndexer`). The layout keeps a raised base from ever colliding with a setting, and settings from colliding with each other:
    * where it can, the work's data has an index of its own, whose version is the base × 2, plus 1 while the setting is on, so a change rebuilds only that index;
    * where it must share an index, the version is the base shifted left by n bits, with one of the n low bits for each optional feature that uses the index, declared once beside the index;
  * changing the setting requests a rebuild of that index at once (`FileBasedIndex.requestRebuild`).

  With the setting off, such an index stores nothing for the work, so users who leave it off index nothing extra.
* Changing the setting takes effect without a restart: caches built from the old answers are dropped, and open editors are analysed again (`src/org/elixir_lang/declaration/ExpanderPathListener.kt`).
* Until the work replaces the old path, both paths keep working, and the tests run both. The old path's own answers get no new fixes; a fix to code shared by both reaches both.
* Once the work is proved, a release turns it on by default. When the old path is removed, the setting goes with it: every read of it, and its UI. It is never kept as a switch that turns finished work off.

### Consequences

* Good, because users never meet a gap that could break their features unless they turned the work on, and anyone can step back without waiting for a release.
* Good, because unfinished work still ships, so it gets real use before it is on for everyone.
* Bad, because until the old path is removed, both paths must be kept working and tested.
* Bad, because users who don't opt in keep the old path's known wrong answers until it is replaced.

### Confirmation

Tests assert each such setting's default, that turning it on changes only the work it guards, and that a change applies to open projects both ways (for the expander, `tests/org/elixir_lang/declaration/ExpanderFlagTest.kt` and `ExpanderPathToggleHeavyTest`). Tests turn each such setting on and off and assert that an index depending on it is rebuilt and answers accordingly. Review rejects a second reader of a setting, a site that runs the work without asking its reader, and an index that depends on a setting without both its version and a rebuild request following it. The change that removes an old path removes its setting in the same pull request.

### More Information

*2026-12-28*: the HEEx and literal-sigil injections are no longer an example, because their option was removed.
