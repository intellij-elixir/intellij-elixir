'use strict';

const { test } = require('node:test');
const assert = require('node:assert/strict');
const { execFileSync } = require('child_process');
const fs = require('fs');
const os = require('os');
const path = require('path');

const SCRIPT = path.join(__dirname, 'compose-legs.js');

// The Windows legs composed for an event whose pull request changes `files`.
function windowsLegs(t, event, files) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'compose-legs-'));
  t.after(() => fs.rmSync(dir, { recursive: true }));
  fs.mkdirSync(path.join(dir, '.github'));
  fs.mkdirSync(path.join(dir, 'tests'));
  fs.writeFileSync(
    path.join(dir, '.github/ci-versions.json'),
    JSON.stringify({
      idea: { minimumSupported: { version: '2026.1.5', java: '21' } },
      beam: { baseline: { elixir: '1.18.4', otp: '27.3.4' } },
    }),
  );
  fs.writeFileSync(path.join(dir, 'tests/ATest.kt'), 'package a\n\nclass ATest\n');
  fs.writeFileSync(path.join(dir, 'files'), files.join('\n'));
  const env = {
    ...process.env,
    GITHUB_EVENT_NAME: event,
    PULL_REQUEST_FILES: 'files',
    GITHUB_OUTPUT: 'output',
    GITHUB_STEP_SUMMARY: 'summary',
  };
  delete env.PASSED_JOBS;
  delete env.TEST_JOBS_FILE;
  execFileSync(process.execPath, [SCRIPT], { cwd: dir, env });
  const matrix = fs.readFileSync(path.join(dir, 'output'), 'utf8').match(/^matrix=(.*)$/m)[1];
  return JSON.parse(matrix)
    .include.filter((leg) => leg.os === 'windows-2025')
    .map(({ label, part, exhaustive, tests }) => ({ label, part, exhaustive, tests }));
}

test('a pull request runs only the test classes it changes on Windows, the exhaustive ones too', (t) => {
  assert.deepEqual(windowsLegs(t, 'pull_request', ['README.md', 'tests/ATest.kt']), [
    { label: 'Win25 changed tests, IDEA 2026.1.5', part: undefined, exhaustive: true, tests: '--tests a.ATest' },
  ]);
});

test('a pull request that changes no test class, and a push, have no Windows job', (t) => {
  assert.deepEqual(windowsLegs(t, 'pull_request', ['README.md']), []);
  assert.deepEqual(windowsLegs(t, 'push', ['tests/ATest.kt']), []);
});

test('a pull request that runs the whole suite on Windows has no second job for its test classes', (t) => {
  const labels = ['Win25, IDEA 2026.1.5', 'heavy Win25, IDEA 2026.1.5'];
  for (const files of [['jps-builder/A.kt', 'tests/ATest.kt'], []]) {
    assert.deepEqual(windowsLegs(t, 'pull_request', files).map(({ label }) => label), labels);
  }
});
