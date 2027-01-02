package org.elixir_lang.psi

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.PlatformTestCase

/** An `.eex` template's view module is the one compiling it with `EEx.function_from_file(..., Path.expand(...))`. */
class EExViewFileTest : PlatformTestCase() {
    fun testAliases() = assertViewFile("EEx", "Path")

    fun testElixirPrefixedEEx() = assertViewFile("Elixir.EEx", "Path")

    fun testQuotedEEx() = assertViewFile(":\"Elixir.EEx\"", "Path")

    fun testElixirPrefixedPath() = assertViewFile("EEx", "Elixir.Path")

    /** Elixir drops parentheses round one expression, so each of these compiles the template in `X`. */
    fun testInParentheses() {
        val view = myFixture.addFileToProject("x.ex", "")
        myFixture.configureByText("t.eex", "<%= 1 %>")

        val compile = "EEx.function_from_file(:def, :render, Path.expand(\"t.eex\", __DIR__))"
        val path = "Path.expand(\"t.eex\", __DIR__)"
        val module = "defmodule X do\n  require EEx\n\n  $compile\nend"
        val sources = listOf("(", "((").flatMap { open ->
            val close = ")".repeat(open.length)

            listOf(
                "$open$module$close\n",
                module.replace(compile, "$open$compile$close"),
                module.replace(path, "$open$path$close"),
                module.replace("\"t.eex\"", "$open\"t.eex\"$close"),
                module.replace("__DIR__", "${open}__DIR__$close"),
            )
        }

        assertEquals(
            sources.joinToString("\n") { "$it: x.ex, defmodule X do" },
            sources.joinToString("\n") { source ->
                WriteCommandAction.runWriteCommandAction(project) { view.fileDocument.run { replaceString(0, textLength, source) } }
                PsiDocumentManager.getInstance(project).commitAllDocuments()

                "$source: ${elixirRoot().viewFile()?.name}, ${elixirRoot().viewModular()?.text?.lineSequence()?.first()}"
            },
        )
    }

    /** A `do` block is counted with the arguments, but isn't written among them. */
    fun testADoBlockForAnArgument() {
        val view = myFixture.addFileToProject("x.ex", "")
        myFixture.configureByText("t.eex", "<%= 1 %>")

        for (compile in listOf(
            "EEx.function_from_file(:def, :render, Path.expand(\"t.eex\") do\n  end)",
            "EEx.function_from_file(:def, :render) do\n  end",
        )) {
            WriteCommandAction.runWriteCommandAction(project) {
                view.fileDocument.run { replaceString(0, textLength, "defmodule X do\n  require EEx\n\n  $compile\nend\n") }
            }
            PsiDocumentManager.getInstance(project).commitAllDocuments()

            assertNull(compile, elixirRoot().viewFile())
        }
    }

    private fun elixirRoot(): ElixirFile = myFixture.file.viewProvider.getPsi(ElixirLanguage) as ElixirFile

    private fun assertViewFile(eex: String, path: String) {
        myFixture.addFileToProject(
            "x.ex",
            "defmodule X do\n  require EEx\n\n  $eex.function_from_file(:def, :render, $path.expand(\"t.eex\", __DIR__))\nend\n"
        )
        myFixture.configureByText("t.eex", "<%= 1 %>")

        assertEquals("x.ex", elixirRoot().viewFile()?.name)
    }
}
