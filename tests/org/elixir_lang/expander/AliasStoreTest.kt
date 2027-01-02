package org.elixir_lang.expander

import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.AppExecutorUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.psi.Import.Term
import org.elixir_lang.psi.call.Call
import java.util.concurrent.TimeUnit

/** What a call written in a module body does to the aliases of the scope around it, as [aliasStore] reads it. */
class AliasStoreTest : PlatformTestCase() {
    fun testAnAliasStores() {
        assertStore(AliasStore.STORES, "alias Foo.Bar", "alias")
    }

    fun testARequireWithAsStores() {
        assertStore(AliasStore.STORES, "require Foo.Bar, as: Baz", "require")
    }

    /** From 1.16 `elixir_aliases:alias/6` stores nothing for a `require` without `as:`. */
    fun testARequireWithoutAsStoresNone() {
        assertStore(AliasStore.NONE, "require Foo.Bar", "require", ElixirLanguageLevel.of("1.16.0"))
    }

    /** Before 1.16 `expand_alias/5` stores the module under its own name, which removes the alias keyed by it. */
    fun testARequireWithoutAsRemovesBefore116() {
        assertStore(AliasStore.REMOVES, "require Foo.Bar", "require", ElixirLanguageLevel.of("1.15.0"))
    }

    /** Before 1.16 a `require` with `as:` stores the alias it names, as from 1.16. */
    fun testARequireWithAsStoresBefore116() {
        assertStore(AliasStore.STORES, "require Foo.Bar, as: Baz", "require", ElixirLanguageLevel.of("1.15.0"))
    }

    /** From 1.16 the `require` an `import` implies stores nothing, as it has no `as:`. */
    fun testAnImportStoresNone() {
        assertStore(AliasStore.NONE, "import Foo.Bar", "import", ElixirLanguageLevel.of("1.16.0"))
    }

    /** Before 1.16 an `import` goes through `expand_require/4`, so it removes the alias keyed by its module. */
    fun testAnImportRemovesBefore116() {
        assertStore(AliasStore.REMOVES, "import Foo.Bar", "import", ElixirLanguageLevel.of("1.15.0"))
    }

    /** A module rooted at `Elixir.` with one segment is its own last segment, so the alias removes the one keyed by it. */
    fun testAnAliasOfARootedModuleOfItselfRemoves() {
        assertStore(AliasStore.REMOVES, "alias Elixir.Foo", "alias")
    }

    /** Before 1.16 `as: nil` names the module itself. */
    fun testAnAliasOfARootedModuleAsNilRemovesBefore116() {
        assertStore(AliasStore.REMOVES, "alias Elixir.Foo.Bar, as: nil", "alias", ElixirLanguageLevel.of("1.15.0"))
    }

    /** From 1.16 Elixir raises on `as: nil`, which reads as storing, as no alias after it can be told. */
    fun testAnAliasOfARootedModuleAsNilStoresFrom116() {
        assertStore(AliasStore.STORES, "alias Elixir.Foo.Bar, as: nil", "alias", ElixirLanguageLevel.of("1.16.0"))
    }

    fun testAnAliasOfARootedModuleAsItselfRemoves() {
        assertStore(AliasStore.REMOVES, "alias Elixir.Foo, as: Foo", "alias")
    }

    /** Whether `Foo` names the module `Foo` depends on the aliases before it, so the alias reads as storing. */
    fun testAnAliasAsItselfStores() {
        assertStore(AliasStore.STORES, "alias Foo, as: Foo", "alias")
    }

    fun testARequireOfAMultiAliasWithoutAsStoresNone() {
        assertStore(AliasStore.NONE, "require Foo.{Bar, Baz}", "require", ElixirLanguageLevel.of("1.16.0"))
    }

    fun testARequireOfAMultiAliasWithoutAsRemovesBefore116() {
        assertStore(AliasStore.REMOVES, "require Foo.{Bar, Baz}", "require", ElixirLanguageLevel.of("1.15.0"))
    }

    /** A `require` without `as:` stores nothing from 1.16 whatever its module, so one that can't be read stores none. */
    fun testARequireOfAnUnreadableModuleWithoutAsStoresNone() {
        assertStore(AliasStore.NONE, "require unquote(m)", "require", ElixirLanguageLevel.of("1.16.0"))
    }

    fun testARequireOfAnUnreadableModuleWithoutAsRemovesBefore116() {
        assertStore(AliasStore.REMOVES, "require unquote(m)", "require", ElixirLanguageLevel.of("1.15.0"))
    }

    fun testAnImportOfAnUnreadableModuleStoresNone() {
        assertStore(AliasStore.NONE, "import unquote(m)", "import", ElixirLanguageLevel.of("1.16.0"))
    }

    fun testAnImportOfAnUnreadableModuleRemovesBefore116() {
        assertStore(AliasStore.REMOVES, "import unquote(m)", "import", ElixirLanguageLevel.of("1.15.0"))
    }

