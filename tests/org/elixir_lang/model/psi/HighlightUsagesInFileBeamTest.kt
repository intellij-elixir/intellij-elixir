package org.elixir_lang.model.psi

import com.intellij.ide.impl.HeadlessDataManager
import org.elixir_lang.beam.BeamLibraryTestCase
import org.elixir_lang.code_insight.singleTargetPsiUsagesAtCaretInScope
import org.elixir_lang.declaration.disableExpander

/** Highlight Usages in File at a type declared in a `.beam` marks only the uses in the editor it runs in. */
class HighlightUsagesInFileBeamTest : BeamLibraryTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/type"

    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
        // The walk's answer: with Run the expander on and no SDK, the module isn't known.
        disableExpander(myFixture.testRootDisposable)
    }

    fun testARemoteBeamTypeMarksOnlyTheCallersUses() {
        myFixture.configureByFiles("beam_qualified_type_find_usages.ex")

        assertEquals(listOf("queue", "queue"), myFixture.highlightUsagesInFileByAction())
    }

    fun testInTheDecompiledBeamItMarksTheDeclarationAndItsUses() {
        myFixture.configureByFiles("beam_qualified_type_find_usages.ex")
        openBeamAndMoveCaretTo("queue.beam", "@type queue")

        assertEquals(listOf("queue", "queue", "queue", "queue"), myFixture.highlightUsagesInFileByAction())
    }

    fun testFindUsagesOnATypeVariableInTheDecompiledBeamFindsItsUses() {
        myFixture.configureByFiles("beam_qualified_type_find_usages.ex")
        openBeamAndMoveCaretTo("queue.beam", "@opaque queue(item")

        val usages = myFixture.singleTargetPsiUsagesAtCaretInScope(project, myFixture.platformFindUsagesScope())

        assertEquals(
            listOf(
                "queue.beam.decompiled.ex:8:item",
                "queue.beam.decompiled.ex:8:item",
                "queue.beam.decompiled.ex:8:item (declaration)",
                "queue.beam:8:item",
                "queue.beam:8:item"
            ),
            usages.map { describeUsage(project, it) }.sorted()
        )
    }
}
