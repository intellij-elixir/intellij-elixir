package org.elixir_lang.reference.module

import com.intellij.lang.injection.InjectedLanguageManager
import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.enableHtmlInjection
import org.elixir_lang.injection.ElixirSigilInjector

/**
 * Under `alias Src.Absent.Target, as: Short`, where no module `Src.Absent.Target` exists, `Short` is `Src.Absent.Target`
 * and `Short.Sub` is `Src.Absent.Target.Sub`, so Go To Declaration lands at the `as:` from `Short` and nowhere from `Sub`,
 * though modules named `Short` and `Short.Sub` exist, in another file or in the same one.
 */
class AbsentAliasTest : ExpanderSettingTestCase() {
    fun testTheAliasLandsAtItsAs() = assertLandsAtItsAs("_ = Sho<caret>rt")

    fun testTheAliasLandsAtItsAsWithTheExpanderOn() = withTheExpanderOn { assertLandsAtItsAs("_ = Sho<caret>rt") }

    fun testTheAliasAsAHeadLandsAtItsAs() = assertLandsAtItsAs("_ = Sho<caret>rt.Sub")

    fun testTheAliasAsAHeadLandsAtItsAsWithTheExpanderOn() = withTheExpanderOn { assertLandsAtItsAs("_ = Sho<caret>rt.Sub") }

    fun testANameUnderTheAliasLandsNowhere() = assertLandsNowhere("_ = [Short.S<caret>ub]")

    fun testANameUnderTheAliasLandsNowhereWithTheExpanderOn() =
        withTheExpanderOn { assertLandsNowhere("_ = [Short.S<caret>ub]") }

    fun testTheAliasLandsAtItsAsBesideAModuleOfItsNameInTheSameFile() =
        assertLandsAtItsAs("_ = Sho<caret>rt", decoyInTheSameFile = true)

    fun testTheAliasLandsAtItsAsBesideAModuleOfItsNameInTheSameFileWithTheExpanderOn() =
        withTheExpanderOn { assertLandsAtItsAs("_ = Sho<caret>rt", decoyInTheSameFile = true) }

    fun testANameUnderTheAliasLandsNowhereBesideAModuleOfItsNameInTheSameFile() =
        assertLandsNowhere("_ = Short.S<caret>ub", decoyInTheSameFile = true)

    fun testANameUnderTheAliasLandsNowhereBesideAModuleOfItsNameInTheSameFileWithTheExpanderOn() =
        withTheExpanderOn { assertLandsNowhere("_ = Short.S<caret>ub", decoyInTheSameFile = true) }

    fun testTheAliasLandsAtItsAsBeforeANearerAliasItPrefixes() =
        assertLandsAtItsAs("_ = Sho<caret>rt", nearerAliasItPrefixes = true)

    fun testTheAliasLandsAtItsAsBeforeANearerAliasItPrefixesWithTheExpanderOn() =
        withTheExpanderOn { assertLandsAtItsAs("_ = Sho<caret>rt", nearerAliasItPrefixes = true) }

    fun testTheAliasLandsAtItsAsAfterAnAliasOfAModuleOfItsName() =
        assertLandsAtItsAs("_ = Sho<caret>rt", fartherAlias = true)

    fun testTheAliasLandsAtItsAsAfterAnAliasOfAModuleOfItsNameWithTheExpanderOn() =
        withTheExpanderOn { assertLandsAtItsAs("_ = Sho<caret>rt", fartherAlias = true) }

    fun testANameUnderTheAliasLandsNowhereAfterAnAliasOfAModuleOfItsName() =
        assertLandsNowhere("_ = Short.S<caret>ub", fartherAlias = true)

    fun testANameUnderTheAliasLandsNowhereAfterAnAliasOfAModuleOfItsNameWithTheExpanderOn() =
        withTheExpanderOn { assertLandsNowhere("_ = Short.S<caret>ub", fartherAlias = true) }

    fun testANameUnderANestedModulesAliasLandsNowhere() = assertNestedLandsNowhere()

    fun testANameUnderANestedModulesAliasLandsNowhereWithTheExpanderOn() = withTheExpanderOn { assertNestedLandsNowhere() }

    fun testANameUnderANestedModulesAliasLandsNowhereBesideAModuleOfItsNameInTheSameFile() =
        assertNestedLandsNowhere(decoyInTheSameFile = true)