    /** A multi-alias with no members expands to no `require`, so it stores nothing before 1.16 either. */
    fun testARequireOfAnEmptyMultiAliasStoresNoneBefore116() {
        assertStore(AliasStore.NONE, "require Foo.{}", "require", ElixirLanguageLevel.of("1.15.0"))
    }

    /** A multi-alias with no members expands to no `require`, so Elixir never reads its `warn:`. */
    fun testARequireOfAnEmptyMultiAliasWithAWarnNotABooleanStoresNone() {
        assertStore(AliasStore.NONE, "require Foo.{}, warn: :unexpected", "require")
    }

    /** Elixir raises on an `import` of a literal that is no module, which reads as storing. */
    fun testAnImportOfALiteralThatIsNoModuleStores() {
        assertStore(AliasStore.STORES, "import 1", "import", ElixirLanguageLevel.of("1.16.0"))
    }

    /** `__MODULE__` names a module at expansion, so a `require` of an alias it heads removes before 1.16. */
    fun testARequireOfAnAliasThroughModuleRemovesBefore116() {
        assertStore(AliasStore.REMOVES, "require __MODULE__.Foo", "require", ElixirLanguageLevel.of("1.15.0"))
    }

    /** Elixir raises on an `import` with `as:`, which reads as storing. */
    fun testAnImportWithAsStores() {
        assertStore(AliasStore.STORES, "import Foo.Bar, as: Baz", "import")
    }

    fun testStoreAliasOfAModuleUnderAnotherNameAliasesIt() {
        assertEquals(
            AliasStored.Stored(BAR_TABLE, true, setOf("Elixir.Bar")),
            storeAlias(AliasTable.EMPTY, "Elixir.Foo.Bar", true, NO_OPTIONS, null, legLevel()),
        )
    }

    fun testStoreAliasOfAModuleUnderItsOwnNameRemovesItsAlias() {
        assertEquals(
            AliasStored.Stored(AliasTable.EMPTY, false, setOf("Elixir.Bar")),
            storeAlias(BAR_TABLE, "Elixir.Bar", false, NO_OPTIONS, null, ElixirLanguageLevel.of("1.15.0")),
        )
    }

    /** From 1.16 a call without `as:` that doesn't alias by default leaves the aliases as they are. */
    fun testStoreAliasWithoutAsLeavesTheAliasesUntouched() {
        assertEquals(
            AliasStored.Untouched,
            storeAlias(BAR_TABLE, "Elixir.Bar", false, NO_OPTIONS, null, ElixirLanguageLevel.of("1.16.0")),
        )
    }

    fun testStoreAliasAsABooleanIsAnError() {
        val asTrue = Term.List(listOf(Term.Pair(Term.Atom("as"), Term.Atom("true"))))

        assertEquals(
            AliasStored.Error("invalid_alias_for_as"),
            storeAlias(AliasTable.EMPTY, "Elixir.Foo", false, asTrue, null, legLevel()),
        )
    }

    fun testADefmoduleDefines() {
        assertStore(AliasStore.DEFINES, "defmodule Foo.Bar do\nend", "defmodule")
    }

    fun testADefprotocolDefines() {
        assertStore(AliasStore.DEFINES, "defprotocol Foo.Bar do\nend", "defprotocol")
    }

    /** A `defmodule` without a body isn't `defmodule/2`. */
    fun testADefmoduleWithoutABodyStoresNone() {
        assertStore(AliasStore.NONE, "defmodule Foo.Bar", "defmodule")
    }

    /** `defmodule/2` defines only with a `do`: Elixir has no clause for another second argument. */
    fun testADefmoduleWithoutADoStoresNone() {
        assertStore(AliasStore.NONE, "defmodule Foo.Bar, []", "defmodule")
    }

    /** `defprotocol/2` defines only with a `do`, as `defmodule/2` does. */
    fun testADefprotocolWithoutADoStoresNone() {
        assertStore(AliasStore.NONE, "defprotocol Foo.Bar, []", "defprotocol")
    }

    /** `Kernel.alias` isn't a macro of `Kernel`: `alias` is `Kernel.SpecialForms`'. */
    fun testAQualifiedKernelAliasStoresNone() {
        assertStore(AliasStore.NONE, "Kernel.alias Foo.Bar", "alias")
    }

    fun testAQualifiedKernelRequireWithAsStoresNone() {
        assertStore(AliasStore.NONE, "Kernel.require Foo.Bar, as: Baz", "require")
    }

    /** `Foo.if` is `Foo`'s call, which may be a macro once `Foo` is required. */
    fun testARemoteIfOfARequiredModuleMayStore() {
        assertStore(AliasStore.MAY_STORE, "require Foo\nFoo.if(true)", "if")
    }

