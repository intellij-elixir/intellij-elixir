package org.elixir_lang.psi

import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.completion.parameterTail
import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret
import org.elixir_lang.code_insight.nonDeclarationUsageCountAtCaret
import org.elixir_lang.declaration.disableExpander

/**
 * An `import` brings in no special form, so a module's own `alias/1` is reached by no call written `alias Foo`. With the
 * expander on and no SDK, as here, a name is looked for in every module, so the rows on what an `import` brings in turn
 * it off.
 */
class ImportedSpecialFormTest : PlatformTestCase() {
    fun testASpecialFormDoesNotReachTheImportedModulesFunctionOfItsName() =
        assertEquals(emptyList<String>(), destinationLines("import Odd", "al<caret>ias Foo"))

    fun testASpecialFormDoesNotReachAFunctionOfItsNameThatOnlyNames() =
        assertEquals(emptyList<String>(), destinationLines("import Odd, only: [alias: 1]", "al<caret>ias Foo"))

    fun testASpecialFormDoesNotReachAFunctionOfItsNameBesideExcept() =
        assertEquals(emptyList<String>(), destinationLines("import Odd, except: [aliased: 1]", "al<caret>ias Foo"))

    fun testACallAtAnArityThatIsNoSpecialFormReachesTheImportedFunction() {
        addWide()

        assertEquals(
            listOf("def unquote(:alias)(a, b, c), do: {a, b, c}"),
            destinationLines("import Wide", "al<caret>ias(1, 2, 3)")
        )
    }

    /** The first `import` brings in nothing, and `except:` subtracts from that. */
    fun testExceptAfterAnImportOfASpecialFormAloneBringsInNothing() {
        disableExpander(testRootDisposable)

        assertEquals(
            emptyList<String>(),
            destinationLines("import Odd, only: [alias: 1]\n  import Odd, except: [other: 1]", "ali<caret>ased(1)")
        )
    }

    fun testFindUsagesOfAFunctionWithASpecialFormsNameDoesNotListTheSpecialForm() {
        myFixture.addFileToProject("other.ex", "defmodule Other do\n  import Odd\n  alias Foo\nend\n")
        configure("import Odd, except: [<caret>alias: 1]", "aliased(1)")

        assertEquals("the `except:` key alone", 1, myFixture.nonDeclarationUsageCountAtCaret(project))
    }

    fun testCompletionOffersTheImportedNameOnlyAtAnArityThatIsNoSpecialForm() {
        disableExpander(testRootDisposable)
        addWide()
        configure("import Odd\n  import Wide", "ali<caret>")
        myFixture.completeBasic()

        assertEquals(
            listOf("alias(a, b, c)", "aliased(a)"),
            myFixture.lookupElements!!
                .filter { it.lookupString.startsWith("alias") }
                .map { it.lookupString + parameterTail(it) }
                .sorted()
        )
    }

    private fun destinationLines(import: String, call: String): List<String> {
        configure(import, call)

        return myFixture.gotoDeclarationLinesAtCaret()
    }

    private fun addWide() {
        myFixture.addFileToProject("wide.ex", "defmodule Wide do\n  def unquote(:alias)(a, b, c), do: {a, b, c}\nend\n")
    }

    private fun configure(import: String, call: String) {
        myFixture.addFileToProject(
            "odd.ex",
            "defmodule Odd do\n  def unquote(:alias)(a), do: a\n  def aliased(a), do: a\nend\n"
        )
        myFixture.configureByText("caller.ex", "defmodule Caller do\n  $import\n\n  def g, do: :ok\n\n  $call\nend\n")
    }
}
