package org.elixir_lang.inspection

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.psi.PsiFile
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.TypeQualifierShapes.ACTUAL
import org.elixir_lang.expander.TypeQualifierShapes.FALLBACK
import org.elixir_lang.expander.TypeQualifierShapes.MISSING
import org.elixir_lang.expander.TypeQualifierShapes.MISSING_UNDER_IF
import org.elixir_lang.expander.TypeQualifierShapes.MODULE_CREATE
import org.elixir_lang.expander.TypeQualifierShapes.NESTED_BEFORE_AND_AFTER
import org.elixir_lang.expander.TypeQualifierShapes.NOT_KNOWN
import org.elixir_lang.expander.TypeQualifierShapes.PAST_A_STOP
import org.elixir_lang.expander.TypeQualifierShapes.QUOTED_ALIAS_TARGETS
import org.elixir_lang.expander.TypeQualifierShapes.QUOTED_ALIAS_USER
import org.elixir_lang.expander.TypeQualifierShapes.QUOTED_ALIAS_USING
import org.elixir_lang.expander.TypeQualifierShapes.STOPS
import org.elixir_lang.expander.TypeQualifierShapes.STRING_TYPES
import org.elixir_lang.expander.TypeQualifierShapes.inBothArms
import org.elixir_lang.expander.TypeQualifierShapes.using
import org.elixir_lang.expander.addOtpErts
import org.elixir_lang.expander.addOtpStdlib
import org.elixir_lang.expander.attachSdkSources
import org.elixir_lang.expander.legLevel
import org.elixir_lang.expander.protocolsCompile
import org.elixir_lang.inspection.UnresolvableTypeTest.Companion.ANOTHER_TYPES_PARAMETER
import org.elixir_lang.inspection.UnresolvableTypeTest.Companion.DEFINED_PARAMETERS
import org.elixir_lang.inspection.UnresolvableTypeTest.Companion.PARENTHESISED_TYPESPECS
import org.elixir_lang.inspection.UnresolvableTypeTest.Companion.TYPES_BESIDE_AN_IF
import org.elixir_lang.inspection.UnresolvableTypeTest.Companion.TYPES_NAMED_LIKE_A_VARIABLE
import org.elixir_lang.inspection.UnresolvableTypeTest.Companion.UNDEFINED_PARAMETERS
import org.elixir_lang.inspection.UnresolvableTypeTest.Companion.UNFINISHED_TYPESPECS
import org.elixir_lang.inspection.UnresolvableTypeTest.Companion.UNQUOTED_REMOTE_TYPES
import org.elixir_lang.language_level.ElixirLanguageFeature.DEFSTRUCT_ESCAPES_STRUCT

/**
 * With Run the expander on, the undefined-type inspection reports a qualified type only where the module the expander
 * finds is held, its types were read, and none of them is the one named.
 */
class UnresolvableTypeExpanderTest : LegSdkFixtureTestCase() {
    override fun setUpSdk(sdk: Sdk) {
        enableExpander(myFixture.testRootDisposable)
        myFixture.enableInspections(UnresolvableType::class.java)
    }

    /** An Elixir-compiled module's types are read from its `.beam`, so one it doesn't define is reported. */
    fun testATypeOfAnElixirCompiledModuleWithNoSourceIsReportedWhenUndefinedUnderEitherSetting() {
        val file = caller(STRING_TYPES, "lib/s1.ex")

        underEitherSetting { setting ->
            assertEquals("expander $setting", listOf(undefined("nope", "String.nope/0")), reports(file))
        }
    }

    /** The protocol's `t` is in its beam's debug info though its source doesn't write it. */
    fun testTheDefaultTypeOfAProtocolWithNoSourceIsNotReported() {
        val file = caller("defmodule P do\n  @type a :: String.Chars.t()\n  @type b :: String.Chars.nope()\nend\n", "lib/p.ex")

        underEitherSetting { setting ->
            assertEquals("expander $setting", listOf(undefined("nope", "String.Chars.nope/0")), reports(file))
        }
    }

    fun testATypeOfAnElixirModuleWithItsSourceAttachedIsNotReported() {
        attachSdkSources(module)

        assertEmpty(reports("lib/s1.ex" to STRING_TYPES.replace("  @type nope :: String.nope()\n", "")))
    }

    fun testAnUndefinedTypeOfAnElixirModuleWithItsSourceAttachedIsReported() {
        attachSdkSources(module)

        assertEquals(listOf(undefined("nope", "String.nope/0")), reports("lib/s1.ex" to STRING_TYPES))
    }

