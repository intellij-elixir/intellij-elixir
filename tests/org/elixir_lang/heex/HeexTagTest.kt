package org.elixir_lang.heex

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.location
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.code_insight.singleTargetPsiUsagesAtCaretInScope
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.Use
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.ExpanderSourceRows.locationOf
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.psi.call.Call

/**
 * `<.button>` and `<Layouts.app>` name what `button(assigns)` and `Layouts.app(assigns)` would, called where the tag is
 * written, with "Run the expander" on and off, in a `~H` and in a template file.
 */
class HeexTagTest : HeexShopTestCase() {
    fun testGoToWithTheExpanderOff() = assertGoesTo(false)

    fun testGoToWithTheExpanderOn() = assertGoesTo(true)

    private fun assertGoesTo(on: Boolean) {
        val gone = answers(on, *TAGS, ask = ::goTo) ?: return
        val made = if (on) listOf("panel.html.heex:1", "root.html.heex:1") else listOf("itself", "itself")

        assertEquals(
            """
            own: own.ex:5
            imported: core_components.ex:103
            imported, end tag: core_components.ex:103
            of an alias: layouts.ex:36
            the alias: layouts.ex:1
            an outer part of the alias: demo_web.ex:1
            of an alias the template writes: cards.ex:14
            the alias the template writes: cards.ex:1
            of an alias under another name: cards.ex:14
            of the template's alias over the module's: cards.ex:14
            of the module's alias: other.ex:3
            with a default: own.ex:6, own.ex:7, own.ex:8
            a delegation: cards.ex:14
            written below its template's macro: own.ex:5
            written above its template's macro: own.ex:4
            of a full name: cards.ex:14
            of a name from Elixir: cards.ex:14
            the alias from Elixir: cards.ex:1
            undefined: itself
            undefined in a module: itself
            Kernel's: Elixir.Kernel.beam abs
            of two arguments: itself
            made from a template: ${made[0]}
            made from a template in a module: ${made[1]}
            """.trimIndent(),
            gone,
        )
    }

    /**
     * Phoenix compiles `<Shop.Other.mac />` to a capture, and Elixir captures no macro of a module not required. What a
     * template's file requires isn't known, as at a call there.
     */
    fun testAMacroOfAModuleNotRequiredHasNoTag() {
        for (on in listOf(false, true)) {
            val gone = answers(
                on,
                Row("not required", "<Shop.Other.ma<caret>c />"),
                Row("required by the module", "<Shop.Other.ma<caret>c />", "  require Shop.Other\n"),
                Row("required by the template", "<% require Shop.Other %><Shop.Other.ma<caret>c />"),
                Row("imported", "<.ma<caret>c />", "  import Shop.Other, only: [mac: 1]\n"),
                Row("after a stop", "<Shop.Other.ma<caret>c />", STOP),
                ask = ::goTo,
            ) ?: return

            assertEquals(
                "expander on: $on",
                (if (on) "not required ~H: itself\nnot required file: other.ex:4\n" else "not required: other.ex:4\n") +
                    listOf("required by the module", "required by the template", "imported", "after a stop")
                        .joinToString("\n") { "$it: other.ex:4" },
                gone,
            )
        }
    }

    /** `{own(%{})}` beside the tags, and `{form_part(%{})}`, whose head a macro writes too. */
    fun testACallInTheTemplateGoesToTheSameFunction() {
        val gone = answers(
            true,
            Row("own", "{ow<caret>n(%{})}"),
            Row("written below its template's macro", "{form<caret>_part(%{kind: 1})}", EMBEDS + FORM_PART),
            ask = ::goTo,
        ) ?: return

        assertEquals("own: own.ex:5\nwritten below its template's macro: own.ex:5", gone)
    }

    /** In a module whose run stopped above the template, a tag's function is found by its name, among components only. */
    fun testAfterAStopWithTheExpanderOn() {
        val gone = answers(true, *AFTER_A_STOP, ask = ::goTo) ?: return
        val clauses = listOf(3111, 3125, 3139, 3155).joinToString { "phoenix_component.ex:$it" }

        assertEquals(
            "own ~H: own.ex:8\nown file: own1.ex:8, own.ex:8\nimported: core_components.ex:103\na library's: $clauses",
            gone,
        )
    }

