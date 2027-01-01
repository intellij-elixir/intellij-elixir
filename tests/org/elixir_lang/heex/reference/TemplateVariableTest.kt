package org.elixir_lang.heex.reference

import org.elixir_lang.code_insight.completion.shownLookupStrings
import org.elixir_lang.code_insight.highlightUsagesInFile
import org.elixir_lang.declaration.eachExpander
import org.elixir_lang.model.psi.variable.MarkedVariables
import org.elixir_lang.model.psi.variable.configureAfresh

/** A test over sources whose variables [MarkedVariables] marks, each asked with "Run the expander" off and on. */
abstract class TemplateVariableTestCase : HeexHostTestCase() {
    /** Where a template is written. */
    protected enum class Host(private val fileName: String, private val sigil: String?) {
        HEEX("page.html.heex", null),
        H_SIGIL("page_live.ex", "H"),
        EEX("page.html.eex", null),
        E_SIGIL("page_live.ex", "E");

        fun source(template: String): Pair<String, String> =
            fileName to if (sigil == null) "$template\n" else function("def show(assigns)", sigil, template)
    }

    /** Asserts each of [templates], with each statement on a line of its own, in each of [hosts]. */
    protected fun assertTemplates(
        vararg templates: String,
        hosts: List<Host> = listOf(Host.HEEX, Host.H_SIGIL),
        nameOf: (Char) -> String = { TASK }
    ) = assertSources(templates.flatMap { template -> hosts.map { it.source(onLines(template)) } }, nameOf)

    /** Asserts each of [sources], a file's name and its marked text. */
    protected fun assertSources(sources: List<Pair<String, String>>, nameOf: (Char) -> String = { TASK }, renames: Boolean = true) {
        val mismatches = mutableListOf<String>()
        eachExpander(module, testRootDisposable) {
            sources.flatMapTo(mismatches) { (fileName, marked) -> MarkedVariables(marked, nameOf).mismatches(myFixture, fileName, renames) }
        }

        assertEquals("", mismatches.distinct().joinToString("\n"))
    }

    protected companion object {
        const val TASK = "task"

        /** A module with [head], whose body is a `~`[sigil] of [template]. */
        fun function(head: String, sigil: String, template: String): String =
            inModule("$head do\n  ~$sigil'''\n${template.prependIndent("  ")}\n  '''\nend")

        fun inModule(body: String): String = "defmodule MyAppWeb.PageLive do\n${body.prependIndent("  ")}\nend\n"

        /** [template] with each tag, `<% ... %>` and `{...}` of its content on a line of its own. */
        fun onLines(template: String): String {
            val lines = mutableListOf<String>()
            var from = 0
            while (from < template.length) {
                val end = when {
                    template.startsWith("<%", from) -> template.indexOf("%>", from) + 2
                    template.startsWith("<!--", from) -> template.indexOf("-->", from) + 3
                    template[from] == '<' -> closing(template, from, '>')
                    template[from] == '{' -> closing(template, from, '}')
                    else -> template.indexOfAny(charArrayOf('<', '{'), from).let { if (it < 0) template.length else it }
                }
                lines += template.substring(from, end)
                from = end
            }

            return lines.joinToString("\n")
        }

        /** Past the [close] that ends what opens at [from] of [template], outside quotes and inner braces. */
        private fun closing(template: String, from: Int, close: Char): Int {
            var depth = 0
            var quoted = false
            for (index in from + 1 until template.length) {
                val char = template[index]
                when {
                    char == '"' -> quoted = !quoted
                    quoted -> Unit
                    char == close && depth == 0 -> return index + 1
                    char == '{' -> depth++
                    char == '}' -> depth--
                }
            }
            error("no $close in $template")
        }
    }
}

