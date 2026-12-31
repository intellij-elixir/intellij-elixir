package org.elixir_lang.psi.impl.declarations

import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.model.psi.type.TypeVariables
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall

/**
 * A `when` guard on a `@spec` declares type variables through keyword restrictions. A guard that is
 * something else, here a string, declares none.
 */
class UnhandledTypeRestrictionTest : PlatformTestCase() {
    fun testUnrestrictedGuardDeclaresNothingWithoutAnError() {
        myFixture.configureByText(
            "guard.ex",
            """
            defmodule Guard do
              @spec f(a) :: a when "x"
              def f(a), do: a
            end
            """.trimIndent()
        )
        val typespec = PsiTreeUtil.findChildOfType(myFixture.file, AtUnqualifiedNoParenthesesCall::class.java)!!

        val (declared, errors) = captureLoggedErrors { TypeVariables.declaredBy(typespec) }

        assertEmpty("a guard that restricts nothing declares nothing", declared)
        assertEmpty("a guard that restricts nothing is not an error", errors)
    }
}
