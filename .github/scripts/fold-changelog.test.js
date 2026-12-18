'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { execFileSync, spawnSync } = require('child_process');

// A hook or `git rebase --exec` exports GIT_DIR, which would send the fixture repositories' commits, branches
// and checkouts into the repository that is running the tests.
for (const name of Object.keys(process.env)) if (name.startsWith('GIT_')) delete process.env[name];

const SCRIPT = path.join(__dirname, 'fold-changelog.js');
const { isFragment, render, insert, fold, run, gitSource } = require('./fold-changelog.js');

const REPO = 'o/r';

const CHANGELOG = [
  '# Changelog',
  '',
  '## [Unreleased]',
  '',
  '### Enhancements',
  '',
  '- [#1](https://github.com/o/r/pull/1) [@a](https://github.com/a)',
  '  - Old enhancement.',
  '',
  '### Bug Fixes',
  '',
  '- [#2](https://github.com/o/r/pull/2) [@a](https://github.com/a)',
  '  - Old fix.',
  '',
  '## [1.0.0] - 2026-01-01',
  '',
  '### Bug Fixes',
  '',
  '- released',
  '',
].join('\n');

// The shape right after a release: every group empty, one blank line after each heading.
const POST_RELEASE = [
  '# Changelog',
  '',
  '## [Unreleased]',
  '',
  '### Breaking changes',
  '',
  '### Enhancements',
  '',
  '### Bug Fixes',
  '',
  '### Threading / Platform Hygiene',
  '',
  '### Build / CI',
  '',
  '## [24.0.1] - 2026-08-09',
  '',
  '### Enhancements',
  '',
  '- released',
  '',
].join('\n');

const fragment = (group, body) => `### ${group}\n\n- ${body}\n`;

function tempDir(t, prefix) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), prefix));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  return dir;
}

function writeTree(dir, files) {
  for (const [file, text] of Object.entries(files)) {
    fs.mkdirSync(path.dirname(path.join(dir, file)), { recursive: true });
    fs.writeFileSync(path.join(dir, file), text);
  }
}

const PULL = { number: 12, author: 'x' };
const foldOne = (raw, changelog = CHANGELOG) => fold(changelog, [{ path: 'changelog.d/f.md', raw, pull: PULL }], REPO);

test('a fragment is a .md file under changelog.d other than its README', () => {
  assert.equal(isFragment('changelog.d/x.md'), true);
  assert.equal(isFragment('changelog.d/fix/x.md'), true);
  assert.equal(isFragment('changelog.d/README.md'), false);
  assert.equal(isFragment('changelog.d/x.txt'), false);
  assert.equal(isFragment('docs/changelog.d/x.md'), false);
});

test('an entry links its pull request and author, and indents each item under them as a sibling', () => {
  assert.equal(
    render({ group: 'Bug Fixes', body: '- First.\n- Second.' }, PULL, REPO),
    '- [#12](https://github.com/o/r/pull/12) [@x](https://github.com/x)\n  - First.\n  - Second.',
  );
});

test('a nested item, a continuation line and a blank line inside an entry keep their shape', () => {
  assert.equal(
    render({ group: 'Bug Fixes', body: '- **A.**\n  - nested\n\n  > quoted\n- B.' }, PULL, REPO),
    '- [#12](https://github.com/o/r/pull/12) [@x](https://github.com/x)\n  - **A.**\n    - nested\n\n    > quoted\n  - B.',
  );
});

test('a bare #123 in the body becomes a link, and an existing link is left alone', () => {
  assert.equal(
    render({ group: 'Bug Fixes', body: '- Fixes #123, see [#4](https://x) and a/#5.' }, PULL, REPO).split('\n')[1],
    '  - Fixes [#123](https://github.com/o/r/issues/123), see [#4](https://x) and a/#5.',
  );
});

test('a #123 inside the text of an existing Markdown link is left alone, and one beside it still becomes a link', () => {
  const line = body => render({ group: 'Bug Fixes', body }, PULL, REPO).split('\n')[1];
  assert.equal(
    line('- See [issue #123](https://example.com/a#b) and #124.'),
    '  - See [issue #123](https://example.com/a#b) and [#124](https://github.com/o/r/issues/124).',
  );
  assert.equal(line('- [#4](https://x), then #5 and [about #6](https://y).'),
    '  - [#4](https://x), then [#5](https://github.com/o/r/issues/5) and [about #6](https://y).');
  assert.equal(line('- See [issue #123](https://example.com "a title") and #124.'),
    '  - See [issue #123](https://example.com "a title") and [#124](https://github.com/o/r/issues/124).');
});

