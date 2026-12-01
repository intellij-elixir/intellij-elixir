---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# A modal dialog opens only after a user action that primes the user to expect one

## Context and Problem Statement

A modal dialog that opens by itself, such as an SDK Model chooser straight after a project opens, freezes the main window, and a user who isn't expecting it can miss it and think the IDE has hung. The platform's own "found something" cases ("Frameworks detected", the build tools' load offers) are notification balloons, and PyCharm asks about interpreters only from its own "Configure SDK Automatically" action, with an editor banner when none is set. This concerns every dialog the plugin opens, and the notifications, editor banners and status-bar widget that can lead to one. When may the plugin open a dialog?

## Considered Options

* A notice when the user didn't ask, and a dialog only from a control the user clicks
* A dialog right after open only, brought to the front, and notices for everything later
* Set the plugin's best guess without asking, with a balloon to change it

## Decision Outcome

Chosen option: "A notice when the user didn't ask, and a dialog only from a control the user clicks", because the user then meets every dialog by choice and is never left facing a frozen window.

* Work the user didn't ask for (opening a project, a file appearing, a check in the background) never opens a modal dialog. It tells the user through a notification balloon and, where a file is affected, the editor banner. Their links open the dialog.
* A dialog opens only from a control whose wording leads the user to expect one, such as "Choose Elixir SDK...".
* Feedback that fits in the form the user is already in goes there rather than in a dialog, such as a warning under a field or an SDK Model page's validation.
* A dialog is owned by the window the user acted in, so it opens centred over it and in front of it.

### Consequences

* Good, because the IDE never seems to freeze for no reason.
* Good, because the notice and the banner carry the same links, so the user has two chances to act.
* Bad, because a project that needs an SDK Model isn't set up until the user clicks.

### Confirmation

Tests open a project with no SDK Model and assert that no dialog opens, that a notification and the editor banner offer "Choose Elixir SDK...", and that its click opens the chooser over the project window.
