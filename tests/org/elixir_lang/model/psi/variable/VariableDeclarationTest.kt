package org.elixir_lang.model.psi.variable

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ElixirVariable
import org.elixir_lang.psi.call.Call

/**
 * Pins [VariableSymbol.isDeclaration], the predicate that decides whether a name binds a variable.
 *
 * "Is a variable", [VariableSymbol.classify], is a separate question. The cases here are the shapes where the two
 * answers were unasserted or could plausibly disagree.
 */
class VariableDeclarationTest : PlatformTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/model/psi/variable"

    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    /**
     * A function-head name (`process` in `def process(data)`) must NOT be classified as a variable
     * declaration, otherwise variable find-usages/navigation could latch onto the definition head.
     */
    fun testFunctionHeadNameIsNotVariableDeclaration() {
        myFixture.configureByFiles("head_declaration.ex")
        val element = myFixture.file.findElementAt(myFixture.caretOffset)
        assertNotNull("Element at caret should exist", element)

        // Sanity: the caret really is on the def head name (so the guard path is exercised).
        assertTrue(
            "Caret should be on the def head name",
            CallDefinitionClause.isHead(element!!)
        )
        assertFalse(
            "A function-head name must not be treated as a variable declaration",
            VariableSymbol.isDeclaration(element)
        )
    }

    /**
     * `Callable.isVariable` has treated a `var!` name as a variable since 2016, but nothing covered
     * `var!` on the declaration path.
     */
    fun testVarBangNameIsVariableDeclaration() {
        myFixture.configureByFiles("var_bang_declaration.ex")

        val subject = classifiableAtCaret()

        assertEquals("Should have classified the `foo` inside `var!`", "foo", subject.text)
        assertEquals(
            "The name inside `var!` should classify as a variable",
            VariableSymbol.Kind.VARIABLE,
            VariableSymbol.classify(subject)
        )
        assertTrue(
            "`var!(foo) = 1` should declare `foo`",
            VariableSymbol.isDeclaration(subject)
        )
    }

    /**
     * The negative control for the test above: same `var!` name, same classification, but on the
     * RIGHT of the match, where it is a read rather than a binding. Without this, a
     * [VariableSymbol.isDeclaration] that simply returned `true` for anything inside `var!` would
     * satisfy the first test and still be wrong.
     */
    fun testVarBangNameInMatchRightOperandIsNotDeclaration() {
        myFixture.configureByFiles("var_bang_read.ex")

        val subject = classifiableAtCaret()

        assertEquals("Should have classified the `foo` inside `var!`", "foo", subject.text)
        assertEquals(
            "The name inside `var!` should still classify as a variable",
            VariableSymbol.Kind.VARIABLE,
            VariableSymbol.classify(subject)
        )
        assertFalse(
            "`x = var!(foo)` reads `foo`, so it must not be a declaration",
            VariableSymbol.isDeclaration(subject)
        )
    }

    fun testAMapsEntryAfterAGapDeclaresItsVariable() = assertDeclares("%{\"a\" => , \"b\" => v}", "v")

    fun testEntriesOnBothSidesOfAGapDeclareTheirVariables() = assertDeclares("%S{a: v, b: , c: w}", "v", "w")

    fun testAPipeAfterAValueLeavesTheEntriesDeclaring() = assertDeclares("%S{a: v, b: w | }", "v", "w")

    fun testAPipeAfterANameAloneLeavesTheEntryBeforeItDeclaring() = assertDeclares("%S{a: v, b | c: w}", "v")

    fun testAnUpdateWithAGapDeclaresNothing() = assertDeclares("%S{s | b: }")

    fun testEntriesOnBothSidesOfAGapInAnUpdateDeclareNothing() = assertDeclares("%S{s | a: v, b: , c: w}")

    fun testAnEntryAfterAnUpdatesFirstGapDeclaresNothing() {
        assertDeclares("%S{s | b: , c: w}")
        assertDeclarations("def f(%S{s | b: , c: w}), do: 1")
        assertDeclarations("def f(x) do\n%S{s | b: , c: w} = x\nend", "x")
    }

    fun testAValueAfterAMissingCommaDeclaresItsVariables() = assertDeclares("%S{a: [v] b: %T{x: w}}", "v", "w")

    /** `b` is a key still being typed. */
    fun testANameAloneBeforeAnEntryDeclaresNothing() = assertDeclares("%S{b a: %T{x: v}}", "v")

    fun testANameAloneBesideAnErrorIsNotADeclaration() {
        assertDeclarations("def f(%S{b a: %T{x: v}}), do: 1", "v")
        assertDeclarations("def f(x) do\n%S{b a: %T{x: v}} = x\nend", "x", "v")
    }

    fun testWhatAnUpdateReadsIsNotADeclaration() {
        assertDeclarations("def f(%S{s | a: v}), do: 1")
        assertDeclarations("def f(x) do\n%S{s | a: v} = x\nend", "x")
    }

    fun testAMatchInAnUpdateDeclaresItsLeft() {
        assertDeclarations("def f(%S{s | a: v = w}), do: 1", "v")
        assertDeclarations("def f(x) do\n%S{s | a: v = w} = x\nend", "x", "v")
    }

    /** Elixir takes a name in a key only with a `^`, which may be still to be typed. */
    fun testANameInAKeyIsNotADeclaration() {
        assertDeclarations("def f(k, %{k => v}), do: 1", "k", "v")
        assertDeclarations("def f(k, %{^k => v}), do: 1", "k", "v")
        assertDeclarations("def f(x) do\n%{k => v} = x\nend", "x", "v")
        assertDeclarations("def f(x), do: for(%{k => v} <- x, do: 1)", "x", "v")
    }

    fun testAQuoteOnTheLeftOfAMatchDeclaresNothingItReturns() {
        assertDeclarations("def f(v) do\nquote do x end = v\nend", "v")
        assertDeclarations("def f(v) do\nquote(do: x) = v\nend", "v")
    }

    fun testAMatchInAQuoteDeclaresItsLeft() =
        assertDeclarations("def f(v) do\nquote do x = 1 end = v\nquote do y = 1 end\nend", "v", "x", "y")

    fun testANameInParenthesesAsAKeyWithNoValueYetIsNotADeclaration() =
        assertDeclarations("def f(k, %{(k) => }), do: 1", "k")

    fun testAMatchInAKeyDeclares() = assertDeclarations("def f(%{(k = w) => v}), do: 1", "k", "w", "v")

    fun testANameInAKeyResolvesToTheParameter() = assertResolves("def f(k, %{<caret>k => v}), do: v", "k, %")

    fun testAMatchInAKeyBindsForTheCodeAfterIt() {
        assertResolves("def f do\nm = %{(k = g()) => 1}\n{m, <caret>k}\nend", "k = g")
        assertResolves("def f do\nm = %{(k = 1) => (k = 2)}\n{m, <caret>k}\nend", "k = 2")
    }

    fun testANameAloneInAKeyBindsNothingForTheCodeAfterIt() {
        assertResolves("def f(k) do\nm = %{k => 1}\n{m, <caret>k}\nend", "k) do")
        assertResolves("def f(k, m) do\n%{k => v} = m\n{v, <caret>k}\nend", "k, m) do")
        assertResolves("def f(k, m) do\n%{^k => v} = m\n{v, <caret>k}\nend", "k, m) do")
    }

    fun testAMatchInAKeyDoesNotBindForTheRestOfTheMap() {
        assertResolves("def f(k), do: %{(k = 1) => <caret>k}", "k), do")
        assertResolves("def f(k) do\nm = %{(k = 1) => 0, 5 => <caret>k}\nm\nend", "k) do")
    }

    /** That the name at the caret in [definition] resolves to the one that starts [declaration], alone. */
    private fun assertResolves(definition: String, declaration: String) {
        val file = myFixture.configureByText("m.ex", "defmodule M do\n$definition\nend\n")
        val read = file.findReferenceAt(myFixture.caretOffset) as? PsiPolyVariantReference

        assertEquals(
            definition,
            listOf(file.text.indexOf(declaration)),
            read?.multiResolve(false).orEmpty().filter { it.isValidResult }.map { it.element!!.textOffset }
        )
    }

    /** The one-letter names of [definition] that [VariableSymbol.isDeclaration] is true of, in order. */
    private fun assertDeclarations(definition: String, vararg expected: String) {
        val file = myFixture.configureByText("m.ex", "defmodule M do\n$definition\nend\n")
        val names = PsiTreeUtil.findChildrenOfAnyType(file, ElixirVariable::class.java, Call::class.java)
            .filter { it.textLength == 1 }

        assertEquals(expected.toList(), names.filter(VariableSymbol::isDeclaration).map { it.text })
    }

    /** The names, of `s`, `b`, `v` and `w`, that a read in the body finds declared in [parameter]. */
    private fun assertDeclares(parameter: String, vararg expected: String) {
        val head = "defmodule M do\n  def f($parameter), do: "
        val names = listOf("s", "b", "v", "w")
        val file = myFixture.configureByText("m.ex", "$head{${names.joinToString()}}\nend\n")

        val declared = names.filterIndexed { index, _ ->
            val read = file.findReferenceAt(head.length + 1 + index * 3) as? PsiPolyVariantReference

            read?.multiResolve(false).orEmpty().any { it.isValidResult && it.element!!.textOffset < head.length }
        }

        assertEquals(expected.toList(), declared)
    }

    /**
     * The caret sits on an identifier leaf, but [VariableSymbol.classify] only accepts an
     * `UnqualifiedNoArgumentsCall` or an [ElixirVariable] - so walk up to the nearest element it
     * will actually classify, and fail loudly rather than silently asserting against a `null`
     * classification if there is none.
     */
    private fun classifiableAtCaret(): PsiElement {
        val leaf = myFixture.file.findElementAt(myFixture.caretOffset)
        assertNotNull("Element at caret should exist", leaf)

        val subject = generateSequence(leaf as PsiElement) { it.parent }
            .firstOrNull { it is ElixirVariable || (it is Call && VariableSymbol.classify(it) != null) }

        assertNotNull(
            "Expected an element at the caret that VariableSymbol can classify",
            subject
        )

        return subject!!
    }
}
