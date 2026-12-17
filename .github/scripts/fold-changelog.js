'use strict';
// Folds every changelog.d fragment at the head of main into CHANGELOG.md's "## [Unreleased]" section and
// deletes the fragments, in one createCommitOnBranch commit made with the GitHub App's token.
//
// Every fragment at the head is folded, not only the pushing pull request's: a run that failed, or that a
// queued run overtook, leaves its fragments behind for the next one to take.
//
// Run in the workflow: node .github/scripts/fold-changelog.js
//   env GH_TOKEN (the App's token), GITHUB_REPOSITORY
// Offline: node .github/scripts/fold-changelog.js --tree <dir> --pulls <pulls.json> --dry-run
//   <pulls.json> lists [{path, number, author}] in merge order; nothing touches the network.
//
// The pull request check (changelog.yml) and the tooling that converts a branch use the same parser:
//   --check <fragment> [--changelog <path>] [--pull <n>] [--author <login>] [--out <path>]
//     folds the fragment into the changelog exactly as the fold would; exit 1 and the reason on stderr
//     when it can't.
//   --check-pull --files <list> --base-changelog <path> --changelog <path> [--require]
//     <list> has one JSON {filename, status} per line: the files the pull request changes. Prints the
//     added fragment's path; exit 1 and the reasons on stderr when the pull request breaks a rule.

const { execFileSync } = require('child_process');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { fail } = require('./actions.js');
const { ghJson } = require('./gh.js');

const CHANGELOG = 'CHANGELOG.md';
const DIR = 'changelog.d';
const README = `${DIR}/README.md`;
const MAX_ATTEMPTS = 5;

// An annotation ends at the first newline, and a refusal names each rule it broke on its own line.
const oneLine = message => message.split('\n').filter(line => line.trim()).join('; ');

const isFragment = file => file.startsWith(`${DIR}/`) && file.endsWith('.md') && file !== README;

// A fragment is the entry as it reads in CHANGELOG.md, without its `- [#N] [@user]` line and de-indented by
// two, under one or more `### <group>` headings. Returns [{ group, body }] in file order.
function parseFragment(file, raw) {
  const sections = [];
  for (const line of raw.replace(/\r\n/g, '\n').split('\n')) {
    const heading = /^### (.+?)\s*$/.exec(line);
    if (heading) {
      sections.push({ group: heading[1], lines: [] });
    } else if (line.trim() === '') {
      if (sections.length) sections.at(-1).lines.push('');
    } else if (!sections.length) {
      throw new Error(`${file}: '${line.trim()}' comes before the first '### <group>' heading`);
    } else if (!/^(- | {2})/.test(line)) {
      throw new Error(`${file}: '${line.trim()}' is neither a '- ' item nor indented two spaces`);
    } else {
      sections.at(-1).lines.push(line);
    }
  }
  if (!sections.length) throw new Error(`${file}: no '### <group>' section`);
  return sections.map(({ group, lines }) => {
    const body = lines.join('\n').replace(/^\n+|\s+$/g, '');
    if (!body) throw new Error(`${file}: '### ${group}' has no entry`);
    if (!body.startsWith('- ')) throw new Error(`${file}: the entry under '### ${group}' must start with '- '`);
    return { group, body };
  });
}

// A `#123` inside a code span or fence, or in the text of an existing `[text](url)` link, is left as written:
// a backtick run closes at a run of the same length, a backslash outside a span escapes the backtick or
// backslash after it, and Markdown cannot nest a link in a link.
const expandRefs = (text, repo) =>
  text.replace(/\\[\\`]|(?<!`)(`+)(?!`)[\s\S]*?(?<!`)\1(?!`)|\[[^\]]*]\([^)]*\)|(^|[^\w/[])#(\d+)\b/g,
    (span, ticks, pre, n) => n === undefined ? span : `${pre}[#${n}](https://github.com/${repo}/issues/${n})`);

