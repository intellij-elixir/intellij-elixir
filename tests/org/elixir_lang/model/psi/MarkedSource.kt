package org.elixir_lang.model.psi

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.use
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import junit.framework.TestCase.assertEquals
import org.elixir_lang.code_insight.GtduNavigation
import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret
import org.elixir_lang.code_insight.gtduNavigationAtCaret
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.expander.LegSdk

private const val CARET = "<caret>"
private const val NEW_NAME = "renamed"
private val MARK = Regex("«(\\d?)([:=~]?)([^«»]+)»")

private fun unmarked(marked: String): String = MARK.replace(marked) { it.groupValues[3] }

/**
 * Source with every name of a symbol marked: `«list»`, or `«1:list»` where names of more than one symbol are. A
 * declaration the usage view leaves out is `«=list»` or `«1=list»`, and a use no gesture starts from, as in a
 * template, `«~list»` or `«1~list»`.
 */
internal class MarkedSource(marked: String) {
    class Mark(val group: String, val offset: Int, val name: String, val isDeclaration: Boolean, val hasNoTarget: Boolean)

    val text: String = unmarked(marked)

    private val marks: List<Mark> = MARK.findAll(marked).map { match ->
        val (group, separator, name) = match.destructured
        Mark(group, unmarked(marked.substring(0, match.range.first)).length, name, separator == "=", separator == "~")
    }.toList()

    fun marks(group: String): List<Mark> = marks.filter { it.group == group }.also { check(it.isNotEmpty()) { "no mark of `$group`" } }

    fun renamed(group: String): String =
        marks(group).foldRight(text) { mark, renamed -> renamed.replaceRange(mark.offset, mark.offset + mark.name.length, NEW_NAME) }
}

/** Rename from every mark of one of [groups] that has a target, or from each of [carets], writes that group's and nothing else. */
internal fun CodeInsightTestFixture.assertRenames(
    source: MarkedSource,
    vararg groups: String = arrayOf(""),
    carets: List<String> = emptyList()
) =
    assertAtEach(source.text, source.checks(groups, carets) { renamed(it).lines() }) {
        val host = InjectedLanguageManager.getInstance(project).getTopLevelFile(file).virtualFile
        renameTargetAtCaret(NEW_NAME)

        FileDocumentManager.getInstance().getDocument(host)!!.text.lines()
    }

/** The usage view from every mark of one of [groups] that has a target, or from each of [carets], lists that group's once each. */
internal fun CodeInsightTestFixture.assertUsageView(
    source: MarkedSource,
    vararg groups: String = arrayOf(""),
    carets: List<String> = emptyList()
) {
    val text = source.text

    val checks = source.checks(groups, carets) { group ->
        marks(group).filterNot { it.isDeclaration }.map { place(text, it.offset) + " " + it.name }
    }

    assertAtEach(text, checks) {
        usageViewUsagesAtCaret(project)
            .map { (file, range) -> onHost(file, range).second }
            .sortedBy { it.startOffset }
            .map { place(text, it.startOffset) + " " + it.substring(text) }
    }
}

/** Ctrl+Click at each of [carets] in [text] does nothing. */
internal fun CodeInsightTestFixture.assertNoNavigation(text: String, vararg carets: String) =
    assertAtEach(GtduNavigation.None, text, *carets) { gtduNavigationAtCaret() }

/** Go to Declaration at each of [carets] in [text] goes to [lines]. */
internal fun CodeInsightTestFixture.assertGoesTo(lines: List<String>, text: String, vararg carets: String) =
    assertAtEach(lines, text, *carets) { gotoDeclarationLinesAtCaret() }

/** Rename isn't offered at any of [carets] in [text]. */
internal fun CodeInsightTestFixture.assertNoRenameTarget(text: String, vararg carets: String) =
    assertAtEach<List<Any>>(emptyList(), text, *carets) { renameTargetsAtCaret() }

/** [answer] with the caret at each of [carets] in [text] is [expected]. */
internal fun <T> CodeInsightTestFixture.assertAtEach(expected: T, text: String, vararg carets: String, answer: () -> T) =
    assertAtEach(text, carets.map { offset(text, it) to expected }, answer)

/** Both settings of "Run the expander" at the caret of every check, so one that differs hides no other. */
private fun <T> CodeInsightTestFixture.assertAtEach(text: String, checks: List<Pair<Int, T>>, answer: () -> T) {
    val differences = mutableListOf<String>()

    Disposer.newDisposable(testRootDisposable).use { sdk ->
        LegSdk.heldUntil(module, sdk)
        eachExpanderSetting(sdk) { setting ->
            for ((caret, expected) in checks) {
                configureByText("marked.ex", StringBuilder(text).insert(caret, CARET).toString())
                val actual = runCatching(answer).getOrElse { it.toString().lines().first() }

                if (actual != expected) differences += "$setting ${place(text, caret)}: ${difference(expected, actual)}"
            }
        }
    }

    assertEquals("", differences.joinToString("\n"))
}

private fun difference(expected: Any?, actual: Any?): String =
    if (expected is List<*> && actual is List<*>) "missing ${without(expected, actual)}, unexpected ${without(actual, expected)}"
    else "expected $expected but was $actual"

/** [these] without [others], each as often as it is written there; both whole where only their order differs. */
private fun without(these: List<*>, others: List<*>): List<*> {
    val left = others.toMutableList()

    return if (these.groupingBy { it }.eachCount() == others.groupingBy { it }.eachCount()) these else these.filterNot(left::remove)
}

/** For each of [groups], what [expected] is at each of its names, or at each of [carets]. */
private fun <T> MarkedSource.checks(
    groups: Array<out String>,
    carets: List<String>,
    expected: MarkedSource.(String) -> T
): List<Pair<Int, T>> =
    groups.flatMap { group ->
        val offsets = carets.map { offset(text, it) }.ifEmpty {
            marks(group).filterNot { it.hasNoTarget }.map { it.offset + if (it.name.length > 1) 1 else 0 }
        }

        offsets.map { it to expected(group) }
    }

/** Where `<caret>` is in [caret], whose text occurs once in [text]. */
private fun offset(text: String, caret: String): Int {
    val written = caret.replace(CARET, "")
    val at = text.indexOf(written)
    check(at >= 0 && at == text.lastIndexOf(written)) { "`$written` is not once in the source" }

    return at + caret.indexOf(CARET)
}

private fun place(text: String, offset: Int): String =
    "${text.substring(0, offset).count { it == '\n' } + 1}:${offset - text.lastIndexOf('\n', offset - 1)}"
