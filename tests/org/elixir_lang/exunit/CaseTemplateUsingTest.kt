package org.elixir_lang.exunit

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.use
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.inspection.References

/** `use Demo.DataCase` gives a test what the case template's `using` block writes, and what `use ExUnit.Case` gives. */
class CaseTemplateUsingTest : PlatformTestCase() {
    override fun setUp() {
        super.setUp()
        myFixture.addFileToProject("lib/repo.ex", "defmodule Demo.Repo do\n  def all(q), do: q\nend\n")
        myFixture.addFileToProject("lib/factory.ex", "defmodule Demo.Factory do\n  def build(q), do: q\nend\n")
        myFixture.addFileToProject(
            "lib/other.ex", "defmodule Demo.Other do\n  defmacro using(do: block), do: (_ = block; nil)\nend\n"
        )
    }

    fun testUsingDo() = assertReached(WRITTEN, "using do\n$QUOTE\nend")

    fun testUsingOptsDo() = assertReached(WRITTEN, "using opts do\n  _ = opts\n$QUOTE\nend")

    fun testUsingWithAKeywordBody() = assertReached(WRITTEN, "using(do:\n$QUOTE)")

    fun testUsingOptsWithAKeywordBody() = assertReached(WRITTEN, "using opts, do: (\n  _ = opts\n$QUOTE\n)")

    fun testATemplatesOwnUsingMacroWithAKeywordBody() =
        assertReached(WRITTEN, "defmacro __using__(_), do: (\n$QUOTE\n)", assert = false)

    fun testAnotherModulesUsing() = assertReached(
        WRITTEN.mapValues { null }, "require Demo.Other\n\nDemo.Other.using do\n$QUOTE\nend"
    )

    fun testUsingQualifiedByItsModule() = assertReached(WRITTEN, "ExUnit.CaseTemplate.using do\n$QUOTE\nend")

    /** Such a template gives no `use ExUnit.Case`, so a test that uses it has no `assert`. */
    fun testATemplatesOwnUsingMacro() = assertReached(WRITTEN, "defmacro __using__(_) do\n$QUOTE\nend", assert = false)

    fun testATemplateWithNoUsing() = assertReached(WRITTEN.mapValues { null }, "")

    /** Elixir compiles neither, so only what is written answers, and reading it has to end. */
    fun testTemplatesThatUseEachOther() {
        LegSdk.heldUntil(module, testRootDisposable)
        disableExpander(testRootDisposable)
        addTemplate("Demo.One", "use Demo.Two\n\nusing do\n$QUOTE\nend")
        addTemplate("Demo.Two", "use Demo.One\n\nusing do\n  quote do\n    @from_two 1\n  end\nend")

        assertEquals("", mismatches(WRITTEN, "Demo.One").joinToString("\n"))
    }

    fun testExUnitWrittenInTheProject() {
        addExUnit()
        addTemplate("Demo.DataCase", "using do\n$QUOTE\nend")

        val reached = WRITTEN + mapOf("from<caret>_case()" to "def from_case(), do: :ok")
        assertEquals("", mismatches(reached, "Demo.DataCase").joinToString("\n"))

        myFixture.enableInspections(References())
        for (call in listOf("build(1)", "injected(1)", "from_case()")) {
            configureTest("Demo.DataCase", call)
            assertDoesntContain(myFixture.doHighlighting(HighlightSeverity.ERROR).map { it.text }, call)
        }
    }

    /** The alias that a keyword body writes names a module that exists, so nothing is marked. */
    fun testAnAliasFromAKeywordBodyIsNotMarked() {
        addExUnit()
        addTemplate("Demo.DataCase", "using do: quote(do: alias Demo.Repo)")
        myFixture.enableInspections(References())
        configureTest("Demo.DataCase", "Repo.all(1)")

        assertDoesntContain(myFixture.doHighlighting(HighlightSeverity.ERROR).map { it.text }, "Repo", "Repo.all(1)")
    }

    fun testAMissingModuleInATestWhoseTemplateHasNoUsingIsMarked() {
        addExUnit()
        addTemplate("Demo.DataCase", "")
        myFixture.enableInspections(References())
        configureTest("Demo.DataCase", "Missing.f()")

        assertContainsElements(myFixture.doHighlighting(HighlightSeverity.ERROR).map { it.text }, "Missing")
    }

    /** `use Demo.Web, :id_model`, whose quote holds a `use` of its own beside its attributes and imports. */
    fun testAQuoteThatHoldsAUse() = assertWebGives(WEB)

    /** As [testAQuoteThatHoldsAUse], with a `__using__` written with `do:`. */
    fun testAQuoteThatHoldsAUseFromAKeywordBody() =
        assertWebGives(WEB.replace("(which) do\n    apply(__MODULE__, which, [])\n  end", "(which), do: apply(__MODULE__, which, [])"))

