package org.elixir_lang.psi.scope.variable

import com.intellij.openapi.application.ReadAction
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.ElixirList
import org.elixir_lang.psi.ElixirVariable
import org.elixir_lang.psi.call.Call
import java.util.concurrent.Callable

class BindingPatternTest : PlatformTestCase() {
    fun testANameInADefinitionHeadBinds() {
        configure(
            "defmodule M do\n  def f(x), do: x\n  def g([y]), do: y\n  def h(handler(module: module)), do: module\nend\n"
        )

        assertTrue("a parameter", binds(calls("x").first()))
        assertFalse("a read in the body", binds(calls("x").last()))
        assertTrue("a list in a head", binds(elements(ElixirList::class.java).single()))
        assertTrue("a call in a head", binds(elements(Call::class.java).single { it.text == "handler(module: module)" }))
    }

    fun testWhatAnUnquoteInADefinitionHeadUnquotesDoesNotBind() {
        configure("defmodule M do\n  def unquote(name)(unquote_splicing(args), a), do: :ok\nend\n")

        assertFalse("the name", binds(calls("name").single()))
        assertFalse("a splice", binds(calls("args").single()))
        assertTrue("a parameter beside them", binds(calls("a").single()))
    }

    fun testWhatAMapInADefinitionHeadReadsDoesNotBind() {
        configure("defmodule M do\n  def f(%S{s | a: [v]}, %S{b c: %T{x: [w]}}), do: :ok\nend\n")

        assertFalse("a list an update reads", binds(elements(ElixirList::class.java).first()))
        assertFalse("a name alone beside an error", binds(elements(ElixirVariable::class.java).single { it.text == "b" }))
        assertTrue("a list in the value after it", binds(elements(ElixirList::class.java).last()))
    }

    fun testAPinnedNameOnTheLineUnderItsPinDoesNotBind() {
        configure("x = 1\n^\nx = 2\n")

        assertFalse(binds(calls("x")[1]))
    }

    fun testACaseClausesPinnedNameOnTheLineUnderItsPinDoesNotBind() {
        configure("x = 1\ncase y do ^\nx -> x end\n")

        assertFalse(binds(calls("x")[1]))
    }

    private fun configure(text: String) {
        myFixture.configureByText("m.ex", text)
    }

    private fun binds(element: PsiElement): Boolean =
        ReadAction.nonBlocking(Callable { BindingPattern.binds(element) }).executeSynchronously()

    private fun calls(text: String): List<Call> = elements(Call::class.java).filter { it.text == text }

    private fun <T : PsiElement> elements(type: Class<T>): List<T> =
        PsiTreeUtil.findChildrenOfType(myFixture.file, type).toList()
}
