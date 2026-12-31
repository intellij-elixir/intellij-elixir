package org.elixir_lang.annotator

import org.elixir_lang.PlatformTestCase

/** The annotator reads `false` as the atom it is, so `:false` and `:"false"` are `false`. */
class ModuleAttributeAtomValueTest : PlatformTestCase() {
    fun testDocumentationHiddenWithFalseIsWarnedAboutHoweverItIsWritten() {
        for (hidden in listOf("false", ":false", ":\"false\"", ":\"fals\\x65\"")) {
            myFixture.configureByText("doc.ex", "defmodule M do\n  @doc $hidden\n  def f, do: 1\nend\n")

            assertTrue("`@doc $hidden` should be warned about", descriptions().contains(HIDDEN))
        }
    }

    fun testDocumentationThatIsNotHiddenIsNotWarnedAbout() {
        for (shown in listOf("nil", ":nil", ":true", ":\"x\"", "\"x\"")) {
            myFixture.configureByText("doc.ex", "defmodule M do\n  @doc $shown\n  def f, do: 1\nend\n")

            assertFalse("`@doc $shown` should not be warned about", descriptions().contains(HIDDEN))
        }
    }

    private fun descriptions(): List<String?> = myFixture.doHighlighting().map { it.description }

    private companion object {
        const val HIDDEN = "Will make documented invisible to the documentation extraction tools like ExDoc."
    }
}
