package org.elixir_lang.model.psi.type

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import org.elixir_lang.code_insight.enclosingCall
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.ExpanderWarmUp
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.TypeQualifierShapes.ACTUAL
import org.elixir_lang.expander.TypeQualifierShapes.ALIASED
import org.elixir_lang.expander.TypeQualifierShapes.CURRENT_MODULE_NESTED
import org.elixir_lang.expander.TypeQualifierShapes.DUPLICATED
import org.elixir_lang.expander.TypeQualifierShapes.ERLANG_QUEUE
import org.elixir_lang.expander.TypeQualifierShapes.FALLBACK
import org.elixir_lang.expander.TypeQualifierShapes.MISSING
import org.elixir_lang.expander.TypeQualifierShapes.MISSING_UNDER_IF
import org.elixir_lang.expander.TypeQualifierShapes.MODULE_CREATE
import org.elixir_lang.expander.TypeQualifierShapes.NESTED_BEFORE_AND_AFTER
import org.elixir_lang.expander.TypeQualifierShapes.OF_DUPLICATED
import org.elixir_lang.expander.TypeQualifierShapes.PAST_A_STOP
import org.elixir_lang.expander.TypeQualifierShapes.QUOTED_ALIAS_TARGETS
import org.elixir_lang.expander.TypeQualifierShapes.QUOTED_ALIAS_USER
import org.elixir_lang.expander.TypeQualifierShapes.QUOTED_ALIAS_USING
import org.elixir_lang.expander.TypeQualifierShapes.QUOTE_WITH_OPTIONS
import org.elixir_lang.expander.TypeQualifierShapes.STOPS
import org.elixir_lang.expander.TypeQualifierShapes.STRING_TYPES
import org.elixir_lang.expander.TypeQualifierShapes.using
import org.elixir_lang.expander.addOtpStdlib
import org.elixir_lang.expander.attachSdkSources
import org.elixir_lang.intellij_elixir.Quoter
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.psi.call.qualification.Qualified
import kotlin.time.Duration.Companion.seconds
import org.elixir_lang.structure_view.element.Type as TypeElement

/**
 * With Run the expander on, Go to Declaration at a qualified type lands on the type in the module the expander finds
 * the qualifier names, where that module is held.
 */