    private fun assertWebGives(web: String) {
        myFixture.addFileToProject("lib/web.ex", web)
        val given = mapOf(
            "@from_mo<caret>del" to "@from_model 1",
            "@primary<caret>_key" to "@primary_key {:id, :binary_id, autogenerate: true}",
            "bu<caret>ild(1)" to "def build(q), do: q",
        )

        eachSetting { setting ->
            for ((read, line) in given) {
                myFixture.configureByText("user.ex", "defmodule Demo.User do\n  use Demo.Web, :id_model\n\n  def run, do: $read\nend\n")
                assertEquals("$setting: $read", listOf(line), myFixture.gotoDeclarationLinesAtCaret().map { it.trim() })
            }
        }
    }

    /**
     * Where Go To Declaration lands, with the expander off and on, from each of [reached] in a test that uses a template
     * of [body], which gives it ExUnit's `assert` where [assert].
     */
    private fun assertReached(reached: Map<String, String?>, body: String, assert: Boolean = true) {
        addTemplate("Demo.DataCase", body)

        eachSetting { setting ->
            assertEquals(setting, "", mismatches(reached, "Demo.DataCase").joinToString("\n"))

            configureTest("Demo.DataCase", "ass<caret>ert(1)")
            // with the setting off, only ExUnit's source would say, and the SDK has none
            val expected = if (assert && setting == "on") listOf("defmacro assert(assertion) do") else emptyList()
            assertEquals(setting, expected, myFixture.gotoDeclarationLinesAtCaret().map { it.trim() }.takeLast(1))
        }
    }

    private fun mismatches(reached: Map<String, String?>, template: String): List<String> =
        reached.mapNotNull { (call, line) ->
            configureTest(template, call)
            val found = myFixture.gotoDeclarationLinesAtCaret().map { it.trim() }
            if (found.firstOrNull() == line) null else "$call: expected $line but was $found"
        }

    private fun configureTest(template: String, call: String) {
        myFixture.configureByText(
            "demo_test.exs", "defmodule DemoTest do\n  use $template, async: true\n\n  test \"a\" do\n    $call\n  end\nend\n"
        )
    }

    private fun addTemplate(name: String, body: String) {
        val file = name.substringAfterLast('.').lowercase()
        myFixture.addFileToProject(
            "test/support/$file.ex", "defmodule $name do\n  use ExUnit.CaseTemplate\n\n${body.prependIndent("  ")}\nend\n"
        )
    }

    /** ExUnit's two modules in the project, with the expander off, as the light fixture's SDK has no ExUnit source. */
    private fun addExUnit() {
        disableExpander(testRootDisposable)
        myFixture.addFileToProject("ex_unit/case.ex", EX_UNIT_CASE)
        myFixture.addFileToProject("ex_unit/case_template.ex", EX_UNIT_CASE_TEMPLATE)
    }

    private fun eachSetting(test: (setting: String) -> Unit) = Disposer.newDisposable(testRootDisposable).use { sdk ->
        LegSdk.heldUntil(module, sdk)
        eachExpanderSetting(sdk, test)
    }

    private companion object {
        const val QUOTE =
            "  quote do\n    alias Demo.Repo\n    import Demo.Factory\n    @remote_endpoint 5\n    def injected(a), do: a\n  end"

        const val EX_UNIT_CASE =
            "defmodule ExUnit.Case do\n  defmacro __using__(_) do\n    quote do\n      def from_case(), do: :ok\n    end\n  end\nend\n"

        val EX_UNIT_CASE_TEMPLATE = """
            defmodule ExUnit.CaseTemplate do
              defmacro __using__(_) do
                quote do
                  import ExUnit.CaseTemplate
                end
              end

              defmacro using(var \\ quote(do: _), do: block) do
                {var, block}
              end
            end
        """.trimIndent()

        val WEB = """
            defmodule Demo.Web do
              def id_model do
                quote do
                  use Demo.Web, :model
                  @primary_key {:id, :binary_id, autogenerate: true}
                end
              end

              def model do
                quote do
                  import Demo.Factory
                  @from_model 1
                end
              end

              defmacro __using__(which) when is_atom(which) do
                apply(__MODULE__, which, [])
              end
            end
        """.trimIndent()

        /** Each name [QUOTE] gives a test, by the line that Go To Declaration lands on. */
        val WRITTEN: Map<String, String?> = mapOf(
            "Re<caret>po.all(1)" to "defmodule Demo.Repo do",
            "Repo.a<caret>ll(1)" to "def all(q), do: q",
            "bu<caret>ild(1)" to "def build(q), do: q",
            "inj<caret>ected(1)" to "def injected(a), do: a",
            "@remote_end<caret>point" to "@remote_endpoint 5",
        )
    }
}
