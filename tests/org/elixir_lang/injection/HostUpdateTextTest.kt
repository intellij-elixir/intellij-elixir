package org.elixir_lang.injection

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiLanguageInjectionHost
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.HeredocLiteral
import org.elixir_lang.psi.ElixirHeredoc
import org.elixir_lang.psi.ElixirInterpolatedSigilHeredoc
import org.elixir_lang.psi.ElixirInterpolatedSigilLine
import org.elixir_lang.psi.ElixirLine
import org.elixir_lang.psi.ElixirLiteralSigilHeredoc
import org.elixir_lang.psi.ElixirLiteralSigilLine

/** An edit of an injected file is written back by giving its host the host's new text, whichever string it is. */
class HostUpdateTextTest : PlatformTestCase() {
    fun testHeredoc() = assertUpdates(ElixirHeredoc::class.java, "\"\"\"\n  one #{1}\n  \"\"\"")

    fun testCharListHeredoc() = assertUpdates(ElixirHeredoc::class.java, "'''\n  one\n  '''")

    fun testString() = assertUpdates(ElixirLine::class.java, "\"one #{1}\"")

    fun testInterpolatedSigilHeredoc() =
        assertUpdates(ElixirInterpolatedSigilHeredoc::class.java, "~s\"\"\"\n  one #{1}\n  \"\"\"")

    fun testLiteralSigilHeredoc() = assertUpdates(ElixirLiteralSigilHeredoc::class.java, "~S\"\"\"\n  one\n  \"\"\"")

    fun testInterpolatedSigilLine() = assertUpdates(ElixirInterpolatedSigilLine::class.java, "~r/one/i")

    fun testLiteralSigilLine() = assertUpdates(ElixirLiteralSigilLine::class.java, "~S(one)")

    // A sigil heredoc's element ends with the newline after its terminator when a blank line follows it
    fun testSigilHeredocBeforeABlankLine() =
        assertUpdates(ElixirLiteralSigilHeredoc::class.java, "~S\"\"\"\n  one\n  \"\"\"\n")

    // A range over a heredoc's lines, as the platform keeps for the text a fragment editor writes to
    fun testALineAddedAtTheEnd() {
        val failures = listOf(
            "x = ~r\"\"\"\n  a\n  \"\"\"\n",
            "x = ~S\"\"\"\n  a\n  \"\"\"\n",
            "x = ~H\"\"\"\n  a\n  \"\"\"\n",
            "defmodule A do\n  @doc \"\"\"\n  a\n  \"\"\"\n  def a, do: 1\nend\n",
            "x = \"\"\"\n  a\n  \"\"\"\n",
        ).mapIndexedNotNull { index, source ->
            myFixture.configureByText("added$index.ex", source)
            val host = PsiTreeUtil.findChildOfType(myFixture.file, HeredocLiteral::class.java)!!
            val document = myFixture.editor.document
            val start = source.indexOf("  a\n")
            val line = document.createRangeMarker(start, start + "  a\n".length)
            line.isGreedyToLeft = true
            line.isGreedyToRight = true

            WriteCommandAction.runWriteCommandAction(project) {
                host.updateText(host.text.replace("  a\n", "  a\n  z\n"))
                PsiDocumentManager.getInstance(project).doPostponedOperationsAndUnblockDocument(document)
            }

            val held = document.charsSequence.substring(line.startOffset, line.endOffset)
            if (held == "  a\n  z\n") null else "$source holds `$held`"
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    private fun <T : PsiLanguageInjectionHost> assertUpdates(kind: Class<T>, text: String) {
        val rest = "\ny = x\n"
        myFixture.configureByText("host.exs", "x = $text$rest")
        val host = PsiTreeUtil.findChildOfType(myFixture.file, kind)!!
        assertEquals(text, host.text)
        val newText = text.replace("one", "two\\n")

        val updated = WriteCommandAction.writeCommandAction(project)
            .compute<PsiLanguageInjectionHost, Throwable> { host.updateText(newText) }

        assertEquals("x = $newText$rest", myFixture.file.text)
        assertInstanceOf(updated, kind)
        assertEquals(newText, updated.text)
        assertTrue(updated.isValid)
    }
}
