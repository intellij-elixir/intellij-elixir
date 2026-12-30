package org.elixir_lang.injection.markdown

import com.intellij.application.options.CodeStyle
import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.codeInsight.editorActions.SmartBackspaceMode
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.editor.LogicalPosition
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
import org.intellij.plugins.markdown.settings.MarkdownCodeInsightSettings

/** Whether the platform, and so its Markdown plugin, is 2026.3 or later. */
internal val isPlatform263OrLater: Boolean
    get() = ApplicationInfo.getInstance().build.baselineVersion >= 263

/** Runs [test] with Unindent on Backspace set to [mode]. */
internal fun withBackspaceMode(mode: SmartBackspaceMode, test: () -> Unit) {
    val settings = CodeInsightSettings.getInstance()
    // `CodeInsightSettings.runWithTemporarySettings` leaves the Backspace mode changed when it began at the default
    val before = settings.backspaceMode

    settings.backspaceMode = mode

    try {
        test()
    } finally {
        settings.backspaceMode = before
    }
}

/** When a row is compared with the `.md` file instead of its pinned text. */
internal enum class AsMarkdown {
    NEVER, ALWAYS, BEFORE_263, FROM_263;

    val applies: Boolean
        get() = when (this) {
            NEVER -> false
            ALWAYS -> true
            BEFORE_263 -> !isPlatform263OrLater
            FROM_263 -> isPlatform263OrLater
        }
}

/** The closing indents a documentation heredoc is tested at. */
internal val CLOSINGS = listOf(2, 4)

/** [CLOSINGS] and closing indent 0, where nothing is stripped. */
internal val CLOSING_INDENTS = listOf(0) + CLOSINGS

/** [CLOSING_INDENTS] and closing indent 1. */
internal val CLOSING_INDENTS_AND_1 = listOf(0, 1) + CLOSINGS

/** [text] with its spaces as dots, so a failure shows its indents. */
internal fun dots(text: String): String = text.replace(' ', '.')

/** Adds a problem named [name] where [actual] is not [wanted]. */
internal fun MutableList<String>.compare(name: String, wanted: String, actual: String) {
    if (actual != wanted) add("$name: got:\n${dots(actual)}\nwanted:\n${dots(wanted)}")
}

/** Asserts that [rows] adds no problem. */
internal fun assertNoProblems(rows: MutableList<String>.() -> Unit) {
    val problems = mutableListOf<String>().apply(rows)

    UsefulTestCase.assertEmpty(problems.joinToString("\n"), problems)
}

/** Runs [test] with Markdown's own settings as given, and resets them after. */
@Suppress("UnstableApiUsage") // Markdown's own settings, which the tests vary
internal fun withMarkdownSettings(
    smartEnter: Boolean = true,
    adjustIndentation: Boolean = true,
    renumberLists: Boolean = false,
    test: () -> Unit
) {
    val settings = MarkdownCodeInsightSettings.getInstance()

    settings.state.smartEnterAndBackspace = smartEnter
    settings.state.adjustListIndentation = adjustIndentation
    settings.state.renumberListsOnType = renumberLists

    try {
        test()
    } finally {
        settings.reset()
    }
}

/** Performs the action [actionId] on the top-level editor, as the host editor's own gesture. */
internal fun CodeInsightTestFixture.performOnHost(actionId: String) {
    EditorTestUtil.executeAction(InjectedLanguageEditorUtil.getTopLevelEditor(editor), actionId, true)
}

/** Where a gesture is performed: on the fixture's editor, which is injected where the caret is, or on the host. */
internal enum class Path { INJECTED, HOST }

/** Performs the action [actionId] on [path]'s editor. */
internal fun CodeInsightTestFixture.perform(path: Path, actionId: String) = when (path) {
    Path.INJECTED -> performEditorAction(actionId)
    Path.HOST -> performOnHost(actionId)
}

private var atColumnFiles = 0

/**
 * Asserts that [actionId] on [lines], with the caret placed [column] columns right of the closing indent on its line,
 * past the line's end or inside a tab, gives what a `.md` file does at each of [closings], with the caret line of the
 * source as [indent] writes it, on both paths.
 */
internal fun CodeInsightTestFixture.assertAtColumn(
    lines: List<String>,
    column: Int,
    actionId: String,
    indent: (List<String>, Int) -> List<String> = ::indented,
    closings: List<Int> = CLOSING_INDENTS_AND_1
) = assertNoProblems {
    val (markdown, markdownColumn) = afterAtColumn(null, lines.joinToString("\n"), 0, column, actionId)

    for (path in Path.entries) {
        for (closing in closings) {
            val source = documentationSource(indent(lines, closing), closing)
            val (actual, actualColumn) = afterAtColumn(path, source, closing, column, actionId)
            val wanted = documentationSource(indentedInEditor(markdown.split("\n"), closing), closing)

            compare(
                "$path, closing indent $closing",
                "$wanted\ncaret at column $markdownColumn",
                "$actual\ncaret at column $actualColumn"
            )
        }
    }
}

/**
 * The host's text and the caret's column right of [closing] after [actionId] on [path], or in a `.md` file's own editor
 * where it is `null`, in [source], with virtual space after the end of line and caret placement inside tabs on, and the
 * caret placed [column] columns right of [closing] on its line. The text cannot show a caret past its line's end or
 * inside a tab.
 */
private fun CodeInsightTestFixture.afterAtColumn(
    path: Path?,
    source: String,
    closing: Int,
    column: Int,
    actionId: String
): Pair<String, Int> {
    configureByText("at_column${++atColumnFiles}.${if (path == null) "md" else "ex"}", source)

    val host = InjectedLanguageEditorUtil.getTopLevelEditor(editor)

    host.settings.isVirtualSpace = true
    host.settings.isCaretInsideTabs = true
    host.caretModel.moveToLogicalPosition(LogicalPosition(host.caretModel.logicalPosition.line, closing + column))

    perform(path ?: Path.INJECTED, actionId)

    return topLevelEditorText() to host.caretModel.logicalPosition.column - closing
}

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

