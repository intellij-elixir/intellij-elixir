package org.elixir_lang.psi.scope.variable

import com.intellij.codeInsight.completion.CompletionUtilCore
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.ResolveState
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.code_insight.attributeDeclaration
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.declaration.eachExpander
import org.elixir_lang.declaration.expanderFlagOn
import org.elixir_lang.model.psi.FunctionArityKeywordPair
import org.elixir_lang.model.psi.function.FunctionArityKeywordPairReference
import org.elixir_lang.psi.AtOperation
import org.elixir_lang.psi.QuotableKeywordPair
import org.elixir_lang.psi.Use
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.ENTRANCE
import org.elixir_lang.psi.scope.WalkTestSupport

/**
 * A definition's parameters are bound inside that definition only, and an `import` binds no variable, so a name equal to
 * a parameter that a `use` reaches is not that parameter.
 */
class InjectedParameterTest : ExpanderSettingTestCase() {
    private var files = 0

    fun testImported() = assertZeta(NOTHING, "import" to { "use ${user("import ${module(RUN)}")}" to IN_DEF })

    fun testImportedThroughANestedUse() = assertZeta(
        NOTHING,
        "use in the quote" to {
            val inner = user("import ${module(RUN)}")
            "use ${user("use $inner")}" to IN_DEF
        },
    )

    fun testImportedThroughAnUnquote() = assertZeta(
        NOTHING,
        "unquote in the quote" to {
            val helpers = "defp helpers do\n    quote do\n      import ${module(RUN)}\n    end\n  end"
            "use ${user("unquote(helpers())", helpers)}" to IN_DEF
        },
    )

    fun testWritten() = assertZeta(
        NOTHING,
        *listOf(
            "def run(zeta), do: zeta",
            "defp run(zeta), do: zeta",
            "defmacro run(zeta), do: zeta",
            "defmacrop run(zeta), do: zeta",
            "defguard run(zeta) when is_atom(zeta)",
        ).map { definition -> definition to { "use ${user(definition)}" to IN_DEF } }.toTypedArray()
    )

    fun testDelegated() = assertZeta(
        NOTHING,
        "defdelegate" to { "use ${user("defdelegate run(zeta), to: Map, as: :keys")}" to IN_DEF },
    )

    fun testAFunctionOfThatName() = assertZeta(
        listOf("def zeta, do: :called"),
        "imported" to { "use ${user("import ${module("$RUN\n  def zeta, do: :called")}")}" to IN_DEF },
        "written" to { "use ${user("def run(zeta), do: zeta\n      def zeta, do: :called")}" to IN_DEF },
    )

    fun testBoundBefore() = assertZeta(
        listOf("zeta = :above"),
        "imported" to { "zeta = :above\n  use ${user("import ${module(RUN)}")}" to IN_MODULE },
        "imported, y between" to { "zeta = :above\n  y = 2\n  use ${user("import ${module(RUN)}")}" to IN_MODULE },
        "written" to { "zeta = :above\n  use ${user("def run(zeta), do: zeta")}" to IN_MODULE },
    )

    fun testBoundByAnEarlierUse() = assertZeta(
        listOf("var!(zeta) = :earlier"),
        "written" to {
            "use ${user("var!(zeta) = :earlier")}\n  use ${user("def run(zeta), do: zeta")}" to IN_MODULE
        },
    )

    fun testAUseHandsOnItsImportAlone() {
        val imported = module((1..12).joinToString("\n  ") { "def run$it(zeta), do: zeta" })
        here("use ${user("import $imported")}" to IN_DEF)
        val use = PsiTreeUtil.findChildrenOfType(myFixture.file, Call::class.java).single(Use::`is`)
        val entrance = myFixture.file.findElementAt(myFixture.caretOffset - 1)!!
        val handed = mutableListOf<String>()

        Use.treeWalkUp(use, ResolveState.initial().put(ENTRANCE, entrance)) { element, _ ->
            handed += line(element)
            true
        }

        assertEquals(listOf("import $imported"), handed)
    }

    fun testAVariableAboveAUseThatImportsACompiledModule() = assertAnswers(
        "enumerable",
        listOf("enumerable = :above"),
        "Enum" to { "enumerable = :above\n  use ${user("import Enum")}" to "IO.inspect(enumerable<caret>)" },
    )

