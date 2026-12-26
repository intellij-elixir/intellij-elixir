package org.elixir_lang.expander

import com.intellij.injected.editor.EditorWindow
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.modcommand.ActionContext
import com.intellij.openapi.Disposable
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.impl.source.tree.injected.InjectedLanguageEditorUtil
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl
import com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl.SelectionAndCaretMarkupApplyPolicy.UPDATE_DOCUMENT_AND_LEAVE_IT_DIRTY
import org.elixir_lang.code_insight.completion.INDEX_ONLY
import org.elixir_lang.code_insight.completion.shownLookup
import org.elixir_lang.code_insight.completionAttemptAtCaret
import org.elixir_lang.code_insight.gtduNavigationInInjectionAtCaret
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.location
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.Applicability
import org.elixir_lang.declaration.DefinedStruct
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.QualifiedModule
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.enableHtmlInjection
import org.elixir_lang.declaration.underTheAssertionKey
import org.elixir_lang.documentation.PLAIN_LINE
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.ExpanderSourceRows.locationOf
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.injection.buildInjectedFragments
import org.elixir_lang.inspection.UnresolvableModuleQualifier
import org.elixir_lang.lowering.LoweringCounters
import org.elixir_lang.model.psi.config.KeyAtom
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.qualification.Qualified

/**
 * Elixir inside a `~H` answers from the run of the module that compiles it, at the sigil, with "Run the expander" on. The
 * hosts are the Phoenix project [PhoenixRouterFixture.demo]'s own; on a leg other than its lock's these tests assert
 * nothing.
 */
class TemplateSigilTest : LegSdkFixtureTestCase() {
    /** `hide`, called in a generated `~H`, is the function its module imports, not every function of that name. */
    fun testACallInAGeneratedTildeHGoesToTheImportedFunction() {
        demo() ?: return
        held(psi(CORE_COMPONENTS))
        caretIn(LAYOUTS, "phx-connected={hi<caret>de(\"#server-error\")")

        assertEquals(HIDE, goTo())
    }

    fun testQuickDocumentationOfACallInAGeneratedTildeHIsConfirmed() {
        demo() ?: return
        caretIn(CORE_COMPONENTS, ":if={msg = render_<caret>slot(@inner_block)")
        val documentation = inFragment().quickDocumentationAtCaret(project).orEmpty()

        assertTrue(documentation, "Renders a slot entry with the given optional" in documentation)
        assertFalse(documentation, PLAIN_LINE in documentation)
    }

    /** The variable a comprehension in a generated `~H` binds is no function. */
    fun testAVariableInAGeneratedTildeHIsNoFunction() {
        demo() ?: return
        caretIn(CORE_COMPONENTS, "      </label>\n      <.error :for={msg <- @errors}>{m<caret>sg}</.error>\n    </div>\n    \"\"\"\n  end\n\n  def input(%{type: \"textarea\"}")

        assertEquals("", goTo().lines().filterNot { it == "none" || it.startsWith("core_components.ex:") }.joinToString("\n"))
    }

    /** `@flash` in a `~H` is an assign, not a call of `flash/1`: only the `<.flash>` tags are uses. */
    fun testFindUsagesOfAComponentListsNoAssignOfItsName() {
        demo() ?: return
        caretIn(CORE_COMPONENTS, "def fla<caret>sh(assigns)")

        assertEquals(
            listOf(88, 89, 91, 104, 106, 119).map { "layouts.ex:$it" },
            myFixture.usages().map(::lineOfUsage).sortedBy { it.substringAfter(':').toInt() },
        )
    }

    /** `@title` in the `~H` of a module that defines `title/0` is an assign too. */
    fun testFindUsagesOfAFunctionListsNoAssignOfItsName() {
        demo() ?: return
        val file = host("<p>{@title}{title()}</p>", body = "def title, do: 1")
        caretIn(CALLER, "def ti<caret>tle,")

        assertEquals(listOf(file to TextRange.from(file.text.indexOf("title()"), 5)), myFixture.usages())
    }

    /** `@x` in a module that defines `x/0` reads an attribute, and calls nothing. */
    fun testFindUsagesOfAFunctionListsNoAttributeOfItsName() {
        enableExpander(myFixture.testRootDisposable)
        caller("defmodule A do\n  @x 1\n  def x, do: @x\n  def y, do: x()\nend\n")
        caretIn(CALLER, "def <caret>x,")

        assertEquals("caller.ex:4", myFixture.usages().joinToString("\n", transform = ::lineOfUsage))
    }

