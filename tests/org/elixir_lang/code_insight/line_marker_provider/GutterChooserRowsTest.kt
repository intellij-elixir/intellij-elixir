package org.elixir_lang.code_insight.line_marker_provider

import com.intellij.ide.util.DefaultPsiElementCellRenderer
import com.intellij.ide.util.PsiElementRenderingInfo
import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.lang.LangBundle
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.psi.NavigatablePsiElement
import com.intellij.psi.PsiElement
import org.elixir_lang.declaration.ExpanderSettingBeamLibraryTestCase
import org.elixir_lang.junit.readOnPooledThread
import org.elixir_lang.model.psi.protocol.gutterTargets
import org.elixir_lang.navigation.ElixirImplementationCellRenderer
import java.io.File

/**
 * The rows each gutter icon's chooser lists, in order: a row is the target's text, container and location as the
 * chooser draws them.
 */
class GutterChooserRowsTest : ExpanderSettingBeamLibraryTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/protocol/implementation_rule"

    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    fun testTheDefprotocolMarkersRowsAreItsImplementations() {
        myFixture.configureByText("measure.ex", MEASURE)

        assertEquals(
            listOf(
                Row("Own.Text.Measure.BitString", "/src/measure.ex", "light_idea_test_case"),
                Row("Own.Text.Measure.List", "/src/measure.ex", "light_idea_test_case")
            ),
            protocolRows { it.text == "defprotocol" }
        )
    }

    fun testAProtocolFunctionsMarkerRowsAreItsImplementingClauses() {
        myFixture.configureByText("measure.ex", MEASURE)
        val member = myFixture.file.text.indexOf("def size(text)")

        assertEquals(
            listOf(
                Row("def size(list)", "List", "light_idea_test_case"),
                Row("def size(text)", "BitString", "light_idea_test_case")
            ),
            protocolRows { it.textOffset in member..member + "def size(text)".length }
        )
    }

    fun testADefimplsMarkerRowsAreItsProtocols() {
        myFixture.addFileToProject("measure_a.ex", PROTOCOL)
        myFixture.addFileToProject("measure_b.ex", PROTOCOL)
        myFixture.configureByText("measure_impl.ex", IMPLEMENTATION)

        assertEquals(
            listOf(
                Row("Own.Text.Measure", "/src/measure_a.ex", "light_idea_test_case"),
                Row("Own.Text.Measure", "/src/measure_b.ex", "light_idea_test_case")
            ),
            implementationRows { it.text == "defimpl" }
        )
    }

    fun testAnImplementationFunctionsMarkerRowsAreTheProtocolFunctionsItImplements() {
        myFixture.addFileToProject("measure_a.ex", PROTOCOL)
        myFixture.addFileToProject("measure_b.ex", PROTOCOL)
        myFixture.configureByText("measure_impl.ex", IMPLEMENTATION)
        val member = myFixture.file.text.indexOf("def size(list)")

        assertEquals(
            listOf(
                Row("size(text)", "/src/measure_a.ex defprotocol Own.Text.Measure", "light_idea_test_case"),
                Row("size(text)", "/src/measure_b.ex defprotocol Own.Text.Measure", "light_idea_test_case")
            ),
            implementationRows { it.textOffset in member..member + "def size(list)".length }
        )
    }

    /** `Count` is compiled, so its function is a `.beam` definition, not a `Call`, and takes the symbol row. */
    fun testACompiledProtocolFunctionsRowFallsBackToTheSymbolRow() {
        myFixture.configureByText("count_impl.ex", "defimpl Count, for: List do\n  def count(list), do: length(list)\nend\n")
        val member = myFixture.file.text.indexOf("def count(list)")

        assertEquals(
            listOf(Row("Unknown", "<testData>/ebin/Elixir.Count.beam", "beam-fixture-lib")),
            implementationRows { it.textOffset in member..member + "def count(list)".length }
        )
    }

    private fun protocolRows(leaf: (PsiElement) -> Boolean): List<Row> =
        rows(gutterTargets(myFixture.file, Protocol(), leaf), ElixirImplementationCellRenderer())

    private fun implementationRows(leaf: (PsiElement) -> Boolean): List<Row> =
        rows(gutterTargets(myFixture.file, Implementation(), leaf), DefaultPsiElementCellRenderer())

    private fun rows(targets: List<PsiElement>, renderer: DefaultPsiElementCellRenderer): List<Row> =
        readOnPooledThread {
            val info = object : PsiElementRenderingInfo<PsiElement> {
                override fun getPresentableText(element: PsiElement): String =
                    renderer.getElementText(element) ?: LangBundle.message("label.unknown")

                override fun getContainerText(element: PsiElement): String? =
                    renderer.getContainerText(element, getPresentableText(element))
            }

            targets
                .filterIsInstance<NavigatablePsiElement>()
                .sortedWith(Comparator.comparing(renderer::getComparingObject))
                .map { Row(PsiElementRenderingInfo.targetPresentation(it, info), File(testDataPath).absolutePath) }
        }

    private data class Row(val text: String, val container: String?, val location: String?) {
        constructor(presentation: TargetPresentation, testData: String) :
            this(
                presentation.presentableText,
                presentation.containerText?.replace(testData, "<testData>"),
                presentation.locationText
            )
    }

    private companion object {
        const val PROTOCOL = "defprotocol Own.Text.Measure do\n  def size(text)\nend\n"
        const val IMPLEMENTATION = "defimpl Own.Text.Measure, for: List do\n  def size(list), do: length(list)\nend\n"
        const val MEASURE =
            "defprotocol Own.Text.Measure do\n  def size(text)\nend\n\n" +
                "defimpl Own.Text.Measure, for: BitString do\n  def size(text), do: byte_size(text)\nend\n\n" +
                "defimpl Own.Text.Measure, for: List do\n  def size(list), do: length(list)\nend\n"
    }
}
