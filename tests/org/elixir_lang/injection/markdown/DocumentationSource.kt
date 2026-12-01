package org.elixir_lang.injection.markdown

import com.intellij.application.options.CodeStyle
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.psi.util.parents
import com.intellij.testFramework.EditorTestUtil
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

internal fun stringDocumentationSource(content: String): String =
    "defmodule Doc do\n  @moduledoc \"$content\"\n\n  def f(x), do: 1\nend\n"

/** [stringDocumentationSource] with a charlist, `'...'`, for the string. */
internal fun charListDocumentationSource(content: String): String =
    "defmodule Doc do\n  @moduledoc '$content'\n\n  def f(x), do: 1\nend\n"

/** A function `f([parameters])` whose body is a heredoc opened by [open] holding [lines], closed at column [closeIndent]. */
internal fun functionHeredocSource(open: String, lines: List<String>, closeIndent: Int, parameters: String = ""): String =
    "defmodule T do\n  def f$parameters do\n    $open\"\"\"\n" +
        lines.joinToString("") { "$it\n" } +
        " ".repeat(closeIndent) + "\"\"\"\n  end\nend\n"

/** [lines] written at [indent], but for an empty one or one that is only the caret. */
internal fun indented(lines: List<String>, indent: Int): List<String> =
    lines.map { if (it.replace("<caret>", "").isEmpty()) it else " ".repeat(indent) + it }

/** [lines] at [indent] as an editor holds them: unlike a source line, one holding only the caret keeps the indent. */
internal fun indentedInEditor(lines: List<String>, indent: Int): List<String> =
    lines.map { if (it.isEmpty()) it else " ".repeat(indent) + it }

/** The elements that hold the start of [text] in [file], innermost first, below the file. */
internal fun ancestorsAt(file: PsiFile, text: String): Sequence<PsiElement> =
    file.findElementAt(file.text.indexOf(text))?.parents(withSelf = true).orEmpty().takeWhile { it !is PsiFile }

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

/** The action [textAfter] performs when it is the text typed. */
internal const val SHIFT_TAB = "Shift+Tab"

/**
 * The top-level editor's text and caret after [typed] in the file [configure] opens, wrapping at [margin] when it is
 * given.
 */
internal fun CodeInsightTestFixture.textAfter(typed: String, margin: Int? = null, configure: () -> Unit): String {
    CodeStyle.doWithTemporarySettings(project, CodeStyle.getSettings(project)) { settings ->
        if (margin != null) {
            settings.WRAP_WHEN_TYPING_REACHES_RIGHT_MARGIN = true
            settings.defaultRightMargin = margin
        }

        configure()

        if (typed == SHIFT_TAB) {
            performEditorAction(IdeActions.ACTION_EDITOR_UNINDENT_SELECTION)
        } else {
            typed.forEach { type(it) }
        }
    }

    return topLevelEditorText()
}

/** The top-level editor's text, with its caret. */
internal fun CodeInsightTestFixture.topLevelEditorText(): String =
    EditorTestUtil.getTextWithCaretsAndSelections(InjectedLanguageEditorUtil.getTopLevelEditor(editor), true, false)

/** The text and caret of a `.md` file of [lines] after [typed], wrapping at [margin] when it is given. */
internal fun CodeInsightTestFixture.textAfterInMarkdown(
    typed: String,
    lines: List<String>,
    margin: Int? = null
): String =
    textAfter(typed, margin) { configureByText("oracle.md", lines.joinToString("\n")) }

/** The language id of each document the platform keeps injected in [file], with documentation's dialect as `Markdown`. */
internal fun cachedInjectedLanguageIds(file: PsiFile): List<String> {
    val documentManager = PsiDocumentManager.getInstance(file.project)

    return InjectedLanguageManager.getInstance(file.project)
        .getCachedInjectedDocumentsInRange(file, TextRange(0, file.textLength))
        .mapNotNull { window -> documentManager.getPsiFile(window)?.language }
        .map { if (it.isKindOf(MarkdownLanguage.INSTANCE)) "Markdown" else it.id }
}
