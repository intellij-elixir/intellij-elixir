package org.elixir_lang.ui.sdk_proof

import com.intellij.driver.client.Driver
import com.intellij.driver.client.service
import com.intellij.driver.model.OnDispatcher
import com.intellij.driver.sdk.FileEditorManager
import com.intellij.driver.sdk.singleProject
import com.intellij.driver.sdk.ui.components.UiComponent
import com.intellij.driver.sdk.ui.components.common.ideFrame
import com.intellij.driver.sdk.ui.components.elements.jBlist
import com.intellij.driver.sdk.ui.components.elements.popup
import com.intellij.driver.sdk.ui.ui
import com.intellij.driver.sdk.waitFor
import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.code_intelligence.FeatureProbes.Companion.POLL
import org.elixir_lang.ui.code_intelligence.FeatureProbes.Companion.SETTLE
import org.elixir_lang.ui.code_intelligence.FeatureProbes.Companion.WAIT
import org.elixir_lang.ui.code_intelligence.Token
import org.elixir_lang.ui.sdk_settings.appearsReading
import java.awt.event.KeyEvent
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The calls in the proof file that Go to Declaration is asked about, the caret on the name. */
internal val ENUM_MAP = Token("Enum.map", "Enum.".length)
internal val LISTS_REVERSE = Token(":lists.reverse", ":lists.".length)

/** A declaration Go to Declaration offers or opens: its file's [path], the 1-based [line] and that line's trimmed [text]. */
internal data class Target(val path: String, val line: Int, val text: String) {
    override fun toString() = "$path:$line `$text`"
}

/** What Go to Declaration did. */
internal sealed interface Went {
    /** A chooser, each entry read from its list: a [Target], or why it couldn't be read. */
    data class Chooser(val entries: List<Entry>) : Went {
        override fun toString() = entries.joinToString(prefix = "a chooser of [", postfix = "]")
    }

    /** One target, opened in the editor. */
    data class Opened(val target: Target) : Went {
        override fun toString() = target.toString()
    }

    data object Unmoved : Went {
        override fun toString() = "unmoved"
    }
}

internal sealed interface Entry {
    data class Read(val target: Target) : Entry {
        override fun toString() = target.toString()
    }

    data class Unread(val why: String) : Entry {
        override fun toString() = why
    }
}

/** The selected text editor, read on the EDT by its caller, or null when none is selected. */
private fun Driver.selectedEditor() = service<FileEditorManager>(singleProject()).getSelectedTextEditor()

/** What Go to Declaration opened, read once the caret, which moves a moment after the file opens, has settled. */
private fun Driver.opened(): Went.Opened {
    Thread.sleep(SETTLE.inWholeMilliseconds)
    val target = withContext(OnDispatcher.EDT) {
        val editor = selectedEditor() ?: return@withContext null
        val line = editor.getCaretModel().getLogicalPosition().getLine()
        Target(editor.getVirtualFile().getPath(), line + 1, editor.getDocument().lineText(line))
    }
    return Went.Opened(checkNotNull(target) { "the editor Go to Declaration opened is gone" })
}

/** The selected text editor's file and its caret's 0-based line, without the document's text, or null when none is selected. */
internal fun Driver.caret(): Pair<String, Int>? = withContext(OnDispatcher.EDT) {
    val editor = selectedEditor() ?: return@withContext null
    editor.getVirtualFile().getPath() to editor.getCaretModel().getLogicalPosition().getLine()
}

private fun com.intellij.driver.sdk.Document.lineText(line: Int): String =
    getText().substring(getLineStartOffset(line), getLineEndOffset(line)).trim()

private fun Driver.escape() = runCatching { ideFrame { keyboard { key(KeyEvent.VK_ESCAPE) } } }

/**
 * The proof file at [proof], from the project's folder, opened, the caret put on [call], Go to Declaration started by the
 * shortcut `FeatureProbes` gives it, and what it did. A chooser's entries are read only when [readEntries].
 */
internal fun Driver.goToDeclaration(proof: String, call: Token, readEntries: Boolean = true): Went {
    val probes = FeatureProbes(this)
    val editor = probes.editor(proof, call.marker, call.inset)
    val before = caret()
    probes.started("GotoDeclaration", editor)
    val popup = ui.popup()
    var chooser = false
    val happened = appearsReading("Go to Declaration's effect", WAIT, POLL) {
        chooser = popup.present()
        chooser || caret() != before
    }
    return when {
        chooser -> Went.Chooser(if (readEntries) entries(popup) else emptyList())
        happened -> opened()
        else -> Went.Unmoved
    }
}

/** The chooser's entries; its list's model fills in batches, so it is read once its size has held for 300 ms. */
private fun Driver.entries(popup: UiComponent): List<Entry> {
    val model = cast(popup.jBlist().component, JListRef::class).getModel()
    var size = -1
    waitFor("the chooser to fill", 15.seconds, 300.milliseconds) {
        val now = model.getSize()
        (now == size && size > 0).also { size = now }
    }
    return withReadAction { (0 until size).map { index -> entry(model.getElementAt(index), index) } }
}

/** The target of the chooser's [element], through the requestor's navigation request. */
private fun Driver.entry(element: ObjectRef, index: Int): Entry {
    val request = runCatching { cast(element, LazyTargetRef::class).getRequestor().navigationRequest() }
        .getOrElse { return Entry.Unread("entry $index is a ${element.getClass().getName()}, not a LazyTargetWithPresentation") }
        ?: return Entry.Unread("entry $index (${element.getClass().getName()}) has no navigation request")
    val requestKind = request.getClass().getName()
    if (!requestKind.endsWith("SourceNavigationRequest")) return Entry.Unread("entry $index's request is a $requestKind, not a SourceNavigationRequest")
    val source = cast(request, SourceNavigationRequestRef::class)
    val marker = source.getOffsetMarker() ?: return Entry.Unread("entry $index's request has no offset marker")
    val document = marker.getDocument()
    val line = document.getLineNumber(marker.getStartOffset())
    return Entry.Read(Target(source.getFile().getPath(), line + 1, document.lineText(line)))
}

/**
 * The chooser reopened, its first entry chosen by keyboard, and what that opened, which is read from the editor the way a
 * user sees it.
 */
internal fun Driver.chooseFirst(proof: String, call: Token): Went {
    escape()
    val again = goToDeclaration(proof, call, readEntries = false)
    if (again !is Went.Chooser) return again
    val before = caret()
    ui.popup().jBlist().keyboard { key(KeyEvent.VK_ENTER) }
    return if (appearsReading("the first entry to open", WAIT, POLL) { caret() != before }) opened() else Went.Unmoved
}
