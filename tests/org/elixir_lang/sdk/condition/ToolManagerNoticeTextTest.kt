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
import org.elixir_lang.tool_manager.UntrustedConfig
import java.nio.file.Path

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
    private val working: SdkCondition by lazy {
        SdkCondition.Runs(SdkFixtures.elixirSdk("Working", "/working"), SdkFixtures.erlangSdk("Erlang", "/erlang"), emptyList())
    }

    /** The open notice for modules answering [answers], each module on a working SDK unless [answer] is given. */
    private fun offer(
        vararg answers: Pair<String, List<ToolManagerResult>>,
        use: ToolManagerUse = ToolManagerUse.Undecided,
        answer: ProjectSdkAnswer? = null,
    ): Notice? = toolManagerOffer(answer ?: allWorking(answers.toMap()), analysis(use, answers.toMap()))

    private fun allWorking(answers: Map<String, *>) = answerOf(answers.mapValues { working })

    /** The analysis of modules answering [answers], each in the folder of its name in `/project`. */
    private fun analysis(
        use: ToolManagerUse,
        answers: Map<String, List<ToolManagerResult>>,
        errors: List<ToolManagerResult.Error> = emptyList(),
    ): ToolManagerAnalysisResult {
        FakeToolManager.install(testRootDisposable, mise, asdf)
        val folders = answers.keys.associateWith { Path.of("/project", it) }
        return ToolManagerAnalysisResult(use, answers, folders, emptyList(), emptyMap(), emptyMap(), errors)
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

    private fun refusal(config: String) = mise.untrustedConfig(Path.of(config))

    /** The notice's title and lines. */
    private fun Notice.told() = title to lines

    fun testARefusedConfigOfAWorkingModuleIsToldOneAtATime() {
        val answers = mapOf("hub" to listOf(refusal("/project/hub/mise.local.toml")), "web" to listOf(refusal("/project/web/.mise.toml")))

        for (use in listOf(ToolManagerUse.Undecided, ToolManagerUse.Chosen(mise))) {
            val notice = refusedConfigNotice(project, allWorking(answers), analysis(use, answers))!!
            assertEquals("mise needs your permission to read hub/mise.local.toml" to listOf(WHY_TRUST), notice.told())
            assertEquals(
                listOf("Trust folder in mise", "Open hub/mise.local.toml", "Don't ask again"),
                linksOf(project, notice).map(SdkLink::label),
            )

            val next = refusedConfigNotice(project, allWorking(answers), analysis(use, answers + ("hub" to pins())))!!
            assertEquals("mise needs your permission to read web/.mise.toml" to listOf(WHY_TRUST), next.told())
            assertFalse("a notice dismissed for hub's is told again", notice.members.containsAll(next.members))
        }
    }

    /** The project's main folder is the one it was opened at. */
    fun testARefusedConfigHasItsFolderButInTheProjectsMainFolder() {
        val main = Path.of(project.basePath!!)
        for ((config, name) in mapOf(
            main.resolve("mise.local.toml") to "mise.local.toml",
            main.resolve("web/mise.toml") to "web/mise.toml",
            main.resolveSibling(".tool-versions") to "${main.parent.fileName}/.tool-versions",
            Path.of("/home/user/.config/mise/config.toml") to "mise/config.toml",
        )) {
            val answers = mapOf("web" to listOf(mise.untrustedConfig(config)))
            val folders = mapOf("web" to main.resolve("web"))
            val notice = refusedConfigNotice(project, allWorking(answers), analysis(ToolManagerUse.Undecided, answers).copy(folders = folders))!!

            assertEquals("mise needs your permission to read $name", notice.title)
            assertEquals("Open $name", linksOf(project, notice)[1].label)
        }
    }

    fun testARefusedConfigWithNoFileToOpenHasNoOpenLink() {
        val answers = mapOf("hub" to listOf(ToolManagerResult.Error(mise.name, "", UntrustedConfig("/project/hub", null))))
        val notice = refusedConfigNotice(project, allWorking(answers), analysis(ToolManagerUse.Undecided, answers))!!

        assertEquals("mise needs your permission to read hub" to listOf(WHY_TRUST), notice.told())
        assertEquals(listOf("Trust folder in mise", "Don't ask again"), linksOf(project, notice).map(SdkLink::label))
    }

    fun testNoRefusedConfigNoticeForAModuleWhoseOwnNoticeSaysItOrInAnUntrustedProject() {
        val answers = mapOf("hub" to listOf(refusal("/project/hub/mise.toml")))
        val refused = answerOf(mapOf("hub" to SdkCondition.Refused(NoElixirSdk("hub"))))

        assertNull(refusedConfigNotice(project, refused, analysis(ToolManagerUse.Undecided, answers)))
        assertNull("before the project's modules load", refusedConfigNotice(project, answerOf(emptyMap()), analysis(ToolManagerUse.Undecided, answers)))
        assertNull(refusedConfigNotice(project, allWorking(answers), analysis(ToolManagerUse.Untrusted, answers)))
        assertNull(refusedConfigNotice(project, allWorking(answers), analysis(ToolManagerUse.None, answers)))
    }

    fun testAConfigElixirSdkNotValidOffersToTrustHasNoNoticeOfItsOwn() {
        fun notice(ofHub: String): Notice? {
            val answers = mapOf("alpha" to listOf(refusal("/project/mise.toml")), "hub" to listOf(refusal(ofHub)))
            val modules = mapOf("alpha" to SdkCondition.Refused(NoElixirSdk("alpha")), "hub" to working)
            return refusedConfigNotice(project, answerOf(modules), analysis(ToolManagerUse.Undecided, answers))
        }

        assertNull("the one alpha's notice tells", notice("/project/mise.toml"))
        assertEquals("another", setOf<Any>("${Path.of("/project/hub/mise.toml")}"), notice("/project/hub/mise.toml")?.members)
    }

    /** "Elixir SDK not valid" names the umbrella for its apps, so it offers to trust the umbrella's config alone. */
    fun testARefusedConfigOfAnUmbrellaAppIsToldWhileItsUmbrellaHasNoSdk() {
        val hubHasNone = SdkCondition.Refused(NoElixirSdk("hub"))
        val answer = answerOf(mapOf("hub" to hubHasNone, "alpha" to hubHasNone))
        fun notice(ofHub: List<ToolManagerResult>, ofAlpha: String) =
            refusedConfigNotice(project, answer, analysis(ToolManagerUse.Undecided, mapOf("hub" to ofHub, "alpha" to listOf(refusal(ofAlpha)))))

        val own = "${Path.of("/project/hub/apps/alpha/mise.toml")}"
        assertEquals("the umbrella pins its Elixir", setOf<Any>(own), notice(pins(), own)?.members)
        assertEquals("the umbrella's is refused too", setOf<Any>(own), notice(listOf(refusal("/project/hub/mise.toml")), own)?.members)
        assertNull("the umbrella's config", notice(listOf(refusal("/project/hub/mise.toml")), "/project/hub/mise.toml"))
    }

    /** Only an error that trusting a config won't mend. */
    fun testAConfigToTrustIsNotAmongTheToolManagersErrors() {
        val refusal = refusal("/project/hub/mise.toml")
        val none = answerOf(mapOf("hub" to SdkCondition.Refused(NoElixirSdk("hub"))))
        fun notice(vararg errors: ToolManagerResult.Error) =
            toolManagerNotice(none, analysis(ToolManagerUse.Chosen(mise), mapOf("hub" to errors.toList()), errors.toList()))

        assertNull(notice(refusal))
        val broken = ToolManagerResult.Error(mise.name, "Broken.")
        assertEquals(setOf(broken), notice(refusal, broken)?.members)
    }

    fun testNoOpenNoticeOnceAToolManagerIsChosenOrRefusedOrWhileAModuleHasNoWorkingSdk() {
        assertNull(offer("hub" to pins(), use = ToolManagerUse.Chosen(mise)))
        assertNull(offer("hub" to pins(), use = ToolManagerUse.None))
        assertNull(offer("hub" to pins(), use = ToolManagerUse.Untrusted))
        assertNull(offer("hub" to pins(), answer = answerOf(mapOf("hub" to SdkCondition.Refused(NoElixirSdk("hub"))))))
        assertNull("before the project's modules load", offer("hub" to pins(), answer = answerOf(emptyMap())))
    }
}

private const val WHY_TRUST =
    "This file can run code or change your environment, so mise won't use it until you trust its folder. " +
        "Until then, the plugin can't tell which Elixir and Erlang versions the project needs."
