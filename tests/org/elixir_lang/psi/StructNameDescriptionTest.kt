package org.elixir_lang.psi

import com.intellij.psi.ElementDescriptionUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.usageView.UsageViewTypeLocation
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.call.Call

/** The name in the braces of `%name{}` is the kind of name that it is where it is written alone. */
class StructNameDescriptionTest : PlatformTestCase() {
    fun testANameInBracesIsDescribedAsItIsAlone() {
        val places = listOf("def f(%s), do: 1", "def f(v), do: %s = v")
        val names = listOf("name", "_", "_name", "__MODULE__")
        val alone = mutableMapOf<String, String>()
        val inBraces = mutableMapOf<String, String>()

        for (place in places) {
            for (name in names) {
                val row = "$name in $place"
                alone[row] = describe(place.format(name), name, Call::class.java)
                inBraces[row] = describe(place.format("%$name{}"), name, ElixirVariable::class.java)
            }
        }

        assertEquals(alone, inBraces)
    }

    /** The plugin doesn't know what `refute_receive` binds. */
    fun testANameThatNothingKnownBindsIsAVariableOrIgnored() {
        val place = "test \"a\" do\n    refute_receive %s, 100\n  end"

        assertEquals(
            mapOf("name" to "variable", "_name" to "ignored", "_" to "ignored"),
            listOf("name", "_name", "_").associateWith { describe(place.format("%$it{}"), it, ElixirVariable::class.java) }
        )
    }

    private fun describe(line: String, name: String, type: Class<out PsiElement>): String {
        myFixture.configureByText("user.ex", "defmodule Foo do\n  $line\nend")
        val element = PsiTreeUtil.findChildrenOfType(myFixture.file, type).single { it.text == name }

        return ElementDescriptionUtil.getElementDescription(element, UsageViewTypeLocation.INSTANCE)
    }
}
