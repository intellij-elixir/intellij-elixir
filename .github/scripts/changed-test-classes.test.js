'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { changedTestClasses, testClasses } = require('./changed-test-classes.js');

test('every test class of a file is named, whatever the file is called', () => {
  assert.deepEqual(
    testClasses(`package org.elixir_lang.model

abstract class OracleTestCase(private val shard: Int) : PlatformTestCase()

internal class OracleShard00Test : OracleTestCase(0)
class OracleShard01Test : OracleTestCase(1)
`),
    ['org.elixir_lang.model.OracleShard00Test', 'org.elixir_lang.model.OracleShard01Test'],
  );
});

test('a Java test case that is not abstract is a test class', () => {
  assert.deepEqual(testClasses('package a.b;\n\npublic class AtomParsingTestCase extends ParsingTestCase {\n'), ['a.b.AtomParsingTestCase']);
  assert.deepEqual(testClasses('package a.b;\n\npublic abstract class ParsingTestCase {\n'), []);
});

test('an annotated class, a quoted package and a byte order mark are read', () => {
  assert.deepEqual(
    testClasses('\uFEFFpackage a.`fun`\n\n@Suppress("UnstableApiUsage")\n    class FunctionTest : TestCase() {\n    class NestedTest\n}\n'),
    ['a.fun.FunctionTest'],
  );
});

test('a class with no body is not read as a modifier of the next one', () => {
  assert.deepEqual(testClasses('package a.b\n\nabstract class Base\n\nclass ATest : Base()\n'), ['a.b.ATest']);
});

test('a helper, a file outside tests/ and a deleted file give none', (t) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'changed-test-classes-'));
  const from = process.cwd();
  t.after(() => {
    process.chdir(from);
    fs.rmSync(dir, { recursive: true, force: true });
  });
  process.chdir(dir);
  fs.mkdirSync('tests');
  fs.mkdirSync('testUI');
  fs.writeFileSync('tests/Fixture.kt', 'package a\n\nclass Fixture\n');
  fs.writeFileSync('tests/ATest.kt', 'package a\n\nclass ATest\n');
  fs.writeFileSync('testUI/BTest.kt', 'package a\n\nclass BTest\n');

  assert.deepEqual(changedTestClasses(['tests/Fixture.kt', 'tests/ATest.kt', 'testUI/BTest.kt', 'tests/GoneTest.kt', 'README.md']), ['a.ATest']);
});