    fun testAnUndefinedModuleInATildeHIsReported() {
        demo() ?: return
        myFixture.enableInspections(UnresolvableModuleQualifier::class.java)
        myFixture.configureFromExistingVirtualFile(host("<p><%= Missing.f() %></p>").virtualFile)
        myFixture.buildInjectedFragments()

        assertEquals(
            listOf("Missing"),
            myFixture.doHighlighting().filter { it.inspectionToolId == "UnresolvableModuleQualifier" }.map { it.text },
        )
    }

    fun testCompletionInCurlyBracesOffersTheImportedFunctionInScopeOnce() = assertOffersHide("<p>{hid<caret>}</p>")

    fun testCompletionInATagOffersTheImportedFunctionInScopeOnce() = assertOffersHide("<p><%= hid<caret> %></p>")

    fun testCompletionAfterAQualifierInATildeHOffersItsFunctions() {
        demo() ?: return
        held(host("<p>{String.up}</p>"))
        caretIn(CALLER, "{String.up<caret>}")

        assertContainsElements(myFixture.shownLookup().items.map { it.lookupString }, "upcase")
    }

    /** `max` as the module's `import`s leave it: `P3`'s, `Kernel`'s being excepted. */
    fun testCompletionInATildeHOffersTheImportedNameAndNotTheExceptedKernelOne() {
        demo() ?: return
        demoFile("lib/p3.ex", "defmodule P3 do\n  def max(a, b), do: {a, b}\nend\n")
        held(host("<p>{ma}</p>", "import Kernel, except: [max: 2]\n  import P3"))
        caretIn(CALLER, "{ma<caret>}")

        assertEquals(listOf("in scope p3.ex:2"), offered("max"))
    }

    fun testRenameAndFindUsagesOfALocalFunctionStartInATildeH() =
        assertRenamesAndFinds("{f<caret>mt(item)}", body = "def fmt(item), do: item", definedIn = CALLER)

    fun testRenameAndFindUsagesOfAnImportedFunctionStartInATildeH() =
        assertRenamesAndFinds("{f<caret>mt(item)}", setup = "import Formats", definedIn = FORMATS)

    fun testRenameAndFindUsagesOfARemoteFunctionStartInATildeH() =
        assertRenamesAndFinds("{Formats.f<caret>mt(item)}", definedIn = FORMATS)

    /** A qualified call that aliases nothing leaves the template's names as they are, whatever the host's `use` aliased. */
    fun testAConfigKeyReadAfterAQualifiedCallGoesToItsSetting() = assertGoesToTheSetting("")

    fun testAConfigKeyReadAfterARequireAndAQualifiedCallGoesToItsSetting() = assertGoesToTheSetting("<% require Logger %>")

    /** `Repo` is what the `use` aliased it to, after the host's own `alias`. */
    fun testAnAliasInATildeHIsTheOneTheUseMadeLast() {
        demo() ?: return
        repos().forEach(::held)
        demoFile("lib/aliases.ex", "defmodule Aliases do\n  defmacro __using__(_) do\n    quote do\n      alias Second.Repo\n    end\n  end\nend\n")
        held(host("<p>{Repo.all()}</p>", "alias First.Repo\n  use Aliases"))
        caretIn(CALLER, "{Repo.a<caret>ll()}")

        assertEquals("second.ex:2", goTo())
    }

    /** An alias the template makes is its own, which the env at the sigil doesn't have. */
    fun testAnAliasAfterTheTemplatesOwnAliasIsTheTemplates() {
        demo() ?: return
        held(psi(CORE_COMPONENTS))
        held(host("<% alias DemoWeb.CoreComponents, as: C %><p>{C.hide(\"a\")}</p>"))
        caretIn(CALLER, "{C.hi<caret>de(")

        assertEquals(HIDE, goTo())
    }

    fun testACallAfterTheTemplatesOwnImportAnswersFromTheIndex() = assertHideFromTheIndex("<% import Other %>")

    fun testACallAfterTheTemplatesOwnUseAnswersFromTheIndex() = assertHideFromTheIndex("<% use Other %>")

    /** Any macro the template requires may expand to an `import`. */
    fun testACallAfterAMacroTheTemplateRequiresAnswersFromTheIndex() =
        assertHideFromTheIndex("<% require Other %><% Other.imports() %>")

    /** The env at the sigil doesn't say what a name the template aliased is, so a call on it may be any macro. */
    fun testACallAfterAMacroOfAModuleTheTemplateAliasedAnswersFromTheIndex() =
        assertHideFromTheIndex("<% require Other, as: O %><% O.imports() %>")