    fun testAfterAStopTheModulesOwnFunctionComesFirst() {
        val first = answers(true, AFTER_A_STOP.first()) { host ->
            intoFragment(host)
            val targets = myFixture.gotoDeclarationTargetsAtCaret().orEmpty()

            read { targets.first().destinationLine().location }
        } ?: return

        assertEquals("own: own.ex:8", first)
    }

    fun testAfterAStopWithTheExpanderOff() {
        val gone = answers(false, *AFTER_A_STOP, ask = ::goTo) ?: return

        assertEquals("own: own.ex:8\nimported: core_components.ex:103\na library's: phoenix_component.ex:3111", gone)
    }

    /** Rename and Find Usages aren't offered from a tag the name index answers, as from its call; from the `def` they are. */
    fun testRenameAndFindUsagesAfterAStop() {
        val offered = answers(
            true, *AFTER_A_STOP.copyOf(2).requireNoNulls(), Row("of a full name", "<Shop.Cards.ca<caret>rd />", STOP + OWN),
            Row("its call", "{ow<caret>n(%{})}", STOP + OWN),
            ask = ::offeredActions,
        ) ?: return

        assertEquals(
            "own: rename 0, usages 0\nimported: rename 0, usages 0\nof a full name: rename 0, usages 0\nits call: rename 0, usages 0",
            offered,
        )

        val listed = Host.entries.map { host ->
            val module = written(Row("def", "<.own />{own(%{})}", STOP + OWN), host)
            caretIn(module, "def ow<caret>n(")

            "${offeredActions(Host.FILE)}: ${usages()}".withOwnModule()
        }

        assertEquals(
            listOf("rename 1, usages 1: own.ex:14 .own, own.ex:14 own", "rename 1, usages 1: page.html.heex:1 .own, page.html.heex:1 own"),
            listed,
        )
    }

    fun testRenameFromATag() {
        for (on in listOf(false, true)) {
            shop(on) ?: return
            val path = "lib/shop/tree_$on.ex"
            val text = "defmodule Shop.Tree$on do\n  use Phoenix.Component\n\n  def foo(assigns \\\\ %{})\n\n" +
                "  def foo(%{nodes: []} = assigns) do\n    ~H\"<p></p>\"\n  end\n\n" +
                "  def foo(assigns) do\n    ~H\"\"\"\n    <.foo nodes={[1]}>x</.foo>\n    \"\"\"\n  end\nend\n"
            demoFile(path, text)
            caretIn(path, "<.fo<caret>o nodes")
            intoFragment(Host.SIGIL)

            myFixture.renameTargetAtCaret("bar")

            assertEquals("expander on: $on", text.replace("foo", "bar"), textOf(path))
        }
    }

    fun testRenameOfADelegation() {
        for (on in listOf(false, true)) for (shape in listOf("<.pas<caret>sed />{passed(%{})}", "<.passed />{pas<caret>sed(%{})}")) {
            shop(on) ?: return
            for (host in Host.entries) {
                val row = Row("", shape, PASSES)
                opened(row, host)
                val template = myFixture.file.let { InjectedLanguageManager.getInstance(project).getTopLevelFile(it) }.virtualFile
                intoFragment(host)

                myFixture.renameTargetAtCaret("sent")

                PsiDocumentManager.getInstance(project).commitAllDocuments()
                val text = FileDocumentManager.getInstance().getDocument(template)!!.text
                assertEquals("expander on: $on, $host, $shape", "<.sent />{sent(%{})}", text.lines().first { "sent(%{})" in it }.trim())
            }
        }
    }

    /** `Kernel.abs/1` is known from its `.beam` alone. */
    fun testUsagesOfACompiledFunction() {
        for (on in listOf(false, true)) {
            val listed = answers(on, Row("from the tag", "<.ab<caret>s />{abs(1)}"), Row("from the call", "<.abs />{ab<caret>s(1)}")) { host ->
                intoFragment(host)
                usages().split(", ").map { it.substringAfter(" ") }.distinct().joinToString()
            } ?: return

            assertEquals("expander on: $on", "from the tag: .abs, abs\nfrom the call: .abs, abs", listed)
        }
    }

