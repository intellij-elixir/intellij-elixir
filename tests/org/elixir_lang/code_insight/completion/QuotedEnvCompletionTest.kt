package org.elixir_lang.code_insight.completion

import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.QuotedGreet

/**
 * In code a `quote` returns, completion offers what the code sees where it is injected, as Elixir expands it there: what
 * an `import` or `alias` in the `quote`, or in the module the `quote` is injected into, brings in, beside what an
 * `import` where the `quote` is written does. The walk reads the `quote`'s own `import` and `alias` as written, and
 * nothing of the module it is injected into.
 */
class QuotedEnvCompletionTest : ExpanderSettingTestCase() {
    fun testAnImportInTheQuoteIsOfferedOnTheWalk() = onTheWalk {
        assertContainsElements(offered(IN_QUOTE), "trim_it")
    }

    fun testAnImportInTheQuoteIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertImportedOnly(offered(IN_QUOTE))
    }

    fun testAnImportWhereTheQuoteIsInjectedIsNotOfferedOnTheWalk() = onTheWalk {
        assertDoesntContain(offered(IN_USER), "trim_it", "trim_too")
    }

    fun testAnImportWhereTheQuoteIsInjectedIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertImportedOnly(offered(IN_USER))
    }

    fun testAnImportWhereTheQuoteIsWrittenIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertImportedOnly(offered(AT_QUOTE))
    }

    fun testAnAliasInTheQuoteIsOfferedOnTheWalk() = onTheWalk {
        assertContainsElements(offered(ALIAS), "trim_it", "trim_too")
    }

    fun testAnAliasInTheQuoteIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offered(ALIAS), "trim_it", "trim_too")
    }

    fun testAnAliasInTheQuoteBeforeTheCallsParenthesesIsOfferedOnTheWalk() = onTheWalk {
        assertContainsElements(offered(ALIAS_AT_PARENTHESES), "trim_it", "trim_too")
    }

    fun testAnAliasInTheQuoteBeforeTheCallsParenthesesIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offered(ALIAS_AT_PARENTHESES), "trim_it", "trim_too")
    }

    /** What `unquote(:trim_it)(1)` calls may store any alias, but the module the quote is injected into says which. */
    fun testAnAliasInTheQuoteAfterACallOfAnUnquotedNameIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offered(MODULE_AFTER_AN_UNQUOTED_CALL), "trim_it", "trim_too")
    }

    fun testAnAliasInTheQuoteAtALinesEndIsOfferedOnTheWalk() = onTheWalk {
        assertContainsElements(offered(ALIAS_AT_LINE_END), "trim_it", "trim_too")
    }

    /** The file doesn't parse at `L.` before `end`, so no module the quote is injected into is expanded. */
    fun testAnAliasInTheQuoteAtALinesEndIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offered(ALIAS_AT_LINE_END), "trim_it", "trim_too")
    }

    /** `__MODULE__` in a `quote` is the module the code is injected into, which nothing places here. */
    fun testAModuleUnderTheQuotesOwnModuleInAQuoteNoModuleUsesIsNotOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertDoesntContain(offered(UNDER_OWN_MODULE_IN_UNUSED_QUOTE), "sub_fun")
    }

    fun testAModuleUnderTheQuotesOwnModuleInAQuoteNoModuleUsesIsNotOfferedOnTheWalk() = onTheWalk {
        assertDoesntContain(offered(UNDER_OWN_MODULE_IN_UNUSED_QUOTE), "sub_fun")
    }

    /** An `alias` through `__MODULE__` in a `quote` aliases under the module the code is injected into. */
    fun testAnAliasUnderTheQuotesOwnModuleInAQuoteNoModuleUsesIsNotOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertDoesntContain(offered(ALIASED_UNDER_OWN_MODULE_IN_UNUSED_QUOTE), "sub_fun")
    }

    fun testAnAliasUnderTheQuotesOwnModuleInAQuoteNoModuleUsesIsNotOfferedOnTheWalk() = onTheWalk {
        assertDoesntContain(offered(ALIASED_UNDER_OWN_MODULE_IN_UNUSED_QUOTE), "sub_fun")
    }

    /** A `defmodule` in a `quote` nests under the module the code is injected into, and aliases its name there. */
    fun testAModuleTheQuoteDefinesInAQuoteNoModuleUsesIsNotTheOneUnderItsOwnModuleWithTheExpanderOn() = withTheExpanderOn {
        assertDoesntContain(offered(DEFINED_UNDER_OWN_MODULE_IN_UNUSED_QUOTE), "sub_fun")
    }

    fun testAModuleTheQuoteDefinesInAQuoteNoModuleUsesIsNotTheOneUnderItsOwnModuleOnTheWalk() = onTheWalk {
        assertDoesntContain(offered(DEFINED_UNDER_OWN_MODULE_IN_UNUSED_QUOTE), "sub_fun")
    }

    /** In a module a `quote` defines, `__MODULE__` is under the module the code is injected into. */
    fun testAModuleUnderTheOwnModuleOfAModuleTheQuoteDefinesIsNotOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertDoesntContain(offered(UNDER_OWN_MODULE_OF_A_QUOTED_MODULE), "sub_fun")
    }

    fun testAModuleUnderTheOwnModuleOfAModuleTheQuoteDefinesIsNotOfferedOnTheWalk() = onTheWalk {
        assertDoesntContain(offered(UNDER_OWN_MODULE_OF_A_QUOTED_MODULE), "sub_fun")
    }

    /** A `defmodule` in a `quote` with an `Elixir.`-rooted name isn't nested, so `__MODULE__` in it is that module. */
    fun testAModuleUnderTheOwnModuleOfARootedModuleTheQuoteDefinesIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offered(UNDER_OWN_MODULE_OF_A_ROOTED_QUOTED_MODULE), "sub_fun", "sub_too")
    }

    /** `__MODULE__` in a module with an `Elixir.`-rooted name reads no alias, so a module before it not read doesn't matter. */
    fun testAModuleUnderTheOwnModuleOfARootedModuleTheQuoteDefinesAfterAModuleNotReadIsOfferedWithTheExpanderOn() =
        withTheExpanderOn {
            assertContainsElements(offered(UNDER_OWN_MODULE_OF_A_ROOTED_QUOTED_MODULE_AFTER_ONE_NOT_READ), "sub_fun", "sub_too")
        }

    fun testASigilTheQuoteDefinesWhileItsFileDoesntParseIsOfferedOnTheWalk() = onTheWalk {
        configure(SIGIL_IN_UNPARSED_QUOTE)

        assertContainsElements(myFixture.lookupStringsWithPattern(""), "q")
    }

    /** `~)` doesn't parse, so no module the quote is injected into is expanded, yet the quote's own `sigil_q` is written. */
    fun testASigilTheQuoteDefinesWhileItsFileDoesntParseIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        configure(SIGIL_IN_UNPARSED_QUOTE)

        assertContainsElements(myFixture.lookupStringsWithPattern(""), "q")
    }

    fun testASigilFunctionTheQuoteDefinesBeforeAnUnclosedCallIsOfferedOnTheWalk() = onTheWalk {
        assertContainsElements(offered(SIGIL_FUNCTION_IN_UNCLOSED_CALL), "sigil_q")
    }

    fun testASigilFunctionTheQuoteDefinesBeforeAnUnclosedCallIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offered(SIGIL_FUNCTION_IN_UNCLOSED_CALL), "sigil_q")
    }

    /** The walk offers what `Provider` defines around the quote too. */
    fun testAFunctionOutsideTheQuoteIsOfferedInItWhileItsFileDoesntParseOnTheWalk() = onTheWalk {
        assertContainsElements(offered(OWN_BODY_IN_UNCLOSED_CALL), "own_inside", "own_outside")
    }

    /** What the quote's own body defines is offered, and what `Provider` defines around it is not the injected module's. */
    fun testAFunctionOutsideTheQuoteIsNotOfferedInItWhileItsFileDoesntParseWithTheExpanderOn() = withTheExpanderOn {
        assertOwnBodyOnly(offered(OWN_BODY_IN_UNCLOSED_CALL))
    }

    fun testAnAliasOfAModuleWhoseFunctionIsInlinedIsOfferedOnTheWalk() = onTheWalk {
        assertContainsElements(offeredPerArity(ALIAS_INLINED), "to_tuple")
    }

    fun testAnAliasOfAModuleWhoseFunctionIsInlinedIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offeredPerArity(ALIAS_INLINED), "to_tuple")
    }

    fun testEachFunctionOneCallDefinesIsOfferedOnTheWalk() = onTheWalk {
        assertContainsElements(offeredPerArity(DEFINED_BY_ONE_CALL), "exception", "message")
    }

    fun testEachFunctionOneCallDefinesIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offeredPerArity(DEFINED_BY_ONE_CALL), "exception", "message")
    }

    /**
     * No walk twin: the walk offers neither `exception` nor `message` here, since it doesn't read the functions an
     * imported `defexception` defines.
     */
    fun testEachFunctionOneImportedCallDefinesIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offeredPerArity(IMPORTED_FROM_ONE_CALL), "exception", "message")
    }

    fun testAnAliasInTheQuoteInACaptureIsOfferedOnTheWalk() = onTheWalk {
        assertContainsElements(offered(ALIAS_IN_CAPTURE), "trim_it", "trim_too")
    }

    fun testAnAliasInTheQuoteInACaptureIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offered(ALIAS_IN_CAPTURE), "trim_it", "trim_too")
    }

    fun testAnAliasInTheQuoteInACaptureOfACallIsOfferedOnTheWalk() = onTheWalk {
        assertContainsElements(offered(ALIAS_IN_CAPTURED_CALL), "trim_it", "trim_too")
    }

    fun testAnAliasInTheQuoteInACaptureOfACallIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offered(ALIAS_IN_CAPTURED_CALL), "trim_it", "trim_too")
    }

    fun testAnAliasInTheQuotePipedIntoIsOfferedOnTheWalk() = onTheWalk {
        assertContainsElements(offered(ALIAS_PIPED_INTO), "trim_it", "trim_too")
    }

    fun testAnAliasInTheQuotePipedIntoIsOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertContainsElements(offered(ALIAS_PIPED_INTO), "trim_it", "trim_too")
    }

    fun testAFunctionOfAModuleTheQuoteWritesInsertsItsParametersOnTheWalk() = onTheWalk {
        assertEquals("def run(a, b), do: __MODULE__.own_snoc(q, x)", insertedInQuotedModule())
    }

    fun testAFunctionOfAModuleTheQuoteWritesInsertsItsParametersWithTheExpanderOn() = withTheExpanderOn {
        assertEquals("def run(a, b), do: __MODULE__.own_snoc(q, x)", insertedInQuotedModule())
    }

    fun testAFunctionOfAnImplementationTheQuoteWritesInsertsItsParametersOnTheWalk() = onTheWalk {
        assertEquals("def run(a, b), do: __MODULE__.own_snoc(q, x)", insertedInQuotedModule(IN_QUOTED_IMPLEMENTATION))
    }

    fun testAFunctionOfAnImplementationTheQuoteWritesInsertsItsParametersWithTheExpanderOn() = withTheExpanderOn {
        assertEquals("def run(a, b), do: __MODULE__.own_snoc(q, x)", insertedInQuotedModule(IN_QUOTED_IMPLEMENTATION))
    }

    /** The walk doesn't follow `use Provider` to the `__using__` that `use Maker`'s quote defines. */
    fun testAFunctionAQuoteInAQuoteDefinesIsNotOfferedOnTheWalk() = onTheWalk {
        assertDoesntContain(offered(IN_QUOTE_IN_QUOTE), "own_snoc", "own_snox")
    }

    fun testAFunctionAQuoteInAQuoteDefinesInsertsItsParametersWithTheExpanderOn() = withTheExpanderOn {
        assertEquals("def run(a, b), do: own_snoc(q, x)", insertedInQuotedModule(IN_QUOTE_IN_QUOTE))
    }

    /** One head a `quote` writes for two modules is one item, whatever else either defines of its name. */
    fun testAHeadTwoModulesInjectIsOfferedOnceWhereTheFirstDefinesAnotherArityWithTheExpanderOn() = withTheExpanderOn {
        assertEquals(listOf("(name)", "(name, title)"), greetTails(first = QuotedGreet.OTHER_ARITY))
    }

    fun testAHeadTwoModulesInjectIsOfferedOnceWhereTheSecondDefinesAnotherArityWithTheExpanderOn() = withTheExpanderOn {
        assertEquals(listOf("(name)", "(name, title)"), greetTails(second = QuotedGreet.OTHER_ARITY))
    }

    fun testAHeadTwoModulesInjectIsOfferedOnceWhereTheFirstWritesAClauseAboveItsUseWithTheExpanderOn() = withTheExpanderOn {
        assertEquals(listOf("(name)"), greetTails(first = QuotedGreet.CLAUSE, ownFirst = true))
    }

    fun testAHeadTwoModulesInjectIsOfferedOnceWhereTheSecondWritesAClauseAboveItsUseWithTheExpanderOn() = withTheExpanderOn {
        assertEquals(listOf("(name)"), greetTails(second = QuotedGreet.CLAUSE, ownFirst = true))
    }

    /** `Third` holds the head of `First` and that of `Second`. */
    fun testHeadsThatAThirdModuleAlsoInjectsAreOfferedOnceWithTheExpanderOn() = withTheExpanderOn {
        QuotedGreet.addSharing(myFixture)

        assertEquals(listOf("(name)"), greetTailsIn(QuotedGreet.quoted("gree<caret>", greet = "")))
    }

    /** The head the loop runs is a clause of `greet/1` and the one of `greet/2`. */
    fun testAnArityThatALoopRunsAHeadAtIsOfferedBesideOneWithAClauseOfItsOwnWithTheExpanderOn() = withTheExpanderOn {
        assertEquals(
            2,
            greetTailsIn(
                """
                defmodule Greets do
                  def greet(nil), do: nil

                  for arity <- 1..2 do
                    args = Macro.generate_arguments(arity, __MODULE__)
                    def greet(unquote_splicing(args)), do: :ok
                  end

                  def run, do: gree<caret>
                end
                """.trimIndent()
            ).size
        )
    }

    /** The parameters of each `greet` completion shows in the `quote`. */
    private fun greetTails(first: String = "", second: String = "", ownFirst: Boolean = false): List<String> {
        QuotedGreet.addInjecting(myFixture, first, second, ownFirst)

        return greetTailsIn(QuotedGreet.quoted("gree<caret>"))
    }

    private fun greetTailsIn(quoted: String): List<String> {
        myFixture.configureByText("greets.ex", quoted)

        return myFixture.shownLookup().items.filter { it.lookupString == "greet" }.map(::parameterTail).sorted()
    }

    /** The line `own_snoc` is completed on in [text]. */
    private fun insertedInQuotedModule(text: String = IN_QUOTED_MODULE): String {
        configure(text)
        myFixture.chooseItem(null, "own_snoc")

        return myFixture.file.text.lines().first { "def run" in it }.trim()
    }

    /** That [offered] holds the quote's own `own_inside` and not `own_outside`, which `Provider` defines outside it. */
    private fun assertOwnBodyOnly(offered: List<String>) {
        assertContainsElements(offered, "own_inside")
        assertDoesntContain(offered, "own_outside")
    }

    /** That [offered] holds the `trim_it/1` an `import Lib, only: [trim_it: 1]` brings in, and not the `trim_too` it leaves out. */
    private fun assertImportedOnly(offered: List<String>) {
        assertContainsElements(offered, "trim_it")
        assertDoesntContain(offered, "trim_too")
    }

    /**
     * What completion shows at `<caret>` in [text], after `Lib`, which defines `trim_it/1` and `trim_too/1`, each
     * shown once.
     */
    private fun offered(text: String): List<String> {
        configure(text)

        return myFixture.shownLookupStringsOnce()
    }

    /** What completion shows at `<caret>` in [text], as [offered] reads it, where a module shows a name once for each arity. */
    private fun offeredPerArity(text: String): List<String> {
        configure(text)

        return myFixture.shownLookupStrings()
    }

    private fun configure(text: String) {
        myFixture.configureByText(
            "quoted.ex",
            "defmodule Lib do\n  def trim_it(x), do: x\n  def trim_too(x), do: x\nend\n\n${text.trimIndent()}\n"
        )
    }

    private companion object {
        /** `tri|` in a `quote` after its own `import`. */
        const val IN_QUOTE = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  import Lib, only: [trim_it: 1]
                  def run(x), do: tri<caret>(x)
                end
              end
            end

            defmodule User do
              use Provider
            end
        """

        /** `tri|` in a `quote` injected into a module that imports `Lib` before its `use`. */
        const val IN_USER = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  def run(x), do: tri<caret>(x)
                end
              end
            end

            defmodule User do
              import Lib, only: [trim_it: 1]
              use Provider
            end
        """

        /** `tri|` in a `quote` written in a module that imports `Lib`. */
        const val AT_QUOTE = """
            defmodule Provider do
              import Lib, only: [trim_it: 1]

              defmacro __using__(_) do
                quote do
                  def run(x), do: tri<caret>(x)
                end
              end
            end

            defmodule User do
              use Provider
            end
        """

        /** `L.tri|` in a `quote` after its own `alias Lib, as: L`. */
        const val ALIAS = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  alias Lib, as: L
                  def run(x), do: L.tri<caret>(x)
                end
              end
            end

            defmodule User do
              use Provider
            end
        """
        /** `L.|(x)` in a `quote` after its own `alias Lib, as: L`. */
        const val ALIAS_AT_PARENTHESES = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  alias Lib, as: L
                  def run(x), do: L.<caret>(x)
                end
              end
            end

            defmodule User do
              use Provider
            end
        """

        /** `Lib.|(x)` in a `quote` after a call of the name an `unquote` gives. */
        const val MODULE_AFTER_AN_UNQUOTED_CALL = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  import Lib, only: [trim_it: 1]

                  unquote(:trim_it)(1)

                  def run(x), do: Lib.<caret>(x)
                end
              end
            end

            defmodule User do
              use Provider
            end
        """

        /** `L.|` at a line's end in a `quote` after its own `alias Lib, as: L`. */
        const val ALIAS_AT_LINE_END = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  alias Lib, as: L

                  def run(x) do
                    L.<caret>
                  end
                end
              end
            end

            defmodule User do
              use Provider
            end
        """

        /** `__MODULE__.Sub.|(x)` in a `quote` no module uses, written in `Provider`, beside a `Provider.Sub`. */
        const val UNDER_OWN_MODULE_IN_UNUSED_QUOTE = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  def run(x), do: __MODULE__.Sub.<caret>(x)
                end
              end
            end

            defmodule Provider.Sub do
              def sub_fun(x), do: x
            end
        """

        /** `Sub.|(x)` after `alias __MODULE__.Sub` in a `quote` no module uses, written in `Provider`, beside a `Provider.Sub`. */
        const val ALIASED_UNDER_OWN_MODULE_IN_UNUSED_QUOTE = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  alias __MODULE__.Sub
                  def run(x), do: Sub.<caret>(x)
                end
              end
            end

            defmodule Provider.Sub do
              def sub_fun(x), do: x
            end
        """

        /** [UNDER_OWN_MODULE_OF_A_ROOTED_QUOTED_MODULE] after a nested `defmodule Inner`, which isn't read. */
        const val UNDER_OWN_MODULE_OF_A_ROOTED_QUOTED_MODULE_AFTER_ONE_NOT_READ = """
            defmodule L do
              defmacro m do
                quote do
                  defmodule Inner do
                  end

                  defmodule Elixir.Generated do
                    def helper, do: 1
                    def run, do: __MODULE__.Sub.<caret>
                  end
                end
              end
            end

            defmodule Generated.Sub do
              def sub_fun, do: 1
              def sub_too, do: 2
            end
        """

        /** `__MODULE__.Sub.|` in `defmodule Elixir.Generated` in a `quote` no module uses, beside `Generated.Sub`. */
        const val UNDER_OWN_MODULE_OF_A_ROOTED_QUOTED_MODULE = """
            defmodule L do
              defmacro m do
                quote do
                  defmodule Elixir.Generated do
                    def helper, do: 1
                    def run, do: __MODULE__.Sub.<caret>
                  end
                end
              end
            end

            defmodule Generated.Sub do
              def sub_fun, do: 1
              def sub_too, do: 2
            end
        """

        /** `__MODULE__.Sub.|(x)` in `defmodule __MODULE__.Inner` in a `quote` no module uses, beside `Provider.Inner.Sub`. */
        const val UNDER_OWN_MODULE_OF_A_QUOTED_MODULE = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  defmodule __MODULE__.Inner do
                    def run(x), do: __MODULE__.Sub.<caret>(x)
                  end
                end
              end
            end

            defmodule Provider.Inner.Sub do
              def sub_fun(x), do: x
            end
        """

        /** `Sub.|(x)` after `defmodule Sub` in a `quote` no module uses, written in `Provider`, beside a `Provider.Sub`. */
        const val DEFINED_UNDER_OWN_MODULE_IN_UNUSED_QUOTE = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  defmodule Sub do
                    def inner_fun(x), do: x
                  end

                  def run(x), do: Sub.<caret>(x)
                end
              end
            end

            defmodule Provider.Sub do
              def sub_fun(x), do: x
            end
        """

        /** `L.to_|tuple(xs)` in a `quote` after its own `alias List, as: L`: `List.to_tuple/1` is inlined to `:erlang`. */
        const val ALIAS_INLINED = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  alias List, as: L
                  def run(xs), do: L.to_<caret>tuple(xs)
                end
              end
            end

            defmodule User do
              use Provider
            end
        """

        /** `e|` in a `quote` that defines `exception/1` and `message/1` with one `defexception`. */
        const val DEFINED_BY_ONE_CALL = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  defexception [:message]
                  def run(x), do: e<caret>(x)
                end
              end
            end

            defmodule User do
              use Provider
            end
        """

        /** `e|` in a `quote` that imports `exception/1` and `message/1`, which one `defexception` defines. */
        const val IMPORTED_FROM_ONE_CALL = """
            defmodule Failure do
              defexception [:message]
            end

            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  import Failure, only: [exception: 1, message: 1]
                  def run(x), do: e<caret>(x)
                end
              end
            end

            defmodule User do
              use Provider
            end
        """
        /** `__MODULE__.own_sn|` in a module a `quote` writes by its full name, beside the `own_snoc/2` and `own_snox/1` it defines. */
        const val IN_QUOTED_MODULE = """
            defmodule Writer do
              defmacro write() do
                quote do
                  defmodule Elixir.Written do
                    def own_snoc(q, x), do: {q, x}
                    def own_snox(q), do: q
                    def run(a, b), do: __MODULE__.own_sn<caret>
                  end
                end
              end
            end

            defmodule Writes do
              require Writer

              Writer.write()
            end
        """

        /** [IN_QUOTED_MODULE] with the module a `defimpl` of `Proto` for `Written`. */
        const val IN_QUOTED_IMPLEMENTATION = """
            defprotocol Proto do
              def own_snoc(q, x)
            end

            defmodule Writer do
              defmacro write() do
                quote do
                  defimpl Elixir.Proto, for: Elixir.Written do
                    def own_snoc(q, x), do: {q, x}
                    def own_snox(q), do: q
                    def run(a, b), do: __MODULE__.own_sn<caret>
                  end
                end
              end
            end

            defmodule Writes do
              require Writer

              Writer.write()
            end
        """

        /** `own_sn|` in a module that `use`s `Provider`, whose `__using__` a `quote` in `Maker.__using__` defines. */
        const val IN_QUOTE_IN_QUOTE = """
            defmodule Maker do
              defmacro __using__(_) do
                quote do
                  defmacro __using__(_) do
                    quote do
                      def own_snoc(q, x), do: {q, x}
                      def own_snox(q), do: q
                    end
                  end
                end
              end
            end

            defmodule Provider do
              use Maker
            end

            defmodule User do
              use Provider

              def run(a, b), do: own_sn<caret>
            end
        """

        /** `~|)` in a `quote` that defines `sigil_q/2`, where `~)` doesn't parse. */
        const val SIGIL_IN_UNPARSED_QUOTE = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  def sigil_q(text, _modifiers), do: text

                  def run, do: inspect(~<caret>)
                end
              end
            end

            defmodule User do
              use Provider
            end
        """

        /** `inspect(sigil_|`, unclosed, in a `quote` that defines `sigil_q/2`. */
        const val SIGIL_FUNCTION_IN_UNCLOSED_CALL = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  def sigil_q(text, _modifiers), do: text

                  def run, do: inspect(sigil_<caret>
                end
              end
            end

            defmodule User do
              use Provider
            end
        """

        /** `inspect(own_|`, unclosed, in a `quote` that defines `own_inside/1`, in `Provider`, which defines `own_outside/1`. */
        const val OWN_BODY_IN_UNCLOSED_CALL = """
            defmodule Provider do
              def own_outside(x), do: x

              defmacro __using__(_) do
                quote do
                  def own_inside(x), do: x

                  def run, do: inspect(own_<caret>
                end
              end
            end

            defmodule User do
              use Provider
            end
        """

        /** `&L.tri|/1` in a `quote` after its own `alias Lib, as: L`. */
        const val ALIAS_IN_CAPTURE = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  alias Lib, as: L
                  def run, do: &L.tri<caret>/1
                end
              end
            end

            defmodule User do
              use Provider
            end
        """

        /** `&L.tri|(&1)` in a `quote` after its own `alias Lib, as: L`. */
        const val ALIAS_IN_CAPTURED_CALL = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  alias Lib, as: L
                  def run, do: &L.tri<caret>(&1)
                end
              end
            end

            defmodule User do
              use Provider
            end
        """

        /** `x |> L.tri|()` in a `quote` after its own `alias Lib, as: L`. */
        const val ALIAS_PIPED_INTO = """
            defmodule Provider do
              defmacro __using__(_) do
                quote do
                  alias Lib, as: L
                  def run(x), do: x |> L.tri<caret>()
                end
              end
            end

            defmodule User do
              use Provider
            end
        """
    }
}
