package org.elixir_lang.declaration

import com.intellij.ide.structureView.StructureViewTreeElement
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.psi.ElementDescriptionUtil
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.usageView.UsageViewLongNameLocation
import com.intellij.usageView.UsageViewShortNameLocation
import com.intellij.usageView.UsageViewTypeLocation
import org.elixir_lang.ElixirSyntaxHighlighter.Companion.FUNCTION_CALL
import org.elixir_lang.ElixirSyntaxHighlighter.Companion.FUNCTION_DECLARATION
import org.elixir_lang.ElixirSyntaxHighlighter.Companion.GUARD_CALL
import org.elixir_lang.ElixirSyntaxHighlighter.Companion.GUARD_DECLARATION
import org.elixir_lang.ElixirSyntaxHighlighter.Companion.MACRO_CALL
import org.elixir_lang.ElixirSyntaxHighlighter.Companion.MACRO_DECLARATION
import org.elixir_lang.ElixirSyntaxHighlighter.Companion.PARAMETER
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.call.Visibility
import org.elixir_lang.documentation.ElixirRenderedDocSemanticHighlighter
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.ElixirIdentifier
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.MaybeExported
import org.elixir_lang.structure_view.Model
import org.elixir_lang.structure_view.element.CallDefinition
import org.elixir_lang.structure_view.element.Timed

/** What a user sees of a source definition for each `def*`. */
class SourcePresentationTest : PlatformTestCase() {
    private lateinit var scheme: DistinctKeyScheme

    override fun setUp() {
        super.setUp()
        scheme = DistinctKeyScheme(testRootDisposable)
        myFixture.configureByText("presentation.ex", CODE)
    }

    fun testDeclarationHighlighting() {
        assertEquals(
            mapOf(
                "public_function" to setOf(FUNCTION_DECLARATION),
                "private_function" to setOf(FUNCTION_DECLARATION),
                "public_macro" to setOf(MACRO_DECLARATION),
                "private_macro" to setOf(MACRO_DECLARATION),
                "public_guard" to setOf(GUARD_DECLARATION),
                "private_guard" to setOf(GUARD_DECLARATION)
            ),
            NAMES.associateWith { keysAt(declarationOffset(it), it.length) }
        )
    }

    fun testCallHighlighting() {
        assertEquals(
            mapOf(
                "public_function" to setOf(FUNCTION_CALL),
                "private_function" to setOf(FUNCTION_CALL),
                "public_macro" to setOf(MACRO_CALL),
                "private_macro" to setOf(MACRO_CALL),
                "public_guard" to setOf(GUARD_CALL),
                "private_guard" to setOf(GUARD_CALL)
            ),
            NAMES.associateWith { keysAt(callOffset(it), it.length) }
        )
    }

    fun testParameterHighlighting() {
        assertEquals(
            mapOf(
                "public_function" to setOf(PARAMETER),
                "private_function" to setOf(PARAMETER),
                "public_macro" to setOf(PARAMETER),
                "private_macro" to setOf(PARAMETER),
                "public_guard" to setOf(PARAMETER),
                "private_guard" to setOf(PARAMETER)
            ),
            NAMES.associateWith { keysAt(declarationOffset(it) + it.length + "(".length, "a".length) }
        )
    }

    fun testUsageViewTypeOfTheDefinition() {
        assertEquals(
            mapOf(
                "public_function" to "function",
                "private_function" to "function",
                "public_macro" to "macro",
                "private_macro" to "macro",
                "public_guard" to "macro",
                "private_guard" to "macro"
            ),
            NAMES.associateWith { name ->
                ElementDescriptionUtil.getElementDescription(clause(name), UsageViewTypeLocation.INSTANCE)
            }
        )
    }

    fun testUsageViewTypeOfTheName() {
        assertEquals(
            mapOf(
                "public_function" to "function",
                "private_function" to "function",
                "public_macro" to "macro",
                "private_macro" to "macro",
                "public_guard" to "macro",
                "private_guard" to "macro"
            ),
            NAMES.associateWith { name ->
                ElementDescriptionUtil.getElementDescription(nameIdentifier(name), UsageViewTypeLocation.INSTANCE)
            }
        )
    }

