package org.elixir_lang.exunit

import com.intellij.execution.PsiLocation
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.RunConfigurationProducer
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.IndexingTestUtil
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.ExpanderSourceRows.lineOf
import org.elixir_lang.expander.LegSdkHeavyTestCase
import org.elixir_lang.expander.attachSdkSources
import org.elixir_lang.exunit.configuration.MixExUnitRunConfigurationProducer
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

    fun testWithTheSettingOffRunMarkersRunTheirLines() {
        disableExpander(testRootDisposable)

        assertEquals(NAMED_RUNS, runs(fixture()))
    }

    fun testWithTheSettingOnRunMarkersRunTheLinesThatRegisterATest() {
        enableExpander(testRootDisposable)

        assertEquals(REGISTERED_RUNS, runs(fixture()))
    }

    fun testWithTheSettingOnAndTheSdksSourcesRunMarkersRunTheLinesThatRegisterATest() {
        attachSdkSources(module)
        enableExpander(testRootDisposable)

        assertEquals(REGISTERED_RUNS, runs(fixture()))
    }

    fun testWithTheSettingOnAModuleThatUsesExUnitCaseIsATestModuleWhateverItsName() {
        enableExpander(testRootDisposable)
        val root = fixture()

        assertEquals("test/unsuffixed_test.exs [1, 4]", markers(root, "test/unsuffixed_test.exs"))
        assertEquals(
            "test/unsuffixed_test.exs defmodule: true",
            testChecks(root, "test/unsuffixed_test.exs" to "defmodule"),
        )
    }

    fun testWithTheSettingOnAModuleWithoutExUnitCaseIsNoTestModule() {
        enableExpander(testRootDisposable)
        val root = fixture()

        assertEquals("test/plain_test.exs []", markers(root, "test/plain_test.exs"))
        assertEquals("test/plain_test.exs defmodule: false", testChecks(root, "test/plain_test.exs" to "defmodule"))
    }

    fun testWithTheSettingOnAModuleStoppedAtADoctestKeepsTheNameRule() {
        enableExpander(testRootDisposable)

        assertEquals("test/doctest_test.exs [1, 4, 6]", markers(fixture(), "test/doctest_test.exs"))
    }

    fun testWithTheSettingOnAModuleThatRaisesKeepsTheNameRule() {
        enableExpander(testRootDisposable)

        assertEquals("test/raise_test.exs [1, 4, 10]", markers(fixture(), "test/raise_test.exs"))
    }

    fun testWithTheSettingOnAProtocolNamedAsATestModuleHasNoRunMarker() {
        enableExpander(testRootDisposable)

        assertEquals("test/shape_test.exs []", markers(fixture(), "test/shape_test.exs"))
    }

    fun testWithTheSettingOnAModuleWrappingOnlyATestModuleLeavesItsMarkers() {
        enableExpander(testRootDisposable)
        val root = fixture()

        assertEquals("test/nested_test.exs [2, 5]", markers(root, "test/nested_test.exs"))
        assertEquals(
            "test/nested_test.exs defmodule Inner: true",
            testChecks(root, "test/nested_test.exs" to "defmodule Inner"),
        )
    }

    fun testWithTheSettingOnATestAfterAModuleOrAnAssignmentOnItsLineHasARunMarker() {
        enableExpander(testRootDisposable)

        assertEquals("test/one_line_test.exs [1, 4, 5]", markers(fixture(), "test/one_line_test.exs"))
    }

    fun testWithTheSettingOnAQualifiedMacroThatWritesATestHasARunMarker() {
        enableExpander(testRootDisposable)

        assertEquals("test/qualified_test.exs [1, 5, 9, 13, 14]", markers(fixture(), "test/qualified_test.exs"))
    }

    fun testWithTheSettingOffAQualifiedCallHasNoRunMarker() {
        disableExpander(testRootDisposable)
        val root = fixture()

        assertEquals("test/qualified_test.exs [1, 14]", markers(root, "test/qualified_test.exs"))
        assertEquals(
            "test/qualified_test.exs Module.create: true",
            testChecks(root, "test/qualified_test.exs" to "Module.create"),
        )
    }

    fun testADefimplHoldingTestModulesHasNoRunMarkerOnItsOwnLine() {
        val root = fixture()

        val marked = underEachSetting { markers(root, "test/pair_impl_test.exs") }

        assertEquals(underBothSettings("test/pair_impl_test.exs [8, 11, 16, 19]"), marked)
    }

    /** What [actual] gives with the setting off, then on, each under a line naming the setting. */
    private fun underEachSetting(actual: () -> String): String {
        val got = ArrayList<String>()
        eachExpanderSetting(testRootDisposable) { setting -> got += "$setting\n${actual()}" }

        return got.joinToString("\n")
    }

    /** [underEachSetting]'s answer when both settings give [expected]. */
    private fun underBothSettings(expected: String): String = "off\n$expected\non\n$expected"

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

    /** The line of each run marker of `test/lines_test.exs` and what the run configuration made there runs. */
    private fun runs(root: VirtualFile): String = read {
        val producer = RunConfigurationProducer.getInstance(MixExUnitRunConfigurationProducer::class.java)

        markedLeaves(psi(root, "test/lines_test.exs")).joinToString("\n") { leaf ->
            val context = ConfigurationContext.createEmptyContextForLocation(PsiLocation(leaf))
            val configuration = producer.createConfigurationFromContext(context)?.configuration as Configuration?

            "${lineOf(leaf)} ${configuration?.programParameters}"
        }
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

    private companion object {
        /** The runs of `test/lines_test.exs`, one run marker on each line that registers a test, and the module's. */
        val REGISTERED_RUNS =
            """
            1 test/lines_test.exs
            5 test/lines_test.exs:5
            9 test/lines_test.exs:9
            10 test/lines_test.exs:10
            19 test/lines_test.exs:19
            24 test/lines_test.exs:24
            28 test/lines_test.exs:28
            32 test/lines_test.exs:32
            """.trimIndent()

        /** The runs of `test/lines_test.exs` with the setting off, one run marker on each call named as a test's. */
        val NAMED_RUNS =
            """
            1 test/lines_test.exs
            5 test/lines_test.exs:5
            9 test/lines_test.exs:9
            10 test/lines_test.exs:10
            15 test/lines_test.exs:15
            19 test/lines_test.exs:19
            32 test/lines_test.exs:32
            32 test/lines_test.exs:32
            """.trimIndent()
    }
}
