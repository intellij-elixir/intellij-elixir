package org.elixir_lang.heex

import com.intellij.injected.editor.EditorWindow
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.search.GlobalSearchScope
import org.elixir_lang.code_insight.completion.chooseItem
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.code_insight.singleTargetPsiUsagesAtCaretInScope
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.DemoTemplateTestCase
import org.elixir_lang.injection.markdown.topLevelEditorText

/**
 * A component's tag in a module of the Phoenix demo, beside `Shop.Cards` and `Shop.Other`: written in a `~H` of the
 * module, and in a template file the module embeds.
 */
abstract class HeexShopTestCase : DemoTemplateTestCase() {
    protected enum class Host { SIGIL, FILE }

    /** [shape], markup with a caret, in a module `own.ex` whose body starts with [before], from line 3. */
    protected class Row(val id: String, val shape: String, val before: String = OWN)

    private var modules = 0
    private var set = false

    /**
     * What [ask] gives with the caret in each of [rows], a line a row, or a line a host where they differ, with "Run the
     * expander" [on] or off; `null` on a leg other than the demo's lock's.
     */
    protected fun answers(on: Boolean, vararg rows: Row, ask: (Host) -> String): String? {
        shop(on) ?: return null

        return rows.joinToString("\n") { row ->
            val (sigil, file) = Host.entries.map { host -> opened(row, host).let { ask(host) }.withOwnModule() }

            if (sigil == file) "${row.id}: $sigil" else "${row.id} ~H: $sigil\n${row.id} file: $file"
        }
    }

    /** The demo with the shop's modules, and "Run the expander" [on] or off; `null` on a leg other than its lock's. */
    protected fun shop(on: Boolean): Unit? {
        if (!set) {
            demo() ?: return null
            demoFile("lib/shop/cards.ex", CARDS)
            demoFile("lib/shop/other.ex", OTHER)
            set = true
        }
        if (on) enableExpander(myFixture.testRootDisposable) else disableExpander(myFixture.testRootDisposable)

        return Unit
    }

    /** The name of the last module [written] wrote as `own.ex`, where another's is `own1.ex`, by its number. */
    protected fun String.withOwnModule(): String = replace("own$modules.ex", "own.ex")

    /** Writes [row]'s module as [written] does, and opens the file that holds its markup at the caret. */
    protected fun opened(row: Row, host: Host) {
        val module = written(row, host)

        when (host) {
            Host.SIGIL -> caretIn(module, row.shape.replace("\n", "\n    "))
            Host.FILE -> caretIn("${module.removeSuffix(".ex")}/page.html.heex", row.shape)
        }
    }

    /** Writes [row]'s module, and its template in [host], and gives the module's path. */
    protected fun written(row: Row, host: Host): String {
        val directory = "lib/shop/m${++modules}"
        val module = "$directory/own$modules.ex"
        val head = "defmodule Shop.M$modules do\n  use DemoWeb, :html\n${row.before}"
        val markup = row.shape.replace("<caret>", "")
        if ("own_parts" in row.before) {
            for (part in listOf("show", "panel", "form_part")) demoFile("$directory/own_parts/$part.html.heex", "<p>{@kind}</p>")
        }

        when (host) {
            Host.SIGIL ->
                demoFile(module, "$head  def page(assigns) do\n    ~H\"\"\"\n    ${markup.replace("\n", "\n    ")}\n    \"\"\"\n  end\nend\n")
            Host.FILE -> {
                demoFile(module, "$head  embed_templates \"own$modules/*\"\nend\n")
                demoFile("${module.removeSuffix(".ex")}/page.html.heex", markup)
            }
        }

        return module
    }

    /** Makes the fragment around the caret the fixture's file, as an action gets it; in a template file, nothing. */
    protected fun intoFragment(host: Host) {
        if (host == Host.FILE) return
        myFixture.configureFromExistingVirtualFile(myFixture.file.virtualFile)
        check(myFixture.editor is EditorWindow) { "no fragment at the caret" }
    }

