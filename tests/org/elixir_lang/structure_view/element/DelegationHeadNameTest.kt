package org.elixir_lang.structure_view.element

import com.intellij.navigation.NavigationItem
import com.intellij.psi.search.GlobalSearchScope.allScope
import com.intellij.psi.stubs.StubIndex
import com.intellij.util.IdempotenceChecker
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.expander.dropPsi
import org.elixir_lang.navigation.gotoSymbolItemsNamed
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.NamedElement
import org.elixir_lang.psi.loads
import org.elixir_lang.psi.stub.index.AllName
import org.elixir_lang.structure_view.Model

/** A delegated function is listed under the atom its head quotes to, as its clauses and the index name it. */
class DelegationHeadNameTest : PlatformTestCase() {
    fun testStructureViewListsAnUnquotedAtomHeadByItsAtom() =
        assertStructureView("defdelegate unquote(:ab)(x), to: N", "ab/1")

    fun testStructureViewListsADecomposedHeadComposed() =
        assertStructureView("defdelegate $DECOMPOSED(x), to: N", "$PRECOMPOSED/1")

    fun testStructureViewListsAHeadWithoutArguments() {
        for (head in listOf("foo", "(foo)", "foo()", "[foo]")) assertStructureView("defdelegate $head, to: N", "foo/0")
    }

    fun testStructureViewListsAnOperatorHead() = assertStructureView("defdelegate a + b, to: N", "+/2")

    fun testStructureViewListsAHeadByTheArityItDefines() {
        assertStructureView("defdelegate unquote(:ab)(), to: N", "ab/0")
        assertStructureView("defdelegate first..last//step, to: N", "..///3")
    }

    fun testStructureViewListsAHeadAtEachArityItsDefaultsGive() {
        assertStructureView("defdelegate foo(a, b \\\\ 1), to: N", "foo/1", "foo/2")
        assertStructureView("defdelegate foo(a, b), to: N", "foo/2")
        assertStructureView("defdelegate foo(unquote_splicing(args)), to: N", "foo/1")
    }

    /** Elixir refuses the guard, but a file being edited can hold it. */
    fun testStructureViewListsAHeadByTheArgumentsItWritesBesideAGuard() {
        val guarded = "foo(a, b, c, unquote_splicing(args)) when is_atom(a)"

        for (head in listOf(guarded, "($guarded)", "(($guarded))", "[$guarded]")) {
            assertStructureView("defdelegate $head, to: N", "foo/4")
        }
    }

    /** Neither is a head, but a file being edited can hold them. */
    fun testStructureViewListsNothingForAHeadWithoutAName() {
        for (head in listOf("f.(x)", "(a not in b)")) assertStructureView("defdelegate $head, to: N")
    }

    fun testGotoSymbolListsAnUnquotedAtomHeadByItsAtom() =
        assertGotoSymbol("defdelegate unquote(:ab)(x), to: N", "ab", "unquote(:ab)(x)")

    fun testGotoSymbolListsADecomposedHeadByItsComposedName() =
        assertGotoSymbol("defdelegate $DECOMPOSED(x), to: N", PRECOMPOSED, "$DECOMPOSED(x)")

    fun testGotoSymbolListsTheHeadOfADefdelegateInParentheses() {
        for (name in listOf("foo", "def")) {
            for (head in listOf("$name(x)", "($name(x))", "[$name(x)]")) {
                assertGotoSymbol("defdelegate $head, to: N", name, "$name(x)")
                assertGotoSymbol("defdelegate($head, to: N)", name, "$name(x)")
            }
        }
    }

    fun testGotoSymbolListsAHeadWithoutArguments() {
        for (head in listOf("foo", "(foo)", "[foo]")) {
            assertGotoSymbol("defdelegate $head, to: N", "foo", "foo")
            assertGotoSymbol("defdelegate($head, to: N)", "foo", "foo")
        }
    }

    fun testGotoSymbolListsAHeadWithEmptyOrNoParenthesesRoundItsArguments() {
        assertGotoSymbol("defdelegate foo(), to: N", "foo", "foo()")
        assertGotoSymbol("defdelegate (foo a), to: N", "foo", "foo a")
    }

    fun testGotoSymbolListsAHeadOnce() {
        for (head in listOf("foo(a, b)", "foo(a, b \\\\ 1)", "foo(unquote_splicing(args))")) {
            assertGotoSymbol("defdelegate $head, to: N", "foo", head)
        }
    }

    fun testGotoSymbolListsAHeadBesideAClause() =
        assertGotoSymbol("def foo(a, b), do: a\n  defdelegate foo(c, d), to: N", "foo", "foo(a, b)", "foo(c, d)")

    /** Only the first argument is a head. */
    fun testGotoSymbolListsNothingForTheOptionsOfADefdelegate() {
        assertGotoSymbol("defdelegate foo(x), opts()", "opts")
        assertGotoSymbol("defdelegate(foo(x), opts())", "opts")
        assertGotoSymbol("defdelegate foo(x), opts", "opts")
        assertGotoSymbol("defdelegate foo(x), to: target", "target")
    }

    /** A variable of a `quote` is in the same index as a head. */
    fun testGotoSymbolLoadsNoFileForAQuotedVariable() {
        IdempotenceChecker.disableRandomChecksUntil(testRootDisposable)
        myFixture.addFileToProject(
            "quoted.ex",
            "defmodule Quoted do\n  defmacro m do\n    quote do\n      total = 1\n    end\n  end\nend\n",
        )
        dropPsi(project)
        assertEquals(1, StubIndex.getElements(AllName.KEY, "total", project, allScope(project), NamedElement::class.java).size)

        val (items, loaded) = loads(project) { gotoSymbolItemsNamed(project, "total") }

        assertEmpty(items)
        assertEmpty(loaded)
    }

    private fun assertStructureView(delegation: String, vararg expected: String) {
        myFixture.configureByText("delegation.ex", "defmodule M do\n  $delegation\nend\n")
        val module = Model(myFixture.file as ElixirFile, null).root.children.single()

        assertEquals(
            delegation,
            expected.toList(),
            module.children.filterIsInstance<CallDefinition>().map { it.presentation.presentableText },
        )
    }

    private fun assertGotoSymbol(delegation: String, name: String, vararg expected: String) {
        myFixture.configureByText("delegation.ex", "defmodule M do\n  $delegation\nend\n")

        val items = gotoSymbolItemsNamed(project, name)

        assertEquals(delegation, expected.toList(), items.map { it.presentation!!.presentableText })
        assertEquals(delegation, emptyList<NavigationItem>(), items.filterNot { it.canNavigate() })
    }

    private companion object {
        const val DECOMPOSED = "cafe\u0301"
        const val PRECOMPOSED = "caf\u00e9"
    }
}
