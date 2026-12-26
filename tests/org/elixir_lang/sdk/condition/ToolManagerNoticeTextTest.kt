package org.elixir_lang.sdk.condition

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.tool_manager.SdkVersionRow
import org.elixir_lang.tool_manager.SdkVersionTable
import org.elixir_lang.tool_manager.ToolEntry
import org.elixir_lang.tool_manager.ToolManagerAnalysisResult
import org.elixir_lang.tool_manager.ToolManagerResult
import org.elixir_lang.tool_manager.ToolManagerUse

/** The tool manager's notices' texts: the version table, which is all one module's notice shows, errors, and the open notice. */
class ToolManagerNoticeTextTest : BasePlatformTestCase() {
    /** A tool manager's description is its own HTML, such as mise's `<code>mise trust</code>`; only its name is text. */
    fun testAToolManagerErrorKeepsItsMarkupAndEscapesItsName() {
        val lines = toolManagerErrorLines(
            listOf(ToolManagerResult.Error("a<b", "Run <code>mise trust</code> in the project directory."))
        )

        assertTrue(lines, lines.contains("Run <code>mise trust</code>"))
        assertTrue(lines, lines.contains("[a&lt;b]"))
    }

    fun testAToolManagerErrorNamesItsToolManagerAsTheUserKnowsIt() {
        FakeToolManager("fake", "Fake <Tool>").install(testRootDisposable)

        val lines = toolManagerErrorLines(listOf(ToolManagerResult.Error("fake", "Its config is broken.")))

        assertTrue(lines, lines.contains("[Fake &lt;Tool&gt;]"))
    }

    fun testTheVersionTableEscapesWhatItNames() {
        val html = sdkVersionTableHtml(
            SdkVersionTable(
                moduleName = "a<b",
                toolManagerName = "mise",
                rows = listOf(SdkVersionRow("Elixir", "Elixir <local>", "1.21 <rc>", isMismatch = true, isInstalled = false)),
            )
        )

        assertTrue(html, html.contains("a&lt;b"))
        assertTrue(html, html.contains("Elixir &lt;local&gt;"))
        assertTrue(html, html.contains("1.21 &lt;rc&gt;"))
    }

    fun testAnUninstalledRowSaysSoAndNamesTheCommandThatInstallsIt() {
        val html = sdkVersionTableHtml(table(isInstalled = false))

        assertTrue("one module renders this table and never the issue text; got: $html", html.contains("not installed"))
        assertTrue("got: $html", html.contains("mise install"))
    }

    fun testTheTitleSaysAVersionIsNotInstalled() {
        assertEquals("Elixir SDK: 'hub' - mise version not installed", versionTableTitle(table(isInstalled = false)))
    }

    fun testTheTitleOfAMismatchAtAnotherPathSaysMismatch() {
        assertEquals("Elixir SDK: 'hub' Version Mismatch", versionTableTitle(table(isInstalled = true)))
    }

    fun testAMismatchAtAnotherPathOffersNoInstall() {
        val html = sdkVersionTableHtml(table(isInstalled = true))

        assertFalse("the version is installed, just not the one configured; got: $html", html.contains("not installed"))
        assertFalse("got: $html", html.contains("mise install"))
    }

    private fun table(isInstalled: Boolean) = SdkVersionTable(
        moduleName = "hub",
        toolManagerName = "mise",
        rows = listOf(SdkVersionRow("Elixir", "1.20.5", "1.21.0", isMismatch = true, isInstalled = isInstalled)),
    )

    private val mise = FakeToolManager()
    private val asdf = FakeToolManager("asdf", "asdf")

    /** The open notice for modules answering [answers], each module on a working SDK unless [answer] is given. */
    private fun offer(
        vararg answers: Pair<String, List<ToolManagerResult>>,
        use: ToolManagerUse = ToolManagerUse.Undecided,
        answer: ProjectSdkAnswer? = null,
    ): Notice? {
        FakeToolManager.install(testRootDisposable, mise, asdf)
        val working = SdkCondition.Runs(SdkFixtures.elixirSdk("Working", "/working"), SdkFixtures.erlangSdk("Erlang", "/erlang"), emptyList())
        val analysis = ToolManagerAnalysisResult(use, answers.toMap(), emptyMap(), emptyList(), emptyMap(), emptyMap(), emptyList())
        return toolManagerOffer(answer ?: answerOf(answers.associate { (module) -> module to working }), analysis)
    }

    private fun answerOf(modules: Map<String, SdkCondition>) = ProjectSdkAnswer(modules, emptyMap(), emptyList(), null, subjects = modules.keys.associateWith { it }, splits = emptyList())

    private fun pins(
        manager: FakeToolManager = mise,
        elixir: String = "1.20.4",
        erlang: String? = "29.0.6",
        installed: Boolean = true,
    ) = listOf(manager.success(ToolEntry(elixir, "/elixir/$elixir", installed), erlang?.let { ToolEntry(it, "/erlang/$it", true) }))

    fun testTheOpenNoticeNamesTheOnePairSpecified() {
        assertEquals(listOf("mise specifies Elixir 1.20.4 and Erlang 29.0.6 for this project."), offer("hub" to pins(), "web" to pins())?.lines)
        assertEquals("no Erlang pinned", listOf("mise specifies Elixir 1.20.4 for this project."), offer("hub" to pins(erlang = null))?.lines)
    }

    fun testTheOpenNoticeNamesNoVersionWhereThePinsDiffer() {
        val lines = listOf("mise specifies different Elixir and Erlang versions for this project's Mix projects.")

        assertEquals(lines, offer("hub" to pins(), "web" to pins(elixir = "1.19.5"))?.lines)
        assertEquals(
            "no Erlang pinned",
            listOf("mise specifies different Elixir versions for this project's Mix projects."),
            offer("hub" to pins(erlang = null), "web" to pins(elixir = "1.19.5", erlang = null))?.lines,
        )
    }

    fun testTheOpenNoticeNamesEachToolManagerInOrder() {
        val notice = offer("hub" to pins(asdf), "web" to pins(mise) + pins(asdf))!!

        assertEquals(listOf("mise and asdf specify Elixir 1.20.4 and Erlang 29.0.6 for this project."), notice.lines)
        assertEquals(
            listOf("Use mise with its environment", "Use mise", "Use asdf", "Don't ask again"),
            linksOf(project, notice, { notice }).map(SdkLink::label),
        )
    }

    fun testTheOpenNoticeSaysWhichPinIsNotInstalled() {
        assertEquals(
            listOf(
                "mise specifies Elixir 1.20.4 and Erlang 29.0.6 for this project. " +
                    "Elixir 1.20.4 isn't installed: run `${mise.executable} install` in the project directory.",
            ),
            offer("hub" to pins(installed = false), "web" to pins(installed = false))?.lines,
        )
    }

    fun testNoOpenNoticeOnceAToolManagerIsChosenOrRefusedOrWhileAModuleHasNoWorkingSdk() {
        assertNull(offer("hub" to pins(), use = ToolManagerUse.Chosen(mise)))
        assertNull(offer("hub" to pins(), use = ToolManagerUse.None))
        assertNull(offer("hub" to pins(), use = ToolManagerUse.Untrusted))
        assertNull(offer("hub" to pins(), answer = answerOf(mapOf("hub" to SdkCondition.Refused(NoElixirSdk("hub"))))))
        assertNull("before the project's modules load", offer("hub" to pins(), answer = answerOf(emptyMap())))
    }
}
