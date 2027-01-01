package org.elixir_lang.expander

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.util.io.FileUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.testFramework.IndexingTestUtil
import org.elixir_lang.beam.psi.TypeDefinition as BeamTypeDefinition
import org.elixir_lang.declaration.CandidateSource
import org.elixir_lang.declaration.ModuleTypes
import org.elixir_lang.declaration.QualifiedModule
import org.elixir_lang.declaration.TypeFound
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.underTheAssertionKey
import org.elixir_lang.documentation.CompiledBuild
import org.elixir_lang.documentation.addCompiledLibrary
import org.elixir_lang.documentation.addCompiledSource
import org.elixir_lang.expander.ExpanderSourceRows.call
import org.elixir_lang.expander.ExpanderSourceRows.modulars
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.TypeQualifierShapes.ALIASED
import org.elixir_lang.expander.TypeQualifierShapes.ASSUMED
import org.elixir_lang.expander.TypeQualifierShapes.CURRENT_MODULE_NESTED
import org.elixir_lang.expander.TypeQualifierShapes.DUPLICATED
import org.elixir_lang.expander.TypeQualifierShapes.ERLANG_QUEUE
import org.elixir_lang.expander.TypeQualifierShapes.MODULE_CREATE
import org.elixir_lang.expander.TypeQualifierShapes.NESTED_BEFORE_AND_AFTER
import org.elixir_lang.expander.TypeQualifierShapes.NOT_KNOWN
import org.elixir_lang.expander.TypeQualifierShapes.STOPS
import org.elixir_lang.expander.TypeQualifierShapes.inBothArms
import org.elixir_lang.expander.TypeQualifierShapes.using
import org.elixir_lang.intellij_elixir.Quoter
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.scope.WalkTestSupport
import org.elixir_lang.psi.scope.call_definition_clause.LegacyWalkSource
import java.io.File
import kotlin.time.Duration.Companion.seconds

