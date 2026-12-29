package org.elixir_lang.navigation

import com.intellij.navigation.ChooseByNameRegistry
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.CallDefinitionClause.enclosingModularMacroCall
import org.elixir_lang.psi.call.Call
import org.elixir_lang.structure_view.element.CallDefinitionClause
import org.elixir_lang.structure_view.element.CallDefinitionSpecification
import org.elixir_lang.structure_view.element.CallDefinitionHead
import org.elixir_lang.structure_view.element.Timed

class GotoSymbolContributorTest : PlatformTestCase() {
    private fun gotoSymbolContributor(): GotoSymbolContributor {
        val symbolModelContributors = ChooseByNameRegistry
                .getInstance()
                .symbolModelContributors

        var gotoSymbolContributor: GotoSymbolContributor? = null

        for (symbolModelContributor in symbolModelContributors) {
            if (symbolModelContributor is GotoSymbolContributor) {
                gotoSymbolContributor = symbolModelContributor
            }
        }

        assertNotNull(gotoSymbolContributor)

        return gotoSymbolContributor!!
    }

    override fun getTestDataPath(): String {
        return "testData/org/elixir_lang/navigation/goto_symbol_contributor"
    }

    /*
     * Tests
     */

    /**
     * A `def`, `@spec` or `@callback` outside any module is legal in a script, but there is no module
     * to list it under, so Go to Symbol has no entry for it. That is not an error.
     */
    fun testDefinitionsOutsideAModuleHaveNoEntry() {
        myFixture.configureByFile("top_level_definitions.exs")
        val gotoSymbolContributor = gotoSymbolContributor()

        val (items, errors) = captureLoggedErrors {
            listOf("foo", "f", "g").flatMap { name ->
                gotoSymbolContributor.getItemsByName(name, name, myFixture.project, false).toList()
            }
        }

        assertEmpty("a definition with no enclosing module is not an error", errors)
        assertEmpty("a definition with no enclosing module has nowhere to be listed", items)
    }

    /**
     * A `defmacro` still missing its head has no name to construct a clause from, so a `def` in the
     * `quote` inside it has no enclosing modular yet. That is a macro being typed, not an error.
     */
    fun testDefinitionInsideHeadlessMacroQuoteHasNoEntry() {
        myFixture.configureByFile("headless_macro_quote.ex")
        val gotoSymbolContributor = gotoSymbolContributor()

        val (items, errors) = captureLoggedErrors {
            gotoSymbolContributor.getItemsByName("foo", "foo", myFixture.project, false).toList()
        }

        assertEmpty("a headless macro is not an error", errors)
        assertEmpty("a definition quoted in a headless macro has nowhere to be listed", items)
    }

    /** An implementation is listed under the name Elixir gives it, which without `for:` is `P.Outer`. */
    fun testImplementationWithoutForInAModule() {
        myFixture.configureByText("scratch.ex", "defmodule Outer do\n  defimpl P do\n  end\nend\n")

        val items = gotoSymbolContributor().getItemsByName("P.Outer", "P.Outer", myFixture.project, false)

        assertEquals("P.Outer", items.single().name)
    }

    /** A `defguard` is expanded at compile time, as Elixir defines it with `defmacro`, so Go To Symbol lists it so. */
    fun testADefguardIsListedAsCompileTime() = assertListedAsCompileTime("defguard is_small(x) when x < 10")

    fun testADefguardpIsListedAsCompileTime() = assertListedAsCompileTime("defguardp is_small(x) when x < 10")

    /** A call of `over` may have one argument, and of `fragment` any number, but each is listed at the arity its head writes. */
    fun testEctosQueryFunctionsAreListedAtTheAritiesTheirHeadsWrite() {
        myFixture.configureByText(
            "ecto.ex",
            "defmodule Ecto.Query.API do\n  def fragment(fragments), do: fragments\nend\n\n" +
                "defmodule Ecto.Query.WindowAPI do\n  def over(function, name), do: {function, name}\nend\n"
        )

        assertEquals(
            listOf("fragment/1", "over/2"),
            listOf("fragment", "over")
                .flatMap { gotoSymbolContributor().getItemsByName(it, it, myFixture.project, false).toList() }
                .filterIsInstance<CallDefinitionClause>()
                .map { it.callDefinition.name }
        )
    }

