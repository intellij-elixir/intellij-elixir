package org.elixir_lang.injection.markdown

import com.intellij.codeInspection.LocalInspectionEP
import com.intellij.codeInspection.LocalInspectionTool
import org.elixir_lang.PlatformTestCase

class DocumentationMarkdownInspectionTest : PlatformTestCase() {
    // Markdown has this inspection from 2026.3, and runs it only on a language it supports
    fun testALazyBlockQuoteLineIsReportedAsInAMarkdownFile() {
        if (!isPlatform263OrLater) return

        val inspection = LocalInspectionEP.LOCAL_INSPECTION.extensionList
            .single { it.getShortName() == "MarkdownLazyBlockQuoteContinuation" }
        myFixture.enableInspections(inspection.instantiateTool() as LocalInspectionTool)

        val lines = listOf("> quote", "lazy", "", "Second.")
        myFixture.configureByText("oracle.md", lines.joinToString("") { "$it\n" })
        val expected = reported()

        assertEquals("the `.md` file", listOf("lazy"), expected.map { it.second })

        myFixture.configureByText("lazy.ex", documentationSource(indented(lines, 2), 2))

        assertEquals(expected, reported())
    }

    /** Each quote warning's message, with the text it is on. */
    private fun reported(): List<Pair<String, String>> =
        myFixture.doHighlighting()
            .filter { it.description?.contains("quote", ignoreCase = true) == true }
            .map { it.description to myFixture.file.text.substring(it.startOffset, it.endOffset) }
}