    /** `require Tools.{Macros, Other}` requires each member, so `Tools.Macros.install` may be a macro. */
    fun testARemoteCallToAMemberOfAGroupedRequireMayStore() {
        assertStore(AliasStore.MAY_STORE, "require Tools.{Macros, Other}\nTools.Macros.install()", "install")
    }

    /** `Ms` names `Macros` through the `alias`, so `Ms.install` is a call to a required module, which may be a macro. */
    fun testARemoteCallThroughAnAliasOfARequiredModuleMayStore() {
        assertStore(AliasStore.MAY_STORE, "require Macros\nalias Macros, as: Ms\nMs.install()", "install")
    }

    /** `K` names `Kernel` through the `alias`, so `K.use` is `Kernel`'s `use`, which may store any alias. */
    fun testARemoteUseThroughAnAliasOfKernelMayStore() {
        assertStore(AliasStore.MAY_STORE, "alias Kernel, as: K\nK.use(Foo)", "use")
    }

    /** `Kernel` names `Foo.Kernel` through the first `alias`, so `K` does too, and `K.use` is a function call. */
    fun testARemoteUseThroughAnAliasOfAnAliasedKernelStoresNone() {
        assertStore(AliasStore.NONE, "alias Foo.Kernel\nalias Kernel, as: K\nK.use(Bar)", "use")
    }

    /** `Elixir.Kernel` is rooted, so no alias of `Kernel` renames it, and `Elixir.Kernel.use` may store any alias. */
    fun testARootedUseAfterAnAliasOfKernelMayStore() {
        assertStore(AliasStore.MAY_STORE, "alias Other.Kernel\nElixir.Kernel.use(Foo)", "use")
    }

    /**
     * Pins: the `alias` in the match's argument may store any alias, as a directive inside another call's arguments is
     * not read, so `K` isn't known after it, and `K.use` may store any alias.
     */
    fun testARemoteUseThroughAnAliasAnArgumentRebindsMayStore() {
        assertStore(AliasStore.MAY_STORE, "alias Kernel, as: K\n_ = alias Other, as: K\nK.use(Foo)", "use")
    }

    /** After a `use`, `K` may be `Kernel`, so `K.use` in an argument may store any alias where the call is. */
    fun testACallGivenAUseThroughAnUnknownQualifierMayStore() {
        assertStore(AliasStore.MAY_STORE, "use Foo\nIO.inspect(K.use(Bar))", "inspect")
    }

    fun testARemoteCallAfterARequireThroughAnUnknownQualifierInAnArgumentMayStore() {
        assertStore(AliasStore.MAY_STORE, "use X\nIO.inspect(K.require(Elixir.Foo))\nElixir.Foo.bar()", "bar")
    }

    /** After a `use`, `K.defmodule` may be any macro, which may alias `R` in its body to the module `Other` names. */
    fun testARemoteCallAfterARequireInsideACallOfAnUnknownDefmoduleMayStore() {
        assertStore(AliasStore.MAY_STORE, "use X\nalias Elixir.Macros, as: R\nK.defmodule Inner do\n  require R\n  Other.bar()\nend", "bar")
    }

    /** A `require` whose module can't be read may require any, so `Foo.bar` may be a macro. */
    fun testARemoteCallAfterAnUnreadableRequireMayStore() {
        assertStore(AliasStore.MAY_STORE, "require unquote(m)\nFoo.bar()", "bar")
    }

    /** A piped `require` names its module in no argument of its own, so it may require any, and `Foo.bar` be a macro. */
    fun testARemoteCallAfterAPipedRequireMayStore() {
        assertStore(AliasStore.MAY_STORE, "Foo |> require()\nFoo.bar()", "bar")
    }

    /** After a `use`, `Bar` may name `Baz`'s module, so `Baz.x` may be a macro. */
    fun testARemoteCallAfterARequireWhoseAliasesAreNotKnownMayStore() {
        assertStore(AliasStore.MAY_STORE, "use X\nrequire Bar\nBaz.x()", "x")
    }

    /** A scope of many remote calls to a macro's name is read in bounded time. */
    fun testAScopeOfManyRemoteCallsToAMacrosNameIsReadInBoundedTime() {
        val body = "Kernel.to_string(:ok)\n".repeat(200) + "Kernel.use(Foo)"
        val indicator = EmptyProgressIndicator()
        val cancellation = AppExecutorUtil.getAppScheduledExecutorService().schedule(indicator::cancel, 10, TimeUnit.SECONDS)

        try {
            ProgressManager.getInstance().runProcess({ assertStore(AliasStore.MAY_STORE, body, "use") }, indicator)
        } catch (_: ProcessCanceledException) {
            fail("aliasStore did not return within 10 seconds")
        } finally {
            cancellation.cancel(false)
        }

        assertFalse("aliasStore did not return within 10 seconds", indicator.isCanceled)
    }

