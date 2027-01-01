package org.elixir_lang.code_insight.completion

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.vfs.VfsUtil
import org.elixir_lang.code_insight.completeCandidateAtCaret
import org.elixir_lang.declaration.DefinedStruct
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.documentation.quickDocumentationOf
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.expander.psiLetGo
import org.elixir_lang.junit.onPooledThread

/**
 * What completion offers at a struct's name typed after `%` before its `{`, as IEx's `expand_structs` offers it: the
 * aliases in scope and the modules under what is typed, full names where nothing qualifies it. With the expander on,
 * only the modules that define a struct and aren't exceptions; with it off, every module, as it can't tell.
 */
class StructNameBeforeBraceCompletionTest : ExpanderSettingTestCase() {
    override fun setUp() {
        super.setUp()
        myFixture.addFileToProject("lib/shop/catalog/product_link.ex", "defmodule Shop.Catalog.ProductLink do\n  @moduledoc \"A link to a product.\"\n\n  defstruct [:link, :id]\nend\n")
        myFixture.addFileToProject("lib/shop/catalog/product.ex", "defmodule Shop.Catalog.Product do\n  defstruct [:name]\nend\n")
        myFixture.addFileToProject("lib/shop/catalog/sub.ex", "defmodule Shop.Catalog.Sub do\n  defstruct [:sub]\nend\n")
        myFixture.addFileToProject("lib/shop/catalog/client.ex", "defmodule Shop.Catalog.Client do\n  def get, do: nil\nend\n")
        myFixture.addFileToProject("lib/shop/catalog_error.ex", "defmodule Shop.CatalogError do\n  defexception [:message]\nend\n")
        myFixture.addFileToProject("lib/user.ex", "defmodule User do\n  defstruct [:name]\nend\n")
        myFixture.addFileToProject("lib/user_helper.ex", "defmodule UserHelper do\n  def help, do: nil\nend\n")
    }

    fun testInABodyTheStructsUnderTheQualifierAreOffered() = onTheWalk(::assertInABodyTheStructsUnderTheQualifierAreOffered)