/** The types each source finds in the module it holds for a qualified type's qualifier, or where an unqualified one is, and whether it knows them all. */
class ModuleTypesTest : LegSdkFixtureTestCase() {
    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
    }

    override fun setUpSdk(sdk: Sdk) {
        enableExpander(myFixture.testRootDisposable)
    }

    fun testEachKindOfTypeASourceModuleWritesIsKnown() {
        caller("defmodule T do\n  @type a :: term\n  @typep b :: term\n  @opaque c(x) :: x\n  @type u :: b\nend", "lib/t.ex")

        assertEquals(
            """
            Known Elixir.T.a/0 t.ex: @type a :: term
            Known Elixir.T.b/0 t.ex: @typep b :: term
            Known Elixir.T.c/1 t.ex: @opaque c(x) :: x
            Known
            Known
            """.trimIndent(),
            types("T.a()", "T.b()", "T.c(atom)", "T.c()", "T.nope()"),
        )
    }

    /** Elixir refuses `Outer.Nested.t()` where only `Outer` defines `t`. */
    fun testATypeOfTheEnclosingModuleIsNotTheNestedOnes() {
        caller("defmodule Outer do\n  @type t :: term\n  defmodule Nested do\n  end\nend", "lib/outer.ex")

        assertEquals("Known", types("Outer.Nested.t()"))
    }

    fun testATypeBelowAStopIsWhereItIsWritten() {
        caller(STOPS, "lib/m.ex")
        caller("defmodule T do\n  require M\n  @type a :: term\n  M.m()\n  @type b :: term\nend", "lib/t.ex")

        assertEquals(
            "Partial Elixir.T.a/0 t.ex: @type a :: term\nPartial Elixir.T.b/0 t.ex: @type b :: term\nPartial",
            types("T.a()", "T.b()", "T.nope()"),
        )
    }

    fun testATypeBelowAUseOfAModuleNotFoundIsWhereItIsWritten() {
        caller("defmodule T do\n  use Missing\n  @type a :: term\nend", "lib/t.ex")

        assertEquals("Partial Elixir.T.a/0 t.ex: @type a :: term\nPartial", types("T.a()", "T.nope()"))
    }

    fun testAModuleEditedToRaiseHasTheTypesItWritesNow() {
        val file = caller("defmodule T do\n  @type a :: term\nend", "lib/t.ex")
        held(file)
        edit(project, file, "defmodule T do\n  @type b :: term\n  defoverridable nope: 0\n  @type a :: atom\nend\n")

        assertEquals(
            "Partial Elixir.T.a/0 t.ex: @type a :: atom\nPartial Elixir.T.b/0 t.ex: @type b :: term\nPartial",
            types("T.a()", "T.b()", "T.nope()"),
        )
    }

    fun testATypeNamedByAnUnquoteLeavesTheOthersFound() {
        caller("defmodule T do\n  name = :foo\n  @type a :: term\n  @type unquote(name)() :: term\nend", "lib/t.ex")

        assertEquals("Partial\nPartial Elixir.T.a/0 t.ex: @type a :: term", types("T.foo()", "T.a()"))
    }

    /** What the project's config gives decides whether the module defines the type. */
    fun testATypeUnderAnAssumedConditionLeavesTheOthersFound() {
        caller("defmodule T do\n  @type a :: term\n  if Application.get_env(:t, :typed) do\n    @type b :: term\n  end\nend", "lib/t.ex")

        assertEquals(
            "Partial Elixir.T.a/0 t.ex: @type a :: term\nPartial Elixir.T.b/0 t.ex: @type b :: term",
            types("T.a()", "T.b()"),
        )
    }

    fun testAnUnfinishedTypeIsNoneOfTheModules() {
        caller("defmodule T do\n  @type foo\n  @type bar :: term\nend", "lib/t.ex")

        assertEquals("Known\nKnown Elixir.T.bar/0 t.ex: @type bar :: term", types("T.foo()", "T.bar()"))
    }

    fun testAProtocolsDefaultTypeIsAtTheProtocol() {
        caller("defprotocol P do\n  def f(t)\nend", "lib/p.ex")

        val known = if (protocolsCompile(legLevel())) "Known" else "Partial"
        assertEquals("$known Elixir.P.t/0 p.ex: defprotocol P do\n$known", types("P.t()", "P.nope()"))
    }

    fun testAStoppedProtocolsDefaultTypeIsAtTheProtocol() {
        caller(STOPS, "lib/m.ex")
        caller("defprotocol P do\n  require M\n  M.m()\n  def f(t)\nend", "lib/p.ex")

        assertEquals("Partial Elixir.P.t/0 p.ex: defprotocol P do\nPartial", types("P.t()", "P.nope()"))
    }

    fun testAStoppedProtocolsOwnTypeIsWhereItIsWritten() {
        caller(STOPS, "lib/m.ex")
        caller("defprotocol P do\n  require M\n  M.m()\n  @type t :: atom\n  def f(t)\nend", "lib/p.ex")

        assertEquals("Partial Elixir.P.t/0 p.ex: @type t :: atom", types("P.t()"))
    }

    fun testATypeAUsedModuleInjectsIsWhereTheUsedModuleWritesIt() {
        caller(using("Q"), "lib/q.ex")
        caller("defmodule U do\n  use Q\nend", "lib/u.ex")

        assertEquals("Known Elixir.U.t/0 q.ex: @type t :: term\nKnown", types("U.t()", "U.nope()"))
    }

    fun testATypeACompiledModuleInjectsIsInItsAttachedSource() {
        myFixture.addCompiledLibrary(using("Compiled"), CompiledBuild("Injecting"), sources = true)
        caller("defmodule U do\n  use Injecting\nend", "lib/u.ex")

        assertMatches("Known Elixir\\.U\\.t/0 [^:]*\\.ex: @type t :: term", types("U.t()"))
    }

    fun testATypeACompiledModuleInjectsWithNoSourceIsAtTheMacro() {
        myFixture.addCompiledLibrary(using("Compiled"), CompiledBuild("Injecting"))
        caller("defmodule U do\n  use Injecting\nend", "lib/u.ex")

        assertMatches("Known Elixir\\.U\\.t/0 Elixir\\.Injecting\\.beam.*: defmacro __using__\\(.*", types("U.t()"))
    }

    fun testACompiledModulesTypesAreWhereItsAttachedSourceWritesThem() {
        attachSdkSources(module)

        assertEquals("Known Elixir.String.t/0 string.ex: @type t :: binary\nKnown", types("String.t()", "String.nope()"))
    }

    /** The source's `defprotocol` writes no `t`. */
    fun testACompiledTypeItsAttachedSourceDoesNotWriteIsTheBeams() {
        attachSdkSources(module)

        assertEquals("Known Elixir.String.Chars.t/0 Elixir.String.Chars.beam", types("String.Chars.t()"))
    }

    fun testACompiledModulesTypesWithNoSourceAreTheBeams() =
        assertEquals("Known Elixir.String.t/0 Elixir.String.beam\nKnown", types("String.t()", "String.nope()"))

    fun testTheTypesOfABeamWithNoDebugInfoAreNotKnown() {
        addUnread()

        assertEquals("Partial", types(":no_debug_info.t()"))
    }

    fun testATypeOfABeamWithNoDebugInfoIsWhereItsAttachedSourceWritesIt() {
        myFixture.addCompiledLibrary("defmodule Compiled do\n  @type t :: term\nend", CompiledBuild("Stripped", debugInfo = false), sources = true)

        assertMatches("Partial Elixir\\.Stripped\\.t/0 [^:]*\\.ex: @type t :: term\nPartial", types("Stripped.t()", "Stripped.nope()"))
    }

    /** What the project's config gives decides which of the two is compiled. */
    fun testTheTypesOfAModuleDefinedInBothArmsOfAnAssumedConditionAreNotKnown() {
        caller(inBothArms(ASSUMED), "lib/both.ex")

        assertEquals(
            "Partial Elixir.Both.a/0 both.ex: @type a :: term\nPartial Elixir.Both.b/0 both.ex: @type b :: term",
            types("Both.a()", "Both.b()"),
        )
    }

    fun testTheTypesOfAModuleDefinedInBothArmsOfAConditionNotKnownAreNotKnown() {
        caller(inBothArms(NOT_KNOWN), "lib/both.ex")

        assertEquals(
            "Partial Elixir.Both.a/0 both.ex: @type a :: term\nPartial Elixir.Both.b/0 both.ex: @type b :: term\nPartial",
            types("Both.a()", "Both.b()", "Both.nope()"),
        )
    }

    /** The nested module's code past the stop may write the module around it. */
    fun testTheTypesOfAModuleWhoseNestedModuleStopsAreNotAllKnown() {
        caller(STOPS, "lib/m.ex")
        caller("defmodule T do\n  @type a :: term\n  defmodule N do\n    require M\n    M.m()\n  end\nend", "lib/t.ex")

        assertEquals("Partial Elixir.T.a/0 t.ex: @type a :: term\nPartial", types("T.a()", "T.nope()"))
    }

    fun testATypeOfAModuleInTwoSourcesIsInBoth() {
        caller(DUPLICATED, "lib/dup_a.ex")
        caller(DUPLICATED, "lib/dup_b.ex")

        assertEquals(
            "Known Elixir.Dup13.t/0 dup_a.ex: @type t :: integer() | Elixir.Dup13.t/0 dup_b.ex: @type t :: integer()\nKnown",
            types("Dup13.t()", "Dup13.nope()"),
        )
    }

    fun testWhereOneOfTwoSourcesStopsTheTypesAreNotAllKnown() {
        caller(STOPS, "lib/m.ex")
        caller(DUPLICATED, "lib/dup_a.ex")
        caller("defmodule Dup13 do\n  require M\n  M.m()\nend", "lib/dup_b.ex")

        assertEquals("Partial Elixir.Dup13.t/0 dup_a.ex: @type t :: integer()\nPartial", types("Dup13.t()", "Dup13.nope()"))
    }

    fun testATypeOfAModuleModuleCreateMakesIsAtTheCreatingCall() {
        val file = caller(MODULE_CREATE, "lib/s9.ex")

        assertEquals(
            "Known Elixir.S9.Created.t/0 s9.ex: Module.create(S9.Created, quote(do: @type(t :: integer())), Macro.Env.location(__ENV__))",
            typesIn(file, CREATED),
        )
    }

    /** Elixir leaves an unused `@typep` out of the `.beam`. */
    fun testATypeOfAnyArityIsEachOneTheBeamHas() {
        myFixture.addCompiledLibrary(
            "defmodule Compiled do\n  name = :t\n  @type t(a) :: a\n  @type unquote(name)(a, b) :: {a, b}\n  @typep t(a, b, c) :: {a, b, c}\nend",
            CompiledBuild("Typed"),
            sources = true,
        )

        assertMatches(
            "Known Elixir\\.Typed\\.t/1 [^:|]*\\.ex: @type t\\(a\\) :: a \\| Elixir\\.Typed\\.t/2 Elixir\\.Typed\\.beam",
            types("Typed.$ANY_ARITY"),
        )
    }

    fun testATypeOfAnyArityIsTheOneFoundAndTheOneWrittenBelowAStop() {
        caller(STOPS, "lib/m.ex")
        caller("defmodule T do\n  require M\n  @type t(a) :: a\n  M.m()\n  @type t(a, b) :: {a, b}\nend", "lib/t.ex")

        assertEquals("Partial Elixir.T.t/1 t.ex: @type t(a) :: a | Elixir.T.t/2 t.ex: @type t(a, b) :: {a, b}", types("T.$ANY_ARITY"))
    }

    fun testATypeOfAnyArityOfAStoppedProtocolIsTheDefaultTypeToo() {
        caller(STOPS, "lib/m.ex")
        caller("defprotocol P do\n  require M\n  M.m()\n  @type t(a) :: a\n  def f(t)\nend", "lib/p.ex")

        assertEquals("Partial Elixir.P.t/0 p.ex: defprotocol P do | Elixir.P.t/1 p.ex: @type t(a) :: a", types("P.$ANY_ARITY"))
    }

    fun testATypeOfAnyArityIsEachOneACompiledMacroInjects() {
        myFixture.addCompiledLibrary(using("Compiled", "@type t(a) :: a\n      @type t(a, b) :: {a, b}"), CompiledBuild("Injecting"))
        caller("defmodule U do\n  use Injecting\nend", "lib/u.ex")

        assertMatches("Known Elixir\\.U\\.t/1 $INJECTING \\| Elixir\\.U\\.t/2 $INJECTING", types("U.$ANY_ARITY"))
    }

    fun testATypeOfAnyArityOfAModuleInTwoSourcesIsEachOneInBoth() {
        myFixture.addCompiledLibrary(using("Compiled", "@type t(a) :: a\n      @type t(a, b) :: {a, b}"), CompiledBuild("Injecting"))
        caller("defmodule U do\n  use Injecting\nend", "lib/u_a.ex")
        caller("defmodule U do\n  use Injecting\nend", "lib/u_b.ex")

        assertMatches("Known Elixir\\.U\\.t/1 $INJECTING \\| Elixir\\.U\\.t/2 $INJECTING", types("U.$ANY_ARITY"))
    }

    fun testTheWalkFindsATypeOfAnyArityAtEach() {
        caller("defmodule Outer do\n  @type t(a, b, c) :: {a, b, c}\n  defmodule T do\n    @type t(a) :: a\n    @type t(a, b) :: {a, b}\n  end\nend", "lib/t.ex")

        assertEquals(
            "Known Elixir.Outer.T.t/1 t.ex: @type t(a) :: a | Elixir.Outer.T.t/2 t.ex: @type t(a, b) :: {a, b}",
            types("Outer.T.$ANY_ARITY", source = LegacyWalkSource),
        )
    }

    fun testTheWalkFindsATypeOfAnyArityOfAProtocolAtItsDefaultTypeToo() {
        caller("defprotocol P do\n  @type t(a) :: a\n  def f(t)\nend", "lib/p.ex")

        assertEquals(
            "Known Elixir.P.t/0 p.ex: defprotocol P do | Elixir.P.t/1 p.ex: @type t(a) :: a",
            types("P.$ANY_ARITY", source = LegacyWalkSource),
        )
    }

    fun testTheWalkFindsAnAliasedModulesType() {
        val file = caller(ALIASED, "lib/s2.ex")

        assertEquals(
            "Known Elixir.Foo.Bar.t/0 s2.ex: @type t :: integer()",
            typesIn(file, "@type t :: Bar.t()", LegacyWalkSource),
        )
    }

    fun testTheWalkFindsANestedModulesTypeAfterItIsDefined() {
        val file = caller(NESTED_BEFORE_AND_AFTER, "lib/s3.ex")

        assertEquals(
            "Known Elixir.Outer.Inner.t/0 s3.ex: @type t :: integer()",
            typesIn(file, "@type later :: Inner.t()", LegacyWalkSource),
        )
    }

    fun testTheWalkFindsTheTypeOfAModuleUnderTheCurrentOne() {
        val file = caller(CURRENT_MODULE_NESTED, "lib/s5.ex")

        assertEquals(
            "Known Elixir.S5.Sub.t/0 s5.ex: @type t :: integer()",
            typesIn(file, "@type sub :: __MODULE__.Sub.t()", LegacyWalkSource),
        )
    }

    fun testTheWalkFindsAnErlangModulesType() {
        addOtpStdlib(module, myFixture.testRootDisposable)
        val file = caller(ERLANG_QUEUE, "lib/s11.ex")

        assertEquals("Known queue.queue/0 queue.beam", typesIn(file, "@type t :: :queue.queue()", LegacyWalkSource))
    }

    fun testTheWalkFindsTheTypesOfCompiledModulesWhoseAtomsAreWrittenInQuotes() {
        myFixture.addCompiledSource(
            "defmodule :\"Elixir.foo\" do\n  @type t :: term\nend\n\ndefmodule :\"foo-bar\" do\n  @type t :: term\nend",
            sources = emptyList(),
        )

        assertEquals(
            "Known Elixir.foo.t/0 Elixir.foo.beam\nKnown foo-bar.t/0 foo-bar.beam",
            types(":\"Elixir.foo\".t()", ":\"foo-bar\".t()", source = LegacyWalkSource),
        )
    }

    /** The walk goes on into the modules around the one it holds. */
    fun testTheWalkFindsATypeOfTheEnclosingModuleAsThatModules() {
        caller("defmodule Outer do\n  @type t :: term\n  defmodule Nested do\n  end\nend", "lib/outer.ex")

        assertEquals("Known Elixir.Outer.t/0 outer.ex: @type t :: term", types("Outer.Nested.t()", source = LegacyWalkSource))
    }

    fun testTheWalkFindsATypeAUsedModuleInjectsAsTheUsingModules() {
        caller(using("Q"), "lib/q.ex")
        caller("defmodule U do\n  use Q\nend", "lib/u.ex")

        assertEquals("Known Elixir.U.t/0 q.ex: @type t :: term", types("U.t()", source = LegacyWalkSource))
    }

    fun testTheWalkFindsAProtocolsDefaultTypeAtTheProtocol() {
        caller("defprotocol P do\n  def f(t)\nend", "lib/p.ex")

        assertEquals("Known Elixir.P.t/0 p.ex: defprotocol P do", types("P.t()", source = LegacyWalkSource))
    }

    fun testTheWalkFindsNoneOfATypesParameters() {
        caller("defmodule T do\n  @type box(a) :: a\nend", "lib/t.ex")

        assertEquals("Known", types("T.a()", source = LegacyWalkSource))
    }

    fun testTheWalkDoesNotKnowTheTypesOfABeamWithNoDebugInfo() {
        addUnread()

        assertEquals("Partial", types(":no_debug_info.t()", source = LegacyWalkSource))
    }

    fun testTheWalkFindsATypeOfTheModuleTheNameIsIn() {
        val file = caller("defmodule T do\n  @type a :: term\n  @type c0 :: a()\n  @type c1 :: nope()\nend", "lib/t.ex")

        assertEquals("Known Elixir.T.a/0 t.ex: @type a :: term", localTypesIn(file, "@type c0 :: a()", LegacyWalkSource))
        assertEquals("Known", localTypesIn(file, "@type c1 :: nope()", LegacyWalkSource))
    }

    fun testTheWalkFindsATypeAUsedModuleInjectsAsTheModulesTheNameIsIn() {
        caller(using("Q"), "lib/q.ex")
        val file = caller("defmodule U do\n  use Q\n  @type c :: t()\nend", "lib/u.ex")

        assertEquals("Known Elixir.U.t/0 q.ex: @type t :: term", localTypesIn(file, "@type c :: t()", LegacyWalkSource))
    }

    fun testTheWalkFindsABuiltinTypeInErlang() {
        addOtpErts(module, myFixture.testRootDisposable)
        val file = caller("defmodule T do\n  @type c :: integer()\nend", "lib/t.ex")

        assertEquals("Known erlang.integer/0 erlang.beam", localTypesIn(file, "@type c :: integer()", LegacyWalkSource))
    }

    fun testTheWalkDoesNotKnowTheBuiltinTypesWithNoErlangModule() {
        removeErlang()
        val file = caller("defmodule T do\n  @type c :: integer()\nend", "lib/t.ex")

        assertEquals("Partial", localTypesIn(file, "@type c :: integer()", LegacyWalkSource))
    }

    /** The module that defines it is each one the `quote` is injected into. */
    fun testTheWalkFindsATypeOfTheSameQuoteAsNoModules() {
        val file = caller("defmodule M do\n  defmacro m do\n    quote do\n      @type t :: term\n      @type c :: t()\n    end\n  end\nend", "lib/m.ex")

        assertEquals("Known null.t/0 m.ex: @type t :: term", localTypesIn(file, "@type c :: t()", LegacyWalkSource))
    }

    /** The walk goes on into the modules around the one the name is in. */
    fun testTheWalkFindsATypeOfTheEnclosingModuleFromANestedOne() {
        val file = caller("defmodule Outer do\n  @type t :: term\n  defmodule Nested do\n    @type c :: t()\n  end\nend", "lib/outer.ex")

        assertEquals("Known Elixir.Outer.t/0 outer.ex: @type t :: term", localTypesIn(file, "@type c :: t()", LegacyWalkSource))
    }

    fun testTheWalkDoesNotKnowTheTypesBesideOneWithASplicedParameter() {
        val file = caller("defmodule T do\n  args = []\n  @type t(unquote_splicing(args)) :: term\n  @type c :: t()\nend", "lib/t.ex")

        assertEquals("Partial", localTypesIn(file, "@type c :: t()", LegacyWalkSource))
    }

    fun testAnUnqualifiedTypeIsThatOfTheModuleItIsIn() {
        val file = caller("defmodule T do\n  @type c0 :: a()\n  @type c1 :: nope()\n  @typep a :: term\nend", "lib/t.ex")

        assertEquals("Known Elixir.T.a/0 t.ex: @typep a :: term", localTypesIn(file, "@type c0 :: a()"))
        assertEquals("Known", localTypesIn(file, "@type c1 :: nope()"))
    }

    fun testAnUnqualifiedTypeOfAnyArityIsEachTheModuleDefines() {
        val file = caller("defmodule T do\n  args = []\n  @type t(a) :: a\n  @type t(a, b) :: {a, b}\n  @type c :: $ANY_ARITY\nend", "lib/t.ex")

        for (source in listOf(ExpanderSource, LegacyWalkSource)) {
            assertEquals(
                "Known Elixir.T.t/1 t.ex: @type t(a) :: a | Elixir.T.t/2 t.ex: @type t(a, b) :: {a, b}",
                localTypesIn(file, "@type c :: $ANY_ARITY", source),
            )
        }
    }

    fun testAQuotedTypeOfAnyArityIsEachOfTheModuleTheQuoteIsExpandedIn() {
        val file = caller("defmodule M do\n  defmacro m(args) do\n    quote do\n      @type c :: $ANY_ARITY\n    end\n  end\nend", "lib/m.ex")
        caller("defmodule U do\n  require M\n  @type t(a) :: a\n  @type t(a, b) :: {a, b}\n  M.m([1, 2])\nend", "lib/u.ex")

        assertEquals(
            "Partial Elixir.U.t/1 u.ex: @type t(a) :: a | Elixir.U.t/2 u.ex: @type t(a, b) :: {a, b}",
            localTypesIn(file, "@type c :: $ANY_ARITY"),
        )
    }

    /** A name of any arity may be the built-in type's and the module's. */
    fun testAnUnqualifiedBuiltinTypeOfAnyArityIsTheModulesAndErlangs() {
        addOtpErts(module, myFixture.testRootDisposable)
        val list = "list(unquote_splicing(args))"
        val file = caller("defmodule T do\n  args = []\n  @type list(a, b) :: {a, b}\n  @type c :: $list\nend", "lib/t.ex")

        for (source in listOf(ExpanderSource, LegacyWalkSource)) {
            assertEquals(
                "Known Elixir.T.list/2 t.ex: @type list(a, b) :: {a, b} | erlang.list/0 erlang.beam | erlang.list/1 erlang.beam",
                localTypesIn(file, "@type c :: $list", source),
            )
        }
    }

    fun testAnUnqualifiedBuiltinTypeOfOneArgumentOrMoreIsNotErlangsOfNone() {
        addOtpErts(module, myFixture.testRootDisposable)
        val list = "list(term(), unquote_splicing(args))"
        val file = caller("defmodule T do\n  args = []\n  @type c :: $list\nend", "lib/t.ex")

        for (source in listOf(ExpanderSource, LegacyWalkSource)) {
            assertEquals("Known erlang.list/1 erlang.beam", localTypesIn(file, "@type c :: $list", source))
        }
    }

    fun testAnUnqualifiedTypeAUsedModuleInjectsIsWhereTheUsedModuleWritesIt() {
        caller(using("Q"), "lib/q.ex")
        val file = caller("defmodule U do\n  use Q\n  @type c :: t()\nend", "lib/u.ex")

        assertEquals("Known Elixir.U.t/0 q.ex: @type t :: term", localTypesIn(file, "@type c :: t()"))
    }

    /** Elixir refuses `t()` in `Nested` where only `Outer` defines `t`. */
    fun testAnUnqualifiedTypeIsNotThatOfTheEnclosingModule() {
        val file = caller("defmodule Outer do\n  @type t :: term\n  defmodule Nested do\n    @type c :: t()\n  end\nend", "lib/outer.ex")

        assertEquals("Known", localTypesIn(file, "@type c :: t()"))
    }

    fun testABuiltinTypeIsErlangs() {
        addOtpErts(module, myFixture.testRootDisposable)
        val file = caller("defmodule T do\n  @type c :: integer()\nend", "lib/t.ex")

        assertEquals("Known erlang.integer/0 erlang.beam", localTypesIn(file, "@type c :: integer()"))
    }

    fun testABuiltinTypeWithNoErlangModuleIsNotKnown() {
        removeErlang()
        val file = caller("defmodule T do\n  @type c :: integer()\nend", "lib/t.ex")

        assertEquals("Partial", localTypesIn(file, "@type c :: integer()"))
    }

    fun testTheTypesBesideOneWithASplicedParameterAreNotKnown() {
        val file = caller("defmodule T do\n  args = []\n  @type t(unquote_splicing(args)) :: term\n  @type c :: t()\nend", "lib/t.ex")

        assertEquals("Partial", localTypesIn(file, "@type c :: t()"))
    }

    fun testAnUnqualifiedTypeBelowAStopIsWhereItIsWritten() {
        caller(STOPS, "lib/m.ex")
        val file = caller(
            "defmodule T do\n  require M\n  @type a :: term\n  M.m()\n  @type b :: term\n  @type c0 :: a()\n  @type c1 :: b()\n  @type c2 :: nope()\nend",
            "lib/t.ex",
        )

        assertEquals("Partial Elixir.T.a/0 t.ex: @type a :: term", localTypesIn(file, "@type c0 :: a()"))
        assertEquals("Partial Elixir.T.b/0 t.ex: @type b :: term", localTypesIn(file, "@type c1 :: b()"))
        assertEquals("Partial", localTypesIn(file, "@type c2 :: nope()"))
    }

    fun testAnUnqualifiedTypeInAModuleNestedBelowAStopIsThatModules() {
        caller(STOPS, "lib/m.ex")
        val file = caller(
            "defmodule T do\n  require M\n  @type a :: term\n  M.m()\n  defmodule N do\n    @type b :: term\n    @type c0 :: a()\n    @type c1 :: b()\n  end\nend",
            "lib/t.ex",
        )

        assertEquals("Partial", localTypesIn(file, "@type c0 :: a()"))
        assertEquals("Partial Elixir.T.N.b/0 t.ex: @type b :: term", localTypesIn(file, "@type c1 :: b()"))
    }

    /** The module that raises ends the file's run, so the one below it is never compiled. */
    fun testAnUnqualifiedTypeInAModuleTheRunNeverReachedIsWhereItIsWritten() {
        val file = caller(
            "defmodule Raises do\n  raise \"no\"\nend\n\ndefmodule T do\n  @type a :: term\n  @type c0 :: a()\n  @type c1 :: nope()\nend",
            "lib/t.ex",
        )

        assertEquals("Partial Elixir.T.a/0 t.ex: @type a :: term", localTypesIn(file, "@type c0 :: a()"))
        assertEquals("Partial", localTypesIn(file, "@type c1 :: nope()"))
    }

    fun testAnUnqualifiedTypeInAModuleEditedToRaiseIsThatOfItsLastCompleteRun() {
        caller(using("Q"), "lib/q.ex")
        val file = caller("defmodule U do\n  use Q\n  @type c :: t()\nend", "lib/u.ex")
        held(file)
        edit(project, file, "defmodule U do\n  use Q\n  defoverridable nope: 0\n  @type c :: t()\nend\n")

        assertEquals("Partial Elixir.U.t/0 q.ex: @type t :: term", localTypesIn(file, "@type c :: t()"))
    }

    /** Which modules inject the `quote` is never known to be all of them. */
    fun testAnUnqualifiedTypeInAQuoteIsThatOfEachModuleTheQuoteIsInjectedInto() {
        val file = caller(
            "defmodule Q do\n  @type u :: term\n  defmacro __using__(_) do\n    quote do\n      @type t :: term\n      @type c0 :: t()\n      @type c1 :: u()\n    end\n  end\nend",
            "lib/q.ex",
        )
        caller("defmodule A do\n  use Q\n  @type u :: atom\nend", "lib/a.ex")
        caller("defmodule B do\n  @type u :: pid\n  use Q\nend", "lib/b.ex")
        caller("defmodule C do\nend", "lib/c.ex")

        assertMatches("Partial Elixir\\.[AB]\\.t/0 q\\.ex: @type t :: term", localTypesIn(file, "@type c0 :: t()"))
        assertEquals(
            "Partial Elixir.A.u/0 a.ex: @type u :: atom | Elixir.B.u/0 b.ex: @type u :: pid",
            localTypesIn(file, "@type c1 :: u()"),
        )
    }

    fun testAnUnqualifiedTypeInAQuoteNoModuleInjectsIsOnlyABuiltinOne() {
        addOtpErts(module, myFixture.testRootDisposable)
        val file = caller(
            "defmodule Q do\n  @type u :: term\n  defmacro m do\n    quote do\n      @type c0 :: u()\n      @type c1 :: integer()\n    end\n  end\nend",
            "lib/q.ex",
        )

        assertEquals("Partial", localTypesIn(file, "@type c0 :: u()"))
        assertEquals("Partial erlang.integer/0 erlang.beam", localTypesIn(file, "@type c1 :: integer()"))
    }

    fun testAnUnqualifiedTypeInNoModuleIsNotKnown() {
        val file = caller("@type c :: nope()", "lib/t.ex")

        assertEquals("Partial", localTypesIn(file, "@type c :: nope()"))
    }

    fun testWithNoSdkAnUnqualifiedTypeIsWhereItsModuleWritesIt() {
        val file = caller(
            "defmodule Outer do\n  @type t :: term\n  defmodule T do\n    @type a :: term\n    @type c0 :: a()\n    @type c1 :: t()\n  end\nend",
            "lib/t.ex",
        )
        ModuleRootModificationUtil.setModuleSdk(module, null)

        assertEquals("Partial Elixir.Outer.T.a/0 t.ex: @type a :: term", localTypesIn(file, "@type c0 :: a()"))
        assertEquals("Partial", localTypesIn(file, "@type c1 :: t()"))
    }

    fun testWithNoSdkABuiltinTypeIsErlangsInALibrary() {
        addOtpErts(module, myFixture.testRootDisposable)
        val file = caller(
            "defmodule T do\n  @type list :: term\n  @type c0 :: integer()\n  @type c1 :: list()\n  defmacro m do\n    quote do\n      @type c2 :: atom()\n    end\n  end\nend",
            "lib/t.ex",
        )
        ModuleRootModificationUtil.setModuleSdk(module, null)

        assertEquals("Partial erlang.integer/0 erlang.beam", localTypesIn(file, "@type c0 :: integer()"))
        assertEquals("Partial Elixir.T.list/0 t.ex: @type list :: term", localTypesIn(file, "@type c1 :: list()"))
        assertEquals("Partial erlang.atom/0 erlang.beam", localTypesIn(file, "@type c2 :: atom()"))
    }

    /** As in a commit's diff, where another module has an Erlang of its own. */
    fun testWithNoSdkABuiltinTypeInADiffsCopyIsItsModulesErlangs() {
        addOtpErts(module, myFixture.testRootDisposable)
        val file = caller("defmodule T do\n  @type c :: integer()\nend", "lib/t.ex")
        val erts = FileUtil.createTempDirectory("erts", null)
        legBeam("erlang")!!.copyTo(File(erts, "erlang.beam"))
        WalkTestSupport.addLibrary(project, newModule("other") {}, myFixture.testRootDisposable, "other-erts", erts)
        ModuleRootModificationUtil.setModuleSdk(module, null)

        assertEquals("Partial erlang.integer/0 erlang.beam", localTypesIn(file, "@type c :: integer()"))
        assertEquals("Partial erlang.integer/0 erlang.beam", localTypesIn(diffCopyOf(file), "@type c :: integer()"))
    }

    fun testWithNoSdkWhileIndexingABuiltinTypeIsNotKnown() {
        addOtpErts(module, myFixture.testRootDisposable)
        val file = caller("defmodule T do\n  @type c :: integer()\nend", "lib/t.ex")
        ModuleRootModificationUtil.setModuleSdk(module, null)

        assertEquals(
            "Partial",
            DumbModeTestUtils.computeInDumbModeSynchronously<String>(project) { localTypesIn(file, "@type c :: integer()") },
        )
    }

    /** On the EDT, which may not expand. */
    fun testABuiltinTypeInAFileNotExpandedYetIsNotKnown() {
        addOtpErts(module, myFixture.testRootDisposable)
        val file = caller("defmodule T do\n  @type c :: integer()\nend", "lib/t.ex")

        assertEquals("Partial", underTheAssertionKey(myFixture.testRootDisposable) { localTypesIn(file, "@type c :: integer()") })
    }

    fun testWhileIndexingAnUnqualifiedTypeIsNotKnown() {
        val file = caller("defmodule T do\n  @type a :: term\n  @type c :: a()\nend", "lib/t.ex")

        assertEquals(
            "Partial",
            DumbModeTestUtils.computeInDumbModeSynchronously<String>(project) { localTypesIn(file, "@type c :: a()") },
        )
    }

    /** As a link in a `@moduledoc` names a type. */
    fun testTheTypesNamedFromAModuleAreItsOwn() {
        val file = caller("defmodule Outer do\n  @type a :: term\n  defmodule T do\n    @type b :: term\n  end\nend", "lib/t.ex")
        val (nested) = modulars(file, "defmodule T")

        assertEquals("Known", localTypesAt(nested, "a"))
        assertEquals("Known Elixir.Outer.T.b/0 t.ex: @type b :: term", localTypesAt(nested, "b"))
    }

    /** As a link in a `.beam`'s documentation names a type. */
    fun testTheTypesNamedFromABeamAreItsModules() {
        addOtpErts(module, myFixture.testRootDisposable)
        val string = read { NameIndex.modulars(project, GlobalSearchScope.allScope(project), "String").single() }

        assertEquals("Known Elixir.String.t/0 Elixir.String.beam", localTypesAt(string, "t"))
        assertEquals("Known erlang.integer/0 erlang.beam", localTypesAt(string, "integer"))
        assertEquals("Known", localTypesAt(string, "nope"))
    }

    /** Takes `erlang.beam` out of the SDK, whose OTP `ebin`s may hold it. */
    private fun removeErlang() {
        WriteAction.runAndWait<Throwable> {
            ModuleRootManager.getInstance(module).sdk!!.sdkModificator.apply {
                getRoots(OrderRootType.CLASSES).filter { it.findChild("erlang.beam") != null }.forEach { removeRoot(it, OrderRootType.CLASSES) }
                commitChanges()
            }
        }
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    private fun addUnread() = WalkTestSupport.addLibrary(project, module, myFixture.testRootDisposable, "unread", UNREAD_TYPES_EBIN)

    /** [source]'s answer to each of [types], named in a module of its own, one a line. */
    private fun types(vararg types: String, source: CandidateSource = ExpanderSource): String {
        val written = types.withIndex().associate { (index, type) -> "@type c$index :: $type" to type }
        val file = caller(written.keys.joinToString("\n  ", "defmodule Caller do\n  ", "\nend"))

        return written.keys.joinToString("\n") { typesIn(file, it, source) }
    }

    /** [source]'s answer to the qualified type that [typespec], in [file], ends in: whether its module's types are known, then each find. */
    private fun typesIn(file: PsiFile, typespec: String, source: CandidateSource = ExpanderSource): String {
        val qualified = call(file, typespec, typespec.substringAfter(":: ")) as Qualified

        return read {
            when (val module = source.qualifiedModule(qualified)) {
                is QualifiedModule.Held -> render(source.types(module, qualified.functionName()!!, Unquote.arity(qualified)))
                is QualifiedModule.Absent, QualifiedModule.Unknown -> "not held"
            }
        }
    }

    /** [source]'s answer to the unqualified type that [typespec], in [file], ends in: whether the types there are known, then each find. */
    private fun localTypesIn(file: PsiFile, typespec: String, source: CandidateSource = ExpanderSource): String {
        val unqualified = call(file, typespec, typespec.substringAfter(":: "))

        return read { render(source.localTypes(unqualified, unqualified.functionName()!!, Unquote.arity(unqualified))) }
    }

    /** The expander's answer to [name]`()` where [at] is, as [localTypesIn] gives one. */
    private fun localTypesAt(at: PsiElement, name: String): String = read { render(ExpanderSource.localTypes(at, name, ArityInterval.exactly(0))) }

    /** Whether [types] are all known, then each find. */
    private fun render(types: ModuleTypes): String {
        val known = when (types) {
            is ModuleTypes.Known -> "Known"
            is ModuleTypes.Partial -> "Partial"
        }

        return "$known ${types.found.map(::render).sorted().joinToString(" | ")}".trim()
    }

    /** [found]'s module, name and arity, then its file and, in source, its first line. */
    private fun render(found: TypeFound): String {
        val place = when (val element = found.element) {
            is BeamTypeDefinition -> element.containingFile.name
            else -> "${element.containingFile.name}: ${element.text.lineSequence().first()}"
        }

        return "${found.module}.${found.name}/${found.arity} $place"
    }

    /** [actual] is one line [pattern] matches whole. */
    private fun assertMatches(pattern: String, actual: String) = assertTrue(actual, Regex(pattern).matches(actual))

    private companion object {
        const val ANY_ARITY = "t(unquote_splicing(args))"
        const val INJECTING = "Elixir\\.Injecting\\.beam[^|]*: defmacro __using__\\([^|]*"
        const val CREATED = "@type created :: S9.Created.t()"
        val UNREAD_TYPES_EBIN: File = File("testData/org/elixir_lang/inspection/unresolvable_type/ebin").absoluteFile
    }
}
