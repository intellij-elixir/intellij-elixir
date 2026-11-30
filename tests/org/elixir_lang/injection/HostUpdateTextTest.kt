package org.elixir_lang.injection

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiLanguageInjectionHost
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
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
