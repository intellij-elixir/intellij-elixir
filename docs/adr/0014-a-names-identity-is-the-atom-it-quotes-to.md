---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# A name's identity is the atom it quotes to, however it is spelled

## Context and Problem Statement

Elixir accepts one name in many spellings. `:a`, `:"a"`, `:'a'` and `:"\x61"` are one atom; `a:`, `"a":` and `'a':` are one keyword key; `:"Elixir.Foo"`, `Elixir.Foo` and `Foo` are one module. From Elixir 1.14 an unquoted identifier is read in NFC, and the micro sign (U+00B5) as the Greek mu (U+03BC), which look alike, while a quoted atom keeps its bytes. A feature that compares source text, or adds a branch for each spelling it has met, finds one spelling and misses the rest. Quick Documentation once found its target with a branch per syntax shape, so `Mod."f"(x)` and `&Mod."f"/1` documented nothing where the bare forms worked (#4346). GenServer message navigation compared text, so `:"ping"` never matched `:ping` (#4334). A key written one way and read another is the same defect in the index. This concerns the atom a written name is (`lowering/AtomName.kt`), stub and index keys (`Module.indexName`), resolution, completion, usage search, documentation links and `.beam` keys. When are two spellings the same name?

## Considered Options

* The atom the name quotes to, with one encoding for every key
* A branch for each spelling, in each feature that meets it
* Each caller quotes or normalises its own text
* The source spelling carried on the symbol

## Decision Outcome

Chosen option: "The atom the name quotes to, with one encoding for every key", because the atom is what makes two spellings one name, so comparing atoms covers every spelling at once, including ones no test lists, and a key built by one function can't be read two ways.

* Two spellings name the same thing exactly when they quote to the same atom. For an alias or `__MODULE__`, that is the atom after expansion.
* An identity is computed in one place, the lowering's `identifierAtomName` (`src/org/elixir_lang/lowering/Lowering.kt`). Code that checks whether a spelling is accepted (Elixir's identifier rules, its Unicode security checks) or lists the spellings a search looks for may normalise text to do that; it never decides identity.
* `AtomName.of` gives the atom a string represents, at the file's language level. It is null for a name with no static value, such as an interpolated atom or bytes that aren't UTF-8; such a name matches nothing and writes no key.
* A module's key is `Module.indexName(atom)`: the alias for an `Elixir.` atom shaped as an alias, otherwise `:` and the atom. Every producer and every lookup, for source and `.beam` alike, calls it. A change to what keys hold bumps the stub index version (`psi/stub/type/File.java`).
* Every feature gives the same answer for every spelling of a name, at every place a name stands: a call, a capture, `apply`, an MFA tuple, an `import only:` key, a definition head. A fix goes through the site that decides that answer, never through a branch for one spelling.
* Text search, which sees text and not atoms, looks up each spelling Elixir reads as the atom and keeps the hits whose atom matches (`ElixirUsageQueries`).

### Consequences

* Good, because a spelling a user writes for the first time gets the same answer as the bare one, in every feature.
* Bad, because the IDE's word index holds text as typed, so Find Usages asks it for every spelling Elixir reads as one atom: each accented letter composed or decomposed, and the micro sign or the Greek mu, in every combination. That is capped at 256 spellings (eight such characters); a longer name is searched only whole (all composed, all decomposed), so a usage that mixes the forms within it is missed.

### Confirmation

`NameSpellingParsingTestCase` pins that the plugin's quoter gives Elixir's atom for each spelling, on every supported release. Feature tests (`QuotedSpellingQuickDocumentationTest`, `FunctionSpellingUsagesTest`, `SpellingFindUsagesTest`) assert that quoted, escaped, decomposed and micro-sign spellings answer as the plain one does; a spelling that answers differently from its bare sibling is a defect. Review rejects a text comparison of names, a second key encoder, a normalisation that decides identity outside `identifierAtomName`, and a branch for one spelling. Normalising to test acceptance or to list search spellings is not a second identity.
