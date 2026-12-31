package org.elixir_lang.expander

import com.intellij.codeInsight.completion.CompletionUtil
import com.intellij.openapi.util.io.FileUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiManager
import com.intellij.psi.impl.source.PsiFileImpl
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.declaration.CompletionPosition
import org.elixir_lang.declaration.Use
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.ExpanderSourceRows.renderVisible
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.operation.capture.NonNumeric
import org.elixir_lang.reference.CaptureNameArity
import java.io.File

/**
 * What [ExpanderSource] makes visible at the positions completion runs at that are not a call, in completion's copy of
 * the file being edited, in a project whose module has the leg's SDK.
 */
class ExpanderSourceCompletionPositionHeavyTest : HeavyTestCase() {
    override fun setUp() {
        super.setUp()
        LegSdk.setUp(module, testRootDisposable)
    }

    override fun tearDown() {
        try {
            LegSdk.tearDown(module)
        } finally {
            super.tearDown()
        }
    }

    fun testAnAliasAfterADotSeesTheModulesPublicDefinitions() {
        val position = atCompletion(
            """
            defmodule Target do
              def pub(x), do: x
              def pub(x, y), do: {x, y}
              defp priv, do: :p
              defmacro mac(x), do: x
              defdelegate dele(x), to: Map
            end

            defmodule Caller do
              def go, do: Target.<caret>
            end
            """,
            typed = "",
        ) { leaf -> CompletionPosition.AfterDot(leaf.parent.parent as QualifiableAlias) }

        assertEquals(
            """
            dele/1 line 6
            mac/1 line 5
            pub/1 line 2
            """.trimIndent(),
            render(position),
        )
    }

    /** `padded` has no clause of the capture's arity, and is seen all the same; `pick` is seen at each arity. */
    fun testAQualifiedCaptureSeesTheNamesOfEveryArity() {
        val position = atCompletion(
            """
            defmodule Arities do
              def pick(a, b), do: {a, b}
              def pick(a), do: a
              def pad(a), do: a
              def padded(a, b), do: {a, b}
            end

            defmodule Caller do
              def go, do: &Arities.p<caret>/1
            end
            """,
            typed = "p",
        ) { leaf ->
            val reference = PsiTreeUtil.getParentOfType(leaf, NonNumeric::class.java)!!.reference as CaptureNameArity

            CompletionPosition.Capture(reference.nameElement)
        }

        assertEquals(
            """
            pad/1 line 4
            padded/2 line 5
            pick/1 line 3
            pick/2 line 2
            """.trimIndent(),
            render(position),
        )
    }

    fun testAnMfaAtomSeesTheModulesPublicDefinitions() {
        val position = atCompletion(
            """
            defmodule Mfa do
              def pub_one, do: :ok
              def pub_two, do: :ok
              defp priv, do: :ok
            end

            defmodule Caller do
              def go, do: apply(Mfa, :pub<caret>, [])
            end
            """,
            typed = "pub",
        ) { leaf ->
            val atom = PsiTreeUtil.getParentOfType(leaf, ElixirAtom::class.java)!!

            CompletionPosition.Mfa(atom, Use.mfa(atom)!!.module)
        }

        assertEquals(
            """
            pub_one/0 line 2
            pub_two/0 line 3
            """.trimIndent(),
            render(position),
        )
    }

    /** An entry of a list is no call, so in the module's body it names what a call there can't reach. */
    fun testAnOwnListEntrySeesEveryDefinitionOfItsModuleAtEachArity() {
        val position = atCompletion(
            """
            defmodule Own do
              import Map

              def pub(a), do: a
              def pub(a, b), do: {a, b}
              defp priv(a), do: a
              defmacro mac(a), do: a

              defoverridable pu<caret>
            end
            """,
            typed = "pu",
        ) { leaf -> CompletionPosition.ListEntry(leaf.parent, null) }

        assertEquals(
            """
            mac/1 line 7
            priv/1 line 6
            pub/1 line 4
            pub/2 line 5
            """.trimIndent(),
            render(position),
        )
    }

    fun testAnImportsListEntrySeesTheModulesPublicDefinitionsAtEachArity() {
        val position = atCompletion(
            """
            defmodule Target do
              def pub(x), do: x
              def pub(x, y), do: {x, y}
              defp priv, do: :p
              defmacro mac(x), do: x
            end

            defmodule Caller do
              import Target, only: [pu<caret>]
            end
            """,
            typed = "pu",
        ) { leaf ->
            val import = generateSequence(leaf) { it.parent }.filterIsInstance<Call>().first { it.functionName() == "import" }

            CompletionPosition.ListEntry(leaf.parent, import.finalArguments()!!.first())
        }

        assertEquals(
            """
            mac/1 line 5
            pub/1 line 2
            pub/2 line 3
            """.trimIndent(),
            render(position),
        )
    }

    /** `__MODULE__` in a module a `quote` writes is that module, not the macro's, so the macro's own functions aren't offered. */
    fun testAModuleQualifierInAModuleAQuoteWritesOffersOnlyTheWrittenModulesOwn() {
        val position = atCompletion(
            """
            defmodule L do
              def other, do: 0

              defmacro m do
                quote do
                  defmodule Elixir.Generated do
                    def helper, do: 1
                    def run, do: __MODULE__.<caret>
                  end
                end
              end
            end
            """,
            typed = "",
        ) { leaf -> CompletionPosition.AfterDot(PsiTreeUtil.getParentOfType(leaf, QualifiableAlias::class.java)!!) }

        assertEquals("helper/0 line 7\nrun/0 line 8", render(position))
    }

    /**
     * The position [position] finds at the start of what is [typed] before `<caret>` in the completion copy of a file whose
     * text is [text]: the copy has the dummy identifier at `<caret>`, and the file has nothing.
     */
    private fun atCompletion(
        text: String,
        typed: String,
        position: (PsiElement) -> CompletionPosition,
    ): CompletionPosition {
        val source = text.trimIndent() + "\n"
        val file = file(source.replace("<caret>", ""))
        val copy = read {
            PsiFileFactory.getInstance(project)
                .createFileFromText(
                    file.name,
                    file.language,
                    source.replace("<caret>", CompletionUtil.DUMMY_IDENTIFIER),
                    false,
                    false,
                )
                .also { (it as PsiFileImpl).originalFile = file }
        }
        val offset = source.indexOf("<caret>") - typed.length

        return read { position(copy.findElementAt(offset)!!) }
    }

    /** `lib/source.ex` holding [text], in a source root of the test's module. */
    private fun file(text: String): PsiFile {
        val directory = createTempDir("source")
        FileUtil.writeToFile(File(directory, "lib/source.ex"), text)
        val root = writtenFolder(directory)
        PsiTestUtil.addContentRoot(module, root)
        PsiTestUtil.addSourceRoot(module, root.findChild("lib")!!)
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        return PsiManager.getInstance(project).findFile(root.findFileByRelativePath("lib/source.ex")!!)!!
    }

    /** What [ExpanderSource] makes visible at [position], in name order, each with its arity and the line that declares it. */
    private fun render(position: CompletionPosition): String = renderVisible(read { ExpanderSource.visible(position) })
}
