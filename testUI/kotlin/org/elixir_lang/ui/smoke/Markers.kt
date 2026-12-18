package org.elixir_lang.ui.smoke

import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.center
import com.intellij.driver.sdk.ui.components.common.GutterUiComponent
import com.intellij.driver.sdk.ui.components.common.JEditorUiComponent
import com.intellij.driver.sdk.ui.components.common.gutter
import com.intellij.driver.sdk.ui.components.common.ideFrame
import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.code_intelligence.GestureNotStarted
import org.elixir_lang.ui.code_intelligence.Reading
import java.awt.event.KeyEvent

/** The gutter icon on [marker]'s line in [file], clicked; where the caret lands, or the chooser it opens unless [firstTaken]. */
internal fun FeatureProbes.gutterClicked(file: String, marker: String, firstTaken: Boolean = false): Reading = probe {
    val icon = gutterIcon(file, marker)
    val before = location()
    icon.click()
    landed(before, firstTaken)
}

/**
 * The gutter icon on [marker]'s line in [file]. The file's gutter is the one in the editor tabs: a run's console
 * has a gutter too.
 */
internal fun FeatureProbes.gutterIcon(file: String, marker: String): GutterUiComponent.GutterIcon {
    val line = editor(file, marker, 0).getCaretLine()
    lateinit var gutter: GutterUiComponent
    driver.ideFrame { gutter = gutter("//div[@class='EditorTabs']//div[@class='EditorGutterComponentImpl']") }
    return gutter.icons.firstOrNull { it.line == line - 1 } ?: throw GestureNotStarted("no gutter icon on line $line of $file")
}

/** The trimmed lines of [file] that carry a method separator while the box [box] on Settings > [page] is ticked. */
internal fun FeatureProbes.methodSeparators(page: List<String>, box: String, file: String): Reading = probe {
    whileTicked(page, box) {
        val editor = editor(file, "", 0)
        var lines = ""
        until {
            lines = separatedLines(editor)
            lines.isNotEmpty()
        }
        lines
    }
}

private fun FeatureProbes.separatedLines(editor: JEditorUiComponent): String {
    val document = editor.document
    val markup = driver.utility(DocumentMarkup::class).forDocument(document, driver.singleProject(), false)
    val lines = editor.text.lines()
    return markup.getAllHighlighters().filter { it.getLineSeparatorPlacement() != null }.map { it.getStartOffset() }.sorted().joinToString("\n") {
        lines[document.getLineNumber(it)].trim()
    }
}

/** [actionId] in [file], then the placeholders of its collapsed regions, one per line; every region is expanded again after. */
internal fun FeatureProbes.collapsed(file: String, actionId: String): Reading = probe {
    val editor = editor(file, "", 0)
    try {
        started(actionId, editor)
        var placeholders = ""
        until {
            placeholders = collapsedPlaceholders(editor)
            placeholders.isNotEmpty()
        }
        placeholders
    } finally {
        editor.expandAllFoldings()
    }
}

/** The placeholders of [file]'s collapsed regions as it opens, one per line. */
internal fun FeatureProbes.collapsedOnOpening(file: String): String {
    val editor = editor(file, "", 0)
    var placeholders = ""
    until {
        placeholders = collapsedPlaceholders(editor)
        placeholders.isNotEmpty()
    }
    return placeholders
}

private fun FeatureProbes.collapsedPlaceholders(editor: JEditorUiComponent): String =
    driver.withReadAction {
        driver.cast(editor.editor, FoldingEditor::class).getFoldingModel().getAllFoldRegions()
            .filter { !it.isExpanded() }.map { it.getStartOffset() to it.getPlaceholderText() }.sortedBy { it.first }.joinToString("\n") { it.second }
    }

/** The inlay hints on [marker]'s line in [file], in order, one per line. */
internal fun FeatureProbes.hints(file: String, marker: String): Reading = probe { hintsShown(file, marker) }

/** The inlay hints on [marker]'s line in [file] while the hint at [path] in Settings > Editor > Inlay Hints is ticked. */
internal fun FeatureProbes.tickedHints(path: List<String>, file: String, marker: String): Reading = probe {
    whileHintTicked(path) { hintsShown(file, marker) }
}

private fun FeatureProbes.hintsShown(file: String, marker: String): String {
    val editor = editor(file, marker, 0)
    val line = lineOf(editor, marker)
    var hints = ""
    until {
        hints = hintsIn(editor, line)
        hints.isNotEmpty()
    }
    return hints
}

/** The offsets of [marker]'s line, from its start to the line's end. */
private fun lineOf(editor: JEditorUiComponent, marker: String): IntRange {
    val text = editor.text
    val start = text.indexOf(marker)
    val end = text.indexOf('\n', start).takeIf { it >= 0 } ?: text.length
    return start..end
}

private fun hintsIn(editor: JEditorUiComponent, line: IntRange): String =
    editor.getInlayHints().filter { it.offset in line }.sortedBy { it.offset }.joinToString("\n") { it.text }

/** The inlay hint reading [hint] on [marker]'s line in [file], clicked; where the caret lands. */
internal fun FeatureProbes.hintClicked(file: String, marker: String, hint: String): Reading = probe {
    val editor = editor(file, marker, 0)
    var offset: Int? = null
    until {
        offset = editor.getInlayHints().firstOrNull { it.text == hint }?.offset
        offset != null
    }
    val at = offset ?: throw GestureNotStarted("no '$hint' hint in $file: ${hintsIn(editor, lineOf(editor, marker))}")
    // A hint past the right edge of a long line comes into view with the character after it.
    editor.moveCaretToOffset(at + 1)
    editor.scrollToCaret()
    val before = location()
    val inlay = editor.editor.getInlayModel().getInlineElementsInRange(at, at).single()
    val center = driver.withContext(OnDispatcher.EDT) { inlay.getBounds() }.center
    // Onto the hint first, as Ctrl held while the mouse crosses text hovers that text.
    editor.moveMouse(center)
    // A declarative hint navigates on Ctrl+click.
    editor.robot.pressKey(KeyEvent.VK_CONTROL)
    try {
        editor.click(center)
    } finally {
        editor.robot.releaseKey(KeyEvent.VK_CONTROL)
    }
    landed(before)
}