    fun testACallAfterAUseThroughTheTemplatesOwnAliasAnswersFromTheIndex() =
        assertHideFromTheIndex("<% alias Kernel, as: K %><% K.use Other %>")

    /** The host's `require` is all a call in the template needs to be a macro's, which may alias. */
    fun testAnAliasAfterAMacroTheHostRequiresIsTheMacros() = assertSecondRepo("require Helpers", "<% Helpers.install_alias() %>")

    fun testAnAliasAfterAMacroTheHostImportsIsTheMacros() = assertSecondRepo("import Helpers", "<% install_alias() %>")

    fun testAnAliasAfterAMacroPipedIntoIsTheMacros() = assertSecondRepo("require Helpers", "<% Second.Repo |> Helpers.install() %>")

    fun testAnAliasBeforeAMacroThatChangesNoneIsStillTheMacros() =
        assertSecondRepo("require Helpers", "<% Helpers.install_alias() %>{Helpers.same(1)}")

    /** `gettext`, expanded away from the run, stops, and says nothing of the alias before it. */
    fun testAnAliasAfterAMacroThatIsNotExpandedIsTheEarlierMacros() =
        assertSecondRepo("require Helpers", "<% Helpers.install_alias() %>{gettext(\"close\")}")

    /** A field of a variable, after an alias the template makes, brings in no name. */
    fun testACallAfterAFieldAndTheTemplatesOwnAliasGoesToTheImportedFunction() {
        demo() ?: return
        held(psi(CORE_COMPONENTS))
        held(host("<% alias A.B %>{user.name}{user.name.first}<p>{hide(\"a\")}</p>"))
        caretIn(CALLER, "{hi<caret>de(")

        assertEquals(HIDE, goTo())
    }

    /** A config read through an alias a macro in the template brings in is read. */
    fun testAConfigKeyReadThroughAMacrosAliasGoesToItsSetting() {
        demo() ?: return
        demoFile(HELPERS, HELPERS_TEXT)
        held(host("<% Application |> Helpers.install() %><p>{Repo.get_env(:demo, :generators)}</p>", "require Helpers"))
        caretIn(CALLER, "(:demo, :gene<caret>rators)")

        assertEquals("config.exs:25", goTo())
    }

    /** `late` can't be expanded, and makes `Repo` another module. */
    fun testAConfigKeyAfterAMacroThatIsNotExpandedIsUnknown() {
        demo() ?: return
        demoFile(HELPERS, HELPERS_TEXT)
        demoFile("lib/late.ex", LATE_TEXT)
        val file = host("<% Helpers.install_alias() %>{Repo}<% Late.late() %><p>{Repo}</p>", "require Helpers\n  require Late")
        held(file)

        assertEquals(listOf("Elixir.Second.Repo", null), listOf("{Repo}<%", "{Repo}</p>").map { read { KeyAtom.of(aliasAt(file, it)) } })
    }

    fun testAConfigReadThroughAnAtomAfterAMacroThatIsNotExpandedGoesToItsSetting() =
        assertGoesToTheSetting(
            NOT_EXPANDED,
            "{:application.get_env(:demo, :generators)}",
            "require Helpers\n  require Late",
            mapOf(HELPERS to HELPERS_TEXT, "lib/late.ex" to LATE_TEXT),
        )

    fun testAModuleKeyAfterAMacroThatIsNotExpandedIsTheHosts() {
        demo() ?: return
        demoFile(HELPERS, HELPERS_TEXT)
        demoFile("lib/late.ex", LATE_TEXT)
        val file = host("$NOT_EXPANDED<p>{__MODULE__}</p>", "require Helpers\n  require Late")
        held(file)
        val written = InjectedLanguageManager.getInstance(project).findInjectedElementAt(file, file.text.indexOf("__MODULE__"))

        assertEquals("Elixir.Host", read { KeyAtom.of(PsiTreeUtil.getParentOfType(written, Call::class.java)!!) })
    }

    fun testAConfigReadThroughAnAtomInAModuleTheTemplateDefinesGoesToItsSetting() =
        assertGoesToTheSetting("", "<% defmodule Inner do def f, do: :application.get_env(:demo, :generators) end %>")

    fun testACallAfterAMacroOfTheHostsOwnAnswersFromTheIndex() =
        assertHideFromTheIndex("<% own_imports() %>", setup = "defmacrop own_imports, do: quote(do: import(Other))")

    fun testACallAfterAnImportByAMacroTheHostRequiresAnswersFromTheIndex() =
        assertHideFromTheIndex("<% Other.imports() %>", setup = "require Other")

