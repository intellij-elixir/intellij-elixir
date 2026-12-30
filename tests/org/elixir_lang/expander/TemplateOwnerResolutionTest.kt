package org.elixir_lang.expander

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.lang.html.HTMLLanguage
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.project.RootsChangeRescanningInfo
import com.intellij.openapi.roots.ex.ProjectRootManagerEx
import com.intellij.openapi.util.EmptyRunnable
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlTag
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.heex.xml.HeexComponentTagNameProvider
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.psi.ElixirFile

/**
 * A `.heex` template's components are the module's whose `embed_templates` read it, with "Run the expander" on and that
 * module's file held, wherever the template sits beside other modules' files. The modules are compiled against the
 * Phoenix project [PhoenixRouterFixture.demo]'s dependencies; on a leg other than its lock's these tests assert nothing.
 */
class TemplateOwnerResolutionTest : DemoTemplateTestCase() {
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

        assertEquals(".badge .inner", offered())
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

    /** A template embedded by a module that another file's run loads with `Code.require_file` resolves its component there. */
    fun testATemplateEmbeddedByARequiredFilesModuleResolvesItsComponentInThatFile() {
        demo() ?: return
        addTemplate("lib/shared/page.html.heex", TEMPLATE)
        caller(
            """
            defmodule Shared do
              use Phoenix.Component

              embed_templates "shared/*"

              def badge(assigns), do: assigns
            end
            """,
            "lib/shared.exs",
        )
        held(caller("Code.require_file(\"shared.exs\", __DIR__)\n\ndefmodule Outer do\nend\n", "lib/outer.ex"))

        assertEquals("lib/shared.exs:6", resolved("lib/shared/page.html.heex"))
    }

    /**
     * A template written on disk, as a save writes it with no PSI change, is no longer its owner's as held before: until
     * the owner is warmed again it offers the components of where it sits, which here names no module, and then the
     * owner's.
     */
    fun testATemplateWrittenOnDiskOffersItsOwnersComponentsOnceTheOwnerIsWarmedAgain() {
        demo() ?: return
        writtenOnDisk()

        assertEquals("", withWarmUpsInTheBackground { offered() })
        assertEquals(".badge .inner", offered())
    }

    /**
     * A template's Elixir asked its language level, as parsing it asks, runs no expansion though its owner is no longer
     * held: parsing waits on nothing the expander waits on.
     */
    fun testATemplatesLanguageLevelRunsNoExpansionWhereItsOwnerIsNoLongerHeld() {
        demo() ?: return
        val template = writtenOnDisk {
            ProjectRootManagerEx.getInstanceEx(project).makeRootsChange(EmptyRunnable.getInstance(), RootsChangeRescanningInfo.NO_RESCAN_NEEDED)
        }

        val runs = ProjectModules.getInstance(project).runs {
            read {
                val elixir = PsiManager.getInstance(project).findFile(template)!!.viewProvider.getPsi(ElixirLanguage)
                ElixirLanguageLevelResolver.languageLevelFor(elixir)
            }
        }.second

        assertEquals(emptyList<String>(), runs)
    }

    /**
     * `lib/a/page.html.heex`, beside `A` but embedded by `B`, each aliasing `Repo` and `Badge` to modules of its own: read
     * before `B` is held, the names are `A`'s, and once it is, with nothing edited, `B`'s.
     */
    fun testATemplatesAliasesAreItsOwners() {
        demo() ?: return
        addTemplate("lib/a/page.html.heex", "<Badge.show />{Repo.all()}")
        for (name in listOf("One", "Two")) {
            caller("defmodule $name.Repo do\n  def all, do: 1\nend\n", "lib/repo_$name.ex")
            caller("defmodule $name.Badge do\n  def show(assigns), do: assigns\nend\n", "lib/badge_$name.ex")
        }
        caller("defmodule A do\n  alias One.{Badge, Repo}\nend\n", "lib/a.ex")
        caller(
            """
            defmodule B do
              use Phoenix.Component

              alias Two.{Badge, Repo}

              embed_templates "a/*"
            end
            """,
            "lib/b.ex",
        )
        myFixture.configureFromExistingVirtualFile(myFixture.findFileInTempDir("lib/a/page.html.heex"))
        val landings = {
            listOf("all()", "show").map { called ->
                myFixture.editor.caretModel.moveToOffset(myFixture.editor.document.text.indexOf(called) + 1)
                destinationsAtCaret(this::place)
            }
        }
        val changes = { PsiModificationTracker.getInstance(project).modificationCount }

        val unheld = ExpanderWarmUp.getInstance(project).asynchronous(landings)
        val before = changes()
        warmed()
        held(myFixture.psiManager.findFile(myFixture.findFileInTempDir("lib/b.ex"))!!)
        val held = landings()

        assertEquals(before, changes())
        assertEquals(
            listOf(listOf("lib/repo_One.ex:2", "lib/badge_One.ex:2"), listOf("lib/repo_Two.ex:2", "lib/badge_Two.ex:2")),
            listOf(unheld, held)
        )
    }

