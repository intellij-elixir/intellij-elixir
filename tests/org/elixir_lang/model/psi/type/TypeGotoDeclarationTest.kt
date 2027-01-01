package org.elixir_lang.model.psi.type

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.model.psi.PsiSymbolReferenceService
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.GtduNavigation
import org.elixir_lang.code_insight.assertGotoDeclarationChosenAtCaret
import org.elixir_lang.code_insight.assertGotoDeclarationLandsIn
import org.elixir_lang.code_insight.enclosingCall
import org.elixir_lang.code_insight.enclosingCallAtCaret
import org.elixir_lang.code_insight.gotoDeclarationDestinationAtCaret
import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret
import org.elixir_lang.code_insight.gtduNavigationAtCaret
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.TypeQualifierShapes.QUOTE_WITH_OPTIONS
import org.elixir_lang.expander.TypeQualifierShapes.using
import org.elixir_lang.structure_view.element.Type as TypeElement

@Suppress("UnstableApiUsage")
class TypeGotoDeclarationTest : PlatformTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/type"

    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    fun testCtrlClickOnTypeInSpecChoosesGotoDeclaration() {
        myFixture.configureByFiles("goto_declaration.ex")
        myFixture.assertGotoDeclarationChosenAtCaret()
    }

    fun testGoToDeclarationNavigatesToTypeName() {
        myFixture.configureByFiles("goto_declaration.ex")
        myFixture.assertGotoDeclarationLandsIn(
            "user_id",
            "a @type/@typep/@opaque declaration"
        ) { TypeElement.`is`(it) }
    }

    fun testGoToDeclarationAtAFunctionTypesParameterLandsOnTheType() = eachExpanderSetting(testRootDisposable) { setting ->
        myFixture.configureByText("m.ex", "defmodule M do\n  @type acc :: term\n  @type reducer :: (<caret>acc -> term)\nend\n")

        val type = myFixture.gotoDeclarationDestinationAtCaret()?.enclosingCall { TypeElement.`is`(it) }

        assertEquals(setting, "@type acc :: term", type?.text)
    }

    /** The other type's parameter is its own. */
    fun testGoToDeclarationAtATypeNamedLikeAnotherTypesParameterLandsOnTheType() = eachExpanderSetting(testRootDisposable) { setting ->
        myFixture.configureByText(
            "m.ex",
            "defmodule M do\n  @type box(t) :: t\n  @type other :: <caret>t()\n  @type t :: term\nend\n"
        )

        val type = myFixture.gotoDeclarationDestinationAtCaret()?.enclosingCall { TypeElement.`is`(it) }

        assertEquals(setting, "@type t :: term", type?.text)
    }

    /** `t()` is the type, as in Elixir. */
    fun testGoToDeclarationAtATypeWithParenthesesBesideATypeVariableOfItsNameLandsOnTheType() =
        eachExpanderSetting(testRootDisposable) { setting ->
            for (typespec in listOf("@type box(t) :: {<caret>t(), t}", "@spec f(t) :: t when t: <caret>t()")) {
                myFixture.configureByText("m.ex", "defmodule M do\n  @type t :: term\n  $typespec\nend\n")

                val type = myFixture.gotoDeclarationDestinationAtCaret()?.enclosingCall { TypeElement.`is`(it) }

                assertEquals("$setting $typespec", "@type t :: term", type?.text)
            }
        }

    fun testGoToDeclarationAtAnotherTypesParameterHasNoTarget() = eachExpanderSetting(testRootDisposable) { setting ->
        myFixture.configureByText("m.ex", "defmodule M do\n  @type box(a) :: a\n  @type other :: <caret>a\nend\n")

        assertEquals(setting, GtduNavigation.None, myFixture.gtduNavigationAtCaret())
    }

    fun testGoToDeclarationAtATypeVariableRestrictedInAListLandsOnItsKey() = eachExpanderSetting(testRootDisposable) { setting ->
        myFixture.configureByText("m.ex", "defmodule M do\n  @spec f(<caret>a) :: a when [a: term]\nend\n")

        assertEquals(setting, myFixture.file.text.indexOf("a: term"), myFixture.gotoDeclarationDestinationAtCaret()?.textOffset)
    }

    fun testGoToDeclarationAtAQualifiedTypeOfAUseWithAnIfLandsOnTheType() {
        // The walk's answer: with Run the expander on and no SDK, the module isn't known.
        disableExpander(testRootDisposable)
        myFixture.addFileToProject("q.ex", using("Q", "if true do\n        :ok\n      end\n      @type t :: term"))
        myFixture.addFileToProject("m.ex", "defmodule M do\n  use Q\nend\n")
        myFixture.configureByText("n.ex", "defmodule N do\n  @spec f() :: M.<caret>t()\nend\n")

        val type = myFixture.gotoDeclarationDestinationAtCaret()?.enclosingCall { TypeElement.`is`(it) }

        assertEquals("@type t :: term", type?.text)
    }

    fun testGoToDeclarationAtATypeOfAUseInTheModuleThatUsesItLandsOnTheType() = assertUsedTypeDestination("quote")

    fun testGoToDeclarationAtATypeOfAUseOfAQuoteWithOptionsLandsOnTheType() = assertUsedTypeDestination(QUOTE_WITH_OPTIONS)

    /** Go to Declaration at a type `use Q` writes from [quote], named in the module that uses it, lands on its `@type`. */
    private fun assertUsedTypeDestination(quote: String) {
        disableExpander(testRootDisposable)
        myFixture.addFileToProject("q.ex", using("Q", quote = quote))
        myFixture.configureByText("m.ex", "defmodule M do\n  use Q\n  @spec f() :: <caret>t()\nend\n")

        val type = myFixture.gotoDeclarationDestinationAtCaret()?.enclosingCall { TypeElement.`is`(it) }

        assertEquals("q.ex: @type t :: term", "${type?.containingFile?.name}: ${type?.text}")
    }

    fun testGoToDeclarationAtATypeWrittenAboveItInAQuoteLandsOnTheType() = assertQuotedTypeDestination("quote")

    fun testGoToDeclarationAtATypeWrittenAboveItInAQuoteWithOptionsLandsOnTheType() = assertQuotedTypeDestination(QUOTE_WITH_OPTIONS)

    private fun assertQuotedTypeDestination(quote: String) {
        disableExpander(testRootDisposable)
        myFixture.configureByText("q.ex", using("Q", "@type t :: term\n      @spec f() :: <caret>t()", quote))

        val type = myFixture.gotoDeclarationDestinationAtCaret()?.enclosingCall { TypeElement.`is`(it) }

        assertEquals("@type t :: term", type?.text)
    }

    /** What `args` holds decides the arity, so whether the head names `t/0` isn't known. */
    fun testATypeBesideOneOfItsNameWhoseArityIsNotKnownHasNoTarget() {
        disableExpander(testRootDisposable)
        myFixture.configureByText("m.ex", "$SPLICED  @type a :: <caret>t()\nend\n")

        assertEquals(GtduNavigation.None, myFixture.gtduNavigationAtCaret())
    }

    fun testGoToDeclarationAtAQualifiedTypeWhoseArityIsNotKnownLandsOnTheType() {
        disableExpander(testRootDisposable)
        myFixture.addFileToProject("m.ex", "${SPLICED}end\n")
        myFixture.configureByText("n.ex", "defmodule N do\n  @type a :: M.<caret>t()\nend\n")

        val type = myFixture.gotoDeclarationDestinationAtCaret()?.enclosingCall { TypeElement.`is`(it) }

        assertEquals("@type t(unquote_splicing(args)) :: term", type?.text)
    }

    /** `@type unquote(:t)()` defines `t/0`. */
    fun testGoToDeclarationAtAUseOfAnUnquotedTypeNameLandsOnTheType() {
        myFixture.configureByText(
            "unquoted.ex",
            "defmodule M do\n  @type unquote(:t)() :: integer\n  @spec f() :: <caret>t()\n  def f, do: 1\nend\n"
        )

        val type = myFixture.gotoDeclarationDestinationAtCaret()?.enclosingCall { TypeElement.`is`(it) }

        assertEquals("@type unquote(:t)() :: integer", type?.text)
    }

    /** A variable in what an `unquote` unquotes is the macro's, not the type variable of the same name. */
    fun testGoToDeclarationAtAVariableAnUnquoteInATypeUnquotesLandsOnTheMacrosParameter() =
        assertUnquotedDestination("t(x) :: {x, unquote(helper(<caret>x))}", "x")

    /** A typespec unquotes as a `quote` does, `Left.unquote(name)` too. */
    fun testGoToDeclarationAtTheNameARemoteTypeUnquotesLandsOnItsVariable() = eachExpanderSetting(testRootDisposable) { setting ->
        for (types in listOf(
            "@type x :: String.unquote(<caret>n)()",
            "@type n :: term\n  @type x :: String.unquote(<caret>n)()",
            "@type x(n) :: {String.unquote(<caret>n)(), n}",
        )) {
            myFixture.configureByText("m.ex", "defmodule M do\n  n = :t\n  $types\nend\n")

            assertEquals("$setting $types", listOf("n = :t"), myFixture.gotoDeclarationLinesAtCaret())
        }
    }

    fun testGoToDeclarationAtAnArgumentOfAnUnquotedRemoteTypeLandsOnTheType() = eachExpanderSetting(testRootDisposable) { setting ->
        myFixture.configureByText("m.ex", "defmodule M do\n  n = :t\n  @type t :: term\n  @type x :: String.unquote(n)(<caret>t())\nend\n")

        val type = myFixture.gotoDeclarationDestinationAtCaret()?.enclosingCall { TypeElement.`is`(it) }

        assertEquals(setting, "@type t :: term", type?.text)
    }

    fun testGoToDeclarationAtATypeBesideAnUnquoteInATypeLandsOnTheType() {
        // The walk's answer: with Run the expander on, a type a `quote` names is one of the module the `quote` is injected into.
        disableExpander(testRootDisposable)
        assertUnquotedDestination("t :: {unquote(helper(x)), <caret>u()}", "@type u :: atom")
    }

    /**
     * Go to Declaration at the caret in [type], written after `@type` in a macro's `quote`, lands in the first
     * [expected] of the file.
     */
    private fun assertUnquotedDestination(type: String, expected: String) {
        myFixture.configureByText(
            "unquoted.ex",
            """
            defmodule M do
              @type u :: atom

              def helper(a), do: a

              defmacro typed(x) do
                quote do
                  @type $type
                end
              end
            end
            """.trimIndent()
        )

        val destination = myFixture.gotoDeclarationDestinationAtCaret()
        val start = myFixture.file.text.indexOf(expected)

        assertTrue(
            "lands at ${destination?.textOffset}, on `${destination?.text}`",
            destination != null && destination.textOffset in start until start + expected.length
        )
    }

    fun testSpecTypeReferenceResolvesToTypeSymbol() {
        myFixture.configureByFiles("goto_declaration.ex")
        val callElement = myFixture.enclosingCallAtCaret()
        assertNotNull("Call element at caret should exist", callElement)

        val references = PsiSymbolReferenceService.getService().getReferences(callElement!!)
        assertTrue("Type usage site should have at least one symbol reference", references.isNotEmpty())

        val resolved = references.flatMap { it.resolveReference() }
        assertTrue("Reference should resolve to at least one TypeSymbol", resolved.any { it is TypeSymbol })
    }

    /** With Run the expander on and no SDK, nothing places the alias, so a type of its module has no target. */
    fun testAnAliasedModulesTypeHasNoTargetWithTheExpanderOnAndNoSdk() {
        enableExpander(myFixture.testRootDisposable)
        myFixture.configureByText(
            "aliased.ex",
            "defmodule Foo.Bar do\n  @type t :: integer()\nend\n\ndefmodule Aliased do\n  alias Foo.Bar\n  @type t :: Bar.<caret>t()\nend\n"
        )

        assertEquals(GtduNavigation.None, myFixture.gtduNavigationAtCaret())
    }

    fun testCtrlClickOnRemoteSourceTypeChoosesGotoDeclaration() {
        // The walk's answer: with Run the expander on and no SDK, the module isn't known.
        disableExpander(myFixture.testRootDisposable)
        myFixture.configureByFiles("remote_source_type.ex", "remote_source_other.ex")
        myFixture.assertGotoDeclarationChosenAtCaret()
    }

    fun testGoToDeclarationNavigatesToRemoteSourceType() {
        // The walk's answer: with Run the expander on and no SDK, the module isn't known.
        disableExpander(myFixture.testRootDisposable)
        myFixture.configureByFiles("remote_source_type.ex", "remote_source_other.ex")
        val target = myFixture.gotoDeclarationDestinationAtCaret()
        assertNotNull("Go To Declaration should navigate to RemoteSourceOther's @type", target)
        assertEquals("existing", target!!.text)
        assertEquals("remote_source_other.ex", target.containingFile.name)
        val enclosing = target.enclosingCall { TypeElement.`is`(it) }
        assertNotNull("Should land inside a @type/@typep/@opaque declaration", enclosing)
    }

    fun testCtrlClickOnTypeVariableUsageChoosesGotoDeclaration() {
        myFixture.configureByFiles("type_variable_usage.ex")
        myFixture.assertGotoDeclarationChosenAtCaret()
    }

    fun testGoToDeclarationNavigatesToTypeVariableDeclaration() {
        myFixture.configureByFiles("type_variable_usage.ex")
        myFixture.assertGotoDeclarationLandsIn(
            "a",
            "the type variable's head declaration"
        ) { it.text == "box(a)" }
    }

    fun testCtrlClickOnSpecTypeVariableUsageChoosesGotoDeclaration() {
        myFixture.configureByFiles("type_variable_spec_when.ex")
        myFixture.assertGotoDeclarationChosenAtCaret()
    }

    fun testSpecTypeVariableUsageResolvesToWhenBinding() {
        myFixture.configureByFiles("type_variable_spec_when.ex")
        val target = myFixture.gotoDeclarationDestinationAtCaret()
        assertNotNull("Go To Declaration should navigate to the `when` binding", target)
        assertEquals("a", target!!.text)

        val whenOffset = myFixture.file.text.indexOf("when")
        assertTrue(
            "Should land on the `when` binding, not the parameter usage",
            target.textRange.startOffset > whenOffset
        )
    }

    private companion object {
        /** `M`, unfinished, with a type whose arity `args` decides. */
        const val SPLICED = "defmodule M do\n  args = [{:a, [], nil}]\n  @type t(unquote_splicing(args)) :: term\n"
    }
}