    /** A macro that leaves the names as they are, or a function of a module the host requires, changes no answer after it. */
    fun testACallAfterAMacroOrFunctionThatBringsInNothingGoesToTheImportedFunction() {
        demo() ?: return
        held(psi(CORE_COMPONENTS))
        repos()
        demoFile(HELPERS, HELPERS_TEXT)
        val before = "{render_slot(@inner_block)}{render_slot(@inner_block, @x)}{gettext(\"close\")}{Helpers.none()}{Helpers.same(@x)}"
        held(host("$before<p>{hide(\"a\")}{Repo.all()}</p>", "alias First.Repo\n  require Helpers"))
        val landed = listOf("{hi<caret>de(", "{Repo.a<caret>ll()}").map { marked ->
            caretIn(CALLER, marked)
            goTo()
        }

        assertEquals(listOf(HIDE, "first.ex:2"), landed)
    }

    /** An alias in a template at the offset, in the template, that a route's module has in the file is not that route's. */
    fun testAnAliasAtARoutesOffsetIsNotTheRoutesModule() {
        demo() ?: return
        val before = "defmodule DemoWeb.OtherRouter do\n  use Phoenix.Router\n  import Phoenix.Component, only: [sigil_H: 2]\n" +
            "  @debug_heex_annotations false\n\n  scope \"/\", DemoWeb do\n    get \"/\", "
        val template = " ".repeat(before.length - 1) + "{PageController}"
        val file = demoFile("lib/demo_web/other_router.ex", "${before}PageController, :home\n  end\n\n  def render(assigns), do: ~H\"$template\"\nend\n")
        held(file)
        val inTemplate = aliasAt(file, "{PageController")
        assertEquals(before.length, inTemplate.textRange.startOffset)

        val routed = PsiTreeUtil.findChildrenOfType(file, QualifiableAlias::class.java).single { it.text == "PageController" }
        assertInstanceOf(read { ExpanderSource.module(routed) }, QualifiedModule.Held::class.java)
        assertEquals(QualifiedModule.Absent("Elixir.PageController"), read { ExpanderSource.module(inTemplate) })
    }

    /** Code in a module the template defines is in that module, not in the one around the sigil. */
    fun testACallInAModuleTheTemplateDefinesAnswersFromTheIndex() =
        assertHideFromTheIndex("", "<% defmodule Inner do def g, do: hide(\"a\") end %>", "do: hi<caret>de(")

    fun testACallOnTheModuleTheTemplateDefinesIsNotOneOfTheHosts() =
        assertNotTheHosts("defmodule Inner do def g, do: __MODULE__.f<caret>mt(1) end")

    fun testACallInAnImplementationTheTemplateDefinesIsNotOneOfTheHosts() =
        assertNotTheHosts("defimpl String.Chars, for: Host do def to_string(_), do: __MODULE__.f<caret>mt(1) end")

    /**
     * The host defines no struct, and the module the template writes does. The `sigil_H` is the test's own and expands to
     * `nil`, as a run that expands the template stops at that module, and what struct the host defines is unknown then.
     */
    fun testCompletionOfAStructsNameInAModuleTheTemplateDefinesOffersThatModule() {
        enableExpander(myFixture.testRootDisposable)
        enableHtmlInjection(myFixture.testRootDisposable)
        caller(
            "defmodule Sigils do\n  defmacro sigil_H(_, _), do: nil\nend\n",
            "lib/sigils.ex",
        )
        val offersModule = { template: String ->
            val file = caller("defmodule Host do\n  import Sigils\n  def f(x), do: ~H\"$template\"\nend\n", "lib/host.ex")
            myFixture.caret(file.virtualFile, "%_<caret>{")
            val (offered, text) = myFixture.completionAttemptAtCaret()
            "__MODULE__" in offered.orEmpty() || "%__MODULE__{" in text
        }

        assertFalse(offersModule("<% %_{} = x %>"))
        assertTrue(offersModule("<% defmodule Inner do defstruct [:a]; def g(%_{} = x), do: x end %>"))
    }

    /** What a `quote` unquotes runs where the `quote` is, at the sigil. */
    fun testACallTheTemplateUnquotesGoesToTheImportedFunction() {
        demo() ?: return
        held(psi(CORE_COMPONENTS))
        held(host("<% quote do unquote(hide(\"a\")) end %>"))
        caretIn(CALLER, "unquote(hi<caret>de(")

        assertEquals(HIDE, goTo())
    }

    /** Code a `quote` in the template returns runs where it is injected. */
    fun testACallTheTemplateQuotesAnswersFromTheIndex() = assertHideFromTheIndex("", "<% quote do hide(\"a\") end %>", "do hi<caret>de(")

