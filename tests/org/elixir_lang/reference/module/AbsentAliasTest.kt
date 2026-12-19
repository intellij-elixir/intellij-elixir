package org.elixir_lang.reference.module

import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase

/**
 * Under `alias Src.Absent.Target, as: Short`, where no module `Src.Absent.Target` exists, `Short` is `Src.Absent.Target`
 * and `Short.Sub` is `Src.Absent.Target.Sub`, so Go To Declaration lands nowhere, though modules named `Short` and
 * `Short.Sub` exist, in another file or in the same one.
 */
class AbsentAliasTest : ExpanderSettingTestCase() {
    fun testTheAliasLandsNowhere() = assertLandsNowhere("_ = Sho<caret>rt")

    fun testTheAliasLandsNowhereWithTheExpanderOn() = withTheExpanderOn { assertLandsNowhere("_ = Sho<caret>rt") }

    fun testTheAliasAsAHeadLandsNowhere() = assertLandsNowhere("_ = Sho<caret>rt.Sub")

    fun testTheAliasAsAHeadLandsNowhereWithTheExpanderOn() = withTheExpanderOn { assertLandsNowhere("_ = Sho<caret>rt.Sub") }

    fun testANameUnderTheAliasLandsNowhere() = assertLandsNowhere("_ = [Short.S<caret>ub]")

    fun testANameUnderTheAliasLandsNowhereWithTheExpanderOn() =
        withTheExpanderOn { assertLandsNowhere("_ = [Short.S<caret>ub]") }

    fun testTheAliasLandsNowhereBesideAModuleOfItsNameInTheSameFile() =
        assertLandsNowhere("_ = Sho<caret>rt", decoyInTheSameFile = true)

    fun testTheAliasLandsNowhereBesideAModuleOfItsNameInTheSameFileWithTheExpanderOn() =
        withTheExpanderOn { assertLandsNowhere("_ = Sho<caret>rt", decoyInTheSameFile = true) }

    fun testANameUnderTheAliasLandsNowhereBesideAModuleOfItsNameInTheSameFile() =
        assertLandsNowhere("_ = Short.S<caret>ub", decoyInTheSameFile = true)

    fun testANameUnderTheAliasLandsNowhereBesideAModuleOfItsNameInTheSameFileWithTheExpanderOn() =
        withTheExpanderOn { assertLandsNowhere("_ = Short.S<caret>ub", decoyInTheSameFile = true) }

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

    /** Go To Declaration at [use], in `Reader.run`, under the alias, finds nothing. */
    private fun assertLandsNowhere(use: String, decoyInTheSameFile: Boolean = false) {
        val reader =
            """
            defmodule Reader do
              alias Src.Absent.Target, as: Short

              def run do
                $use
              end
            end
            """.trimIndent()

        if (decoyInTheSameFile) {
            myFixture.configureByText("reader.ex", "$DECOY\n\n$reader")
        } else {
            myFixture.addFileToProject("short.ex", DECOY)
            myFixture.configureByText("reader.ex", reader)
        }

        assertEquals(emptyList<String>(), myFixture.gotoDeclarationLinesAtCaret())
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