    fun testANameUnderANestedModulesAliasLandsNowhereBesideAModuleOfItsNameInTheSameFileWithTheExpanderOn() =
        withTheExpanderOn { assertNestedLandsNowhere(decoyInTheSameFile = true) }

    fun testTheHeadANestedModuleAliasesLandsNowhere() = assertNestedLandsNowhere(NESTED_HEAD)

    fun testTheHeadANestedModuleAliasesLandsNowhereWithTheExpanderOn() =
        withTheExpanderOn { assertNestedLandsNowhere(NESTED_HEAD) }

    fun testTheHeadANestedModuleAliasesLandsNowhereBesideAModuleOfItsNameInTheSameFile() =
        assertNestedLandsNowhere(NESTED_HEAD, decoyInTheSameFile = true)

    fun testTheHeadANestedModuleAliasesLandsNowhereBesideAModuleOfItsNameInTheSameFileWithTheExpanderOn() =
        withTheExpanderOn { assertNestedLandsNowhere(NESTED_HEAD, decoyInTheSameFile = true) }

    fun testAnAliasOfNoModuleLandsNowhere() = assertAnAliasOfNoModuleLandsNowhere()

    fun testAnAliasOfNoModuleLandsNowhereWithTheExpanderOn() = withTheExpanderOn { assertAnAliasOfNoModuleLandsNowhere() }

    fun testAnAliasAfterAnAliasOfItsHeadLandsAtItsModule() = assertLandsThroughAnAliasOfItsHead()

    fun testAnAliasAfterAnAliasOfItsHeadLandsAtItsModuleWithTheExpanderOn() =
        withTheExpanderOn { assertLandsThroughAnAliasOfItsHead() }

    fun testARepeatedAliasLandsAtItsModule() = assertLandsThroughAnAliasOfItsHead(repeated = true)

    fun testARepeatedAliasLandsAtItsModuleWithTheExpanderOn() =
        withTheExpanderOn { assertLandsThroughAnAliasOfItsHead(repeated = true) }

    fun testAnAliasReadThroughTwoEarlierAliasesLandsAtTheirModule() = assertReadsThroughEveryEarlierAlias()

    fun testAnAliasReadThroughTwoEarlierAliasesLandsAtTheirModuleWithTheExpanderOn() =
        withTheExpanderOn { assertReadsThroughEveryEarlierAlias() }

    fun testAnAliasReadThroughTwoEarlierAliasesCompletesTheirModulesNames() =
        assertReadsThroughEveryEarlierAlias(completes = true)

    fun testAnAliasReadThroughTwoEarlierAliasesCompletesTheirModulesNamesWithTheExpanderOn() =
        withTheExpanderOn { assertReadsThroughEveryEarlierAlias(completes = true) }

    fun testAGroupedAliasLandsAtItsLaterMembersModule() = assertLandsAtTheLaterMember()

    fun testAGroupedAliasLandsAtItsLaterMembersModuleWithTheExpanderOn() = withTheExpanderOn { assertLandsAtTheLaterMember() }

    fun testAGroupedAliasLandsAtItsLaterMembersModuleThoughTheEarliersExists() =
        assertLandsAtTheLaterMember(earlierExists = true)

    fun testAGroupedAliasLandsAtItsLaterMembersModuleThoughTheEarliersExistsWithTheExpanderOn() =
        withTheExpanderOn { assertLandsAtTheLaterMember(earlierExists = true) }

    fun testNameUnderAnAsNameOfAnAbsentModule() = assertLandsUnderAnAbsentModule()

    fun testNameUnderAnAsNameOfAnAbsentModuleWithTheExpanderOn() = withTheExpanderOn { assertLandsUnderAnAbsentModule() }

    /**
     * Under `alias Long.Namespace, as: Short`, where `Long.Namespace.Sub` exists and `Long.Namespace` doesn't, Go To
     * Declaration at `Sub` in `Short.Sub` lands at `Long.Namespace.Sub`, not at the project's `Short.Sub`, in the `.ex`,
     * in a `~H` in it and in its template.
     */
    private fun assertLandsUnderAnAbsentModule() {
        enableHtmlInjection(testRootDisposable)
        InjectedLanguageManager.getInstance(project).registerMultiHostInjector(ElixirSigilInjector(), testRootDisposable)
        myFixture.addFileToProject("short.ex", DECOY)
        myFixture.addFileToProject("sub.ex", "defmodule Long.Namespace.Sub do\n  def w, do: 1\nend")
        val reader = { body: String -> "defmodule Reader do\n  alias Long.Namespace, as: Short\n\n  def run(assigns), do: $body\nend" }
        val landings = { file: String, text: String ->
            myFixture.configureByText(file, text)
            myFixture.gotoDeclarationLinesAtCaret()
        }

        val inSource = landings("reader.ex", reader("Short.S<caret>ub.w()"))
        val inSigil = landings("reader.ex", reader("~H\"{Short.S<caret>ub.w()}\""))
        val inTemplate = landings("reader.html.heex", "{Short.S<caret>ub.w()}")

        val expected = listOf("defmodule Long.Namespace.Sub do")
        assertEquals(listOf(expected, expected, expected), listOf(inSource, inSigil, inTemplate))
    }