    fun testUsagesAndRenameOfAProtocolsFunction() {
        var protocols = 0
        for (on in listOf(false, true)) for (host in Host.entries) for (from in listOf("tag", "imported tag", "call", "def")) {
            shop(on) ?: return
            val name = "Shop.Shown${++protocols}"
            val protocol = "lib/shop/shown$protocols.ex"
            demoFile(protocol, "defprotocol $name do\n  def emblem(shown)\nend\n")
            val marked = listOf("tag" to "<$name.emblem />", "call" to "{$name.emblem(%{})}", "imported tag" to "<.emblem />", "" to "{emblem(%{})}")
                .joinToString("") { (id, text) -> if (id == from) text.replace("emblem", "emb<caret>lem") else text }
            val row = Row("", marked, "  import $name\n")
            if (from == "def") {
                opened(Row("", "<caret>$marked", row.before), host)
            } else {
                opened(row, host)
            }
            val template = InjectedLanguageManager.getInstance(project).getTopLevelFile(myFixture.file).virtualFile
            if (from == "def") caretIn(protocol, "def emb<caret>lem") else intoFragment(host)
            val label = "expander on: $on, $host, from the $from"

            assertEquals(label, "emblem, emblem, .emblem, emblem", usages().split(", ").joinToString { it.substringAfter(" ") })

            myFixture.renameTargetAtCaret("crest")

            PsiDocumentManager.getInstance(project).commitAllDocuments()
            val text = FileDocumentManager.getInstance().getDocument(template)!!.text
            assertEquals(
                label,
                "<$name.crest />{$name.crest(%{})}<.crest />{crest(%{})}",
                text.lines().first { "crest" in it }.trim(),
            )
            assertEquals(label, "defprotocol $name do\n  def crest(shown)\nend\n", textOf(protocol))
        }
    }

    /** Elixir reads `src_\u00B5`, with a micro sign, as `src_\u03BC`. */
    fun testUsagesAndRenameOfAProtocolsFunctionWrittenWithAMicroSign() {
        var protocols = 0
        for (on in listOf(false, true)) for (host in Host.entries) {
            shop(on) ?: return
            val name = "Shop.Micro${++protocols}"
            val protocol = "lib/shop/micro$protocols.ex"
            val told = "lib/shop/told$protocols.ex"
            demoFile(protocol, "defprotocol $name do\n  def src_\u00B5(shown)\nend\n")
            demoFile(told, "defmodule Shop.Told$protocols do\n  @doc \"\"\"\n      iex> $name.src_\u00B5(1)\n      iex> apply($name, :src_\u00B5, [1])\n  \"\"\"\n  def told, do: 1\nend\n")
            val row = Row("", "<caret><$name.src_\u00B5 />{$name.src_\u00B5(%{})}<.src_\u00B5 />{src_\u00B5(%{})}", "  import $name\n")
            opened(row, host)
            val template = InjectedLanguageManager.getInstance(project).getTopLevelFile(myFixture.file).virtualFile
            caretIn(protocol, "def src<caret>_")

            assertEquals(
                "expander on: $on, $host",
                "src_\u00B5, src_\u00B5, src_\u00B5, src_\u00B5, .src_\u00B5, src_\u00B5".split(", ").sorted(),
                usages().split(", ").map { it.substringAfter(" ") }.sorted(),
            )

            myFixture.renameTargetAtCaret("crest")

            PsiDocumentManager.getInstance(project).commitAllDocuments()
            val text = FileDocumentManager.getInstance().getDocument(template)!!.text
            assertEquals(
                "expander on: $on, $host",
                listOf("<$name.crest />{$name.crest(%{})}<.crest />{crest(%{})}", "iex> $name.crest(1)", "iex> apply($name, :crest, [1])"),
                listOf(text.lines().first { "$name.crest" in it }.trim()) + textOf(told).lines().subList(2, 4).map { it.trim() },
            )
        }
    }

