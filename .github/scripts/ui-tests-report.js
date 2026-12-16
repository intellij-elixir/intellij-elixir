'use strict';

// Reports a red nightly UI run, once for all its jobs: comments on the open issue titled TITLE that github-actions
// opened, or opens it. A green run never closes it; someone does, once they have read it.
//
// Contract of a gate, not of record-leg-status.js: a bug here must show as a red step, so every failure is a
// fail(), never a swallowed warning. DRY_RUN=1 reads the repository and prints the issue it would act on and the
// body, and writes nothing.
//
// Env: GH_TOKEN, REPO, RUN_ID, SHA, PREVIOUS_SHA (empty when none was found or the lookup failed), SHARDS (the plan
// job's `shards` output), DRY_RUN.

const fs = require('fs');
const os = require('os');
const path = require('path');
const { execFileSync } = require('child_process');
const { fail } = require('./actions.js');
const { runJobs } = require('./gh.js');

const TITLE = 'Nightly UI tests failed';
const AUTHOR = 'app/github-actions';
// GitHub rejects a body past 65536 characters; the rest is room for each test's heading, fence and clip note.
const MAX_BODY = 60000;
const ROOM_PER_TEST = 150;

function gh(args, input) {
  return execFileSync('gh', args, { encoding: 'utf8', input, maxBuffer: 1 << 26 });
}

function xmlText(s) {
  return s.replace(/&(#x[0-9a-fA-F]+|#[0-9]+|lt|gt|amp|quot|apos);/g, (_, e) => {
    if (e[0] !== '#') return { lt: '<', gt: '>', amp: '&', quot: '"', apos: "'" }[e];
    return String.fromCodePoint(e[1] === 'x' ? parseInt(e.slice(2), 16) : parseInt(e.slice(1), 10));
  });
}

function attributes(tag) {
  const found = {};
  for (const m of tag.matchAll(/([\w:.-]+)="([^"]*)"/g)) found[m[1]] = xmlText(m[2]);
  return found;
}

// Each failed or errored testcase of one report: { name, message }. CDATA is dropped first, because
// system-out can hold anything and a failure's message is an attribute, not its body.
function failedTests(xml) {
  const found = [];
  const text = xml.replace(/<!\[CDATA\[[\s\S]*?]]>/g, '');
  for (const m of text.matchAll(/<testcase\b([^>]*?)(\/>|>([\s\S]*?)<\/testcase>)/g)) {
    const body = m[3] || '';
    const problem = /<(failure|error)\b([^>]*)/.exec(body);
    if (!problem) continue;
    const testcase = attributes(m[1]);
    const message = attributes(problem[2]).message || '';
    found.push({ name: `${testcase.classname || ''} > ${testcase.name || ''}`, message });
  }
  return found;
}

