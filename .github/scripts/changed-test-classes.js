'use strict';

// The test classes that a pull request's changed files declare, for the job that runs only those.
//
// Read from each file's text, as a file's name doesn't say: `VariableOracleCorpusTestCase.kt` declares forty of
// them, and a `...TestCase` is a test class unless it is abstract.

const fs = require('fs');

const TEST_SOURCE = /^tests\/.*\.(kt|java)$/;
const PACKAGE = /^\s*package\s+([\w.`]+)/m;
// With no indentation, as a nested class runs with the one around it.
const TEST_CLASS = /^((?:@\w+(?:\([^)\n]*\))?\s+|\w+ +)*)class\s+(\w+(?:Test|TestCase))\b/gm;

/** The full names of the test classes that [text], a Kotlin or Java file, declares. */
function testClasses(text) {
  const name = (text.match(PACKAGE)?.[1] ?? '').replaceAll('`', '');
  return [...text.matchAll(TEST_CLASS)]
    .filter(([, modifiers]) => !/\babstract\b/.test(modifiers))
    .map(([, , simple]) => (name ? `${name}.${simple}` : simple));
}

/** The test classes that [files] declare. A file the pull request deletes, or renames away, is not in the checkout. */
function changedTestClasses(files) {
  return files
    .filter((file) => TEST_SOURCE.test(file) && fs.existsSync(file))
    .flatMap((file) => testClasses(fs.readFileSync(file, 'utf8')));
}

module.exports = { changedTestClasses, testClasses };
