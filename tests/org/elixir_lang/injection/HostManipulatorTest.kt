package org.elixir_lang.injection

import com.intellij.codeInsight.intention.impl.QuickEditAction
import com.intellij.codeInsight.intention.impl.QuickEditHandler
import com.intellij.codeInspection.LocalInspectionEP
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.util.TextRange
import com.intellij.psi.ElementManipulators
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiLanguageInjectionHost
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.injection.markdown.markdownInjection
import org.elixir_lang.psi.HeredocLiteral
import org.elixir_lang.psi.Parent
import org.elixir_lang.psi.Sigil

/** What the platform writes into a sigil or string is spelled for it, and leaves what it did not change as written. */
class HostManipulatorTest : PlatformTestCase() {
    private var files = 0

    override fun setUp() {
        super.setUp()
        InjectedLanguageManager.getInstance(project).registerMultiHostInjector(ElixirSigilInjector(), testRootDisposable)
    }

    fun testWritten() {
        val rows = listOf(
            Write("x = ~r/ab#{x}cd/\n", "a-b", "x = ~r/a-b#{x}cd/\n", place = 0),
            Write("x = ~r/ab#{x}cd/\n", "c/d", "x = ~r/ab#{x}c\\/d/\n", place = 1),
            Write("x = ~r/ab#{x}cd/\n", "", "x = ~r/ab#{x}/\n", place = 1),
            // A `\` left at the end of a place would escape the interpolation after it
            Write("x = ~r/ab#{x}cd/\n", "ab\\", "x = ~r/ab#{x}cd/\n", place = 0),
            Write("x = ~r/a\\b#{x}/\n", "a\\", "x = ~r/a\\b#{x}/\n", place = 0),
            Write("x = ~r/ab#{x}cd/\n", "ab\\\\", "x = ~r/ab\\\\#{x}cd/\n", place = 0),
            // A `\` before a line break is an escape too
            Write("x = ~r/ab\\\ncd/\n", "ab\\/cd", "x = ~r/ab\\/cd/\n"),
            Write("x = ~r/ab\\\n#{x}/\n", "ab\\", "x = ~r/ab\\\n#{x}/\n", place = 0),
            Write("x = ~r/a\\/b/\n", "a\\/b/c", "x = ~r/a\\/b\\/c/\n"),
            Write("x = ~r{ab}\n", "a}b", "x = ~r{a\\}b}\n"),
            Write("x = ~r(ab)\n", "a)b", "x = ~r(a\\)b)\n"),
            Write("x = ~r\"ab\"\n", "a\"b", "x = ~r\"a\\\"b\"\n"),
            Write("x = ~r|ab|\n", "a|b", "x = ~r|a\\|b|\n"),
            Write("x = ~r/ab/\n", "a#{2}b", "x = ~r/a\\#{2}b/\n"),
            Write("x = ~r/ab/\n", "a\\#{2}b", "x = ~r/a\\#{2}b/\n"),
            Write("x = ~r/ab/\n", "ab\\", "x = ~r/ab/\n"),
            Write("x = ~r/ab/i\n", "a\nb", "x = ~r/a\nb/i\n"),
            Write(heredoc("r", "ab", "  cd"), "ab\n  c\n  d\n", heredoc("r", "ab", "  c", "  d")),
            Write(heredoc("r", "ab", "  cd"), "ab\n  cd", heredoc("r", "ab", "  cd")),
            Write(heredoc("r", "ab"), "a\"\"\"b\n", heredoc("r", "a\\\"\"\"b")),
            Write(heredoc("H", "<p>a</p>"), "  <p>a</p>\n  <p>b</p>\n", heredoc("H", "<p>a</p>", "<p>b</p>")),
            Write("x = ~H\"<p>a</p>\"\n", "<p class=\"b\">a</p>", "x = ~H\"<p class=\\\"b\\\">a</p>\"\n"),
            Write(doc("a"), "a\nb #{c}\n", doc("a", "b \\#{c}")),
            Write(doc("a", sigil = "~S"), "a\nb #{c}\n", doc("a", "b #{c}", sigil = "~S")),
            Write(line("a"), "a \"b\"", line("a \\\"b\\\"")),
        ) + listOf(
            "<p>az#{x}b</p>" to "<p>az#{x}b</p>",
            "<p>a#{x}zb</p>" to "<p>a#{x}zb</p>",
            "<p>za#{x}b</p>" to "<p>za#{x}b</p>",
            "<b>a#{x}b</b>" to "<b>a#{x}b</b>",
            "<p>a##{x}b</p>" to "<p>a##{x}b</p>",
            "<p>a#{f(x)}b</p>" to "<p>a#{f(x)}b</p>",
            "<p>a#{y}b</p>" to "<p>a#{y}b</p>",
            "<p>ab</p>" to "<p>ab</p>",
            "<p>a\\#{x}b</p>" to "<p>a\\#{x}b</p>",
            "<p>a#{x}#{y}b</p>" to "<p>a#{x}\\#{y}b</p>",
            "<p>a#{y}#{x}b</p>" to "<p>a\\#{y}#{x}b</p>",
            "<p>a#{x})b</p>" to "<p>a#{x}\\)b</p>",
            "<p>a)#{x}b</p>" to "<p>a\\)#{x}b</p>",
            "<p>a#{x b</p>" to "<p>a\\#{x b</p>",
        ).map { (content, written) -> Write("x = ~s(<p>a#{x}b</p>)\n", content, "x = ~s($written)\n") } + listOf(
            Write("x = ~s(a#{f(\")\")}b)\n", "c#{f(\")\")}d", "x = ~s(c#{f(\")\")}d)\n"),
            Write("x = ~s(a#{f(\")\")}b)\n", "af(\")\")}b", "x = ~s(af(\"\\)\"\\)}b)\n"),
            Write("x = ~s(foo  #{c})\n", "foo {2}#{c}", "x = ~s(foo {2}#{c})\n"),
        ) + listOf(
            "a)zb\\-c" to "a\\)zb\\-c",
            "az)b\\-c" to "az\\)b\\-c",
            "a)bz\\-c" to "a\\)bz\\-c",
            "a)b-c" to "a\\)b-c",
        ).map { (content, written) -> Write("x = ~s(a\\)b\\-c)\n", content, "x = ~s($written)\n") } + listOf(
            "<p>az#{x}b</p>\n",
            "<p>a#{x}zb</p>\n",
            "<b>a#{x}b</b>\n",
            "<p>a\n#{x}b</p>\n",
        ).map {
            Write(heredoc("s", "<p>a#{x}b</p>"), it, heredoc("s", *it.removeSuffix("\n").split("\n").toTypedArray()))
        } + listOf("S", "r", "s").flatMap(::beforeAnEscapedTerminator) + listOf(
            Write(heredoc("S", "ab\\\"\"\"d"), "ab\"\"\"\"d\n", heredoc("S", "ab\\\"\"\"\"d")),
            Write(heredoc("S", "ab\\\"\"\"d"), "ab\"\"d\n", heredoc("S", "ab\"\"d")),
            Write(heredoc("r", "a", "b#{x}c"), "a\n", heredoc("r", "a", "#{x}c"), place = 0),
            Write(heredoc("r", "a", "b#{x}c"), "a\nbz\n", heredoc("r", "a", "bz", "#{x}c"), place = 0),
            Write(heredoc("r", "a", "b#{x}c"), "ab", heredoc("r", "ab#{x}c"), place = 0),
            Write("x = ~H\"<p a=\\\"b\\\">c</p>\"\n", "\"z", "x = ~H\"<p a=\\\"z\\\">c</p>\"\n", place = 1),
            Write("x = ~H\"<p a=\\\"b\\\">c</p>\"\n", "z\"b", "x = ~H\"<p a=z\\\"b\\\">c</p>\"\n", place = 1),
            // A template's place after an escaped terminator starts mid-line, and its lines still keep their indentation
            Write(heredoc("H", "a\\\"\"\"b"), "\"\"\"b\n  c\n", heredoc("H", "a\\\"\"\"b", "c"), place = 1),
            // A `\` left at the end of a template's place would escape the `\` that Elixir drops after it
            Write(heredoc("H", "a\\\"\"\"b"), "  a\\", heredoc("H", "a\\\"\"\"b"), place = 0),
            // A plain string's blank text keeps its indentation too
            Write(
                "# language=HTML\nx = \"\"\"\n  \n  \"\"\"\n",
                "  \n  <p>b</p>\n",
                "# language=HTML\nx = \"\"\"\n  \n  <p>b</p>\n  \"\"\"\n",
            ),
        ) + listOf(
            // The text of these heredocs keeps the indentation of their lines, so a new line brings its own
            "# language=HTML\nx = \"\"\"\n  <p>a</p>\n  \"\"\"\n" to "  <p>a</p>\n",
            "defmodule A do\n  # language=HTML\n  @doc \"\"\"\n      <p>a</p>\n  \"\"\"\n  def a, do: 1\nend\n" to
                    "      <p>a</p>\n",
        ).map { (source, line) ->
            Write(source, line + line.replace('a', 'b'), source.replace(line, line + line.replace('a', 'b')))
        } + listOf("~r\"\"\"\nab", "~H\"\"\"\nab", "\"\"\"\nab", "~r(a\\)b").map { literal ->
            // A literal with nothing that closes it ends where the file does, and nothing can be written to it
            val unterminated = "x = $literal"
            Write(unterminated, "ab\n", unterminated)
        }

        assertRows(rows) { write ->
            open(write.before)
            val host = host()
            val range = write.place?.let { places(host)[it] } ?: ElementManipulators.getValueTextRange(host)

            write(host, range, write.content)

            assertEquals(write.after, myFixture.editor.document.text)
            assertEquals("the syntax tree", write.after, myFixture.file.node.text)
        }
    }

