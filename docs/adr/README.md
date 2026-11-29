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
5. Never rewrite an accepted ADR's decision. When it changes, write a new ADR and set the old one's status, in the record and in the index, to `superseded by NNNN`. Fixing a typo or a broken link is fine.

## Index

| ADR | Read before you... | Title | Status |
|---|---|---|---|
