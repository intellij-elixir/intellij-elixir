package org.elixir_lang.tool_manager

import com.intellij.notification.Notification
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.SdkConfigurationUtil
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.text.StringUtil
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.testFramework.common.runAll
import kotlinx.coroutines.Job
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.capturedNotifications
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.RecordedChooser
import org.elixir_lang.sdk.choice.RowPick
import org.elixir_lang.sdk.choice.ScriptedSdkDialog
import org.elixir_lang.sdk.choice.SdkRowsAnswer
import org.elixir_lang.sdk.choice.writeAnswer
import org.elixir_lang.sdk.condition.click
import org.elixir_lang.sdk.condition.rescan
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import java.awt.Component
import javax.swing.JLabel
import javax.swing.JPanel

/** Configures [targets] from [acting], returning the running flow. */
internal fun startConfiguring(project: Project, vararg targets: PinsTarget, acting: Component = JPanel()): Job {
    val link = configureFromLink(targets.firstOrNull()?.pins?.displayName ?: "mise")

    return ToolManagerSdkCheckerService.getInstance(project).configure(targets.toList(), acting, link)
}

/** Configures [targets] and waits for the end of the flow. */
internal fun configureAndWait(project: Project, vararg targets: PinsTarget, acting: Component = JPanel()) {
    val job = startConfiguring(project, *targets, acting = acting)
    SdkFixtures.waitUntil("the flow ends", timeoutMillis = 30_000) { job.isCompleted }
}

/** Configures each of [pins]' modules from its own pins, as "Configure from <tool>" does, and waits. */
internal fun configureAndWait(project: Project, pins: Map<Module, ToolManagerVersions>) =
    configureAndWait(project, *pins.map { (module, versions) -> PinsTarget.OfModule(module, versions) }.toTypedArray())

/** The "Can't run" notifications posted while [configure] runs. */
internal fun cantRunNotices(project: Project, configure: () -> Unit): List<Notification> =
    capturedNotifications(project, configure).filter { textOf(it).startsWith("Can't run") }

/** The Elixir SDK [module] names, which none does while it inherits. */
internal fun sdkOf(module: Module): Sdk? = ReadAction.computeBlocking<Sdk?, Throwable> { ElixirSdkLookup.ownSdk(module)?.sdk }

internal fun textOf(notification: Notification): String = StringUtil.unescapeXmlEntities(notification.content)

