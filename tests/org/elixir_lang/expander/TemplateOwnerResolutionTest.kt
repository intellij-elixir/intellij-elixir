package org.elixir_lang.expander

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.lang.html.HTMLLanguage
import com.intellij.openapi.application.WriteAction
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlTag
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.heex.xml.HeexComponentTagNameProvider
import org.elixir_lang.model.psi.config.caret

/**
 * A `.heex` template's components are the module's whose `embed_templates` read it, with "Run the expander" on and that
 * module's file held, wherever the template sits beside other modules' files. The modules are compiled against the
 * Phoenix project [PhoenixRouterFixture.demo]'s dependencies; on a leg other than its lock's these tests assert nothing.
 */
class TemplateOwnerResolutionTest : LegSdkFixtureTestCase() {
    /** A template embedded by a module nested in another, both defining its component, resolves it in the inner one. */
    fun testATemplateOfANestedModuleResolvesItsComponentInTheInnerModule() {
        demo() ?: return
        nested()

        assertEquals("lib/outer.ex:10", resolved(NESTED))
    }

    /** A template embedded by a module nested in another offers the inner one's components, not the outer one's. */
    fun testATemplateOfANestedModuleOffersTheInnerModulesComponents() {
        demo() ?: return
        nested()

        assertEquals(".badge .inner", offered(NESTED))
    }

    /** A template in `lib/a/`, beside `lib/a.ex`'s `A`, that `B` embeds resolves its component in `B`. */
    fun testATemplateEmbeddedByAnotherModuleThanItsDirectoryNamesResolvesItsComponentInTheEmbeddingModule() {
        demo() ?: return
        addTemplate("lib/a/page.html.heex", TEMPLATE)
        caller("defmodule A do\n  def badge(assigns), do: assigns\nend\n", "lib/a.ex")
        held(
            caller(
                """
                defmodule B do
                  use Phoenix.Component

                  embed_templates "a/*"

                  def badge(assigns), do: assigns
                end
                """,
                "lib/b.ex",
            )
        )

        assertEquals("lib/b.ex:6", resolved("lib/a/page.html.heex"))
    }

    /**
     * A template written on disk, as a save writes it with no PSI change, is no longer its owner's as held before: until
     * the owner is warmed again it offers the components of where it sits, which here names no module, and then the
     * owner's.
     */
    fun testATemplateWrittenOnDiskOffersItsOwnersComponentsOnceTheOwnerIsWarmedAgain() {
        demo() ?: return
        nested()
        assertEquals(".badge .inner", offered(NESTED))
        val template = myFixture.findFileInTempDir(NESTED)

        WriteAction.runAndWait<Throwable> { template.setBinaryContent(template.contentsToByteArray()) }

        assertEquals("", withWarmUpsInTheBackground { offered(NESTED) })
        assertEquals(".badge .inner", offered(NESTED))
    }

    /** The demo's dependencies as the module's, and the expander on; `null` on a leg other than its lock's. */
    private fun demo(): PhoenixRouterFixture.Compiled? = phoenixDemo()?.also { enableExpander(myFixture.testRootDisposable) }

    /** [NESTED], embedded by `Outer.Inner` in `lib/outer.ex`, held; `Outer` and `Outer.Inner` each define `badge/1`. */
    private fun nested() {
        addTemplate(NESTED, TEMPLATE)
        held(
            caller(
                """
                defmodule Outer do
                  def badge(assigns), do: assigns
                  def outer(assigns), do: assigns

                  defmodule Inner do
                    use Phoenix.Component

                    embed_templates "inner/*"

                    def badge(assigns), do: assigns
                    def inner(assigns), do: assigns
                  end
                end
                """,
                "lib/outer.ex",
            )
        )
    }

    /** Where Go to Declaration lands from the template at [path]'s component, as [place] writes it. */
    private fun resolved(path: String): String {
        myFixture.caret(path, "<.bad<caret>ge />")
        warmed()

        return destinationsAtCaret(this::place)
    }

    /** The components tag-name completion offers in the template at [path]'s tag, sorted. */
    private fun offered(path: String): String =
        read {
            val template = PsiManager.getInstance(project).findFile(myFixture.findFileInTempDir(path))!!
            val tag = PsiTreeUtil.findChildOfType(template.viewProvider.getPsi(HTMLLanguage.INSTANCE), XmlTag::class.java)!!
            val variants = mutableListOf<LookupElement>()
            HeexComponentTagNameProvider().addTagNameVariants(variants, tag, "")

            variants.map { it.lookupString }.sorted().joinToString(" ")
        }

    private companion object {
        const val NESTED = "lib/inner/page.html.heex"
        const val TEMPLATE = "<.badge />"
    }
}
