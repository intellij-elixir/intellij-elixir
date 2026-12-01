---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# One owner per decision: every question the plugin answers is decided in one place

## Context and Problem Statement

Many features ask the same questions: what a name refers to, whether a call declares a function, what a macro means, which module a file belongs to, whether a module's SDK Model works. Completion, Go to Declaration, Find Usages, highlighting, inspections, documentation, the notices and the status-bar widget each grew their own way of answering them. Copies of one answer drift apart: features disagree about the same code, a fix lands in one copy and not the others, and every new feature adds another copy. This concerns all of the plugin's code. Where is each question answered?

## Considered Options

* One owner decides each question; every consumer reads its answer
* Each feature decides for itself

## Decision Outcome

Chosen option: "One owner decides each question; every consumer reads its answer", because consumers that read one answer can't disagree, and a fix in the owner reaches every feature at once.

* Each question the plugin answers has one owner. For example, `CandidateSource` answers which declarations a name can mean, `AtomName.of` gives a name's identity, and one service decides each SDK Model condition.
* Every consumer reads the owner's answer and never works it out again, in whole or in part, not even as a shortcut.
* A new consumer reads the existing owner. A second site found deciding the same thing is moved onto the owner, not kept alongside it.
* Where consumers need the answer differently (cheaply on a hot path such as completion, while indices are being built, or in full), the owner provides it in each form, and the core decision is still made once. A cheaper or earlier form may know less, answering "unknown", but never answers differently.
* Choosing the form is itself one decision. Each consumer declares once what it is and what it can accept (for example, whether an uncertain answer is worth showing). One shared policy turns that, and the IDE's state (indices being built, the EDT, settings), into the form, for every owner. Owners implement their forms; neither owners nor consumers choose between them.
* An owner's public entry point asks the shared policy for the form, then branches on it where the forms differ, or returns "unknown" early where a path isn't available in the current mode (never a "no"). So an owner implements forms but never decides which one runs, and choosing the form adds nothing to its own complexity.
* The owner's answer has one type. No consumer re-declares it under another name.
* Where several surfaces report the same answer to the user, they say it in the same words, with the same links.

### Consequences

* Good, because each question is answered in one place, which also serves each consumer's needs (such as a cheap answer for hot paths, or one while indices are being built), so the plugin gives one answer everywhere and a behaviour is checked where it is decided.
* Bad, because a mistake in an owner reaches every feature at once, where a mistake in a copy would reach one, so an owner's changes are tested through every consumer.

### Confirmation

Review rejects a second site that decides what an owner already decides, and moves an existing one onto the owner when its code is next changed. Each owner has its own tests; a consumer's tests go through the owner rather than stubbing a second answer.
