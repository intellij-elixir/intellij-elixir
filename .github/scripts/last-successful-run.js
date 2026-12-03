'use strict';
// Head sha of the most recent successful run of this workflow for this ref, or empty when there is
// none. Consumed by code-changed.js, which treats empty as "run the tests".
//
// Gate contract matches code-changed.js: every failure here answers empty rather than throwing, so a
// lookup problem costs a matrix run and never skips one.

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

let sha = '';
let runId = '';
try {
  const repo = process.env.REPO;
  const branch = process.env.BRANCH;
  // Named apart from the `runId` being reported: shadowing it here made the assignment below a
  // write to a const, which threw and left run_id empty while sha still looked right.
  const currentRunId = process.env.RUN_ID;
  // The workflow this run belongs to, so the lookup follows a rename of the file or of `name:`.
  const workflowId = ghJson(`repos/${repo}/actions/runs/${currentRunId}`).workflow_id;
  // The newest run other than this one that `query` lists and `wanted` takes. Read to the end of the list:
  // runs that are not wanted can fill a page.
  const findRun = (query, wanted) => {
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
  // A branch filter also matches a fork pull request opened from a branch of the same name, and that run
  // tested only the subset: a run that tests everything takes a previous run that did too.
  const wantFullRun = isFullRun(process.env.EVENT_NAME);
  let scheduledReads = 0;
  const previous = findRun('status=success', r => {
    if (wantFullRun && !isFullRun(r.event)) return false;
    if (r.event !== 'schedule') return true;
    if (++scheduledReads > MAX_SCHEDULED_READS) {
      throw new Error(`the newest ${MAX_SCHEDULED_READS} scheduled runs read all skipped their tests`);
    }
    return !skippedTests(repo, r.id);
  });
  if (previous) {
    sha = previous.head_sha;
    runId = String(previous.id);
  }
  console.log(previous
    ? `last successful run: ${previous.id} at ${previous.head_sha.slice(0, 9)}`
    : `no previous successful run for ${branch}`);
} catch (e) {
  warn(`could not look up the last successful run, tests will run: ${e.message.split('\n')[0]}`);
}

setOutput('sha', sha);
// The run itself, for callers that want its artifacts rather than just its tree.
setOutput('run_id', runId);
