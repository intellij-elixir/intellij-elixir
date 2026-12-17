# Changelog fragments

A pull request does not edit `CHANGELOG.md`. It adds one file, by convention `changelog.d/<head branch>.md`
(a branch `fix/x` writes `changelog.d/fix/x.md`), holding its entry under the group it belongs to:

```markdown
### Bug Fixes

- **What the user sees, in one sentence.** Refs #123.

### Build / CI

- **A second change, in another group.**
```

After the pull request merges, the Fold changelog workflow writes the entry into `CHANGELOG.md` under
`## [Unreleased]`, linked to the pull request and its author, and deletes the file. Two open pull requests
therefore never edit the same lines.

## Format

- Each `### <group>` heading is one of the groups under `## [Unreleased]`: the `changelogGroups` in
  `gradle.properties`. The group decides whether users see the entry, as [CONTRIBUTING.md](../CONTRIBUTING.md#which-group)
  describes.
- Under a heading, write the entry as it reads in `CHANGELOG.md`, de-indented by two: a `-` item at the left
  margin, with nested items and continuation lines indented two spaces. Don't write the
  `- [#123](...) [@you](...)` line above it; the fold writes that.
- A heading may repeat, and each section is its own entry. A pull request in two groups writes two sections.
- A bare `#123` becomes a link to that issue, except inside backticks or the text of an existing link.
- Text before the first heading, a heading with nothing under it, and a line at the left margin that is not a
  `-` item are errors.

## Rules

- One fragment per pull request, added by it. A fragment already on `main` is folded and gone, so a pull
  request never edits or removes one.
- A fragment is a regular file, not a symbolic link. Nothing but `README.md` and `.md` fragments goes in this directory.
- The `no-changelog` label drops the requirement for a fragment. A fragment added under it is still checked.
- Check a fragment before pushing: `node .github/scripts/fold-changelog.js --check changelog.d/<name>.md --out /tmp/folded.md`
  folds it into `CHANGELOG.md` as the workflow would, and says why when it can't.
