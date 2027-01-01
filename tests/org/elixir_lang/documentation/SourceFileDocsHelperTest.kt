package org.elixir_lang.documentation

import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirFileType
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.Module
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.identifierName

/**
 * Pins that `@typedoc`/`@doc` written as a single-line string, rather than a heredoc, produces
 * documentation.
 *
 * Only the heredoc shape was ever modelled, so a single-line documentation string reached a
 * `TODO()` and threw `kotlin.NotImplementedError` while Quick Documentation was being rendered.
 */
class SourceFileDocsHelperTest : PlatformTestCase() {
    fun testTypeDocFromSingleLineString() {
        val docs = fetchDocsForModuleAttribute(
            """
            defmodule SingleLineTypeDoc do
              @typedoc "The result of an operation."
              @type t :: :ok | :error
            end
            """.trimIndent(),
            attributeName = "type"
        )

        val typeDocumentation = assertInstanceOf(docs, FetchedDocs.TypeDocumentation::class.java)

        assertEquals("SingleLineTypeDoc", typeDocumentation.module)
        assertEquals("The result of an operation.", typeDocumentation.typedoc)
    }

    fun testCallbackDocFromSingleLineString() {
        val docs = fetchDocsForModuleAttribute(
            """
            defmodule SingleLineCallbackDoc do
              @doc "Handles one message."
              @callback handle(term()) :: :ok
            end
            """.trimIndent(),
            attributeName = "callback"
        )

        val callbackDocumentation = assertInstanceOf(docs, FetchedDocs.CallbackDocumentation::class.java)

        assertEquals("SingleLineCallbackDoc", callbackDocumentation.module)
        assertEquals("Handles one message.", callbackDocumentation.doc)
    }

    fun testMacroCallbackDocFromSingleLineString() {
        val docs = fetchDocsForModuleAttribute(
            """
            defmodule SingleLineMacroCallbackDoc do
              @doc "Expands one message."
              @macrocallback expand(term()) :: Macro.t()
            end
            """.trimIndent(),
            attributeName = "macrocallback"
        )

        val callbackDocumentation = assertInstanceOf(docs, FetchedDocs.CallbackDocumentation::class.java)

        assertEquals("SingleLineMacroCallbackDoc", callbackDocumentation.module)
        assertEquals("Expands one message.", callbackDocumentation.doc)
    }

    fun testTypeDocFromHeredoc() {
        val docs = fetchDocsForModuleAttribute(
            """
            defmodule HeredocTypeDoc do
              @typedoc ""${'"'}
              The result of an operation.
              ""${'"'}
              @type t :: :ok | :error
            end
            """.trimIndent(),
            attributeName = "type"
        )

        val typeDocumentation = assertInstanceOf(docs, FetchedDocs.TypeDocumentation::class.java)

        assertEquals("HeredocTypeDoc", typeDocumentation.module)
        assertEquals("The result of an operation.\n", typeDocumentation.typedoc)
    }

    /** As in the docs a `.beam` holds. */
    fun testEscapesInADocAreDecoded() {
        val shown = listOf("\"Write `\\#{x}`, `a \\\\ b`.\"", "\"\"\"\n  Write `\\#{x}`, `a \\\\ b`.\n  \"\"\"").flatMap { doc ->
            val code = "defmodule Escaped do\n  @moduledoc $doc\n  @typedoc $doc\n  @type t :: :ok\n  @doc $doc\n  @callback f() :: t()\nend\n"
            val type = fetchDocsForModuleAttribute(code, "type") as FetchedDocs.TypeDocumentation
            val callback = fetchDocsForModuleAttribute(code, "callback") as FetchedDocs.CallbackDocumentation
            val module = PsiTreeUtil.findChildrenOfType(myFixture.file, Call::class.java).single { Module.`is`(it) }
            val moduleDoc = (SourceFileDocsHelper.fetchDocs(module, remote = true) as FetchedDocs.ModuleDocumentation).moduledoc

            listOf("@moduledoc $moduleDoc", "@typedoc ${type.typedoc}", "@doc ${callback.doc}").map(String::trim)
        }
        val text = "Write `#{x}`, `a \\ b`."

        assertEquals(List(2) { listOf("@moduledoc $text", "@typedoc $text", "@doc $text") }.flatten().joinToString("\n"), shown.joinToString("\n"))
    }

    /** `@moduledoc false` hides the module, however `false` is written: `:false` and `:"false"` are the atom `false`. */
    fun testLastModuleDocWrittenAsAnAtomHidesTheModule() {
        for (hidden in listOf("false", ":false", ":\"false\"", "nil", ":nil", ":\"nil\"")) {
            myFixture.configureByText(
                ElixirFileType.INSTANCE,
                "defmodule Hidden do\n  @moduledoc \"x\"\n  @moduledoc $hidden\nend\n"
            )

            val module = PsiTreeUtil.findChildrenOfType(myFixture.file, Call::class.java).single { Module.`is`(it) }

            assertNull("`@moduledoc $hidden` hides the module", SourceFileDocsHelper.fetchDocs(module, remote = true))
        }
    }

    fun testEarlierModuleDocIsShownWhenTheLastIsNotHidden() {
        for (shown in listOf("\"y\"", ":true", ":\"true\"")) {
            myFixture.configureByText(
                ElixirFileType.INSTANCE,
                "defmodule Shown do\n  @moduledoc \"x\"\n  @moduledoc $shown\nend\n"
            )

            val module = PsiTreeUtil.findChildrenOfType(myFixture.file, Call::class.java).single { Module.`is`(it) }

            assertNotNull(
                "`@moduledoc $shown` does not hide the module",
                SourceFileDocsHelper.fetchDocs(module, remote = true)
            )
        }
    }

    private fun fetchDocsForModuleAttribute(code: String, attributeName: String): FetchedDocs? {
        myFixture.configureByText(ElixirFileType.INSTANCE, code)

        val moduleAttribute = PsiTreeUtil
            .findChildrenOfType(myFixture.file, AtUnqualifiedNoParenthesesCall::class.java)
            .single { it.atIdentifier.identifierName() == attributeName }

        return SourceFileDocsHelper.fetchDocs(moduleAttribute, remote = true)
    }
}