    fun testALineAddedToACodeBlockStartsWithTheClosingIndent() {
        open("defmodule A do\n  @doc \"\"\"\n      iex> a\n  \"\"\"\n  def a, do: 1\nend\n")
        val host = host()
        val range = InjectedLanguageManager.getInstance(project).getInjectedPsiFiles(host as PsiElement)!!
            .single { it.first.language == ElixirLanguage }
            .second

        write(host, range, "a\nb")

        assertEquals(
            "defmodule A do\n  @doc \"\"\"\n      iex> a\n  b\n  \"\"\"\n  def a, do: 1\nend\n",
            myFixture.editor.document.text,
        )
    }

    fun testUnchangedTextKeepsItsSpelling() {
        val sources = listOf(
            "x = ~r/ab#{x}cd/\n", "x = ~r/a\\/b/\n", "x = ~r{ab}\n", "x = ~r(ab)\n", "x = ~r\"ab\"\n", "x = ~r|ab|\n",
            "x = ~r/ab/i\n", heredoc("r", "ab", "  cd"), heredoc("H", "<p>a</p>"), "x = ~H\"<p>a</p>\"\n", doc("a"),
            doc("a", sigil = "~S"), line("a"), "x = ~s(<p>a#{x}b</p>)\n", "x = ~s(a#{f(\")\")}b)\n", "x = ~s(foo  #{c})\n",
            "x = ~s(a\\)b\\-c)\n", heredoc("s", "<p>a#{x}b</p>"), heredoc("S", "abc\\\"\"\"d"), heredoc("r", "abc\\\"\"\"d"),
            heredoc("s", "abc\\\"\"\"d"), heredoc("S", "ab\\\"\"\"d"), heredoc("r", "a", "b#{x}c"), "x = ~H\"<p a=\\\"b\\\">c</p>\"\n",
            "x = ~r/a\\\\b\\#{c}\\/\\-/\n", heredoc("r", "a", "", "  b"), "x = ~H\"<p a=\\\"b\\\">\\\\c</p>\"\n", "x = ~s(a\\)b)\n",
            "x = \"a\\n\\\"b\\\"\"\n",
        )

        assertRows(sources) { source ->
            open(source)
            val host = host()

            for (range in places(host) + ElementManipulators.getValueTextRange(host)) {
                val decoded = StringBuilder()
                (host() as PsiLanguageInjectionHost).createLiteralTextEscaper().decode(range, decoded)

                write(host(), range, decoded.toString())

                assertEquals("$range written back as `$decoded`", source, myFixture.editor.document.text)
            }
        }
    }

