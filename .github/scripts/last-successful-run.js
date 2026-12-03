'use strict';
// Heads of earlier runs of this workflow for this ref, each empty when there is none:
//   sha       the most recent successful run's, with run_id naming that run
//   baseline  the one code-changed.js compares with: on a schedule event the most recent completed
//             scheduled run whose Changes job succeeded, however the run ended; otherwise sha
//
// Gate contract matches code-changed.js: every failure here answers empty rather than throwing, so a
// lookup problem never skips a matrix run.

const { setOutput, warn } = require('./actions.js');
const { ghJson, runJobs } = require('./gh.js');
const { isFullRun } = require('./run-events.js');

// The run's job from shared-changes.yml, or undefined when it has none.
const changesJob = (repo, runId) => runJobs(repo, runId, 'select(.name == "changes / Changes")')[0];

// A scheduled run that skipped its tests concludes successfully over code that may have failed them.
const skippedTests = (repo, runId) =>
  changesJob(repo, runId)?.steps.some(step => step.name === 'Code changed: false');

// Telling a skip from a tested run costs a jobs read, and each quiet night adds a skip: the lookup gives up
// here rather than outgrow its caller's time limit.
const MAX_SCHEDULED_READS = 20;

const repo = process.env.REPO;
const branch = process.env.BRANCH;
const currentRunId = process.env.RUN_ID;
const event = process.env.EVENT_NAME;

let workflowId;
// The newest run other than this one that `query` lists and `wanted` takes. Read to the end of the list:
// runs that are not wanted can fill a page.
const findRun = (query, wanted) => {
  // The workflow this run belongs to, so the lookup follows a rename of the file or of `name:`.
  workflowId ??= ghJson(`repos/${repo}/actions/runs/${currentRunId}`).workflow_id;
  const perPage = 20;
  for (let page = 1; ; page++) {
    const runs = ghJson(
      `repos/${repo}/actions/workflows/${workflowId}/runs` +
      `?branch=${encodeURIComponent(branch)}&${query}&per_page=${perPage}&page=${page}`
    ).workflow_runs || [];
    const found = runs.find(r => String(r.id) !== String(currentRunId) && wanted(r));
    if (found || runs.length < perPage) return found;
  }
};

// Each lookup answers empty on its own failure, so that one cannot empty the other's answer.
const lookUp = (what, find) => {
  try {
    return find();
  } catch (e) {
    warn(`could not look up ${what}: ${e.message.split('\n')[0]}`);
  }
};

const previous = lookUp('the last successful run', () => {
  // A branch filter also matches a fork pull request opened from a branch of the same name, and that run
  // tested only the subset: a run that tests everything takes a previous run that did too.
  const wantFullRun = isFullRun(event);
  let scheduledReads = 0;
  const found = findRun('status=success', r => {
    if (wantFullRun && !isFullRun(r.event)) return false;
    if (r.event !== 'schedule') return true;
    if (++scheduledReads > MAX_SCHEDULED_READS) {
      throw new Error(`the newest ${MAX_SCHEDULED_READS} scheduled runs read all skipped their tests`);
    }
    return !skippedTests(repo, r.id);
  });
  console.log(found
    ? `last successful run: ${found.id} at ${found.head_sha.slice(0, 9)}`
    : `no previous successful run for ${branch}`);
  return found;
});

const baseline = event !== 'schedule' ? previous : lookUp('the last scheduled run with a verdict', () => {
  // A run whose Changes job did not succeed decided nothing about its head.
  const decided = findRun('event=schedule&status=completed', r => changesJob(repo, r.id)?.conclusion === 'success');
  console.log(decided
    ? `last scheduled run with a verdict: ${decided.id} at ${decided.head_sha.slice(0, 9)}`
    : `no previous scheduled run with a verdict for ${branch}`);
  return decided;
});

setOutput('sha', previous?.head_sha ?? '');
// The run itself, for callers that want its artifacts rather than just its tree.
setOutput('run_id', previous ? String(previous.id) : '');
setOutput('baseline', baseline?.head_sha ?? '');
