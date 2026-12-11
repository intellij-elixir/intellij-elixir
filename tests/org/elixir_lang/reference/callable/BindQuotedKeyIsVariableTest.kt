package org.elixir_lang.reference.callable

import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirKeywordKey
import org.elixir_lang.reference.Callable

/** A key of `quote`'s `bind_quoted:` list is the variable it binds, wherever the `quote` sits and however the key is written. */
class BindQuotedKeyIsVariableTest : PlatformTestCase() {
    fun testPairKeyInADefBody() = assertVariable("def f do\n    quote bind_quoted: [<caret>x: 1], do: x\n  end")

    fun testTupleKeyInADefBody() = assertVariable("def f do\n    quote bind_quoted: [{:<caret>x, 1}], do: x\n  end")

    fun testTupleKeyUnderAMatch() = assertVariable("def f do\n    ast = quote bind_quoted: [{:<caret>x, 1}], do: x\n  end")

    fun testAtomValueIsNotAVariable() = assertNotVariable("def f do\n    quote bind_quoted: [x: <caret>:y], do: x\n  end")

    private fun assertVariable(body: String) = assertTrue(isVariable(body))

    private fun assertNotVariable(body: String) = assertFalse(isVariable(body))

    private fun isVariable(body: String): Boolean {
        myFixture.configureByText("bind_quoted.ex", "defmodule M do\n  $body\nend\n")
        val leaf = myFixture.file.findElementAt(myFixture.caretOffset)
        val key = PsiTreeUtil.getParentOfType(leaf, ElixirKeywordKey::class.java, ElixirAtom::class.java)!!

        return Callable.isVariable(key)
    }
}
