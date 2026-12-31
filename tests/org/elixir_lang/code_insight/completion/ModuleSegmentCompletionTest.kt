package org.elixir_lang.code_insight.completion

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.openapi.application.ReadAction
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiPolyVariantReference
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.documentation.addCompiledSource
import org.elixir_lang.documentation.quickDocumentationOf
import org.elixir_lang.expander.addOtpStdlib
import org.elixir_lang.expander.dropPsi
import org.elixir_lang.psi.ElixirAlias
import org.elixir_lang.psi.isLoaded
import org.elixir_lang.psi.loads

/**
 * What basic completion offers at a module name, as IEx's `expand_aliases` does: with no qualifier, the aliases in
 * scope and each module's first segment, a namespace no module defines among them; after a qualifier, the modules under
 * what it names at any depth, a namespace no module defines included. Both settings give the same answers: module names
 * come from the name index and the aliases written before the caret, not from what is visible.
 */
class ModuleSegmentCompletionTest : ExpanderSettingTestCase() {
    fun testWithNoQualifierEachModulesFirstSegmentIsOffered() = assertWithNoQualifierEachModulesFirstSegmentIsOffered()

    fun testWithNoQualifierEachModulesFirstSegmentIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertWithNoQualifierEachModulesFirstSegmentIsOffered)

    fun testWithNoQualifierANamespaceNoModuleDefinesIsOffered() = assertWithNoQualifierANamespaceNoModuleDefinesIsOffered()

    fun testWithNoQualifierANamespaceNoModuleDefinesIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertWithNoQualifierANamespaceNoModuleDefinesIsOffered)

    fun testANamespaceNoModuleDefinesOpensWhereItsSegmentIsWritten() = assertANamespaceNoModuleDefinesOpensWhereItsSegmentIsWritten()

    fun testANamespaceNoModuleDefinesOpensWhereItsSegmentIsWrittenWithTheExpanderOn() =
        withTheExpanderOn(::assertANamespaceNoModuleDefinesOpensWhereItsSegmentIsWritten)

    fun testANamespaceAModuleWritesAsAnAtomShowsThatModulesDocumentation() =
        assertANamespaceAModuleWritesAsAnAtomShowsThatModulesDocumentation()

    fun testANamespaceAModuleWritesAsAnAtomShowsThatModulesDocumentationWithTheExpanderOn() =
        withTheExpanderOn(::assertANamespaceAModuleWritesAsAnAtomShowsThatModulesDocumentation)

    fun testANamespaceNoModuleDefinesTakesItsPlaceFromItsModulesFile() = assertANamespaceNoModuleDefinesTakesItsPlaceFromItsModulesFile()

    fun testANamespaceNoModuleDefinesTakesItsPlaceFromItsModulesFileWithTheExpanderOn() =
        withTheExpanderOn(::assertANamespaceNoModuleDefinesTakesItsPlaceFromItsModulesFile)

    fun testOfferingANamespaceNoModuleDefinesParsesNoFileUntilItIsNavigatedTo() =
        assertOfferingANamespaceNoModuleDefinesParsesNoFileUntilItIsNavigatedTo()

    fun testOfferingANamespaceNoModuleDefinesParsesNoFileUntilItIsNavigatedToWithTheExpanderOn() =
        withTheExpanderOn(::assertOfferingANamespaceNoModuleDefinesParsesNoFileUntilItIsNavigatedTo)

    fun testWithNoQualifierAnAliasIsOfferedWithoutTheModulesUnderIt() =
        assertWithNoQualifierAnAliasIsOfferedWithoutTheModulesUnderIt()

    fun testWithNoQualifierAnAliasIsOfferedWithoutTheModulesUnderItWithTheExpanderOn() =
        withTheExpanderOn(::assertWithNoQualifierAnAliasIsOfferedWithoutTheModulesUnderIt)

    fun testAfterAQualifierNoModuleDefinesTheModulesUnderItAreOffered() =
        assertAfterAQualifierNoModuleDefinesTheModulesUnderItAreOffered()

    fun testAfterAQualifierNoModuleDefinesTheModulesUnderItAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAQualifierNoModuleDefinesTheModulesUnderItAreOffered)

    fun testAfterAQualifierTheModulesUnderItAreOfferedAtAnyDepth() = assertAfterAQualifierTheModulesUnderItAreOfferedAtAnyDepth()

    fun testAfterAQualifierTheModulesUnderItAreOfferedAtAnyDepthWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAQualifierTheModulesUnderItAreOfferedAtAnyDepth)

    fun testAfterAModuleWithOnlyItsBeamTheModulesUnderItAreOffered() =
        assertAfterAModuleWithOnlyItsBeamTheModulesUnderItAreOffered()

    fun testAfterAModuleWithOnlyItsBeamTheModulesUnderItAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAModuleWithOnlyItsBeamTheModulesUnderItAreOffered)

    fun testAfterAModuleWithItsSourceAndItsBeamEachModuleUnderItIsOfferedOnce() =
        assertAfterAModuleWithItsSourceAndItsBeamEachModuleUnderItIsOfferedOnce()

    fun testAfterAModuleWithItsSourceAndItsBeamEachModuleUnderItIsOfferedOnceWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAModuleWithItsSourceAndItsBeamEachModuleUnderItIsOfferedOnce)

    fun testAfterAnErlangModuleNoModuleIsOffered() =
        assertAfterAnErlangModuleNoModuleIsOffered()

    fun testAfterAnErlangModuleNoModuleIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAnErlangModuleNoModuleIsOffered)

    fun testAfterModuleTheModulesUnderTheEnclosingModuleAreOffered() =
        assertAfterModuleTheModulesUnderTheEnclosingModuleAreOffered()

    fun testAfterModuleTheModulesUnderTheEnclosingModuleAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterModuleTheModulesUnderTheEnclosingModuleAreOffered)

    fun testAfterARequireAsNameTheModulesUnderItsTargetAreOffered() =
        assertAfterARequireAsNameTheModulesUnderItsTargetAreOffered()

    fun testAfterARequireAsNameTheModulesUnderItsTargetAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterARequireAsNameTheModulesUnderItsTargetAreOffered)

    fun testAfterAnAliasAsNameTheModulesUnderItsTargetAreOffered() =
        assertAfterAnAliasAsNameTheModulesUnderItsTargetAreOffered()

    fun testAfterAnAliasAsNameTheModulesUnderItsTargetAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAnAliasAsNameTheModulesUnderItsTargetAreOffered)

    fun testAfterAnAliasOfANamespaceNoModuleDefinesTheModulesUnderItAreOffered() =
        assertAfterAnAliasOfANamespaceNoModuleDefinesTheModulesUnderItAreOffered()

    fun testAfterAnAliasOfANamespaceNoModuleDefinesTheModulesUnderItAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAnAliasOfANamespaceNoModuleDefinesTheModulesUnderItAreOffered)

    fun testAfterAnAliasAsNameOfANamespaceNoModuleDefinesTheModulesUnderItAreOffered() =
        assertAfterAnAliasAsNameOfANamespaceNoModuleDefinesTheModulesUnderItAreOffered()

    fun testAfterAnAliasAsNameOfANamespaceNoModuleDefinesTheModulesUnderItAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAnAliasAsNameOfANamespaceNoModuleDefinesTheModulesUnderItAreOffered)

    fun testInAModuleANestedModulesAliasIsOffered() = assertInAModuleANestedModulesAliasIsOffered()

    fun testInAModuleANestedModulesAliasIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInAModuleANestedModulesAliasIsOffered)

    fun testAfterANestedModulesAliasTheModulesUnderItAreOffered() = assertAfterANestedModulesAliasTheModulesUnderItAreOffered()

    fun testAfterANestedModulesAliasTheModulesUnderItAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterANestedModulesAliasTheModulesUnderItAreOffered)

    fun testAModuleChosenAfterANestedModulesAliasGoesToTheModuleThatAliasNames() =
        assertAModuleChosenAfterANestedModulesAliasGoesToTheModuleThatAliasNames()

    fun testAModuleChosenAfterANestedModulesAliasGoesToTheModuleThatAliasNamesWithTheExpanderOn() =
        withTheExpanderOn(::assertAModuleChosenAfterANestedModulesAliasGoesToTheModuleThatAliasNames)

    fun testAfterAQualifierANameThatIsNoAliasIsNotOffered() = assertAfterAQualifierANameThatIsNoAliasIsNotOffered()

    fun testAfterAQualifierANameThatIsNoAliasIsNotOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAQualifierANameThatIsNoAliasIsNotOffered)

    fun testInAMultipleAliasAfterAnAliasOfANamespaceNoModuleDefinesTheModulesUnderItAreOffered() =
        assertInAMultipleAliasAfterAnAliasOfANamespaceNoModuleDefinesTheModulesUnderItAreOffered()

    fun testInAMultipleAliasAfterAnAliasOfANamespaceNoModuleDefinesTheModulesUnderItAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInAMultipleAliasAfterAnAliasOfANamespaceNoModuleDefinesTheModulesUnderItAreOffered)

    fun testAfterModuleANamespaceNoModuleDefinesIsUnderTheModuleNotAnAliasOfItsName() =
        assertAfterModuleANamespaceNoModuleDefinesIsUnderTheModuleNotAnAliasOfItsName()

    fun testAfterModuleANamespaceNoModuleDefinesIsUnderTheModuleNotAnAliasOfItsNameWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterModuleANamespaceNoModuleDefinesIsUnderTheModuleNotAnAliasOfItsName)

    fun testAfterAnAliasOfAModuleQualifiedNamespaceTheModulesUnderTheModuleAreOffered() =
        assertAfterAnAliasOfAModuleQualifiedNamespaceTheModulesUnderTheModuleAreOffered()

    fun testAfterAnAliasOfAModuleQualifiedNamespaceTheModulesUnderTheModuleAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAnAliasOfAModuleQualifiedNamespaceTheModulesUnderTheModuleAreOffered)

    fun testAfterAModuleQualifiedAliasTheModulesUnderTheModuleAreOffered() =
        assertAfterAModuleQualifiedAliasTheModulesUnderTheModuleAreOffered()

    fun testAfterAModuleQualifiedAliasTheModulesUnderTheModuleAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAModuleQualifiedAliasTheModulesUnderTheModuleAreOffered)

    fun testInAMultipleAliasAfterModuleTheModulesUnderTheEnclosingModuleAreOffered() =
        assertInAMultipleAliasAfterModuleTheModulesUnderTheEnclosingModuleAreOffered()

    fun testInAMultipleAliasAfterModuleTheModulesUnderTheEnclosingModuleAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInAMultipleAliasAfterModuleTheModulesUnderTheEnclosingModuleAreOffered)

    fun testBeforeANestedModulesDefinitionItsAliasDoesNotHold() = assertBeforeANestedModulesDefinitionItsAliasDoesNotHold()

    fun testBeforeANestedModulesDefinitionItsAliasDoesNotHoldWithTheExpanderOn() = withTheExpanderOn(::assertBeforeANestedModulesDefinitionItsAliasDoesNotHold)

    fun testAModuleChosenBeforeANestedModulesDefinitionGoesToTheModuleWritten() = assertAModuleChosenBeforeANestedModulesDefinitionGoesToTheModuleWritten()

    fun testAModuleChosenBeforeANestedModulesDefinitionGoesToTheModuleWrittenWithTheExpanderOn() = withTheExpanderOn(::assertAModuleChosenBeforeANestedModulesDefinitionGoesToTheModuleWritten)

    fun testANestedModulesNameIsNotOfferedBeforeItsDefinition() = assertANestedModulesNameIsNotOfferedBeforeItsDefinition()

    fun testANestedModulesNameIsNotOfferedBeforeItsDefinitionWithTheExpanderOn() = withTheExpanderOn(::assertANestedModulesNameIsNotOfferedBeforeItsDefinition)

    fun testAModuleChosenBeforeANestedModuleOfThatNameGoesToTheModuleWritten() = assertAModuleChosenBeforeANestedModuleOfThatNameGoesToTheModuleWritten()

    fun testAModuleChosenBeforeANestedModuleOfThatNameGoesToTheModuleWrittenWithTheExpanderOn() = withTheExpanderOn(::assertAModuleChosenBeforeANestedModuleOfThatNameGoesToTheModuleWritten)

    fun testANestedModulesAliasDoesNotHoldOutsideTheModuleItIsWrittenIn() = assertANestedModulesAliasDoesNotHoldOutsideTheModuleItIsWrittenIn()

    fun testANestedModulesAliasDoesNotHoldOutsideTheModuleItIsWrittenInWithTheExpanderOn() = withTheExpanderOn(::assertANestedModulesAliasDoesNotHoldOutsideTheModuleItIsWrittenIn)

    fun testAModuleChosenOutsideTheModuleANestedAliasIsWrittenInGoesToTheModuleWritten() = assertAModuleChosenOutsideTheModuleANestedAliasIsWrittenInGoesToTheModuleWritten()

    fun testAModuleChosenOutsideTheModuleANestedAliasIsWrittenInGoesToTheModuleWrittenWithTheExpanderOn() = withTheExpanderOn(::assertAModuleChosenOutsideTheModuleANestedAliasIsWrittenInGoesToTheModuleWritten)

    fun testAfterAnAliasAsNameOfAnAliasedNameTheModulesUnderItsTargetAreOffered() = assertAfterAnAliasAsNameOfAnAliasedNameTheModulesUnderItsTargetAreOffered()

    fun testAfterAnAliasAsNameOfAnAliasedNameTheModulesUnderItsTargetAreOfferedWithTheExpanderOn() = withTheExpanderOn(::assertAfterAnAliasAsNameOfAnAliasedNameTheModulesUnderItsTargetAreOffered)

    fun testAfterAnAliasOfItsOwnNameTheModulesUnderItsTargetAreOffered() = assertAfterAnAliasOfItsOwnNameTheModulesUnderItsTargetAreOffered()

    fun testAfterAnAliasOfItsOwnNameTheModulesUnderItsTargetAreOfferedWithTheExpanderOn() = withTheExpanderOn(::assertAfterAnAliasOfItsOwnNameTheModulesUnderItsTargetAreOffered)

    fun testInANestedModulesOwnBodyItsAliasHolds() = assertInANestedModulesOwnBodyItsAliasHolds()

    fun testInANestedModulesOwnBodyItsAliasHoldsWithTheExpanderOn() = withTheExpanderOn(::assertInANestedModulesOwnBodyItsAliasHolds)

    fun testAfterAnAliasAsNameOfAnAliasTheModulesUnderItsTargetAreOffered() = assertAfterAnAliasAsNameOfAnAliasTheModulesUnderItsTargetAreOffered()

    fun testAfterAnAliasAsNameOfAnAliasTheModulesUnderItsTargetAreOfferedWithTheExpanderOn() = withTheExpanderOn(::assertAfterAnAliasAsNameOfAnAliasTheModulesUnderItsTargetAreOffered)

    fun testAfterAnAliasOfAnAliasTheModulesUnderItsTargetAreOffered() = assertAfterAnAliasOfAnAliasTheModulesUnderItsTargetAreOffered()

    fun testAfterAnAliasOfAnAliasTheModulesUnderItsTargetAreOfferedWithTheExpanderOn() = withTheExpanderOn(::assertAfterAnAliasOfAnAliasTheModulesUnderItsTargetAreOffered)

    fun testAfterAnAliasOfNoModuleNothingIsOffered() = assertAfterAnAliasOfNoModuleNothingIsOffered()

    fun testAfterAnAliasOfNoModuleNothingIsOfferedWithTheExpanderOn() = withTheExpanderOn(::assertAfterAnAliasOfNoModuleNothingIsOffered)

    fun testAfterANestedModulesAliasNoModuleUnderItsNameAsWrittenIsOffered() = assertAfterANestedModulesAliasNoModuleUnderItsNameAsWrittenIsOffered()

    fun testAfterANestedModulesAliasNoModuleUnderItsNameAsWrittenIsOfferedWithTheExpanderOn() = withTheExpanderOn(::assertAfterANestedModulesAliasNoModuleUnderItsNameAsWrittenIsOffered)

    fun testAfterANestedModuleNearerThanAnAliasOfItsNameTheModulesUnderItAreOffered() = assertAfterANestedModuleNearerThanAnAliasOfItsNameTheModulesUnderItAreOffered()

    fun testAfterANestedModuleNearerThanAnAliasOfItsNameTheModulesUnderItAreOfferedWithTheExpanderOn() = withTheExpanderOn(::assertAfterANestedModuleNearerThanAnAliasOfItsNameTheModulesUnderItAreOffered)

    fun testAfterModuleInANestedModuleTheModulesUnderItsFullNameAreOffered() =
        assertAfterModuleInANestedModuleTheModulesUnderItsFullNameAreOffered()

    fun testAfterModuleInANestedModuleTheModulesUnderItsFullNameAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterModuleInANestedModuleTheModulesUnderItsFullNameAreOffered)

    fun testAfterModuleAloneInANestedModuleTheModulesUnderItsFullNameAreOffered() =
        assertAfterModuleAloneInANestedModuleTheModulesUnderItsFullNameAreOffered()

    fun testAfterModuleAloneInANestedModuleTheModulesUnderItsFullNameAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterModuleAloneInANestedModuleTheModulesUnderItsFullNameAreOffered)

    fun testAfterModuleInAUsingQuoteNoModuleOfTheQuotingModuleIsOffered() =
        assertAfterModuleInAUsingQuoteNoModuleOfTheQuotingModuleIsOffered()

    fun testAfterModuleInAUsingQuoteNoModuleOfTheQuotingModuleIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterModuleInAUsingQuoteNoModuleOfTheQuotingModuleIsOffered)

    fun testAfterModuleInADefimplForAListNoTypesModuleIsOffered() = assertAfterModuleInADefimplForAListNoTypesModuleIsOffered()

    fun testAfterModuleInADefimplForAListNoTypesModuleIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterModuleInADefimplForAListNoTypesModuleIsOffered)

    fun testAfterAnUnquotedModuleNothingIsOffered() = assertAfterAnUnquotedModuleNothingIsOffered()

    fun testAfterAnUnquotedModuleNothingIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAnUnquotedModuleNothingIsOffered)

    fun testAfterATopLevelModuleNothingIsOffered() = assertAfterATopLevelModuleNothingIsOffered()

    fun testAfterATopLevelModuleNothingIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterATopLevelModuleNothingIsOffered)

    fun testAfterAnUnquotedModuleInADefimplForAListNoTypesModuleIsOffered() =
        assertAfterAnUnquotedModuleInADefimplForAListNoTypesModuleIsOffered()

    fun testAfterAnUnquotedModuleInADefimplForAListNoTypesModuleIsOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAnUnquotedModuleInADefimplForAListNoTypesModuleIsOffered)

    fun testAfterAnAliasAsNameOfANamespaceNoModuleDefinesAModuleOfThatNameIsNotRead() =
        assertAfterAnAliasAsNameOfANamespaceNoModuleDefinesAModuleOfThatNameIsNotRead()

    fun testAfterAnAliasAsNameOfANamespaceNoModuleDefinesAModuleOfThatNameIsNotReadWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAnAliasAsNameOfANamespaceNoModuleDefinesAModuleOfThatNameIsNotRead)

    /**
     * In `defmodule Inner` nested in `Outer`, `__MODULE__` is `Outer.Inner`, so `__MODULE__.Missing.`, a namespace no
     * module defines, offers what is under `Outer.Inner.Missing`, not a top-level `Inner.Missing`.
     */
    private fun assertAfterModuleInANestedModuleTheModulesUnderItsFullNameAreOffered() {
        myFixture.addFileToProject("lib/outer/inner/missing/leaf.ex", "defmodule Outer.Inner.Missing.Leaf do\nend\n")
        myFixture.addFileToProject("lib/inner/missing/stray.ex", "defmodule Inner.Missing.Stray do\nend\n")
        myFixture.configureByText(
            "outer.ex",
            "defmodule Outer do\n  defmodule Inner do\n    def f, do: __MODULE__.Missing.<caret>\n  end\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "Leaf")
    }

    /** In `defmodule Inner` nested in `Outer`, `__MODULE__.` offers what is under `Outer.Inner`, not a top-level `Inner`. */
    private fun assertAfterModuleAloneInANestedModuleTheModulesUnderItsFullNameAreOffered() {
        myFixture.addFileToProject("lib/outer/inner/child.ex", "defmodule Outer.Inner.Child do\nend\n")
        myFixture.addFileToProject("lib/inner/cousin.ex", "defmodule Inner.Cousin do\nend\n")
        myFixture.configureByText("outer.ex", "defmodule Outer do\n  defmodule Inner do\n    def f, do: __MODULE__.C<caret>\n  end\nend\n")

        assertSameElements(myFixture.shownLookupStrings(), "Child")
    }

    /** In a `quote`, `__MODULE__` is the module the code is injected into, which isn't known, not the module quoting it. */
    private fun assertAfterModuleInAUsingQuoteNoModuleOfTheQuotingModuleIsOffered() {
        myFixture.addFileToProject("lib/lib/child.ex", "defmodule Lib.Child do\nend\n")
        myFixture.configureByText(
            "lib.ex",
            "defmodule Lib do\n  defmacro __using__(_) do\n    quote do\n      def f, do: __MODULE__.C<caret>\n    end\n  end\nend\n"
        )

        assertDoesntContain(myFixture.shownLookupStrings(), "Child")
    }

    /** Outside any module `__MODULE__.|` offers nothing. */
    private fun assertAfterATopLevelModuleNothingIsOffered() {
        myFixture.addFileToProject("lib/child.ex", "defmodule Child do\nend\n")
        myFixture.configureByText("top.exs", "__MODULE__.<caret>\n")

        assertEmpty(myFixture.shownLookupStrings())
    }

    /**
     * Elixir reads no cursor context after a call's `.`, so `unquote(__MODULE__).C|` offers nothing, not even the modules
     * under the quoting module that `unquote(__MODULE__).Child` resolves to.
     */
    private fun assertAfterAnUnquotedModuleNothingIsOffered() {
        myFixture.addFileToProject("lib/lib/child.ex", "defmodule Lib.Child do\nend\n")
        myFixture.configureByText(
            "lib.ex",
            "defmodule Lib do\n  defmacro m do\n    quote do\n      unquote(__MODULE__).C<caret>\n    end\n  end\nend\n"
        )

        assertEmpty(myFixture.shownLookupStrings())
    }

    /**
     * `unquote(__MODULE__)` in a `quote` in a `defimpl` for a list is the `defimpl`'s `__MODULE__`, which names no one
     * module, so nothing under a type's module is offered.
     */
    private fun assertAfterAnUnquotedModuleInADefimplForAListNoTypesModuleIsOffered() {
        myFixture.addFileToProject("lib/p/a/child.ex", "defmodule P.A.Child do\nend\n")
        myFixture.addFileToProject("lib/p/b/child.ex", "defmodule P.B.Child do\nend\n")
        myFixture.configureByText(
            "impl.ex",
            "defimpl P, for: [A, B] do\n  defmacro m do\n    quote do\n      unquote(__MODULE__).C<caret>\n    end\n  end\nend\n"
        )

        assertDoesntContain(myFixture.shownLookupStrings(), "Child")
    }

    /** A `defimpl` for a list defines a module for each type, so its `__MODULE__` names no one module to offer under. */
    private fun assertAfterModuleInADefimplForAListNoTypesModuleIsOffered() {
        myFixture.addFileToProject("lib/p/a/child.ex", "defmodule P.A.Child do\nend\n")
        myFixture.addFileToProject("lib/p/b/child.ex", "defmodule P.B.Child do\nend\n")
        myFixture.configureByText("impl.ex", "defimpl P, for: [A, B] do\n  def f(_), do: __MODULE__.C<caret>\nend\n")

        assertDoesntContain(myFixture.shownLookupStrings(), "Child")
    }

    /** `Short` is `Long.Namespace` where the alias holds, as Elixir expands it, though no module defines that namespace. */
    private fun assertAfterAnAliasAsNameOfANamespaceNoModuleDefinesAModuleOfThatNameIsNotRead() {
        myFixture.addFileToProject("lib/long/namespace/sub.ex", "defmodule Long.Namespace.Sub do\nend\n")
        myFixture.addFileToProject("lib/short.ex", "defmodule Short do\nend\n\ndefmodule Short.Wrong do\nend\n")
        myFixture.configureByText(
            "user.ex",
            "defmodule User do\n  alias Long.Namespace, as: Short\n\n  def f, do: Short.<caret>\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "Sub")
    }

    private fun assertInAModuleANestedModulesAliasIsOffered() {
        myFixture.configureByText(
            "outer.ex",
            "defmodule Outer do\n  defmodule Ns.Leaf do\n  end\n\n  def f, do: N<caret>\nend\n"
        )

        assertOnlyFirstSegments(myFixture.shownLookupStrings(), "Ns")
    }

    private fun assertAfterANestedModulesAliasTheModulesUnderItAreOffered() {
        myFixture.configureByText(
            "outer.ex",
            "defmodule Outer do\n  defmodule Ns.Leaf do\n  end\n\n  def f, do: Ns.<caret>\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "Leaf")
    }

    /** `Ns` stands for `Outer.Ns` in `Outer`, so the `Ns.Other` written goes to `Outer.Ns.Other`, as Elixir compiles it. */
    private fun assertAModuleChosenAfterANestedModulesAliasGoesToTheModuleThatAliasNames() {
        myFixture.addFileToProject("lib/outer/ns/other.ex", "defmodule Outer.Ns.Other do\nend\n")
        myFixture.configureByText(
            "outer.ex",
            "defmodule Outer do\n  defmodule Ns.Leaf do\n  end\n\n  def f, do: Ns.<caret>\nend\n"
        )

        myFixture.chooseItem(null, "Other")

        myFixture.checkResult("defmodule Outer do\n  defmodule Ns.Leaf do\n  end\n\n  def f, do: Ns.Other<caret>\nend\n")
        assertEquals(listOf("other.ex"), validResolvedFileNames())
    }

    private fun assertAfterAQualifierANameThatIsNoAliasIsNotOffered() {
        myFixture.addFileToProject(
            "lib/hello.ex",
            "defmodule Hello.World do\nend\n\ndefmodule :\"Elixir.Hello.world\" do\nend\n"
        )
        myFixture.configureByText("user.ex", "defmodule User do\n  def f, do: Hello.<caret>\nend\n")

        assertSameElements(myFixture.shownLookupStrings(), "World")
    }

    private fun assertInAMultipleAliasAfterAnAliasOfANamespaceNoModuleDefinesTheModulesUnderItAreOffered() {
        myFixture.addFileToProject("lib/missing/thing/sub.ex", "defmodule Missing.Thing.Sub do\nend\n")
        myFixture.configureByText(
            "user.ex",
            "defmodule User do\n  alias Missing.Thing\n  alias Thing.{S<caret>}\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "Sub")
    }

    private fun assertInAMultipleAliasAfterModuleTheModulesUnderTheEnclosingModuleAreOffered() {
        myFixture.addFileToProject("lib/outer/sub.ex", "defmodule Outer.Sub do\nend\n")
        myFixture.configureByText("outer.ex", "defmodule Outer do\n  alias __MODULE__.{S<caret>}\nend\n")

        assertSameElements(myFixture.shownLookupStrings(), "Sub")
    }

    private fun assertAfterAnAliasOfANamespaceNoModuleDefinesTheModulesUnderItAreOffered() {
        myFixture.addFileToProject("lib/missing/thing/sub.ex", "defmodule Missing.Thing.Sub do\nend\n")
        myFixture.configureByText("user.ex", "defmodule User do\n  alias Missing.Thing\n\n  def f, do: Thing.<caret>\nend\n")

        assertSameElements(myFixture.shownLookupStrings(), "Sub")
    }

    private fun assertAfterAnAliasAsNameOfANamespaceNoModuleDefinesTheModulesUnderItAreOffered() {
        myFixture.addFileToProject("lib/missing/thing/sub.ex", "defmodule Missing.Thing.Sub do\nend\n")
        myFixture.configureByText(
            "user.ex",
            "defmodule User do\n  require Missing.Thing, as: First\n\n  def f, do: First.<caret>\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "Sub")
    }

    private fun assertWithNoQualifierEachModulesFirstSegmentIsOffered() {
        myFixture.addFileToProject("lib/outer.ex", "defmodule Outer do\nend\n\ndefmodule Outer.Inner.Leaf do\nend\n")
        myFixture.configureByText("user.ex", "defmodule User do\n  def f, do: Ou<caret>\nend\n")

        assertOnlyFirstSegments(myFixture.shownLookupStrings(), "Outer")
    }

    private fun assertWithNoQualifierANamespaceNoModuleDefinesIsOffered() {
        myFixture.addFileToProject("lib/hello/world.ex", "defmodule Hello.World do\nend\n")
        myFixture.configureByText("user.ex", "defmodule User do\n  def f, do: Hel<caret>\nend\n")

        assertOnlyFirstSegments(myFixture.shownLookupStrings(), "Hello")
    }

    private fun assertANamespaceNoModuleDefinesOpensWhereItsSegmentIsWritten() {
        val definition = "defmodule Hello.World do\n  @moduledoc \"The world module\"\nend\n"
        val item = namespaceItem(definition)

        assertNull(shownPresentation(item).icon)
        val element = item.psiElement!!
        assertEquals("world.ex", element.containingFile.name)
        val navigation = element.navigationElement
        assertInstanceOf(navigation, ElixirAlias::class.java)
        assertEquals("Hello", navigation.text)
        assertEquals("world.ex", navigation.containingFile.name)
        assertEquals(definition.indexOf("Hello"), navigation.textOffset)
        assertNull(myFixture.quickDocumentationOf(project, item))

        myFixture.chooseItem(null, "Hello")

        myFixture.checkResult("defmodule User do\n  def f, do: Hello<caret>\nend\n")
    }

    private fun assertANamespaceAModuleWritesAsAnAtomShowsThatModulesDocumentation() {
        val item = namespaceItem("defmodule :\"Elixir.Hello.World\" do\n  @moduledoc \"The world module\"\nend\n")

        val documentation = myFixture.quickDocumentationOf(project, item)

        assertTrue("$documentation", documentation.orEmpty().contains("The world module"))
    }

    private fun assertOfferingANamespaceNoModuleDefinesParsesNoFileUntilItIsNavigatedTo() {
        val world = myFixture.addFileToProject("lib/hello/world.ex", "defmodule Hello.World do\nend\n").virtualFile
        myFixture.configureByText("user.ex", "defmodule User do\n  def f, do: Hel<caret>\nend\n")
        dropPsi(project)
        PsiManager.getInstance(project).findFile(myFixture.file.virtualFile)!!.node
        assertFalse("world.ex is let go", isLoaded(project, world))

        val (item, offering) = loads(project) { offeredHello() }

        assertDoesntContain(offering, world)
        val (_, navigating) = loads(project) { item.psiElement!!.navigationElement }
        assertContainsElements(navigating, world)
    }

    /** `Hello`'s module is next to the file edited, so it comes before `Hella`, whose module is further off. */
    private fun assertANamespaceNoModuleDefinesTakesItsPlaceFromItsModulesFile() {
        myFixture.addFileToProject("world.ex", "defmodule Hello.World do\nend\n")
        myFixture.addFileToProject("lib/other/deep/hella.ex", "defmodule Hella do\nend\n")

        val offered = myFixture.shownLookupStrings("user.ex", "defmodule User do\n  def f, do: Hel<caret>\nend\n")

        assertEquals(listOf("Hello", "Hella"), offered.filter { it == "Hello" || it == "Hella" })
    }

    /** The item for the namespace `Hello`, which only the module [definition] writes. */
    private fun namespaceItem(definition: String): LookupElement {
        myFixture.addFileToProject("lib/hello/world.ex", definition)
        myFixture.configureByText("user.ex", "defmodule User do\n  def f, do: Hel<caret>\nend\n")

        return offeredHello()
    }

    private fun offeredHello(): LookupElement =
        myFixture.shownLookup().items.single { it.lookupString == "Hello" }.also { shownPresentation(it) }

    private fun assertWithNoQualifierAnAliasIsOfferedWithoutTheModulesUnderIt() {
        myFixture.addFileToProject("lib/hello/world.ex", "defmodule Hello.World do\nend\n\ndefmodule Hello.World.Sub do\nend\n")
        myFixture.configureByText("user.ex", "defmodule User do\n  alias Hello.World\n\n  def f, do: Wor<caret>\nend\n")

        assertOnlyFirstSegments(myFixture.shownLookupStrings(), "World")
    }

    private fun assertAfterAQualifierNoModuleDefinesTheModulesUnderItAreOffered() {
        myFixture.addFileToProject("lib/hello/world.ex", "defmodule Hello.World do\nend\n")
        myFixture.configureByText("user.ex", "defmodule User do\n  def f, do: Hello.W<caret>\nend\n")

        assertSameElements(myFixture.shownLookupStrings(), "World")
    }

    private fun assertAfterAQualifierTheModulesUnderItAreOfferedAtAnyDepth() {
        myFixture.addFileToProject("lib/outer.ex", "defmodule Outer do\nend\n\ndefmodule Outer.Inner.Leaf do\nend\n")
        myFixture.configureByText("user.ex", "defmodule User do\n  def f, do: Outer.I<caret>\nend\n")

        assertSameElements(myFixture.shownLookupStrings(), "Inner.Leaf")
    }

    private fun assertAfterAModuleWithOnlyItsBeamTheModulesUnderItAreOffered() {
        myFixture.addCompiledSource(NESTING, sources = emptyList())
        myFixture.configureByText("user.ex", "defmodule User do\n  def f, do: Outer.<caret>\nend\n")

        assertEquals(listOf("Inner.Leaf", "Sub"), shownModules())
    }

    private fun assertAfterAModuleWithItsSourceAndItsBeamEachModuleUnderItIsOfferedOnce() {
        myFixture.addCompiledSource(NESTING)
        myFixture.configureByText("user.ex", "defmodule User do\n  def f, do: Outer.<caret>\nend\n")

        assertEquals(listOf("Inner.Leaf", "Sub"), shownModules())
    }

    private fun assertAfterAnErlangModuleNoModuleIsOffered() {
        addOtpStdlib(module, testRootDisposable)
        myFixture.addCompiledSource(NESTING, sources = emptyList())
        myFixture.configureByText("user.ex", "defmodule User do\n  def f, do: :lists.<caret>\nend\n")

        assertEmpty(shownModules())
    }

    private fun assertAfterModuleTheModulesUnderTheEnclosingModuleAreOffered() {
        myFixture.addFileToProject("lib/outer/sub.ex", "defmodule Outer.Sub do\nend\n")
        myFixture.configureByText("outer.ex", "defmodule Outer do\n  def f, do: __MODULE__.S<caret>\nend\n")

        assertSameElements(myFixture.shownLookupStrings(), "Sub")
    }

    private fun assertAfterARequireAsNameTheModulesUnderItsTargetAreOffered() {
        myFixture.addFileToProject("lib/target.ex", "defmodule Target do\nend\n\ndefmodule Target.Sub do\nend\n")
        myFixture.configureByText("user.ex", "defmodule User do\n  require Target, as: First\n\n  def f, do: First.<caret>\nend\n")

        assertSameElements(myFixture.shownLookupStrings(), "Sub")
    }

    private fun assertAfterAnAliasAsNameTheModulesUnderItsTargetAreOffered() {
        myFixture.addFileToProject("lib/target.ex", "defmodule Target do\nend\n\ndefmodule Target.Sub do\nend\n")
        myFixture.configureByText("user.ex", "defmodule User do\n  alias Target, as: First\n\n  def f, do: First.<caret>\nend\n")

        assertSameElements(myFixture.shownLookupStrings(), "Sub")
    }

    /** Elixir's `defmodule` aliases `Ns` from where it is written on, so before it `Ns.` is the module written. */
    private fun assertBeforeANestedModulesDefinitionItsAliasDoesNotHold() {
        myFixture.addFileToProject("lib/ns/plain.ex", "defmodule Ns.Plain do\nend\n")
        myFixture.addFileToProject("lib/outer/ns/nested.ex", "defmodule Outer.Ns.Nested do\nend\n")
        myFixture.configureByText(
            "outer.ex",
            "defmodule Outer do\n  def f, do: Ns.<caret>\n\n  defmodule Ns.Leaf do\n  end\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "Plain")
    }

    private fun assertAModuleChosenBeforeANestedModulesDefinitionGoesToTheModuleWritten() {
        myFixture.addFileToProject("lib/ns_other.ex", "defmodule Ns.Other do\nend\n")
        myFixture.addFileToProject("lib/outer_ns_other.ex", "defmodule Outer.Ns.Other do\nend\n")
        myFixture.configureByText(
            "outer.ex",
            "defmodule Outer do\n  def f, do: Ns.<caret>\n\n  defmodule Ns.Leaf do\n  end\nend\n"
        )

        myFixture.chooseItem(null, "Other")

        myFixture.checkResult("defmodule Outer do\n  def f, do: Ns.Other<caret>\n\n  defmodule Ns.Leaf do\n  end\nend\n")
        assertEquals(listOf("ns_other.ex"), validResolvedFileNames())
    }

    private fun assertANestedModulesNameIsNotOfferedBeforeItsDefinition() {
        myFixture.configureByText(
            "outer.ex",
            "defmodule Outer do\n  def f, do: N<caret>\n\n  defmodule Ns.Leaf do\n  end\nend\n"
        )

        assertDoesntContain(myFixture.shownLookupStrings(), "Ns")
    }

    /** Before `defmodule Inner` in `Outer`, `Inner` is the module `Inner`, not `Outer.Inner`. */
    private fun assertAModuleChosenBeforeANestedModuleOfThatNameGoesToTheModuleWritten() {
        myFixture.addFileToProject("lib/inner.ex", "defmodule Inner do\nend\n")
        myFixture.configureByText(
            "outer.ex",
            "defmodule Outer do\n  def f, do: Inn<caret>\n\n  defmodule Inner do\n  end\nend\n"
        )

        myFixture.chooseItem(null, "Inner")

        myFixture.checkResult("defmodule Outer do\n  def f, do: Inner<caret>\n\n  defmodule Inner do\n  end\nend\n")
        assertEquals(listOf("inner.ex"), validResolvedFileNames())
    }

    /** The alias `defmodule Ns.Leaf` makes in `A` holds in `A`, not in `Outer` around it. */
    private fun assertANestedModulesAliasDoesNotHoldOutsideTheModuleItIsWrittenIn() {
        myFixture.addFileToProject("lib/ns/plain.ex", "defmodule Ns.Plain do\nend\n")
        myFixture.configureByText(
            "outer.ex",
            "defmodule Outer do\n  defmodule A do\n    defmodule Ns.Leaf do\n    end\n  end\n\n  def f, do: Ns.<caret>\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "Plain")
    }

    private fun assertAModuleChosenOutsideTheModuleANestedAliasIsWrittenInGoesToTheModuleWritten() {
        myFixture.addFileToProject("lib/ns_other.ex", "defmodule Ns.Other do\nend\n")
        myFixture.addFileToProject("lib/outer_a_ns_other.ex", "defmodule Outer.A.Ns.Other do\nend\n")
        myFixture.configureByText(
            "outer.ex",
            "defmodule Outer do\n  defmodule A do\n    defmodule Ns.Leaf do\n    end\n  end\n\n  def f, do: Ns.<caret>\nend\n"
        )

        myFixture.chooseItem(null, "Other")

        assertEquals(listOf("ns_other.ex"), validResolvedFileNames())
    }

    /** `Second` is `First` as written, and `First` is `Long.Namespace` where that is written. */
    private fun assertAfterAnAliasAsNameOfAnAliasedNameTheModulesUnderItsTargetAreOffered() {
        myFixture.addFileToProject("lib/sub.ex", "defmodule Long.Namespace.Sub do\nend\n")
        myFixture.configureByText(
            "user.ex",
            "defmodule User do\n  alias Long.Namespace, as: First\n  alias First, as: Second\n\n  def f, do: Second.<caret>\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "Sub")
    }

    /** `alias Self.Self` names `Self.Self`: its target is read through the aliases before it, not through itself. */
    private fun assertAfterAnAliasOfItsOwnNameTheModulesUnderItsTargetAreOffered() {
        myFixture.addFileToProject("lib/sub.ex", "defmodule Self.Self.Sub do\nend\n")
        myFixture.configureByText(
            "user.ex",
            "defmodule User do\n  alias Self.Self\n\n  def f, do: Self.<caret>\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "Sub")
    }

    private fun assertInANestedModulesOwnBodyItsAliasHolds() {
        myFixture.configureByText(
            "outer.ex",
            "defmodule Outer do\n  defmodule Ns.Leaf do\n    def g, do: Ns.<caret>\n  end\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "Leaf")
    }

    /** `Second` is `First.Child` as written, and `First` is `Root.Missing` where that is written, as Elixir expands it. */
    private fun assertAfterAnAliasAsNameOfAnAliasTheModulesUnderItsTargetAreOffered() {
        myFixture.addFileToProject("lib/leaf.ex", "defmodule Root.Missing.Child.Leaf do\nend\n")
        myFixture.configureByText(
            "user.ex",
            "defmodule User do\n  alias Root.Missing, as: First\n  alias First.Child, as: Second\n\n  def f, do: Second.<caret>\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "Leaf")
    }

    private fun assertAfterAnAliasOfAnAliasTheModulesUnderItsTargetAreOffered() {
        myFixture.addFileToProject("lib/leaf.ex", "defmodule Root.Missing.Child.Leaf do\nend\n")
        myFixture.configureByText(
            "user.ex",
            "defmodule User do\n  alias Root.Missing\n  alias Missing.Child\n\n  def f, do: Child.<caret>\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "Leaf")
    }

    private fun assertAfterModuleANamespaceNoModuleDefinesIsUnderTheModuleNotAnAliasOfItsName() =
        assertOnlyTheModuleUnderTheModuleOfferedIn("def f, do: __MODULE__.Missing.<caret>")

    private fun assertAfterAnAliasOfAModuleQualifiedNamespaceTheModulesUnderTheModuleAreOffered() =
        assertOnlyTheModuleUnderTheModuleOfferedIn("alias __MODULE__.Missing, as: M\n\n  def f, do: M.<caret>")

    private fun assertAfterAModuleQualifiedAliasTheModulesUnderTheModuleAreOffered() =
        assertOnlyTheModuleUnderTheModuleOfferedIn("alias __MODULE__.Missing\n\n  def f, do: Missing.<caret>")

    /**
     * In `defmodule Repro`, whose body is `alias Other, as: Repro` and then [body], only `Repro.Missing.Leaf` is offered,
     * not `Other.Missing.Wrong`: `__MODULE__` is `Repro` itself, as Elixir expands it, which no alias rewrites.
     */
    private fun assertOnlyTheModuleUnderTheModuleOfferedIn(body: String) {
        myFixture.addFileToProject("lib/leaf.ex", "defmodule Repro.Missing.Leaf do\nend\n")
        myFixture.addFileToProject("lib/wrong.ex", "defmodule Other.Missing.Wrong do\nend\n")
        myFixture.configureByText("repro.ex", "defmodule Repro do\n  alias Other, as: Repro\n  $body\nend\n")

        assertSameElements(myFixture.shownLookupStrings(), "Leaf")
    }

    /**
     * `alias unquote(module), as: Short` names no module until the macro runs, so nothing is under `Short.` there, though
     * a module `Short.Sub` exists.
     */
    private fun assertAfterAnAliasOfNoModuleNothingIsOffered() {
        myFixture.addFileToProject("lib/short.ex", "defmodule Short do\nend\n\ndefmodule Short.Sub do\nend\n")
        val text =
            "defmodule Reader do\n  defmacro run(module) do\n    quote do\n      alias unquote(module), as: Short\n      Short.<caret>\n    end\n  end\nend\n"
        myFixture.configureByText("reader.ex", text)

        assertEmpty(myFixture.shownLookupStrings())
        myFixture.checkResult(text)
    }

    /** `Ns` stands for `Outer.Ns` in `Outer`, so `Ns.Plain`, under the `Ns` written, is not offered after `Ns.`. */
    private fun assertAfterANestedModulesAliasNoModuleUnderItsNameAsWrittenIsOffered() {
        myFixture.addFileToProject("lib/ns/plain.ex", "defmodule Ns.Plain do\nend\n")
        myFixture.configureByText(
            "outer.ex",
            "defmodule Outer do\n  defmodule Ns.Leaf do\n  end\n\n  def f, do: Ns.<caret>\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "Leaf")
    }

    /**
     * A nested `defmodule Short` after `alias Target, as: Short` aliases `Short` to `Outer.Short` from there on, so
     * after `Short.` the modules under `Outer.Short` are offered, not those under `Target`.
     */
    private fun assertAfterANestedModuleNearerThanAnAliasOfItsNameTheModulesUnderItAreOffered() {
        myFixture.addFileToProject("lib/target.ex", "defmodule Target do\nend\n\ndefmodule Target.Sub do\nend\n")
        myFixture.configureByText(
            "outer.ex",
            "defmodule Outer do\n  alias Target, as: Short\n\n  defmodule Short do\n    defmodule Inner do\n    end\n  end\n\n  def f, do: Short.<caret>\nend\n"
        )

        assertSameElements(myFixture.shownLookupStrings(), "Inner")
    }

    /** The modules among what is offered, each as often as it is; functions are offered with them. */
    private fun shownModules(): List<String> = myFixture.shownLookupStrings().filter { it.first().isUpperCase() }.sorted()

    /** The files of what the reference before the caret resolves to validly. */
    private fun validResolvedFileNames(): List<String> =
        ReadAction.computeBlocking<List<String>, Throwable> {
            (myFixture.file.findReferenceAt(myFixture.caretOffset - 1) as PsiPolyVariantReference)
                .multiResolve(false)
                .filter { it.isValidResult }
                .map { it.element!!.containingFile.name }
        }

    private companion object {
        const val NESTING = "defmodule Outer do\nend\n\ndefmodule Outer.Inner.Leaf do\nend\n\ndefmodule Outer.Sub do\nend\n"
    }
}
