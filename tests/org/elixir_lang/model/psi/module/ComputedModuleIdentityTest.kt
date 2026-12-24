package org.elixir_lang.model.psi.module

import com.intellij.find.usages.api.PsiUsage
import com.intellij.find.usages.api.SearchTarget
import com.intellij.find.usages.api.UsageOptions
import com.intellij.find.usages.impl.AllSearchOptions
import com.intellij.find.usages.impl.buildQuery
import com.intellij.model.Pointer
import com.intellij.model.Symbol
import com.intellij.model.psi.impl.targetSymbols
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.parents
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.location
import org.elixir_lang.code_insight.psiUsagesAtCaret
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.junit.read
import org.elixir_lang.junit.readOnPooledThread
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.model.psi.module_attribute.ModuleAttributeSymbol
import org.elixir_lang.model.psi.protocol.ProtocolFunction
import org.elixir_lang.model.psi.type.TypeSymbol
import org.elixir_lang.navigation.ElixirGotoTargetPresentationProvider
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.Module
import org.elixir_lang.psi.call.Call

/**
 * A module whose name Elixir computes, as `defmodule unquote(name)` in a macro's `quote` or `defmodule name` in a `for`,
 * is a module of its own: its functions, types, callbacks and nested modules are found, renamed and gone to only from
 * where it is written, never from another computed module that happens to be written the same way, while it is still
 * shown as written.
 */
class ComputedModuleIdentityTest : ExpanderSettingTestCase() {
    fun testAFunctionRestoredAfterAModuleIsAddedAboveFindsOnlyItsOwnCallWithTheSettingOff() =
        assertEquals(listOf("g1.ex:10", "g1.ex:8"), usagesOfFRestoredAfterAModuleIsAddedAbove())

