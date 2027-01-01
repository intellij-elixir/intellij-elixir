package org.elixir_lang.expander

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.indexing.FileBasedIndex
import com.intellij.util.indexing.ID
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.declaration.Applicability
import org.elixir_lang.declaration.Found
import org.elixir_lang.documentation.PLAIN_LINE
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.ExpanderSourceRows.locationOf
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.lowering.LoweringCounters
import org.elixir_lang.model.psi.config.ConfigIndexing
import org.elixir_lang.model.psi.words.TemplateSpellings
import org.elixir_lang.psi.Sigil
import org.elixir_lang.psi.Using
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.decompiles
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Elixir in a template file answers from the run of the module that compiles it, where that module's code reads the file,
 * with "Run the expander" on. The owners are files of the Phoenix project [PhoenixRouterFixture.demo]; on a leg other than
 * its lock's these tests assert nothing.
 */
class TemplateFileTest : DemoTemplateTestCase() {
    /** How [module], in [owner], compiles [template]. */
    private enum class Form(
        val module: String,
        val template: String,
        private val compiling: String,
        private val digest: String = "",
    ) {
        EMBEDDED("Page", "lib/page/page.html.heex", "embed_templates \"page/*\""),

        /** With a statement above the module's `require`s that reads the file too. */
        EMBEDDED_BELOW_A_DIGEST(
            "Digest",
            "lib/digest/page.html.heex",
            "embed_templates \"digest/*\"",
            "@digest File.read!(Path.expand(\"digest/page.html.heex\", __DIR__))",
        ),
        FUNCTION_FROM_FILE(
            "Read",
            "lib/read.eex",
            "require EEx\n  EEx.function_from_file(:def, :page, Path.expand(\"read.eex\", __DIR__))",
        ),
        ;

        val owner: String = "lib/${module.lowercase()}.ex"

        fun ownerText(names: String, requires: String, after: String): String =
            "defmodule $module do\n  use DemoWeb, :html\n  $names\n  $digest\n  $requires\n  $compiling\n  $after\nend\n"
    }

    /** `Outer` and `Outer.Inner` each define `badge/1`, and `Inner` embeds the template. */
    fun testALocalCallGoesToTheModuleThatEmbedsTheTemplate() {
        demo() ?: return
        val template = demoFile("lib/inner/page.html.heex", "<p>{badge(%{})}</p>")
        val outer = demoFile(
            "lib/outer.ex",
            """
            defmodule Outer do
              def badge(assigns), do: assigns

              defmodule Inner do
                use Phoenix.Component

                embed_templates "inner/*"

                def badge(assigns), do: assigns
              end
            end
            """,
        )
        held(outer)
        caretIn("lib/inner/page.html.heex", "{ba<caret>dge(")
        val saved = goTo()
        insertALineAbove(template)
        val templateEdited = goTo()
        insertALineAbove(outer)
        val ownerEdited = goTo()

        assertEquals(listOf("outer.ex:9", "outer.ex:9", "outer.ex:10"), listOf(saved, templateEdited, ownerEdited))
    }

    /** `A` is the module `lib/a/` is named after, and `B` embeds what is in it. */
    fun testALocalCallGoesToTheEmbeddingModuleAndNotToTheOneTheDirectoryNames() {
        demo() ?: return
        demoFile("lib/a/page.html.heex", "<p>{badge(%{})}</p>")
        demoFile("lib/a.ex", "defmodule A do\n  def badge(assigns), do: assigns\nend\n")
        held(
            demoFile(
                "lib/b.ex",
                "defmodule B do\n  use Phoenix.Component\n  embed_templates \"a/*\"\n  def badge(assigns), do: assigns\nend\n",
            )
        )
        caretIn("lib/a/page.html.heex", "{ba<caret>dge(")

        assertEquals("b.ex:4", goTo())
    }

    /** `Shared`'s file is run by the one that requires it. */
    fun testALocalCallGoesToAModuleOfARequiredFile() {
        demo() ?: return
        demoFile("lib/shared/page.html.heex", "<p>{badge(%{})}</p>")
        demoFile(
            "lib/shared.exs",
            "defmodule Shared do\n  use Phoenix.Component\n  embed_templates \"shared/*\"\n" +
                "  def badge(assigns), do: assigns\nend\n",
        )
        demoFile("lib/badge.ex", "defmodule Badge do\n  def badge(assigns), do: assigns\nend\n")
        held(demoFile("lib/outer.ex", "Code.require_file(\"shared.exs\", __DIR__)\n\ndefmodule Outer do\nend\n"))
        caretIn("lib/shared/page.html.heex", "{ba<caret>dge(")

        assertEquals("shared.exs:4", goTo())
    }