    fun testTheQuotesOwnVariable() = assertAnswers(
        "reloading?",
        listOf("var!(reloading?) = true"),
        "var!" to {
            val helpers = "defp config do\n    quote do\n      var!(reloading?) = true\n    end\n  end"
            "use ${user("unquote(config())\n      def call(conn, opts), do: {conn, opts}", helpers)}" to
                "if reloading?<caret> do\n    :ok\n  end"
        },
    )

    fun testAParameterInItsBody() =
        assertOwnParameter("def go(zeta), do: zeta", "def go(zeta), do: zeta<caret>")

    fun testAParameterInItsGuard() = assertOwnParameter(
        "def go(zeta) when is_atom(zeta), do: 1",
        "def go(zeta) when is_atom(zeta<caret>), do: 1",
    )

    fun testAParameterInADefault() =
        assertOwnParameter("def go(zeta, b \\\\ zeta), do: b", "def go(zeta, b \\\\ zeta<caret>), do: b")

    fun testAParameterAfterARebindingMatch() =
        assertOwnParameter("zeta = [zeta]", "def go(zeta) do\n    zeta = [zeta]\n    zeta<caret>\n  end")

    fun testAParameterInATemplate() = eachExpander(module, testRootDisposable) {
        WalkTestSupport.withHeexInjection(project, testRootDisposable) {
            val used = user("import ${module("def run(user), do: user")}\n      def walk(user), do: user")
            here("use $used" to "def show(user) do\n    ~H\"\"\"\n    <p>{user}</p>\n    \"\"\"\n  end")
            val results = WalkTestSupport.injectedFiles(myFixture.file)
                .flatMap { PsiTreeUtil.findChildrenOfType(it, Call::class.java) }
                .filter { it.text == "user" }
                .map { call -> valid(call.reference as PsiPolyVariantReference) }

            // its own parameter is the only declaration it may name
            assertEquals(listOf(emptyList<String>()), results.map { it - "def show(user) do" })
        }
    }

    fun testAnImportedFunction() = eachExpander(module, testRootDisposable) {
        val imports = "use ${user("import ${module("def run_it, do: 1\n  def run(given), do: given")}")}"

        assertEquals(listOf("def run_it, do: 1"), resolved(imports to "def go, do: run_it<caret>()", "run_it"))
        assertEquals(listOf("def run_it, do: 1"), offered(imports to "def go, do: run_<caret>", "run_it"))
    }

    fun testKeywordKeysThatNameAnImportedFunction() = eachExpander(module, testRootDisposable) {
        val imported = module(RUN)

        assertEquals(listOf("def run(zeta), do: zeta"), keyed("import $imported, only: [run<caret>: 1]"))
        assertEquals(listOf("def run(zeta), do: zeta"), keyed("import $imported, except: [run<caret>: 1]"))
    }

    fun testADefoverridableKeyBesideAnImport() = eachExpander(module, testRootDisposable) {
        val imported = module(RUN)
        val body = "use ${user("import $imported\n      def run(zeta), do: [zeta]")}\n  defoverridable run<caret>: 1"

        assertEquals(listOf("def run(zeta), do: [zeta]"), keyed(body))
    }

    fun testAttributesBesideAnImport() = eachExpander(module, testRootDisposable) {
        assertEquals("accumulates", attribute(accumulate = true))
        assertEquals("@zeta 1", attribute(accumulate = false))
    }

    /** What `zeta` at the caret of each of [forms] resolves to and is offered as, off and on, in one comparison. */
    private fun assertZeta(wanted: List<String>, vararg forms: Pair<String, () -> Pair<String, String>>) =
        assertAnswers("zeta", wanted, *forms)

    private fun assertAnswers(
        name: String,
        wanted: List<String>,
        vararg forms: Pair<String, () -> Pair<String, String>>
    ) {
        val answers = linkedMapOf<String, List<String>>()

        eachExpander(module, testRootDisposable) {
            val setting = if (expanderFlagOn()) "on" else "off"

            for ((label, source) in forms) {
                answers["$label, $setting, resolved"] = resolved(source(), name)
                answers["$label, $setting, offered"] = offered(source(), name)
            }
        }

        assertEquals(text(answers.mapValues { wanted }), text(answers))
    }

