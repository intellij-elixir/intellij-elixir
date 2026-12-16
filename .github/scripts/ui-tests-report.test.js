'use strict';
// Runs ui-tests-report.js as ui-tests.yml's report job does, with DRY_RUN=1 and a fake `gh` first on PATH that serves
// the run's jobs and artifacts (--jq through the real jq), downloads an artifact as `gh run download --name` does, and
// finds no open issue. A fixture's `failing` names the reads that fail: 'jobs', 'artifacts', or an artifact's name.

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { spawnSync } = require('child_process');

const ROOT = path.resolve(__dirname, '../..');
const SHA = 'a'.repeat(40);

function fakeGh() {
  const fs = require('fs');
  const { execFileSync } = require('child_process');
  const path = require('path');
  const { jobs, results, failing } = JSON.parse(fs.readFileSync(process.env.FAKE_GH_FIXTURE, 'utf8'));
  const args = process.argv.slice(2);
  const flag = name => args[args.indexOf(name) + 1];
  const fails = read => {
    if (!failing.includes(read)) return false;
    process.stderr.write(`HTTP 502: ${read}\n`);
    process.exit(1);
  };
  const jq = body =>
    process.stdout.write(execFileSync('jq', ['-r', '-c', flag('--jq')], { input: JSON.stringify(body), encoding: 'utf8' }));
  if (args[0] === 'issue' && args[1] === 'list') {
    process.stdout.write('[]');
  } else if (args[0] === 'api' && args.includes('repos/o/r/actions/runs/100/jobs?per_page=100')) {
    fails('jobs') || jq({ jobs });
  } else if (args[0] === 'api' && args.includes('repos/o/r/actions/runs/100/artifacts?per_page=100')) {
    fails('artifacts') || jq({ artifacts: Object.keys(results).map(name => ({ name })) });
  } else if (args[0] === 'run' && args[1] === 'download' && args[2] === '100' && results[flag('--name')]) {
    fails(flag('--name'));
    // An artifact's paths share build/, so it holds them from there.
    const folder = path.join(flag('--dir'), 'test-results/testUI');
    fs.mkdirSync(folder, { recursive: true });
    for (const [file, xml] of Object.entries(results[flag('--name')])) fs.writeFileSync(path.join(folder, file), xml);
  } else {
    process.stderr.write(`fake gh: not faked: ${args.join(' ')}\n`);
    process.exit(1);
  }
}

const job = (name, conclusion, ...failedSteps) => ({
  name,
  conclusion,
  steps: [
    { name: 'Checkout', conclusion: 'success' },
    ...failedSteps.map(step => ({ name: step, conclusion: 'failure' })),
  ],
});

const report = (classname, name, message) =>
  `<?xml version="1.0" encoding="UTF-8"?>\n<testsuite name="${classname}" tests="1" failures="1">` +
  `<testcase name="${name}" classname="${classname}"><failure message="${message}"/></testcase></testsuite>\n`;

function dryRun(t, { jobs, shards, results, failing = [], status = 0 }) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'ui-tests-report-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  fs.writeFileSync(path.join(dir, 'gh'), `#!/usr/bin/env node\n(${fakeGh})();\n`, { mode: 0o755 });
  const fixture = path.join(dir, 'fixture.json');
  fs.writeFileSync(fixture, JSON.stringify({ jobs, results, failing }));

  const child = spawnSync('node', ['.github/scripts/ui-tests-report.js'], {
    cwd: ROOT,
    encoding: 'utf8',
    env: {
      ...process.env,
      PATH: `${dir}${path.delimiter}${process.env.PATH}`,
      FAKE_GH_FIXTURE: fixture,
      REPO: 'o/r',
      RUN_ID: '100',
      SHA,
      PREVIOUS_SHA: '',
      SHARDS: JSON.stringify(shards),
      DRY_RUN: '1',
    },
  });
  assert.equal(child.status, status, child.stdout + child.stderr);
  return child.stdout;
}

const shard = name => ({ title: `UI tests (${name})`, artifact: `ui-tests-${name}` });

test('two red shards give one report, naming each with its failed steps and tests', t => {
  const out = dryRun(t, {
    shards: [shard('one'), shard('two'), shard('three')],
    jobs: [
      job('changes / Changes', 'success'),
      job('Plan the UI shards', 'success'),
      job('UI tests (one)', 'failure', 'Run the UI suite'),
      job('UI tests (two)', 'failure', 'Run the UI suite'),
      job('UI tests (three)', 'success'),
    ],
    results: {
      'ui-tests-one': { 'TEST-x.OneTest.xml': report('x.OneTest', 'first row', 'one is red') },
      'ui-tests-two': { 'TEST-x.TwoTest.xml': report('x.TwoTest', 'second row', 'two is red') },
      'ui-tests-three': {},
    },
  });

  assert.equal(out.match(/^would (create|comment)/gm).length, 1, out);
  const one = out.indexOf('### UI tests (one)');
  const two = out.indexOf('### UI tests (two)');
  assert.ok(one >= 0 && two > one, out);
  assert.match(out.slice(one, two), /`Run the UI suite`[\s\S]*\*\*x\.OneTest > first row\*\*[\s\S]*one is red/);
  assert.match(out.slice(two), /`Run the UI suite`[\s\S]*\*\*x\.TwoTest > second row\*\*[\s\S]*two is red/);
  assert.doesNotMatch(out, /UI tests \(three\)|x\.TwoTest[\s\S]*x\.OneTest/);
});

