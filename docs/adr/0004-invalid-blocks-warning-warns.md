---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# Invalid issues block; warning issues only warn

## Context and Problem Statement

A problem the plugin detects is either **invalid**, where the action that depends on it cannot work, or a **warning**, where it may still work but carries a risk. "No Elixir SDK" is invalid: nothing that needs an SDK Model can run. "OTP mismatch" (an Elixir built for one OTP major on another) is a warning: most things still work. Treating a warning as invalid stops work that could have succeeded; treating an invalid issue as a warning lets the user walk into a failure. This concerns every check the plugin makes and every action it refuses: runs, builds, inspections, saving settings. When does a problem stop the user?

## Considered Options

* Invalid issues block; warning issues only warn
* Warning issues also block, until the user dismisses them

## Decision Outcome

Chosen option: "Invalid issues block; warning issues only warn", because the user is stopped only where the action could not have worked, and is still told about everything else.

* Each issue the plugin detects is classed as invalid or warning.
* An invalid issue blocks the actions that depend on it, and only those, saying why with a link to fix it.
* A warning issue is shown (a notification, the page's own warning) and never blocks anything.

### Consequences

* Good, because users aren't stopped from work that could succeed.
* Bad, because a user who ignores a warning can hit a failure later, so a warning has to say what may go wrong.

### Confirmation

Review checks that a new check classes its issue as invalid or warning, and that only invalid issues block. Tests assert that an action runs despite a warning issue, and that an invalid issue blocks only the actions that depend on it.