    /** The editor's thread, on which the expander doesn't run, reads a qualifier in the host's held run too. */
    fun testAQualifiedCallInATildeHIsReadOnTheEditorsThread() {
        demo() ?: return
        held(psi(CORE_COMPONENTS))
        val file = host("<p>{Core.hide(\"a\")}{__MODULE__.fmt(1)}</p>", "alias DemoWeb.CoreComponents, as: Core", "def fmt(item), do: item")
        held(file)
        val landed = underTheAssertionKey(myFixture.testRootDisposable) { listOf("Core.hide(", "__MODULE__.fmt(").map { candidatesOf(file, it) } }

        assertEquals(listOf(listOf(HIDE), listOf(lineOfFmt(file))), landed)
    }

    /** What another thread read of a template is read on the editor's thread, where the expander doesn't run. */
    fun testAnAliasAfterAMacroIsReadOnTheEditorsThread() {
        demo() ?: return
        repos().forEach(::held)
        demoFile(HELPERS, HELPERS_TEXT)
        val file = host("<% Helpers.install_alias() %><p>{Repo.all()}</p>", "alias First.Repo\n  require Helpers")
        held(file)
        val before = candidatesOf(file, "Repo.all(")
        val onTheEditorsThread = underTheAssertionKey(myFixture.testRootDisposable) { candidatesOf(file, "Repo.all(") }

        assertEquals(listOf("second.ex:2"), before)
        assertEquals(before, onTheEditorsThread)
    }

    /** No later call made the other thread expand the macro for the names after it. */
    fun testAnAliasAfterAMacroNotExpandedYetIsNotReadOnTheEditorsThread() {
        demo() ?: return
        held(demoFile(HELPERS, HELPERS_TEXT))
        val file = host("<p>{Helpers.none()}</p><% x = Helpers.install_alias() %>{Repo}", "alias First.Repo\n  require Helpers")
        held(file)
        val name = aliasAt(file, "{Repo}")
        val sigil = KeyAtom.injectedSigil(name)!!
        candidatesOf(file, "Helpers.none(")
        val onTheEditorsThread = underTheAssertionKey(myFixture.testRootDisposable) { read { TemplateRun.reading(name, sigil) } }
        val after = read { KeyAtom.of(name) }

        assertEquals(TemplateRun.Reading.ChangedByTemplate, onTheEditorsThread)
        assertEquals("Elixir.Second.Repo", after)
    }

    /** The run stops at `sent()`, and what comes before it is read as it is where the run finishes. */
    fun testACallInATildeHWhoseExpansionStopsGoesToTheImportedFunction() {
        demo() ?: return
        held(psi(CORE_COMPONENTS))
        demoFile(
            "lib/sent.ex",
            "defmodule Sent do\n  defmacro sent do\n    :erlang.send(:erlang.self(), :sent)\n    receive do :sent -> 1 after 0 -> 1 end\n  end\nend\n",
        )
        held(host("{render_slot(@inner_block)}<p>{hide(\"a\")}</p>{Sent.sent()}", "require Sent"))
        caretIn(CALLER, "{hi<caret>de(")

        assertEquals(HIDE, goTo())
    }

    /** As in the rest of a file, a macro is called only where its module is required. */
    fun testAMacroOfAModuleNothingRequiresIsMarkedUnrequired() = assertMacroIs(Applicability.UNREQUIRED, "", "")

    fun testAMacroOfAModuleTheHostRequiresIsValid() = assertMacroIs(Applicability.VALID, "require Helpers", "")

    fun testAMacroOfAModuleTheTemplateRequiresIsValid() = assertMacroIs(Applicability.VALID, "", "<% require Helpers %>")

    fun testAMacroOfAModuleThatAMacroInTheTemplateRequiresIsValid() =
        assertMacroIs(Applicability.VALID, "require Requires", "<% Requires.helpers() %>")

    /** `sigil_H` expands `attrs()` itself, before its own expansion is reported, and is a macro still. */
    fun testACallInATildeHWithARootAttributeCallGoesToTheImportedFunction() {
        demo() ?: return
        held(psi(CORE_COMPONENTS))
        demoFile("lib/attrs.ex", "defmodule Attrs do\n  def attrs, do: []\nend\n")
        held(host("<div {attrs()}>{hide(\"a\")}</div>", "import Attrs"))
        caretIn(CALLER, "{hi<caret>de(")

        assertEquals(HIDE, goTo())
    }