    fun testAFunctionRestoredAfterAModuleIsAddedAboveFindsOnlyItsOwnCallWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("g1.ex:10", "g1.ex:8"), usagesOfFRestoredAfterAModuleIsAddedAbove())
    }

    fun testRenameOfAFunctionLeavesAnotherMacrosComputedModuleWithTheSettingOff() =
        assertEquals(TWO_MACROS + ("g1.ex" to TWO_MACROS.getValue("g1.ex").replace("def f(", "def q(")), renameF())

    fun testRenameOfAFunctionLeavesAnotherMacrosComputedModuleWithTheSettingOn() = withTheExpanderOn {
        assertEquals(TWO_MACROS + ("g1.ex" to TWO_MACROS.getValue("g1.ex").replace("def f(", "def q(")), renameF())
    }

    fun testFindUsagesOfAFunctionOfAModuleNestedInAComputedModuleWithTheSettingOff() =
        assertEquals(listOf("g1.ex:8"), usagesAt("g1.ex", "def <caret>g(", NESTED_INNER))

    fun testFindUsagesOfAFunctionOfAModuleNestedInAComputedModuleWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("g1.ex:8"), usagesAt("g1.ex", "def <caret>g(", NESTED_INNER))
    }

    /** `Inner.g(1)` in `use.ex` calls the top-level `Inner`, not the one nested in `G1`'s computed module. */
    fun testFindUsagesOfAModuleNestedInAComputedModuleWithTheSettingOff() =
        assertEquals(listOf("g1.ex:7"), usagesAt("g1.ex", "defmodule <caret>Inner", NESTED_INNER))

    fun testFindUsagesOfAModuleNestedInAComputedModuleWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("g1.ex:7"), usagesAt("g1.ex", "defmodule <caret>Inner", NESTED_INNER))
    }

    fun testFindUsagesOfACallbackOfAModuleNestedUnderAnotherNameWithTheSettingOff() =
        assertEquals(listOf("c.ex:4"), usagesAt("c.ex", "@callback <caret>c", TWO_BS))

    fun testFindUsagesOfACallbackOfAModuleNestedUnderAnotherNameWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("c.ex:4"), usagesAt("c.ex", "@callback <caret>c", TWO_BS))
    }

    fun testFindUsagesOfATypeOfAModuleNestedUnderAnotherNameWithTheSettingOff() =
        assertEquals(listOf("c.ex:3"), usagesAt("c.ex", "@type <caret>t", TWO_BS))

    fun testFindUsagesOfATypeOfAModuleNestedUnderAnotherNameWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("c.ex:3"), usagesAt("c.ex", "@type <caret>t", TWO_BS))
    }

    /** `third.ex`'s `@behaviour A.B` names `A`'s `B`, so its `def c` implements `A.B`'s callback and not `C.B`'s. */
    fun testGotoDeclarationFromAnImplementationOfACallbackOfANestedModuleWithTheSettingOff() =
        assertEquals(listOf("a.ex:4"), gotoAt("third.ex", "def <caret>c", TWO_BS))

    fun testGotoDeclarationFromAnImplementationOfACallbackOfANestedModuleWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("a.ex:4"), gotoAt("third.ex", "def <caret>c", TWO_BS))
    }

    fun testGotoDeclarationFromAnImplementationOfABehaviourNamedThroughModuleWithTheSettingOff() =
        assertEquals(listOf("m.ex:3"), gotoAt("m.ex", "def <caret>s", BEHAVIOUR_THROUGH_MODULE))

    fun testGotoDeclarationFromAnImplementationOfABehaviourNamedThroughModuleWithTheSettingOn() = withTheExpanderOn {
        assertEquals(listOf("m.ex:3"), gotoAt("m.ex", "def <caret>s", BEHAVIOUR_THROUGH_MODULE))
    }

    fun testAPipedDefmoduleDeclaresItsModuleWithTheSettingOff() =
        assertEquals("Outer", pipedModuleName())

    fun testAPipedDefmoduleDeclaresItsModuleWithTheSettingOn() = withTheExpanderOn {
        assertEquals("Outer", pipedModuleName())
    }

    fun testAProtocolFunctionRestoredAfterAModuleIsAddedAboveIsTheOneAtItWithTheSettingOff() =
        assertRestoredIsTheOneAt<ProtocolFunction>("p.ex", PROTOCOL)

    fun testAProtocolFunctionRestoredAfterAModuleIsAddedAboveIsTheOneAtItWithTheSettingOn() = withTheExpanderOn {
        assertRestoredIsTheOneAt<ProtocolFunction>("p.ex", PROTOCOL)
    }

    fun testATypeRestoredAfterAModuleIsAddedAboveIsTheOneAtItWithTheSettingOff() =
        assertRestoredIsTheOneAt<TypeSymbol>("t.ex", "@type <caret>t :: integer")

    fun testATypeRestoredAfterAModuleIsAddedAboveIsTheOneAtItWithTheSettingOn() = withTheExpanderOn {
        assertRestoredIsTheOneAt<TypeSymbol>("t.ex", "@type <caret>t :: integer")
    }

    fun testAModuleAttributeRestoredAfterAModuleIsAddedAboveIsTheOneAtItWithTheSettingOff() =
        assertRestoredIsTheOneAt<ModuleAttributeSymbol>("a.ex", "@<caret>a 1")

    fun testAModuleAttributeRestoredAfterAModuleIsAddedAboveIsTheOneAtItWithTheSettingOn() = withTheExpanderOn {
        assertRestoredIsTheOneAt<ModuleAttributeSymbol>("a.ex", "@<caret>a 1")
    }

    fun testATypeOfANestedModuleIsShownByItsWholeNameWithTheSettingOff() =
        assertEquals("C.B.t/0", presentationAt("c.ex", "@type <caret>t", TWO_BS).presentableText)

    fun testATypeOfANestedModuleIsShownByItsWholeNameWithTheSettingOn() = withTheExpanderOn {
        assertEquals("C.B.t/0", presentationAt("c.ex", "@type <caret>t", TWO_BS).presentableText)
    }

    fun testATypeOfAComputedModuleIsShownAsWrittenWithTheSettingOff() =
        assertEquals("name.t/0", presentationAt("t.ex", "@type <caret>t", mapOf("t.ex" to inAComputedModule("@type t :: integer"))).presentableText)

    fun testATypeOfAComputedModuleIsShownAsWrittenWithTheSettingOn() = withTheExpanderOn {
        assertEquals("name.t/0", presentationAt("t.ex", "@type <caret>t", mapOf("t.ex" to inAComputedModule("@type t :: integer"))).presentableText)
    }

    fun testAFunctionOfAComputedModuleIsShownAsWrittenWithTheSettingOff() =
        assertEquals("unquote(name)", presentationAt("g1.ex", "def <caret>f(").containerText)

    fun testAFunctionOfAComputedModuleIsShownAsWrittenWithTheSettingOn() = withTheExpanderOn {
        assertEquals("unquote(name)", presentationAt("g1.ex", "def <caret>f(").containerText)
    }

    fun testAFunctionOfAModuleNestedInAComputedModuleIsShownAsWrittenWithTheSettingOff() =
        assertEquals("Inner", presentationAt("g1.ex", "def <caret>g(", NESTED_INNER).containerText)

    fun testAFunctionOfAModuleNestedInAComputedModuleIsShownAsWrittenWithTheSettingOn() = withTheExpanderOn {
        assertEquals("Inner", presentationAt("g1.ex", "def <caret>g(", NESTED_INNER).containerText)
    }

    fun testAFunctionOfAModuleNamedByADynamicAtomIsShownAsWrittenWithTheSettingOff() =
        assertEquals(":\"Elixir.#{x}\"", presentationAt("d.ex", "def <caret>f(", mapOf("d.ex" to DYNAMIC_ATOM)).containerText)

    fun testAFunctionOfAModuleNamedByADynamicAtomIsShownAsWrittenWithTheSettingOn() = withTheExpanderOn {
        assertEquals(":\"Elixir.#{x}\"", presentationAt("d.ex", "def <caret>f(", mapOf("d.ex" to DYNAMIC_ATOM)).containerText)
    }

    /** As Go To Implementation's row shows a clause of `Inner` nested in a computed module. */
    fun testAClauseOfAModuleNestedInAComputedModuleIsShownInItAsWrittenWithTheSettingOff() =
        assertEquals("Inner", clauseContainerText("g1.ex", "def g(", NESTED_INNER))

    fun testAClauseOfAModuleNestedInAComputedModuleIsShownInItAsWrittenWithTheSettingOn() = withTheExpanderOn {
        assertEquals("Inner", clauseContainerText("g1.ex", "def g(", NESTED_INNER))
    }

    fun testAComputedModuleIsShownAsWrittenWithTheSettingOff() =
        assertEquals(Shown("unquote(name)", "Usages of 'unquote(name)'", "unquote(name)"), computedModuleShown())

    fun testAComputedModuleIsShownAsWrittenWithTheSettingOn() = withTheExpanderOn {
        assertEquals(Shown("unquote(name)", "Usages of 'unquote(name)'", "unquote(name)"), computedModuleShown())
    }

    fun testAProtocolFunctionOfAComputedModuleIsShownAsWrittenWithTheSettingOff() =
        assertEquals("P.p/1", presentationAt("computed.ex", "def <caret>p(x)", mapOf("computed.ex" to inAComputedModule(PROTOCOL.replace("<caret>", "")))).presentableText)

    fun testAProtocolFunctionOfAComputedModuleIsShownAsWrittenWithTheSettingOn() = withTheExpanderOn {
        assertEquals("P.p/1", presentationAt("computed.ex", "def <caret>p(x)", mapOf("computed.ex" to inAComputedModule(PROTOCOL.replace("<caret>", "")))).presentableText)
    }

    /** A protocol function whose name is no identifier is shown as Elixir writes it after its module. */
    fun testAProtocolFunctionWithAQuotedNameIsShownAsElixirWritesIt() =
        assertEquals(
            "P.\"two words\"/1",
            presentationAt("p.ex", "unquote(:\"<caret>two", mapOf("p.ex" to "defprotocol P do\n  def unquote(:\"two words\")(x)\nend\n")).presentableText
        )

    /** A type of a module whose name is no alias is shown with that name quoted, as Elixir writes it. */
    fun testATypeOfAModuleNamedByAQuotedAtomIsShownAsElixirWritesIt() =
        assertEquals(
            ":\"two words\".t/0",
            presentationAt("t.ex", "@type <caret>t", mapOf("t.ex" to "defmodule :\"two words\" do\n  @type t :: integer\nend\n")).presentableText
        )

    fun testRenameOfAnUnpairedImplementationsFunctionLeavesAnotherComputedModulesWithTheSettingOff() =
        assertEquals(UNPAIRED + ("u1.ex" to UNPAIRED.getValue("u1.ex").replace("def p(", "def q(")), renameAt("u1.ex", "def <caret>p(", UNPAIRED))

    fun testRenameOfAnUnpairedImplementationsFunctionLeavesAnotherComputedModulesWithTheSettingOn() = withTheExpanderOn {
        assertEquals(UNPAIRED + ("u1.ex" to UNPAIRED.getValue("u1.ex").replace("def p(", "def q(")), renameAt("u1.ex", "def <caret>p(", UNPAIRED))
    }

    /** Where Find Usages of `g1.ex`'s `f`, from a pointer made before a module is added above it, lists a usage. */
    private fun usagesOfFRestoredAfterAModuleIsAddedAbove(): List<String> {
        val g1 = myFixture.addFileToProject("g1.ex", gen("G1", "\n        def h, do: f(1)\n"))
        myFixture.addFileToProject("g2.ex", gen("G2", "\n        def h, do: f(1)\n"))
        val pointer = read { FunctionSymbol.fromClause(clause(g1, "def f(")).single().createPointer() }

        addAModuleAbove(g1)

        return usagesOf(pointer)
    }

    /**
     * That a pointer to the [T] at the caret in [text], written in a computed module, restores once a module is added
     * above to the [T] at the caret then.
     */
    private inline fun <reified T : Symbol> assertRestoredIsTheOneAt(name: String, text: String) {
        myFixture.configureByText(name, inAComputedModule(text))
        val offset = myFixture.caretOffset
        val pointer = read { symbolAt<T>(myFixture.file, offset)?.createPointer() }
        assertNotNull("one ${T::class.simpleName} at the caret in ${read { targetSymbols(myFixture.file, offset) }}", pointer)

        addAModuleAbove(myFixture.file)
        val moved = offset + ABOVE.length
        val (restored, now) = read { pointer!!.dereference() to symbolAt<T>(myFixture.file, moved) }

        assertNotNull(now)
        assertEquals(now, restored)
    }

    private inline fun <reified T : Symbol> symbolAt(file: PsiFile, offset: Int): T? =
        targetSymbols(file, offset).filterIsInstance<T>().singleOrNull()

    private fun addAModuleAbove(file: PsiFile) {
        val documents = PsiDocumentManager.getInstance(project)

        WriteCommandAction.runWriteCommandAction(project) {
            documents.getDocument(file)!!.insertString(0, ABOVE)
            documents.commitAllDocuments()
        }
    }

    @Suppress("UnstableApiUsage")
    private fun usagesOf(pointer: Pointer<out SearchTarget>): List<String> =
        readOnPooledThread {
            val target = pointer.dereference() ?: return@readOnPooledThread listOf("not restored")
            val options = AllSearchOptions(UsageOptions.createOptions(GlobalSearchScope.allScope(project)), textSearch = false)

            buildQuery(project, target, options).findAll()
                .filterIsInstance<PsiUsage>()
                .map { lineAt(it.file, it.range.startOffset).location }
                .distinct()
                .sorted()
        }

    private fun renameF(): Map<String, String> = renameAt("g1.ex", "def <caret>f(", TWO_MACROS)

    /** [files] once the name at the caret, placed in [file] as [marker] places it, is renamed `q`. */
    private fun renameAt(file: String, marker: String, files: Map<String, String>): Map<String, String> {
        val others = files.filterKeys { it != file }.map { (name, text) -> myFixture.addFileToProject(name, text) }
        myFixture.configureByText(file, files.getValue(file).withCaret(marker))

        myFixture.renameTargetAtCaret("q")

        return (others + myFixture.file).associate { it.name to it.text }
    }

    /** Where Find Usages at the caret, placed in [file] as [marker] places it, lists a usage, its declaration included. */
    private fun usagesAt(file: String, marker: String, files: Map<String, String>): List<String> {
        configure(file, marker, files)

        return myFixture.psiUsagesAtCaret(project).map { lineAt(it.file, it.range.startOffset).location }.distinct().sorted()
    }

    /** Where Go To Declaration at the caret, placed in [file] as [marker] places it, lands. */
    private fun gotoAt(file: String, marker: String, files: Map<String, String>): List<String> {
        configure(file, marker, files)

        return myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { it.destinationLine().location }.sorted()
    }

    /** How the search target at the caret, placed in [file] as [marker] places it, is presented. */
    private fun presentationAt(file: String, marker: String, files: Map<String, String> = TWO_MACROS): TargetPresentation {
        configure(file, marker, files)

        return read { myFixture.searchTargetsAtCaret(project).single().presentation() }
    }

    /** The container text Go To Implementation's row shows for the clause in [file] starting with [prefix]. */
    private fun clauseContainerText(file: String, prefix: String, files: Map<String, String>): String? {
        configure(file, "<caret>$prefix", files)

        val psiFile = myFixture.file

        return readOnPooledThread {
            ElixirGotoTargetPresentationProvider().getTargetPresentation(clause(psiFile, prefix), false)?.containerText
        }
    }

    /** What the presentation, the Find Usages title and the rename dialog show for `G1`'s computed module. */
    private data class Shown(val presentation: String, val findUsagesTitle: String, val renameDialog: String)

    @Suppress("UnstableApiUsage")
    private fun computedModuleShown(): Shown {
        configure("g1.ex", "defmodule <caret>unquote(name)", TWO_MACROS)

        return read {
            val symbol = moduleSymbolAtCaret()!!

            Shown(
                symbol.presentation().presentableText,
                symbol.usageHandler.getSearchString(UsageOptions.createOptions(GlobalSearchScope.allScope(project))),
                symbol.targetName,
            )
        }
    }

    private fun pipedModuleName(): String? {
        configure("piped.ex", "<caret>defmodule do", mapOf("piped.ex" to PIPED))

        return read { moduleSymbolAtCaret()?.moduleName }
    }

    private fun moduleSymbolAtCaret(): ModuleSymbol? =
        ModuleSymbol.fromModular(Module.enclosing(myFixture.file.findElementAt(myFixture.caretOffset)!!)!!)

    private fun configure(file: String, marker: String, files: Map<String, String>) {
        for ((name, text) in files - file) myFixture.addFileToProject(name, text)
        myFixture.configureByText(file, files.getValue(file).withCaret(marker))
    }

    /** The clause in [file] whose text starts with [prefix]. */
    private fun clause(file: PsiFile, prefix: String): Call =
        file.findElementAt(file.text.indexOf(prefix))!!.parents(true).filterIsInstance<Call>().first { CallDefinitionClause.`is`(it) }

    private fun String.withCaret(marker: String): String {
        val written = marker.replace("<caret>", "")
        check(written in this) { "$written is not in $this" }

        return replaceFirst(written, marker)
    }

    private companion object {
        const val ABOVE = "defmodule Above do\nend\n\n"

        /** A macro in [module] that defines a module named by its argument, with `f` and then [inner] in it. */
        fun gen(module: String, inner: String = ""): String =
            "defmodule $module do\n  defmacro gen(name) do\n    quote do\n      defmodule unquote(name) do\n        def f(x), do: x\n" +
                "$inner      end\n    end\n  end\nend\n"

        val TWO_MACROS = mapOf("g1.ex" to gen("G1"), "g2.ex" to gen("G2"))

        const val INNER = "\n        defmodule Inner do\n          def g(x), do: x\n        end\n"

        val NESTED_INNER = mapOf(
            "g1.ex" to gen("G1", INNER),
            "g2.ex" to gen("G2", INNER),
            "c.ex" to "for name <- [C1, C2] do\n  defmodule name do\n    defmodule Inner do\n      def g(x), do: x\n    end\n  end\nend\n",
            "top.ex" to "defmodule Inner do\n  def g(x), do: x\nend\n",
            "use.ex" to "require G1\nrequire G2\nG1.gen(A1)\nG2.gen(A2)\n\ndefmodule Use do\n  def a, do: A1.Inner.g(1)\n" +
                "  def b, do: A2.Inner.g(1)\n  def c, do: C1.Inner.g(1)\n  def t, do: Inner.g(1)\nend\n",
        )

        const val B = "  defmodule B do\n    @type t :: integer\n    @callback c() :: integer\n  end\n"

        val TWO_BS = mapOf(
            "a.ex" to "defmodule A do\n${B}end\n",
            "c.ex" to "defmodule C do\n${B}end\n",
            "third.ex" to "defmodule Third do\n  @behaviour A.B\n  @spec x :: A.B.t()\n  def x, do: 1\n  def c, do: 1\nend\n",
        )

        val BEHAVIOUR_THROUGH_MODULE = mapOf(
            "m.ex" to "defmodule M do\n  defmodule Spec do\n    @callback s() :: integer\n  end\n\n  @behaviour __MODULE__.Spec\n  def s, do: 1\nend\n",
        )

        const val PIPED = "Outer |> defmodule do\n  alias Outer.Inner\n  def f(x), do: Inner.g(x)\nend\n\n" +
            "defmodule Outer.Inner do\n  def g(x), do: x\nend\n"

        const val DYNAMIC_ATOM = "x = \"D1\"\n\ndefmodule :\"Elixir.#{x}\" do\n  def f(x), do: x\nend\n"

        fun inAComputedModule(text: String): String = "for name <- [C1, C2] do\n  defmodule name do\n    $text\n  end\nend\n"

        const val PROTOCOL = "defprotocol P do\n      def <caret>p(x)\n    end"

        val UNPAIRED = listOf("u1.ex" to "U", "u2.ex" to "V").associate { (name, prefix) ->
            name to "for name <- [${prefix}1, ${prefix}2] do\n  defmodule name do\n    defimpl __MODULE__.P, for: Map do\n" +
                "      def p(_), do: 1\n    end\n  end\nend\n"
        }
    }
}
