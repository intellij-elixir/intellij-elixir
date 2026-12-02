package org.elixir_lang.model.psi.protocol

import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo
import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.ResolveState
import com.intellij.psi.search.searches.DefinitionsScopedSearch
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.beam.psi.CallDefinition
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.code_insight.line_marker_provider.Implementation as ImplementationMarker
import org.elixir_lang.code_insight.FileLine
import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.singleTargetPsiUsagesAtCaret
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.ExpanderSettingBeamLibraryTestCase
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.psi.DefinitionDeclaration
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.call.Call

/**
 * The rule read against compiled modules, from `beam/size.ex.txt`, `beam/count.ex.txt` and `beam/shape.ex.txt`
 * compiled on Elixir 1.20.4: `Size.Map` keeps `size/1` as a private function its `count/1` calls, `Size.Tuple` and
 * `Size.BitString` export it as a macro, and `Size.List` and `Size.Atom` export it as a function. `Shape` stays
 * compiled for a compiled macro member.
 *
 * A compiled `defimpl` is in no index, so no query reaches one; the rule is read on its definitions directly.
 */
@Suppress("UnstableApiUsage")
class ProtocolImplementationBeamTest : ExpanderSettingBeamLibraryTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/protocol/implementation_rule"

    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    fun testImplementationGutterSkipsACompiledMacroMember() {
        myFixture.configureByText("shape.ex", SHAPE_IMPLS)

        val targets = PsiTreeUtil.collectElements(myFixture.file) { it.firstChild == null }
            .flatMap { markerTargets(ImplementationMarker().getLineMarkerInfo(it)) }

        assertEquals(emptyList<PsiElement>(), targets.filter { it is CallDefinition })
    }

    fun testImplementationGutterLinksACompiledFunctionMember() {
        myFixture.configureByText("count_impls.ex", COUNT_IMPLS)

        val targets = PsiTreeUtil.collectElements(myFixture.file) { it.firstChild == null }
            .flatMap { markerTargets(ImplementationMarker().getLineMarkerInfo(it)) }

        assertEquals(listOf("Count"), targets.filterIsInstance<CallDefinition>().map { it.parent.name }.distinct())
    }

    /**
     * Every implementation of a compiled protocol's function shares one function, as of a source protocol, so a local
     * call in one `defimpl` is a use of the others' implementations too.
     */
    fun testLocalCallInAnImplementationOfACompiledProtocolIsAUseOfTheOthers() {
        myFixture.configureByText("count_calls.ex", COUNT_CALLS)

        val lines = myFixture.singleTargetPsiUsagesAtCaret(project)
            .sortedBy { it.range.startOffset }
            .map { usage ->
                val text = usage.file.text
                text.lines()[text.take(usage.range.startOffset).count { it == '\n' }].trim()
            }

        assertEquals(
            listOf(
                "def count(list), do: length(list)",
                "def twice(list), do: count(list) * 2",
                "def count(map), do: map_size(map)",
                "def twice(map), do: count(map) * 2"
            ),
            lines
        )
    }

    fun testACompiledFunctionImplementsAFunctionMember() {
        val member = source("def size(data)")

        assertEquals(
            listOf("Size.List", "Size.Atom"),
            IMPLEMENTERS.filter { ProtocolImplementation.implementedBy(member, compiled(it, "size")) }
        )
    }

    fun testACompiledPrivateFunctionImplementsNothing() {
        assertFalse(ProtocolImplementation.implementedBy(source("def size(data)"), compiled("Size.Map", "size")))
    }

    fun testACompiledMacroImplementsNothing() {
        val member = source("def size(data)")

        assertFalse(ProtocolImplementation.implementedBy(member, compiled("Size.Tuple", "size")))
        assertFalse(ProtocolImplementation.implementedBy(member, compiled("Size.BitString", "size")))
    }

    fun testNothingImplementsACompiledMacroMember() {
        val member = compiled("Shape", "describe")

        assertTrue("fixture member must be a macro", member.capabilities.quotesArguments)
        assertFalse(ProtocolImplementation.implementedBy(member, compiled("Shape.Map", "describe")))
        assertFalse(ProtocolImplementation.implementedBy(member, source("def describe(shape), do: shape")))
    }

    /** With the setting off, the gutter icon of `require Count, as: C; defimpl C` leads to the compiled `Count`. */
    fun testImplementationGutterOfARequireAsAliasLeadsToTheCompiledProtocolWithTheSettingOff() =
        assertEquals(listOf("Count"), protocolsOfARequireAsAlias())

    fun testImplementationGutterOfARequireAsAliasLeadsToTheCompiledProtocolWithTheSettingOn() {
        enableExpander(module, testRootDisposable)

        assertEquals(listOf("Count"), protocolsOfARequireAsAlias())
    }

    /** Go To on `C` in `C.count`, with `require Count, as: C`, lands on the compiled `Count`. */
    fun testGotoDeclarationOnARequireAsNameOfACompiledModuleWithTheSettingOff() =
        assertEquals(listOf(COUNT_LINE), gotoDeclarationLines(CALL_THROUGH_C))

    fun testGotoDeclarationOnARequireAsNameOfACompiledModuleWithTheSettingOn() {
        enableExpander(module, testRootDisposable)

        assertEquals(listOf(COUNT_LINE), gotoDeclarationLines(CALL_THROUGH_C))
    }

    /** The reference on `C` in `C.count`, with `require Count, as: C`, gives the compiled `Count` as well as the `as:` name. */
    fun testTheReferenceOfARequireAsNameOfACompiledModuleGivesTheModule() {
        configureThroughC(CALL_THROUGH_C)
        val alias = PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.caretOffset), QualifiableAlias::class.java)!!
        val resolved = (alias.reference as PsiPolyVariantReference).multiResolve(false)
            .filter { it.isValidResult }
            .map { (it.element as? BeamModule)?.name ?: it.element!!.text }

        assertTrue("$resolved", resolved.containsAll(listOf("C", "Count")))
    }

    /** A search for references to the `as:` name `C` of a compiled `Count` finds the `C` in `C.count`. */
    fun testTheReferencesOfARequireAsNameOfACompiledModuleIncludeItsUses() {
        val file = configureThroughC(CALL_THROUGH_C)
        val asName = PsiTreeUtil.findChildrenOfType(file, QualifiableAlias::class.java).first { it.text == "C" }

        val found = ReferencesSearch.search(asName).findAll().map { it.element.textRange.startOffset }

        assertTrue("$found", myFixture.caretOffset in found)
    }

    /** Go To on `@for` in `defimpl Shape, for: C`, with `require Count, as: C`, lands on the compiled `Count`. */
    fun testGotoDeclarationOnForNamingARequireAsNameOfACompiledModuleWithTheSettingOff() =
        assertEquals(listOf(COUNT_LINE), gotoDeclarationLines(FOR_C))

    fun testGotoDeclarationOnForNamingARequireAsNameOfACompiledModuleWithTheSettingOn() {
        enableExpander(module, testRootDisposable)

        assertEquals(listOf(COUNT_LINE), gotoDeclarationLines(FOR_C))
    }

    /** Go To on `Count`, in source as well as compiled, lands on the source and leaves the `.beam` it passes over undecompiled. */
    fun testGotoDeclarationOnAModuleInSourceAndCompiledLeavesTheBeamUndecompiledWithTheSettingOff() =
        assertGotoDeclarationLeavesTheBeamUndecompiled()

    fun testGotoDeclarationOnAModuleInSourceAndCompiledLeavesTheBeamUndecompiledWithTheSettingOn() {
        enableExpander(module, testRootDisposable)

        assertGotoDeclarationLeavesTheBeamUndecompiled()
    }

    /** With "Run the expander" on, `alias Count, as: C; defimpl C` implements the compiled `Count`. */
    fun testGotoImplementationFromACompiledProtocolFindsAnImplementationOfItsAsAlias() {
        enableExpander(module, testRootDisposable)

        assertEquals(listOf("count_alias.ex:4"), implementationsOfCount())
    }

    /** With the setting off, Go To Implementation from the compiled `Count` finds `defimpl Count`. */
    fun testGotoImplementationFromACompiledProtocolFindsAnImplementationOfItsNameWithTheSettingOff() {
        myFixture.addFileToProject("count_map.ex", "defimpl Count, for: Map do\n  def count(map), do: map_size(map)\nend\n")

        assertEquals(listOf("count_map.ex:1"), implementationsOfCount())
    }

    /** With `Count` in source as well as compiled, Go To Implementation from it still finds the `defimpl` of its as-alias. */
    fun testGotoImplementationFromAProtocolCompiledAndInSourceFindsAnImplementationOfItsAsAlias() {
        enableExpander(module, testRootDisposable)
        myFixture.addFileToProject("count.ex", "defprotocol Count do\n  def count(x)\nend\n")

        assertEquals(listOf("count_alias.ex:4"), implementationsOfCount())
    }

    /** With the setting off, the written `C` names no protocol. */
    fun testGotoImplementationFromACompiledProtocolMissesAnImplementationOfItsAsAliasWithTheSettingOff() =
        assertEquals(emptyList<String>(), implementationsOfCount())

    /** What Go To Implementation from `Count` in source, the compiled one, finds with [COUNT_ALIAS] in the project, as `file:line`. */
    private fun implementationsOfCount(): List<String> {
        myFixture.addFileToProject("count_alias.ex", COUNT_ALIAS)
        val use = myFixture.addFileToProject("use.ex", USE_COUNT)
        val count = PsiTreeUtil.findChildrenOfType(use, QualifiableAlias::class.java).single { it.text == "Count" }

        return DefinitionsScopedSearch.search(count).findAll().map { it.location() }
    }

    private fun assertGotoDeclarationLeavesTheBeamUndecompiled() {
        myFixture.addFileToProject("count.ex", COUNT_PROTOCOL)
        val beam = beamFile("Elixir.Count.beam")
        assertNull("the `.beam` is decompiled before Go To", beam.cachedMirror)
        myFixture.configureByText("use.ex", USE_COUNT.replace("Count.count", "<caret>Count.count"))

        assertEquals(
            listOf(FileLine("count.ex", 1, "defprotocol Count do")),
            myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { it.destinationLine() }
        )
        assertNull("Go To decompiled the `.beam`", beam.cachedMirror)
    }

    /** The lines Go To Declaration at the caret in [code], under `require Count, as: C`, lands on. */
    private fun gotoDeclarationLines(code: String): List<FileLine> {
        configureThroughC(code)

        return myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { it.destinationLine() }
    }

    /** [code], written in `defmodule M` under `require Count, as: C`, as the file in the editor. */
    private fun configureThroughC(code: String): PsiFile =
        myFixture.configureByText("through_c.ex", "defmodule M do\n  require Count, as: C\n\n$code\nend\n")

    /** Where the `defimpl`'s gutter icon leads in `require Count, as: C; defimpl C`, by module name or text. */
    private fun protocolsOfARequireAsAlias(): List<String> {
        myFixture.configureByText("count_require.ex", COUNT_ALIAS.replace("alias Count", "require Count"))

        return PsiTreeUtil.collectElements(myFixture.file) { it.firstChild == null && it.text == "defimpl" }
            .flatMap { markerTargets(ImplementationMarker().getLineMarkerInfo(it)) }
            .map { (it as? BeamModule)?.name ?: it.text }
    }

    private fun markerTargets(info: com.intellij.codeInsight.daemon.LineMarkerInfo<*>?): List<PsiElement> =
        (info as? RelatedItemLineMarkerInfo<*>)?.createGotoRelatedItems()?.mapNotNull { it.element }.orEmpty()

    /** What the compiled [module] defines under [name], which each fixture module defines once. */
    private fun compiled(module: String, name: String): Declaration {
        val beam = beamFile("Elixir.$module.beam")
            .children
            .filterIsInstance<BeamModule>()
            .single()

        return beam.callDefinitions().single { it.nameArityInterval.name == name }.declaration()
    }

    /** What [code], written in `defmodule M`, defines. */
    private fun source(code: String): Declaration {
        val file = myFixture.configureByText("definition.ex", "defmodule M do\n  $code\nend\n")

        return PsiTreeUtil.findChildrenOfType(file, Call::class.java)
            .filter { DefinitionDeclaration.`is`(it) }
            .mapNotNull { DefinitionDeclaration.of(it, ResolveState.initial()) }
            .single()
    }

    private companion object {
        val COUNT_LINE = FileLine("Elixir.Count.beam.decompiled.ex", 2, "defmodule Count do")
        const val CALL_THROUGH_C = "  def f(x), do: <caret>C.count(x)"
        const val FOR_C = "  defimpl Shape, for: C do\n    def describe(s), do: @f<caret>or\n  end"
        val IMPLEMENTERS = listOf("Size.List", "Size.Map", "Size.Tuple", "Size.BitString", "Size.Atom")

        const val SHAPE_IMPLS =
            "defimpl Shape, for: List do\n  defmacro describe(shape), do: shape\nend\n\n" +
                "defimpl Shape, for: Tuple do\n  def describe(shape), do: shape\nend\n"
        const val COUNT_CALLS =
            "defimpl Count, for: List do\n  def count(list), do: length(list)\n" +
                "  def twice(list), do: <caret>count(list) * 2\nend\n\n" +
                "defimpl Count, for: Map do\n  def count(map), do: map_size(map)\n" +
                "  def twice(map), do: count(map) * 2\nend\n"
        const val COUNT_ALIAS =
            "defmodule CountAlias do\n  alias Count, as: C\n\n  defimpl C, for: Map do\n" +
                "    def count(map), do: map_size(map)\n  end\nend\n"
        const val COUNT_PROTOCOL = "defprotocol Count do\n  def count(x)\nend\n"
        const val USE_COUNT = "defmodule Use do\n  def f(x), do: Count.count(x)\nend\n"
        const val COUNT_IMPLS =
            "defimpl Count, for: List do\n  def count(list), do: length(list)\nend\n\n" +
                "defimpl Count, for: Tuple do\n  defmacro count(tuple), do: tuple\nend\n"
    }
}