    /**
     * The module's run stops in what the `~H` expands to, at a macro the expander can't evaluate: in the template its
     * struct's fields are unknown, where in another function, which the run entered, they are known. The `sigil_H` is the
     * test's own, as a run that assumes an answer, which one of Phoenix's does, reads no struct at its stop.
     */
    fun testAStructOfAModuleWhoseRunStopsAtTheTildeHIsUnknownInIt() {
        enableExpander(myFixture.testRootDisposable)
        enableHtmlInjection(myFixture.testRootDisposable)
        caller(
            "defmodule Sigils do\n  defmacro sigil_H(_, _), do: quote(do: Sigils.sent())\n\n  defmacro sent do\n    :erlang.send(:erlang.self(), :sent)\n" +
                "    receive do :sent -> 1 after 0 -> 1 end\n  end\nend\n",
            "lib/sigils.ex",
        )
        val file = caller(
            "defmodule Host do\n  import Sigils\n  defstruct [:name]\n\n  def render(assigns), do: ~H\"{%Host{name: 1}}\"\n\n" +
                "  def other, do: %Host{}\nend\n",
        )
        held(file)
        val injected = InjectedLanguageManager.getInstance(project).findInjectedElementAt(file, file.text.indexOf("%Host{name") + 1)!!
        val written = file.findElementAt(file.text.indexOf("%Host{}") + 1)!!
        val defined = { element: PsiElement -> read { ExpanderSource.definedStruct("Elixir.Host", element) } }
        val stop = read { ownEnd(file) as ExpansionResult.Ended.Stopped }.at.meta.origin

        assertEquals("~H\"{%Host{name: 1}}\"", stop.substring(file.text).trim())
        assertEquals(listOf("name"), defined(written).fields?.map { it.name })
        assertEquals(DefinedStruct.Unknown, defined(injected))
    }

    /** Reading what the calls before a name may alias reads each module name once, not once for each call after it. */
    fun testEachModuleNameBeforeANameIsReadOnce() {
        enableExpander(myFixture.testRootDisposable)
        enableHtmlInjection(myFixture.testRootDisposable)
        caller("defmodule Sigils do\n  defmacro sigil_H(_, _), do: quote(do: (alias A.B; B))\nend\n", "lib/sigils.ex")
        val calls = 40
        val file = caller(
            "defmodule Host do\n  import Sigils\n\n  def render(assigns), do: ~H\"\"\"\n  ${"<%= Integer.to_string(@n) %>".repeat(calls)}{Enum.count(@n)}\n  \"\"\"\nend\n",
        )
        held(file)
        val name = aliasAt(file, "{Enum")

        LoweringCounters.reset()
        LoweringCounters.counting = true
        try {
            assertInstanceOf(read { TemplateRun.reading(name, KeyAtom.injectedSigil(name)!!) }, TemplateRun.Reading.In::class.java)
        } finally {
            LoweringCounters.counting = false
        }

        val readings = LoweringCounters.requests.sum()
        assertTrue("$readings readings for $calls names", readings in calls..<2 * calls)
    }

    private fun ownEnd(file: PsiFile): ExpansionResult.Ended =
        expansion(ProjectModules.getInstance(project), file, inputs(file)).modules.single().ended

    /** After [directive], `Other` may give the template its own `hide`, so every function of that name is offered, as elsewhere. */
    private fun assertHideFromTheIndex(
        directive: String,
        call: String = "{hide(\"a\")}",
        marked: String = "{hi<caret>de(",
        setup: String = "",
    ) {
        demo() ?: return
        held(psi(CORE_COMPONENTS))
        demoFile("lib/other.ex", "defmodule Other do\n  defmacro __using__(_), do: quote(do: import(Other))\n  def hide(a), do: a\n  defmacro imports, do: quote(do: import(Other))\nend\n")
        held(host("$directive<p>$call</p>", setup))
        caretIn(CALLER, marked)
        val destinations = goTo().lines()

        assertContainsElements(destinations, HIDE, "other.ex:3")
    }

    /** After [before], in a `~H` whose host has `alias First.Repo` and [setup], Go to Declaration at `Repo.all()` lands on `Second.Repo`'s alone. */
    private fun assertSecondRepo(setup: String, before: String) {
        demo() ?: return
        repos().forEach(::held)
        demoFile(HELPERS, HELPERS_TEXT)
        held(host("$before<p>{Repo.all()}</p>", "alias First.Repo\n  $setup"))
        caretIn(CALLER, "{Repo.a<caret>ll()}")
        val landed = goTo()

        assertEquals("second.ex:2", landed)
    }

