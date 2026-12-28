package org.elixir_lang.sdk.condition

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.tool_manager.ModuleSdk
import org.elixir_lang.tool_manager.PinDrift
import org.elixir_lang.tool_manager.ToolEntry
import org.elixir_lang.tool_manager.ToolManagerAnalysisResult
import org.elixir_lang.tool_manager.ToolManagerResult
import org.elixir_lang.tool_manager.ToolManagerUse
import org.elixir_lang.tool_manager.UntrustedConfig
import org.elixir_lang.tool_manager.versions
import java.nio.file.Path

/** The tool manager's notices' texts: how SDKs differ from its pins, errors, and the open notice. */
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
    ): Notice? = toolManagerOffer(project, answer ?: allWorking(answers.toMap()), analysis(use, answers.toMap()))

    private fun allWorking(answers: Map<String, *>) = answerOf(answers.mapValues { working })

    /** The analysis of modules answering [answers], each in its folder of [folders], by default that of its name in `/project`. */
    private fun analysis(
        use: ToolManagerUse,
        answers: Map<String, List<ToolManagerResult>>,
        folders: Map<String, Path> = answers.keys.associateWith { Path.of("/project", it) },
    ): ToolManagerAnalysisResult {
        FakeToolManager.install(testRootDisposable, mise, asdf)
        return ToolManagerAnalysisResult(use, answers, folders, emptyMap())
    }

    private fun answerOf(modules: Map<String, SdkCondition>, drift: Map<String, PinDrift> = emptyMap()) =
        ProjectSdkAnswer(modules, emptyMap(), emptyList(), null, subjects = modules.keys.associateWith { it }, splits = emptyList(), drift = drift)

    private fun pins(
        manager: FakeToolManager = mise,
        elixir: String = "1.20.4",
        erlang: String? = "29.0.6",
        installed: Boolean = true,
        erlangInstalled: Boolean = true,
    ) = listOf(manager.success(ToolEntry(elixir, "/elixir/$elixir", installed), erlang?.let { ToolEntry(it, "/erlang/$it", erlangInstalled) }))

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

    /** Each tool manager's link gives an app its root's SDK only where that tool manager pins the root. */
    fun testTheOpenNoticeCountsASplitAppByEachToolManagersLink() {
        val split = allWorking(mapOf("hub" to pins(), "web" to pins()))
            .copy(splits = listOf(UmbrellaSplit("web", "Elixir 1.19.5", "hub", "Elixir 1.20.4")))
        fun lines(vararg webs: ToolManagerResult) = offer("hub" to pins(mise), "web" to webs.toList(), answer = split)?.lines

        val another = pins(mise, elixir = "1.19.5").single()
        assertEquals(listOf("mise specifies Elixir 1.20.4 and Erlang 29.0.6 for this project."), lines(another))
        assertEquals(
            listOf("mise and asdf specify different Elixir and Erlang versions for this project's Mix projects."),
            lines(another, pins(asdf, elixir = "1.18.4").single()),
        )
    }

    /**
     * What the open notice says to install for modules in the folders of [answers], the project's main folder answering
     * [mainFolder].
     */
    private fun installs(
        vararg answers: Pair<Path, List<ToolManagerResult>>,
        mainFolder: List<ToolManagerResult> = answers.toMap()[main].orEmpty(),
    ): String? {
        val byModule = answers.toMap().mapKeys { (folder, _) -> folder.toString() }
        val analysis = analysis(ToolManagerUse.Undecided, byModule, byModule.keys.associateWith(Path::of)).copy(mainFolder = mainFolder)
        return toolManagerOffer(project, allWorking(byModule), analysis)?.lines?.single()?.substringAfter(". ")
    }

    private val main: Path get() = Path.of(project.basePath!!)

    private fun install(version: String, folder: String) = "$version isn't installed: run `${mise.executable} install` in $folder."

    fun testTheOpenNoticeSaysWhichPinIsNotInstalledAndWhereToInstallIt() {
        val missing = pins(installed = false)
        fun inFolder(folder: String) = install("Elixir 1.20.4", folder)

        assertEquals(inFolder("the project directory"), installs(main to missing))
        assertEquals("the main folder's too", inFolder("the project directory"), installs(main.resolve("web") to missing, main to missing))
        assertEquals("another version in the main folder", inFolder("web"), installs(main to pins(elixir = "1.19.5"), main.resolve("web") to missing))
        assertEquals(inFolder("apps/web"), installs(main.resolve("apps/web") to missing))
        assertEquals(inFolder("admin and web"), installs(main.resolve("web") to missing, main.resolve("admin") to missing))
        assertEquals("beside the main folder", inFolder("../web"), installs(main.resolveSibling("web") to missing))
    }

    fun testEachVersionThatIsNotInstalledHasASentenceElixirsFirst() {
        val neither = pins(installed = false, erlangInstalled = false)
        val both = "${install("Elixir 1.20.4", "the project directory")} ${install("Erlang 29.0.6", "the project directory")}"

        assertEquals(both, installs(main to neither))
        assertEquals("admin misses the Erlang alone", both, installs(main.resolve("admin") to pins(erlangInstalled = false), main to neither))
    }

    fun testAVersionTheMainFolderSpecifiesIsInstalledThereWithNoModuleOnIt() {
        val missing = pins(installed = false)
        val hub = main.resolve("hub") to missing
        val web = main.resolve("web") to missing
        val inherited = install("Elixir 1.20.4", "the project directory")

        assertEquals(inherited, installs(hub, web, mainFolder = missing))
        assertEquals(
            "web specifies another",
            "$inherited ${install("Elixir 1.21.0", "web")}",
            installs(hub, main.resolve("web") to pins(elixir = "1.21.0", installed = false), mainFolder = missing),
        )
        val broken = ToolManagerResult.Error(mise.name, "Broken.")
        assertEquals("mise can't answer for the main folder", install("Elixir 1.20.4", "hub and web"), installs(hub, web, mainFolder = listOf(broken)))
        assertEquals("another tool manager's", install("Elixir 1.20.4", "web"), installs(web, mainFolder = pins(asdf, installed = false)))
    }

    fun testAnErlangTheMainFolderSpecifiesIsInstalledThereWhicheverElixirIsMissing() {
        val neither = pins(installed = false, erlangInstalled = false)
        val web = main.resolve("web") to pins(elixir = "1.19.5", erlangInstalled = false)
        val erlang = install("Erlang 29.0.6", "the project directory")
        val erlangAlone = listOf(ToolManagerResult.Success(versions(mise.name, erlang = ToolEntry("29.0.6", "/erlang/29.0.6", false))))

        assertEquals("${install("Elixir 1.20.4", "the project directory")} $erlang", installs(main to neither, web))
        assertEquals("the main folder specifies no Elixir", erlang, installs(main to erlangAlone, web))
        assertEquals("nor has a module", erlang, installs(web, mainFolder = erlangAlone))
    }

    fun testAnErlangMissingInAFolderThatMissesAnElixirTooNamesThatFolder() {
        val web = main.resolve("web") to pins(installed = false, erlangInstalled = false)
        val admin = main.resolve("admin") to pins(elixir = "1.19.5", erlangInstalled = false)

        assertEquals("${install("Elixir 1.20.4", "web")} ${install("Erlang 29.0.6", "admin and web")}", installs(web, admin))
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
        for ((config, name) in mapOf(
            main.resolve("mise.local.toml") to "mise.local.toml",
            main.resolve("web/mise.toml") to "web/mise.toml",
            main.resolveSibling(".tool-versions") to "${main.parent.fileName}/.tool-versions",
            Path.of("/home/user/.config/mise/config.toml") to "mise/config.toml",
        )) {
            val answers = mapOf("web" to listOf(mise.untrustedConfig(config)))
            val folders = mapOf("web" to main.resolve("web"))
            val notice = refusedConfigNotice(project, allWorking(answers), analysis(ToolManagerUse.Undecided, answers, folders))!!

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
            toolManagerNotice(none, analysis(ToolManagerUse.Chosen(mise), mapOf("hub" to errors.toList())))

        assertNull(notice(refusal))
        val broken = ToolManagerResult.Error(mise.name, "Broken.")
        assertEquals(setOf(broken), notice(refusal, broken)?.members)
    }

    /** The project may have an Elixir SDK. */
    fun testNoErrorNoticeBeforeTheProjectsModulesLoad() {
        val errors = listOf(ToolManagerResult.Error(mise.name, "Broken."))

        assertNull(toolManagerNotice(answerOf(emptyMap()), analysis(ToolManagerUse.Chosen(mise), mapOf("hub" to errors))))
    }

    fun testAnErrorOfSeveralFoldersIsToldOnceAndOnlyOfAChosenToolManager() {
        val errors = listOf(ToolManagerResult.Error(mise.name, "Broken."))
        val none = answerOf(listOf("alpha", "hub").associateWith { SdkCondition.Refused(NoElixirSdk(it)) })
        fun notice(use: ToolManagerUse) = toolManagerNotice(none, analysis(use, mapOf("alpha" to errors, "hub" to errors)))

        val told = notice(ToolManagerUse.Chosen(mise))!!
        assertTrue(told.body, told.body!!.endsWith("</b><br>${toolManagerErrorLines(errors)}"))
        assertNull(notice(ToolManagerUse.Undecided))
    }

    fun testNoOpenNoticeOnceAToolManagerIsChosenOrRefusedOrWhileAModuleHasNoWorkingSdk() {
        assertNull(offer("hub" to pins(), use = ToolManagerUse.Chosen(mise)))
        assertNull(offer("hub" to pins(), use = ToolManagerUse.None))
        assertNull(offer("hub" to pins(), use = ToolManagerUse.Untrusted))
        assertNull(offer("hub" to pins(), answer = answerOf(mapOf("hub" to SdkCondition.Refused(NoElixirSdk("hub"))))))
        assertNull("before the project's modules load", offer("hub" to pins(), answer = answerOf(emptyMap())))
    }

    /** What [module] has, against pins of [elixir] and [erlang], by default the Elixir 1.20.4 and Erlang 29.0.6 of [pins]. */
    private fun drift(
        module: String = "hub",
        has: ModuleSdk? = ModuleSdk("/sdk/elixir", "1.19.5-otp-28", isPinned = false),
        hasErlang: ModuleSdk? = ModuleSdk("/sdk/erlang", "28.3", isPinned = false),
        elixir: ToolEntry? = ToolEntry("1.20.4", "/elixir/1.20.4", true),
        erlang: ToolEntry? = ToolEntry("29.0.6", "/erlang/29.0.6", true),
        manager: FakeToolManager = mise,
        otpMatches: Boolean = true,
    ) = PinDrift(module, versions(manager.name, elixir, erlang), Path.of("/project", module), has, hasErlang, otpMatches)

    /** The notice of [drifts]. */
    private fun driftNotice(vararg drifts: PinDrift): Notice {
        FakeToolManager.install(testRootDisposable, mise, asdf)
        val drift = drifts.associateBy(PinDrift::module)
        return pinDriftNotice(answerOf(drift.mapValues { working }, drift), analysis = null)!!
    }

    fun testDriftSaysBothSides() {
        assertEquals(
            listOf("hub's Elixir SDK is 1.19.5 (Erlang 28.3), but mise specifies Elixir 1.20.4 and Erlang 29.0.6."),
            driftNotice(drift()).lines,
        )
        assertEquals(
            "no Erlang pinned",
            listOf("hub's Elixir SDK is 1.19.5 (Erlang 28.3), but mise specifies Elixir 1.20.4."),
            driftNotice(drift(erlang = null)).lines,
        )
        assertEquals(
            "no Erlang SDK",
            listOf("hub's Elixir SDK is 1.19.5-otp-28, but mise specifies Elixir 1.20.4 and Erlang 29.0.6."),
            driftNotice(drift(hasErlang = null)).lines,
        )
        assertEquals(
            "the Erlang alone",
            listOf("hub's Elixir SDK is 1.20.4 (Erlang 28.3), but mise specifies Elixir 1.20.4 and Erlang 29.0.6."),
            driftNotice(drift(has = ModuleSdk("/elixir/1.20.4", "1.20.4-otp-28", isPinned = true))).lines,
        )
    }

    fun testDriftFromAnErlangSpecifiedAloneNamesNoElixir() {
        assertEquals(
            listOf("hub's Elixir SDK is 1.19.5 (Erlang 28.3), but mise specifies Erlang 29.0.6."),
            driftNotice(drift(has = ModuleSdk("/sdk/elixir", "1.19.5-otp-28", isPinned = true), elixir = null)).lines,
        )
    }

    fun testDriftOfTheOtpReleaseAloneNamesIt() {
        assertEquals(
            listOf("hub's Elixir SDK is 1.20.4-otp-27 (Erlang 28.3), but mise specifies Elixir 1.20.4-otp-28 and Erlang 28.3."),
            driftNotice(
                drift(
                    has = ModuleSdk("/sdk/elixir", "1.20.4-otp-27", isPinned = false),
                    hasErlang = ModuleSdk("/erlang/28.3", "28.3", isPinned = true),
                    elixir = ToolEntry("1.20.4-otp-28", "/elixir/1.20.4-otp-28", true),
                    erlang = ToolEntry("28.3", "/erlang/28.3", true),
                    otpMatches = false,
                ),
            ).lines,
        )
    }

    fun testDriftOfModulesNamesThemInNameOrder() {
        val notice = driftNotice(drift("hub"), drift("alpha"))

        assertEquals(listOf("alpha and hub's Elixir SDKs differ from the versions mise specifies."), notice.lines)
        assertEquals(listOf("alpha", "hub"), notice.modules)
    }

    /** Two builds of one version, or a home not read yet: no version tells them apart. */
    fun testDriftBetweenTwoInstallsOfOneVersionNamesTheirHomes() {
        val elixir = "hub's Elixir SDK at /sdk/elixir is not mise's 1.20.4 at /elixir/1.20.4."
        val pinned = ModuleSdk("/erlang/29.0.6", "29.0.6", isPinned = true)

        assertEquals(
            listOf(elixir),
            driftNotice(drift(has = ModuleSdk("/sdk/elixir", "1.20.4-otp-29", isPinned = false), hasErlang = pinned)).lines,
        )
        assertEquals("not read yet", listOf(elixir), driftNotice(drift(has = ModuleSdk("/sdk/elixir", null, isPinned = false), hasErlang = pinned)).lines)
        assertEquals(
            "both",
            listOf("$elixir hub's Internal Erlang SDK at /sdk/erlang is not mise's 29.0.6 at /erlang/29.0.6."),
            driftNotice(
                drift(
                    has = ModuleSdk("/sdk/elixir", "1.20.4-otp-29", isPinned = false),
                    hasErlang = ModuleSdk("/sdk/erlang", "29.0.6", isPinned = false),
                ),
            ).lines,
        )
    }

    fun testAPinNotInstalledSaysWhatToRunWhereAndOffersNothing() {
        val missing = ToolEntry("1.20.4", "/elixir/1.20.4", false)
        val notice = driftNotice(drift("hub", elixir = missing))

        assertEquals(listOf("mise specifies Elixir 1.20.4 for hub, which isn't installed: run `${mise.executable} install` in hub."), notice.lines)
        assertEquals(emptyList<SdkLink>(), linksOf(project, notice))
        assertEquals(
            "the modules that miss it together, and those that differ first",
            listOf(
                "web's Elixir SDK is 1.19.5 (Erlang 28.3), but mise specifies Elixir 1.20.4 and Erlang 29.0.6.",
                "mise specifies Elixir 1.20.4 for alpha and hub, which isn't installed: run `${mise.executable} install` in alpha.",
                "mise specifies Erlang 29.0.6 for beta, which isn't installed: run `${mise.executable} install` in beta.",
            ),
            driftNotice(
                drift("hub", elixir = missing),
                drift("alpha", elixir = missing),
                drift("beta", erlang = ToolEntry("29.0.6", "/erlang/29.0.6", false)),
                drift("web"),
            ).lines,
        )
    }

    fun testModulesThatMissDifferentVersionsAreEachToldWhereToInstallThem() {
        val elixir = ToolEntry("1.20.4", "/elixir/1.20.4", false)
        fun missing(module: String, erlang: String) = drift(module, elixir = elixir, erlang = ToolEntry(erlang, "/erlang/$erlang", false))

        assertEquals(
            listOf(
                "mise specifies Elixir 1.20.4 for alpha and web, which isn't installed: run `${mise.executable} install` in alpha.",
                "mise specifies Elixir 1.20.4 for hub, which isn't installed: run `${mise.executable} install` in hub.",
            ),
            driftNotice(missing("alpha", "28.3"), missing("hub", "29.0.6"), missing("web", "28.3")).lines,
        )
    }

    fun testDriftNamesItsToolManagerAsTheUserKnowsIt() {
        val fake = FakeToolManager("fake", "Fake Tool")
        val difference = drift(manager = fake)
        val missing = drift(manager = fake, elixir = ToolEntry("1.20.4", "/elixir/1.20.4", false))
        FakeToolManager.install(testRootDisposable, fake)
        fun lines(drift: PinDrift) = pinDriftNotice(answerOf(mapOf("hub" to working), mapOf("hub" to drift)), analysis = null)!!.lines

        assertEquals(listOf("hub's Elixir SDK is 1.19.5 (Erlang 28.3), but Fake Tool specifies Elixir 1.20.4 and Erlang 29.0.6."), lines(difference))
        assertEquals(listOf("Fake Tool specifies Elixir 1.20.4 for hub, which isn't installed: run `${fake.executable} install` in hub."), lines(missing))
    }
}

private const val WHY_TRUST =
    "This file can run code or change your environment, so mise won't use it until you trust its folder. " +
        "Until then, the plugin can't tell which Elixir and Erlang versions the project needs."
