# Architecture Decision Records

This folder records decisions that shape how the plugin works and that the code alone can't explain: why it does something one way when other ways were possible. Each record is one Markdown file in the [MADR](https://adr.github.io/madr/) minimal format, from [`template.md`](template.md).

## When to write one

Write an ADR when a change makes a choice that a later developer would otherwise have to rediscover or might undo by accident:

* a choice between real options with lasting consequences (where data is stored, which component decides something, what the user is or isn't asked);
* a rule that many places must follow (one owner for a decision, no dialog without a click);
* a platform limit the design works around.

Don't write one for a bug fix, a refactor that changes no behaviour, or a choice the code makes plain.

## How

1. Copy `template.md` to `NNNN-short-title.md`, where `NNNN` is the next free number. Take it at your PR's last rebase, so two PRs don't claim the same number.
2. Fill in every section. State the decision so a reader can check the code against it, and cite the code or platform source the context rests on. The record must stand on its own: it lives in a public repository, so it names no internal plans, tickets or people.
3. Add the ADR with `status: accepted` and the date of the commit that adds it, once the decision is agreed, and add its row to the index. The open pull request is the proposal: the ADR is reviewed there, and a pull request is merged as reviewed, with no commit added afterwards. An ADR may land before the code fully follows it; its Confirmation says how compliance is checked as the code catches up. A pull request that changes a landed ADR's decision adds the ADR that supersedes it (step 5).
4. Write it as MADR does (its template and guidance: https://adr.github.io/madr/): impersonal, in the present tense, stating facts, forces and reasons.
   * **Context and Problem Statement:** a few sentences on the situation and the forces in play, naming the components the decision covers, ending in the question it answers. Who said what is not context.
   * **Considered Options:** only options that were really weighed.
   * **Decision Outcome:** `Chosen option: "...", because ...`, with a reason, not an attribution, then the rules, stated so the code can be checked against them.
   * **Consequences:** `Good, because ...` and `Bad, because ...`.
   * **Confirmation:** how a review or a test shows the code follows it.
   * Who decided goes in the front matter's `decision-makers`; sources and links go in **More Information**.
5. When an accepted ADR's decision changes, write a new ADR that supersedes it. The decision has changed when code that followed the old text could now be rejected, or code that was rejected could now be accepted.
   * The new one starts with a **What changed from NNNN** section: what differs, and why.
   * In the old one, set the status to `superseded by NNNN`, in the record and in the index, and put this line under its title: `> **Superseded by [ADR NNNN](NNNN-short-title.md).** Kept as a record of the earlier decision.` Leave the rest as it was.

   Any other change, such as an example that has gone out of date, is made in place, with a dated line under **More Information** saying what changed. A typo or a broken link needs no such line.

## Index

| ADR | Read before you... | Title | Status |
|---|---|---|---|
| [0001](0001-modal-dialogs-only-after-a-priming-action.md) | open a dialog | A modal dialog opens only after a user action that primes the user to expect one | accepted |
| [0002](0002-offer-never-choose-for-the-user.md) | add a choice for the user | The plugin offers, and never chooses for the user | accepted |
| [0003](0003-one-owner-per-decision.md) | add code that answers a question another feature also asks | One owner per decision: every question the plugin answers is decided in one place | accepted |
| [0004](0004-invalid-blocks-warning-warns.md) | refuse or block an action | Invalid issues block; warning issues only warn | accepted |
| [0005](0005-platform-controls-one-flow-everywhere.md) | build a control or a flow | Use the platform's controls, and one flow on every route and IDE | accepted |
| [0006](0006-test-paths-off-screen-smoke-routes-on-screen.md) | write a feature's test | Every path is tested without the screen; the screen proves each route works | accepted |
| [0007](0007-every-setting-has-a-deliberate-scope.md) | add or move a setting | Every setting has a deliberate scope | accepted |
| [0008](0008-elixir-sdk-saved-only-with-its-erlang.md) | touch how SDK Models are created, or their pages | An Elixir SDK Model is saved only with its Erlang SDK Model, chosen on the Elixir SDK Model's own page | accepted |
| [0009](0009-top-level-mix-project-owns-the-sdk.md) | touch where an SDK Model is set | The top-level Mix project owns the Elixir SDK Model; its apps share it | accepted |
| [0010](0010-each-mix-app-is-its-own-module.md) | change modules, dependencies or resolve scopes | Each Mix app is its own IDE module, so code intelligence sees only what it declares | accepted |
| [0011](0011-sdk-names-follow-and-renames-are-repaired.md) | change how an SDK Model is named, renamed or found by a project | SDK Model names the plugin made follow their SDK Model, and renames are repaired when a project opens | accepted |
| [0012](0012-the-answer-is-elixirs-or-mixs-own.md) | give any answer Elixir or Mix also gives | The plugin's answer is Elixir's or Mix's own | accepted |
| [0013](0013-what-code-declares-is-known-by-expanding-it-inside-the-ide.md) | change how code intelligence gets its answers | What code declares is known by expanding it as Elixir does, inside the IDE, without running it | accepted |
| [0014](0014-a-names-identity-is-the-atom-it-quotes-to.md) | compare, key or look up a name | A name's identity is the atom it quotes to, however it is spelled | accepted |
| [0015](0015-written-text-is-spelled-as-mix-format-writes-it.md) | write or show a name | Text the IDE writes is spelled as `mix format` writes it; text it shows uses the raw name | accepted |
| [0016](0016-release-differences-are-language-feature-windows.md) | handle something that differs between Elixir or OTP releases | Release differences are language-feature windows, and each file is read at its module's release | accepted |
| [0017](0017-unknown-is-named-and-only-suggestions-use-uncertain-answers.md) | handle an answer the plugin can't be sure of | What the plugin can't know is a named unknown; suggesting features may use an uncertain answer, precise features never do | accepted |
| [0018](0018-structure-enforces-a-rule-not-an-allow-list.md) | enforce a rule in code | Structure enforces a rule, not an allow list | accepted |
| [0019](0019-no-slow-work-under-a-lock-or-on-a-gesture.md) | do I/O, take a lock or add work to a gesture | No slow work under a lock or on a user's gesture | accepted |
| [0020](0020-oldest-platform-and-internal-apis-under-the-ceiling.md) | use a platform API | The plugin builds against its oldest supported platform, and uses an internal platform API only under the agreed ceiling, each behind one helper | accepted |
| [0021](0021-rename-never-breaks-code.md) | change rename or Find Usages | Rename never breaks code: it rewrites what keeps every call working, or refuses and says why | accepted |
| [0022](0022-module-copy-decided-once-by-purpose.md) | choose which copy of a module answers | Which copy of a module answers is decided once, by purpose, and a `.beam` and its source read the same | accepted |
| [0023](0023-a-declaration-is-never-marked-as-a-use.md) | add or change navigation for a kind of name | A declaration is never marked as a use, and each navigable kind uses the platform's Symbol API | accepted |
| [0024](0024-an-sdk-model-is-identified-by-its-source.md) | touch how an SDK Model is identified or a Source's version read | An SDK Model is identified by its SDK Source's home, with versions read from the Source's own files, on the project's own machine | accepted |
| [0025](0025-dependency-library-named-for-the-project-that-builds-it.md) | change how dependency libraries are named | A Mix dependency's library is named for the Mix project that builds it | accepted |
| [0026](0026-experimental-work-ships-behind-its-own-setting.md) | deliver risky or experimental work | Experimental work ships behind its own setting, off by default when its failure could break what users rely on | accepted |
| [0027](0027-tool-managers-are-opt-in.md) | touch tool managers | A project uses at most one tool manager, chosen by the user, and adopting its environment is a second opt-in | superseded by 0030 |
| [0028](0028-no-project-process-in-an-untrusted-project.md) | start a process | The plugin starts no process the project can change in a project the platform doesn't trust | superseded by 0031 |
| [0029](0029-documentation-links-name-a-help-topic.md) | link to documentation | Every documentation link names a help topic, and one table maps topics to URLs | accepted |
| [0030](0030-tool-managers-are-opt-in.md) | touch tool managers | A project uses at most one tool manager, chosen by the user, and adopting its environment is a second opt-in | accepted |
| [0031](0031-no-project-process-in-an-untrusted-project.md) | start a process | The plugin starts no process the project can change in a project the platform doesn't trust | accepted |