    /** At [marked], in a tag of a `~H` whose host defines `fmt/1`, Go to Declaration doesn't land on that. */
    private fun assertNotTheHosts(marked: String) {
        demo() ?: return
        val file = host("<% ${marked.replace("<caret>", "")} %>", body = "def fmt(item), do: item")
        held(file)
        caretIn(CALLER, marked)
        val landed = goTo()

        assertFalse(landed, lineOfFmt(file) in landed.lines())
    }

    /** Writes `First.Repo` and `Second.Repo`, whose `all/0` is on line 2 of each file. */
    private fun repos(): List<PsiFile> =
        listOf("First", "Second").map { demoFile("lib/${it.lowercase()}.ex", "defmodule $it.Repo do\n  def all, do: 1\nend\n") }

    /** What the call whose text starts with [written] in [file]'s template resolves to on this thread. */
    private fun foundAt(file: PsiFile, written: String): List<Found> {
        val injected = InjectedLanguageManager.getInstance(project).findInjectedElementAt(file, file.text.indexOf(written) + written.length - 2)
        val call = PsiTreeUtil.getParentOfType(injected, Qualified::class.java)!!

        return read { ExpanderSource.candidates(Use.of(call)!!, incompleteCode = false) }
    }

    /** [foundAt], each as `file:line`. */
    private fun candidatesOf(file: PsiFile, written: String): List<String> =
        foundAt(file, written).map { locationOf(it.element) }.distinct()

    /** The alias in [file]'s template after the `{` that [written] starts with. */
    private fun aliasAt(file: PsiFile, written: String): QualifiableAlias {
        val injected = InjectedLanguageManager.getInstance(project).findInjectedElementAt(file, file.text.indexOf(written) + 1)

        return PsiTreeUtil.getParentOfType(injected, QualifiableAlias::class.java)!!
    }

    /** `Helpers.same(1)`, a macro's call in a `~H` after [before], in a host with [setup], is [expected]. */
    private fun assertMacroIs(expected: Applicability, setup: String, before: String) {
        demo() ?: return
        held(demoFile(HELPERS, HELPERS_TEXT))
        demoFile("lib/requires.ex", "defmodule Requires do\n  defmacro helpers, do: quote(do: require(Helpers))\nend\n")
        val file = host("$before<p>{Helpers.same(1)}</p>", setup)
        held(file)

        assertEquals(listOf(expected), foundAt(file, "Helpers.same(").map { it.candidate.applicability })
    }

    private fun lineOfFmt(file: PsiFile): String = lineAt(file, file.text.indexOf("def fmt")).location

    private fun assertOffersHide(marked: String) {
        demo() ?: return
        held(psi(CORE_COMPONENTS))
        held(host(marked.replace("<caret>", "")))
        caretIn(CALLER, marked)

        assertEquals(listOf("in scope $HIDE"), offered("hide"))
    }

    /** The items named [name] completion offers at the caret, each `in scope` or `index only`, with where it is defined. */
    private fun offered(name: String): List<String> =
        myFixture.shownLookup().items.filter { it.lookupString == name }.map { item ->
            "${if (item.getUserData(INDEX_ONLY) == null) "in scope" else "index only"} ${read { item.psiElement?.let(::locationOf) }}"
        }

    /** At [marked] in a `~H`'s comprehension, Find Usages lists the one use of `fmt/1`, and Rename changes it and its definition. */
    private fun assertRenamesAndFinds(marked: String, setup: String = "", body: String = "", definedIn: String) {
        demo() ?: return
        if (definedIn == FORMATS) held(demoFile(FORMATS, "defmodule Formats do\n  def fmt(item), do: item\nend\n"))
        val template = "<li :for={item <- @items}>$marked</li>"
        val file = host(template.replace("<caret>", ""), setup, body)
        held(file)
        caretIn(CALLER, marked)
        val use = file.text.indexOf("fmt(item)}")

        assertEquals(listOf(file to TextRange.from(use, 3)), inFragment().usages())

        inFragment().renameTargetAtCaret("shown")

        val texts = setOf(CALLER, definedIn).joinToString("\n") { psi(it).text }
        assertEquals(texts, 0, Regex("\\bfmt\\b").findAll(texts).count())
        assertEquals(texts, 2, Regex("\\bshown\\(item\\)").findAll(texts).count())
    }

    private fun assertGoesToTheSetting(
        before: String,
        read: String = "{Integer.to_string(@n)}{Application.get_env(:demo, :generators)}",
        setup: String = "",
        files: Map<String, String> = emptyMap(),
    ) {
        demo() ?: return
        files.forEach { (path, text) -> demoFile(path, text) }
        val file = host("$before<p>$read</p>", setup)
        val landed = mutableListOf<String>()
        eachExpanderSetting(myFixture.testRootDisposable) { setting ->
            if (setting == "on") held(file)
            caretIn(CALLER, "(:demo, :gene<caret>rators)")
            landed += "$setting: ${goTo()}"
        }

        assertEquals("off: config.exs:25\non: config.exs:25", landed.joinToString("\n"))
    }

