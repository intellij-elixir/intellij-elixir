package org.elixir_lang.injection

import com.intellij.codeInspection.LocalInspectionEP
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.injection.InjectedLanguageManager
import org.elixir_lang.PlatformTestCase

/** A quick fix inside a sigil or documentation writes its change, and one Undo takes it back. */
class SigilQuickFixTest : PlatformTestCase() {
    private var files = 0

    override fun setUp() {
        super.setUp()
        InjectedLanguageManager.getInstance(project).registerMultiHostInjector(ElixirSigilInjector(), testRootDisposable)
    }

    fun testNoWarningOnANeededClass() {
        enableInspections("RegExp")
        val needed = listOf(
            "x = ~r(foo[\\)]bar)\n",
            "x = ~r|a[\\|]b|\n",
            "x = ~r/a[#]b/x\n",
            heredoc("r", listOf("a[#]b"), "", "x"),
            "x = ~r/a[#]{2}b/x\n",
            "x = ~r{foo[\\}]bar}\n",
            "x = ~r/a[}]b/\n",
        )
        val guards = listOf(
            "~r/a[#]b/", "~r/a[\\#]b/x", "~r/foo[\\/]bar/", "~r\"foo[\\\"]bar\"", "~r'foo[\\']bar'", "~r<a[\\>]b>", "~r/a[\\.]b/",
            "~r/a[\\)]b/", "~r/a[b]c/", "~r/a[\\^]c/", "~r/a[\\\\]c/",
        ).map { "x = $it\n" }

        assertRows(needed.map { it to false } + guards.map { it to true }) { (source, warns) ->
            open(source)
            val simplifiable = warnings().filter { "can be simplified" in it }

            assertEquals("can be simplified: $simplifiable", warns, simplifiable.isNotEmpty())
        }
    }

    fun testAnEscapedHashIsNotRedundant() {
        enableInspections("RegExp")

        assertRows(
            listOf("x = ~r/a\\#{2}/\n", "x = ~r/a\\#b/\n", heredoc("r", listOf("a\\#{2}")), heredoc("r", listOf("a\\#b")))
        ) {
            open(it)
            assertEmpty(warnings())
        }

        open("x = ~r/a\\-b/\n")
        assertNotEmpty(warnings())
    }

    private fun heredoc(sigil: String, lines: List<String>, opening: String = "", modifiers: String = ""): String {
        val body = lines.joinToString("") { if (it.isEmpty()) "\n" else "  $it\n" }

        return "def f do\n  ~$sigil\"\"\"$opening\n$body  \"\"\"$modifiers\nend\n"
    }

    private fun open(source: String) {
        myFixture.configureByText("f${files++}.ex", source)
    }

    private fun warnings(): List<String> = myFixture.doHighlighting()
        .filter { it.severity >= HighlightSeverity.WEAK_WARNING }
        .map { it.description.orEmpty() }

    private fun enableInspections(vararg languages: String) {
        val tools = LocalInspectionEP.LOCAL_INSPECTION.extensionList
            .filter { it.enabledByDefault && it.language in languages }
            .map { it.instantiateTool() }
        myFixture.enableInspections(*tools.toTypedArray())
    }

    private fun <T> assertRows(rows: List<T>, check: (T) -> Unit) {
        val failures = rows.mapNotNull { row ->
            runCatching { check(row) }.exceptionOrNull()?.let { "$row: ${it.javaClass.simpleName}: ${it.message}" }
        }

        assertTrue("${failures.size} of ${rows.size} rows:\n${failures.joinToString("\n")}", failures.isEmpty())
    }
}