    fun testInjectionByComment() {
        assertRows(
            listOf(
                "# language=HTML\nx = ~s(<p>a</p>)\n",
                "# language=HTML\nx = ~s\"\"\"\n<p>a</p>\n\"\"\"\n",
                "defmodule A do\n  # language=HTML\n  @doc \"<p>a</p>\"\n  def a, do: 1\nend\n",
            )
        ) { source ->
            open(source)

            assertEquals(listOf("<p>a</p>"), injectedTexts(host()).map { it.removeSuffix("\n") })
        }
    }

    // ---- Edit Fragment ----

    private fun middle(range: TextRange) = (range.startOffset + range.endOffset) / 2

    /** A [fragment] to edit, between the placeholders [before] and [after] it, which the fragment editor guards. */
    private class Fragment(
        val source: String,
        val fragment: String,
        val place: (String) -> String,
        val before: String = "",
        val after: String = "",
    ) {
        constructor(
            prefix: String,
            fragment: String,
            suffix: String,
            spell: (String) -> String = { it },
            before: String = "",
            after: String = "",
        ) : this(prefix + spell(fragment) + suffix, fragment, { prefix + spell(it) + suffix }, before, after)

        override fun toString(): String = source.trimEnd()
    }

    private fun lines(indent: String): (String) -> String = { text ->
        val closed = if (text.isEmpty() || text.endsWith("\n")) text else "$text\n"

        closed.split("\n").joinToString("\n") { if (it.isEmpty()) "" else indent + it }
    }

