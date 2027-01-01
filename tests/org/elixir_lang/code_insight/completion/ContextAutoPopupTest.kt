package org.elixir_lang.code_insight.completion

import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.testFramework.fixtures.CompletionAutoPopupTester
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import org.elixir_lang.code_insight.enter.textWithCarets
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.heex.HeexLanguage
import org.elixir_lang.injection.markdown.assertNoProblems
import org.elixir_lang.injection.markdown.compare
import org.elixir_lang.language_level.atLanguageLevel
import org.elixir_lang.psi.scope.WalkTestSupport

/** Where the list opens by itself after `%`, `@`, `~` and `::`, and what typing on past it leaves. */
class ContextAutoPopupTest : ExpanderSettingTestCase() {
    private lateinit var tester: CompletionAutoPopupTester

    override fun runInDispatchThread(): Boolean = false

    override fun setUp() {
        super.setUp()
        tester = CompletionAutoPopupTester(myFixture)
        myFixture.addFileToProject("lib/shop/catalog/product.ex", "defmodule Shop.Catalog.Product do\n  defstruct [:name]\nend\n")
    }

    fun testTheListOpens() = onTheWalkOffTheEdt(::assertTheListOpens)
    fun testTheListOpensWithTheExpanderOn() = expanderOnOffTheEdt(::assertTheListOpens)

    private fun assertTheListOpens() = check(
        inBody("x = ▮", "%", "Product"),
        inBody("f(▮)", "%", "Product"),
        inBody("[▮]", "%", "Product"),
        inBody("\"#{▮}\"", "%", "Product"),
        inModule("def f(▮), do: 1", "%", "Product"),
        inBody("▮", "@", "limit"),
        inBody("x = ▮", "~", "s"),
        inBody("<<x▮>>", "::", "binary"),
        inBody("<<a, x▮, b>>", "::", "binary"),
        inBody("<<(x▮)>>", "::", "binary"),
        // a type's `::` opens nothing, which leaves the letter after it to open its own list
        inModule("@spec run(x) ▮", "::S", "String"),
    )

    fun testTheListStaysShut() = onTheWalkOffTheEdt(::assertTheListStaysShut)
    fun testTheListStaysShutWithTheExpanderOn() = expanderOnOffTheEdt(::assertTheListStaysShut)

    private fun assertTheListStaysShut() = check(
        inBody("# ▮", "%"),
        inBody("# ▮", "@"),
        inBody("%Product{ # ▮\n    }", "%"),
        inBody("%Product{ # ▮\n    }", "@"),
        inBody("\"▮\"", "%"),
        inBody("~s(▮)", "%"),
        inBody("\"\"\"\n    text ▮\n    \"\"\"", "@"),
        inBody("?▮", "%"),
        inBody("?▮", "@"),
        inBody("?\\▮", "@"),
        inBody(":shop▮", "@"),
        inBody("▮", "%{"),
        inBody("[a▮]", ": "),
        inBody("[a▮]", ":"),
        inModule("@spec run(x) ▮", "::"),
        inBody("<<x::size(y▮)>>", "::"),
    )

    fun testTheListStaysShutInATemplate() = onTheWalkOffTheEdt(::assertTheListStaysShutInATemplate)
    fun testTheListStaysShutInATemplateWithTheExpanderOn() = expanderOnOffTheEdt(::assertTheListStaysShutInATemplate)

    private fun assertTheListStaysShutInATemplate() = check(
        Row("<%= ▮ %>\n", "@", file = "a.html.eex"),
        Row("<%= x ▮\n", "%>", file = "a.html.eex"),
        Row("<%= ▮ %>\n", "@", file = "a.html.heex"),
        Row("<%= x ▮\n", "%>", file = "a.html.heex"),
        Row("<p>{▮}</p>\n", "@", file = "a.html.heex"),
        inBody("~H\"\"\"\n    <p>{▮}</p>\n    \"\"\"", "@"),
    )

    fun testTheListStaysShutInAnInjectedTemplate() = onTheWalkOffTheEdt(::assertTheListStaysShutInAnInjectedTemplate)
    fun testTheListStaysShutInAnInjectedTemplateWithTheExpanderOn() =
        expanderOnOffTheEdt(::assertTheListStaysShutInAnInjectedTemplate)

    private fun assertTheListStaysShutInAnInjectedTemplate() =
        WalkTestSupport.withHeexInjection(project, testRootDisposable) {
            for (place in listOf("<p>{▮}</p>", "<p><%= ▮ %></p>")) {
                check(inBody("~H\"\"\"\n    $place\n    \"\"\"", "@"))
                assertEquals(HeexLanguage.INSTANCE, runInEdtAndGet { myFixture.file.viewProvider.baseLanguage })
            }
        }

    fun testTheNextCharacterListsItsOwnNames() = onTheWalkOffTheEdt(::assertTheNextCharacterListsItsOwnNames)
    fun testTheNextCharacterListsItsOwnNamesWithTheExpanderOn() = expanderOnOffTheEdt(::assertTheNextCharacterListsItsOwnNames)

    private fun assertTheNextCharacterListsItsOwnNames() = check(
        inBody("x = ▮", "%_", "__MODULE__"),
        inBody("x = ▮", "~s", "\"\"\""),
        inBody("x = ▮", "%S", "Shop.Catalog.Product"),
        inBody("▮", "@d", "default"),
        inBody("<<x▮>>", "::b", "binary"),
    )

