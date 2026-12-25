---
status: accepted
date: 2026-11-29
decision-makers: the plugin's maintainers
---

# No slow work under a lock or on a user's gesture

## Context and Problem Statement

The problem, step by step:

* The IntelliJ Platform guards its model (PSI, VFS, the SDK table) with a lock.
* While a read action holds the lock, every write waits, and the EDT with it.
* The EDT also runs the handler of each user's gesture, and the IDE freezes while one runs.
* The EDT waits up to two seconds for a completion contributor (`CodeCompletionHandlerBase.trySynchronousCompletion`, `ide.completion.auto.insert.item.timeout`, at `idea/2026.1.5`).
* Some of the plugin's work is slow:
  * a read of a WSL path goes through IJent, which boots a stopped distribution and blocks until it answers;
  * a call to `mise`, Credo or Dialyzer blocks until the process exits;
  * a cold expansion of a Phoenix router took 3.6 s.
* The easy place for such work is wherever its result is needed: inside the read action that reads the model, or in the handler of the gesture that asks for it.

So slow work run where its result is needed makes the IDE wait on it: every write stalls behind it, or the IDE freezes until it ends.

Work that looks cheap can be slow in the same way, and that was once a bug in the plugin. Its scan of the SDK table compared each SDK Model's home after resolving symlinks (`toRealPath`), which reads the disk. Reading a `\\wsl.localhost\...` home starts that WSL distribution, and the scan covered every SDK Model in the table, running after the platform's save when the window regained focus. So the IDE booted two stopped distributions that no open project used. The fix removed the disk read altogether: each home is canonicalised once, off the lock, when its SDK Model is registered, so the scan compares stored paths that are already canonical, as text, and never reads the disk.

This concerns:

* SDK Model registration and scans;
* Mix dependency sync;
* inspections that run external tools;
* completion;
* navigation;
* the expander.

Where does slow work run, so that the IDE never waits on it?

## Considered Options

* Slow work never runs under a lock or on a gesture
* Slow work stays under the lock, made cancellable with `ProgressManager.checkCanceled()`
* A gesture waits, with a bound, for work that isn't done yet
* A scan resolves each path on disk before comparing it

## Decision Outcome

Chosen option: "Slow work never runs under a lock or on a gesture", because only then can neither a write nor the user wait on I/O, a process or a cold computation.

* Slow work is anything whose time isn't bounded by in-memory data already at hand. It comes in four kinds:
  * I/O: files, including canonicalising a path, checking that a file exists and refreshing the VFS; any path in WSL (`\\wsl.localhost\...`); the network; and starting or waiting on a process (mise, `elixir`, `erl`);
  * waiting on something outside the plugin's control: another thread's result, a lock, or indices being built;
  * cold computation, work not already held: expanding another file, decompiling a `.beam`'s mirror, reading an index;
  * work that grows with the project rather than with the element at hand: walking every module, file or SDK Model.
* Slow work is first eliminated where it can be, as the SDK table scan's disk read was. Only where it can't be eliminated does it run, and then never on a gesture, nor under a lock a write has to wait for: a cancellable background read action, which a write interrupts, may run it, except I/O (next rule).
* File, WSL and process I/O never run under a read or write lock. A function that does such I/O asserts `check(!ApplicationManager.getApplication().holdsReadLock())` (`src/org/elixir_lang/sdk/wsl/WslCompatService.kt`, `mise/Mise.kt`). That check doesn't see a write lock, so a write action does no I/O at all. An inspection that runs an external tool declares `isReadActionNeeded() = false` and reads PSI in its own short read actions (`credo/inspection_tool/Global.kt`).
* A scan of the SDK table compares paths lexically, with no disk access (`WslCompatService.pathsEqualWslAware`). Only the one path the user chose has its symlinks resolved, off the lock.
* A gesture on the EDT, or a contributor the EDT waits for, reads another file's expansion or a `.beam`'s mirror only where it is already held; the file it is in is the one it may expand. Where the work isn't held, the feature offers nothing and warms it in a coalesced `ReadAction.nonBlocking`, so a later gesture has it (`ProjectModules.locateHeld`, `expander/ExpanderWarmUp.kt`).
* Listeners only filter events and emit to a flow that a service debounces. Background work:
  * runs in a service's coroutine scope (`util/ElixirCoroutineService.kt`), never an ad-hoc one;
  * reads in short suspending `readAction`s that a write can cancel;
  * changes the model in one write action applying a plan built outside the lock.

  Only a synchronous platform callback that can't suspend keeps a blocking read action, with `ProgressManager.checkCanceled()` in each loop.
* Threading contracts are declared with the `@Requires...` annotations, and the build turns each into a runtime check. The installed plugin carries the read-lock checks, which log an error and never throw; the classes tests, `testUI` and `runIde` run carry every check: the read-lock checks log there too, and the others throw. A method generated from the grammar has no check of its own: it reaches a hand-written method that has one. An `inline` function's check doesn't reach the callers it is inlined into. A hand-written check stays only where an annotation can't state its contract, such as a check made on some paths only.

### Consequences

* Good, because no scan boots a distribution the user isn't using, and the IDE stays responsive while the plugin:
  * starts processes;
  * reads WSL files;
  * expands code.
* Bad, because a first gesture on cold code offers nothing, and the answer appears only on the next one.
* Bad, because a background read restarts on every write, so work under steady typing can finish later than it would under a held lock.

### Confirmation

The plugin's `holdsReadLock` check fails the tests when I/O runs under a read lock. The platform's `SlowOperations` assertion (`platform/core-api/src/com/intellij/util/SlowOperations.java`) reports the slow operations it instruments on the EDT, in EAP, internal and sandbox IDEs only. The rest is caught in review, which checks that:

* new slow work couldn't have been eliminated instead;
* a new I/O or process call is reached only off the lock;
* a scan predicate is pure;
* a gesture's path expands no other file.

Tests of a cold gesture assert that it offers nothing and expands no other file on its thread, and wait on the warm-up's promise rather than a fixed sleep.
