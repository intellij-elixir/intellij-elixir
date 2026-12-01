package org.elixir_lang.injection.markdown

import com.intellij.codeInsight.folding.CodeFoldingManager
import com.intellij.injected.editor.DocumentWindow
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.CommandProcessor
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.psi.util.parents
import com.intellij.psi.util.siblings
import com.intellij.util.DocumentUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.elixir_surface.LegManifest
import org.elixir_lang.golden.CommittedGolden
import org.elixir_lang.golden.CommittedGolden.escaped
import org.intellij.plugins.markdown.lang.MarkdownElementTypes
import org.intellij.plugins.markdown.lang.MarkdownLanguage

/**
 * Compares what documentation's Markdown answers with what a `.md` file of the documentation's value answers, for every
 * construct, host, position and interpolation, and records each case, agreeing or not, in the platform major's
 * committed golden. No row is consulted: a disagreement is a row like any other, reviewed when it moves.
 */
class DocumentationMarkdownDifferentialTest : PlatformTestCase() {
    /** The `.md` side's answers, by the documentation's value as Elixir reads it and its line count. */
    private val markdownStatics = HashMap<Pair<String, Int>, Static>()

    fun testAgreement() {
        val rows = CONSTRUCTS.flatMap(::staticRows).sorted()

        LegManifest.assertMatchesFile(ROOT, major, GOLDEN, rows.joinToString("") { "$it\n" }, regenerate)
    }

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
        val logged: List<String> = emptyList(),
    )

    private fun staticRows(construct: Construct): List<String> {
        fun rows(host: Host, position: Position, documentation: List<String>) =
            Interpolation.of(host, position).map { interpolation ->
                val lines = interpolation.into(documentation, position)

                staticRow(listOf(construct.name, host.key, host.indentKey, position.key, interpolation.key), host, lines)
            }

        return STATIC_HOSTS.flatMap { host -> Position.entries.flatMap { rows(host, it, it.documentation(construct)) } } +
            rows(ONE_LINE, Position.FIRST, construct.lines.take(1))
    }

    private fun staticRow(key: List<String>, host: Host, lines: List<String>): String {
        val body = host.body(lines)
        val value = host.valueText(body)
        val markdown = markdownStatics.getOrPut(value to body.size) { markdownStatic(value, body.size) }
        val documentation = documentationStatic(host, body)

        // Markdown is given only the indent, any prompt and the newline of a line Elixir owns
        fun tree(side: Static) = if (documentation.owned.isEmpty()) {
            side.tree
        } else {
            side.types.withIndex().filter { it.index !in documentation.owned }.joinToString("\n") { "${it.index} ${it.value}" }
        } + side.logged.joinToString("") { " [logged $it]" }

        return listOf(
            key.joinToString("/"),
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

    /** What [block] returns, and each error logged meanwhile as its throwable's class and its message's first line. */
    private fun <T> loggedErrors(block: () -> T): Pair<T, List<String>> =
        captureLoggedErrors(block = block).let { (result, errors) ->
            result to errors.map { described(it.throwableClass, it.title ?: it.message) }
        }

    /**
     * Empties the configured file, so that the next case's text is not an edit of this one's: a commit would patch this
     * case's injections into it. Undo-transparent, as recording the edit for undo costs more than the case.
     */
    private fun clear() {
        val document = InjectedLanguageEditorUtil.getTopLevelEditor(myFixture.editor).document

        ApplicationManager.getApplication().runWriteAction {
            CommandProcessor.getInstance().runUndoTransparentAction { @Suppress("UsePropertyAccessSyntax") document.setText("") }
        }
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
            .filter { region -> window == null || window.hostRanges.any { it.startOffset <= region.startOffset && region.startOffset < it.endOffset } }
            .sortedBy { it.startOffset }
            .joinToString("\n") {
                val offset = window?.hostToInjected(it.startOffset) ?: it.startOffset
                val line = markdown.getLineNumber(offset)
                val column = unindented(markdown.getText(TextRange(markdown.getLineStartOffset(line), offset)), indent, true).length
                val text = unindented(document.getText(TextRange(it.startOffset, it.endOffset)), indent, false)

                "$line:$column <${unindented(it.placeholderText, indent, false)}> <$text>"
            }
    }

    /** A throwable's [className] and [message]'s first line. */
    private fun described(className: String?, message: String?): String =
        "${className ?: "no throwable"}: ${message.orEmpty().lineSequence().first()}".replace(IDENTITY_HASH, "@")

    private companion object {
        const val ROOT = "testData/org/elixir_lang/injection/markdown/differential"
        const val GOLDEN = "agreement.tsv"

        /** A one-line `@moduledoc "..."`, which holds only a construct's first line. */
        val ONE_LINE = Host.Line('"', 0, "@moduledoc \"line\"")

        val IDENTITY_HASH = Regex("@[0-9a-f]{4,}")

        val major: String
            get() = ApplicationInfo.getInstance().build.baselineVersion.toString()

        val regenerate: String
            get() = "./gradlew test --tests ${DocumentationMarkdownDifferentialTest::class.qualifiedName} " +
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

    }
}