    /**
     * Go To Declaration at the use in `Outer` of a name a nested module aliases, which is under `Outer`, defined nowhere,
     * finds nothing, though the module of its name as written exists: by default `Inner.Missing`, where
     * `defmodule Inner` aliases `Inner` to `Outer.Inner`.
     */
    private fun assertNestedLandsNowhere(nested: Nested = NESTED_LEAF, decoyInTheSameFile: Boolean = false) {
        val decoy = "defmodule ${nested.decoy} do\nend"
        val outer =
            """
            defmodule Outer do
              defmodule ${nested.module} do
              end

              def run, do: ${nested.use}
            end
            """.trimIndent()

        if (decoyInTheSameFile) {
            myFixture.configureByText("outer.ex", "$decoy\n\n$outer")
        } else {
            myFixture.addFileToProject("decoy.ex", decoy)
            myFixture.configureByText("outer.ex", outer)
        }

        assertEquals(emptyList<String>(), myFixture.gotoDeclarationLinesAtCaret())
    }

    /** Go To Declaration at [use], with `Short` before the caret, lands at the `as:` that gives `Short`. */
    private fun assertLandsAtItsAs(
        use: String,
        decoyInTheSameFile: Boolean = false,
        fartherAlias: Boolean = false,
        nearerAliasItPrefixes: Boolean = false,
    ) = assertLandsAt(listOf("alias Src.Absent.Target, as: Short"), use, decoyInTheSameFile, fartherAlias, nearerAliasItPrefixes)

    private fun assertLandsNowhere(use: String, decoyInTheSameFile: Boolean = false, fartherAlias: Boolean = false) =
        assertLandsAt(emptyList(), use, decoyInTheSameFile, fartherAlias)

    /**
     * Go To Declaration at [use], in `Reader.run`, under the alias, finds [expected]; with [fartherAlias], also under an
     * earlier `alias Real.Short`, which the later alias replaces.
     */
    private fun assertLandsAt(
        expected: List<String>,
        use: String,
        decoyInTheSameFile: Boolean = false,
        fartherAlias: Boolean = false,
        nearerAliasItPrefixes: Boolean = false,
    ) {
        if (fartherAlias) myFixture.addFileToProject("real.ex", "defmodule Real.Short do\n  defmodule Sub do\n  end\nend")
        if (nearerAliasItPrefixes) myFixture.addFileToProject("shorter.ex", "defmodule Existing.Shorter do\nend")

        val reader =
            """
            defmodule Reader do
              alias Src.Absent.Target, as: Short

              def run do
                $use
              end
            end
            """.trimIndent()
                .let { if (fartherAlias) it.replace("  alias Src", "  alias Real.Short\n  alias Src") else it }
                .let { if (nearerAliasItPrefixes) it.replace("as: Short\n", "as: Short\n  alias Existing.Shorter\n") else it }

        if (decoyInTheSameFile) {
            myFixture.configureByText("reader.ex", "$DECOY\n\n$reader")
        } else {
            myFixture.addFileToProject("short.ex", DECOY)
            myFixture.configureByText("reader.ex", reader)
        }

        assertEquals(expected, myFixture.gotoDeclarationLinesAtCaret())
    }

    /**
     * Under `alias Foo.{Short, Other.Short}`, the later member gives `Short`, as Elixir reads the group as two aliases in
     * order: Go To Declaration at `Short` lands at `defmodule Foo.Other.Short`, whether or not a `Foo.Short` exists
     * ([earlierExists]).
     */
    private fun assertLandsAtTheLaterMember(earlierExists: Boolean = false) {
        myFixture.addFileToProject(
            "modules.ex",
            (if (earlierExists) "defmodule Foo.Short do\nend\n\n" else "") + "defmodule Foo.Other.Short do\nend"
        )
        myFixture.configureByText(
            "reader.ex",
            """
            defmodule Reader do
              alias Foo.{Short, Other.Short}

              def run, do: Sho<caret>rt
            end
            """.trimIndent()
        )

        assertEquals(listOf("defmodule Foo.Other.Short do"), myFixture.gotoDeclarationLinesAtCaret())
    }