    private fun assertListedAsCompileTime(definition: String) {
        myFixture.configureByText("guards.ex", "defmodule Guards do\n  $definition\nend\n")

        val items = gotoSymbolContributor().getItemsByName("is_small", "is_small", myFixture.project, false)

        assertEquals(
            listOf(Timed.Time.COMPILE),
            items.filterIsInstance<CallDefinitionClause>().map { it.callDefinition.time() }
        )
    }

    /** As `ExUnit.Case.test/1` (Elixir v1.20.4 `ex_unit/case.ex:508`): the name is known only once the quote runs. */
    fun testAnUnquotedNameInAQuoteIsNotListed() = assertUnquotedNameNotListed(
        "defmodule Case do\n" +
            "  defmacro test(message) do\n" +
            "    quote bind_quoted: binding() do\n" +
            "      name = register_test(message)\n" +
            "      def unquote(name)(_), do: flunk(\"Not implemented\")\n" +
            "    end\n" +
            "  end\n" +
            "end\n"
    )

    /** As `Base`'s `defp unquote(name)(byte)` in a `for` (Elixir v1.20.4 `base.ex:438-443`). */
    fun testAnUnquotedNameInAForIsNotListed() = assertUnquotedNameNotListed(
        "defmodule Base do\n" +
            "  for base <- [:upper, :lower] do\n" +
            "    name = :\"encode16#{base}\"\n" +
            "    defp unquote(name)(byte), do: byte\n" +
            "  end\n" +
            "end\n"
    )

    /** As `base.ex:438` and `:737`, two `for`s in one module. */
    fun testUnquotedNamesInTwoForsAreNotListed() = assertUnquotedNameNotListed(
        "defmodule Base do\n" +
            "  for base <- [:upper, :lower] do\n" +
            "    name = :\"encode16#{base}\"\n" +
            "    defp unquote(name)(byte), do: byte\n" +
            "  end\n" +
            "\n" +
            "  for base <- [:base, :url] do\n" +
            "    name = :\"encode64#{base}\"\n" +
            "    defp unquote(name)(byte), do: byte\n" +
            "  end\n" +
            "end\n"
    )

    /**
     * As bandit 1.15.0's `@spec unquote(name)()` over `def unquote(name)()` in a `for` (`lib/bandit/http2/errors.ex:41-46`):
     * the `@spec` is named as its head is, `unquote(name)`, as the `def` is, not by its whole argument.
     */
    fun testAnUnquotedNameInASpecIsNamedAsItsHead() {
        myFixture.configureByText(
            "errors.ex",
            "defmodule Bandit.HTTP2.Errors do\n" +
                "  for {name, value} <- Enum.sort(error_codes) do\n" +
                "    @spec unquote(name)() :: unquote(Macro.var(name, Elixir)) :: unquote(value)\n" +
                "    def unquote(name)(), do: unquote(value)\n" +
                "  end\n" +
                "end\n"
        )

        val gotoSymbolContributor = gotoSymbolContributor()
        val specNames = gotoSymbolContributor.getNames(myFixture.project, false).filter { name ->
            gotoSymbolContributor.getItemsByName(name, name, myFixture.project, false).any { item ->
                item is CallDefinitionSpecification && (item.value as PsiElement).containingFile.name == "errors.ex"
            }
        }

        assertEquals(listOf("unquote(name)"), specNames)
    }

    /** As `base.ex:431`'s `def encode16` beside the `for`: the written `def` is still listed. */
    fun testAWrittenDefBesideAnUnquotedNameIsListed() {
        assertUnquotedNameNotListed(
            "defmodule Base do\n" +
                "  def encode16(data), do: data\n" +
                "\n" +
                "  for base <- [:upper, :lower] do\n" +
                "    name = :\"encode16#{base}\"\n" +
                "    defp unquote(name)(byte), do: byte\n" +
                "  end\n" +
                "end\n"
        )

        assertEquals(listOf("encode16"), listedClauseNames("encode16"))
    }

    /** An unquoted atom is a name, as `Bitwise`'s `def unquote(:"~~~")(expr)` (Elixir v1.20.4 `bitwise.ex:69`). */
    fun testAnUnquotedAtomNameIsListed() {
        myFixture.configureByText("bitwise.ex", "defmodule Bitwise do\n  def unquote(:\"~~~\")(expr), do: expr\nend\n")

        assertEquals(listOf("~~~"), listedClauseNames("~~~"))
    }

