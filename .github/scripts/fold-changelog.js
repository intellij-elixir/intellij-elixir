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

function main(argv) {
  const args = { dryRun: false };
  for (let i = 0; i < argv.length; i++) {
    if (argv[i] === '--tree') args.tree = argv[++i];
    else if (argv[i] === '--pulls') args.pulls = argv[++i];
    else if (argv[i] === '--dry-run') args.dryRun = true;
    else throw new Error(`unknown argument: ${argv[i]}`);
  }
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

module.exports = { isFragment, render, insert, fold, run, gitSource };
