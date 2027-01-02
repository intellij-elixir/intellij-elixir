package org.elixir_lang.model.psi.module_attribute

import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.assertGotoDeclarationChosenAtCaret
import org.elixir_lang.code_insight.assertNoNavigationAtCaret
import org.elixir_lang.code_insight.assertShowUsagesChosenAtCaret
import org.elixir_lang.code_insight.nonDeclarationUsageCountAtCaret
import org.elixir_lang.code_insight.searchTargetCountAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.expander.TypeQualifierShapes.QUOTE_WITH_OPTIONS
import org.elixir_lang.expander.TypeQualifierShapes.using

class ModuleAttributeFindUsagesTest : PlatformTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/module_attribute"

    fun testCtrlClickOnDeclarationChoosesShowUsages() {
        myFixture.configureByFiles("usages_module_attribute_declaration.ex")
        myFixture.assertShowUsagesChosenAtCaret()
        assertEquals(1, myFixture.searchTargetCountAtCaret())
    }

    fun testFindUsagesOnDeclarationFindsWritesAndReads() {
        // The other write (`@module_attribute 2`) plus BOTH reads: a re-declared attribute is one
        // logical attribute, so the read that resolves to the second declaration is a usage of the
        // first declaration's symbol too.
        assertEquals(3, nonDeclarationUsageCount("usages_module_attribute_declaration.ex"))
    }

    fun testCtrlClickOnUsageChoosesGotoDeclaration() {
        myFixture.configureByFiles("usages_module_attribute_usage.ex")
        myFixture.assertGotoDeclarationChosenAtCaret()
    }

    fun testFindUsagesFromUsageFindsDeclarationWrite() {
        assertEquals(1, nonDeclarationUsageCount("usages_module_attribute_usage.ex"))
    }

    fun testFindUsagesIgnoresSameNameInOtherModule() {
        assertEquals(1, nonDeclarationUsageCount("usages_module_attribute_cross_module.ex"))
    }

    fun testCtrlClickOnDocDeclarationDoesNothing() {
        myFixture.configureByFiles("goto_declaration_nonreferencing_doc.ex")
        myFixture.assertNoNavigationAtCaret()
    }

    fun testTheHeadOfAnOperatorMacroReadsNoAttribute() {
        val source = "defmodule M do\n  @expr 1\n\n  defmacro @expr do\n    expr\n  end\n\n  def f, do: @expr\nend\n"

        myFixture.configureByText("attribute.ex", source.replaceFirst("@expr", "@<caret>expr"))
        assertEquals(1, myFixture.nonDeclarationUsageCountAtCaret(project))

        myFixture.configureByText("head.ex", source.replace("defmacro @expr", "defmacro @<caret>expr"))
        myFixture.assertShowUsagesChosenAtCaret()
    }

    fun testAnAttributeThatADefinitionTakesIsRead() {
        for (definition in listOf(
            "defstruct @name",
            "defexception @name",
            "def unquote(@name)(x), do: x",
            "def f(x \\\\ @name), do: x",
            "def f(x) when x == @name, do: x",
        )) {
            myFixture.configureByText("read.ex", "defmodule M do\n  @<caret>name 1\n\n  $definition\nend\n")
            assertEquals(definition, 1, myFixture.nonDeclarationUsageCountAtCaret(project))
        }
    }

    @Suppress("UnstableApiUsage")
    fun testAnAttributeInAQuoteIsShownInTheModuleAroundTheQuote() {
        listOf("quote", QUOTE_WITH_OPTIONS).forEach { quote ->
            myFixture.configureByText("quoted.ex", using("Q", "@<caret>foo 1\n      def f, do: @foo", quote))

            assertEquals(quote, "Q", myFixture.searchTargetsAtCaret(project).single().presentation().containerText)
            assertEquals(quote, 1, myFixture.nonDeclarationUsageCountAtCaret(project))
        }
    }

    @Suppress("UnstableApiUsage")
    fun testAnAttributeIsShownInTheModuleItsBlockWrites() {
        mapOf(
            "defmodule M do\n  @<caret>foo 1\nend" to "M",
            "defprotocol P do\n  @<caret>foo 1\nend" to "P",
            "defimpl P, for: Atom do\n  @<caret>foo 1\nend" to "P",
            "Module.create(M, quote do\n  @<caret>foo 1\nend, Macro.Env.location(__ENV__))" to "M",
            "defthing M do\n  @<caret>foo 1\nend" to "M",
        ).forEach { (code, module) ->
            myFixture.configureByText("written.ex", code)

            assertEquals(code, module, myFixture.searchTargetsAtCaret(project).single().presentation().containerText)
        }
    }

    private fun nonDeclarationUsageCount(vararg files: String): Int {
        myFixture.configureByFiles(*files)
        return myFixture.nonDeclarationUsageCountAtCaret(project)
    }
}
