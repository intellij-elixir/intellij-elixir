package org.elixir_lang.code_insight.completion

import com.intellij.codeInsight.lookup.LookupElement
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.language_level.atLanguageLevel

/**
 * Completion in the lists Elixir reads as `name: arity`: `import`'s `only:` and `except:`, `defoverridable`,
 * `@compile inline:` and `@dialyzer`. Each offers one entry for each arity of a name the list can hold, less those it
 * already has, and nothing else, but for an attribute after an `@` where one can hold the list.
 */
class FunctionArityCompletionTest : ExpanderSettingTestCase() {
    fun testAnImportsListOffersTheModulesFunctionsAndMacros() =
        onTheWalk { assertOffered(IMPORTS + (SPLICED to "")) }

    fun testAnImportsListOffersTheModulesFunctionsAndMacrosWithTheExpanderOn() =
        withTheExpanderOn { assertOffered(IMPORTS + (SPLICED to "spread: 2")) }

    fun testDefoverridableOffersTheModulesOwnDefinitions() = onTheWalk { assertOffered(OVERRIDABLES) }

    fun testDefoverridableOffersTheModulesOwnDefinitionsWithTheExpanderOn() =
        withTheExpanderOn { assertOffered(OVERRIDABLES) }

    fun testAnAttributesListOffersTheModulesOwnFunctions() = onTheWalk { assertOffered(ATTRIBUTES) }

    fun testAnAttributesListOffersTheModulesOwnFunctionsWithTheExpanderOn() =
        withTheExpanderOn { assertOffered(ATTRIBUTES) }

    fun testWhereNoEntryCanStandNoneIsOffered() = onTheWalk { assertNoEntryOffered() }

    fun testWhereNoEntryCanStandNoneIsOfferedWithTheExpanderOn() = withTheExpanderOn { assertNoEntryOffered() }

    fun testInAQuoteDefoverridableOffersWhatTheQuoteDefines() = onTheWalk { assertQuotesOwn() }

    /** No module uses the quote, so nothing places it. */
    fun testInAQuoteDefoverridableOffersWhatTheQuoteDefinesWithTheExpanderOn() = withTheExpanderOn { assertQuotesOwn() }

    fun testInAUsedQuoteDefoverridableOffersWhatTheQuoteDefines() = onTheWalk { assertUsedQuotesOwn() }

    fun testInAUsedQuoteDefoverridableOffersWhatTheQuoteDefinesWithTheExpanderOn() =
        withTheExpanderOn { assertUsedQuotesOwn() }

    fun testInAUsedQuoteAnImportsListOffersTheModulesFunctions() = onTheWalk { assertUsedQuotesImport(QUOTED_MODULES) }

    fun testInAUsedQuoteAnImportsListOffersTheModulesFunctionsWithTheExpanderOn() =
        withTheExpanderOn { assertUsedQuotesImport(QUOTED_MODULES + QUOTED_ATOM_MEMBERS) }

    /** One module that uses the quote defines `total/1` as a macro, the next as a function, which alone can be inlined. */
    fun testInAUsedQuoteAnAttributesListOffersAFunctionThatIsAMacroInAnotherModuleWithTheExpanderOn() =
        withTheExpanderOn { assertContainsElements(shown(INLINING_QUOTE), "total: 1") }

    /** One module that uses the quote defines `total/2`, the next the same with a default, which gives it `total/1` too. */
    fun testInAUsedQuoteAListOffersAnArityThatOneModuleGivesWithTheExpanderOn() =
        withTheExpanderOn {
            myFixture.addFileToProject("basket.ex", BASKET)
            myFixture.addFileToProject("order.ex", ORDER)

            assertEquals(
                SHARED_QUOTES.joinToString("\n") { "$it => total: 1, total: 2" },
                SHARED_QUOTES.joinToString("\n") { statement ->
                    "$statement => ${shown(STATEMENT_QUOTE.replace("STATEMENT", statement)).sorted().joinToString()}"
                },
            )
        }