    /** Where Go To Declaration at the caret lands, as [landed] writes it. */
    protected fun goTo(host: Host): String {
        intoFragment(host)

        return landed()
    }

    protected fun offeredActions(host: Host): String {
        intoFragment(host)

        return "rename ${myFixture.renameTargetsAtCaret().size}, usages ${myFixture.searchTargetsAtCaret(project).size}"
    }

    protected fun documentation(host: Host): String {
        intoFragment(host)

        return myFixture.quickDocumentationAtCaret(project).orEmpty()
    }

    /** What Find Usages at the caret lists in the project: each usage's file, line and text. */
    @Suppress("UnstableApiUsage")
    protected fun usages(): String {
        val injection = InjectedLanguageManager.getInstance(project)

        return myFixture.singleTargetPsiUsagesAtCaretInScope(project, GlobalSearchScope.projectScope(project))
            .filterNot { it.declaration }
            .map { usage ->
                val top = injection.getTopLevelFile(usage.file)
                val at = injection.injectedToHost(usage.file, usage.range)

                Triple(top.name, at.startOffset, "${lineOfUsage(top to at)} ${at.subSequence(top.viewProvider.contents)}")
            }
            .sortedWith(compareBy({ it.first }, { it.second }))
            .joinToString { it.third }
    }

    /** What completion offers at the caret. */
    protected fun names(): String = shown().sorted().joinToString(" ").ifEmpty { "none" }

    /** The line the caret is on, with it. */
    protected fun line(): String = myFixture.topLevelEditorText().lines().first { "<caret>" in it }.trim()

    /** [line] once the item completion offers as [name] is chosen. */
    protected fun inserted(name: String): String {
        myFixture.chooseItem(null, name)

        return line()
    }

    protected companion object {
        const val CARDS = "defmodule Shop.Cards do\n  use Phoenix.Component\n\n  @doc \"A card.\"\n" +
            "  attr :tone, :string, values: ~w(plain bold), doc: \"How it looks\"\n  attr :size, :integer, examples: [1, 2], default: 1\n" +
            "  attr :wide, :boolean\n  attr :tags, :list, required: true\n  attr :rest, :global, include: ~w(href)\n" +
            "  slot :top, doc: \"On top\" do\n    attr :side, :string, values: [\"left\", \"right\"], doc: \"Which side\"\n  end\n" +
            "  slot :inner_block, required: true\n  def card(assigns), do: ~H\"<p></p>\"\n\n" +
            "  def plain(value), do: value\n  def helper(a, b), do: {a, b}\n  def bare(assigns), do: assigns\n" +
            "  attr :label, :string\n  def told(%{label: _} = given), do: given\n" +
            "  defdelegate passed(assigns), to: Shop.Other, as: :card\n  defdelegate gone(socket), to: Shop.Other, as: :card\nend\n"
        const val OTHER = "defmodule Shop.Other do\n  use Phoenix.Component\n  def card(assigns), do: ~H\"<i></i>\"\n" +
            "  defmacro mac(assigns), do: assigns\n  def helper(assigns), do: assigns\nend\n"

        /** `own/1` on line 5, and `dflt`'s head and clauses on 6, 7 and 8. */
        const val OWN = "  @doc \"Mine.\"\n  attr :kind, :string\n  def own(assigns), do: ~H\"<b></b>\"\n" +
            "  def dflt(assigns \\\\ %{})\n  def dflt(%{a: 1} = assigns), do: ~H\"<b></b>\"\n  def dflt(assigns), do: ~H\"<i></i>\"\n"

        /** Three lines at which a module's run stops. */
        const val STOP = "  case Regex.named_captures(~r/(?<a>x)/, \"x\") do\n    %{\"a\" => _} -> def zz(a), do: a\n  end\n"

        const val EMBEDS = "  embed_templates \"own_parts/*\"\n"

        /** `form_part/1`'s attribute and head, its body the template [EMBEDS] makes it of. */
        const val FORM_PART = "  attr :kind, :string\n  def form_part(assigns)\n"
        const val PASSES = "  defdelegate passed(assigns), to: Shop.Cards, as: :card\n"
    }
}