/** A [documentationSource] attribute: `@doc` under a `# language=eex` comment, which makes it an EEx template. */
internal const val COMMENTED_DOC = "# language=eex\n  @doc"

internal fun stringDocumentationSource(content: String): String =
    "defmodule Doc do\n  @moduledoc \"$content\"\n\n  def f(x), do: 1\nend\n"

/** [stringDocumentationSource] with a charlist, `'...'`, for the string. */
internal fun charListDocumentationSource(content: String): String =
    "defmodule Doc do\n  @moduledoc '$content'\n\n  def f(x), do: 1\nend\n"

/**
 * A function `f([parameters])` whose body is a heredoc opened by [open] and [quotes] holding [lines], closed at column
 * [closeIndent].
 */
internal fun functionHeredocSource(
    open: String,
    lines: List<String>,
    closeIndent: Int,
    parameters: String = "",
    quotes: String = "\"\"\""
): String =
    "defmodule T do\n  def f$parameters do\n    $open$quotes\n" +
        lines.joinToString("") { "$it\n" } +
        " ".repeat(closeIndent) + "$quotes\n  end\nend\n"

/** [lines] written at [indent], but for an empty one or one that is only the caret. */
internal fun indented(lines: List<String>, indent: Int): List<String> =
    lines.map { if (it.replace("<caret>", "").isEmpty()) it else " ".repeat(indent) + it }

/** [lines] at [indent] as an editor holds them: unlike a source line, one holding only the caret keeps the indent. */
internal fun indentedInEditor(lines: List<String>, indent: Int): List<String> =
    lines.map { if (it.isEmpty()) it else " ".repeat(indent) + it }

/**
 * Adds a problem named [name] for each documentation line of [source], a heredoc closed at column [closing], that holds
 * text or the caret left of it.
 */
internal fun MutableList<String>.addLinesLeftOfClosing(name: String, source: String, closing: Int) {
    val lines = source.split("\n")
    val opener = lines.indexOfFirst { it.replace("<caret>", "").endsWith("\"\"\"") }
    val closer = lines.indexOfLast { it == " ".repeat(closing) + "\"\"\"" }

    lines.subList(opener + 1, closer)
        .filter { line ->
            val text = line.replace("<caret>", "x")

            text.isNotBlank() && text.indexOfFirst { it != ' ' } < closing
        }
        .mapTo(this) { "$name: left of the closing indent: ${dots(it)}" }
}

/** The elements that hold the start of [text] in [file], innermost first, below the file. */
internal fun ancestorsAt(file: PsiFile, text: String): Sequence<PsiElement> =
    file.findElementAt(file.text.indexOf(text))?.parents(withSelf = true).orEmpty().takeWhile { it !is PsiFile }

/**
 * Asserts that no documentation host, at each of [closings] with each opener, has [problems]. [problems] is given the
 * closing indent, the opener and a run number to name its file by.
 */
internal fun assertNoProblemsInEveryDocumentationHost(
    closings: List<Int> = CLOSINGS,
    problems: (indent: Int, open: String, run: Int) -> List<String>
) =
    assertNoProblems {
        var run = 0

        for (indent in closings) {
            for (open in DOCUMENTATION_OPENS) {
                problems(indent, open, ++run).mapTo(this) { "closing indent $indent, $open: $it" }
            }
        }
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
internal fun CodeInsightTestFixture.textAfter(typed: String, margin: Int? = null, configure: () -> Unit): String =
    withWrapMargin(margin) {
        configure()

        if (typed == SHIFT_TAB) {
            performEditorAction(IdeActions.ACTION_EDITOR_UNINDENT_SELECTION)
        } else {
            typed.forEach { type(it) }
        }

        topLevelEditorText()
    }

/** What [text] returns with auto-wrap on at [margin], when it is given. */
internal fun CodeInsightTestFixture.withWrapMargin(margin: Int?, text: () -> String): String {
    var result = ""

    CodeStyle.doWithTemporarySettings(project, CodeStyle.getSettings(project)) { settings ->
        if (margin != null) {
            settings.WRAP_WHEN_TYPING_REACHES_RIGHT_MARGIN = true
            settings.defaultRightMargin = margin
        }

        result = text()
    }

    return result
}

/** The top-level editor's text, with its caret and, when [selections], its selection. */
internal fun CodeInsightTestFixture.topLevelEditorText(selections: Boolean = false): String =
    EditorTestUtil.getTextWithCaretsAndSelections(InjectedLanguageEditorUtil.getTopLevelEditor(editor), true, selections)

/** The text and caret of a `.md` file of [lines] after [typed]. */
internal fun CodeInsightTestFixture.textAfterInMarkdown(typed: String, lines: List<String>): String =
    textAfter(typed) { configureByText("oracle.md", lines.joinToString("\n")) }

/** The language id of each document the platform keeps injected in [file], with documentation's dialect as `Markdown`. */
internal fun cachedInjectedLanguageIds(file: PsiFile): List<String> {
    val documentManager = PsiDocumentManager.getInstance(file.project)

    return InjectedLanguageManager.getInstance(file.project)
        .getCachedInjectedDocumentsInRange(file, TextRange(0, file.textLength))
        .mapNotNull { window -> documentManager.getPsiFile(window)?.language }
        .map { if (it.isKindOf(MarkdownLanguage.INSTANCE)) "Markdown" else it.id }
}
