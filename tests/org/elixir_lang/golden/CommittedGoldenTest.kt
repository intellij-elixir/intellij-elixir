package org.elixir_lang.golden

import com.intellij.platform.testFramework.core.FileComparisonFailedError
import com.intellij.testFramework.UsefulTestCase
import com.intellij.util.SystemProperties
import org.elixir_lang.junit.UnitTestCase
import org.junit.Assert
import org.junit.ComparisonFailure
import java.io.File
import kotlin.io.path.createTempDirectory

class CommittedGoldenTest : UnitTestCase() {
    private lateinit var directory: File
    private lateinit var golden: File
    private lateinit var summary: File
    private var savedSummary: String? = null

    override fun setUp() {
        super.setUp()
        directory = createTempDirectory("committed-golden").toFile()
        golden = File(directory, "golden.txt")
        summary = File(directory, "summary.md")
        savedSummary = SystemProperties.setProperty(CommittedGolden.STEP_SUMMARY_PROPERTY, summary.path)
    }

    override fun tearDown() {
        try {
            SystemProperties.setProperty(CommittedGolden.STEP_SUMMARY_PROPERTY, savedSummary)
            directory.deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    // Under -PoverwriteTestData=true the platform rewrites each golden before comparing, so nothing can mismatch.
    override fun runTest() {
        if (!UsefulTestCase.OVERWRITE_TESTDATA) super.runTest()
    }

    fun testMatchPassesAndWritesNothing() {
        golden.writeText("a\nb\n")

        CommittedGolden.assertMatches(golden.path, "a\nb\n", REGENERATE)

        assertFalse(summary.exists())
    }

    fun testMismatchFailsWithTheRegenerateCommand() {
        golden.writeText("a\nb\n")

        val error = mismatch("a\nB\n")

        assertEquals("a\nb\n", error.expectedStringPresentation)
        assertEquals("a\nB\n", error.actualStringPresentation)
        assertTrue(error.message, error.message!!.contains(REGENERATE))
    }

    fun testMismatchAppendsTheDiffAndCountToTheStepSummary() {
        golden.writeText("a\nb\nc\nd\n")
        summary.writeText("Running tests in 2 fork(s)\n")

        mismatch("a\nB\nc\nd\ne\n")

        assertEquals(
            """
            |Running tests in 2 fork(s)
            |### `${golden.path}` differs
            |
            |3 lines moved: 1 removed, 2 added. Review each moved line, then regenerate with `$REGENERATE`.
            |
            |```diff
            |--- a/${golden.path}
            |+++ b/${golden.path}
            |@@ -2,1 +2,1 @@
            |-b
            |+B
            |@@ -4,0 +5,1 @@
            |+e
            |```
            |
            """.trimMargin(),
            summary.readText()
        )
    }

    fun testLongDiffIsCappedButCountsEveryMovedLine() {
        golden.writeText((1..300).joinToString("") { "old $it\n" })

        mismatch((1..300).joinToString("") { "new $it\n" })

        assertTrue("No step summary was written", summary.isFile)
        val text = summary.readText()
        assertTrue(text, text.contains("600 lines moved: 300 removed, 300 added."))
        assertTrue(text, text.contains("Showing the first 200 of 601 diff lines."))
        val shown = text.substringAfter("```diff\n").substringBefore("```").lines().dropLast(1)
        assertEquals(2 + 200, shown.size)
        assertEquals("-old 199", shown.last())
    }

    fun testMismatchWithoutAStepSummaryStillFails() {
        System.clearProperty(CommittedGolden.STEP_SUMMARY_PROPERTY)
        golden.writeText("a\n")

        mismatch("b\n")
    }

    fun testUnwritableStepSummaryDoesNotHideTheMismatch() {
        summary.mkdir()
        golden.writeText("a\n")

        val error = mismatch("b\n")

        assertEquals(1, error.suppressed.size)
    }

    fun testRowsMatchPassesAndWritesNothing() {
        golden.writeText("a\nb\nc\n")

        CommittedGolden.assertRowsMatch(golden.path, 1, "b\n", REGENERATE)

        assertFalse(summary.exists())
    }

    fun testRowsMismatchFailsAgainstTheWholeFile() {
        golden.writeText("a\nb\nc\n")

        val error = rowsMismatch("B\n")

        assertEquals("a\nb\nc\n", error.expectedStringPresentation)
        assertEquals("a\nB\nc\n", error.actualStringPresentation)
        assertEquals(golden.path, error.filePath)
        assertTrue(error.message, error.message!!.contains(REGENERATE))
    }

    fun testRowsMismatchNamesTheFirstMovedRow() {
        golden.writeText("a\t1\nb\t2\nc\t3\nd\t4\n")

        val error = rowsMismatch("b\t2\nc\tX\nd\tY\n")

        assertEquals(
            "${golden.path} differs from row 2; first moved row 3, expected `c\t3`, actual `c\tX`. " +
                "Review each moved line, then regenerate the whole file with $REGENERATE",
            error.message
        )
    }

    fun testRowsWithoutTheFileFinalNewlineDiffer() {
        golden.writeText("a\nb")

        val error = rowsMismatch("b\n")

        assertEquals("a\nb", error.expectedStringPresentation)
        assertEquals("a\nb\n", error.actualStringPresentation)
        assertEquals(
            "${golden.path} differs from row 2. Review each moved line, then regenerate the whole file with $REGENERATE",
            error.message
        )
    }

    fun testRowsPastTheFileEndDiffer() {
        golden.writeText("a\n")

        val error = rowsMismatch("b\n")

        assertEquals("a\nb\n", error.actualStringPresentation)
        assertTrue(error.message, error.message!!.contains("first moved row 2, expected `(none)`, actual `b`"))
    }

    fun testRowsMismatchAppendsTheMovedRowsToTheStepSummary() {
        golden.writeText("a\nb\nc\n")

        rowsMismatch("B\n")

        val text = summary.readText()
        assertTrue(text, text.startsWith("### `${golden.path}` differs from row 2\n"))
        assertTrue(text, text.contains("@@ -2,1 +2,1 @@\n-b\n+B\n```"))
    }

    fun testRowsMismatchLeavesTheStepSummaryToACallerThatSummarizesItself() {
        golden.writeText("a\nb\n")

        rowsMismatch("A\n", start = 0, summarize = false)

        assertFalse(summary.exists())
    }

    fun testEachRowIsAtTheIndexItsRowsAreComparedAt() {
        golden.writeText("a\t1\n\nb\t2\n")

        val rows = CommittedGolden.rows(golden.path)

        assertEquals(listOf("a\t1", "", "b\t2"), rows)
        rows.forEachIndexed { index, row -> CommittedGolden.assertRowsMatch(golden.path, index, "$row\n", REGENERATE) }
    }

    fun testKeysMatchPasses() {
        golden.writeText("a\t1\nb\t2\n")

        CommittedGolden.assertKeysMatch(golden.path, listOf("a", "b"), REGENERATE)
    }

    fun testKeysWithoutTheFileFinalNewlineDiffer() {
        golden.writeText("a\t1\nb\t2")

        keysMismatch(AssertionError::class.java)
    }

    fun testEscapedTextIsOneCell() {
        assertEquals("a\\\\n\\tb\\nc", CommittedGolden.escaped("a\\n\tb\nc"))
    }

    /** As in the other checks, the committed file is the expected side of the diff. */
    fun testKeysOfTheCommittedFileAreExpected() {
        golden.writeText("a\t1\nc\t2\n")

        val error = keysMismatch(ComparisonFailure::class.java)

        assertEquals("a\nc\n", error.expected)
        assertEquals("a\nb\n", error.actual)
    }

    /** The [type] of failure checking the golden's keys against `a` and `b` throws. */
    private fun <T : Throwable> keysMismatch(type: Class<T>): T =
        Assert.assertThrows(type) { CommittedGolden.assertKeysMatch(golden.path, listOf("a", "b"), REGENERATE) }

    /** The failure comparing [actual] with the golden from its row [start]. */
    private fun rowsMismatch(actual: String, start: Int = 1, summarize: Boolean = true): FileComparisonFailedError =
        Assert.assertThrows(FileComparisonFailedError::class.java) {
            CommittedGolden.assertRowsMatch(golden.path, start, actual, REGENERATE, summarize)
        }

    private fun mismatch(actual: String): FileComparisonFailedError =
        Assert.assertThrows(FileComparisonFailedError::class.java) {
            CommittedGolden.assertMatches(golden.path, actual, REGENERATE)
        }

    companion object {
        private const val REGENERATE = "./gradlew test --tests Example -PoverwriteTestData=true"
    }
}
