'use strict';
// Runs last-successful-run.js as shared-changes.yml does, with a fake `gh` first on PATH that serves a fixture's
// runs and jobs. The fake applies the query's filters and paging itself, and --jq through the real jq.

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { spawnSync } = require('child_process');

const ROOT = path.resolve(__dirname, '../..');
const CURRENT = 100;
const [A, B, C, D, E] = ['a', 'b', 'c', 'd', 'e'].map(c => c.repeat(40));
const UNREADABLE = 'unreadable';

const verdictStep = code => `Code changed: ${code}`;

const job = (name, conclusion, ...steps) => ({ name, conclusion, steps: steps.map(step => ({ name: step })) });
const changes = (conclusion, ...steps) => job('changes / Changes', conclusion, 'Checkout', ...steps);
const passed = verdict => [changes('success', verdictStep(verdict))];

const run = (id, event, conclusion, sha, jobs = [], branch = 'main') =>
  ({ id, event, conclusion, status: 'completed', head_sha: sha, head_branch: branch, jobs });

function fakeGh() {
  const fs = require('fs');
  const { execFileSync } = require('child_process');
  const { runs } = JSON.parse(fs.readFileSync(process.env.FAKE_GH_FIXTURE, 'utf8'));

  const die = message => {
    process.stderr.write(`fake gh: ${message}\n`);
    process.exit(1);
  };
  const args = process.argv.slice(2);
  if (args.shift() !== 'api') die('only `gh api` is faked');
  let endpoint;
  let filter;
  let paginate = false;
  while (args.length) {
    const arg = args.shift();
    if (arg === '--paginate') paginate = true;
    else if (arg === '--jq') filter = args.shift();
    else if (!endpoint && !arg.startsWith('-')) endpoint = arg;
    else die(`unknown argument ${arg}`);
  }

  const url = new URL(endpoint, 'https://api.invalid/');
  const query = url.searchParams;
  const perPage = Number(query.get('per_page') || 30);
  const print = body => {
    const text = JSON.stringify(body);
    process.stdout.write(filter ? execFileSync('jq', ['-r', '-c', filter], { input: text, encoding: 'utf8' }) : text);
  };

  let match;
  if ((match = /^\/repos\/o\/r\/actions\/runs\/(\d+)$/.exec(url.pathname))) {
    print({ id: Number(match[1]), workflow_id: 7 });
  } else if (url.pathname === '/repos/o/r/actions/workflows/7/runs') {
    const found = runs.filter(r =>
      (!query.has('branch') || r.head_branch === query.get('branch')) &&
      (!query.has('event') || r.event === query.get('event')) &&
      (!query.has('status') || r.status === query.get('status') || r.conclusion === query.get('status')));
    const from = (Number(query.get('page') || 1) - 1) * perPage;
    print({ workflow_runs: found.slice(from, from + perPage).map(({ jobs, ...r }) => r) });
  } else if ((match = /^\/repos\/o\/r\/actions\/runs\/(\d+)\/jobs$/.exec(url.pathname))) {
    const found = runs.find(r => r.id === Number(match[1]));
    if (!found || found.jobs === 'unreadable') die('HTTP 502');
    let at = 0;
    do {
      print({ jobs: found.jobs.slice(at, at + perPage) });
      at += perPage;
    } while (paginate && at < found.jobs.length);
  } else {
    die(`no such endpoint ${endpoint}`);
  }
}

function lookUp(t, event, runs) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'last-successful-run-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  fs.writeFileSync(path.join(dir, 'gh'), `#!/usr/bin/env node\n(${fakeGh})();\n`, { mode: 0o755 });
  const fixture = path.join(dir, 'fixture.json');
  fs.writeFileSync(fixture, JSON.stringify({ runs }));
  const output = path.join(dir, 'output');
  fs.writeFileSync(output, '');

  const child = spawnSync('node', ['.github/scripts/last-successful-run.js'], {
    cwd: ROOT,
    encoding: 'utf8',
    env: {
      ...process.env,
      PATH: `${dir}${path.delimiter}${process.env.PATH}`,
      FAKE_GH_FIXTURE: fixture,
      GITHUB_OUTPUT: output,
      REPO: 'o/r',
      BRANCH: 'main',
      RUN_ID: String(CURRENT),
      EVENT_NAME: event,
    },
  });
  assert.equal(child.status, 0, child.stderr);
  const outputs = Object.fromEntries(
    fs.readFileSync(output, 'utf8').split('\n').filter(Boolean).map(line => line.split('=')));
  return { ...outputs, warned: child.stdout.includes('::warning'), log: child.stdout };
}

