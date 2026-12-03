package org.elixir_lang.code_insight.line_marker_provider
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.psi.PsiElement
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.underTheAssertionKey
import org.elixir_lang.model.psi.protocol.SC_IMPLEMENTATION
import org.elixir_lang.model.psi.protocol.STR_CHARS_PROTOCOL
class ProtocolLeafElementTest : PlatformTestCase() {
    override fun getTestDataPath(): String =
        "testData/org/elixir_lang/code_insight/line_marker_provider/protocol_implementation"
    fun testGetLineMarkerInfoReturnsNullForCompositeElements() {
        myFixture.configureByFile("leaf_element_contract.ex")
        val provider = Protocol()
        val violating = compositeElements(myFixture.file).filter { provider.getLineMarkerInfo(it) != null }
        assertTrue(
            "Protocol.getLineMarkerInfo returned non-null for ${violating.size} composite element(s): " +
                "${violating.take(5).map(::formatElement)}.",
            violating.isEmpty()
        )
    }
    fun testProducesMarkersFromLeafAnchorsOnly() {
        myFixture.configureByFile("leaf_element_contract.ex")
        val provider = Protocol()
        val markersFromLeaves: List<Pair<PsiElement, LineMarkerInfo<*>>> =
            leafElements(myFixture.file).mapNotNull { leaf ->
                provider.getLineMarkerInfo(leaf)?.let { leaf to it }
            }
        assertTrue(
            "Expected Protocol markers from leaf elements, but got none.",
            markersFromLeaves.isNotEmpty()
        )
        markersFromLeaves.forEach { (leaf, marker) ->
            val markerElement = marker.element
            assertNotNull("LineMarkerInfo.element is null", markerElement)
            assertSame(
                "Protocol marker must be anchored to the same leaf element it was queried with",
                leaf,
                markerElement
            )
            assertTrue(
                "Protocol marker element is not a leaf: ${formatElement(markerElement!!)}",
                markerElement.firstChild == null
            )
        }
    }

    /**
     * A click on a protocol's icon finds its implementations off the EDT, where the expander may run, then goes to the
     * one it finds: with "Run the expander" on, `alias Str.Chars, as: SC; defimpl SC` implements `Str.Chars`.
     */
    fun testAClickFindsTheImplementationsOffTheEdt() {
        myFixture.addFileToProject("z.ex", SC_IMPLEMENTATION)
        myFixture.configureByText("chars.ex", STR_CHARS_PROTOCOL)
        enableExpander(module, testRootDisposable)
        val provider = Protocol()
        val (leaf, marker) = leafElements(myFixture.file).firstNotNullOf { leaf -> provider.getLineMarkerInfo(leaf)?.let { leaf to it } }

        // On the EDT, as in the IDE, the expander then runs nothing.
        underTheAssertionKey(testRootDisposable) { myFixture.clickAndAwait(marker, leaf, "z.ex") }
    }

    private fun compositeElements(root: PsiElement): List<PsiElement> {
        val compositeElements = mutableListOf<PsiElement>()
        fun collect(element: PsiElement) {
            if (element.firstChild != null) {
                compositeElements.add(element)
                var child = element.firstChild
                while (child != null) {
                    collect(child)
                    child = child.nextSibling
                }
            }
        }
        collect(root)
        return compositeElements
    }
    private fun leafElements(root: PsiElement): List<PsiElement> {
        val leaves = mutableListOf<PsiElement>()
        fun collect(element: PsiElement) {
            if (element.firstChild == null) {
                leaves.add(element)
            } else {
                var child = element.firstChild
                while (child != null) {
                    collect(child)
                    child = child.nextSibling
                }
            }
        }
        collect(root)
        return leaves
    }
    private fun formatElement(element: PsiElement): String =
        "${element.node.elementType} (${element.javaClass.simpleName}) text='${element.text.take(30)}'"
}
