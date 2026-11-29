---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# Use the platform's controls, and one flow on every route and IDE

## Context and Problem Statement

The plugin runs on IntelliJ IDEA, which has Project Structure, and on the small IDEs (PyCharm, RubyMine and the like), which have neither Project Structure nor module SDKs and use facets. A project can be set up from File > Open, New Project, Project from Existing Sources, Get from Version Control, New Module and more, and an SDK Model can be changed from several places afterwards. Each route grew its own screens, and the plugin built its own versions of controls the platform already has. This concerns every setup route, every SDK Model screen and every control the plugin adds. How many ways are there to do one thing?

## Considered Options

* The platform's control where it has one, and one flow that every route and IDE uses
* A custom Erlang field grouping SDK Models and installs by OTP match, with separator lines
* Each route's own screens

## Decision Outcome

Chosen option: "The platform's control where it has one, and one flow that every route and IDE uses", because users learn one way and meet it everywhere, and a fix to the flow reaches every route.

* Where the platform has a control for the job (its SDK Model field, its notification balloon, its editor banner, its folder marks), the plugin uses it as it is, with its order and behaviour. A custom control needs a reason the platform's can't meet.
* One job has one flow. Every route that reaches it (each wizard, File > Open, a link in a notice) enters the same flow, on IntelliJ IDEA and the small IDEs alike. Where the IDEs differ only in where something is stored or shown, the flow is the same and only the store differs.
* A case that looks new is first checked against an existing flow it is the same as. A `mix.exs` that appears while the project is open is handled as opening the project would handle it.
* Every route a project is first set up by is covered, on both kinds of IDE, and so is every place an SDK Model is changed afterwards.

### Consequences

* Good, because the platform's controls already handle accessibility, themes and remote machines.
* Bad, because a platform control limits what can be shown: for example, the platform's SDK Model field can't show an indicator for all Erlang SDK Models that match the Elixir's OTP, so only one match is shown, by preselecting the most recent.

### Confirmation

Review asks for the platform control a custom one replaces, and why it can't serve. Each route has its own test, on IntelliJ IDEA and on a small IDE, through the same flow.