/** A variable a template binds, from its binding and from each use, in a `.heex` and a `~H`. */
class TemplateVariableTest : TemplateVariableTestCase() {
    fun testForTag() = assertTemplates(
        """<li class={1} :for={1! <- @a} :key={1.id}>{1}</li>{0}""",
        """<.box :for={1! <- @a} v={1}>{1}</.box>{0}""",
        """<.t><:col :for={1! <- @a} v={1}>{1}</:col></.t>{0}""",
        """<ul :for={1! <- @a}><li :for={2! <- 1.kids}>{2}</li>{1}</ul>""",
        """<li :for={1! <- @a}>{1}</li><li :for={2! <- @b}>{2}</li>""",
        """<p :for={1! when 1 != nil <- @a}>{1}</p>""",
        """<% 1! = @x %><li :for={2! <- 1}>{2}</li>{1}""",
        """<li :for={%{name: 1!} = row <- @a}>{1}</li>""",
    )

    /** LiveView compiles a template in an `fn`, so a `quote` round the sigil reads none of its variables. */
    fun testASigilInAQuote() = assertSources(
        listOf(
            "page_live.ex" to inModule(
                "defmacro show do\n  quote do\n    ~H\"\"\"\n" +
                    onLines("""<li class={1} :for={1! <- @a} :key={1.id}>{1}</li>{0}""").prependIndent("    ") +
                    "\n    \"\"\"\n  end\nend"
            )
        )
    )

    fun testFunctionOfThatName() {
        myFixture.addFileToProject("lib/other.ex", "defmodule Other do\n  def item(id), do: id\nend\n")

        assertTemplates("""<li :for={1! <- @a}>{1}</li>""", nameOf = { "item" })
    }

    fun testAssignOfThatName() = assertTemplates("""<li :for={1! <- @a}>{1}{@task}</li>{@task}""")

    fun testBitstringGenerator() = assertTemplates(
        """<li :for={<<1!::8, 2!::8 <- @b>>}>{1}{2}</li>{0}""",
        """<%= for <<1!::8, 2!::8 <- @b>> do %>{1}{2}<% end %>{0}""",
        nameOf = { if (it == '2') "user" else TASK }
    )

    fun testForTagAndBlock() = assertTemplates(
        """<%= for 1! <- @a do %><li :for={2! <- 1}>{2}</li>{1}<% end %>{0}""",
        """<li :for={1! <- @a}><%= if 1 do %>{1}<% end %></li>{0}""",
        """<p :for={1! <- @a}><%= for 2! <- 1 do %><p>{2}</p><% end %>{1}</p>""",
    )

    fun testLetTag() = assertTemplates(
        """<.form :let={1!} for={0}>{1}</.form>{0}""",
        """<.form :let={%{f: 1!}} for={0}>{1}</.form>{0}""",
        """<.form :let={1! when is_binary(1)} for={0}>{1}</.form>{0}""",
        """<.form :let={{1!, 1b!}} for={0}>{1}</.form>{0}""",
        """<.t :let={1!}>{1}<:col :let={2!} v={0}>{2}</:col><:col>{0}</:col></.t>""",
        """<.t><:a :for={1! <- @a} :let={2!} v={1}>{2}</:a></.t>""",
        """<A.b :let={1!}><A.b :let={2!}>{2}</A.b>{1}</A.b>""",
    )

    fun testPinnedNameReadsPastItsOwnPattern() = assertTemplates(
        """<% 1! = @x %><.t :let={{2!, ^1}}>{2}</.t>""",
        """<% 1! = @x %><.t :let={{^1, 2!} when is_atom(2)}>{2}</.t>""",
        """<% 1! = @x %><li :for={{2!, ^1} <- @a}>{2}</li>{1}""",
        """<li :for={2! <- @a}><.t :let={{3!, ^2}}>{3}</.t>{2}</li>""",
        """<% 1! = @x %><%= for {2!, ^1} <- @a do %>{2}<% end %>{1}""",
        """<% 1! = @x %><%= case @y do %><% {2!, ^1} -> %>{2}<% end %>""",
        """<% 1! = @x %><% {1b!, ^1} = @y %>{1b}""",
    )