    fun testAnUndefinedTypeOfAnErlangModuleIsReported() {
        addOtpStdlib(module, myFixture.testRootDisposable)

        assertEquals(
            listOf(undefined("missing", ":queue.missing/0")),
            reports("lib/s11.ex" to "defmodule S11 do\n  @type t :: :queue.missing()\nend\n"),
        )
    }

    /**
     * OTP 28's `-nominal` declares a type like `-type`: `timer`'s `time/0` is one. A type `timer` doesn't declare is
     * still reported, so `time/0` is not silent only because `timer`'s types are not read.
     */
    fun testANominalTypeOfAnErlangModuleIsNotReported() {
        addOtpStdlib(module, myFixture.testRootDisposable)
        val declared = caller("defmodule N do\n  @type t :: :timer.time()\nend\n", "lib/n.ex")
        val undeclared = caller("defmodule M do\n  @type t :: :timer.nope()\nend\n", "lib/m.ex")

        underEitherSetting { setting ->
            assertEmpty("expander $setting", reports(declared))
            assertEquals("expander $setting", listOf(undefined("nope", ":timer.nope/0")), reports(undeclared))
        }
    }

    /** `erlang` declares `timestamp/0` itself: with erts added, only a type it doesn't declare is reported. */
    fun testAnErlangTypeOfErlangIsNotReported() {
        addOtpErts(module, myFixture.testRootDisposable)
        val declared = caller("defmodule E do\n  @spec f() :: :erlang.timestamp()\n  def f, do: :ok\nend\n", "lib/e.ex")
        val undeclared = caller("defmodule U do\n  @spec f() :: :erlang.nope()\n  def f, do: :ok\nend\n", "lib/u.ex")

        underEitherSetting { setting ->
            assertEmpty("expander $setting", reports(declared))
            assertEquals("expander $setting", listOf(undefined("nope", ":erlang.nope/0")), reports(undeclared))
        }
    }

    fun testATypeOfANestedModuleNamedBeforeItIsDefinedIsNotReported() = assertEmpty(reports("lib/s3.ex" to NESTED_BEFORE_AND_AFTER))

    /** The module is under an `if` the expansion assumed, so whether it is defined isn't known. */
    fun testATypeOfAModuleDefinedUnderAnAssumedConditionIsNotReported() =
        assertEmpty(reports("lib/other.ex" to MISSING_UNDER_IF, "lib/s10.ex" to MISSING))

    /** Which of the two is compiled isn't known. */
    fun testATypeOfOneOfTheModulesInBothArmsOfAConditionNotKnownIsNotReported() =
        assertEmpty(
            reports("lib/both.ex" to inBothArms(NOT_KNOWN), "lib/c.ex" to "defmodule C do\n  @type a :: Both.a()\n  @type b :: Both.b()\nend\n"),
        )

    /** No module is defined, which `UnresolvableModuleQualifier` reports. */
    fun testATypeOfAnUndefinedModuleIsNotReported() = assertEmpty(reports("lib/s10.ex" to MISSING))

    fun testATypeOfAModuleAnAliasInTheSameQuoteNamesIsNotReported() =
        assertEmpty(reports("lib/targets12.ex" to QUOTED_ALIAS_TARGETS, "lib/s12.ex" to QUOTED_ALIAS_USER, "lib/quoting12.ex" to QUOTED_ALIAS_USING))

    /**
     * `defprotocol` defines the protocol's `t`, with no Elixir source to read its `@type` from. Where a protocol stops,
     * what else it defines isn't known.
     */
    fun testAProjectProtocolsDefaultTypeWithNoSourceIsNotReported() {
        val protocol = "lib/p.ex" to "defprotocol P do\n  def f(t)\nend\n"

        assertEmpty(reports(protocol, "lib/c.ex" to "defmodule C do\n  @type a :: P.t()\nend\n"))
        assertEquals(
            if (protocolsCompile(legLevel())) listOf(undefined("nope", "P.nope/0")) else emptyList(),
            reports(protocol, "lib/d.ex" to "defmodule D do\n  @type a :: P.nope()\nend\n"),
        )
    }

    /** What the module defines after the stop isn't known. */
    fun testAnUndefinedTypeOfAStoppedModuleIsNotReported() =
        assertEmpty(
            reports(
                "lib/m.ex" to STOPS,
                "lib/stopped.ex" to "defmodule Stopped do\n  require M\n  M.m()\n  @type t :: term\nend\n",
                "lib/c.ex" to "defmodule C do\n  @type a :: Stopped.nope()\nend\n",
            ),
        )

