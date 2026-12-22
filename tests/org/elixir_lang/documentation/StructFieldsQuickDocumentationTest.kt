package org.elixir_lang.documentation

import com.intellij.lang.documentation.DocumentationMarkup
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import org.elixir_lang.expander.legLevel
import org.elixir_lang.language_level.ElixirLanguageFeature.DEFSTRUCT_BIND_QUOTED

/**
 * Quick Documentation on a struct's name lists the struct's fields under Fields, between the module and its `@moduledoc`:
 * each in `defstruct` order with its default, and whether it is enforced. With Run the expander off it lists none.
 */
class StructFieldsQuickDocumentationTest : QuickDocumentationTestCase() {
    fun testAStructsNameListsNoFields() {
        val documentation = documentationOf(TEAM, "%Te<caret>am{}")

        assertNoFields(documentation)
        assertTrue(documentation, "A team." in documentation)
    }

    fun testAStructWithNoModuledocShowsNothing() {
        configure(undocumented(""), "%Te<caret>am{}")

        assertNull(quickDocumentationAtCaret())
    }

    fun testAStructsNameListsItsFieldsInOrderWithTheExpanderOn() = withTheExpanderOn {
        val documentation = documentationOf(TEAM, "%Te<caret>am{}")

        assertEquals(documentation, TEAM_FIELDS, fields(documentation))
    }

    fun testTheFieldsAreBetweenTheModuleAndItsModuledocWithTheExpanderOn() = withTheExpanderOn {
        val documentation = documentationOf(TEAM, "%Te<caret>am{}")
        val places = listOf("<b>Team</b>", DocumentationMarkup.DEFINITION_END, "Fields", "active: true", "A team.").map(documentation::indexOf)

        assertDoesntContain(places, -1)
        assertEquals(documentation, places.sorted(), places)
    }

    fun testAnEnforcedFieldIsMarkedWithTheExpanderOn() = withTheExpanderOn {
        val documentation = documentationOf(
            "defmodule Team do\n  @moduledoc \"A team.\"\n  @enforce_keys [:id]\n  defstruct [:id, :source]\nend",
            "%Te<caret>am{id: 1}"
        )

        assertEquals(documentation, listOf("id: nil enforced", "source: nil"), fields(documentation))
    }

    fun testACompiledStructListsItsFieldsWithTheExpanderOn() = withTheExpanderOn {
        val documentation = documentationOf(TEAM, "%UR<caret>I{}")
        val fields = listOf("scheme", "authority", "userinfo", "host", "port", "path", "query", "fragment").map { "$it: nil" }

        // Up to 1.13 a compiled struct's fields are recorded in no order.
        if (DEFSTRUCT_BIND_QUOTED.isSufficient(legLevel())) {
            assertEquals(documentation, fields, fields(documentation))
        } else {
            assertSameElements(fields(documentation), fields)
        }
    }

    fun testTheDefmodulesNameListsTheFieldsWithTheExpanderOn() = withTheExpanderOn {
        val documentation = quickDocumentationIn("team.ex", TEAM.replace("defmodule Team", "defmodule Te<caret>am"))

        assertEquals(documentation, TEAM_FIELDS, fields(documentation))
    }

    fun testAPatternsStructListsItsFieldsWithTheExpanderOn() = withTheExpanderOn {
        val documentation = documentationOf(TEAM, "(fn %Te<caret>am{} = t -> t end)")

        assertEquals(documentation, TEAM_FIELDS, fields(documentation))
    }

    fun testModuleAsAStructsNameListsItsFieldsWithTheExpanderOn() = withTheExpanderOn {
        val documentation = quickDocumentationIn(
            "team.ex",
            TEAM.replace("\nend", "\n\n  def new, do: %__MOD<caret>ULE__{}\nend")
        )

        assertEquals(documentation, TEAM_FIELDS, fields(documentation))
    }