test('a #123 inside a code span or fenced block stays literal, and one beside it still becomes a link', () => {
  const line = body => render({ group: 'Bug Fixes', body }, PULL, REPO).split('\n').slice(1).join('\n');
  assert.equal(line('- Reads `#123` and #124.'), '  - Reads `#123` and [#124](https://github.com/o/r/issues/124).');
  assert.equal(line('- Reads ``a `#123` b`` and #124.'), '  - Reads ``a `#123` b`` and [#124](https://github.com/o/r/issues/124).');
  assert.equal(line('- A:\n  ```\n  #123\n  ```\n  #124'), '  - A:\n    ```\n    #123\n    ```\n    [#124](https://github.com/o/r/issues/124)');
  assert.equal(line('- An unclosed ` tick and #124.'), '  - An unclosed ` tick and [#124](https://github.com/o/r/issues/124).');
});

test('a backslash-escaped backtick opens no code span, and a backtick inside a span is not an escape', () => {
  const line = body => render({ group: 'Bug Fixes', body }, PULL, REPO).split('\n')[1];
  assert.equal(line('- A literal \\` then `code #7 inside` and #8.'),
    '  - A literal \\` then `code #7 inside` and [#8](https://github.com/o/r/issues/8).');
  assert.equal(line('- A \\\\`code #7` and #8.'),
    '  - A \\\\`code #7` and [#8](https://github.com/o/r/issues/8).');
  assert.equal(line('- `a\\` #7'), '  - `a\\` [#7](https://github.com/o/r/issues/7)');
});

test('trailing spaces on a line of an entry are kept, and a line of only spaces becomes empty', () => {
  assert.equal(render({ group: 'Bug Fixes', body: '- First.  \n  Second.\n   \n  Third.' }, PULL, REPO).split('\n').slice(1).join('\n'),
    '  - First.  \n    Second.\n\n    Third.');
});

