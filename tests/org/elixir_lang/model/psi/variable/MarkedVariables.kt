package org.elixir_lang.model.psi.variable

import com.intellij.injected.editor.VirtualFileWindow
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.junit.read
import org.elixir_lang.model.psi.onHost

/** Configures [text] as [fileName] in place of the last source: a fragment injected where that had one would keep its Elixir. */
internal fun CodeInsightTestFixture.configureAfresh(fileName: String, text: String) {
    file?.virtualFile?.let { last -> WriteAction.run<Throwable> { ((last as? VirtualFileWindow)?.delegate ?: last).delete(this) } }
    configureByText(fileName, text)
}

/**
 * A source whose variables are marked with a digit each, `0` for a name that is no variable. `1!` binds and `1` reads it;
 * where a variable is bound more than once, a letter says which binding an occurrence is or reads: `1b!`, `1b`. On `0!`
 * Go To Declaration may stay. A capture's `&1` is no mark.
 */
internal class MarkedVariables(private val marked: String, private val nameOf: (Char) -> String) {
    private class Occurrence(val digit: Char, val binding: String, val binds: Boolean, val range: TextRange)

    private val occurrences = mutableListOf<Occurrence>()
    private val text = buildString {
        val rest = MARK.findAll(marked).fold(0) { from, mark ->
            append(marked, from, mark.range.first)
            val (digit, binding, binds) = mark.destructured
            val name = nameOf(digit.single())
            occurrences += Occurrence(digit.single(), binding, binds.isNotEmpty(), TextRange.from(length, name.length))
            append(name)
            mark.range.last + 1
        }
        append(marked, rest, marked.length)
    }

    /**
     * Where Go To Declaration, Find Usages and, where [renames], Rename from an occurrence in this text as [fileName]
     * answer anything but its nearest binding, and all of its variable alone.
     */
    fun mismatches(fixture: CodeInsightTestFixture, fileName: String, renames: Boolean = true): List<String> =
        occurrences.flatMapIndexed { index, occurrence ->
            fixture.configureAfresh(fileName, StringBuilder(text).insert(occurrence.range.startOffset + 1, "<caret>").toString())
            val host = InjectedLanguageManager.getInstance(fixture.project).getTopLevelFile(fixture.file).virtualFile
            val variable = occurrences.filter { it.digit == occurrence.digit && it.digit != '0' }
            val binding = variable.firstOrNull { it.binds && it.binding == occurrence.binding }

            listOfNotNull(
                mismatch("declaration", listOfNotNull(binding).map(::shown).toString()) {
                    fixture.gotoDeclarationTargetsAtCaret().orEmpty()
                        .map { target -> read { target.destination?.let { shown(host, it.containingFile, it.textRange) } ?: "?" } }
                        .filterNot { binding == null && occurrence.binds && it == shown(occurrence) }
                        .toString()
                },
                mismatch("usages", (variable - setOfNotNull(binding)).map(::shown).toString()) {
                    val targets = fixture.searchTargetsAtCaret(fixture.project)
                    if (binding == null) {
                        targets.toString()
                    } else if (targets.size != 1) {
                        "of $targets"
                    } else {
                        val usages = fixture.usageViewUsagesAtCaret(fixture.project)
                        read { usages.sortedBy { it.second.startOffset }.map { (file, range) -> shown(host, file, range) } }.toString()
                    }
                },
                if (!renames) {
                    null
                } else if (binding == null) {
                    mismatch("rename", "[]") { fixture.renameTargetsAtCaret().toString() }
                } else {
                    mismatch("rename", renamed(variable)) {
                        fixture.renameTargetAtCaret(NEW_NAME)
                        read { FileDocumentManager.getInstance().getDocument(host)!!.text }
                    }
                }
            ).map { "$fileName, from ${index + 1} of `${marked.trim()}`: $it" }
        }

    private fun mismatch(gesture: String, expected: String, ask: () -> String): String? {
        val actual = try {
            ask()
        } catch (e: AssertionError) {
            e.message.orEmpty()
        }

        return if (actual == expected) null else "$gesture\n    expected $expected\n    actual   $actual"
    }

    private fun renamed(variable: List<Occurrence>): String =
        variable.reversed().fold(text) { renamed, it -> it.range.replace(renamed, NEW_NAME) }

    /** The number of the occurrence at [range] of [file], where that is in [host], else the place itself. */
    private fun shown(host: VirtualFile, file: PsiFile, range: TextRange): String {
        val (hostFile, hostRange) = onHost(file, range)

        return occurrences.takeIf { hostFile.virtualFile == host }?.firstOrNull { it.range == hostRange }?.let(::shown)
            ?: "${hostFile.name}:$hostRange"
    }

    private fun shown(occurrence: Occurrence): String = "${occurrences.indexOf(occurrence) + 1}"

    private companion object {
        val MARK = Regex("""(?<![\w.&])([0-4])([a-z]?)(!?)(?!\w)""")
        const val NEW_NAME = "renamed"
    }
}
