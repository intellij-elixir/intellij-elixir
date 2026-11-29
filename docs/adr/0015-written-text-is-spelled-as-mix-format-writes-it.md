---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# Text the IDE writes is spelled as `mix format` writes it; text it shows uses the raw name

## Context and Problem Statement

The problem, step by step:

* A function or atom name can often be spelled more than one way: `Mod.f(x)` and `Mod."f"(x)` are one call.
* Some names can only be spelled quoted:
  * `Mod."g-h"(x)`;
  * `&Mod."empty?!"/1`;
  * a decomposed name after `Mod.`.
* The IDE writes names into source through:
  * completion;
  * rename;
  * inserted captures;
  * the decompiler.
* What it writes must parse where it lands, and should be what the user's formatter would leave.
* `mix format` drops quotes a name doesn't need, so text that keeps the quotes it had is text the formatter rewrites:
  * `Mod."f"(x)` becomes `Mod.f(x)`;
  * `&Mod."f"/1` becomes `&Mod.f/1`;
  * `:"f"` becomes `:f`.

  It does so alike on Elixir:
  * 1.11.4;
  * 1.15.8;
  * 1.20.4.
* The IDE also shows names, and the spelling that suits written text doesn't suit every shown one.

For shown text, quoting a name as `inspect` does fails:

* Elixir's docs-chunk signatures and IEx's `h` show it raw (`snoć(q, x)`, `a-b()`);
* a lookup string beginning with `"` wouldn't match what the user types after `Mod.`.

Showing every name raw fails for a `Module.fun/arity` reference: Elixir's `Exception.format_mfa` quotes the function name wherever `Macro.inspect_atom(:remote_call, fun)` would (`lib/elixir/lib/exception.ex:752-761` at `v1.20.0`).

This concerns `code/InspectAtom.kt`, the completion insert handlers, rename (`model/psi/function/FunctionSymbol.kt`, `model/psi/module/ModuleSymbol.kt`), the decompiler (`beam/decompiler/`), and every feature that shows a name. How is a name spelled in what the IDE writes, and in what it shows?

## Considered Options

* Written text spelled as `mix format` writes it, through one copy of Elixir's rule; a shown name raw, and a `Module.fun/arity` as `Exception.format_mfa` prints it
* Written text keeps the quotes it had
* Shown text spelled as `inspect` quotes the atom
* Every shown name raw, a `Module.fun/arity` included

## Decision Outcome

Chosen option: "Written text spelled as `mix format` writes it, through one copy of Elixir's rule; a shown name raw, and a `Module.fun/arity` as `Exception.format_mfa` prints it", because written text then parses where it lands and stays as the formatter would leave it, while shown text reads as Elixir's own documentation and stack traces do.

* Text written into source takes the spelling for its position from `InspectAtom`, the plugin's one copy of `Macro.inspect_atom/3`: bare where the name needs no quotes, quoted where it does. Such text is:
  * completion's insertion;
  * rename;
  * an inserted capture;
  * decompiled source.
* A definition head or a local call, for which Elixir has no mode, takes the plugin's own rule, `InspectAtom.localCall`: a non-reserved identifier is bare, and anything else is `unquote(...)`.
* An absolute module spelling stays absolute. A module declared `:"Elixir.A.B"` is renamed to `:"Elixir.A.C"`, and a use written `Elixir.A.B` becomes `Elixir.A.C`, because an alias nests inside an enclosing module and an atom doesn't.
* Code asking whether a name needs quotes asks `InspectAtom`.
* Text that shows a bare name shows the name's own characters, byte for byte. Such text is:
  * a signature;
  * a head label;
  * a lookup string;
  * a search target's text.
* Text that shows a function as `Module.fun/arity`, or as a remote call, spells the name as `Exception.format_mfa` does: a debugger frame's title (`debugger/StackFrame.kt`) and a delegation's target in Quick Documentation (`documentation/DelegationBlock.kt`).

### Consequences

* Good, because inserted and renamed code compiles, and the user's formatter leaves it unchanged.
* Good, because a typed prefix matches the lookup string, and a stack frame reads as Elixir's stack trace does.
* Bad, because the plugin keeps its own copy of `Macro.inspect_atom/3` and of the tokenizer's identifier classes, and has to follow both across releases.

### Confirmation

Tests:

* rename a quoted call and assert the quotes go;
* complete a name that needs quotes and assert the quoted insertion;
* complete a non-NFC Erlang name and assert a raw lookup string and a quoted remote-call insertion, compared byte for byte;
* rename an atom-declared module nested in another and assert it stays where it was.

Review rejects code that quotes a name without `InspectAtom`, and shown text that quotes a bare name.
