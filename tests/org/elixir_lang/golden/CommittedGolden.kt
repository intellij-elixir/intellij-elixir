package org.elixir_lang.golden

import com.intellij.openapi.util.text.StringUtil
import com.intellij.platform.testFramework.core.FileComparisonFailedError
import com.intellij.testFramework.UsefulTestCase
import com.intellij.util.diff.Diff
import org.junit.Assert
import java.io.File
import java.io.FileOutputStream

/**
 * Compares output with a committed golden file. On a difference, a unified diff is also appended to the CI step
 * summary that [STEP_SUMMARY_PROPERTY] names, so a reviewer sees what moved without opening the test log.
 */
object CommittedGolden {
    const val STEP_SUMMARY_PROPERTY = "elixir.test.stepSummary"

    private const val MAX_DIFF_LINES = 200

    /** [text] as one cell of a row: backslashes, newlines and tabs escaped. */
    fun escaped(text: String): String = text.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t")

    fun assertMatches(path: String, actual: String, regenerate: String) {
        try {
            UsefulTestCase.assertSameLinesWithFile(path, actual, false) {
                "$path differs. Review each moved line, then regenerate with $regenerate"
            }
        } catch (error: FileComparisonFailedError) {
            appendToStepSummary(
                "`$path` differs",
                path,
                error.expectedStringPresentation,
                path,
                error.actualStringPresentation,
                regenerate
            )?.let(error::addSuppressed)

            throw error
        }
    }

    /**
     * Whether the golden at [path] is checked by row, each test its share, rather than whole by one test, which also
     * writes it: it is committed and not being regenerated.
     */
    fun checkedByRow(path: String): Boolean = !UsefulTestCase.OVERWRITE_TESTDATA && File(path).isFile

    /**
     * [assertMatches] for one test's share of a golden that several tests compare: [actual] is the rows from the 0-based
     * row [start] on, each ending in a newline. A difference fails against the whole file with those rows replaced, so
     * the failure names the file and accepting it writes the file whole. The step summary is left to the caller unless
     * [summarize].
     */
    fun assertRowsMatch(path: String, start: Int, actual: String, regenerate: String, summarize: Boolean = true) {
        val committed = committed(path)
        val from = rowOffset(committed, start)
        val to = rowOffset(committed, start + StringUtil.countNewLines(actual))

        if (committed.substring(from, to) == actual) return

        val replaced = committed.replaceRange(from, to, actual)
        val message = buildString {
            append("$path differs from row ${start + 1}.")
            firstMovedRow(committed, replaced)?.let { row ->
                append(" First moved row ${row.number}: committed=[${escaped(row.committed ?: "<absent>")}]")
                append(" actual=[${escaped(row.actual ?: "<absent>")}].")
            }
            append(" Review each moved line, then regenerate with $regenerate; ")
            append("this command rewrites the whole file, not only this test's rows.")
        }
        val error = FileComparisonFailedError(
            message,
            committed,
            replaced,
            path,
        )

        if (summarize) {
            appendToStepSummary("`$path` differs from row ${start + 1}", path, committed, path, replaced, regenerate)
                ?.let(error::addSuppressed)
        }

        throw error
    }

    /**
     * The golden at [path] has one row for each of [keys], in order, each keyed by [key], and ends in a newline.
     */
    fun assertKeysMatch(path: String, keys: List<String>, regenerate: String) {
        Assert.assertEquals(
            "$path does not have one row for each key, in order. Regenerate with $regenerate",
            committed(path).split('\n').joinToString("\n") { key(it) },
            keys.joinToString("") { "$it\n" },
        )
    }

    /** [row]'s key: its text up to its first tab. */
    fun key(row: String): String = row.substringBefore('\t')

    private data class MovedRow(val number: Int, val committed: String?, val actual: String?)

    /** The first positional row that differs; a final-newline-only change has no moved row. */
    private fun firstMovedRow(committed: String, replaced: String): MovedRow? {
        val expectedRows = rowsOf(committed)
        val actualRows = rowsOf(replaced)
        val index = expectedRows.indices.firstOrNull { index ->
            index >= actualRows.size || expectedRows[index] != actualRows[index]
        } ?: expectedRows.size.takeIf { actualRows.size > expectedRows.size } ?: return null

        return MovedRow(index + 1, expectedRows.getOrNull(index), actualRows.getOrNull(index))
    }

    /** The rows of the golden at [path], without their newlines, each at the 0-based row [assertRowsMatch] counts. */
    fun rows(path: String): List<String> = rowsOf(committed(path))

    /** [text]'s rows, without their newlines. */
    fun rowsOf(text: String): List<String> = text.removeSuffix("\n").split('\n')

    /** The golden at [path]'s text, its line separators as `\n`. */
    fun committed(path: String): String = StringUtil.convertLineSeparators(File(path).readText())

    /** The offset in [text] where its 0-based row [row] starts, or its end when it has fewer rows. */
    private fun rowOffset(text: String, row: Int): Int =
        StringUtil.lineColToOffset(text, row, 0).let { if (it < 0) text.length else it }

    /**
     * Appends the diff from [expected], labelled [expectedPath], to [actual], labelled [path], to the step summary if
     * the run has one. Returns why it could not be written, for the caller to attach to its own failure.
     */
    fun appendToStepSummary(
        heading: String,
        expectedPath: String,
        expected: String,
        path: String,
        actual: String,
        regenerate: String,
    ): Throwable? =
        System.getProperty(STEP_SUMMARY_PROPERTY)?.takeIf(String::isNotBlank)?.let { stepSummary ->
            runCatching {
                val text = summary(heading, expectedPath, expected, path, actual, regenerate)
                // One write, as forks append concurrently.
                FileOutputStream(stepSummary, true).use { it.write(text.toByteArray()) }
            }.exceptionOrNull()
        }

    /** Hunks carry no context lines: each golden line identifies itself, so the cap is spent on moved lines. */
    private fun summary(
        heading: String,
        expectedPath: String,
        expected: String,
        path: String,
        actual: String,
        regenerate: String,
    ): String {
        val before = Diff.splitLines(expected)
        val after = Diff.splitLines(actual)
        val changes = Diff.buildChanges(before, after)?.toList().orEmpty()
        val removed = changes.sumOf { it.deleted }
        val added = changes.sumOf { it.inserted }
        val hunks = changes.flatMap { change ->
            buildList {
                add("@@ -${range(change.line0, change.deleted)} +${range(change.line1, change.inserted)} @@")
                before.slice(change.line0 until change.line0 + change.deleted).mapTo(this) { "-$it" }
                after.slice(change.line1 until change.line1 + change.inserted).mapTo(this) { "+$it" }
            }
        }

        return buildString {
            append("### $heading\n\n")
            append("${removed + added} lines moved: $removed removed, $added added. ")
            append("Review each moved line, then regenerate with `$regenerate`.\n\n")
            append("```diff\n--- a/$expectedPath\n+++ b/$path\n")
            hunks.take(MAX_DIFF_LINES).forEach { append(it).append('\n') }
            append("```\n")
            if (hunks.size > MAX_DIFF_LINES) {
                append("\nShowing the first $MAX_DIFF_LINES of ${hunks.size} diff lines.\n")
            }
        }
    }

    /** A unified diff's `start,count`, where an empty range starts at the line before it. */
    private fun range(start: Int, count: Int): String = "${if (count == 0) start else start + 1},$count"
}