    /** Elixir keeps the last module of the name. */
    fun testQuickDocumentationOfALocalCallIsTheLastDefinitionOfTheModules() {
        demo() ?: return
        demoFile("lib/bare.eex", "<%= fmt(1) %>")
        val owner = listOf("Earlier", "Later").joinToString("\n") { doc ->
            "defmodule Bare do\n  require EEx\n  ${functionFrom("Path.expand(\"bare.eex\", __DIR__)")}\n" +
                "  @doc \"$doc\"\n  def fmt(item), do: item\nend\n"
        }
        held(demoFile("lib/bare.ex", owner))
        caretIn("lib/bare.eex", "f<caret>mt(1)")
        val documentation = myFixture.quickDocumentationAtCaret(project).orEmpty()

        assertEquals(
            documentation,
            listOf(false, true, false),
            listOf("Earlier", "Later", PLAIN_LINE).map { it in documentation },
        )
    }

    fun testAnAliasIsTheOneAboveFunctionFromFile() = assertRepoAboveTheCompilingCall(Form.FUNCTION_FROM_FILE)

    fun testAnAliasIsTheOneAboveEmbedTemplates() = assertRepoAboveTheCompilingCall(Form.EMBEDDED)

    fun testATemplateTwoCallsInOneEnvCompileIsReadInIt() = assertReadInTheEnvOfTwoCalls("", "")

    fun testATemplateTwoCallsBelowTheSameImportCompileIsReadInTheirEnv() =
        assertReadInTheEnvOfTwoCalls("import Formats", "import Formats")

    /** Repeating the first `import` puts it before the other. */
    fun testATemplateTwoCallsBelowTheSameImportsInAnotherOrderCompileIsReadInTheirEnv() =
        assertReadInTheEnvOfTwoCalls("import Formats\n  import Helpers", "import Formats")

    fun testATemplateTwoCallsBelowUsesThatWriteTheSameImportCompileIsReadInTheirEnv() =
        assertReadInTheEnvOfTwoCalls("use Importing", "use Importing")

    /** Only `use Phoenix.Component`'s call changes a name in the owner. */
    fun testACallAfterASlotInATemplateAUseThatRepeatsAnImportCompilesGoesToTheImportedFunction() {
        demo() ?: return
        demoFile(
            "lib/pages.ex",
            "defmodule Pages do\n  defmacro __using__(_) do\n    quote do\n      import Helping\n      embed_templates \"page/*\"\n" +
                "    end\n  end\nend\n",
        )
        assertAssistAfterASlot("use Pages")
    }

    fun testACallAfterASlotInAnUnsavedTemplateGoesToTheImportedFunction() {
        demo() ?: return
        assertAssistAfterASlot("embed_templates \"page/*\"") { insertUnsaved(psi(Form.EMBEDDED.template), "<p></p>") }
    }

    fun testAnAliasAfterAMacroTheOwnerRequiresIsTheMacros() = assertSecondRepo("<% Helpers.install_alias() %>")

    /** The macro's output calls `repo()`, which only code in a function may, and a template is compiled in one. */
    fun testAnAliasAfterAMacroThatCallsTheOwnersFunctionIsTheMacros() = assertSecondRepo("<% Helpers.install_with(repo()) %>")

    fun testRenameAndFindUsagesOfALocalFunctionStartInATemplate() =
        assertRenamesAndFinds("{f<caret>mt(item)}", after = FMT, definedIn = Form.EMBEDDED.owner)

    fun testRenameAndFindUsagesOfAnImportedFunctionStartInATemplate() =
        assertRenamesAndFinds("{f<caret>mt(item)}", names = "import Formats", definedIn = FORMATS)

    fun testRenameAndFindUsagesOfARemoteFunctionStartInATemplate() =
        assertRenamesAndFinds("{Formats.f<caret>mt(item)}", definedIn = FORMATS)

    /** `max` as the owner's `import`s leave it: `P3`'s, `Kernel`'s being excepted. */
    fun testCompletionOffersTheImportedNameAndNotTheExceptedKernelOne() {
        demo() ?: return
        demoFile("lib/p3.ex", "defmodule P3 do\n  def max(a, b), do: {a, b}\nend\n")
        page("<p>{ma}</p>", "import Kernel, except: [max: 2]\n  import P3")
        caretIn(Form.EMBEDDED.template, "{ma<caret>}")

        assertEquals(listOf("in scope p3.ex:2"), offered("max"))
    }

    fun testCompletionReadsTheTemplatesTextAndNotAnEarlierCompletions() = assertOffersSecondRepo(afterAnother = true)

    fun testCompletionAfterAMacroTheOwnerRequiresOffersTheMacrosAlias() = assertOffersSecondRepo(afterAnother = false)

    /** Reading a template's text again for each name in it would make highlighting it quadratic. */
    fun testTheQualifiedCallsInATemplateReadItsTextOnce() {
        demo() ?: return
        repos().forEach(::held)
        page("<%= Repo.all() %><%= Other.all() %>", "alias First.Repo\n  alias Second.Repo, as: Other")
        val template = psi(Form.EMBEDDED.template).viewProvider.getPsi(ElixirLanguage)!!
        val uses = listOf("Repo.all()", "Other.all()").map { ExpanderSourceRows.use(template, it, it) }
        read { ExpanderWarmUp.getInstance(project).ownerHeld(template) }
        LoweringCounters.reset()
        LoweringCounters.counting = true
        try {
            uses.forEach { use -> read { ExpanderSource.candidates(use, incompleteCode = false) } }
        } finally {
            LoweringCounters.counting = false
        }

        assertEquals(1L, LoweringCounters.tokenizations.sum())
    }

    /** `Application` in the generated project's own `home.html.heex`, which `PageHTML` embeds. */
    fun testQuickDocumentationOfAQualifiedCallInAGeneratedTemplateIsConfirmed() {
        demo() ?: return
        held(psi("lib/demo_web/controllers/page_html.ex"))
        caretIn("lib/demo_web/controllers/page_html/home.html.heex", "v{Application.sp<caret>ec(:phoenix")
        val documentation = myFixture.quickDocumentationAtCaret(project).orEmpty()

        assertTrue(documentation, "spec" in documentation)
        assertFalse(documentation, PLAIN_LINE in documentation)
    }

    fun testALiveViewsOwnTemplateIsReadInIt() = assertReadInTheLiveView("", "")

    /** A file that holds more than modules is run in another way. */
    fun testALiveViewsOwnTemplateIsReadInItWhereItsFileHoldsMore() = assertReadInTheLiveView("require Logger\n\n", "")

    fun testANestedLiveViewsOwnTemplateIsReadInIt() = assertReadInTheLiveView("defmodule Around do\n", "end\n")

    /** One `use` writes both the `import` and the call that compiles the template. */
    fun testACallInATemplateAUseCompilesGoesToTheFunctionTheUseImports() {
        demo() ?: return
        held(demoFile("lib/helping.ex", "defmodule Helping do\n  def assist, do: 1\nend\n"))
        demoFile("lib/other.ex", "defmodule Other do\n  def assist, do: 1\nend\n")
        demoFile(
            "lib/pages.ex",
            "defmodule Pages do\n  defmacro __using__(_) do\n    quote do\n      use Phoenix.Component\n      import Helping\n" +
                "      embed_templates \"page/*\"\n    end\n  end\nend\n",
        )
        demoFile(Form.EMBEDDED.template, "<p>{assist()}</p>")
        held(demoFile(Form.EMBEDDED.owner, "defmodule Page do\n  use Pages\nend\n"))

        assertEquals("helping.ex:2", goToIn(Form.EMBEDDED, "{as<caret>sist()"))
    }

    fun testAnUndefinedModuleIsReportedAndAnAliasedOneIsNot() {
        demo() ?: return
        repos()
        page("<p>{Missing.f()}{Short.all()}</p>", "alias First.Repo, as: Short")
        myFixture.configureFromExistingVirtualFile(file(Form.EMBEDDED.template))

        assertEquals(listOf("Missing"), unresolvedModules())
    }

    /** Each template's unsaved text, which names a module, is indexed while the expander reads the index. */
    fun testARenameThatEditsTwoTemplatesEnds() {
        demo() ?: return
        renamedInTwoTemplates()

        assertEquals(
            listOf("<p>{String.trim(shown(1))}</p>", "<p>{String.trim(shown(2))}</p>"),
            listOf(Form.EMBEDDED.template, OTHER_TEMPLATE).map { psi(it).text.trim() },
        )
    }

    fun testARenameDecompilesNothingToFollowAUse() {
        demo() ?: return

        assertEquals(emptyList<String>(), decompiles(Using::class.java) { renamedInTwoTemplates() }.map { it.name })
    }

    fun testIndexingATemplateRunsNothing() = assertIndexingRunsNothing(ConfigIndexing.NAME, "<%= String.trim(\"a\") %>")

    fun testIndexingATemplateThatHoldsATemplateSigilRunsNothing() =
        assertIndexingRunsNothing(TemplateSpellings.NAME, "<%= ~H\"<p>{String.trim(@a)}</p>\" %>")

    fun testACallAfterTheTemplatesOwnImportAnswersFromTheIndex() = assertHelpFromTheIndex("<% import Other %>")

    fun testACallAfterTheTemplatesOwnUseAnswersFromTheIndex() = assertHelpFromTheIndex("<% use Other %>")

    fun testAnAliasAfterTheTemplatesOwnAliasIsTheTemplates() = assertSecondRepo("<% alias Second.Repo %>")

    /** The run read the template as it was saved. */
    fun testAnAliasAfterTheTemplatesOwnUnsavedAliasIsTheTemplates() {
        demo() ?: return
        repos().forEach(::held)

        assertInEachForm("second.ex:2") { form ->
            page("<%= Repo.all() %>", "alias First.Repo", form)
            // Opening a file in the fixture writes its saved text over an unsaved one.
            caretIn(form.template, "<%= Repo.a<caret>ll()")
            insertUnsaved(psi(form.template), "<% alias Second.Repo %>")
            goTo()
        }
    }

    fun testAMacroOfAModuleOnlyTheTemplateRequiresInUnsavedTextIsValid() {
        demo() ?: return
        held(demoFile(HELPERS, HELPERS_TEXT))

        assertInEachForm(listOf(Applicability.VALID)) { form ->
            page("<%= Helpers.same(1) %>", "", form)
            insertUnsaved(psi(form.template), "<% require Helpers %>")
            foundAtMacro(form).map { it.candidate.applicability }
        }
    }

    fun testAMacroOfAModuleOnlyTheTemplateRequiresIsValid() = assertMacroIsValid("", "<% require Helpers %>")

    fun testAMacroOfAModuleTheOwnerRequiresIsValid() = assertMacroIsValid("require Helpers", "")

    fun testATemplateTwoCallsInOtherEnvsCompileAnswersFromTheIndex() =
        assertFmt("bare.ex:3\nformats.ex:2") { "alias A.B\n  ${functionFrom(it)}\n  alias C.B\n  ${functionFrom(it)}" }

    /** The template runs with none of the module's names. */
    fun testAnEvaluatedTemplateAnswersFromTheIndex() = assertFmt("bare.ex:3\nformats.ex:2") { "EEx.eval_file($it)" }

    /** A macro's call holds the one that reads the template. */
    fun testATemplateEvaluatedInAnAttributeAnswersFromTheIndex() =
        assertFmt("bare.ex:3\nformats.ex:2") { "@page EEx.eval_file($it)" }

    fun testATemplatePipedToItsEvaluationAnswersFromTheIndex() =
        assertFmt("bare.ex:3\nformats.ex:2") { "$it |> EEx.eval_file()" }

    /** The module's own code reads the file, and which call compiles what it read isn't known. */
    fun testATemplateReadIntoAnAttributeAnswersFromTheIndex() =
        assertFmt("bare.ex:3\nformats.ex:2") { "@text File.read!($it)\n  EEx.function_from_string(:def, :page, @text)" }

    fun testAnEvaluatedTemplateWhoseTextAMacroReadsAnswersFromTheIndex() = assertEvaluatedTextAnswersFromTheIndex("read")

    fun testAnEvaluatedTemplateWhoseTextAMacrosOutputReadsAnswersFromTheIndex() = assertEvaluatedTextAnswersFromTheIndex("reading")

    fun testAnAliasInATemplateWhoseTextAMacroReadsIsTheTemplates() = assertAliasInTextIsTheTemplates("read")

    fun testAnAliasInATemplateWhoseTextAMacrosOutputReadsIsTheTemplates() = assertAliasInTextIsTheTemplates("reading")

    /** Its output reads the file in one statement and compiles the text in another. */
    fun testATemplateEmbedTemplateCompilesIsReadInIt() =
        assertFmt("bare.ex:3") { "import Mix.Generator\n  embed_template(:page, from_file: $it)" }

    fun testATemplateCompiledInAForIsReadInIt() = assertFmt("bare.ex:3") { "for _ <- [1], do: ${functionFrom(it)}" }

    fun testATemplateCompiledInAFunctionGivenToEnumIsReadInIt() =
        assertFmt("bare.ex:3") { "Enum.each([1], fn _ -> ${functionFrom(it)} end)" }

    fun testATemplateTwoModulesCompileAnswersFromTheIndex() {
        demo() ?: return
        demoFile("lib/page/page.html.heex", "<p>{fmt(1)}</p>")
        for (name in listOf("One", "Two")) {
            held(
                demoFile(
                    "lib/${name.lowercase()}.ex",
                    "defmodule $name do\n  use Phoenix.Component\n  embed_templates \"page/*\"\n  def fmt(item), do: item\nend\n",
                )
            )
        }

        assertEquals("one.ex:4\ntwo.ex:4", goToIn(Form.EMBEDDED, "{f<caret>mt(1)"))
    }

    fun testATemplateAModuleOfAnotherFileOnlyReadsIsReadInItsOwn() {
        demo() ?: return
        page("<p>{fmt(1)}</p>", after = FMT)
        held(demoFile("lib/assets.ex", DIGEST_OF_PAGE))

        assertEquals("page.ex:7", goToIn(Form.EMBEDDED, "{f<caret>mt(1)"))
    }

    fun testATemplateAnotherModuleOfTheFileOnlyReadsIsReadInItsOwn() {
        demo() ?: return
        demoFile(Form.EMBEDDED.template, "<p>{fmt(1)}</p>")
        held(demoFile(Form.EMBEDDED.owner, Form.EMBEDDED.ownerText("", "", FMT) + DIGEST_OF_PAGE))

        assertEquals("page.ex:7", goToIn(Form.EMBEDDED, "{f<caret>mt(1)"))
    }

    fun testATemplateAModulesFirstDefinitionCompilesIsReadInIt() =
        assertFmt("bare.ex:3") { "${functionFrom(it)}\nend\n\ndefmodule Bare do\n  def fmt(item), do: {item}" }

    fun testATemplateAModulesLastDefinitionCompilesIsReadInIt() =
        assertFmt("bare.ex:8") { "end\n\ndefmodule Bare do\n  require EEx\n  def fmt(item), do: {item}\n  ${functionFrom(it)}" }

    fun testATemplateOnlyAModulesFirstDefinitionReadsHasItsAliases() {
        demo() ?: return
        repos().forEach(::held)
        demoFile("lib/bare.eex", "<%= Repo.all() %>")
        held(
            demoFile(
                "lib/bare.ex",
                "defmodule Bare do\n  alias First.Repo\n  @digest File.read!(Path.expand(\"bare.eex\", __DIR__))\nend\n\n" +
                    "defmodule Bare do\n  alias Second.Repo\nend\n",
            )
        )
        caretIn("lib/bare.eex", "Repo.a<caret>ll()")

        assertEquals("first.ex:2", goTo())
    }

    fun testRenameInATemplateAModulesFirstDefinitionCompilesRenamesItsFunction() {
        demo() ?: return
        demoFile("lib/bare.eex", "<%= fmt(1) %>")
        val compiled = functionFrom("Path.expand(\"bare.eex\", __DIR__)")
        val bare = demoFile(
            "lib/bare.ex",
            "defmodule Bare do\n  require EEx\n  def fmt(item), do: item\n  $compiled\nend\n\n" +
                "defmodule Bare do\n  def other(item), do: {item}\nend\n",
        )
        val expected = bare.text.replace("fmt", "shown")
        held(bare)
        caretIn("lib/bare.eex", "f<caret>mt(1)")

        myFixture.renameTargetAtCaret("shown")

        assertEquals("<%= shown(1) %>\n$expected", psi("lib/bare.eex").text + psi("lib/bare.ex").text)
    }

    /** `Mailer` is `Demo.Mailer` as the owner's `alias` has it, whose setting is in `config.exs`. */
    fun testAConfigKeyNamedThroughTheOwnersAliasGoesToItsSetting() = assertGoesToTheMailersSetting("")

    fun testAConfigKeyNamedThroughTheOwnersAliasAfterAQualifiedCallGoesToItsSetting() =
        assertGoesToTheMailersSetting("{Integer.to_string(@n)}")

    fun testAConfigKeyAfterTheTemplatesOwnAliasGoesToItsSetting() {
        demo() ?: return
        page("<% alias Second.Repo %>{Application.get_env(:demo, :generators)}")

        assertEquals("config.exs:25", goToIn(Form.EMBEDDED, "(:demo, :gene<caret>rators)"))
    }

    fun testAConfigKeyAfterAMacroThatAliasesItGoesToItsSetting() =
        assertMailersSetting(expected = true, "alias Second.Repo, as: Mailer", "name(Demo.Mailer, 1)")

    /** The call is of `name/2`, which aliases `Second.Repo` as `Mailer`. */
    fun testAConfigKeyAfterAMacroCalledWithASplicedListIsNotReadAboveTheCall() =
        assertMailersSetting(expected = false, "alias Demo.Mailer", "name(unquote_splicing([Second.Repo, 1]))")

    /** Written, the call has the one argument of `name/1`, which aliases nothing, but it is of `name/2`. */
    fun testAConfigKeyAfterAMacroCalledWithASplicedListIsNotReadAsAfterTheMacroOfTheArgumentsWritten() =
        assertMailersSetting(
            expected = false,
            "alias Demo.Mailer",
            "name(unquote_splicing([Second.Repo, 1]))",
            alsoNamed = "defmacro name(_), do: nil",
        )

    fun testAConfigKeyAfterAMacroCalledWithASpliceOfAListNotWrittenOutIsNotReadAboveTheCall() =
        assertMailersSetting(
            expected = false,
            "alias Demo.Mailer\n  rest = [Second.Repo, 1]",
            "name(unquote_splicing(rest))",
        )

    /** The `~H` is at the offsets in the template that the call that compiles it is at in the owner. */
    fun testACallInATildeHInATemplateFileAnswersFromTheIndex() {
        demo() ?: return
        formats()
        val compiling = "embed_templates \"page/*\""
        val owner = "defmodule Page do\n  use Phoenix.Component\n  $compiling\n  def fmt(item), do: item\nend\n"
        val written = "~H\"${"{fmt(1)}".padEnd(compiling.length - 4)}\""
        demoFile(Form.EMBEDDED.template, "${"x".repeat(owner.indexOf(compiling) - 1)}{$written}")
        held(demoFile(Form.EMBEDDED.owner, owner))
        val template = psi(Form.EMBEDDED.template).viewProvider.getPsi(ElixirLanguage)
        val sigil = PsiTreeUtil.findChildOfType(template, Sigil::class.java)!!
        val call = InjectedLanguageManager.getInstance(project).getInjectedPsiFiles(sigil).orEmpty()
            .mapNotNull { it.first.containingFile.viewProvider.getPsi(ElixirLanguage) }
            .flatMap { PsiTreeUtil.collectElementsOfType(it, Call::class.java) }
            .first { it.text == "fmt(1)" }
        val resolved = read {
            (call.reference as PsiPolyVariantReference).multiResolve(false).map { locationOf(it.element!!) }.sorted()
        }

        assertEquals(listOf("formats.ex:2", "page.ex:4"), resolved)
    }

    /** [index] reads [text], an edited template whose owner, edited too, isn't held. */
    private fun assertIndexingRunsNothing(index: ID<*, *>, text: String) {
        demo() ?: return
        val template = demoFile("lib/bare.eex", text)
        val owner = demoFile(
            "lib/bare.ex",
            "defmodule Bare do\n  require EEx\n  ${functionFrom("Path.expand(\"bare.eex\", __DIR__)")}\nend\n",
        )
        held(owner)
        insertALineAbove(owner)
        insertALineAbove(template, committed = false)

        val runs = ProjectModules.getInstance(project).runs { FileBasedIndex.getInstance().getAllKeys(index, project) }.second

        assertEquals(emptyList<String>(), runs)
    }

    /** `fmt/1`, which two templates with unsaved text call, renamed to `shown`. */
    private fun renamedInTwoTemplates() {
        demoFile(OTHER_TEMPLATE, "<p>{String.trim(fmt(2))}</p>")
        page("<p>{String.trim(fmt(1))}</p>", after = FMT)
        caretIn(Form.EMBEDDED.owner, "def f<caret>mt(")
        assertEnds {
            listOf(Form.EMBEDDED.owner, Form.EMBEDDED.template, OTHER_TEMPLATE).forEach { insertALineAbove(psi(it)) }
            myFixture.renameTargetAtCaret("shown")
        }
    }

    /** [block] ends by itself. Past the limit the expander's threads are interrupted, as only that ends a hang in the index. */
    private fun assertEnds(block: () -> Unit) {
        val stuck = AtomicBoolean()
        val limit = AppExecutorUtil.getAppScheduledExecutorService().scheduleWithFixedDelay({
            stuck.set(true)
            Thread.getAllStackTraces().keys.filter { it.name.startsWith(ExpanderThreads.THREAD_NAME) }.forEach(Thread::interrupt)
        }, 180, 1, TimeUnit.SECONDS)
        try {
            block()
        } finally {
            limit.cancel(false)
            assertFalse("still waiting after 3 minutes", stuck.get())
        }
    }

    /**
     * `fmt(1)`, in the template that [compiling], given its path, compiles in `Bare`, goes to [expected]: `Bare`'s `fmt/1` is
     * `bare.ex:3`, and `formats.ex:2` is another module's. [texts] is `Texts`' file, where [compiling] calls it.
     */
    private fun assertFmt(expected: String, texts: String? = null, compiling: (String) -> String) {
        demo() ?: return
        formats()
        texts?.let { demoFile(TEXTS, it) }
        demoFile("lib/bare.eex", "<%= fmt(1) %>")
        val compiled = compiling("Path.expand(\"bare.eex\", __DIR__)")
        held(demoFile("lib/bare.ex", "defmodule Bare do\n  require EEx\n  def fmt(item), do: item\n  $compiled\nend\n"))
        caretIn("lib/bare.eex", "f<caret>mt(1)")

        assertEquals(expected, goTo())
    }

    /** The text that `Texts`' macro [reads] gives runs with none of the module's names. */
    private fun assertEvaluatedTextAnswersFromTheIndex(reads: String) =
        assertFmt("bare.ex:3\nformats.ex:2", TEXTS_TEXT) {
            "require Texts\n  @text Texts.$reads(\"bare.eex\")\n  @page EEx.eval_string(@text)"
        }

    /** The template's own `alias` is in the text that `Texts`' macro [reads] gives, and not in the macro's expansion. */
    private fun assertAliasInTextIsTheTemplates(reads: String) {
        demo() ?: return
        repos().forEach(::held)
        demoFile(TEXTS, TEXTS_TEXT)
        demoFile("lib/bare.eex", "<% alias Second.Repo %><%= Repo.all() %>")
        val compiling = "EEx.function_from_string(:def, :page, Texts.$reads(\"bare.eex\"))"
        held(demoFile("lib/bare.ex", "defmodule Bare do\n  require EEx\n  require Texts\n  alias First.Repo\n  $compiling\nend\n"))
        caretIn("lib/bare.eex", "Repo.a<caret>ll()")

        assertEquals("second.ex:2", goTo())
    }

    /**
     * In the template that [compiling] compiles, once [edit] is made, `assist()` goes only to the function the owner
     * imports. It is after `render_slot(@x)`, which the expander can't expand, so it is certain only where nothing says that
     * call changes a name.
     */
    private fun assertAssistAfterASlot(compiling: String, edit: () -> Unit = {}) {
        held(demoFile("lib/helping.ex", "defmodule Helping do\n  def assist, do: 1\nend\n"))
        demoFile("lib/other.ex", "defmodule Other do\n  def assist, do: 1\nend\n")
        demoFile(Form.EMBEDDED.template, "{render_slot(@x)}<p>{assist()}</p>")
        held(demoFile(Form.EMBEDDED.owner, "defmodule Page do\n  use Phoenix.Component\n  import Helping\n  $compiling\nend\n"))
        caretIn(Form.EMBEDDED.template, "{as<caret>sist()")
        edit()

        assertEquals("helping.ex:2", goTo())
    }

    private fun assertGoesToTheMailersSetting(before: String) {
        demo() ?: return
        page("<p>$before{Application.get_env(:demo, Mailer)}</p>", "alias Demo.Mailer")

        assertContainsElements(goToIn(Form.EMBEDDED, "(:demo, Mai<caret>ler)").lines(), "config.exs:50")
    }

    /**
     * Whether the config key `Mailer` goes to `Demo.Mailer`'s setting after [call], in a template that a macro compiles into
     * a function it quotes, below [names]. `name/2` is a macro that aliases the module it is given as `Mailer`, in a module
     * that also has [alsoNamed].
     */
    private fun assertMailersSetting(expected: Boolean, names: String, call: String, alsoNamed: String = "") {
        demo() ?: return
        repos()
        demoFile(
            "lib/naming.ex",
            "defmodule Naming do\n  defmacro name(module, _), do: quote(do: alias(unquote(module), as: Mailer))\n" +
                "  $alsoNamed\nend\n",
        )
        demoFile(
            "lib/compiling.ex",
            "defmodule Compiling do\n  defmacro __using__(_) do\n" +
                "    compiled = EEx.compile_file(Path.join(__DIR__, \"read.eex\"))\n" +
                "    quote(do: def(page(_), do: unquote(compiled)))\n  end\nend\n",
        )
        demoFile("lib/read.eex", "<% $call %><%= Application.get_env(:demo, Mailer) %>")
        held(demoFile("lib/read.ex", "defmodule Read do\n  import Naming\n  $names\n  use Compiling\nend\n"))
        caretIn("lib/read.eex", "(:demo, Mai<caret>ler)")
        val landed = goTo()

        assertEquals(landed, expected, "config.exs:50" in landed.lines())
    }

    /** In the env above the call that compiles the template, `Repo` is `First.Repo`, and the `alias` below it is of another. */
    private fun assertRepoAboveTheCompilingCall(form: Form) {
        demo() ?: return
        repos().forEach(::held)
        page("<%= Repo.all() %>", "alias First.Repo", form, after = "alias Second.Repo")

        assertEquals("first.ex:2", goToIn(form, "Repo.a<caret>ll()"))
    }

    /**
     * In a template that a call below [first] and another below [second] compile, `Repo` is the `First.Repo` of both, and
     * the `alias` below them is of another.
     */
    private fun assertReadInTheEnvOfTwoCalls(first: String, second: String) {
        demo() ?: return
        repos().forEach(::held)
        formats()
        demoFile(HELPERS, HELPERS_TEXT)
        demoFile("lib/importing.ex", "defmodule Importing do\n  defmacro __using__(_), do: quote(do: import(Formats))\nend\n")
        val after = "$second\n  $ANOTHER_FUNCTION_FROM_FILE\n  alias Second.Repo"
        page("<%= Repo.all() %>", "alias First.Repo\n  $first", Form.FUNCTION_FROM_FILE, after = after)

        assertEquals("first.ex:2", goToIn(Form.FUNCTION_FROM_FILE, "Repo.a<caret>ll()"))
    }

    /** After [before], in a template of an owner with `alias First.Repo`, `Repo.all()` goes to `Second.Repo`'s alone. */
    private fun assertSecondRepo(before: String) {
        demo() ?: return
        repos().forEach(::held)
        demoFile(HELPERS, HELPERS_TEXT)

        assertInEachForm("second.ex:2") { form ->
            page("$before<%= Repo.all() %>", "alias First.Repo", form, "require Helpers", "def repo, do: 1")
            goToIn(form, "<%= Repo.a<caret>ll()")
        }
    }

    private fun assertOffersSecondRepo(afterAnother: Boolean) =
        assertOffersSecondRepo(Form.EMBEDDED.template, afterAnother) { page(it, "alias First.Repo", requires = "require Helpers") }

    private fun assertHelpFromTheIndex(directive: String) {
        demo() ?: return
        demoFile("lib/helping.ex", "defmodule Helping do\n  def assist, do: 1\nend\n")
        demoFile(
            "lib/other.ex",
            "defmodule Other do\n  defmacro __using__(_), do: quote(do: import(Other))\n  def assist, do: 1\nend\n",
        )

        assertInEachForm("helping.ex:2\nother.ex:3") { form ->
            page("$directive<%= assist() %>", "import Helping", form)
            goToIn(form, "<%= as<caret>sist()")
        }
    }

    /** `Helpers.same(1)`, after [before] in a template of an owner with [requires], is a macro's call that compiles. */
    private fun assertMacroIsValid(requires: String, before: String) {
        demo() ?: return
        held(demoFile(HELPERS, HELPERS_TEXT))

        assertInEachForm(listOf(Applicability.VALID)) { form ->
            page("$before<%= Helpers.same(1) %>", "", form, requires)
            foundAtMacro(form).map { it.candidate.applicability }
        }
    }

    /** [ask]'s answer is [expected] whichever way the owner compiles the template. */
    private fun <T> assertInEachForm(expected: T, ask: (Form) -> T) =
        assertEquals(Form.entries.associateWith { expected }.toString(), Form.entries.associateWith(ask).toString())

    /** At [marked] in a template, Find Usages lists the one use of `fmt/1`, and Rename changes it and its definition. */
    private fun assertRenamesAndFinds(marked: String, names: String = "", after: String = "", definedIn: String) {
        demo() ?: return
        if (definedIn == FORMATS) held(formats())
        page("<li :for={item <- @items}>$marked</li>".replace("<caret>", ""), names, after = after)
        caretIn(Form.EMBEDDED.template, marked)

        assertEquals(listOf("page.html.heex:1"), myFixture.usages().map(::lineOfUsage))

        myFixture.renameTargetAtCaret("shown")

        val texts = setOf(Form.EMBEDDED.template, definedIn).joinToString("\n") { psi(it).text }
        assertEquals(texts, 0, Regex("\\bfmt\\b").findAll(texts).count())
        assertEquals(texts, 2, Regex("\\bshown\\(item\\)").findAll(texts).count())
    }

    /** `lib/show_live.ex`'s `ShowLive`, between [before] and [after], has no `render/1`: its template is `show_live.html.heex`. */
    private fun assertReadInTheLiveView(before: String, after: String) {
        demo() ?: return
        repos().forEach(::held)
        formats()
        demoFile("lib/show_live.html.heex", "<p>{fmt(1)}{Repo.all()}</p>")
        val owner = demoFile(
            "lib/show_live.ex",
            "${before}defmodule ShowLive do\n  use DemoWeb, :live_view\n  alias Second.Repo\n  def fmt(item), do: item\nend\n$after",
        )
        held(owner)
        val landed = listOf("{f<caret>mt(1)", "{Repo.a<caret>ll()").map { marked ->
            caretIn("lib/show_live.html.heex", marked)
            goTo()
        }

        assertEquals(listOf(lineOfFmt(owner), "second.ex:2"), landed)
    }

    /** [template] in the template [form]'s module compiles below [names] and [requires] and above [after], the module held. */
    private fun page(
        template: String,
        names: String = "",
        form: Form = Form.EMBEDDED,
        requires: String = "",
        after: String = "",
    ) {
        demoFile(form.template, template)
        held(demoFile(form.owner, form.ownerText(names, requires, after)))
    }

    private fun goToIn(form: Form, marked: String): String {
        caretIn(form.template, marked)

        return goTo()
    }

    /** Where Go to Declaration at the caret lands: each target as `file:line`, sorted. */
    private fun goTo(): String {
        withWarmUpsInTheBackground { destinationsAtCaret(::locationOf) }

        return destinationsAtCaret(::locationOf)
    }

    private fun functionFrom(path: String): String = "EEx.function_from_file(:def, :page, $path)"

    /** What `Helpers.same(1)` in [form]'s template resolves to on this thread. */
    private fun foundAtMacro(form: Form): List<Found> {
        val template = psi(form.template).viewProvider.getPsi(ElixirLanguage)!!
        val use = ExpanderSourceRows.use(template, "Helpers.same(1)", "Helpers.same(1)")

        return read { ExpanderSource.candidates(use, incompleteCode = false) }
    }

    private fun insertALineAbove(file: PsiFile, committed: Boolean = true) = insertUnsaved(file, "\n", committed)

    /** Writes [text] at the start of [file], left unsaved. */
    private fun insertUnsaved(file: PsiFile, text: String, committed: Boolean = true) {
        val document: Document = FileDocumentManager.getInstance().getDocument(file.virtualFile)!!
        WriteCommandAction.runWriteCommandAction(project) {
            document.insertString(0, text)
            if (committed) PsiDocumentManager.getInstance(project).commitDocument(document)
        }
    }

    private companion object {
        const val FMT = "def fmt(item), do: item"
        const val OTHER_TEMPLATE = "lib/page/other.html.heex"

        /** A module that reads the text of [Form.EMBEDDED]'s template and compiles none of it. */
        const val DIGEST_OF_PAGE =
            "defmodule Assets do\n  @digest File.read!(Path.expand(\"page/page.html.heex\", __DIR__))\n  $FMT\nend\n"
        const val TEXTS = "lib/texts.ex"
        const val TEXTS_TEXT = "defmodule Texts do\n  defmacro read(name), do: File.read!(Path.join(__DIR__, name))\n" +
            "  defmacro reading(name), do: quote(do: File.read!(Path.join(__DIR__, unquote(name))))\nend\n"
        const val ANOTHER_FUNCTION_FROM_FILE = "EEx.function_from_file(:def, :another, Path.expand(\"read.eex\", __DIR__))"
    }
}