class TypeGotoDeclarationExpanderTest : LegSdkFixtureTestCase() {
    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
    }

    override fun setUpSdk(sdk: Sdk) {
        enableExpander(myFixture.testRootDisposable)
    }

    /** Elixir's answer: `Inner` names no module before `defmodule Inner` aliases it. */
    fun testANestedModuleNamedBeforeItIsDefinedHasNoTarget() {
        caller(NESTED_BEFORE_AND_AFTER)

        assertEquals("none", typeTargets("@type before :: Inner.<caret>t()"))
    }

    /** The only copy of the module is under an `if` the expansion assumed. */
    fun testAModuleDefinedUnderAnAssumedConditionHasNoTarget() {
        caller(MISSING_UNDER_IF, "lib/other.ex")
        caller(MISSING)

        assertEquals("none", typeTargets("@type t :: Missing.<caret>t()"))
    }

    /** What the `alias` in the same `quote` names isn't known until the `quote` is used. */
    fun testAModuleAnAliasInTheSameQuoteNamesHasNoTarget() {
        caller(QUOTED_ALIAS_TARGETS, "lib/targets12.ex")
        caller(QUOTED_ALIAS_USER, "lib/s12.ex")
        caller(QUOTED_ALIAS_USING)

        assertEquals("none", typeTargets("@spec qb() :: B.<caret>t()"))
    }

    /** The first ask finds the other file's expansion not held and starts its warm-up; the ask after it finds the type. */
    fun testAModuleInAnotherFileNotYetExpandedHasNoTargetUntilItsWarmUpHasRun() {
        caller(NOT_YET_EXPANDED, "lib/other15.ex")
        caller(OF_NOT_YET_EXPANDED)

        val first = withWarmUpsInTheBackground { firstAsk("@type t :: Other.<caret>t()") }
        val after = ExpanderWarmUp.getInstance(project).asynchronous { typeTargets("@type t :: Other.<caret>t()") }

        assertEquals("first: none\nafter: other15.ex: @type t :: integer()", "first: $first\nafter: $after")
    }

    /**
     * Past a stop, the env is the one at the stop, which misses the `alias` after it: `Fallback` names `Fallback`,
     * which has no `t`, not `Actual`.
     */
    fun testPastAStopATypeOfAModuleAnAliasAfterTheStopRenamesHasNoTarget() {
        caller(STOPS, "lib/m.ex")
        caller(ACTUAL, "lib/actual.ex")
        caller(FALLBACK, "lib/fallback.ex")
        caller(PAST_A_STOP)

        assertEquals("none", typeTargets("@type t :: Fallback.<caret>t()"))
    }

    fun testAnAliasedModulesTypeIsTheTarget() {
        caller(ALIASED)

        assertEquals("caller.ex: @type t :: integer()", typeTargets("@type t :: Bar.<caret>t()"))
    }

    fun testANestedModuleNamedAfterItIsDefinedHasItsTypeAsTheTarget() {
        caller(NESTED_BEFORE_AND_AFTER)

        assertEquals("caller.ex: @type t :: integer()", typeTargets("@type later :: Inner.<caret>t()"))
    }

    fun testAModuleUnderTheCurrentOneHasItsTypeAsTheTarget() {
        caller(CURRENT_MODULE_NESTED)

        assertEquals("caller.ex: @type t :: integer()", typeTargets("@type sub :: __MODULE__.Sub.<caret>t()"))
    }

    fun testACompiledModuleWithItsSourceAttachedHasTheSourcesTypeAsTheTarget() {
        attachSdkSources(module)
        caller(STRING_TYPES)

        assertEquals("string.ex: @type t :: binary", typeTargets("@type t :: String.<caret>t()"))
    }

    fun testAnErlangModuleWithNoSourceHasItsDecompiledTypeAsTheTarget() {
        addOtpStdlib(module, myFixture.testRootDisposable)
        caller(ERLANG_QUEUE)

        assertMatches(
            "queue\\.beam\\.decompiled\\.ex: @type queue :: queue\\(.*",
            typeTargets("@type t :: :queue.<caret>queue()"),
        )
    }

    /** Both copies declare the same type, so it is one target. */
    fun testAModuleInTwoSourcesHasOneTarget() {
        caller(DUPLICATED, "lib/dup_a.ex")
        caller(DUPLICATED, "lib/dup_b.ex")
        caller(OF_DUPLICATED)

        assertMatches("dup_[ab]\\.ex: @type t :: integer\\(\\)", typeTargets("@type t :: Dup13.<caret>t()"))
    }

    fun testATypeBelowAStopIsTheTarget() {
        caller(STOPS, "lib/m.ex")
        caller("defmodule S do\n  require M\n  M.m()\n  @type t :: term\nend", "lib/s.ex")
        caller("defmodule C do\n  @type a :: S.t()\nend")

        assertEquals("s.ex: @type t :: term", typeTargets("@type a :: S.<caret>t()"))
    }

    fun testATypeBelowAUseOfAModuleNotFoundIsTheTarget() {
        caller("defmodule S do\n  use Missing\n  @type t :: term\nend", "lib/s.ex")
        caller("defmodule C do\n  @type a :: S.t()\nend")

        assertEquals("s.ex: @type t :: term", typeTargets("@type a :: S.<caret>t()"))
    }

    fun testATypeAnotherModulesMacroInjectsHasItsTypeInTheMacroAsTheTarget() {
        caller("defmodule Q do\n  defmacro types do\n    quote do\n      @type t :: term\n    end\n  end\nend", "lib/q.ex")
        caller("defmodule U do\n  require Q\n  Q.types()\nend", "lib/u.ex")
        caller("defmodule C do\n  @type a :: U.t()\nend")

        assertEquals("q.ex: @type t :: term", typeTargets("@type a :: U.<caret>t()"))
    }

    /** The use names the type, so where the macro writes a name is where it opens. */
    fun testATypeNamedByAMacrosArgumentHasItsTypeInTheMacroAsTheTarget() {
        caller("defmodule Q do\n  defmacro deftype(name) do\n    quote do\n      @type unquote(name)() :: term\n    end\n  end\nend", "lib/q.ex")
        caller("defmodule U do\n  require Q\n  Q.deftype(:foo)\nend", "lib/u.ex")
        caller("defmodule C do\n  @type a :: U.foo()\nend")

        assertEquals("q.ex: @type unquote(name)() :: term", typeTargets("@type a :: U.<caret>foo()"))
    }

    /** As a function of such a module has. */
    fun testATypeOfAModuleModuleCreateMakesHasTheCreatingCallAsTheTarget() {
        caller(MODULE_CREATE)

        assertEquals("caller.ex: Module.create(S9.Created, quote(do: @type(t :: integer())), Macro.Env.location(__ENV__))", typeTargets("@type created :: S9.Created.<caret>t()"))
    }

    /** Elixir's answer: `Outer.Nested` has no `t`. */
    fun testATypeOnlyTheEnclosingModuleDefinesHasNoTarget() {
        caller("defmodule Outer do\n  @type t :: term\n  defmodule Nested do\n  end\nend", "lib/outer.ex")
        caller("defmodule C do\n  @type a :: Outer.Nested.t()\nend")

        assertEquals("none", typeTargets("@type a :: Outer.Nested.<caret>t()"))
    }

    fun testACompiledProtocolsDefaultTypeHasItsDecompiledTypeAsTheTarget() {
        attachSdkSources(module)
        caller("defmodule C do\n  @type a :: String.Chars.t()\nend")

        assertEquals("Elixir.String.Chars.beam.decompiled.ex: @type t :: term()", typeTargets("@type a :: String.Chars.<caret>t()"))
    }

    fun testATypeAUsedModuleInjectsHasItsTypeInTheUsedModuleAsTheTarget() {
        caller(using("Q"), "lib/q.ex")
        caller("defmodule U do\n  use Q\nend", "lib/u.ex")
        caller("defmodule C do\n  @type a :: U.t()\nend")

        assertEquals("q.ex: @type t :: term", typeTargets("@type a :: U.<caret>t()"))
    }

    fun testATypeOfAUseInTheModuleThatUsesItIsTheTarget() = assertUsedTypeIsTheTarget("quote")

    fun testATypeOfAUseOfAQuoteWithOptionsInTheModuleThatUsesItIsTheTarget() = assertUsedTypeIsTheTarget(QUOTE_WITH_OPTIONS)

    private fun assertUsedTypeIsTheTarget(quote: String) {
        addMixExs("app")
        caller(using("Q", quote = quote), "lib/q.ex")
        caller("defmodule U do\n  use Q\n  @type a :: t()\nend")

        assertEquals("q.ex: @type t :: term", typeTargets("@type a :: <caret>t()"))
    }

    fun testATypeWrittenAboveItInAQuoteIsTheTarget() = assertQuotedTypeIsTheTarget("quote")

    fun testATypeWrittenAboveItInAQuoteWithOptionsIsTheTarget() = assertQuotedTypeIsTheTarget(QUOTE_WITH_OPTIONS)

    private fun assertQuotedTypeIsTheTarget(quote: String) {
        addMixExs("app")
        caller(using("Q", "@type t :: term\n      @type a :: t()", quote))
        caller("defmodule U do\n  use Q\nend", "lib/u.ex")

        assertEquals("caller.ex: @type t :: term", typeTargets("@type a :: <caret>t()"))
    }

    fun testATypeAMacroOtherThanAUseWritesIsTheTargetInItsModule() {
        caller("defmodule Q do\n  defmacro types do\n    quote do\n      @type t :: term\n    end\n  end\nend", "lib/q.ex")
        caller("defmodule U do\n  require Q\n  Q.types()\n  @type a :: t()\nend")

        assertEquals("q.ex: @type t :: term", typeTargets("@type a :: <caret>t()"))
    }

    /** Elixir's answer: a nested module doesn't have the types of the module around it. */
    fun testATypeOnlyTheEnclosingModuleDefinesHasNoTargetInTheNestedOne() {
        caller("defmodule Outer do\n  @type t :: term\n  defmodule Nested do\n    @type a :: t()\n  end\nend")

        assertEquals("none", typeTargets("@type a :: <caret>t()"))
    }

    fun testATypeNamedInAQuoteIsThatOfTheModuleTheQuoteIsInjectedInto() {
        caller(using("Q", "@type a :: u()"))
        caller("defmodule U do\n  use Q\n  @type u :: atom\nend", "lib/u.ex")

        assertEquals("u.ex: @type u :: atom", typeTargets("@type a :: <caret>u()"))
    }

    /** The macro's own module isn't where the quoted code is compiled. */
    fun testATypeNamedInAQuoteNoModuleInjectsHasNoTarget() {
        caller("defmodule Q do\n  @type u :: atom\n  defmacro __using__(_) do\n    quote do\n      @type a :: u()\n    end\n  end\nend")

        assertEquals("none", typeTargets("@type a :: <caret>u()"))
    }

    fun testATypeBesideAnUnfinishedOneIsTheTarget() {
        caller("defmodule M do\n  @type foo\n  @type bar :: term\nend", "lib/m.ex")
        caller("defmodule C do\n  @type a :: M.bar()\nend")

        assertEquals("m.ex: @type bar :: term", typeTargets("@type a :: M.<caret>bar()"))
    }

    /** [actual] is one line [pattern] matches whole. */
    private fun assertMatches(pattern: String, actual: String) = assertTrue(actual, Regex(pattern).matches(actual))

    /** [marked]'s targets, each as [typeOf] renders it. */
    private fun typeTargets(marked: String): String = destinations(marked, ::typeOf)

    /**
     * What one ask of the type at [marked] resolves to, `none` for nothing. Go to Declaration asks more than once, and an
     * ask after the first may find the warm-up the first started has run.
     */
    private fun firstAsk(marked: String): String {
        myFixture.caret(CALLER, marked)
        val leaf = myFixture.file.findElementAt(myFixture.caretOffset)!!

        return onPooledThread {
            read {
                val call = leaf.enclosingCall { it is Qualified }!!
                TypeReference(call, TextRange.EMPTY_RANGE).resolveReference().joinToString("\n").ifEmpty { "none" }
            }
        }
    }

    /** [destination]'s file and the first line of the type, or else the call, that declares it. */
    private fun typeOf(destination: PsiElement): String {
        val declaring = destination.enclosingCall { TypeElement.`is`(it) } ?: destination.enclosingCall { true }

        return "${destination.containingFile.name}: ${(declaring ?: destination).text.lineSequence().first()}"
    }

    private companion object {
        const val NOT_YET_EXPANDED = """defmodule Other do
  @type t :: integer()
end
"""

        const val OF_NOT_YET_EXPANDED = """defmodule Asker do
  @type t :: Other.t()
end
"""
    }
}