// A fence longer than any run of backticks inside the text, so a message holding one cannot close it.
function fenced(text) {
  const longest = Math.max(0, ...(text.match(/`+/g) || []).map(r => r.length));
  const fence = '`'.repeat(Math.max(3, longest + 1));
  return `${fence}\n${text}\n${fence}`;
}

function clip(text, limit) {
  if (text.length <= limit) return text;
  const kept = Math.max(0, limit);
  return `${text.slice(0, kept)}\n... (${text.length - kept} more characters; the full report is in the run's ui-tests-* artifacts)`;
}

// `jobs`, and a shard's `tests`, are either what was read or a string saying why it could not be.
function body({ repo, runId, sha, previousSha, jobs }) {
  const tests = (Array.isArray(jobs) ? jobs : []).flatMap(job => (Array.isArray(job.tests) ? job.tests : []));
  // Without limits, the body with no test's heading or message, to measure what the tests have left.
  const render = limits => [
    `The nightly UI tests failed: [run ${runId}](https://github.com/${repo}/actions/runs/${runId}).`,
    '',
    `- Commit tested: [\`${sha.slice(0, 9)}\`](https://github.com/${repo}/commit/${sha})`,
    previousSha
      ? `- Since the last green run: [\`${previousSha.slice(0, 9)}...${sha.slice(0, 9)}\`](https://github.com/${repo}/compare/${previousSha}...${sha})`
      : '- Since the last green run: not known (none was found, or the lookup failed; the "Find the last successful run" step says which).',
    '',
    ...(!Array.isArray(jobs) ? [`Red jobs: not known; ${jobs}.`] : jobs.flatMap(job => [
      `### ${job.name}`,
      '',
      'Failed steps:',
      '',
      ...(job.steps.length
        ? job.steps.map(s => `- \`${s.name}\`${s.conclusion === 'cancelled' ? ' (cancelled)' : ''}`)
        : ['- none; the job failed without a step recording a failure']),
      '',
      ...(!job.shard ? [] : !Array.isArray(job.tests) ? [`Failed tests: not known; ${job.tests}.`, ''] : [
        'Failed tests:',
        '',
        ...(!job.tests.length ? ['None.', ''] : !limits ? [] :
          job.tests.flatMap(t => [`**${t.name}**`, '', fenced(clip(t.message, limits.get(t))), ''])),
      ]),
    ])),
  ].join('\n');
  // A completion row's reading is the whole lookup, so one message can be long. The shortest messages keep all
  // their text and the longer ones split what is left, so a long reading cannot push other tests' rows out.
  let room = MAX_BODY - render(null).length - tests.reduce((sum, t) => sum + t.name.length + ROOM_PER_TEST, 0);
  const limits = new Map();
  [...tests].sort((a, b) => a.message.length - b.message.length).forEach((t, i, sorted) => {
    const limit = Math.min(t.message.length, Math.max(0, Math.floor(room / (sorted.length - i))));
    limits.set(t, limit);
    room -= limit;
  });
  return render(limits);
}

try {
  const repo = process.env.REPO;
  const runId = process.env.RUN_ID;
  const sha = process.env.SHA;
  if (!repo || !runId || !sha) fail('ui-tests-report.js needs REPO, RUN_ID and SHA');
  const previousSha = process.env.PREVIOUS_SHA || '';
  const dryRun = process.env.DRY_RUN === '1';
  const shards = JSON.parse(process.env.SHARDS || '[]');
  // A job past its time limit ends cancelled.
  const red = 'select(.conclusion == "failure" or .conclusion == "cancelled")';
  // A detail that cannot be read is reported as not known rather than stopping the report, and fails the step once
  // the report is out.
  const problems = [];
  const orWhyNot = (why, read) => {
    try {
      return read();
    } catch (e) {
      problems.push(`${why}: ${e.message.split('\n')[0]}`);
      return why;
    }
  };
  const uploaded = orWhyNot("listing the run's artifacts failed", () =>
    gh(['api', '--paginate', `repos/${repo}/actions/runs/${runId}/artifacts?per_page=100`, '--jq', '.artifacts[].name'])
      .split('\n').filter(Boolean));
  // By name, so each lands where its tests are read whatever else the run uploaded. Its reports are found wherever
  // the upload's paths put them, and none means the tests' results are not known.
  const testsOf = ({ artifact }) => {
    if (!Array.isArray(uploaded)) return uploaded;
    if (!uploaded.includes(artifact)) return 'the job uploaded no results';
    return orWhyNot(`downloading ${artifact} failed`, () => {
      const dir = fs.mkdtempSync(path.join(os.tmpdir(), `${artifact}-`));
      try {
        gh(['run', 'download', runId, '--repo', repo, '--name', artifact, '--dir', dir]);
        const reports = fs.readdirSync(dir, { recursive: true }).filter(f => /^TEST-.*\.xml$/.test(path.basename(f))).sort();
        return reports.length
          ? reports.flatMap(f => failedTests(fs.readFileSync(path.join(dir, f), 'utf8')))
          : 'the job uploaded no results';
      } finally {
        fs.rmSync(dir, { recursive: true, force: true });
      }
    });
  };
  const jobs = orWhyNot("reading the run's jobs failed", () =>
    runJobs(repo, runId, `${red} | {name, steps: [.steps[] | ${red} | {name, conclusion}]}`).map(job => {
      const shard = shards.find(s => s.title === job.name);
      return shard ? { ...job, shard: true, tests: testsOf(shard) } : job;
    }));
  const text = body({ repo, runId, sha, previousSha, jobs });

  const open = JSON.parse(gh([
    'issue', 'list', '--repo', repo, '--state', 'open', '--author', AUTHOR,
    '--search', `"${TITLE}" in:title`, '--json', 'number,title', '--limit', '100',
  ]));
  // Oldest first: if two are open, the first one keeps the history.
  const issue = open.filter(i => i.title === TITLE).sort((a, b) => a.number - b.number)[0];

  if (dryRun) {
    console.log(issue ? `would comment on #${issue.number}` : `would create "${TITLE}"`);
    console.log(text);
  } else if (issue) {
    gh(['issue', 'comment', String(issue.number), '--repo', repo, '--body-file', '-'], text);
    console.log(`commented on #${issue.number}`);
  } else {
    console.log(gh(['issue', 'create', '--repo', repo, '--title', TITLE, '--body-file', '-'], text).trim());
  }
  if (problems.length) fail(`ui-tests-report.js reported, but ${problems.join('; ')}`);
} catch (e) {
  fail(`ui-tests-report.js: ${e.message.split('\n')[0]}`);
}