    /** `Badge` is the module an `alias` in the template names, over the one the module's `alias` does. */
    fun testUsagesOfAModuleTheTemplateAliases() {
        for (on in listOf(false, true)) for ((written, name) in listOf("" to "Badge", ", as: C" to "C")) {
            shop(on) ?: return
            for (host in Host.entries) {
                val (app, other) = aliased(host, written, name)
                val at = if (host == Host.SIGIL) "used.ex:7" else "used.html.heex:1"
                val module = listOf("$at ${app.uppercase()}.Badge") + List(if (name == "C") 0 else 3) { "$at Badge" }
                val function = List(3) { "$at show" }

                assertEquals(
                    "expander on: $on, $host, as $name",
                    listOf(module.joinToString(), function.joinToString(), "used.ex:3 ${other.uppercase()}.Badge").joinToString("\n"),
                    listOf("$app.ex" to "${app.uppercase()}.Bad<caret>ge", "$app.ex" to "def sh<caret>ow", "$other.ex" to "${other.uppercase()}.Bad<caret>ge")
                        .joinToString("\n") { (file, marked) -> caretIn("lib/$file", marked).let { usages() } },
                )
            }
        }
    }

    fun testRenameOfAModuleTheTemplateAliases() {
        for (on in listOf(false, true)) for ((written, name) in listOf("" to "Badge", ", as: C" to "C")) for (host in Host.entries) {
            shop(on) ?: return
            val (app, _, path) = aliased(host, written, name)
            caretIn("lib/$app.ex", "${app.uppercase()}.Bad<caret>ge")

            myFixture.renameTargetAtCaret("${app.uppercase()}.Chip")

            val renamed = if (name == "C") "C" else "Chip"
            assertEquals(
                "expander on: $on, $host",
                "<% alias ${app.uppercase()}.Chip$written %>{$renamed.show(%{})}<$renamed.show>b</$renamed.show>",
                textOf(path).lines().first { "show" in it }.trim(),
            )
        }
    }

    fun testRenameOfAFunctionOfAModuleTheTemplateAliases() {
        for (on in listOf(false, true)) for ((written, name) in listOf("" to "Badge", ", as: C" to "C")) for (host in Host.entries) {
            shop(on) ?: return
            val (app, _, path) = aliased(host, written, name)
            caretIn("lib/$app.ex", "def sh<caret>ow")

            myFixture.renameTargetAtCaret("display")

            assertEquals(
                "expander on: $on, $host",
                "<% alias ${app.uppercase()}.Badge$written %>{$name.display(%{})}<$name.display>b</$name.display>",
                textOf(path).lines().first { "display" in it }.trim(),
            )
        }
    }

    /** Quick Documentation at a tag shows what it does at the call written the same way. */
    fun testDocumentationOfATagIsItsCalls() {
        for (on in listOf(false, true)) {
            shop(on) ?: return
            for (host in Host.entries) for ((tag, call) in DOCUMENTED) {
                opened(call, host)
                val called = documentation(host)
                opened(tag, host)
                val tagged = documentation(host)
                val label = "expander on: $on, $host, ${tag.id}"

                assertEquals(label, called.replace(MODULE_NUMBER, "M"), tagged.replace(MODULE_NUMBER, "M"))
                // A function only a macro made has no documentation with the setting off, as nothing finds it.
                assertEquals(label, on || "made" !in tag.id, tagged.isNotEmpty())
            }
        }
    }

    /** On each part of a tag's alias, what the call shows on the same part of its: the module that ends there. */
    fun testDocumentationOfATagsAlias() {
        shop(false) ?: return
        demoFile("lib/shop/twin.ex", TWIN)
        demoFile("lib/shop/twin_again.ex", TWIN)
        for (on in listOf(false, true)) {
            shop(on)
            for (host in Host.entries) for ((alias, shows) in ALIASES) {
                val shown = listOf("<$alias.app />", "{$alias.app(%{})}").map { shape ->
                    opened(Row("", shape, "$OWN  alias DemoWeb.Layouts, as: L\n"), host)
                    documentation(host)
                }
                val label = "expander on: $on, $host, $alias"

                assertEquals(label, shown[1], shown[0])
                if (shows == null) assertEquals(label, "", shown[0]) else assertTrue("$label: ${shown[0]}", shows in shown[0])
            }
        }
    }

