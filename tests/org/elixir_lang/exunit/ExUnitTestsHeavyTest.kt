package org.elixir_lang.exunit

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.IndexingTestUtil
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.expander.ExpanderSourceRows.lineOf
import org.elixir_lang.expander.LegSdkHeavyTestCase
import org.elixir_lang.mix.TestFinder
import org.elixir_lang.psi.call.Call
import java.io.File
import java.util.concurrent.Callable

/**
 * Which calls of `testData/org/elixir_lang/exunit/lines`, a Mix project, get a run marker, and which elements the test
 * check takes as a test's.
 */
class ExUnitTestsHeavyTest : LegSdkHeavyTestCase() {
    fun testTheTestCheckTakesOnlyADefmoduleNamedAsATestModule() {
        disableExpander(testRootDisposable)
        val root = fixture()

        assertEquals(
            "lib/proto.ex def name(_thing): false\ntest/lines_test.exs test \"plain\": true",
            testChecks(root, "lib/proto.ex" to "def name(_thing)", "test/lines_test.exs" to "test \"plain\""),
        )
    }

    fun testAProtocolNamedAsATestModuleHasNoRunMarker() {
        disableExpander(testRootDisposable)

        assertEquals("test/shape_test.exs []", markers(fixture(), "test/shape_test.exs"))
    }

    fun testWithTheSettingOffRunMarkersFollowTheCallNames() {
        disableExpander(testRootDisposable)

        assertEquals(
            """
            test/lines_test.exs [1, 5, 9, 10, 15, 19, 32, 32]
            test/unsuffixed_test.exs []
            test/plain_test.exs [1, 2, 4]
            test/doctest_test.exs [1, 4, 6]
            test/raise_test.exs [1, 4, 10]
            """.trimIndent(),
            markers(
                fixture(),
                "test/lines_test.exs",
                "test/unsuffixed_test.exs",
                "test/plain_test.exs",
                "test/doctest_test.exs",
                "test/raise_test.exs",
            ),
        )
    }

    private fun fixture(): VirtualFile {
        val directory = createTempDir("lines")
        FileUtil.copyDir(File("testData/org/elixir_lang/exunit/lines"), directory)
        val root = rooted(directory)
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        return root
    }

    /** Each of [paths] with the lines of its run markers. */
    private fun markers(root: VirtualFile, vararg paths: String): String =
        paths.joinToString("\n") { path -> "$path ${read { markedLeaves(psi(root, path)).map(::lineOf) }}" }

    /** The leaves of [file] with a run marker. */
    private fun markedLeaves(file: PsiFile): List<PsiElement> {
        val provider = ExUnitLineMarkerProvider()

        return PsiTreeUtil.collectElements(file) { it.firstChild == null }.filter { provider.getInfo(it) != null }
    }

    private fun testChecks(root: VirtualFile, vararg asks: Pair<String, String>): String =
        asks.joinToString("\n") { (path, text) ->
            "$path $text: ${read { TestFinder.isTestElement(call(psi(root, path), text)) }}"
        }

    /** The innermost call of [file] that starts where [text] first does. */
    private fun call(file: PsiFile, text: String): Call {
        val offset = file.text.indexOf(text).also { assertTrue("${file.name} holds $text", it >= 0) }

        return PsiTreeUtil.findChildrenOfType(file, Call::class.java).last { it.textRange.startOffset == offset }
    }

    private fun <T> read(block: () -> T): T =
        ReadAction.nonBlocking(Callable { block() }).inSmartMode(project).executeSynchronously()
}