    private fun text(answers: Map<String, List<String>>) =
        answers.entries.joinToString("\n") { (label, answer) -> "$label: $answer" }

    /** [source]'s text above the read and the read itself, in a new module. */
    private fun here(source: Pair<String, String>) {
        val (above, read) = source
        val name = "Here${++files}"
        myFixture.configureByText("${name.lowercase()}.ex", "defmodule $name do\n  $above\n\n  $read\nend\n")
    }

    private fun resolved(source: Pair<String, String>, name: String): List<String> {
        here(source)
        val reference = myFixture.file.findReferenceAt(myFixture.caretOffset - 1) as? PsiPolyVariantReference
            ?: return listOf("no reference at `$name`")

        return valid(reference)
    }

    private fun valid(reference: PsiPolyVariantReference): List<String> =
        reference.multiResolve(false).filter { it.isValidResult }.map { line(it.element) }

    /** What backs each item completion offers as [name]; two other names keep the popup from inserting a lone item. */
    private fun offered(source: Pair<String, String>, name: String): List<String> {
        val prefix = name.dropLast(2)
        val (above, read) = source
        val typed = read.replace("$name<caret>", "$prefix<caret>")
        val others = module("def ${prefix}_other_one, do: 1\n  def ${prefix}_other_two, do: 2")
        here("import $others\n  $above" to typed)
        val items = myFixture.completeBasic() ?: return listOf("no popup: ${myFixture.editor.document.text}")

        return items
            .filter { it.lookupString == name }
            .map { line(it.psiElement).replace("$prefix${CompletionUtilCore.DUMMY_IDENTIFIER_TRIMMED}", name, ignoreCase = true) }
    }

    /** [definition], below a `use` that imports a function with a parameter `zeta`, and writes one. */
    private fun assertOwnParameter(wanted: String, definition: String) = assertZeta(
        listOf(wanted),
        definition to { "use ${user("import ${module(RUN)}\n      def walk(zeta), do: zeta")}" to definition },
    )

    /** What the keyword key at the caret names. */
    private fun keyed(body: String): List<String> {
        here(body to "")
        val pair = PsiTreeUtil.getParentOfType(
            myFixture.file.findElementAt(myFixture.caretOffset - 1), QuotableKeywordPair::class.java
        )!!
        val occurrence = FunctionArityKeywordPair.classify(pair)!!

        return FunctionArityKeywordPairReference.named(occurrence).map(::line)
    }

    private fun attribute(accumulate: Boolean): String {
        val register = "Module.register_attribute(__MODULE__, :zeta, accumulate: $accumulate)"
        here("use ${user("import ${module(RUN)}\n      $register")}\n  @zeta 1" to "def go, do: @zeta<caret>")
        val use = PsiTreeUtil.getParentOfType(
            myFixture.file.findElementAt(myFixture.caretOffset - 1), AtOperation::class.java
        )!!

        return attributeDeclaration(use)?.let(::line) ?: "accumulates"
    }

    private fun module(body: String): String {
        val name = "Holder${++files}"
        myFixture.addFileToProject("${name.lowercase()}.ex", "defmodule $name do\n  $body\nend\n")

        return name
    }

    /** A module whose `__using__` quotes [quoted]. */
    private fun user(quoted: String, helpers: String = ""): String =
        module("defmacro __using__(_) do\n    quote do\n      $quoted\n    end\n  end\n\n  $helpers")

    /** The trimmed line [element] starts on. */
    private fun line(element: PsiElement?): String {
        val file = element?.containingFile ?: return "$element"
        val text = file.text
        val start = element.textRange.startOffset

        return text.substring(text.lastIndexOf('\n', start - 1) + 1).lineSequence().first().trim()
    }

    private companion object {
        const val RUN = "def run(zeta), do: zeta"
        const val IN_DEF = "def go do\n    zeta<caret>\n  end"
        const val IN_MODULE = "IO.inspect(zeta<caret>)"
        val NOTHING = emptyList<String>()
    }
}
