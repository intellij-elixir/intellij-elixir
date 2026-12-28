package org.elixir_lang.model.psi.words

import org.elixir_lang.PlatformTestCase

/** The atoms a file's templates spell where the platform's literal word search for them finds nothing. */
class TemplateSpellingsIndexTest : PlatformTestCase() {
    fun testEscapedNameIsAKey() = assertKey(sigil("{M.\"fo\\x6f\"(1)}"), "foo")

    fun testEscapedNameAfterAnEscapedTerminatorIsAKey() = assertKey(
        "defmodule C do\n  def render(assigns) do\n    ~H\"{M.\\\"fo\\x6f\\\"(1)}\"\n  end\nend\n",
        "foo"
    )

    fun testOperatorIsAKey() = assertKey(sigil("{1 <~> 2}"), "<~>")

    fun testLiteralNameIsNotAKey() = assertNotKey(sigil("{M.foo(1)}"), "foo")

    /** A call split over two lines of a heredoc is one expression, so it is read from the lines' text together. */
    fun testHeredocLinesAreOneTemplate() = assertKey(sigil("{M.\n    \"fo\\x6f\"(1)}"), "foo")

    /** `~E` and `~L` are injected with EEx, which holds Elixir, as `~H` is with HEEx. */
    fun testEexSigilsAreKeyed() {
        for (name in listOf("E", "L")) {
            assertKey(sigil("<p><%= M.\"fo\\x6f\"(1) %></p>", name), "foo")
        }
    }

    /** Braces are Elixir in HEEx but markup in EEx, whose Elixir is only `<%= ... %>`. */
    fun testEexBracesAreNotElixir() = assertNotKey(sigil("<p>{1 <~> 2}</p>", "E"), "<~>")

    /** `~r` is injected with a regex and `~S` with nothing: neither holds Elixir. */
    fun testSigilsWithoutElixirAreNotKeyed() {
        for (name in listOf("r", "S")) {
            assertNotKey(sigil("<%= 1 <~> 2 %>", name), "<~>")
        }
    }

    /** What a file's own Elixir spells is [SpellingsIndex]'s. */
    fun testHostElixirIsNotAKey() = assertNotKey("M.\"fo\\x6f\"(1)", "foo")

    private fun assertKey(text: String, key: String) {
        val keys = keys(text)

        assertTrue("`$key` is not a key of `$text`: $keys", key in keys)
    }

    private fun assertNotKey(text: String, key: String) {
        val keys = keys(text)

        assertFalse("`$key` is a key of `$text`: $keys", key in keys)
    }

    private fun keys(text: String): Set<String> = myFixture.indexKeys(TemplateSpellings.INDEXER, text)
}