// Asserts the named outputs (and `warned`) at once, so a failure shows every field that differs.
const expectOutputs = (found, expected) =>
  assert.deepEqual(Object.fromEntries(Object.keys(expected).map(key => [key, found[key]])), expected, found.log);

test('a scheduled run is compared with the last scheduled run, however it ended after its verdict', async t => {
  for (const conclusion of ['failure', 'cancelled']) {
    await t.test(conclusion, t => {
      const found = lookUp(t, 'schedule', [
        run(3, 'schedule', conclusion, A, [...passed('true'), job('test', conclusion)]),
        run(2, 'schedule', 'success', B, passed('true')),
      ]);
      expectOutputs(found, { baseline: A, sha: B });
    });
  }
});

test('a scheduled run that never reached a verdict is passed over', t => {
  const found = lookUp(t, 'schedule', [
    run(5, 'schedule', 'failure', A, [changes('failure', verdictStep(''))]),
    run(4, 'schedule', 'cancelled', B, [changes('cancelled')]),
    run(3, 'schedule', 'startup_failure', C),
    run(2, 'schedule', 'failure', D, passed('true')),
  ]);
  expectOutputs(found, { baseline: D });
});

test('nights with no verdict that fill a page do not hide the scheduled baseline behind them', t => {
  const undecided = Array.from({ length: 20 }, (_, i) => run(22 - i, 'schedule', 'failure', A, [changes('failure')]));
  const found = lookUp(t, 'schedule', [...undecided, run(2, 'schedule', 'failure', B, passed('true'))]);
  expectOutputs(found, { baseline: B });
});

test('a scheduled run whose Changes job has no verdict step counts', t => {
  const found = lookUp(t, 'schedule', [
    run(3, 'schedule', 'failure', A, [changes('success', 'Detect whether the code tree changed')]),
    run(2, 'schedule', 'success', B, passed('true')),
  ]);
  expectOutputs(found, { baseline: A });
});

test('the scheduled baseline is neither this run nor a hand-started one', t => {
  const found = lookUp(t, 'schedule', [
    run(CURRENT, 'schedule', 'success', C, passed('true')),
    run(3, 'workflow_dispatch', 'success', D, passed('true')),
    run(2, 'schedule', 'failure', A, passed('true')),
  ]);
  expectOutputs(found, { baseline: A });
});

test('with no earlier scheduled run the scheduled baseline is empty', t => {
  const found = lookUp(t, 'schedule', [
    run(3, 'workflow_dispatch', 'success', D, passed('true')),
  ]);
  expectOutputs(found, { sha: D, baseline: '', warned: false });
});

test('any other event is compared with the last successful run', async t => {
  const runs = [
    run(6, 'workflow_dispatch', 'success', E, passed('true'), 'other'),
    run(5, 'push', 'success', A, passed('true')),
    run(4, 'pull_request', 'success', B, passed('true')),
    run(3, 'schedule', 'failure', C, passed('true')),
    run(2, 'workflow_dispatch', 'success', D, passed('true')),
  ];
  for (const [event, expected] of [['workflow_dispatch', D], ['pull_request', A]]) {
    await t.test(event, t => {
      const found = lookUp(t, event, runs);
      expectOutputs(found, { sha: expected, baseline: expected });
    });
  }
});

test('a scheduled run that skipped its tests is not a successful run', t => {
  const others = Array.from({ length: 100 }, (_, i) => job(`other ${i}`, 'skipped'));
  const found = lookUp(t, 'workflow_dispatch', [
    run(3, 'schedule', 'success', A, [...others, ...passed('false')]),
    run(2, 'schedule', 'success', B, passed('true')),
  ]);
  expectOutputs(found, { sha: B, run_id: '2' });
});

const skippedNights = count =>
  Array.from({ length: count }, (_, i) => run(50 - i, 'schedule', 'success', A, passed('false')));

