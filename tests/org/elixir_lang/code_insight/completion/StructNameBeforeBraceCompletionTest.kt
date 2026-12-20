package org.elixir_lang.code_insight.completion

import com.intellij.openapi.application.WriteAction
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.documentation.quickDocumentationOf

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

    private fun configure(body: String) {
        myFixture.configureByText("caret.ex", "defmodule Caret do\n$body\nend\n")
    }
}
