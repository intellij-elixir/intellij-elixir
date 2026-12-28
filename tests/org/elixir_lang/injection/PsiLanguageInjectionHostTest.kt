package org.elixir_lang.injection

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiLanguageInjectionHost
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.Sigil

class PsiLanguageInjectionHostTest : PlatformTestCase() {
    fun testEverySigilIsAHost() {
        val failures = listOf("H", "E", "L", "r", "s", "w").mapNotNull { name ->
            myFixture.configureByText("$name.ex", "x = ~$name(a)\n")
            val sigil = PsiTreeUtil.findChildOfType(myFixture.file, Sigil::class.java) as PsiLanguageInjectionHost

            "~$name is no host".takeUnless { sigil.isValidHost }
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    /** A `# language=` comment gives its language to the first sigil after it, and to none on a later line. */
    fun testALanguageCommentBindsToTheNextSigil() {
        myFixture.configureByText("language.ex", "z = 1\n# language=HTML\nx = ~s(<p>a</p>)\ny = ~s(<p>b</p>)\n")

        val injected = PsiTreeUtil.findChildrenOfType(myFixture.file, Sigil::class.java).map(::injectedLanguages)

        assertEquals(listOf(listOf("HTML"), emptyList()), injected)
    }

    private fun injectedLanguages(sigil: PsiElement): List<String> =
        InjectedLanguageManager.getInstance(project)
            .getInjectedPsiFiles(sigil)
            .orEmpty()
            .map { it.first.containingFile.language.id }
            .distinct()
}