    fun testAnArityADefaultGivesIsOfferedBesideTheDefinitionThatReplacesIts() = onTheWalk { assertReplacedDefinitions() }

    fun testAnArityADefaultGivesIsOfferedBesideTheDefinitionThatReplacesItsWithTheExpanderOn() =
        withTheExpanderOn { assertReplacedDefinitions() }

    fun testAnErlangBehavioursImportOffersItsBehaviourInfoBefore115() = onTheWalk { assertErlangBehavioursInfo() }

    fun testAnErlangBehavioursImportOffersItsBehaviourInfoBefore115WithTheExpanderOn() =
        withTheExpanderOn { assertErlangBehavioursInfo() }

    fun testANestedDialyzerListOffersEntriesBefore112() = onTheWalk { assertNestedDialyzerLists() }

    fun testANestedDialyzerListOffersEntriesBefore112WithTheExpanderOn() = withTheExpanderOn { assertNestedDialyzerLists() }

    fun testAnAttributeThatHoldsTheListStaysOffered() = onTheWalk { assertHoldingAttributes() }

    fun testAnAttributeThatHoldsTheListStaysOfferedWithTheExpanderOn() = withTheExpanderOn { assertHoldingAttributes() }

    fun testAnEntryIsWrittenWithItsArity() = onTheWalk { assertWritten() }

    fun testAnEntryIsWrittenWithItsArityWithTheExpanderOn() = withTheExpanderOn { assertWritten() }

    fun testAnImportsModuleStaysOffered() = onTheWalk { assertImportsModule() }

    fun testAnImportsModuleStaysOfferedWithTheExpanderOn() = withTheExpanderOn { assertImportsModule() }

    /** Each statement of [rows] in [SHOP]'s body offers exactly the entries it is paired with. */
    private fun assertOffered(rows: List<Pair<String, String>>) =
        assertEquals(
            rows.joinToString("\n") { (statement, entries) -> "$statement => $entries" },
            rows.joinToString("\n") { (statement, _) -> "$statement => ${shown(shop(statement)).sorted().joinToString()}" },
        )

    private fun assertNoEntryOffered() =
        assertEquals(
            NO_ENTRIES.joinToString("\n") { "$it => " },
            NO_ENTRIES.joinToString("\n") { statement ->
                "$statement => ${shown(shop(statement)).filter { ENTRY.matches(it) }.joinToString()}"
            },
        )

    private fun assertQuotesOwn() = assertEquals(listOf("init: 1"), shown(QUOTE))

    private fun assertUsedQuotesOwn() {
        val entries = shown("$QUOTE\ndefmodule User do\n  use Gen\nend\n")

        assertContainsElements(entries, "init: 1")
        assertDoesntContain(entries, "__using__: 1")
    }

    private fun assertUsedQuotesImport(modules: List<String>) {
        for (module in modules) {
            val quote = IMPORTING_QUOTE.replace("MODULE", module)

            assertEquals(module, listOf("add: 2", "add: 3"), shown("${shop("")}\n$quote\ndefmodule User do\n  use Gen\nend\n").sorted())
        }
    }

    private fun assertWritten() =
        assertEquals(
            WRITTEN.joinToString("\n") { (statement, _, written) -> "$statement => $written" },
            WRITTEN.joinToString("\n") { (statement, entry, _) -> "$statement => ${written(shop(statement), entry)}" },
        )

    private fun assertImportsModule() = assertContainsElements(shown(shop("import Shop.Ma<caret>")), "Math")

    private fun assertHoldingAttributes() =
        assertEquals(
            HELD_LISTS.joinToString("\n") { "$it => funs" },
            HELD_LISTS.joinToString("\n") { statement ->
                "$statement => ${shown(shop("@funs [init: 1]\n  $statement")).filter { it == "funs" }.joinToString()}"
            },
        )

