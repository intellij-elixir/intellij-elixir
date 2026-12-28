package org.elixir_lang.heex.parser

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.expander.cancelledAfter
import org.elixir_lang.heex.reference.injectedHeexRoots
import org.elixir_lang.model.psi.config.withSigilInjection
import org.elixir_lang.model.psi.words.sigil

class TemplateBlockTagTest : PlatformTestCase() {
    fun testSilentTagFirst() = assertParses(
        "<%= if @a do %><% x = 1 %><%= x %><% end %>",
        lines("<%= if @a do %>", "<% x = 1 %>", "<%= x %>", "<% end %>"),
        "<%= for i <- @l do %>\n  <% x = i %>\n  <%= x %>\n<% end %>",
        inIf("<% to_string(1) %>t"),
        inIf("<% alias A.B %><%= B.c() %>"),
        inIf("<% import A %><%= c() %>"),
        inIf("<% x = 1 %>"),
        inIf("<% x = 1 %><% y = x %><%= y %>"),
        inIf("<% x = 1 %><% else %><% y = 1 %><%= y %>"),
        inIf("<% if @b do %>t<% end %>"),
        inIf("<% z = if @b do %>t<% end %><%= z %>"),
        inIf("<% Enum.each(@l, fn i -> %><%= i %><% end) %>"),
        inIf("<% case @b do %><% 1 -> %>t<% _ -> %>u<% end %>"),
        inIf("<% if @b do %><% if @c do %><% if @d do %><% x = 1 %><% end %><% end %><% end %>"),
        inIf("<% f = fn x -> x end %><%= f.(1) %>"),
        inIf("<% x = case 1 do 1 -> 2 end %><%= x %>")
    )