    private fun closed(text: String): String = lines("")(text)

    private fun escaping(vararg terminators: Char): (String) -> String = { text ->
        terminators.fold(text) { spelled, it -> spelled.replace("$it", "\\$it") }
    }

    private fun sigilHeredoc(sigil: String, fragment: String, spell: (String) -> String = lines("  ")) =
        Fragment("def f do\n  ~$sigil\"\"\"\n", fragment, "  \"\"\"\nend\n", spell)

    private fun docHeredoc(fragment: String) =
        Fragment("defmodule A do\n  @doc \"\"\"\n", fragment, "  \"\"\"\n  def a, do: 1\nend\n", lines("  "))

    private fun offeredHosts() = listOf(
        Fragment("x = ~r/", "ab", "/\n", escaping('/')),
        Fragment("x = ~r/", "ab", "#{x}/\n", escaping('/'), after = "interpolation0"),
        Fragment("x = ~r/#{x}", "ab", "/i\n", escaping('/'), before = "interpolation0"),
        sigilHeredoc("r", "ab\ncd\n"),
        Fragment("x = ~H|", "<p class=\"b\">ab</p>", "|\n", escaping('|')),
        sigilHeredoc("H", "  <p>a</p>\n  <p>b</p>\n", ::closed),
        Fragment("defmodule A do\n  @doc \"", "a b", "\"\n  def a, do: 1\nend\n", escaping('"')),
        docHeredoc("a b\n\nc d\n"),
    )

    fun testEditFragment() {
        val edits: List<Pair<String, List<(Document, TextRange) -> Unit>>> = listOf(
            "a letter in the middle" to listOf { document, editable -> document.insertString(middle(editable), "z") },
            "a letter at the end" to listOf { document, editable -> document.insertString(editable.endOffset, "z") },
            "/" to listOf { document, editable -> document.insertString(middle(editable), "/") },
            "\"" to listOf { document, editable -> document.insertString(middle(editable), "\"") },
            ")" to listOf { document, editable -> document.insertString(middle(editable), ")") },
            "|" to listOf { document, editable -> document.insertString(middle(editable), "|") },
            "}" to listOf { document, editable -> document.insertString(middle(editable), "}") },
            "Enter and a letter" to listOf(
                { document, editable -> document.insertString(middle(editable), "\n") },
                { document, editable -> document.insertString(middle(editable), "z") },
            ),
            "a deletion over words, then a letter" to listOf(
                { document, editable -> document.deleteString(editable.startOffset + 1, editable.endOffset - 1) },
                { document, editable -> document.insertString(editable.startOffset + 1, "z") },
            ),
            "all of it replaced, then typed between" to listOf(
                { document, editable -> document.replaceString(editable.startOffset, editable.endOffset, "XY") },
                { document, editable -> document.insertString(editable.startOffset + 1, "q") },
            ),
        )

        assertRows(offeredHosts().flatMap { host -> edits.map { host to it } }) { (host, edit) ->
            val handler = openFragment(host.source)
            val document = fragmentDocument(handler)
            assertEquals("the fragment", host.before + host.fragment + host.after, document.text)

            for (step in edit.second) {
                val editable = TextRange(host.before.length, document.textLength - host.after.length)
                WriteCommandAction.runWriteCommandAction(project) { step(document, editable) }
                PsiDocumentManager.getInstance(project).commitAllDocuments()

                assertStillHolds(host, handler, "after ${edit.first}")
            }
        }
    }

