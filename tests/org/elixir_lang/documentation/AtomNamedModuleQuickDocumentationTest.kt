package org.elixir_lang.documentation

/** Quick Documentation for a definition in a module named with an atom names the module by that atom. */
class AtomNamedModuleQuickDocumentationTest : QuickDocumentationTestCase() {
    fun testModuleHeaderNamesTheAtom() {
        myFixture.configureByText(
            "quick_doc.ex",
            """
            defmodule :"a.b" do
              @doc "Multiplies two numbers."
              def multiply(a, b) do
                a * b
              end
            end

            defmodule Caller do
              def run do
                :"a.b".mul<caret>tiply(2, 3)
              end
            end
            """.trimIndent()
        )

        val documentation = quickDocumentationAtCaret()

        assertNotNull("Quick Documentation should be shown for a documented function", documentation)
        assertTrue(
            "Expected the module header to name the atom, got: $documentation",
            documentation!!.contains("<i>module</i> <b>:&quot;a.b&quot;</b>")
        )
    }

    fun testModuleHeaderKeepsTheElixirPrefixOfAnAtomThatIsNotAnAlias() {
        myFixture.configureByText(
            "quick_doc.ex",
            """
            defmodule :"Elixir.foo bar" do
              @doc "Multiplies two numbers."
              def multiply(a, b) do
                a * b
              end
            end

            defmodule Caller do
              def run do
                :"Elixir.foo bar".mul<caret>tiply(2, 3)
              end
            end
            """.trimIndent()
        )

        val documentation = quickDocumentationAtCaret()

        assertNotNull("Quick Documentation should be shown for a documented function", documentation)
        assertTrue(
            "Expected the module header to name the whole atom, got: $documentation",
            documentation!!.contains("<i>module</i> <b>:&quot;Elixir.foo bar&quot;</b>")
        )
    }

    /** The atom a `defmodule` names is the module's name, so Quick Documentation there shows the module's `@moduledoc`. */
    fun testQuickDocBeforeTheDeclaringAtomShowsModuledoc() = assertShowsModuledoc(declared("defmodule <caret>:foo do"))

    fun testQuickDocInTheDeclaringAtomShowsModuledoc() = assertShowsModuledoc(declared("defmodule :f<caret>oo do"))

    /** A caret on the space after the name documents no `defmodule`: the call around the name is not what it names. */
    fun testQuickDocAfterTheDeclaringAtomDocumentsNoDefmodule() {
        myFixture.configureByText("atom_named_module_quick_doc.ex", declared("defmodule :foo<caret> do"))

        assertFalse(quickDocumentationAtCaret().orEmpty().contains("Kernel"))
    }

    /** A use of the atom, with nothing but a space before it, documents the module it names. */
    fun testQuickDocBeforeAnAtomNamingTheModuleShowsModuledoc() =
        assertShowsModuledoc(declared("defmodule :foo do", uses = "def run, do: apply(<caret>:foo, :f, [])"))

    /** The same, as the first argument of a call written with no parentheses. */
    fun testQuickDocBeforeAnAtomAfterACallNameShowsModuledoc() =
        assertShowsModuledoc(declared("defmodule :foo do", uses = "def run, do: foo <caret>:foo"))

    fun testQuickDocBeforeTheDeclaringAtomShowsModuledocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocBeforeTheDeclaringAtomShowsModuledoc)

    fun testQuickDocInTheDeclaringAtomShowsModuledocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocInTheDeclaringAtomShowsModuledoc)

    fun testQuickDocAfterTheDeclaringAtomDocumentsNoDefmoduleWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocAfterTheDeclaringAtomDocumentsNoDefmodule)

    fun testQuickDocBeforeAnAtomNamingTheModuleShowsModuledocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocBeforeAnAtomNamingTheModuleShowsModuledoc)

    fun testQuickDocBeforeAnAtomAfterACallNameShowsModuledocWithTheExpanderOn() =
        withTheExpanderOn(::testQuickDocBeforeAnAtomAfterACallNameShowsModuledoc)

    /** A decompiled `.beam`'s `defmodule :compiled_atom` declares its module as a source one does. */
    fun testQuickDocBeforeTheDeclaringAtomOfADecompiledModuleShowsModuledoc() = assertShowsDecompiledModuledoc()

    fun testQuickDocBeforeTheDeclaringAtomOfADecompiledModuleShowsModuledocWithTheExpanderOn() =
        withTheExpanderOn(::assertShowsDecompiledModuledoc)

    private fun assertShowsDecompiledModuledoc() {
        val library = myFixture.addCompiledLibrary(
            "defmodule Compiled do\n  @moduledoc \"Describes a value.\"\n  def f, do: :ok\nend\n",
            CompiledBuild(":compiled_atom"),
        )
        myFixture.configureFromExistingVirtualFile(library.findChild("compiled_atom.beam")!!)
        val text = myFixture.editor.document.text
        myFixture.editor.caretModel.moveToOffset(text.indexOf("defmodule :compiled_atom") + "defmodule ".length)

        val documentation = quickDocumentationAtCaret()

        assertNotNull("Quick Documentation should be shown for a decompiled module's name", documentation)
        assertTrue("Expected the @moduledoc in the documentation, got: $documentation", documentation!!.contains("Describes a value."))
    }

    /** `:foo`, declared by [header] and documented "Describes a value.", then `Caller`, whose body is [uses]. */
    private fun declared(header: String, uses: String = "def run, do: :ok"): String =
        """
        $header
          @moduledoc "Describes a value."
          def f, do: :ok
        end

        defmodule Caller do
          $uses
        end
        """.trimIndent()

    private fun assertShowsModuledoc(text: String) {
        myFixture.configureByText("atom_named_module_quick_doc.ex", text)

        val documentation = quickDocumentationAtCaret()

        assertNotNull("Quick Documentation should be shown for a module named by an atom", documentation)
        assertTrue("Expected the @moduledoc in the documentation, got: $documentation", documentation!!.contains("Describes a value."))
        assertTrue("Expected the module's atom in the documentation, got: $documentation", documentation.contains(":foo"))
    }
}
