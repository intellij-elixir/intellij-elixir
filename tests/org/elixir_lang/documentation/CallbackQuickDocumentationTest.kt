package org.elixir_lang.documentation

import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirFileType
import org.elixir_lang.expander.TypeQualifierShapes.QUOTE_WITH_OPTIONS
import org.elixir_lang.expander.TypeQualifierShapes.using
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall

/**
 * A callback's documentation, `@macrocallback`'s as well as `@callback`'s: at its own name, and where a
 * `c:Module.name/arity` link in rendered documentation is followed.
 */
class CallbackQuickDocumentationTest : QuickDocumentationTestCase() {
    fun testCallbackLinkShowsAtDoc() {
        assertLinkShowsAtDoc("callback")
    }

    fun testMacroCallbackLinkShowsAtDoc() {
        assertLinkShowsAtDoc("macrocallback")
    }

    /** A macro that builds its `@callback` with no `quote` writes no `@callback` call, so the expander places it at the macro. */
    fun testACallbackLinkOpensACallbackAMacroBuildsWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText(
            ElixirFileType.INSTANCE,
            """
            defmodule Behaviour do
              defmacro __using__(_) do
                {:@, [], [{:callback, [], [{:"::", [], [{:built, [], [{:integer, [], []}]}, {:term, [], []}]}]}]}
              end
            end

            defmodule Basics do
              use Behaviour
            end
            """.trimIndent()
        )

        val element = ElixirDocumentationProvider().getDocumentationElementForLink(psiManager, "c:Basics.built/1", myFixture.file)

        assertEquals(
            "c:Basics.built/1 should open the callback `use Behaviour` injects, at the macro that builds it",
            "defmacro __using__(_)",
            element?.text?.substringBefore(" do")
        )
    }

    /** In a `quote`, which no module's callbacks are written in, each clause has its own docs. */
    fun testEachClauseOfACallbackInAQuoteShowsItsOwnDocs() {
        listOf("quote", QUOTE_WITH_OPTIONS).forEach { quote ->
            myFixture.configureByText(
                ElixirFileType.INSTANCE,
                using(
                    "Q",
                    "@doc \"First.\"\n      @callback handle(atom) :: :first\n      @doc \"Second.\"\n      @callback handle(list) :: :second",
                    quote,
                )
            )

            val shown = PsiTreeUtil.findChildrenOfType(myFixture.file, AtUnqualifiedNoParenthesesCall::class.java)
                .filter { it.text.startsWith("@callback") }
                .map { clause ->
                    val documentation = ElixirDocumentationProvider().generateDoc(clause, null).orEmpty()

                    listOf(":first", ":second", "First.", "Second.").filter { it in documentation }
                }

            assertEquals(quote, listOf(listOf(":first", "First."), listOf(":second", "Second.")), shown)
        }
    }

    private fun assertLinkShowsAtDoc(attributeName: String) {
        myFixture.configureByText(
            ElixirFileType.INSTANCE,
            """
            defmodule Behaviour do
              @doc "Handles one message."
              @$attributeName handle(term()) :: :ok
            end
            """.trimIndent()
        )

        val provider = ElixirDocumentationProvider()
        val element = provider.getDocumentationElementForLink(psiManager, "c:Behaviour.handle/1", myFixture.file)

        assertNotNull("c:Behaviour.handle/1 should resolve to the @$attributeName", element)

        val documentation = provider.generateDoc(element!!, null)

        assertNotNull("Documentation should be shown for a documented @$attributeName", documentation)
        assertTrue(
            "Expected the @doc body in the documentation, got: $documentation",
            documentation!!.contains("Handles one message.")
        )
    }

    fun testACallbacksOwnNameShowsItsClausesAndDoc() = assertOwnNameShowsItsClausesAndDoc("callback")

    fun testACallbacksOwnNameShowsItsClausesAndDocWithTheExpanderOn() = withTheExpanderOn(::testACallbacksOwnNameShowsItsClausesAndDoc)

    fun testAMacroCallbacksOwnNameShowsItsClausesAndDoc() = assertOwnNameShowsItsClausesAndDoc("macrocallback")

    fun testAMacroCallbacksOwnNameShowsItsClausesAndDocWithTheExpanderOn() = withTheExpanderOn(::testAMacroCallbacksOwnNameShowsItsClausesAndDoc)

    fun testAHiddenCallbacksOwnNameShowsNothing() =
        assertEquals("", documentationAt("@doc false\n  @callback handle(atom) :: :ok", "handle"))

    fun testAHiddenCallbacksOwnNameShowsNothingWithTheExpanderOn() = withTheExpanderOn(::testAHiddenCallbacksOwnNameShowsNothing)

    fun testAnOperatorCallbacksOwnNameShowsItsHeadAndDoc() =
        assertShows(documentationAt("@doc \"Adds.\"\n  @callback term + term :: term", "+"), "@callback term + term :: term", "Adds.")

    fun testAnOperatorCallbacksOwnNameShowsItsHeadAndDocWithTheExpanderOn() = withTheExpanderOn(::testAnOperatorCallbacksOwnNameShowsItsHeadAndDoc)

    fun testACallbackNamedByAnUnquotedAtomShowsItsHeadAndDoc() =
        assertShows(
            documentationAt("@doc \"Odd.\"\n  @callback unquote(:\"odd name\")(term) :: term", "odd name"),
            "@callback unquote(:\"odd name\")(term) :: term",
            "Odd.",
        )

    fun testACallbackNamedByAnUnquotedAtomShowsItsHeadAndDocWithTheExpanderOn() =
        withTheExpanderOn(::testACallbackNamedByAnUnquotedAtomShowsItsHeadAndDoc)

    /** At either clause's name, both clauses' heads and the first's `@doc`. */
    private fun assertOwnNameShowsItsClausesAndDoc(attributeName: String) {
        val clauses = listOf("@$attributeName handle(atom) :: :ok", "@$attributeName handle(integer) :: :ok")
        val body = "@doc \"Handles one message.\"\n  ${clauses.joinToString("\n  ")}"

        for (mention in listOf("handle(atom)", "handle(integer)")) {
            assertShows(documentationAt(body, mention), *clauses.toTypedArray(), "Handles one message.")
        }
    }

    /** The documentation at the start of the first [mention] in a behaviour whose body is [body]. */
    private fun documentationAt(body: String, mention: String): String =
        quickDocumentationIn("behaviour.ex", "defmodule Behaviour do\n  ${body.replaceFirst(mention, "<caret>$mention")}\nend\n")

    private fun assertShows(documentation: String, vararg texts: String) {
        val shown = StringUtil.unescapeXmlEntities(documentation)

        for (text in texts) assertTrue("Expected `$text`, got: $documentation", text in shown)
    }
}