    fun testEditFragmentOfASigilHeredocOverAndOver() {
        val hosts = listOf(
            sigilHeredoc("r", "ab\n"),
            sigilHeredoc("r", "ab\ncd\n"),
            sigilHeredoc("r", "ab\n\ncd\n"),
            sigilHeredoc("r", "ab\n\n"),
            sigilHeredoc("H", "  <p>a</p>\n  <p>b</p>\n", ::closed),
            Fragment("def f do\n  # language=HTML\n  ~s\"\"\"\n", "<p>a</p>\n<p>b</p>\n", "  \"\"\"\nend\n", lines("  ")),
            docHeredoc("one\ntwo\n"),
        )
        val sequences: List<Pair<String, List<(Document) -> Unit>>> = listOf(
            "typing on at the end" to listOf({ it.insertString(it.textLength, "z") }, { it.insertString(it.textLength, "y") }),
            "after spaces at the end" to listOf({ it.insertString(it.textLength, "  z") }, { it.insertString(it.textLength, "y") }),
            "at the end of the last line" to listOf(
                { it.insertString(it.text.trimEnd('\n').length, "z") },
                { it.insertString(it.text.trimEnd('\n').length, "y") },
            ),
            "at the start" to listOf({ it.insertString(0, "z") }, { it.insertString(1, "y") }),
            "a line before the first" to listOf({ it.insertString(0, "z\n") }, { it.insertString(it.textLength, "y") }),
            "the last line break deleted" to listOf(
                { it.deleteString(it.textLength - 1, it.textLength) },
                { it.insertString(it.textLength, "y") },
            ),
            "the last line deleted" to listOf(
                { it.deleteString(it.text.trimEnd('\n').lastIndexOf('\n') + 1, it.textLength) },
                { it.insertString(it.textLength, "y") },
                { it.insertString(it.textLength, "x") },
            ),
            "the first line deleted" to listOf(
                { it.deleteString(0, it.text.indexOf('\n') + 1) },
                { it.insertString(it.textLength, "y") },
                { it.insertString(it.textLength, "x") },
            ),
            "all of it deleted" to listOf(
                { it.deleteString(0, it.textLength) },
                { it.insertString(it.textLength, "q") },
                { it.insertString(it.textLength, "r") },
            ),
        )

        assertRows(hosts.flatMap { host -> sequences.map { host to it } }) { (host, sequence) ->
            val handler = openFragment(host.source)
            val document = fragmentDocument(handler)

            sequence.second.forEachIndexed { index, step ->
                WriteCommandAction.runWriteCommandAction(project) { step(document) }
                PsiDocumentManager.getInstance(project).commitAllDocuments()

                assertStillHolds(host, handler, "${sequence.first}, step ${index + 1}")
            }
        }
    }

    fun testALetterTypedAtEachOffsetOfAFragment() {
        val rows = listOf(
            "# language=HTML\nx = ~s(<p>a#{x}b</p>)\n",
            "# language=HTML\nx = ~s\"\"\"\n<p>a#{x}b</p>\n<p>#{y}</p>\n\"\"\"\n",
            "# language=HTML\nx = ~S\"\"\"\n<p>ab\\\"\"\"c</p>\n\"\"\"\n",
            "x = ~r\"\"\"\nab\\\"\"\"c\nd\n\"\"\"\n",
            "# language=RegExp\nx = ~s\"\"\"\nab\\\"\"\"c\nd\n\"\"\"\n",
        )

        assertRows(rows) { source ->
            val length = openFragment(source).let { fragmentDocument(it).textLength }
            val failures = (0..length).mapNotNull { offset ->
                runCatching {
                    val handler = openFragment(source)
                    val document = fragmentDocument(handler)
                    val fragment = document.text
                    val heredoc = fragment.endsWith("\n")
                    val typed = fragment.substring(0, offset) + "z" + fragment.substring(offset)
                    val expected = if (heredoc && offset == fragment.length) "$typed\n" else typed

                    WriteCommandAction.runWriteCommandAction(project) { document.insertString(offset, "z") }
                    PsiDocumentManager.getInstance(project).commitAllDocuments()

                    assertEquals("the fragment", typed, document.text)
                    assertEquals("the source's content", listOf(expected), injectedTexts(host()))
                    // `"z""` ends nothing, so its `\` goes
                    val quotes = fragment.indexOf("\"\"\"")
                    val dropped = if (quotes >= 0 && offset in quotes + 1..quotes + 2) 1 else 0
                    assertEquals(
                        "the source's length",
                        source.length + expected.length - fragment.length - dropped,
                        myFixture.editor.document.textLength
                    )
                    assertTrue("open", handler.isValid)
                }.exceptionOrNull()?.let { "at $offset: ${it.message}" }
            }

            assertEmpty(failures.joinToString("\n"), failures)
        }
    }

