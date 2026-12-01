package org.elixir_lang.injection.markdown

import com.intellij.application.options.CodeStyle
import com.intellij.codeInsight.folding.CodeFoldingManager
import com.intellij.injected.editor.DocumentWindow
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.diagnostic.ControlFlowException
import com.intellij.openapi.editor.ex.util.EditorUtil
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.psi.util.parents
import com.intellij.psi.util.siblings
import com.intellij.testFramework.EditorTestUtil.CARET_TAG
import com.intellij.util.DocumentUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.elixir_surface.LegManifest
import org.elixir_lang.golden.CommittedGolden
import org.elixir_lang.golden.CommittedGolden.escaped
import org.intellij.plugins.markdown.lang.MarkdownElementTypes
import org.intellij.plugins.markdown.lang.MarkdownLanguage
import org.intellij.plugins.markdown.settings.MarkdownCodeInsightSettings

/**
 * Compares what documentation's Markdown answers with what a `.md` file of the documentation's value answers, for every
 * construct, host, position and interpolation, and after each editing gesture, and records each case, agreeing or not,
 * in the platform major's committed golden. No row is consulted: a disagreement is a row like any other, reviewed when
 * it moves.
 *
 * The cases are split over [SHARDS] classes, each a contiguous run of the golden's rows, so test JVMs share them evenly.
 * Shard 0 also checks that the golden has a row for each case. Where there is no golden, or it is being regenerated,
 * shard 0 checks it whole instead, and so writes all of it.
 */
abstract class DocumentationMarkdownDifferentialTestCase(private val shard: Int) : PlatformTestCase() {
    /** The `.md` side's static answers, by the documentation's value as Elixir reads it and its line count. */
    private val markdownStatics = HashMap<Pair<String, Int>, Static>()

    /** The `.md` side's editing answers, by value, gesture and setting. */
    private val markdownEdits = HashMap<Triple<String, Gesture, Setting>, String>()

    fun testAgreement() {
        val cases = CONSTRUCTS.flatMap { staticCases(it) + editingCases(it) }.sortedBy { it.key }
        val path = LegManifest.path(ROOT, major, GOLDEN)

        fun rows(cases: List<Case>) = cases.joinToString("") { "${it.line()}\n" }

        if (!CommittedGolden.checkedByRow(path)) {
            if (shard == 0) LegManifest.assertMatchesFile(ROOT, major, GOLDEN, rows(cases), regenerate)
            return
        }

        if (shard == 0) CommittedGolden.assertKeysMatch(path, cases.map { it.key }, regenerate)

        val start = shard * cases.size / SHARDS
        val end = (shard + 1) * cases.size / SHARDS

        CommittedGolden.assertRowsMatch(path, start, rows(cases.subList(start, end)), regenerate)
    }

    /** One row of the golden: its [key], and the work that gives its [answers]. */
    private class Case(val key: String, val answers: () -> String) {
        fun line() = "$key\t${answers()}"
    }

    private fun key(construct: Construct, host: Host, position: Position, interpolation: Interpolation) =
        "${construct.name}/${host.key}/${host.indentKey}/${position.key}/${interpolation.key}"

    /**
     * One side's static answers: its whole [tree], each line's element [types], its [code] lines, its [folds], the lines
     * Elixir [owned], and what was [logged] on the way.
     */
    private data class Static(
        val tree: String,
        val types: List<String>,
        val code: String,
        val folds: String,
        val owned: Set<Int> = emptySet(),
        val logged: String = "",
    )

    private fun staticCases(construct: Construct): List<Case> {
        fun cases(host: Host, position: Position, documentation: List<String>) =
            Interpolation.of(host, position).map { interpolation ->
                val lines = interpolation.into(documentation, position)

                Case(key(construct, host, position, interpolation)) { staticAnswers(host, lines) }
            }

        return STATIC_HOSTS.flatMap { host -> Position.entries.flatMap { cases(host, it, it.documentation(construct)) } } +
            cases(ONE_LINE, Position.FIRST, construct.lines.take(1))
    }

    private fun staticAnswers(host: Host, lines: List<String>): String {
        val body = host.body(lines)
        val value = host.valueText(body)
        val markdown = markdownStatics.getOrPut(value to body.size) { markdownStatic(value, body.size) }
        val documentation = documentationStatic(host, body)

        // Markdown is given only the indent, any prompt and the newline of a line Elixir owns
        fun tree(side: Static) = if (documentation.owned.isEmpty()) {
            side.tree
        } else {
            side.types.withIndex().filter { it.index !in documentation.owned }.joinToString("\n") { "${it.index} ${it.value}" }
        } + side.logged

        return listOf(
            field("tree", tree(documentation), tree(markdown)),
            field("code", documentation.code, markdown.code),
            field("folds", documentation.folds, markdown.folds),
        ).joinToString("\t")
    }