    fun testInABodyTheStructsUnderTheQualifierAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInABodyTheStructsUnderTheQualifierAreOffered)

    fun testInAHeadPatternTheStructsUnderTheQualifierAreOffered() =
        onTheWalk(::assertInAHeadPatternTheStructsUnderTheQualifierAreOffered)

    fun testInAHeadPatternTheStructsUnderTheQualifierAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertInAHeadPatternTheStructsUnderTheQualifierAreOffered)

    fun testAfterAnAliasTheStructsUnderItAreOffered() = onTheWalk(::assertAfterAnAliasTheStructsUnderItAreOffered)

    fun testAfterAnAliasTheStructsUnderItAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterAnAliasTheStructsUnderItAreOffered)

    fun testAnAliasOfAStructIsOffered() = onTheWalk(::assertAnAliasOfAStructIsOffered)

    fun testAnAliasOfAStructIsOfferedWithTheExpanderOn() = withTheExpanderOn(::assertAnAliasOfAStructIsOffered)

    fun testAfterModuleTheStructsUnderItAreOffered() = onTheWalk(::assertAfterModuleTheStructsUnderItAreOffered)

    fun testAfterModuleTheStructsUnderItAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAfterModuleTheStructsUnderItAreOffered)

    fun testWithNoQualifierFullNamesAreOffered() = onTheWalk(::assertWithNoQualifierFullNamesAreOffered)

    fun testWithNoQualifierFullNamesAreOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertWithNoQualifierFullNamesAreOffered)

    fun testAnOfferedFullNameShowsItsModulesDocumentation() = onTheWalk(::assertAnOfferedFullNameShowsItsModulesDocumentation)

    fun testAnOfferedFullNameShowsItsModulesDocumentationWithTheExpanderOn() =
        withTheExpanderOn(::assertAnOfferedFullNameShowsItsModulesDocumentation)

    fun testAProjectStructComesBeforeAnSdkStructWithTheSamePrefix() =
        onTheWalk(::assertAProjectStructComesBeforeAnSdkStructWithTheSamePrefix)

    fun testAProjectStructComesBeforeAnSdkStructWithTheSamePrefixWithTheExpanderOn() =
        withTheExpanderOn(::assertAProjectStructComesBeforeAnSdkStructWithTheSamePrefix)

    fun testADeletedStructIsNotOfferedUnderItsQualifier() = onTheWalk(::assertADeletedStructIsNotOfferedUnderItsQualifier)

    fun testADeletedStructIsNotOfferedUnderItsQualifierWithTheExpanderOn() =
        withTheExpanderOn(::assertADeletedStructIsNotOfferedUnderItsQualifier)

    fun testADeletedStructIsNotOfferedByItsFullName() = onTheWalk(::assertADeletedStructIsNotOfferedByItsFullName)

    fun testADeletedStructIsNotOfferedByItsFullNameWithTheExpanderOn() =
        withTheExpanderOn(::assertADeletedStructIsNotOfferedByItsFullName)

    fun testAStructNamedLikeAnAliasOfAModuleWithNoStructIsNotOfferedWithTheExpanderOn() = withTheExpanderOn {
        configure("  alias Shop.Catalog.Client, as: User\n\n  def f, do: %Us<caret>")

        assertDoesntContain(myFixture.shownLookupStrings(), "User")
    }

    fun testAFullNameUnderAnAliasOfAnotherModuleIsNotOffered() =
        onTheWalk(::assertAFullNameUnderAnAliasOfAnotherModuleIsNotOffered)

    fun testAFullNameUnderAnAliasOfAnotherModuleIsNotOfferedWithTheExpanderOn() =
        withTheExpanderOn(::assertAFullNameUnderAnAliasOfAnotherModuleIsNotOffered)

    fun testAStructOfTheSdkIsOffered() = onTheWalk(::assertAStructOfTheSdkIsOffered)

    fun testAStructOfTheSdkIsOfferedWithTheExpanderOn() = withTheExpanderOn(::assertAStructOfTheSdkIsOffered)

    fun testWithNothingTypedStructsAreOffered() = onTheWalk(::assertWithNothingTypedStructsAreOffered)

    fun testWithNothingTypedStructsAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertWithNothingTypedStructsAreOffered()
        assertDoesntContain(myFixture.lookupElementStrings.orEmpty(), "Shop.Catalog.Client", "Shop.CatalogError")
    }

    fun testAModuleWithNoStructIsNotOfferedWithTheExpanderOn() = withTheExpanderOn {
        configure("  def f, do: %Shop.Catalog.<caret>")

        val offered = myFixture.shownLookupStrings()
        assertContainsElements(offered, "ProductLink", "Product")
        assertDoesntContain(offered, "Client")
    }

    fun testAnExceptionIsNotOfferedWithTheExpanderOn() = withTheExpanderOn {
        configure("  def f, do: %Shop.Cat<caret>")

        val offered = myFixture.shownLookupStrings()
        assertContainsElements(offered, "Catalog.ProductLink")
        assertDoesntContain(offered, "CatalogError")
    }

    fun testBeforeWrittenBracesAModuleWithNoStructIsNotOfferedWithTheExpanderOn() = withTheExpanderOn {
        configure("  def f, do: %Us<caret>{}")

        val offered = myFixture.shownLookupStrings()
        assertContainsElements(offered, "User")
        assertDoesntContain(offered, "UserHelper")
    }

    fun testModuleIsOfferedInAModuleWithAStruct() = onTheWalk(::assertModuleIsOfferedInAModuleWithAStruct)

    fun testModuleIsOfferedInAModuleWithAStructWithTheExpanderOn() =
        withTheExpanderOn(::assertModuleIsOfferedInAModuleWithAStruct)

    fun testModuleIsOfferedForItsStartInAModuleWithAStruct() = onTheWalk(::assertModuleIsOfferedForItsStartInAModuleWithAStruct)

    fun testModuleIsOfferedForItsStartInAModuleWithAStructWithTheExpanderOn() =
        withTheExpanderOn(::assertModuleIsOfferedForItsStartInAModuleWithAStruct)

    fun testModuleIsOfferedInAnException() = onTheWalk(::assertModuleIsOfferedInAnException)

    fun testModuleIsOfferedInAnExceptionWithTheExpanderOn() = withTheExpanderOn(::assertModuleIsOfferedInAnException)

    fun testModuleIsNotOfferedInAModuleWithNoStructWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText("plain.ex", "defmodule Plain do\n  def f, do: %_<caret>\nend\n")

        assertDoesntContain(myFixture.shownLookupStrings(), "__MODULE__")
    }

    fun testModuleIsNotOfferedOutsideAModuleWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText("script.exs", "x = %_<caret>\n")

        assertDoesntContain(myFixture.shownLookupStrings(), "__MODULE__")
    }

    /** The run stops in the module before, so it never reaches this one. */
    fun testModuleIsOfferedInAModuleAfterOneThatRaisesWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText(
            "point.ex",
            "defmodule Raises do\n  u()\nend\n\ndefmodule Point do\n  defstruct [:x]\n\n  def f, do: %_<caret>\nend\n"
        )

        assertContainsElements(myFixture.shownLookupStrings(), "__MODULE__")
    }

    /** The run stops at the call before the module, so it never enters this module's body. */
    fun testModuleIsOfferedInAModuleAfterACallThatStopsTheRunWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText(
            "point.ex",
            "if true do\n  u()\n\n  defmodule Point do\n    defstruct [:x]\n\n    def f, do: %_<caret>\n  end\nend\n"
        )

        assertContainsElements(myFixture.shownLookupStrings(), "__MODULE__")
    }

    /** No module `use`s the macro module, so where the quote's code ends up, and whether that has a struct, is unknown. */
    fun testModuleIsOfferedInAnUnusedQuoteWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText(
            "provider.ex",
            "defmodule Provider do\n  defmacro __using__(_) do\n    quote do\n      def f, do: %_<caret>\n    end\n  end\nend\n"
        )

        assertContainsElements(myFixture.shownLookupStrings(), "__MODULE__")
    }

    fun testItsOwnModuleIsNotOfferedWithNoStructWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText("plain.ex", "defmodule Shop.Plain do\n  def f, do: %Shop.Pla<caret>\nend\n")

        assertDoesntContain(myFixture.shownLookupStrings(), "Plain")
    }

    fun testModuleIsNotOfferedInAModuleThatReadsConfigWithNoStructWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText(
            "plain.ex",
            "defmodule Shop.Plain do\n  @limit Application.compile_env(:shop, :limit, 10)\n\n  def limit, do: @limit\n\n  def f, do: %_<caret>\nend\n"
        )

        assertDoesntContain(myFixture.shownLookupStrings(), "__MODULE__")
    }

    fun testItsOwnNameIsWrittenWithBracesInAModuleThatReadsConfigWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText(
            "point.ex",
            "defmodule Shop.Point do\n  @limit Application.compile_env(:shop, :limit, 10)\n\n  defstruct [:x]\n\n  def limit, do: @limit\n\n  def f, do: %Sho<caret>\nend\n"
        )
        myFixture.completeCandidateAtCaret("Shop.Point")

        assertEquals("def f, do: %Shop.Point{}", myFixture.file.text.lines().single { "def f" in it }.trim())
    }

    /** A call that raises on a value not known is taken not to raise, so whether the rescue gives it a struct is unknown. */
    fun testModuleIsOfferedWhereARescueMayDefineTheStructWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText(
            "rescued.ex",
            "defmodule Rescued do\n  try do\n    String.to_existing_atom(\"rescued \" <> System.get_env(\"RESCUED\", \"none\"))\n  rescue\n    _ -> defstruct([:a])\n  end\n\n  def f, do: %_<caret>\nend\n"
        )

        assertContainsElements(myFixture.shownLookupStrings(), "__MODULE__")
    }

    fun testModuleIsOfferedWhereEvaluatedCodeDefinedTheStructWithTheExpanderOn() =
        withTheExpanderOn { assertModuleIsOffered("defmodule Evaluated do", EVALUATED) }

    fun testModuleIsOfferedWhereEvaluatedCodeDefinedTheStructAndTheModuleReadsConfigWithTheExpanderOn() =
        withTheExpanderOn { assertModuleIsOffered("defmodule Evaluated do", READS_CONFIG, EVALUATED) }

    fun testModuleIsOfferedWhereABodyNotKnownMayDefineTheStructWithTheExpanderOn() =
        withTheExpanderOn { assertModuleIsOffered(GIVER, "defmodule Given do", BODY_NOT_KNOWN) }

    fun testModuleIsOfferedWhereABodyNotKnownMayDefineTheStructAndTheModuleReadsConfigWithTheExpanderOn() =
        withTheExpanderOn { assertModuleIsOffered(GIVER, "defmodule Given do", READS_CONFIG, BODY_NOT_KNOWN) }

    fun testModuleIsOfferedWhereAFunctionNotFollowedDefinedTheStructWithTheExpanderOn() =
        withTheExpanderOn { assertModuleIsOffered(WRITER, "defmodule Written do", WRITTEN) }

    fun testModuleIsOfferedWhereAFunctionNotFollowedDefinedTheStructAndTheModuleReadsConfigWithTheExpanderOn() =
        withTheExpanderOn { assertModuleIsOffered(WRITER, "defmodule Written do", READS_CONFIG, WRITTEN) }

    fun testModuleIsOfferedWhereANestedModuleDefinedTheStructPastAStopWithTheExpanderOn() =
        withTheExpanderOn { assertModuleIsOffered(STOPPER, "defmodule Outer do", STOPPED_WITHIN) }

    fun testModuleIsOfferedWhereANestedModuleDefinedTheStructPastAStopAndTheModuleReadsConfigWithTheExpanderOn() =
        withTheExpanderOn { assertModuleIsOffered(STOPPER, "defmodule Outer do", READS_CONFIG, STOPPED_WITHIN) }

    /** Code after the caret, which no `%` before it sees. */
    fun testModuleIsNotOfferedWhereAModuleNestedAfterItStopsWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText("edited.ex", "$STOPPER\ndefmodule Outer do\n  def f, do: %_<caret>\n\n$STOPS\nend\n")

        assertDoesntContain(myFixture.shownLookupStrings(), "__MODULE__")
    }

    fun testModuleIsNotOfferedInAModuleCalledBackAfterItCompilesWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText(
            "plain.ex",
            "defmodule Shop.Plain do\n  @after_compile __MODULE__\n\n  def __after_compile__(_env, _bytecode), do: :ok\n\n  def f, do: %_<caret>\nend\n"
        )

        assertDoesntContain(myFixture.shownLookupStrings(), "__MODULE__")
    }

    fun testItsOwnNameIsWrittenWithBracesWhereEvaluatedCodeFollowsItsStructWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText(
            "point.ex",
            "defmodule Shop.Point do\n  defstruct [:x]\n\n  Code.eval_quoted(quote(do: def(origin, do: 0)), [], __ENV__)\n\n  def f, do: %Sho<caret>\nend\n"
        )
        myFixture.completeCandidateAtCaret("Shop.Point")

        assertEquals("def f, do: %Shop.Point{}", myFixture.file.text.lines().single { "def f" in it }.trim())
    }

    fun testModuleIsNotOfferedWhereACallbackRunsOnEachDefinitionWithTheExpanderOn() =
        withTheExpanderOn { assertModuleIsNotOffered(HOOK, "defmodule Edited do", HOOKED) }

    fun testModuleIsNotOfferedWhereACallbackRunsOnEachDefinitionAndTheModuleReadsConfigWithTheExpanderOn() =
        withTheExpanderOn {
            assertModuleIsNotOffered(HOOK, "defmodule Edited do", HOOKED, "  @limit Application.compile_env(:shop, :limit, 10)")
        }

    fun testModuleIsNotOfferedAfterADefinitionWhoseCallbackTakesAttributesWithTheExpanderOn() =
        withTheExpanderOn { assertModuleIsNotOffered(POPS, "defmodule Edited do", ATTRS, HOOKED, LIMIT) }

    fun testModuleIsNotOfferedAfterADefinitionWhoseCallbackTakesAttributesAndTheModuleReadsConfigWithTheExpanderOn() =
        withTheExpanderOn { assertModuleIsNotOffered(POPS, "defmodule Edited do", ATTRS, HOOKED, READS_CONFIG) }

    fun testModuleIsOfferedWhereAnEarlierDefinitionsCallbackDefinedTheStructWithTheExpanderOn() =
        withTheExpanderOn { assertModuleIsOffered(WRITER, GIVES, "defmodule Edited do", HOOKED, LIMIT) }

    fun testModuleIsOfferedWhereAnEarlierDefinitionsCallbackDefinedTheStructAndTheModuleReadsConfigWithTheExpanderOn() =
        withTheExpanderOn { assertModuleIsOffered(WRITER, GIVES, "defmodule Edited do", HOOKED, READS_CONFIG) }

    fun testModuleIsNotOfferedInAFinishedHeadOfAModuleThatReadsConfigWithNoStructWithTheExpanderOn() = withTheExpanderOn {
        assertDoesntContain(offeredInAHead(READS_CONFIG, UNFINISHED), "__MODULE__")
    }

    fun testModuleIsOfferedInAFinishedHeadWhereEvaluatedCodeDefinedTheStructWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offeredInAHead(EVALUATED, UNFINISHED), "__MODULE__")
    }

    /** The module's body stops expanding at a struct not known, before any of it runs. */
    fun testModuleIsOfferedInAFinishedHeadWhereEvaluatedCodeDefinedTheStructAndTheBodyStopsBelowWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offeredInAHead(EVALUATED, BODY_STOPS, STRUCT_NOT_KNOWN), "__MODULE__")
    }

    fun testModuleIsOfferedInAFinishedHeadWhereEvaluatedCodeDefinedTheStructTheModuleReadsConfigAndTheBodyStopsBelowWithTheExpanderOn() =
        withTheExpanderOn {
            assertContainsElements(offeredInAHead("$READS_CONFIG\n$EVALUATED", BODY_STOPS, STRUCT_NOT_KNOWN), "__MODULE__")
        }

    fun testAnotherModuleCalledBackAfterItCompilesIsNotOfferedWithNoStructWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("lib/shop/stock/hooks.ex", "defmodule Shop.Stock.Hooks do\n  def __after_compile__(_env, _bytecode), do: :ok\nend\n")
        myFixture.addFileToProject("lib/shop/stock/worker.ex", "defmodule Shop.Stock.Worker do\n  @after_compile Shop.Stock.Hooks\n\n  def run, do: :ok\nend\n")

        assertDoesntContain(offeredInStock(), "Worker")
    }

    fun testAnotherModuleThatReadsConfigIsNotOfferedWithNoStructWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("lib/shop/stock/mailer.ex", "defmodule Shop.Stock.Mailer do\n$READS_CONFIG\nend\n")

        assertDoesntContain(offeredInStock(), "Mailer")
    }

    fun testAnotherModuleWhoseStructWaitsOnAValueNotKnownIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        myFixture.addFileToProject("lib/shop/stock/crate.ex", "defmodule Shop.Stock.Crate do\n  if ${notKnown(":ok")} == :ok do\n    defstruct [:a]\n  end\nend\n")

        assertContainsElements(offeredInStock(), "Crate")
    }

    fun testASecondListExpandsNoOtherFileAgainWithTheExpanderOn() = withTheExpanderOn {
        val worker = myFixture.addFileToProject("lib/shop/stock/worker.ex", "defmodule Shop.Stock.Worker do\n  def run, do: :ok\nend\n").virtualFile
        offeredInStock()
        val files = listOf("item.ex", "bin.ex").map { worker.parent.findChild(it)!! } + worker
        for (file in files) assertTrue("${file.name} has no PSI", psiLetGo(project, file))

        val caret = myFixture.file.findElementAt(myFixture.caretOffset - 1)!!
        // [ProjectModules.runs] sees only what its own thread runs, and completion runs on another.
        val (answers, runs) = onPooledThread {
            ProjectModules.getInstance(project).runs {
                read { listOf("Item", "Bin", "Worker").map { sourceFor(Feature.COMPLETION).definedStruct("Elixir.Shop.Stock.$it", caret) } }
            }
        }

        assertEquals(listOf(true, true, false), answers.map { it is DefinedStruct.Struct })
        assertEmpty(runs)
    }

    fun testAfterAnEditThatGivesAModuleAStructTheNextListHasItWithTheExpanderOn() = withTheExpanderOn {
        val worker = myFixture.addFileToProject("lib/shop/stock/worker.ex", "defmodule Shop.Stock.Worker do\n  def run, do: :ok\nend\n").virtualFile
        assertDoesntContain(offeredInStock(), "Worker")

        WriteAction.runAndWait<Throwable> { VfsUtil.saveText(worker, "defmodule Shop.Stock.Worker do\n  defstruct [:job]\nend\n") }

        assertContainsElements(myFixture.shownLookupStrings(), "Worker")
    }

    /** What is offered under `Shop.Stock`, where two modules have a struct. */
    private fun offeredInStock(): List<String> {
        myFixture.addFileToProject("lib/shop/stock/item.ex", "defmodule Shop.Stock.Item do\n  defstruct [:sku]\nend\n")
        myFixture.addFileToProject("lib/shop/stock/bin.ex", "defmodule Shop.Stock.Bin do\n  defstruct [:row]\nend\n")
        configure("  def f, do: %Shop.Stock.<caret>")

        return myFixture.shownLookupStrings().also { assertContainsElements(it, "Item", "Bin") }
    }

    /** What is offered at `%_` in the finished head of a function between [above] and [below], in a module after [before]. */
    private fun offeredInAHead(above: String, below: String, before: String = ""): List<String> {
        myFixture.configureByText("edited.ex", "$before\ndefmodule Edited do\n$above\n\n  def f(%_<caret>{}), do: 1\n\n$below\nend\n")

        return myFixture.shownLookupStrings()
    }

    /** `__MODULE__` is offered at a `%_` in a function at the end of the module [lines] open. */
    private fun assertModuleIsOffered(vararg lines: String) {
        myFixture.configureByText("edited.ex", lines.joinToString("\n") + "\n  def f, do: %_<caret>\nend\n")

        assertContainsElements(myFixture.shownLookupStrings(), "__MODULE__")
    }

    /** `__MODULE__` isn't offered at a `%_` in a function at the end of the module [lines] open. */
    private fun assertModuleIsNotOffered(vararg lines: String) {
        myFixture.configureByText("edited.ex", lines.joinToString("\n") + "\n  def f, do: %_<caret>\nend\n")

        assertDoesntContain(myFixture.shownLookupStrings(), "__MODULE__")
    }

    fun testLocalsAreOfferedInACallNamingAStruct() = onTheWalk(::assertLocalsAreOfferedInACallNamingAStruct)

    fun testLocalsAreOfferedInACallNamingAStructWithTheExpanderOn() =
        withTheExpanderOn(::assertLocalsAreOfferedInACallNamingAStruct)

    private fun assertInABodyTheStructsUnderTheQualifierAreOffered() {
        configure("  def f, do: %Shop.Cat<caret>")

        assertContainsElements(myFixture.shownLookupStrings(), "Catalog.ProductLink", "Catalog.Product")
    }

    private fun assertInAHeadPatternTheStructsUnderTheQualifierAreOffered() {
        configure("  def f(%Shop.Cat<caret>) do\n    :ok\n  end")

        assertContainsElements(myFixture.shownLookupStrings(), "Catalog.ProductLink", "Catalog.Product")
    }

    private fun assertAfterAnAliasTheStructsUnderItAreOffered() {
        configure("  alias Shop.Catalog\n\n  def f, do: %Catalog.P<caret>")

        assertContainsElements(myFixture.shownLookupStrings(), "ProductLink", "Product")
    }

    private fun assertAnAliasOfAStructIsOffered() {
        configure("  alias Shop.Catalog.ProductLink\n\n  def f, do: %ProductL<caret>")

        assertContainsElements(myFixture.shownLookupStrings(), "ProductLink")
    }

    private fun assertAfterModuleTheStructsUnderItAreOffered() {
        myFixture.configureByText("catalog.ex", "defmodule Shop.Catalog do\n  def f, do: %__MODULE__.Su<caret>\nend\n")

        assertContainsElements(myFixture.shownLookupStrings(), "Sub")
    }

    private fun assertWithNoQualifierFullNamesAreOffered() {
        configure("  def f, do: %Sh<caret>")

        assertContainsElements(myFixture.shownLookupStrings(), "Shop.Catalog.ProductLink", "Shop.Catalog.Product")
    }

    private fun assertAnOfferedFullNameShowsItsModulesDocumentation() {
        configure("  def f, do: %Sh<caret>")
        val offered = myFixture.completeBasic().orEmpty()
        val productLink = offered.firstOrNull { it.lookupString == "Shop.Catalog.ProductLink" }
            ?: error("Shop.Catalog.ProductLink not offered: ${offered.map { it.lookupString }}")

        assertTrue(myFixture.quickDocumentationOf(project, productLink).orEmpty().contains("A link to a product."))
    }

    private fun assertAProjectStructComesBeforeAnSdkStructWithTheSamePrefix() {
        myFixture.addFileToProject("lib/uri_link.ex", "defmodule UriLink do\n  defstruct [:uri]\nend\n")
        myFixture.addFileToProject("lib/version_pin.ex", "defmodule VersionPin do\n  defstruct [:pin]\nend\n")

        assertOfferedBefore("  def f, do: %U<caret>", "UriLink", "URI")
        assertOfferedBefore("  def f, do: %V<caret>", "VersionPin", "Version")
    }

    /** That at [body] both [first] and [then] are shown, [first] above [then]. */
    private fun assertOfferedBefore(body: String, first: String, then: String) {
        configure(body)

        val offered = myFixture.shownLookupStrings()
        assertContainsElements(offered, first, then)
        assertTrue("$first not above $then in $offered", offered.indexOf(first) < offered.indexOf(then))
    }

    private fun assertADeletedStructIsNotOfferedUnderItsQualifier() =
        assertADeletedStructIsNotOffered("  def f, do: %Shop.Go<caret>", "Gone")

    private fun assertADeletedStructIsNotOfferedByItsFullName() =
        assertADeletedStructIsNotOffered("  def f, do: %Sh<caret>", "Shop.Gone")

    private fun assertAFullNameUnderAnAliasOfAnotherModuleIsNotOffered() {
        configure("  alias Shop.Catalog, as: Shop\n\n  def f, do: %Sh<caret>")
        val offered = myFixture.shownLookupStrings()

        assertContainsElements(offered, "Shop")
        assertEmpty(offered.filter { it.startsWith("Shop.") })
    }

    /** That [name], offered at [body] while its module's file exists, isn't once the file is deleted. */
    private fun assertADeletedStructIsNotOffered(body: String, name: String) {
        val gone = myFixture.addFileToProject("lib/shop/gone.ex", "defmodule Shop.Gone do\n  defstruct [:g]\nend\n")
        configure(body)
        assertContainsElements(myFixture.shownLookupStrings(), name)

        WriteAction.run<Throwable> { gone.virtualFile.delete(this) }
        configure(body)

        assertDoesntContain(myFixture.shownLookupStrings(), name)
    }

    private fun assertAStructOfTheSdkIsOffered() {
        configure("  def f, do: %UR<caret>")

        assertContainsElements(myFixture.shownLookupStrings(), "URI")
    }

    private fun assertWithNothingTypedStructsAreOffered() {
        configure("  def f, do: %<caret>")

        assertContainsElements(myFixture.shownLookupStrings(), "Shop.Catalog.ProductLink", "User")
    }

    private fun assertModuleIsOfferedInAModuleWithAStruct() {
        myFixture.configureByText("point.ex", "defmodule Point do\n  defstruct [:x]\n\n  def f, do: %_<caret>\nend\n")

        assertContainsElements(myFixture.shownLookupStrings(), "__MODULE__")
    }

    private fun assertModuleIsOfferedForItsStartInAModuleWithAStruct() {
        myFixture.configureByText("point.ex", "defmodule Point do\n  defstruct [:x]\n\n  def f, do: %__MO<caret>\nend\n")

        assertContainsElements(myFixture.shownLookupStrings(), "__MODULE__")
    }

    private fun assertModuleIsOfferedInAnException() {
        myFixture.configureByText("failure.ex", "defmodule Failure do\n  defexception [:message]\n\n  def f, do: %_<caret>\nend\n")

        assertContainsElements(myFixture.shownLookupStrings(), "__MODULE__")
    }

    /** In a call whose value names the struct, what is typed is the call's argument, not the struct's name. */
    private fun assertLocalsAreOfferedInACallNamingAStruct() {
        myFixture.configureByText(
            "point.ex",
            "defmodule Point do\n  defstruct [:x]\n\n  def __helper, do: Point\n\n  defmacro f, do: quote(do: %unquote(__<caret>){})\nend\n"
        )

        assertContainsElements(myFixture.shownLookupStrings(), "__helper")
    }

    private fun configure(body: String) {
        myFixture.configureByText("caret.ex", "defmodule Caret do\n$body\nend\n")
    }

    private companion object {
        const val READS_CONFIG = "  @limit Application.compile_env(:shop, :limit, 10)\n  def limit, do: @limit"
        const val EVALUATED = "  Code.eval_quoted(quote(do: defstruct([:a])), [], __ENV__)"
        const val GIVER = "defmodule Giver do\n  defmacro give do\n    Module.eval_quoted(__CALLER__.module, quote(do: defstruct([:a])))\n    :ok\n  end\nend"

        /** [value], which the expander doesn't know. */
        fun notKnown(value: String) =
            "(send(self(), :decline); receive(do: (:decline -> $value; x -> x), after: (0 -> $value)))"

        val BODY_NOT_KNOWN = "  require Giver\n  body = ${notKnown("quote(do: Giver.give())")}\n  def g, do: unquote(body)"
        val WRITER = "defmodule Writer do\n  def all(module), do: for(_ <- ${notKnown("[1]")}, do: write(module))\n" +
            "  def write(module), do: Module.eval_quoted(module, quote(do: defstruct([:a])))\nend"
        const val WRITTEN = "  Writer.all(__MODULE__)"
        val STOPPER = "defmodule Stopper do\n  defmacro stop, do: ${notKnown(":ok")}\nend"
        const val STOPS = "  defmodule In do\n    require Stopper\n    Stopper.stop()\n  end"
        const val STOPPED_WITHIN = "  defmodule In do\n    require Stopper\n    Stopper.stop()\n" +
            "    Module.eval_quoted(Outer, quote(do: defstruct([:a])))\n  end"

        /** Code that isn't finished, after which the run goes no further. */
        const val UNFINISHED = "  def g, do: %{a: }"

        /** A module whose struct a function not followed gives it, which a module's body then builds. */
        val STRUCT_NOT_KNOWN = "$WRITER\ndefmodule Other do\n$WRITTEN\nend"
        const val BODY_STOPS = "  @empty %Other{}"
        const val HOOKED = "  @on_definition Hook"
        const val ATTRS = "  Module.register_attribute(__MODULE__, :__attrs__, accumulate: true)"
        const val LIMIT = "  def limit, do: 10"

        /** A callback that does nothing. */
        const val HOOK = "defmodule Hook do\n  def __on_definition__(_env, _kind, _name, _args, _guards, _body), do: :ok\nend"

        /** A callback that takes the attributes given for the function, and raises where any are left. */
        const val POPS = "defmodule Hook do\n  def __on_definition__(env, _kind, name, args, _guards, _body) do\n" +
            "    if not String.starts_with?(to_string(name), \"__\") do\n" +
            "      with [_ | _] <- pop(env), do: raise(\"misplaced on #{name}/#{length(args)}\")\n    end\n  end\n\n" +
            "  defp pop(env), do: Enum.reverse(Module.delete_attribute(env.module, :__attrs__) || [])\nend"

        /** A callback that gives the module its struct when `limit/0` is defined, by code the expander doesn't follow. */
        const val GIVES = "defmodule Hook do\n  def __on_definition__(env, _kind, name, _args, _guards, _body), " +
            "do: if(name == :limit, do: Writer.all(env.module))\nend"
    }
}