    /** Pins: `Ms` names `Other`, which nothing requires, so `Ms.install` is a function call. */
    fun testARemoteCallThroughAnAliasOfAModuleNothingRequiresStoresNone() {
        assertStore(AliasStore.NONE, "require Macros\nalias Other, as: Ms\nMs.install()", "install")
    }

    /** `require X` requires `A.X`, and `Y` names `B.X`, which nothing requires, so `Y.foo` is a function. */
    fun testARemoteCallThroughAnAliasOfAModuleARequireOfAnotherModuleOfItsLastSegmentStoresNone() {
        assertStore(AliasStore.NONE, "alias A.X\nalias B.X, as: Y\nrequire X\nY.foo()", "foo")
    }

    /** `require Foo.Bar` gives no alias, so `Bar` is `Bar`, which nothing requires, and `Bar.install` is a function. */
    fun testARemoteCallToTheLastSegmentOfARequiredModuleStoresNone() {
        assertStore(AliasStore.NONE, "require Foo.Bar\nBar.install()", "install")
    }

    /** `Bar` names `Foo.Bar` at the `require` and at the call alike, so `Bar.install` may be a macro. */
    fun testARemoteCallThroughAnAliasARequireAlsoReadsMayStore() {
        assertStore(AliasStore.MAY_STORE, "alias Foo.Bar\nrequire Bar\nBar.install()", "install")
    }

    /** `Ms` names the module the `require` gives it, which may be a macro's. */
    fun testARemoteCallThroughTheNameARequireGivesMayStore() {
        assertStore(AliasStore.MAY_STORE, "require Macros, as: Ms\nMs.install()", "install")
    }

    /** Pins: the later `alias` binds `Ms` to `Other`, which nothing requires, in place of `Macros`. */
    fun testARemoteCallThroughARebindingAliasOfAModuleNothingRequiresStoresNone() {
        assertStore(AliasStore.NONE, "require Macros\nalias Macros, as: Ms\nalias Other, as: Ms\nMs.install()", "install")
    }

    /** Pins: an `alias` after the call doesn't reach it. */
    fun testARemoteCallBeforeAnAliasOfARequiredModuleStoresNone() {
        assertStore(AliasStore.NONE, "require Macros\nMs.install()\nalias Macros, as: Ms", "install")
    }

    /** `elixir_import` drops a special form from every import, so no `import` brings another `quote`. */
    fun testASpecialFormAfterAnImportStoresNone() {
        assertStore(AliasStore.NONE, "import Foo\nquote do: 1", "quote")
    }

    /** A macro of `Kernel` and one an `import` brings of the same name make an ambiguous call, so `Kernel`'s is called. */
    fun testAKernelMacroAfterAnImportOfAnotherModuleStoresNone() {
        assertStore(AliasStore.NONE, "import Foo\nunless true, do: 1", "unless")
    }

    /** A `use` may import `Kernel` without `if` and import another `if`. */
    fun testAnIfAfterAUseMayStore() {
        assertStore(AliasStore.MAY_STORE, "use Foo\nif true, do: 1", "if")
    }

    fun testADefimplAfterAUseMayStore() {
        assertStore(AliasStore.MAY_STORE, "use Foo\ndefimpl String.Chars, for: Integer do\nend", "defimpl")
    }

    fun testAnIfAfterAnImportOfKernelExceptItMayStore() {
        assertStore(AliasStore.MAY_STORE, "import Kernel, except: [if: 2]\nif true, do: 1", "if")
    }

    /** `K` names `Kernel` through the `alias`, so this `import` drops `if`, and `if` may be another module's macro. */
    fun testAnIfAfterAnImportOfKernelThroughAnAliasExceptItMayStore() {
        assertStore(AliasStore.MAY_STORE, "alias Kernel, as: K\nimport K, except: [if: 2]\nimport Foo\nif true, do: 1", "if")
    }

    /** `Kernel` names `Foo.Kernel` through the `alias`, so this `import` leaves `Kernel`'s `if` imported. */
    fun testAnIfAfterAnImportOfAnAliasedKernelExceptItStoresNone() {
        assertStore(AliasStore.NONE, "alias Foo.Kernel\nimport Kernel, except: [if: 2]\nif true, do: 1", "if")
    }

    /** Once `Kernel` is imported without `defmodule`, `defmodule` may be another module's macro. */
    fun testADefmoduleAfterAnImportOfKernelExceptItMayStore() {
        assertStore(AliasStore.MAY_STORE, "import Kernel, except: [defmodule: 2]\ndefmodule Inner do\nend", "defmodule")
    }

    /** The argument's `alias` makes `K` `Kernel`, which the plugin can't tell, so this `import` may drop `defmodule`. */
    fun testADefmoduleAfterAnImportExceptItOfANameWhoseAliasesAreNotKnownMayStore() {
        assertStore(
            AliasStore.MAY_STORE,
            "alias Other, as: K\n_ = alias Kernel, as: K\nimport K, except: [defmodule: 2]\ndefmodule Inner do\nend",
            "defmodule"
        )
    }