    fun testAFixInAFragmentOfARegexByComment() {
        val tools = LocalInspectionEP.LOCAL_INSPECTION.extensionList
            .filter { it.enabledByDefault && it.language == "RegExp" }
            .map { it.instantiateTool() }
        myFixture.enableInspections(*tools.toTypedArray())
        open("# language=RegExp\nx = ~s(foo  #{c})\n")
        val warning = myFixture.doHighlighting().first { "consecutive spaces" in it.description.orEmpty() }
        myFixture.editor.caretModel.moveToOffset(warning.startOffset)

        myFixture.launchAction(myFixture.findSingleIntention("Replace with ' {2}'"))
        PsiDocumentManager.getInstance(project).commitAllDocuments()

        myFixture.checkResult("# language=RegExp\nx = ~s(foo {2}#{c})\n")
    }

    fun testEditFragmentIsNotOfferedInAHostOfSeveralPlaces() {
        assertRows(
            listOf(
                "x = ~r/a<caret>b#{x}c/\n",
                "x = ~r\"\"\"\na<caret>b#{x}c\n\"\"\"\n",
                "x = ~H\"<p class=\\\"b\\\">a<caret>b</p>\"\n",
                "x = ~L\"<p class=\\\"b\\\">a<caret>b</p>\"\n",
                "defmodule A do\n  @doc \"a<caret> b #{x} c d\"\n  def a, do: 1\nend\n",
                "defmodule A do\n  @doc \"\"\"\n  a<caret> b #{x} c d\n  \"\"\"\n  def a, do: 1\nend\n",
                "defmodule A do\n  @doc \"\"\"\n  a<caret> b\n\n      iex> a()\n      1\n  \"\"\"\n  def a, do: 1\nend\n",
                "defmodule A do\n  @doc ~S\"\"\"\n  a<caret> b\n\n      iex> a()\n      1\n  \"\"\"\n  def a, do: 1\nend\n",
            )
        ) { source ->
            open(source.replace("<caret>", ""))
            myFixture.editor.caretModel.moveToOffset(source.indexOf("<caret>"))

            assertFalse("offered", offered())
        }
    }

    fun testEditFragmentFollowsAnInterpolationTypedAndDeleted() {
        assertRows(
            listOf(
                "x = ~r/a<caret>b/\n",
                "defmodule A do\n  @doc \"\"\"\n  one <caret>two\n  \"\"\"\n  def a, do: 1\nend\n",
            )
        ) { source ->
            val at = source.indexOf("<caret>")
            open(source.replace("<caret>", ""))
            myFixture.editor.caretModel.moveToOffset(at - 1)
            assertTrue("before", offered())

            val document = myFixture.editor.document
            WriteCommandAction.runWriteCommandAction(project) { document.insertString(at, "#{x}") }
            PsiDocumentManager.getInstance(project).commitAllDocuments()
            assertFalse("with an interpolation", offered())

            WriteCommandAction.runWriteCommandAction(project) { document.deleteString(at, at + "#{x}".length) }
            PsiDocumentManager.getInstance(project).commitAllDocuments()
            assertTrue("with it deleted", offered())
        }
    }

    private fun offered(): Boolean = QuickEditAction().isAvailable(project, myFixture.editor, myFixture.file)