    fun testIfTag() = assertTemplates(
        """<p class={1} :if={1! = @x}>{1}</p>{0}""",
        """<p :for={1! <- @a} :if={1}>{1}</p>""",
        """<p :if={1b! = 1 <> "!"} :for={1! <- @a}>{1b}</p>""",
        """<p class={1} :if={is_binary(1! = @x)}>{1}</p>{1}""",
        """<p class={1} :if={is_binary(1! = @x)} :for={_ <- @a}>{1}</p>{0}""",
        """<.t><:col :if={is_binary(1! = @x)}>{1}</:col><:col>{0}</:col></.t>{1}""",
        """<.t><:col :if={is_binary(1! = @x)}>{1}</:col>{0}</.t>{1}""",
    )

    fun testCondition() = assertTemplates(
        """<%= if 1! = @x do %>{1}<% else %>{1}<% end %>{0}""",
        """<%= unless 1! = @x do %>{1}<% else %>{1}<% end %>{0}""",
        """<%= case 1! = @x do %><% _ -> %>{1}<% end %>{0}""",
        """{if 1! = @x, do: 1}{0}""",
        """<b class={if 1! = @x, do: 1}>{0}</b>{0}""",
        """<.box v={if 1! = @x, do: 1}>{0}</.box>{0}""",
        """<%= if 1! = @a do %>{1}<% end %><%= if 2! = @b do %>{2}<% end %>""",
        """<%= if @c do %><%= if 1! = @a do %>{1}<% end %><%= if 2! = @b do %>{2}<% end %><% end %>""",
        """<% if 1! = @x do %>{1}<% end %>{1}""",
        """<%= if !(1! = @x) do %><% else %>{1}<% end %>{1}""",
        """<%= if x = 1! = @x do %>{1}<% end %>{1}""",
        """<%= if 1! = f(else: y = @x) do %>{1}<% end %>{1}""",
        """<%= if {:ok, 1! = _} = @x do %>{1}<% end %>{0}""",
        """<%= if 1! = Enum.find(@a, fn x = y -> x == y end) do %>{1}<% end %>{0}""",
        """<%= if 1! = @x %>{1}""",
        """<%= case 1! = @x %>{1}""",
    )

    fun testPlainEex() = assertTemplates(
        """<%= if 1! = @x do %><%= 1 %><% end %><%= 1 %>""",
        """<%= case 1! = @x do %><% _ -> %><%= 1 %><% end %><%= 1 %>""",
        """<%= if 1! = @x do %><%= 1 %><% end %><%= if 1b! = @y do %><%= 1b %><% end %>""",
        """<% 1! = @x %><% 1b! = 1 + 1 %><%= 1b %>""",
        """<% 1! = 5 %><% 1b! = 6 %><%= 1b %>""",
        """<%= for 1! <- @a do %><%= 1 %><% end %><%= 0 %>""",
        """<%= case @a do %><% 1! -> %><%= 1 %><% end %><%= 0 %>""",
        """<%= Enum.map(@a, fn 1! -> %><%= 1 %><% end) %><%= 0 %>""",
        """<%= with 1! <- @a do %><%= 1 %><% end %><%= 0 %>""",
        """<%= if @a do %><p>a</p><% 1! = @x %><%= 1 %><% end %><%= 0 %>""",
        """<% 1! = @x %><%= 1 %><%= 1 %>""",
        hosts = listOf(Host.EEX, Host.E_SIGIL),
    )

    fun testMatchLimits() = assertTemplates(
        """<li :if={@a}><% 1! = @x %>{1}</li>{0}""",
        """<li :for={_ <- @a}><% 1! = @x %>{1}</li>{0}""",
        """<.box><% 1! = @x %>{1}<:col v={0}>{0}</:col></.box>{0}""",
        """<.box v={1! = @x} w={0}>{0}</.box>{1}""",
        """<.t><:col v={1! = @x} w={0}>{0}</:col></.t>{1}""",
        """<.t><:col :if={@a} v={1! = @x}>{0}</:col></.t>{0}""",
        """<b class={1! = @x}>{1}</b>{1}""",
        """<div><% 1! = @x %></div>{1}""",
    )