    /** An `import` whose module can't be read may be of `Kernel`, so it may drop `defmodule`. */
    fun testADefmoduleAfterAnUnreadableImportExceptItMayStore() {
        assertStore(AliasStore.MAY_STORE, "import unquote(m), except: [defmodule: 2]\ndefmodule Inner do\nend", "defmodule")
    }

    /** `Elixir.{Kernel}` names `Kernel`, so this `import` drops `defmodule` as the ungrouped one does. */
    fun testADefmoduleAfterAGroupedImportOfKernelExceptItMayStore() {
        assertStore(AliasStore.MAY_STORE, "import Elixir.{Kernel}, except: [defmodule: 2]\ndefmodule Inner do\nend", "defmodule")
    }

    /** `:"Elixir.Kernel"` is `Kernel`, so this `import` drops `defmodule` as `import Kernel` does. */
    fun testADefmoduleAfterAnImportOfKernelWrittenAsAnAtomExceptItMayStore() {
        assertStore(AliasStore.MAY_STORE, "import :\"Elixir.Kernel\", except: [defmodule: 2]\ndefmodule Inner do\nend", "defmodule")
    }

    /** An `import` in a match's operand is expanded where the match is written, so it drops `defmodule` after it. */
    fun testADefmoduleAfterAnImportOfKernelExceptInAMatchMayStore() {
        assertStore(AliasStore.MAY_STORE, "_ = import Kernel, except: [defmodule: 2]\ndefmodule Inner do\nend", "defmodule")
    }

    /** A `require` in a match's operand is expanded where the match is written, so `Foo.bar` may be a macro. */
    fun testARemoteCallToAModuleRequiredInAMatchMayStore() {
        assertStore(AliasStore.MAY_STORE, "required = require Foo\nFoo.bar()", "bar")
    }

    /** A `require` in an `if`'s body is expanded in the `if`'s own scope, so `Foo.bar` after it is a function call. */
    fun testARemoteCallAfterARequireInAnIfStoresNone() {
        assertStore(AliasStore.NONE, "if true do\n  require Foo\nend\nFoo.bar()", "bar")
    }

    /** A `use` doesn't shadow `defmodule`: a nested module after `use ExUnit.Case` is `Kernel`'s. */
    fun testADefmoduleAfterAUseDefines() {
        assertStore(AliasStore.DEFINES, "use Foo\ndefmodule Inner do\nend", "defmodule")
    }

    /** An `import` of another module alone doesn't shadow `defmodule`. */
    fun testADefmoduleAfterAnImportDefines() {
        assertStore(AliasStore.DEFINES, "import Foo\ndefmodule Inner do\nend", "defmodule")
    }

    /** Elixir expands a match's operands where it is written, so the `defmodule` on its right stores its alias. */
    fun testAMatchOfADefmoduleMayStore() {
        assertStore(AliasStore.MAY_STORE, "{:module, _, _, _} = defmodule M1 do\nend", "=")
    }

    /** An `if`'s condition is expanded where the `if` is written. */
    fun testAnIfWhoseConditionAliasesMayStore() {
        assertStore(AliasStore.MAY_STORE, "if (alias A.B2) do\n  :ok\nend", "if")
    }

    /** A `case`'s subject is expanded where the `case` is written. */
    fun testACaseWhoseSubjectAliasesMayStore() {
        assertStore(AliasStore.MAY_STORE, "case (alias A.B3) do\n  _ -> :ok\nend", "case")
    }

    /** A function call's arguments are expanded where it is written. */
    fun testACallWhoseArgumentAliasesMayStore() {
        assertStore(AliasStore.MAY_STORE, "elem({alias(A.B5)}, 0)", "elem")
    }

    /** An `if`'s `do` block is a clause of its own, so an `alias` in it stays there. */
    fun testAnIfWhoseBodyAliasesStoresNone() {
        assertStore(AliasStore.NONE, "if true do\n  alias A.B1\nend", "if")
    }

    /** An `if`'s `do:` is its body, as a `do` block is. */
    fun testAnIfWhoseKeywordBodyAliasesStoresNone() {
        assertStore(AliasStore.NONE, "if true, do: alias(A.B1)", "if")
    }

    /** A `do:` written in brackets as the last argument is a macro's body too. */
    fun testAnIfWhoseBracketedKeywordBodyAliasesStoresNone() {
        assertStore(AliasStore.NONE, "if(true, [do: alias(A.B4)])", "if")
    }

    /** A `do:` in a `case`'s subject is a value in a list, not the `case`'s body. */
    fun testACaseWhoseSubjectListsADoKeywordAliasMayStore() {
        assertStore(AliasStore.MAY_STORE, "case [do: alias(A.B1)] do\n  _ -> :ok\nend", "case")
    }

