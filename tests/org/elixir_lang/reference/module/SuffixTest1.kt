package org.elixir_lang.reference.module

import com.intellij.psi.PsiPolyVariantReference
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.completion.shownLookupStrings
import org.elixir_lang.psi.ElixirAlias

class SuffixTest : PlatformTestCase() {
    /** With no qualifier, the alias is offered and not the module it names, as IEx offers the alias alone. */
    fun testCompletion() {
        myFixture.configureByFiles("completion.ex", "suffix.ex")

        assertSameElements(myFixture.shownLookupStrings(), "Suffix")
    }

    fun testReference() {
        myFixture.configureByFiles("reference.ex", "suffix.ex")
        val alias = myFixture
                .file
                .findElementAt(myFixture.caretOffset)!!
                .parent
                .prevSibling
                .firstChild
        assertInstanceOf(alias, ElixirAlias::class.java)

        val polyVariantReference = alias.reference as PsiPolyVariantReference?
        assertNotNull(polyVariantReference)

        val resolveResults = polyVariantReference!!.multiResolve(false)
        assertEquals(resolveResults.size, 2)

        // defmodule
        assertEquals("defmodule Prefix.Suffix do\nend", resolveResults[0].element!!.text)
        // alias
        assertEquals("alias Prefix.Suffix", resolveResults[1].element!!.text)
    }

    override fun getTestDataPath(): String = "testData/org/elixir_lang/reference/module/suffix"
}
