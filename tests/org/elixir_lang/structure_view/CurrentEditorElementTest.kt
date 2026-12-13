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
}
