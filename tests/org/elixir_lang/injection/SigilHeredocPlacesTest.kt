package org.elixir_lang.injection

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.heex.reference.HeexHostTestCase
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