    /** A `do:` in an `if`'s condition is a value in a list, not the `if`'s body. */
    fun testAnIfWhoseConditionListsADoKeywordAliasMayStore() {
        assertStore(AliasStore.MAY_STORE, "if [do: alias(A.B2)], do: :ok", "if")
    }

    /** A `do:` in the list a match binds is a value. */
    fun testAMatchOfADoKeywordListThatAliasesMayStore() {
        assertStore(AliasStore.MAY_STORE, "x = [do: alias(A.B6)]", "=")
    }

    /** A `do:` in a tuple in an `if`'s condition is a value too. */
    fun testAnIfWhoseConditionTupleHoldsADoKeywordAliasMayStore() {
        assertStore(AliasStore.MAY_STORE, "if {:x, [do: alias(A.B3)]}, do: :ok", "if")
    }

    /** A function's body runs when it is called, so an `alias` in it stays there. */
    fun testACallOfAFunctionWhoseBodyAliasesStoresNone() {
        assertStore(AliasStore.NONE, "Enum.each([1], fn _ -> alias A.B4 end)", "each")
    }

    /** A capture is a function, so an `alias` in its body stays there. */
    fun testACaptureWhoseBodyAliasesStoresNone() {
        assertStore(AliasStore.NONE, "f = &{&1, alias(A.B4)}", "=")
    }

    /** A `quote` builds code from its `do:`. */
    fun testAQuoteOfAnAliasStoresNone() {
        assertStore(AliasStore.NONE, "quote(do: alias(A.B6))", "quote")
    }

    /** A `quote` expands its options where it is written, `bind_quoted:` included. */
    fun testAQuoteWhoseBindQuotedAliasesMayStore() {
        assertStore(AliasStore.MAY_STORE, "quote bind_quoted: [m: alias(A.B4)], do: m", "quote")
    }

    /** What a `quote` unquotes is expanded where the `quote` is written. */
    fun testAQuoteThatUnquotesAnAliasMayStore() {
        assertStore(AliasStore.MAY_STORE, "quote do\n  unquote(alias A.B7)\nend", "quote")
    }

    fun testAQuoteWhoseDoKeywordUnquotesAnAliasMayStore() {
        assertStore(AliasStore.MAY_STORE, "quote(do: unquote(alias(A.B8)))", "quote")
    }

    /** `rest` of `Left.unquote(x)(rest)` is still quoted code, so an `unquote` in it runs where the `quote` is. */
    fun testAQuoteThatUnquotesAnAliasInTheArgumentsOfAnUnquotedNameMayStore() {
        assertStore(AliasStore.MAY_STORE, "quote do\n  Foo.unquote(:f)(unquote(alias A.B10))\nend", "quote")
    }

    /** `Left` of `Left.unquote(x)(rest)` is still quoted code, so an `unquote` in it runs where the `quote` is. */
    fun testAQuoteThatUnquotesAnAliasInTheQualifierOfAnUnquotedNameMayStore() {
        assertStore(AliasStore.MAY_STORE, "quote do\n  unquote(alias A.B11).unquote(:f)()\nend", "quote")
    }

    /** A `quote` with `bind_quoted:` unquotes nothing, so the `alias` is code it returns. */
    fun testABindQuotedQuoteOfAnUnquotedAliasStoresNone() {
        assertStore(AliasStore.NONE, "quote bind_quoted: [m: 1] do\n  unquote(alias A.B9)\nend", "quote")
    }

    /** A `require` a `quote` unquotes runs where the `quote` is, so `Foo.bar` after it may be a macro. */
    fun testARemoteCallAfterAQuoteThatUnquotesARequireMayStore() {
        assertStore(AliasStore.MAY_STORE, "_ = quote do\n  unquote(require Foo)\nend\nFoo.bar()", "bar")
    }

    /** A nested `quote` given one argument quotes all of it, options included, so a `require` there is code it returns. */
    fun testARemoteCallAfterAQuoteOfANestedQuoteThatUnquotesARequireInItsSoleArgumentStoresNone() {
        assertStore(AliasStore.NONE, "_ = quote do\n  quote(bind_quoted: [m: unquote(require Foo)], do: m)\nend\nFoo.bar()", "bar")
    }

    /** An `import` a `quote` unquotes runs where the `quote` is, so a local call after it may be a macro it brings. */
    fun testALocalCallAfterAQuoteThatUnquotesAnImportMayStore() {
        assertStore(AliasStore.MAY_STORE, "_ = quote do\n  unquote(import Foo)\nend\nbar()", "bar")
    }

    /** A function's `do:` is a keyword argument, which Elixir expands where the call is written. */
    fun testAFunctionCallWhoseDoKeywordAliasesMayStore() {
        assertStore(AliasStore.MAY_STORE, "IO.inspect(do: alias(A.B2))", "inspect")
    }