test('skipped nights do not hide the successful run on the next page', async t => {
  // A pull request run fills the page's last place: a hand-started run does not take it.
  const page = [...skippedNights(19), run(3, 'pull_request', 'success', A)];
  for (const [name, older, sha] of [
    ['a tested run', [run(2, 'schedule', 'success', B, passed('true'))], B],
    ['nothing', [], ''],
  ]) {
    await t.test(`with ${name} behind them`, t => {
      const found = lookUp(t, 'workflow_dispatch', [...page, ...older]);
      expectOutputs(found, { sha, warned: false });
    });
  }
});

test('the successful run lookup stops after reading twenty scheduled runs', async t => {
  await t.test('so a tested night behind twenty skipped ones is not found', t => {
    const found = lookUp(t, 'workflow_dispatch',
      [...skippedNights(20), run(2, 'schedule', 'success', B, passed('true'))]);
    expectOutputs(found, { sha: '', run_id: '', warned: true });
  });
  await t.test('and a hand-started run behind them, which needs no read, is found', t => {
    const found = lookUp(t, 'workflow_dispatch',
      [...skippedNights(20), run(2, 'workflow_dispatch', 'success', B, UNREADABLE)]);
    expectOutputs(found, { sha: B, warned: false });
  });
});

test('a successful run that did not skip is kept', async t => {
  const older = run(2, 'schedule', 'success', B, passed('true'));
  for (const [name, newest] of [
    ['a scheduled run with no verdict step', run(3, 'schedule', 'success', A, [changes('success')])],
    ['a scheduled run whose verdict is empty', run(3, 'schedule', 'success', A, passed(''))],
    ['a hand-started run, without reading its jobs', run(3, 'workflow_dispatch', 'success', A, UNREADABLE)],
  ]) {
    await t.test(name, t => {
      const found = lookUp(t, 'workflow_dispatch', [newest, older]);
      expectOutputs(found, { sha: A, warned: false });
    });
  }
});

test('a scheduled run whose jobs cannot be read leaves nothing to compare with', t => {
  const found = lookUp(t, 'schedule', [
    run(3, 'schedule', 'success', A, UNREADABLE),
    run(2, 'schedule', 'success', B, passed('true')),
  ]);
  expectOutputs(found, { sha: '', run_id: '', baseline: '', warned: true });
});

test('a failed read while looking for the scheduled baseline does not fall back to an older run', t => {
  const found = lookUp(t, 'schedule', [
    run(3, 'schedule', 'failure', A, UNREADABLE),
    run(2, 'schedule', 'success', B, passed('true')),
  ]);
  expectOutputs(found, { sha: B, baseline: '', warned: true });
});

test('a lookup that finds no successful run keeps the scheduled baseline', async t => {
  for (const [name, runs] of [
    ['a jobs read fails', [
      run(4, 'schedule', 'success', A, passed('false')),
      run(3, 'schedule', 'success', A, UNREADABLE),
      run(2, 'schedule', 'success', B, passed('true')),
    ]],
    ['twenty skipped nights end it', [...skippedNights(20), run(2, 'schedule', 'success', B, passed('true'))]],
  ]) {
    await t.test(`when ${name}`, t => {
      const found = lookUp(t, 'schedule', runs);
      expectOutputs(found, { sha: '', run_id: '', baseline: A, warned: true });
    });
  }
});

test('the Changes job names a step after its verdict', () => {
  const workflow = fs.readFileSync(path.join(ROOT, '.github/workflows/shared-changes.yml'), 'utf8');
  const steps = [...workflow.matchAll(/^ +- name: (.+)$/gm)].map(match => match[1].replace(/^'(.*)'$/, '$1'));
  assert.ok(steps.includes(verdictStep('${{ steps.detect.outputs.code }}')), steps.join('\n'));
});

// The jobs API names a called workflow's job `<caller's job> / <called job's name>`.
test('every caller shows the Changes job as `changes / Changes`', () => {
  const workflows = path.join(ROOT, '.github/workflows');
  const read = file => fs.readFileSync(path.join(workflows, file), 'utf8');
  assert.match(read('shared-changes.yml'), /^    name: Changes$/m);
  const callers = fs.readdirSync(workflows)
    .flatMap(file => read(file).split(/^(?=  [\w-]+:$)/m).map(block => ({ file, block })))
    .filter(({ block }) => /^    uses: \.\/\.github\/workflows\/shared-changes\.yml$/m.test(block));
  assert.notEqual(callers.length, 0);
  for (const { file, block } of callers) {
    assert.match(block, /^  changes:$/m, file);
    assert.doesNotMatch(block, /^    name:/m, file);
  }
});