    fun testTagExtents() = assertTemplates(
        """<p :for={1! <- @a}><div>{1}</div></p>{0}""",
        """<p :for={1! <- @a}><p :for={2! <- @b}>{2}</p>{1}</p>""",
        """<input :for={1! <- @a} value={1}>{0}""",
        """<div :for={1! <- @a} class={1}/>{0}""",
        """<li :for={1! <- @a}><!-- <li> </li> -->{1}</li>{0}""",
        """<p :for={1! <- @a} title="a > b </p>" class={"<p>" <> 1}>{1}</p>""",
        """<.t><:col :for={1! <- @a} v={1} /><:col :let={2!}>{2}</:col></.t>""",
        """<ul><li :for={1! <- @a}>{1}</ul>{0}""",
    )

    fun testReadOnTheRightOfAMatch() = assertTemplates(
        """<li :for={1! <- @a} class={x = 1}><% y = 1 %></li>""",
        """<%= if @a do %><li class={y = 1} :for={1! <- @b}></li><% end %>""",
        """<li :if={@a}><% 1! = @x %></li><% y = 0! %>""",
        """<% 1! = @x %><% y = 1 %>{1}""",
    )

    fun testNearestBinding() = assertTemplates("""<% 1! = @x %><% 1b! = 1 + 1 %>{1b}""")

    fun testBlocks() = assertTemplates(
        """<%= for 1! <- @a do %>{1}<% end %>{0}""",
        """<%= case @a do %><% 1! -> %>{1}<% end %>{0}""",
        """<%= with 1! <- @a do %>{1}<% end %>{0}""",
        """<%= Enum.map(@a, fn 1! -> %>{1}<% end) %>{0}""",
        """{for 1! <- @a, do: 1}{0}""",
        """{Enum.map(@a, fn 1! -> 1 end)}{0}""",
        """<%= if @a do %><% 1! = @x %>{1}<% end %>{0}""",
    )

    fun testCompletion() {
        val offered = listOf(
            "<li :for={zebra <- @a}>{ze<caret>}</li>",
            "<.t :let={zebra}>{ze<caret>}</.t>",
            "<li :for={zebra <- @a}>{zebra}</li>{ze<caret>}",
            "<.t :let={zebra}>{zebra}</.t>{ze<caret>}",
        ).flatMap { listOf(Host.HEEX.source(it), Host.H_SIGIL.source(it)) } +
            ("page_live.ex" to function("def show(zebra)", "H", "{ze<caret>}"))

        assertEquals(
            listOf(true, true, true, true, false, false, false, false, true),
            offered.map { (fileName, text) -> offersZebra(fileName, text) }
        )
    }

    fun testHighlightUsages() {
        myFixture.configureByText("page.html.heex", "<li :for={ta<caret>sk <- @a}>{task}</li>\n{task}\n")
        assertEquals(listOf("task", "task"), myFixture.highlightUsagesInFile())

        myFixture.configureByText("page_live.ex", function("def show(ta<caret>sk)", "H", "{task}\n{task}"))
        assertEquals(listOf("task", "task", "task"), myFixture.highlightUsagesInFile())
    }

    fun testTypedSegment() = assertTemplates(
        """<%= for 1! <- @a do %><%= <<1::binary>> %><% end %>""",
        """<p :for={1! <- @a}>{<<1::binary>>}</p>""",
        """<% 1! = @x %><%= <<1::binary>> %>""",
        """<.t :let={<<1!::binary>>}>{1}</.t>""",
        """<% <<1!::binary>> = @x %>{1}""",
    )

    fun testNamedLikeABitstringOption() = assertTemplates(
        """<%= for 1! <- @a do %><%= <<1::binary>> %><% end %>""",
        """<p :for={1! <- @a}>{<<1::binary>>}</p>""",
        """<.t :let={1!}>{<<1::binary>>}</.t>""",
    ) { "binary" }

    /** Whether completion offers `zebra`. */
    private fun offersZebra(fileName: String, text: String): Boolean {
        myFixture.configureAfresh(fileName, text)

        return "zebra" in myFixture.shownLookupStrings()
    }
}
