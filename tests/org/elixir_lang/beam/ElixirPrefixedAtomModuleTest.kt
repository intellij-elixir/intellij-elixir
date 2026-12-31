package org.elixir_lang.beam

import com.intellij.openapi.application.ReadAction
import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.callAtCaret
import org.elixir_lang.declaration.declaringModuleName
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.documentation.quickDocumentationAtCaret
import java.io.File

/** A compiled module named by an atom that starts `Elixir.` but is not an alias keeps the whole atom as its name. */
class ElixirPrefixedAtomModuleTest : BeamLibraryTestCase() {
    override val ebinDirectory: File = File("testData/org/elixir_lang/beam/elixir_prefixed_atom_module/ebin").absoluteFile

    fun testDecompiledHeadWritesTheWholeAtom() {
        openBeam("Elixir.foo.beam")

        val text = myFixture.editor.document.text

        assertTrue("Expected `defmodule :\"Elixir.foo\" do` in:\n$text", text.contains("defmodule :\"Elixir.foo\" do"))
    }

    fun testQuickDocumentationNamesTheModuleByItsAtom() {
        myFixture.configureByText(
            "quick_doc.ex",
            """
            defmodule Caller do
              def run do
                :"Elixir.foo".hel<caret>lo()
              end
            end
            """.trimIndent()
        )

        val documentation = myFixture.quickDocumentationAtCaret(project)

        assertNotNull("Quick Documentation should be shown for a documented compiled function", documentation)
        assertTrue(
            "Expected the module header to name the atom, got: $documentation",
            documentation!!.contains("<i>module</i> <b>:&quot;Elixir.foo&quot;</b>")
        )
    }

    fun testEitherSourceNamesTheModuleOfAFunctionByItsIndexName() {
        myFixture.configureByText("caller.ex", "defmodule Caller do\n  def run, do: :\"Elixir.foo\".hello(<caret>)\nend\n")

        eachExpanderSetting(testRootDisposable) { setting ->
            val modules = ReadAction.computeBlocking<List<String?>, Throwable> {
                sourceFor(Feature.DOCUMENTATION).candidates(Use.of(myFixture.callAtCaret())!!, false).map { it.declaringModuleName() }
            }

            assertEquals("expander $setting", listOf(":Elixir.foo"), modules)
        }
    }

    fun testAnAliasUnderTheUnquotedAtomIsTheModuleUnderIt() {
        myFixture.addFileToProject("inner.ex", "defmodule :\"Elixir.foo.Inner\" do\nend\n")
        myFixture.configureByText(
            "quoting.ex",
            "defmodule Quoting do\n  defmacro m do\n    quote do\n      unquote(:\"Elixir.foo\").Inn<caret>er\n    end\n  end\nend\n"
        )

        assertEquals(listOf("defmodule :\"Elixir.foo.Inner\" do"), myFixture.gotoDeclarationLinesAtCaret())
    }
}