    /** Two files define `Shop.Twice`: `card/1` is made from a template in one, and written in the other. */
    fun testAFunctionOfAModuleTwoFilesDefineGoesToBoth() {
        shop(true) ?: return
        demoFile("lib/shop/twice/card.html.heex", "<p>card</p>")
        demoFile("lib/shop/twice.ex", "defmodule Shop.Twice do\n  use Phoenix.Component\n  embed_templates \"twice/*\"\nend\n")
        demoFile("lib/shop/twice_again.ex", "defmodule Shop.Twice do\n  use Phoenix.Component\n  def card(assigns), do: ~H\"<b></b>\"\nend\n")

        val gone = answers(true, Row("tag", "<Shop.Twice.ca<caret>rd />"), Row("call", "{Shop.Twice.ca<caret>rd(%{})}"), ask = ::goTo)

        assertEquals("tag: card.html.heex:1, twice_again.ex:3\ncall: card.html.heex:1, twice_again.ex:3", gone)
    }

    /** A delegation a macro writes comes before what it delegates to, which is written: another function's head. */
    fun testAPlacedDelegationComesBeforeItsTarget() {
        demo() ?: return
        demoFile("lib/target.ex", "defmodule OdTarget do\n  def show(x), do: x\nend\n")
        demoFile(
            "lib/macro.ex",
            "defmodule OdMacro do\n  defmacro __using__(_) do\n    quote do\n      defdelegate show(x), to: OdTarget\n    end\n  end\nend\n",
        )
        demoFile("lib/use.ex", "defmodule OdUse do\n  use OdMacro\n  def go, do: show(1)\nend\n")
        caretIn("lib/use.ex", "do: sh<caret>ow(1)")
        val call = PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.caretOffset), Call::class.java)!!

        val results = read { Resolved.results(Resolved.projection(Use.of(call)!!, false)).map { locationOf(it.element!!) } }

        assertEquals(listOf("macro.ex:4", "target.ex:2"), results)
    }

    private fun offeredActions(host: Host): String {
        intoFragment(host)

        return "rename ${myFixture.renameTargetsAtCaret().size}, usages ${myFixture.searchTargetsAtCaret(project).size}"
    }

    private fun documentation(host: Host): String {
        intoFragment(host)

        return myFixture.quickDocumentationAtCaret(project).orEmpty()
    }

    /** What Find Usages at the caret lists in the project: each usage's file, line and text. */
    @Suppress("UnstableApiUsage")
    private fun usages(): String {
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

    private fun textOf(path: String): String {
        PsiDocumentManager.getInstance(project).commitAllDocuments()

        return FileDocumentManager.getInstance().getDocument(file(path))!!.text
    }

    private var pairs = 0

    /**
     * Two `Badge` modules, the first aliased in the template, by [written], and the second in the module that holds it, each
     * called [name]: their files' names, and the path of the file the template is in.
     */
    private fun aliased(host: Host, written: String, name: String): Triple<String, String, String> {
        val n = ++pairs
        val app = "ma$n"
        val other = "mo$n"
        for (it in listOf(app, other)) {
            demoFile("lib/$it.ex", "defmodule ${it.uppercase()}.Badge do\n  use Phoenix.Component\n  def show(assigns), do: ~H\"<b></b>\"\nend\n")
        }
        val markup = "<% alias ${app.uppercase()}.Badge$written %>{$name.show(%{})}<$name.show>b</$name.show>"
        val head = "defmodule Used$n do\n  use Phoenix.Component\n  alias ${other.uppercase()}.Badge$written\n"
        val path = if (host == Host.SIGIL) "lib/used$n/used.ex" else "lib/used$n/used/used.html.heex"
        if (host == Host.SIGIL) {
            demoFile(path, "$head\n  def page(assigns) do\n    ~H\"\"\"\n    $markup\n    \"\"\"\n  end\nend\n")
        } else {
            demoFile(path, markup)
            demoFile("lib/used$n/used.ex", "$head  embed_templates \"used/*\"\nend\n")
        }

        return Triple(app, other, path)
    }

    private companion object {
        val MODULE_NUMBER = Regex("M\\d+")
        const val OTHER_AS_CARDS = "  alias Shop.Other, as: Cards\n"

        val TAGS = arrayOf(
            Row("own", "<.ow<caret>n />"),
            Row("imported", "<.but<caret>ton>x</.button>"),
            Row("imported, end tag", "<.button>x</.but<caret>ton>"),
            Row("of an alias", "<Layouts.ap<caret>p flash={@flash} />"),
            Row("the alias", "<Lay<caret>outs.app flash={@flash} />"),
            Row("an outer part of the alias", "<Demo<caret>Web.Layouts.app flash={@flash} />"),
            Row("of an alias the template writes", "<% alias Shop.Cards %><Cards.ca<caret>rd />"),
            Row("the alias the template writes", "<% alias Shop.Cards %><Ca<caret>rds.card />"),
            Row("of an alias under another name", "<% alias Shop.Cards, as: C %><C.ca<caret>rd />"),
            Row("of the template's alias over the module's", "<% alias Shop.Cards %><Cards.ca<caret>rd />", OTHER_AS_CARDS),
            Row("of the module's alias", "<Cards.ca<caret>rd />", OTHER_AS_CARDS),
            Row("with a default", "<.dfl<caret>t />"),
            Row("a delegation", "<.pas<caret>sed />", PASSES),
            Row("written below its template's macro", "<.for<caret>m_part kind=\"a\" />", EMBEDS + FORM_PART),
            Row("written above its template's macro", "<.for<caret>m_part kind=\"a\" />", FORM_PART + EMBEDS),
            Row("of a full name", "<Shop.Cards.ca<caret>rd />"),
            Row("of a name from Elixir", "<Elixir.Shop.Cards.ca<caret>rd />"),
            Row("the alias from Elixir", "<Elixir.Shop.Ca<caret>rds.card />"),
            Row("undefined", "<.no<caret>pe />"),
            Row("undefined in a module", "<Shop.Cards.no<caret>pe />"),
            Row("Kernel's", "<.ab<caret>s />"),
            Row("of two arguments", "<.hel<caret>per />", "  import Shop.Cards\n"),
            Row("made from a template", "<.pan<caret>el />", EMBEDS),
            Row("made from a template in a module", "<Layouts.ro<caret>ot />"),
        )

        const val TWIN = "defmodule Shop.Twin do\n  @moduledoc \"A twin.\"\n  def app(assigns), do: assigns\nend\n"

        /** An alias, and what the documentation of the part at the caret says, `null` where there is none. */
        val ALIASES = listOf(
            "Lay<caret>outs" to "This module holds layouts and related functionality",
            "Layouts<caret>" to "This module holds layouts and related functionality",
            "L<caret>" to "This module holds layouts and related functionality",
            "Demo<caret>Web.Layouts" to "The entrypoint for defining your web interface",
            "DemoWeb<caret>.Layouts" to "The entrypoint for defining your web interface",
            "DemoWeb.Lay<caret>outs" to "This module holds layouts and related functionality",
            // Read from a `.beam`.
            "Str<caret>ing" to "Strings in Elixir",
            // No module, two modules, and a module without a `@moduledoc`.
            "Sh<caret>op.Cards" to null,
            "Shop.Tw<caret>in" to null,
            "Shop.Ca<caret>rds" to null,
        )

        val AFTER_A_STOP = arrayOf(
            Row("own", "<.ow<caret>n />", STOP + OWN),
            Row("imported", "<.but<caret>ton />", STOP + OWN),
            Row("a library's", "<.li<caret>nk />", STOP + OWN),
        )

        val DOCUMENTED = listOf(
            Row("own", "<.ow<caret>n />") to Row("", "{ow<caret>n(%{})}"),
            Row("of an alias", "<Layouts.ap<caret>p />") to Row("", "{Layouts.ap<caret>p(%{})}"),
            Row("with a default", "<.dfl<caret>t />") to Row("", "{dfl<caret>t(%{})}"),
            Row("a delegation", "<.pas<caret>sed />", PASSES) to Row("", "{pas<caret>sed(%{})}", PASSES),
            Row("made from a template", "<.pan<caret>el />", EMBEDS) to Row("", "{pan<caret>el(%{})}", EMBEDS),
            Row("made from a template in a module", "<Layouts.ro<caret>ot />") to Row("", "{Layouts.ro<caret>ot(%{})}"),
            Row("after a stop", "<.but<caret>ton />", STOP + OWN) to Row("", "{but<caret>ton(%{})}", STOP + OWN),
        )
    }
}
