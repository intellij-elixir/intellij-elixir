'use strict';

const { execFileSync } = require('child_process');

const gh = (...args) => execFileSync('gh', ['api', ...args], { encoding: 'utf8', maxBuffer: 1 << 28 });

const ghJson = endpoint => JSON.parse(gh(endpoint));

// `select` is a jq filter over one job. `--jq` runs once per page, so each result goes out as a line of JSON.
const runJobs = (repo, runId, select) =>
  gh('--paginate', `repos/${repo}/actions/runs/${runId}/jobs?per_page=100`, '--jq', `.jobs[] | ${select} | tojson`)
    .split('\n')
    .filter(Boolean)
    .map(line => JSON.parse(line));

module.exports = { ghJson, runJobs };
