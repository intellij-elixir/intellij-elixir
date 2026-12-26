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
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.expander.ExpanderSourceRows.lineOf
import org.elixir_lang.expander.LegSdkHeavyTestCase
import org.elixir_lang.expander.MixProcess
import org.elixir_lang.expander.attachSdkSources
import org.elixir_lang.expander.completionCopy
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

    /** A completion copy is written where its file is, so it registers its tests under that file's path as the file does. */
    fun testWithTheSettingOnACompletionCopyOfATestFileHasItsParts() {
        enableExpander(testRootDisposable)
        val file = psi(fixture(), "test/qualified_test.exs")
        val copy = completionCopy(file)
        val wrapped = "Wrap.check \"wrapped\""
        val parts = { of: PsiFile -> read { sourceFor(Feature.EX_UNIT_TESTS).exUnitPart(call(of, wrapped)).toString() } }

        assertEquals(parts(file), parts(copy))
        assertEquals("Test(line=5)", parts(copy))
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

    fun testWithTheSettingOnEachModuleRunMarkerRunsItsModule() {
        enableExpander(testRootDisposable)

        assertEquals(MODULE_RUNS, moduleRuns(fixture()))
    }

    fun testWithTheSettingOffEachModuleRunMarkerRunsItsModule() {
        disableExpander(testRootDisposable)

        assertEquals(MODULE_RUNS, moduleRuns(fixture()))
    }

    fun testWithTheSettingOnANestedOnlyTestModuleRunsTheFile() {
        enableExpander(testRootDisposable)

        assertEquals(
            """
            2 test/nested_test.exs
            5 test/nested_test.exs:5
            """.trimIndent(),
            runs(fixture(), "test/nested_test.exs"),
        )
    }

    fun testWithTheSettingOffAModuleWrappingOnlyATestModuleHasNoRunMarker() {
        disableExpander(testRootDisposable)

        assertEquals("test/nested_test.exs []", markers(fixture(), "test/nested_test.exs"))
    }

    fun testAModuleRunMarkerRunsInMixOnlyItsModulesTests() {
        val root = fixture()
        val mixProject = linesCopy("mix")

        val ran = underEachSetting {
            MODULE_MARKERS.joinToString("\n") { (path, line) ->
                val arguments = read { configurationAt(root, path, line).mixTestArgumentList.toList() }
                "$path:$line ${testsRunBy(mixProject, arguments)}"
            }
        }

        assertEquals(underBothSettings(MODULE_TESTS), ran)
    }

    fun testAModuleRunsByNameUnlessItOnlyWrapsATestModuleWhoseTestsAMacroWrites() {
        val root = fixture()
        val mixProject = linesCopy("mix")

        val ran = underEachSetting {
            listOf(1, 12).joinToString("\n") { line ->
                val arguments =
                    read { configurationAt(root, "test/generated_wrapper_test.exs", line).mixTestArgumentList.toList() }

                "${arguments.joinToString(" ")}: ${testsRunBy(mixProject, arguments)}"
            }
        }

        assertEquals(
            underBothSettings(
                """
                test/generated_wrapper_test.exs: beside, generated, unwrapped
                test/generated_wrapper_test.exs --only module:UnwrappedGeneratedTest: unwrapped
                """.trimIndent()
            ),
            ran,
        )
    }

    fun testAModuleRunMarkerDoesNotFindTheOldLineRun() {
        val root = fixture()

        val found = underEachSetting {
            read {
                val context = contextAt(root, "test/two_test.exs", 9)
                val configuration = producer.createConfigurationFromContext(context)!!.configuration as Configuration
                configuration.mixTestArgumentList = mutableListOf("test/two_test.exs:9")

                producer.isConfigurationFromContext(configuration, context).toString()
            }
        }

        assertEquals(underBothSettings("false"), found)
    }

    fun testARunIsFoundAgainFromItsMarker() {
        val root = fixture()

        val found = underEachSetting {
            read {
                val configuration = configurationAt(root, "test/two_test.exs", 9)

                listOf(9, 1, 12).joinToString(" ") { line ->
                    "$line:${producer.isConfigurationFromContext(configuration, contextAt(root, "test/two_test.exs", line))}"
                }
            }
        }

        assertEquals(underBothSettings("9:true 1:false 12:false"), found)
    }

    fun testADefimplHoldingTestModulesHasNoRunMarkerOnItsOwnLine() {
        val root = fixture()

        val marked = underEachSetting { markers(root, "test/pair_impl_test.exs") }

        assertEquals(underBothSettings("test/pair_impl_test.exs [8, 11, 16, 19]"), marked)
    }

    fun testAModuleWhoseBeforeCompileDefinesAModuleKeepsItsRunMarker() {
        val root = fixture()

        val ran = underEachSetting { runs(root, "test/hooked_test.exs") }

        assertEquals(underBothSettings("11 test/hooked_test.exs\n15 test/hooked_test.exs:15"), ran)
    }

    private fun fixture(): VirtualFile {
        val root = rooted(linesCopy("lines"))
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        return root
    }

    /** A new temporary directory, named from [prefix], holding a copy of [LINES]. */
    private fun linesCopy(prefix: String): File = createTempDir(prefix).also { FileUtil.copyDir(File(LINES), it) }

    /** Each of [paths] with the lines of its run markers. */
    private fun markers(root: VirtualFile, vararg paths: String): String =
        paths.joinToString("\n") { path -> "$path ${read { markedLeaves(psi(root, path)).map(::lineOf) }}" }

    /** The leaves of [file] with a run marker. */
    private fun markedLeaves(file: PsiFile): List<PsiElement> {
        val provider = ExUnitLineMarkerProvider()

        return PsiTreeUtil.collectElements(file) { it.firstChild == null }.filter { provider.getInfo(it) != null }
    }

    /** The line of each run marker of [path] and what the run configuration made there runs. */
    private fun runs(root: VirtualFile, path: String = "test/lines_test.exs"): String = read {
        markedLeaves(psi(root, path)).joinToString("\n") { leaf ->
            val configuration =
                producer.createConfigurationFromContext(contextOf(leaf))?.configuration as Configuration?

            "${lineOf(leaf)} ${configuration?.programParameters}"
        }
    }

    /** Each fixture's [runs], and the names of the configurations of two of its module markers. */
    private fun moduleRuns(root: VirtualFile): String {
        val runs = MODULE_MARKERS.map { it.first }.distinct().joinToString("\n") { "$it\n${runs(root, it)}" }
        val names = listOf("test/two_test.exs" to 9, "test/impl_test.exs" to 8).joinToString("\n") { (path, line) ->
            read { configurationAt(root, path, line).name }.replace(" ${root.name}", "")
        }

        return "$runs\n$names"
    }

    private val producer: MixExUnitRunConfigurationProducer
        get() = RunConfigurationProducer.getInstance(MixExUnitRunConfigurationProducer::class.java)

    /** The context the run marker on line [line] of [path] gives its actions. */
    private fun contextAt(root: VirtualFile, path: String, line: Int): ConfigurationContext =
        contextOf(markedLeaves(psi(root, path)).first { lineOf(it) == line })

    /** The context the run marker on [leaf] gives its actions. */
    private fun contextOf(leaf: PsiElement): ConfigurationContext =
        ConfigurationContext.createEmptyContextForLocation(PsiLocation(leaf))

    /** The run configuration made from the run marker on line [line] of [path]. */
    private fun configurationAt(root: VirtualFile, path: String, line: Int): Configuration =
        producer.createConfigurationFromContext(contextAt(root, path, line))!!.configuration as Configuration

    /** The names of the tests `mix test` with [arguments] runs in [project], sorted. */
    private fun testsRunBy(project: File, arguments: List<String>): String {
        val environment = System.getenv().filterKeys { !it.startsWith("MIX_") } + ("MIX_ENV" to "test")
        val command = buildList {
            add("test")
            addAll(arguments)
            add("--trace")
        }
        val output = MixProcess.run(project, environment, command).stdout

        return TEST_RAN.findAll(output).map { it.groupValues[1] }.sorted().joinToString(", ")
    }

    /** What [actual] gives with the setting off, then on, each under a line naming the setting. */
    private fun underEachSetting(actual: () -> String): String {
        val got = ArrayList<String>()
        eachExpanderSetting(testRootDisposable) { setting -> got += "$setting\n${actual()}" }

        return got.joinToString("\n")
    }

    /** [underEachSetting]'s answer when both settings give [expected]. */
    private fun underBothSettings(expected: String): String = "off\n$expected\non\n$expected"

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

        const val LINES = "testData/org/elixir_lang/exunit/lines"

        /** The run markers on a module in the fixtures that hold more than one test module. */
        val MODULE_MARKERS = listOf(
            "test/two_test.exs" to 1,
            "test/two_test.exs" to 9,
            "test/interleaved_test.exs" to 1,
            "test/interleaved_test.exs" to 8,
            "test/atom_test.exs" to 1,
            "test/atom_test.exs" to 9,
            "test/impl_test.exs" to 8,
            "test/impl_test.exs" to 17,
            "test/spaced_test.exs" to 1,
            "test/spaced_test.exs" to 9,
            "test/wrapper_test.exs" to 1,
            "test/wrapper_test.exs" to 2,
        )

        /** The tests `mix test` runs from each of [MODULE_MARKERS]. */
        val MODULE_TESTS =
            """
            test/two_test.exs:1 first a
            test/two_test.exs:9 second a, second b
            test/interleaved_test.exs:1 outer after, outer before
            test/interleaved_test.exs:8 inner
            test/atom_test.exs:1 atom a
            test/atom_test.exs:9 atom other
            test/impl_test.exs:8 impl inner, impl inner
            test/impl_test.exs:17 impl other
            test/spaced_test.exs:1 spaced
            test/spaced_test.exs:9 unspaced
            test/wrapper_test.exs:1 wrapped
            test/wrapper_test.exs:2 wrapped
            """.trimIndent()

        val MODULE_RUNS =
            """
            test/two_test.exs
            1 test/two_test.exs --only module:FirstTest
            4 test/two_test.exs:4
            9 test/two_test.exs --only module:SecondTest
            12 test/two_test.exs:12
            16 test/two_test.exs:16
            test/interleaved_test.exs
            1 test/interleaved_test.exs --only module:OuterTest
            4 test/interleaved_test.exs:4
            8 test/interleaved_test.exs --only module:OuterTest.InnerTest
            11 test/interleaved_test.exs:11
            16 test/interleaved_test.exs:16
            test/atom_test.exs
            1 test/atom_test.exs --only module:my_Test
            4 test/atom_test.exs:4
            9 test/atom_test.exs --only module:AtomOtherTest
            12 test/atom_test.exs:12
            test/impl_test.exs
            8 test/impl_test.exs --only module:ImplProto.Atom.InnerTest --only module:ImplProto.Integer.InnerTest
            11 test/impl_test.exs:11
            17 test/impl_test.exs --only module:ImplOtherTest
            20 test/impl_test.exs:20
            test/spaced_test.exs
            1 test/spaced_test.exs --only "module:Spaced Name Test"
            4 test/spaced_test.exs:4
            9 test/spaced_test.exs --only module:UnspacedTest
            12 test/spaced_test.exs:12
            test/wrapper_test.exs
            1 test/wrapper_test.exs
            2 test/wrapper_test.exs --only module:WrapperTest.InnerTest
            5 test/wrapper_test.exs:5
            Mix ExUnit test/two_test.exs SecondTest
            Mix ExUnit test/impl_test.exs ImplProto.Atom.InnerTest, ImplProto.Integer.InnerTest
            """.trimIndent()

        /** A test `mix test --trace` ran: one it excluded or skipped has no time. */
        val TEST_RAN = Regex("""\* (?:test )?([^\r\n]+?) \(\d+\.\d+ms\)""")
    }
}