    /** Opens the fragment editor of the one injected host of [source]. */
    private fun openFragment(source: String): QuickEditHandler {
        open(source)
        val host = host()
        val place = InjectedLanguageManager.getInstance(project).getInjectedPsiFiles(host).orEmpty().first().second
        myFixture.editor.caretModel.moveToOffset(host.textRange.startOffset + place.startOffset + 1)
        assertTrue("Edit Fragment isn't offered", offered())

        return QuickEditAction().invokeImpl(project, myFixture.editor, myFixture.file)
    }

    private fun fragmentDocument(handler: QuickEditHandler): Document =
        checkNotNull(PsiDocumentManager.getInstance(project).getDocument(handler.newFile))

    private fun assertStillHolds(host: Fragment, handler: QuickEditHandler, step: String) {
        val text = fragmentDocument(handler).text
        assertTrue("$step, the placeholders, in `$text`", text.startsWith(host.before) && text.endsWith(host.after))
        val fragment = text.substring(host.before.length, text.length - host.after.length)

        assertEquals("$step, the source, with the fragment `$fragment`", host.place(fragment), myFixture.editor.document.text)
        assertEquals("$step, the syntax tree", myFixture.editor.document.text, myFixture.file.node.text)
        assertTrue("$step, open", handler.isValid)
    }

    // ---- Helpers ----

    private class Write(val before: String, val content: String, val after: String, val place: Int? = null) {
        override fun toString(): String = "`${before.trimEnd()}` place $place given `$content`"
    }

    private fun beforeAnEscapedTerminator(sigil: String): List<Write> {
        val before = heredoc(sigil, "abc\\\"\"\"d")
        // One, two and three characters before the `"""`, directly before it, and after it
        return listOf(
            "Xabc\"\"\"d" to "Xabc\\\"\"\"d",
            "aXbc\"\"\"d" to "aXbc\\\"\"\"d",
            "abXc\"\"\"d" to "abXc\\\"\"\"d",
            "abcX\"\"\"d" to "abcX\\\"\"\"d",
            "abc\"\"\"Xd" to "abc\\\"\"\"Xd",
        ).map { (content, written) -> Write(before, "$content\n", heredoc(sigil, written)) }
    }

    private fun write(host: Parent, range: TextRange, content: String) {
        WriteCommandAction.runWriteCommandAction(project) {
            ElementManipulators.handleContentChange(host as PsiElement, range, content)
        }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
    }

    private fun places(host: Parent): List<TextRange> =
        (host as? Sigil)?.let(::sigilInjection)?.ranges
            ?: (host as? HeredocLiteral)?.takeIf { org.elixir_lang.injection.PsiLanguageInjectionHost.isDocumentation(it) }
                ?.let { documentation -> markdownInjection(documentation).places.map { it.rangeInHost } }
                .orEmpty()

    private fun heredoc(sigil: String, vararg lines: String): String {
        val body = lines.joinToString("") { if (it.isEmpty()) "\n" else "  $it\n" }

        return "def f do\n  ~$sigil\"\"\"\n$body  \"\"\"\nend\n"
    }

    private fun doc(vararg lines: String, sigil: String = ""): String {
        val body = lines.joinToString("") { if (it.isEmpty()) "\n" else "  $it\n" }

        return "defmodule A do\n  @doc $sigil\"\"\"\n$body  \"\"\"\n  def a, do: 1\nend\n"
    }

    private fun line(value: String): String = "defmodule A do\n  @doc \"$value\"\n  def a, do: 1\nend\n"

    private fun open(source: String) {
        myFixture.configureByText("h${files++}.ex", source)
    }

    private fun host(): Parent = PsiTreeUtil.collectElements(myFixture.file) { it is PsiLanguageInjectionHost && it is Parent }
        .first() as Parent

    private fun injectedTexts(host: Parent): List<String> {
        val manager = InjectedLanguageManager.getInstance(project)

        return manager.getInjectedPsiFiles(host as PsiElement).orEmpty()
            .map { it.first as PsiFile }
            .distinct()
            .map { manager.getUnescapedText(it) }
    }

    private fun <T> assertRows(rows: List<T>, check: (T) -> Unit) {
        val failures = rows.mapNotNull { row ->
            runCatching { check(row) }.exceptionOrNull()?.let { "$row: ${it.javaClass.simpleName}: ${it.message}" }
        }

        assertTrue("${failures.size} of ${rows.size} rows:\n${failures.joinToString("\n")}", failures.isEmpty())
    }
}
