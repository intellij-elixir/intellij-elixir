package org.elixir_lang.model.psi

import com.intellij.ide.impl.HeadlessDataManager
import org.elixir_lang.beam.BeamLibraryTestCase
import org.elixir_lang.code_insight.singleTargetPsiUsagesAtCaretInScope
import org.elixir_lang.declaration.disableExpander
import java.io.File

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
            listOf("queue.beam:8:item", "queue.beam:8:item", "queue.beam:8:item (declaration)"),
            usages.map { describeUsage(project, it) }.sorted()
        )
    }
}

/** Highlight Usages in File in a decompiled `.beam` whose documentation examples call the function at the caret. */
class HighlightUsagesInDecompiledDocumentationTest : BeamLibraryTestCase() {
    override val ebinDirectory: File
        get() = File("testData/org/elixir_lang/beam/decompiler/Docs").absoluteFile

    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
        disableExpander(myFixture.testRootDisposable)
    }

    fun testACallInADocumentationExampleIsMarkedWhereItIsWritten() {
        openBeamAndMoveCaretTo("Elixir.Kernel.beam", "def max")

        assertEquals(listOf("max", "max", "max", "max"), myFixture.highlightUsagesInFileByAction())
    }
}
