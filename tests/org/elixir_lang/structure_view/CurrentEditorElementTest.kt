package org.elixir_lang.structure_view

import com.intellij.psi.PsiElement
import org.elixir_lang.junit.LightTestCase
import org.elixir_lang.psi.ElixirFile

/**
 * The structure view's element for the caret, which autoscroll from source and the File Structure popup select, is the
 * definition enclosing the caret.
 */
class CurrentEditorElementTest : LightTestCase() {
    fun testCaretInFunctionBodySelectsTheFunction() {
        myFixture.configureByText(
            "current_editor_element.ex",
            """
            defmodule Foo do
              def bar do
                <caret>1
              end
            end
            """.trimIndent()
        )

        val element = Model(myFixture.file as ElixirFile, myFixture.editor).currentEditorElement

        assertTrue("Expected `def bar`, got: $element", (element as? PsiElement)?.text?.startsWith("def bar") == true)
    }

    fun testCaretOnAStructsFieldSelectsTheField() {
        for (fields in listOf("[:a<caret>]", "[(:a<caret>)]", "[((:a<caret>))]", "([:a<caret>])", "(([(:a<caret>)]))")) {
            myFixture.configureByText("current_editor_element.ex", "defmodule Foo do\n  defstruct $fields\nend\n")

            val element = Model(myFixture.file as ElixirFile, myFixture.editor).currentEditorElement

            assertEquals(fields, ":a", (element as? PsiElement)?.text)
        }
    }

    /** However the `defstruct` is called, and beside a field of the other kind. A field's default is no field. */
    fun testCaretOnAFieldSelectsItInEveryDefstruct() {
        val fields = mapOf(
            "defstruct([:<caret>a])" to ":a",
            "defstruct((:<caret>a))" to "defstruct((:a))",
            "defstruct [:<caret>a, b: 1]" to ":a",
            "defstruct [:a, <caret>b: 1]" to "b: 1",
            "defstruct([:a, <caret>b: 1])" to "b: 1",
            "defstruct([<caret>b: 1])" to "b: 1",
            "defstruct(<caret>b: 1)" to "b: 1",
            "defstruct <caret>b: 1" to "b: 1",
            "defstruct b: :<caret>c" to "b: :c",
            "defstruct b: [<caret>c: 1]" to "b: [c: 1]",
            "defstruct [b: [:<caret>c]]" to "b: [:c]",
        )
        val selected = fields.mapValues { (defstruct, _) ->
            myFixture.configureByText("current_editor_element.ex", "defmodule Foo do\n  $defstruct\nend\n")

            (Model(myFixture.file as ElixirFile, myFixture.editor).currentEditorElement as? PsiElement)?.text
        }

        assertEquals(fields, selected)
    }
}