    fun testALetterThatBeginsALongerSigilKeepsItsName() = onTheWalkOffTheEdt(::assertALetterThatBeginsALongerSigilKeepsItsName)
    fun testALetterThatBeginsALongerSigilKeepsItsNameWithTheExpanderOn() =
        expanderOnOffTheEdt(::assertALetterThatBeginsALongerSigilKeepsItsName)

    /** Elixir takes `XY` from 1.15 and `X1` from 1.17, and never `call` or a name of another arity. */
    private fun assertALetterThatBeginsALongerSigilKeepsItsName() = assertNoProblems {
        for ((elixir, definition, typed, name) in listOf(
            listOf("1.20.4", "def sigil_XY(string, _), do: string", "~X", "XY"),
            listOf("1.15.0", "def sigil_XY(string, _), do: string", "~X", "XY"),
            listOf("1.14.5", "def sigil_XY(string, _), do: string", "~X", "\"\"\""),
            listOf("1.17.0", "def sigil_X1(string, _), do: string", "~X", "X1"),
            listOf("1.16.3", "def sigil_X1(string, _), do: string", "~X", "\"\"\""),
            listOf("1.20.4", "def sigil_XY(string), do: string", "~X", "\"\"\""),
            listOf("1.20.4", "defp sigil_call(string, _), do: string", "~c", "\"\"\""),
        )) {
            atLanguageLevel(project, elixir) { compareLists(inModule("$definition\n  def f, do: ▮", typed, name)) }
        }
    }

    /** `8` is in `utf8`, which Enter would write in its place. */
    fun testASizeListsNothing() = onTheWalkOffTheEdt(::assertASizeListsNothing)
    fun testASizeListsNothingWithTheExpanderOn() = expanderOnOffTheEdt(::assertASizeListsNothing)

    private fun assertASizeListsNothing() = assertNoProblems {
        compareLists(inBody("<<x▮>>", "::8"), inBody("<<x▮>>", "::16"))
        compareLeft("<<\n      x▮\n    >>", "::16\n", "<<\n      x::16\n      ▮\n    >>")
    }

    fun testTypingStraightThroughLeavesWhatIsTyped() = onTheWalkOffTheEdt(::assertTypingStraightThroughLeavesWhatIsTyped)
    fun testTypingStraightThroughLeavesWhatIsTypedWithTheExpanderOn() =
        expanderOnOffTheEdt(::assertTypingStraightThroughLeavesWhatIsTyped)

    /** The plugin writes the closer of a sigil's `/` and of a `<<`, and neither is typed over. */
    private fun assertTypingStraightThroughLeavesWhatIsTyped() = assertNoProblems {
        for (typed in listOf(
            "%{a: 1}", "~s(a)", "@doc \"a\"", "@spec run(x) :: y", "a ~> b", "%Shop.Catalog.Product{}",
        )) compareLeft("▮", typed, "$typed▮")
        compareLeft("▮", "~r/a/", "~r/a/▮/")
        compareLeft("▮", "<<x::8>>", "<<x::8>>▮>>")
        compareLeft("▮", "<<x::binary>>", "<<x::binary>>▮>>")
        compareLeft("▮", "<<x :: binary>>", "<<x :: binary>>▮>>")
    }

    /**
     * [typed] at the `▮` of [text] in [file] leaves a list that offers [name], or none where [name] is `null`.
     */
    private data class Row(val text: String, val typed: String, val name: String? = null, val file: String = "page.ex")

    private fun inModule(text: String, typed: String, name: String? = null) = Row(module(text), typed, name)

    private fun inBody(text: String, typed: String, name: String? = null) = inModule(body(text), typed, name)

    private fun module(text: String) =
        "defmodule Page do\n  alias Shop.Catalog.Product\n\n  defstruct [:a]\n\n  @limit 1\n  @default 2\n\n  $text\nend\n"

    private fun body(text: String) = "def f(x) do\n    $text\n  end"

    private fun check(vararg rows: Row) = assertNoProblems { compareLists(*rows) }

    private fun MutableList<String>.compareLists(vararg rows: Row) {
        for ((text, typed, name, file) in rows) {
            val offered = type(text, typed, file) { myFixture.lookup?.let { myFixture.lookupElementStrings.orEmpty() } }
            val row = "$typed in $file at ${text.substringBefore("▮").substringAfterLast("\n")}▮"

            when {
                name == null -> compare(row, "no list", offered?.take(5)?.toString() ?: "no list")
                offered == null -> compare(row, "a list with $name", "no list")
                name !in offered -> compare(row, "a list with $name", offered.take(20).toString())
            }
        }
    }

    private fun MutableList<String>.compareLeft(text: String, typed: String, left: String) =
        compare(typed, module(body(left)), type(module(body(text)), typed, "page.ex") { myFixture.textWithCarets() })

    /** [answer] once [typed] is typed at the `▮` of [text], a character at a time, each list waited for. */
    private fun <T> type(text: String, typed: String, file: String, answer: () -> T): T {
        runInEdtAndWait {
            LookupManager.getInstance(project).hideActiveLookup()
            myFixture.configureByText(file, text.replace("▮", "<caret>"))
        }
        tester.runWithAutoPopupEnabled { tester.typeWithPauses(typed) }

        return runInEdtAndGet(answer)
    }
}