    /** `lib/caller.ex`: a module of the demo's HTML helpers, [setup] and [body], whose `render/1` is a `~H` of [template]. */
    private fun host(template: String, setup: String = "", body: String = ""): PsiFile =
        demoFile(
            CALLER,
            "defmodule Host do\n  use DemoWeb, :html\n  @debug_heex_annotations false\n  $setup\n\n" +
                "  def render(assigns) do\n    ~H\"\"\"\n    $template\n    \"\"\"\n  end\n\n  $body\nend\n",
        )

    /** The demo's files as the module's, with the expander and `~H` injection on; `null` on a leg other than its lock's. */
    private fun demo(): PhoenixRouterFixture.Compiled? =
        phoenixDemo()?.also {
            (myFixture as CodeInsightTestFixtureImpl).setSelectionAndCaretMarkupApplyPolicy(UPDATE_DOCUMENT_AND_LEAVE_IT_DIRTY)
            enableExpander(myFixture.testRootDisposable)
            enableHtmlInjection(myFixture.testRootDisposable)
        }

    private fun psi(path: String): PsiFile = PsiManager.getInstance(project).findFile(file(path))!!

    /** Opens [path] with the caret in [marked]. */
    private fun caretIn(path: String, marked: String) = myFixture.caret(file(path), marked)

    /** Where Go to Declaration at the caret, in the injected fragment, lands: each target as `file:line`, sorted. */
    private fun goTo(): String {
        withWarmUpsInTheBackground { myFixture.gtduNavigationInInjectionAtCaret() }

        return destinationsAtCaret(::locationOf, myFixture.gtduNavigationInInjectionAtCaret())
    }

    /** The fixture with the injected fragment's editor at the caret, which the actions run in. */
    private fun inFragment(): CodeInsightTestFixture {
        val fragment = InjectedLanguageEditorUtil.getEditorForInjectedLanguageNoCommit(myFixture.editor, myFixture.file) as EditorWindow

        return object : CodeInsightTestFixture by myFixture {
            override fun getEditor(): Editor = fragment
            override fun getFile(): PsiFile = fragment.injectedFile
            override fun getCaretOffset(): Int = fragment.caretModel.offset
            override fun getActionContext(): ActionContext = ActionContext.from(fragment, fragment.injectedFile)
            override fun performEditorAction(actionId: String) = performEditorAction(actionId, null)
            override fun isOpenedInMyEditor(virtualFile: VirtualFile): Boolean = virtualFile == fragment.injectedFile.virtualFile
            override fun getProjectDisposable(): Disposable = myFixture.projectDisposable
            override fun getTestRootDisposable(): Disposable = myFixture.testRootDisposable
        }
    }

    /** What Find Usages at the caret lists, one in a template as its file on disk holds it. */
    private fun CodeInsightTestFixture.usages(): List<Pair<PsiFile, TextRange>> {
        val injection = InjectedLanguageManager.getInstance(project)

        return usageViewUsagesAtCaret(project) { it.singleOrNull() }.map { (used, range) -> injection.getTopLevelFile(used) to injection.injectedToHost(used, range) }
    }

    private fun lineOfUsage(usage: Pair<PsiFile, TextRange>): String = lineAt(usage.first, usage.second.startOffset).location

    private companion object {
        const val CORE_COMPONENTS = "lib/demo_web/components/core_components.ex"
        const val LAYOUTS = "lib/demo_web/components/layouts.ex"
        const val FORMATS = "lib/formats.ex"
        const val HELPERS = "lib/helpers.ex"
        const val HELPERS_TEXT = "defmodule Helpers do\n  defmacro install_alias, do: quote(do: alias(Second.Repo))\n" +
            "  defmacro install(module), do: quote(do: alias(unquote(module), as: Repo))\n  defmacro same(x), do: x\n  def none, do: nil\nend\n"
        const val LATE_TEXT = "defmodule Late do\n  defmacro late do\n    :erlang.send(:erlang.self(), :sent)\n" +
            "    receive do :sent -> quote(do: alias(Third.Repo)) after 0 -> nil end\n  end\nend\n"

        /** A macro that makes an alias, then one that can't be expanded. */
        const val NOT_EXPANDED = "<% Helpers.install_alias() %><% Late.late() %>"
        const val HIDE = "core_components.ex:468"
    }
}