function render(section, pull, repo) {
  const head = `- [#${pull.number}](https://github.com/${repo}/pull/${pull.number}) [@${pull.author}](https://github.com/${pull.author})`;
  const body = expandRefs(section.body, repo)
    .split('\n')
    .map(line => line.trim() ? `  ${line}` : '')
    .join('\n');
  return `${head}\n${body}`;
}

function unreleasedRange(lines) {
  const start = lines.findIndex(l => /^## \[Unreleased]/.test(l));
  if (start < 0) throw new Error(`${CHANGELOG}: no '## [Unreleased]' heading`);
  const end = lines.findIndex((l, i) => i > start && /^## /.test(l));
  return [start, end < 0 ? lines.length : end];
}

function insert(changelog, group, entry) {
  const lines = changelog.split('\n');
  const [start, end] = unreleasedRange(lines);
  // A heading invented here would sit outside the order gradle.properties' changelogGroups declares.
  let heading = -1;
  for (let i = start + 1; i < end; i++) {
    if (lines[i].trim() === `### ${group}`) { heading = i; break; }
  }
  if (heading < 0) throw new Error(`${CHANGELOG}: no '### ${group}' under [Unreleased]`);
  let at = heading + 1;
  while (at < lines.length && lines[at].trim() === '') at++;
  const added = entry.split('\n');
  lines.splice(at, 0, ...added);
  // Entries sit directly under one another; only a following heading, or the end of the file, keeps its blank line.
  const next = lines[at + added.length];
  if (next === undefined || /^#{2,3} /.test(next)) lines.splice(at + added.length, 0, '');
  return lines.join('\n');
}

// Each entry under `## [Unreleased]`: a column-0 `- ` line under a `### ` heading, and every line after
// it up to the next column-0 `- `, `### ` or `## ` line. `start` is inclusive and `end` exclusive, both
// indices into text.split('\n'); trailing blank lines are outside the span.
function unreleasedEntries(text) {
  const lines = text.split('\n');
  const [from, to] = unreleasedRange(lines);
  const entries = [];
  let group = null;
  let open = null;
  const close = () => {
    if (!open) return;
    let end = open.end;
    while (lines[end - 1].trim() === '') end--;
    entries.push({ group: open.group, lines: lines.slice(open.start, end), start: open.start, end });
    open = null;
  };
  for (let i = from + 1; i < to; i++) {
    const line = lines[i];
    if (line.startsWith('### ')) {
      close();
      group = line.slice(4).trim();
    } else if (line.startsWith('- ') && group !== null) {
      close();
      open = { group, start: i, end: i + 1 };
    } else if (open) {
      open.end = i + 1;
    }
  }
  close();
  return entries;
}

// The entries `headText` has and `baseText` lacks, in head order. An entry is identified by its first
// line, so an edited body is not added and an edited first line is; a first line the head repeats more
// often than the base gives its later occurrences.
function addedEntries(baseText, headText) {
  const inBase = new Map();
  for (const e of unreleasedEntries(baseText)) inBase.set(e.lines[0], (inBase.get(e.lines[0]) || 0) + 1);
  const seen = new Map();
  return unreleasedEntries(headText).filter(e => {
    const n = (seen.get(e.lines[0]) || 0) + 1;
    seen.set(e.lines[0], n);
    return n > (inBase.get(e.lines[0]) || 0);
  });
}

// `fragments` in merge order, oldest first, so the latest merge ends up at the top of its group. Each
// insert goes to the top, so a fragment's own sections go in last to first to keep the file's order.
const fold = (changelog, fragments, repo) => fragments.reduce(
  (text, f) => parseFragment(f.path, f.raw).reverse().reduce((acc, section) => {
    try {
      return insert(acc, section.group, render(section, f.pull, repo));
    } catch (e) {
      throw new Error(`${f.path}: ${e.message}`);
    }
  }, text),
  changelog,
);

function plan(snapshot, head, { repo, branch }) {
  const numbers = snapshot.fragments.map(f => `#${f.pull.number}`).join(', ');
  const changelog = fold(snapshot.changelog, snapshot.fragments, repo);
  return {
    changelog,
    input: {
      branch: { repositoryNameWithOwner: repo, branchName: branch },
      expectedHeadOid: head,
      message: { headline: `docs(changelog): fold ${numbers} [skip ci]` },
      fileChanges: {
        additions: [{ path: CHANGELOG, contents: Buffer.from(changelog, 'utf8').toString('base64') }],
        deletions: snapshot.fragments.map(f => ({ path: f.path })),
      },
    },
  };
}

// The head is read again after every refusal: a moved head is a stale-head refusal, folded again and
// retried; an unmoved one is some other refusal, and fails with its text.
function run({ source, commit, repo, branch, log }) {
  let head = source.head();
  for (let attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
    const snapshot = source.snapshot(head);
    if (!snapshot.fragments.length) {
      log(`attempt ${attempt}: no fragment at ${head}; nothing to commit`);
      return null;
    }
    const { input } = plan(snapshot, head, { repo, branch });
    log(`attempt ${attempt}: folding ${snapshot.fragments.map(f => f.path).join(', ')} onto ${head}`);
    let oid;
    try {
      oid = commit(input);
    } catch (e) {
      log(`attempt ${attempt}: refused: ${e.message}`);
      const now = source.head();
      if (now === head) throw new Error(`refused with the head unchanged at ${head}: ${e.message}`);
      log(`attempt ${attempt}: head moved ${head} -> ${now}`);
      head = now;
      continue;
    }
    log(`attempt ${attempt}: committed ${oid}`);
    return { commit: oid, parent: head };
  }
  throw new Error(`no commit after ${MAX_ATTEMPTS} attempts`);
}

const gitIn = cwd => (...args) => execFileSync('git', args, { cwd, encoding: 'utf8', maxBuffer: 1 << 28 });

function gitSource({ cwd, ref, fetch, pullFor }) {
  const git = gitIn(cwd);
  return {
    head() {
      if (fetch) git('fetch', '--quiet', 'origin', `+refs/heads/main:${ref}`);
      return git('rev-parse', ref).trim();
    },
    snapshot(oid) {
      const firstParents = git('rev-list', '--first-parent', oid).split('\n').filter(Boolean);
      const age = new Map(firstParents.map((sha, i) => [sha, i]));
      const fragments = git('ls-tree', '-r', '-z', '--name-only', oid, '--', `${DIR}/`)
        .split('\0')
        .filter(isFragment)
        .map(file => {
          // --first-parent diffs a merge against its first parent, so this is the merge that brought it.
          // `:(literal)`: a name like `fix[1].md` is otherwise a pattern that also matches `fix1.md`.
          const added = git('log', '--first-parent', '--diff-filter=A', '--format=%H', '-n', '1', oid, '--', `:(literal)${file}`).trim();
          if (!added) throw new Error(`${file}: no first-parent commit adds it`);
          return { path: file, raw: git('show', `${oid}:${file}`), added };
        })
        .sort((a, b) => age.get(b.added) - age.get(a.added))
        .map(f => ({ path: f.path, raw: f.raw, pull: pullFor(f.added, f.path) }));
      return { changelog: git('show', `${oid}:${CHANGELOG}`), fragments };
    },
  };
}

function githubPullFor(repo) {
  const known = new Map();
  return (sha, file) => {
    if (known.has(sha)) return known.get(sha);
    const pulls = ghJson(`repos/${repo}/commits/${sha}/pulls`).filter(p => p.merged_at);
    const pull = pulls.sort((a, b) => new Date(b.merged_at) - new Date(a.merged_at))[0];
    if (!pull) throw new Error(`${file}: no merged pull request for ${sha}, the commit that added it`);
    known.set(sha, { number: pull.number, author: pull.user.login });
    return known.get(sha);
  };
}

const MUTATION = `mutation($input: CreateCommitOnBranchInput!) {
  createCommitOnBranch(input: $input) { commit { oid } }
}`;

function githubCommit(input) {
  let out;
  try {
    out = execFileSync('gh', ['api', 'graphql', '--input', '-'],
      { input: JSON.stringify({ query: MUTATION, variables: { input } }), encoding: 'utf8', maxBuffer: 1 << 26 });
  } catch (e) {
    let text = (e.stderr || '').trim() || e.message;
    try {
      const errors = JSON.parse(e.stdout).errors;
      if (errors) text = errors.map(x => x.message).join('; ');
    } catch {
      // stdout was not the GraphQL response; stderr is the refusal.
    }
    throw new Error(text);
  }
  return JSON.parse(out).data.createCommitOnBranch.commit.oid;
}

function treeSource(dir, pullsFile) {
  const pulls = JSON.parse(fs.readFileSync(pullsFile, 'utf8'));
  const walk = rel => fs.readdirSync(path.join(dir, rel), { withFileTypes: true }).flatMap(e => {
    const file = `${rel}/${e.name}`;
    return e.isDirectory() ? walk(file) : [file];
  });
  return {
    head: () => '<head>',
    snapshot() {
      const files = walk(DIR).filter(isFragment);
      for (const file of files) {
        if (!pulls.some(p => p.path === file)) throw new Error(`${file}: not in ${pullsFile}`);
      }
      return {
        changelog: fs.readFileSync(path.join(dir, CHANGELOG), 'utf8'),
        fragments: pulls.filter(p => files.includes(p.path)).map(p => ({
          path: p.path,
          raw: fs.readFileSync(path.join(dir, p.path), 'utf8'),
          pull: { number: p.number, author: p.author },
        })),
      };
    },
  };
}

const unreleased = text => {
  const lines = text.split('\n');
  return lines.slice(...unreleasedRange(lines)).join('\n') + '\n';
};

function printDryRun(snapshot, planned) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'fold-diff-'));
  try {
    fs.writeFileSync(path.join(dir, 'before'), unreleased(snapshot.changelog));
    fs.writeFileSync(path.join(dir, 'after'), unreleased(planned.changelog));
    execFileSync('diff', ['-u', '--label', `a/${CHANGELOG}`, '--label', `b/${CHANGELOG}`, 'before', 'after'],
      { cwd: dir, encoding: 'utf8' });
  } catch (e) {
    if (e.status !== 1) throw e;
    process.stdout.write(e.stdout);
  } finally {
    fs.rmSync(dir, { recursive: true, force: true });
  }
  const shown = structuredClone(planned.input);
  for (const a of shown.fileChanges.additions) a.contents = `<${a.contents.length} bytes of base64>`;
  console.log(JSON.stringify({ mutation: 'createCommitOnBranch', input: shown }, null, 2));
}

