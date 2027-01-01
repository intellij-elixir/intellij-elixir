package org.elixir_lang.model.psi.variable

import com.intellij.model.psi.PsiSymbolReferenceService
import com.intellij.openapi.util.registry.Registry
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirSyntaxHighlighter.Companion.FUNCTION_DECLARATION
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.declaration.DistinctKeyScheme
import org.elixir_lang.model.psi.MarkedSource
import org.elixir_lang.model.psi.assertAtEach
import org.elixir_lang.model.psi.assertRenames
import org.elixir_lang.model.psi.assertUsageView
import org.elixir_lang.psi.call.Call

/** The `version` that `def version` defines is a function, whatever variable `version` is bound around it. */
@Suppress("UnstableApiUsage")
class VariableBesideDefinitionTest : PlatformTestCase() {
    fun testRenameWritesTheVariableOrTheFunction() = myFixture.assertRenames(MODULE, "1", "2", "3", "4", "5")

    fun testUsageViewListsTheVariableOrTheFunction() = myFixture.assertUsageView(MODULE, "1", "2", "3", "4", "5")

    fun testRenameInAQuoteWritesTheVariable() = myFixture.assertRenames(QUOTE, "1")

    fun testUsageViewInAQuoteListsTheVariable() = myFixture.assertUsageView(QUOTE, "1")

    fun testTheDefinitionsNameIsColouredAsADeclarationAndCallsNothing() {
        val scheme = DistinctKeyScheme(testRootDisposable)

        myFixture.assertAtEach(
            Triple(false, setOf(FUNCTION_DECLARATION), emptyList<Any>()),
            MODULE.text,
            "def <caret>version", "def <caret>process(data)"
        ) {
            val offset = myFixture.caretOffset
            val head = PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(offset), Call::class.java)!!

            Triple(
                VariableSymbol.isDeclaration(head),
                scheme.keysAt(myFixture.doHighlighting(), offset, head.functionName()!!.length),
                PsiSymbolReferenceService.getService().getReferences(head).toList()
            )
        }
    }

    fun testRenameTakesASpecWithItsFunctionAndATypeWithItsType() = myFixture.assertRenames(SPEC, "1", "2", "3", "4", "5")

    fun testUsageViewListsNoTypeAsTheVariable() = myFixture.assertUsageView(SPEC, "1", "3", "5")

    /** The platform works out each kept answer once more as it is read, and fails where the two differ. */
    fun testEachKeptAnswerAUsageViewReadsIsTheOneWorkedOutAgain() {
        Registry.get("platform.random.idempotence.check.rate").setValue(1, testRootDisposable)

        myFixture.assertUsageView(SPEC, "1", "3", "5")
    }

    private companion object {
        val MODULE = MarkedSource(
            """
            defmodule Release do
              «1=version» = "1.0"
              def «2=version», do: unquote(«1:version»)
              def current, do: «2:version»()

              «4=process» = :start
              def «5=process»(data), do: {unquote(«4:process»), data}

              for «3=name» <- [:major, :minor] do
                def unquote(«3:name»)(a), do: {unquote(«3:name»), a}
              end
            end
            """.trimIndent()
        )

        val SPEC = MarkedSource(
            """
            defmodule Sizes do
              «1=version» = "1.0"
              @spec «2:version» :: String.t()
              def «2=version», do: unquote(«1:version»)

              «3=size» = 5
              @type «4=size» :: integer
              @spec double(«4:size») :: «4:size»
              @type sized :: unquote(«3:size»)
              @type named :: String.unquote(«1:version»)()
              def double(n), do: n * unquote(«3:size»)

              for «5=name» <- [:major, :minor] do
                @spec unquote(«5:name»)() :: integer
                def unquote(«5:name»)(), do: 1
              end
            end
            """.trimIndent()
        )

        val QUOTE = MarkedSource(
            """
            defmodule Schema do
              defmacro __using__(_opts) do
                «1=repo» = Repo

                quote do
                  def repo, do: unquote(«1:repo»)
                end
              end
            end
            """.trimIndent()
        )
    }
}