/** What "Configure from <tool>" and its callers configure, and when. */
class ConfigureFromPinsTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private lateinit var elixirHome: String

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        elixirHome = elixirInstall("1.18.4", "27")
    }

    override fun tearDown() = runAll({ table.restore() }, { super.tearDown() })

    fun testTheClickReturnsBeforeTheWrite() {
        val alpha = elixirModule("alpha")

        val job = startConfiguring(project, PinsTarget.OfModule(alpha, pins(install("27", "27.3.4"))))

        assertFalse("still running", job.isCompleted)
        assertNull("nothing written yet", sdkOf(alpha))
        SdkFixtures.waitUntil("the flow ends") { job.isCompleted }
        assertEquals(elixirSdksAt(elixirHome).single(), sdkOf(alpha))
    }

    fun testModulesOnOneElixirWithDifferentErlangsEachGetTheirOwnPairing() {
        val alpha = elixirModule("alpha")
        val beta = elixirModule("beta")
        val erlang27 = install("27", "27.3.4")
        val erlang26 = install("26", "26.2.5")

        configureAndWait(project, linkedMapOf(alpha to pins(erlang27), beta to pins(erlang26)))

        assertPairedWithErlangAt(sdkOf(alpha)!!, erlang27)
        assertPairedWithErlangAt(sdkOf(beta)!!, erlang26)
    }

    fun testAProjectSdkTargetSetsTheProjectSdkItsModulesInherit() {
        val alpha = elixirModule("alpha").also { ModuleRootModificationUtil.setSdkInherited(it) }
        val beta = elixirModule("beta").also { ModuleRootModificationUtil.setSdkInherited(it) }

        configureAndWait(project, PinsTarget.ProjectSdk(pins(install("27", "27.3.4")), mapOf(alpha to emptyList(), beta to emptyList())))

        assertEquals(elixirSdksAt(elixirHome).single(), ProjectRootManager.getInstance(project).projectSdk)
        for (module in listOf(alpha, beta)) assertTrue(module.name, ModuleRootManager.getInstance(module).isSdkInherited)
    }

    fun testAnUmbrellaRootsAppsAreGivenItsEntry() {
        val root = elixirModule("umbrella")
        val app = elixirModule("app").also { ModuleRootModificationUtil.setSdkInherited(it) }

        configureAndWait(project, PinsTarget.OfModule(root, pins(install("27", "27.3.4")), listOf(app)))

        val sdk = elixirSdksAt(elixirHome).single()
        assertEquals(sdk, sdkOf(root))
        assertEquals(
            ElixirSdkAssignment.Entry.Named(sdk.name),
            ReadAction.computeBlocking<ElixirSdkAssignment.Entry, Throwable> { ElixirSdkAssignment.entry(app) },
        )
    }

    fun testTargetsNoPinDecidesAreToldTogetherWithALinkToTheChooser() {
        val recorded = RecordedChooser(testRootDisposable)
        val alpha = elixirModule("alpha").also { ModuleRootModificationUtil.setSdkInherited(it) }
        val beta = elixirModule("beta").also { ModuleRootModificationUtil.setSdkInherited(it) }
        val several = elixirModule("several")
        val decided = elixirModule("decided")
        val severalHome = elixirInstall("1.16.3", "26").also { twoSdksOnTheInstall(it, "Pins several") }
        val decidedHome = elixirInstall("1.17.3", "26")

        val told = toldWhileConfiguring(
            PinsTarget.ProjectSdk(pins(install("27", "27.3.4")), mapOf(alpha to emptyList())),
            PinsTarget.ProjectSdk(pins(install("26", "26.2.5")), mapOf(beta to emptyList())),
            PinsTarget.OfModule(several, versions(elixir = ToolEntry("1.16.3", severalHome, true))),
            PinsTarget.OfModule(decided, versions(elixir = ToolEntry("1.17.3", decidedHome, true), erlang = ToolEntry("26.2.5", install("26", "26.2.5"), true))),
        ).single()

        assertEquals(
            "Can't run 'Configure from mise': alpha and beta share the project SDK, but mise specifies different versions for them. " +
                "several: mise's Elixir 1.16.3 install has several SDKs.",
            textOf(told),
        )
        assertEmpty("nothing is asked", recorded.chooserAsked)
        assertNull(ProjectRootManager.getInstance(project).projectSdk)
        assertNull(sdkOf(several))
        assertEquals(elixirSdksAt(decidedHome).single(), sdkOf(decided))

        rescan(project)
        click(told, "Choose Elixir SDK...", project)

        assertEquals("over the click", "Choose Elixir SDK...", (recorded.chooserParents.single() as JLabel).text)
        assertEquals(listOf(listOf(alpha, beta, several)), recorded.chooserAsked)
    }

    fun testAPinThatFailsToRegisterLeavesTheProjectSdkItSharesAlone() =
        assertTheSharedProjectSdkIsLeftAlone(pins(SdkFixtures.fakeHome("erlang/pins-no-erl")))

    fun testAnUninstalledPinLeavesTheProjectSdkItSharesAlone() =
        assertTheSharedProjectSdkIsLeftAlone(
            versions(elixir = ToolEntry("1.18.4", elixirHome, true), erlang = ToolEntry("26.2.5", SdkFixtures.fakeHome("erlang/26.2.5"), false)),
        )

    fun testNoPageOpensForAModuleWhosePinsDifferFromAnothersOnTheProjectSdk() {
        val dialog = sdkDialog(registeredErlang("Pins page Erlang", install("27", "27.3.4")), testRootDisposable)

        assertTheSharedProjectSdkIsLeftAlone(versions(elixir = ToolEntry("1.17.3", elixirInstall("1.17.3", "26"), true)))

        assertEmpty(dialog.opened)
    }

    fun testAPinOfNoErlangLeavesTheProjectSdkItSharesAlone() = assertTheSharedProjectSdkIsLeftAlone(pins(null))

    fun testAProjectSdkNoModuleInheritsIsNamedInTheReport() {
        val told = toldWhileConfiguring(PinsTarget.ProjectSdk(pins(SdkFixtures.fakeHome("erlang/pins-no-erl")), emptyMap())).single()

        assertEquals(
            "Can't run 'Configure from mise': the project SDK: no SDK could be made of mise's Elixir 1.18.4 and Erlang pinned.",
            textOf(told),
        )
    }

    fun testAnUmbrellaRootInheritingTheProjectSdkIsNamedInTheReportWithoutItsApps() {
        val (root, app) = listOf("umbrella", "app").map { name -> elixirModule(name).also { ModuleRootModificationUtil.setSdkInherited(it) } }

        val told = toldWhileConfiguring(
            PinsTarget.ProjectSdk(pins(SdkFixtures.fakeHome("erlang/pins-no-erl")), mapOf(root to listOf(app))),
        ).single()

        assertEquals(
            "Can't run 'Configure from mise': umbrella: no SDK could be made of mise's Elixir 1.18.4 and Erlang pinned.",
            textOf(told),
        )
    }

    fun testARefusedSdkAndAPinThatFailsToRegisterAreToldTogether() {
        val refused = elixirModule("refused")
        val failing = elixirModule("failing")
        val refusedHome = elixirInstall("1.17.3", "26")
        SdkFixtures.register(SdkFixtures.elixirSdk("Pins unpaired", refusedHome))
        pairedElixir("Pins on the install", elixirHome, registeredErlang("Pins on the install's Erlang", install("27", "27.3.4")))

        val told = toldWhileConfiguring(
            PinsTarget.OfModule(refused, versions(elixir = ToolEntry("1.17.3", refusedHome, true))),
            PinsTarget.OfModule(failing, pins(SdkFixtures.fakeHome("erlang/pins-no-erl"))),
        ).single()

        assertEquals(
            "Can't run 'Configure from mise': failing: no SDK could be made of mise's Elixir 1.18.4 and Erlang pinned. " +
                "refused: Elixir SDK 'Pins unpaired' has no Erlang SDK.",
            textOf(told),
        )
        assertEquals(listOf("Choose Elixir SDK...", "Choose Erlang SDK..."), told.actions.map { it.templateText })
        assertNull(sdkOf(refused))
        assertNull(sdkOf(failing))
    }

    fun testAPinThatIsntInstalledChangesAndTellsNothing() {
        val recorded = RecordedChooser(testRootDisposable)
        val noElixir = elixirModule("no elixir")
        val noErlang = elixirModule("no erlang")
        pairedElixir("Pins on the install", elixirHome, registeredErlang("Pins on the install's Erlang", install("27", "27.3.4")))
        val before = ProjectJdkTable.getInstance().allJdks.toList()

        val told = toldWhileConfiguring(
            PinsTarget.OfModule(noElixir, versions(elixir = ToolEntry("1.19.0", SdkFixtures.fakeHome("elixir/1.19.0"), false))),
            PinsTarget.OfModule(
                noErlang,
                versions(elixir = ToolEntry("1.18.4", elixirHome, true), erlang = ToolEntry("26.2.5", SdkFixtures.fakeHome("erlang/26.2.5"), false)),
            ),
        )

        assertEmpty(told)
        assertEmpty(recorded.chooserAsked)
        assertSameElements(ProjectJdkTable.getInstance().allJdks.toList(), before)
        assertNull(sdkOf(noElixir))
        assertNull(sdkOf(noErlang))
    }

    fun testWithNoErlangPinTheNewSdksPageOpensOnceOverTheActingWindow() {
        val erlang = registeredErlang("Pins page Erlang", install("27", "27.3.4"))
        val dialog = sdkDialog(erlang, testRootDisposable)
        val alpha = elixirModule("alpha")
        val beta = elixirModule("beta")
        val acting = JPanel()

        configureAndWait(project, PinsTarget.OfModule(alpha, pins(null)), PinsTarget.OfModule(beta, pins(null)), acting = acting)

        val made = elixirSdksAt(elixirHome).single()
        assertEquals(listOf(ScriptedSdkDialog.Opened("Elixir 1.18.4-otp-27", made = true)), dialog.opened)
        assertSame(acting, dialog.parents.single())
        assertEquals(listOf(made, made), listOf(sdkOf(alpha), sdkOf(beta)))
    }

    fun testANewSdksCancelledPageChangesAndTellsNothing() {
        val dialog = sdkDialog(erlang = null, testRootDisposable)
        val alpha = elixirModule("alpha")

        val told = toldWhileConfiguring(PinsTarget.OfModule(alpha, pins(null)))

        assertSize(1, dialog.opened)
        assertEmpty(told)
        assertEmpty(elixirSdksAt(elixirHome))
        assertNull(sdkOf(alpha))
    }

    fun testAnSdkRemovedOnALaterModulesPageLeavesItsModuleAloneAndIsTold() {
        val recorded = RecordedChooser(testRootDisposable)
        val erlang27 = install("27", "27.3.4")
        val erlang26 = registeredErlang("Pins page Erlang", install("26", "26.2.5"))
        val alpha = elixirModule("alpha")
        val beta = elixirModule("beta")
        val betasHome = elixirInstall("1.17.3", "26")
        ScriptedSdkDialog(
            atOpen = { _, _ -> SdkConfigurationUtil.removeSdk(elixirSdksAt(elixirHome).single()) },
            save = { SdkFixtures.commitPairing(it, erlang26) },
        ).install(testRootDisposable)

        val told = toldWhileConfiguring(
            PinsTarget.OfModule(alpha, pins(erlang27)),
            PinsTarget.OfModule(beta, versions(elixir = ToolEntry("1.17.3", betasHome, true))),
        ).single()

        assertNull(sdkOf(alpha))
        assertEquals(elixirSdksAt(betasHome).single(), sdkOf(beta))
        assertEquals(
            "Can't run 'Configure from mise': alpha: the SDK for mise's Elixir 1.18.4 and Erlang pinned was removed.",
            textOf(told),
        )
        rescan(project)
        click(told, "Choose Elixir SDK...", project)
        assertEquals(listOf(listOf(alpha)), recorded.chooserAsked)
    }

    fun testASecondClickWhileTheFirstRunsOpensNoSecondPage() {
        val dialog = sdkDialog(erlang = null, testRootDisposable)
        val alpha = elixirModule("alpha")

        clickTogether(listOf(PinsTarget.OfModule(alpha, pins(null))), listOf(PinsTarget.OfModule(alpha, pins(null))))

        assertSize(1, dialog.opened)
    }

    fun testASecondClickWhileTheFirstRunsIsNotToldAgain() {
        val alpha = elixirModule("alpha")
        twoSdksOnTheInstall(elixirHome, "Pins several")

        val told = cantRunNotices(project) {
            clickTogether(listOf(PinsTarget.OfModule(alpha, pins(null))), listOf(PinsTarget.OfModule(alpha, pins(null))))
        }

        assertSize(1, told)
    }

    fun testAClickForAnotherModuleWhileTheFirstRunsIsConfiguredAfterIt() {
        val dialog = sdkDialog(registeredErlang("Pins page Erlang", install("27", "27.3.4")), testRootDisposable)
        val alpha = elixirModule("alpha")
        val beta = elixirModule("beta")

        clickTogether(listOf(PinsTarget.OfModule(alpha, pins(null))), listOf(PinsTarget.OfModule(beta, pins(null))))

        val made = elixirSdksAt(elixirHome).single()
        assertSize(1, dialog.opened)
        assertEquals(listOf(made, made), listOf(sdkOf(alpha), sdkOf(beta)))
    }

    fun testASecondClickIsToldThatItsPinsDifferFromTheOnesTheFirstIsConfiguring() {
        val alpha = createModule("alpha")
        val beta = createModule("beta")
        val erlang27 = install("27", "27.3.4")
        val erlang26 = install("26", "26.2.5")

        val told = cantRunNotices(project) {
            clickTogether(
                listOf(PinsTarget.OfModule(alpha, pins(erlang27))),
                listOf(PinsTarget.OfModule(alpha, pins(erlang27)), PinsTarget.OfModule(beta, pins(erlang26))),
            )
        }

        assertPairedWithErlangAt(ProjectRootManager.getInstance(project).projectSdk!!, erlang27)
        assertEquals(listOf(PINS_DIFFER), told.map(::textOf))
    }

    fun testAClickForAnotherModuleOnTheProjectSdkIsToldThatItsPinsDifferFromTheOnesBeingConfigured() {
        val alpha = createModule("alpha")
        val beta = createModule("beta")
        val erlang27 = install("27", "27.3.4")

        val told = cantRunNotices(project) {
            clickTogether(
                listOf(PinsTarget.OfModule(alpha, pins(erlang27))),
                listOf(PinsTarget.OfModule(beta, pins(install("26", "26.2.5")))),
            )
        }

        assertPairedWithErlangAt(ProjectRootManager.getInstance(project).projectSdk!!, erlang27)
        assertEquals(listOf(PINS_DIFFER), told.map(::textOf))
    }

    fun testAClickForAModuleOnItsOwnSdkIsNotToldAgainWhichPinsDiffer() {
        val alpha = createModule("alpha")
        val beta = createModule("beta")
        val gamma = elixirModule("gamma")
        val erlang27 = install("27", "27.3.4")

        val told = cantRunNotices(project) {
            clickTogether(
                listOf(PinsTarget.OfModule(alpha, pins(erlang27)), PinsTarget.OfModule(beta, pins(install("26", "26.2.5")))),
                listOf(PinsTarget.OfModule(gamma, pins(erlang27))),
            )
        }

        assertPairedWithErlangAt(sdkOf(gamma)!!, erlang27)
        assertEquals(listOf(PINS_DIFFER), told.map(::textOf))
    }

    fun testAModulePinnedAgainWhileItsOldPinsAreConfiguredTakesTheNewOnes() {
        val alpha = createModule("alpha")
        val erlang26 = install("26", "26.2.5")

        val told = cantRunNotices(project) {
            clickTogether(
                listOf(PinsTarget.OfModule(alpha, pins(install("27", "27.3.4")))),
                listOf(PinsTarget.OfModule(alpha, pins(erlang26))),
            )
        }

        assertPairedWithErlangAt(ProjectRootManager.getInstance(project).projectSdk!!, erlang26)
        assertEmpty(told)
    }

    fun testAModulePinnedAgainWhileItsOldPinsAreConfiguredIsComparedByTheNewOnes() {
        val alpha = createModule("alpha")
        val beta = createModule("beta")
        val erlang26 = install("26", "26.2.5")

        val told = cantRunNotices(project) {
            clickTogether(
                listOf(PinsTarget.OfModule(alpha, pins(install("27", "27.3.4")))),
                listOf(PinsTarget.OfModule(alpha, pins(erlang26))),
                listOf(PinsTarget.OfModule(beta, pins(erlang26))),
            )
        }

        assertPairedWithErlangAt(ProjectRootManager.getInstance(project).projectSdk!!, erlang26)
        assertEmpty(told)
    }

    fun testAModulePinnedBackWhileItsOtherPinsAreConfiguredEndsOnTheLastOnes() {
        val alpha = createModule("alpha")
        val erlang27 = install("27", "27.3.4")

        clickTogether(
            listOf(PinsTarget.OfModule(alpha, pins(erlang27))),
            listOf(PinsTarget.OfModule(alpha, pins(install("26", "26.2.5")))),
            listOf(PinsTarget.OfModule(alpha, pins(erlang27))),
        )

        assertPairedWithErlangAt(ProjectRootManager.getInstance(project).projectSdk!!, erlang27)
    }

    fun testAnSdkPickedForAModuleWhileItIsConfiguredStays() {
        val alpha = elixirModule("alpha")

        val told = cantRunNotices(project) {
            configureWhile(PinsTarget.OfModule(alpha, pins(install("27", "27.3.4")))) { pick(alpha) }
        }

        assertEquals(picked, sdkOf(alpha))
        assertEmpty(told)
    }

    fun testAProjectSdkPickedWhileItIsConfiguredStays() {
        val alpha = createModule("alpha")

        configureWhile(PinsTarget.OfModule(alpha, pins(install("27", "27.3.4")))) { pick(alpha) }

        assertEquals(picked, ProjectRootManager.getInstance(project).projectSdk)
    }

    fun testAProjectSdkPickedWhileItIsConfiguredForItsInheritorsStaysAndTheyKeepTheirs() {
        val alpha = elixirModule("alpha")
        val reader = createModule("reader")

        configureWhile(PinsTarget.ProjectSdk(pins(install("27", "27.3.4")), mapOf(alpha to emptyList()))) { pick(reader) }

        assertEquals(picked, ProjectRootManager.getInstance(project).projectSdk)
        assertFalse(ModuleRootManager.getInstance(alpha).isSdkInherited)
    }

    fun testAnAppPickedAnSdkWhileItsRootIsConfiguredKeepsIt() {
        val root = elixirModule("umbrella")
        val app = elixirModule("app").also { ModuleRootModificationUtil.setSdkInherited(it) }

        configureWhile(PinsTarget.OfModule(root, pins(install("27", "27.3.4")), listOf(app))) { pick(app) }

        assertEquals(elixirSdksAt(elixirHome).single(), sdkOf(root))
        assertEquals(picked, sdkOf(app))
    }

    fun testAModulePickedAnSdkWhileTheProjectSdkItInheritsIsConfiguredKeepsIt() {
        val alpha = elixirModule("alpha").also { ModuleRootModificationUtil.setSdkInherited(it) }

        configureWhile(PinsTarget.ProjectSdk(pins(install("27", "27.3.4")), mapOf(alpha to emptyList()))) { pick(alpha) }

        assertEquals(elixirSdksAt(elixirHome).single(), ProjectRootManager.getInstance(project).projectSdk)
        assertEquals(picked, sdkOf(alpha))
    }

    fun testAnUmbrellaRootPickedItsAppsSdkWhileTheProjectSdkItInheritsIsConfiguredKeepsItWithItsApp() {
        val root = elixirModule("umbrella").also { ModuleRootModificationUtil.setSdkInherited(it) }
        val app = elixirModule("app").also { ModuleRootModificationUtil.setModuleSdk(it, picked) }

        configureWhile(PinsTarget.ProjectSdk(pins(install("27", "27.3.4")), mapOf(root to listOf(app)))) { pick(root) }

        assertEquals(elixirSdksAt(elixirHome).single(), ProjectRootManager.getInstance(project).projectSdk)
        assertEquals(listOf(picked, picked), listOf(root, app).map(::sdkOf))
    }

    fun testAnAppPickedAnSdkWhileTheProjectSdkItsRootInheritsIsConfiguredKeepsIt() {
        val root = elixirModule("umbrella").also { ModuleRootModificationUtil.setSdkInherited(it) }
        val app = elixirModule("app").also { ModuleRootModificationUtil.setSdkInherited(it) }
        val other = elixirModule("other").also { ModuleRootModificationUtil.setModuleSdk(it, picked) }

        configureWhile(PinsTarget.ProjectSdk(pins(install("27", "27.3.4")), mapOf(root to listOf(app, other)))) { pick(app) }

        assertEquals(picked, sdkOf(app))
        for (module in listOf(root, other)) assertTrue(module.name, ModuleRootManager.getInstance(module).isSdkInherited)
    }

    fun testAModuleSetToInheritWhileItIsConfiguredKeepsInheriting() {
        val alpha = elixirModule("alpha").also { ModuleRootModificationUtil.setModuleSdk(it, null) }

        configureWhile(PinsTarget.OfModule(alpha, pins(install("27", "27.3.4")))) { ModuleRootModificationUtil.setSdkInherited(alpha) }

        assertTrue(ModuleRootManager.getInstance(alpha).isSdkInherited)
    }

    fun testAModuleGivenAnErlangSdkWhileItIsConfiguredKeepsIt() {
        val alpha = elixirModule("alpha").also { ModuleRootModificationUtil.setModuleSdk(it, null) }
        val erlang = registeredErlang("Pins own Erlang", install("26", "26.2.5"))

        configureWhile(PinsTarget.OfModule(alpha, pins(install("27", "27.3.4")))) {
            ModuleRootModificationUtil.setModuleSdk(alpha, erlang)
        }

        assertEquals(erlang, ModuleRootManager.getInstance(alpha).sdk)
    }

    fun testAnAppSetToInheritWhileItsRootIsConfiguredKeepsInheriting() {
        val root = elixirModule("umbrella")
        val app = elixirModule("app").also { ModuleRootModificationUtil.setModuleSdk(it, null) }

        configureWhile(PinsTarget.OfModule(root, pins(install("27", "27.3.4")), listOf(app))) {
            ModuleRootModificationUtil.setSdkInherited(app)
        }

        assertEquals(elixirSdksAt(elixirHome).single(), sdkOf(root))
        assertTrue(ModuleRootManager.getInstance(app).isSdkInherited)
    }

    fun testAModuleSetToNoSdkWhileTheProjectSdkItInheritsIsConfiguredKeepsNone() {
        val alpha = elixirModule("alpha").also { ModuleRootModificationUtil.setSdkInherited(it) }

        configureWhile(PinsTarget.ProjectSdk(pins(install("27", "27.3.4")), mapOf(alpha to emptyList()))) {
            ModuleRootModificationUtil.setModuleSdk(alpha, null)
        }

        assertEquals(elixirSdksAt(elixirHome).single(), ProjectRootManager.getInstance(project).projectSdk)
        assertFalse(ModuleRootManager.getInstance(alpha).isSdkInherited)
    }

    fun testAnotherSdkOfAModuleThatReadsTheProjectSdkIsNoPick() {
        val alpha = createModule("alpha").also { ModuleRootModificationUtil.setSdkInherited(it) }

        configureWhile(PinsTarget.OfModule(alpha, pins(install("27", "27.3.4")))) {
            ModuleRootModificationUtil.setModuleSdk(alpha, null)
        }

        assertEquals(elixirSdksAt(elixirHome).single(), ProjectRootManager.getInstance(project).projectSdk)
    }

    fun testAModulePickedAnSdkMeanwhileIsNotToldWhyItsPinsMadeNone() {
        val alpha = elixirModule("alpha")
        twoSdksOnTheInstall(elixirHome, "Pins several")

        assertEmpty(cantRunNotices(project) { configureWhile(PinsTarget.OfModule(alpha, pins(null))) { pick(alpha) } })
    }

    fun testModulesWhoseProjectSdkIsPickedAfterTheirPinsAreComparedAreNotToldThatTheyDiffer() {
        val alpha = createModule("alpha")
        val beta = createModule("beta")
        val gamma = elixirModule("gamma")
        picked // Registered before the page opens.
        ScriptedSdkDialog(atOpen = { _, _ -> pick(alpha) }, save = null).install(testRootDisposable)

        val told = toldWhileConfiguring(
            PinsTarget.OfModule(alpha, pins(install("27", "27.3.4"))),
            PinsTarget.OfModule(beta, pins(install("26", "26.2.5"))),
            PinsTarget.OfModule(gamma, pins(null)),
        )

        assertEmpty(told)
        assertEquals(picked, ProjectRootManager.getInstance(project).projectSdk)
    }

    fun testNoPageOpensForAModulePickedAnSdkMeanwhile() {
        val dialog = sdkDialog(erlang = null, testRootDisposable)
        val alpha = elixirModule("alpha")

        configureWhile(PinsTarget.OfModule(alpha, pins(null))) { pick(alpha) }

        assertEmpty(dialog.opened)
    }

    fun testNoPageOpensForAModulePickedAnSdkWhileItsNewSdkIsMade() {
        val dialog = sdkDialog(erlang = null, testRootDisposable)
        val alpha = elixirModule("alpha")
        picked // Registered before the flow runs.
        val clicked = ReadAction.computeBlocking<ClickedTarget, Throwable> { ClickedTarget(project, PinsTarget.OfModule(alpha, pins(null))) }
        var asked = 0

        runWithModalProgressBlocking(ModalTaskOwner.project(project), "Pins") {
            // The first ask is before the SDK is made, so the pick lands at the next one.
            ConfigureFromPins(project, JPanel()) { listOf(clicked).also { if (++asked == 2) pick(alpha) } }
                .configure(configureFromLink("mise"), "mise", listOf(clicked), listOf(clicked))
        }

        assertEmpty(dialog.opened)
        assertEquals(picked, sdkOf(alpha))
    }

    fun testAModulesSdkRenamedWhileItIsConfiguredIsNoPick() {
        val alpha = elixirModule("alpha")
        pick(alpha)

        configureWhile(PinsTarget.OfModule(alpha, pins(install("27", "27.3.4")))) {
            SdkFixtures.renameInTable(picked.name, "Pins renamed")
            assertEquals("the module's SDK, renamed", "Pins renamed", ElixirSdkLookup.ownSdk(alpha)?.name)
        }

        assertEquals(elixirSdksAt(elixirHome).single(), sdkOf(alpha))
    }

    fun testAClickAfterAPickIsConfiguredWhileTheOneBeforeItRuns() {
        val alpha = elixirModule("alpha")
        val target = PinsTarget.OfModule(alpha, pins(install("27", "27.3.4")))
        lateinit var second: Job

        configureWhile(target) {
            pick(alpha)
            second = startConfiguring(project, target)
        }

        SdkFixtures.waitUntil("the second flow ends", timeoutMillis = 30_000) { second.isCompleted }
        assertEquals(elixirSdksAt(elixirHome).single(), sdkOf(alpha))
    }

    fun testAModuleClickedAgainWithOtherPinsIsNotGivenTheEarlierOnes() {
        val alpha = elixirModule("alpha")

        clickTogether(
            listOf(PinsTarget.OfModule(alpha, pins(install("27", "27.3.4")))),
            listOf(PinsTarget.OfModule(alpha, versions(elixir = ToolEntry("1.17.3", "/nowhere", false)))),
        )

        assertNull(sdkOf(alpha))
    }

    fun testAModuleClickedWhileTheProjectSdkItAloneInheritsIsConfiguredLeavesThatToItsPins() {
        val alpha = elixirModule("alpha").also { ModuleRootModificationUtil.setSdkInherited(it) }
        val erlang27 = install("27", "27.3.4")
        val erlang26 = install("26", "26.2.5")

        clickTogether(
            listOf(PinsTarget.ProjectSdk(pins(erlang27), mapOf(alpha to emptyList()))),
            listOf(PinsTarget.OfModule(alpha, pins(erlang26))),
        )

        assertPairedWithErlangAt(ProjectRootManager.getInstance(project).projectSdk!!, erlang27)
        assertPairedWithErlangAt(sdkOf(alpha)!!, erlang26)
    }

    fun testTheProjectSdkClickedAgainForMoreModulesGoesByTheNewerPins() {
        val (alpha, beta) = listOf("alpha", "beta").map { name -> elixirModule(name).also { ModuleRootModificationUtil.setSdkInherited(it) } }
        val erlang26 = install("26", "26.2.5")

        val told = cantRunNotices(project) {
            clickTogether(
                listOf(PinsTarget.ProjectSdk(pins(install("27", "27.3.4")), mapOf(alpha to emptyList()))),
                listOf(PinsTarget.ProjectSdk(pins(erlang26), mapOf(alpha to emptyList(), beta to emptyList()))),
            )
        }

        assertEmpty(told.map(::textOf))
        assertPairedWithErlangAt(ProjectRootManager.getInstance(project).projectSdk!!, erlang26)
    }

    fun testTheProjectSdkClickedAgainForFewerModulesKeepsTheEarlierPinsAsTheLaterDiffer() {
        val (alpha, beta) = listOf("alpha", "beta").map { name -> elixirModule(name).also { ModuleRootModificationUtil.setSdkInherited(it) } }
        val erlang27 = install("27", "27.3.4")

        val told = cantRunNotices(project) {
            clickTogether(
                listOf(PinsTarget.ProjectSdk(pins(erlang27), mapOf(alpha to emptyList(), beta to emptyList()))),
                listOf(PinsTarget.ProjectSdk(pins(install("26", "26.2.5")), mapOf(alpha to emptyList()))),
            )
        }

        assertPairedWithErlangAt(ProjectRootManager.getInstance(project).projectSdk!!, erlang27)
        assertEquals(listOf(PINS_DIFFER), told.map(::textOf))
    }

    fun testAModuleWhoseConfiguringHasEndedIsConfiguredAgainWhileAnothersRuns() {
        val alpha = elixirModule("alpha")
        val beta = elixirModule("beta")
        twoSdksOnTheInstall(elixirHome, "Pins several")
        val betasPins = versions(elixir = ToolEntry("1.17.3", elixirInstall("1.17.3", "26"), true))
        val jobs = mutableListOf<Job>()
        ScriptedSdkDialog(
            atOpen = { _, _ -> jobs += startConfiguring(project, PinsTarget.OfModule(alpha, pins(null))) },
            save = null,
        ).install(testRootDisposable)

        val told = cantRunNotices(project) {
            jobs += startConfiguring(project, PinsTarget.OfModule(alpha, pins(null)))
            jobs += startConfiguring(project, PinsTarget.OfModule(beta, betasPins))
            SdkFixtures.waitUntil("the flows end", timeoutMillis = 30_000) { jobs.all { it.isCompleted } }
        }

        assertSize(2, told)
    }

    fun testAModuleWhoseNewSdkIsCancelledIsConfiguredAgainWhileTheRestAre() {
        val alpha = elixirModule("alpha")
        val beta = elixirModule("beta")
        val betasPins = versions(elixir = ToolEntry("1.17.3", elixirInstall("1.17.3", "26"), true))
        val jobs = mutableListOf<Job>()
        val opened = mutableListOf<String>()
        ScriptedSdkDialog(
            atOpen = { _, sdk ->
                opened += sdk.name
                if (opened.size == 2) jobs += startConfiguring(project, PinsTarget.OfModule(alpha, pins(null)))
            },
            save = null,
        ).install(testRootDisposable)

        jobs += startConfiguring(project, PinsTarget.OfModule(alpha, pins(null)), PinsTarget.OfModule(beta, betasPins))
        SdkFixtures.waitUntil("the flows end", timeoutMillis = 30_000) { jobs.all { it.isCompleted } }

        assertEquals(listOf("Elixir 1.18.4-otp-27", "Elixir 1.17.3-otp-26", "Elixir 1.18.4-otp-27"), opened)
    }

    fun testAClickAfterTheProjectSdkIsPickedIsNotToldThatItsPinsDifferFromTheOnesBeforeIt() {
        val alpha = createModule("alpha")
        val beta = createModule("beta")
        val erlang26 = install("26", "26.2.5")
        val jobs = mutableListOf<Job>()

        val told = cantRunNotices(project) {
            configureWhile(PinsTarget.OfModule(alpha, pins(install("27", "27.3.4")))) {
                pick(alpha)
                jobs += startConfiguring(project, PinsTarget.OfModule(beta, pins(erlang26)))
            }
            SdkFixtures.waitUntil("the flows end", timeoutMillis = 30_000) { jobs.all { it.isCompleted } }
        }

        assertEmpty(told)
        assertPairedWithErlangAt(ProjectRootManager.getInstance(project).projectSdk!!, erlang26)
    }

    fun testAModulePinnedAgainAsTheOneItSharesTheProjectSdkWithIsNotToldThatTheyDiffer() {
        val alpha = createModule("alpha")
        val beta = createModule("beta")
        val erlang26 = install("26", "26.2.5")

        val told = cantRunNotices(project) {
            clickTogether(
                listOf(PinsTarget.OfModule(alpha, pins(install("27", "27.3.4"))), PinsTarget.OfModule(beta, pins(erlang26))),
                listOf(PinsTarget.OfModule(alpha, pins(erlang26))),
            )
        }

        assertEmpty(told)
        assertPairedWithErlangAt(ProjectRootManager.getInstance(project).projectSdk!!, erlang26)
    }

    fun testAnAppClickedWhileItsRootIsConfiguredEndsOnItsOwnPins() {
        val root = elixirModule("umbrella")
        val app = elixirModule("app").also { ModuleRootModificationUtil.setSdkInherited(it) }
        val erlang26 = install("26", "26.2.5")

        clickTogether(
            listOf(PinsTarget.OfModule(root, pins(install("27", "27.3.4")), listOf(app))),
            listOf(PinsTarget.OfModule(app, pins(erlang26))),
        )

        assertPairedWithErlangAt(sdkOf(app)!!, erlang26)
    }

    fun testAnUmbrellaRootClickedAgainWithoutItsAppGoesByTheNewerPinsAndTheAppKeepsItsEntry() {
        val root = elixirModule("umbrella")
        val app = elixirModule("app").also { ModuleRootModificationUtil.setSdkInherited(it) }
        val erlang26 = install("26", "26.2.5")
        fun appsEntry() = ReadAction.computeBlocking<ElixirSdkAssignment.Entry, Throwable> { ElixirSdkAssignment.entry(app) }
        val before = appsEntry()

        clickTogether(
            listOf(PinsTarget.OfModule(root, pins(install("27", "27.3.4")), listOf(app))),
            listOf(PinsTarget.OfModule(root, pins(erlang26))),
        )

        assertPairedWithErlangAt(sdkOf(root)!!, erlang26)
        assertEquals(before, appsEntry())
    }

    fun testANoticeCallsTheToolManagerByItsDisplayName() {
        FakeToolManager("a", "A").install(testRootDisposable)
        twoSdksOnTheInstall(elixirHome, "Pins several")
        val pins = versions(toolManagerName = "a", elixir = ToolEntry("1.18.4", elixirHome, true))

        val told = toldWhileConfiguring(PinsTarget.OfModule(elixirModule("alpha"), pins))

        assertEquals("Can't run 'Configure from A': alpha: A's Elixir 1.18.4 install has several SDKs.", textOf(told.single()))
    }

    /** An SDK the user picks, on no pin's install. */
    private val picked: Sdk by lazy {
        pairedElixir("Pins picked", elixirInstall("1.17.3", "26"), registeredErlang("Pins picked Erlang", install("26", "26.2.5")))
    }

    /** Gives [module] [picked], as the chooser does. */
    private fun pick(module: Module) = writeAnswer(project, SdkRowsAnswer(null, mapOf(module to RowPick.Own(picked)), null))

    /** Configures [target], runs [meanwhile] before the flow can write, and waits for its end. */
    private fun configureWhile(target: PinsTarget, meanwhile: () -> Unit) {
        picked // Registering it can run the EDT's queue, and the flow with it.
        val job = startConfiguring(project, target)
        meanwhile()
        SdkFixtures.waitUntil("the flow ends", timeoutMillis = 30_000) { job.isCompleted }
    }

    /** Configures each of [clicks]' targets before the flow of the one before has begun, and waits for them all. */
    private fun clickTogether(vararg clicks: List<PinsTarget>) {
        val jobs = clicks.map { startConfiguring(project, *it.toTypedArray()) }
        SdkFixtures.waitUntil("the flows end", timeoutMillis = 30_000) { jobs.all { it.isCompleted } }
    }

    /** With "alpha" pinned to [pins] and "beta" to an installed Erlang, both reading the project SDK, neither is given one. */
    private fun assertTheSharedProjectSdkIsLeftAlone(pins: ToolManagerVersions) {
        val alpha = createModule("alpha")
        val beta = createModule("beta")

        val told = toldWhileConfiguring(PinsTarget.OfModule(alpha, pins), PinsTarget.OfModule(beta, pins(install("26", "26.2.5"))))

        assertNull(ProjectRootManager.getInstance(project).projectSdk)
        assertEquals(listOf(PINS_DIFFER), told.map(::textOf))
    }

    /** Configures [targets], and gives the "Can't run" notifications posted. */
    private fun toldWhileConfiguring(vararg targets: PinsTarget): List<Notification> =
        cantRunNotices(project) { configureAndWait(project, *targets) }

    /** Pins of the Elixir install, and of the Erlang at [erlangHome] unless it is null. */
    private fun pins(erlangHome: String?): ToolManagerVersions =
        versions(elixir = ToolEntry("1.18.4", elixirHome, true), erlang = erlangHome?.let { ToolEntry("pinned", it, true) })

    private companion object {
        const val PINS_DIFFER = "Can't run 'Configure from mise': alpha and beta share the project SDK, but mise specifies different versions for them."
    }
}