    fun testUsageViewOfAHead() {
        val rows = mapOf(
            "def size(a), do: a" to "function",
            "def size, do: 1" to "function",
            "def size(a) when is_list(a), do: a" to "function",
            "defp size(a), do: a" to "function",
            "defmacro size(a), do: a" to "macro",
            "defmacrop size(a), do: a" to "macro",
            "defguard size(a) when is_list(a)" to "macro",
            "defguardp size(a) when is_list(a)" to "macro",
            "defdelegate size(a), to: M" to "delegation",
        )

        assertEquals(
            rows.mapValues { (_, type) -> listOf(type, "size", "size") },
            rows.mapValues { (definition, _) ->
                myFixture.configureByText("head.ex", "defmodule Head do\n  ${definition.replace("size", "<caret>size")}\nend\n")
                val head = PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.caretOffset), Call::class.java)!!

                listOf(UsageViewTypeLocation.INSTANCE, UsageViewShortNameLocation.INSTANCE, UsageViewLongNameLocation.INSTANCE)
                    .map { ElementDescriptionUtil.getElementDescription(head, it) }
            },
        )
    }

    fun testUsageViewTypeOfAHeadNamedAsAMacroOfKernel() {
        myFixture.configureByText("head.ex", "defmodule Head do\n  def <caret>import(path), do: path\nend\n")
        val head = PsiTreeUtil.getParentOfType(myFixture.file.findElementAt(myFixture.caretOffset), Call::class.java)!!

        assertEquals("function", ElementDescriptionUtil.getElementDescription(head, UsageViewTypeLocation.INSTANCE))
    }

    fun testExported() {
        assertEquals(
            mapOf(
                "public_function" to true,
                "private_function" to false,
                "public_macro" to true,
                "private_macro" to false,
                "public_guard" to false,
                "private_guard" to false
            ),
            NAMES.associateWith { (clause(it) as MaybeExported).isExported }
        )
    }

    fun testStructureView() {
        assertEquals(
            mapOf(
                "public_function" to (Timed.Time.RUN to Visibility.PUBLIC),
                "private_function" to (Timed.Time.RUN to Visibility.PRIVATE),
                "public_macro" to (Timed.Time.COMPILE to Visibility.PUBLIC),
                "private_macro" to (Timed.Time.COMPILE to Visibility.PRIVATE),
                "public_guard" to (Timed.Time.COMPILE to Visibility.PUBLIC),
                "private_guard" to (Timed.Time.COMPILE to Visibility.PRIVATE),
                "calls" to (Timed.Time.RUN to Visibility.PUBLIC)
            ),
            structureViewCallDefinitions()
        )
    }

    fun testQuickDocumentationHighlighting() {
        val iterator = ElixirRenderedDocSemanticHighlighter.additionalIterator(project, CODE)!!
        val keysByStart = mutableMapOf<Int, MutableSet<Set<TextAttributesKey>>>()

        while (!iterator.atEnd()) {
            iterator.advance()
            keysByStart.getOrPut(iterator.rangeStart) { mutableSetOf() }.add(scheme.keys(iterator.textAttributes))
        }

        // The head is also a call, so its name carries a call range too.
        assertEquals(
            mapOf(
                "public_function" to setOf(setOf(FUNCTION_DECLARATION), setOf(FUNCTION_CALL)),
                "private_function" to setOf(setOf(FUNCTION_DECLARATION), setOf(FUNCTION_CALL)),
                "public_macro" to setOf(setOf(MACRO_DECLARATION), setOf(FUNCTION_CALL)),
                "private_macro" to setOf(setOf(MACRO_DECLARATION), setOf(FUNCTION_CALL)),
                "public_guard" to setOf(setOf(GUARD_DECLARATION), setOf(FUNCTION_CALL)),
                "private_guard" to setOf(setOf(GUARD_DECLARATION), setOf(FUNCTION_CALL))
            ),
            NAMES.associateWith { keysByStart[declarationOffset(it)] }
        )
    }

    private fun declarationOffset(name: String): Int = CODE.indexOf(" $name(") + 1

    private fun callOffset(name: String): Int = CODE.indexOf("    $name(b)") + "    ".length

    private fun keysAt(offset: Int, length: Int): Set<TextAttributesKey> = scheme.keysAt(myFixture.doHighlighting(), offset, length)

    private fun nameIdentifier(name: String): ElixirIdentifier =
        PsiTreeUtil.getParentOfType(
            myFixture.file.findElementAt(declarationOffset(name)),
            ElixirIdentifier::class.java,
            false
        )!!

    private fun clause(name: String): Call =
        generateSequence(myFixture.file.findElementAt(declarationOffset(name))) { it.parent }
            .filterIsInstance<Call>()
            .first { it.functionName()?.startsWith("def") == true }

    private fun structureViewCallDefinitions(): Map<String, Pair<Timed.Time, Visibility?>> {
        val found = mutableMapOf<String, Pair<Timed.Time, Visibility?>>()

        fun walk(element: StructureViewTreeElement) {
            if (element is CallDefinition) {
                val name = element.presentation.presentableText!!.substringBefore("/")
                found[name] = element.time() to element.visibility()
            }

            element.children.filterIsInstance<StructureViewTreeElement>().forEach(::walk)
        }

        walk(Model(myFixture.file as ElixirFile, null).root)

        return found
    }

    companion object {
        private val NAMES = listOf(
            "public_function",
            "private_function",
            "public_macro",
            "private_macro",
            "public_guard",
            "private_guard"
        )

        private val CODE = """
            defmodule Presentation do
              def public_function(a), do: a
              defp private_function(a), do: a
              defmacro public_macro(a), do: a
              defmacrop private_macro(a), do: a
              defguard public_guard(a) when is_integer(a)
              defguardp private_guard(a) when is_integer(a)

              def calls(b) do
                public_function(b)
                private_function(b)
                public_macro(b)
                private_macro(b)
                public_guard(b)
                private_guard(b)
              end
            end
        """.trimIndent() + "\n"
    }
}