test('an entry goes to the top of its group, with no blank line before the next entry', () => {
  const out = insert(CHANGELOG, 'Bug Fixes', '- new');
  assert.match(out, /### Bug Fixes\n\n- new\n- \[#2\]/);
  assert.match(out, /## \[1\.0\.0\] - 2026-01-01\n\n### Bug Fixes\n\n- released/);
});

test('an entry in an empty group keeps a blank line before the next heading', () => {
  assert.match(insert(POST_RELEASE, 'Enhancements', '- new'), /### Enhancements\n\n- new\n\n### Bug Fixes\n/);
});

test('an entry in the last group keeps a blank line before the release heading', () => {
  assert.match(insert(POST_RELEASE, 'Build / CI', '- new'), /### Build \/ CI\n\n- new\n\n## \[24\.0\.1\]/);
});

test('a second entry in an empty group sits above the first, with no blank line between them', () => {
  const out = insert(insert(POST_RELEASE, 'Bug Fixes', '- a'), 'Bug Fixes', '- b');
  assert.match(out, /### Bug Fixes\n\n- b\n- a\n\n### Threading/);
});

test('a group missing under Unreleased fails rather than inventing a heading', () => {
  assert.throws(() => insert(CHANGELOG, 'Breaking changes', '- new'), /no '### Breaking changes' under \[Unreleased\]/);
});

test('fragments fold in merge order, so the latest merge sits at the top of its group', () => {
  const out = fold(CHANGELOG, [
    { path: 'changelog.d/a.md', raw: fragment('Bug Fixes', 'A.'), pull: { number: 10, author: 'x' } },
    { path: 'changelog.d/b.md', raw: fragment('Enhancements', 'B.'), pull: { number: 11, author: 'y' } },
    { path: 'changelog.d/fix/c.md', raw: fragment('Bug Fixes', 'C.'), pull: { number: 12, author: 'z' } },
  ], REPO);
  const fixes = out.slice(out.indexOf('### Bug Fixes'), out.indexOf('## [1.0.0]'));
  assert.ok(fixes.indexOf('[#12]') < fixes.indexOf('[#10]'), fixes);
  assert.ok(fixes.indexOf('[#10]') < fixes.indexOf('[#2]'), fixes);
  assert.match(out, /### Enhancements\n\n- \[#11\]/);
});

test('two sections fold into two groups, each entry linking the same pull request', () => {
  const out = foldOne('### Bug Fixes\n\n- Fix.\n\n### Enhancements\n\n- Feature.\n');
  assert.match(out, /### Enhancements\n\n- \[#12\]\(.*\) \[@x\]\(.*\)\n  - Feature\.\n- \[#1\]/);
  assert.match(out, /### Bug Fixes\n\n- \[#12\]\(.*\) \[@x\]\(.*\)\n  - Fix\.\n- \[#2\]/);
});

test('a repeated heading is a second entry in that group, in file order', () => {
  const out = foldOne('### Bug Fixes\n\n- First.\n\n### Bug Fixes\n\n- Second.\n');
  const fixes = out.slice(out.indexOf('### Bug Fixes'), out.indexOf('## [1.0.0]'));
  assert.equal(fixes.match(/\[#12\]/g).length, 2);
  assert.ok(fixes.indexOf('First.') < fixes.indexOf('Second.'), fixes);
  assert.ok(fixes.indexOf('Second.') < fixes.indexOf('[#2]'), fixes);
});

test('a fragment with text before its first heading fails naming its file', () => {
  assert.throws(() => foldOne('Some prose.\n\n### Bug Fixes\n\n- A.\n'), /^Error: changelog\.d\/f\.md: .*before the first '### <group>' heading/);
});

test('a fragment with no section fails naming its file', () => {
  assert.throws(() => foldOne('\n'), /^Error: changelog\.d\/f\.md: no '### <group>' section/);
});

test('an empty section fails naming its file', () => {
  assert.throws(() => foldOne('### Bug Fixes\n\n### Enhancements\n\n- A.\n'), /changelog\.d\/f\.md: '### Bug Fixes' has no entry/);
});

test('a section whose first line is not an item fails naming its file', () => {
  assert.throws(() => foldOne('### Bug Fixes\n\n  - indented\n'), /changelog\.d\/f\.md: .*must start with '- '/);
});

test('a column-0 line that is not an item fails naming its file', () => {
  assert.throws(() => foldOne('### Bug Fixes\n\n- A.\nplain prose\n'), /changelog\.d\/f\.md: 'plain prose' is neither/);
});

test('a heading that is not under Unreleased fails naming its file', () => {
  assert.throws(() => foldOne('### Breaking changes\n\n- A.\n'), /changelog\.d\/f\.md: .*no '### Breaking changes' under \[Unreleased\]/);
});

// A source over a fixed sequence of heads: each read of the head takes the next one.
function fakeSource(heads, snapshots) {
  let reads = 0;
  return {
    head: () => heads[Math.min(reads++, heads.length - 1)],
    snapshot: oid => snapshots[oid],
  };
}

const snap = (...pulls) => ({
  changelog: CHANGELOG,
  fragments: pulls.map(n => ({ path: `changelog.d/b${n}.md`, raw: fragment('Bug Fixes', `B${n}.`), pull: { number: n, author: 'x' } })),
});

function runWith(source, commit, options = {}) {
  const lines = [];
  const result = run({
    source, commit, repo: REPO, branch: 'main',
    log: line => lines.push(line), ...options,
  });
  return { result, lines };
}

test('one commit carries the folded CHANGELOG.md and every fragment deletion, against the head it read', () => {
  const inputs = [];
  const { result } = runWith(fakeSource(['h1'], { h1: snap(10, 11) }), input => { inputs.push(input); return 'c1'; });
  assert.deepEqual(result, { commit: 'c1', parent: 'h1' });
  const [input] = inputs;
  assert.equal(input.expectedHeadOid, 'h1');
  assert.deepEqual(input.branch, { repositoryNameWithOwner: REPO, branchName: 'main' });
  assert.equal(input.message.headline, 'docs(changelog): fold #10, #11 [skip ci]');
  assert.deepEqual(input.fileChanges.deletions, [{ path: 'changelog.d/b10.md' }, { path: 'changelog.d/b11.md' }]);
  const [addition] = input.fileChanges.additions;
  assert.equal(addition.path, 'CHANGELOG.md');
  assert.match(Buffer.from(addition.contents, 'base64').toString('utf8'), /### Bug Fixes\n\n- \[#11\]/);
});

test('with no fragment at the head nothing is committed', () => {
  const { result } = runWith(fakeSource(['h1'], { h1: snap() }), () => assert.fail('committed'));
  assert.equal(result, null);
});

test('a refusal after the head moved folds again from the new head and retries', () => {
  const inputs = [];
  const { result, lines } = runWith(fakeSource(['h1', 'h2'], { h1: snap(10), h2: snap(10, 11, 12) }), input => {
    inputs.push(input);
    if (inputs.length === 1) throw new Error('Expected branch to point to "h1" but it did not.');
    return 'c2';
  });
  assert.deepEqual(result, { commit: 'c2', parent: 'h2' });
  assert.equal(inputs[1].expectedHeadOid, 'h2');
  assert.equal(inputs[1].message.headline, 'docs(changelog): fold #10, #11, #12 [skip ci]');
  assert.ok(lines.some(l => /attempt 1: refused: Expected branch to point to "h1"/.test(l)), lines.join('\n'));
  assert.ok(lines.some(l => /attempt 2: committed c2/.test(l)), lines.join('\n'));
});

test('a refusal after the head moved to one with no fragment left commits nothing', () => {
  const { result } = runWith(fakeSource(['h1', 'h2'], { h1: snap(10), h2: snap() }), () => {
    throw new Error('stale');
  });
  assert.equal(result, null);
});

test('a refusal with the head unchanged fails with the refusal text', () => {
  assert.throws(
    () => runWith(fakeSource(['h1'], { h1: snap(10) }), () => { throw new Error('Repository rule violations found'); }),
    /refused with the head unchanged at h1: Repository rule violations found/,
  );
});

test('it gives up after five attempts', () => {
  const heads = ['h1', 'h2', 'h3', 'h4', 'h5', 'h6'];
  let commits = 0;
  assert.throws(
    () => runWith(fakeSource(heads, Object.fromEntries(heads.map(h => [h, snap(10)]))), () => {
      commits++;
      throw new Error('stale');
    }),
    /5 attempts/,
  );
  assert.equal(commits, 5);
});

function git(dir, ...args) {
  return execFileSync('git', args, { cwd: dir, encoding: 'utf8' }).trim();
}

const GIT_CONFIG = ['-c', 'user.name=t', '-c', 'user.email=t@example.invalid', '-c', 'commit.gpgsign=false',
  '-c', 'core.hooksPath=/dev/null'];

function commitAll(dir, message) {
  git(dir, 'add', '-A');
  git(dir, ...GIT_CONFIG, 'commit', '--quiet', '-m', message);
  return git(dir, 'rev-parse', 'HEAD');
}

test('in git, each fragment is credited to the first-parent commit that added it, oldest merge first', t => {
  const dir = tempDir(t, 'fold-git-');
  git(dir, 'init', '--quiet', '-b', 'main');
  writeTree(dir, { 'CHANGELOG.md': CHANGELOG, 'changelog.d/README.md': 'readme\n' });
  commitAll(dir, 'seed');

  git(dir, 'checkout', '--quiet', '-b', 'fix/one');
  writeTree(dir, { 'changelog.d/fix/one.md': fragment('Bug Fixes', 'One.') });
  commitAll(dir, 'one');
  git(dir, 'checkout', '--quiet', 'main');
  git(dir, ...GIT_CONFIG, 'merge', '--quiet', '--no-ff', '-m', 'merge one', 'fix/one');
  const mergeOne = git(dir, 'rev-parse', 'HEAD');

  writeTree(dir, { 'changelog.d/two.md': fragment('Enhancements', 'Two.') });
  const two = commitAll(dir, 'two, squashed');

  const asked = [];
  const source = gitSource({
    cwd: dir, ref: 'main', fetch: false,
    pullFor: sha => { asked.push(sha); return { number: sha === mergeOne ? 1 : 2, author: 'x' }; },
  });
  const snapshot = source.snapshot(source.head());
  assert.deepEqual(snapshot.fragments.map(f => [f.path, f.pull.number]), [['changelog.d/fix/one.md', 1], ['changelog.d/two.md', 2]]);
  assert.deepEqual(asked, [mergeOne, two]);
  assert.equal(snapshot.changelog, CHANGELOG);
});

function cli(t, files, pulls, flags = ['--dry-run'], env = {}) {
  const dir = tempDir(t, 'fold-cli-');
  writeTree(dir, { 'CHANGELOG.md': CHANGELOG, 'changelog.d/README.md': 'readme\n', ...files });
  const pullsFile = path.join(dir, 'pulls.json');
  fs.writeFileSync(pullsFile, JSON.stringify(pulls));
  // Only diff on the PATH: no gh or git, so the dry run can reach no network.
  const bin = path.join(dir, 'bin');
  fs.mkdirSync(bin);
  fs.symlinkSync(execFileSync('sh', ['-c', 'command -v diff'], { encoding: 'utf8' }).trim(), path.join(bin, 'diff'));
  return spawnSync(process.execPath, [SCRIPT, '--tree', dir, '--pulls', pullsFile, ...flags], {
    encoding: 'utf8',
    env: { PATH: bin, GITHUB_REPOSITORY: REPO, ...env },
  });
}

test('the offline dry run prints the Unreleased diff and the mutation, contents elided to its length', t => {
  const r = cli(t, { 'changelog.d/fix/x.md': fragment('Bug Fixes', 'X.') },
    [{ path: 'changelog.d/fix/x.md', number: 7, author: 'x' }]);
  assert.equal(r.status, 0, r.stderr);
  assert.match(r.stdout, /^\+- \[#7\]\(https:\/\/github\.com\/o\/r\/pull\/7\) \[@x\]/m);
  assert.match(r.stdout, /"headline": "docs\(changelog\): fold #7 \[skip ci\]"/);
  assert.match(r.stdout, /"contents": "<\d+ bytes of base64>"/);
  assert.match(r.stdout, /"path": "changelog\.d\/fix\/x\.md"/);
  assert.doesNotMatch(r.stdout, /changelog\.d\/README\.md/);
});

test('the offline dry run fails naming a fragment with no pull request', t => {
  const r = cli(t, { 'changelog.d/x.md': fragment('Bug Fixes', 'X.') }, []);
  assert.notEqual(r.status, 0);
  assert.match(r.stdout + r.stderr, /changelog\.d\/x\.md/);
});

test('a fixture tree is never committed: --tree without --dry-run fails before any call', t => {
  const r = cli(t, { 'changelog.d/x.md': fragment('Bug Fixes', 'X.') },
    [{ path: 'changelog.d/x.md', number: 7, author: 'x' }], []);
  assert.notEqual(r.status, 0);
  assert.match(r.stdout + r.stderr, /--tree needs --dry-run/);
});

test('a blank line and a quote inside an entry reach CHANGELOG.md as the fragment wrote them', () => {
  const out = foldOne('### Bug Fixes\n\n- **A.**\n\n  > quoted\n  more\n- B.\n');
  assert.match(out, /\n  - \*\*A\.\*\*\n\n    > quoted\n    more\n  - B\.\n/);
});

test('the offline dry run leaves nothing behind in the temp directory', t => {
  const tmp = tempDir(t, 'fold-tmp-');
  const r = cli(t, { 'changelog.d/x.md': fragment('Bug Fixes', 'X.') }, [{ path: 'changelog.d/x.md', number: 7, author: 'x' }],
    ['--dry-run'], { TMPDIR: tmp });
  assert.equal(r.status, 0, r.stderr);
  assert.deepEqual(fs.readdirSync(tmp), []);
});

test('the git fixtures ignore a GIT_DIR inherited from a hook', t => {
  const decoy = tempDir(t, 'fold-decoy-');
  git(decoy, 'init', '--quiet');
  const env = { ...process.env, GIT_DIR: path.join(decoy, '.git') };
  delete env.NODE_TEST_CONTEXT; // else the inner run reports to this one and runs no test
  const r = spawnSync(process.execPath, ['--test', '--test-name-pattern=in git, each fragment', __filename], { encoding: 'utf8', env });
  assert.equal(r.status, 0, r.stdout + r.stderr);
  assert.throws(() => git(decoy, 'rev-parse', '--verify', 'HEAD'), 'the decoy repository got no commit');
});

test('in git, a fragment whose name holds pathspec characters is credited to the commit that added it', t => {
  const dir = tempDir(t, 'fold-git-literal-');
  git(dir, 'init', '--quiet', '-b', 'main');
  writeTree(dir, { 'CHANGELOG.md': CHANGELOG, 'changelog.d/README.md': 'readme\n' });
  commitAll(dir, 'seed');
  writeTree(dir, { 'changelog.d/fix[1].md': fragment('Bug Fixes', 'Bracket.') });
  const bracket = commitAll(dir, 'bracket');
  writeTree(dir, { 'changelog.d/fix1.md': fragment('Bug Fixes', 'Plain.') });
  const plain = commitAll(dir, 'plain');

  const source = gitSource({
    cwd: dir, ref: 'main', fetch: false,
    pullFor: sha => ({ number: sha === bracket ? 1 : sha === plain ? 2 : 0, author: 'x' }),
  });
  const snapshot = source.snapshot(source.head());
  assert.deepEqual(snapshot.fragments.map(f => [f.path, f.pull.number]), [['changelog.d/fix[1].md', 1], ['changelog.d/fix1.md', 2]]);
});

test('a refusal of several lines is one annotation line holding all of them', t => {
  const dir = tempDir(t, 'fold-refusal-');
  git(dir, 'init', '--quiet', '-b', 'main');
  writeTree(dir, { 'CHANGELOG.md': CHANGELOG, 'changelog.d/x.md': fragment('Bug Fixes', 'X.') });
  commitAll(dir, 'seed');
  git(dir, 'remote', 'add', 'origin', dir);
  const bin = path.join(dir, '..', `${path.basename(dir)}-bin`);
  fs.mkdirSync(bin);
  t.after(() => fs.rmSync(bin, { recursive: true, force: true }));
  fs.writeFileSync(path.join(bin, 'gh'), [
    '#!/bin/sh',
    'if [ "$2" = graphql ]; then',
    "  printf 'Repository rule violations found\\n\\nCode scanning is waiting for results\\nChanges must be made through a pull request\\n' >&2",
    '  exit 1',
    'fi',
    `printf '[{"number":7,"merged_at":"2026-01-01T00:00:00Z","user":{"login":"x"}}]'`,
    '',
  ].join('\n'), { mode: 0o755 });
  const r = spawnSync(process.execPath, [SCRIPT], {
    cwd: dir, encoding: 'utf8',
    env: { PATH: `${bin}${path.delimiter}${process.env.PATH}`, GITHUB_REPOSITORY: REPO },
  });
  assert.equal(r.status, 1, r.stdout + r.stderr);
  const errors = r.stdout.split('\n').filter(line => line.startsWith('::error'));
  assert.equal(errors.length, 1, r.stdout);
  assert.match(errors[0], /Repository rule violations found; Code scanning is waiting for results; Changes must be made through a pull request$/);
});

const { addedEntries } = require('./fold-changelog.js');

const HEAD_LINE = '- [#9](https://github.com/o/r/pull/9) [@x](https://github.com/x)';
const NEW_ENTRY = `${HEAD_LINE}\n  - **New.**`;

test('addedEntries returns each entry the head adds, in head order, with its group and span', () => {
  const head = insert(insert(CHANGELOG, 'Bug Fixes', NEW_ENTRY), 'Enhancements', '- [#10](https://github.com/o/r/pull/10) [@x](https://github.com/x)\n  - **Two.**\n    more');
  const lines = head.split('\n');
  const entries = addedEntries(CHANGELOG, head);
  assert.deepEqual(entries.map(e => e.group), ['Enhancements', 'Bug Fixes']);
  assert.deepEqual(entries[0].lines, ['- [#10](https://github.com/o/r/pull/10) [@x](https://github.com/x)', '  - **Two.**', '    more']);
  assert.deepEqual(entries[1].lines, [HEAD_LINE, '  - **New.**']);
  for (const e of entries) assert.deepEqual(lines.slice(e.start, e.end), e.lines);
  assert.equal(lines[entries[1].end], '- [#2](https://github.com/o/r/pull/2) [@a](https://github.com/a)');
});

test('addedEntries leaves trailing blank lines outside the span', () => {
  const head = CHANGELOG.replace('  - Old fix.\n', '  - Old fix.\n\n- [#9](https://github.com/o/r/pull/9) [@x](https://github.com/x)\n  - **New.**\n\n');
  const [entry] = addedEntries(CHANGELOG, head);
  assert.deepEqual(entry.lines, [HEAD_LINE, '  - **New.**']);
  assert.equal(head.split('\n')[entry.end], '');
});

test('addedEntries gives the later occurrences of a head line the head repeats more often than the base', () => {
  const again = '- [#2](https://github.com/o/r/pull/2) [@a](https://github.com/a)\n  - **Again.**\n';
  const head = CHANGELOG.replace('  - Old fix.\n', `  - Old fix.\n${again}`);
  const entries = addedEntries(CHANGELOG, head);
  assert.equal(entries.length, 1);
  assert.deepEqual(entries[0].lines, ['- [#2](https://github.com/o/r/pull/2) [@a](https://github.com/a)', '  - **Again.**']);
  assert.ok(entries[0].start > head.split('\n').indexOf('  - Old fix.'));
});

test('addedEntries adds nothing for an edited body and counts a changed head line as added', () => {
  assert.deepEqual(addedEntries(CHANGELOG, CHANGELOG.replace('  - Old fix.', '  - Old fix, corrected.')), []);
  const changed = addedEntries(CHANGELOG, CHANGELOG.replace('[@a](https://github.com/a)\n  - Old fix.', '[@b](https://github.com/b)\n  - Old fix.'));
  assert.deepEqual(changed.map(e => e.lines[0]), ['- [#2](https://github.com/o/r/pull/2) [@b](https://github.com/b)']);
});

test('addedEntries ignores everything outside Unreleased', () => {
  assert.deepEqual(addedEntries(CHANGELOG, CHANGELOG.replace('- released', '- released\n- another release note')), []);
});

const added = filename => ({ filename, status: 'added' });

function checkPull(t, files, { base = CHANGELOG, head = CHANGELOG, require = true, branch = 'fix/x' } = {}) {
  const dir = tempDir(t, 'fold-check-pull-');
  writeTree(dir, {
    'files.jsonl': files.map(f => `${JSON.stringify(f)}\n`).join(''),
    'base.md': base,
    'head.md': head,
  });
  return spawnSync(process.execPath, [
    SCRIPT, '--check-pull', '--files', path.join(dir, 'files.jsonl'),
    '--base-changelog', path.join(dir, 'base.md'), '--changelog', path.join(dir, 'head.md'),
    ...(require ? ['--require'] : []),
  ], { encoding: 'utf8', env: { PATH: process.env.PATH, GITHUB_HEAD_REF: branch } });
}

const passes = (r, printed = '') => {
  assert.equal(r.status, 0, r.stderr);
  assert.equal(r.stdout.trim(), printed);
};
const refuses = (r, pattern) => {
  assert.equal(r.status, 1, r.stdout);
  assert.match(r.stderr, pattern);
};

test('--check-pull reads a file list of more than 30 lines whole', t => {
  const others = Array.from({ length: 40 }, (_, i) => ({ filename: `src/F${i}.kt`, status: 'modified' }));
  passes(checkPull(t, [...others, added('changelog.d/fix/x.md')]), 'changelog.d/fix/x.md');
});

test('--check-pull passes one added fragment and prints its path', t => {
  passes(checkPull(t, [{ filename: 'src/A.kt', status: 'modified' }, added('changelog.d/x.md')]), 'changelog.d/x.md');
});

test('--check-pull passes a fragment in the subdirectory a slashed branch name makes', t => {
  passes(checkPull(t, [added('changelog.d/fix/deep/x.md')]), 'changelog.d/fix/deep/x.md');
});

test('--check-pull passes the README being added or edited', t => {
  passes(checkPull(t, [added('changelog.d/README.md'), added('changelog.d/x.md')]), 'changelog.d/x.md');
  passes(checkPull(t, [{ filename: 'changelog.d/README.md', status: 'modified' }, added('changelog.d/x.md')]), 'changelog.d/x.md');
});

test('--check-pull with --require fails a pull request with no fragment, naming the file to add', t => {
  refuses(checkPull(t, [{ filename: 'src/A.kt', status: 'modified' }], { branch: 'fix/x' }), /add changelog\.d\/fix\/x\.md/);
});

test('--check-pull with --require fails an entry added to CHANGELOG.md, naming its head line', t => {
  const head = insert(CHANGELOG, 'Bug Fixes', NEW_ENTRY);
  refuses(checkPull(t, [added('changelog.d/x.md'), { filename: 'CHANGELOG.md', status: 'modified' }], { head }),
    /CHANGELOG\.md.*\[#9\]\(https:\/\/github\.com\/o\/r\/pull\/9\) \[@x\]/);
});

test('--check-pull with --require fails an entry with the PR-TBD placeholder too', t => {
  const head = insert(CHANGELOG, 'Bug Fixes', '- [#PR-TBD](https://github.com/o/r/pull/PR-TBD) [@x](https://github.com/x)\n  - **New.**');
  refuses(checkPull(t, [added('changelog.d/x.md'), { filename: 'CHANGELOG.md', status: 'modified' }], { head }), /PR-TBD/);
});

test('--check-pull with --require fails a changed head line', t => {
  const head = CHANGELOG.replace('[@a](https://github.com/a)\n  - Old fix.', '[@b](https://github.com/b)\n  - Old fix.');
  refuses(checkPull(t, [added('changelog.d/x.md'), { filename: 'CHANGELOG.md', status: 'modified' }], { head }), /\[@b\]/);
});

test('--check-pull with --require passes an edit to an existing entry body', t => {
  const head = CHANGELOG.replace('  - Old fix.', '  - Old fix, corrected.');
  passes(checkPull(t, [added('changelog.d/x.md'), { filename: 'CHANGELOG.md', status: 'modified' }], { head }), 'changelog.d/x.md');
});

test('--check-pull without --require passes a CHANGELOG.md change and no fragment, printing nothing', t => {
  const head = insert(CHANGELOG, 'Bug Fixes', NEW_ENTRY);
  passes(checkPull(t, [{ filename: 'CHANGELOG.md', status: 'modified' }], { head, require: false }));
});

test('--check-pull without --require still passes one added fragment', t => {
  passes(checkPull(t, [added('changelog.d/x.md')], { require: false }), 'changelog.d/x.md');
});

test('--check-pull fails a second added fragment', t => {
  refuses(checkPull(t, [added('changelog.d/a.md'), added('changelog.d/b.md')]), /more than one.*changelog\.d\/a\.md.*changelog\.d\/b\.md/);
});

test('--check-pull fails an existing fragment with any status but added', t => {
  for (const status of ['modified', 'renamed', 'removed', 'copied', 'changed', 'unchanged']) {
    refuses(checkPull(t, [added('changelog.d/new.md'), { filename: 'changelog.d/old.md', status }], { require: false }),
      /changelog\.d\/old\.md/);
  }
});

test('--check-pull fails a file under changelog.d that is not markdown, unless it is removed', t => {
  refuses(checkPull(t, [added('changelog.d/x.md'), added('changelog.d/notes.txt')]), /changelog\.d\/notes\.txt/);
  passes(checkPull(t, [added('changelog.d/x.md'), { filename: 'changelog.d/notes.txt', status: 'removed' }]), 'changelog.d/x.md');
});

function check(t, raw, { changelog = CHANGELOG, flags = [] } = {}) {
  const dir = tempDir(t, 'fold-check-');
  writeTree(dir, { 'fragment.md': raw, 'CHANGELOG.md': changelog });
  const r = spawnSync(process.execPath, [
    SCRIPT, '--check', path.join(dir, 'fragment.md'), '--changelog', path.join(dir, 'CHANGELOG.md'),
    '--out', path.join(dir, 'folded.md'), ...flags,
  ], { encoding: 'utf8', env: { PATH: process.env.PATH, GITHUB_REPOSITORY: REPO } });
  r.folded = fs.existsSync(path.join(dir, 'folded.md')) ? fs.readFileSync(path.join(dir, 'folded.md'), 'utf8') : null;
  return r;
}

test('--check refuses a symbolic link, which the fold would read as its target name', t => {
  const dir = tempDir(t, 'fold-check-link-');
  writeTree(dir, { 'real.md': '### Bug Fixes\n\n- **A.**\n', 'CHANGELOG.md': CHANGELOG });
  fs.symlinkSync(path.join(dir, 'real.md'), path.join(dir, 'link.md'));
  const r = spawnSync(process.execPath, [
    SCRIPT, '--check', path.join(dir, 'link.md'), '--changelog', path.join(dir, 'CHANGELOG.md'),
  ], { encoding: 'utf8', env: { PATH: process.env.PATH, GITHUB_REPOSITORY: REPO } });
  assert.equal(r.status, 1, r.stdout);
  assert.match(r.stderr, /link\.md: is a symbolic link/);
});

test('--check passes a placeable fragment and --out holds the fold\'s own result', t => {
  const raw = '### Bug Fixes\n\n- **A.** Refs #5.\n  - nested\n\n### Enhancements\n\n- **B.**\n';
  const r = check(t, raw, { flags: ['--pull', '7', '--author', 'x'] });
  assert.equal(r.status, 0, r.stderr);
  assert.equal(r.folded, fold(CHANGELOG, [{ path: 'x', raw, pull: { number: 7, author: 'x' } }], REPO));
});

test('--check fails a fragment the fold would refuse, with the reason on stderr and nothing written', t => {
  const r = check(t, '### Breaking changes\n\n- **A.**\n');
  assert.equal(r.status, 1, r.stdout);
  assert.match(r.stderr, /no '### Breaking changes' under \[Unreleased\]/);
  assert.equal(r.folded, null);
});

test('--check fails a malformed fragment, with the reason on stderr', t => {
  const r = check(t, 'prose first\n');
  assert.equal(r.status, 1, r.stdout);
  assert.match(r.stderr, /comes before the first '### <group>' heading/);
});


test('--check-pull fails a fragment renamed out of changelog.d, as it fails one removed', t => {
  refuses(checkPull(t, [
    added('changelog.d/new.md'),
    { filename: 'docs/old.md', status: 'renamed', previous_filename: 'changelog.d/old.md' },
  ]), /changelog\.d\/old\.md/);
});

test('--check-pull passes a rename that neither starts nor ends in a fragment', t => {
  passes(checkPull(t, [
    added('changelog.d/new.md'),
    { filename: 'docs/b.md', status: 'renamed', previous_filename: 'docs/a.md' },
  ]), 'changelog.d/new.md');
});

test('--check-pull gives one annotation line holding every reason, besides the reasons on stderr', t => {
  const r = checkPull(t, [added('changelog.d/a.md'), added('changelog.d/b.md'), added('changelog.d/notes.txt')]);
  assert.equal(r.status, 1, r.stdout);
  const errors = r.stdout.split('\n').filter(line => line.startsWith('::error'));
  assert.equal(errors.length, 1, r.stdout);
  assert.match(errors[0], /^::error title=Changelog fragment::.*changelog\.d\/notes\.txt.*; .*more than one fragment/);
  assert.match(r.stderr, /changelog\.d\/notes\.txt[^]*more than one fragment/);
});

test('--check gives one annotation line with the reason, besides the reason on stderr', t => {
  const r = check(t, '### Breaking changes\n\n- **A.**\n');
  const errors = r.stdout.split('\n').filter(line => line.startsWith('::error'));
  assert.equal(errors.length, 1, r.stdout);
  assert.match(errors[0], /^::error title=Changelog fragment::.*no '### Breaking changes' under \[Unreleased\]/);
  assert.match(r.stderr, /no '### Breaking changes' under \[Unreleased\]/);
});