    /** The `.md` side's answers for a file of [value], the documentation's [lines] lines as Elixir reads them. */
    private fun markdownStatic(value: String, lines: Int): Static = loggedStatic {
        val file = myFixture.configureByText(fileName("md"), value)
        val text = file.text
        val starts = (0 until lines).map { textStart(text, StringUtil.lineColToOffset(text, it, 0)) }
        val code = starts.joinToString("") { offset ->
            if (ancestors(file, offset).any { it.node.elementType == MarkdownElementTypes.CODE_BLOCK }) "C" else "-"
        }
        val tree = tree(file) { leaf, _ -> leaf.text }
        val types = starts.map { types(file, it) }
        myFixture.doHighlighting()

        Static(tree, types, code, folds(window = null, indent = 0))
    }

    private fun documentationStatic(host: Host, body: List<String>): Static = loggedStatic {
        myFixture.configureByText(fileName("ex"), host.source(body))
        val injected = injectedByEnumeration(topLevelFile()).also { myFixture.doHighlighting() }
        val documents = PsiDocumentManager.getInstance(project)
        val markdown = injected.filter { it.language.isKindOf(MarkdownLanguage.INSTANCE) }
        val elixir = injected.filter { it.language == ElixirLanguage }.map { documents.getDocument(it) as DocumentWindow }
        val document = myFixture.editor.document
        val ranges = body.indices.map { DocumentUtil.getLineTextRange(document, host.firstLine + it) }
        val owned = ranges.indices.filter { i ->
            elixir.any { window -> window.hostRanges.any { ranges[i].intersectsStrict(it.startOffset, it.endOffset) } }
        }.toSet()
        val code = ranges.indices.joinToString("") { i ->
            // A blank line has no Elixir of its own, but is in the code block of the Elixir around it
            val inBlock = i in owned || (body[i].isBlank() && elixir.any { window ->
                window.hostRanges.first().startOffset < ranges[i].startOffset &&
                    ranges[i].startOffset < window.hostRanges.last().endOffset
            })

            if (inBlock) "C" else "-"
        }
        val file = markdown.singleOrNull()

        if (file == null) {
            val tree = if (markdown.isEmpty()) "(no Markdown)" else "(${markdown.size} Markdown files)"

            Static(tree, List(body.size) { tree }, code, tree, owned)
        } else {
            val tree = tree(file) { leaf, text -> unindented(leaf.text, host.closingIndent, atLineStart(leaf, text)) }
            val window = documents.getDocument(file) as DocumentWindow
            val types = body.indices.map { i -> types(file, window.hostToInjected(ranges[i].startOffset + hostTextStart(body[i]))) }

            Static(tree, types, code, folds(window, host.closingIndent), owned)
        }
    }

    /** What [block] answers, its file then emptied, with each error logged meanwhile. */
    private fun loggedStatic(block: () -> Static): Static =
        loggedErrors { block().also { clear() } }.let { (static, logged) -> static.copy(logged = logged) }

    /**
     * What [block] returns, and a ` [logged ...]` note for each error logged meanwhile: its throwable's class and its
     * message's first line.
     */
    private fun <T> loggedErrors(block: () -> T): Pair<T, String> =
        captureLoggedErrors(block = block).let { (result, errors) ->
            result to errors.joinToString("") { " [logged ${described(it.throwableClass, it.title ?: it.message)}]" }
        }

    /**
     * Empties the configured file, so that the next case's text is not an edit of this one's: a commit would patch this
     * case's injections into it. Undo-transparent, as recording the edit for undo costs more than the case.
     */
    private fun clear() {
        val document = InjectedLanguageEditorUtil.getTopLevelEditor(myFixture.editor).document

        DocumentUtil.writeInRunUndoTransparentAction { @Suppress("UsePropertyAccessSyntax") document.setText("") }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
    }

    /** The elements holding [offset] in [file], innermost first, below the file. */
    private fun ancestors(file: PsiFile, offset: Int): Sequence<PsiElement> =
        file.findElementAt(offset)?.parents(withSelf = true).orEmpty().takeWhile { it !is PsiFile }

    /** The types of the elements holding [offset] in [file], innermost first, below the file. */
    private fun types(file: PsiFile, offset: Int): String =
        ancestors(file, offset).joinToString("<") { it.node.elementType.toString() }