    /** A template with no Elixir in it, an empty one too, is its module's as any other is. */
    fun testATemplateWithNoElixirInItHasAModule() {
        demo() ?: return

        assertHaveModules({ path, text -> demoFile(path, text) }, "html.heex") { "use Phoenix.Component\n  embed_templates \"$it/*\"" }
    }

    fun testATemplateWithNoElixirInItHasAModuleWhereAFunctionIsMadeFromIt() {
        enableExpander(myFixture.testRootDisposable)

        assertHaveModules({ path, text -> addTemplate(path, text).let { psi(path) } }, "eex") {
            "require EEx\n  EEx.function_from_file(:def, :page, Path.expand(\"$it/page.eex\", __DIR__))"
        }
    }

    /**
     * Each of [TEXTS], put in a template by [put], is `Compiles`' where [compiling] in its body compiles the template in a
     * folder, and stays so beside a module that only digests the file.
     */
    private fun assertHaveModules(put: (String, String) -> PsiFile, extension: String, compiling: (String) -> String) {
        val modules = TEXTS.withIndex().flatMap { (at, text) ->
            listOf(false, true).map { digested ->
                val folder = "t${at}_$digested"
                val path = "lib/$folder/page.$extension"
                val template = put(path, text).virtualFile
                if (text.isEmpty()) WriteAction.runAndWait<Throwable> { template.setBinaryContent(ByteArray(0)) }
                held(put("lib/c_$folder.ex", "defmodule Compiles$at$digested do\n  ${compiling(folder)}\nend\n"))
                if (digested) {
                    held(put("lib/d_$folder.ex", "defmodule Digests$at do\n  @digest File.read!(Path.expand(\"$folder/page.$extension\", __DIR__))\nend\n"))
                }

                "[$text] digested $digested: ${moduleOf(path)}"
            }
        }

        assertEquals(
            TEXTS.withIndex().flatMap { (at, text) -> listOf(false, true).map { "[$text] digested $it: defmodule Compiles$at$it do" } }.joinToString("\n"),
            modules.joinToString("\n"),
        )
    }

    /** The first line of the module the template at [path] is compiled in. */
    private fun moduleOf(path: String): String? = read {
        (psi(path).viewProvider.getPsi(ElixirLanguage) as ElixirFile).viewModular()?.text?.lineSequence()?.first()
    }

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

    /**
     * [NESTED], as [nested] holds it, offering `Outer.Inner`'s components, then written on disk unchanged, as a save
     * writes it with no PSI change, in a write action that runs [alongside] too.
     */
    private fun writtenOnDisk(alongside: () -> Unit = {}): VirtualFile {
        nested()
        assertEquals(".badge .inner", offered())
        val template = myFixture.findFileInTempDir(NESTED)
        WriteAction.runAndWait<Throwable> {
            template.setBinaryContent(template.contentsToByteArray())
            alongside()
        }

        return template
    }

    /** Where Go to Declaration lands from the template at [path]'s component, as [place] writes it. */
    private fun resolved(path: String): String {
        myFixture.caret(path, "<.bad<caret>ge />")
        warmed()

        return destinationsAtCaret(this::place)
    }

    /**
     * The components tag-name completion offers in [NESTED]'s tag, sorted, from what is held, with any warm-up it starts
     * left to the background rather than run inline.
     */
    private fun offered(): String =
        ExpanderWarmUp.getInstance(project).asynchronous {
            read {
                val template = PsiManager.getInstance(project).findFile(myFixture.findFileInTempDir(NESTED))!!
                val tag = PsiTreeUtil.findChildOfType(template.viewProvider.getPsi(HTMLLanguage.INSTANCE), XmlTag::class.java)!!
                val variants = mutableListOf<LookupElement>()
                HeexComponentTagNameProvider().addTagNameVariants(variants, tag, "")

                variants.map { it.lookupString }.sorted().joinToString(" ")
            }
        }

    private companion object {
        const val NESTED = "lib/inner/page.html.heex"
        const val TEMPLATE = "<.badge />"
        val TEXTS = listOf("<.badge />", "", "<%!-- c --%>", "<p>hi</p>", "<%# c %>", "<%= 1 %>", "{1}")
    }
}
