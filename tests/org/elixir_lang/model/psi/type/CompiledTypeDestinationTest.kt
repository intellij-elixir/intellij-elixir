package org.elixir_lang.model.psi.type

import com.intellij.psi.PsiElement
import org.elixir_lang.code_insight.enclosingCall
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.documentation.addCompiledSource
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.addOtpErts
import org.elixir_lang.expander.addOtpStdlib
import org.elixir_lang.expander.attachSdkSources
import org.elixir_lang.expander.legLevel
import org.elixir_lang.intellij_elixir.Quoter
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.structure_view.element.Type as TypeElement
import kotlin.time.Duration.Companion.seconds

/**
 * Go to Declaration at a type of a module with only its `.beam`: it lands on the decompiled mirror's `@type`, the
 * same whether or not the expander runs, since the type stubs are read from the beam either way.
 */
class CompiledTypeDestinationTest : LegSdkFixtureTestCase() {
    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
    }

    fun testAnElixirModulesTypeWithNoSourceIsTheMirrorsTypeUnderEitherSetting() {
        caller("defmodule Caller do\n  @type t :: String.t()\nend")

        assertUnderEitherSetting(
            "Elixir.String.beam.decompiled.ex: @type t :: binary()",
            "@type t :: String.<caret>t()",
        )
    }

    fun testAProtocolsDefaultTypeWithNoSourceIsTheMirrorsTypeUnderEitherSetting() {
        caller("defmodule Caller do\n  @type t :: String.Chars.t()\nend")

        assertUnderEitherSetting(
            "Elixir.String.Chars.beam.decompiled.ex: @type t :: term()",
            "@type t :: String.Chars.<caret>t()",
        )
    }

    /** The source's `defprotocol` doesn't write `t`, so the beam's `t/0` is the only declaration. */
    fun testAProtocolsDefaultTypeWithItsSourceAttachedIsTheMirrorsTypeUnderEitherSetting() {
        attachSdkSources(module)
        caller("defmodule Caller do\n  @type t :: String.Chars.t()\nend")

        assertUnderEitherSetting(
            "Elixir.String.Chars.beam.decompiled.ex: @type t :: term()",
            "@type t :: String.Chars.<caret>t()",
        )
    }

    /**
     * OTP 28's `-nominal` type, which `timer` declares as `time/0` and exports. Before OTP 28 `time/0` is a private
     * `-type`, so the mirror declares it with `@typep`.
     */
    fun testANominalTypeOfAnErlangModuleIsTheMirrorsTypeUnderEitherSetting() {
        addOtpStdlib(module, myFixture.testRootDisposable)
        caller("defmodule Caller do\n  @type t :: :timer.time()\nend")

        assertUnderEitherSetting(
            "timer.beam.decompiled.ex: ${if (otpMajor() >= 28) "@type" else "@typep"} time :: non_neg_integer()",
            "@type t :: :timer.<caret>time()",
        )
    }

    /** `erlang` declares `timestamp/0` itself, so the mirror has the `@type`. */
    fun testAnErlangTypeOfErlangIsTheMirrorsTypeUnderEitherSetting() {
        addOtpErts(module, myFixture.testRootDisposable)
        caller("defmodule Caller do\n  @type t :: :erlang.timestamp()\nend")

        assertUnderEitherSetting(
            "erlang.beam.decompiled.ex: @type timestamp :: {megaSecs :: non_neg_integer(), secs :: non_neg_integer(), microSecs :: non_neg_integer()}",
            "@type t :: :erlang.<caret>timestamp()",
        )
    }

    fun testFindUsagesAtACompiledTypeListsTheUsesThatWriteItsModuleInQuotes() {
        val library = myFixture.addCompiledSource("defmodule :\"Elixir.foo\" do\n  @type t :: term\nend", sources = emptyList())
        caller("defmodule Caller do\n  @type a :: :\"Elixir.foo\".t()\nend")

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            myFixture.caret(library.findChild("Elixir.foo.beam")!!, "@type <caret>t ::")

            val usages = myFixture.usageViewUsagesAtCaret(project).map { (file, range) -> read { lineAt(file, range.startOffset).text } }

            assertEquals("expander $setting", listOf("@type a :: :\"Elixir.foo\".t()"), usages)
        }
    }

    private fun otpMajor(): Int = legLevel().otp!!.otpMajor.toInt()

    private fun assertUnderEitherSetting(expected: String, marked: String) =
        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            assertEquals("expander $setting", expected, destinations(marked, ::typeOf))
        }

    /** [destination]'s file and the first line of the type that declares it. */
    private fun typeOf(destination: PsiElement): String {
        val type = destination.enclosingCall { TypeElement.`is`(it) }

        return "${destination.containingFile.name}: ${(type ?: destination).text.lineSequence().first()}"
    }
}
