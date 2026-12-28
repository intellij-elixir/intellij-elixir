package org.elixir_lang.injection

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import org.elixir_lang.annotator.highlightedErrors
import org.elixir_lang.intellij_elixir.refactoring.InPlaceSymbolRenameTestCase
import org.elixir_lang.settings.ElixirExperimentalSettings

/** The `\` Elixir drops before a template sigil's terminator is no part of the template. */
class SigilEscapedTerminatorTest : InPlaceSymbolRenameTestCase() {
    private var originalEnableHtmlInjection = false

    override fun setUp() {
        super.setUp()
        val settings = ElixirExperimentalSettings.instance
        originalEnableHtmlInjection = settings.state.enableHtmlInjection
        settings.state.enableHtmlInjection = true
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
        InjectedLanguageManager.getInstance(project).registerMultiHostInjector(ElixirSigilInjector(), testRootDisposable)
    }

    override fun tearDown() {
        try {
            ElixirExperimentalSettings.instance.state.enableHtmlInjection = originalEnableHtmlInjection
        } finally {
            super.tearDown()
        }
    }

    fun testNoError() {
        val escaped = listOf(
            "~H\"{f(\\\"a\\\")}\"",
            "~H\"<%= f(\\\"a\\\") %>\"",
            "~E\"<%= f(\\\"a\\\") %>\"",
            "~L\"<%= f(\\\"a\\\") %>\"",
            "~H|{f(1) \\|> f()}|",
            heredoc("H", "{f(\\\"\"\"\na\n\\\"\"\")}"),
            heredoc("H", "<p title={f(\\\"\"\"\na\n\\\"\"\")}>x</p>"),
            heredoc("H", "<%= f(\\\"\"\"\na\n\\\"\"\") %>"),
            heredoc("E", "<%= f(\\\"\"\"\na\n\\\"\"\") %>"),
            heredoc("L", "<%= f(\\\"\"\"\na\n\\\"\"\") %>"),
        )
        val kept = listOf(
            "~H\"<p class=\\\"a\\\">x</p>\"",
            heredoc("H", "{f(~s(\\\"\"\"))}"),
            heredoc("H", "{f(~s(a\\\"\"\"b))}"),
            heredoc("E", "<%= f(~s(\\\"\"\")) %>"),
            "~H[{f(\"\\]\")}]",
            "~H/<br\\/>/",
            "~H(<p>a \\) b</p>)",
            "~H[<p title=\"a\\]b\">{f(1)}</p>]",
            "~E(<p>a \\) b</p>)",
        )

        val failures = (escaped + kept).mapIndexedNotNull { index, sigil ->
            val errors = errors("n$index.ex", sigil)

            "$sigil shows $errors".takeIf { errors.isNotEmpty() }
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    /** Elixir refuses each of these. */
    fun testRefusedStaysAnError() {
        val failures = listOf(
            "~H(<%= f(\"\\)\") %>)",
            "~E(<%= f(\"a\\)\") %>)",
            "~H(<%= f\\(1\\) %>)",
            heredoc("H", "{f(\\\"a\\\")}"),
        ).mapIndexedNotNull { index, sigil -> "$sigil shows no error".takeIf { errors("r$index.ex", sigil).isEmpty() } }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    fun testRenameAcrossTheEscape() {
        myFixture.configureByText("m.ex", renameModule("shown").replace("defp shown", "defp sh<caret>own"))
        val host = InjectedLanguageManager.getInstance(project).getTopLevelFile(myFixture.file)

        inPlaceRenameAtCaret("printed")

        assertEquals(renameModule("printed"), text(host))
    }

    fun testTypingBesideTheEscape() {
        val source = "x = ~H\"{f(\\\"a\\\")}\"\n"
        val offsets = Regex("\\\\\"").findAll(source).flatMap { listOf(it.range.first, it.range.last + 1) }.toList()

        val failures = offsets.mapIndexedNotNull { index, offset ->
            myFixture.configureByText("t$index.ex", source.substring(0, offset) + "<caret>" + source.substring(offset))
            val host = InjectedLanguageManager.getInstance(project).getTopLevelFile(myFixture.file)

            myFixture.type('z')

            val typed = text(host)
            val expected = source.substring(0, offset) + "z" + source.substring(offset)
            "at $offset: $typed".takeIf { typed != expected }
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    private fun renameModule(name: String) = """
        defmodule C do
          def render(assigns) do
            ~H"{\"a\"}{$name(\"b\")}{\"c\"}{$name(1)}"
          end

          defp $name(x), do: x
        end
    """.trimIndent()

    private fun heredoc(sigil: String, body: String) = "~$sigil\"\"\"\n$body\n\"\"\""

    private fun errors(name: String, sigil: String): List<String?> {
        myFixture.configureByText(name, "x = $sigil\n")

        return myFixture.highlightedErrors().map { it.second }
    }

    private fun text(host: PsiFile): String {
        PsiDocumentManager.getInstance(project).commitAllDocuments()

        return host.viewProvider.document.text
    }
}
