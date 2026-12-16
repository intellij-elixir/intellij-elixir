'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const { plan, otherSteps, readShards } = require('./ui-shards.js');

const A = 'org.elixir_lang.ui.a.ATest';
const B = 'org.elixir_lang.ui.b.BTest';
const C = 'org.elixir_lang.ui.c.CTest';
const any = () => true;
const OTHER_STEPS = 76;

test('the committed ui-shards.json plans, every class it names has a file, and no job passes 360 minutes', () => {
  assert.ok(readShards().length > 1);
});

test('the shard job\'s other steps are the sum of the ui-tests job\'s step limits but the suite step\'s', () => {
  assert.equal(otherSteps([
    'jobs:',
    '  plan:',
    '    timeout-minutes: 5',
    '    steps:',
    '      - name: Read',
    '        timeout-minutes: 1',
    '  ui-tests:',
    '    timeout-minutes: ${{ matrix.shard.job }}',
    '    steps:',
    '      - name: Checkout',
    '        timeout-minutes: 3',
    '      - name: Run the UI suite',
    '        timeout-minutes: ${{ matrix.shard.step }}',
    '      - name: Upload results',
    '        timeout-minutes: 8',
    '  report:',
    '    steps:',
    '      - name: Report',
    '        timeout-minutes: 3',
  ].join('\n')), 11);
});

test('a shard\'s limits follow from its minutes', () => {
  const limits = minutes => {
    const [{ bound, step, job }] = plan({ shards: [{ name: 'all', minutes }] }, any, OTHER_STEPS);
    return { bound, step, job };
  };
  assert.deepEqual(limits(87), { bound: 140, step: 150, job: 230 });
  assert.deepEqual(limits(100), { bound: 150, step: 160, job: 240 });
  assert.deepEqual(limits(111), { bound: 170, step: 180, job: 260 });
});

test('each shard but the last runs the classes it names, and the last runs every other class, each in a job and an artifact of its name', () => {
  const shards = plan({
    shards: [
      { name: 'one', minutes: 10, classes: [A, B] },
      { name: 'two', minutes: 10, classes: [C] },
      { name: 'rest', minutes: 10 },
    ],
  }, any, OTHER_STEPS);
  assert.deepEqual(shards.map(s => [s.title, s.artifact, s.args]), [
    ['UI tests (one)', 'ui-tests-one', `--tests ${A} --tests ${B}`],
    ['UI tests (two)', 'ui-tests-two', `--tests ${C}`],
    ['UI tests (rest)', 'ui-tests-rest', `-PtestUiExclude=${A},${B},${C}`],
  ]);
});

test('a class named twice fails the plan, naming it', () => {
  assert.throws(() => plan({
    shards: [
      { name: 'one', minutes: 10, classes: [A] },
      { name: 'two', minutes: 10, classes: [B, A] },
      { name: 'rest', minutes: 10 },
    ],
  }, any, OTHER_STEPS), new RegExp(`${A} is named by both one and two`));
});

test('a class with no file fails the plan, naming it', () => {
  assert.throws(() => plan({
    shards: [
      { name: 'one', minutes: 10, classes: [A, B] },
      { name: 'rest', minutes: 10 },
    ],
  }, name => name !== B, OTHER_STEPS), new RegExp(`one names ${B}, which has no file`));
});

test('a shard whose job would pass 360 minutes fails the plan', () => {
  assert.throws(() => plan({ shards: [{ name: 'all', minutes: 190 }] }, any, OTHER_STEPS), /all: a 380-minute job/);
});

test('the last shard names no class, and every other shard names one', () => {
  assert.throws(() => plan({ shards: [{ name: 'one', minutes: 10, classes: [A] }] }, any, OTHER_STEPS),
    /one is the last shard, which runs every class the others don't name/);
  assert.throws(() => plan({ shards: [{ name: 'one', minutes: 10 }, { name: 'rest', minutes: 10 }] }, any, OTHER_STEPS),
    /one names no class/);
});

test('two shards of one name fail the plan', () => {
  assert.throws(() => plan({
    shards: [{ name: 'one', minutes: 10, classes: [A] }, { name: 'one', minutes: 10 }],
  }, any, OTHER_STEPS), /two shards are named one/);
});