const VALUE_FLAGS = ['tree', 'pulls', 'check', 'files', 'base-changelog', 'changelog', 'pull', 'author', 'out'];
const SWITCH_FLAGS = ['dry-run', 'check-pull', 'require'];

function parseArgs(argv) {
  const args = {};
  for (let i = 0; i < argv.length; i++) {
    const flag = argv[i].replace(/^--/, '');
    if (!argv[i].startsWith('--') || ![...VALUE_FLAGS, ...SWITCH_FLAGS].includes(flag)) throw new Error(`unknown argument: ${argv[i]}`);
    if (SWITCH_FLAGS.includes(flag)) args[flag] = true;
    else if (i + 1 >= argv.length) throw new Error(`${argv[i]} needs a value`);
    else args[flag] = argv[++i];
  }
  return args;
}

const readFile = file => fs.readFileSync(file, 'utf8');

// Reasons the pull request breaks the fragment rules, empty when it keeps them.
function pullProblems(files, { require: required, baseText, headText, branch }) {
  const problems = [];
  const fragments = files.filter(f => isFragment(f.filename));
  const newFragments = fragments.filter(f => f.status === 'added');
  for (const f of fragments.filter(f => f.status !== 'added')) {
    problems.push(`${f.filename} is ${f.status}: a pull request only adds its own fragment, and the fold deletes it after the merge`);
  }
  // The list names a rename by its new path, so a fragment renamed out of changelog.d is not in `fragments`.
  for (const f of files.filter(f => f.status === 'renamed' && f.previous_filename && isFragment(f.previous_filename) && !isFragment(f.filename))) {
    problems.push(`${f.previous_filename} is renamed to ${f.filename}: a pull request only adds its own fragment, and the fold deletes it after the merge`);
  }
  for (const f of files.filter(f => f.filename.startsWith(`${DIR}/`) && f.filename !== README && !isFragment(f.filename) && f.status !== 'removed')) {
    problems.push(`${f.filename} is not a markdown fragment: only ${README} and .md fragments belong under ${DIR}/`);
  }
  if (newFragments.length > 1) {
    problems.push(`more than one fragment added (${newFragments.map(f => f.filename).join(', ')}): one pull request adds one`);
  }
  if (required) {
    if (!newFragments.length) {
      problems.push(`no changelog fragment: add ${DIR}/${branch}.md as ${README} describes, or label the pull request no-changelog`);
    }
    for (const e of addedEntries(baseText, headText)) {
      problems.push(`${CHANGELOG} gains the entry '${e.lines[0]}': write it in a fragment under ${DIR}/ instead`);
    }
  }
  return { problems, fragment: newFragments.length === 1 ? newFragments[0].filename : null };
}

