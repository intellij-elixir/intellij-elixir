---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# The plugin's answer is Elixir's or Mix's own

## Context and Problem Statement

The problem, step by step:

* Elixir compiles and runs the user's code, and Mix builds the project.
* The plugin answers questions about the same code, and Elixir or Mix answers most of them too, when it compiles or runs it:
  * whether code is valid;
  * what a name is;
  * what a form defines;
  * which copy of a module is loaded;
  * what a signature reads;
  * which files Mix compiles or reads itself.
* Where the plugin's answer differs from theirs, the IDE tells the user something the build and the running code won't do.
* The quickest answer to write is one the plugin works out for itself, from the PSI's shape, from a list of names, or from what reads well.
* Such an answer drifts from Elixir's. Reading what `defdelegate`, `defoverridable`, `quote` or `embed_*` declare from PSI shape alone made every new spelling a new edge case:
  * a lookalike call;
  * parentheses;
  * a pipe;
  * interpolation.

A test doesn't catch the drift when it expects what the plugin answers today: it keeps the wrong answer rather than catching it.

This concerns every answer the plugin gives and every expected answer in its tests. Where do the plugin's answers, and its tests' expected answers, come from, so that the IDE says what Elixir and Mix do?

## Considered Options

* Elixir's or Mix's answer, decided from their own facts
* An answer read from the code's shape, or from a list of names
* Tests that expect what the plugin answers today

## Decision Outcome

Chosen option: "Elixir's or Mix's answer, decided from their own facts", because that is the answer the user's build and running code give, so the IDE and the compiler agree, and a rule taken from Elixir keeps holding as spellings and releases are added.

* Where Elixir or Mix has an answer, the plugin gives that answer, for the release the file is read at. For example:
  * an Erlang function whose name isn't in NFC isn't offered as an unqualified call, since Elixir normalises the identifier and no unqualified call reaches it;
  * a decompiled function's unknown parameters are `arg1`...`argN`, as `Macro.generate_arguments/2` names them (`beam/decompiler/GeneratedArguments.kt`), not `_`, which doesn't compile at a call;
  * bytes that aren't UTF-8 name no atom;
  * Quick Documentation titles a function with the signature Elixir records, as IEx's `h` and ExDoc do.
* A rule is keyed on Elixir's or Mix's own facts, never on a list of names, a guess from a file's content, or the PSI's shape. Such facts are:
  * what the expansion of a form defines;
  * `defoverridable`'s list;
  * Mix's environments (`dev` by default, `test` for test sources);
  * `config_path`;
  * `elixirc_paths`.
* A qualified call `Mod.fun` reaches only `Mod`'s functions, as in Elixir, so the plugin never resolves it to a same-named function in another module.
* Where Elixir has no single answer, the plugin doesn't invent one. Two dependencies that define one module are both kept, never one picked (see "Which copy of a module answers is decided once, by purpose").
* A test's expected answer is Elixir's, run live where it can be, or a recorded ruling where Elixir has none. It is never what `main` does today. Elixir runs live through:
  * the quoter, for `Code.string_to_quoted`;
  * `Code.Fragment`;
  * the compiler.
* A test that needs Elixir fails when Elixir can't give its answer. It is never skipped.
* A known difference from Elixir is recorded in a committed golden of every case's outcome and asserted whole. Nothing reads the golden to skip an assertion.
* A snapshot test, which commits the plugin's own answers over a corpus, is a change detector, not an oracle: it catches an unintended change to any answer, and each diff in it is checked against Elixir in review before the snapshot is regenerated.

### Consequences

* Good, because the IDE says what `mix compile` and the running code will do, on the user's release.
* Good, because a spelling or release Elixir adds falls under the same rule, rather than needing a new branch.
* Bad, because matching Elixir means porting its rules and following them across releases, which costs more than a rule of thumb. The rules include:
  * the tokenizer's identifier classes;
  * `Macro.inspect_atom/3`;
  * the expander.
* Bad, because the test suite needs each supported Elixir and OTP installed to have anything to compare against.

### Confirmation

Review rejects a rule keyed on names or on PSI shape where Elixir decides from something else, and an expected answer copied from the plugin's current output. Tests compare against Elixir live, on every supported Elixir and OTP pair:

* the parser tests quote through Elixir's own parser;
* the expander tests compare with Elixir's expansion;
* the completion-context tests compare with `Code.Fragment`.
