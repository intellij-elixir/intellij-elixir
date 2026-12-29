package org.elixir_lang.injection

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.heex.reference.HeexHostTestCase
import org.elixir_lang.language_level.atLanguageLevel
import org.elixir_lang.psi.Sigil

/** How many places a sigil's text is injected in: the platform walks every one each time it reads the fragment. */
class SigilHeredocPlacesTest : HeexHostTestCase() {
    fun testATemplateHeredocIsOnePlace() = assertPlaces(
        listOf("H", "E", "L").flatMap { sigil ->
            listOf(
                "~$sigil\"\"\"\n    <p>a</p>\n\n    <b>b</b>\n    \"\"\"" to 1,
                "~$sigil\"\"\"\n    <p>a</p>\n\n    <b>b</b>\n" to 1,
            )
        }
    )

    fun testARegexHeredocIsOnePlacePerRunOfText() = assertPlaces(
        listOf(
            "~r\"\"\"\n    a\n    b\n    c\n    \"\"\"" to 1,
            "~r\"\"\"\n    a\n    a#{x}b\n    c\n    \"\"\"" to 2,
            "~r\"\"\"\n    a\n    a#{x}b\n    c\n    \"\"\"x" to 2,
        )
    )

    fun testALineSigilIsUnchanged() = assertPlaces(listOf("~H\"<p>a</p>\"" to 1, "~r/a#{x}b/" to 2))

    fun testARegexLineThatStartsWithAnInterpolation() {
        val first = "interpolation0"
        val second = "interpolation1"
        val problems = listOf(
            "    a\n    #{x}\n    bc\n" to "a\n$first\nbc\n",
            "    #{x}bc\n    d\n" to "${first}bc\nd\n",
            "    a\n    #{x}\n    b\n    #{x}\n    c\n" to "a\n$first\nb\n$second\nc\n",
            "    #{x}\n" to "$first\n",
            "      #{x}\n" to "  $first\n",
        ).flatMap { (body, expected) ->
            listOf("", "x").mapNotNull { modifiers ->
                problem("~r\"\"\"\n$body    \"\"\"$modifiers", expected)
            }
        }

        assertEmpty(problems.joinToString("\n"), problems)
    }

    /** Before Elixir 1.12 a `\` that ends a line decodes to nothing, so a run can be nothing but that. */
    fun testARegexRunThatIsOnlyAContinuedLine() {
        val expected = "ainterpolation0interpolation1"

        assertNull(atLanguageLevel(project, "1.11.0") { problem("~r/a#{x}\\\n#{y}/", expected) })
    }

    private fun assertPlaces(expected: List<Pair<String, Int>>) {
        val problems = expected.mapNotNull { (sigil, places) ->
            configure(sigil)
            val counts = injected().map { it.second }

            if (counts == listOf(places)) null else "$sigil: expected $places, but was $counts"
        }

        assertEmpty(problems.joinToString("\n"), problems)
    }

    private fun configure(sigil: String) {
        myFixture.configureByText("places.ex", "defmodule M do\n  def f(x) do\n    $sigil\n  end\nend\n")
    }

    /** What is wrong with [sigil], or `null` where it shows no error, logs none and is injected as [expected]. */
    private fun problem(sigil: String, expected: String): String? {
        configure(sigil)
        val (errors, logged) = captureLoggedErrors {
            myFixture.doHighlighting().filter { it.severity.name == "ERROR" }.map { it.description }
        }
        val texts = injected().map { (file, _) -> InjectedLanguageManager.getInstance(project).getUnescapedText(file) }

        return if (errors.isEmpty() && logged.isEmpty() && texts == listOf(expected)) null
        else "<$sigil>: errors $errors, logged ${logged.map { it.message.lineSequence().first() }}, text $texts"
    }

    /** Each file injected into the sigil, with its number of places. */
    private fun injected(): List<Pair<PsiFile, Int>> {
        val file = topLevelFile()
        val injected = LinkedHashMap<PsiFile, Int>()

        // getInjectedPsiFiles skips invalid hosts, so it can't see every registered fragment
        for (sigil in PsiTreeUtil.findChildrenOfType(file, Sigil::class.java)) {
            InjectedLanguageManager.getInstance(project).enumerateEx(sigil, file, true) { psi, shreds -> injected[psi] = shreds.size }
        }

        return injected.toList()
    }
}