    private fun assertErlangBehavioursInfo() =
        assertEquals(
            listOf("1.14.5" to listOf("behaviour_info: 1"), "1.15.0" to emptyList()),
            listOf("1.14.5", "1.15.0").map { version ->
                version to atLanguageLevel(project, version) { shown(shop("import :gen_server, only: [behaviour_i<caret>]")) }
            },
        )

    /** Dialyzer reads a list in `@dialyzer`'s lists, and a list of warnings' names; Elixir refuses both from 1.12. */
    private fun assertNestedDialyzerLists() {
        val offered = mapOf("1.11.4" to "init: 2, inner: 1", "1.12.0" to "")

        assertEquals(
            NESTED_DIALYZER.flatMap { statement -> offered.map { (version, entries) -> "$version $statement => $entries" } }.joinToString("\n"),
            NESTED_DIALYZER.flatMap { statement ->
                offered.keys.map { version ->
                    val entries = atLanguageLevel(project, version) { shown(shop(statement)).filter { ENTRY.matches(it) } }
                    "$version $statement => ${entries.sorted().joinToString()}"
                }
            }.joinToString("\n"),
        )
    }

    private fun assertReplacedDefinitions() =
        assertEquals(
            listOf("f: 1, f: 2", "f: 1, f: 2"),
            listOf(
                REPLACING.replace("LIST", "@compile inline: [<caret>]"),
                REPLACING.replace("LIST", "") + "defmodule User do\n  import Over, only: [<caret>]\nend\n",
            ).map { shown(it).sorted().joinToString() },
        )

    /** What each item completion shows at `<caret>` in [text] reads as. */
    private fun shown(text: String): List<String> {
        configure(text)
        // No lookup opens where nothing is offered.
        if (myFixture.shownLookupStrings().isEmpty()) return emptyList()

        return myFixture.shownLookup().items.map(::itemText)
    }

    /** The caret's line, the caret marked, once the item that reads [entry] is chosen at `<caret>` in [text]. */
    private fun written(text: String, entry: String): String {
        configure(text)
        if (myFixture.shownLookupStrings().isEmpty()) return "nothing offered"
        val lookup = myFixture.shownLookup()
        lookup.currentItem = lookup.items.firstOrNull { itemText(it) == entry }
            ?: return "no $entry in ${lookup.items.take(5).map(::itemText)}"
        myFixture.finishLookup('\n')
        val before = myFixture.editor.document.text.substring(0, myFixture.caretOffset)
        val after = myFixture.editor.document.text.substring(myFixture.caretOffset)

        return before.substringAfterLast('\n') + "<caret>" + after.substringBefore('\n')
    }

    private fun itemText(item: LookupElement): String = shownPresentation(item).itemText.orEmpty()

    private fun configure(text: String) {
        myFixture.configureByText("shop.ex", text)
    }

    private fun shop(statement: String): String = SHOP.replace("STATEMENT", statement)

