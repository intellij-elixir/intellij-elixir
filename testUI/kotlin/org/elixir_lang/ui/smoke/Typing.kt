package org.elixir_lang.ui.smoke

import com.intellij.driver.sdk.ui.components.common.JEditorUiComponent
import com.intellij.driver.sdk.getHighlights
import com.intellij.driver.sdk.ui.components.common.ideFrame
import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.code_intelligence.FeatureProbes.Companion.UNMOVED
import org.elixir_lang.ui.code_intelligence.GestureNotStarted
import org.elixir_lang.ui.code_intelligence.Reading
import org.elixir_lang.ui.framework.core.clickPopupRow
import java.awt.event.KeyEvent

/** [edit] on [file]'s editor with the caret at [marker] plus [inset]; the document's text is put back after. */
private fun FeatureProbes.edited(file: String, marker: String, inset: Int, edit: (JEditorUiComponent) -> String): Reading = probe {
    val editor = editor(file, marker, inset)
    val original = editor.text
    try {
        edit(editor)
    } finally {
        editor.text = original
    }
}

/** The caret's line, as the document holds it, with `<caret>` where the caret is. */
private fun FeatureProbes.caretLine(editor: JEditorUiComponent): String {
    val text = editor.text
    val caret = driver.withReadAction { editor.editor.getCaretModel().getOffset() }
    val start = text.lastIndexOf('\n', caret - 1) + 1
    val end = text.indexOf('\n', caret).takeIf { it >= 0 } ?: text.length
    return text.substring(start, caret) + "<caret>" + text.substring(caret, end)
}

/** [actionId] at [marker] plus [inset] in [file]; the line that held the caret, after. */
internal fun FeatureProbes.lineAfter(file: String, marker: String, inset: Int, actionId: String): Reading = edited(file, marker, inset) { editor ->
    val line = editor.getCaretLine() - 1
    val before = editor.text.lines()[line]
    started(actionId, editor)
    until { editor.text.lines()[line] != before }
    editor.text.lines()[line]
}

/** [actionId] at [marker] plus [inset] in [file]; where the caret lands, with its line number. */
internal fun FeatureProbes.caretMovedBy(file: String, marker: String, inset: Int, actionId: String): Reading = probe {
    val editor = editor(file, marker, inset)
    val before = location()
    started(actionId, editor)
    until { location() != before }
    val landed = movedFrom(before)
    if (landed == UNMOVED) return@probe landed
    val (path, line) = landed.split(": ", limit = 2)
    "$path:${editor.getCaretLine()}: $line"
}

/** Reformat Code on [file]; its text after. The formatting service runs outside the action, so the change comes later. */
internal fun FeatureProbes.reformatted(file: String): Reading = edited(file, "", 0) { editor ->
    val before = editor.text
    started("ReformatCode", editor)
    until(RUN) { editor.text != before }
    editor.text
}

/** [typed] at the start of the empty line after [marker] in [file]; the caret's line after. */
internal fun FeatureProbes.typedLine(file: String, marker: String, typed: String): Reading = edited(file, marker, marker.length) { editor ->
    type(editor, typed)
    var line = ""
    until {
        line = caretLine(editor)
        line.trim() != "<caret>"
    }
    line
}

/**
 * [typed] on the empty line after [marker] in [file], then Show Intention Actions and the action named [action] taken;
 * the caret's line after.
 */
internal fun FeatureProbes.quickFixed(file: String, marker: String, typed: String, action: String): Reading =
    edited(file, marker, marker.length) { editor ->
        type(editor, typed)
        // Alt+Enter once the typed text is underlined, as the daemon's pass over the edit may not have started yet.
        var highlights = emptyList<String>()
        val underlined = until {
            // The daemon replaces an info between the list and its text, which then throws and would end the wait.
            highlights = driver.getHighlights(editor.document).mapNotNull { runCatching { it.getText() }.getOrNull() }
            highlights.any { it.isNotEmpty() && it in typed }
        }
        if (!underlined) throw GestureNotStarted("nothing in '$typed' was highlighted: $highlights")
        driver.ideFrame { clickPopupRow("the intention '$action'", { it == action }) { started("ShowIntentionActions", editor) } }
        until { typed !in editor.text }
        caretLine(editor)
    }

/**
 * [abbreviation] typed on the empty line after [marker] in [file], expanded with Tab, [name] typed into its first
 * variable and the template left with Escape; the lines it wrote, trimmed.
 */
internal fun FeatureProbes.liveTemplate(file: String, marker: String, abbreviation: String, name: String): Reading =
    edited(file, marker, marker.length) { editor ->
        val before = editor.text.lines().size
        type(editor, abbreviation)
        editor.keyboard {
            key(KeyEvent.VK_TAB)
            typeText(name)
            key(KeyEvent.VK_ESCAPE)
        }
        until { editor.text.lines().size > before }
        val lines = editor.text.lines()
        val first = lines.indexOfFirst { it.trim().startsWith("$abbreviation $name") }
        if (first < 0) "no '$abbreviation $name' line: ${caretLine(editor)}" else lines.subList(first, first + 3).joinToString("\n") { it.trim() }
    }
