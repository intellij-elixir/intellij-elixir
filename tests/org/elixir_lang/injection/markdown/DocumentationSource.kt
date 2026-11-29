package org.elixir_lang.injection.markdown

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.testFramework.UsefulTestCase
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import org.intellij.plugins.markdown.lang.MarkdownLanguage

/** Whether the platform, and so its Markdown plugin, is 2026.3 or later. */
internal val isPlatform263OrLater: Boolean
    get() = ApplicationInfo.getInstance().build.baselineVersion >= 263

/** Each documentation heredoc's opening delimiter; it closes with its last three characters. */
internal val DOCUMENTATION_OPENS = listOf("\"\"\"", "'''", "~S\"\"\"", "~s\"\"\"")

/** A module whose [attribute] heredoc holds [lines], as written, closed at column [closeIndent]. */
internal fun documentationSource(
    lines: List<String>,
    closeIndent: Int,
    open: String = DOCUMENTATION_OPENS[0],
    attribute: String = "@moduledoc"
): String =
    "defmodule Doc do\n  $attribute $open\n" +
        lines.joinToString("") { "$it\n" } +
        " ".repeat(closeIndent) + open.takeLast(3) + "\n\n  def f(x), do: 1\nend\n"

/** [lines] written at [indent], but for an empty one or one that is only the caret. */
internal fun indented(lines: List<String>, indent: Int): List<String> =
    lines.map { if (it.replace("<caret>", "").isEmpty()) it else " ".repeat(indent) + it }

/**
 * Asserts that no documentation host, at closing indents 2 and 4 with each opener, has [problems]. [problems] is given
 * the closing indent, the opener and a run number to name its file by.
 */
internal fun assertNoProblemsInEveryDocumentationHost(problems: (indent: Int, open: String, run: Int) -> List<String>) {
    val all = mutableListOf<String>()
    var run = 0

    for (indent in listOf(2, 4)) {
        for (open in DOCUMENTATION_OPENS) {
            all += problems(indent, open, ++run).map { "closing indent $indent, $open: $it" }
        }
    }

    UsefulTestCase.assertEmpty(all.joinToString("\n"), all)
}

/** A `.md` file of [lines], the oracle documentation's Markdown is compared with. */
internal fun CodeInsightTestFixture.configureMarkdownOracle(lines: List<String>): PsiFile =
    configureByText("oracle.md", lines.joinToString("") { "$it\n" })

/** The language id of each document the platform keeps injected in [file], with documentation's dialect as `Markdown`. */
internal fun cachedInjectedLanguageIds(file: PsiFile): List<String> {
    val documentManager = PsiDocumentManager.getInstance(file.project)

    return InjectedLanguageManager.getInstance(file.project)
        .getCachedInjectedDocumentsInRange(file, TextRange(0, file.textLength))
        .mapNotNull { window -> documentManager.getPsiFile(window)?.language }
        .map { if (it.isKindOf(MarkdownLanguage.INSTANCE)) "Markdown" else it.id }
}
