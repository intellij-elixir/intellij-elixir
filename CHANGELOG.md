# Changelog

## [Unreleased]

### Breaking changes

- [#4689](https://github.com/intellij-elixir/intellij-elixir/pull/4689) [@sh41](https://github.com/sh41)
  - **For plugins implementing the `org.elixir_lang.packageManager` extension point: `PackageManager.depsStatus` takes an `ElixirSdkSnapshot?` instead of an `Sdk?`.** Change an override of `depsStatus(project, packageVirtualFile, sdk: Sdk?)` to `depsStatus(project, packageVirtualFile, snapshot: ElixirSdkSnapshot?)`; until then the dependency check reports it as unsupported.

- [#4193](https://github.com/intellij-elixir/intellij-elixir/pull/4193) [@sh41](https://github.com/sh41)
  - **The minimum supported IDE is now 2026.1.5 (build 261.27258.48).** Update a 2026.1 IDE to 2026.1.5 or
    newer to keep receiving plugin updates.

- [#4038](https://github.com/intellij-elixir/intellij-elixir/pull/4038) [@joshuataylor](https://github.com/joshuataylor)
  - **The minimum supported IDE is now 2026.1 (build 261.22158.277), raised from 2025.3.** The plugin
    ships against 2026.1.5 and supports 2026.1 through 2026.2. Update to a 2026.1 or newer IDE to keep
    receiving plugin updates.

    > 2026.1 was released in March 2026, 2026.2 was released in July 2026.

    This allows us to integrate with Mise plugin directly for example, which is only available in 2026.1 (261) and later.

### Enhancements

- [#5325](https://github.com/intellij-elixir/intellij-elixir/pull/5325) [@sh41](https://github.com/sh41)
  - **Go to Declaration, Find Usages and Highlight Usages work on a callback's implementation when the behaviour's source isn't attached, such as `GenServer`'s with an Elixir SDK built from source or an Erlang behaviour's.** They open the `@callback` in the decompiled `.beam`, which now lists callbacks with their docs. Refs [#5194](https://github.com/intellij-elixir/intellij-elixir/issues/5194).
  - **Quick Documentation shows such a callback's docs, at its implementation, on its completion item and from a doc link, such as `c:GenServer.init/1` or `GenServer.init/1`.** Refs [#5194](https://github.com/intellij-elixir/intellij-elixir/issues/5194).
- [#5320](https://github.com/intellij-elixir/intellij-elixir/pull/5320) [@sh41](https://github.com/sh41)
  - **Typing `<:` inside a component's tag lists the slots that component declares.** Fixes [#4075](https://github.com/intellij-elixir/intellij-elixir/issues/4075).
  - **A component's or a slot's tag completes the attributes it declares, with the type of each and the required ones marked, and only the special attributes it takes.** One with a `:global` attribute is offered HTML's own too. Inside an attribute's quotes, the strings of its `values:` or `examples:` are listed. Fixes [#4076](https://github.com/intellij-elixir/intellij-elixir/issues/4076).
  - **Ctrl+click on a slot's tag, or on an attribute of a component's or a slot's, goes to the `slot` or `attr` that declares it.** Fixes [#4077](https://github.com/intellij-elixir/intellij-elixir/issues/4077).
  - **Quick Documentation of a component lists its attributes and slots, as Phoenix's own docs do, and an attribute and a slot have their own.** Find Usages of an `attr` or a `slot` lists the tags that use it. Fixes [#5280](https://github.com/intellij-elixir/intellij-elixir/issues/5280).
  - **Component tags and slot tags in HEEx have colours of their own, apart from HTML tags.** Change them in **Settings | Editor | Color Scheme | Elixir**, under **HEEx**. Fixes [#4078](https://github.com/intellij-elixir/intellij-elixir/issues/4078).
- [#5317](https://github.com/intellij-elixir/intellij-elixir/pull/5317) [@sh41](https://github.com/sh41)
  - **The completion list opens by itself after a struct's `%`, a module attribute's `@`, a sigil's `~` and a bitstring's `::`.** Refs [#5172](https://github.com/intellij-elixir/intellij-elixir/issues/5172).
- [#5303](https://github.com/intellij-elixir/intellij-elixir/pull/5303) [@sh41](https://github.com/sh41)
  - **Typing `<.` or `<Layouts.` in a HEEx template lists the components you can use there.** Each comes with its module, and HTML tags are left out. Fixes [#4074](https://github.com/intellij-elixir/intellij-elixir/issues/4074).
  - **In a component's tag, the module and the function are each a link: Ctrl+click on `Layouts` in `<Layouts.app>` opens the module, and on `app` the function.** Quick Documentation shows what it shows for the call.
- [#5301](https://github.com/intellij-elixir/intellij-elixir/pull/5301) [@sh41](https://github.com/sh41)
  - **Quick Documentation on an application config key, at a read such as `Application.get_env(:my_app, :key)` or on its `config` line, lists the lines that set it; with "Run the expander" on, it also shows the value your config files give it in `dev`, `test`, `prod` and your own environments, such as `staging`.** Refs [#5249](https://github.com/intellij-elixir/intellij-elixir/issues/5249).
- [#5285](https://github.com/intellij-elixir/intellij-elixir/pull/5285) [@sh41](https://github.com/sh41)
  - **The New Project, New Module, Mix import and Project from Existing Sources wizards ask for Elixir SDKs with the rows of "Choose Elixir SDK", "Use mise" included, and set a new project's SDK, preselecting the newest Elixir SDK that works.** Refs [#5040](https://github.com/intellij-elixir/intellij-elixir/issues/5040).
- [#5269](https://github.com/intellij-elixir/intellij-elixir/pull/5269) [@sh41](https://github.com/sh41)
  - **Templates in `~H` are highlighted and completed with nothing to turn on.** Fixes [#4143](https://github.com/intellij-elixir/intellij-elixir/issues/4143), [#3678](https://github.com/intellij-elixir/intellij-elixir/issues/3678).
- [#5262](https://github.com/intellij-elixir/intellij-elixir/pull/5262) [@sh41](https://github.com/sh41)
  - **Opening a project that mise specifies an Elixir for offers "Use mise", with "Trust folder in mise" when mise refuses its config, and once mise is chosen, "Configure from mise" is offered whenever a module's SDKs aren't the ones mise specifies.** Refs [#4933](https://github.com/intellij-elixir/intellij-elixir/issues/4933).
- [#5252](https://github.com/intellij-elixir/intellij-elixir/pull/5252) [@sh41](https://github.com/sh41)
  - **Parameter Info between a struct's braces lists its fields with their defaults, marks the ones `@enforce_keys` names, shows the field at the caret in bold and dims the others already given, with "Run the expander" on.** Fixes [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
- [#5226](https://github.com/intellij-elixir/intellij-elixir/pull/5226) [@sh41](https://github.com/sh41)
  - **Quick Documentation on a function that implements a callback links the callback, and shows the callback's documentation where the function has none of its own.** A callback shows only the `@doc` written for it, not one above another callback or function, and one with no `@doc` shows its `@callback` line. A `defdelegate` with no `@doc` shows the documentation of the function it calls, or the callback's where that has none, and now its own `@deprecated`. Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
- [#5227](https://github.com/intellij-elixir/intellij-elixir/pull/5227) [@sh41](https://github.com/sh41)
  - **"Choose Elixir SDK" lists what mise pins for each module as "Use mise: Elixir 1.20.4, Erlang 29.0.6", and OK turns mise on and sets the SDKs up.** Refs [#4933](https://github.com/intellij-elixir/intellij-elixir/issues/4933).
- [#5218](https://github.com/intellij-elixir/intellij-elixir/pull/5218) [@sh41](https://github.com/sh41)
  - **Changing an umbrella's Elixir SDK in Project Structure changes it for all of its apps, and an app's own change, or a pick of a broken Elixir SDK for a module, is refused with the reason.** Fixes [#5088](https://github.com/intellij-elixir/intellij-elixir/issues/5088).
- [#5161](https://github.com/intellij-elixir/intellij-elixir/pull/5161) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, Quick Documentation on a struct's name lists its fields, and both it and completion inside `%Name{}` show each field's default and whether `@enforce_keys` names it.** Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
- [#5152](https://github.com/intellij-elixir/intellij-elixir/pull/5152) [@sh41](https://github.com/sh41)
  - **With the expander on, accepting a struct's name in completion writes its `{}` and opens completion of its fields, and so does typing `{` after one.** Refs [#5143](https://github.com/intellij-elixir/intellij-elixir/issues/5143).
- [#5152](https://github.com/intellij-elixir/intellij-elixir/pull/5152) [@sh41](https://github.com/sh41)
  - **Completing `%_` or `%__MO` as a struct's name offers `__MODULE__`, except, with the expander on, outside a module or in one that defines no struct.** Refs [#5143](https://github.com/intellij-elixir/intellij-elixir/issues/5143).
- [#5134](https://github.com/intellij-elixir/intellij-elixir/pull/5134) [@sh41](https://github.com/sh41)
  - **With Run the expander on, a module attribute's value hint shows a computed value, such as `@sum 1 + 2`, as the expander evaluates it.** Fixes [#4708](https://github.com/intellij-elixir/intellij-elixir/issues/4708).
- [#5047](https://github.com/intellij-elixir/intellij-elixir/pull/5047) [@sh41](https://github.com/sh41)
  - **Basic completion shows and inserts each function with the signature Parameter Info shows, and, with "Run the expander" on, offers what the expander sees: the functions `defexception` generates and a `use` injects, a struct's fields in its braces, none of Kernel's functions an `import Kernel` leaves out, a definition the expander can't be sure of, and, past a call it can't see past, any module's functions for the name typed.** Refs [#4797](https://github.com/intellij-elixir/intellij-elixir/issues/4797).

- [#5073](https://github.com/intellij-elixir/intellij-elixir/pull/5073) [@sh41](https://github.com/sh41)
  - **While exactly one working Elixir SDK is on the machine and no tool manager offers to configure one, the "Elixir SDK not valid" notice and the editor banner lead with "Use <name>", which sets that SDK where each module they name reads its Elixir SDK, its own entry included when that names a missing SDK or one whose home is gone.** Refs [#4874](https://github.com/intellij-elixir/intellij-elixir/issues/4874).

- [#5074](https://github.com/intellij-elixir/intellij-elixir/pull/5074) [@sh41](https://github.com/sh41)
  - **An Elixir SDK added in Project Structure's Project SDK or Module SDK field opens on its own page, with a matching registered Erlang SDK preselected, and the Erlang SDK type shows the BEAM icon.** Refs [#5034](https://github.com/intellij-elixir/intellij-elixir/issues/5034).

- [#5056](https://github.com/intellij-elixir/intellij-elixir/pull/5056) [@sh41](https://github.com/sh41)
  - **The Elixir SDK chooser's Add... in the New Project, New Module and import wizards opens the new Elixir SDK's page, where its Erlang SDK is preselected and chosen, in place of a separate Erlang SDK step.** Refs [#5034](https://github.com/intellij-elixir/intellij-elixir/issues/5034).

- [#5041](https://github.com/intellij-elixir/intellij-elixir/pull/5041) [@sh41](https://github.com/sh41)
  - **An Elixir SDK's broken classpath and Mix folders a module doesn't mark are each told in one notice, and in the editor banner when no other SDK problem of its module comes first, whether or not the SDK status widget is on, and the widget itself posts nothing.** Refs [#4874](https://github.com/intellij-elixir/intellij-elixir/issues/4874).

- [#5044](https://github.com/intellij-elixir/intellij-elixir/pull/5044) [@sh41](https://github.com/sh41)
  - **Rename's preview heads the `as:` it adds to a `defdelegate` with the delegation, the target that keeps its old name and why, and a usage Rename rewrites with more than the new name, such as a bare aliased module or a HEEx `<.component>` tag, keeps the heading Find Usages gives it.** Fixes [#5037](https://github.com/intellij-elixir/intellij-elixir/issues/5037).

- [#5031](https://github.com/intellij-elixir/intellij-elixir/pull/5031) [@sh41](https://github.com/sh41)
  - **A notice, banner or "Can't run" report for an Elixir SDK with no working Erlang SDK, or whose OTP doesn't match its Erlang SDK, offers "Choose Erlang SDK..." to open that Elixir SDK's page, one for an Elixir SDK whose home is gone offers "Edit SDK...", and the Elixir SDK chooser warns when a picked SDK's OTP doesn't match, still allowing OK.** Refs [#4874](https://github.com/intellij-elixir/intellij-elixir/issues/4874).

- [#5028](https://github.com/intellij-elixir/intellij-elixir/pull/5028) [@sh41](https://github.com/sh41)
  - **An Erlang SDK moved to another home renames, at Apply, the Elixir SDKs the plugin named after it, and its page names them beforehand; in IntelliJ IDEA it also takes the new home's code paths and version, and the Elixir SDKs on it take those code paths.** Refs [#4877](https://github.com/intellij-elixir/intellij-elixir/issues/4877).

- [#5018](https://github.com/intellij-elixir/intellij-elixir/pull/5018) [@sh41](https://github.com/sh41)
  - **Basic completion offers what Elixir's own completion offers at more carets: a module name's next segment, module names at a `defmodule`, `defprotocol` or `defimpl` name, the attributes Elixir reserves after an `@` in a module's body, only operators at an operator, in a capture a function of any arity, inserted without parentheses, and before an operator with a space a function with its parentheses, as with no space; a capture's arity written in hexadecimal, octal or binary now resolves; and a name headed by `__MODULE__`, such as `__MODULE__.Child`, or an alias of one, now resolves under the module itself, and Find Usages counts it there only, even where an alias takes the module's name, as do a `defimpl`'s `for:` and protocol written so, and a `defimpl` without `for:`.** Refs [#4797](https://github.com/intellij-elixir/intellij-elixir/issues/4797).

- [#5022](https://github.com/intellij-elixir/intellij-elixir/pull/5022) [@sh41](https://github.com/sh41)
  - **A module whose Elixir SDK is missing or can't run, or whose Erlang SDK's OTP differs from the one its Elixir was built for, gets one notice per problem, shared by every module or Elixir SDK with it, with the SDK status widget off too, and a run, Credo, Dialyzer, `mix new` or the dependency actions say why they can't start, with the notice's links.** Refs [#4874](https://github.com/intellij-elixir/intellij-elixir/issues/4874).

- [#5010](https://github.com/intellij-elixir/intellij-elixir/pull/5010) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, an `import Module, only: [...]` key that names no public function or macro of `Module` is reported as Elixir reports it: "cannot import Module.name/arity because it is undefined or private".** Refs [#4765](https://github.com/intellij-elixir/intellij-elixir/issues/4765).

- [#5004](https://github.com/intellij-elixir/intellij-elixir/pull/5004) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a template or `~H` whose `<% %>` tags hold operators, sigils, interpolation or more than one line, and a `quote` whose `line:`, `file:`, `context:` or `bind_quoted:` value holds a call, are evaluated as Elixir evaluates them, so a `~p` in a template whose tags hold such text offers the routes of its module's router.** Refs [#4851](https://github.com/intellij-elixir/intellij-elixir/issues/4851).

- [#5005](https://github.com/intellij-elixir/intellij-elixir/pull/5005) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, calls into compiled modules, such as dependencies' and Elixir's own, are answered faster.** Refs [#4993](https://github.com/intellij-elixir/intellij-elixir/issues/4993).

- [#4997](https://github.com/intellij-elixir/intellij-elixir/pull/4997) [@sh41](https://github.com/sh41)
  - **An Elixir SDK the plugin named is renamed to match a new Erlang SDK or home picked on its page, and a project that was closed while one of its Elixir SDKs was renamed opens on the new name.** Refs [#4877](https://github.com/intellij-elixir/intellij-elixir/issues/4877).

- [#5000](https://github.com/intellij-elixir/intellij-elixir/pull/5000) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a call the expander can't fully evaluate is taken to succeed inside a `try` as it is outside one, and `String.to_integer/1` and the other calls that always give an integer are known to give one.** Refs [#4940](https://github.com/intellij-elixir/intellij-elixir/issues/4940).

- [#4996](https://github.com/intellij-elixir/intellij-elixir/pull/4996) [@sh41](https://github.com/sh41)
  - **A `.exs` script runs from its context menu, Ctrl+Shift+F10 or the run icon on its first line, as `mix run`, `elixir` or `iex -S mix run` (a `.iex.exs` as `iex --dot-iex FILE -S mix`), and the plugin's run configuration types now sit together in Add New Configuration, as Elixir, Elixir Distillery Release CLI, Elixir IEx, Elixir IEx Mix, Elixir Mix, Elixir Mix ESpec and Elixir Mix ExUnit.** Refs [#4893](https://github.com/intellij-elixir/intellij-elixir/issues/4893).

- [#4995](https://github.com/intellij-elixir/intellij-elixir/pull/4995) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a `.heex` template's components resolve in, and tag-name completion offers them from, the module that embeds the template, and a `~p` in it offers the routes of the router that module names; with "Enable ~H Sigil HEEx language injection" on, so does a `~p` inside `~H`.** Refs [#4850](https://github.com/intellij-elixir/intellij-elixir/issues/4850).

- [#4992](https://github.com/intellij-elixir/intellij-elixir/pull/4992) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, the Elixir references inspection reports a remote macro called where its module isn't required; with either setting, a remote call of another module's private function is reported, and Go To Declaration and Find Usages no longer treat it as a call of that function.** Refs [#4765](https://github.com/intellij-elixir/intellij-elixir/issues/4765).

- [#4973](https://github.com/intellij-elixir/intellij-elixir/pull/4973) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a call written in a `quote` resolves to the definition in each module that uses the quote, in Go To Declaration, Quick Documentation, Parameter Info and highlighting, instead of to the quote's own module's definition marked unconfirmed.** Refs [#4836](https://github.com/intellij-elixir/intellij-elixir/issues/4836).

- [#4976](https://github.com/intellij-elixir/intellij-elixir/pull/4976) [@sh41](https://github.com/sh41)
  - **The Elixir SDK chooser shows an umbrella project as one row, named for the umbrella and listing its apps under it, and OK gives those apps the umbrella's SDK; opening the chooser from an app's file focuses the umbrella's row.** Refs [#4859](https://github.com/intellij-elixir/intellij-elixir/issues/4859).

- [#4968](https://github.com/intellij-elixir/intellij-elixir/pull/4968) [@sh41](https://github.com/sh41)
  - **In a project you have not trusted, the plugin no longer starts `mix`, `elixir`, `iex` or a tool manager by itself, and asks you to trust the project before a run, debug session, build, `mix format`, Credo, Dialyzer or New Module starts one, while importing with no project open fetches dependencies only into a folder you trust.** Refs [#4934](https://github.com/intellij-elixir/intellij-elixir/issues/4934).

- [#4952](https://github.com/intellij-elixir/intellij-elixir/pull/4952) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, the ExUnit run gutter marks the tests the expander finds a module registers, such as a test a macro writes or one in an `ExUnit.Case` module whose name does not end in `Test`, instead of following call names.** Refs [#4905](https://github.com/intellij-elixir/intellij-elixir/issues/4905).

- [#4947](https://github.com/intellij-elixir/intellij-elixir/pull/4947) [@sh41](https://github.com/sh41)
  - **The index now records the modules each `use`, `require`, `import` and `@before_compile` names, so the files that inject a module's `quote` can be found without parsing them; Elixir files are indexed again once after updating.** Refs [#4836](https://github.com/intellij-elixir/intellij-elixir/issues/4836).

- [#4931](https://github.com/intellij-elixir/intellij-elixir/pull/4931) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a `defimpl` pairs with the protocol Elixir expands its name to, such as `Outer.P` for `defimpl P` beside `Outer`'s own `defprotocol P`, or `Str.Chars` for `alias Str.Chars, as: SC; defimpl SC`, in Go To Implementation, Go To Super, rename and the protocol's gutter icons.** Refs [#4835](https://github.com/intellij-elixir/intellij-elixir/issues/4835).
  - **With "Run the expander" off, a `defimpl`'s functions pair with the protocol the aliases in scope give its name, as `@protocol` does, such as `X.P` for `alias X.P; defimpl P`, in Go To Super, Go To Declaration, rename, Find Usages and the `defimpl`'s gutter icons, where they paired with none.** Refs [#4835](https://github.com/intellij-elixir/intellij-elixir/issues/4835).
  - **Go To Implementation from a compiled protocol finds its implementations, which it never did.** Refs [#4835](https://github.com/intellij-elixir/intellij-elixir/issues/4835).

- [#4926](https://github.com/intellij-elixir/intellij-elixir/pull/4926) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, code Elixir runs while it compiles can call an Erlang-compiled module, such as `:queue`, `:orddict` or a dependency's `yecc` parser, and the plugin now runs that module's functions from the abstract code its `.beam` keeps instead of stopping at the call, so the definitions the code goes on to generate are found.** Refs [#4865](https://github.com/intellij-elixir/intellij-elixir/issues/4865).

- [#4924](https://github.com/intellij-elixir/intellij-elixir/pull/4924) [@sh41](https://github.com/sh41)
  - **A project uses one tool manager, chosen under Settings > Languages & Frameworks > Elixir > Tool Managers, or none, which is the default, and no tool manager runs in a project you have not trusted.** Refs [#4911](https://github.com/intellij-elixir/intellij-elixir/issues/4911).

- [#4922](https://github.com/intellij-elixir/intellij-elixir/pull/4922) [@sh41](https://github.com/sh41)
  - **With "Enable ~H Sigil HEEx language injection" on, Find Usages of an operator, or of a name written with an escape, reads only the `~H`, `~E` and `~L` templates that spell it, where an operator's search read every template and a name's every one holding an escape or a non-ASCII character.** Refs [#4896](https://github.com/intellij-elixir/intellij-elixir/issues/4896).

- [#4886](https://github.com/intellij-elixir/intellij-elixir/pull/4886) [@sh41](https://github.com/sh41)
  - **The Elixir SDK chooser's rows list the Elixir installs found on this machine, and picking one or adding one from disk opens the new SDK's settings over the chooser with its Erlang SDK already chosen where one matches, while a row holding a broken SDK shows Edit SDK... to fix it there.** Refs [#4859](https://github.com/intellij-elixir/intellij-elixir/issues/4859).

- [#4871](https://github.com/intellij-elixir/intellij-elixir/pull/4871) [@sh41](https://github.com/sh41)
  - **The Elixir SDK chooser shows a row for each Elixir module, and on IntelliJ IDEA a Project SDK row above them, so one dialog sets every module's SDK; each row offers the SDK mise pins in that module's folder, and OK writes only the rows whose SDK differs from what the module has.** Refs [#4859](https://github.com/intellij-elixir/intellij-elixir/issues/4859).
  - **The chooser and the New Project and import wizards refuse an Elixir SDK whose home directory is gone, naming that directory, as they already refused one whose Erlang SDK's home is gone.** Refs [#4859](https://github.com/intellij-elixir/intellij-elixir/issues/4859).

- [#4875](https://github.com/intellij-elixir/intellij-elixir/pull/4875) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a deep recursion in code Elixir runs while it compiles gives the same answer on every machine: it runs on threads with a stack the plugin sets, up to 20,000 calls deep, and gestures on the UI thread, such as Highlight Usages in File, answer from what is already expanded instead of waiting for an expansion.** Refs [#4853](https://github.com/intellij-elixir/intellij-elixir/issues/4853).

- [#4864](https://github.com/intellij-elixir/intellij-elixir/pull/4864) [@sh41](https://github.com/sh41)
  - **Basic completion offers block keywords, operators, bitstring modifiers, and sigil letters and delimiters as Elixir's own completion does, matches module atoms by the name typed after a `:` or inside an atom's quotes, and writes each name it inserts so that the project's Elixir version parses it.** Refs [#4797](https://github.com/intellij-elixir/intellij-elixir/issues/4797).

- [#4830](https://github.com/intellij-elixir/intellij-elixir/pull/4830) [@sh41](https://github.com/sh41)
  - **Basic completion offers what Elixir's own completion offers at more carets: only module names after `alias`, `import` and `require`, no module names at a definition's name, `run!` alone at `run!|(x)`, module atoms after a `:`, no `_` as a variable and nothing inside an operator such as `&+|/2`; and Tab replaces the whole operator the caret is in.** Refs [#4797](https://github.com/intellij-elixir/intellij-elixir/issues/4797).

- [#4829](https://github.com/intellij-elixir/intellij-elixir/pull/4829) [@sh41](https://github.com/sh41)
  - **In PyCharm and the other IDEs without Project Structure, adding an Elixir SDK in Settings no longer asks for an Erlang SDK in a dialog: the new SDK's page takes the matching one or asks for it there, a saved Elixir SDK whose Erlang SDK isn't valid shows "An Erlang SDK must be chosen." and is refused only once you edit it, and Cancel takes out what an unapplied add or a refused Apply left behind.** Refs [#4828](https://github.com/intellij-elixir/intellij-elixir/issues/4828).

- [#4827](https://github.com/intellij-elixir/intellij-elixir/pull/4827) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, the undefined-module inspection reads what the macro expander finds, so a module a `@before_compile` callback creates is no longer reported, and in the callback's own file the references inspection reads its functions, while an undefined module after a `use` the expander expands, and a router's `Helpers` where the router makes none, are now reported; the undefined-module inspection with the expander off, and the undefined-type inspection, now check the Elixir inside `~H` templates.** Refs [#4821](https://github.com/intellij-elixir/intellij-elixir/issues/4821).

- [#4795](https://github.com/intellij-elixir/intellij-elixir/pull/4795) [@sh41](https://github.com/sh41)
  - **On Project Structure, Add Elixir SDK from disk no longer asks for an Erlang SDK in a dialog: the new SDK's page takes the matching one or asks for it there, and every new Elixir SDK is named after its Erlang SDK.** Refs [#4793](https://github.com/intellij-elixir/intellij-elixir/issues/4793).

- [#4811](https://github.com/intellij-elixir/intellij-elixir/pull/4811) [@sh41](https://github.com/sh41)
  - **A call with parentheses shows the name of the parameter each argument fills as an inlay hint, where the function has one definition at the call's arity and its names are not made up (on by default; turn it off under Settings | Editor | Inlay Hints, in Parameter names). Parameter Info highlights the parameter a piped call's argument fills, and shows no signature in a definition's or `@spec`'s head, at a bitstring option such as `size(8)` or at Ecto's `assoc`. Go to Definition at a variable in what a typespec's `unquote` unquotes, inside a macro's `quote`, goes only to the macro's variable, not also to a type variable of the same name.** Fixes [#4142](https://github.com/intellij-elixir/intellij-elixir/issues/4142). Refs [#4708](https://github.com/intellij-elixir/intellij-elixir/issues/4708).

- [#4798](https://github.com/intellij-elixir/intellij-elixir/pull/4798) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, the Elixir references inspection reports an undefined local call on Elixir 1.14 and earlier too, where Elixir stops compiling the module at it.** Refs [#4765](https://github.com/intellij-elixir/intellij-elixir/issues/4765).

- [#4788](https://github.com/intellij-elixir/intellij-elixir/pull/4788) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, Go to Declaration, Ctrl+Click and Highlight Usages in File read what the macro expander finds, offering each copy of a definition it can't choose between, though Find Usages and rename don't start from one, and a call into a module the expander hasn't expanded yet finds less the first time and finds it once that module is expanded in the background; with it off, Go to Declaration on a compiled function with several clauses offers each clause, where it jumped to the first.** Refs [#4758](https://github.com/intellij-elixir/intellij-elixir/issues/4758).

- [#4780](https://github.com/intellij-elixir/intellij-elixir/pull/4780) [@sh41](https://github.com/sh41)
  - **A module attribute read outside a `quote` shows its value as an inlay hint when the value is a literal, and `@for` and `@protocol` show their module; the "Elixir module attributes" fold is replaced by this hint, which is on by default and turned off under Settings | Editor | Inlay Hints, in Values, where an off-by-default hint shows the module each `__MODULE__` outside a `quote` names.** Refs [#4708](https://github.com/intellij-elixir/intellij-elixir/issues/4708).

- [#4790](https://github.com/intellij-elixir/intellij-elixir/pull/4790) [@sh41](https://github.com/sh41)
  - **On Project Structure, a new Elixir SDK takes the newest Erlang SDK whose OTP release matches its build and is named after it until you type a name, and a saved Elixir SDK whose Erlang SDK isn't valid shows "An Erlang SDK must be chosen." and is refused only once you edit it.** Refs [#4787](https://github.com/intellij-elixir/intellij-elixir/issues/4787).

- [#4738](https://github.com/intellij-elixir/intellij-elixir/pull/4738) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a module that reads files while it compiles, such as one that uses `embed_templates`, a LiveView with its template in a `.html.heex` file beside it, or one that lists files with `Path.wildcard`, compiles in the expander, and compiles again when a file it read is saved or a file is created or deleted where it looked.** Refs [#4731](https://github.com/intellij-elixir/intellij-elixir/issues/4731).

- [#4752](https://github.com/intellij-elixir/intellij-elixir/pull/4752) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, the Elixir references inspection reads what the macro expander finds, so it no longer reports calls of functions that macros, an unquoted name or a `Mix.env()` branch define, or `module_info` and `__info__`, and reports a call only where the expander is sure nothing defines it.** Refs [#4740](https://github.com/intellij-elixir/intellij-elixir/issues/4740).

- [#4728](https://github.com/intellij-elixir/intellij-elixir/pull/4728) [@sh41](https://github.com/sh41)
  - **Quick Documentation and Parameter Info group a function's arities as Elixir does, and title a function defined under an unquoted name by the parameters written for it; with "Run the expander" on, a compiled function found past code the expander can't follow is documented from its library's source.** Refs [#4682](https://github.com/intellij-elixir/intellij-elixir/issues/4682), [#4499](https://github.com/intellij-elixir/intellij-elixir/issues/4499).

- [#4710](https://github.com/intellij-elixir/intellij-elixir/pull/4710) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a module that uses `Phoenix.Component` and writes its markup in `~H` compiles in the expander, so the functions and components it defines are known, and a module that imports it, such as one that uses a Phoenix app's `:html`, compiles too; and where a `mix.exs` gives a key twice, in `project/0` or in a dependency's options, or defines `project/0` twice or in a module beside the one that uses `Mix.Project`, dependency sync, test file detection and the expander read the one Mix reads.** Refs [#4704](https://github.com/intellij-elixir/intellij-elixir/issues/4704).

- [#4698](https://github.com/intellij-elixir/intellij-elixir/pull/4698) [@sh41](https://github.com/sh41)
  - **Quick Documentation shows on a function name written quoted or escaped in a remote call or a capture, such as `Q."hello"("b")`, on `%__MODULE__{}`, and on a call of a function a `defexception` in your project defines, and a function link in documentation opens what a call of that name documents, such as your own `message/1` over the one `defexception` writes; with "Run the expander" on, Quick Documentation and Parameter Info answer from what the macro expander finds, and Quick Documentation says when it could not confirm a definition.** Refs [#4682](https://github.com/intellij-elixir/intellij-elixir/issues/4682).

- [#4703](https://github.com/intellij-elixir/intellij-elixir/pull/4703) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a file's first highlighting after opening a project no longer decompiles each `.beam` whose macros it uses, so it is faster.** Refs [#4676](https://github.com/intellij-elixir/intellij-elixir/issues/4676).

- [#4697](https://github.com/intellij-elixir/intellij-elixir/pull/4697) [@sh41](https://github.com/sh41)
  - **The expander follows `Code.require_file`, `Code.compile_file`, `Code.eval_file`, `Code.eval_string` and `Code.eval_quoted` in a project's config files and in module bodies, so the modules and config the code they run defines reach the code after it, and `Code.ensure_compiled` finds a module that code loaded.** Refs [#4673](https://github.com/intellij-elixir/intellij-elixir/issues/4673).

- [#4695](https://github.com/intellij-elixir/intellij-elixir/pull/4695) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, completion inside `~p` offers the paths of the routes of the router the module's `use Phoenix.VerifiedRoutes` names, under the path typed so far with an interpolation standing for a segment, and accepting one writes each dynamic segment as an empty interpolation; a router not yet expanded is expanded in the background, so its paths are offered from the next completion, and a router that stops, with helpers on once it has more than a few routes and with helpers off once it has many, offers none ([#4688](https://github.com/intellij-elixir/intellij-elixir/issues/4688)).** Fixes [#4597](https://github.com/intellij-elixir/intellij-elixir/issues/4597).

- [#4696](https://github.com/intellij-elixir/intellij-elixir/pull/4696) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a Phoenix 1.8 controller compiles in the expander, and a module body's `cond`, `with`, and `try` with an `else` but no `rescue` or `catch` run only the body Elixir chooses, so an attribute written or a function defined there is known afterwards, as for `case` and `if`.** Refs [#4694](https://github.com/intellij-elixir/intellij-elixir/issues/4694).

- [#4692](https://github.com/intellij-elixir/intellij-elixir/pull/4692) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a Phoenix router compiles in the expander, `helpers: false` too, so another file's calls to its `Routes` helpers resolve, and go to declaration on one lands on the router's `defmodule` line; a router can still stop, with helpers on once it has more than a few routes and with helpers off once it has many ([#4688](https://github.com/intellij-elixir/intellij-elixir/issues/4688)).** Refs [#4597](https://github.com/intellij-elixir/intellij-elixir/issues/4597).

- [#4690](https://github.com/intellij-elixir/intellij-elixir/pull/4690) [@sh41](https://github.com/sh41)
  - **Quick Documentation heads a function with the signature Elixir records for it, then its `@spec`s, then each clause's head as written, and Parameter Info names parameters by that signature, such as `connected?(socket)`, in source and compiled modules alike; completion names the parameters of the functions `defexception` and EEx write by it too.** Refs [#4609](https://github.com/intellij-elixir/intellij-elixir/issues/4609) and [#4682](https://github.com/intellij-elixir/intellij-elixir/issues/4682).

- [#4679](https://github.com/intellij-elixir/intellij-elixir/pull/4679) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, the names a `defdelegate`, an `EEx.function_from_*` call, a `Mix.Generator` embed and a clause's `unquote(:name)` write are coloured as the declarations the macro expander finds they make.** Refs [#4596](https://github.com/intellij-elixir/intellij-elixir/issues/4596).

- [#4671](https://github.com/intellij-elixir/intellij-elixir/pull/4671) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a file created, deleted, moved or written on disk re-expands only the files whose answers it can change, not every file the expander holds, and a `.beam` rewritten so it no longer defines a module stops answering with that module's old functions.** Refs [#4593](https://github.com/intellij-elixir/intellij-elixir/issues/4593).

- [#4670](https://github.com/intellij-elixir/intellij-elixir/pull/4670) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a call is coloured by what the macro expander finds it calls, so a call to a function or macro that a macro defines gets its function or macro colour.** Refs [#4596](https://github.com/intellij-elixir/intellij-elixir/issues/4596).

- [#4655](https://github.com/intellij-elixir/intellij-elixir/pull/4655) [@sh41](https://github.com/sh41)
  - **The expander reads a project's config files past values only the build machine knows, and past a `try` that rescues an application environment read, so the keys beside them, such as a generated Phoenix project's `dev_routes`, keep the values the config gives them.** Refs [#4636](https://github.com/intellij-elixir/intellij-elixir/issues/4636).

- [#4667](https://github.com/intellij-elixir/intellij-elixir/pull/4667) [@sh41](https://github.com/sh41)
  - **On Project Structure, an Elixir SDK added from a detected install opens its own page and asks for its Erlang SDK there, Apply is refused until one is chosen, and the Erlang step no longer refuses an Erlang SDK another Elixir SDK on that install already uses.** Refs [#4666](https://github.com/intellij-elixir/intellij-elixir/issues/4666).

- [#4661](https://github.com/intellij-elixir/intellij-elixir/pull/4661) [@sh41](https://github.com/sh41)
  - **The Elixir SDK chooser offers mise's Elixir and Erlang as a radio choice beside "Use another SDK:", Manage SDKs... opens Project Structure on its SDKs page, and Add... no longer hangs on a WSL project.** Refs [#4660](https://github.com/intellij-elixir/intellij-elixir/issues/4660).

- [#4653](https://github.com/intellij-elixir/intellij-elixir/pull/4653) [@sh41](https://github.com/sh41)
  - **Importing a Mix project, Create project from existing sources and Project Structure's New Module pick the Elixir SDK from a list of the existing ones, each with its Erlang SDK and none preselected; every module an import makes gets the pick, and `mix deps.get` runs on it. A ticked "Use mise's environment" applies to the import's `mix deps.get` and to `mix new`, and adding a Mix project to an open project fetches its dependencies with that project's environment. Project Structure's Import Module imports the folder chosen, not the open project's, and offers the tool manager's SDK for that folder; both imports, Project Structure's included, set up the Mix dependencies' libraries once their modules are added; Cancel in Project Structure drops a module New Module made.** Part of [#4623](https://github.com/intellij-elixir/intellij-elixir/issues/4623).

- [#4651](https://github.com/intellij-elixir/intellij-elixir/pull/4651) [@sh41](https://github.com/sh41)
  - **The Elixir SDK chooser, File > New > Project and File > New > Module offer the Elixir and Erlang that mise pins for the project before mise is turned on, with boxes to turn it and its environment on, or show mise's message when its config isn't trusted.** Part of [#4623](https://github.com/intellij-elixir/intellij-elixir/issues/4623).

- [#4647](https://github.com/intellij-elixir/intellij-elixir/pull/4647) [@sh41](https://github.com/sh41)
  - **File > New > Project and File > New > Module with the Elixir generator pick the Elixir SDK from a list of the existing ones, each with its Erlang SDK and none preselected, or add one, and New Module makes its own module instead of setting the SDK of the project's existing module.** Part of [#4623](https://github.com/intellij-elixir/intellij-elixir/issues/4623).

- [#4640](https://github.com/intellij-elixir/intellij-elixir/pull/4640) [@sh41](https://github.com/sh41)
  - **The editor banner's "Choose Elixir SDK...", the SDK widget's first item and Tools > Elixir > Choose Elixir SDK... pick a module's Elixir SDK from a list of the existing ones, each with its Erlang SDK, or add one, and set it where the IDE reads it: the module or project SDK on IntelliJ IDEA, where other modules that aren't Elixir modules keep the SDK they had, the Elixir facet on the other IDEs; Reconfigure Elixir Module Setup no longer changes module SDKs.** Part of [#4623](https://github.com/intellij-elixir/intellij-elixir/issues/4623).

- [#4638](https://github.com/intellij-elixir/intellij-elixir/pull/4638) [@sh41](https://github.com/sh41)
  - **On the Elixir SDKs and Internal Erlang SDKs settings pages of IDEs other than IntelliJ IDEA, an SDK can be renamed, and the pages keep up with SDKs added, removed or changed elsewhere, such as by "Configure from mise", instead of an Apply undoing those changes.** Refs [#4087](https://github.com/intellij-elixir/intellij-elixir/issues/4087).

- [#4630](https://github.com/intellij-elixir/intellij-elixir/pull/4630) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a module that macro code creates with `Module.create/3`, such as the one an Ecto inline embedded schema defines, is known with its functions.** Refs [#4597](https://github.com/intellij-elixir/intellij-elixir/issues/4597).

- [#4633](https://github.com/intellij-elixir/intellij-elixir/pull/4633) [@sh41](https://github.com/sh41)
  - **Adding an Elixir SDK asks for its install, then which Erlang it runs on, showing each Erlang's OTP and preselecting none, and leaves the new SDK selected; an Elixir SDK's Erlang changes only when you pick one, and deleting its Erlang SDK, renaming it or changing its home, even from the welcome screen, keeps it paired, loading a new home's Erlang modules, or asks which to use instead.** Refs [#4087](https://github.com/intellij-elixir/intellij-elixir/issues/4087).

- [#4625](https://github.com/intellij-elixir/intellij-elixir/pull/4625) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a module using Phoenix's verified routes no longer stops at its first `~p`, `path` or `url`, so its functions after them are known.** Refs [#4597](https://github.com/intellij-elixir/intellij-elixir/issues/4597).

- [#4622](https://github.com/intellij-elixir/intellij-elixir/pull/4622) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, tail-recursive code that a macro runs at expansion, such as the EEx tokenizer walking a long template in Makeup's HTML style, no longer stops its module as too deep, and matching the rest of a long binary runs faster.** Refs [#4604](https://github.com/intellij-elixir/intellij-elixir/issues/4604).

- [#4616](https://github.com/intellij-elixir/intellij-elixir/pull/4616) [@sh41](https://github.com/sh41)
  - **The expander now says which of its answers may not be the one Elixir gives, past code it can't follow or where several copies of a module could load, and also finds in the index the definitions such code could bring in; each feature keeps the answer it gives today until it is changed to use them.** Refs [#4611](https://github.com/intellij-elixir/intellij-elixir/issues/4611).

- [#4615](https://github.com/intellij-elixir/intellij-elixir/pull/4615) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a `Logger` call in a function, such as `Logger.info/1` or `Logger.log/2`, and `String.to_charlist/1` in a macro no longer stop the expander at their module, so across six projects 500 more modules on Elixir 1.20 and 362 on 1.11 are followed to their end.** A long EEx template compiled at expansion, such as Makeup's HTML style's, now stops its module where it overflows the stack. Refs [#4578](https://github.com/intellij-elixir/intellij-elixir/issues/4578).

- [#4601](https://github.com/intellij-elixir/intellij-elixir/pull/4601) [@sh41](https://github.com/sh41)
  - **The expander now follows a module that uses `Ecto.Schema` to its end, so a schema's struct, `__schema__/1,2` and `__changeset__/0` are known, and a module with `@derive` goes on past a protocol's `__deriving__` macro rather than stopping there.** On Ecto 3.12 and earlier, other files still don't see a schema's functions, and an inline `embeds_one` or `embeds_many` with a `do` block still stops its module. Refs [#4591](https://github.com/intellij-elixir/intellij-elixir/issues/4591).

- [#4599](https://github.com/intellij-elixir/intellij-elixir/pull/4599) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, code after a point the expander can't follow keeps what a `use` had already imported or aliased by then, so in a LiveView `def`, `connected?` and `assign` resolve to Phoenix's.** Refs [#4595](https://github.com/intellij-elixir/intellij-elixir/issues/4595).

- [#4592](https://github.com/intellij-elixir/intellij-elixir/pull/4592) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a module no longer stops being expanded at a `~r` sigil or at `use Mix.Task`, and valid `%{@key => value}` patterns and `quote bind_quoted: binding()` no longer count as errors.** Refs [#4584](https://github.com/intellij-elixir/intellij-elixir/issues/4584).

- [#4583](https://github.com/intellij-elixir/intellij-elixir/pull/4583) [@sh41](https://github.com/sh41)
  - **The expander now sees a module that uses `Phoenix.Component` as Elixir compiles it, with its `__components__/0`, each component's wrapper function and `__global__?/1`, unless a `~H` comes before the end of the module; and an `@assign` in a `.leex` component template now resolves through parenthesised `live_component/3` and `live_modal/3` calls and qualified module names, and no longer through a `live_component/3` that isn't LiveView's or a `live_modal/3` in a library.** Refs [#4576](https://github.com/intellij-elixir/intellij-elixir/issues/4576).

- [#4575](https://github.com/intellij-elixir/intellij-elixir/pull/4575) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a setting in a file that `import_config` reaches from a subfolder, such as `config/prod/database.exs`, now counts: Go To from a read reaches it, completion offers its key and the unread config key inspection counts it.** Refs [#4539](https://github.com/intellij-elixir/intellij-elixir/issues/4539).

- [#4574](https://github.com/intellij-elixir/intellij-elixir/pull/4574) [@sh41](https://github.com/sh41)
  - **The variables written in an ExUnit `setup` body, and in a `test` body on Elixir 1.16 and earlier, keep their place in the source, so the expander finds each where it is written rather than at the `setup` or `test` around it.** Refs [#4546](https://github.com/intellij-elixir/intellij-elixir/issues/4546).

- [#4570](https://github.com/intellij-elixir/intellij-elixir/pull/4570) [@sh41](https://github.com/sh41)
  - **A new "Run the expander" setting in Experimental Settings lets the plugin answer config keys written as modules and reads through an alias or a nested import; with it off, those keys are not answered and the unread config key inspection can warn on them.** Refs [#4567](https://github.com/intellij-elixir/intellij-elixir/issues/4567).

- [#4569](https://github.com/intellij-elixir/intellij-elixir/pull/4569) [@sh41](https://github.com/sh41)
  - **The expander reads a project's config files as Mix does, under `:test` for a file in a test source folder and `:dev` for any other, so a function defined under `Application.compile_env` is seen with the value the config gives it.** Fixes [#4563](https://github.com/intellij-elixir/intellij-elixir/issues/4563).

- [#4568](https://github.com/intellij-elixir/intellij-elixir/pull/4568) [@sh41](https://github.com/sh41)
  - **On Elixir 1.14 and later, the expander carries on past `doctest` in an ExUnit test module, so the tests and `describe` blocks after it have the names, definitions and variables Elixir gives them.** Refs [#4546](https://github.com/intellij-elixir/intellij-elixir/issues/4546).

- [#4566](https://github.com/intellij-elixir/intellij-elixir/pull/4566) [@sh41](https://github.com/sh41)
  - **With an Elixir SDK in WSL used from Windows, or in a file not on the local disk, a module that calls `Mix.Generator.embed_template` no longer hides what follows it, so Go To on an alias key of a config read after it reaches its setting. With the WSL SDK, Find Usages of a setting also finds such a read, whether its key is an alias or `__MODULE__`.** Refs [#4525](https://github.com/intellij-elixir/intellij-elixir/issues/4525).

- [#4565](https://github.com/intellij-elixir/intellij-elixir/pull/4565) [@sh41](https://github.com/sh41)
  - **On Elixir 1.15 and earlier, the expander names a capture's arguments as that Elixir does, so a macro or guard whose body holds a capture expands as Elixir expands it.** Refs [#4465](https://github.com/intellij-elixir/intellij-elixir/issues/4465).

- [#4559](https://github.com/intellij-elixir/intellij-elixir/pull/4559) [@sh41](https://github.com/sh41)
  - **The expander gives `__ENV__.file` and `__DIR__` the file's own path and directory, so it sees the function `EEx.function_from_file` defines from a template named relative to the file.** Refs [#4553](https://github.com/intellij-elixir/intellij-elixir/issues/4553).

- [#4558](https://github.com/intellij-elixir/intellij-elixir/pull/4558) [@sh41](https://github.com/sh41)
  - **The expander compiles ExUnit test modules to the tests and functions Elixir defines for them, and answers `Application` env reads in a module body from the project's config and its dependencies' `.app` files, as a default build sees them.** Refs [#4546](https://github.com/intellij-elixir/intellij-elixir/issues/4546).

- [#4556](https://github.com/intellij-elixir/intellij-elixir/pull/4556) [@sh41](https://github.com/sh41)
  - **The expander sees the functions that `EEx.function_from_string` and `EEx.function_from_file` define, and any `def` whose body holds an `unquote` it cannot follow, by name, arity and kind, and goes on to the rest of the module.** Refs [#4553](https://github.com/intellij-elixir/intellij-elixir/issues/4553).

- [#4555](https://github.com/intellij-elixir/intellij-elixir/pull/4555) [@sh41](https://github.com/sh41)
  - **Completing a config key again in a large file you haven't edited since no longer works the whole file out again.** Refs [#4554](https://github.com/intellij-elixir/intellij-elixir/issues/4554).

- [#4552](https://github.com/intellij-elixir/intellij-elixir/pull/4552) [@sh41](https://github.com/sh41)
  - **The expander answers more of the Erlang and Elixir functions that Ecto's query macros and `use Ecto.Repo` call while compiling, so most of them now expand as Elixir expands them.** Refs [#4527](https://github.com/intellij-elixir/intellij-elixir/issues/4527).

- [#4551](https://github.com/intellij-elixir/intellij-elixir/pull/4551) [@sh41](https://github.com/sh41)
  - **The expander goes on past a `defguard` to the rest of the module, building the macro the guard defines as Elixir does.** Refs [#4465](https://github.com/intellij-elixir/intellij-elixir/issues/4465).

- [#4545](https://github.com/intellij-elixir/intellij-elixir/pull/4545) [@sh41](https://github.com/sh41)
  - **A new inspection, Config key never read, on by default as a weak warning, flags a key a config file sets for the project's own application that no code reads, except in an application with Erlang source, whose reads it does not see; and Find Usages on a config key now lists reads inside `~H`, `~E` and `~L` templates.** Refs [#4539](https://github.com/intellij-elixir/intellij-elixir/issues/4539).

- [#4543](https://github.com/intellij-elixir/intellij-elixir/pull/4543) [@sh41](https://github.com/sh41)
  - **The expander sees the attributes and definitions that a function called from a module body, a macro or an `@on_definition` callback writes with `Module`, and keeps attribute values such as maps and ranges, as Elixir does.** Refs [#4526](https://github.com/intellij-elixir/intellij-elixir/issues/4526).

- [#4544](https://github.com/intellij-elixir/intellij-elixir/pull/4544) [@sh41](https://github.com/sh41)
  - **Completion offers application names and keys at `Application.get_env/2,3`, `fetch_env!/2`, `compile_env/2,3` and the other application env reads, and at `config` calls in config files, taken from the keys config files set and the keys code reads, dependencies and Elixir's own sources included.** Refs [#4539](https://github.com/intellij-elixir/intellij-elixir/issues/4539).

- [#4542](https://github.com/intellij-elixir/intellij-elixir/pull/4542) [@sh41](https://github.com/sh41)
  - **Application env keys also link where the app is piped into `config`, the options list is in parentheses, `project/0` returns `[]`, or `Application` is reached through an alias, an import or a module attribute, and a call on a module aliased as `Application` no longer counts as a read.** Refs [#4539](https://github.com/intellij-elixir/intellij-elixir/issues/4539).

- [#4537](https://github.com/intellij-elixir/intellij-elixir/pull/4537) [@sh41](https://github.com/sh41)
  - **Ctrl-Click on an application env key, as in `Application.get_env(:my_app, :retries)`, goes to the config lines that set it, Ctrl-Click on a key in a config file shows the code that reads it, and Find Usages on either lists the reads.** Refs [#4531](https://github.com/intellij-elixir/intellij-elixir/issues/4531).

- [#4534](https://github.com/intellij-elixir/intellij-elixir/pull/4534) [@sh41](https://github.com/sh41)
  - **The expander stores a definition each time a module body's `for`, an `fn` that `Enum.each/2` or `:lists.foreach/2` runs, or the branch a `case`, `if` or `unless` takes reaches it, as Elixir does, so functions defined per element and a function guarded by `x in @list` are expanded; nothing uses it yet.** Fixes [#4441](https://github.com/intellij-elixir/intellij-elixir/issues/4441).

- [#4532](https://github.com/intellij-elixir/intellij-elixir/pull/4532) [@sh41](https://github.com/sh41)
  - **The mise integration can apply mise's environment, including the tools it puts on `PATH`, to the run configurations, builds and other processes the plugin starts.** Tick Apply mise environment under Preferences > Languages & Frameworks > Elixir > Tool Managers.
    - The Tool Managers settings are now saved for each user instead of in the shared `.idea/elixir.xml`, and move there on their own. If your team shares `.idea`, a teammate whose IDE has not moved them yet when the change reaches them ticks mise again.

- [#4489](https://github.com/intellij-elixir/intellij-elixir/pull/4489) [@sh41](https://github.com/sh41)
  - **The Elixir references inspection (off by default) names the arities a wrong-arity call could mean, suggests near names for a misspelled remote call, and no longer reports inside documentation samples.** Refs [#4483](https://github.com/intellij-elixir/intellij-elixir/issues/4483) and [#4150](https://github.com/intellij-elixir/intellij-elixir/issues/4150).

- [#4479](https://github.com/intellij-elixir/intellij-elixir/pull/4479) [@sh41](https://github.com/sh41)
  - **Quick Documentation lists a function's arities in order and opens at the one used, works on the name in a declaration, and links an undocumented `defdelegate` to its target.** Fixes [#4471](https://github.com/intellij-elixir/intellij-elixir/issues/4471).

- [#4371](https://github.com/intellij-elixir/intellij-elixir/pull/4371) [@sh41](https://github.com/sh41)
  - **Elixir files parse in about half the time.** Refs [#4363](https://github.com/intellij-elixir/intellij-elixir/issues/4363).

- [#4295](https://github.com/intellij-elixir/intellij-elixir/pull/4295) [@sh41](https://github.com/sh41)
  - **Highlighting and Go to Definition in large modules, including decompiled `.beam` files, no longer slow
    down as the module grows.**
    Fixes [#4123](https://github.com/intellij-elixir/intellij-elixir/issues/4123).

- [#4277](https://github.com/intellij-elixir/intellij-elixir/pull/4277) [@sh41](https://github.com/sh41)
  - **Quick Documentation on a `defmodule`'s own name shows its `@moduledoc`.** Refs
    [#4260](https://github.com/intellij-elixir/intellij-elixir/issues/4260).

- [#4169](https://github.com/intellij-elixir/intellij-elixir/pull/4169) [@sh41](https://github.com/sh41)
  - **Completion now inserts a call's parameters as editable, tabbable placeholders instead of an empty
    `()`.** Refs [#4150](https://github.com/intellij-elixir/intellij-elixir/issues/4150).

- [#4134](https://github.com/intellij-elixir/intellij-elixir/pull/4134) [@georgeguimaraes](https://github.com/georgeguimaraes)
  - **The plugin icon is now the new official Elixir logo.**

- [#4126](https://github.com/intellij-elixir/intellij-elixir/pull/4126) [@sh41](https://github.com/sh41)
  - **Decompiled `.beam` files now show full function bodies, including private functions in large modules and
    functions with long bodies or many clauses.** Refs [#4122](https://github.com/intellij-elixir/intellij-elixir/issues/4122).

- [#4115](https://github.com/intellij-elixir/intellij-elixir/pull/4115) [@sh41](https://github.com/sh41)
  - **Decompiled `.beam` files show real parameter names instead of `x0` for most Elixir functions with default
    arguments.** Refs [#4046](https://github.com/intellij-elixir/intellij-elixir/issues/4046).

- [#4090](https://github.com/intellij-elixir/intellij-elixir/pull/4090) [@sh41](https://github.com/sh41)
  - **Syntax the module's Elixir release rejects, such as `..` before 1.14 or `foo//bar` from 1.12, is now reported as an
    error.** Refs [#4080](https://github.com/intellij-elixir/intellij-elixir/issues/4080).

- [#4089](https://github.com/intellij-elixir/intellij-elixir/pull/4089) [@sh41](https://github.com/sh41)
  - **Constructs that Elixir rejects, such as `:foo.Bar`, `[foo 1, 2]`, `fn x end`, `% {}` and `"\u{D800}"`, are now
    reported as errors.** Refs [#4080](https://github.com/intellij-elixir/intellij-elixir/issues/4080).

- [#4088](https://github.com/intellij-elixir/intellij-elixir/pull/4088) [@sh41](https://github.com/sh41)
  - **Words and numbers that Elixir's tokenizer rejects, such as `Foo?`, `foo@bar`, `1var`, `__block__` and
    `foo:bar`, are now reported as errors.** Refs [#4080](https://github.com/intellij-elixir/intellij-elixir/issues/4080).

- [#4084](https://github.com/intellij-elixir/intellij-elixir/pull/4084) [@sh41](https://github.com/sh41)
  - **Elixir's Unicode security errors are now reported for the module's Elixir version: bidirectional and line
    break characters in comments and strings, and mixed-script or restricted identifiers.** Refs
    [#4080](https://github.com/intellij-elixir/intellij-elixir/issues/4080).

- [#4081](https://github.com/intellij-elixir/intellij-elixir/pull/4081) [@sh41](https://github.com/sh41)
  - **Every source file shipped with Elixir 1.11 through 1.20, and every valid snippet in Elixir's parser tests,
    now parses without error.**

- [#4035](https://github.com/intellij-elixir/intellij-elixir/pull/4035) [@sh41](https://github.com/sh41)
  - **The plugin now parses Elixir 1.11 and 1.12 correctly, and CI covers both.**

- [#3983](https://github.com/intellij-elixir/intellij-elixir/pull/3983) [@sh41](https://github.com/sh41)
  - **Elixir's `Tools` menu actions are grouped under `Tools > Elixir`.**
  - **New `Tools > Elixir > Sync Dependency Libraries` Action**. Rescans every content root's
    `deps` and `_build`.
  - **Mix libraries are re-checked when a project opens**, picking up changes made while it was
    closed.

- [#3954](https://github.com/intellij-elixir/intellij-elixir/pull/3954) [@sh41](https://github.com/sh41)
  - **`~E` sigils now get EEx highlighting and completion**, behind the same experimental
    HTML-injection setting as `~L`. Refs [#1257](https://github.com/intellij-elixir/intellij-elixir/issues/1257).

- [#3925](https://github.com/intellij-elixir/intellij-elixir/pull/3925) [@sh41](https://github.com/sh41)
  - **File and line are now linked inside an inspected stack trace**, where a frame's location sits in
    a keyword list - `[file: 'lib/gald/phase.ex', line: 75]`. Refs [#510](https://github.com/intellij-elixir/intellij-elixir/issues/510).
  - **Stack traces are now linked in the Terminal tool window too**, for `iex -S mix`, `mix test` and
    `mix phx.server`, and in every console the IDE builds for a project with an Elixir module or SDK.
  - **Erlang, HEEx and LEEx locations in a trace are now linked**, not just `.ex`, `.exs` and `.eex`.
  - **An Erlang SDK now exposes its own sources** from `lib/<app>-<version>/src`, so an OTP frame such
    as `gen_server.erl` is navigable. Existing SDKs pick the roots up on the next refresh.
  - **External Libraries now shows an SDK application's source beside its beams.**

- [#3923](https://github.com/intellij-elixir/intellij-elixir/pull/3923) [@sh41](https://github.com/sh41)
  - **SDK auto-detection now covers many more install layouts.** Newly found: `/usr/lib64` (Gentoo,
    and Erlang on Fedora); `/usr/share/elixir/<version>` (Fedora, RHEL), each version offered
    separately; Homebrew on Apple Silicon, on Linux and WSL, and installs since 2024-09-22 that nest
    the home in `lib/elixir`; version-pinned formulae such as `erlang@25` through `erlang@28`; and the
    `elixir-install` script on macOS. Every platform now scans the same sources. Refs
    [#312](https://github.com/intellij-elixir/intellij-elixir/issues/312),
    [#3670](https://github.com/intellij-elixir/intellij-elixir/issues/3670).
  - **Selecting an install prefix in the SDK chooser now finds the home inside it**, such as a Homebrew
    version directory, `/usr` or `/usr/local`.

- [#3914](https://github.com/intellij-elixir/intellij-elixir/pull/3914) [@sh41](https://github.com/sh41)
  - **Elixir 1.13 through 1.20 are now fully supported**, including syntax whose meaning changed
    between releases.
  - **`.beam` files compiled by OTP 24 through 29 decompile to valid Elixir.**

- [#3696](https://github.com/intellij-elixir/intellij-elixir/pull/3696) [@mwnciau](https://github.com/mwnciau), [@sh41](https://github.com/sh41)
  - **`.heex` files are now recognized as HEEx**, with dedicated syntax highlighting for `{@assigns}`/
    `{expressions}`, `<% %>`/`<%= %>` tags, and `<%!-- ... --%>` HEEx comments.
  - **`~H` sigils now use the same HEEx language as `.heex` files**, with separate HTML and Elixir
    PSI roots, instead of being treated as plain HTML text. Opt-in via Settings -> Languages &
    Frameworks -> Elixir -> Experimental -> "Enable ~H Sigil HEEx language injection".
  - **`<.component>` and `<Module.component>` tags now resolve** to their `def`/`defp` definition -
    local components, components brought in via an explicit `import`, and components brought in via
    `use MyAppWeb, :html`.
  - **Find Usages and Rename on a `def`/`defp` include its HEEx component tags**, in `.heex` files
    and inside `~H` sigils.
  - **Rename works with the caret on a component tag**, not only on the `def`/`defp`.
  - **Quick Docs and hover on a component tag show the function's documentation**, including inside
    a `~H` sigil.
  - **Find Usages finds a plain Elixir call embedded in a `~H` sigil**, e.g. `{some_function()}`.

### Bug Fixes

- [#5325](https://github.com/intellij-elixir/intellij-elixir/pull/5325) [@sh41](https://github.com/sh41)
  - **For a library behaviour with its source attached, its compiled `.beam` says which callbacks it has.** A callback that a macro writes is now found from its implementation, and a `@callback` in a branch that wasn't compiled no longer counts. Refs [#5194](https://github.com/intellij-elixir/intellij-elixir/issues/5194).
  - **Renaming a function that implements a library's callback is refused with the callback's name.** Refs [#5194](https://github.com/intellij-elixir/intellij-elixir/issues/5194).
  - **Quick Documentation of a compiled `defguard` names the callback it implements.** Refs [#5194](https://github.com/intellij-elixir/intellij-elixir/issues/5194).
  - **The decompiled text of a `.beam` that captures an Erlang function named `.` is valid Elixir.** Refs [#5194](https://github.com/intellij-elixir/intellij-elixir/issues/5194).
  - **The decompiled text of a `.beam` keeps a doc that holds both `"""` and `'''`, and any `@deprecated` message, whole.** A heredoc terminator ended either, and `#{` or a backslash in a message was read as code. Refs [#5194](https://github.com/intellij-elixir/intellij-elixir/issues/5194).
  - **The decompiled text of a `.beam` escapes `"` and `\` in an Erlang string that holds a character above Latin-1, such as `ł`.** What followed the string was parsed wrongly. Refs [#5194](https://github.com/intellij-elixir/intellij-elixir/issues/5194).
- [#5318](https://github.com/intellij-elixir/intellij-elixir/pull/5318) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, Go To Declaration on a `~p` path goes to the route it reaches in the router**, in `.ex`, `~H` and `.heex`. In `path/3` and `url/3`, that is the router they are given. Fixes [#5299](https://github.com/intellij-elixir/intellij-elixir/issues/5299).
  - **`~p` completion offers the routes Phoenix would match.** After `/users/1/` it offers what follows `/users/:id/`, and after an interpolation it no longer offers what follows a written segment. It reads the router `path/3` or `url/3` is given and the module's `path_prefixes:`, and leaves out a path that `warn_on_verify: true` has Phoenix warn about or that holds a `#` or a `?`. Refs [#5299](https://github.com/intellij-elixir/intellij-elixir/issues/5299).
  - **Where a file defines a module twice and only the first definition compiles a template, the template's names and `~p` routes are that definition's.** They were not found. Refs [#5274](https://github.com/intellij-elixir/intellij-elixir/issues/5274).
  - **A `~p` route accepted with several carets completes the path at each of them, which keeps its own ids.** The text between two of them was deleted. Refs [#5299](https://github.com/intellij-elixir/intellij-elixir/issues/5299).
- [#5320](https://github.com/intellij-elixir/intellij-elixir/pull/5320) [@sh41](https://github.com/sh41)
  - **Quick Documentation and rendered docs of your project's own code show `\#{name}` and `\\` in a doc as `#{name}` and `\`, as Elixir reads them.** A doc with an interpolation is shown as it is written, and so is a `~S` doc, but for the `\` before its own closing delimiter. A doc written as a sigil on one line, which had no text, is shown.
  - **A comment that begins with "deprecated" before a template's first tag no longer strikes a component's tag through.**
  - **A sigil on one line whose closing delimiter isn't typed yet no longer causes an IDE error.** Completion in an unfinished `~p` lists the routes.
- [#5321](https://github.com/intellij-elixir/intellij-elixir/pull/5321) [@sh41](https://github.com/sh41)
  - **Opening a project lists the Mix projects in it that have no module, and Add modules makes one for each.** Refs [#5193](https://github.com/intellij-elixir/intellij-elixir/issues/5193).
  - A `mix.exs` in a folder inside the project now counts as a Mix project only beside a `lib` or `apps` folder and a `.formatter.exs`, `.gitignore`, README or `mix.lock`. An umbrella's apps and folders that already have a module need neither. To give any other folder a module, add what is missing or, in IntelliJ IDEA, use File > New > Module from Existing Sources.
- [#5319](https://github.com/intellij-elixir/intellij-elixir/pull/5319) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, Go to Implementation on a protocol, or on one of its functions, no longer runs every file with a `defimpl`, which took up to 10 seconds in a small project, and typing while it searches doesn't wait for it.** Completing a function's name, highlighting the usages of the name at the caret and renaming a function that templates call no longer decompile modules to follow a `use`, and a template you open is analysed ahead of what closed files wait for. Fixes [#5236](https://github.com/intellij-elixir/intellij-elixir/issues/5236).
  - **`Mod.unquote(name)()` in a function or a test is no longer reported as not resolving.** Fixes [#4801](https://github.com/intellij-elixir/intellij-elixir/issues/4801).
  - **Find Usages and Rename of a variable used in an `unquote(...)` or in a `quote`'s options look in its function, not in the whole project.**
  - **Putting the caret or the mouse on a variable looks it up once, not once for each character of its name.**
- [#5317](https://github.com/intellij-elixir/intellij-elixir/pull/5317) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, struct names after `%` are listed as they are found, and a module that has no struct, such as a Phoenix router or endpoint, is no longer among them.** The next list after `%` no longer runs the same modules again. Refs [#5172](https://github.com/intellij-elixir/intellij-elixir/issues/5172).
  - **After `%`, a struct's alias in the file is listed above full names that match no better, even ones accepted before.** Refs [#5172](https://github.com/intellij-elixir/intellij-elixir/issues/5172).
  - **With "Run the expander" on, accepting a struct's name above a line that starts with `{` writes the struct's own `{}`.** The caret went into the next line's braces. Refs [#5172](https://github.com/intellij-elixir/intellij-elixir/issues/5172).
  - **Completing `@do` no longer writes `@@doc`.** After an `@`, `@doc` is the only built-in live template offered. Refs [#5172](https://github.com/intellij-elixir/intellij-elixir/issues/5172).
  - **A variable in a map's key, as in `%{{k, 1} => }`, resolves to its parameter while the value is still to be typed.** Refs [#5172](https://github.com/intellij-elixir/intellij-elixir/issues/5172).
- [#5309](https://github.com/intellij-elixir/intellij-elixir/pull/5309) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, code in a later clause of a `case`, `if`, `try`, `with` or other such construct reads its own aliases and imports, whatever an earlier clause holds that the plugin can't expand.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **With "Run the expander" on, completion in the arguments of a call Elixir raises at, such as one that two imported modules define, offers what is in scope there.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **With "Run the expander" on, Go To Declaration and Find Usages read a config key after a macro call the plugin can't expand, or on Elixir before 1.13 in a module after one that raises, with the aliases written around it.** Fixes [#4730](https://github.com/intellij-elixir/intellij-elixir/issues/4730).
  - **With "Run the expander" on, a call through an `alias` in a macro's `quote` goes to the module the alias names, also inside another macro's call.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **With "Run the expander" on, a call in a macro's `quote` that several modules of one file use goes to the function it calls in each of them, also where the plugin can't run another macro around it in one of them.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **With "Run the expander" on, a module that a file makes with `Module.create` or `Mox.defmock` is no longer reported as unresolved in that file.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **A call or a type with `unquote_splicing` in its arguments finds each arity the list can give, so it is no longer reported, and Go To Declaration, Find Usages and Rename find it.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **An `apply` or a `{module, function, arguments}` tuple whose list ends in `| rest` no longer goes to a function that takes fewer arguments than the list writes, and renaming that function leaves it as it is.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **A call to another module's private function whose arguments aren't written out, as `EEx.function_from_string(:defp, ...)` can define, is reported with "Run the expander" off too.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **A function that `mix.exs` calls for its dependencies, or that a LiveView passes `live_action` to, with `unquote_splicing` in the call is found by the arity the list gives.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **With "Run the expander" on, a config key in a template after a macro called with `unquote_splicing` no longer goes to the setting of the module its name stood for before the call.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **With "Run the expander" on, a call in a module's body no longer finds the module's own functions from inside another call that Elixir can't make there.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **With "Run the expander" on, a `use` of a module that doesn't exist is reported as unresolved.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **With "Run the expander" off, `get_env` in a file whose `import Application` leaves it out with `only:` or `except:` no longer counts as a read of a config key.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **With "Run the expander" off, Find Usages works from the tag of a component that `EEx.function_from_string` or `EEx.function_from_file` defines with arguments held in a variable.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
- [#5314](https://github.com/intellij-elixir/intellij-elixir/pull/5314) [@sh41](https://github.com/sh41)
  - **A compiled module's types and specs are written as Elixir writes them.** Quick Documentation and decompiled code had their own ways of writing some: a function type's arguments were in brackets (`([integer(), atom()] -> integer())`), `<<_::8>>` was `binary(8, 0)`, `...` was `___`, a type whose name needs `unquote` had no `()` after it, and a spec left out `when element: var`. Refs [#5308](https://github.com/intellij-elixir/intellij-elixir/issues/5308).
  - **Decompiled code keeps a call's only argument where it is `nil`.** `f(nil)` was written `f`, in a function's body and in a type. Refs [#5308](https://github.com/intellij-elixir/intellij-elixir/issues/5308).
  - **Decompiled code keeps a variable in a script without upper and lower case.** `def pair(甲, 乙)` was written `def pair(_, _)`. Refs [#5308](https://github.com/intellij-elixir/intellij-elixir/issues/5308).
- [#5312](https://github.com/intellij-elixir/intellij-elixir/pull/5312) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, one config value the plugin can't work out, such as `Base.decode64!(System.get_env("KEY"))`, no longer leaves most of a project's modules unread.** The same goes for such a call in a module. Refs [#5290](https://github.com/intellij-elixir/intellij-elixir/issues/5290).
  - **With "Run the expander" on, an empty config file, or one of only comments or modules, is read.** Refs [#5290](https://github.com/intellij-elixir/intellij-elixir/issues/5290).
  - **With "Run the expander" on, other files see the fields of a struct whose module keeps a regex in an attribute, on Elixir 1.19 and later with OTP 28.1 and later.** Refs [#5290](https://github.com/intellij-elixir/intellij-elixir/issues/5290).
  - **With "Run the expander" on, a project whose config file can't be found or read no longer has values shown that the config may change.** Refs [#5290](https://github.com/intellij-elixir/intellij-elixir/issues/5290).
  - **With "Run the expander" on, a config where one arm of a `case` or `if` gives `&:erlang.error/1`, `&:erlang.throw/1` or `&:erlang.exit/1` no longer shows the other arm's value alone.** Refs [#5290](https://github.com/intellij-elixir/intellij-elixir/issues/5290).
  - **With "Run the expander" on, code that walks a text is read faster on Elixir 1.11 and 1.12.** Refs [#5290](https://github.com/intellij-elixir/intellij-elixir/issues/5290).
- [#5304](https://github.com/intellij-elixir/intellij-elixir/pull/5304) [@sh41](https://github.com/sh41)
  - **IntelliJ IDEA's Mix import asks for an Elixir SDK for each top-level Mix project, after you choose which ones to import, and leaves alone those that already have a module.** Refs [#5196](https://github.com/intellij-elixir/intellij-elixir/issues/5196).
  - **To add Elixir to a Java module whose folder holds a Mix project, import that folder with File > New > Module from Existing Sources.**
- [#5303](https://github.com/intellij-elixir/intellij-elixir/pull/5303) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, `<.show />` and `{show(%{})}` go to `show.html.heex` when `embed_templates` made the function from that file.** The call went to a macro inside Phoenix, and the tag nowhere.
  - **In a project you have just opened, a template finds the module that compiles it, so its calls, component tags and `~p` routes are its own module's.** A call could go to a function of the same name in any module, and `~p` offered no routes. This covers templates in a folder inside another under `templates/`. Fixes [#5279](https://github.com/intellij-elixir/intellij-elixir/issues/5279).
  - **An `alias` written in a template counts for the component tags after it.** Fixes [#5233](https://github.com/intellij-elixir/intellij-elixir/issues/5233).
  - **The tag of a component in a library that has no source in the project goes to that component.** It went nowhere.
  - **A module's name in a HEEx template no longer goes to a nested module of the same name that is out of scope there.** It did when the nested module comes after the template's code, or is inside another module. Rename of the right module now changes the name in component tags too.
  - **Find Usages and Rename of a `defdelegate`, or of a protocol's function, include the component tags that call it.** Renaming one left the old name in `<.button />`. Find Usages of a library's component that has no source in the project lists its tags too.
- [#5310](https://github.com/intellij-elixir/intellij-elixir/pull/5310) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, `def` completion offers the callbacks of a behaviour whose source isn't attached, such as `GenServer`'s with an Elixir SDK built from source or an Erlang behaviour's, and in a `defimpl` the functions of a protocol from a library or the SDK.** Refs [#5194](https://github.com/intellij-elixir/intellij-elixir/issues/5194).
  - **Quick Documentation of a function in a library without sources names the callbacks it implements.** Refs [#5194](https://github.com/intellij-elixir/intellij-elixir/issues/5194).
  - **Quick Documentation shows a `@callback`'s docs with the caret on its own name.**
  - **With "Run the expander" on, Quick Documentation names the callback of each function a `defdelegate [first(a), second(a)]` list defines.**
  - **Quick Documentation lists every arity of a function written in several clauses, and opens at the function under the caret where two functions of one name take the same number of arguments.**
  - **With "Run the expander" on, Quick Documentation of a callback implementation that a macro writes shows the callback's docs when its name starts with an underscore or `@impl true` is above the macro call, and says it isn't public when `@doc false` is.**
- [#5300](https://github.com/intellij-elixir/intellij-elixir/pull/5300) [@sh41](https://github.com/sh41)
  - **When a mistake in a project's config keeps mise from reading it, a notification says what is wrong and opens the file at that line.** Refs [#5288](https://github.com/intellij-elixir/intellij-elixir/issues/5288).
  - **"Elixir SDK not valid" names five modules of a longer list and counts the rest.** Refs [#5288](https://github.com/intellij-elixir/intellij-elixir/issues/5288).
- [#5307](https://github.com/intellij-elixir/intellij-elixir/pull/5307) [@sh41](https://github.com/sh41)
  - **A module attribute read in parentheses, `@(limit)`, is the attribute `@limit`.** Go to Declaration, Find Usages, Rename and completion now work on it, and it is coloured as an attribute. Renaming `@limit` used to leave `@(limit)` behind, which broke the module. `@limit()`, which Elixir reads the same way, works too. The same holds for the atom in `Module.register_attribute(__MODULE__, (:limit), ...)`. In `defexception (@fields)` and `EEx.function_from_string(:def, :page, "", (@args))`, the function's parameters are read from the attribute's list. Refs [#4768](https://github.com/intellij-elixir/intellij-elixir/issues/4768).
  - **Renaming a variable leaves a module attribute of the same name alone.** In `def read(limit), do: {limit, @limit}`, renaming the parameter used to rename `@limit` too, which broke the module, and Find Usages listed it. In a template, the same held for an assign `@item` beside a loop's `item`. Refs [#4768](https://github.com/intellij-elixir/intellij-elixir/issues/4768).
  - **Renaming a variable leaves a function or type of the same name alone, and the other way round.** With `version = "1.0"` and `def version, do: unquote(version)`, renaming the variable used to rename the function but not its calls. Renaming the function renamed the variable instead. With `size = 5`, `@type size :: integer` was renamed too. Refs [#4768](https://github.com/intellij-elixir/intellij-elixir/issues/4768).
  - **A variable bound in an `if`'s condition or in what a `case` matches is renamed below it too.** In `y = if (x = g) do ... end`, or with the `if` in a list or an argument, renaming `x` left the uses on the lines below behind, and Find Usages didn't list them. Refs [#4768](https://github.com/intellij-elixir/intellij-elixir/issues/4768).
  - **`Module.register_attribute` and `Module.put_attribute` count wherever the module's body calls them, as in `:ok = Module.register_attribute(...)`.** The value shown after an attribute that accumulates is no longer only its last write. Renaming an attribute no longer changes a nested module's attribute of the same name when the nested module sets it this way, or through a `use`. Refs [#4786](https://github.com/intellij-elixir/intellij-elixir/issues/4786).
  - **A function captured in a macro's argument is no longer offered as a variable.** In `with_mock HTTP, [get: &fake_get/1] do ... end`, completion in the block listed `fake_get` twice, as the function and as a variable. Refs [#4768](https://github.com/intellij-elixir/intellij-elixir/issues/4768).
- [#5305](https://github.com/intellij-elixir/intellij-elixir/pull/5305) [@sh41](https://github.com/sh41)
  - **A type that a `use` gives a module opens where that module names it without its own name, such as `t()`, and Find Usages lists it there.** With a `quote` that has options, such as `quote location: :keep`, Find Usages no longer mixes up the types of one name that two such `use`s write, and Rename at `t()` is refused, as it already was at `User.t()`; it rewrote the `@type` and left the other uses. Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
  - **A name that only another typespec declares as a type variable, such as `a` in `@type other :: a` beside `@type box(a) :: a`, is reported as an undefined type.** A type of that name opens its own `@type`, not the other type's parameter, and with "Run the expander" off it is no longer reported where another module names it. The colours follow the same rule: `b` in `@type t((b)) :: {b}` is coloured as a parameter, and `x` in `@type t(x :: term) :: x`, which Elixir rejects, isn't. Nor is the `t` of `String.t()` in `@type box(t) :: {String.t(), t}`. A string or a float among a type's parameters, as in `@type t("a") :: term`, is marked as an error, as it is anywhere else in a type; one in the `unquote` that names a `@spec` or a `@callback`, as in `@spec unquote(String.to_atom("a"))(b) :: b when b: term`, or in an `unquote` written without parentheses, as in `@type t :: unquote type("a")`, no longer is. Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
  - **`t()` beside a type variable `t` is the type, as in Elixir.** In `@spec send(dest) :: dest when dest: dest()` the last `dest()` opens `@type dest`, Find Usages of that type lists it, and Rename of the variable leaves it alone; it wrote a type that doesn't exist. With no such type, it is reported as undefined. Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
  - **Find Usages and Rename of a type or a type variable leave out a label of its name, such as the first `my_id` in `@spec go(my_id :: my_id()) :: my_id()`.** Rename rewrote it. Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
  - **A type variable that only a label names again, as in `@type box(a) :: {a :: integer, atom}`, is reported as used once.** Elixir rejects it. Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
  - **A type that a `use` writes in a `case` or another block, in an `if` inside an `if`, or below a variable of its own name, is no longer reported as an undefined type.** Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
  - **The `unquote`s of `@type unquote(name) :: unquote(type)` are no longer reported as an undefined type or as a type variable used once.** The Structure view opens a `@spec unquote(:name)(term)` at the name, not at the `unquote`. Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
  - **A link to a built-in type in documentation, such as `t:integer/0`, opens it.** Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
  - **A module attribute in a `quote` in a macro is shown in the macro's module.** Find Usages and Rename no longer start at a `@type` or `@callback` in a `quote` with options, as they already didn't in one without, and each clause of such a `@callback` shows its own documentation. Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
  - **With "Run the expander" on, a type named without its module is found where any macro writes it.** A nested module no longer has the types only the module around it defines, and a type missing from a module that the expander can't follow to its end isn't reported as undefined. In a `quote`, a type is that of each module the `quote` is injected into and is never reported. Find Usages and Rename start at a type's name only where they would list it. Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
- [#5295](https://github.com/intellij-elixir/intellij-elixir/pull/5295) [@sh41](https://github.com/sh41)
  - **Enter in a `~H`, `~E` or `~L` heredoc keeps the line's indent, as in a `.heex` file, pasted lines keep their indent in any heredoc, Enter in a documentation code block that opens on a list item's line, such as `- ```elixir`, keeps the new line in the item, and with Unindent on Backspace set to "To nearest indent position", Backspace in documentation and template heredocs no longer moves text right, nor left of the closing quotes.** Refs [#5251](https://github.com/intellij-elixir/intellij-elixir/issues/5251).
- [#5302](https://github.com/intellij-elixir/intellij-elixir/pull/5302) [@sh41](https://github.com/sh41)
  - **Ctrl-Click on the message of a GenServer call, cast or send goes to every handler clause it may run, a catch-all included.** With "Run the expander" on or off, `GenServer.call(pid, :unknown)` leads to `def handle_call(request, from, state)`. A catch-all is left out where the message goes to another server, as in `GenServer.call(Other, :unknown)`, and, for `send`, `Process.send` and `Process.send_after`, unless it goes to `self()`, `__MODULE__` or the module by its name. `GenServer.call/3`, `Process.send_after/4`, `send/2`, a piped server and a message written as `message = :get` work too. Refs [#5256](https://github.com/intellij-elixir/intellij-elixir/issues/5256).
  - **With "Run the expander" on, Ctrl-Click on the atom of an `on_mount` hook goes to the clauses of `on_mount/4` it may run, and Quick Documentation shows that function's.** Both `on_mount: [{MyAppWeb.UserAuth, :require_authenticated}]` and `on_mount {MyAppWeb.UserAuth, :require_sudo_mode}` do so. Where the hook's module delegates `on_mount/4` with `defdelegate`, Ctrl-Click goes to the clauses it delegates to. Refs [#5256](https://github.com/intellij-elixir/intellij-elixir/issues/5256).
  - **With "Run the expander" on, every `pipe_through` of a router with a route goes to its pipelines and plugs, not only the first with the same list.** Refs [#5256](https://github.com/intellij-elixir/intellij-elixir/issues/5256).
  - **With "Run the expander" on, Ctrl-Click on a `live` route's action also goes to the clauses that take the action in a variable.** Refs [#5256](https://github.com/intellij-elixir/intellij-elixir/issues/5256).
  - **Ctrl-Click on the function name of `apply(Worker, name = :run, [])` goes to the function.** Refs [#5256](https://github.com/intellij-elixir/intellij-elixir/issues/5256).
  - **With "Run the expander" on, Quick Documentation of a function that a macro's `defdelegate` defines names only the function its own module delegates to.** Where that module uses the same macro, it named what the second one delegates to as well. Refs [#5256](https://github.com/intellij-elixir/intellij-elixir/issues/5256).
- [#5296](https://github.com/intellij-elixir/intellij-elixir/pull/5296) [@sh41](https://github.com/sh41)
  - **A `path:` dependency whose folder is a module of the project is a library of each project that uses it, built in that project's `_build`, so a project sees only that dependency rather than everything the module depends on.** A project opened in 25.0.0-pre-7 loses, once, the module dependency that version added for such a dependency; one added by hand on the same module goes with it, and stays if it is added again. The library an earlier version named for the folder two above the dependency is replaced. Refs [#4909](https://github.com/intellij-elixir/intellij-elixir/issues/4909).
  - **Go To Declaration and completion find a dependency's functions in its source as soon as the project is open, and a file in a module's folder uses that module's SDK, where a dependency's sources are also in the project.** Refs [#4909](https://github.com/intellij-elixir/intellij-elixir/issues/4909).
  - **A dependency's own `in_umbrella:` dependency gets its library, and so does each project's copy of a dependency that two projects in one module share.** Refs [#4909](https://github.com/intellij-elixir/intellij-elixir/issues/4909).
  - **An umbrella app whose `app:` isn't written as an atom keeps its consolidated protocols.** Refs [#4909](https://github.com/intellij-elixir/intellij-elixir/issues/4909).
  - **A `deps:`, `elixirc_paths:` or `test_paths:` list in `mix.exs`, or a config key's path, written with a tail, as `[first | rest]`, is read as Elixir reads it.** Refs [#4909](https://github.com/intellij-elixir/intellij-elixir/issues/4909).
  - **The dependencies `mix.exs` writes beside a list the plugin can't read, as in `deps: [{:foo, path: "foo"}] ++ Other.deps()`, get their libraries.** Refs [#4909](https://github.com/intellij-elixir/intellij-elixir/issues/4909).
- [#5301](https://github.com/intellij-elixir/intellij-elixir/pull/5301) [@sh41](https://github.com/sh41)
  - **A `put_env` or `get_all_env` call that is the only statement of a block, or is inside a call written without parentheses, as in `IO.inspect Application.get_all_env(:my_app)`, is no longer overlooked, so Find Usages of a config key lists such an `Application.get_all_env`.** Refs [#5249](https://github.com/intellij-elixir/intellij-elixir/issues/5249).
  - **The location beside a keyword key, as in Go to Declaration on a LiveView assign, gives the file from the project folder, so in an umbrella it says which app the key is in, and a key on a file's first line is no longer shown at line -1.** Refs [#5249](https://github.com/intellij-elixir/intellij-elixir/issues/5249).
  - **Go to Declaration on an application config key gives each line's file from the project folder, not only its name, so two apps' `config.exs` read apart.** Refs [#5249](https://github.com/intellij-elixir/intellij-elixir/issues/5249).
- [#5298](https://github.com/intellij-elixir/intellij-elixir/pull/5298) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, Quick Documentation on the action of a Phoenix controller's route, as `:home` in `get "/", PageController, :home`, shows the documentation of the function it runs.** Refs [#5048](https://github.com/intellij-elixir/intellij-elixir/issues/5048).
  - **`test/support` is marked as a test folder where `mix.exs` writes `defp elixirc_paths(:test = env)`.** Refs [#5048](https://github.com/intellij-elixir/intellij-elixir/issues/5048).
- [#5292](https://github.com/intellij-elixir/intellij-elixir/pull/5292) [@sh41](https://github.com/sh41)
  - **The name of a typespec still being typed, such as `@spec add(integer, integer)` before its `::` or with a `=` in its place, is no longer reported as an undefined type.** An unfinished `@spec`'s name opens its function, shows its documentation, and is found and renamed with it; one with a `when` is paired with its function in the line markers and the Structure view, which names an unfinished `@callback`, `@macrocallback` or `@opaque`. The name and parameters of an unfinished `@spec`, `@callback` or `@macrocallback` are coloured as a finished one's, and the parameters of an unfinished `@type` are type variables, whose uses are found and renamed with them. A `@type` with a `when`, or with a `=` before a union, has its colours. With a `when`, finished or not, the types of its parameters have the colour of a type, not of the function's name. The `=` itself is reported, with its quick fix, in `@spec`, `@callback` and `@macrocallback` too, and before a union or a `when`. Quick Documentation of a type shows its `@typedoc` where an unfinished `@type` stands between the two. The References inspection reports an unfinished `@spec` whose function the module doesn't define. Find Usages and rename of a type no longer take the name of a `@callback` or `@macrocallback` for a use of it, and aren't offered at a `@type` whose parameters are an `unquote_splicing(args)`, which `t()` in its module no longer opens. Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
  - **The name and the type variables of a typespec whose head is in parentheses, such as `@spec (add(integer)) :: integer`, are no longer reported as undefined types.** The name of such a `@spec` opens its function, shows its documentation, and is found and renamed with it, and the name and parameters of any typespec written so have their colours. Such a `@type` is found where it is used. Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
  - **A type that a `use` gives a module is no longer reported as undefined where the `use` also writes an `if`, `unless` or `try` with a value in it, such as `:ok` or a list.** With "Run the expander" off, Go to Declaration opens such a type from another module. Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
  - **A type or a type variable written alone as a function type's parameter, such as `acc` in `(acc -> term)`, is no longer reported as an undefined type.** Go to Declaration opens it, and Find Usages and rename take it for a use. The `...` of `(... -> term)` isn't reported either. Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
  - **A protocol's default `t` is no longer reported as an undefined type, and opens the `defprotocol` that defines it.** `t` in a protocol nested in a module no longer opens another protocol's. A type that a `use` gives another module, such as `U.t()`, opens the `@type` in the used module, and Find Usages lists its uses in other modules. Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
  - **With "Run the expander" on, a type of another module is found where any macro or `Module.create` writes it.** A nested module no longer has the types only the module around it defines, and a type missing from a module that the expander can't follow to its end, or follows only by assuming a value, isn't reported as undefined. Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
  - **A module under an unquoted atom that needs quotes, such as `Inner` in `unquote(:"Elixir.foo").Inner`, opens where the atom's module has only its `.beam`.** Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
  - **Completion after a module that has only its `.beam`, such as `Outer.`, offers the modules under it.** A parameter such as `%R{}`, below `alias Foo.Bar, as: R`, is named `bar`, as Elixir names it, where `Foo.Bar` has only its `.beam`; it was named `r`. Refs [#4867](https://github.com/intellij-elixir/intellij-elixir/issues/4867).
- [#5289](https://github.com/intellij-elixir/intellij-elixir/pull/5289) [@sh41](https://github.com/sh41)
  - **Renaming a module warns when its new name clashes with another alias or a built-in module.** Refs [#5169](https://github.com/intellij-elixir/intellij-elixir/issues/5169).
  - **Renaming a module keeps the names written under it working, such as `Accounts.User` after `alias MyApp.Accounts`.** Refs [#5170](https://github.com/intellij-elixir/intellij-elixir/issues/5170).
  - **Find Usages of a dependency's function with default arguments lists its uses at every arity.** Refs [#4456](https://github.com/intellij-elixir/intellij-elixir/issues/4456).
  - **Find Usages from `import`, `alias`, `require` and `quote` lists their uses.**
  - **Every name in a bitstring generator, as in `for <<r::8, g::8 <- pixels>>`, is a variable: Go To Declaration, Find Usages and Rename work from each.** Refs [#5248](https://github.com/intellij-elixir/intellij-elixir/issues/5248).
  - **Rename and Find Usages take every use of a variable written twice in a pattern, or in a struct's braces as in `%module{} = value`.**
  - **Go To Declaration, Find Usages and Rename work for the variables that `quote bind_quoted:` binds.**
- [#5291](https://github.com/intellij-elixir/intellij-elixir/pull/5291) [@sh41](https://github.com/sh41)
  - **Cancel stops `mix new` and `mix credo` at once, New Project opens no empty project and New Module makes no module when `mix new` is cancelled, fails or can't run with the chosen Elixir SDK, and a failure of either is reported with Mix's own error.** Refs [#5198](https://github.com/intellij-elixir/intellij-elixir/issues/5198).
  - **When `mix format` can't format a file with a syntax error, the caret goes to the error again on Elixir 1.14 and later, and the notification names the file and shows no colour codes.** Refs [#5198](https://github.com/intellij-elixir/intellij-elixir/issues/5198).
  - **An SDK notice no longer disappears and comes back unchanged a few seconds after a project opens, which could lose a click on its links.** Refs [#5198](https://github.com/intellij-elixir/intellij-elixir/issues/5198).
- [#5286](https://github.com/intellij-elixir/intellij-elixir/pull/5286) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a function component in a LiveView or component module is declared at its own `def`, not in Phoenix's source.** The same goes for any function a macro defines again with `super`, also while the module doesn't compile. Fixes [#5166](https://github.com/intellij-elixir/intellij-elixir/issues/5166).
  - **With "Run the expander" on, Quick Documentation shows the `@doc` Elixir records for a function that a macro injects or defines again.** Fixes [#4760](https://github.com/intellij-elixir/intellij-elixir/issues/4760).
  - **With "Run the expander" on, a Phoenix router that prints, or that passes an option known only at run time, still offers its routes.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **With "Run the expander" on, a call in a module's body no longer finds the module's own functions, which Elixir can't call there.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **With "Run the expander" on, `apply(Foo, :f, [])` in a macro's `quote` finds the function through the `quote`'s own `alias`.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **With "Run the expander" on, completion inserts the arguments of a function whose module a macro defines, and Quick Documentation's links and "Delegates to" name that module's own functions.** Fixes [#5097](https://github.com/intellij-elixir/intellij-elixir/issues/5097).
  - **Where a function takes over some arities of one with default arguments, a call goes to the one that takes its arity, not to both.** Fixes [#5245](https://github.com/intellij-elixir/intellij-elixir/issues/5245).
  - **Where a project has two copies of a module and one overrides a function that a `use` injects into both, a call also goes to the other copy's.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **With "Run the expander" on, Go To Declaration lists a function with default arguments once, not once for each arity a module can override.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **Quick Documentation shows the last `@doc` among a function's clauses, as Elixir keeps it, not all of them, and lists a function whose last `@doc` follows an `@doc false`.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **With "Run the expander" on, Quick Documentation of a `defdelegate` a macro writes shows the `@doc` above the macro's call.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
  - **With "Run the expander" on, an `@doc false` that a `use` injects into a module a macro defines no longer hides the callback's documentation there.** Refs [#5129](https://github.com/intellij-elixir/intellij-elixir/issues/5129).
- [#5278](https://github.com/intellij-elixir/intellij-elixir/pull/5278) [@sh41](https://github.com/sh41)
  - **A Mix project created, copied, moved or attached while a project is open gets its own module.** Fixes [#5157](https://github.com/intellij-elixir/intellij-elixir/issues/5157).
  - As an umbrella opens, its apps keep their dependencies, and an SDK you pick for them is saved at once.
  - An umbrella app in a folder named `assets` gets its own module, and an import no longer offers the Mix projects in a nested project's `tests` or `config`.
- [#5283](https://github.com/intellij-elixir/intellij-elixir/pull/5283) [@sh41](https://github.com/sh41)
  - **Ctrl-Click on the action of a `live` route goes to where the LiveView handles it, with "Run the expander" on.** `:edit` in `live "/posts/:id/edit", PostLive.Form, :edit` leads to the `apply_action` and `save_post` clauses that take `:edit`, and to any `=`, `==`, `!=`, `in`, `case` or map pattern that checks `live_action` for it. Where the LiveView's code never reads the action, it leads to the `mount/3` that runs for the route. Refs [#5048](https://github.com/intellij-elixir/intellij-elixir/issues/5048).
  - **`~p` completion writes routes with an escaped `:` or `*`, or a glob after a prefix, as they match.** `/a\:b` is written `/a:b`, and `/f/pre*rest` is written `/f/pre#{}`. Refs [#5048](https://github.com/intellij-elixir/intellij-elixir/issues/5048).
  - **Dependencies are read from the right clauses of a function in `mix.exs`.** `defp deps(:dev = _env)` is no longer taken for another environment's clause, and a `deps` function defined in both branches of an `if` gives the dependencies of both. Refs [#5048](https://github.com/intellij-elixir/intellij-elixir/issues/5048).
  - **Ctrl-Click on the message of a GenServer call, cast or send goes to a handler that also names it as a variable.** `GenServer.call(pid, :get)` leads to `def handle_call(:get = message, _from, state)`, with "Run the expander" on or off. Refs [#5048](https://github.com/intellij-elixir/intellij-elixir/issues/5048).
- [#5276](https://github.com/intellij-elixir/intellij-elixir/pull/5276) [@sh41](https://github.com/sh41)
  - **A name that a macro's argument binds is a variable: a test's context (`test "a", %{user: user} do`), `setup`, `destructure`, `assert_receive`, `match?`, an Ecto query's `t in Token`, and any other macro with a `do` block.** Go To Declaration, Find Usages and Rename work from the binding and from each read. Refs [#4734](https://github.com/intellij-elixir/intellij-elixir/issues/4734).
  - **Find Usages and Rename follow a variable bound by `var!(name) = value` in a function.** Refs [#846](https://github.com/intellij-elixir/intellij-elixir/issues/846).
  - **A test that uses a case template, such as `use MyApp.DataCase`, sees the aliases, imports, module attributes and functions that the template's `using` block writes.** Refs [#620](https://github.com/intellij-elixir/intellij-elixir/issues/620).
  - **What a macro written with `do:`, rather than a `do` block, gives is found: the names from `use` of a module with `defmacro __using__(_), do: ...`, and the functions a macro defines for the code in its block.** Refs [#4734](https://github.com/intellij-elixir/intellij-elixir/issues/4734).
  - **`use` of a module whose `__using__` returns `apply(__MODULE__, which, [])` no longer brings in what a private function or a macro of that name quotes, and `apply` on a compiled module's function there no longer throws.** Refs [#4734](https://github.com/intellij-elixir/intellij-elixir/issues/4734).
  - **The size in a bitstring pattern, such as `n` in `<<n::8, rest::binary-size(n)>>`, reads the variable bound before it, so Find Usages and Rename include it.** Refs [#4734](https://github.com/intellij-elixir/intellij-elixir/issues/4734).
  - **Find Usages and Rename from an argument of a definition whose head names its block, such as `defmacro twice(value, do: block) do`, include the reads in the body.** Refs [#4734](https://github.com/intellij-elixir/intellij-elixir/issues/4734).
  - **The names bound on either side of a pipe into `from` or `dynamic`, such as `p` and `c` in `p in Post |> from(join: c in Comment, on: c.post_id == p.id)`, have a declaration, and resolving a name near `Post |> from()` or `|> dynamic()` no longer throws.** Refs [#4734](https://github.com/intellij-elixir/intellij-elixir/issues/4734).
  - **A variable whose name starts with an underscore, such as `_name`, has the "Ignored" colour and is described as ignored, as `_` is.** Refs [#4734](https://github.com/intellij-elixir/intellij-elixir/issues/4734).
- [#5277](https://github.com/intellij-elixir/intellij-elixir/pull/5277) [@sh41](https://github.com/sh41)
  - **A quick fix in a `~r`, and "Remove attribute" in a `~H`, `~E` or `~L`, now changes the source instead of raising internal errors, a `~r` with `#{...}` now shows errors beside an interpolation instead of false warnings, and "Edit Fragment" is now offered.** Refs [#5273](https://github.com/intellij-elixir/intellij-elixir/issues/5273).
- [#5275](https://github.com/intellij-elixir/intellij-elixir/pull/5275) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, Go to Declaration and Quick Documentation on an atom that names a function open that function: the plug of `plug :fetch_session`, the pipeline or plug of `pipe_through :browser`, the option of `use DemoWeb, :html`, and the callback of `setup :create_user`.** Go to Declaration on a call of a function a macro defines under a name you give it, as `user(name: "a")` after `Record.defrecord :user, name: nil`, opens the line that gives the name. Refs [#5256](https://github.com/intellij-elixir/intellij-elixir/issues/5256).
  - **With "Run the expander" on, a call in a `quote` on a name the `quote` aliases opens the function of the module aliased, in Go to Declaration, Quick Documentation and Parameter Info:** after `alias Process, as: P`, `P.demonitor(ref)` is `Process.demonitor/1` alone, not `Port.demonitor/1` as well, and after `alias :maps, as: M`, `M.keys(map)` is `:maps.keys/1`, not `Map.keys/1`. Refs [#5256](https://github.com/intellij-elixir/intellij-elixir/issues/5256).
  - **The atom of `apply(M, :f, [a | rest])` or `{M, :f, [a, k: 1, j: 2]}` leads to the function of the right arity, in Go to Declaration, Quick Documentation, Find Usages and Rename:** a list's keyword pairs count one by one, and where the rest of the list isn't written out, every arity of the function is offered, as for `apply(M, :f, args)`. Refs [#5256](https://github.com/intellij-elixir/intellij-elixir/issues/5256).
- [#5268](https://github.com/intellij-elixir/intellij-elixir/pull/5268) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, `count`, `fragment`, `like` and the other functions of an Ecto query have Ecto's documentation, declaration and parameters, completion offers them, and `fragment` and `over` are no longer reported for their number of arguments.** Refs [#5177](https://github.com/intellij-elixir/intellij-elixir/issues/5177).
  - **With "Run the expander" off, a query function in a `select`'s `=>` pair or struct, such as `avg` in `%{"total" => avg(p.x)}`, is found in `Ecto.Query.API`.** Refs [#5177](https://github.com/intellij-elixir/intellij-elixir/issues/5177).
  - **A variable bound inside parentheses in an Ecto query, as `p` in `from((p in Post), ...)`, resolves, and with "Run the expander" off a query function written in parentheses, as `avg` in `select(q, [p], (avg(p.x)))`, is found in `Ecto.Query.API`.** Refs [#5177](https://github.com/intellij-elixir/intellij-elixir/issues/5177).
  - **A name on the line under its `^` is read as pinned, not as a new variable.** Refs [#5177](https://github.com/intellij-elixir/intellij-elixir/issues/5177).
  - **Among the names completion gets only from the index, one from a library module no longer comes before one from the project or one several modules define.** Refs [#5177](https://github.com/intellij-elixir/intellij-elixir/issues/5177).
  - **With "Run the expander" on, a call past the point the expansion stops at goes to its function when a `defdelegate` of the same name takes fewer arguments.** Refs [#5177](https://github.com/intellij-elixir/intellij-elixir/issues/5177).
  - **In a LiveView template, `@socket` passed to `assign` through an arrow operator other than `|>`, as in `socket ~> track() |> assign(:a, 1)`, opens that expression and not the variable it starts with.** Refs [#5177](https://github.com/intellij-elixir/intellij-elixir/issues/5177).
- [#5264](https://github.com/intellij-elixir/intellij-elixir/pull/5264) [@sh41](https://github.com/sh41)
  - **Find Usages and Rename take only what Elixir calls for a use of a function.** Rename of `size/1` or `options/0` no longer rewrites `<<n::size(8)>>`, a type or a module attribute of the same name. A capture or an atom in a `~H`, `~E` or `~L`, and the function that `{__MODULE__, :name, args}` or `apply(__MODULE__, :name, args)` names, are now found and renamed. An `assoc/2` outside a join has its Quick Documentation, highlighting and Parameter Info, and a macro in a bitstring segment its Parameter Info and parameter hints. Refs [#5163](https://github.com/intellij-elixir/intellij-elixir/issues/5163).
  - **Every write and read of a module attribute is found and renamed as one attribute.** Rename from a second `@timeout` no longer leaves the reads above it, and the atoms of `Module.register_attribute/3` and `Module.put_attribute/3` are renamed too. Refs [#5164](https://github.com/intellij-elixir/intellij-elixir/issues/5164).
  - **A clause below a head that declares its defaults is read with the head's arities.** One separator line stands above such a definition and all its attributes, whatever their order, and its breadcrumb names every arity. A definition that overrides another below a `defoverridable` has a separator line of its own. Go to Declaration from a message reaches its handler. A `mix.exs` whose `deps`, `elixirc_paths` or `project` takes a default has its dependencies, source folders and app read. A `use` of a module whose `__using__` has such a head brings in what its `quote` holds, and its aliases are no longer reported as "not defined or aliased in this scope".
  - **Rename of a component no longer misses a tag in a `~H` now and then.**
- [#5270](https://github.com/intellij-elixir/intellij-elixir/pull/5270) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, Go to Declaration, Quick Documentation, Find Usages, Rename, completion, config keys and the unresolvable module inspection inside a `.heex`, `.eex` or `.leex` file answer from the module that compiles the file, with the aliases and imports it has where it does.** Fixes [#5012](https://github.com/intellij-elixir/intellij-elixir/issues/5012).
- [#5269](https://github.com/intellij-elixir/intellij-elixir/pull/5269) [@sh41](https://github.com/sh41)
  - **Fewer false syntax errors in templates and `~r` regular expressions that Elixir compiles.** Fixes [#5204](https://github.com/intellij-elixir/intellij-elixir/issues/5204), [#5250](https://github.com/intellij-elixir/intellij-elixir/issues/5250).
  - **Typing and pasting in a long `.heex` is fast, and white space before a tag in a `.eex` keeps its colour as you type.** Refs [#5204](https://github.com/intellij-elixir/intellij-elixir/issues/5204).
- [#5262](https://github.com/intellij-elixir/intellij-elixir/pull/5262) [@sh41](https://github.com/sh41)
  - **An SDK whose home is a symlink shows its new version when the symlink moves to another install while the old one stays on disk, as after `mise install` of a newer patch.** Refs [#4933](https://github.com/intellij-elixir/intellij-elixir/issues/4933).
  - **The banner about an SDK shows its whole sentence in a narrow editor, with its links on a second row.** Refs [#4933](https://github.com/intellij-elixir/intellij-elixir/issues/4933).
- [#5252](https://github.com/intellij-elixir/intellij-elixir/pull/5252) [@sh41](https://github.com/sh41)
  - **A map or struct stays recognised while one of its values is still to be typed, as in `%Team{name: "A", active: }`, so the names in it and the code around it keep resolving.** Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
  - **In a function head or on the left of `=`, a name that a map's braces only read, such as `team` in `%Team{team | name: "A"}` or `id` in `%{id => name}`, is no longer taken for a new variable, and a variable assigned in a map's key, as in `%{(key = new_key()) => 1}`, is found from where it is used later.** Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
  - **Nested maps written with `=>` no longer take twice as long to parse at each level.** Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
  - **Nested calls without parentheses, and a string with no closing `"`, no longer take twice as long to parse at each level when a later line holds a comma.** Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
- [#5265](https://github.com/intellij-elixir/intellij-elixir/pull/5265) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, Go to Declaration on a Phoenix route's action, as `:home` in `get "/", PageController, :home`, opens the controller's function.** Refs [#5048](https://github.com/intellij-elixir/intellij-elixir/issues/5048).
- [#5261](https://github.com/intellij-elixir/intellij-elixir/pull/5261) [@sh41](https://github.com/sh41)
  - **A call into an umbrella app that the caller's app doesn't depend on says so, and a quick fix adds it to `deps`.** Refs [#5156](https://github.com/intellij-elixir/intellij-elixir/issues/5156).
  - **"Elixir references" says when a remote call names a function that exists but is private.** Refs [#5154](https://github.com/intellij-elixir/intellij-elixir/issues/5154).
- [#5243](https://github.com/intellij-elixir/intellij-elixir/pull/5243) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a function that a compiled library's `use` writes, such as `Repo.insert`, is found where the library writes it.** Go to Declaration opens its `def` in the library's source, and not the decompiled macro. Parameter Info, Quick Documentation, completion and parameter hints show its own argument names in place of `arg1, arg2`, with the library's source attached or without, as they do for a function that `EEx.function_from_string` defines in a `use`. A function with no `@doc` that replaces a default the `use` hides says "Not part of the public API" in Quick Documentation. One that a `@before_compile` callback writes, or that is in a module a `use` writes, shows the docs of the `@callback` it implements. Refs [#4746](https://github.com/intellij-elixir/intellij-elixir/issues/4746).
  - **With "Run the expander" on, parameter hints show at every arity of a function with a default argument that a `use` writes, where the module replaces only the largest.** Quick Documentation on a `defdelegate` no longer takes the docs of `f/3` for those of a function `f/2` that has none, so it shows the docs of the `@callback` the delegation implements. Refs [#4746](https://github.com/intellij-elixir/intellij-elixir/issues/4746).
  - **Decompiled code and the default arguments of compiled functions are printed as they were written.** A field read is `env.module`, not `env.module()`. Sigils, interpolated strings, captures of operators, `..`, `**` and stepped ranges such as `a..b//2` are printed as Elixir code. An operation keeps its parentheses where they matter: `(a + b) * c` was shown as `a + b * c`. Refs [#4746](https://github.com/intellij-elixir/intellij-elixir/issues/4746).
  - **Decompiled code no longer swaps the two branches of an `if`.** In a library compiled with Elixir 1.19 or older, the code under `do` was shown under `else`, and `a || b` was shown as `a || x`. An access such as `map[{:b, c}]` is no longer shown as `map[b: c]`. Refs [#5253](https://github.com/intellij-elixir/intellij-elixir/issues/5253).
  - **Go to Declaration on a module name that is a key in a config file goes to the module.** It no longer offers the other config lines that set the same key. Refs [#5209](https://github.com/intellij-elixir/intellij-elixir/issues/5209).
- [#5258](https://github.com/intellij-elixir/intellij-elixir/pull/5258) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, Go to Declaration, Quick Documentation, Find Usages, Rename, completion and the unresolvable module inspection inside a `~H`, `~E` or `~L` answer from the module the sigil is in, and `@name` is no longer listed as a use of a function `name/0`.** Refs [#5012](https://github.com/intellij-elixir/intellij-elixir/issues/5012).
  - **Go to Declaration at a config key in a `~H`, `~E` or `~L` reaches its setting after a call such as `Integer.to_string(@n)`, also with "Run the expander" off.** Refs [#5012](https://github.com/intellij-elixir/intellij-elixir/issues/5012).
  - **With "Run the expander" on, a call in a `~H`, `~E` or `~L` of another module's macro is reported when nothing requires that module.** Refs [#5012](https://github.com/intellij-elixir/intellij-elixir/issues/5012).
- [#5257](https://github.com/intellij-elixir/intellij-elixir/pull/5257) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, Go To Declaration on the controller or LiveView of a Phoenix route opens the module the route goes to where its `scope` gives the rest of the name, Quick Documentation there shows that module's documentation, and the module is no longer reported as unresolved.** Refs [#5048](https://github.com/intellij-elixir/intellij-elixir/issues/5048).
- [#5240](https://github.com/intellij-elixir/intellij-elixir/pull/5240) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, code that runs while a project compiles is evaluated through a macro called in a `for` generator, a map, a struct or a pattern, and through `__MODULE__` in a pattern, and a binary generator's `size(...)` that calls a function, such as `Bitwise.bsl(n, 1)`, gives the right size.** Refs [#5229](https://github.com/intellij-elixir/intellij-elixir/issues/5229).
- [#5247](https://github.com/intellij-elixir/intellij-elixir/pull/5247) [@sh41](https://github.com/sh41)
  - **In a `.heex`, a `~H` or an EEx template, Go To Declaration, Find Usages and Rename treat a variable as one from its binding to its uses: a `:for` or `:let` name, a match in a tag or a condition, and a variable of the function around the `~H`.** Refs [#5162](https://github.com/intellij-elixir/intellij-elixir/issues/5162).
  - After a line that binds a variable again, such as `task = task <> "!"`, Go To Declaration on a later `task` goes to that line alone, in Elixir code and in templates. Find Usages and Rename still take every binding and use of `task` as one variable. Refs [#5223](https://github.com/intellij-elixir/intellij-elixir/issues/5223).
  - Go To Declaration, Find Usages and Rename work on the value of a typed bitstring segment, the `task` in `<<task::binary>>`, in a module's body, a script or a template.
  - In a pattern that binds a name and pins the same one, such as `{task, ^task}`, Go To Declaration, Find Usages and Rename take the pinned `task` for the variable bound before the pattern, in Elixir code and in templates. Completion after the `^` no longer offers a name that only the pattern binds. Refs [#5162](https://github.com/intellij-elixir/intellij-elixir/issues/5162).
  - Go To Declaration, Find Usages and Rename in Elixir code read a name in parentheses as Elixir does: the guard's `task` in `fn task when (is_atom(task)) -> task end` is the parameter. A `task = id` in a function under a `^`, as in an Ecto query's `^Enum.map(ids, fn id -> ... end)`, binds its name. Refs [#5162](https://github.com/intellij-elixir/intellij-elixir/issues/5162).
- [#5241](https://github.com/intellij-elixir/intellij-elixir/pull/5241) [@sh41](https://github.com/sh41)
  - **A Mix project added while a project was closed gets its own module when that project next opens.** Refs [#5157](https://github.com/intellij-elixir/intellij-elixir/issues/5157).
  - A `mix.exs` in a test fixture, a `priv` template, or any folder marked Sources, Test Sources, Resources or Excluded no longer gets a module. To add a real project kept in another's `lib` or `test`, use **File > New > Module from Existing Sources**.
  - A Mix project that a link leads to no longer gets a second module, and a fetched dependency linked from `node_modules` gets no module.
  - `test/support` inside a marked `test` is no longer reported as unmarked.
- [#5246](https://github.com/intellij-elixir/intellij-elixir/pull/5246) [@sh41](https://github.com/sh41)
  - **Completing a module name shows the list sooner, as it no longer parses the files of the modules it offers.** Refs [#5234](https://github.com/intellij-elixir/intellij-elixir/issues/5234).
- [#5239](https://github.com/intellij-elixir/intellij-elixir/pull/5239) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, completion lists the names in scope first, no longer repeats a name for every module that defines it, and offers an Erlang module's functions only where the file imports it.** Refs [#5177](https://github.com/intellij-elixir/intellij-elixir/issues/5177).
- [#5238](https://github.com/intellij-elixir/intellij-elixir/pull/5238) [@sh41](https://github.com/sh41)
  - **`~H`, `~L` and `~E` templates edit quickly and correctly, and Phoenix templates and `~r` regular expressions show fewer false warnings and errors.** Fixes [#4547](https://github.com/intellij-elixir/intellij-elixir/issues/4547), [#5185](https://github.com/intellij-elixir/intellij-elixir/issues/5185), [#5187](https://github.com/intellij-elixir/intellij-elixir/issues/5187), [#5190](https://github.com/intellij-elixir/intellij-elixir/issues/5190), [#5191](https://github.com/intellij-elixir/intellij-elixir/issues/5191), [#5192](https://github.com/intellij-elixir/intellij-elixir/issues/5192).
- [#5237](https://github.com/intellij-elixir/intellij-elixir/pull/5237) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, Go to Declaration, Find Usages, Rename and Quick Documentation connect a callback's implementation to its `@callback` where a function that `__using__` calls writes the `@behaviour`, and Go to Declaration, Find Usages and Rename connect a `def` in a `quote` to the callbacks of the modules the `quote` is compiled into.** Refs [#5194](https://github.com/intellij-elixir/intellij-elixir/issues/5194).
- [#5235](https://github.com/intellij-elixir/intellij-elixir/pull/5235) [@sh41](https://github.com/sh41)
  - **The file and folder choosers in run configurations now start from the project, and on 2026.3 a project in WSL or a container can browse to its own folders for Working directory.** Refs [#5225](https://github.com/intellij-elixir/intellij-elixir/issues/5225).
  - A Distillery configuration saved with "Use default" for Replace OS vars no longer replaces variables: that choice turned replacement on by accident, and it has been removed.
  - Experimental Settings has its Beta badge again on 2026.3.
- [#5228](https://github.com/intellij-elixir/intellij-elixir/pull/5228) [@sh41](https://github.com/sh41)
  - **PyCharm and RubyMine: Settings > Languages & Frameworks > Elixir picks a project's Elixir SDK in the platform's own SDK field, which also adds one from disk or from a detected install, and changes it only when you click Apply or OK.** Refs [#5195](https://github.com/intellij-elixir/intellij-elixir/issues/5195).
- [#5232](https://github.com/intellij-elixir/intellij-elixir/pull/5232) [@sh41](https://github.com/sh41)
  - **Find Usages and Rename of a module, or of the name an `alias ... as:` gives it, now reach its uses in `~H`, `~L` and `~E`, in HEEx, LEEx and EEx templates, in component tags such as `<Badge.show>`, and by full name in `iex>` examples.** Refs [#5159](https://github.com/intellij-elixir/intellij-elixir/issues/5159).
  - **In a template file, `__MODULE__` and an aliased name are now read as in the module that compiles it, so a top-level module of the same name no longer claims the use, and Go To Declaration goes to the right one.** Refs [#5159](https://github.com/intellij-elixir/intellij-elixir/issues/5159).
- [#5226](https://github.com/intellij-elixir/intellij-elixir/pull/5226) [@sh41](https://github.com/sh41)
  - **Completion where a field's value goes in a struct's braces, such as `%User{name: }`, offers functions and variables instead of modules.** Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
  - **Quick Documentation on a type shows only the `@typedoc` written for it, not that of a type before it.** A `@typedoc since: "1.2.0"` after the text no longer hides the text. Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
  - **Quick Documentation on a function shows the `@deprecated` and `@impl` written for it where a `@callback` comes between.** Where a function has several `@deprecated`, above one clause or on different ones, the last is shown. Its heads are listed in the order the module defines them. Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
  - **Quick Documentation on a function shows only the `@spec`s that name it, not those written above it for another function or arity.** The method separators group a `@spec` with the function beneath it by the same rule, so one written for another function is separated from it. Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
  - **Quick Documentation's link to what a `defdelegate` calls opens where the target's module is named by an atom such as `:"my module"`.** The link, the Rename preview and Find Usages write such modules, and functions and types whose names need them, in quotes, as Elixir does, and so does the error on a type that is not defined. Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
  - **With "Run the expander" on, Quick Documentation on a function that a `use` adds as a `defdelegate` says what it delegates to in the module called.** Where several modules had the same `use`, it could name another module's function. Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
  - **The structure view lists a `@spec` under its function before the `@spec`'s `::` is typed.** Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
- [#5227](https://github.com/intellij-elixir/intellij-elixir/pull/5227) [@sh41](https://github.com/sh41)
  - **"Configure from mise" no longer replaces an SDK choice made while it runs, such as setting a module to inherit the project SDK.** Fixes [#5184](https://github.com/intellij-elixir/intellij-elixir/issues/5184).
- [#5231](https://github.com/intellij-elixir/intellij-elixir/pull/5231) [@sh41](https://github.com/sh41)
  - **Errors and completion come back sooner while you type in a module that `use`s others, such as a Phoenix component module.** Refs [#5168](https://github.com/intellij-elixir/intellij-elixir/issues/5168).
  - **A variable no longer resolves to, or completes as, a parameter of a function that a `use` imports or defines.** Refs [#5168](https://github.com/intellij-elixir/intellij-elixir/issues/5168).
- [#5219](https://github.com/intellij-elixir/intellij-elixir/pull/5219) [@sh41](https://github.com/sh41)
  - **In HEEx, a `{` typed straight after an attribute's `=` replaces the quotes the editor added, instead of landing inside them.** Refs [#5174](https://github.com/intellij-elixir/intellij-elixir/issues/5174).
  - **Enter after an unclosed `do` writes its `end` again.** Refs [#5175](https://github.com/intellij-elixir/intellij-elixir/issues/5175).
  - **A space after `do` or `fn` no longer writes a second `end` when the block already has one.** Refs [#5175](https://github.com/intellij-elixir/intellij-elixir/issues/5175).
  - **A name after a dot, such as `p.end`, is no longer matched as a block's `do` or `end`.** Refs [#5175](https://github.com/intellij-elixir/intellij-elixir/issues/5175).
  - **Completion in an unclosed EEx tag no longer reports an internal error.** Refs [#5176](https://github.com/intellij-elixir/intellij-elixir/issues/5176).
  - **An attribute that follows a `{...}` value in a `.heex` template, or an unquoted `<%= ... %>` value in a `.eex` template, is read and highlighted as an attribute.** Refs [#5189](https://github.com/intellij-elixir/intellij-elixir/issues/5189).
  - **Enter between a tag and its closing tag in a `.heex` template indents the caret and the closing tag.** Refs [#5189](https://github.com/intellij-elixir/intellij-elixir/issues/5189).
  - **HTML tags are offered inside HEEx component and slot tags.** Refs [#5186](https://github.com/intellij-elixir/intellij-elixir/issues/5186).
- [#5220](https://github.com/intellij-elixir/intellij-elixir/pull/5220) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a module keeps its functions, callbacks and struct fields in Go To Declaration, Quick Documentation and completion while an edit makes its body raise.** Refs [#5102](https://github.com/intellij-elixir/intellij-elixir/issues/5102).
  - **With "Run the expander" on, a file first read before its SDK could be found no longer goes without the expander's answers until the project's SDK or libraries change.** Refs [#5102](https://github.com/intellij-elixir/intellij-elixir/issues/5102).
- [#5218](https://github.com/intellij-elixir/intellij-elixir/pull/5218) [@sh41](https://github.com/sh41)
  - **A Mix project below the opened folder has its compile output set to the `_build` Mix builds it in, and an umbrella itself is no longer given one.** Fixes [#5009](https://github.com/intellij-elixir/intellij-elixir/issues/5009).
  - **In a module that keeps its JDK beside the project's Elixir SDK, calls to Elixir's own modules, such as `Enum.map`, resolve.** Refs [#5088](https://github.com/intellij-elixir/intellij-elixir/issues/5088).
- [#5213](https://github.com/intellij-elixir/intellij-elixir/pull/5213) [@sh41](https://github.com/sh41)
  - **The New Project and New Module wizards keep the files already in the location you choose, such as a cloned repository's `.git` and README, where they deleted everything there before running `mix new`; a location that already has a `mix.exs` is refused, with nothing written.** Refs [#4904](https://github.com/intellij-elixir/intellij-elixir/issues/4904).
- [#5210](https://github.com/intellij-elixir/intellij-elixir/pull/5210) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a regex, or a path from an environment variable or your home directory, in a project's config no longer leaves most component files of a Phoenix project unread.** Refs [#5183](https://github.com/intellij-elixir/intellij-elixir/issues/5183).
- [#5214](https://github.com/intellij-elixir/intellij-elixir/pull/5214) [@sh41](https://github.com/sh41)
  - **Completion and errors come back sooner while you type where many variables are in scope.** Refs [#5168](https://github.com/intellij-elixir/intellij-elixir/issues/5168).
- [#5208](https://github.com/intellij-elixir/intellij-elixir/pull/5208) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a function in a LiveView or component module leads to your own `def`, not to Phoenix's source, except a component with `attr` or `slot`.** Refs [#5166](https://github.com/intellij-elixir/intellij-elixir/issues/5166).
- [#5200](https://github.com/intellij-elixir/intellij-elixir/pull/5200) [@sh41](https://github.com/sh41)
  - **Rename of a function with default arguments renames all of its clauses and the calls in them, and the callback or protocol function it implements, wherever it starts. Find Usages and Highlight Usages in File list the same calls, and Go To Declaration, Go to Super and the gutter icon work from each clause of an implementation.** Refs [#5158](https://github.com/intellij-elixir/intellij-elixir/issues/5158).
- [#5207](https://github.com/intellij-elixir/intellij-elixir/pull/5207) [@sh41](https://github.com/sh41)
  - **An umbrella's apps share its Elixir SDK: a notification and a banner say when an app uses another, an umbrella with no valid Elixir SDK is named once instead of app by app, and Settings > Elixir lists the umbrella in place of its apps.** Refs [#5088](https://github.com/intellij-elixir/intellij-elixir/issues/5088).
- [#5206](https://github.com/intellij-elixir/intellij-elixir/pull/5206) [@sh41](https://github.com/sh41)
  - **An `EEx.function_from_*` function whose argument list is a module attribute, such as `@args`, now has its arity and parameter names, so Quick Documentation shows `render(q, x)`, with or without a `@doc`.** Refs [#5014](https://github.com/intellij-elixir/intellij-elixir/issues/5014).
  - **With "Run the expander" on, a call that is looked up in the index, such as one after a `use` of a module that isn't found, no longer matches a library function at an arity its compiled module doesn't have.** Refs [#5014](https://github.com/intellij-elixir/intellij-elixir/issues/5014).
  - **Quick Documentation now answers with the caret just after a name or an operator, such as after `valid?` in `valid?(x)`, `Name` in `defmodule Name do` or `|>` in `a |> b`.** Refs [#5014](https://github.com/intellij-elixir/intellij-elixir/issues/5014).
  - **Go to Declaration and Find Usages on a module attribute read in its own new value, such as the second `@list` in `@list [:a | @list]`, now go to the earlier write.** Refs [#5173](https://github.com/intellij-elixir/intellij-elixir/issues/5173).
- [#5203](https://github.com/intellij-elixir/intellij-elixir/pull/5203) [@sh41](https://github.com/sh41)
  - **A template's block no longer shows syntax errors because of how its tags follow each other, so names bound in it resolve.** Examples are `<% x = 1 %>` directly after `do %>`, and `<% else %>` followed by `<% _ -> %>`. Refs [#3956](https://github.com/intellij-elixir/intellij-elixir/issues/3956).
- [#5180](https://github.com/intellij-elixir/intellij-elixir/pull/5180) [@sh41](https://github.com/sh41)
  - **"Configure from mise" no longer blocks the IDE: it sets up the pinned SDKs in the background, and one notification names any module it couldn't set up.** Refs [#5135](https://github.com/intellij-elixir/intellij-elixir/issues/5135).
  - **An SDK notice no longer appears while the IDE is still indexing a project it has just opened.** Refs [#5135](https://github.com/intellij-elixir/intellij-elixir/issues/5135).
- [#5167](https://github.com/intellij-elixir/intellij-elixir/pull/5167) [@sh41](https://github.com/sh41)
  - **Find Usages lists every call written in a documentation example without logging "Injected range outside the file", and Rename writes the new name at each one, not elsewhere in the doc.** Refs [#5144](https://github.com/intellij-elixir/intellij-elixir/issues/5144).
  - **Shift+F6 inside a documentation example, a `~H` template or another injected fragment opens the Rename dialog, since renaming in place there wrote the wrong text.** Refs [#5144](https://github.com/intellij-elixir/intellij-elixir/issues/5144).
  - **A function, module or variable declared in a documentation example no longer stops being found after the file is edited.** Refs [#5144](https://github.com/intellij-elixir/intellij-elixir/issues/5144).
- [#5160](https://github.com/intellij-elixir/intellij-elixir/pull/5160) [@sh41](https://github.com/sh41)
  - **Importing a Mix project, Reconfigure and the folder-mark check now mark the folders `mix.exs` compiles and tests: Sources from `elixirc_paths:`, such as `dev`, and Test Sources from `test_paths:` and folders only the `:test` env compiles; `web` and `spec` are no longer marked unless named, and an umbrella root gets only its excluded folders.** Refs [#5039](https://github.com/intellij-elixir/intellij-elixir/issues/5039).
  - **In a file Mix compiles, Go to Declaration, the unresolved-module inspection and completion's own search for modules no longer reach a module of a project Mix doesn't put on that file's code path, such as a project nested in the tree, the outer project from a nested one, or an umbrella app the app doesn't declare.** Refs [#5039](https://github.com/intellij-elixir/intellij-elixir/issues/5039).
  - **A `deps:` written as a list in `project/0`, rather than through a function, is now read: its `path:` dependencies get their libraries from the Mix sync, and its dependencies' config keys are known.** Refs [#5039](https://github.com/intellij-elixir/intellij-elixir/issues/5039).
  - **`elixirc_paths:` and `test_paths:` read through a local call now follow only the clauses Mix runs: the env a clause is chosen for is carried into the calls it makes, each argument is matched, and a clause whose pattern can't be an atom isn't run for `Mix.env()`.** Refs [#5039](https://github.com/intellij-elixir/intellij-elixir/issues/5039).
- [#5161](https://github.com/intellij-elixir/intellij-elixir/pull/5161) [@sh41](https://github.com/sh41)
  - **Quick Documentation shows a type or callback such as `@type t :: <<_::8>>`, and a module name holding `<` or `&`, as written, and the hint a Ctrl+hover shows names an operator such as `<>`.** Refs [#5140](https://github.com/intellij-elixir/intellij-elixir/issues/5140).
- [#5132](https://github.com/intellij-elixir/intellij-elixir/pull/5132) [@sh41](https://github.com/sh41)
  - **An Elixir SDK whose home was upgraded in place runs, builds and is ranked in the SDK chooser as the version it now holds, which the tool manager's table and the broken-classpath notice show too, adding a second Elixir SDK of the same version no longer removes the first, SDK detection suggests an Elixir release ahead of its release candidates, and an Erlang SDK is named and labelled for its OTP release rather than its folder.** Refs [#5033](https://github.com/intellij-elixir/intellij-elixir/issues/5033).
- [#5150](https://github.com/intellij-elixir/intellij-elixir/pull/5150) [@sh41](https://github.com/sh41)
  - **Go to Declaration on `R` after `alias X, as: R` or `require X, as: R` goes to the `as:`, Find Usages and Rename of `R` cover the uses it binds, a rename of `X` keeps the name `R`, and Find Usages and Rename of `X.Sub` cover `R.Sub`.** Refs [#5042](https://github.com/intellij-elixir/intellij-elixir/issues/5042).
  - **Find Usages and Rename of a module follow the aliases in scope: after `alias Other.Foo`, `Foo.Bar` is `Other.Foo.Bar`, not the top-level `Foo.Bar`, and after `alias A.Inner`, a rename of `A.Inner.Sub` to `A.Other` writes `A.Other` for `Inner.Sub`.** Refs [#5042](https://github.com/intellij-elixir/intellij-elixir/issues/5042).
  - **Find Usages of a module lists the `__MODULE__`s in its own body, and a rename of the module leaves them.** Refs [#5042](https://github.com/intellij-elixir/intellij-elixir/issues/5042).
  - **`defimpl P, for: T` under `alias X.P` is named `X.P.T`, as Elixir names it, and `for: [A, B]` names `X.P.A` and `X.P.B`, so modules nested in it, Go to Class, its breakpoints, its breadcrumb and sticky line, the structure view and the `__MODULE__` hint use that name.** Refs [#5042](https://github.com/intellij-elixir/intellij-elixir/issues/5042).
  - **Find Usages and Show Usages from a `@callback`, a `@macrocallback` or a protocol function, from one of its implementations or from a call of one, list each implementation.** Refs [#5042](https://github.com/intellij-elixir/intellij-elixir/issues/5042).
  - **Rename refuses a module name Elixir reserves at the project's Elixir version, such as `Any` or `Elixir`, and `True`, `False` and `Nil` from Elixir 1.14, and `Elixir` as the name an `as:` gives.** Refs [#5042](https://github.com/intellij-elixir/intellij-elixir/issues/5042).
- [#5151](https://github.com/intellij-elixir/intellij-elixir/pull/5151) [@sh41](https://github.com/sh41)
  - **Running JetBrains AI's next edits after an editor action no longer raises a read access error from the Elixir plugin.** Refs [#5146](https://github.com/intellij-elixir/intellij-elixir/issues/5146).
  - **A dependency option in `mix.exs` that the plugin doesn't use, such as `version:`, is no longer reported as an IDE error.** Refs [#5147](https://github.com/intellij-elixir/intellij-elixir/issues/5147).
  - **Deleting or moving a project folder while the plugin is reading it no longer raises an error.** Refs [#5148](https://github.com/intellij-elixir/intellij-elixir/issues/5148).
  - **Adding or removing a breakpoint in an EEx file while debugging no longer raises a read access error.** Refs [#5149](https://github.com/intellij-elixir/intellij-elixir/issues/5149).
  - **A breakpoint in an EEx template now finds its module when the template is in a subfolder on Windows, or outside its module's folder.** Refs [#5149](https://github.com/intellij-elixir/intellij-elixir/issues/5149).
- [#5152](https://github.com/intellij-elixir/intellij-elixir/pull/5152) [@sh41](https://github.com/sh41)
  - **Completing a struct's name after `%`, before its `{` is typed, offers the structs under what is typed.** Refs [#5143](https://github.com/intellij-elixir/intellij-elixir/issues/5143).
- [#5137](https://github.com/intellij-elixir/intellij-elixir/pull/5137) [@sh41](https://github.com/sh41)
  - **Removing or changing `deps_path:` removes the libraries only the old deps folder gave.** Refs [#5114](https://github.com/intellij-elixir/intellij-elixir/issues/5114).
  - **Deleting a `path:` dependency in the deps folder removes its library even when no source folder of it was imported.** Refs [#5115](https://github.com/intellij-elixir/intellij-elixir/issues/5115).
  - **A `path:` dependency in the deps folder whose `mix.exs` writes its `app:` as an attribute is imported as the one library its declaration names, so a library named for its folder no longer appears.** Refs [#5115](https://github.com/intellij-elixir/intellij-elixir/issues/5115).
  - **Mix projects are found as apps whichever order the folders are walked in when one project's `deps_path:` holds another.** Refs [#5116](https://github.com/intellij-elixir/intellij-elixir/issues/5116).
  - **A dependency from a `subdir:`, or a `path:` dependency a project declares under another name, whose `mix.exs` writes its `app:` as an attribute reads its own app's config.** Refs [#5117](https://github.com/intellij-elixir/intellij-elixir/issues/5117).
  - **Resolving the dependencies of a project whose dependencies form layered diamonds no longer takes exponential time and memory.**
- [#5142](https://github.com/intellij-elixir/intellij-elixir/pull/5142) [@sh41](https://github.com/sh41)
  - **HEEx reads `{` as Phoenix does in start tags, comments, doctypes and `phx-no-curly-interpolation` bodies, so `<script src={~p"/assets/js/app.js"}>` no longer reports "Cannot resolve file".** Refs [#5138](https://github.com/intellij-elixir/intellij-elixir/issues/5138).
- [#5136](https://github.com/intellij-elixir/intellij-elixir/pull/5136) [@sh41](https://github.com/sh41)
  - **Go To and Find Usages at `&(name/arity)` work as at `&name/arity`, completing `&name/` inserts the name alone, an alias to a module defined nowhere no longer jumps to another module of the same short name, the last of several aliases of one name wins, also in `alias Foo.{Short, Other.Short}`, reformatting keeps a capture such as `&Mod.name()/1` together, completing an Erlang function such as `:base64.encode` inserts its parameters as variables (`data, options`), not as aliases (`Data, Options`), and with Run the expander on, completion inside a capture that fails to expand still offers the names in scope.** Refs [#5101](https://github.com/intellij-elixir/intellij-elixir/issues/5101).
- [#5130](https://github.com/intellij-elixir/intellij-elixir/pull/5130) [@sh41](https://github.com/sh41)
  - **In a file Mix compiles, Go to Declaration, completion and the unresolved-module inspection now reach the modules Mix compiles, from the folders `elixirc_paths:` names such as `test/support`, and no longer a module in `priv` or in an `.exs` under `lib`.** Refs [#5039](https://github.com/intellij-elixir/intellij-elixir/issues/5039).
  - **With "Run the expander" on, a file is expanded as Mix compiles it: a file Mix doesn't compile, such as an `.ex` in `priv`, as a script, and one it does, such as an `.exs` `elixirc_paths:` names or a file under a nested `mix.exs` in those folders, as the project's, with its app, config and `parser_options`.** Refs [#5039](https://github.com/intellij-elixir/intellij-elixir/issues/5039).
- [#5133](https://github.com/intellij-elixir/intellij-elixir/pull/5133) [@sh41](https://github.com/sh41)
  - **Deleting or renaming an Elixir or Erlang SDK is told in one notice once the dialog closes: a deleted SDK in use is named as deleted, deleting a paired Erlang SDK opens no dialog, references updated to a renamed SDK at open or after an intellij-erlang SDK moves are named, and a run whose program can't start no longer also blames "Mix settings".** Refs [#5089](https://github.com/intellij-elixir/intellij-elixir/issues/5089), [#5029](https://github.com/intellij-elixir/intellij-elixir/issues/5029).
- [#5127](https://github.com/intellij-elixir/intellij-elixir/pull/5127) [@sh41](https://github.com/sh41)
  - **Go To Implementation at a call of a protocol's function, or at a compiled protocol's decompiled `def`, finds its implementations; completion and Go to Symbol offer `Kernel`'s `..//`, where completion after `Kernel.` offered `//`, and Go To Declaration at the `//` of `first..last//step` lands on it, the structure view lists a computed `@spec` with the function it specifies, and `defmacro @expr`'s `@` and `defmacro (..)`'s `..` are highlighted as the macro's name.** Fixes [#4835](https://github.com/intellij-elixir/intellij-elixir/issues/4835).
- [#5131](https://github.com/intellij-elixir/intellij-elixir/pull/5131) [@Beehtrix](https://github.com/Beehtrix)
  - **Debugger calls now report the underlying `OtpErlangExit` when the debug server process dies during a timed mailbox wait, instead of a raw `ExecutionException`.** Refs [#3939](https://github.com/intellij-elixir/intellij-elixir/issues/3939).
- [#5123](https://github.com/intellij-elixir/intellij-elixir/pull/5123) [@sh41](https://github.com/sh41)
  - **Configuring an SDK from a tool manager no longer assigns an Elixir SDK that can't run and says why instead, and controls that open a dialog end in "...".** Fixes [#5011](https://github.com/intellij-elixir/intellij-elixir/issues/5011).
- [#5121](https://github.com/intellij-elixir/intellij-elixir/pull/5121) [@sh41](https://github.com/sh41)
  - **Completion no longer offers the name being typed as a variable, and with Run the expander on it offers a struct's fields at a name typed after other pairs and the fields a module's struct held before its body raised; and where the expansion places no module, as in a `quote` whose file doesn't parse, a `quote` no module uses, or a `defimpl` of a protocol that doesn't exist, completion, Quick Documentation and Go To read the definitions written in that body, and completion offers an alias's functions after its dot.** Refs [#5101](https://github.com/intellij-elixir/intellij-elixir/issues/5101).
- [#5125](https://github.com/intellij-elixir/intellij-elixir/pull/5125) [@sh41](https://github.com/sh41)
  - **Quick Documentation at a module's name, at the atom a `defmodule` names it by, or inside an infix operator such as `<>` now documents that module or operator, not `Kernel.defmodule` or nothing.** Refs [#5014](https://github.com/intellij-elixir/intellij-elixir/issues/5014).
- [#5122](https://github.com/intellij-elixir/intellij-elixir/pull/5122) [@sh41](https://github.com/sh41)
  - **With Run the expander on, a link in a compiled (`.beam`) module's documentation opens that module's private functions, and a call of one from another module is reported as only resolving to invalid results, as the compiler reports it, instead of as resolving to nothing.** Refs [#5014](https://github.com/intellij-elixir/intellij-elixir/issues/5014).
- [#5108](https://github.com/intellij-elixir/intellij-elixir/pull/5108) [@sh41](https://github.com/sh41)
  - **A project whose `deps_path:` names another folder, or whose umbrella builds its apps' `_build`, has its dependencies found, synced and marked where Mix keeps them, each dependency's library named for its app.** A file in a content root with no `mix.exs` of its own reads the config of the project above it, which compiles it. Fixes [#5075](https://github.com/intellij-elixir/intellij-elixir/issues/5075).
- [#5118](https://github.com/intellij-elixir/intellij-elixir/pull/5118) [@sh41](https://github.com/sh41)
  - **With Maven on in IntelliJ IDEA, Build and run configurations work again.** Fixes [#5107](https://github.com/intellij-elixir/intellij-elixir/issues/5107).
- [#5113](https://github.com/intellij-elixir/intellij-elixir/pull/5113) [@sh41](https://github.com/sh41)
  - **An Elixir SDK's Erlang SDK is found at the Erlang home its settings store, in the IDE and in builds, so an Erlang SDK of the same name at another install is no longer used in its place and a build no longer fails on a renamed Erlang SDK.** Refs [#5033](https://github.com/intellij-elixir/intellij-elixir/issues/5033).
- [#5106](https://github.com/intellij-elixir/intellij-elixir/pull/5106) [@sh41](https://github.com/sh41)
  - **With Run the expander on, a struct's fields are offered after a pair whose value is a call with a `do` block, such as `with ... do ... end`, and at a struct named by a `quote`'s own alias, and none are offered among the keywords of a call without parentheses, such as `foo a: 1, `.** Refs [#4797](https://github.com/intellij-elixir/intellij-elixir/issues/4797).
- [#5103](https://github.com/intellij-elixir/intellij-elixir/pull/5103) [@sh41](https://github.com/sh41)
  - **In a compiled (`.beam`) module's documentation, in Quick Documentation and beside the completion popup, links to the module's own functions, private ones included, now open.** Refs [#5014](https://github.com/intellij-elixir/intellij-elixir/issues/5014).
- [#5095](https://github.com/intellij-elixir/intellij-elixir/pull/5095) [@sh41](https://github.com/sh41)
  - **Where the IDE keeps a workspace model per machine, moving an SDK's home onto another machine on the Elixir SDKs and Internal Erlang SDKs pages, such as from a local path to a WSL distribution's, is refused at Apply with a message to add a new SDK on that machine, instead of an IDE error.** Fixes [#5090](https://github.com/intellij-elixir/intellij-elixir/issues/5090).
- [#5094](https://github.com/intellij-elixir/intellij-elixir/pull/5094) [@sh41](https://github.com/sh41)
  - **Clicking a protocol's gutter icon, or a `defimpl`'s, no longer logs "Do not use PsiElement for popup model" when it has two or more targets.** Fixes [#5087](https://github.com/intellij-elixir/intellij-elixir/issues/5087).
- [#5085](https://github.com/intellij-elixir/intellij-elixir/pull/5085) [@sh41](https://github.com/sh41)
  - **On IDEs without Project Structure, a module's Elixir SDK list offers only the SDKs on its project's machine, so a local project is not offered a WSL distribution's SDKs and a WSL project is offered its own.** Fixes [#5080](https://github.com/intellij-elixir/intellij-elixir/issues/5080).
- [#5083](https://github.com/intellij-elixir/intellij-elixir/pull/5083) [@sh41](https://github.com/sh41)
  - **EEx and HEEx templates highlight their template data in the language the file is parsed with.**
- [#5073](https://github.com/intellij-elixir/intellij-elixir/pull/5073) [@sh41](https://github.com/sh41)
  - **A folder inside a Mix project that is another module's content root is no longer marked in the Mix project's module when that module is set up, reported there as unmarked, or marked there by Reconfigure Now.** Refs [#4874](https://github.com/intellij-elixir/intellij-elixir/issues/4874).
  - **An umbrella's apps are found where Mix finds them, rather than as any `apps/<name>` holding a `mix.exs`, so an umbrella with another `apps_path:` or an `apps:` list no longer has its apps' folders left unmarked by Reconfigure Now and unreported by the notice, their dependencies left unwired in a single-module umbrella, or Credo run from the wrong folder: under its `apps_path:` where `mix.exs` writes it as a relative path, even outside the umbrella's folder, limited to those its `apps:` lists, and with the apps of an app that is itself an umbrella included. An absolute or computed `apps_path:` gives no apps, an app the umbrella's own entry excludes is left out, and an app's `in_umbrella:` dependency is the app beside it, as Mix reads it.** Refs [#4874](https://github.com/intellij-elixir/intellij-elixir/issues/4874).
  - **A project nested in another no longer takes the other's dependencies before its own are fetched, and an umbrella app takes its umbrella's rather than a leftover `deps` or a `deps_path:` of its own.** Refs [#4874](https://github.com/intellij-elixir/intellij-elixir/issues/4874).
  - **A project's dependencies' libraries come from its `deps_path:` where `mix.exs` writes it as a relative path, rather than always from `deps`, and each project takes its own library of a dependency, including a Git dependency read from its `sparse:` or `subdir:`, wherever its deps folder is and however many projects share it, and a `path:` dependency on a checkout in another project's deps folder or outside every content root takes its sources from that checkout and its classes from the project's own `_build`, where Mix builds it, rather than an empty library or one built from the folder two above it; a computed `deps_path:` is read as `deps` and an absolute one as none.** Refs [#4874](https://github.com/intellij-elixir/intellij-elixir/issues/4874).
  - **A whole sync of an umbrella imported one module per app now wires its apps, and removes the libraries an earlier sync made from an app's leftover `deps`; a fetch into, or a removal from, the umbrella's `deps` now updates its libraries, and a change in an app's leftover `deps` no longer does.** Refs [#4874](https://github.com/intellij-elixir/intellij-elixir/issues/4874).
  - **The Mix deps check runs only for Elixir modules' Mix projects: once for an umbrella imported one module per app, under its apps' Elixir SDK, with "Install deps" and "Run mix deps" running in the umbrella from its notice or from any file in it, and for a project nested in another on its own.** Refs [#4874](https://github.com/intellij-elixir/intellij-elixir/issues/4874).
  - **A change in a Mix project's dependencies no longer rebuilds the libraries of a separate Mix project nested in its folder, which takes none of them; that project's libraries come from a sync of its own dependencies, or of the whole project.** Refs [#4874](https://github.com/intellij-elixir/intellij-elixir/issues/4874).
  - **Credo now runs in a Mix project nested in another that isn't an umbrella, and runs in each project under the Elixir SDK the Mix deps check takes for it.** Refs [#4874](https://github.com/intellij-elixir/intellij-elixir/issues/4874).
  - **Reconfigure Now clears the exclusion of a folder that should be a source folder and is marked both, so the folder-marks notice no longer stays after it.** Refs [#4874](https://github.com/intellij-elixir/intellij-elixir/issues/4874).
- [#5069](https://github.com/intellij-elixir/intellij-elixir/pull/5069) [@sh41](https://github.com/sh41)
  - **The BEAM Chunks assembly toolbar's options and the File Structure popup's "Show used" option are in sentence case.**
- [#5061](https://github.com/intellij-elixir/intellij-elixir/pull/5061) [@mvanhorn](https://github.com/mvanhorn)
  - **A quoted atom or keyword key over 255 UTF-8 bytes after unescaping no longer names an atom, even if it has 255 characters or fewer, and the same limit applies to quoted remote call names from Elixir 1.18 onward.** Fixes [#4938](https://github.com/intellij-elixir/intellij-elixir/issues/4938).
- [#5057](https://github.com/intellij-elixir/intellij-elixir/pull/5057) [@sh41](https://github.com/sh41)
  - **Find Usages and Highlight Usages in File list only usages in the scope searched, so a call into another file no longer marks that file's declaration range in the current editor or fails with `Invalid offsets`, and in a decompiled `.beam` they no longer mark stray text or list a use twice.** Fixes [#4784](https://github.com/intellij-elixir/intellij-elixir/issues/4784).
- [#5049](https://github.com/intellij-elixir/intellij-elixir/pull/5049) [@sh41](https://github.com/sh41)
  - **Enter, Auto-Indent Lines and Reformat Code keep a line of an Elixir example in documentation at its code block's column, rather than short of it or left of the heredoc's closing indent.** Fixes [#4966](https://github.com/intellij-elixir/intellij-elixir/issues/4966).
- [#5043](https://github.com/intellij-elixir/intellij-elixir/pull/5043) [@sh41](https://github.com/sh41)
  - **Options written in brackets, or as `{:key, value}` tuples, read as they do without them: `defimpl P, [for: X] do ... end` is the implementation of `P` for `X`, named `P.X` in the index, Go to Class and breakpoints, not one for the enclosing module; an `Ecto.Query.API` call in a bracketed `join/5` `on:` or `with_cte/3` `as:` resolves; and `@count` resolves to `assign(socket, [count: 1])` and `@title` to a bracketed `live_component/3` option.** `defimpl P, [for: X], do: ...`, with a separate `do:` list, still reads as having no `for:`, though Elixir reads `for: X` there too. Fixes [#5038](https://github.com/intellij-elixir/intellij-elixir/issues/5038).
- [#5035](https://github.com/intellij-elixir/intellij-elixir/pull/5035) [@sh41](https://github.com/sh41)
  - **In a PyCharm project with no interpreter set, Go to Declaration on a standard-library call such as `Enum.map` offers only the module's own Elixir SDK, not a choice between every Elixir SDK in the list.** Refs [#4921](https://github.com/intellij-elixir/intellij-elixir/issues/4921).
- [#5032](https://github.com/intellij-elixir/intellij-elixir/pull/5032) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a call of a function defined only in branches of a module-body `if` the expander can't choose, such as req's `handle_finch_headers/1`, still goes to each clause, but rename and Find Usages no longer start from it, and its documentation says the expander could not confirm the definition.** Refs [#4835](https://github.com/intellij-elixir/intellij-elixir/issues/4835).
- [#5030](https://github.com/intellij-elixir/intellij-elixir/pull/5030) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, reading a module attribute whose value the plugin can't work out no longer stops the module's later compile-time checks, so a module such as `Req.Steps`, which reads its version in a doc, expands in full.** Refs [#4917](https://github.com/intellij-elixir/intellij-elixir/issues/4917).
- [#5021](https://github.com/intellij-elixir/intellij-elixir/pull/5021) [@sh41](https://github.com/sh41)
  - **A Mix project opened as a new project keeps its modules when it is closed soon after opening.** Fixes [#4925](https://github.com/intellij-elixir/intellij-elixir/issues/4925).
- [#5019](https://github.com/intellij-elixir/intellij-elixir/pull/5019) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, code Elixir runs while it compiles gets the answer or error Erlang gives, instead of stopping, from `:sets.new/1` given any options, `:sets.from_list/2` given options that make a version 2 set, `:sets.size/1` and `:sets.to_list/1` of a version 1 set, a `:sets` call given something that isn't a set, `:file.read_file/2` before OTP 27, and `:elixir_config.is_bootstrap/0` and `identifier_tokenizer/0` before Elixir 1.13.** Fixes [#5006](https://github.com/intellij-elixir/intellij-elixir/issues/5006).
- [#5020](https://github.com/intellij-elixir/intellij-elixir/pull/5020) [@sh41](https://github.com/sh41)
  - **Quick Documentation at a function `Mix.Generator.embed_template` or `Mix.Generator.embed_text` defines, or `EEx.function_from_string` or `EEx.function_from_file` defines from bindings written as a list in its call, shows its head and module when no `@doc` is written above it, the "Not part of the public API" line under `@doc false`, and its `@spec` or `@deprecated` alone, and a link to it in its module's documentation opens it.** Refs [#5014](https://github.com/intellij-elixir/intellij-elixir/issues/5014).
- [#5007](https://github.com/intellij-elixir/intellij-elixir/pull/5007) [@sh41](https://github.com/sh41)
  - **An Elixir or Erlang install stops being read and watched for version changes once no open project and no open SDK settings page uses it, so closing a project, moving an SDK to another home or pointing a module at another SDK no longer leaves the old install watched for the rest of the session, an SDK configured through a symlink shows its install's new version once a version file changes, and Refresh Active Elixir SDK also refreshes the project SDK when every module names its own.** Refs [#4895](https://github.com/intellij-elixir/intellij-elixir/issues/4895).
- [#5008](https://github.com/intellij-elixir/intellij-elixir/pull/5008) [@sh41](https://github.com/sh41)
  - **Opening a Mix project's folder or `mix.exs` works the same way in every JetBrains IDE: every IDE asks whether to open `mix.exs` as a project or a file, names the module after its OTP app with its `.iml` beside `mix.exs`, and adds no `classes` output or Module Files Found question; a new project, opened or imported from Mix, keeps Settings for New Projects' Use Mix compiler; on IntelliJ IDEA each Mix module, including the New Project and New Module wizards', builds and tests in Mix's `_build`; and Project from Existing Sources lists the apps of the folder picked after going Back.** Refs [#4925](https://github.com/intellij-elixir/intellij-elixir/issues/4925).
- [#5003](https://github.com/intellij-elixir/intellij-elixir/pull/5003) [@sh41](https://github.com/sh41)
  - **Tab at the start of a line in a `@doc` or `@moduledoc` heredoc indents as far as in a Markdown file, counting from the closing `"""`.** Fixes [#4959](https://github.com/intellij-elixir/intellij-elixir/issues/4959).
- [#4997](https://github.com/intellij-elixir/intellij-elixir/pull/4997) [@sh41](https://github.com/sh41)
  - **In IntelliJ IDEA, an Elixir SDK browsed to a new home takes that home's paths and version at Apply, rather than keeping the old home's.** Refs [#4877](https://github.com/intellij-elixir/intellij-elixir/issues/4877).
  - **In the other IDEs, the Elixir SDK list shows the name typed in the Name field before Apply.** Refs [#4877](https://github.com/intellij-elixir/intellij-elixir/issues/4877).
  - **An Elixir SDK paired with another Erlang SDK on its page keeps, at Apply, the paths added or removed there.** Refs [#4877](https://github.com/intellij-elixir/intellij-elixir/issues/4877).
  - **An Erlang SDK added in Project Structure or Settings shows its full OTP version, such as 26.2.5.21, as Add Development SDKs already showed it, rather than its home directory's shorter name.** Refs [#4877](https://github.com/intellij-elixir/intellij-elixir/issues/4877).
- [#5001](https://github.com/intellij-elixir/intellij-elixir/pull/5001) [@sh41](https://github.com/sh41)
  - **Shift+Tab in a `@doc` or `@moduledoc` heredoc no longer moves a line left of the closing `"""`.** Refs [#4959](https://github.com/intellij-elixir/intellij-elixir/issues/4959).
- [#4994](https://github.com/intellij-elixir/intellij-elixir/pull/4994) [@sh41](https://github.com/sh41)
  - **Backspace at the start of a line's text in a `@doc` or `@moduledoc` heredoc acts as in a Markdown file and no longer moves the line left of the closing `"""`.** Refs [#4959](https://github.com/intellij-elixir/intellij-elixir/issues/4959).
- [#4989](https://github.com/intellij-elixir/intellij-elixir/pull/4989) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, the first Go to Declaration at a call in a `quote` no longer misses when the files that use the quote aren't open in an editor.** Fixes [#4836](https://github.com/intellij-elixir/intellij-elixir/issues/4836).
- [#4987](https://github.com/intellij-elixir/intellij-elixir/pull/4987) [@sh41](https://github.com/sh41)
  - **The run marker on a test module's `defmodule` runs that module's tests, rather than the whole file or, below line 1, the last test of each module above it.** Refs [#4958](https://github.com/intellij-elixir/intellij-elixir/issues/4958).
  - **An ExUnit or ESpec run made on a file, line or folder with a space in its path now passes `mix` the path whole.** Refs [#4958](https://github.com/intellij-elixir/intellij-elixir/issues/4958).
- [#4981](https://github.com/intellij-elixir/intellij-elixir/pull/4981) [@sh41](https://github.com/sh41)
  - **The ? button on each of the plugin's Settings pages opens that page's section of the README for the installed version instead of JetBrains' help, and Settings > Editor > File and Code Templates now lists the ExUnit.Case and ESpec templates.** Refs [#4908](https://github.com/intellij-elixir/intellij-elixir/issues/4908).
- [#4986](https://github.com/intellij-elixir/intellij-elixir/pull/4986) [@sh41](https://github.com/sh41)
  - **Completion after `Kernel.` offers `@`, the module attribute macro.** Refs [#4835](https://github.com/intellij-elixir/intellij-elixir/issues/4835).
- [#4978](https://github.com/intellij-elixir/intellij-elixir/pull/4978) [@sh41](https://github.com/sh41)
  - **Folding a documentation section header hides only that section's text, as in a `.md` file, leaving the blank lines before the next header visible.** Refs [#4959](https://github.com/intellij-elixir/intellij-elixir/issues/4959).
- [#4975](https://github.com/intellij-elixir/intellij-elixir/pull/4975) [@sh41](https://github.com/sh41)
  - **Enter on the line after an indented code example in documentation puts the caret where a `.md` file does, rather than continuing the example's code.** Refs [#4959](https://github.com/intellij-elixir/intellij-elixir/issues/4959).
- [#4974](https://github.com/intellij-elixir/intellij-elixir/pull/4974) [@sh41](https://github.com/sh41)
  - **Go To Symbol no longer lists a function whose name is computed, such as `def unquote(name)(x)` in a `for` or a `quote`, under `unquote`.** Refs [#4835](https://github.com/intellij-elixir/intellij-elixir/issues/4835).
- [#4970](https://github.com/intellij-elixir/intellij-elixir/pull/4970) [@sh41](https://github.com/sh41)
  - **Names with letters Unicode added after 12.1, such as `𱍐` or `ࢾ`, are read as Elixir reads them, and each Elixir release's own identifier rules decide which letters a name may hold, with Elixir's error given once per name and, from Elixir 1.14, an atom's error column counted from its colon, as Elixir counts it.** Refs [#4085](https://github.com/intellij-elixir/intellij-elixir/issues/4085).
- [#4971](https://github.com/intellij-elixir/intellij-elixir/pull/4971) [@sh41](https://github.com/sh41)
  - **A whitespace-only line under an indented code example in documentation is part of the example only where a `.md` file reads it so, so Enter and Backspace on the line after an example behave as Markdown.** Refs [#4959](https://github.com/intellij-elixir/intellij-elixir/issues/4959).
- [#4967](https://github.com/intellij-elixir/intellij-elixir/pull/4967) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, code that tokenizes a name past ASCII, such as `é_ü`, while it compiles no longer stops the expander on Elixir 1.14 and later with OTP 28 or earlier.** Refs [#4955](https://github.com/intellij-elixir/intellij-elixir/issues/4955).
- [#4969](https://github.com/intellij-elixir/intellij-elixir/pull/4969) [@sh41](https://github.com/sh41)
  - **Modules whose names are computed, such as `defmodule unquote(name)` in two macros or `defmodule name` in a `for`, are no longer one module, so renaming or finding a function, type or nested module in one leaves the others, and a piped `defmodule` is named by the value piped into it; a function of `Inner` nested in a computed module is shown in `Inner` rather than `?.Inner`, a module named by a dynamic atom by its written text rather than `?`, a protocol function in a computed module as `P.p/1` rather than `?.P.p/1`, and a type of `B` nested in `A` as `A.B.t/0` rather than `B.t/0`.** Refs [#4835](https://github.com/intellij-elixir/intellij-elixir/issues/4835).
- [#4962](https://github.com/intellij-elixir/intellij-elixir/pull/4962) [@sh41](https://github.com/sh41)
  - **Start New Line on a documentation line, Enter after a quote line and smart Backspace in an indented documentation heredoc keep the closing indent, and so does auto-wrap when it is on.** Refs [#4918](https://github.com/intellij-elixir/intellij-elixir/issues/4918).
- [#4964](https://github.com/intellij-elixir/intellij-elixir/pull/4964) [@sh41](https://github.com/sh41)
  - **A variable used as a `receive`'s `after` timeout is read, not taken as a new one, so Find Usages, Rename and Go to Declaration follow it, also where the clause is written as `receive after: (...)`.** Fixes [#4951](https://github.com/intellij-elixir/intellij-elixir/issues/4951).
  - **A variable inside `unquote` or `unquote_splicing` in a function head is the one bound above it, not a new one, in Find Usages, Rename and Go to Declaration.** Fixes [#4951](https://github.com/intellij-elixir/intellij-elixir/issues/4951).
  - **A name written twice in one list or tuple of a function head resolves to its first writing, which is the one Elixir binds.** Fixes [#4951](https://github.com/intellij-elixir/intellij-elixir/issues/4951).
- [#4961](https://github.com/intellij-elixir/intellij-elixir/pull/4961) [@sh41](https://github.com/sh41)
  - **On Windows, an ExUnit or ESpec run configuration made from a file or folder is named and run by its path within the Mix project, no longer by its full path.** Refs [#4893](https://github.com/intellij-elixir/intellij-elixir/issues/4893).
- [#4952](https://github.com/intellij-elixir/intellij-elixir/pull/4952) [@sh41](https://github.com/sh41)
  - **A `defprotocol` or `defimpl` whose name ends in `Test` is no longer taken for an ExUnit test module, so a `test`, `doctest` or `describe` inside it gets no run marker and Go to Test from inside it looks for its tests, not for a test subject.** Refs [#4905](https://github.com/intellij-elixir/intellij-elixir/issues/4905).
- [#4944](https://github.com/intellij-elixir/intellij-elixir/pull/4944) [@sh41](https://github.com/sh41)
  - **`mix.exs` and config files are read as Elixir runs them where a value branches or a list holds tuples: a `project/0`, `deps/0` or dependency helper that ends in an `if`, `unless`, `case`, `cond`, `receive`, `try` or `with`, bare or as `Kernel.if`, gives each value its clauses may return, so ecto_sql's `ecto_dep()` helpers name their dependencies; a dependency helper gives only its last expression, and only the clauses a literal argument matches; a dependency written as another module's function, such as `Helpers.a_dep()`, is no longer fetched, as `deps: Other.deps()` already wasn't; a variable bound in one `rescue`, `else` or `->` clause, or inside a `&` capture, no longer hides the function of that name elsewhere, nor does one a `with` clause binds in that `with`'s `else`, nor does one bound in an earlier element of the same list or in a parameter's default value, or named in a `cond` condition, while a `with` or `for` clause's `<-` now hides it as `=` does; `config :my_app, [{:retries, 1}]` sets `retries`, and `:application.set_env/1,2` or `Application.put_all_env/1,2` given `{app, env}` tuples is filed under each app; and a config file that ends in a `try` whose list is only in its `after`, a `try` whose `else` replaces its list, a `with` whose clauses give no list, an `if` with an empty body, a parenthesis whose list follows a `config` call, or a `Kernel.defmodule` is no longer taken as returning its config.** Refs [#4716](https://github.com/intellij-elixir/intellij-elixir/issues/4716).
- [#4949](https://github.com/intellij-elixir/intellij-elixir/pull/4949) [@sh41](https://github.com/sh41)
  - **Reading `Mix.Project.config()` at compile time, as mint and sentry do for their version, no longer stops a later `Logger` call or other macro in the same module.** Refs [#4912](https://github.com/intellij-elixir/intellij-elixir/issues/4912).
- [#4945](https://github.com/intellij-elixir/intellij-elixir/pull/4945) [@sh41](https://github.com/sh41)
  - **IEx run configurations start Elixir 1.15.0-rc.0, and an SDK whose version can't be read gets the newest release's run arguments rather than those of releases before 1.15.** Fixes [#4901](https://github.com/intellij-elixir/intellij-elixir/issues/4901).
- [#4931](https://github.com/intellij-elixir/intellij-elixir/pull/4931) [@sh41](https://github.com/sh41)
  - **Go To Declaration on the name a `require Count, as: C` gives, as on `C` in `C.count(x)` or on `@for` in `defimpl Shape, for: C`, lands on a compiled `Count`, where it went nowhere.** Refs [#4835](https://github.com/intellij-elixir/intellij-elixir/issues/4835).
- [#4942](https://github.com/intellij-elixir/intellij-elixir/pull/4942) [@sh41](https://github.com/sh41)
  - **Which characters a name may hold follows the Unicode version the module's Elixir release was built with, so completion quotes a name using a character Elixir 1.11 or 1.12 does not accept, and Elixir 1.19.0-rc.0's names are checked by Unicode 16.0.** Refs [#4901](https://github.com/intellij-elixir/intellij-elixir/issues/4901).
- [#4936](https://github.com/intellij-elixir/intellij-elixir/pull/4936) [@sh41](https://github.com/sh41)
  - **Turning "Enable automatic Mix deps checking" or "Enable ~H Sigil HEEx language injection" on or off on the Experimental Settings page now applies to open projects at once, and the "Enable literal sigil injection (~S, ~W, etc.)" checkbox, which did nothing, is gone.** Refs [#4899](https://github.com/intellij-elixir/intellij-elixir/issues/4899).
- [#4930](https://github.com/intellij-elixir/intellij-elixir/pull/4930) [@sh41](https://github.com/sh41)
  - **Elixir in `.eex`, `.leex` and `.heex` templates, and in `~H`, `~E` and `~L` sigils when HEEx injection is on, is parsed by the rules of the module's Elixir release rather than the newest release's.** Refs [#4901](https://github.com/intellij-elixir/intellij-elixir/issues/4901).
- [#4927](https://github.com/intellij-elixir/intellij-elixir/pull/4927) [@sh41](https://github.com/sh41)
  - **On Elixir before 1.13, the error for a quoted keyword key after `x.**` shows the key as Elixir reads it: a `\` ending a line joins it to the next, and a `\xHH` escape is one byte.** Refs [#4913](https://github.com/intellij-elixir/intellij-elixir/issues/4913).
  - **A string, charlist, quoted atom or keyword key holding a `\x` or `\u` with no hex digits after it, or from Elixir 1.20 a `\x` without two hex digits, is read as code Elixir rejects, not as a value.** Refs [#4913](https://github.com/intellij-elixir/intellij-elixir/issues/4913).
- [#4923](https://github.com/intellij-elixir/intellij-elixir/pull/4923) [@sh41](https://github.com/sh41)
  - **What a `quote` runs where it is written is read there, as Elixir runs it: a `require` it unquotes, as in `quote do unquote(require Macros) end`, makes a later `Macros.ignore do x = 1 end` a macro whose `do` block is a scope of its own, and a match inside an `unquote` or in the `quote`'s options, as in `quote bind_quoted: [a: x = 1], do: a`, is the binding a later read of `x` resolves to.** Refs [#4716](https://github.com/intellij-elixir/intellij-elixir/issues/4716).
  - **A nested `quote` is read as Elixir reads it: a `@behaviour` unquoted in the options of `quote(opts, do: a)` is one that `use` injects, and in `quote(bind_quoted: [a: unquote(b)], do: a)`, given one argument, the `unquote` stays the nested `quote`'s, so `a` resolves to its key.**

- [#4879](https://github.com/intellij-elixir/intellij-elixir/pull/4879) [@sh41](https://github.com/sh41)
  - **`mix.exs` is read from the module Mix reads it from: a `use Mix.Project` is read through the aliases in scope where it is written, a project nested in another module has its own dependencies, and a second module that uses `Mix.Project`, which Mix fails to compile, is reported.** Refs [#4716](https://github.com/intellij-elixir/intellij-elixir/issues/4716).
  - **Find Usages and Rename of a module count a bare name, such as `Repo` after `alias MyApp.Repo`, only where the aliases in scope where it is written name the module, so a `Repo` after `use MyApp.Repo` or `import MyApp.Repo`, before the `alias`, after `alias MyApp.Repo, as: R`, or in another function than the `alias` is no longer counted.**
  - **A `do:` written in brackets, as in `if(c, [do: x])` or `quote([do: x])`, is the call's body, as one written bare is, and a `[do: ...]` list given to an operator, as in `opts = [do: 1]`, is a value, so a read of `opts` after it resolves and the structure view no longer shows the statement as a block.**
  - **A call in a macro's `do` block resolves to a function the macro's `quote` defines before `unquote(block)` when the head takes `[do: block]`, as it does when the head takes `do: block`.**
  - **Code a `quote` holds is read as quoted code in a call's arguments and in a module or function the `quote` writes, as it is elsewhere in its body: a variable it binds there is offered to a read nothing binds, and `Mod.unquote(name)(1)` there is a call of one argument.**
  - **In a `quote` inside another `quote`, a call on an alias the outer `quote` writes before it, such as `Repo.insert!(1)` after `alias MyApp.Repo`, is no longer reported as unresolved, as Elixir expands it through that `alias` where the code is injected.**
  - **A call after `use Foo.{A, B}` or `import Foo.{A, B}` resolves to what each member brings, as it does after `use Foo.A` or `import Foo.A`, and an atom member names the module Elixir joins it to: `Tools.{:"Elixir.Lib"}` is `Tools.Lib`, not `Lib`.**
  - **A variable matched in a function call's `do` block or `do:`, as in `IO.inspect do deps = [...] end`, is the variable a read after the call resolves to, so Go to Declaration goes to the match, and Find Usages and Rename of the match include that read. A module defined in such a block is nested in the module around the call, as Elixir defines it.**
  - **A variable read in a function call's argument or `do` block resolves to its binding before the call, as Elixir reads it, not to a match in another of the call's arguments: after `x = 1`, the second `x` in `foo(x = 2, x)` is `x = 1`. After the call, the last match in its arguments is the one in scope, as in `a = b = foo(x = 1, x = 2)`, and a bare name among them, as in `a = b = foo(x)`, is a read, not a binding. In a definition's head, the variable `unquote_splicing(args)` reads resolves to its binding, as in `args = Macro.generate_arguments(2, __MODULE__)`, not to itself.**
  - **A variable read in the right operand of `and` resolves to a match in its left operand, as Elixir reads it and as the plugin already read it after `&&`, `||` and `or`: in `(x = true) and x`, the second `x` is the match. A module defined in the left operand of `and` or `&&&`, or in a bracketed left operand of `&&`, as in `(defmodule(M, do: nil)) && M`, resolves in its right operand, as it already did for `||`, `or` and `|||`.**
  - **A config file's `config`, `import_config` and top-level `import`, and a read or write of the application env outside a template, name their module through the aliases in scope where they are written, as Elixir does, with "Run the expander" off or where expansion doesn't reach them: `App.get_env(:my_app, :k)` after `alias Application, as: App` reads `:k`, and `Config.config(:my_app, k: 1)` after `alias Foo, as: Config` is not a setting.**

- [#4900](https://github.com/intellij-elixir/intellij-elixir/pull/4900) [@sh41](https://github.com/sh41)
  - **Editing an indented Markdown `@doc`, `@moduledoc` or `@typedoc` heredoc no longer logs an error, Enter there, and in a `"..."` documentation string, no longer indents the new line too far, a heading, list item or paragraph directly after a code line is no longer treated as code, an indented line is highlighted as Elixir just where Markdown reads it as an indented code block, so no longer one that continues a paragraph or sits in a fenced or HTML block, and in a list a tab-indented code line is highlighted as code while an empty nested item no longer is.** Refs [#4876](https://github.com/intellij-elixir/intellij-elixir/issues/4876).
  - Documentation's Markdown no longer supports inline HTML, which is now plain text, nor Markdown's file drop, image gutter icon and intention, table and block-quote reformatting, code style settings or trailing-space stripping. Headings still fold. Backspace before a top-level list item now takes a second press to join it to the line above.

- [#4869](https://github.com/intellij-elixir/intellij-elixir/pull/4869) [@sh41](https://github.com/sh41)
  - **The Markdown in an indented `@doc`, `@moduledoc` or `@typedoc` heredoc keeps its blank lines and its lines indented less than the closing `"""`, so two paragraphs stay two, a paragraph after a list is no longer part of its last item, and a list item's paragraph after a blank line stays Markdown in a heredoc closed at column 0 or after a blank line holding as many spaces as the closing `"""` is indented, and an example indented as code after a list item's blank line is Elixir code.** Fixes [#4866](https://github.com/intellij-elixir/intellij-elixir/issues/4866).
  - **Quick Documentation keeps a documentation heredoc line indented less than the closing `"""` whole.**
  - **A `~r` heredoc is injected as the text Elixir decodes: each line starts after the heredoc's indentation.**
  - **A form feed at the start of a heredoc line is text, as in Elixir, not indentation: `\f"""` no longer ends the heredoc, and reformatting keeps such a line.**
  - **Reformatting a heredoc whose line, indented less than the closing `"""`, starts with a vertical tab no longer throws.**
  - **Typing in an injected `~H`, `~E` or `~L` heredoc whose text holds an escaped terminator (`\"""`, before Elixir 1.13) no longer logs an error. Go to Declaration on a config key written with an escaped quote from inside such a template's fragment now finds nothing; Find Usages of the key still finds it.**

- [#4872](https://github.com/intellij-elixir/intellij-elixir/pull/4872) [@sh41](https://github.com/sh41)
  - **A type of an Elixir module whose source isn't attached, such as `String.t()` or `String.Chars.t()`, now resolves, goes to its `@type` in the decompiled `.beam` and shows in Go to Symbol, a misspelled one such as `String.nope()` is reported as undefined, and `:erlang`'s own types such as `:erlang.timestamp()` and OTP 28's `-nominal` types such as `:timer.time()` are no longer reported as undefined.** Refs [#4868](https://github.com/intellij-elixir/intellij-elixir/issues/4868).

- [#4858](https://github.com/intellij-elixir/intellij-elixir/pull/4858) [@sh41](https://github.com/sh41)
  - **A type of an Elixir module whose source isn't attached, such as `String.t()`, or of an Erlang module compiled without `debug_info`, is no longer reported as undefined; with Run the expander on, Go to Declaration at a qualified type goes to the type in the module the macro expander finds, so `Inner.t()` before `defmodule Inner` goes nowhere, as in Elixir, and a type of a module `Module.create` makes is no longer reported.** Refs [#4854](https://github.com/intellij-elixir/intellij-elixir/issues/4854).

- [#4862](https://github.com/intellij-elixir/intellij-elixir/pull/4862) [@sh41](https://github.com/sh41)
  - **On IntelliJ IDEA, a Java module with an Elixir facet keeps the JDK it used when an Elixir SDK becomes the project SDK.** Refs [#4859](https://github.com/intellij-elixir/intellij-elixir/issues/4859).

- [#4863](https://github.com/intellij-elixir/intellij-elixir/pull/4863) [@sh41](https://github.com/sh41)
  - **The code in a `#{...}` of a `@doc`, `@moduledoc` or `@typedoc` string is Elixir to the editor: completion and typing there no longer treat it as Markdown.** Fixes [#4860](https://github.com/intellij-elixir/intellij-elixir/issues/4860).
  - **A regex sigil with a nested interpolation, as in `~r/aaaa#{"b#{c}"}d/`, is no longer cut at the wrong place for its regular expression.**

- [#4857](https://github.com/intellij-elixir/intellij-elixir/pull/4857) [@sh41](https://github.com/sh41)
  - **`mix.exs` is read as Mix reads it in more places, so the project's app, config path and dependencies, and where an umbrella dependency lives, are found where `project/0` or `deps` has a `rescue`, `catch` or `else`, where `deps: deps(:prod)` names one clause of several, where an option or a dependency is written as a tuple or in parentheses, where `in_umbrella:`, `optional:`, `git:` or `github:` is `false`, `nil` or another literal than `true`, where `path:` comes before `in_umbrella:`, and where a Git dependency also has a `path:` or `in_umbrella:`, or a dependency's own `in_umbrella:` dependency has a `path:`. An `only:` environment and a `test_load_filters:` entry are read through parentheses. A `path:`, `deps_path:`, `sparse:` or `subdir:` string, or a `test_load_filters:` suffix, now has its escapes decoded, one with interpolation is no longer taken as its written text, and a `deps:` that calls another module's function, or names a variable an `else` or `rescue` clause binds, no longer fetches the dependencies of the project's own `deps`.** Refs [#4716](https://github.com/intellij-elixir/intellij-elixir/issues/4716).

- [#4856](https://github.com/intellij-elixir/intellij-elixir/pull/4856) [@sh41](https://github.com/sh41)
  - **A documentation string that a `# language=` comment or a template sigil such as `~H` gives a language no longer also gets Markdown, which on the 2026.3.1 EAP logged `Invalid PSI Element` errors while it was highlighted.** Fixes [#4839](https://github.com/intellij-elixir/intellij-elixir/issues/4839).

- [#4855](https://github.com/intellij-elixir/intellij-elixir/pull/4855) [@sh41](https://github.com/sh41)
  - **The editor no longer reports a `NoSuchElementException` when two checks read the project's module names at once.** Fixes [#4809](https://github.com/intellij-elixir/intellij-elixir/issues/4809).

- [#4848](https://github.com/intellij-elixir/intellij-elixir/pull/4848) [@sh41](https://github.com/sh41)
  - **With Run the expander on, a `gettext/1` call in a function body no longer stops the expander: while `mix compile` compiles a `.ex` file, `Process.whereis/1` of a project or dependency module answers `nil`, as Gettext's extractor isn't running then.** Refs [#4841](https://github.com/intellij-elixir/intellij-elixir/issues/4841).

- [#4846](https://github.com/intellij-elixir/intellij-elixir/pull/4846) [@sh41](https://github.com/sh41)
  - **With Run the expander on, a module reads its own app's env while it compiles as `mix compile` does: only what config sets.** Fixes [#4842](https://github.com/intellij-elixir/intellij-elixir/issues/4842).

- [#4840](https://github.com/intellij-elixir/intellij-elixir/pull/4840) [@sh41](https://github.com/sh41)
  - **The Elixir SDK status bar widget no longer throws a `NullPointerException` when module roots change while the widget is being built.** Refs [#4632](https://github.com/intellij-elixir/intellij-elixir/issues/4632).

- [#4838](https://github.com/intellij-elixir/intellij-elixir/pull/4838) [@sh41](https://github.com/sh41)
  - **The Elixir references inspection checks an alias's whole module name, so `Foo.Missing` is reported when `Foo` is defined or aliased and `Foo.Missing` is not, and `Foo.Bar` is no longer reported when only `Foo.Bar` is defined, while the name an `alias` or `require` gives with `as:` and the `Foo` of `alias Foo.{A}` are not checked, `require Foo, as: M` makes `M.f()` resolve to `Foo` in both inspections and `M.Sub` resolve to `Foo.Sub`, `M` of `alias unquote(Foo), as: M` in a `quote` resolve to `Foo`, an `alias` of `Elixir.Foo` is read as one of `Foo`, the `Sub` of `alias __MODULE__.{Sub}` in a `quote` is not reported, Go to Definition and Find Usages on `Target.Missing` after `alias Target` no longer go to `Target`, the module an `alias` or `require` names is read before the `as:` name it gives, so Go to Definition on `Foo.Bar` of `alias Foo.Bar, as: Foo` reaches the module and no longer also the `alias`, after `alias NS.Foo` Go to Definition on the `Foo` of `require Foo, as: M` or `alias Foo, as: M` reaches `NS.Foo` and not a top-level `Foo`, and the `Bar` of `alias Foo.Bar` reaches `NS.Foo.Bar` and not a top-level `Foo.Bar`, and Go to Definition on a written `Elixir.Foo`, or on the `@for` or `@protocol` of a `defimpl` that writes it, reaches `Foo` and not `NS.Foo`, and the `Bar` of `alias Elixir.Foo.{Bar}` reaches `Foo.Bar` and not `NS.Foo.Bar`, and Find Usages of `NS.Foo` does not count it, nor Find Usages of `NS.Foo.Bar` that `Bar`, with the expander on `Repo` is no longer reported after `alias MyApp.Repo`, a `require ... as:`, or a call that may add one as a `use` does, in the same `quote`, and a file with a `use` the walk can't trace reports no alias.** Refs [#4831](https://github.com/intellij-elixir/intellij-elixir/issues/4831).

- [#4824](https://github.com/intellij-elixir/intellij-elixir/pull/4824) [@sh41](https://github.com/sh41)
  - **With Run the expander on, Go to Declaration on a function, macro or callback defined by a macro that a `use` injected lands on the line in the macro's `quote` that defines it, not on the `use`.** Fixes [#4504](https://github.com/intellij-elixir/intellij-elixir/issues/4504).

- [#4815](https://github.com/intellij-elixir/intellij-elixir/pull/4815) [@sh41](https://github.com/sh41)
  - **In a `quote`, `unquote(__MODULE__)` names the module the `quote` is written in, so calls through it and through `import unquote(__MODULE__)` resolve, a call qualified by `__MODULE__` or `__MODULE__.Sub` is no longer reported as undefined, `alias __MODULE__` or `use __MODULE__` in a `quote`, or `alias __MODULE__` in a module named by an atom, no longer breaks resolution in the file, and Go to Declaration lands once on a function that a module reaches by importing itself.** Fixes [#4700](https://github.com/intellij-elixir/intellij-elixir/issues/4700).

- [#4800](https://github.com/intellij-elixir/intellij-elixir/pull/4800) [@sh41](https://github.com/sh41)
  - **For a compiled function with a head with defaults, Go to Declaration from an `import ..., only:` key naming one of its arities lands on each clause that defines that arity, Find Usages from its decompiled head finds that key, and Go to Related from a clause in its source offers the decompiled clauses of each of its arities.** Refs [#4758](https://github.com/intellij-elixir/intellij-elixir/issues/4758).
  - **The BEAM Chunks editor of a `.beam` rewritten with its modification time unchanged shows its new chunks, not the ones read before the rewrite.** Refs [#4758](https://github.com/intellij-elixir/intellij-elixir/issues/4758).

- [#4794](https://github.com/intellij-elixir/intellij-elixir/pull/4794) [@sh41](https://github.com/sh41)
  - **Parameter Info and completion name a compiled Erlang function's parameters as its documentation does, from its `-spec` or its one clause's variables when either names every parameter and otherwise from its first clause's patterns, and the decompiled source shows a `-spec` written with its module's name.** Fixes [#4125](https://github.com/intellij-elixir/intellij-elixir/issues/4125). Refs [#4708](https://github.com/intellij-elixir/intellij-elixir/issues/4708).

- [#4778](https://github.com/intellij-elixir/intellij-elixir/pull/4778) [@sh41](https://github.com/sh41)
  - **An Erlang SDK whose home is an install prefix, such as `/usr`, `/opt/homebrew` or a Homebrew Cellar `erlang/<version>`, shows its OTP version, and choosing `/usr` on Fedora picks `/usr/lib64/erlang` as the home.** Refs [#4775](https://github.com/intellij-elixir/intellij-elixir/issues/4775).

- [#4770](https://github.com/intellij-elixir/intellij-elixir/pull/4770) [@sh41](https://github.com/sh41)
  - **A module defined inside a call's arguments, such as `IO.inspect(defmodule Sub do ... end)` or a `fn` passed to `Task.async`, is named inside the module around it, as Elixir names it, so `Outer.Sub` written elsewhere goes to it.** Refs [#4724](https://github.com/intellij-elixir/intellij-elixir/issues/4724).
  - **A module defined in the contents of `Module.create/3` is named inside the module that calls `Module.create`, not inside the module being created.** Refs [#4669](https://github.com/intellij-elixir/intellij-elixir/issues/4669).
  - **`alias __MODULE__.Socket` and `alias __MODULE__.Socket, as: Sock` name the module `__MODULE__.Socket` stands for, so `%Socket{}` and `%Sock{}` go to it, also in a nested module, and `alias __MODULE__` names the module it is in by its full name.** Refs [#4684](https://github.com/intellij-elixir/intellij-elixir/issues/4684).
  - **A module attribute used as a struct name, such as `%@m{}`, resolves to its `@m` declaration: Ctrl-click, Find Usages, Rename, completion and folding treat it like any other `@m`.** Refs [#4686](https://github.com/intellij-elixir/intellij-elixir/issues/4686).
  - **A module attribute read with a key, such as `@config[:key]`, resolves to its `@config` declaration in the same way, and in a LiveView `.leex` template `@form[:email]` goes to the `form` assign.**
  - **Inside a module defined in an `unquote` in a `quote`, `__MODULE__` names that module, not the module around the `quote`.** Refs [#4747](https://github.com/intellij-elixir/intellij-elixir/issues/4747).
  - **In a `defimpl` for a list, such as `defimpl P, for: [A, B]`, a `defmodule __MODULE__.X` is named `P.A.X` and `P.B.X`, as Elixir defines it, so both names go to it.**
  - **A `defimpl` for an atom, such as `defimpl P, for: :foo`, or one in a module named by an atom, is named as Elixir names it, such as `:"Elixir.P.foo"`, and `@for` in it goes to `defmodule :foo`; in `defmodule :foo`, `alias __MODULE__.Socket` names `:"Elixir.foo.Socket"`, so it goes to the module Elixir defines.**

- [#4766](https://github.com/intellij-elixir/intellij-elixir/pull/4766) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a definition inside a module body's `try`, `rescue`, `catch` or `receive ... after` is found, where Elixir runs the body it is in, and only there; and on Erlang/OTP before 25.3.1, a map update missing a key, as a clause of a module body's `with` that isn't a `<-` match, no longer hides the module's definitions, since Elixir drops that update.** Refs [#4741](https://github.com/intellij-elixir/intellij-elixir/issues/4741).

- [#4726](https://github.com/intellij-elixir/intellij-elixir/pull/4726) [@sh41](https://github.com/sh41)
  - **A module defined in a `quote` (such as by a `__using__` macro), in a function body, by `defmodule unquote(__MODULE__.Sub)` or by `Module.create/3` is named as Elixir names it, no longer as if nested in a module called `quote`, in the function or in the module around it, and a line breakpoint in such a module is set in that module; `quote([unquote: false], do: ...)` and `quote([bind_quoted: ...], do: ...)` are read with their options, as `quote unquote: false do ... end` is, so their `bind_quoted:` keys resolve, their `unquote`s stay code, and the structure view shows those options; and with Run the expander on and no SDK, a call in a `fn`, a capture or a template sigil such as `~H` finds its module's private function.** Refs [#4725](https://github.com/intellij-elixir/intellij-elixir/issues/4725), [#4669](https://github.com/intellij-elixir/intellij-elixir/issues/4669), [#4735](https://github.com/intellij-elixir/intellij-elixir/issues/4735).
- [#4762](https://github.com/intellij-elixir/intellij-elixir/pull/4762) [@sh41](https://github.com/sh41)
  - **The "Elixir references" inspection's hint for an undefined remote function lists the functions the project's Elixir version lists, in its order and spelling.** Refs [#4761](https://github.com/intellij-elixir/intellij-elixir/issues/4761).
- [#4754](https://github.com/intellij-elixir/intellij-elixir/pull/4754) [@sh41](https://github.com/sh41)
  - **With Run the expander on and no SDK, Quick Documentation of the atom in `apply/3` or an MFA tuple, and of a `@spec` head, shows the function's documentation, and a call at an arity nothing takes names the public functions of that name.** Fixes [#4699](https://github.com/intellij-elixir/intellij-elixir/issues/4699).
  - **Quick Documentation of Elixir in a `~H`, `~E` or `~L` sigil and a `.heex` file shows the function's documentation with Run the expander off.** Fixes [#4713](https://github.com/intellij-elixir/intellij-elixir/issues/4713).
  - **An EEx function whose arity is not known is listed as `name/?` and not `name/0`.** Fixes [#4705](https://github.com/intellij-elixir/intellij-elixir/issues/4705).
  - **A function a macro defines shows the documentation the macro recorded for it, and an override is titled from the clauses it overrides.** Fixes [#4721](https://github.com/intellij-elixir/intellij-elixir/issues/4721). Refs [#4720](https://github.com/intellij-elixir/intellij-elixir/issues/4720).
  - **Completing a call to a function a macro defines in the same file inserts its parameters and not `(arg1)`.** Fixes [#4723](https://github.com/intellij-elixir/intellij-elixir/issues/4723).
  - **A function that is not part of a module's public API, one written `@doc false`, marked `@impl` or named with a leading underscore without a doc, or defined by `defexception`, says so in Quick Documentation.** Refs [#4691](https://github.com/intellij-elixir/intellij-elixir/issues/4691).
  - **With Run the expander on and no SDK, Quick Documentation shows the project's own function and not a stale library `.beam`'s of the same module name.** Fixes [#4722](https://github.com/intellij-elixir/intellij-elixir/issues/4722).
- [#4732](https://github.com/intellij-elixir/intellij-elixir/pull/4732) [@sh41](https://github.com/sh41)
  - **A keyword option given twice in a call is read from its first pair, as Elixir reads it, so `alias String, as: First, as: Second` aliases `First`; an `alias ..., as:` name shows the whole call in lists, a `quote` with `location:` and `unquote:` shows one comma between them, and an alias whose module is in parentheses is read as Elixir reads it: `alias (Target), as: First` no longer throws when `First` is resolved, and `Bar` resolves after `alias (Foo.Bar)`.** Refs [#4715](https://github.com/intellij-elixir/intellij-elixir/issues/4715).
- [#4732](https://github.com/intellij-elixir/intellij-elixir/pull/4732) [@sh41](https://github.com/sh41)
  - **A float past a double's range, such as `1.0e400`, is reported as an error where it was accepted, digits apart by whitespace, such as `1 2`, are two tokens where they were read as one number, and a number Elixir rejects, such as `0b2`, is read as broken code when the expander evaluates it.** Refs [#4718](https://github.com/intellij-elixir/intellij-elixir/issues/4718).
- [#4709](https://github.com/intellij-elixir/intellij-elixir/pull/4709) [@sh41](https://github.com/sh41)
  - **Ctrl-click on `__MODULE__` in a module goes to that module again, instead of `Kernel.SpecialForms`.** Refs [#4706](https://github.com/intellij-elixir/intellij-elixir/issues/4706).
  - **Ctrl-click on `__MODULE__` inside a `~H`, `~E` or `~L` template goes to the module that holds the template, instead of `Kernel.SpecialForms`.** Refs [#4711](https://github.com/intellij-elixir/intellij-elixir/issues/4711).
  - **Ctrl-click on a call without parentheses in a one-line `do:` or `else:` body, such as `foo` in `def name, do: foo`, goes to its definition instead of staying on the call.** Refs [#4714](https://github.com/intellij-elixir/intellij-elixir/issues/4714).
  - **A variable and a function that share a name, such as `x` in `def name(x), do: x` beside `def x`, are no longer taken for each other: Ctrl-click, Quick Documentation, Find Usages and Rename treat a read of the variable as the variable alone, and a call such as `x(v)`, `v |> x`, `&x/1` or `x do ... end` as the function alone.** Refs [#4714](https://github.com/intellij-elixir/intellij-elixir/issues/4714).
  - **A group of `alias`, `import`, `require` or `use` lines, a documentation attribute (`@doc`, `@moduledoc`, `@typedoc`) or a type (`@type`, `@typep`, `@opaque`) that sits on a single line no longer folds, so no fold is left that the gutter cannot fold again.** Refs [#4707](https://github.com/intellij-elixir/intellij-elixir/issues/4707).
- [#4702](https://github.com/intellij-elixir/intellij-elixir/pull/4702) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a module whose body or macro builds a value holding one part in many places, such as `t = {t, t}` written many times, and then keys a map by it, compares or orders it, unquotes it or returns it from a macro, is expanded instead of stalling.** Refs [#4701](https://github.com/intellij-elixir/intellij-elixir/issues/4701).
- [#4689](https://github.com/intellij-elixir/intellij-elixir/pull/4689) [@sh41](https://github.com/sh41)
  - **An Elixir SDK with no Erlang SDK is reported once, where its Erlang SDK can be set up, instead of also failing the dependency check with an internal error when a project opens, or once for each of a Mix import's tasks.** Fixes [#4013](https://github.com/intellij-elixir/intellij-elixir/issues/4013).
- [#4681](https://github.com/intellij-elixir/intellij-elixir/pull/4681) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, an Elixir install left over from an older version no longer hides ExUnit's settings, so the `test` blocks of a test module are expanded.** Refs [#4677](https://github.com/intellij-elixir/intellij-elixir/issues/4677).
  - **With "Run the expander" on, an application the project doesn't have, such as `phoenix_view` in a generated Phoenix project, reads as having no settings, as it does in Elixir, so templates that look for it are expanded.** Refs [#4677](https://github.com/intellij-elixir/intellij-elixir/issues/4677).
  - **A `mix.exs` that writes `deps` or `project` as `defp deps, do: [...]` or `def project, do: [...]` has its dependencies and `deps_path` read, as one written with `do ... end` does.** Refs [#4677](https://github.com/intellij-elixir/intellij-elixir/issues/4677).
- [#4657](https://github.com/intellij-elixir/intellij-elixir/pull/4657) [@sh41](https://github.com/sh41)
  - **Opening a Mix project that has no `.idea` folder gives each app of an umbrella, or an app in a subfolder, its own Elixir module instead of a notification or a `.idea` in the app's folder, on PyCharm, RubyMine and the other IDEs that aren't IntelliJ IDEA, and on IntelliJ IDEA for a folder whose apps are all in subfolders; opening or importing a Mix project no longer takes the fetched dependencies of a project in a subfolder for apps, and finds the app of a project whose folder is named `assets`.** Fixes [#4623](https://github.com/intellij-elixir/intellij-elixir/issues/4623).
- [#4652](https://github.com/intellij-elixir/intellij-elixir/pull/4652) [@sh41](https://github.com/sh41)
  - **On IntelliJ IDEA, opening a Mix project that has no `.idea` folder, by File > Open or Get from VCS, no longer makes a JDK the project SDK or gives its modules the Elixir SDK picked in a cancelled import.** Fixes [#4618](https://github.com/intellij-elixir/intellij-elixir/issues/4618). Part of [#4623](https://github.com/intellij-elixir/intellij-elixir/issues/4623).
- [#4646](https://github.com/intellij-elixir/intellij-elixir/pull/4646) [@sh41](https://github.com/sh41)
  - **A compiled guard, such as `Kernel.is_nil/1`, is written as `defguard` in a `.beam`'s decompiled source, and a guard is listed with the macros in Structure and named a macro in Find Usages.** Refs [#4596](https://github.com/intellij-elixir/intellij-elixir/issues/4596).
- [#4644](https://github.com/intellij-elixir/intellij-elixir/pull/4644) [@sh41](https://github.com/sh41)
  - **Renaming an Erlang SDK or changing its home keeps every Elixir SDK paired with it, with the new home's Erlang modules, wherever it is done: from another tool such as mise, on a settings page while another page holds unapplied changes to those Elixir SDKs, or, with intellij-erlang, on its Erlang SDK in Project Structure.** Fixes [#4087](https://github.com/intellij-elixir/intellij-elixir/issues/4087).
  - **Closing Settings on IDEs other than IntelliJ IDEA no longer leaves the SDK editors of the Elixir SDKs and Internal Erlang SDKs pages in memory, where each opening of Settings added more.** Refs [#4087](https://github.com/intellij-elixir/intellij-elixir/issues/4087).
- [#4640](https://github.com/intellij-elixir/intellij-elixir/pull/4640) [@sh41](https://github.com/sh41)
  - **On IDEs other than IntelliJ IDEA, the editor banner of a file in an Elixir-type module says "Elixir Facet SDK is not defined", naming the facet those IDEs read, rather than a module SDK they have no setting for, and an Elixir project SDK no longer hides the banner of a module that reads its own Elixir SDK when that SDK is unset or missing.** Part of [#4623](https://github.com/intellij-elixir/intellij-elixir/issues/4623).
  - **On IntelliJ IDEA, the SDK widget no longer warns about an Elixir-type module whose own Elixir SDK differs from the project SDK, which is what Choose Elixir SDK... sets for such a module.** Part of [#4623](https://github.com/intellij-elixir/intellij-elixir/issues/4623).
  - **On IntelliJ IDEA, configuring the SDK from the tool manager gives a module that isn't Elixir-type the project SDK and leaves its JDK, rather than replacing that JDK with an Elixir SDK, and asks which Elixir SDK to use when such modules are pinned to different Elixir installs; on every IDE it also asks when the pinned Elixir install has several Elixir SDKs and no Erlang is pinned, rather than setting nothing.** Part of [#4623](https://github.com/intellij-elixir/intellij-elixir/issues/4623).
- [#4642](https://github.com/intellij-elixir/intellij-elixir/pull/4642) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a dependency's or Elixir's function answered from its source no longer counts a private head, a function head where the compiled module exports a macro or the reverse, or an arity a splice or default admits that the compiled module doesn't export, and a source edited to define its module once is answered from again.** Refs [#4610](https://github.com/intellij-elixir/intellij-elixir/issues/4610).
- [#4639](https://github.com/intellij-elixir/intellij-elixir/pull/4639) [@sh41](https://github.com/sh41)
  - **A call of a compiled guard, such as a dependency's `defguard` or `Kernel.is_struct/1`, is coloured as a guard call, as a source `defguard`'s already is, rather than as a macro call.** Refs [#4596](https://github.com/intellij-elixir/intellij-elixir/issues/4596).
- [#4635](https://github.com/intellij-elixir/intellij-elixir/pull/4635) [@sh41](https://github.com/sh41)
  - **An Elixir SDK is no longer paired with an Erlang SDK you didn't pick: a detected Elixir install picked in the New Project wizard, the Mix import or the Setup SDK banner, or configured from the tool manager with no Erlang pinned, asks for its Erlang, and other setups leave an SDK unpaired rather than guess; of two Erlang SDKs at one home, the one you picked stays paired.** Part of [#4623](https://github.com/intellij-elixir/intellij-elixir/issues/4623).
- [#4637](https://github.com/intellij-elixir/intellij-elixir/pull/4637) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, Go to Declaration, Quick Doc and Parameter Info on a function of a dependency or of Elixir itself, where the expander knows the calling module's imports and aliases, answer from its source, in `deps/` or the SDK's `lib`, rather than from its compiled `.beam`, so they land on and show the heads as written.** Refs [#4610](https://github.com/intellij-elixir/intellij-elixir/issues/4610), [#4602](https://github.com/intellij-elixir/intellij-elixir/issues/4602), [#4603](https://github.com/intellij-elixir/intellij-elixir/issues/4603).
- [#4634](https://github.com/intellij-elixir/intellij-elixir/pull/4634) [@sh41](https://github.com/sh41)
  - **A Mix project set up on PyCharm or another IDE without module SDK settings no longer shows its Elixir SDK twice under External Libraries on IntelliJ IDEA, and on those IDEs the Elixir facet's SDK now reaches the project by name, live, rather than as a copy written into the module.** On IntelliJ IDEA, a module whose only Elixir SDK was that copy asks for one through the Setup SDK banner. Refs [#4628](https://github.com/intellij-elixir/intellij-elixir/issues/4628).
- [#4629](https://github.com/intellij-elixir/intellij-elixir/pull/4629) [@sh41](https://github.com/sh41)
  - **In IDEs other than IntelliJ IDEA, choosing a new home for an Elixir or Erlang SDK in Settings no longer throws or logs an error, and takes the new home's library paths and version; Save Changes on the Elixir SDKs page no longer throws when Settings is shown as an editor tab; and when an SDK's paths change, External Libraries still names its library folders after their OTP applications.** Refs [#4627](https://github.com/intellij-elixir/intellij-elixir/issues/4627).
- [#4612](https://github.com/intellij-elixir/intellij-elixir/pull/4612) [@sh41](https://github.com/sh41)
  - **On Elixir 1.14 and later, the expander no longer stops a `defimpl` that ends in an `EEx.function_from_string` or `EEx.function_from_file` call, and a call it can't run in a parenthesised block no longer makes it run every branch of a `case` or `if` after that call.** Refs [#4577](https://github.com/intellij-elixir/intellij-elixir/issues/4577).
- [#4598](https://github.com/intellij-elixir/intellij-elixir/pull/4598) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, a library that holds an old Elixir or Erlang SDK's `ebin` no longer blanks the answers for the SDK modules they share, such as a remote `Kernel` macro.** Refs [#4594](https://github.com/intellij-elixir/intellij-elixir/issues/4594).
- [#4580](https://github.com/intellij-elixir/intellij-elixir/pull/4580) [@sh41](https://github.com/sh41)
  - **Mix dependency sync no longer fails or drops the syncs queued behind it when the IDE discards a `mix.exs`'s parsed form while the sync reads it.** Refs [#4579](https://github.com/intellij-elixir/intellij-elixir/issues/4579).
- [#4564](https://github.com/intellij-elixir/intellij-elixir/pull/4564) [@sh41](https://github.com/sh41)
  - **A documentation link to a function name that is missing, or defined only at another arity, no longer opens a longer-named function, and a link to an `EEx.function_from_string` function whose arity can't be known is now linked.** Refs [#4562](https://github.com/intellij-elixir/intellij-elixir/issues/4562).
- [#4557](https://github.com/intellij-elixir/intellij-elixir/pull/4557) [@sh41](https://github.com/sh41)
  - **Completing a function capture (`&name/arity`) offers each function only at an arity it is defined or imported at, and a call of an `embed_template` function without its assigns no longer resolves.** Refs [#4554](https://github.com/intellij-elixir/intellij-elixir/issues/4554).
- [#4514](https://github.com/intellij-elixir/intellij-elixir/pull/4514) [@sh41](https://github.com/sh41)
  - **Go To Symbol and completion show a `defguard` as compile time, a component tag resolves to what a call of its function resolves to, and the structure view no longer fails on an `EEx.function_from_string` whose kind is not a literal.** Fixes [#4511](https://github.com/intellij-elixir/intellij-elixir/issues/4511).
- [#4488](https://github.com/intellij-elixir/intellij-elixir/pull/4488) [@sh41](https://github.com/sh41)
  - **Find Usages and Rename find a capture or `import` key at every arity of a function with default arguments; Rename adds `as:` to a `defdelegate` whose target it can't rename, rewrites only the atom of an `unquote`-named function, and says why it refuses a name that needs quotes or a call, capture or `@spec` no arity takes.** Fixes [#4345](https://github.com/intellij-elixir/intellij-elixir/issues/4345).
- [#4481](https://github.com/intellij-elixir/intellij-elixir/pull/4481) [@sh41](https://github.com/sh41)
  - **Calls to a `defdelegate` whose target cannot be found, to a `defexception`, and to a function an EEx template or a `Mix.Generator` embed declares are coloured as function calls. Guards get their own "Calls > Guard" and "Declarations > Guard" colours, which default to the macro colours, and a `defguard`'s parameters are coloured as parameters. Only `Kernel`'s own functions get the predefined colour, not those of a module such as `MyKernel`.** Refs [#4435](https://github.com/intellij-elixir/intellij-elixir/issues/4435).
- [#4479](https://github.com/intellij-elixir/intellij-elixir/pull/4479) [@sh41](https://github.com/sh41)
  - **Quick Documentation is right where it was wrong or empty**: calls at the wrong arity, `apply/3` and `{Module, :name, arity}`, links written as atoms, a `@moduledoc` under an `if`, and `__MODULE__`. Fixes [#4471](https://github.com/intellij-elixir/intellij-elixir/issues/4471).
- [#4475](https://github.com/intellij-elixir/intellij-elixir/pull/4475) [@sh41](https://github.com/sh41)
  - **Completing an atom no longer decompiles every compiled module whose name matches, which could exhaust memory in a project whose SDK includes OTP.** Fixes [#4474](https://github.com/intellij-elixir/intellij-elixir/issues/4474).
- [#4472](https://github.com/intellij-elixir/intellij-elixir/pull/4472) [@sh41](https://github.com/sh41)
  - **A decompiled `.beam` whose code has an anonymous function clause such as `fn 1 -> :a end` is shown instead of "BEAM format could not be read".** Fixes [#4470](https://github.com/intellij-elixir/intellij-elixir/issues/4470).
- [#4467](https://github.com/intellij-elixir/intellij-elixir/pull/4467) [@sh41](https://github.com/sh41)
  - **Find Usages from a call to a function with several clauses or a `defdelegate` no longer asks which declaration to search.** Refs [#4052](https://github.com/intellij-elixir/intellij-elixir/issues/4052).
- [#4463](https://github.com/intellij-elixir/intellij-elixir/pull/4463) [@sh41](https://github.com/sh41)
  - **Go to Declaration, Find Usages, Rename and Parameter Info handle more `defdelegate`, `defoverridable`, `quote`-defined and nested-module cases correctly.** Refs [#4052](https://github.com/intellij-elixir/intellij-elixir/issues/4052).
- [#4457](https://github.com/intellij-elixir/intellij-elixir/pull/4457) [@sh41](https://github.com/sh41)
  - **Go to Definition from `Module.unquote(name)(args)` inside a `quote` offers the definitions that take as many arguments as `args`, not those that take one.** Fixes [#4453](https://github.com/intellij-elixir/intellij-elixir/issues/4453).
- [#4455](https://github.com/intellij-elixir/intellij-elixir/pull/4455) [@sh41](https://github.com/sh41)
  - **Renaming a protocol function renames the atom naming it in a dynamic call such as `apply(Size, :size, [data])`, and Find Usages lists that atom. A rename started from an atom naming a function that implements a callback or a protocol function renames the callback or protocol function too.** Fixes [#4444](https://github.com/intellij-elixir/intellij-elixir/issues/4444).
- [#4442](https://github.com/intellij-elixir/intellij-elixir/pull/4442) [@sh41](https://github.com/sh41)
  - **Renaming a protocol function or a callback renames the calls to its implementations too, so the implementing module still compiles, and Find Usages lists those calls. Renaming from a call to an implementing function renames the protocol function or callback and every implementation with it. A `defp`, or a `def` the protocol does not declare, of the same name in another `defimpl` is no longer listed as a use of the implementations, nor they of it, and Find Usages from a callback lists the other clauses of an implementation whose head has a default argument. Go To Super from an implementation of a compiled protocol reaches the compiled function.** Fixes [#4419](https://github.com/intellij-elixir/intellij-elixir/issues/4419).
  - **Find Usages and Rename from a `defdelegate` whose target does not resolve now include its calls and captures, and a `@spec` or keyword key naming a `defdelegate` resolves to it for Go To Declaration, Find Usages and Rename.**
- [#4447](https://github.com/intellij-elixir/intellij-elixir/pull/4447) [@sh41](https://github.com/sh41)
  - **A module attribute written with a space before parentheses around its value, such as `@spec (f() :: t)` or `@doc ("...")`, is read as it is without them.** Refs [#4289](https://github.com/intellij-elixir/intellij-elixir/issues/4289).
- [#4429](https://github.com/intellij-elixir/intellij-elixir/pull/4429) [@sh41](https://github.com/sh41)
  - **A decompiled `.beam` shows the defaults of a function whose default values are all small integers, such as `cursor_up(lines \\ 1)` in `IO.ANSI`.**
- [#4433](https://github.com/intellij-elixir/intellij-elixir/pull/4433) [@sh41](https://github.com/sh41)
  - **A `defoverridable` key links only to the callbacks its definition implements: a public `def` or `defdelegate` for a `@callback`, a public `defmacro` for a `@macrocallback`, and nothing when the definition is private or missing. Find Usages from a callback now lists a `defdelegate` that implements it.** Fixes [#4430](https://github.com/intellij-elixir/intellij-elixir/issues/4430).
- [#4426](https://github.com/intellij-elixir/intellij-elixir/pull/4426) [@sh41](https://github.com/sh41)
  - **Go to Declaration from a GenServer or `Process` message reaches its handler when either atom is quoted or spelt differently, as `:"ping"` and `:ping` are one atom.** Fixes [#4334](https://github.com/intellij-elixir/intellij-elixir/issues/4334).
  - **An atom inside a GenServer message, such as `:ping` in `{:ping, 1}`, no longer goes to a `handle_call(:ping, ...)` clause.**
- [#4427](https://github.com/intellij-elixir/intellij-elixir/pull/4427) [@sh41](https://github.com/sh41)
  - **In a tagged tuple such as `{:error, :lists, reason}`, the middle atom completes and navigates as a module atom again, not as a function of `:error`. A tuple whose first element names a module still reads as module, function and arguments.** Fixes [#4336](https://github.com/intellij-elixir/intellij-elixir/issues/4336).
- [#4417](https://github.com/intellij-elixir/intellij-elixir/pull/4417) [@sh41](https://github.com/sh41)
  - **Protocol navigation, Find Usages and Rename link a protocol function only to the `def` or `defdelegate` that implements it in a `defimpl`, not to a `defp`, `defguard` or `defmacro` of the same name, and a protocol's `defmacro` is linked to no implementation.** Refs [#4405](https://github.com/intellij-elixir/intellij-elixir/issues/4405).
- [#4401](https://github.com/intellij-elixir/intellij-elixir/pull/4401) [@sh41](https://github.com/sh41)
  - **Go To Declaration and Find Usages work on a function that is not a callback in a module with a behaviour.** Fixes [#4398](https://github.com/intellij-elixir/intellij-elixir/issues/4398).
  - **`def` and `defp` are highlighted again.** Fixes [#4398](https://github.com/intellij-elixir/intellij-elixir/issues/4398).
  - **A type named like the function whose `@spec` uses it resolves.** Fixes [#4399](https://github.com/intellij-elixir/intellij-elixir/issues/4399).
  - **A project with copies of itself under a hidden directory such as `.claude/worktrees` is no longer read as an umbrella.** Fixes [#4400](https://github.com/intellij-elixir/intellij-elixir/issues/4400).
- [#4395](https://github.com/intellij-elixir/intellij-elixir/pull/4395) [@sh41](https://github.com/sh41)
  - **Find Usages and Rename find a function, callback, protocol function, type, variable or module attribute used under another spelling of its name, such as `M."fo\x6f"(1)` for `foo` or an operator call like `1 <~> 2`, including inside template files and, with HTML injection on, `~H`, `~E` and `~L` sigils.** Fixes [#4364](https://github.com/intellij-elixir/intellij-elixir/issues/4364).
- [#4393](https://github.com/intellij-elixir/intellij-elixir/pull/4393) [@sh41](https://github.com/sh41)
  - **Parameter Info shows a function with default arguments as it is defined, `(q, x \\ nil)`, once, from source, a `defdelegate` or a `.beam` with docs or debug info, and now shows EEx template functions, embedded templates and `defexception` functions at all.** Fixes [#4333](https://github.com/intellij-elixir/intellij-elixir/issues/4333).
- [#4389](https://github.com/intellij-elixir/intellij-elixir/pull/4389) [@sh41](https://github.com/sh41)
  - **A variable bound by `quote bind_quoted:` is found by a read in the quote's body and offered by completion.**
  - **A call, variable, type variable or module attribute is found by the name Elixir reads it as: a quoted name such as `Kernel."def"` is the function `def`, and from Elixir 1.14 a name written with a decomposed `é` or a micro sign `µ` is the same name as its other spelling.** Fixes [#4344](https://github.com/intellij-elixir/intellij-elixir/issues/4344). Refs [#4170](https://github.com/intellij-elixir/intellij-elixir/issues/4170).
- [#4384](https://github.com/intellij-elixir/intellij-elixir/pull/4384) [@sh41](https://github.com/sh41)
  - **A `defimpl` for `:"Elixir.String"` is the implementation `P.String`, a dependency named by an interpolated atom keeps its `path:`, completion of an `EEx.function_from_*` function keeps an argument whose name is unknown, and an interpolated atom resolves when the interpolation splits a UTF-8 character.** Refs [#4379](https://github.com/intellij-elixir/intellij-elixir/issues/4379).
- [#4382](https://github.com/intellij-elixir/intellij-elixir/pull/4382) [@sh41](https://github.com/sh41)
  - **Names written as quoted atoms, such as `:"acc"` in `Module.register_attribute`, `for: :"lower"` in `defimpl` and `optional: :true` in `mix.exs`, are read as the atoms they are.** Refs [#4379](https://github.com/intellij-elixir/intellij-elixir/issues/4379).
- [#4372](https://github.com/intellij-elixir/intellij-elixir/pull/4372) [@sh41](https://github.com/sh41)
  - **A function named in an `import` `only:` or `except:` list no longer resolves to a private definition, and resolves in a module that exists only as a compiled `.beam`.** Refs [#4343](https://github.com/intellij-elixir/intellij-elixir/issues/4343).
- [#4365](https://github.com/intellij-elixir/intellij-elixir/pull/4365) [@sh41](https://github.com/sh41)
  - **Rename refuses a declaration in the Elixir SDK's sources or a dependency's sources, which the project does not own.** Refs [#4359](https://github.com/intellij-elixir/intellij-elixir/issues/4359).
  - **Renaming a module declared as an atom, such as `defmodule :"Elixir.A.B"`, or with an `Elixir.` head, keeps that spelling at the declaration and at its uses, and refuses a new name that is not a module name.** Refs [#4359](https://github.com/intellij-elixir/intellij-elixir/issues/4359).
- [#4366](https://github.com/intellij-elixir/intellij-elixir/pull/4366) [@sh41](https://github.com/sh41)
  - **Module attributes written with a space after `@`, such as `@ doc`, are recognised.** Refs [#4362](https://github.com/intellij-elixir/intellij-elixir/issues/4362).
- [#4360](https://github.com/intellij-elixir/intellij-elixir/pull/4360) [@sh41](https://github.com/sh41)
  - **Documentation links, protocol gutter icons and module completion prefer a module's source over a compiled `.beam` of it, as code does, and a callback or type link (`c:Mod.cb/1`) to an existing module renders as a link.** Refs [#4349](https://github.com/intellij-elixir/intellij-elixir/issues/4349).
- [#4360](https://github.com/intellij-elixir/intellij-elixir/pull/4360) [@sh41](https://github.com/sh41)
  - **A module written as an atom (`:"Elixir.Mod"`) resolves to the same definitions as its alias, preferring source over a compiled `.beam` of it.** Refs [#4349](https://github.com/intellij-elixir/intellij-elixir/issues/4349).
- [#4355](https://github.com/intellij-elixir/intellij-elixir/pull/4355) [@sh41](https://github.com/sh41)
  - **Go To Related from a function, `defdelegate`, `EEx.function_from_file`, `embed_template`, `embed_text`, `defexception`, `defimpl` or `defmodule` lands on its decompiled definition in a dependency's or the SDK's `.beam`.** Refs [#4052](https://github.com/intellij-elixir/intellij-elixir/issues/4052).
- [#4354](https://github.com/intellij-elixir/intellij-elixir/pull/4354) [@mvanhorn](https://github.com/mvanhorn)
  - **Go to Declaration on a call inside a list, map, or tuple in a module-level `if` or `unless` no longer opens a function defined later in the module.** Fixes [#4280](https://github.com/intellij-elixir/intellij-elixir/issues/4280).
- [#4348](https://github.com/intellij-elixir/intellij-elixir/pull/4348) [@sh41](https://github.com/sh41)
  - **Quoted keyword keys, such as `"do":` and `"path":`, are read as their atoms.** Refs [#4344](https://github.com/intellij-elixir/intellij-elixir/issues/4344).
- [#4341](https://github.com/intellij-elixir/intellij-elixir/pull/4341) [@sh41](https://github.com/sh41)
  - **Completing a function with defaults that an `import` brings in only at a lower arity inserts that arity's parameters, not every parameter.**
    Fixes [#4330](https://github.com/intellij-elixir/intellij-elixir/issues/4330).
- [#4340](https://github.com/intellij-elixir/intellij-elixir/pull/4340) [@sh41](https://github.com/sh41)
  - **A function or module written as a quoted atom in `apply/3` or an MFA tuple (`apply(M, :"f", args)`, `{:"Elixir.M", :f, 2}`) resolves, completes and shows Quick Documentation like its bare form.**
    Fixes [#4329](https://github.com/intellij-elixir/intellij-elixir/issues/4329).
- [#4338](https://github.com/intellij-elixir/intellij-elixir/pull/4338) [@sh41](https://github.com/sh41)
  - **A decompiled `.beam` definition whose parameter names weren't kept is written and completed with Elixir's `arg1`, `arg2` and so on, or with the names of the documented definition whose defaults cover its arity.** Fixes [#4328](https://github.com/intellij-elixir/intellij-elixir/issues/4328).
- [#4324](https://github.com/intellij-elixir/intellij-elixir/pull/4324) [@sh41](https://github.com/sh41)
  - **Decompiled `.beam` code, debugger values and completion now write atoms and function names as Elixir does.**
    Fixes [#4300](https://github.com/intellij-elixir/intellij-elixir/issues/4300).
- [#4311](https://github.com/intellij-elixir/intellij-elixir/pull/4311) [@sh41](https://github.com/sh41)
  - **Broken code, such as an unfinished interpolation (`:"#{`, `import M, only: "#{`) or an atom longer than Elixir allows, no longer raises an error while you type, and checking where a breakpoint can go, an element's description and an alias's usages no longer log a read-lock error.** Fixes [#4296](https://github.com/intellij-elixir/intellij-elixir/issues/4296).
- [#4321](https://github.com/intellij-elixir/intellij-elixir/pull/4321) [@sh41](https://github.com/sh41)
  - **A module written as a quoted atom or with an `Elixir.` prefix (`:"Elixir.Foo".f()`, `alias Elixir.Foo.Bar`,
    `defmodule :"Elixir.Foo"`, a `` `Elixir.Foo` `` documentation link, `Elixir.EEx.function_from_file`, a quoted
    `Router.Helpers` alias) is recognised as that module, as is a HEEx component defined with a quoted name; Find
    Usages and Rename from a module nested in another reach its uses; a module nested in one named by an atom gets
    the name Elixir gives it; and the debugger no longer sets breakpoints in a module that doesn't exist.** Fixes
    [#4307](https://github.com/intellij-elixir/intellij-elixir/issues/4307).
- [#4314](https://github.com/intellij-elixir/intellij-elixir/pull/4314) [@sh41](https://github.com/sh41)
  - **An `import` whose `only:` or `except:` list holds anything but `name: arity` pairs now brings in nothing, as
    Elixir rejects it, `only: [{:f, 1}]` brings in `f/1`, and `except: [{:f, 1}]` leaves it out.** Fixes [#4301](https://github.com/intellij-elixir/intellij-elixir/issues/4301).
- [#4313](https://github.com/intellij-elixir/intellij-elixir/pull/4313) [@sh41](https://github.com/sh41)
  - **Kernel's private functions are no longer offered in completion or resolved from an unqualified call.**
  - **`import M, except: [f: 1]` now leaves out only `f/1`, so a call to `f/2` of a function with a default
    argument resolves; a call at an arity an `import` doesn't bring in no longer resolves through it.** Fixes
    [#4217](https://github.com/intellij-elixir/intellij-elixir/issues/4217).
  - **`module_info` and `__info__` are no longer resolved or offered as if imported from a compiled module or
    `Kernel`.**
  - **Go to Declaration and Quick Documentation on a call that omits a `defdelegate`'s default argument now reach
    the target function.**
  - **A second `import` of a module in the same block now replaces the first for the code after it. With `except:`,
    it takes what it lists away from what the first brought in, or, of the functions or macros the first brought in
    none of, from all of them.** Fixes [#4173](https://github.com/intellij-elixir/intellij-elixir/issues/4173).
- [#4306](https://github.com/intellij-elixir/intellij-elixir/pull/4306) [@sh41](https://github.com/sh41)
  - **Functions and modules are named by the atom Elixir gives them, so a name written as a quoted atom
    (`def unquote(:"a-b")()`, `defmodule :"my-mod"`, `defmodule :"Elixir.Foo"`), with a combining mark or a micro
    sign, or as `Foo . Bar` is found under that atom, and distinct modules no longer share an index key.**
    Fixes [#4299](https://github.com/intellij-elixir/intellij-elixir/issues/4299).
- [#4315](https://github.com/intellij-elixir/intellij-elixir/pull/4315) [@sh41](https://github.com/sh41)
  - **On 2026.3, once a `.beam` changes on disk, a function from it that was already found no longer leads back
    to its old decompiled code.** Fixes [#4312](https://github.com/intellij-elixir/intellij-elixir/issues/4312).
- [#4290](https://github.com/intellij-elixir/intellij-elixir/pull/4290) [@sh41](https://github.com/sh41)
  - **A guard written inside parentheses no longer breaks Go to Declaration: `def(h(x) when is_list(x), do: x)` is
    found and named `h/1`, not `when/2`, and `y` in `fn(x when x > y) -> y end` resolves to where it was bound.**
    Fixes [#4287](https://github.com/intellij-elixir/intellij-elixir/issues/4287).
- [#4285](https://github.com/intellij-elixir/intellij-elixir/pull/4285) [@sh41](https://github.com/sh41)
  - **Definitions written in the `else:`, `after:`, `rescue:` or `catch:` keyword of a module-level `if`, `unless`,
    `try`, `with` or `receive` are now found and shown in the structure view, as they are in the `do`-block form, and so
    are definitions a `use` injects from such an `if` in its `quote`. As in Elixir, a call in such an `if`'s `do:` or
    `else:` no longer reaches a `def` written after the `if`.** Refs
    [#4279](https://github.com/intellij-elixir/intellij-elixir/issues/4279).
- [#4277](https://github.com/intellij-elixir/intellij-elixir/pull/4277) [@sh41](https://github.com/sh41)
  - **Go to Declaration on a protocol's name, or on `@protocol` in a `defimpl`, reaches its `defprotocol`, and
    Rename and Find Usages work on a protocol.** Refs [#4260](https://github.com/intellij-elixir/intellij-elixir/issues/4260).
- [#4276](https://github.com/intellij-elixir/intellij-elixir/pull/4276) [@sh41](https://github.com/sh41)
  - **Go to Declaration on `@for` in a `defimpl` goes to the module it is for, completion offers `@for` and
    `@protocol` there, and the "Elixir module attributes" folding shows attribute values again.** Refs
    [#4259](https://github.com/intellij-elixir/intellij-elixir/issues/4259).
- [#4273](https://github.com/intellij-elixir/intellij-elixir/pull/4273) [@sh41](https://github.com/sh41)
  - **A module named with an atom, such as `defmodule :"a.b"` or one nested inside another module, is now found from
    that atom however it is quoted, including by completion, `@behaviour` and documentation links.** Refs
    [#4227](https://github.com/intellij-elixir/intellij-elixir/issues/4227).
- [#4269](https://github.com/intellij-elixir/intellij-elixir/pull/4269) [@sh41](https://github.com/sh41)
  - **A module attribute set inside a module-level `if`, `case` or DSL block is found by Go to Definition,
    completion, rename and Find Usages, and an `import` inside an `if` no longer reaches code after the block.**
    Refs [#4265](https://github.com/intellij-elixir/intellij-elixir/issues/4265).
- [#4264](https://github.com/intellij-elixir/intellij-elixir/pull/4264) [@sh41](https://github.com/sh41)
  - **Go to Class, the Structure view and Go to Implementation name a `defimpl` without `for:`, or with
    `for: __MODULE__`, after the module it is written in, and Go to Implementation shows a nested module's full
    name.** Refs [#4257](https://github.com/intellij-elixir/intellij-elixir/issues/4257).
- [#4263](https://github.com/intellij-elixir/intellij-elixir/pull/4263) [@sh41](https://github.com/sh41)
  - **`__MODULE__` in the arguments of `defmodule`, `defprotocol`, `defimpl`, `Module.create` or `quote`, such as
    `defimpl __MODULE__.P, for: X`, now resolves to the enclosing module, as Elixir evaluates it.** Refs [#4258](https://github.com/intellij-elixir/intellij-elixir/issues/4258).
- [#4262](https://github.com/intellij-elixir/intellij-elixir/pull/4262) [@sh41](https://github.com/sh41)
  - **On Elixir 1.13 to 1.17, the "not a list of characters" error on a quoted call name is now reported exactly when the module's Erlang/OTP release raises it.** Refs [#4255](https://github.com/intellij-elixir/intellij-elixir/issues/4255).
- [#4254](https://github.com/intellij-elixir/intellij-elixir/pull/4254) [@sh41](https://github.com/sh41)
  - **A definition, `@spec`, `@type`, `@callback` or `@behaviour` inside `if`, `case`, `try`, ExUnit's `describe` or a
    library's DSL block now belongs to the module the block is in, for navigation, completion, docs, protocols,
    behaviours, `import`, `use`, EEx and HEEx templates, and `mix.exs`.**
  - **Quick Documentation for a module with several `@moduledoc`s shows the last one it can render instead of joining
    them, so a later `@moduledoc false` or `nil` now hides the doc.**
- [#4242](https://github.com/intellij-elixir/intellij-elixir/pull/4242) [@sh41](https://github.com/sh41)
  - **A module written as `Kernel.defmodule Foo do ... end` is recognised as a module in a file that is not open.**
  - **Indexing a file with `defimpl __MODULE__.P, for: X` no longer reports an internal error.**
  - **Indexing a file with `defimpl(P, for: [X, Y]) do ... end`, or with `defimpl(P) do ... end` outside a module, no longer reports an internal error.**
  - **A `defimpl` without `for:` is named after the module around it, as `P.Outer`.**
  - **A `defimpl` inside a module is found under the name Elixir gives it, `P.X` rather than `Outer.P.X`.**
  - **`defmodule __MODULE__.Named` inside `Outer` is found as `Outer.Named`.**
- [#4230](https://github.com/intellij-elixir/intellij-elixir/pull/4230) [@sh41](https://github.com/sh41)
  - **An atom with interpolation, such as `:"a(#{x}"` or `:"#{x}_target"`, no longer reports an internal error while resolving or resolves to modules it cannot name, such as `:x_target_extra`.**
- [#4220](https://github.com/intellij-elixir/intellij-elixir/pull/4220) [@sh41](https://github.com/sh41)
  - **An atom with interpolation, such as `:"#{name}_suffix"`, no longer reports an internal error while resolving.**
- [#4231](https://github.com/intellij-elixir/intellij-elixir/pull/4231) [@sh41](https://github.com/sh41)
  - **`import M, only: :functions`, `:macros` and `:sigils` now bring in `M`'s functions, macros and sigils instead of nothing, a repeated `only:` or `except:` counts only its first, names starting with `_` are left out unless `only:` names them, private functions and macros are left out, options in brackets (`import M, [only: ...]`) are read, and an `only:` list with `except:`, an unknown option, or a `"..."` string with no interpolation, a number or an atom that `only:` or `except:` does not take brings in nothing, as Elixir does. A call no longer reaches a `defdelegate`'s target through a delegation of another arity. Renaming a function, module, type or other name declared in compiled code is refused instead of failing.** Refs [#4217](https://github.com/intellij-elixir/intellij-elixir/issues/4217).
- [#4178](https://github.com/intellij-elixir/intellij-elixir/pull/4178) [@sh41](https://github.com/sh41)
  - **New Mix, IEx Mix, ExUnit, ESpec and Distillery run configurations start without the Build step, which fails because a Mix module has no output path, while Elixir and IEx configurations keep it.**
- [#4180](https://github.com/intellij-elixir/intellij-elixir/pull/4180) [@sh41](https://github.com/sh41)
  - **The Distillery run configuration's file choosers no longer accept folders, and its labels are in sentence case, with "sys.config File" renamed "Config file (sys.config)".**
- [#4182](https://github.com/intellij-elixir/intellij-elixir/pull/4182) [@sh41](https://github.com/sh41)
  - **Removing an SDK while the IDE watches SDK version files no longer reports an internal error or stops that watch.**
- [#4177](https://github.com/intellij-elixir/intellij-elixir/pull/4177) [@sh41](https://github.com/sh41)
  - **Decompiled OTP 29 modules show the built-in `record()` type and remote native record types instead of `missing_name()`.**
- [#4183](https://github.com/intellij-elixir/intellij-elixir/pull/4183) [@sh41](https://github.com/sh41)
  - **Removing a module, closing a project or changing SDKs while their versions are being read no longer reports an internal error.**
- [#4184](https://github.com/intellij-elixir/intellij-elixir/pull/4184) [@sh41](https://github.com/sh41)
  - **Dependency sync no longer deletes a project's `(consolidated)` library, or a dependency re-fetched as it syncs, and no longer rewrites the project when nothing changed; two Mix projects whose directories share a name each get their own `(consolidated)` library.**
  - **A Mix project that is not an umbrella now gets its consolidated protocols as a `(consolidated)` library; only umbrellas did before.**
  - **An SDK, working directory or path in a WSL distribution that is no longer installed no longer stalls the IDE each time it is read; running from one reports the missing distribution.**
- [#4185](https://github.com/intellij-elixir/intellij-elixir/pull/4185) [@sh41](https://github.com/sh41)
  - **An SDK with no home, or a relative one, is no longer read as though the IDE's own directory were its installation.**
  - **An Erlang SDK read while its installation was still writing `OTP_VERSION` is read again once the file is complete, instead of showing no version until the IDE restarts.**
  - **An SDK installed or upgraded while the IDE is open now shows its version, instead of none or a stale one until the IDE restarts.**
- [#4187](https://github.com/intellij-elixir/intellij-elixir/pull/4187) [@sh41](https://github.com/sh41)
  - **Closing a project or the IDE while `mix deps` checks its dependencies no longer reports an internal error, and a `mix deps` that never finishes no longer holds up later checks.**
  - **Stopping a run configuration on Windows no longer tries a `kill` that cannot signal it, and elsewhere signals the BEAM found when it is stopped, not when it started.**
- [#4167](https://github.com/intellij-elixir/intellij-elixir/pull/4167) [@sh41](https://github.com/sh41)
  - **Go to Declaration on a compiled function with more than one clause for the same arity now lands on the first clause, not the last.** Refs [#4164](https://github.com/intellij-elixir/intellij-elixir/issues/4164).
- [#4146](https://github.com/intellij-elixir/intellij-elixir/pull/4146) [@sh41](https://github.com/sh41)
  - **Building a project no longer fails with `UnsupportedClassVersionError` from the plugin's JPS classes when the project SDK is older than the IDE's JDK.** Fixes [#3996](https://github.com/intellij-elixir/intellij-elixir/issues/3996).
- [#4160](https://github.com/intellij-elixir/intellij-elixir/pull/4160) [@sh41](https://github.com/sh41)
  - **Editing a module with a large `@doc` or `@moduledoc` block no longer freezes the IDE.** Fixes [#2813](https://github.com/intellij-elixir/intellij-elixir/issues/2813).
- [#4141](https://github.com/intellij-elixir/intellij-elixir/pull/4141) [@sh41](https://github.com/sh41)
  - **A `@doc` whose value is an expression starting with a string, such as `@doc "text" <> "more"`, no longer reports an error on every highlighting pass.** Fixes [#4131](https://github.com/intellij-elixir/intellij-elixir/issues/4131).
- [#4140](https://github.com/intellij-elixir/intellij-elixir/pull/4140) [@sh41](https://github.com/sh41)
  - **Errors follow the module's exact Elixir release, release candidates included, and the Erlang/OTP it runs on, so `maybe` is quoted from OTP 27.** Refs [#4080](https://github.com/intellij-elixir/intellij-elixir/issues/4080).
- [#4135](https://github.com/intellij-elixir/intellij-elixir/pull/4135) [@sh41](https://github.com/sh41)
  - **Quick Documentation for a `@macrocallback` now shows its `@doc`.** Fixes [#3997](https://github.com/intellij-elixir/intellij-elixir/issues/3997).
- [#4132](https://github.com/intellij-elixir/intellij-elixir/pull/4132) [@sh41](https://github.com/sh41)
  - **Opening the Elixir SDK or Credo settings no longer reports a slow operation on the EDT.** Fixes [#4130](https://github.com/intellij-elixir/intellij-elixir/issues/4130).
- [#4133](https://github.com/intellij-elixir/intellij-elixir/pull/4133) [@sh41](https://github.com/sh41)
  - **Selecting an SDK in the Elixir SDKs settings no longer reports a threading error.** Fixes [#4129](https://github.com/intellij-elixir/intellij-elixir/issues/4129).
- [#4124](https://github.com/intellij-elixir/intellij-elixir/pull/4124) [@sh41](https://github.com/sh41)
  - **Parameter hints and completion show the parameters of functions defined in a `.beam`.** Fixes [#4048](https://github.com/intellij-elixir/intellij-elixir/issues/4048).
- [#4121](https://github.com/intellij-elixir/intellij-elixir/pull/4121) [@sh41](https://github.com/sh41)
  - **Deeply nested code, complete or half-typed, no longer takes minutes to parse.** Fixes [#4114](https://github.com/intellij-elixir/intellij-elixir/issues/4114).

- [#4112](https://github.com/intellij-elixir/intellij-elixir/pull/4112) [@sh41](https://github.com/sh41)
  - **Switching a mise config between builds of one Elixir version for different OTP releases, such as
    `1.20.5-otp-27` to `1.20.5-otp-28`, now offers to configure the matching SDK.** Fixes
    [#4109](https://github.com/intellij-elixir/intellij-elixir/issues/4109).
  - An Elixir SDK with no Erlang SDK chosen for it is now paired with one built for the OTP release it was compiled
    against, rather than the first one registered, so a machine with several Erlang SDKs may pair differently than
    before. An Elixir build that records no OTP release still takes the first one in the same environment.
  - A mise config pinning a version that is not installed now reports it and names the `mise install` to run, and the
    SDK is offered as soon as that install finishes.

- [#4110](https://github.com/intellij-elixir/intellij-elixir/pull/4110) [@sh41](https://github.com/sh41)
  - **A `.beam` rebuilt on disk is now decompiled afresh instead of showing the code decompiled from its old contents.** Fixes [#4045](https://github.com/intellij-elixir/intellij-elixir/issues/4045).

- [#4107](https://github.com/intellij-elixir/intellij-elixir/pull/4107) [@sh41](https://github.com/sh41)
  - **A line that does not parse in a `do` block is now an error on that line instead of taking the rest of the module
    with it, and an interpolation missing its `}` is marked at its `#{`.** Refs [#4080](https://github.com/intellij-elixir/intellij-elixir/issues/4080).

- [#4102](https://github.com/intellij-elixir/intellij-elixir/pull/4102) [@sh41](https://github.com/sh41)
  - **An invalid escape or an unterminated heredoc no longer breaks the rest of the file: documentation keeps its
    highlighting, the module keeps its structure, and the error gives Elixir's message.** Refs [#4080](https://github.com/intellij-elixir/intellij-elixir/issues/4080).

- [#4104](https://github.com/intellij-elixir/intellij-elixir/pull/4104) [@sh41](https://github.com/sh41)
  - **Running the Dialyzer inspection on a project with `.class` files no longer raises an IDE internal error.** Fixes
    [#3077](https://github.com/intellij-elixir/intellij-elixir/issues/3077).

- [#4103](https://github.com/intellij-elixir/intellij-elixir/pull/4103) [@sh41](https://github.com/sh41)
  - **Rendered documentation now also shows `@doc`, `@moduledoc` and `@typedoc` nested inside expressions, such as an
    `if` or an `Enum.each` over a `fn` in a module body, a `quote` in a `__using__` macro, or a module defined inside a
    function.**
    Fixes [#4058](https://github.com/intellij-elixir/intellij-elixir/issues/4058),
    [#3135](https://github.com/intellij-elixir/intellij-elixir/issues/3135) and
    [#3675](https://github.com/intellij-elixir/intellij-elixir/issues/3675).

- [#4090](https://github.com/intellij-elixir/intellij-elixir/pull/4090) [@sh41](https://github.com/sh41)
  - **Line continuations next to an operator, and words directly after a number, now parse as Elixir reads them.**
    Refs [#4080](https://github.com/intellij-elixir/intellij-elixir/issues/4080).

- [#4084](https://github.com/intellij-elixir/intellij-elixir/pull/4084) [@sh41](https://github.com/sh41)
  - **Opening a file, or gathering Mix dependencies, with a heredoc whose closing `"""` follows its content on the
    same line no longer leaves a background thread looping forever.** Refs [#4080](https://github.com/intellij-elixir/intellij-elixir/issues/4080).

- [#4065](https://github.com/intellij-elixir/intellij-elixir/pull/4065) [@sh41](https://github.com/sh41)
  - **A module's Structure View tree and its caret sync now come from one list, so an ExUnit `test`
    written outside a `describe` gets its own node and an `EEx.function_from_*` node follows the
    caret.** Fixes [#4056](https://github.com/intellij-elixir/intellij-elixir/issues/4056).
  - **A struct or exception in the Structure View is named after its module instead of part of the
    file path.** Fixes [#4069](https://github.com/intellij-elixir/intellij-elixir/issues/4069).

- [#4063](https://github.com/intellij-elixir/intellij-elixir/pull/4063) [@sh41](https://github.com/sh41)
  - **An `alias` naming a module that does not exist no longer crashes the IDE with a
    `StackOverflowError`.** Fixes [#3978](https://github.com/intellij-elixir/intellij-elixir/issues/3978).

- [#4042](https://github.com/intellij-elixir/intellij-elixir/pull/4042) [@sh41](https://github.com/sh41)
  - **Completing after `Mod.` now offers the module's functions where another qualified call follows the
    caret, in a struct's field value, and for declarations written below a bare `Mod.` in the same module,
    and no longer offers them in the first argument of an `alias`, `import`, `require`, `use`,
    `defmodule`, `defimpl` or `defprotocol`.** Fixes
    [#4041](https://github.com/intellij-elixir/intellij-elixir/issues/4041).

- [#4062](https://github.com/intellij-elixir/intellij-elixir/pull/4062) [@sh41](https://github.com/sh41)
  - **A version manager's SDK is offered once instead of once per version alias.** mise publishes
    `26`, `26.2` and `26.2.5` alongside `26.2.5.21`, which listed the same install four times.
  - **A file that is not a BEAM no longer raises an IDE error report.** Any `*.beam` reaches the
    decompiler on its name alone, so a placeholder or a half-written file blamed the plugin.
  - **A corrupt BEAM file no longer crashes indexing.**

- [#4039](https://github.com/intellij-elixir/intellij-elixir/pull/4039) [@sh41](https://github.com/sh41)
  - **Go To Declaration, autocomplete and Quick Documentation now work for functions declared with
    `defdelegate`, including delegations into compiled modules such as `Map.values/1`.** Fixes
    [#1613](https://github.com/intellij-elixir/intellij-elixir/issues/1613).

- [#4031](https://github.com/intellij-elixir/intellij-elixir/pull/4031) [@sh41](https://github.com/sh41)
  - **A definition inside a quote bound by destructuring now resolves at the `unquote` or `use` that
    splices it.** Fixes [#4025](https://github.com/intellij-elixir/intellij-elixir/issues/4025).

- [#4020](https://github.com/intellij-elixir/intellij-elixir/pull/4020) [@sh41](https://github.com/sh41)
  - **Variable resolution, Find Usages and rename no longer report errors or miss bindings for code
    shapes they did not model.** Fixes [#4019](https://github.com/intellij-elixir/intellij-elixir/issues/4019).
  - **A variable read on the right of `=` resolves to its earlier binding instead of to itself.**
    Fixes [#354](https://github.com/intellij-elixir/intellij-elixir/issues/354).
  - **Rename and Find Usages of a rebound variable follow the chain the resolver sees: not into a
    preceding branch, and across top-level statements.**
  - **A read in a `when` guard, a pinned name in a pattern, and the subject of `case` or `if` are
    reads, so rename carries them with the variable they read instead of leaving them behind.**
  - **What `for` and `with` bind stays inside them, and a match inside a function's arguments,
    `f(x = 1)`, binds `x` after the call.**
  - **A variable bound inside string interpolation, such as `x` in `"#{x = 1}"`, can be found, renamed
    and navigated to from the code after the string.** Fixes [#4023](https://github.com/intellij-elixir/intellij-elixir/issues/4023).
  - **Find Usages and rename of a variable bound in an EEx tag reach its uses in the tags after it.**
    Fixes [#3970](https://github.com/intellij-elixir/intellij-elixir/issues/3970).

- [#4016](https://github.com/intellij-elixir/intellij-elixir/pull/4016) [@sh41](https://github.com/sh41)
  - **Go To Symbol now finds types defined in a decompiled `.beam` instead of crashing.** Fixes [#4000](https://github.com/intellij-elixir/intellij-elixir/issues/4000).

- [#4015](https://github.com/intellij-elixir/intellij-elixir/pull/4015) [@sh41](https://github.com/sh41)
  - **Resolving, highlighting, documentation and Go to Symbol no longer report an error for code
    shapes they do not model**, such as an unlisted `@doc` metadata key, a pinned Ecto query option,
    a `def` outside a module or a capture in a `@type`. Refs [#3985](https://github.com/intellij-elixir/intellij-elixir/issues/3985).
  - **A dep named by a quoted atom, `{:"my-dep", "~> 1.0"}`, is no longer dropped.**
  - **Renaming an operator now says it cannot be renamed** instead of silently doing nothing.

- [#4014](https://github.com/intellij-elixir/intellij-elixir/pull/4014) [@sh41](https://github.com/sh41)
  - **Resolving a variable or type no longer reports an error for code shapes the resolver does not
    declare from**, such as a `do` block met on the walk or a `@type` head with a literal argument.
    Refs [#3985](https://github.com/intellij-elixir/intellij-elixir/issues/3985).

- [#4007](https://github.com/intellij-elixir/intellij-elixir/pull/4007) [@sh41](https://github.com/sh41)
  - **Typing a heredoc's opening `"""` now closes it at the same indentation.** Fixes [#806](https://github.com/intellij-elixir/intellij-elixir/issues/806).

- [#4005](https://github.com/intellij-elixir/intellij-elixir/pull/4005) [@sh41](https://github.com/sh41)
  - **The IDE no longer freezes while a terminal produces output.** Fixes [#4004](https://github.com/intellij-elixir/intellij-elixir/issues/4004).
  - **A Windows path printed with its drive letter now links from the drive letter.**

- [#4001](https://github.com/intellij-elixir/intellij-elixir/pull/4001) [@sh41](https://github.com/sh41)
  - **A Mix project opened in a small IDE is configured as an Elixir project again.** Fixes [#3999](https://github.com/intellij-elixir/intellij-elixir/issues/3999).
  - **A Mix app below the opened directory is attached to the project again**, in RubyMine, GoLand and other small IDEs that support attaching.

- [#3998](https://github.com/intellij-elixir/intellij-elixir/pull/3998) [@sh41](https://github.com/sh41)
  - **Completion offers the Elixir and Erlang standard libraries again in WebStorm, RubyMine,
    PyCharm, GoLand and CLion.** `String`, `Application`, `:math` and everything else that ships
    with the SDK were missing from the popup even when the SDK was set up correctly. Existing
    projects are repaired when they next open.
    Fixes [#3486](https://github.com/intellij-elixir/intellij-elixir/issues/3486).

- [#3993](https://github.com/intellij-elixir/intellij-elixir/pull/3993) [@sh41](https://github.com/sh41)
  - **Function names are offered after a `.` even when another statement follows it.** Fixes [#3219](https://github.com/intellij-elixir/intellij-elixir/issues/3219).

- [#3991](https://github.com/intellij-elixir/intellij-elixir/pull/3991) [@sh41](https://github.com/sh41)
  - **The `+++` and `---` operators are now parsed.** Fixes [#2755](https://github.com/intellij-elixir/intellij-elixir/issues/2755).

- [#3983](https://github.com/intellij-elixir/intellij-elixir/pull/3983) [@sh41](https://github.com/sh41)
  - **Dependency libraries are scoped relative to the project**, so `.idea/libraries` and `.iml` can
    be shared again. Refs [#3926](https://github.com/intellij-elixir/intellij-elixir/issues/3926).
  - **Dependency scanning waits for the IDE's Project Model to be fully loaded to avoid lost
    writes**, however it was triggered.
  - **External Libraries shows a dependency's name and location again.**
  - **A dependency's optional and non-`:prod` dependencies no longer become empty libraries.**
  - **A `sparse:` and/or `subdir:` git dependency is now located correctly.** Refs [#3928](https://github.com/intellij-elixir/intellij-elixir/issues/3928).
  - **A dependency's own dependencies are located correctly.** Refs [#3928](https://github.com/intellij-elixir/intellij-elixir/issues/3928).
  - **Bracketed dependency options such as `[path: "../dep"]` are read.**
  - **An umbrella app's dependencies resolve when each app is its own module.** Refs
    [#3986](https://github.com/intellij-elixir/intellij-elixir/issues/3986).
  - **A dependency an umbrella app reaches through an `in_umbrella:` sibling now resolves.** Refs
    [#3990](https://github.com/intellij-elixir/intellij-elixir/issues/3990).

- [#3982](https://github.com/intellij-elixir/intellij-elixir/pull/3982) [@sh41](https://github.com/sh41)
  - **A parameter of an `fn` that has no `->` yet no longer reports "Use scope for parameter not found
    before reaching file scope".** Fixes [#2491](https://github.com/intellij-elixir/intellij-elixir/issues/2491).

- [#3979](https://github.com/intellij-elixir/intellij-elixir/pull/3979) [@sh41](https://github.com/sh41)
  - **A variable whose scope search reaches the top of the file no longer reports "Don't know how to
    find variable use scope".** Fixes [#3358](https://github.com/intellij-elixir/intellij-elixir/issues/3358).

- [#3977](https://github.com/intellij-elixir/intellij-elixir/pull/3977) [@sh41](https://github.com/sh41)
  - **Resolving `__MODULE__` inside a module that `use`s another no longer reports a non-idempotent
    computation.** Completion and Go to Declaration were the usual triggers. Fixes
    [#2205](https://github.com/intellij-elixir/intellij-elixir/issues/2205), [#3320](https://github.com/intellij-elixir/intellij-elixir/issues/3320), [#3467](https://github.com/intellij-elixir/intellij-elixir/issues/3467),
    [#3477](https://github.com/intellij-elixir/intellij-elixir/issues/3477), [#3495](https://github.com/intellij-elixir/intellij-elixir/issues/3495), [#3517](https://github.com/intellij-elixir/intellij-elixir/issues/3517),
    [#3592](https://github.com/intellij-elixir/intellij-elixir/issues/3592) and [#3593](https://github.com/intellij-elixir/intellij-elixir/issues/3593).

- [#3976](https://github.com/intellij-elixir/intellij-elixir/pull/3976) [@sh41](https://github.com/sh41)
  - **An `fn` whose body has no `->` no longer reports "Don't know how to check if variable".** Fixes
    [#2376](https://github.com/intellij-elixir/intellij-elixir/issues/2376).

- [#3975](https://github.com/intellij-elixir/intellij-elixir/pull/3975) [@sh41](https://github.com/sh41)
  - **A hexadecimal or octal number in a type no longer reports "Cannot highlight types".** Fixes
    [#1796](https://github.com/intellij-elixir/intellij-elixir/issues/1796) and [#3142](https://github.com/intellij-elixir/intellij-elixir/issues/3142).

- [#3974](https://github.com/intellij-elixir/intellij-elixir/pull/3974) [@sh41](https://github.com/sh41)
  - **A qualified call in a `@type` parameter list no longer raises an error report**, such as
    `@type date(spec.date_type)`. Fixes [#1835](https://github.com/intellij-elixir/intellij-elixir/issues/1835).

- [#3973](https://github.com/intellij-elixir/intellij-elixir/pull/3973) [@sh41](https://github.com/sh41)
  - **HTML inside a `~L` or `~E` sigil is now highlighted.** Still behind the experimental
    sigil-injection setting. Fixes [#1827](https://github.com/intellij-elixir/intellij-elixir/issues/1827).

- [#3972](https://github.com/intellij-elixir/intellij-elixir/pull/3972) [@sh41](https://github.com/sh41)
  - **Quick Documentation now works on a captured function**, such as `&Callee.multiply/2`.
  - **Go To Definition on a capture of a decompiled function now navigates**, such as `&:queue.new/0`.
    Refs [#1810](https://github.com/intellij-elixir/intellij-elixir/issues/1810).

- [#3971](https://github.com/intellij-elixir/intellij-elixir/pull/3971) [@sh41](https://github.com/sh41)
  - **A module attribute declared in a `__using__` macro's `quote` block resolves again.** Broken since
    24.0.0 for Go To Declaration, Find Usages and completion. Refs [#1783](https://github.com/intellij-elixir/intellij-elixir/issues/1783),
    [#1292](https://github.com/intellij-elixir/intellij-elixir/issues/1292).

- [#3968](https://github.com/intellij-elixir/intellij-elixir/pull/3968) [@sh41](https://github.com/sh41)
  - **"Align operands of pipe operator (|)" no longer staircases a multi-operand union.** `a | b | c`
    now aligns the way `mix format` produces. Fixes [#1787](https://github.com/intellij-elixir/intellij-elixir/issues/1787).

- [#3965](https://github.com/intellij-elixir/intellij-elixir/pull/3965) [@sh41](https://github.com/sh41)
  - **Renaming a variable no longer rewrites an inner binding that shadows it** - an `fn` parameter,
    `case` clause pattern or `for` generator reusing an outer name. Fixes [#1479](https://github.com/intellij-elixir/intellij-elixir/issues/1479).
  - **Renaming from a rebinding inside an `fn` or `case` body now covers the whole variable.**

- [#3964](https://github.com/intellij-elixir/intellij-elixir/pull/3964) [@sh41](https://github.com/sh41)
  - **"Remove space between function name and parentheses" now removes the space instead of
    throwing.** Fixes [#3107](https://github.com/intellij-elixir/intellij-elixir/issues/3107).

- [#3963](https://github.com/intellij-elixir/intellij-elixir/pull/3963) [@sh41](https://github.com/sh41)
  - **A `@spec` whose head has no function name no longer crashes the structure view**, such as
    `@spec foo.() :: term` and `@spec bar not in baz :: term`. Fixes [#1564](https://github.com/intellij-elixir/intellij-elixir/issues/1564).

- [#3962](https://github.com/intellij-elixir/intellij-elixir/pull/3962) [@sh41](https://github.com/sh41)
  - **Ctrl+Click and highlighting no longer throw on a function the decompiler could not recreate.**
    Refs [#3309](https://github.com/intellij-elixir/intellij-elixir/issues/3309).

- [#3957](https://github.com/intellij-elixir/intellij-elixir/pull/3957) [@sh41](https://github.com/sh41)
  - **A dep with `allow_pre:` no longer reports an unknown Mix dep option.** Fixes [#2487](https://github.com/intellij-elixir/intellij-elixir/issues/2487).

- [#3953](https://github.com/intellij-elixir/intellij-elixir/pull/3953) [@sh41](https://github.com/sh41)
  - **"Cannot find enclosing Modular" no longer fires for a `def` inside a map-held `quote`, or for a
    `@callback` behind an infix operator.** Refs [#1695](https://github.com/intellij-elixir/intellij-elixir/issues/1695) and [#1438](https://github.com/intellij-elixir/intellij-elixir/issues/1438).

- [#3951](https://github.com/intellij-elixir/intellij-elixir/pull/3951) [@sh41](https://github.com/sh41)
  - **`defstruct do ... end` and `defexception do ... end` no longer crash the structure view.** Fixes
    [#2107](https://github.com/intellij-elixir/intellij-elixir/issues/2107) and [#1095](https://github.com/intellij-elixir/intellij-elixir/issues/1095).
  - **A piped `defdelegate` with a `do` block no longer throws while resolving variables.**

- [#3948](https://github.com/intellij-elixir/intellij-elixir/pull/3948) [@sh41](https://github.com/sh41)
  - **Auto-Indent Lines and paste no longer throw on a map update with a literal on the left**, such
    as `%{%{a} | k: 1}`.

- [#3947](https://github.com/intellij-elixir/intellij-elixir/pull/3947) [@sh41](https://github.com/sh41)
  - **Large integer literals in a decompiled BEAM now show their real value**, and the Code tab no
    longer throws on some files.

- [#3946](https://github.com/intellij-elixir/intellij-elixir/pull/3946) [@sh41](https://github.com/sh41)
  - **Configuring an Elixir SDK no longer crashes PhpStorm, WebStorm and the other small IDEs** when
    another plugin registers a root type of its own.

- [#3934](https://github.com/intellij-elixir/intellij-elixir/pull/3934) [@sh41](https://github.com/sh41)
  - **A trailing comma in a call's argument list no longer breaks the rest of the file.** Applies to
    `foo(a,)`, `Mod.fun(a,)` and `fun.(a,)`.
  - **Parameter hints no longer describe functions you are not calling.** Each arity of the called
    function still gets its own hint.
  - **Parameter hints now appear when a completion is accepted.** Accepting a name from the completion
    popup left the caret between the inserted parentheses with no hint there.
  - **Pressing Enter after a delimiter now indents the caret where an element goes** rather than back
    to the enclosing statement: after `[`, `{`, `%{`, `%S{`, `<<` and `Foo.{`, after a comma, after
    `->` in a clause, after the `rescue`, `after`, `else` and `catch` keywords, and inside empty
    parentheses. Every column is the one `mix format` produces. Refs
    [#799](https://github.com/intellij-elixir/intellij-elixir/issues/799).

- [#3925](https://github.com/intellij-elixir/intellij-elixir/pull/3925) [@sh41](https://github.com/sh41)
  - **A console path written with backslashes now links on Windows.**

- [#3924](https://github.com/intellij-elixir/intellij-elixir/pull/3924) [@sh41](https://github.com/sh41)
  - **Variable completion no longer shows a parameter's name twice.** Variables bound by a match still
    show that match. Fixes [#496](https://github.com/intellij-elixir/intellij-elixir/issues/496).

- [#3923](https://github.com/intellij-elixir/intellij-elixir/pull/3923) [@sh41](https://github.com/sh41)
  - **Homebrew Erlang SDKs no longer report an unknown version**, and sort and label correctly in the
    SDK list.

- [#3696](https://github.com/intellij-elixir/intellij-elixir/pull/3696) [@mwnciau](https://github.com/mwnciau), [@sh41](https://github.com/sh41)
  - **`\{` and `\}` in HEEx are now literal braces** instead of affecting `{...}` expression nesting.
  - **A component tag's attribute after a `{...}`-valued one no longer gets swallowed into that
    value**, e.g. `<.tag one={""} class=""/>` now parses `class` as its own attribute.
  - **`{` inside `<script>`/`<style>` stays literal after an embedded `<% %>` tag**, and
    `</script>`/`</style>` still close the tag.
  - **A self-closing `<script .../>` or `<style .../>` no longer swallows the rest of the file** as
    script or style content.
  - **`<% %>` tags that produce no output (comments, `<% if %>`) no longer inject placeholder text**
    into the HTML tree.
  - **HEEx's special attributes and `phx-` bindings are no longer reported as "not allowed here"
    on HTML tags**: `:let`, `:if`, `:for`, `:key`, `:type` and every `phx-*` binding.
  - **`<:slot>` tags are no longer validated as HTML elements.** `<:col>` was checked against HTML's
    `<col>` and `<:action>` reported as an unknown tag.
  - **A component tag that doesn't resolve no longer shows "Cannot resolve symbol".**
  - **Components brought into scope by a `use` nested inside `use MyAppWeb, :html` now resolve**, such
    as `Phoenix.Component`'s `<.link>` and `<.live_title>`.
  - **Rename and Find Usages on a component tag no longer miss the tag**, which varied between IDE
    sessions.
  - **An unqualified call inside a `~H` sigil now resolves to a `def` in the surrounding module.**

- [#3914](https://github.com/intellij-elixir/intellij-elixir/pull/3914) [@sh41](https://github.com/sh41)
  - **Reformat Code no longer changes what a capture expression means.** Since Elixir 1.15,
    `&1` and `& 1` are different expressions; the formatter was inserting that space, silently
    turning `&(&1 + &2)` into code meaning `&(&(1 + &2))`.
  - **`& 1` now parses the way the containing module/project's configured Elixir SDK parses it**. The
    plugin previously always used the pre-1.15 meaning.
    - On Elixir 1.15 and higher: `&` applied to the whole following expression.
    - On Elixir 1.14 and lower: the single capture argument `&1`.
  - **The stepped-range atom `:..//` no longer shows a parse error.** It was previously read as
    `:..` followed by a stray `//`.
  - **Decompiled `.beam` files no longer show a parse error when a `cond` or `case` clause condition
    ends in `end`**. This fixes decompilation of `Mix.Project`, `Mix.Release`, and `Mix.Task` on
    Elixir 1.20+.

- [#3919](https://github.com/intellij-elixir/intellij-elixir/pull/3919) [@sh41](https://github.com/sh41)
  - **New Elixir projects get the right compiler output directory** when `--app` is left blank in the
    New Project wizard; it now falls back to the project name, as `mix new` does.
  - **`--sup` is no longer offered for umbrella projects**, where `mix new` silently ignores it.
  - **New umbrella projects no longer get a stray empty `lib/` or an output directory that never
    exists.**
  - **New Elixir projects and modules are no longer reported as having "an outdated format".**
  - **Umbrella sub-apps now get their `lib/` and `test/` marked.** The wizard, *Reconfigure Elixir
    Module Setup* and the module-setup check now refresh the IDE's view of the app first.

- [#3921](https://github.com/intellij-elixir/intellij-elixir/pull/3921) [@sh41](https://github.com/sh41)
  - **Variables bound by a macro call in a match now resolve**, such as `session(id, user) = raw`.
    Calls that resolve to a function are unaffected.

- [#3918](https://github.com/intellij-elixir/intellij-elixir/pull/3918) [@sh41](https://github.com/sh41)
  - **Saved run configurations no longer record the module twice**, which the platform logged as
    "Module serialized more than one time".
  - **"Include system environment variables" is now remembered.** The setting was accepted in the
    run configuration editor but silently discarded when the configuration was saved.
  - **A run configuration whose module is not loaded yet keeps it.**

- [#3915](https://github.com/intellij-elixir/intellij-elixir/pull/3915) [@sh41](https://github.com/sh41)
  - **The IDE no longer starts every WSL distro that hosts a registered Erlang or Elixir SDK, and will
    no longer freeze if WSL is slow or hangs while starting.**

### Threading / Platform Hygiene

- [#5213](https://github.com/intellij-elixir/intellij-elixir/pull/5213) [@sh41](https://github.com/sh41)
  - **Starting a process and reading an SDK's or WSL's files fail fast under a read lock, and checking an SDK's home, reading the paths an Elixir SDK is set up with, and refreshing a run's working directory or the wizard's new project are done off the EDT.** Refs [#4904](https://github.com/intellij-elixir/intellij-elixir/issues/4904).
- [#5215](https://github.com/intellij-elixir/intellij-elixir/pull/5215) [@sh41](https://github.com/sh41)
  - **The rows that choose each module's Elixir SDK are a component of their own, for the New Project and import wizards to ask with.** Refs [#5040](https://github.com/intellij-elixir/intellij-elixir/issues/5040).
- [#5112](https://github.com/intellij-elixir/intellij-elixir/pull/5112) [@sh41](https://github.com/sh41)
  - **With "Run the expander" on, the expander keeps, for each route of a Phoenix router, the call in the router that wrote it and the nodes its module and action were written in, so that a later release can make Ctrl-Click on a route's controller, LiveView or action go to what it names.** Refs [#5048](https://github.com/intellij-elixir/intellij-elixir/issues/5048).
- [#5081](https://github.com/intellij-elixir/intellij-elixir/pull/5081) [@sh41](https://github.com/sh41)
  - **Unused classes, functions and settings fields that Qodana reported are deleted.**
- [#5076](https://github.com/intellij-elixir/intellij-elixir/pull/5076) [@sh41](https://github.com/sh41)
  - **The Elixir, EEx and HEEx parser definitions create the token sets that name plugin element types on first use instead of at IDE startup.**
- [#5046](https://github.com/intellij-elixir/intellij-elixir/pull/5046) [@sh41](https://github.com/sh41)
  - **A module attribute written in a `quote` block no longer adds an entry to a stub index nothing reads, so the IDE has one less index to build and store.** Fixes [#5036](https://github.com/intellij-elixir/intellij-elixir/issues/5036).
- [#4991](https://github.com/intellij-elixir/intellij-elixir/pull/4991) [@sh41](https://github.com/sh41)
  - **The plugin's threading annotations are now checked at runtime: the installed plugin logs an error when code that needs a read lock runs without one, and tests and sandboxes also throw when code breaks one of the other threading contracts.** Refs [#4937](https://github.com/intellij-elixir/intellij-elixir/issues/4937).
- [#4980](https://github.com/intellij-elixir/intellij-elixir/pull/4980) [@sh41](https://github.com/sh41)
  - **The shared check of whether a call reaches the definition its name suggests answers from the name alone while indexes are being updated, in a `mix.exs` read outside any open project, in a decompiled `.beam`, and wherever the plugin finds or renames a declaration's name or works out a module's full name or a file's module names; it still answers yes everywhere, so nothing changes yet.** Refs [#4953](https://github.com/intellij-elixir/intellij-elixir/issues/4953).
- [#4977](https://github.com/intellij-elixir/intellij-elixir/pull/4977) [@sh41](https://github.com/sh41)
  - **Each place the plugin decides what a call is by its name, such as `defmodule`, `test` or `assign`, now also asks one shared check whether the call reaches that definition; the check answers yes for now, so nothing changes yet.** Refs [#4953](https://github.com/intellij-elixir/intellij-elixir/issues/4953).
- [#4906](https://github.com/intellij-elixir/intellij-elixir/pull/4906) [@sh41](https://github.com/sh41)
  - **Stop interrupts a running Elixir process through public platform and Java APIs instead of reflection, and two unused deprecated APIs are removed.** Refs [#4898](https://github.com/intellij-elixir/intellij-elixir/issues/4898).
- [#4656](https://github.com/intellij-elixir/intellij-elixir/pull/4656) [@sh41](https://github.com/sh41)
  - **The Project view no longer logs an error against the plugin the first time it shows a `lib`, `src` or `ebin` folder.** Refs [#4087](https://github.com/intellij-elixir/intellij-elixir/issues/4087).
- [#4626](https://github.com/intellij-elixir/intellij-elixir/pull/4626) [@sh41](https://github.com/sh41)
  - **A long binary search in macro code the expander runs can now be cancelled.** Refs [#4597](https://github.com/intellij-elixir/intellij-elixir/issues/4597).
- [#4533](https://github.com/intellij-elixir/intellij-elixir/pull/4533) [@sh41](https://github.com/sh41)
  - **The expander runs a module body's `=` matches and attribute reads as Elixir does, so a definition built with `unquote` from those values, a `defstruct` of computed fields and a `defdelegate` whose options are an attribute or a variable are expanded; nothing uses it yet.** Refs [#4441](https://github.com/intellij-elixir/intellij-elixir/issues/4441).
- [#4497](https://github.com/intellij-elixir/intellij-elixir/pull/4497) [@sh41](https://github.com/sh41)
  - **A Mix deps sync whose quiet period ends while a light test project is closed between tests now still completes, so the next light test no longer waits forever for it.** Fixes [#4440](https://github.com/intellij-elixir/intellij-elixir/issues/4440).
- [#4491](https://github.com/intellij-elixir/intellij-elixir/pull/4491) [@sh41](https://github.com/sh41)
  - **The expander records where a definition a `use` injects is written and which `use` injected it, and answers it as reached through that `use`, each delegate it injects with its own target; nothing uses that yet. A `defdelegate` list of heads now declares each head, so Go To Related reaches each head's decompiled definition and navigation popups show the list as written.** Fixes [#4441](https://github.com/intellij-elixir/intellij-elixir/issues/4441) and [#4505](https://github.com/intellij-elixir/intellij-elixir/issues/4505).
- [#4487](https://github.com/intellij-elixir/intellij-elixir/pull/4487) [@sh41](https://github.com/sh41)
  - **The expander evaluates the body of a macro a project or its dependencies define, so a module that `use`s a library is expanded past the `use`; nothing uses it yet.** Refs [#4441](https://github.com/intellij-elixir/intellij-elixir/issues/4441).
- [#4485](https://github.com/intellij-elixir/intellij-elixir/pull/4485) [@sh41](https://github.com/sh41)
  - **The expander reads each definition's clauses, from a module's debug info or from source with the quotes they escape, and reads another module's on demand within their own memory bound; nothing uses it yet.** Refs [#4441](https://github.com/intellij-elixir/intellij-elixir/issues/4441).
- [#4452](https://github.com/intellij-elixir/intellij-elixir/pull/4452) [@sh41](https://github.com/sh41)
  - **The expander answers which definitions a call can refer to and which names are visible where it is, from each file's own SDK; nothing uses it yet.** Fixes [#4446](https://github.com/intellij-elixir/intellij-elixir/issues/4446).
- [#4429](https://github.com/intellij-elixir/intellij-elixir/pull/4429) [@sh41](https://github.com/sh41)
  - **The expander reads the deprecations, definitions and macro bodies of a library's or the SDK's module from its `.beam` file, and reports a call to a deprecated one as Elixir does; nothing uses it yet.** Fixes [#4423](https://github.com/intellij-elixir/intellij-elixir/issues/4423).
- [#4416](https://github.com/intellij-elixir/intellij-elixir/pull/4416) [@sh41](https://github.com/sh41)
  - **The structure view no longer calls `Navigatable.navigate`, which IntelliJ 2026.3 reserves for the platform.** Fixes [#4410](https://github.com/intellij-elixir/intellij-elixir/issues/4410).
- [#4404](https://github.com/intellij-elixir/intellij-elixir/pull/4404) [@sh41](https://github.com/sh41)
  - **The expander reads the modules a file uses from the project's other source files and from libraries' and the SDK's `.beam` files, and keeps each answer until what it read changes; nothing uses it yet.** Fixes [#4375](https://github.com/intellij-elixir/intellij-elixir/issues/4375).
- [#4394](https://github.com/intellij-elixir/intellij-elixir/pull/4394) [@sh41](https://github.com/sh41)
  - **The expander expands `defdelegate`, `defprotocol` and `defimpl`, with a module for each type a `defimpl` names, as each Elixir release does; nothing uses it yet.** Refs [#4040](https://github.com/intellij-elixir/intellij-elixir/issues/4040) and [#4261](https://github.com/intellij-elixir/intellij-elixir/issues/4261).
- [#4390](https://github.com/intellij-elixir/intellij-elixir/pull/4390) [@sh41](https://github.com/sh41)
  - **The expander expands `use` of a module named by a string, such as `use "Foo".{A, B}`, as Elixir does; nothing uses it yet.** Refs [#4380](https://github.com/intellij-elixir/intellij-elixir/issues/4380).
- [#4388](https://github.com/intellij-elixir/intellij-elixir/pull/4388) [@sh41](https://github.com/sh41)
  - **The expander expands `use` and the sigils as each Elixir and OTP release does, and reports calls to a deprecated function or macro of a module the file defines; nothing uses it yet.** Fixes [#4380](https://github.com/intellij-elixir/intellij-elixir/issues/4380).
- [#4374](https://github.com/intellij-elixir/intellij-elixir/pull/4374) [@sh41](https://github.com/sh41)
  - **The expander answers `defoverridable` and definitions as Elixir does where they may not run, after a replacement, and for `__struct__`; nothing uses it yet.** Fixes [#4370](https://github.com/intellij-elixir/intellij-elixir/issues/4370).
- [#4368](https://github.com/intellij-elixir/intellij-elixir/pull/4368) [@sh41](https://github.com/sh41)
  - **The expander expands `defstruct`, `defexception`, `defguard`, `defguardp` and `defoverridable`, with `super`, and answers a struct from the module the file defines; nothing uses it yet.** Fixes [#4361](https://github.com/intellij-elixir/intellij-elixir/issues/4361).
- [#4358](https://github.com/intellij-elixir/intellij-elixir/pull/4358) [@sh41](https://github.com/sh41)
  - **The expander expands `if`, `unless`, the boolean operators, `|>`, `in`, `<>`, `to_string`, `raise`, `binding`, `destructure` and ranges as each Elixir release does; nothing uses it yet.** Fixes [#4342](https://github.com/intellij-elixir/intellij-elixir/issues/4342).
- [#4357](https://github.com/intellij-elixir/intellij-elixir/pull/4357) [@sh41](https://github.com/sh41)
  - **The expander expands module attributes, gives each function the attribute values it is defined with, and reports the checks Elixir makes after a module's body; nothing uses it yet.** Fixes [#4318](https://github.com/intellij-elixir/intellij-elixir/issues/4318).
- [#4350](https://github.com/intellij-elixir/intellij-elixir/pull/4350) [@sh41](https://github.com/sh41)
  - **The expander expands `defmodule` and `def`, builds each module's definitions, and keeps going after an error inside a function where Elixir does; nothing uses it yet.** Fixes [#4316](https://github.com/intellij-elixir/intellij-elixir/issues/4316).
- [#4347](https://github.com/intellij-elixir/intellij-elixir/pull/4347) [@sh41](https://github.com/sh41)
  - **The expander expands structs, `super` outside functions, and captures of named functions, as each Elixir release does, with the hygiene counter that capture arguments take from 1.17; nothing uses it yet.** Fixes [#4326](https://github.com/intellij-elixir/intellij-elixir/issues/4326).
- [#4339](https://github.com/intellij-elixir/intellij-elixir/pull/4339) [@sh41](https://github.com/sh41)
  - **The expander tracks macro hygiene, `var!` and `alias!`, and the variables a quote's run-time options bind, as each Elixir release does; nothing uses it yet.** Fixes [#4325](https://github.com/intellij-elixir/intellij-elixir/issues/4325).
- [#4335](https://github.com/intellij-elixir/intellij-elixir/pull/4335) [@sh41](https://github.com/sh41)
  - **The expander resolves calls and `__MODULE__`/`__ENV__` as each Elixir release does, and marks macro calls it doesn't model; nothing uses it yet.** Fixes [#4308](https://github.com/intellij-elixir/intellij-elixir/issues/4308).
- [#4322](https://github.com/intellij-elixir/intellij-elixir/pull/4322) [@sh41](https://github.com/sh41)
  - **The expander expands `with`, `for` and the `&` captures that need no function lookup, as each Elixir release does; nothing uses it yet.** Fixes [#4303](https://github.com/intellij-elixir/intellij-elixir/issues/4303).
- [#4320](https://github.com/intellij-elixir/intellij-elixir/pull/4320) [@sh41](https://github.com/sh41)
  - **The expander expands `quote` and `unquote`, as each Elixir release does; nothing uses it yet.** Fixes [#4304](https://github.com/intellij-elixir/intellij-elixir/issues/4304).
- [#4314](https://github.com/intellij-elixir/intellij-elixir/pull/4314) [@sh41](https://github.com/sh41)
  - **The expander applies `alias`, `require` and `import` as each Elixir release does; nothing uses it yet.** Fixes [#4301](https://github.com/intellij-elixir/intellij-elixir/issues/4301).
- [#4309](https://github.com/intellij-elixir/intellij-elixir/pull/4309) [@sh41](https://github.com/sh41)
  - **The expander expands `case`, `cond`, `receive`, `try` and `fn`, as each Elixir release does; nothing uses it yet.** Fixes [#4302](https://github.com/intellij-elixir/intellij-elixir/issues/4302).
- [#4306](https://github.com/intellij-elixir/intellij-elixir/pull/4306) [@sh41](https://github.com/sh41)
  - **Setting a breakpoint in an Elixir file, filtering the "Decompiled BEAM" Go to Related popup, and opening Recent
    Locations from the Switcher read module and function names under a read lock.** Fixes
    [#4299](https://github.com/intellij-elixir/intellij-elixir/issues/4299).
- [#4305](https://github.com/intellij-elixir/intellij-elixir/pull/4305) [@sh41](https://github.com/sh41)
  - **The expander expands bitstrings and guards, and reports the expansion errors each Elixir release raises, as each release does; nothing uses it yet.** Fixes [#4298](https://github.com/intellij-elixir/intellij-elixir/issues/4298).
- [#4297](https://github.com/intellij-elixir/intellij-elixir/pull/4297) [@sh41](https://github.com/sh41)
  - **The expander tracks which variables each expression binds, as each Elixir release does, and a test harness checks them against Elixir's; nothing uses it yet.** Fixes [#4294](https://github.com/intellij-elixir/intellij-elixir/issues/4294).
- [#4293](https://github.com/intellij-elixir/intellij-elixir/pull/4293) [@sh41](https://github.com/sh41)
  - **The expander's environment starts from each Elixir release's own default imports and requires, and a test harness checks it against Elixir's; nothing uses it yet.** Fixes [#4292](https://github.com/intellij-elixir/intellij-elixir/issues/4292).
- [#4291](https://github.com/intellij-elixir/intellij-elixir/pull/4291) [@sh41](https://github.com/sh41)
  - **What a call can reach and what completion offers are answered from one place, over the existing resolver, which no feature uses yet.** Fixes [#4278](https://github.com/intellij-elixir/intellij-elixir/issues/4278).
- [#4274](https://github.com/intellij-elixir/intellij-elixir/pull/4274) [@sh41](https://github.com/sh41)
  - **`fn`, `->` clauses and module attributes lower to the typed Elixir AST, and broken code lowers to placeholders; nothing uses it yet.** Fixes [#4248](https://github.com/intellij-elixir/intellij-elixir/issues/4248).
- [#4267](https://github.com/intellij-elixir/intellij-elixir/pull/4267) [@sh41](https://github.com/sh41)
  - **Which of a `defdelegate` and what it delegates to comes first is decided in one place, beside the rules for what a call resolves to and why it is rejected, which nothing uses yet.** Fixes [#4234](https://github.com/intellij-elixir/intellij-elixir/issues/4234).
- [#4256](https://github.com/intellij-elixir/intellij-elixir/pull/4256) [@sh41](https://github.com/sh41)
  - **Calls, variables, bracket access and `do` blocks lower to the typed Elixir AST with each Elixir release's metadata; nothing uses it yet.** Fixes [#4247](https://github.com/intellij-elixir/intellij-elixir/issues/4247).
- [#4253](https://github.com/intellij-elixir/intellij-elixir/pull/4253) [@sh41](https://github.com/sh41)
  - **Operators lower to the typed Elixir AST with each Elixir release's metadata; nothing uses it yet.** Fixes [#4246](https://github.com/intellij-elixir/intellij-elixir/issues/4246).
- [#4249](https://github.com/intellij-elixir/intellij-elixir/pull/4249) [@sh41](https://github.com/sh41)
  - **Literals, containers and blocks lower to the typed Elixir AST with each Elixir release's metadata; nothing uses it yet.** Refs [#4243](https://github.com/intellij-elixir/intellij-elixir/issues/4243).
- [#4244](https://github.com/intellij-elixir/intellij-elixir/pull/4244) [@sh41](https://github.com/sh41)
  - **Resolution records how it reached each definition a call could mean; nothing uses it yet.** Fixes [#4233](https://github.com/intellij-elixir/intellij-elixir/issues/4233).
- [#4242](https://github.com/intellij-elixir/intellij-elixir/pull/4242) [@sh41](https://github.com/sh41)
  - **Building a file's stubs sees each call through a view that offers only questions the call's own text answers.** Refs [#4235](https://github.com/intellij-elixir/intellij-elixir/issues/4235).
- [#4228](https://github.com/intellij-elixir/intellij-elixir/pull/4228) [@sh41](https://github.com/sh41)
  - **Source and compiled definitions share one model of whether a definition is a function, a macro or a guard, and whether it is public.** Refs [#4216](https://github.com/intellij-elixir/intellij-elixir/issues/4216).
- [#4222](https://github.com/intellij-elixir/intellij-elixir/pull/4222) [@sh41](https://github.com/sh41)
  - **A typed Elixir AST that PSI lowers to, each node keeping its source range, is added; nothing uses it yet.** Refs [#4218](https://github.com/intellij-elixir/intellij-elixir/issues/4218).
- [#4180](https://github.com/intellij-elixir/intellij-elixir/pull/4180) [@sh41](https://github.com/sh41)
  - **The plugin no longer uses the deprecated platform APIs javac reports, apart from `CommonProgramParametersPanel()`, which waits for 2026.1.1.**
  - **The plugin compares the Elixir module type by one ID instead of naming its class.**
- [#4179](https://github.com/intellij-elixir/intellij-elixir/pull/4179) [@sh41](https://github.com/sh41)
  - **Building a file's stubs no longer reaches `CachedValuesManager` for the language level or for quoting, which the platform flags inside a stub build.**
- [#4062](https://github.com/intellij-elixir/intellij-elixir/pull/4062) [@sh41](https://github.com/sh41)
  - **The Erlang SDK's OTP-mismatch warning is detected without holding the settings dialog's read
    lock.** Refs [#3955](https://github.com/intellij-elixir/intellij-elixir/issues/3955).
  - **The Elixir SDK's compiled-against OTP release is read once per install**, rather than on every
    Erlang SDK selection in the settings dialog.

- [#4002](https://github.com/intellij-elixir/intellij-elixir/pull/4002) [@sh41](https://github.com/sh41)
  - **Quick Docs on a HEEx component tag no longer uses an internal platform API.** A `def`/`defp`
    clause's own name identifier now resolves to that clause's documentation, so the tag's resolved
    target renders through the platform's default documentation target instead of one built with
    `com.intellij.lang.documentation.psi.UtilKt.createPsiDocumentationTarget`.

- [#3950](https://github.com/intellij-elixir/intellij-elixir/pull/3950) [@sh41](https://github.com/sh41)
  - **The formatter's `Block` is clean under IntelliJ's inspections** - 18 warnings down to 3. Four
    nullable-node dereferences now state the `AbstractBlock` non-null invariant,
    `ContainerBlockListReducer` stops declaring an `Indent` non-null that callers pass as null, and the
    interpolation overload no longer takes two parameters that were always the same constants.

### Build / CI

- [#5307](https://github.com/intellij-elixir/intellij-elixir/pull/5307) [@sh41](https://github.com/sh41)
  - **A pull request runs the test classes it adds or changes on Windows.** One job does, `Win25 changed tests`, when the pull request doesn't run the whole Windows suite. A test that expected `/` in a path passed on Linux and failed on Windows only after its merge.
- [#5224](https://github.com/intellij-elixir/intellij-elixir/pull/5224) [@sh41](https://github.com/sh41)
  - **A pull request runs its tests on Elixir 1.11.4, 1.15.8 and 1.20.4. Elixir 1.18.4 and 1.19.5 are tested by the nightly run on `main`, with the other versions, which takes four jobs, about 95 runner minutes, off each pull request.**
- [#5216](https://github.com/intellij-elixir/intellij-elixir/pull/5216) [@sh41](https://github.com/sh41)
  - **A pull request's longest Linux test job takes about 28 minutes, down from about 39.** Fixes [#5199](https://github.com/intellij-elixir/intellij-elixir/issues/5199).
- [#5205](https://github.com/intellij-elixir/intellij-elixir/pull/5205) [@sh41](https://github.com/sh41)
  - **A pull request's longest Linux test job takes about 30 minutes, down from about 39.** Refs [#5199](https://github.com/intellij-elixir/intellij-elixir/issues/5199).
- [#5128](https://github.com/intellij-elixir/intellij-elixir/pull/5128) [@sh41](https://github.com/sh41)
  - **The nightly UI tests check what the Experimental Settings, Tool Managers and Elixir Compiler pages, each Tools > Elixir action and PyCharm's Elixir page show.** Refs [#4929](https://github.com/intellij-elixir/intellij-elixir/issues/4929).
- [#5124](https://github.com/intellij-elixir/intellij-elixir/pull/5124) [@sh41](https://github.com/sh41)
  - **The nightly UI tests reformat a file through `mix format`, run Credo and Dialyzer by name, and set the Credo, Dialyzer and Code Style settings pages, and check what each shows.** Refs [#4929](https://github.com/intellij-elixir/intellij-elixir/issues/4929).
- [#5111](https://github.com/intellij-elixir/intellij-elixir/pull/5111) [@sh41](https://github.com/sh41)
  - **The nightly UI tests run and debug a project the user's way, by its gutter, its run configurations, a breakpoint, a console link and the Debugger settings page, and check what each shows.** Refs [#4929](https://github.com/intellij-elixir/intellij-elixir/issues/4929).
- [#5119](https://github.com/intellij-elixir/intellij-elixir/pull/5119) [@sh41](https://github.com/sh41)
  - **Changelog entries are now one file per pull request under `changelog.d/`, folded into `CHANGELOG.md` when the pull request merges, so merging one pull request no longer makes every other open branch conflict on `CHANGELOG.md`.** Refs [#5110](https://github.com/intellij-elixir/intellij-elixir/issues/5110).
- [#5096](https://github.com/intellij-elixir/intellij-elixir/pull/5096) [@sh41](https://github.com/sh41)
  - **The nightly UI tests run as several jobs, and a red night is reported once, naming every red job.** Refs [#4929](https://github.com/intellij-elixir/intellij-elixir/issues/4929).
- [#5093](https://github.com/intellij-elixir/intellij-elixir/pull/5093) [@sh41](https://github.com/sh41)
  - **The nightly UI tests drive each editor feature the user's way, by its shortcut, a click or a settings page, and check its outcome.** Refs [#4929](https://github.com/intellij-elixir/intellij-elixir/issues/4929).
- [#5092](https://github.com/intellij-elixir/intellij-elixir/pull/5092) [@sh41](https://github.com/sh41)
  - **A test no longer fails on the platform closing a dumb-mode task twice while a project closes.** Fixes [#5091](https://github.com/intellij-elixir/intellij-elixir/issues/5091).
- [#5082](https://github.com/intellij-elixir/intellij-elixir/pull/5082) [@sh41](https://github.com/sh41)
  - **The SDK version watch tests of a held install read while it was still being written no longer fail at random on a slow CI runner.** Refs [#5065](https://github.com/intellij-elixir/intellij-elixir/issues/5065).
- [#5071](https://github.com/intellij-elixir/intellij-elixir/pull/5071) [@sh41](https://github.com/sh41)
  - **Highlighting tests over a `~H` template no longer miss an Elixir result at random.** Fixes [#5062](https://github.com/intellij-elixir/intellij-elixir/issues/5062).
- [#5067](https://github.com/intellij-elixir/intellij-elixir/pull/5067) [@sh41](https://github.com/sh41)
  - **A rerun, or another test job in the same run, no longer deletes a failed CI test job's reports.** Fixes [#5063](https://github.com/intellij-elixir/intellij-elixir/issues/5063).
- [#5068](https://github.com/intellij-elixir/intellij-elixir/pull/5068) [@sh41](https://github.com/sh41)
  - **The in-place rename tests wait for the rename to be written before they check the file, instead of failing intermittently on a slow CI runner.** Fixes [#5064](https://github.com/intellij-elixir/intellij-elixir/issues/5064).
- [#5060](https://github.com/intellij-elixir/intellij-elixir/pull/5060) [@sh41](https://github.com/sh41)
  - **The UI tests that only saved an SDK now end by checking that the saved SDK works in an editor.** Refs [#4928](https://github.com/intellij-elixir/intellij-elixir/issues/4928).
- [#5054](https://github.com/intellij-elixir/intellij-elixir/pull/5054) [@sh41](https://github.com/sh41)
  - **Heavy tests that open a new project no longer fail intermittently on Windows CI for reading the project's cache file in the test sandbox.** Refs [#4925](https://github.com/intellij-elixir/intellij-elixir/issues/4925).
- [#5055](https://github.com/intellij-elixir/intellij-elixir/pull/5055) [@sh41](https://github.com/sh41)
  - **The nightly UI test run on `main` has 270 minutes for its suite instead of 150, which it had outgrown.** Refs [#5023](https://github.com/intellij-elixir/intellij-elixir/issues/5023).
- [#5035](https://github.com/intellij-elixir/intellij-elixir/pull/5035) [@sh41](https://github.com/sh41)
  - **The UI tests that set up an SDK now end by checking that Go to Declaration on a standard-library call lands in the SDKs they set up.** Refs [#4921](https://github.com/intellij-elixir/intellij-elixir/issues/4921).
- [#5026](https://github.com/intellij-elixir/intellij-elixir/pull/5026) [@sh41](https://github.com/sh41)
  - **A slow runner no longer times out a pull request's passing test leg: a leg outside a full run now gets 60 minutes for its tests instead of 40.** Fixes [#5023](https://github.com/intellij-elixir/intellij-elixir/issues/5023).
- [#5017](https://github.com/intellij-elixir/intellij-elixir/pull/5017) [@sh41](https://github.com/sh41)
  - **Test runs with `-PdeclarationSource=expander` give the same failures every time: the tests that clear that switch put it back, and a test class that leaves an `org.elixir_lang.` system property changed now fails the build.** Fixes [#5016](https://github.com/intellij-elixir/intellij-elixir/issues/5016).
- [#4990](https://github.com/intellij-elixir/intellij-elixir/pull/4990) [@sh41](https://github.com/sh41)
  - **`TemplateModuleLanguageLevelTest` highlights only once the SDK change it makes has settled, and opens its files without reporting the module's facet as changed, so no indexing scan starts while it highlights and fails it intermittently.** Fixes [#4988](https://github.com/intellij-elixir/intellij-elixir/issues/4988).
- [#4985](https://github.com/intellij-elixir/intellij-elixir/pull/4985) [@sh41](https://github.com/sh41)
  - **`SdkVersionsPusherTest`'s pending-flag tests wait until every language-level push the test project started has run before they set the flag, so they no longer fail intermittently under load.** Fixes [#4932](https://github.com/intellij-elixir/intellij-elixir/issues/4932).
- [#4984](https://github.com/intellij-elixir/intellij-elixir/pull/4984) [@sh41](https://github.com/sh41)
  - **A test that compares rows of a golden file now names the first row that moved, committed and actual, in its failure message.** Fixes [#4982](https://github.com/intellij-elixir/intellij-elixir/issues/4982).
- [#4979](https://github.com/intellij-elixir/intellij-elixir/pull/4979) [@sh41](https://github.com/sh41)
  - **A full test run, such as the nightly one, now allows each leg 90 minutes of tests instead of 40, which the heavy Windows leg outgrew with the exhaustive tests.** Fixes [#4957](https://github.com/intellij-elixir/intellij-elixir/issues/4957).
- [#4972](https://github.com/intellij-elixir/intellij-elixir/pull/4972) [@sh41](https://github.com/sh41)
  - **The project-modules and structure-detector tests can no longer read a folder they wrote without its files.** Refs [#4946](https://github.com/intellij-elixir/intellij-elixir/issues/4946).
- [#4961](https://github.com/intellij-elixir/intellij-elixir/pull/4961) [@sh41](https://github.com/sh41)
  - **The compiler now refuses a read of a language level's Elixir or Erlang/OTP release outside the `language_level` package.** Fixes [#4898](https://github.com/intellij-elixir/intellij-elixir/issues/4898).
- [#4960](https://github.com/intellij-elixir/intellij-elixir/pull/4960) [@sh41](https://github.com/sh41)
  - **`CompiledIdentityTest` no longer fails at random by finding the folder of `.beam` files it wrote empty.** Fixes [#4946](https://github.com/intellij-elixir/intellij-elixir/issues/4946).
- [#4954](https://github.com/intellij-elixir/intellij-elixir/pull/4954) [@sh41](https://github.com/sh41)
  - **The nightly test matrix and UI suite on `main` run only when its code has changed.** Fixes [#4943](https://github.com/intellij-elixir/intellij-elixir/issues/4943).
- [#4927](https://github.com/intellij-elixir/intellij-elixir/pull/4927) [@sh41](https://github.com/sh41)
  - **A committed file records, for each Markdown construct in `@doc`, `@moduledoc`, `@typedoc` and `deprecated:` documentation, whether its tree, code lines, folds and editing keys agree with the same Markdown in a `.md` file.** Refs [#4913](https://github.com/intellij-elixir/intellij-elixir/issues/4913).
- [#4902](https://github.com/intellij-elixir/intellij-elixir/pull/4902) [@sh41](https://github.com/sh41)
  - **Architecture Decision Records for the plugin's design are kept in `docs/adr/`, linked from `CONTRIBUTING.md` and a new `AGENTS.md`.** Fixes [#4897](https://github.com/intellij-elixir/intellij-elixir/issues/4897).
- [#4891](https://github.com/intellij-elixir/intellij-elixir/pull/4891) [@sh41](https://github.com/sh41)
  - **The Phoenix router fixture tests no longer fail at random on Windows with a Mix "lock mismatch".** Refs [#4882](https://github.com/intellij-elixir/intellij-elixir/issues/4882).
- [#4890](https://github.com/intellij-elixir/intellij-elixir/pull/4890) [@sh41](https://github.com/sh41)
  - **The nightly UI test run on `main` has room for its whole suite again.** Fixes [#4888](https://github.com/intellij-elixir/intellij-elixir/issues/4888).
- [#4889](https://github.com/intellij-elixir/intellij-elixir/pull/4889) [@sh41](https://github.com/sh41)
  - **Two expander tests that failed intermittently on the 2026.3 and EAP CI legs are fixed.** Refs [#4883](https://github.com/intellij-elixir/intellij-elixir/issues/4883).
- [#4840](https://github.com/intellij-elixir/intellij-elixir/pull/4840) [@sh41](https://github.com/sh41)
  - **The nightly UI test run on `main` now runs the whole suite and passes again.** Refs [#4632](https://github.com/intellij-elixir/intellij-elixir/issues/4632).
- [#4785](https://github.com/intellij-elixir/intellij-elixir/pull/4785) [@sh41](https://github.com/sh41)
  - **The scheduled Test run passes again: five expander tests that failed on Windows are fixed, and the compiler corpus goldens of the five versions only that run tests are regenerated.** Fixes [#4781](https://github.com/intellij-elixir/intellij-elixir/issues/4781) and [#4782](https://github.com/intellij-elixir/intellij-elixir/issues/4782).
- [#4654](https://github.com/intellij-elixir/intellij-elixir/pull/4654) [@mvanhorn](https://github.com/mvanhorn)
  - **`./gradlew test` forwards `-PexpanderPhoenix`, `-PdeclarationSource`, and `-PquoterFullDump` into the test JVM. A run using a Phoenix directory named with `-PexpanderPhoenix` is never up to date or restored from the build cache.** Fixes [#4649](https://github.com/intellij-elixir/intellij-elixir/issues/4649).
- [#4665](https://github.com/intellij-elixir/intellij-elixir/pull/4665) [@dependabot](https://github.com/dependabot) [@sh41](https://github.com/sh41)
  - **CI tests IntelliJ IDEA 2026.3, and the build moves to IntelliJ Platform Gradle Plugin 2.20.0, naming the test runner module that 2026.2 moved out of the core platform.**
- [#4621](https://github.com/intellij-elixir/intellij-elixir/pull/4621) [@sh41](https://github.com/sh41)
  - **The nightly real IDE tests (`./gradlew testUI`) pass again: five fixed known failures are unmarked, and the import test gives the IDE five minutes to index instead of thirty seconds.** Fixes [#4619](https://github.com/intellij-elixir/intellij-elixir/issues/4619).
- [#4617](https://github.com/intellij-elixir/intellij-elixir/pull/4617) [@sh41](https://github.com/sh41)
  - **The real IDE tests (`./gradlew testUI`) now run every night on CI, and a red run opens or updates one issue, "Nightly UI tests failed".** Fixes [#4614](https://github.com/intellij-elixir/intellij-elixir/issues/4614).
- [#4613](https://github.com/intellij-elixir/intellij-elixir/pull/4613) [@sh41](https://github.com/sh41)
  - **`./gradlew testUI` runs in free mode with no license, and on Linux with no screen; `CodeIntelligenceTest` checks code intelligence in a real IDE with the expander on and off, recording each run's timings.** Refs [#4607](https://github.com/intellij-elixir/intellij-elixir/issues/4607).
- [#4608](https://github.com/intellij-elixir/intellij-elixir/pull/4608) [@sh41](https://github.com/sh41)
  - **`ReachedConfigGesturesHeavyTest` and `ExUnitFormsHeavyTest` pass on Windows: one compared a temp path with mixed separators, the other kept the drive letter's case that Elixir lowercases.** Refs [#4606](https://github.com/intellij-elixir/intellij-elixir/issues/4606).
- [#4605](https://github.com/intellij-elixir/intellij-elixir/pull/4605) [@sh41](https://github.com/sh41)
  - **`./gradlew testUI` runs its tests again; it stopped before the first with "Could not start Gradle Test Executor 1".** Fixes [#4600](https://github.com/intellij-elixir/intellij-elixir/issues/4600).
- [#4587](https://github.com/intellij-elixir/intellij-elixir/pull/4587) [@sh41](https://github.com/sh41)
  - **`ExpanderPathToggleHeavyTest` no longer fails now and then with a pending background write action: it waits for what the toggle queued.** Fixes [#4585](https://github.com/intellij-elixir/intellij-elixir/issues/4585).
- [#4573](https://github.com/intellij-elixir/intellij-elixir/pull/4573) [@sh41](https://github.com/sh41)
  - **The plugin compiles on the 263 EAP builds, and a failed verify job on an EAP build no longer fails `All tests passed`: it is flagged and its reports still upload.** Refs [#4571](https://github.com/intellij-elixir/intellij-elixir/issues/4571).
- [#4536](https://github.com/intellij-elixir/intellij-elixir/pull/4536) [@sh41](https://github.com/sh41)
  - **Each CI test leg now runs its slowest classes in a job of their own, and classes that cannot differ by Elixir/OTP run only on the baseline pair's legs.**
- [#4530](https://github.com/intellij-elixir/intellij-elixir/pull/4530) [@sh41](https://github.com/sh41)
  - **Light tests no longer fail now and then, in batches, with `AlreadyDisposedException` when a platform startup activity reaches the shared project after the test that opened it has closed it.**
- [#4528](https://github.com/intellij-elixir/intellij-elixir/pull/4528) [@sh41](https://github.com/sh41)
  - **The Mix deps check's tests no longer fail now and then when the check the service schedules for itself runs in the middle of the test's own.** Fixes [#4501](https://github.com/intellij-elixir/intellij-elixir/issues/4501).
- [#4524](https://github.com/intellij-elixir/intellij-elixir/pull/4524) [@sh41](https://github.com/sh41)
  - **The expander's differential test now also runs the programs from Elixir's own expansion tests on every supported Elixir version, and records each program's outcome per version in a committed file.** Refs [#4513](https://github.com/intellij-elixir/intellij-elixir/issues/4513) and [#4520](https://github.com/intellij-elixir/intellij-elixir/issues/4520).
- [#4516](https://github.com/intellij-elixir/intellij-elixir/pull/4516) [@sh41](https://github.com/sh41)
  - **The expander's differential test now also runs the variable oracle's function-body and anonymous-function cases, compares the definitions of every module a case defines, and records each case's outcome per Elixir version in a committed file.** Refs [#4512](https://github.com/intellij-elixir/intellij-elixir/issues/4512).
- [#4519](https://github.com/intellij-elixir/intellij-elixir/pull/4519) [@sh41](https://github.com/sh41)
  - **Pull requests test Elixir 1.11, 1.15, 1.18 and 1.19 and the IDEA versions, and run Windows only when they change SDK, run, console or JPS builder code; a nightly run on `main` tests every Elixir/OTP pair and Windows, leaving out what a merged pull request already passed over the same code.** Fixes [#4517](https://github.com/intellij-elixir/intellij-elixir/issues/4517).
- [#4518](https://github.com/intellij-elixir/intellij-elixir/pull/4518) [@sh41](https://github.com/sh41)
  - **The test that renames along a long `defdelegate` chain no longer fails on a slow runner: it checks how the work grows with the chain, not how long it takes.** Fixes [#4515](https://github.com/intellij-elixir/intellij-elixir/issues/4515).
- [#4498](https://github.com/intellij-elixir/intellij-elixir/pull/4498) [@sh41](https://github.com/sh41)
  - **A test that fails for an unexpected logged error now shows the attachments and details the error was logged with, such as the platform's coroutine and thread dumps.** Refs [#4492](https://github.com/intellij-elixir/intellij-elixir/issues/4492).
- [#4480](https://github.com/intellij-elixir/intellij-elixir/pull/4480) [@sh41](https://github.com/sh41)
  - **The completion agreement file compares the enclosing forms with `Code.Fragment` only where its prefix can see them: not after a non-blank character where Elixir reads no context, and not for a `->`, `=>` or an alias's `.` written after the cursor.** Refs [#4478](https://github.com/intellij-elixir/intellij-elixir/issues/4478).
- [#4477](https://github.com/intellij-elixir/intellij-elixir/pull/4477) [@sh41](https://github.com/sh41)
  - **The completion agreement file is recorded as the editor completes, on the whole program with Erlang's modules available, and records no rule where `Code.Fragment`'s answer is not one completion can give.** Refs [#4473](https://github.com/intellij-elixir/intellij-elixir/issues/4473).
- [#4468](https://github.com/intellij-elixir/intellij-elixir/pull/4468) [@sh41](https://github.com/sh41)
  - **A committed file records, at every point of a table of Elixir programs, whether basic completion's prefix, items, replaced range and enclosing forms agree with what Elixir's `Code.Fragment` says about the cursor there.** Refs [#4466](https://github.com/intellij-elixir/intellij-elixir/issues/4466).
- [#4845](https://github.com/intellij-elixir/intellij-elixir/pull/4845) [@sh41](https://github.com/sh41)
  - **The expander progress report also shows what declined at each stop, and the statement after which a module's tables are read as unknown.** Refs [#4843](https://github.com/intellij-elixir/intellij-elixir/issues/4843).
- [#4461](https://github.com/intellij-elixir/intellij-elixir/pull/4461) [@sh41](https://github.com/sh41)
  - **A test-side report expands every file of a Mix project and its dependencies and shows, for each module, how many units the expander reached, how the module ended and what stopped it first.** Refs [#4460](https://github.com/intellij-elixir/intellij-elixir/issues/4460).
- [#4459](https://github.com/intellij-elixir/intellij-elixir/pull/4459) [@sh41](https://github.com/sh41)
  - **Committed files per leg count the compiler facts the plugin answers, in the fixtures and in Elixir's own tests, by kind of call or `def` keyword, by outcome and by the form or backing of the declarations it matched.** Fixes [#4458](https://github.com/intellij-elixir/intellij-elixir/issues/4458).
- [#4451](https://github.com/intellij-elixir/intellij-elixir/pull/4451) [@sh41](https://github.com/sh41)
  - **The structure view's navigation test no longer hangs on IntelliJ 2026.3, and prints the test JVM's coroutine and thread dumps if a navigation route does not return.** Fixes [#4449](https://github.com/intellij-elixir/intellij-elixir/issues/4449).
- [#4450](https://github.com/intellij-elixir/intellij-elixir/pull/4450) [@sh41](https://github.com/sh41)
  - **`CompiledModuleTest` builds its no-debug-info fixture from the module's own `@compile` instead of switching debug info off for the whole quoter, so a test running in another fork at that moment no longer fails for want of debug info.** Fixes [#4448](https://github.com/intellij-elixir/intellij-elixir/issues/4448).
- [#4445](https://github.com/intellij-elixir/intellij-elixir/pull/4445) [@sh41](https://github.com/sh41)
  - **A light test that gives up waiting for a Mix deps sync prints the sync's request counts and the test JVM's coroutine and thread dumps.** Refs [#4440](https://github.com/intellij-elixir/intellij-elixir/issues/4440).
- [#4443](https://github.com/intellij-elixir/intellij-elixir/pull/4443) [@sh41](https://github.com/sh41)
  - **Each Linux test leg compiles Elixir's own tests with that leg's Elixir and checks what the plugin resolves in them against what the compiler says, and committed files per leg count each kind of difference.** Refs [#4407](https://github.com/intellij-elixir/intellij-elixir/issues/4407).
- [#4437](https://github.com/intellij-elixir/intellij-elixir/pull/4437) [@sh41](https://github.com/sh41)
  - **The local Qodana diff-scan scripts diff against `main` fetched from the repository itself, so they no longer need a remote named `upstream`.** Fixes [#4431](https://github.com/intellij-elixir/intellij-elixir/issues/4431).
- [#4438](https://github.com/intellij-elixir/intellij-elixir/pull/4438) [@sh41](https://github.com/sh41)
  - **The unexpected-log check no longer fails a parsing test, after it has passed, on the platform's file watcher logging a missing extension point through the test's mock application.** Fixes [#4436](https://github.com/intellij-elixir/intellij-elixir/issues/4436).
- [#4434](https://github.com/intellij-elixir/intellij-elixir/pull/4434) [@sh41](https://github.com/sh41)
  - **`MixDepsSyncServiceTest` waits for the sync its own fixture starts before it seeds libraries, so it no longer fails intermittently, most often on the Windows leg.** Fixes [#4432](https://github.com/intellij-elixir/intellij-elixir/issues/4432).
- [#4424](https://github.com/intellij-elixir/intellij-elixir/pull/4424) [@sh41](https://github.com/sh41)
  - **Each test leg checks what the plugin resolves every reference, alias and definition in the resolution snapshot's fixtures to against what that leg's Elixir compiler says, and a committed file lists each one that differs.** Refs [#4408](https://github.com/intellij-elixir/intellij-elixir/issues/4408).
- [#4422](https://github.com/intellij-elixir/intellij-elixir/pull/4422) [@sh41](https://github.com/sh41)
  - **`LoadedModulesTest` probes the Elixir and OTP modules in batches, once per class, so it no longer times out on the Windows leg.** Fixes [#4421](https://github.com/intellij-elixir/intellij-elixir/issues/4421).
- [#4409](https://github.com/intellij-elixir/intellij-elixir/pull/4409) [@sh41](https://github.com/sh41)
  - **A test-side census compiles a Mix project and its dependencies under a compiler tracer and reports, by library, the macros the expander has no model for and whether each call carries a column.** Refs [#4406](https://github.com/intellij-elixir/intellij-elixir/issues/4406).
- [#4397](https://github.com/intellij-elixir/intellij-elixir/pull/4397) [@sh41](https://github.com/sh41)
  - **Tag Release uploads a pre-release to the Marketplace canary channel, so canary users no longer wait on a hand upload.**

- [#4381](https://github.com/intellij-elixir/intellij-elixir/pull/4381) [@sh41](https://github.com/sh41)
  - **The tests quote with quoter v3.2.1, whose quotes, and compiles before Elixir 1.15, no longer wait on a console that has stopped draining.** Fixes [#4378](https://github.com/intellij-elixir/intellij-elixir/issues/4378), answers [intellij-elixir-quoter#16](https://github.com/intellij-elixir/intellij-elixir-quoter/issues/16).
- [#4373](https://github.com/intellij-elixir/intellij-elixir/pull/4373) [@sh41](https://github.com/sh41)
  - **A quoter that stops finishing compiles now fails the remaining quoter tests of each test process after three deadlines instead of running for hours, and a leftover quoter from an earlier run is replaced rather than reused.** Fixes [#4367](https://github.com/intellij-elixir/intellij-elixir/issues/4367).
- [#4356](https://github.com/intellij-elixir/intellij-elixir/pull/4356) [@sh41](https://github.com/sh41)
  - **The unexpected-log check no longer fails a test run, after every test has passed, on a platform error from a project removed through a mock application.** Seen on PR #4354 in the Elixir 1.14.5 job.
- [#4351](https://github.com/intellij-elixir/intellij-elixir/pull/4351) [@sh41](https://github.com/sh41)
  - **The Quoter client now only instantiates one mailbox for its lifetime, rather than one per message** Fixes [#4156](https://github.com/intellij-elixir/intellij-elixir/issues/4156).
- [#4323](https://github.com/intellij-elixir/intellij-elixir/pull/4323) [@sh41](https://github.com/sh41)
  - **A parser test no longer leaves the wrong syntax tree factory in place for the tests after it, which made Find Usages and Rename at a HEEx component tag fail in some test runs.** Fixes [#4319](https://github.com/intellij-elixir/intellij-elixir/issues/4319).
- [#4317](https://github.com/intellij-elixir/intellij-elixir/pull/4317) [@joshuataylor](https://github.com/joshuataylor)
  - **The test IDE loads the Version Control and test runner plugins again on 2026.3 EAP 5 and later, where they were renamed `com.intellij.platform.vcs` and `com.intellij.platform.testRunner`.** `idea.load.plugins.id` matches plugin IDs only, not the alias the test runner keeps for its old ID, so `testLoadedPlugins` now lists both spellings; an ID a build lacks is ignored. Without the Version Control plugin the test IDE excluded this plugin, the failure #4193 fixed for EAP 4. Renamed in [intellij-community@85baebb](https://github.com/JetBrains/intellij-community/commit/85baebb930267473e57a90226ca1935927f565bc) (IJPL-116535).
- [#4310](https://github.com/intellij-elixir/intellij-elixir/pull/4310) [@sh41](https://github.com/sh41)
  - **Test logs no longer end with the IDE's INFO messages from shutting down each test JVM.**
- [#4275](https://github.com/intellij-elixir/intellij-elixir/pull/4275) [@sh41](https://github.com/sh41)
  - **A parser test checks that each spelling of a name, such as `:a`, `:"a"`, `:'a'` or `Elixir.Foo`, quotes as Elixir quotes it on every supported Elixir.** Fixes [#4272](https://github.com/intellij-elixir/intellij-elixir/issues/4272).
- [#4268](https://github.com/intellij-elixir/intellij-elixir/pull/4268) [@sh41](https://github.com/sh41)
  - **Each test leg checks that the committed record of what its Elixir's compiler resolves every reference in the resolution snapshot's fixtures to, what each module defines and which fixtures fail to compile is unchanged; `-PoverwriteTestData=true` regenerates it.** Fixes [#4223](https://github.com/intellij-elixir/intellij-elixir/issues/4223).
- [#4266](https://github.com/intellij-elixir/intellij-elixir/pull/4266) [@sh41](https://github.com/sh41)
  - **A committed file beside the resolution snapshot lists every reference where Find Usages or Rename disagrees with what the reference resolves to, so a change that fixes or breaks one shows up in review.** Fixes [#4224](https://github.com/intellij-elixir/intellij-elixir/issues/4224).
- [#4250](https://github.com/intellij-elixir/intellij-elixir/pull/4250) [@sh41](https://github.com/sh41)
  - **Every Linux job runs on GitHub's `ubuntu-24.04-arm` runners, where the tests use fewer runner minutes, ahead of the `ubuntu-22.04` image's retirement.**
  - **Plugin verification runs from a standalone Gradle build instead of a container action, so it runs on arm64 and can verify EAP builds.**
  - **A `LATEST-EAP-SNAPSHOT` version is resolved to one build per run, and only while an EAP or RC is newer than the latest release; `-PuseDynamicEapVersion=true` follows the same rule.**
- [#4271](https://github.com/intellij-elixir/intellij-elixir/pull/4271) [@sh41](https://github.com/sh41)
  - **Qodana no longer reports false positives from a cached project model that named another runner's Gradle files: its cache is now keyed on the architecture and the Gradle setup.**
- [#4241](https://github.com/intellij-elixir/intellij-elixir/pull/4241) [@sh41](https://github.com/sh41)
  - **`CHANGELOG.md` merges with git's default driver again: GitHub ignores `merge=union`, so the rule hid locally the conflicts pull requests showed anyway.**
  - **The `test` source set takes its JUnit 5 version from the platform's test framework instead of a pin that Dependabot could bump past it.**
- [#4238](https://github.com/intellij-elixir/intellij-elixir/pull/4238) [@sh41](https://github.com/sh41)
  - **Each test leg fails when its Elixir documents a `Kernel` or `Kernel.SpecialForms` macro that version's committed list lacks, or drops one it has, until the list is regenerated with `-PoverwriteTestData=true`.** Fixes [#4212](https://github.com/intellij-elixir/intellij-elixir/issues/4212).
- [#4239](https://github.com/intellij-elixir/intellij-elixir/pull/4239) [@sh41](https://github.com/sh41)
  - **The resolution snapshot also lists every module's definitions, with each one's name, arity, form and visibility, so a change to what a module is understood to define shows up in review.** Fixes [#4214](https://github.com/intellij-elixir/intellij-elixir/issues/4214).
- [#4229](https://github.com/intellij-elixir/intellij-elixir/pull/4229) [@sh41](https://github.com/sh41)
  - **When a committed golden such as the resolution snapshot differs on CI, the job summary shows the diff and how many lines moved.** Fixes [#4215](https://github.com/intellij-elixir/intellij-elixir/issues/4215).
- [#4220](https://github.com/intellij-elixir/intellij-elixir/pull/4220) [@sh41](https://github.com/sh41)
  - **A committed snapshot records what every reference in a set of fixtures resolves to, so a change to resolution shows up in review as a diff; `-PoverwriteTestData=true` regenerates it.** Fixes [#4213](https://github.com/intellij-elixir/intellij-elixir/issues/4213).
- [#4225](https://github.com/intellij-elixir/intellij-elixir/pull/4225) [@sh41](https://github.com/sh41)
  - **Change notes cut short to fit the plugin verifier's limit now stay under it and close every list they leave open.** Fixes [#4210](https://github.com/intellij-elixir/intellij-elixir/issues/4210).
- [#4226](https://github.com/intellij-elixir/intellij-elixir/pull/4226) [@sh41](https://github.com/sh41)
  - **Each test leg fails when a tracked function of its Elixir's expander gains or loses a clause head, until that version's committed manifest is regenerated with `-PoverwriteTestData=true`.** Fixes [#4211](https://github.com/intellij-elixir/intellij-elixir/issues/4211).
- [#4232](https://github.com/intellij-elixir/intellij-elixir/pull/4232) [@sh41](https://github.com/sh41)
  - **The tests can quote with Elixir's `columns:` and `token_metadata:` parser options, and compile code with a tracer, through the reference quoter.** Fixes [#4219](https://github.com/intellij-elixir/intellij-elixir/issues/4219).
- [#4200](https://github.com/intellij-elixir/intellij-elixir/pull/4200) [@sh41](https://github.com/sh41)
  - **On Linux and macOS the quoter build runs the resolved Elixir rather than whichever `elixir` is first on `PATH`.** Fixes [#4199](https://github.com/intellij-elixir/intellij-elixir/issues/4199).
- [#4189](https://github.com/intellij-elixir/intellij-elixir/pull/4189) [@sh41](https://github.com/sh41)
  - **`testMaxForks` caps the number of test forks, to leave room for other work, and `-PtestForks` is validated before `test` runs; a test run taken from the build cache also restores its `-PtestTimeline` file.**
- [#4183](https://github.com/intellij-elixir/intellij-elixir/pull/4183) [@sh41](https://github.com/sh41)
  - **A test that logs an error or a plugin warning, or leaves an exception uncaught, that it does not expect now fails.**
- [#4190](https://github.com/intellij-elixir/intellij-elixir/pull/4190) [@sh41](https://github.com/sh41)
  - **The Test Results comment keeps its summary table when a leg fails tens of thousands of tests, such as the code intelligence matrix; those legs are published without per-failure annotations and counted in their own rows.**
- [#4186](https://github.com/intellij-elixir/intellij-elixir/pull/4186) [@sh41](https://github.com/sh41)
  - **A light test's changes to the shared test module and project are undone after it, and a test that leaves anything else changed there fails.**
- [#4188](https://github.com/intellij-elixir/intellij-elixir/pull/4188) [@sh41](https://github.com/sh41)
  - **The SDK stdlib sweep fails for each SDK whose beams make the decompiler log a warning.**
- [#4171](https://github.com/intellij-elixir/intellij-elixir/pull/4171) [@sh41](https://github.com/sh41)
  - **The test suite runs on the JUnit Platform in parallel test JVMs sized to the machine's spare cores and memory, and no longer starts shells in real WSL distributions.**
- [#4181](https://github.com/intellij-elixir/intellij-elixir/pull/4181) [@sh41](https://github.com/sh41)
  - **Each CI leg restores only its own IDEA version's Gradle caches, instead of another's that it then rebuilt, and every job reports its runner's hardware.**
- [#4154](https://github.com/intellij-elixir/intellij-elixir/pull/4154) [@sh41](https://github.com/sh41)
  - **Changelog entries merge without conflicting, and change notes are truncated at the descriptor's character cap instead of failing the build.**
- [#4148](https://github.com/intellij-elixir/intellij-elixir/pull/4148) [@sh41](https://github.com/sh41)
  - **A pull request whose code is unchanged since its last passing run no longer re-runs the test matrix or plugin verification.**
- [#4146](https://github.com/intellij-elixir/intellij-elixir/pull/4146) [@sh41](https://github.com/sh41)
  - **The parsing tests no longer fail when the reference quoter is merely slow to answer.**
- [#4155](https://github.com/intellij-elixir/intellij-elixir/pull/4155) [@sh41](https://github.com/sh41)
  - **The SDK stdlib test suite decompiles each resolved Elixir/Erlang SDK once per CI leg instead of three times.**
- [#4163](https://github.com/intellij-elixir/intellij-elixir/pull/4163) [@sh41](https://github.com/sh41)
  - **The SDK stub-signature sweep no longer rescans every sibling definition per compared function.** Refs [#4162](https://github.com/intellij-elixir/intellij-elixir/issues/4162).
- [#4120](https://github.com/intellij-elixir/intellij-elixir/pull/4120) [@sh41](https://github.com/sh41)
  - **CI caches now skip the work they exist to skip, and the Windows test leg no longer times out saving them.**
- [#4116](https://github.com/intellij-elixir/intellij-elixir/pull/4116) [@sh41](https://github.com/sh41)
  - **Repository links in the docs and the plugin's vendor URL point at `intellij-elixir/intellij-elixir`.**
- [#4083](https://github.com/intellij-elixir/intellij-elixir/pull/4083) [@sh41](https://github.com/sh41)
  - **The tests quote with quoter
    [v3.0.0](https://github.com/intellij-elixir/intellij-elixir-quoter/tree/v3.0.0) from
    [intellij-elixir/intellij-elixir-quoter](https://github.com/intellij-elixir/intellij-elixir-quoter).**

- [#4006](https://github.com/intellij-elixir/intellij-elixir/pull/4006) [@sh41](https://github.com/sh41)
  - **CI is faster: Gradle's build and configuration caches are kept, Elixir is no longer rebuilt from
    source on the Windows leg, and the runners no longer reclaim disk space they were not short of.**
    The dependency cache stays off deliberately - it is gigabytes to save seconds.

- [#4003](https://github.com/intellij-elixir/intellij-elixir/pull/4003) [@sh41](https://github.com/sh41)
  - **Plugin verification now fails on an internal platform API usage that is not on the approved list.**

- [#3994](https://github.com/intellij-elixir/intellij-elixir/pull/3994) [@sh41](https://github.com/sh41)
  - **A pull request build's plugin artifact is now stamped with a commit that exists.**

- [#3969](https://github.com/intellij-elixir/intellij-elixir/pull/3969) [@sh41](https://github.com/sh41)
  - **The quoter daemon is now started on every test run, not just the first in a checkout.** Its files
    made `startQuoter` look up to date, but the daemon it starts is stopped again when the build ends,
    so from the second run onwards the task was skipped while its marker still reported
    `quoter.available=true` and every test that quotes failed on a PID timeout. The task is now always
    out of date and never cached.
  - **The quoter's Erlang distribution and `epmd` now bind loopback rather than every interface.** Both
    listeners bound the wildcard address despite the nodes being local, which is what made Windows
    Firewall prompt for the release's `erl.exe` and the IDE's `java.exe`, once per worktree. An `epmd`
    that is already running is used as it is; only a fresh start asks for loopback.

- [#3960](https://github.com/intellij-elixir/intellij-elixir/pull/3960) [@sh41](https://github.com/sh41)
  - **`epmd` is now started from the Erlang SDK rather than the quoter's own bundled ERTS.** A
    distributed node starts `epmd` from the ERTS of whatever release is starting, detached, so the one
    the quoter left behind ran from under `cache/` inside the checkout. On Windows a running executable
    pins its own directory, which made deleting a checkout or a git worktree fail with "Device or
    resource busy" long after the build finished. The build now starts `epmd` from the SDK first and
    passes `-start_epmd false`, falling back to the previous behaviour when no SDK `epmd` is found.

- [#3913](https://github.com/intellij-elixir/intellij-elixir/pull/3913) [@sh41](https://github.com/sh41)
  - **Quoter tests now respect the quoting rules for the Elixir version under test.** Six quoted-form
    divergences are gated on the release that introduced each, so the same fixtures pass on every
    Elixir/OTP pair CI tests.
  - **A quoter that fails to build no longer blocks the whole test suite.** Tests that require the
    quoter fail immediately with the recorded reason; all other tests run as normal.
    `-PquoterRequired=true` restores the hard stop for anyone debugging the quoter itself.
  - **CI gets the quoter cache paths from the build** (a `quoterCachePaths` task) instead of
    re-deriving them in bash, so the workflow can no longer disagree with Gradle about where the
    cache lives.
  - **The quoter builds with an explicit `MIX_ENV=prod`**, and only prod dependencies are fetched. An exported `MIX_ENV` still overrides it.

- [#3914](https://github.com/intellij-elixir/intellij-elixir/pull/3914) [@sh41](https://github.com/sh41)
  - **All Elixir/OTP test legs now pass and are required for merge.** Getting there also gated two
    more quoted-form divergences by version (1.20's `__block__` line metadata, pre-1.17 parens
    metadata) and froze copies of stdlib files that newer Elixirs deleted, so the parsing corpus no
    longer shifts underneath the tests.

- [#3916](https://github.com/intellij-elixir/intellij-elixir/pull/3916) [@sh41](https://github.com/sh41)
  - **`testUI` builds and runs again.** `kodein-di-jvm` and `kotlinx-coroutines-core-jvm` were
    silently dropped from its dependencies by an earlier commit; both are genuinely required.
  - **The released plugin now compiles against 2025.3, its declared minimum supported version**,
    instead of a newer platform - closing a gap where only the post-release Plugin Verifier check
    stood between an incompatibility and a real user's install.
  - **The shipped plugin no longer accidentally bundles its own copy of `kotlin-stdlib`.**
  - Bumped `gradle-wrapper` to 9.7.0 (with its distribution checksum now verified),
    `org.jetbrains.changelog` to 2.5.0, and migrated `com.github.ben-manes.versions` to the
    maintained `io.github.ben-manes.versions` id at 0.61.0. Dropped the unused `qodana` version
    catalog entry (`qodana.yml`'s linter tag is the only declaration now, bumped to 2026.2).

- [#3887](https://github.com/intellij-elixir/intellij-elixir/pull/3887), [#3917](https://github.com/intellij-elixir/intellij-elixir/pull/3917) [@dependabot](https://github.com/dependabot)
  - Bumped `kodein-di-jvm` to 7.33.0 and `gradle-wrapper` to 9.7.1.

## [24.0.1] - 2026-08-09

### Enhancements

- [@sh41](https://github.com/sh41)
  - **The plugin's "What's New" now shows the most recent releases instead of the whole history.**
    Each version is listed with its release date, so upgrading after skipping a few releases shows
    what you missed rather than one undifferentiated list.

### Bug Fixes

- [@sh41](https://github.com/sh41)
  - **Adding an Elixir SDK registers it again.** [#3888](https://github.com/intellij-elixir/intellij-elixir/issues/3888) -
    the SDK list stayed empty and "Elixir Facet SDK is not defined" persisted, because setting up the
    SDK's paths read the SDK table without a read lock and the resulting error aborted registration
    before the SDK reached the list.
  - **A newly added Elixir SDK is paired with the Erlang SDK you picked,** rather than whichever one
    happened to be registered first. The chosen SDK is not committed until the dialog is applied, and
    the pairing was resolved without consulting the dialog's uncommitted SDKs.
  - **The "Configure from mise" action no longer goes missing from the SDK banner.** The startup scan
    request could be dropped before its collector was listening, leaving the project with no tool
    manager scan at all.
- [#3901](https://github.com/intellij-elixir/intellij-elixir/pull/3901) - [@sh41](https://github.com/sh41)
  - **Semantic syntax highlighting now appears in decompiled `.beam` files.** Function names, types and
    the rest were being coloured by the annotators and then discarded before they reached the editor, so
    decompiled code showed only the plain lexer colours. v24.0.0 announced this as working; it was not.
  - **Opening a decompiled `.beam` file no longer reports "PsiFile's context does not match the context
    of the editor",** which reached users as an IDE error report.

### Build / CI

- [@sh41](https://github.com/sh41)
  - `CHANGELOG.md` is now in [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) format and is the
    single source of the plugin change notes, rendered by the Gradle Changelog Plugin.
    `resources/META-INF/changelog.html`, which held a separately hand-written copy, is removed - it had
    gone stale, so 24.0.0 shipped with v23.9.0 as its newest section.
  - Every pull request now needs a `CHANGELOG.md` entry, checked by `changelog.yml`: it must land under
    `## [Unreleased]`, be a list item, and use a known group. Apply the `no-changelog` label
    when there is genuinely nothing to record.
  - The Tag Release workflow validates the tag shape against the `prerelease` input, that a release is
    cut from `main`, that the tag is new and increases, and that it matches `pluginVersion`.
  - Plugin verifier reports are now uploaded whenever a verification leg fails, including on pull
    requests. Previously the upload was gated on an input that is always empty for `pull_request`, so
    the reports were unobtainable on exactly the runs that needed them and the evidence had to be dug
    out of a raw job log. Green runs still upload nothing unless a caller asks.
  - Everything scoped to an Elixir/OTP pair is now keyed on the pair: `MIX_HOME` joins `MIX_ARCHIVES`,
    and the quoter's `_build`/`deps` join both. Two OTPs for one Elixir previously shared a build tree
    and overwrote each other, and switching versions re-downloaded hex and rebar. The first build per
    pair after this change reinstalls and rebuilds once.
  - CI now covers OTP 25, and runs a decompiler sweep against OTP 28 for the first time. Two
    `beam.additional` pairs were added, `1.13.4 / 25.3.2.21` and `1.18.4 / 28.4`, chosen to cover OTP
    majors rather than Elixir minors: most of the decompiled surface is Erlang and the BEAM chunk formats
    track OTP. **OTP 25 is now a supported pair** - measured locally at 6 560 tests, 0 failures, so its
    leg is required and any later change that breaks it fails the pipeline. OTP 28 stays informational:
    its 291 failures are all pre-existing Elixir-keyed quoting cases, with no OTP-28 decompiler
    failures.
  - Switching Elixir/OTP versions now re-runs the tests. The versions reach the test JVM as environment
    variables, which Gradle could not see, so `mise use erlang@X elixir@Y` followed by `check` reported
    the *previous* pair's results - the task was up to date, and the build cache would even restore
    those results after a `cleanTest`. Both test tasks now declare the versions as inputs.
  - A transient 5xx from JetBrains' artifact CDN no longer loses a whole test leg. Gradle already treats
    repository server errors as retryable, but its default budget is three attempts over about three
    seconds; `gradle.properties` now allows eight from a 3-second doubling backoff, roughly six minutes,
    for every build - CI and local alike.
  - CI restores the Elixir quoter cache again - it never had. `actions/cache` identifies an entry by key
    *and* by a version hashed from the literal `path:` lines, and the restore and save steps listed
    different paths, so they addressed different entries under one key. Every leg missed, rebuilt its
    quoter dependencies from Hex, then failed to save against the entry an earlier run had left there -
    reported as `Unable to reserve cache`, which reads as a harmless race between legs. Both steps now
    take the path list from one place.
  - The test results comment now leads with failures on the **required** legs, the only figure that
    decides whether a pull request can merge, and reports `tests per leg` in place of a cross-leg
    union that read 12,913 for a run in which no leg ran more than 6,659.

## [24.0.0] - 2026-08-04

### Enhancements

- [#3866](https://github.com/intellij-elixir/intellij-elixir/pull/3866) - [@sh41](https://github.com/sh41)
  - **Rename (Shift+F6) now works for functions, `name:arity` pairs, modules, module attributes, types, `@callback`s, protocol functions, and atoms**, propagating across every usage site -- including keyword-key usages like `import ... only:`, `@compile inline:`, `@dialyzer`, and `defoverridable`.
  - **New navigation:** `name: arity` function references support Go-to-Declaration/Find Usages/rename; `@callback`/`@macrocallback` definitions navigate to and from their implementations; protocol functions support Find Usages to call sites; Ctrl-click on a `GenServer.call/cast` or `Process.send`/`send_after` message now jumps to the matching `handle_call`/`handle_cast`/`handle_info` clause.
  - **Type variables** (e.g. `a` in `@type box(a) :: {:box, a}` or `@spec ... when a: term()`) now support Go-to-Declaration, Find Usages, and rename, scoped to the enclosing type/spec.
  - **Decompiled `.beam` files now navigate like source.** Ctrl-click and Find Usages work from and into decompiled definitions and their call/spec sites, and semantic syntax highlighting now runs over decompiled text.
  - **Completion improvements:** function-capture names (`&map_it/0`) filtered by arity; function names inside MFA-style atom references (`{Module, :function, args}`); module-attribute references; rebound/shadowed variables and implicitly-imported `Kernel` names no longer offered twice.
  - **Two new inspections:** "Type variable used once" flags a type/spec variable referenced only once; "Unresolvable type" flags type names in specs that don't resolve to any type definition.
- [#3868](https://github.com/intellij-elixir/intellij-elixir/pull/3868) - [@sh41](https://github.com/sh41)
  - **Decompiled BEAM files now show real `@type`/`@typep`/`@opaque` definitions** instead of collapsing them all to `term()`. For example, Erlang's `:queue` now decompiles its opaque type with its real parameters and body.
  - **Map comprehension generators (`m_generate`, OTP 26+) in decompiled code now render as a proper `{key, value} <- map` pattern** instead of an unparseable expression.
- [#3873](https://github.com/intellij-elixir/intellij-elixir/pull/3873) - [@sh41](https://github.com/sh41)
  - **Small IDE (RubyMine, PyCharm, etc.) users can now configure Elixir SDKs from mise.** Tool manager support -- including the Settings -> Elixir -> Tool Managers opt-in page -- is now available in small IDEs, not just IntelliJ IDEA. When mise has an Elixir installed for a module, a **"Configure from mise"** button appears on the "SDK is not defined" editor banner and next to that module's SDK selector in Settings -> Elixir. One click creates the Elixir and Erlang SDKs and selects them for that module.
  - **Settings -> Elixir now guides SDK setup.** The page explains that SDKs are added on the SDKs / Internal Erlang SDKs child pages and links directly to them. Each module's SDK selector shows a live status line (resolved Elixir and Erlang SDK names, or what is wrong -- no SDK, invalid SDK, missing Erlang SDK), matching the status bar widget's wording. In small IDEs the page now lists **all** modules, including projects originally created in IntelliJ IDEA, which previously had no way to pick a per-module SDK in small IDEs.
- [#3856](https://github.com/intellij-elixir/intellij-elixir/pull/3856) - [@sh41](https://github.com/sh41)
  - **Mise users: the plugin now watches your mise config files and re-detects SDKs automatically.** New opt-in per-project settings page (Settings -> Elixir -> Tool Managers) controls which tool managers are active. Running `mise trust` or editing `.mise.toml` triggers a re-scan without restarting the IDE. Errors like "untrusted config" are now shown in notifications instead of silently ignored.
  - **SDK setup on project open is more reliable.** The initial SDK notification scan now waits for the IDE's internal project model to finish loading, preventing a race where newly registered SDKs could disappear moments after being added.
- [#3846](https://github.com/intellij-elixir/intellij-elixir/pull/3846) - [@sh41](https://github.com/sh41)
  - **You'll now be warned if your Elixir SDK was compiled against a different OTP version than your configured Erlang SDK.** Warnings appear in Project Structure (Additional Data panel), the status bar widget balloon, and the "Refresh All Elixir SDK Paths" summary. You can suppress the warning per-SDK if the mismatch is intentional.
- [#3845](https://github.com/intellij-elixir/intellij-elixir/pull/3845) - [@sh41](https://github.com/sh41)
  - **SDK version detection is faster and works without a working Elixir installation.** The plugin now reads the version directly from the `elixir.app` file instead of running `elixir --short-version`. SDK names show the OTP major version (e.g. `mise Elixir 1.15.7-otp-26`). Mise detection now honours `.tool-versions` and parent-directory configs via `mise ls --current`.
- [#3851](https://github.com/intellij-elixir/intellij-elixir/pull/3851) - [@sh41](https://github.com/sh41)
  - **The External Libraries tree is easier to navigate.** SDK library roots now show their OTP app name (e.g. "phoenix" instead of a raw path), and `.ex` source files appear alongside `.beam` files.
- [#3861](https://github.com/intellij-elixir/intellij-elixir/pull/3861) - [@sh41](https://github.com/sh41)
  - **Run/Debug gutter icons now work in WSL-hosted projects.** Icons indicating test status also propagate from individual `test`/`describe` blocks up to the enclosing `describe` and `defmodule`, so you can see the status of the entire group from the gutter. The plugin reads simple `test_load_filters`/`test_paths` from `mix.exs` for correct test file detection.
- [#3858](https://github.com/intellij-elixir/intellij-elixir/pull/3858) - [@sh41](https://github.com/sh41)
  - **Autocomplete now includes functions from BEAM-only (Erlang) dependencies.** Decompiled exported functions appear in unqualified completion with `/arity` tail text and a proper icon.
  - **BEAM viewer improvement (View -> Tool Windows -> BEAM Viewer):** the StrT (string table) tab now shows individual strings with their lengths and auto-sizes columns.
- [#3852](https://github.com/intellij-elixir/intellij-elixir/pull/3852) - [@sh41](https://github.com/sh41)
  - **Fewer "unknown AST node" warnings when decompiling OTP 26+ BEAM files.** Map comprehension nodes (`m_generate`, `mc`) introduced in OTP 26 are now decompiled correctly.
  - Elixir settings consolidated -- renamed "Experimental Settings" to "Elixir Settings" and moved all settings into the top-level Elixir configurable (no more separate child page).
  - Mix deps checker setting -- added an "Enable automatic Mix deps checking" toggle (default enabled) under Elixir Settings. When disabled, no deps check runs on project open or file changes. The checker also skips with a debug log when no Elixir SDK is configured, instead of showing the unhelpful "Mix deps check failed" notification.
  - Erlang SDK prompt for mise Elixir SDKs -- when adding a mise-detected Elixir SDK without an Erlang SDK registered, a chooser dialog now lists valid mise-installed Erlang SDKs (sorted newest first, broken installations filtered out). The selected Erlang SDK is registered and linked automatically.
  - Status bar widget -- when no Elixir SDK is configured, the widget popup now shows a "Detected Elixir SDKs" section listing valid mise installations. Clicking one registers the Elixir SDK, prompts for Erlang if needed, and sets it as the project SDK.
  - **Adding an Elixir SDK in Project Structure now links an Erlang SDK that is already registered**, instead of leaving the Erlang SDK unset.
- [#3843](https://github.com/intellij-elixir/intellij-elixir/pull/3843) - [@sh41](https://github.com/sh41)
  - **The New Project Wizard now configures the Elixir SDK correctly.** SDK type handling was also split into single-responsibility objects.
- [#3891](https://github.com/intellij-elixir/intellij-elixir/pull/3891) - [@makoto-developer](https://github.com/makoto-developer)
  - **README typo fixes** (`Subcription`, `referneced`, `Configuations`, `Wih`) - a first contribution, thank you!

### Bug Fixes

- [#3873](https://github.com/intellij-elixir/intellij-elixir/pull/3873) - [@sh41](https://github.com/sh41)
  - **The "Setup Elixir Module SDK" / "Setup Elixir Facet SDK" editor banner links now work in small IDEs.** They previously called a Project Structure API that is a silent no-op in RubyMine and other small IDEs; they now open the Elixir SDK settings.
  - **Settings -> Elixir -> SDKs / Internal Erlang SDKs no longer show an empty list** when SDKs exist. The shared SDK model was initialised without a project, which loads nothing from the SDK table.
  - **Removing an SDK in Settings -> Elixir -> SDKs no longer throws** and the removed SDK no longer lingers as a "ghost" entry in the per-module SDK chooser.
  - **SDKs registered outside the settings dialog (e.g. via "Configure from mise") now appear in Settings without restarting the IDE.** The settings model refreshes when the SDK table changes.
- [#3849](https://github.com/intellij-elixir/intellij-elixir/pull/3849) - [@sh41](https://github.com/sh41)
  - **Ctrl-click on `div`, `rem`, `is_nil` etc. now navigates to Elixir source instead of landing on a `.beam` file.** The resolver now sorts source results before decompiled ones.
  - **`describe`/`test` blocks resolve correctly when using `ExUnit.CaseTemplate`.** Previously these showed `?` icons in the structure view and wouldn't navigate. Now the plugin follows `use MyApp.ConnCase` chains to find the underlying `ExUnit.Case` macros.
  - **Go-to-Declaration is less noisy in multi-module projects.** Resolver scope narrowed from the entire project to the current module's dependencies, reducing false matches from unrelated modules and/or SDKs.
  - **Navigation works from VCS diff views.** Synthetic files (e.g. the diff editor) now resolve to their real on-disk counterparts.
- [#3850](https://github.com/intellij-elixir/intellij-elixir/pull/3850) - [@sh41](https://github.com/sh41)
  - **Go-to-Declaration on the `String` module (and other modules with `\u{...}` in their docs) now works.** Previously the lexer mishandled Unicode escape sequences inside `~S"""..."""` heredocs, corrupting the parse tree for the rest of the file and causing navigation to fall through to `.beam`.
- [#3839](https://github.com/intellij-elixir/intellij-elixir/pull/3839) - [@sh41](https://github.com/sh41)
  - **IDE no longer freezes when dependencies change.** The dependency sync system has been rewritten from a legacy thread-based watcher to a coroutine pipeline. Changing `mix.lock` now re-scans only the affected project root instead of all roots. Notifications show which module is affected.
- [#3848](https://github.com/intellij-elixir/intellij-elixir/pull/3848) - [@sh41](https://github.com/sh41)
  - **Dialyzer and Credo inspections now analyse the latest code.** Open documents are saved before the inspection runs, so on-disk state matches what you see in the editor.
  - **Umbrella sub-app path dependencies are now classified correctly** during mix sync (previously could appear under the wrong module).
  - **Debugger no longer risks a threading crash** when gathering SDK paths at session start.
- [#3855](https://github.com/intellij-elixir/intellij-elixir/pull/3855) - [@sh41](https://github.com/sh41)
  - **Run configurations are more stable on 2025.3+.** Internal threading contracts are now enforced on the code paths that build Mix/Elixir/IEx command lines, preventing potential crashes when launching run configs.
- [#3841](https://github.com/intellij-elixir/intellij-elixir/pull/3841) - [@sh41](https://github.com/sh41)
  - **Decompiling `.beam` files built by newer OTP no longer fails on unknown instructions.** Adds `TypedRegister` (OTP 25+) and opcodes 177-191 (OTP 25-29) to the BEAM decompiler.
- [#3837](https://github.com/intellij-elixir/intellij-elixir/pull/3837) - [@sh41](https://github.com/sh41)
  - **Elixir code blocks inside `@doc`/`@moduledoc` heredocs inject correctly.** Credo and Dialyzer also gained module guards.
- [#3844](https://github.com/intellij-elixir/intellij-elixir/pull/3844) - [@sh41](https://github.com/sh41)
  - **An Elixir SDK keeps a stable identity across restarts,** keyed on its Erlang home path rather than a derived variant name.
- [#3834](https://github.com/intellij-elixir/intellij-elixir/pull/3834) - [@joshuataylor](https://github.com/joshuataylor)
  - Rethrow `ProcessCanceledException` in spell checking `Splitter` instead of swallowing it.
  - Fix intention preview for `ConvertMatchToTypeOperation`.
- [#3835](https://github.com/intellij-elixir/intellij-elixir/pull/3835) - [@joshuataylor](https://github.com/joshuataylor)
  - `ProgressManager.checkCanceled()` added to `while` loops in `@RequiresReadLock` methods.
  - Replace `Dispatchers.EDT` with `Dispatchers.UI` in `ElixirSdkStatusWidget` (EDT holds write-intent lock unnecessarily for pure UI updates).
  - Use no-arg `AnAction` constructor in `RefreshAllElixirSdksAction` to fix DevKit inspection.

### Threading / Platform Hygiene

- *No user-visible behaviour changes. These improve long-term stability and IDE responsiveness.*
- [#3858](https://github.com/intellij-elixir/intellij-elixir/pull/3858) - [@sh41](https://github.com/sh41)
  - `@RequiresReadLock` / `@RequiresBackgroundThread` annotations added across PSI, structure view, navigation, SDK, mix, and utility layers.
  - `ProgressManager.checkCanceled()` added in large-set iteration loops (improves cancellation responsiveness during long operations).
  - Numerous deprecated-API replacements for forward compatibility with future IDE versions.
  - Shadowed extension functions renamed to avoid GrammarKit member conflicts.

### Build / CI

- *No user-visible changes. These affect contributors and CI infrastructure only.*
- [#3855](https://github.com/intellij-elixir/intellij-elixir/pull/3855) - [@sh41](https://github.com/sh41)
  - GitHub Actions now summarizes the first ≤10 failed tests in the job summary.
  - Reverted to upstream `setup-beam` action (win25 runner issues resolved upstream).
- [#3850](https://github.com/intellij-elixir/intellij-elixir/pull/3850), [#3845](https://github.com/intellij-elixir/intellij-elixir/pull/3845) - [@sh41](https://github.com/sh41)
  - CONTRIBUTING.md: corrected JFlex regeneration instructions; `ElixirFlexLexer.java` moved from `src/` to `gen/`; documented 253 API constraints for debugger and terminal console.
- [#3863](https://github.com/intellij-elixir/intellij-elixir/pull/3863) - [@sh41](https://github.com/sh41)
  - Plugin artifact uploaded unpacked so downloading from GitHub Actions produces a ready-to-install zip without double-wrapping.
- [#3879](https://github.com/intellij-elixir/intellij-elixir/pull/3879) - [@sh41](https://github.com/sh41)
  - Consolidated internal usage of `JpsProjectLoadingManager` (SDK-sync API) to a single, documented call site.
- [#3877](https://github.com/intellij-elixir/intellij-elixir/pull/3877), [#3878](https://github.com/intellij-elixir/intellij-elixir/pull/3878) - [@joshuataylor](https://github.com/joshuataylor)
  - Verified compatibility against IntelliJ IDEA 2026.2 EAP (262.8665.258); dependencies pinned to bundled platform versions.
- [#3875](https://github.com/intellij-elixir/intellij-elixir/pull/3875) - [@sh41](https://github.com/sh41)
  - CI test results now published via `workflow_run` instead of the same-run job.
- [#3874](https://github.com/intellij-elixir/intellij-elixir/pull/3874), [#3864](https://github.com/intellij-elixir/intellij-elixir/pull/3864) - [@sh41](https://github.com/sh41)
  - Routine dependency bumps, including `org.jetbrains.qodana` to 2026.1.3.
- [#3882](https://github.com/intellij-elixir/intellij-elixir/pull/3882) - [@sh41](https://github.com/sh41)
  - Plugin verifier: explicitly declare the dependency on `intellij.testRunner.plugin` so verification doesn't fail on its absence.
- [#3847](https://github.com/intellij-elixir/intellij-elixir/pull/3847) - [@joshuataylor](https://github.com/joshuataylor)
  - `vendorName` and copyright headers updated to the maintainer's current name.
- [#3854](https://github.com/intellij-elixir/intellij-elixir/pull/3854) - [@joshuataylor](https://github.com/joshuataylor)
  - Canary releases built by a single workflow.
- [#3862](https://github.com/intellij-elixir/intellij-elixir/pull/3862) - [@sh41](https://github.com/sh41)
  - Dependency and Gradle bumps; added the `dependencyUpdates` task plugin.
- [#3884](https://github.com/intellij-elixir/intellij-elixir/pull/3884) - [@sh41](https://github.com/sh41)
  - `setup-env` defaults to the minimum supported platform (2025.3.6).
- [#3886](https://github.com/intellij-elixir/intellij-elixir/pull/3886) - [@dependabot](https://github.com/dependabot)
  - Bump `actions/checkout` from 7.0.0 to 7.0.1.
- [#3890](https://github.com/intellij-elixir/intellij-elixir/pull/3890) - [@joshuataylor](https://github.com/joshuataylor)
  - Worked around a `publish-unit-test-result-action` failure.
- [#3895](https://github.com/intellij-elixir/intellij-elixir/pull/3895) - [@sh41](https://github.com/sh41)
  - Test Results checks no longer fail the run when tests fail.

## [23.8.2] - 2026-05-16

### Enhancements

- [#3821](https://github.com/intellij-elixir/intellij-elixir/pull/3821) - [@sh41](https://github.com/sh41)
  - MFA tuple reference resolution: Go-to-Declaration, Find Usages, and hover documentation now work on `:function` atoms inside `{Module, :function, arity}` MFA tuples. Covers Supervisor child specs, `@doc delegate_to:` attributes, and general MFA references throughout Elixir code.
  - Supports both Elixir modules (`{Enum, :map, 2}`) and Erlang modules (`{:math, :sqrt, 1}`). Arity can be an integer literal, an args list (`[arg1, arg2]`), or a dynamic expression/wildcard (resolves with `isValidResult=false` for navigation support without error highlighting).
  - New `UnresolvableModuleQualifier` inspection (`enabledByDefault=true`, error level) flags unresolvable module qualifiers in qualified calls. Highlights the qualifier itself, not the entire call expression.
  - False-positive guards: dynamic qualifiers (module attributes, variables, function call results, bracket access, chained calls), injected doc code fragments (`@doc`/`@moduledoc` heredocs), non-source roots, Phoenix `Router.Helpers` (verifies parent Router module exists, handles both FQN and aliased forms), and opaque `use` calls where `__using__/1` macro cannot be traced (e.g. `ExUnit.CaseTemplate`).
  - Module and alias resolution now prefers a module's Elixir source over its decompiled `.beam`.

### Bug Fixes

- [#3832](https://github.com/intellij-elixir/intellij-elixir/pull/3832), [#3831](https://github.com/intellij-elixir/intellij-elixir/pull/3831) - [@joshuataylor](https://github.com/joshuataylor)
  - The IDE no longer crashes or freezes on 2025.2+ during bulk decompilation, project import, dependency scanning, reference search, Credo and Dialyzer runs, or status-bar SDK updates. Project-model and PSI access from background threads now takes a read lock, and the Dialyzer inspection no longer holds it while waiting for the external process.
  - Downgraded non-critical decompiler/documentation-provider errors from `Logger.error()` to `logger.warn()`. `Logger.error()` creates a `Throwable` and shows an IDE error notification in internal mode -- too noisy for situations where code simply doesn't recognise an element (unknown Erlang AST nodes from newer OTP versions, missing decompiled functions, unhandled element types).

### Threading / Platform Hygiene

- [#3833](https://github.com/intellij-elixir/intellij-elixir/pull/3833) - [@joshuataylor](https://github.com/joshuataylor)
  - Added `@RequiresReadLock` annotations to PSI-accessing methods across 10 files (`CallDefinitionClause`, `Definition`, `Implementation`, `Module`, `Protocol`, `ElixirPsiImplUtil`, `PsiElementImpl`, `PsiNamedElementImpl`, `CallImpl`, `CanonicallyNamedImpl`). Enables the `ThreadingConcurrency` inspection to statically detect callers that don't hold the read lock.

### Build / CI

- [#3822](https://github.com/intellij-elixir/intellij-elixir/pull/3822) - [@sh41](https://github.com/sh41)
  - Moved 108 hand-written `.kt`/`.java` files from `gen/` to `src/` -- these files were vulnerable to silent overwrite by parser regeneration. Regenerating `gen/` previously clobbered them with GrammarKit stubs, causing `StackOverflowError` at runtime when hand-written interface names matched BNF rule names (visitor generates self-recursive methods).
  - Renamed 3 PSI interfaces to avoid GrammarKit visitor collisions: `Heredoc` -> `HeredocLiteral`, `HeredocLine` -> `HeredocLineable`, `SigilHeredoc` -> `SigilHeredocLiteral`.
  - Consolidated ambiguous `ElixirPsiImplUtil` overloads (`processDeclarations`, `getNameIdentifier`, `getReference`) using Java 21 pattern matching switch expressions so that hand edits are no longer needed in generated files after parser regeneration.
  - Marked `gen/` as generated sources in Gradle (`idea.module.generatedSourceDirs`) to suppress inspections on GrammarKit-generated PSI classes.
  - `CONTRIBUTING.md` updated with comprehensive GrammarKit usage conventions: rule names vs interface names, visitor collision avoidance, `extends`/`mixin`/`fake` rules, `ElixirPsiImplUtil` method resolution and ambiguity pitfalls, source layout (`gen/` vs `src/`), CRLF conversion, and testing workflow after BNF changes.
- [#3830](https://github.com/intellij-elixir/intellij-elixir/pull/3830) - [@joshuataylor](https://github.com/joshuataylor)
  - Bumped IntelliJ 2026.1.x target to 2026.1.2.
- [#3832](https://github.com/intellij-elixir/intellij-elixir/pull/3832) - [@joshuataylor](https://github.com/joshuataylor)
  - Bumped Gradle to 9.5.1.
  - Bumped intellij-platform plugin to 2.16.0.
- [#3831](https://github.com/intellij-elixir/intellij-elixir/pull/3831) - [@joshuataylor](https://github.com/joshuataylor)
  - Bumped JetBrains JDK to `jetbrains-21.0.10-b1163.110`.

## [23.5.0] - 2026-05-15

### Enhancements

- [#3817](https://github.com/intellij-elixir/intellij-elixir/pull/3817) - [@sh41](https://github.com/sh41)
  - All Elixir settings panels (Credo, Dialyzer, SDKs, Experimental Settings) grouped under a single "Elixir" parent configurable in both full IDEs and small IDEs (RubyMine, PyCharm, etc.). Dropped redundant "Elixir" prefixes from child panel display names.
  - Settings search indexing via `ElixirSearchableOptionContributor` -- typing "credo", "dialyzer", "elixir", or "liveview" in the Settings search box now surfaces the relevant Elixir settings pages.
  - Credo inspection -- umbrella project support: `resolveCredoWorkingDirectory` walks up from `apps/<app>` content roots to the umbrella root so Credo runs once per umbrella root instead of once per app. Working directories deduplicated by ancestor path.
  - Credo inspection -- execution failure surfacing: failures (missing SDK, missing Credo dependency, compilation errors) now appear as inspection problems on `mix.exs` and as aggregated IDE notifications, instead of being silently dropped.
  - Credo inspection -- partial result preservation: when a Credo run emits some findings before hitting a fatal error, the findings are kept and a warning notification is shown alongside them.
  - Credo inspection -- a finding with an unusual location no longer aborts the run: line-and-column, line-only and file-level findings are all handled, and an invalid path is skipped rather than failing the inspection.
  - Credo inspection -- findings no longer report as an execution failure; a lint-level exit code is expected, not an error.

### Bug Fixes

- [#3817](https://github.com/intellij-elixir/intellij-elixir/pull/3817) - [@sh41](https://github.com/sh41)
  - Credo inspection -- the editor no longer stalls while a run reports its findings, under 2025.3+ writer-preference locking. Partially fixes [#3790](https://github.com/intellij-elixir/intellij-elixir/issues/3790).
  - Credo "Configure credo" notification link opens the Credo settings page again -- it still pointed at the old Editor > Inspections > Errors location after the settings moved under Elixir.
  - Credo and Dialyzer configurable IDs (`"Credo"`, `"Dialyzer"`) collided with display names -- separated into distinct `language.elixir.credo` / `language.elixir.dialyzer` IDs.

## [23.4.0] - 2026-05-15

### Enhancements

- [#3820](https://github.com/intellij-elixir/intellij-elixir/pull/3820) - [@sh41](https://github.com/sh41)
  - Status bar SDK widget -- module SDK inconsistency detection: detects dangling SDK references (module `.iml` references an SDK name that no longer exists in the JDK table, e.g. project cloned between WSL distributions) and SDK mismatches (module uses a different SDK than the project SDK). Notifications fire reactively with deduplication and include specific navigation instructions.
  - Status bar SDK widget -- folder mark validation: detects misconfigured source/test/excluded folder marks on Mix project modules. Uses debounced `rootsChanged()` via `MutableSharedFlow` + 2-second debounce to prevent thrashing during bulk operations. Tracks active notifications and expires them when the issue resolves.
  - "Reconfigure Elixir Module Setup" action (`ReconfigureModuleSetupAction`): additively applies canonical folder marks and fixes dangling/mismatched SDK entries. Preserves user-customised source roots, skips non-existent directories and non-Elixir modules. Available via Tools menu and status bar widget popup.
  - `CANONICAL_FOLDER_MARKS` unification: New Project Wizard-created projects now get the full mark set (`lib/`, `web/`, `spec/`, `test/`, plus 7 exclusions). Previously NPW projects missed `spec/` (ESpec), `web/` (pre-Phoenix 1.3), and all exclusions.
  - `ProjectModuleSetupValidator`: inspects every Mix module's content entries against canonical marks and returns a list of discrepancies.
  - Module type utilities: `isElixirModule()` and `getMixContentRoots()` helpers in `ModuleExtensions.kt`.
  - `isSmallIde` detection fix: `ApplicationInfo` product codes instead of class detection (class detection broke in 2026.1).

### Bug Fixes

- [#3820](https://github.com/intellij-elixir/intellij-elixir/pull/3820) - [@sh41](https://github.com/sh41)
  - "Run Mix ExUnit" context menu missing on test directories containing non-matching `.ex` files in subdirectories: `containsFileWithSuffix` recursive directory walker returned `false` (stop) on non-matching `ElixirFile` instead of `true` (continue), and the `PsiDirectory` branch propagated that premature stop. Renamed `Finder.kt` -> `ContainsFileWithSuffix.kt`. Fixes [#3804](https://github.com/intellij-elixir/intellij-elixir/issues/3804).
  - Replaced deprecated `SystemUtils.isWindows`/`isMac` (Apache Commons) with IntelliJ `SystemInfo`/`OS` utilities across the codebase.
  - Replaced `commons-lang NotImplementedException` with `UnsupportedOperationException` across all uses.
  - Replaced deprecated `SimpleConfigurable.create(Getter)` with `Supplier` overload.
  - `detectSdkVersion` EDT guard: guarded with `runWithModalProgressBlocking` to prevent blocking on the EDT. Possibly addresses [#2980](https://github.com/intellij-elixir/intellij-elixir/issues/2980).

## [23.3.0] - 2026-05-15

### Enhancements

- [#3819](https://github.com/intellij-elixir/intellij-elixir/pull/3819) - [@sh41](https://github.com/sh41)
  - Erlang external documentation support: parse external `.chunk` files (`<app>/doc/chunks/<module>.chunk`) and normalise doc payload across binary, charlist, and structured-term (`application/erlang+html`) variants. Covers OTP 23, 26, and 27 packaging layouts. BEAM decompilation now loads external chunk docs into generated mirror source.
  - Erlang module resolution via atom qualifier syntax: `:math.sqrt(2)`, `:ets.lookup(table, key)` and similar calls now resolve correctly. `maybeModularNameToModulars()` widened from `Set<Call>` to `Set<PsiNamedElement>` to include BEAM-decompiled `ModuleImpl` instances. Unblocks Go-to-Declaration, Find Usages, and autocomplete for all Erlang modules used with atom qualifier syntax.
  - Syntax highlighting in Quick Documentation code blocks: registered `CodeBlockHtmlProvider` and `CodeFenceHtmlProvider` in `MarkdownFlavourDescriptor`. Indented code blocks default to Elixir; fenced blocks dispatch by language hint with Elixir fallback. `RenderedDocCodeBlockRenderer` applies semantic overlays for alias, function call, macro call, and declaration styling.
  - Erlang atom hover resolution: atom targets routed explicitly in documentation lookup with richer function head presentation using metadata-derived spec signatures.
  - `isDocumentationHost` consolidated into single source of truth in `PsiLanguageInjectionHost`, used by both the injection host and the markdown `Injector`.

### Bug Fixes

- [#3819](https://github.com/intellij-elixir/intellij-elixir/pull/3819) - [@sh41](https://github.com/sh41)
  - Quick Documentation (hover/Ctrl+Q) for qualified function calls like `Enum.map(list, fun)` and `GenServer.call(pid, msg)` -- previously showed no docs or fell back to module doc. Four root causes fixed: `ElixirRelativeIdentifier` not forwarded in `getCustomDocumentationElement`; `singleOrNull` returning `null` for multi-clause resolutions (replaced with `firstOrNull`); `filterIsInstance<Call>()` dropping `CallDefinitionImpl` from BEAM-only modules; arity-relaxed fallback not filtering by exact function name. Fixes [#3636](https://github.com/intellij-elixir/intellij-elixir/issues/3636).
  - Hover docs for BEAM macros with default arguments (e.g. `Logger.info("hello")`): added `Docs.documentedByNameFallback()` that searches the name's `TreeMap` for the nearest arity. `BeamDocsHelper` now dispatches by `Definition` kind (function vs macro). Possibly addresses [#3650](https://github.com/intellij-elixir/intellij-elixir/issues/3650), [#3553](https://github.com/intellij-elixir/intellij-elixir/issues/3553), [#3552](https://github.com/intellij-elixir/intellij-elixir/issues/3552), [#3324](https://github.com/intellij-elixir/intellij-elixir/issues/3324), [#3468](https://github.com/intellij-elixir/intellij-elixir/issues/3468), [#2691](https://github.com/intellij-elixir/intellij-elixir/issues/2691).
  - Red parser-error squiggles in Elixir code blocks injected into `@doc`/`@moduledoc`/`@typedoc` heredocs suppressed via `DocCodeBlockHighlightErrorFilter` -- documentation snippets are inherently partial and should not show errors.
  - `@delegate_to` doc attributes no longer trigger "Do not know whether to inject Markdown" error log entries.
  - `do`/`end`/`fn` keywords in injected doc code blocks now styled correctly via a new `Keyword` annotator scoped to injected fragments.
  - Erroneous `startInjecting(MarkdownLanguage.INSTANCE)` removed from `injectElixirInCodeBlocksInQuote` -- the function injects Elixir into indented code blocks; starting a competing Markdown injection was incorrect.

## [23.2.0] - 2026-05-15

### Enhancements

- [#3818](https://github.com/intellij-elixir/intellij-elixir/pull/3818) - [@sh41](https://github.com/sh41)
  - Code completion deduplication: multi-clause functions (e.g. `Enum.map_every` with 5 clauses) now appear once in completion results instead of once per clause head. Shared `PreferFunctionHead` logic selects bare function heads over implementation clauses.
  - Parameter info deduplication: parameter hints grouped by `(name, arity)` -- separate arities still show distinct hints, but multiple clauses of the same arity no longer produce duplicate entries.
  - Completion prefers source-defined modulars over BEAM stubs when both are available, eliminating duplicate completion entries.
  - Transitive alias resolution: when stub-index lookup finds nothing for a module name that is itself a `QualifiableAlias`, resolution now follows alias chains transitively. Possibly addresses [#1806](https://github.com/intellij-elixir/intellij-elixir/issues/1806).
  - `DefinitionsScopedSearch` cancellation: added `ProgressManager.checkCanceled()` at loop boundaries and honour `Processor.process()` return value for early-exit, preventing hangs during large-project searches.

### Bug Fixes

- [#3818](https://github.com/intellij-elixir/intellij-elixir/pull/3818) - [@sh41](https://github.com/sh41)
  - **Breaking change**: removed `nameArityInAnyModule` global fallback from resolver. Previously, when `resolveInScope` found no results, the resolver fell back to a global stub-index search returning every function with a matching name from every module (all marked `validResult=false`). This polluted parameter hints with unrelated modules (e.g. hovering `Enum.map()` showed hints from `Stream.Reducers`, `Ecto`, `Phoenix`), caused Go-to-Definition to navigate to wrong-module definitions, and filled the resolution cache with irrelevant results. Calls that were previously "resolved" to functions in unrelated modules will now correctly appear as unresolved references.
  - Infinite loop in `UnaliasedName.up` when resolving `QualifiedMultipleAliases` -- function overload ordering caused mutual recursion.
  - Infinite recursion and NPE prevention in PSI resolve/tree-walk paths via `RecursionManager.doPreventingRecursion()` and null-safe `VISITED_ELEMENT_SET` access in `ResolveState`.
  - `@spec` line marker grouping checked arity equality before name equality -- specs for different functions with the same arity were incorrectly grouped together.
  - Gutter icons anchored to leaf `PsiElement`s per the `LineMarkerProvider` contract. Non-leaf elements caused markers to blink or appear in wrong positions after edits.
  - Removed redundant `computeReadAction`/`runReadAction` wrappers from `CallImpl` getters (`functionName`, `moduleName`, `resolvedPrimaryArity`) and `PsiNamedElementImpl` name getters. These trivial PSI reads were called from paths already holding a read lock; under 2025.3+ writer-preference locking, re-acquiring blocks the EDT when a write action is pending. Partially fixes [#3790](https://github.com/intellij-elixir/intellij-elixir/issues/3790).
  - `Elixir.` prefix stripping for module name resolution -- stub index stores names without the prefix, so `Elixir.Enum` lookups now match correctly.

## [23.1.0] - 2026-05-15

### Enhancements

- [#3816](https://github.com/intellij-elixir/intellij-elixir/pull/3816) - [@sh41](https://github.com/sh41)
  - Project-scoped coroutine service (`ElixirCoroutineService`) with `supervisedChildScope` for structured, lifecycle-bound concurrency across plugin subsystems.
  - Debugger runtime (Process, Node, MailBox) migrated from unmanaged `executeOnPooledThread` to structured coroutine scopes with cooperative cancellation via `ensureActive()`. Clean `CancellationException` handling prevents false error reports on shutdown.
  - Serialised node-facing debugger operations on a dedicated single-lane `nodeDispatcher`, preventing concurrent BEAM RPC/network calls and preserving operation ordering.
  - WSL debugger source resolution: when a BEAM-reported source path is Linux-style and doesn't resolve locally, converts to Windows UNC via WSL compat and retries. Applied to breakpoint hit navigation, stack frame source mapping, and failed-breakpoint presentation. WSL distribution cached on the debugger process to avoid repeated lookups.
  - `mix format` integration replaced: removed legacy `MixFormatExternalFormatProcessor`, added `MixFormatFormattingService` using `AsyncDocumentFormattingService`. Improved stderr parsing, notification rendering, and error offset navigation.
  - CLI ANSI toggle: added `ansi` parameter to control ANSI escape codes in subprocess output. Disabled for formatter subprocess to keep parsing deterministic.
  - Breakpoint availability hot-path optimisation: added `isInsideModule()` for cheap boolean module-boundary checks, avoiding full module-name assembly. `getModuleName()` traversal now stops at file boundaries to avoid directory traversal.
  - SDK setup modernisation: replaced hand-rolled `invokeAndWait` + boolean-flag pattern in `SdkRegistrar` with `edtWriteAction {}`. `registerOrUpdateErlangSdk` / `registerOrUpdateElixirSdk` are now suspend funs. Replaced `ProgressManager.runProcessWithProgressSynchronously` in `erlang/Type.setupSdkPaths` with `runWithModalProgressBlocking + withContext(Dispatchers.IO)`.
  - Removed unnecessary environment picker complexity from dependent SDK creation flow.
  - Removed blocking pooled-thread wrappers from SDK lookup; tightened read-action/background boundaries.

### Bug Fixes

- [#3816](https://github.com/intellij-elixir/intellij-elixir/pull/3816) - [@sh41](https://github.com/sh41)
  - Debugger node network calls dispatched off EDT via serial `nodeDispatcher`, fixing EDT blocking during debug sessions.
  - VFS blocking read in debugger breakpoint availability checks -- `getModuleName()` directory traversal triggered blocking disk reads on the VFS, now stops at file boundaries. Partially fixes [#3790](https://github.com/intellij-elixir/intellij-elixir/issues/3790).
  - WSL Linux paths not resolving for debugger source navigation -- breakpoint hits, stack frames, and failed-breakpoint messages now resolve correctly when the BEAM reports Linux-style paths on Windows.
  - Erlang SDK `detectSdkVersion` EDT path guarded with `runWithModalProgressBlocking` to prevent unguarded EDT blocking.
  - Debugger deprecation warning and unused variable warning resolved.

## [23.0.7] - 2026-05-15

### Enhancements

- [#3815](https://github.com/intellij-elixir/intellij-elixir/pull/3815) - [@sh41](https://github.com/sh41)
  - Unicode identifier and atom support in the JFlex lexer -- Elixir supports Unicode identifiers (e.g. `def ΦΤ§ do`) and bare Unicode atoms (e.g. `:ΦΤ§`), but the lexer only recognised ASCII characters. Added Unicode letter/digit support using JFlex POSIX character classes.
  - Erlang private functions now decompiled as `defp` instead of `def`, using the BEAM export table to classify functions.
  - Strip `-type`/`-opaque` prefix from Erlang type signatures, mapping to `@typep`/`@opaque`.
  - `Elixir.` prefix stripping for uniform module name resolution -- `Enum.map()` and `Elixir.Enum.map()` now resolve consistently.
  - Type rendering: replaced a `TODO()` crash in `appendTypes()` with actual BEAM doc-chunk signature rendering.
  - Non-blocking bulk decompilation: moved bulk decompile scan off the EDT with run-scoped log deduplication to prevent log floods during library indexing.
  - Improved parse error diagnostics: error reports now include the parser error description and failing source line, with top-10 unique error pattern summary in the bulk-decompile run log.

### Bug Fixes

- [#3815](https://github.com/intellij-elixir/intellij-elixir/pull/3815) - [@sh41](https://github.com/sh41)
  - FD leak fix (WSL/IJent): `InputStream` opened per BEAM file was never closed; after ~20K sequential reads during bulk decompilation, IJent exhausted its vsock FD limit, crashed the gRPC connection, and froze the IDE. Wrapped in `use {}` to release FDs immediately. Fixes [#3613](https://github.com/intellij-elixir/intellij-elixir/issues/3613).
  - Parenthesise block expressions (`case`/`if`/`try`) and nested binary literals inside binary element type specs -- previously emitted unparseable Elixir. Fixes [#3554](https://github.com/intellij-elixir/intellij-elixir/issues/3554), [#3555](https://github.com/intellij-elixir/intellij-elixir/issues/3555).
  - Space after word-based unary operators (`not` etc.) to prevent keyword-argument misparse. Fixes [#3556](https://github.com/intellij-elixir/intellij-elixir/issues/3556).
  - Sanitise Erlang compiler-generated variable names (e.g. `f@_1`) containing `@` -- invalid in Elixir identifiers -- replacing with `_`. Fixes [#3557](https://github.com/intellij-elixir/intellij-elixir/issues/3557).
  - Escape interpolation markers (`#{`) in decompiled atom and string values. Fixes [#3519](https://github.com/intellij-elixir/intellij-elixir/issues/3519).
  - Strip `\r` from BEAM documentation chunk strings before inserting into IntelliJ `Document`. Fixes [#3433](https://github.com/intellij-elixir/intellij-elixir/issues/3433).
  - Handle `:elixir_erl` Dbgi metadata value `:none` (modules compiled with `debug_info: false`) gracefully instead of logging SEVERE errors. Fixes [#3454](https://github.com/intellij-elixir/intellij-elixir/issues/3454).
  - Escape `\u{...}` sequences in decompiled doc strings to prevent Elixir misinterpreting them as Unicode code-point escapes -- was silently breaking the entire `String` module mirror mapping. Fixes [#3412](https://github.com/intellij-elixir/intellij-elixir/issues/3412).
  - Emit `def` prefix on overridden `__struct__/1` signatures so PSI mirror mapping resolves arity-1 struct functions. Fixes [#3596](https://github.com/intellij-elixir/intellij-elixir/issues/3596).
  - Handle Erlang wildcard variable `_` in `record_field` -- eliminates ~100 SEVERE log entries per bulk decompile run. Fixes [#3403](https://github.com/intellij-elixir/intellij-elixir/issues/3403).
  - Fix backslash escaping order: escape `\` before `'` in Erlang charlist rendering. Fixes [#3234](https://github.com/intellij-elixir/intellij-elixir/issues/3234).
  - Add `not` to reserved variable keywords. Fixes [#2825](https://github.com/intellij-elixir/intellij-elixir/issues/2825).
  - Emit `()` for zero-argument anonymous function clauses. Fixes [#2916](https://github.com/intellij-elixir/intellij-elixir/issues/2916).
  - Emit source expression for empty map update associations. Fixes [#2745](https://github.com/intellij-elixir/intellij-elixir/issues/2745).
  - Propagate `doBlock` flag through match expressions in comprehension generators. Fixes [#2907](https://github.com/intellij-elixir/intellij-elixir/issues/2907), [#2908](https://github.com/intellij-elixir/intellij-elixir/issues/2908).
  - Parenthesise nested bitstring generator expressions and wrap non-literal binary element sizes in `size()`. Fixes [#3469](https://github.com/intellij-elixir/intellij-elixir/issues/3469), [#3423](https://github.com/intellij-elixir/intellij-elixir/issues/3423).
  - Render non-integer binary element type specifier values. Fixes [#3240](https://github.com/intellij-elixir/intellij-elixir/issues/3240).
  - Validate alias shape for `Elixir.`-prefixed atoms, falling back to quoted atom form for invalid names. Fixes [#3197](https://github.com/intellij-elixir/intellij-elixir/issues/3197), [#3206](https://github.com/intellij-elixir/intellij-elixir/issues/3206).
  - Indexing deadlock prevention: `Cache.from(FileContent)` now uses `Beam.from(fileContent)` instead of reopening `VirtualFile.inputStream` on cache misses. Fixes [#2544](https://github.com/intellij-elixir/intellij-elixir/issues/2544), [#2333](https://github.com/intellij-elixir/intellij-elixir/issues/2333).
  - Escape backslashes in quoted strings. Fixes [#2728](https://github.com/intellij-elixir/intellij-elixir/issues/2728), [#2635](https://github.com/intellij-elixir/intellij-elixir/issues/2635).
  - Fix decompilation of modules with `Elixir.`-prefixed atoms that contain `do`-`end` operands causing parse cascades. Fixes [#778](https://github.com/intellij-elixir/intellij-elixir/issues/778), [#2769](https://github.com/intellij-elixir/intellij-elixir/issues/2769), [#3420](https://github.com/intellij-elixir/intellij-elixir/issues/3420).

## [23.0.6] - 2026-05-14

### Enhancements

- [#3814](https://github.com/intellij-elixir/intellij-elixir/pull/3814) - [@sh41](https://github.com/sh41)
  - 2026.2 compatibility: use deprecated `selectSdkHome` 2-arg form in SDK setup to compile against both 261 and 262 API. **Note**: On WSL, the SDK file chooser now opens at the user home directory instead of the WSL distribution root. This will be restored when 261 support is dropped.

### Bug Fixes

- [#3814](https://github.com/intellij-elixir/intellij-elixir/pull/3814) - [@sh41](https://github.com/sh41)
  - Fix unreachable `?: "IU"` fallback for `platformType` Gradle property -- `get()` throws on missing properties, so the elvis operator was dead code. Now uses `getOrElse("IU")`.

### Build / CI

- [#3814](https://github.com/intellij-elixir/intellij-elixir/pull/3814) - [@sh41](https://github.com/sh41)
  - CI matrix updated to `windows-2025` runners. IDEA EAP version pinned to `261.24374.34` (Java 25 incompatibility with `LATEST-EAP-SNAPSHOT`).
  - Plugin verifier pinned to 1.384 with markdown/HTML/plain report formats and clickable report output.

## [23.0.5] - 2026-04-28

### Bug Fixes

- Fixed Umbrella project import crash when root folder and child app share the same name (e.g., `emqx/` root with `apps/emqx/` child). The quick import path (`File` -> `Open` on `mix.exs`) bypassed the wizard's duplicate detection, causing `ModuleWithNameAlreadyExists`. Module names are now disambiguated using the relative path (e.g., `emqx` for the root, `emqx-apps-emqx` for the child). - [@joshuataylor](https://github.com/joshuataylor), (Thanks to [@JiaRG](https://github.com/JiaRG) for the thorough and reproducible bug report and excellent example umbrella project!)

## [23.0.4] - 2026-04-26

### Enhancements

- 2026.1 compatibility: remove deprecated `OpenProjectTask.copy()` call in `DirectoryConfigurator`. - [@joshuataylor](https://github.com/joshuataylor)
- 2026.1 compatibility: use `ActionUtil.performAction()` instead of directly invoking `@OverrideOnly` method in `InstallMixDependenciesAction`. - [@joshuataylor](https://github.com/joshuataylor)
- Remove internal API usage: replace `DiagnosticBundle`, `AbstractMessage`, and `PlatformUtils` with public alternatives for plugin verification compatibility. - [@joshuataylor](https://github.com/joshuataylor)

### Build / CI

- Bump Gradle from 9.3.1 to 9.4.1. - [@joshuataylor](https://github.com/joshuataylor)
- Bump kotlinx-coroutines from 1.9.0 to 1.10.2. - [@joshuataylor](https://github.com/joshuataylor)
- Bump gradle-download from 5.6.0 to 5.7.0. - [@joshuataylor](https://github.com/joshuataylor)
- Bump intellij-platform from 2.12.0 to 2.15.0. - [@joshuataylor](https://github.com/joshuataylor)
- Bump Kotlin to 2.3.21. - [@joshuataylor](https://github.com/joshuataylor)

## [23.0.3] - 2026-04-26

### Bug Fixes

- [#3806](https://github.com/intellij-elixir/intellij-elixir/pull/3806) - [@sh41](https://github.com/sh41)
  - Fix indexing deadlock by reading BEAM files from `FileContent` instead of reopening `VirtualFile` input stream. Avoids deadlock on WSL/IJ environments during annotation and highlighting passes.
- [#3807](https://github.com/intellij-elixir/intellij-elixir/pull/3807) - [@sh41](https://github.com/sh41)
  - Remove stale library roots on dependency re-sync, fixing libraries XML files getting updated with redundant data endlessly. Fixes [#3804](https://github.com/intellij-elixir/intellij-elixir/issues/3804).

## [23.0.2] - 2026-04-17

### Enhancements

- [#3763](https://github.com/intellij-elixir/intellij-elixir/pull/3763) - [@sh41](https://github.com/sh41)
  - JPS plugin refactor: fix JPS builder classpath (broken since September 2024), move `HomePath` into IDE module, persist Elixir SDK derived data (`mix-home`, `wsl-unc-path`) with a `data-version` marker and migration, and separate JPS builder from shared modules.
- [#3792](https://github.com/intellij-elixir/intellij-elixir/pull/3792) - [@sh41](https://github.com/sh41)
  - Mix deps tooling: dedicated `mix deps` status parsing, deps checker service with debounced notifications and install action, SDK creation/registration flow with explicit Erlang dependency wiring, and Mise plugin integration for auto-install/configure of Elixir/Erlang SDKs.
  - Non-blocking write actions in UI and formatter to avoid background/EDT exceptions.
  - Hardened CLI argument construction across Mix/IEx/ESpec/ExUnit configurations.
  - WSL path canonicalization and env var handling improvements.
  - 2026.1 compatibility: ignore `ExperimentalPsiDummyBlock` type in `ElixirDocumentationProvider`.
- [#3791](https://github.com/intellij-elixir/intellij-elixir/pull/3791) - [@soomtong](https://github.com/soomtong)
  - Update New Project Wizard to use the new `LanguageGeneratorNewProjectWizard` API with Elixir icon display.
- OTP 28 support: handle `AtU8` atom tables and stubless BEAM fallback. - [@sh41](https://github.com/sh41)
- Handle `@moduledoc`-style `ElixirMatchedAtOperation` in markdown injection. - [@sh41](https://github.com/sh41)
- Handle uncompressed literals and improve error reporting in BEAM `Literals` parsing. - [@sh41](https://github.com/sh41)

### Bug Fixes

- Fix broken IDE navigation by specifying base platform rather than module. - [@sh41](https://github.com/sh41)
- Fix process kill on Windows. - [@sh41](https://github.com/sh41)
- Fix compile server classpath for JPS module jars. - [@sh41](https://github.com/sh41)
- Fix WSL path handling: canonicalize WSL paths, convert only known env vars to WSL paths. - [@sh41](https://github.com/sh41)
- Ensure debugger path is added to code paths if unavailable. - [@sh41](https://github.com/sh41)
- Assert read access in all resolvers to avert deadlocks. - [@sh41](https://github.com/sh41)
- Less aggressive SDK version differentiation in `SdkHomeScan`. - [@sh41](https://github.com/sh41)

### Build / CI

- Bump intellij-platform from 2.11.0 to 2.12.0. - [@joshuataylor](https://github.com/joshuataylor)

## [23.0.1] - 2026-03-06

### Enhancements

- [#3787](https://github.com/intellij-elixir/intellij-elixir/pull/3787) - [@joshuataylor](https://github.com/joshuataylor)
  - Remove internal API usage to improve plugin verification compatibility.
- [#3788](https://github.com/intellij-elixir/intellij-elixir/pull/3788) - [@joshuataylor](https://github.com/joshuataylor)
  - Add separate GitHub Actions job for tagging/releasing, fixing release being overridden on every merge to main.

## [23.0.0] - 2026-02-09

### Enhancements

- WSL Support - [@sh41](https://github.com/sh41) - see [release announcement](https://github.com/intellij-elixir/intellij-elixir/releases/tag/v23.0.0) for full details!
  - Windows Subsystem for Linux support enabling Elixir development in WSL from Windows JetBrains IDEs. Originally submitted as [#3749](https://github.com/intellij-elixir/intellij-elixir/pull/3749), broken into 7 stacked PRs for review. Resolves [#1384](https://github.com/intellij-elixir/intellij-elixir/issues/1384), [#1911](https://github.com/intellij-elixir/intellij-elixir/issues/1911), [#2499](https://github.com/intellij-elixir/intellij-elixir/issues/2499), [#3470](https://github.com/intellij-elixir/intellij-elixir/issues/3470), [#3674](https://github.com/intellij-elixir/intellij-elixir/issues/3674), [#3746](https://github.com/intellij-elixir/intellij-elixir/issues/3746). May also help with [#3659](https://github.com/intellij-elixir/intellij-elixir/issues/3659), [#3716](https://github.com/intellij-elixir/intellij-elixir/issues/3716), [#3715](https://github.com/intellij-elixir/intellij-elixir/issues/3715). See the [README WSL section](https://github.com/intellij-elixir/intellij-elixir?tab=readme-ov-file#windows-subsystem-for-linux-wsl-support) for setup instructions.
  - SDK discovery for Elixir and Erlang inside WSL distributions (asdf, mise, kerl, kiex, Homebrew, Nix).
  - WSL path conversion supporting both `\\wsl$\` and `\\wsl.localhost\` UNC path formats.
  - All run configurations work with WSL: Mix tasks, IEx, ExUnit, ESpec, Distillery, external tools.
  - WSL-safe process handling with graceful BEAM termination across the WSL boundary.
  - WSL-aware SDK naming in UI and status bar widget.
  - SDK settings improvements for small-IDE compatibility (RubyMine, WebStorm, etc.).
- [#3753](https://github.com/intellij-elixir/intellij-elixir/pull/3753) - [@sh41](https://github.com/sh41)
  - Windows development infrastructure: platform-aware build services, Gradle tasks, CI caching (~4.5 GB fork-safe cache), and updated CONTRIBUTING.md.
- [#3757](https://github.com/intellij-elixir/intellij-elixir/pull/3757) - [@sh41](https://github.com/sh41)
  - Mix dependency health checks on project open with install action and notifications via shared MixTaskRunner.
  - Faster and more robust Mix project import with pre-scan of OTP apps off EDT.
- [#3759](https://github.com/intellij-elixir/intellij-elixir/pull/3759) - [@sh41](https://github.com/sh41)
  - IntelliJ IDE Starter-based UI test infrastructure for automated IDE testing.

### Bug Fixes

- [#3761](https://github.com/intellij-elixir/intellij-elixir/pull/3761) - [@sh41](https://github.com/sh41)
  - Fix deadlock when `/deps` directory is deleted while the deps watcher is active.
  - Fix JPS Builder module name handling (broken since September 2024).
- [#3765](https://github.com/intellij-elixir/intellij-elixir/pull/3765) - [@sh41](https://github.com/sh41)
  - Fix false inspection warnings in `~r` regex sigils containing interpolated variables.

## [22.0.0] - 2025-12-16

### Breaking changes

- This release supports 2025.3+ IDEs only (253.xxx).

### Enhancements

- Language Injection for literal sigils (`~H`, `~r`, etc.) - [@polymorfiq](https://github.com/polymorfiq)
- [#3711](https://github.com/intellij-elixir/intellij-elixir/pull/3711) - [@joshuataylor](https://github.com/joshuataylor)
  - Status Bar Widget showing the current project's Elixir SDK version.
  - "Refresh Elixir SDK Classpaths" action to fix SDK classpath issues.
- Compatibility fixes for 2025.1+ (understatement of changes, countless amount of changes to help improve things, thank you so micj) - [@sh41](https://github.com/sh41)
- Extensive EDT threading fixes for 2025.2+ compatibility.

## [21.0.0] - 2025-05-17

### Enhancements

- [#3651](https://github.com/intellij-elixir/intellij-elixir/pull/3681) - [@joshuataylor](https://github.com/joshuataylor)
  - Support Jetbrains 2025.1 and relax until-build.

## [20.0.1] - 2024-11-29

### Bug Fixes

- [#3651](https://github.com/intellij-elixir/intellij-elixir/pull/3667) - [@joshuataylor](https://github.com/joshuataylor)
  - Support Webstorm 2024.3 (243.21565.180). Thanks to [@Kae-Tempest](https://github.com/Kae-Tempest) for the report!

## [20.0.0] - 2024-11-14

### Enhancements

- [#3651](https://github.com/intellij-elixir/intellij-elixir/pull/3651) - [@joshuataylor](https://github.com/joshuataylor)
  - Support Jetbrains 2024.3 (243.21565.193)

## [19.0.1] - 2024-08-20

### Enhancements

- [#3639](https://github.com/intellij-elixir/intellij-elixir/pull/3639) - [@joshuataylor](https://github.com/joshuataylor)
  - Support JetBrains Exception Analyzer
- [#3640](https://github.com/intellij-elixir/intellij-elixir/pull/3640) - [@joshuataylor](https://github.com/joshuataylor)
  - Bump intellij platform gradle to 2.0.1 and IdeaVIM to 2.16.0
- [#3643](https://github.com/intellij-elixir/intellij-elixir/pull/3643) - [@joshuataylor](https://github.com/joshuataylor)
  - Fix RubyMine freezing for umbrella projects but showing the new project wizard as a temporary workaround.

## [19.0.0] - 2024-08-14

### Breaking changes

- [#3619](https://github.com/intellij-elixir/intellij-elixir/pull/3619) - [@joshuataylor](https://github.com/joshuataylor)
  - Drop support for < 2024.2 IDEs

### Enhancements

- [#3619](https://github.com/intellij-elixir/intellij-elixir/pull/3619) - [@joshuataylor](https://github.com/joshuataylor)
  - Support IntelliJ Gradle Plugin 2.0

## [18.0.1] - 2024-08-05

### Enhancements

- [#3582](https://github.com/intellij-elixir/intellij-elixir/pull/3582) - [@rNoz](https://github.com/rNoz)
  - Enabling proper code generation for comments (Comment with Line/Block Comment)

## [18.0.0] - 2024-08-03

### Breaking changes

- [#3569](https://github.com/intellij-elixir/intellij-elixir/pull/3569) - [@ashleysommer](https://github.com/ashleysommer), [@joshuataylor](https://github.com/joshuataylor)
  - Drop support for < 2024.1 IDEs.

## [17.0.1] - 2023-12-24

### Bug Fixes

- [#3491](https://github.com/intellij-elixir/intellij-elixir/pull/3491) - [@neominik](https://github.com/neominik)
  - Render code snippets that are not links.
- [#3562](https://github.com/intellij-elixir/intellij-elixir/pull/3562) - [@ashleysommer](https://github.com/ashleysommer)
  - Add the correct ERL and elixir arguments for starting IEx depending on the version of Elixir SDK.
- [#3563](https://github.com/intellij-elixir/intellij-elixir/pull/3563) - [@ashleysommer](https://github.com/ashleysommer)
  - Bundle latest OtpErlang.jar from JInterface v1.14 for OTP v26.

## [17.0.0] - 2024-01-11

### Breaking changes

- [#3500](https://github.com/intellij-elixir/intellij-elixir/pull/3500) - [@KronicDeth](https://github.com/KronicDeth)
  - Drop support for <= 2023.2 IDEs.

### Enhancements

- [#2402](https://github.com/intellij-elixir/intellij-elixir/pull/3402) - [@joshuataylor](https://github.com/joshuataylor)
  - Support 2023.3 IDEs.

### Bug Fixes

- [#3431](https://github.com/intellij-elixir/intellij-elixir/pull/3431) - [@KronicDeth](https://github.com/KronicDeth)
  - Add `displayName` in `plugin.xml` for configurables for faster menu loading.
    - `org.elixir_lang.facet.configurable.Project` - "Elixir"
    - `org.elixir_lang.facets.sdks.erlang.Configurable` - "Internal Erlang SDKs"
    - `org.elixir_lang.facets.sdks.elixir.Configurable` - "SDKs"

## [16.0.0] - 2023-09-12

- The [CHANGELOG for v15](https://github.com/intellij-elixir/intellij-elixir/blob/v15.1.0/CHANGELOG.md) can be found in [the v16.0.0 tag](https://github.com/intellij-elixir/intellij-elixir/tree/v16.0.0).

[Unreleased]: https://github.com/intellij-elixir/intellij-elixir//compare/v24.0.1...HEAD
[24.0.1]: https://github.com/intellij-elixir/intellij-elixir//compare/v24.0.0...v24.0.1
[24.0.0]: https://github.com/intellij-elixir/intellij-elixir//compare/v23.8.2...v24.0.0
[23.8.2]: https://github.com/intellij-elixir/intellij-elixir//compare/v23.5.0...v23.8.2
[23.5.0]: https://github.com/intellij-elixir/intellij-elixir//compare/v23.4.0...v23.5.0
[23.4.0]: https://github.com/intellij-elixir/intellij-elixir//compare/v23.3.0...v23.4.0
[23.3.0]: https://github.com/intellij-elixir/intellij-elixir//compare/v23.2.0...v23.3.0
[23.2.0]: https://github.com/intellij-elixir/intellij-elixir//compare/v23.1.0...v23.2.0
[23.1.0]: https://github.com/intellij-elixir/intellij-elixir//compare/v23.0.7...v23.1.0
[23.0.7]: https://github.com/intellij-elixir/intellij-elixir//compare/v23.0.6...v23.0.7
[23.0.6]: https://github.com/intellij-elixir/intellij-elixir//compare/v23.0.5...v23.0.6
[23.0.5]: https://github.com/intellij-elixir/intellij-elixir//compare/v23.0.4...v23.0.5
[23.0.4]: https://github.com/intellij-elixir/intellij-elixir//compare/v23.0.3...v23.0.4
[23.0.3]: https://github.com/intellij-elixir/intellij-elixir//compare/v23.0.2...v23.0.3
[23.0.2]: https://github.com/intellij-elixir/intellij-elixir//compare/v23.0.1...v23.0.2
[23.0.1]: https://github.com/intellij-elixir/intellij-elixir//compare/v23.0.0...v23.0.1
[23.0.0]: https://github.com/intellij-elixir/intellij-elixir//compare/v22.0.0...v23.0.0
[22.0.0]: https://github.com/intellij-elixir/intellij-elixir//compare/v21.0.0...v22.0.0
[21.0.0]: https://github.com/intellij-elixir/intellij-elixir//compare/v20.0.1...v21.0.0
[20.0.1]: https://github.com/intellij-elixir/intellij-elixir//compare/v20.0.0...v20.0.1
[20.0.0]: https://github.com/intellij-elixir/intellij-elixir//compare/v19.0.1...v20.0.0
[19.0.1]: https://github.com/intellij-elixir/intellij-elixir//compare/v19.0.0...v19.0.1
[19.0.0]: https://github.com/intellij-elixir/intellij-elixir//compare/v18.0.1...v19.0.0
[18.0.1]: https://github.com/intellij-elixir/intellij-elixir//compare/v18.0.0...v18.0.1
[18.0.0]: https://github.com/intellij-elixir/intellij-elixir//compare/v17.0.1...v18.0.0
[17.0.1]: https://github.com/intellij-elixir/intellij-elixir//compare/v17.0.0...v17.0.1
[17.0.0]: https://github.com/intellij-elixir/intellij-elixir//compare/v16.0.0...v17.0.0
[16.0.0]: https://github.com/intellij-elixir/intellij-elixir//commits/v16.0.0
