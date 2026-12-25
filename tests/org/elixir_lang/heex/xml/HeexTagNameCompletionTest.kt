package org.elixir_lang.heex.xml

import org.elixir_lang.code_insight.completion.shownLookupStrings
import org.elixir_lang.heex.reference.HeexHostTestCase
import org.elixir_lang.heex.reference.heexHeredocModuleText

/** HTML's tags are offered inside a component's or a slot's tag as they are inside an HTML tag. */
class HeexTagNameCompletionTest : HeexHostTestCase() {
    fun testInsideLocalComponent() = assertHtmlTagsOffered("<.header>\n<di<caret>\n</.header>")

    fun testInsideRemoteComponent() = assertHtmlTagsOffered("<Layouts.app flash={@flash}>\n<di<caret>\n</Layouts.app>")

    fun testInsideSlot() = assertHtmlTagsOffered("<.header>\n<:actions>\n<di<caret>\n</:actions>\n</.header>")

    fun testInsideComponentInComponent() =
        assertHtmlTagsOffered("<Layouts.app>\n<.header>\n<di<caret>\n</.header>\n</Layouts.app>")

    fun testInsideHtmlTagInComponent() = assertHtmlTagsOffered("<.header>\n<div>\n<di<caret>\n</div>\n</.header>")

    fun testInsideHtmlTag() = assertHtmlTagsOffered("<section>\n<di<caret>\n</section>")

    fun testAttributesOfHtmlTagInComponent() {
        for ((name, text) in hosts("<.header>\n<div cl<caret>>x</div>\n</.header>")) {
            val offered = myFixture.shownLookupStrings(name, text)

            assertTrue("$name offered $offered", "class" in offered)
        }
    }

    /** [body] as a `.heex` file and as a `~H` heredoc. */
    private fun hosts(body: String): List<Pair<String, String>> = listOf(
        "page.html.heex" to "$body\n",
        "caret.ex" to heexHeredocModuleText(body),
    )

    private fun assertHtmlTagsOffered(body: String) {
        for ((name, text) in hosts(body)) {
            val offered = myFixture.shownLookupStrings(name, text)

            assertSameElements("in $name", offered, listOf("div", "dialog", "dir", "bdi", "audio"))
        }
    }
}