    fun testWithNoModuledocTheModuleAndItsFieldsAreShownWithTheExpanderOn() = withTheExpanderOn {
        assertHeaderAndFields(undocumented(""))
    }

    fun testWithModuledocFalseTheModuleAndItsFieldsAreShownWithTheExpanderOn() = withTheExpanderOn {
        assertHeaderAndFields(undocumented("  @moduledoc false\n"))
    }

    /** A struct's `inspect/1` is its own, so a default that is one is not shown. */
    fun testAStructDefaultShowsTheNameAloneWithTheExpanderOn() = withTheExpanderOn {
        val documentation = documentationOf(
            "defmodule Team do\n  @moduledoc \"A team.\"\n  defstruct [:id, site: %URI{}]\nend",
            "%Te<caret>am{}"
        )

        assertEquals(documentation, listOf("id: nil", "site"), fields(documentation))
    }

    fun testALongDefaultIsCutWithTheExpanderOn() = withTheExpanderOn {
        val documentation = documentationOf(
            "defmodule Team do\n  @moduledoc \"A team.\"\n  defstruct text: \"${"a".repeat(60)}\"\nend",
            "%Te<caret>am{}"
        )

        assertEquals(documentation, listOf("text: \"${"a".repeat(38)}${Typography.ellipsis}"), fields(documentation))
    }

    fun testANameAndADefaultAreShownAsWrittenWithTheExpanderOn() = withTheExpanderOn {
        val documentation = documentationOf(
            "defmodule Team do\n  @moduledoc \"A team.\"\n  defstruct [\"first-name\": \"<b>&amp;\"]\nend",
            "%Te<caret>am{}"
        )

        assertEquals(documentation, listOf("\"first-name\": \"<b>&amp;\""), fields(documentation))
    }

    /** Elixir's own `Inspect` leaves `__exception__` out, and no code writes it. */
    fun testAnExceptionListsItsWrittenFieldsWithTheExpanderOn() = withTheExpanderOn {
        val documentation = documentationOf(
            "defmodule Lost do\n  @moduledoc \"Lost.\"\n  defexception [:message, __meta__: 1]\nend",
            "%Lo<caret>st{}"
        )

        assertEquals(documentation, listOf("message: nil", "__meta__: 1"), fields(documentation))
    }

    fun testAnUndocumentedExceptionWithNoWrittenFieldShowsNothingWithTheExpanderOn() = withTheExpanderOn {
        configure("defmodule Lost do\n  defexception []\nend", "%Lo<caret>st{}")

        assertNull(quickDocumentationAtCaret())
    }

    fun testAChangedDefaultIsShownInTheStructsOwnFileWithTheExpanderOn() = withTheExpanderOn {
        myFixture.configureByText(
            "team.ex",
            "defmodule Team do\n  defstruct a: 1\n\n  def new, do: %__MOD<caret>ULE__{}\nend\n"
        )
        assertEquals(listOf("a: 1"), fields(quickDocumentationAtCaret().orEmpty()))

        changeDefault(myFixture.file)

        assertEquals(listOf("a: 2"), fields(quickDocumentationAtCaret().orEmpty()))
    }

    fun testAChangedDefaultIsShownInAnotherFileWithTheExpanderOn() = withTheExpanderOn {
        val team = myFixture.addFileToProject("lib/team.ex", "defmodule Team do\n  defstruct a: 1\nend\n")
        myFixture.configureByText("user.ex", "defmodule User do\n  def f, do: %Te<caret>am{}\nend\n")
        assertEquals(listOf("a: 1"), fields(quickDocumentationAtCaret().orEmpty()))

        changeDefault(team)

        assertEquals(listOf("a: 2"), fields(quickDocumentationAtCaret().orEmpty()))
    }

    fun testAModuleWithNoStructListsNoFieldsWithTheExpanderOn() = withTheExpanderOn {
        val documentation = documentationOf("defmodule Team do\n  @moduledoc \"A team.\"\nend", "Te<caret>am.new()")

        assertNoFields(documentation)
        assertTrue(documentation, "A team." in documentation)
    }

