package org.elixir_lang.documentation

import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.HeredocLiteral

/**
 * [documentationMarkdownText] of a doc that is a plain string, a `~s` or a `~S` is the string Elixir 1.20.4 makes of it
 * (run with `mise exec -- elixir`).
 */
class DocumentationMarkdownTextTest : PlatformTestCase() {
    fun testListItemsLoseTheDocIndent() = assertDocumentationText(listOf("    * one", "    * two"), "* one\n* two\n")

    fun testACodeBlockKeepsItsExtraIndent() =
        assertDocumentationText(listOf("        code", "            nested"), "    code\n        nested\n")

    fun testBlankLinesAreKept() = assertDocumentationText(listOf("", "    * one", ""), "\n* one\n\n")

    fun testAnOutdentedContentLineIsKeptWhole() =
        assertDocumentationText(listOf("    A", "  Bcd", "    C"), "A\nBcd\nC\n")

    fun testEscapesAreDecoded() {
        assertDocumentationText(listOf("    Write `\\#{x}`, `a \\\\ b`\\", "     and \\u00e9."), "Write `#{x}`, `a \\ b` and \u00e9.\n")
        assertEquals("Write `#{x}`.\n", documentationText("~s\"\"\"\n  Write `\\#{x}`.\n  \"\"\""))
        assertEquals("Default: `&(\"#{&1} %\")`.", documentationText("~s<Default: `&(\"\\#{&1} %\")`.>"))
        assertEquals("Write `#{x}`, `a \\ b` and \"q\".", documentationText("\"Write `\\#{x}`, `a \\\\ b` and \\\"q\\\".\""))
    }

    fun testAnUppercaseSigilAnInterpolationAndAnInvalidEscapeStayAsWritten() {
        val written = "Write `\\#{x}`.\n"

        assertEquals(written, documentationText("~S\"\"\"\n  $written  \"\"\""))
        assertEquals("Write `\\#{x}`.", documentationText("~S\"Write `\\#{x}`.\""))
        assertEquals("Write `\\#{x}` #{y}.", documentationText("~s\"Write `\\#{x}` #{y}.\""))
        assertEquals("Write `\\#{x}` #{y}.\n", documentationText("\"\"\"\n  Write `\\#{x}` #{y}.\n  \"\"\""))
        assertEquals("Write \\xZ.", documentationText("\"Write \\xZ.\""))
    }

    fun testAnUppercaseSigilLosesTheBackslashBeforeItsOwnDelimiterAlone() {
        val docs = listOf(
            "~S\"\"\"\n  Write \\\"\"\"x\\\"\"\", `\\#{x}` and \\\\.\n  \"\"\"",
            "~S\"say \\\"hi\\\", `\\#{x}` and \\n\"",
            "~S(a \\) b \\( c)",
        )

        assertEquals(
            listOf("Write \"\"\"x\"\"\", `\\#{x}` and \\\\.\n", "say \"hi\", `\\#{x}` and \\n", "a ) b \\( c"),
            docs.map(::documentationText),
        )
    }

    /** A doc still being written runs to the end of the file, here past the `end` after it. */
    fun testADocWithNoClosingDelimiterIsReadToTheEnd() {
        val docs = listOf("\"Write \\n", "~s\"Write \\n", "~s(Write \\) \\n", "~S\"Write \\n", "~S(Write \\) \\n")

        assertEquals(
            listOf("Write \n", "Write \n", "Write ) \n", "Write \\n", "Write ) \\n").map { "$it\nend\n" },
            docs.map(::documentationText),
        )
    }

    /** The heredoc's lines are in a module whose closing `"""` is indented by 4 spaces. */
    private fun assertDocumentationText(lines: List<String>, expected: String) {
        val body = lines.joinToString("") { "$it\n" }
        val file = myFixture.configureByText("doc.ex", "defmodule Doc do\n  @moduledoc \"\"\"\n$body    \"\"\"\nend\n")
        val heredoc = PsiTreeUtil.findChildOfType(file, HeredocLiteral::class.java)!!

        assertEquals(expected, heredoc.documentationMarkdownText())
    }

    /** That of a `@moduledoc` given [value]. */
    private fun documentationText(value: String): String? {
        val file = myFixture.configureByText("doc.ex", "defmodule Doc do\n  @moduledoc $value\nend\n")

        return PsiTreeUtil.findChildOfType(file, AtUnqualifiedNoParenthesesCall::class.java)!!.moduleAttributeValue()!!.documentationMarkdownText()
    }
}
