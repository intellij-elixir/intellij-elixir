---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# Release differences are language-feature windows, and each file is read at its module's release

## Context and Problem Statement

The problem, step by step:

* The plugin supports a range of Elixir releases, each on several OTP releases.
* What Elixir does changes between them, for example:
  * which functions `import only: :sigils` admits;
  * how a repeated pattern variable is versioned;
  * which guard BIFs exist;
  * where grapheme clusters break;
  * whether an `fn` with no matching clause raises `FunctionClauseError`.
* So the same file can mean different things on different releases, and the plugin's code that differs by release has to know which release a file is read at.
* One project can hold modules on different SDK Models, so there is no project-wide release. The release is needed from any element by:
  * indexing;
  * quoting;
  * the expander.
* Each behaviour also has a boundary, the release where it changes, and every site that differs by it has to agree where that is.

The obvious ways of deciding which behaviour applies each fail:

* a version comparison where the behaviour differs states a boundary a second time, often at the wrong tag;
* an Elixir release standing in for an OTP change is wrong wherever the two don't move together;
* the JDK's `BreakIterator` matches no OTP release's clusters.

This concerns `language_level/` and every parser, quoting, annotator, spelling and expander rule that differs by release. How does code that differs by release know which behaviour applies to the file it reads?

## Considered Options

* One `ElixirLanguageFeature` window per difference, read through the language level each file resolves from its module
* A version comparison at each site that differs
* A type or field per release era
* An approximation in place of the release's own behaviour, as one of:
  * the JDK's `BreakIterator`;
  * ICU4J;
  * an Elixir release standing in for an OTP one.
* The release passed through `Quotable.quote()`, or held in a thread-local
* One answer for every release, with only the tests made version-aware

## Decision Outcome

Chosen option: "One `ElixirLanguageFeature` window per difference, read through the language level each file resolves from its module", because each boundary is then stated once, at the tag that introduced it, and every site that asks gets the same answer for the release the file is read at.

* Each behaviour that differs between releases is one `ElixirLanguageFeature` entry, and a behaviour that isn't one window is two entries. An entry is a half-open window of:
  * `sinceElixir`;
  * `removedInElixir`;
  * `sinceOtp`.
* An Elixir boundary is the first tag that shipped the change, pre-releases included. A behaviour that the OTP running Elixir decides is gated on `sinceOtp`, at that OTP's first tag. Each entry's KDoc cites the commit and its first release.
* Code outside `language_level/` asks `isSufficient`, or `ElixirLanguageLevelResolver.isAvailable` for an element. It never compares versions or keeps a type per era.
* A release's behaviour is ported, never approximated by a platform equivalent: OTP's grapheme clusters (`unicode_util/`) come from tables generated from each OTP tag.
* A file's language level is the Elixir and OTP of its module's Elixir SDK Model, resolved from any element and cached until the project's roots or the recorded SDK Source versions change. A file is read at its language level when it is:
  * parsed;
  * quoted;
  * checked;
  * expanded.
* With no module, no Elixir SDK Model or no recorded version, the level is `ElixirLanguageLevel.FALLBACK`: the newest Elixir any entry names, with OTP unknown. An unknown OTP counts as the newest.
* Tests choose a level through `ElixirLanguageLevelResolver.overrideLanguageLevel`, from the version the build exports. Production code never reads that version.

### Consequences

* Good, because there is one place where a boundary is:
  * stated;
  * cited;
  * corrected.
* Good, because modules on Elixir 1.13 and 1.20 in one project each get their own release's answer.
* Bad, because a file with no SDK Model is read as the newest release, so code written for an older one can be checked or quoted as the newest reads it until an SDK Model is set.
* Bad, because each difference has to be traced to the first tag that shipped it before it can be gated.

### Confirmation

`ElixirLanguageFeatureTest` pins each window as the last tag without the behaviour and the first with it. The test suite runs on every supported Elixir and OTP pair, each at its own level. Review rejects:

* a version comparison outside `language_level/`;
* a type per era;
* a platform stand-in for a release's behaviour.
