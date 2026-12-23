package org.elixir_lang.heex.parser

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.heex.reference.injectedHeexRoots
import org.elixir_lang.model.psi.config.withSigilInjection
import org.elixir_lang.model.psi.words.sigil

class TemplateBlockTagTest : PlatformTestCase() {
    fun testEmptySection() = assertParses(
        "<%= case @a do %><% 1 -> %>t<% _ -> %><% end %>",
        "<%= case @a do %><% 1 -> %><% _ -> %>t<% end %>",
        "<%= if @a do %>t<% else %><% end %>",
        "<%= if @a do %><% else %><% end %>",
        "<%= Enum.map(@l, fn _ -> %><% end) %>",
        inIf("<% %>")
    )

    private fun assertParses(vararg sources: String) =
        assertEach(sources.toList()) { errors -> "$errors errors".takeIf { errors != 0 } }

    /** Fails with every row, in every host, that [problem] finds fault with. */
    private fun assertEach(
        sources: List<String>,
        problem: (Int) -> String?
    ) {
        val failures = myFixture.withSigilInjection {
            Host.entries.flatMap { host ->
                sources.mapNotNull { source ->
                    problem(errorCount(host, source))?.let { "${host.name}: ${source.replace("\n", "\\n")}: $it" }
                }
            }
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    /** The errors in the Elixir root of [source] as [host]. */
    private fun errorCount(host: Host, source: String): Int {
        val name = "block_tag_${files++}.${host.extension}"
        val template: PsiFile = if (host == Host.H_SIGIL) {
            myFixture.configureByText(name, sigil(source.replace("\n", "\n    ")))
            myFixture.injectedHeexRoots().single()
        } else {
            myFixture.configureByText(name, source)
        }
        val elixir = checkNotNull(template.viewProvider.getPsi(ElixirLanguage)) { "no Elixir root in ${template.name}" }

        return PsiTreeUtil.findChildrenOfType(elixir, PsiErrorElement::class.java).size
    }

    private fun inIf(body: String) = "<%= if @a do %>$body<% end %>"

    private var files = 0

    private enum class Host(val extension: String) {
        EEX("html.eex"),
        HEEX("html.heex"),
        H_SIGIL("ex")
    }
}
