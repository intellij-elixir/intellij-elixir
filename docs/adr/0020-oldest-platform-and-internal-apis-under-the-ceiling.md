---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# The plugin builds against its oldest supported platform, and uses an internal platform API only under the agreed ceiling, each behind one helper

## Context and Problem Statement

The first problem, step by step:

* The plugin supports a range of IDE builds, from `pluginSinceBuild` (`261.27258.48`, 2026.1) up.
* It is compiled against one platform, `gradle.properties`' `platformVersion`.
* `buildPlugin`, which releases run, takes no platform override, so that platform is the one every release ships from.
* A newer platform has APIs that an older one lacks.
* So a release compiled against a platform newer than the oldest supported can call an API that the oldest supported IDE lacks, and fail there with `NoSuchMethodError`.

The newest platform is still the tempting choice, since CI already tests and verifies the plugin against platforms newer than the oldest (`.github/ci-versions.json`).

The second problem, step by step:

* The platform marks some of its APIs `@ApiStatus.Internal`.
* The Marketplace verifier reports every use of one.
* JetBrains have agreed to ignore exactly the plugin's current uses, and any other use blocks publishing. Those uses, listed in `.github/internal-api-usages-allowlist.txt`, are a ceiling on the plugin's internal API use.
* So the plugin can't use an internal API whenever it helps.

Nor can it use none, since three uses have no public equivalent:

* `BeamFileImpl` overrides `PsiCompiledElement.getCachedMirror`, without which the daemon never highlights a decompiled `.beam`;
* `BeamFileImpl` sets the code-insight context on that mirror;
* `JpsProjectLoadingManager` is the one way to wait for the JPS model before changing module or SDK Model configuration at startup.

This concerns:

* the build;
* every platform API the plugin calls;
* `.github/internal-api-usages-allowlist.txt`.

Which platform does the plugin build against, so that no supported IDE lacks an API it calls, and when may it use an internal API, so that publishing is never blocked?

## Considered Options

* The oldest supported platform, and internal APIs only under the agreed ceiling, each behind one helper
* The newest platform
* No internal API at all

## Decision Outcome

Chosen option: "The oldest supported platform, and internal APIs only under the agreed ceiling, each behind one helper", because the build then can't use an API the oldest supported IDE lacks, and it keeps the features that have no public API without risking publication.

* `platformVersion` is the oldest supported platform, the one `pluginSinceBuild` and `ci-versions.json`'s `minimumSupported` name, and the three move together. A newer platform is used only by override, for local development or a CI leg.
* Every platform API the plugin calls exists at that platform. Its source is read at the matching `idea/<version>` tag, not at master.
* An `@ApiStatus.Internal` API is used only if it is on `.github/internal-api-usages-allowlist.txt`, and only through its one helper (for example `src/org/elixir_lang/util/JpsProjectModel.kt`'s `awaitJpsProjectLoaded`). The list names each call site, so a second call site of an approved API also blocks publishing. The allowlist is a list of names because no structure can enforce the ceiling, the last resort "Structure enforces a rule, not an allow list" allows.
* A new entry is added only in absolutely exceptional circumstances:
  * no public alternative exists in the platform source;
  * the maintainers agree;
  * JetBrains agree before it ships.

  Otherwise the plugin uses a public API or asks the platform for one.
* Removing an internal use is preferred to keeping it. Its helper is the one place to change when a public replacement ships at the oldest supported platform.

### Consequences

* Good, because no build uses an API the oldest supported IDE lacks, and an unapproved internal use is caught at the pull request rather than at publishing.
* Bad, because an API that is newer than the oldest supported platform can't be used until the range moves up.
* Bad, because a feature that needs an internal API with no public equivalent waits for JetBrains.

### Confirmation

CI compiles and tests against the oldest supported platform and verifies against every declared version. `.github/scripts/check-internal-api-usages.js` fails a verification leg on any internal use not on the list. Review checks that a new platform call exists at the oldest supported platform's tag, and that an internal API is reached only through its helper.

### More Information

The IntelliJ Platform SDK docs say that "it is strongly recommended to build against the _lowest_ supported version to guarantee backwards-compatibility" (https://plugins.jetbrains.com/docs/intellij/build-number-ranges.html); releases have been built so since commit `b0f5ac0b54`. The platform's replacement for `JpsProjectLoadingManager`, `awaitSynchronizationWithJpsModel`, is itself internal and absent from 2026.1, so moving to it would relocate the finding, not remove it (see the KDoc on `awaitJpsProjectLoaded`; IJPL-249625, IJPL-241069). IJPL-252078 asks for `getCachedMirror` to become `@ApiStatus.OverrideOnly`.
