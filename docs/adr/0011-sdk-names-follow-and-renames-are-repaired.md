---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# SDK Model names the plugin made follow their SDK Model, and renames are repaired when a project opens

## Context and Problem Statement

"SDK" names two things: an **SDK Source** is an Elixir or Erlang install on disk, in its home folder, and an **SDK Model** is the IDE's record of an SDK Source in its SDK table, with a name, the Source's home, a version string and, for an Elixir SDK Model, the Erlang SDK Model it is paired with.

The plugin names a new Elixir SDK Model from its install and its Erlang, such as "mise Elixir 1.20.4-otp-29 (Erlang 29.0.6)". Re-pairing it, or moving its home, would leave the name stating the wrong Erlang or version. Projects refer to an SDK Model by its name and type (the platform's `SdkId`); a rename rewrites only open projects' references, so a closed project loses its SDK Model. An id can't replace the name, because the platform stores module and project SDKs by name, and the name is what lets a project shared through version control find a colleague's SDK Model of the same name. This concerns SDK Model naming on the SDK Model pages, the SDK table, and how a project's module, project or facet SDK Model reference is resolved at open. What happens to an SDK Model's name when what it describes changes, and to closed projects when an SDK Model is renamed?

## Considered Options

* A name the plugin made follows its SDK Model; one the user typed is left alone
* Never renamed, with the current versions shown beside the name, as PyCharm does
* Stable names from what rarely changes, as PyCharm does
* Never renamed, nothing added
* The new name offered under the field, applied by a click

## Decision Outcome

Chosen option: "A name the plugin made follows its SDK Model; one the user typed is left alone", because a name then never states the wrong Erlang, while a name the user chose is never overridden.

* An Elixir SDK Model the plugin names carries a marker in its plugin data. While it does, a re-pair or a home move updates its Name field on the page, visible before Apply, and the user can type over it. A name the user changes clears the marker, and the plugin never changes that name again. SDK Models saved before the marker existed keep their names.
* When a paired Erlang SDK Model's home moves to another version, each marked Elixir SDK Model paired with it is renamed for the new Erlang at Apply. The plugin's own Erlang page says so before Apply; for an Erlang SDK Model whose page belongs to another plugin, a notification after Apply names the SDK Models renamed.
* An edit changes the SDK Model in place, so every project using it gets the change. A second SDK Model on the same install comes from Add. (Asking at Apply, or always making a copy, were rejected.)
* The plugin records each rename on the machine, old name to new. When a project opens naming a missing SDK Model that the record says was renamed, its module, project or facet reference is pointed at the new name, and a notification says so. (A warning in the form instead, or as well, was rejected.)

### Consequences

* Good, because names stay true, and closed projects on the same machine keep their SDK Model.
* Bad, because a project shared through version control still names the old SDK Model on other machines, which a record on one machine can't repair.

### Confirmation

Tests re-pair a plugin-named SDK Model and assert its name follows before Apply, and that a typed name doesn't; rename an SDK Model, open a closed project that used it, and assert its reference now names the new SDK Model, with the notification.