    /** [file]'s tree below its root, whitespace left out, each leaf's text as [leafText] gives it from [file]'s text. */
    private fun tree(file: PsiFile, leafText: (PsiElement, String) -> String): String = buildString {
        val text = file.text

        fun children(element: PsiElement) = element.firstChild?.siblings().orEmpty()

        fun walk(element: PsiElement, depth: Int) {
            if (element is PsiWhiteSpace) return
            append("  ".repeat(depth)).append(element.node.elementType)
            if (element.firstChild == null) append("('").append(StringUtil.escapeStringCharacters(leafText(element, text))).append("')")
            append('\n')
            children(element).forEach { walk(it, depth + 1) }
        }

        children(file).forEach { walk(it, 0) }
    }.trimEnd()

    /** Whether [leaf] starts a line of [text], its file's. */
    private fun atLineStart(leaf: PsiElement, text: String): Boolean {
        val start = leaf.textRange.startOffset
        return start == 0 || text[start - 1] == '\n'
    }

    /**
     * The configured editor's Markdown fold regions, each by its line and column in the Markdown, its placeholder and
     * its text, as a `.md` file's editor holds them. For documentation, [window] is its Markdown, holding the host's
     * indent, which is unindented by [indent]; a region starting outside it is the host's own.
     */
    private fun folds(window: DocumentWindow?, indent: Int): String {
        val editor = InjectedLanguageEditorUtil.getTopLevelEditor(myFixture.editor)
        CodeFoldingManager.getInstance(project).updateFoldRegions(editor)

        val document = editor.document
        val markdown = window ?: document

        return editor.foldingModel.allFoldRegions
            .filter { region -> window == null || window.hostRanges.any { it.contains(region.startOffset) } }
            .sortedBy { it.startOffset }
            .joinToString("\n") {
                val offset = window?.hostToInjected(it.startOffset) ?: it.startOffset
                val line = markdown.getLineNumber(offset)
                val column = unindented(markdown.getText(TextRange(markdown.getLineStartOffset(line), offset)), indent, true).length
                val text = unindented(document.getText(TextRange(it.startOffset, it.endOffset)), indent, false)

                "$line:$column <${unindented(it.placeholderText, indent, false)}> <$text>"
            }
    }

    /** A gesture: its [key], what is [typed], and the right margin it wraps at, so many columns past the caret. */
    private enum class Gesture(val key: String, val typed: String, val marginPastCaret: Int? = null) {
        ENTER("enter", "\n"),
        BACKSPACE("backspace", "\b"),
        TAB("tab", "\t"),
        UNINDENT("shift-tab", SHIFT_TAB),

        /**
         * Typing a word past the right margin. The margin is set four columns past the caret: the platform wraps once the
         * line passes the margin, at a break at least three columns before it, so only the typed word moves to a new line.
         */
        WRAP("wrap", " dddd", marginPastCaret = 4),
    }

    /** The Markdown settings a gesture runs under: the defaults, or one of them changed. */
    @Suppress("UnstableApiUsage") // Markdown's own settings, which the gestures vary
    private enum class Setting(val key: String, val apply: (MarkdownCodeInsightSettings.State) -> Unit) {
        DEFAULTS("defaults", {}),
        ADJUST_OFF("adjustListIndentation-off", { it.adjustListIndentation = false }),
        SMART_OFF("smartEnterAndBackspace-off", { it.smartEnterAndBackspace = false }),
        RENUMBER_ON("renumberListsOnType-on", { it.renumberListsOnType = true }),
    }

    /** A caret point: its [name], its [line] in the construct and [column], and whether text ends there. */
    private class Point(val name: String, val line: Int, val column: Int, val endsText: Boolean)

    /**
     * Each gesture at each caret point of [construct]. A setting picks which Markdown handler runs, which the host doesn't
     * choose, so the changed settings run on [SETTINGS_HOST] and [ONE_LINE] without interpolation, and the defaults on
     * every host and interpolation.
     */
    private fun editingCases(construct: Construct): List<Case> {
        val points = points(construct)

        fun cases(host: Host, position: Position, documentation: List<String>, carets: List<Point>, gestures: List<Gesture>) =
            Interpolation.of(host, position).flatMap { interpolation ->
                val key = key(construct, host, position, interpolation)

                carets.flatMap { point ->
                    val lines = interpolation.into(documentation.withCaret(point, position.firstLine), position)

                    gestures.filter { it != Gesture.WRAP || point.endsText }.flatMap { gesture ->
                        settings(host, interpolation).map { setting ->
                            editingCase("$key/${gesture.key}@${point.name}/${setting.key}", host, lines, gesture, setting)
                        }
                    }
                }
            }

        return GESTURE_HOSTS.flatMap { host ->
            Position.entries.flatMap { cases(host, it, it.documentation(construct), points, Gesture.entries) }
        } + cases(ONE_LINE, Position.FIRST, construct.lines.take(1), points.filter { it.name == "0.end" }, listOf(Gesture.ENTER))
    }

