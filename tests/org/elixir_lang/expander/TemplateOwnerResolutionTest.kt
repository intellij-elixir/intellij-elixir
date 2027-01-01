package org.elixir_lang.expander

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.lang.html.HTMLLanguage
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.RootsChangeRescanningInfo
import com.intellij.openapi.roots.ex.ProjectRootManagerEx
import com.intellij.openapi.util.EmptyRunnable
import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlTag
import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.heex.xml.HeexComponentTagNameProvider
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.__module__.CompiledBy
import org.elixir_lang.psi.__module__.compiledBy
import java.nio.file.Files
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.time.Duration.Companion.seconds

/**
 * A `.heex` template's components are the module's whose `embed_templates` read it, wherever the template sits beside
 * other modules' files. The modules are compiled against the Phoenix project [PhoenixRouterFixture.demo]'s dependencies.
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

        assertEquals(INNERS, offered())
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

    /** A template written on disk, as a save writes it with no PSI change, is no longer its owner's as held before. */
    fun testATemplateWrittenOnDiskOffersItsOwnersComponentsOnceTheOwnerIsWarmedAgain() {
        demo() ?: return
        writtenOnDisk()

        assertEquals("", withWarmUpsInTheBackground { offered() })
        assertEquals(INNERS, offered())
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
     * before `B` is held, neither goes anywhere, and once it is, with nothing edited, the names are `B`'s.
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
            listOf(listOf("none", "lib/a/page.html.heex:1"), listOf("lib/repo_Two.ex:2", "lib/badge_Two.ex:2")),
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

    /**
     * In a project just opened no run has read a template. The first ask in it gives nothing, and the next its module's,
     * though another module defines the name.
     */
    fun testATagInATemplateNothingHasRead() = assertFirstAsk("<.ba<caret>dge", "itself, then z_fresh.ex:4") { landed() }

    fun testACallInATemplateNothingHasRead() = assertFirstAsk("{ba<caret>dge(", "none, then z_fresh.ex:4") { landed() }

    fun testRoutesInATemplateNothingHasRead() = assertFirstAsk("~p\"/<caret>", "0, then 14") { "${shown().size}" }

    fun testTagNamesInATemplateNothingHasRead() = assertFirstAsk("<.bad<caret> />", "[], then [badge]") { "${shown()}" }

    fun testCallNamesInATemplateNothingHasRead() =
        assertFirstAsk("{bad<caret>ge(", "[], then [in scope z_fresh.ex:4]") { shownBadges() }

    private fun assertFirstAsk(marked: String, expected: String, ask: () -> String) {
        demo() ?: return
        unread()
        caretIn(FRESH, marked)

        val first = withWarmUpsInTheBackground(ask)

        assertEquals(expected, "$first, then ${ask()}")
    }

    /** An answer read while the run that changes it ends isn't kept. */
    fun testAnAnswerReadWhileARunEnds() {
        demo() ?: return
        unread()
        val module = psi("lib/z_fresh.ex") as ElixirFile
        val inputs = inputs(module)
        val modules = ProjectModules.getInstance(project)
        val answer = HeldAnswer<Boolean>("testAnAnswerReadWhileARunEnds")
        val hasRun = { meanwhile: () -> Unit -> read { answer.of(module) { (modules.indexedHeld(module, inputs) != null).also { meanwhile() } } } }

        assertEquals(listOf(false, true), listOf(hasRun { modules.indexed(module, inputs) }, hasRun {}))
    }

    /**
     * What compiles a template whose module was edited, asked without a pause until the warm-up it starts has found it, each
     * answer kept checked against a fresh one: none the warm-up changes is kept.
     */
    fun testWhatCompilesATemplateAskedAboutWhileItIsFound() {
        demo() ?: return
        unread()
        val template = psi(FRESH).viewProvider.getPsi(ElixirLanguage)!!
        val module = file("lib/z_fresh.ex")
        val text = String(module.contentsToByteArray())
        val ask = { (compiledBy(template.firstChild) as? CompiledBy.Modular)?.modular?.text?.lineSequence()?.first().orEmpty() }
        // The check makes a first expansion take several times as long.
        read { ask() }
        Registry.get("platform.random.idempotence.check.rate").setValue(1, testRootDisposable)

        val found = List(EDITS) { edit ->
            WriteAction.runAndWait<Throwable> { module.setBinaryContent("$text# $edit\n".toByteArray()) }

            withWarmUpsInTheBackground {
                onPooledThread {
                    val end = System.nanoTime() + 30.seconds.inWholeNanoseconds
                    read { generateSequence { ProgressManager.checkCanceled(); ask() }.first { it.isNotEmpty() || System.nanoTime() > end } }
                }
            }
        }

        assertEquals(List(EDITS) { "defmodule Zz do" }, found)
    }

    fun testUsagesInATemplateNothingHasRead() =
        assertFirstSearch("lib/z_fresh.ex", "def ba<caret>dge(", "<.badge />{badge(%{})}", "[<.badge , {badge(]")

    fun testUsagesThroughTheModulesAliasInATemplateNothingHasRead() =
        assertFirstSearch("lib/deep.ex", "def pa<caret>rt(", "<% import Parts %>{part(1)}<% {Parts, :part, 1} %>", "[:part,, {part(]")

    fun testUsagesInASigilInATemplateNothingHasRead() =
        assertFirstSearch("lib/z_fresh.ex", "def ba<caret>dge(", "{~H\"<b>{badge(%{})}</b>\"}", "[{badge(]")

    /** A search for usages may run before the module of [template] is known; the next, with no edit between, finds [expected]. */
    private fun assertFirstSearch(path: String, marked: String, template: String, expected: String) {
        demo() ?: return
        demoFile(FRESH, template)
        demoFile("lib/deep.ex", "defmodule Deep.Parts do\n  def part(assigns), do: assigns\nend\n")
        demoFile(
            "lib/z_fresh.ex",
            "defmodule Zz do\n  use Phoenix.Component\n  alias Deep.Parts\n  embed_templates \"fresh/*\"\n  def badge(assigns), do: assigns\nend\n",
        )
        caretIn(path, marked)
        val search = { myFixture.usages().map { (file, used) -> file.text.substring(used.startOffset - 1, used.endOffset + 1) }.sorted() }
        withWarmUpsInTheBackground(search)

        assertEquals(expected, "${search()}")
    }

    /** The search runs each file that writes a string naming the template, once. */
    fun testTheSearchForATemplatesModuleRunsWhatNamesIt() {
        demo() ?: return
        unread()

        assertEquals(listOf("b_fresh.ex", "z_fresh.ex"), searched(FRESH))
        assertEquals("defmodule Zz do", moduleOf(FRESH))
        assertEquals(emptyList<String>(), searched(FRESH))
    }

    /** A template two modules compile is neither's, whichever ran first: a name in it goes to both's functions. */
    fun testATemplateTwoModulesCompile() = assertTwoCompile(listOf("a_one.ex", "b_two.ex")) {}

    fun testATemplateTwoModulesCompileWhereOneHasRun() = assertTwoCompile(listOf("b_two.ex")) { one -> held(one) }

    private fun assertTwoCompile(ran: List<String>, before: (PsiFile) -> Unit) {
        demo() ?: return
        demoFile(FRESH, FRESH_TEXT)
        val one = demoFile("lib/a_one.ex", embeds("One"))
        demoFile("lib/b_two.ex", embeds("Two"))
        before(one)

        assertEquals(ran, searched(FRESH))
        assertNull(moduleOf(FRESH))
        assertEquals(
            listOf("a_one.ex:4, b_two.ex:4", "a_one.ex:4, b_two.ex:4"),
            listOf("<.ba<caret>dge", "{ba<caret>dge(").map { marked -> caretIn(FRESH, marked).let { landed() } },
        )
    }

    /** A file that names a template and doesn't compile it takes nothing from the module that does. */
    fun testATemplateNamedByAFileThatDoesNotCompileIt() {
        demo() ?: return
        demoFile(FRESH, FRESH_TEXT)
        demoFile("lib/a_one.ex", embeds("One"))
        demoFile("lib/b_names.ex", "defmodule Names do\n  def path, do: \"fresh/page.html.heex\"\n  def badge(assigns), do: assigns\nend\n")

        assertEquals("defmodule One do", moduleOf(FRESH))
        caretIn(FRESH, "{ba<caret>dge(")
        assertEquals("a_one.ex:4", landed())
    }

    private fun embeds(name: String): String =
        "defmodule $name do\n  use Phoenix.Component\n  embed_templates \"fresh/*\"\n  def badge(assigns), do: ~H\"<i></i>\"\nend\n"

    /** A search a write stops keeps the runs it has made: the next makes only the ones left. */
    fun testASearchStoppedByAWrite() {
        demo() ?: return
        unread()
        val template = psi(FRESH).viewProvider.getPsi(ElixirLanguage)!!
        var stops = true
        val stopping = { file: ElixirFile ->
            if (stops && file.name == "z_fresh.ex") throw ProcessCanceledException()
            inputsOf(file)
        }
        val search = {
            ProjectModules.getInstance(project).runs {
                try {
                    read { ProjectModules.getInstance(project).warmOwner(template, stopping) }
                } catch (stopped: ProcessCanceledException) {
                    if (!stops) throw stopped
                    null
                }
            }.let { (owner, ran) -> "$owner ${ran.filter { it in listOf("a_fresh.ex", "b_fresh.ex", "z_fresh.ex") }}" }
        }

        val first = search()
        stops = false
        val second = search()

        assertEquals("null [b_fresh.ex]", first)
        assertTrue(second, second.endsWith("[z_fresh.ex]"))
        assertEquals("defmodule Zz do", moduleOf(FRESH))
    }

    /**
     * That no module compiles a template is kept, through an edit of it and a new file that doesn't name it: a tag then
     * goes to the one component of its name. A module that compiles it, once added, answers.
     */
    fun testATemplateNoModuleCompiles() {
        demo() ?: return
        val path = "lib/nobody/page.html.heex"
        demoFile("lib/a_other.ex", "defmodule AOther do\n  use Phoenix.Component\n  def badge(assigns), do: ~H\"<i></i>\"\nend\n")
        val template = demoFile(path, FRESH_TEXT)
        demoFile("lib/b_nobody.ex", "defmodule Nobody do\n  def path, do: \"nobody/page.html.heex\"\n  def badge(socket), do: socket\nend\n")
        val asked = {
            val ran = searched(path)
            caretIn(path, "<.ba<caret>dge")

            "$ran ${landed()}"
        }

        val opened = asked()
        val again = asked()
        WriteCommandAction.runWriteCommandAction(project) {
            PsiDocumentManager.getInstance(project).getDocument(template)!!.insertString(0, "<p>1</p>\n")
            PsiDocumentManager.getInstance(project).commitAllDocuments()
        }
        val edited = asked()
        demoFile("lib/a_new.ex", "defmodule New do\nend\n")
        val besideANewFile = asked()
        demoFile("lib/z_nobody.ex", "defmodule Embeds do\n  use DemoWeb, :html\n  embed_templates \"nobody/*\"\n  def badge(assigns), do: assigns\nend\n")
        val compiled = asked()

        assertEquals(
            """
            [b_nobody.ex] a_other.ex:3
            [] a_other.ex:3
            [] a_other.ex:3
            [] a_other.ex:3
            [z_nobody.ex] z_nobody.ex:4
            """.trimIndent(),
            listOf(opened, again, edited, besideANewFile, compiled).joinToString("\n"),
        )
    }

    /** A module whose `use` names none yet compiles no template, and does once the module it uses is added. */
    fun testAModuleAddedAfterTheSearchThatTheOwnerUses() {
        demo() ?: return
        demoFile(FRESH, FRESH_TEXT)
        demoFile("lib/z_uses.ex", USES)

        val before = searched(FRESH) to moduleOf(FRESH)
        demoFile("lib/later.ex", LATER)

        assertEquals(listOf("z_uses.ex") to null, before)
        assertEquals("defmodule Uses do", moduleOf(FRESH))
    }

    /** A module that compiled a template compiles it again once the module it uses, broken and asked for meanwhile, is mended. */
    fun testAModuleTheOwnerUsesBrokenThenMended() {
        demo() ?: return
        demoFile(FRESH, FRESH_TEXT)
        demoFile("lib/z_uses.ex", USES)
        val later = demoFile("lib/later.ex", LATER)
        val asked = {
            searched(FRESH)
            moduleOf(FRESH)
        }

        val opened = asked()
        edit(project, later, LATER.replace("__using__", "__broken__"))
        val broken = asked()
        edit(project, later, LATER)

        assertEquals(listOf("defmodule Uses do", null, "defmodule Uses do"), listOf(opened, broken, asked()))
    }

    /** A template in an excluded folder finds its module once the folder is excluded no longer. */
    fun testATemplateInAFolderNoLongerExcluded() {
        demo() ?: return
        val path = "lib/shut/page.html.heex"
        val folder = demoFile(path, FRESH_TEXT).virtualFile.parent
        demoFile("lib/z_shut.ex", "defmodule Shut do\n  use Phoenix.Component\n  embed_templates \"shut/*\"\nend\n")
        PsiTestUtil.addExcludedRoot(module, folder)

        val excluded = searched(path)
        PsiTestUtil.removeExcludedRoot(module, folder)

        assertEquals(emptyList<String>() to listOf("z_shut.ex"), excluded to searched(path))
        assertEquals("defmodule Shut do", moduleOf(path))
    }

    /** A module that writes the template's path from `__DIR__`, in the string itself, is found. */
    fun testATemplateNamedByItsWholePath() {
        demo() ?: return
        val path = "lib/whole/page.html.eex"
        demoFile(path, "<p>hi</p>")
        demoFile("lib/z_whole.ex", "defmodule Whole do\n  require EEx\n  EEx.function_from_file(:def, :page, \"#{__DIR__}/whole/page.html.eex\")\nend\n")

        assertEquals(listOf("z_whole.ex"), searched(path))
        assertEquals("defmodule Whole do", moduleOf(path))
    }

    /** A test, as `phoenix_live_view`'s own do, compiles the templates beside it. */
    fun testATemplateATestCompiles() {
        demo() ?: return
        val path = "test/parts/page.html.heex"
        demoFile(path, "<.badge />")
        demoFile("lib/a_other.ex", OTHER_BADGE)
        demoFile(
            "test/z_parts_test.exs",
            "defmodule PartsTest do\n  use ExUnit.Case, async: true\n  use Phoenix.Component\n  embed_templates \"parts/*\"\n" +
                "  def badge(assigns), do: assigns\nend\n",
        )

        assertEquals(listOf("z_parts_test.exs"), searched(path))
        assertEquals("defmodule PartsTest do", moduleOf(path))
        caretIn(path, "<.ba<caret>dge")
        assertEquals("z_parts_test.exs:5", landed())
    }

    /** A script compiles its template whether or not the file that requires it has run. */
    fun testATemplateARequiredScriptCompiles() {
        demo() ?: return
        val path = "lib/shared/page.html.heex"
        demoFile(path, "<.badge />")
        demoFile("lib/a_other.ex", OTHER_BADGE)
        demoFile("lib/z_shared.exs", "defmodule Shared do\n  use Phoenix.Component\n  embed_templates \"shared/*\"\n  def badge(assigns), do: assigns\nend\n")
        demoFile("lib/b_outer.ex", "Code.require_file(\"z_shared.exs\", __DIR__)\n\ndefmodule Outer do\nend\n")

        assertEquals(listOf("z_shared.exs"), searched(path))
        caretIn(path, "<.ba<caret>dge")
        assertEquals("z_shared.exs:4", landed())
    }

    /** Elixir reads a relative path from the folder the project is compiled in, not from the file's own. */
    fun testATemplateNamedFromTheProjectsFolder() {
        demo() ?: return
        val path = "lib/whole/page.html.eex"
        demoFile(path, "<p>hi</p>")
        demoFile("lib/z_whole.ex", "defmodule Whole do\n  require EEx\n  EEx.function_from_file(:def, :page, \"$path\")\nend\n")

        assertEquals(listOf("z_whole.ex"), searched(path))
        assertEquals("defmodule Whole do", moduleOf(path))
    }

    /** A `mix.exs` added above a file moves the folder it is compiled in, and so the template its string names. */
    fun testAMixProjectMadeAfterTheSearch() {
        demo() ?: return
        val path = "nested/lib/whole/page.html.eex"
        demoFile(path, "<p>hi</p>")
        demoFile("nested/lib/z_whole.ex", "defmodule Whole do\n  require EEx\n  EEx.function_from_file(:def, :page, \"lib/whole/page.html.eex\")\nend\n")
        val before = searched(path)
        demoFile("nested/mix.exs", "defmodule Nested.MixProject do\n  use Mix.Project\n  def project, do: [app: :nested, version: \"0.1.0\"]\nend\n")
        MixSyncTestHelpers.awaitMixDepsSyncs(project)

        assertEquals(emptyList<String>() to listOf("z_whole.ex"), before to searched(path))
        assertEquals("defmodule Whole do", moduleOf(path))
    }

    /** A file where one convention puts the module, which doesn't compile the template, hides no other convention's. */
    fun testAFileOfTheTemplatesNameBesideIt() {
        demo() ?: return
        val path = "lib/demo_web/templates/thing/a_page.html.heex"
        demoFile(path, "<.badge />")
        demoFile("lib/demo_web/templates/thing/a_page.ex", "defmodule DemoWeb.Unrelated do\nend\n")
        demoFile(
            "lib/demo_web/views/thing_view.ex",
            "defmodule DemoWeb.ThingView do\n  use Phoenix.Component\n  embed_templates \"../templates/thing/*\"\n  def badge(assigns), do: assigns\nend\n",
        )

        assertEquals(listOf("a_page.ex", "thing_view.ex"), searched(path))
        assertEquals("defmodule DemoWeb.ThingView do", moduleOf(path))
    }

    /** The view a template's folder names, added after its module was searched for, is found. */
    fun testAViewAddedAfterTheSearch() {
        demo() ?: return
        val path = "lib/demo_web/templates/thing/page.html.heex"
        demoFile("lib/demo_web/views/other_view.ex", "defmodule DemoWeb.OtherView do\nend\n")
        demoFile(path, "<.badge />")
        val before = searched(path)
        demoFile("lib/demo_web/views/z_thing.ex", "defmodule DemoWeb.ThingText do\nend\n")
        demoFile(
            "lib/demo_web/views/thing_view.ex",
            "defmodule DemoWeb.ThingView do\n  use Phoenix.Component\n  embed_templates \"../templates/thing/*\"\n  def badge(assigns), do: assigns\nend\n",
        )

        assertEquals(emptyList<String>() to listOf("thing_view.ex"), before to searched(path))
        caretIn(path, "<.ba<caret>dge")
        assertEquals("thing_view.ex:4", landed())
    }

    fun testATemplateInAFolderInsideAnotherOfTemplates() =
        assertInView("templates/a/b", "views/a/b_view.ex", "../../templates/a/b/*")

    fun testATemplateInAFolderOfTemplates() = assertInView("templates/x", "views/x_view.ex", "../templates/x/*")

    /**
     * A tag and a call in a template in [folder] go to the function of the module in [view], which compiles it, though
     * another module has one of the name: nothing has run, and "Run the expander" is off, or on.
     */
    private fun assertInView(folder: String, view: String, embedded: String) {
        demo() ?: return
        demoFile("lib/demo_web/a_other.ex", OTHER_BADGE)
        demoFile(
            "lib/demo_web/$view",
            "defmodule DemoWeb.${folder.substringAfter('/').split('/').joinToString(".") { it.uppercase() }}View do\n  use Phoenix.Component\n" +
                "  embed_templates \"$embedded\"\n  def badge(assigns), do: ~H\"<b></b>\"\nend\n",
        )
        demoFile("lib/demo_web/$folder/page.html.heex", "<.badge />{badge(%{})}")
        demoFile("lib/demo_web/$folder/read.html.eex", "<%= badge(%{}) %>")
        val file = view.substringAfterLast('/')

        for (on in listOf(false, true)) {
            expander(on)
            val landed = listOf("page.html.heex" to "<.ba<caret>dge", "page.html.heex" to "{ba<caret>dge(", "read.html.eex" to "<%= ba<caret>dge(")
                .map { (template, marked) ->
                    caretIn("lib/demo_web/$folder/$template", marked)
                    landed()
                }

            assertEquals("expander on: $on", listOf("$file:4", "$file:4", "$file:4"), landed)
        }
    }

    /** A view edited, and run again as its own highlighting runs it, is its template's module at the first ask. */
    fun testAViewEditedAndRunAgain() {
        demo() ?: return
        val path = "lib/demo_web/templates/x/page.html.heex"
        val text = "defmodule DemoWeb.XView do\n  use Phoenix.Component\n  embed_templates \"../templates/x/*\"\nend\n"
        demoFile(path, "<p></p>")
        val view = demoFile("lib/demo_web/views/x_view.ex", text)
        searched(path)

        edit(project, view, "# edited\n$text")
        val edited = asked(path, warms = false)
        held(view)

        assertEquals("not known, then Elixir.DemoWeb.XView", "$edited, then ${asked(path)}")
    }

    /**
     * An edit to a file that doesn't compile a template leaves its module known: `b_fresh.ex` reads the template,
     * `b_page.ex` renders it, `b_names.ex` names it, and `a_fresh.ex` does none of these.
     */
    fun testAFileThatDoesNotCompileTheTemplateEdited() {
        demo() ?: return
        unread()
        demoFile("lib/b_names.ex", "defmodule Names do\n  def path, do: \"fresh/page.html.heex\"\nend\n")
        demoFile("lib/b_page.ex", "defmodule Page do\n  @page EEx.eval_file(Path.expand(\"fresh/page.html.heex\", __DIR__))\n  def page, do: @page\nend\n")
        searched(FRESH)
        val names = listOf("a_fresh.ex", "b_fresh.ex", "b_names.ex", "b_page.ex")

        val answers = names.map { name ->
            val file = psi("lib/$name")
            edit(project, file, "# edited\n${file.text}")

            "$name: ${asked(FRESH)}, then ${asked(FRESH)}"
        }

        assertEquals(names.map { "$it: Elixir.Zz, then Elixir.Zz" }, answers)
    }

    /** A module edited so that it compiles a template another does too leaves the template neither's, with no editor of it open. */
    fun testASecondModuleEditedToCompileTheTemplate() =
        assertSecondCompiles({ demoFile("lib/b_two.ex", "defmodule Two do\nend\n") }) { edit(project, psi("lib/b_two.ex"), embeds("Two")) }

    fun testASecondModuleAddedThatCompilesTheTemplate() = assertSecondCompiles({}) { demoFile("lib/b_two.ex", embeds("Two")) }

    private fun assertSecondCompiles(before: () -> Unit, compiles: () -> Unit) {
        demo() ?: return
        demoFile(FRESH, FRESH_TEXT)
        demoFile("lib/a_one.ex", embeds("One"))
        before()
        searched(FRESH)
        compiles()

        assertEquals("Elixir.One, then no one module", "${asked(FRESH)}, then ${asked(FRESH)}")
    }

    /** A search made before the SDK's versions are read, when no file can run, leaves which module it is not known. */
    fun testATemplateAskedAboutBeforeTheSdkIsRead() {
        demo() ?: return
        demoFile(FRESH, FRESH_TEXT)
        val one = demoFile("lib/a_one.ex", embeds("One"))
        demoFile("lib/b_two.ex", embeds("Two"))
        val template = psi(FRESH).viewProvider.getPsi(ElixirLanguage)!!
        val modules = ProjectModules.getInstance(project)

        read { modules.warmOwner(template) { null } }
        held(one)

        assertEquals("not known", written(read { modules.ownerHeld(template, ::inputsOf).owner }))
    }

    private fun inputsOf(file: ElixirFile): ProjectModules.Inputs? =
        (SdkInputs.getInstance(project).inputsFor(file) as? SdkInputs.Answer.Ready)?.inputs

    /** The module of the template at [path] at one ask, as an open editor asks; the warm-up it starts, where it [warms], has ended after. */
    private fun asked(path: String, warms: Boolean = true): String {
        val template = psi(path).viewProvider.getPsi(ElixirLanguage)!!
        if (!warms) return written(read { ProjectModules.getInstance(project).ownerHeld(template, ::inputsOf).owner })

        return written(withWarmUpsInTheBackground { read { ExpanderWarmUp.getInstance(project).ownerHeld(template) } })
    }

    private fun written(owner: ProjectModules.TemplateOwner?): String =
        when (owner) {
            null -> "not known"
            is ProjectModules.TemplateOwner.Module -> owner.compiledIn?.atom ?: "no one module"
            ProjectModules.TemplateOwner.None -> "none"
        }

    /**
     * Directly in `templates/`, a template no module compiles has no view: with "Run the expander" on, a tag goes to a
     * component of any module; off, nothing is found.
     */
    fun testATemplateDirectlyInTemplates() {
        demo() ?: return
        demoFile("lib/demo_web/a_other.ex", OTHER_BADGE)
        demoFile("lib/demo_web/b_other.ex", "defmodule DemoWeb.BOther do\n  def badge(socket), do: socket\nend\n")
        val path = "lib/demo_web/templates/page.html.heex"
        demoFile(path, "<.badge />{badge(%{})}")

        val landed = listOf(false, true).map { on ->
            expander(on)
            listOf("<.ba<caret>dge", "{ba<caret>dge(").map { marked -> caretIn(path, marked).let { landed() } }
        }

        assertEquals(listOf(listOf("itself", "none"), listOf("a_other.ex:3", "a_other.ex:3, b_other.ex:2")), landed)
    }

    private fun expander(on: Boolean) {
        if (on) enableExpander(myFixture.testRootDisposable) else disableExpander(myFixture.testRootDisposable)
    }

    /** A module written beside the template's own stands for its name in the template only from above it. */
    fun testANamesakeBesideTheTemplatesModule() {
        demo() ?: return
        val card = "  defmodule Card do\n    def show(assigns), do: assigns\n  end\n"
        val page = { folder: String ->
            demoFile("lib/$folder/page.html.heex", "<Card.show />{Card.show(1)}")
            "  defmodule Page do\n    use Phoenix.Component\n    embed_templates \"$folder/*\"\n  end\n"
        }
        demoFile("lib/card.ex", card.trimIndent())
        held(demoFile("lib/x_above.ex", "defmodule Above do\n$card${page("above")}end\n"))
        held(demoFile("lib/x_below.ex", "defmodule Below do\n${page("below")}${card}end\n"))
        val landed = listOf("above", "below").map { folder ->
            listOf("<Ca<caret>rd.show", "<Card.sh<caret>ow", "{Ca<caret>rd.show", "{Card.sh<caret>ow")
                .joinToString(" ") { marked -> caretIn("lib/$folder/page.html.heex", marked).let { landed() } }
        }
        val used = listOf("card", "x_above", "x_below").map { file ->
            caretIn("lib/$file.ex", "defmodule Ca<caret>rd")
            "$file ${myFixture.usages().map { (used, _) -> used.virtualFile.parent.name }}"
        }

        assertEquals(
            """
            x_above.ex:2 x_above.ex:3 x_above.ex:2 x_above.ex:3
            card.ex:1 card.ex:2 card.ex:1 card.ex:2
            card [below, below]
            x_above [above, above]
            x_below []
            """.trimIndent(),
            (landed + used).joinToString("\n"),
        )
    }

    /** A function a macro makes under an `@file` in the project goes to the file; one a source writes, to where it is written. */
    fun testADefinitionMadeFromAFileGoesToTheFile() {
        demo() ?: return
        val outside = Files.createTempDirectory("outside").resolve("outside.txt").also { Files.writeString(it, "out") }
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(outside)
        demoFile("lib/notes/inside.txt", "made")
        demoFile("lib/notes/page.html.eex", "<%= a %>")
        demoFile("lib/item_html/show.html.heex", "<.row />{row(%{})}<p></p>")
        demoFile(
            "lib/item_html.ex",
            "defmodule ItemHTML do\n  use Phoenix.Component\n  embed_templates \"item_html/*\"\n  def row(assigns), do: assigns\n" +
                "  def calls(assigns), do: show(assigns)\nend\n",
        )
        demoFile(
            "lib/maker.ex",
            "defmodule Maker do\n  defmacro make(path) do\n    quote bind_quoted: [path: path] do\n      @file path\n" +
                "      def unquote(path |> Path.basename() |> Path.rootname() |> String.to_atom())(a), do: a\n    end\n  end\nend\n",
        )
        demoFile(
            "lib/made.ex",
            "defmodule Made do\n  require Maker\n  require EEx\n  Maker.make(Path.join(__DIR__, \"notes/inside.txt\"))\n" +
                "  Maker.make(\"${outside.invariantSeparatorsPathString}\")\n  Maker.make(Path.join(__DIR__, \"notes/missing.txt\"))\n" +
                "  EEx.function_from_file(:def, :page, Path.join(__DIR__, \"notes/page.html.eex\"), [:a])\n\n" +
                "  @file \"lib/notes/inside.txt\"\n  def written(a), do: a\n\n" +
                "  def calls(x), do: {inside(x), outside(x), missing(x), page(x), written(x)}\nend\n",
        )
        val landed = listOf(
            "lib/item_html.ex" to "do: sho<caret>w(assigns)",
            "lib/made.ex" to "{ins<caret>ide(x)",
            "lib/made.ex" to " out<caret>side(x)",
            "lib/made.ex" to " mis<caret>sing(x)",
            "lib/made.ex" to " pa<caret>ge(x)",
            "lib/made.ex" to " writ<caret>ten(x)}",
            "lib/item_html/show.html.heex" to "<.ro<caret>w />",
        ).joinToString("\n") { (path, marked) ->
            caretIn(path, marked)

            "${marked.replace("<caret>", "").trim()} ${landed()}"
        }

        assertEquals(
            """
            do: show(assigns) show.html.heex:1
            {inside(x) inside.txt:1
            outside(x) maker.ex:5
            missing(x) maker.ex:5
            page(x) made.ex:7
            written(x)} made.ex:10
            <.row /> item_html.ex:4
            """.trimIndent(),
            landed,
        )
    }

    /** [FRESH], its module `Zz`, `Aa` with a function of the name it calls, and `Bb`, which has one too and only reads the file. */
    private fun unread() {
        demoFile(FRESH, FRESH_TEXT)
        demoFile("lib/a_fresh.ex", "defmodule Aa do\n  def badge(assigns), do: assigns\nend\n")
        demoFile("lib/b_fresh.ex", "defmodule Bb do\n  @digest File.read!(Path.expand(\"fresh/page.html.heex\", __DIR__))\n  def badge(assigns), do: assigns\nend\n")
        demoFile("lib/z_fresh.ex", "defmodule Zz do\n  use DemoWeb, :html\n  embed_templates \"fresh/*\"\n  def badge(assigns), do: assigns\nend\n")
    }

    /** The files among a test's own that are run to find the module of the template at [path], by name. */
    private fun searched(path: String): List<String> =
        ProjectModules.getInstance(project).runs {
            read { ExpanderWarmUp.getInstance(project).ownerHeld(psi(path).viewProvider.getPsi(ElixirLanguage)!!) }
        }.second.filter { Regex("[abz]_\\w+\\.exs?|thing_view.ex").matches(it) }

    /** The items named `badge` completion offers at the caret, as [offered] writes them, none where no lookup is shown. */
    private fun shownBadges(): String =
        (if (shown().isEmpty()) emptyList() else offered("badge")).toString().also { LookupManager.hideActiveLookup(project) }

    /** [NESTED], embedded by `Outer.Inner` in `lib/outer.ex`, held, its module searched for; `Outer` and `Outer.Inner` each define `badge/1`. */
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
        searched(NESTED)
    }

    /**
     * [NESTED], as [nested] holds it, offering `Outer.Inner`'s components, then written on disk unchanged, as a save
     * writes it with no PSI change, in a write action that runs [alongside] too.
     */
    private fun writtenOnDisk(alongside: () -> Unit = {}): VirtualFile {
        nested()
        assertEquals(INNERS, offered())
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
        /** `Outer.Inner`'s components and those `use Phoenix.Component` imports. */
        const val INNERS = ".async_result .badge .dynamic_tag .focus_wrap .form .inner .inputs_for .intersperse .link " +
            ".live_component .live_file_input .live_img_preview .live_title .page .portal"
        const val NESTED = "lib/inner/page.html.heex"
        const val TEMPLATE = "<.badge />"
        const val FRESH = "lib/fresh/page.html.heex"
        const val EDITS = 10
        const val FRESH_TEXT = "<.badge />{badge(%{})}<.link navigate={~p\"/\"}>x</.link><.bad />"
        const val USES = "defmodule Uses do\n  use Later\n  embed_templates \"fresh/*\"\n  def badge(assigns), do: assigns\nend\n"
        const val LATER = "defmodule Later do\n  defmacro __using__(_) do\n    quote do\n      use Phoenix.Component\n    end\n  end\nend\n"
        const val OTHER_BADGE = "defmodule DemoWeb.AOther do\n  use Phoenix.Component\n  def badge(assigns), do: ~H\"<i></i>\"\nend\n"
        val TEXTS = listOf("<.badge />", "", "<%!-- c --%>", "<p>hi</p>", "<%# c %>", "<%= 1 %>", "{1}")
    }
}