    /**
     * Under `alias Foo`, then `alias Foo.Bar`, whose `Foo` the first alias reads as itself, Go To Declaration at `Bar` lands
     * at `defmodule Foo.Bar`; with [repeated], under `alias Foo` twice, at `Foo` it lands at `defmodule Foo`.
     */
    private fun assertLandsThroughAnAliasOfItsHead(repeated: Boolean = false) {
        myFixture.addFileToProject("foo.ex", "defmodule Foo do\nend\n\ndefmodule Foo.Bar do\nend")
        myFixture.configureByText(
            "reader.ex",
            """
            defmodule Reader do
              alias Foo
              alias ${if (repeated) "Foo" else "Foo.Bar"}

              def run, do: ${if (repeated) "F<caret>oo" else "B<caret>ar"}
            end
            """.trimIndent()
        )

        assertEquals(listOf(if (repeated) "defmodule Foo do" else "defmodule Foo.Bar do"), myFixture.gotoDeclarationLinesAtCaret())
    }

    /**
     * Under `alias X.Foo`, `alias Foo` stands for `X.Foo`, so a later `alias Foo.Bar` stands for `X.Foo.Bar`, as Elixir
     * reads it, though a `Foo.Bar` is defined too: Go To Declaration at `Bar` lands there, and completion after `Bar.`
     * offers what is under it.
     */
    private fun assertReadsThroughEveryEarlierAlias(completes: Boolean = false) {
        myFixture.addFileToProject(
            "modules.ex",
            """
            defmodule X.Foo do
            end

            defmodule X.Foo.Bar do
            end

            defmodule X.Foo.Bar.Inner do
            end

            defmodule X.Foo.Bar.Outer do
            end

            defmodule Foo do
            end

            defmodule Foo.Bar do
            end

            defmodule Foo.Bar.Other do
            end
            """.trimIndent()
        )
        myFixture.configureByText(
            "reader.ex",
            """
            defmodule Reader do
              alias X.Foo
              alias Foo
              alias Foo.Bar

              def run, do: ${if (completes) "Bar.<caret>" else "B<caret>ar"}
            end
            """.trimIndent()
        )

        if (completes) {
            myFixture.completeBasic()
            val offered = checkNotNull(myFixture.lookupElementStrings) { "one item, inserted: ${myFixture.editor.document.text}" }

            assertTrue("$offered", offered.containsAll(listOf("Inner", "Outer")))
            assertFalse("$offered", "Other" in offered)
        } else {
            assertEquals(listOf("defmodule X.Foo.Bar do"), myFixture.gotoDeclarationLinesAtCaret())
        }
    }

    /**
     * Go To Declaration at `Short` in a quote, under `alias unquote(module), as: Short`, which names no module until the
     * macro runs, finds nothing, though a module `Short` exists.
     */
    private fun assertAnAliasOfNoModuleLandsNowhere() {
        myFixture.addFileToProject("short.ex", DECOY)
        myFixture.configureByText(
            "reader.ex",
            """
            defmodule Reader do
              defmacro run(module) do
                quote do
                  alias unquote(module), as: Short
                  Sho<caret>rt
                end
              end
            end
            """.trimIndent()
        )

        assertEquals(emptyList<String>(), myFixture.gotoDeclarationLinesAtCaret())
    }

    /** A nested `defmodule` written [module], a [use] in its outer module, and the [decoy] module [use] names as written. */
    private data class Nested(val module: String, val use: String, val decoy: String)

    private companion object {
        const val DECOY = "defmodule Short do\n  defmodule Sub do\n  end\nend"

        /** `defmodule Inner` aliases `Inner`, so `Inner.Missing` is `Outer.Inner.Missing`. */
        val NESTED_LEAF = Nested("Inner", "Inner.Mis<caret>sing", "Inner.Missing")

        /** `defmodule Ns.Leaf` aliases `Ns`, so `Ns` alone is `Outer.Ns`. */
        val NESTED_HEAD = Nested("Ns.Leaf", "N<caret>s", "Ns")
    }
}
