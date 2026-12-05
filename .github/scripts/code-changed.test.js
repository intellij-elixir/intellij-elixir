'use strict';
// Runs code-changed.js as shared-changes.yml does, over two commits in a throwaway repository.

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { execFileSync } = require('child_process');

const SCRIPT = path.join(__dirname, 'code-changed.js');

// What the script answers for a head whose only change is to `file`.
function decide(t, file) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'code-changed-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const git = (...args) => execFileSync('git', args, { cwd: dir, encoding: 'utf8' }).trim();
  const commit = text => {
    fs.writeFileSync(path.join(dir, file), text);
    git('add', file);
    git('-c', 'user.name=t', '-c', 'user.email=t@example.invalid', '-c', 'commit.gpgsign=false',
      '-c', 'core.hooksPath=/dev/null', 'commit', '--quiet', '-m', text);
    return git('rev-parse', 'HEAD');
  };
  git('init', '--quiet');
  const previous = commit('before');
  const head = commit('after');
  const output = path.join(dir, 'output');
  execFileSync(process.execPath, [SCRIPT], {
    cwd: dir,
    env: { ...process.env, PREVIOUS_SHA: previous, HEAD_SHA: head, GITHUB_OUTPUT: output },
    stdio: 'ignore',
  });
  return Object.fromEntries(fs.readFileSync(output, 'utf8').trim().split('\n').map(line => line.split(/=(.*)/s)));
}

test('a README edit is a code change, since a test reads the README', t => {
  const { code, reason } = decide(t, 'README.md');
  assert.equal(code, 'true');
  assert.match(reason, /^code tree differs/);
});

test('an edit to another root Markdown file is not a code change', t => {
  assert.equal(decide(t, 'CONTRIBUTING.md').code, 'false');
});