function checkMode(args, repo) {
  if (args['check-pull']) {
    for (const flag of ['files', 'base-changelog', 'changelog']) {
      if (!args[flag]) throw new Error(`--check-pull needs --${flag}`);
    }
    const files = readFile(args.files).split('\n').filter(line => line.trim()).map(line => JSON.parse(line));
    const { problems, fragment } = pullProblems(files, {
      require: Boolean(args.require),
      baseText: readFile(args['base-changelog']),
      headText: readFile(args.changelog),
      branch: process.env.GITHUB_HEAD_REF || '<branch>',
    });
    if (problems.length) throw new Error(problems.join('\n'));
    if (fragment) console.log(fragment);
    return;
  }
  const file = args.check;
  const pull = { number: args.pull || 'PR-TBD', author: args.author || 'author' };
  // The fold reads the stored blob, which for a symbolic link is its target's name, not the text this check would follow.
  if (fs.lstatSync(file).isSymbolicLink()) throw new Error(`${file}: is a symbolic link: a fragment is a regular file`);
  const folded = fold(readFile(args.changelog || CHANGELOG), [{ path: file, raw: readFile(file), pull }], repo);
  if (args.out) fs.writeFileSync(args.out, folded);
}

function main(argv) {
  const args = parseArgs(argv);
  if (args.check !== undefined || args['check-pull']) {
    try {
      checkMode(args, process.env.GITHUB_REPOSITORY || 'intellij-elixir/intellij-elixir');
    } catch (e) {
      console.error(e.message);
      fail(oneLine(e.message), 'Changelog fragment');
    }
    return;
  }
  args.dryRun = Boolean(args['dry-run']);
  if (!args.tree !== !args.pulls) throw new Error('--tree and --pulls go together');
  if (args.tree && !args.dryRun) throw new Error('--tree needs --dry-run');
  const repo = process.env.GITHUB_REPOSITORY;
  if (!repo) throw new Error('GITHUB_REPOSITORY is not set');
  const options = { repo, branch: 'main' };
  const source = args.tree
    ? treeSource(args.tree, args.pulls)
    : gitSource({ cwd: process.cwd(), ref: 'refs/remotes/origin/main', fetch: true, pullFor: githubPullFor(repo) });

  if (args.dryRun) {
    const head = source.head();
    const snapshot = source.snapshot(head);
    if (!snapshot.fragments.length) console.log(`no fragment at ${head}; nothing to commit`);
    else printDryRun(snapshot, plan(snapshot, head, options));
    return;
  }

  run({ ...options, source, commit: githubCommit, log: line => console.log(line) });
}

if (require.main === module) {
  try {
    main(process.argv.slice(2));
  } catch (e) {
    console.log(e.stack);
    fail(oneLine(e.message));
  }
}

module.exports = { isFragment, addedEntries, render, insert, fold, run, gitSource };
