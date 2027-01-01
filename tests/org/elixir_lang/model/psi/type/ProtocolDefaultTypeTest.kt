package org.elixir_lang.model.psi.type

import com.intellij.psi.PsiElement
import org.elixir_lang.code_insight.enclosingCall
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.attachSdkSources
import org.elixir_lang.expander.legLevel
import org.elixir_lang.expander.protocolsCompile
import org.elixir_lang.inspection.UnresolvableType
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.psi.Protocol
import org.elixir_lang.structure_view.element.Type as TypeElement

/** `defprotocol` defines `t/0` in each protocol whose body doesn't, the same with and without Elixir's source. */
class ProtocolDefaultTypeTest : LegSdkFixtureTestCase() {
    fun testOnlyTheTypesAProtocolDoesNotHaveAreReported() = assertOnlyMissingTypesReported()

    fun testOnlyTheTypesAProtocolDoesNotHaveAreReportedWithElixirsSource() {
        attachSdkSources(module)

        assertOnlyMissingTypesReported()
    }

    fun testTheDefaultTypeOpensItsProtocol() = assertOpensItsProtocol()

    fun testTheDefaultTypeOpensItsProtocolWithElixirsSource() {
        attachSdkSources(module)

        assertOpensItsProtocol()
    }

    fun testATypeTheProtocolWritesIsTheOneOpened() {
        caller("defprotocol P do\n  @type t :: atom\n  @spec size(t) :: integer\n  def size(p)\nend\n\ndefmodule C do\n  @type a :: P.t()\nend")

        assertOpens("caller.ex: @type t :: atom", "@spec size(<caret>t)", "@type a :: P.<caret>t()")
    }

    fun testATypeOfAnotherArityLeavesTheDefaultOne() {
        caller("defprotocol P do\n  @type t(a) :: a\n  @spec size(t) :: integer\n  def size(p)\nend\n\ndefmodule C do\n  @type a :: P.t()\nend")

        assertOpens("caller.ex: defprotocol P do", "@spec size(<caret>t)", "@type a :: P.<caret>t()")
    }

    /** How many arguments `args` holds isn't known, so the default `t` may be meant as well as the one written. */
    fun testASplicedTypeOffersTheDefaultOneBesideTheOneTheProtocolWrites() {
        caller(
            "defprotocol P do\n  args = [{:atom, [], []}]\n  @type t(a) :: a\n  @spec size(t(unquote_splicing(args))) :: integer\n  def size(p)\nend\n\n" +
                "defmodule C do\n  args = [{:atom, [], []}]\n  @type a :: P.t(unquote_splicing(args))\nend",
        )

        assertOpens(
            "caller.ex: @type t(a) :: a\ncaller.ex: defprotocol P do",
            "@spec size(<caret>t(unquote",
            "@type a :: P.<caret>t(unquote",
        )
    }

    fun testFindUsagesAtTheDefaultTypeListsItsUses() {
        caller(PROTOCOLS)

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            myFixture.caret(CALLER, "@type a :: P.<caret>t()")

            val usages = myFixture.usageViewUsagesAtCaret(project).map { (file, range) -> read { lineAt(file, range.startOffset).text } }

            assertEquals("expander $setting", listOf("@spec size(t) :: integer", "@type a :: P.t()"), usages.sorted())
        }
    }

    /** Each `unquote(name)` protocol is one of its own, whose `t` is used only in it. */
    fun testFindUsagesAtTheDefaultTypeOfAProtocolNamedByAnUnquoteListsItsUses() {
        caller("name = P\n\ndefprotocol unquote(name) do\n  @spec size(t) :: integer\n  def size(p)\nend")

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            myFixture.caret(CALLER, "@spec size(<caret>t)")

            val usages = myFixture.usageViewUsagesAtCaret(project).map { (file, range) -> read { lineAt(file, range.startOffset).text } }

            assertEquals("expander $setting", listOf("@spec size(t) :: integer"), usages)
        }
    }

    /** No `@type` writes the name, so a rename has nothing to rewrite. */
    fun testRenameAtTheDefaultTypeIsRefused() {
        caller(PROTOCOLS)

        eachExpanderSetting(myFixture.testRootDisposable) {
            myFixture.caret(CALLER, "@type a :: P.<caret>t()")

            assertThrows(
                IllegalArgumentException::class.java,
                "t cannot be renamed: it is declared by `defprotocol`",
            ) { myFixture.renameTargetAtCaret("renamed") }
        }
    }

    /** The expander doesn't know all of the types of a protocol that stops, so none of its misses is reported. */
    private fun assertOnlyMissingTypesReported() {
        myFixture.enableInspections(UnresolvableType::class.java)
        val file = caller(PROTOCOLS.replace("\nend\n\ndefmodule C do", "\n  @spec other(t(atom)) :: integer\n  def other(p)\nend\n\ndefmodule C do\n  @type c :: P.nope()"))

        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            myFixture.configureFromExistingVirtualFile(file.virtualFile)

            assertEquals(
                "expander $setting",
                listOf("Type 't/1' is not defined", "Type 'P.nope/0' is not defined")
                    .filter { setting == "off" || protocolsCompile(legLevel()) },
                myFixture.doHighlighting().filter { it.inspectionToolId == "UnresolvableType" }.map { it.description },
            )
        }
    }

    private fun assertOpensItsProtocol() {
        caller(PROTOCOLS)

        assertOpens("caller.ex: defprotocol P do", "@spec size(<caret>t)", "@type a :: P.<caret>t()")
        // `MyApp.Enumerable` is no `Enumerable`, so its `t` isn't that protocol's.
        assertOpens("caller.ex: defprotocol Enumerable do", "@spec area(<caret>t)", "@type b :: MyApp.Enumerable.<caret>t()")
    }

    /** Go to Declaration at each of [marked] opens [expected], with Run the expander off and on. */
    private fun assertOpens(expected: String, vararg marked: String) =
        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            for (type in marked) assertEquals("expander $setting: $type", expected, destinations(type, ::declaring))
        }

    /** [destination]'s file and the first line of the type or protocol that declares it. */
    private fun declaring(destination: PsiElement): String {
        val call = destination.enclosingCall { TypeElement.`is`(it) } ?: destination.enclosingCall(Protocol::`is`)

        return "${destination.containingFile.name}: ${(call ?: destination).text.lineSequence().first()}"
    }

    private companion object {
        const val PROTOCOLS = """defmodule MyApp do
  defprotocol Enumerable do
    @spec area(t) :: integer
    def area(enumerable)
  end
end

defprotocol P do
  @spec size(t) :: integer
  def size(p)
end

defmodule C do
  @type a :: P.t()
  @type b :: MyApp.Enumerable.t()
end"""
    }
}
