'use strict';
// Plans the nightly UI suite's shard jobs from .github/ui-shards.json, and writes them as the `shards` output for
// ui-tests.yml's matrix. Each entry: title (the job's name), artifact (its results' artifact name), args (the testUI
// arguments that pick its classes), and its limits in minutes: bound (-PtestUiTimeoutMinutes), step (the suite
// step's) and job (the job's).

const fs = require('fs');
const path = require('path');
const { setOutput, fail } = require('./actions.js');

const ROOT = path.resolve(__dirname, '../..');
// GitHub's ceiling for a job on a hosted runner.
const MAX_JOB = 360;

const ceil10 = n => Math.ceil(n / 10) * 10;

function limits(minutes, otherSteps) {
  const bound = ceil10(1.5 * minutes);
  const step = bound + 10;
  return { bound, step, job: ceil10(step + otherSteps) };
}

// The sum of the shard job's step limits but the suite step's, which is a matrix expression.
function otherSteps(workflow) {
  const lines = workflow.split('\n');
  const start = lines.indexOf('  ui-tests:');
  const end = lines.findIndex((line, i) => i > start && /^ {2}\S/.test(line));
  const sum = (start < 0 ? [] : lines.slice(start, end < 0 ? undefined : end))
    .map(line => /^ {8}timeout-minutes: (\d+)\s*$/.exec(line))
    .reduce((total, m) => total + (m ? Number(m[1]) : 0), 0);
  if (!sum) throw new Error('ui-tests.yml has no ui-tests job with step limits');
  return sum;
}

// `classExists` answers whether a test class has a source file.
function plan({ shards }, classExists, otherStepsMinutes) {
  const names = new Set();
  const namedBy = new Map();
  return shards.map((shard, i) => {
    const last = i === shards.length - 1;
    if (names.has(shard.name)) throw new Error(`two shards are named ${shard.name}`);
    names.add(shard.name);
    const classes = shard.classes || [];
    if (last && classes.length) {
      throw new Error(`${shard.name} is the last shard, which runs every class the others don't name`);
    }
    if (!last && !classes.length) throw new Error(`${shard.name} names no class`);
    for (const name of classes) {
      if (namedBy.has(name)) throw new Error(`${name} is named by both ${namedBy.get(name)} and ${shard.name}`);
      if (!classExists(name)) throw new Error(`${shard.name} names ${name}, which has no file`);
      namedBy.set(name, shard.name);
    }
    const shardLimits = limits(shard.minutes, otherStepsMinutes);
    if (shardLimits.job > MAX_JOB) {
      throw new Error(`${shard.name}: a ${shardLimits.job}-minute job, over ${MAX_JOB}; move a class to another shard`);
    }
    return {
      title: `UI tests (${shard.name})`,
      artifact: `ui-tests-${shard.name}`,
      ...shardLimits,
      args: !last
        ? classes.map(name => `--tests ${name}`).join(' ')
        : (namedBy.size ? `-PtestUiExclude=${[...namedBy.keys()].join(',')}` : ''),
    };
  });
}

const sourceExists = name => fs.existsSync(path.join(ROOT, 'testUI/kotlin', `${name.replace(/\./g, '/')}.kt`));

const read = file => fs.readFileSync(path.join(ROOT, file), 'utf8');

const readShards = () =>
  plan(JSON.parse(read('.github/ui-shards.json')), sourceExists, otherSteps(read('.github/workflows/ui-tests.yml')));

if (require.main === module) {
  try {
    const shards = readShards();
    for (const { title, bound, step, job, args } of shards) {
      console.log(`${title}: bound ${bound}, step ${step}, job ${job}: ${args || 'every class'}`);
    }
    setOutput('shards', JSON.stringify(shards));
  } catch (e) {
    fail(`ui-shards.js: ${e.message}`);
  }
}

module.exports = { plan, otherSteps, readShards };
