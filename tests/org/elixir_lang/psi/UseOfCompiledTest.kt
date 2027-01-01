package org.elixir_lang.psi

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.ResolveState
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.documentation.CompiledBuild
import org.elixir_lang.documentation.addCompiledLibrary
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.ENTRANCE

/**
 * What a `use` brings in where its `__using__` calls a compiled function, which itself calls one written in the project, and
 * what a name in a compiled macro's block resolves to.
 */
class UseOfCompiledTest : ExpanderSettingTestCase() {
    /** How a `__using__` calls the compiled `f/0`, and what it brings in beside what that gives. */
    private enum class Form(val body: (String) -> String, val own: List<String>) {
        LAST({ "$it.f()" }, emptyList()),
        LISTED({ "[$it.f(), quote(do: def(own, do: 1))]" }, listOf("def(own, do: 1)")),
        UNQUOTED({ "quote do\n      unquote($it.f())\n    end" }, emptyList());

        /** The compiled module called with the setting [setting]. */
        fun library(setting: String): String = name.lowercase().replaceFirstChar(Char::uppercase) + setting
    }

    fun testFollowingAUseDecompilesNothing() = assertEachForm({ emptyList() }) { form, library ->
        decompiles { broughtIn(form, library) }.map { it.name }
    }

    fun testAttachedSourceIsFollowed() = assertEachForm({ listOf(BROUGHT) + it.own }, sources = true, ::broughtIn)

    fun testACompiledDetourBringsInNothing() = assertEachForm({ it.own }, actual = ::broughtIn)

    fun testANameInACompiledMacrosBlockDecompilesNothing() {
        val expected = Resolved(listOf("def g, do: 1"), decompiled = emptyList())

        assertEquals(listOf(expected, expected), resolvedInAMacrosBlock("g()"))
    }

    fun testANameAnAttachedMacroDefinesIsFoundInItsBlock() {
        val expected = listOf("def helper, do: 1")

        assertEquals(listOf(expected, expected), resolvedInAMacrosBlock("helper()", sources = true).map { it.found })
    }

    /** What a name resolves to, and which of its macro's `.beam`s are decompiled for it. */
    private data class Resolved(val found: List<String>, val decompiled: List<String>)

    /** The answer for [name], called in the block of a macro of a module compiled for it alone, off and on. */
    private fun resolvedInAMacrosBlock(name: String, sources: Boolean = false): List<Resolved> {
        LegSdk.heldUntil(module, testRootDisposable)
        myFixture.addCompiledLibrary(
            "defmodule Compiled do\n  defmacro wrap(do: block) do\n    quote do\n      def helper, do: 1\n" +
                "      unquote(block)\n    end\n  end\nend\n",
            CompiledBuild("WrapsOff"),
            CompiledBuild("WrapsOn"),
            sources = sources,
        )
        val answers = mutableListOf<Resolved>()

        eachExpanderSetting(testRootDisposable) { setting ->
            val library = "Wraps" + setting.replaceFirstChar(Char::uppercase)
            myFixture.configureByText(
                "caller.ex",
                "defmodule Caller$library do\n  require $library\n  def g, do: 1\n\n" +
                    "  $library.wrap do\n    def h, do: $name\n  end\nend\n"
            )
            val call = PsiTreeUtil.findChildrenOfType(myFixture.file, Call::class.java).last { it.text == name }
            var found = emptyList<String>()
            val decompiled = decompiles {
                found = (call.reference as PsiPolyVariantReference).multiResolve(false)
                    .filter { it.isValidResult }.mapNotNull { it.element?.text }
            }
            answers += Resolved(found, decompiled.map { it.name }.filter { library in it })
        }

        return answers
    }

    /** [actual] gives what [expected] does for each form and the module compiled for it alone, off and on. */
    private fun assertEachForm(expected: (Form) -> List<String>, sources: Boolean = false, actual: (Form, String) -> List<String>) {
        LegSdk.heldUntil(module, testRootDisposable)
        myFixture.addFileToProject("quotes.ex", "defmodule Quotes do\n  def body do\n    quote do\n      $BROUGHT\n    end\n  end\nend\n")
        // A module of its own for each row: a `.beam` read for an earlier one keeps its text.
        val libraries = listOf("Off", "On").flatMap { setting -> Form.entries.map { it.library(setting) } }
        myFixture.addCompiledLibrary(
            "defmodule Compiled do\n  def f, do: Quotes.body()\nend\n",
            *libraries.map(::CompiledBuild).toTypedArray(),
            sources = sources,
        )
        val rows = mutableListOf<Pair<String, String>>()

        eachExpanderSetting(testRootDisposable) { setting ->
            for (form in Form.entries) {
                val library = form.library(setting.replaceFirstChar(Char::uppercase))
                rows += "$form, $setting: ${expected(form)}" to "$form, $setting: ${actual(form, library)}"
            }
        }

        assertEquals(rows.joinToString("\n") { it.first }, rows.joinToString("\n") { it.second })
    }

    /** Each definition that `use`ing a module that calls [library] as [form] does brings in. */
    private fun broughtIn(form: Form, library: String): List<String> {
        myFixture.configureByText(
            "caller.ex",
            "defmodule Uses$library do\n  defmacro __using__(_) do\n    ${form.body(library)}\n  end\nend\n\n" +
                "defmodule Caller$library do\n  use Uses$library\n  def g, do: 1\nend\n"
        )
        val calls = PsiTreeUtil.findChildrenOfType(myFixture.file, Call::class.java)
        val entrance = calls.last { it.text == "def g, do: 1" }
        val brought = mutableListOf<PsiElement>()
        Use.treeWalkUp(
            calls.single { it.text == "use Uses$library" },
            ResolveState.initial().put(ENTRANCE, entrance).putInitialVisitedElement(entrance)
        ) { element, _ -> brought.add(element) }

        return brought.map { it.text }.filter { it.startsWith("def") }.sorted()
    }

    private companion object {
        const val BROUGHT = "def brought, do: 1"
    }
}
