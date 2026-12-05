---
status: accepted
date: 2026-12-05
decision-makers: the plugin's maintainers
---

# Every documentation link names a help topic, and one table maps topics to URLs

## Context and Problem Statement

The problem, step by step:

* The plugin shows users links to read: its own documentation, and upstream pages such as Elixir's on hexdocs.
* Each link today is a URL written where it is shown:
  * Help > IntelliJ Elixir Help builds the README's URL itself (`src/org/elixir_lang/action/HelpAction.kt`);
  * the Unicode security annotation links hexdocs' Unicode syntax page, with anchors (`annotator/unicode_security/UnicodeSecurityCheck.kt`);
  * two file-template descriptions link hexdocs' `ExUnit.Case` and ESpec pages (`resources/fileTemplates/internal/ExUnit.Case.exs.html`, `ESpec.exs.html`), although neither template is registered as an `internalFileTemplate`, so no Settings list shows them.
* So moving or restructuring a page means finding every site that names it, and a link that breaks shows nothing. The ESpec link answered 301, then 404, on 2026-11-30, and nothing noticed.
* The plugin's Settings pages give no help topic (`Configurable.getHelpTopic()` returns null). The platform then opens JetBrains' own help for the page's place, such as "Languages & Frameworks" (`HelpManagerImpl.getHelpUrl`, `platform/platform-impl/src/com/intellij/help/impl/HelpManagerImpl.java`), which says nothing about Elixir.
* The README link names a version tag. Help > IntelliJ Elixir Help opens `blob/v<version>/README.md` (`HelpAction.kt`), but a local or CI test build's version, such as `-dev+<metadata>` or `-pre+<metadata>` (`build.gradle.kts`), has no tag, so the link is dead on those builds.
* The platform has a place for this. A plugin's `WebHelpProvider` (EP `com.intellij.webHelpProvider`, `platform/platform-api/src/com/intellij/openapi/help/WebHelpProvider.java`) is handed every help topic id that starts with the plugin's id and a dot, `org.elixir_lang.`, and returns the URL the IDE opens. Settings pages, dialogs and `HelpManager.invokeHelp` all go through it.

This concerns every place the plugin shows a user a URL to read as documentation, its own or upstream's. Where are documentation URLs held, so that moving a page is one edit and every link opens a page that exists?

## Considered Options

* One `WebHelpProvider` holds the only table from help topic to URL, and every link names a topic
* A plugin object of URL constants, which each site reads
* A properties bundle of URLs, which each site reads

## Decision Outcome

Chosen option: "One `WebHelpProvider` holds the only table from help topic to URL, and every link names a topic", because a moved page is then one edit in one table, and the platform's own help routes (a Settings page's ? button, a dialog's Help button) open the plugin's pages without a second mechanism.

* The plugin's one `WebHelpProvider` holds its only table from help topic (`org.elixir_lang.<topic>`) to URL. A feature names a topic, never a URL:
  * a Settings page returns its topic from `Configurable.getHelpTopic()`;
  * a dialog returns its topic from `DialogWrapper.getHelpId()`;
  * a notice, balloon or action calls `HelpManager.getInstance().invokeHelp(topic)`;
  * HTML that must carry an `href`, such as an annotation's tooltip, reads the URL for its topic from the same provider, so no second table exists.
* This covers every URL shown to a user to read as documentation, the plugin's and upstream's alike. A link to report an issue, and a developer message naming a source file, are not documentation.
* Every Settings page the plugin owns has a topic, which opens that page's section of the README. A dialog that shows such a page, such as the small IDEs' SDKs page in its own dialog, shows the same Help button and opens the same section. Pages the platform draws for the plugin (a run configuration, a facet, an SDK type, a module tab) keep the platform's help, which describes the platform's own UI.
* The README is read at the release's own tag, `v<version>`, which exists for every tagged build, pre-releases included. A version with `+` build metadata, which every local and CI test build has, reads `main`. This is decided once, in the provider.
* Where no topic can reach the text, because the platform reads it itself with no plugin code in between, the URL is written in the text. A file-template description is one such place (`FileTemplatesLoader`). It is the only exception: wherever plugin code shows the link, the link names a topic.

### Consequences

* Good, because moving or restructuring a page is one edit, and a test over the one table can check every link it holds.
* Good, because the ? button on the plugin's Settings pages opens the plugin's own documentation, not JetBrains' page for the menu it sits in.
* Good, because Help opens a README that exists on every build: the release's tag, or `main` for a test build.
* Bad, because a URL written where no topic can reach is outside the table, so moving its page means finding it, and a test over the table doesn't check it.

### Confirmation

`HelpTopicTest` asserts the README's ref for both version shapes: a tagged version opens `v<version>`, and a version with `+` metadata opens `main`. Tests assert that each of the plugin's Settings pages returns a topic the table maps.

Review rejects a documentation URL opened, linked or written anywhere but the table, except in text the platform reads itself, where no topic can reach.

### More Information

`WebHelpProvider` and `HelpManagerImpl` read at `idea/261.27258.48`. `HelpManagerImpl.getHelpUrl` asks each provider whose prefix the id starts with, then falls back to JetBrains' help (`ExternalProductResourceUrls.getHelpPageUrl`). Tagged builds are made with `pluginVersionOverride` set to the tag without its `v` (`.github/workflows/tag.yml`).
