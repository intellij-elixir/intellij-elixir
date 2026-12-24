package org.elixir_lang.structure_view

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.call.Visibility
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.call.Call
import org.elixir_lang.structure_view.element.EExFunctionFrom

/**
 * `EEx.function_from_*` builds a node but was absent from [Model.isSuitableCall].
 *
 * The call is qualified and [Model.isSuitableCall] answers from a bare `ResolveState`, a combination
 * `build` never produces - it threads an entrance of its own.
 */
class EExFunctionFromNodeTest : PlatformTestCase() {
    override fun getTestDataPath(): String = "testData/org/elixir_lang/structure_view/ex_unit"

    private fun configure(): List<Call> {
        myFixture.configureByFiles("eex_host.ex", "eex.ex")

        return PsiTreeUtil
            .findChildrenOfType(myFixture.file, Call::class.java)
            .filter { call -> call.functionName()?.startsWith("function_from_") == true }
    }

    /**
     * Calls [Model.isSuitableCall] per call because it is also the crash guard: a null `ENTRANCE` reaching
     * `isAncestor` used to throw here.
     */
    fun testAFunctionFromCallIsACaretSyncTarget() {
        val calls = configure()

        assertFalse("the fixture must contain function_from_* calls", calls.isEmpty())

        val unclaimed = calls.filterNot { call -> Model.isSuitableCall(call) }.map { it.text.lineSequence().first() }

        assertEquals(
            "Model.isSuitableCall must claim an EEx.function_from_* call, or its node cannot follow the caret",
            emptyList<String>(),
            unclaimed
        )
    }

    fun testAFunctionFromCallIsBuiltAsItsOwnNode() {
        val calls = configure()

        assertFalse("the fixture must contain function_from_* calls", calls.isEmpty())

        val built = elements().mapNotNull { it.value as? PsiElement }.toSet()

        val missing = calls.filterNot { call -> call in built }.map { it.text.lineSequence().first() }

        assertEquals("every function_from_* call must build an EExFunctionFrom node", emptyList<String>(), missing)
    }

    /** `:"def"` and `:"sample"` are the atoms `:def` and `:sample`, so the node is a public `sample/0`. */
    fun testQuotedKindAndNameAreTheAtomsTheyQuoteTo() {
        for ((kind, name) in listOf(":def" to ":sample", ":\"def\"" to ":\"sample\"", ":\"de\\x66\"" to ":\"sam\\x70le\"")) {
            myFixture.configureByText(
                "quoted_eex.ex",
                EEX_DEFINITION + "defmodule M do\n  require EEx\n  EEx.function_from_string($kind, $name, \"<%= 1 %>\", [])\nend\n"
            )

            val node = elements().single()

            assertEquals("visibility of $kind", Visibility.PUBLIC, node.visibility())
            assertEquals("name of $name", "sample", node.presentation.presentableText?.substringBefore('/')?.trim())
        }
    }

    /** A kind that is no atom is known only once evaluated, so the node shows no visibility. */
    fun testTheKindGivesTheVisibility() {
        for ((kind, visibility) in listOf(":defp" to Visibility.PRIVATE, "kind" to null)) {
            myFixture.configureByText(
                "kind_eex.ex",
                EEX_DEFINITION + "defmodule M do\n  require EEx\n  EEx.function_from_string($kind, :sample, \"<%= 1 %>\", [])\nend\n"
            )

            assertEquals("visibility of $kind", visibility, elements().single().visibility())
        }
    }

    /** `[:a | [:b]]` is the list `[:a, :b]`, so the node is `sample/2`. */
    fun testTheArityCountsTheBindingsOfALiteralTail() {
        myFixture.configureByText(
            "tail_eex.ex",
            EEX_DEFINITION + "defmodule M do\n  require EEx\n  EEx.function_from_string(:def, :sample, \"<%= a %>\", [:a | [:b]])\nend\n"
        )

        assertEquals("sample/2", elements().single().presentation.presentableText)
    }

    /** Bindings a variable holds give no arity to list: a function of unknown arity is `page/?`, not `page/0`. */
    fun testAnArityThatIsNotAListOfBindingsIsUnknown() {
        myFixture.configureByText(
            "unknown_eex.ex",
            EEX_DEFINITION +
                "defmodule M do\n  require EEx\n  args = [:a, :b]\n  EEx.function_from_string(:def, :page, \"<%= a %>\", args)\nend\n"
        )

        assertEquals("page/?", elements().single().presentation.presentableText)
        assertEquals("page/?", elements().single().name)
    }

    /** An open tail leaves more bindings to come, so the ones written are a minimum, not the arity. */
    fun testAnOpenTailLeavesTheArityUnknown() {
        myFixture.configureByText(
            "open_tail_eex.ex",
            EEX_DEFINITION +
                "defmodule M do\n  require EEx\n  rest = [:b]\n  EEx.function_from_string(:def, :sample, \"<%= a %>\", [:a | rest])\nend\n"
        )

        assertEquals("sample/?", elements().single().presentation.presentableText)
        assertEquals("sample/?", elements().single().name)
    }

    fun testTheArityCountsTheBindingsAnAttributeHolds() {
        myFixture.configureByText(
            "attribute_eex.ex",
            EEX_DEFINITION +
                "defmodule M do\n  require EEx\n  @args [:a, :b]\n  EEx.function_from_string(:def, :page, \"<%= a %>\", @args)\nend\n"
        )

        assertEquals("page/2", elements().single().presentation.presentableText)
        assertEquals("page/2", elements().single().name)
    }

    fun testTheArityCountsTheBindingsOfAnAttributeTail() {
        myFixture.configureByText(
            "attribute_tail_eex.ex",
            EEX_DEFINITION +
                "defmodule M do\n  require EEx\n  @rest [:b]\n  EEx.function_from_string(:def, :sample, \"<%= a %>\", [:a | @rest])\nend\n"
        )

        assertEquals("sample/2", elements().single().presentation.presentableText)
        assertEquals("sample/2", elements().single().name)
    }

    private fun elements(): List<EExFunctionFrom> = structureViewElements<EExFunctionFrom>(myFixture.file as ElixirFile)

    private companion object {
        const val EEX_DEFINITION =
            "defmodule EEx do\n  defmacro function_from_string(kind, name, source, args \\\\ [], options \\\\ []) do\n" +
                "    quote do\n      unquote(kind)\n      unquote(name)\n    end\n  end\nend\n\n"
    }
}