    /** Elixir's answer: a nested module doesn't have the types of the module around it. */
    fun testATypeOnlyTheEnclosingModuleDefinesIsReported() =
        assertEquals(
            listOf(undefined("t", "Outer.Nested.t/0")),
            reports(
                "lib/outer.ex" to "defmodule Outer do\n  @type t :: term\n  defmodule Nested do\n  end\nend\n",
                "lib/c.ex" to "defmodule C do\n  @type a :: Outer.Nested.t()\nend\n",
            ),
        )

    /** Elixir's answer: `Module.create` defines the module, and its type from the quoted body. */
    fun testATypeOfAModuleModuleCreateMakesIsNotReported() = assertEmpty(reports("lib/s9.ex" to MODULE_CREATE))

    /**
     * Past a stop, the env misses an `alias` written after it, so `Fallback` there may be `Actual`: a type `Fallback`
     * doesn't define isn't reported.
     */
    fun testPastAStopATypeOfAModuleAnAliasAfterTheStopMayNameIsNotReported() =
        assertEmpty(
            reports("lib/m.ex" to STOPS, "lib/actual.ex" to ACTUAL, "lib/fallback.ex" to FALLBACK, "lib/caller.ex" to PAST_A_STOP),
        )

    /** The name a typespec declares or specifies is no type it uses, whether or not its `::` is typed yet. */
    fun testAnUnfinishedTypespecsNameIsNotReported() =
        assertEquals(
            emptyMap<String, List<String>>(),
            UNFINISHED_TYPESPECS.associateWith(::reportsIn).filterValues { it.isNotEmpty() },
        )

    fun testAFinishedTypespecsNameIsNotReported() {
        assertEmpty(reportsIn("@spec add(integer, integer) :: integer"))
        assertEmpty(reportsIn("@type pair(a) :: {a, a}"))
    }

    fun testATypespecWithParenthesesIsNotReported() {
        assertEquals(emptyMap<String, List<String>>(), PARENTHESISED_TYPESPECS.associateWith(::reportsIn).filterValues { it.isNotEmpty() })
        assertEquals(listOf(undefined("nope", "nope/0")), reportsIn("@spec (add(nope)) :: integer"))
    }

    fun testAFunctionTypesParameterIsNotReported() =
        assertEquals(emptyMap<String, List<String>>(), DEFINED_PARAMETERS.associateWith(::reportsIn).filterValues { it.isNotEmpty() })

    fun testAnUndefinedTypeOfAFunctionTypesParameterIsReported() =
        UNDEFINED_PARAMETERS.forEach { type -> assertEquals(type, listOf(undefined("nope", "nope/0")), reportsIn("@type reducer :: $type")) }

    fun testAnUndefinedTypeInAnUnfinishedTypespecIsReported() {
        assertEquals(listOf(undefined("nope", "nope/0")), reportsIn("@spec add(nope)"))
        assertEquals(listOf(undefined("nope", "nope/0")), reportsIn("@type foo = nope"))
    }

    /** An unfinished `@type` defines no type, as in Elixir. */
    fun testAUseOfAnUnfinishedTypeIsReported() =
        assertEquals(listOf(undefined("foo", "foo/0")), reportsIn("@type foo\n  @spec add(foo()) :: integer"))

    /** `nope` shows that the module's types are all known. */
    fun testATypeBesideAnUnfinishedOneIsNotReported() =
        assertEquals(listOf(undefined("nope", "nope/0")), reportsIn("@type foo\n  @type bar :: term\n  @spec f(bar()) :: nope"))

    /** An `unquote` in a typespec is code, not a type; `nope` shows that the module's types are all known. */
    fun testAnUnquoteInATypeIsNotReported() =
        (UNQUOTED_REMOTE_TYPES + "type = :ok\n  @type x :: unquote(type)").forEach { typespec ->
            assertEquals(typespec, listOf(undefined("nope", "nope/0")), reportsIn("$typespec\n  @type y :: nope"))
        }

    /** A `@type`'s parameters are its own, as in Elixir. */
    fun testAnotherTypesParameterIsReported() =
        ANOTHER_TYPES_PARAMETER.forEach { (typespecs, reports) -> assertEquals(typespecs, reports, reportsIn(typespecs)) }

    /** `t()` is the type, as in Elixir, beside a variable `t` too. */
    fun testAnUndefinedTypeNamedLikeATypeVariableIsReported() =
        TYPES_NAMED_LIKE_A_VARIABLE.forEach { (typespecs, reports) -> assertEquals(typespecs, reports, reportsIn(typespecs)) }

    fun testATypeVariableRestrictedInAListIsNotReported() =
        listOf("term", "var").forEach { type -> assertEmpty(reportsIn("@spec f(a) :: a when [a: $type]")) }

