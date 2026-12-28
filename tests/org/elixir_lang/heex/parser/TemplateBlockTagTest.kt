package org.elixir_lang.heex.parser

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.ElixirTypes
import org.elixir_lang.psi.Sigil
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.expander.cancelledAfter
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

    fun testWhatFollowsTheOpening() = assertParses(
        rows(FIRST_CLAUSES + LATER_CLAUSES + KEYWORDS + PLAIN_EXPRESSIONS, OPENINGS + " ") +
            rows(FIRST_CLAUSES + PLAIN_EXPRESSIONS, SEMICOLONS) +
            rows(ENDS, listOf("\t", "", " ")),
        heexOnly = rows(CLAUSES_IN_THEIR_OWN_TAGS, OPENINGS + " ")
    )

    fun testBetweenTheTags() = assertParses(
        rows(FIRST_CLAUSES + LATER_CLAUSES + KEYWORDS + PLAIN_EXPRESSIONS, OPENINGS + " ", GAPS),
        heexOnly = rows(CLAUSES_IN_THEIR_OWN_TAGS, OPENINGS + " ", GAPS)
    )

    fun testRefusedAfterTheOpening() = assertEach(
        rows(LATER_CLAUSES + KEYWORDS + RESCUE_AND_CATCH + FN_END, SEMICOLONS)
    ) { errors -> "no error".takeIf { errors == 0 } }

    fun testMissingEnds() = assertEach(
        listOf(
            "<%= if @a do %>",
            "<%= if @a do %>t<% else %>",
            "<%= for x <- @a do %>",
            "<%= case @a do %><% _ -> %>"
        ).map { opening -> List(DEPTH) { opening }.joinToString("\n") + "\nx" },
        count = ::withinBudget
    ) { errors -> "no error".takeIf { errors == 0 } }

    fun testLongComment() = assertEach(
        listOf(
            "<%!-- a --%><p>x</p>",
            "<%!--\n  a\n--%>\n<p>x</p>",
            "<%!-- a %> b --%>",
            "<%!-- <%= x %> --%>",
            "<%= case @a do %><%!-- c --%><% 1 -> %>t<% end %>"
        ),
        hosts = Host.entries
    ) { errors -> "$errors errors".takeIf { errors != 0 } }

    fun testUnfinishedLongComment() {
        val source = "<p>x</p>\n<%!-- a %>\n<b>y</b>"
        val failures = myFixture.withSigilInjection {
            Host.entries.mapNotNull { host ->
                val template = template(host, source)
                val rest = template.viewProvider.findElementAt(template.textLength - 3, ElixirLanguage)

                when {
                    errors(template) == 0 -> "${host.name}: no error"
                    rest?.node?.elementType != ElixirTypes.EEX_COMMENT ->
                        "${host.name}: the rest is ${rest?.node?.elementType}, not a comment"

                    else -> null
                }
            }
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    fun testEmptyBraces() {
        val rows = listOf("<p>a {} b</p>", "<p>%{}</p>", "<p id={}>x</p>", "<p>{ }</p>", "<p>{# c\n}</p>")
        val failures = myFixture.withSigilInjection {
            listOf(Host.HEEX, Host.H_SIGIL).flatMap { host ->
                rows.mapNotNull { row ->
                    val count = errors(template(host, row))
                    "${host.name}: ${row.replace("\n", "\\n")}: $count errors".takeIf { count != 0 }
                } + listOfNotNull("${host.name}: `{` alone has no error".takeIf { errors(template(host, "<p>{</p>")) == 0 })
            }
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    private fun assertParses(sources: List<String>, heexOnly: List<String> = emptyList()) =
        assertEach(sources, heexOnly) { errors -> "$errors errors".takeIf { errors != 0 } }

    private fun assertParses(vararg sources: String, heexOnly: List<String> = emptyList()) =
        assertParses(sources.toList(), heexOnly)

    /** [places] with `▸` as each of [openings] in a `<%`, after each of [gaps]. */
    private fun rows(places: List<String>, openings: List<String>, gaps: List<String> = listOf("")) =
        places.flatMap { place -> openings.flatMap { opening -> gaps.map { gap -> place.replace("▸", "$gap<%$opening") } } }

    /** Fails with every row, in every host, that [problem] finds fault with. */
    private fun assertEach(
        sources: List<String>,
        heexOnly: List<String> = emptyList(),
        hosts: List<Host> = Host.entries - Host.L_SIGIL,
        count: (Host, String) -> Int = ::errorCount,
        problem: (Int) -> String?
    ) {
        val failures = myFixture.withSigilInjection {
            hosts.flatMap { host ->
                val rows = if (host.isEex) sources else sources + heexOnly

                rows.mapNotNull { source ->
                    problem(count(host, source))?.let { "${host.name}: ${source.replace("\n", "\\n")}: $it" }
                }
            }
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    /** The errors in the Elixir root of [source] as [host]. */
    private fun errorCount(host: Host, source: String): Int {
        val template = template(host, source)
        val elixir = checkNotNull(template.viewProvider.getPsi(ElixirLanguage)) { "no Elixir root in ${template.name}" }

        return PsiTreeUtil.findChildrenOfType(elixir, PsiErrorElement::class.java).size
    }

    /** The errors in every root of [template]. */
    private fun errors(template: PsiFile): Int =
        template.viewProvider.allFiles.sumOf { PsiTreeUtil.findChildrenOfType(it, PsiErrorElement::class.java).size }

    /** [source] as [host] reads it. */
    private fun template(host: Host, source: String): PsiFile {
        val name = "block_tag_${files++}.${host.extension}"
        val sigilName = host.sigilName ?: return myFixture.configureByText(name, source)
        myFixture.configureByText(name, sigil(source.replace("\n", "\n    "), sigilName))
        val manager = InjectedLanguageManager.getInstance(project)
        val sigilElement = PsiTreeUtil.findChildOfType(manager.getTopLevelFile(myFixture.file), Sigil::class.java)!!

        return manager.getInjectedPsiFiles(sigilElement).orEmpty().map { it.first.containingFile }.distinct().single()
    }

    /** [errorCount], cancelled where it runs past the budget, so an exponential parse fails rather than hangs. */
    private fun withinBudget(host: Host, source: String): Int =
        cancelledAfter(BUDGET_SECONDS) { errorCount(host, source) }

    private fun lines(vararg tags: String) = tags.joinToString("\n")

    private fun inIf(body: String) = "<%= if @a do %>$body<% end %>"

    private var files = 0

    private enum class Host(val extension: String, val isEex: Boolean, val sigilName: String? = null) {
        EEX("html.eex", true),
        HEEX("html.heex", false),
        H_SIGIL("ex", false, "H"),
        E_SIGIL("ex", true, "E"),
        L_SIGIL("ex", true, "L")
    }

    private companion object {
        const val DEPTH = 20
        const val BUDGET_SECONDS = 30L

        val OPENINGS = listOf("\t", "", "\n", "\n    ", "\n\n", " # note\n", "\n# note\n", "\n# a\n# b\n")
        val SEMICOLONS = listOf(";", "\n;\n")
        val GAPS = listOf("\n    ", "\n<%# c %>\n", "\n<%!-- c --%>\n")

        val FIRST_CLAUSES = listOf(
            "<%= case @a do %>▸_ -> %>t<% end %>",
            "<%= cond do %>▸@a -> %>t<% end %>"
        )
        val LATER_CLAUSES = listOf(
            "<%= case @a do %><% 1 -> %>s▸_ -> %>t<% end %>",
            "<%= Enum.map([1], fn 1 -> %>t▸_ -> %>u<% end) %>"
        )
        val KEYWORDS = listOf(
            "<%= if @a do %>t▸else %>u<% end %>",
            "<%= if @a do %><b><%= @a %></b>▸else %>u<% end %>",
            "<%= try do %>t▸after %>u<% end %>",
            "<%= receive do %><% 1 -> %>s▸after 0 -> %>u<% end %>"
        )
        val RESCUE_AND_CATCH = listOf(
            "<%= try do %>t▸rescue %><% _ -> %>u<% end %>",
            "<%= try do %>t▸catch %><% _ -> %>u<% end %>"
        )
        val CLAUSES_IN_THEIR_OWN_TAGS = RESCUE_AND_CATCH + "<%= with 1 <- @a do %>t<% else %>▸_ -> %>u<% end %>"
        val PLAIN_EXPRESSIONS = listOf(
            "<%= if @a do %>▸x = 1 %><%= x %><% end %>",
            "<%= case @a do %><% _ -> %>▸x = 1 %><%= x %><% end %>",
            "<p>a</p>▸x = 1 %><%= x %>"
        )
        val FN_END = listOf("<%= Enum.map([1], fn _ -> %>t▸end) %>")
        val ENDS = listOf("<%= if @a do %>t▸end %>") + FN_END
    }
}