test('a shard stopped at its time limit, and a red plan, are named with the step they stopped in', t => {
  const out = dryRun(t, {
    shards: [shard('one')],
    jobs: [
      job('Plan the UI shards', 'failure', 'Read the shard map'),
      { name: 'UI tests (one)', conclusion: 'cancelled', steps: [{ name: 'Run the UI suite', conclusion: 'cancelled' }] },
    ],
    results: {},
  });

  assert.match(out, /### Plan the UI shards\n[\s\S]*`Read the shard map`/);
  assert.match(out, /### UI tests \(one\)\n[\s\S]*`Run the UI suite` \(cancelled\)/);
});

test('a red shard that uploaded nothing is reported without results, beside one whose artifact is the run\'s only one', t => {
  const out = dryRun(t, {
    shards: [shard('one'), shard('two')],
    jobs: [
      job('UI tests (one)', 'failure', 'Run the UI suite'),
      job('UI tests (two)', 'failure', 'Setup Build Environment'),
    ],
    results: { 'ui-tests-one': { 'TEST-x.OneTest.xml': report('x.OneTest', 'first row', 'one is red') } },
  });

  const two = out.indexOf('### UI tests (two)');
  assert.match(out.slice(0, two), /\*\*x\.OneTest > first row\*\*[\s\S]*one is red/);
  assert.match(out.slice(two), /`Setup Build Environment`[\s\S]*Failed tests: not known; the job uploaded no results\./);
});

test('a red shard whose artifact holds no test results is reported without results', t => {
  const out = dryRun(t, {
    shards: [shard('one')],
    jobs: [job('UI tests (one)', 'failure', 'Run the UI suite')],
    results: { 'ui-tests-one': {} },
  });

  assert.match(out, /### UI tests \(one\)\n[\s\S]*Failed tests: not known; the job uploaded no results\./);
});

test('a shard whose artifact fails to download is reported as not known beside the others, and the step then fails', t => {
  const out = dryRun(t, {
    shards: [shard('one'), shard('two')],
    jobs: [job('UI tests (one)', 'failure', 'Run the UI suite'), job('UI tests (two)', 'failure', 'Run the UI suite')],
    results: {
      'ui-tests-one': { 'TEST-x.OneTest.xml': report('x.OneTest', 'first row', 'one is red') },
      'ui-tests-two': { 'TEST-x.TwoTest.xml': report('x.TwoTest', 'second row', 'two is red') },
    },
    failing: ['ui-tests-two'],
    status: 1,
  });

  assert.equal(out.match(/^would (create|comment)/gm).length, 1, out);
  const two = out.indexOf('### UI tests (two)');
  assert.match(out.slice(0, two), /\*\*x\.OneTest > first row\*\*[\s\S]*one is red/);
  assert.match(out.slice(two), /Failed tests: not known; downloading ui-tests-two failed\./);
  assert.match(out.slice(out.lastIndexOf('would create')), /::error::.*downloading ui-tests-two failed: Command failed/);
});

test('a failed read of the run\'s artifacts reports each red shard\'s tests as not known, and the step then fails', t => {
  const out = dryRun(t, {
    shards: [shard('one')],
    jobs: [job('UI tests (one)', 'failure', 'Run the UI suite')],
    results: { 'ui-tests-one': { 'TEST-x.OneTest.xml': report('x.OneTest', 'first row', 'one is red') } },
    failing: ['artifacts'],
    status: 1,
  });

  assert.match(out, /^would create/m);
  assert.match(out, /### UI tests \(one\)\n[\s\S]*`Run the UI suite`[\s\S]*Failed tests: not known; listing the run's artifacts failed\./);
  assert.match(out, /::error::.*listing the run's artifacts failed: Command failed/);
});

test('a failed read of the run\'s jobs still reports the red run, and the step then fails', t => {
  const out = dryRun(t, {
    shards: [shard('one')],
    jobs: [job('UI tests (one)', 'failure', 'Run the UI suite')],
    results: {},
    failing: ['jobs'],
    status: 1,
  });

  assert.match(out, /^would create/m);
  assert.match(out, /The nightly UI tests failed: \[run 100][\s\S]*Red jobs: not known; reading the run's jobs failed\./);
  assert.match(out, /::error::.*reading the run's jobs failed: Command failed/);
});