    fun testAnUndocumentedModuleWithNoStructShowsNothingWithTheExpanderOn() = withTheExpanderOn {
        configure("defmodule Team do\nend", "Te<caret>am.new()")

        assertNull(quickDocumentationAtCaret())
    }

    fun testAStructWithNoFieldsListsNoneWithTheExpanderOn() = withTheExpanderOn {
        assertNoFields(documentationOf("defmodule Team do\n  @moduledoc \"A team.\"\n  defstruct []\nend", "%Te<caret>am{}"))
    }

    fun testAFollowedLinkToACompiledStructListsItsFieldsWithTheExpanderOn() = withTheExpanderOn {
        configure("defmodule Team do\n  @moduledoc \"See `URI`.\"\nend", "Te<caret>am.new()")
        val opened = myFixture.followedLinkAtCaret(project, "psi_element://URI").orEmpty()

        assertContainsElements(fields(opened), "scheme: nil")
    }

    fun testALinkFollowedFromACompiledModulesDocumentationListsTheStructsFieldsWithTheExpanderOn() = withTheExpanderOn {
        configure(TEAM, "Str<caret>ing.length(\"\")")
        val opened = myFixture.followedLinkAtCaret(project, "psi_element://URI").orEmpty()

        assertContainsElements(fields(opened), "scheme: nil")
    }

    private fun assertHeaderAndFields(module: String) {
        val documentation = documentationOf(module, "%Te<caret>am{}")

        assertEquals(documentation, listOf("<i>module</i> <b>Team</b>"), definition(documentation))
        assertEquals(documentation, TEAM_FIELDS, fields(documentation))
        assertDoesntContain(documentation, DocumentationMarkup.CONTENT_START)
    }

    /** Changes the default `a: 1` in [file] to `a: 2`, as typing over it does. */
    private fun changeDefault(file: PsiFile) {
        val manager = PsiDocumentManager.getInstance(project)
        val document = manager.getDocument(file)!!

        WriteCommandAction.runWriteCommandAction(project) {
            document.setText(document.text.replace("a: 1", "a: 2"))
            manager.commitAllDocuments()
        }
    }

    private fun assertDoesntContain(documentation: String, part: String) = assertFalse(documentation, part in documentation)

    private fun assertNoFields(documentation: String) = assertDoesntContain(documentation, "Fields")

    /** Quick Documentation at the caret in [expression], a function's body beside [module]. */
    private fun documentationOf(module: String, expression: String): String {
        configure(module, expression)

        return quickDocumentationAtCaret().orEmpty()
    }

    private fun configure(module: String, expression: String) {
        myFixture.addFileToProject("lib/team.ex", "$module\n")
        myFixture.configureByText("user.ex", "defmodule User do\n  def f, do: $expression\nend\n")
    }

    /** `Team`, with [moduledoc] in place of its own. */
    private fun undocumented(moduledoc: String): String = TEAM.replace("  @moduledoc \"A team.\"\n", moduledoc)

    /** The rows of [documentation]'s Fields, as they read; none where it has no Fields. */
    private fun fields(documentation: String): List<String> =
        documentation
            .substringAfter(DocumentationMarkup.SECTION_HEADER_START + "Fields" + DocumentationMarkup.SECTION_SEPARATOR, "")
            .substringBefore(DocumentationMarkup.SECTION_END)
            .split("<p>")
            .map { StringUtil.unescapeXmlEntities(it.replace(Regex("<[^>]*>"), "")).trim() }
            .filter(String::isNotEmpty)

    private companion object {
        const val TEAM = "defmodule Team do\n  @moduledoc \"A team.\"\n  defstruct [:id, :source, active: true]\nend"
        val TEAM_FIELDS = listOf("id: nil", "source: nil", "active: true")
    }
}