    /** A `do` block given to a function is its `do:` keyword argument. */
    fun testAFunctionCallWhoseDoBlockAliasesMayStore() {
        assertStore(AliasStore.MAY_STORE, "IO.inspect do\n  alias A.B7\nend", "inspect")
    }

    /** A local call no `import` or `use` comes before is a function's, so its `do:` is an argument too. */
    fun testALocalCallWhoseDoKeywordAliasesMayStore() {
        assertStore(AliasStore.MAY_STORE, "f do: alias(A.B8)", "f")
    }

    fun testAKernelMacroAfterAnImportOfKernelOnlyMayStore() {
        assertStore(AliasStore.MAY_STORE, "import Kernel, only: [def: 2]\nunless true, do: 1", "unless")
    }

    /** `Kernel` defines `if/2` only, so `if/3` may be an imported macro beside it. */
    fun testAnIfOfAnotherArityAfterAnImportMayStore() {
        assertStore(AliasStore.MAY_STORE, "import Foo\nif(true, 1, 2)", "if")
    }

    /** `Kernel` defines `use/1,2` only, so `use/3` is no `use`. */
    fun testAUseOfAnotherArityStoresNone() {
        assertStore(AliasStore.NONE, "use Foo, :a, :b", "use")
    }

    /** `use/3` is no `use`, so `Kernel`'s `if` is still the one called after it. */
    fun testAnIfAfterAUseOfAnotherArityStoresNone() {
        assertStore(AliasStore.NONE, "use Foo, :a, :b\nif true, do: 1", "if")
    }

    /** `Kernel` defines `defimpl/2,3` only, so `defimpl/1` may be an imported macro. */
    fun testADefimplOfAnotherArityAfterAnImportMayStore() {
        assertStore(AliasStore.MAY_STORE, "import Bar\ndefimpl Foo", "defimpl")
    }

    /** `import/3` is no special form and no `import`, so a local call after it is `Kernel`'s or none. */
    fun testALocalCallAfterAnImportOfAnotherArityStoresNone() {
        assertStore(AliasStore.NONE, "import Foo, [], []\nfoo()", "foo")
    }

    /** `alias/3` is no special form, so it stores no alias: Elixir finds no `alias/3` to call. */
    fun testAnAliasOfAnotherArityStoresNone() {
        assertStore(AliasStore.NONE, "alias Foo, [as: Bar], []", "alias")
    }

    /** `require/3` is no special form, so after an `import` it may be the imported module's macro. */
    fun testARequireOfAnotherArityAfterAnImportMayStore() {
        assertStore(AliasStore.MAY_STORE, "import Foo\nrequire Bar, [as: Baz], []", "require")
    }

    /** `require/3` is no `require`, so it names no module a remote call after it may reach a macro of. */
    fun testARemoteCallAfterARequireOfAnotherArityStoresNone() {
        assertStore(AliasStore.NONE, "require Foo, [], []\nFoo.foo()", "foo")
    }

    /** A call that names no macro of `Kernel.SpecialForms` or `Kernel` may reach an imported one. */
    fun testALocalCallAfterAnImportMayStore() {
        assertStore(AliasStore.MAY_STORE, "import Foo\nfoo()", "foo")
    }

    fun testALocalCallWithNoImportBeforeItStoresNone() {
        assertStore(AliasStore.NONE, "foo()", "foo")
    }

    /** `is_non_struct_map/1` is no `Kernel` macro before 1.17, so after an `import` it may be the imported module's. */
    fun testIsNonStructMapAfterAnImportMayStoreBefore117() {
        assertStore(AliasStore.MAY_STORE, "import Foo\nis_non_struct_map(x)", "is_non_struct_map", ElixirLanguageLevel.of("1.16.0"))
    }

    /** From 1.17 `is_non_struct_map/1` is `Kernel`'s, which an `import` without `only:` or `except:` leaves in place. */
    fun testIsNonStructMapAfterAnImportStoresNoneFrom117() {
        assertStore(AliasStore.NONE, "import Foo\nis_non_struct_map(x)", "is_non_struct_map", ElixirLanguageLevel.of("1.17.0"))
    }

    /** `dbg/1` is no `Kernel` macro before 1.14, so after an `import` it may be the imported module's. */
    fun testDbgAfterAnImportMayStoreBefore114() {
        assertStore(AliasStore.MAY_STORE, "import Foo\ndbg(x)", "dbg", ElixirLanguageLevel.of("1.13.0"))
    }

    /** `else:` with no `do:` beside it is an option, which Elixir expands where the call is written. */
    fun testAnElseOptionWithoutADoThatAliasesMayStore() {
        assertStore(AliasStore.MAY_STORE, "Keyword.keys(else: alias(Other.Mix))", "keys")
    }