    fun testATypeNamedLikeAnotherTypesParameterIsNotReported() =
        assertEmpty(
            reports(
                "lib/t.ex" to "defmodule T do\n  @type box(t) :: t\n  @type t :: term\nend\n",
                "lib/c.ex" to "defmodule C do\n  @type a :: T.t()\nend\n",
            ),
        )

    /** A bare name in a `quote` is a variable, and hides no type. */
    fun testATypeOfAUseAfterAVariableOfItsNameIsNotReported() =
        assertUsedTypeNotReported("t = 1\n      t\n      @type t :: term")

    fun testATypeOfAUseInNestedIfsIsNotReported() =
        assertUsedTypeNotReported("if true do\n        unless false do\n          @type t :: term\n        end\n      end")

    /** No value in an `if` a `use` writes hides the types written with it, nor makes an undefined one pass. */
    fun testATypeOfAUseWithAnIfIsNotReported() {
        caller("defmodule Foo do\n  defstruct []\nend", "lib/foo.ex")
        val wrong = TYPES_BESIDE_AN_IF.withIndex().associate { (index, quoted) ->
            caller(using("Q$index", quoted), "lib/q$index.ex")
            quoted to reportsIn("use Q$index\n  @spec f(t(), M.t()) :: nope()")
        }.filter { (quoted, reports) ->
            // Before `DEFSTRUCT_ESCAPES_STRUCT` a struct's value isn't known, so neither are all the module's types.
            val known = "%Foo{}" !in quoted || DEFSTRUCT_ESCAPES_STRUCT.isSufficient(legLevel())
            reports != listOfNotNull(undefined("nope", "nope/0").takeIf { known })
        }

        assertEquals(emptyMap<String, List<String>>(), wrong)
    }

    /** `t`, which a `use` writes from [quoted], isn't reported where its module names it, nor in the module that uses it. */
    private fun assertUsedTypeNotReported(quoted: String) {
        caller(using("Q", quoted), "lib/q.ex")

        assertEmpty(reports("lib/u.ex" to "defmodule U do\n  use Q\n  @type a :: t()\nend\n"))
        assertEmpty(reports("lib/c.ex" to "defmodule C do\n  @type a :: U.t()\nend\n"))
    }

    /** Elixir's answer: a nested module doesn't have the types of the module around it. */
    fun testATypeOnlyTheEnclosingModuleDefinesIsReportedInTheNestedOne() =
        assertEquals(
            listOf(undefined("t", "t/0")),
            reportsIn("@type t :: term\n  defmodule Nested do\n    @type a :: t()\n  end"),
        )

    /** What the module defines after the stop isn't known. */
    fun testAnUndefinedTypeInAStoppedModuleIsNotReported() =
        assertEmpty(reports("lib/m.ex" to STOPS, "lib/s.ex" to "defmodule S do\n  require M\n  M.m()\n  @type a :: nope()\nend\n"))

    /** Each module that injects the `quote` may define the type. */
    fun testAnUndefinedTypeInAQuoteIsNotReported() {
        val file = caller(using("Q", "@type a :: nope()"), "lib/q.ex")

        assertEmpty(reports(file))
        caller("defmodule U do\n  use Q\nend", "lib/u.ex")
        assertEmpty(reports(file))
    }

    /** The arity is that of what `args` holds. */
    fun testATypeBesideOneWithASplicedParameterIsNotReported() =
        assertEmpty(reportsIn("args = [{:a, [], nil}]\n  @type t(unquote_splicing(args)) :: {unquote_splicing(args)}\n  @type a :: t()"))

    /** The inspection's reports in a module of [typespec]. */
    private fun reportsIn(typespec: String): List<String> = reports("lib/m.ex" to "defmodule M do\n  $typespec\nend\n")

    /** [block] with Run the expander off, then on, told which. */
    private fun underEitherSetting(block: (setting: String) -> Unit) = eachExpanderSetting(myFixture.testRootDisposable, block)

    /** The inspection's reports in the last of [files], each as `<reported text>: <message>`. */
    private fun reports(vararg files: Pair<String, String>): List<String> =
        reports(files.map { (path, text) -> caller(text, path) }.last())

    /** The inspection's reports in [file], each as `<reported text>: <message>`. */
    private fun reports(file: PsiFile): List<String> {
        myFixture.configureFromExistingVirtualFile(file.virtualFile)

        return myFixture.doHighlighting()
            .filter { it.inspectionToolId == "UnresolvableType" }
            .map { "${it.text}: ${it.description}" }
    }

    private companion object {
        fun undefined(text: String, type: String) = "$text: Type '$type' is not defined"
    }
}