    fun testNameBoundInTheFirstTag() {
        val source = "<%= if @ok do %><% total = 1 %><%= total %><% end %>"
        val declaration = source.indexOf("total")
        val use = source.lastIndexOf("total")
        val failures = listOf("html.eex", "html.heex").flatMap { extension ->
            myFixture.configureByText("bound.$extension", source.substring(0, use) + "<caret>" + source.substring(use))
            val targets = myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { it.destination?.textRange?.startOffset }
            val errors = myFixture.doHighlighting(HighlightSeverity.ERROR).map { it.description }

            listOfNotNull(
                "$extension: Go To Declaration gave $targets, not $declaration".takeIf { targets != listOf(declaration) },
                "$extension: errors $errors".takeIf { errors.isNotEmpty() }
            )
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    fun testEmptySection() = assertParses(
        "<%= case @a do %><% 1 -> %>t<% _ -> %><% end %>",
        "<%= case @a do %><% 1 -> %><% _ -> %>t<% end %>",
        "<%= if @a do %>t<% else %><% end %>",
        "<%= if @a do %><% else %><% end %>",
        "<%= Enum.map(@l, fn _ -> %><% end) %>",
        inIf("<% %>")
    )

    fun testCommentBeforeTheFirstClause() = assertParses(
        "<%= case @a do %><%# c %><% 1 -> %>t<% _ -> %>u<% end %>",
        lines("<%= case @a do %>", "<%# c %>", "<% 1 -> %>t", "<% _ -> %>u", "<% end %>"),
        lines("<%= case @a do %>", "<%# c %>", "<%# d %>", "<% 1 -> %>t", "<% _ -> %>u", "<% end %>"),
        heexOnly = listOf(
            lines("<%= case @a do %>", "<%!-- c --%>", "<% 1 -> %>t", "<% _ -> %>u", "<% end %>"),
            lines("<%= case @a do %>", "<%!-- c --%>", "<%!-- d --%>", "<% 1 -> %>t", "<% _ -> %>u", "<% end %>")
        )
    )

    fun testBlockTagAfterASection() = assertParses(
        "<%= try do %>t<% rescue _ -> %>u<% after %>v<% end %>",
        "<%= try do %>t<% rescue _ -> %><% after %><% end %>",
        "<%= try do %>t<% after %>u<% rescue _ -> %>v<% end %>",
        "<%= try do %>t<% after %><% rescue _ -> %>v<% end %>",
        "<%= try do %>t<% else %>u<% after %>v<% end %>"
    )

    fun testFirstClauseInItsOwnTag() = assertParses(
        "<%= with 1 <- @a do %>t<% else %><% _ -> %>u<% end %>",
        lines("<%= with 1 <- @a do %>", "t", "<% else %>", "<% _ -> %>", "u", "<% end %>"),
        "<%= with 1 <- @a do %>t<% else %><% :error -> %>u<% _ -> %>v<% end %>",
        "<%= with 1 <- @a do %>t<% else %><%# c %><% _ -> %>u<% end %>",
        "<%= try do %>t<% rescue %><% _ -> %>u<% after %>v<% end %>",
        "<%= try do %>t<% catch %><% _ -> %>u<% end %>",
        "<%= receive do %>\n<% after %>\n<% 0 -> %>timeout<% end %>"
    )

    fun testClausesAndBodies() = assertParses(
        "<%= case @a do %><% 1 -> %>t<% _ -> %>u<% end %>",
        lines("<%= case @a do %>", "<% 1 -> %>t", "<% _ -> %>u", "<% end %>"),
        "<%= cond do %><% @a -> %>t<% true -> %>u<% end %>",
        lines("<%= cond do %>", "<% @a -> %>t", "<% true -> %>u", "<% end %>"),
        "<%= for i <- @l, reduce: 0 do %><% acc -> %><%= acc + i %><% end %>",
        lines("<%= for i <- @l, reduce: 0 do %>", "<% acc -> %>", "<%= acc + i %>", "<% end %>"),
        "<%= case @a do %><% x when x > 1 and x < 3 -> %>t<% _ -> %>u<% end %>",
        "<%= cond do %><% Enum.any?(@l, fn i -> i end) -> %>t<% end %>",
        "<%= Enum.map(@l, fn x -> %><% y = x %><%= y %><% end) %>",
        "<%= if @a do %><% end %>",
        "<%= if @a do %><% else %>u<% end %>",
        inIf("<%= 1 %>"),
        inIf("<%# c %>t"),
        inIf("<% %>t"),
        inIf("t<% x = 1 %>"),
        inIf("t<% else %><% x = 1 %><%= x %>"),
        inIf("t<% else %><% f = fn x -> x end %><%= f.(1) %>")
    )

    fun testStillAnError() = assertEach(
        listOf(
            "<%= case @a do %>z<% 1 -> %>t<% _ -> %>u<% end %>",
            "<%= case @a do %><%# c %>z<% 1 -> %>t<% end %>",
            "<%= case @a do %>z<%# c %><% 1 -> %>t<% end %>",
            "<%= with 1 <- @a do %>t<% else %>z<% _ -> %>u<% end %>",
            "<%= if @a do %><% x = 1 %><%= x %>"
        )
    ) { errors -> "no error".takeIf { errors == 0 } }

    fun testUnfinishedTag() = assertEach(
        listOf(
            inIf("<% x = %><%= y %>"),
            inIf("<% foo( %><%= y %>"),
            inIf("t<% x = %><%= y %>"),
            inIf("t<% foo( %><%= y %>")
        )
    ) { errors -> "$errors errors, not 1".takeIf { errors != 1 } }

    fun testDeepNest() {
        val opening = "<% if @a do %>".repeat(DEPTH) + "<% x = 1 %>"
        val closed = opening + "<% end %>".repeat(DEPTH)
        val oneEndMissing = opening + "<% end %>".repeat(DEPTH - 1)

        assertEach(listOf(closed), count = ::withinBudget) { errors -> "$errors errors, not 0".takeIf { errors != 0 } }
        assertEach(listOf(oneEndMissing), count = ::withinBudget) { errors -> "$errors errors, not 1".takeIf { errors != 1 } }
    }

    fun testMissingEnds() = assertEach(
        listOf(
            "<%= if @a do %>",
            "<%= if @a do %>t<% else %>",
            "<%= for x <- @a do %>",
            "<%= case @a do %><% _ -> %>"
        ).map { opening -> List(DEPTH) { opening }.joinToString("\n") + "\nx" },
        count = ::withinBudget
    ) { errors -> "no error".takeIf { errors == 0 } }

    private fun assertParses(vararg sources: String, heexOnly: List<String> = emptyList()) =
        assertEach(sources.toList(), heexOnly) { errors -> "$errors errors".takeIf { errors != 0 } }

    /** Fails with every row, in every host, that [problem] finds fault with. */
    private fun assertEach(
        sources: List<String>,
        heexOnly: List<String> = emptyList(),
        count: (Host, String) -> Int = ::errorCount,
        problem: (Int) -> String?
    ) {
        val failures = myFixture.withSigilInjection {
            Host.entries.flatMap { host ->
                val rows = if (host == Host.EEX) sources else sources + heexOnly

                rows.mapNotNull { source ->
                    problem(count(host, source))?.let { "${host.name}: ${source.replace("\n", "\\n")}: $it" }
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

    /** [errorCount], cancelled where it runs past the budget, so an exponential parse fails rather than hangs. */
    private fun withinBudget(host: Host, source: String): Int =
        cancelledAfter(BUDGET_SECONDS) { errorCount(host, source) }

    private fun lines(vararg tags: String) = tags.joinToString("\n")

    private fun inIf(body: String) = "<%= if @a do %>$body<% end %>"

    private var files = 0

    private enum class Host(val extension: String) {
        EEX("html.eex"),
        HEEX("html.heex"),
        H_SIGIL("ex")
    }

    private companion object {
        const val DEPTH = 20
        const val BUDGET_SECONDS = 30L
    }
}