    /** An `if`'s `else:` is a clause of its own, so the alias in it stays there. */
    fun testAnElseBesideADoThatAliasesStoresNone() {
        assertStore(AliasStore.NONE, "if true, do: :ok, else: alias(Other.Mix)", "if")
    }

    /** Every macro a call of `Kernel.SpecialForms` or of a default require may reach, at each arity, is classified by [macroStore]. */
    fun testEveryMacroOfTheSpecialFormsAndTheDefaultRequiresIsClassified() {
        val modules = listOf(SPECIAL_FORMS) + Env.defaultRequires(legLevel())
        val unclassified = modules.flatMap { module ->
            val exports = legExports.of(module) as? ModuleExports.Present ?: throw AssertionError("$module: ${legExports.of(module)}")

            exports.macros
                .filter { macroStore(module, it.name, it.arity, legLevel()) == null }
                .map { "$module.${it.name}/${it.arity}" }
        }

        assertEquals(emptyList<String>(), unclassified)
    }

    /** `unquote(f)(b)` calls what `f` names, which after an `import` may be a macro that stores any alias. */
    fun testACallOfAnUnquotedNameAfterAnImportMayStore() = assertUnquotedCalls(
        AliasStore.MAY_STORE,
        "import Foo\nunquote(f)(b)",
        "import Foo\n(unquote(f)(b))",
        "import Foo\nunquote(f)()",
        "import Foo\nunquote(f)(a, b)",
        "import Foo\nx |> unquote(f)()",
        "import Foo\nx |> (unquote(f)())",
    )

    /** Such a call is common in code that makes functions, and doubting every alias after it would lose right answers. */
    fun testACallOfAnUnquotedNameWithNoImportStoresNone() = assertUnquotedCalls(AliasStore.NONE, "unquote(f)(b)", "(unquote(f)(b))")

    fun testAnUnquoteAfterAnImportStoresNone() = assertUnquotedCalls(AliasStore.NONE, "import Foo\nunquote(b)", "import Foo\n(unquote(b))")

    fun testAnAliasInTheBlockOfACallOfAnUnquotedNameMayBeStored() = assertUnquotedCalls(
        AliasStore.MAY_STORE,
        "unquote(f)() do\n  alias A.B7\nend",
        "(unquote(f)() do\n  alias A.B7\nend)",
        "unquote(f)(do: alias(A.B8))",
        "unquote(f)(do: (alias(A.B8)))",
        "unquote(f)(x) do\n  alias A.B7\nend",
    )

    fun testAnAliasInTheBlockOfACallOfAnUnquotedNamePipedIntoMayBeStored() {
        for (call in listOf("unquote(f)() do\n  alias A.B7\nend", "unquote(f)(do: alias(A.B8))")) {
            for (piped in listOf("x |> $call", "x |> ($call)", "x |> (($call))")) assertStoreInADef(AliasStore.MAY_STORE, piped, "|>")
        }
    }

    fun testACallAfterAnImportInTheBlockOfACallOfAnUnquotedNameMayStore() {
        for (call in listOf("unquote(f)() do\n  import Foo\nend", "(unquote(f)() do\n  import Foo\nend)", "x |> unquote(f)() do\n  import Foo\nend")) {
            assertStoreInADef(AliasStore.MAY_STORE, "$call\nbar()", "bar")
        }
    }

    private fun assertUnquotedCalls(expected: AliasStore, vararg bodies: String) {
        for (body in bodies) assertStoreInADef(expected, body, "unquote")
    }

    /** [assertStore] in a `def` a macro makes, where an `unquote` runs; the outermost call of [name] on the last lines. */
    private fun assertStoreInADef(expected: AliasStore, body: String, name: String) {
        val source = "defmodule M do\n  for {f, a, b, x} <- [] do\n    def run do\n${body.prependIndent("      ")}\n    end\n  end\nend\n"
        val file = myFixture.configureByText("a.ex", source)
        val call = PsiTreeUtil.findChildrenOfType(file, Call::class.java).first { it.functionName() == name }

        assertEquals(body, expected, aliasStore(call, legLevel()))
    }

    /** That the last call named [name] in a module body holding [body] is [expected] at [level]. */
    private fun assertStore(expected: AliasStore, body: String, name: String, level: ElixirLanguageLevel = legLevel()) {
        val file = myFixture.configureByText("a.ex", "defmodule M do\n${body.prependIndent("  ")}\nend\n")
        val call = PsiTreeUtil.findChildrenOfType(file, Call::class.java).last { it.functionName() == name }

        assertEquals(expected, aliasStore(call, level))
    }

    private companion object {
        /** The alias `Bar` of `Foo.Bar`. */
        val BAR = Env.Alias("Elixir.Bar", "Elixir.Foo.Bar")

        val BAR_TABLE = AliasTable(listOf(BAR), emptyList())

        val NO_OPTIONS = Term.List(emptyList())
    }
}