    private companion object {
        /** An entry as the list shows it. */
        val ENTRY = Regex(".+: \\d+")

        val SHOP = """
            defmodule Shop.Math do
              def add(a, b), do: a + b
              def add(a, b, c), do: a + b + c
              def scale(a, by \\ 2), do: a * by
              defp hidden(a), do: a
              defmacro twice(a), do: a
            end

            defmodule Shop.Spliced do
              args = [quote(do: a), quote(do: b)]
              def spread(unquote_splicing(args)), do: {unquote_splicing(args)}
            end

            defmodule :"Elixir.Shop.math" do
              def add(a, b), do: a + b
              def add(a, b, c), do: a + b + c
            end

            defmodule :"Elixir.Shop.a.nil" do
              def add(a, b), do: a + b
              def add(a, b, c), do: a + b + c
            end

            defmodule Shop.Money do
              import Kernel, except: [+: 2, ++: 2, -: 1, -: 2]

              def a + b, do: {a, b}
              def a ++ b, do: {a, b}
              def -a, do: a
              def a - b, do: {a, b}
              def a ~> b, do: {a, b}
            end

            defmodule Shop.Odd do
              def unquote(:"hello world")(a), do: a
              def unquote(:alias)(a), do: a
            end

            defmodule Shop.Whole do
              def fetch!(a), do: a
              def fetch!(a, b), do: {a, b}
              def valid?(a), do: a
            end

            defmodule Shop do
              import Shop.Math

              def init(a), do: a
              def init(a, b), do: {a, b}
              defp inner(a), do: a
              defmacro into(a), do: a

              STATEMENT
            end

        """.trimIndent()

        val QUOTED_MODULES = listOf("S.Math", "S.{Math}", "Shop.{Math}", "S.{:Math}")

        /** Only the expander reads such an atom under an alias. */
        val QUOTED_ATOM_MEMBERS = listOf("S.{:\"Elixir.math\"}", "S.{:\"a.nil\"}")

        val IMPORTING_QUOTE = """
            defmodule Gen do
              defmacro __using__(_) do
                quote do
                  alias Shop, as: S
                  import MODULE, only: [ad<caret>]
                end
              end
            end
        """.trimIndent()

        val QUOTE = """
            defmodule Gen do
              defmacro __using__(_) do
                quote do
                  def init(x), do: x
                  defoverridable <caret>
                end
              end
            end

        """.trimIndent()

        val INLINING_QUOTE = """
            defmodule Gen do
              defmacro __using__(_) do
                quote do
                  @compile inline: [<caret>]
                end
              end
            end

            defmodule Basket do
              use Gen
              defmacro total(a), do: a
            end

            defmodule Order do
              use Gen
              def total(a), do: a
            end

        """.trimIndent()

        val SHARED_QUOTES = listOf(
            "@compile inline: [<caret>]",
            "import __MODULE__.Price, only: [<caret>]",
            "import __MODULE__.Price, except: [to<caret>]",
        )

        val STATEMENT_QUOTE = """
            defmodule Gen do
              defmacro __using__(_) do
                quote do
                  STATEMENT
                end
              end
            end

        """.trimIndent()

        /** `Price` isn't nested in the module that imports it, which Elixir refuses. */
        val BASKET = """
            defmodule Basket.Price do
              def total(a, b)
              def total(a, b), do: a + b
            end

            defmodule Basket do
              use Gen
              def total(a, b)
              def total(a, b), do: a + b
            end

        """.trimIndent()

        val ORDER = """
            defmodule Order.Price do
              def total(a, b \\ 1), do: a + b
            end

            defmodule Order do
              use Gen
              def total(a, b \\ 1), do: a + b
            end

        """.trimIndent()

        /** The first `f` keeps the arity its default gives, and the second is `f/2`. */
        val REPLACING = """
            defmodule Over do
              def f(x, y \\ 1), do: {x, y}
              defoverridable f: 2
              def f(x, y), do: {:new, x, y}
              LIST
            end

        """.trimIndent()

        /** Where an attribute can hold the whole list. */
        val HELD_LISTS = listOf(
            "defoverridable @<caret>",
            "defoverridable(@<caret>)",
            "defoverridable @fu<caret>",
            "@compile {:inline, @<caret>}",
            "@dialyzer {:nowarn_function, @<caret>}",
        )

        const val MATH = "add: 2, add: 3, scale: 1, scale: 2, twice: 1"

        val IMPORTS = listOf(
            "import Shop.Math, only: [<caret>]" to MATH,
            "import Shop.Math, except: [<caret>]" to MATH,
            "import Shop.Math, [only: [<caret>]]" to MATH,
            "import Shop.Math, [{:only, [<caret>]}]" to MATH,
            "import(Shop.Math, only: [<caret>])" to MATH,
            "import Shop.Math, only: [ad<caret>]" to "add: 2, add: 3",
            "import Shop.Math, only: [add: 2, <caret>]" to "add: 3, scale: 1, scale: 2, twice: 1",
            "import Shop.Math, only: [add: 2, ad<caret>]" to "add: 3",
            "import Shop.Math, only: [<caret>, add: 2]" to "add: 3, scale: 1, scale: 2, twice: 1",
            "import Shop.Math, only: [{:add, 2}, ad<caret>]" to "add: 3",
            "import Shop.Math, except: [{:add, 2}, <caret>]" to "add: 3, scale: 1, scale: 2, twice: 1",
            "import Shop.Math, only: [<caret>, {:add, 2}]" to "add: 3, scale: 1, scale: 2, twice: 1",
            "import Shop.Math, only: [add: 2,\n    ad<caret>\n  ]" to "add: 3",
            "import Shop.{Math, Odd}, only: [<caret>]" to "\"hello world\": 1, $MATH",
            "import Shop.Whole, only: [fetch!<caret>]" to "fetch!: 1, fetch!: 2",
            "import Shop.Whole, only: [fetch!<caret>: 1]" to "fetch!: 1, fetch!: 2",
            "import Shop.Whole, only: [fetch!<caret>, valid?: 1]" to "fetch!: 1, fetch!: 2",
            "import Shop.Whole, only: [fetch!: 1, fetch!<caret>]" to "fetch!: 2",
            // `import` can't bring in a special form, and can leave one out.
            "import Shop.Odd, only: [<caret>]" to "\"hello world\": 1",
            "import Shop.Odd, except: [al<caret>]" to "alias: 1",
            "import Shop.{Math, Odd}, except: [ad<caret>]" to "add: 2, add: 3",
            "alias Shop.Odd, as: Math\n  import Shop.{Math}, only: [ad<caret>]" to "add: 2, add: 3",
            "import Shop.{:\"Elixir.Math\"}, only: [ad<caret>]" to "add: 2, add: 3",
            "import Shop.{:Math}, only: [ad<caret>]" to "add: 2, add: 3",
            "import Shop.{:\"Elixir.math\"}, only: [ad<caret>]" to "add: 2, add: 3",
            "import Shop.{:\"a.nil\"}, only: [ad<caret>]" to "add: 2, add: 3",
            "import((Shop.Math), only: [ad<caret>])" to "add: 2, add: 3",
            "Shop.Math |> import(only: [ad<caret>])" to "add: 2, add: 3",
            "import Shop.Money, only: [<caret>]" to "++: 2, +: 2, -: 1, -: 2, ~>: 2",
            "import Shop.Money, only: [+<caret>]" to "++: 2, +: 2",
            "import Shop.Money, only: [\\\n    +<caret>]" to "++: 2, +: 2",
            "import Shop.Money, only: [+<caret>: 2]" to "++: 2, +: 2",
            "import Shop.Money, only: [+: 2, +<caret>]" to "++: 2",
            "import Shop.Money, only: [++<caret>]" to "++: 2",
            "import Shop.Money, only: [-<caret>]" to "-: 1, -: 2",
            "import Shop.Money, only: [-<caret>: 1]" to "-: 1, -: 2",
            "import Shop.Money, only: [~><caret>]" to "~>: 2",
            "import Kernel, except: [@<caret>: 1]" to "@: 1",
            // `import` takes only a literal list.
            "@funs [+: 2]\n  import Kernel, only: [@<caret>]" to "@: 1",
            "@funs [+: 2]\n  import Kernel, except: [@<caret>]" to "@: 1",
            "@funs [+: 2]\n  import Kernel, only: [@fu<caret>]" to "",
            "@funs [+: 2]\n  import Kernel, except: [@fu<caret>]" to "",
            "import Kernel, except: [&<caret>]" to "&&: 2",
            "import Shop.Missing, only: [<caret>]" to "",
            "import Shop.Missing, only: [ad<caret>]" to "",
        )

        /** Only the expander knows how many arguments the head splices in. */
        const val SPLICED = "import Shop.Spliced, only: [<caret>]"

        const val OWN = "init: 1, init: 2, inner: 1, into: 1"

        val OVERRIDABLES = listOf(
            "defoverridable <caret>" to OWN,
            "defoverridable(<caret>)" to OWN,
            "defoverridable [<caret>]" to OWN,
            "defoverridable ini<caret>" to "init: 1, init: 2",
            "defoverridable(ini<caret>)" to "init: 1, init: 2",
            "defoverridable [ini<caret>]" to "init: 1, init: 2",
            "defoverridable init: 1, <caret>" to "init: 2, inner: 1, into: 1",
            "defoverridable init: 1, in<caret>" to "init: 2, inner: 1, into: 1",
            "defoverridable [init: 1, <caret>]" to "init: 2, inner: 1, into: 1",
            "defoverridable [{:init, 1}, in<caret>]" to "init: 2, inner: 1, into: 1",
            "defoverridable(init: 1, in<caret>)" to "init: 2, inner: 1, into: 1",
            "def ready?(a), do: a\n  defoverridable ready?<caret>" to "ready?: 1",
            "def ready?(a), do: a\n  defoverridable [ready?<caret>]" to "ready?: 1",
            "def ready?(a), do: a\n  defoverridable init: 1, ready?<caret>" to "ready?: 1",
        )

        const val OWN_FUNCTIONS = "init: 1, init: 2, inner: 1"

        val ATTRIBUTES = listOf(
            "@compile inline: [<caret>]" to OWN_FUNCTIONS,
            "@compile inline: [in<caret>]" to OWN_FUNCTIONS,
            "@compile [inline: [<caret>]]" to OWN_FUNCTIONS,
            "@compile [[inline: [in<caret>]]]" to OWN_FUNCTIONS,
            "@compile [:debug_info, [inline: [init: 1, in<caret>]]]" to "init: 2, inner: 1",
            "@compile inline: [init: 1, <caret>]" to "init: 2, inner: 1",
            "@compile inline: [{:init, 1}, in<caret>]" to "init: 2, inner: 1",
            "@compile {:inline, <caret>}" to OWN_FUNCTIONS,
            "@compile {:inline, in<caret>}" to OWN_FUNCTIONS,
            "@compile {:inline, [<caret>]}" to OWN_FUNCTIONS,
            "@compile {:inline, init: 1, in<caret>}" to "init: 2, inner: 1",
            "@compile {:inline, init: 1, <caret>}" to "init: 2, inner: 1",
            "@dialyzer {:nowarn_function, <caret>}" to OWN_FUNCTIONS,
            "@dialyzer {:nowarn_function, in<caret>}" to OWN_FUNCTIONS,
            "@dialyzer {:nowarn_function, [<caret>]}" to OWN_FUNCTIONS,
            "@dialyzer {:nowarn_function, init: 1, in<caret>}" to "init: 2, inner: 1",
            "@dialyzer nowarn_function: [<caret>]" to OWN_FUNCTIONS,
            "@dialyzer [nowarn_function: [in<caret>]]" to OWN_FUNCTIONS,
            "@dialyzer nowarn_function: [{:init, 1}, in<caret>]" to "init: 2, inner: 1",
            "@dialyzer [{:nowarn_function, in<caret>}]" to OWN_FUNCTIONS,
        )

        val NESTED_DIALYZER = listOf(
            "@dialyzer {:nowarn_function, [[init: 1, in<caret>]]}",
            "@dialyzer {:nowarn_function, [[init: 1], in<caret>]}",
            "@dialyzer [[nowarn_function: [init: 1, in<caret>]]]",
            "@dialyzer {[:nowarn_function, :no_match], init: 1, in<caret>}",
        )

        val NO_ENTRIES = listOf(
            "import Shop.Math, on<caret>",
            "import Shop.Math, only: <caret>",
            "import List, only: [module_i<caret>]",
            "import GenServer, only: [behaviour_i<caret>]",
            "import Shop.Math, only: [add: <caret>]",
            "import Shop.Math, only: [foo(<caret>)]",
            "import Shop.Math, only: [foo(ad<caret>)]",
            "@compile <caret>",
            "@compile [<caret>]",
            "@compile {<caret>}",
            "@compile inline: <caret>",
            "@compile inline: [[in<caret>]]",
            "@dialyzer <caret>",
            "@dialyzer [<caret>]",
            "@dialyzer {<caret>}",
            "@dialyzer {:nowarn_function, init: <caret>}",
            "defoverridable init: <caret>",
            "defoverridable in<caret> ++ other",
            "defoverridable bar(<caret>)",
            "defoverridable [bar(in<caret>)]",
            "defoverridable [[in<caret>]]",
            "import Shop.Math, only: [[ad<caret>]]",
        )

        /** A statement, the entry chosen there and the statement's line after it. */
        val WRITTEN = listOf(
            Triple("import Shop.Math, only: [ad<caret>]", "add: 3", "  import Shop.Math, only: [add: 3<caret>]"),
            Triple("import Shop.Math, only: [ad<caret>: 2]", "add: 2", "  import Shop.Math, only: [add<caret>: 2]"),
            Triple("import Shop.Math, only: [ad<caret>: 2]", "add: 3", "  import Shop.Math, only: [add<caret>: 3]"),
            Triple(
                "import Shop.Math, only: [ad<caret>: 2, scale: 1]",
                "add: 3",
                "  import Shop.Math, only: [add<caret>: 3, scale: 1]",
            ),
            Triple(
                "import Shop.Math, only: [scale: 1, ad<caret>: 2]",
                "add: 2",
                "  import Shop.Math, only: [scale: 1, add<caret>: 2]",
            ),
            Triple("import Shop.Math, only: [add: 2, <caret>]", "twice: 1", "  import Shop.Math, only: [add: 2, twice: 1<caret>]"),
            Triple("import Shop.Whole, only: [fetch!<caret>]", "fetch!: 2", "  import Shop.Whole, only: [fetch!: 2<caret>]"),
            Triple(
                "import Shop.Whole, only: [valid?: 1, fetch!<caret>]",
                "fetch!: 1",
                "  import Shop.Whole, only: [valid?: 1, fetch!: 1<caret>]",
            ),
            Triple("import Shop.Money, only: [+<caret>]", "++: 2", "  import Shop.Money, only: [++: 2<caret>]"),
            Triple("import Shop.Money, only: [+<caret>: 2]", "++: 2", "  import Shop.Money, only: [++<caret>: 2]"),
            Triple("import Shop.Money, only: [-<caret>: 1]", "-: 2", "  import Shop.Money, only: [-<caret>: 2]"),
            Triple("import Kernel, except: [@<caret>]", "@: 1", "  import Kernel, except: [@: 1<caret>]"),
            // An SDK module's.
            Triple("import List, only: [dup<caret>]", "duplicate: 2", "  import List, only: [duplicate: 2<caret>]"),
            // A name only quotes can write.
            Triple(
                "import Shop.Odd, only: [<caret>]",
                "\"hello world\": 1",
                "  import Shop.Odd, only: [\"hello world\": 1<caret>]",
            ),
            Triple("defoverridable <caret>", "init: 2", "  defoverridable init: 2<caret>"),
            Triple("defoverridable in<caret>: 1", "init: 2", "  defoverridable init<caret>: 2"),
            Triple("@compile {:inline, in<caret>: 1}", "init: 2", "  @compile {:inline, init<caret>: 2}"),
            Triple("defoverridable init: 1, in<caret>", "inner: 1", "  defoverridable init: 1, inner: 1<caret>"),
            Triple("@compile {:inline, in<caret>}", "inner: 1", "  @compile {:inline, inner: 1<caret>}"),
        )
    }
}