    private fun settings(host: Host, interpolation: Interpolation): List<Setting> =
        if ((host === SETTINGS_HOST || host === ONE_LINE) && interpolation == Interpolation.NONE) Setting.entries else listOf(Setting.DEFAULTS)

    /** These lines, where the construct's first line is at [firstLine], with the caret at [point]. */
    private fun List<String>.withCaret(point: Point, firstLine: Int): List<String> =
        editedAt(firstLine + point.line) { it.substring(0, point.column) + CARET_TAG + it.substring(point.column) }

    /**
     * The caret points of [construct]: each line's end, its text's start, its list marker's start and a point inside an
     * item's text, and the blank line after the construct.
     */
    private fun points(construct: Construct): List<Point> = buildList {
        for ((r, line) in construct.lines.withIndex()) {
            val columns = linkedMapOf(line.length to "end")
            val start = textStart(line, 0)
            val hasText = start < line.length
            val marker = MARKER.find(line)

            if (hasText) columns.putIfAbsent(start, "start")
            if (marker != null) {
                columns.putIfAbsent(marker.groups[1]!!.range.first, "marker")
                val inside = marker.range.last + 3
                if (inside < line.length) columns.putIfAbsent(inside, "inside")
            }

            for ((column, name) in columns) add(Point("$r.$name", r, column, name == "end" && hasText))
        }

        add(Point("after", construct.lines.size, 0, false))
    }

    /**
     * [gesture] under [setting] in documentation of [lines], against the same in a `.md` file of its value: each side's
     * text and caret after it, the documentation's as Elixir reads it, with what was logged on the way. An edit to text
     * Elixir owns, outside the documentation or in an interpolation, gives the host line holding the caret instead.
     */
    private fun editingCase(key: String, host: Host, lines: List<String>, gesture: Gesture, setting: Setting) =
        Case(key) {
            val body = host.body(lines)
            val value = host.valueText(body)
            val source = host.source(body)
            val markdown = markdownEdits.getOrPut(Triple(value, gesture, setting)) {
                val (text, notes) = edit(gesture, setting, "md", value)

                text + notes
            }
            val (text, notes) = edit(gesture, setting, "ex", source)
            val after = host.edited(body, text)
            val documentation = if (after == null) {
                "[edited Elixir's text: ${caretLine(text).trim()}]"
            } else {
                host.valueText(after) + belowClosingIndent(host, body, after)
            }

            field("editing", documentation + notes, markdown)
        }

    /**
     * The top-level text and caret after [gesture] under [setting] in a file of [extension] holding [text], and what the
     * gesture threw or logged on the way.
     */
    private fun edit(gesture: Gesture, setting: Setting, extension: String, text: String): Pair<String, String> =
        withSetting(setting) {
            val margin = gesture.marginPastCaret?.plus(caretColumn(text, tabSize(extension)))
            // An open editor keeps the wrap settings it was opened with, and what an auto-wrap left on it
            val ownEditor = margin != null
            if (ownEditor) closeEditors()

            var threw = ""
            val (after, logged) = loggedErrors {
                try {
                    myFixture.textAfter(gesture.typed, margin) { myFixture.configureByText(fileName(extension), text) }
                } catch (e: Throwable) {
                    if (e is ControlFlowException || e is VirtualMachineError) throw e
                    threw = " [threw ${described(e.javaClass.name, e.message)}]"
                    myFixture.topLevelEditorText()
                } finally {
                    clear()
                    if (ownEditor) closeEditors()
                }
            }

            after to threw + logged
        }

    private fun closeEditors() = FileEditorManagerEx.getInstanceEx(project).closeAllFiles()

    private fun tabSize(extension: String): Int =
        CodeStyle.getSettings(project).getTabSize(FileTypeManager.getInstance().getFileTypeByExtension(extension))

    /** `[below closing indent: <before>-><after>]` when the edit moved how many of [host]'s lines are [Host.outdented]. */
    private fun belowClosingIndent(host: Host, before: List<String>, after: List<String>): String {
        val was = host.outdented(before)
        val now = host.outdented(after)

        return if (was == now) "" else " [below closing indent: $was->$now]"
    }

