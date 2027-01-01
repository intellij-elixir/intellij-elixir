package org.elixir_lang.psi.scope.type

import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.model.psi.type.TypeVariableSymbol
import org.elixir_lang.model.psi.type.TypeVariables
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall

class UnhandledTypeHeadArgumentTest : PlatformTestCase() {
    fun testUnnameableTypeHeadArgumentDoesNotReportAnError() {
        val (declared, errors) = captureLoggedErrors { declaredBy("@type t(\"x\") :: term") }

        assertEquals(emptyList<String>(), declared)
        assertEmpty("an unnameable head argument is not an error", errors)
    }

    fun testANameInAStructDeclaresNoTypeVariable() =
        assertEquals(emptyList<String>(), declaredBy("@type t(%S{a: x, b: , c: y}) :: {x, y}"))

    fun testANameInAStructMissingACommaDeclaresNoTypeVariable() =
        assertEquals(emptyList<String>(), declaredBy("@type t(%S{b a: %T{x: v}}) :: {b, v}"))

    fun testABareNameBesideAStructDeclaresATypeVariable() =
        assertEquals(listOf("a", "b"), declaredBy("@type t(a, %S{x: y}, (b)) :: {a, b}"))

    /** The names of the type variables [type] declares. */
    private fun declaredBy(type: String): List<String?> {
        myFixture.configureByText("gap.ex", "defmodule Gap do\n  $type\nend\n")
        val typespec = PsiTreeUtil.findChildOfType(myFixture.file, AtUnqualifiedNoParenthesesCall::class.java)!!

        return TypeVariables.declaredBy(typespec).map(TypeVariableSymbol::variableName)
    }
}