    /** As `Kernel`'s `defmacro first..last//step` (Elixir v1.20.4 `kernel.ex:4282`), which Elixir names `..//`. */
    fun testARangeStepHeadIsListedAsItsName() {
        myFixture.configureByText("kernel.ex", "defmodule Kernel do\n  defmacro first..last//step do\n  end\nend\n")

        assertEquals(listOf("..//"), listedClauseNames("..//"))
    }

    private fun listedClauseNames(name: String): List<String?> =
        gotoSymbolContributor().getItemsByName(name, name, myFixture.project, false)
            .filterIsInstance<CallDefinitionClause>()
            .map { it.name }

    private fun assertUnquotedNameNotListed(code: String) {
        myFixture.configureByText("unquoted.ex", code)
        val gotoSymbolContributor = gotoSymbolContributor()

        val items = gotoSymbolContributor.getNames(myFixture.project, false)
            .filter { it.startsWith("unquote") }
            .flatMap { gotoSymbolContributor.getItemsByName(it, it, myFixture.project, false).toList() }

        assertEmpty("a name known only when the code runs is no symbol", items)
    }

    fun testIssue472() {
        myFixture.configureByFile("issue_472.ex")
        val gotoSymbolContributor = gotoSymbolContributor()
        val itemsByName = gotoSymbolContributor.getItemsByName(
                "decode_auth_type",
                "decode_a",
                myFixture.project,
                false
        )

        assertEquals(1, itemsByName.size)

        assertInstanceOf(itemsByName[0], CallDefinitionClause::class.java)
        val callDefinitionClause = itemsByName[0] as CallDefinitionClause
        assertEquals("decode_auth_type", callDefinitionClause.name)
    }

    @RequiresReadLock
    fun testIssue705BeforeCompile() {
        myFixture.configureByFile("issue_705__before_compile__.ex")
        val elementAtCaret = myFixture.file.findElementAt(myFixture.caretOffset)

        val call = elementAtCaret!!.parent.parent.parent.parent as Call

        val enclosingModularMacroCall = enclosingModularMacroCall(call)
        assertNotNull(enclosingModularMacroCall)

        val modular = CallDefinitionClause.enclosingModular(call)
        assertNotNull(modular)
    }

    @RequiresReadLock
    fun testIssue705TypeFunctions() {
        myFixture.configureByFile("issue_705_type_functions.ex")
        val elementAtCaret = myFixture.file.findElementAt(myFixture.caretOffset)

        val call = elementAtCaret!!.parent.parent.parent as Call

        val enclosingModularMacroCall = enclosingModularMacroCall(call)
        assertNotNull(enclosingModularMacroCall)

        val modular = CallDefinitionClause.enclosingModular(call)
        assertNotNull(modular)
    }

    @RequiresReadLock
    fun testIssue1141() {
        myFixture.configureByFile("issue_1141.ex")
        val elementAtCaret = myFixture.file.findElementAt(myFixture.caretOffset)

        val call = elementAtCaret!!.parent.parent.parent.parent as Call

        val enclosingModularMacroCall = enclosingModularMacroCall(call)
        assertNotNull(enclosingModularMacroCall)

        val modular = CallDefinitionClause.enclosingModular(call)
        assertNotNull(modular)
    }

    /**
     * A second head for the same module/name/arity is what sends the list through
     * `Any.isDecompiled()`, whose `else` branch throws `NotImplementedError` for any type it has no
     * case for. Nothing else pins the `CallDefinitionHead` case.
     */
    fun testIssue1603() {
        myFixture.configureByFile("issue_1603.ex")
        val gotoSymbolContributor = gotoSymbolContributor()
        val itemsByName = gotoSymbolContributor.getItemsByName(
                "collide",
                "coll",
                myFixture.project,
                false
        )

        assertEquals(2, itemsByName.filterIsInstance<CallDefinitionHead>().size)
    }

    @RequiresReadLock
    fun testIssue1228() {
        myFixture.configureByFile("issue_1228.ex")
        val elementAtCaret = myFixture.file.findElementAt(myFixture.caretOffset)

        val call = elementAtCaret!!.parent.parent.parent.parent as Call

        val enclosingModularMacroCall = enclosingModularMacroCall(call)
        assertNotNull(enclosingModularMacroCall)

        val modular = CallDefinitionClause.enclosingModular(call)
        assertNotNull(modular)
    }
}