    @Suppress("UnstableApiUsage")
    private fun <T> withSetting(setting: Setting, block: () -> T): T {
        val settings = MarkdownCodeInsightSettings.getInstance()
        setting.apply(settings.state)

        try {
            return block()
        } finally {
            settings.reset()
        }
    }

    /** A throwable's [className] and [message]'s first line. */
    private fun described(className: String?, message: String?): String =
        "${className ?: "no throwable"}: ${message.orEmpty().lineSequence().first()}".replace(IDENTITY_HASH, "@")

    private companion object {
        const val ROOT = "testData/org/elixir_lang/injection/markdown/differential"
        const val GOLDEN = "agreement.tsv"

        const val SHARDS = 12

        /** A one-line `@moduledoc "..."`, which holds only a construct's first line. */
        val ONE_LINE = Host.Line('"', 0, "@moduledoc \"line\"")

        /** The heredoc the changed settings run on. */
        val SETTINGS_HOST = Host.Heredoc("@doc", DOCUMENTATION_OPENS[0], 2)

        val GESTURE_HOSTS: List<Host> = buildList {
            listOf(0, 1, 4).mapTo(this) { Host.Heredoc("@doc", DOCUMENTATION_OPENS[0], it) }
            add(SETTINGS_HOST)
            listOf(0, 2).mapTo(this) { Host.Line('"', it) }
        }

        /** A list item's marker, its group, after any indent and quote markers. */
        val MARKER = Regex("^[ \\t]*(?:> ?)*[ \\t]*([-*+]|\\d+\\.)(?=[ \\t]|$)")

        val IDENTITY_HASH = Regex("@[0-9a-f]{4,}")

        val major: String
            get() = ApplicationInfo.getInstance().build.baselineVersion.toString()

        val regenerate: String
            get() = "./gradlew test --tests ${DocumentationMarkdownDifferentialShard00Test::class.qualifiedName} " +
                "-PoverwriteTestData=true \"-PplatformVersion=<an IDEA $major version>\""

        /** One file per extension, rewritten for each case: a new file waits for indexing. */
        fun fileName(extension: String) = "differential.$extension"

        /** `agree` for [name] when [documentation] and [markdown] are the same answer, else both. */
        fun field(name: String, documentation: String, markdown: String): String =
            if (documentation == markdown) "$name=agree" else "$name.documentation=${escaped(documentation)}\t$name.md=${escaped(markdown)}"

        /** The column in [line], a documentation host's, of the start of its text: past whitespace and interpolations. */
        fun hostTextStart(line: String): Int {
            var offset = 0
            while (true) {
                offset = textStart(line, offset)
                if (line.startsWith(INTERPOLATION, offset)) offset += INTERPOLATION.length else return offset
            }
        }

        /** The caret's column in [text], a tab reaching the next multiple of [tabSize]. */
        fun caretColumn(text: String, tabSize: Int): Int {
            val beforeCaret = caretLine(text).substringBefore(CARET_TAG)

            return EditorUtil.calcColumnNumber(null, beforeCaret, 0, beforeCaret.length, tabSize)
        }

        /** The line of [text] holding its [CARET_TAG]. */
        fun caretLine(text: String): String = text.lineSequence().first { CARET_TAG in it }
    }
}

class DocumentationMarkdownDifferentialShard00Test : DocumentationMarkdownDifferentialTestCase(0)

class DocumentationMarkdownDifferentialShard01Test : DocumentationMarkdownDifferentialTestCase(1)

class DocumentationMarkdownDifferentialShard02Test : DocumentationMarkdownDifferentialTestCase(2)

class DocumentationMarkdownDifferentialShard03Test : DocumentationMarkdownDifferentialTestCase(3)

class DocumentationMarkdownDifferentialShard04Test : DocumentationMarkdownDifferentialTestCase(4)

class DocumentationMarkdownDifferentialShard05Test : DocumentationMarkdownDifferentialTestCase(5)

class DocumentationMarkdownDifferentialShard06Test : DocumentationMarkdownDifferentialTestCase(6)

class DocumentationMarkdownDifferentialShard07Test : DocumentationMarkdownDifferentialTestCase(7)

class DocumentationMarkdownDifferentialShard08Test : DocumentationMarkdownDifferentialTestCase(8)

class DocumentationMarkdownDifferentialShard09Test : DocumentationMarkdownDifferentialTestCase(9)

class DocumentationMarkdownDifferentialShard10Test : DocumentationMarkdownDifferentialTestCase(10)

class DocumentationMarkdownDifferentialShard11Test : DocumentationMarkdownDifferentialTestCase(11)
