package org.elixir_lang.tool_manager

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.testFramework.common.runAll
import kotlinx.coroutines.Job
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.writePick
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import java.awt.Component
import javax.swing.JPanel

/** Configures [targets] from [acting], returning the running flow. */
internal fun startConfiguring(project: Project, vararg targets: PinsTarget, acting: Component = JPanel()): Job =
    ToolManagerSdkCheckerService.getInstance(project).configure(targets.toList(), acting)

/** Configures [targets] and waits for the end of the flow. */
internal fun configureAndWait(project: Project, vararg targets: PinsTarget, acting: Component = JPanel()) {
    val job = startConfiguring(project, *targets, acting = acting)
    SdkFixtures.waitUntil("the flow ends", timeoutMillis = 30_000) { job.isCompleted }
}

/** Configures each of [pins]' modules from its own pins, as "Configure from <tool>" does, and waits. */
internal fun configureAndWait(project: Project, pins: Map<Module, ToolManagerVersions>) =
    configureAndWait(project, *pins.map { (module, versions) -> PinsTarget.OfModule(module, versions) }.toTypedArray())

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

        configureAndWait(project, PinsTarget.ProjectSdk(pins(install("27", "27.3.4")), listOf(alpha, beta)))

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

    fun testAnSdkPickedForAModuleWhileItIsConfiguredStays() {
        val alpha = elixirModule("alpha")

        configureWhile(PinsTarget.OfModule(alpha, pins(install("27", "27.3.4")))) { pick(alpha) }

        assertEquals(picked, sdkOf(alpha))
    }

    fun testAProjectSdkPickedWhileItIsConfiguredStays() {
        val alpha = createModule("alpha")

        configureWhile(PinsTarget.OfModule(alpha, pins(install("27", "27.3.4")))) { pick(alpha) }

        assertEquals(picked, ProjectRootManager.getInstance(project).projectSdk)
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

        configureWhile(PinsTarget.ProjectSdk(pins(install("27", "27.3.4")), listOf(alpha))) { pick(alpha) }

        assertEquals(elixirSdksAt(elixirHome).single(), ProjectRootManager.getInstance(project).projectSdk)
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

    /** An SDK the user picks, on no pin's install. */
    private val picked: Sdk by lazy {
        pairedElixir("Pins picked", elixirInstall("1.17.3", "26"), registeredErlang("Pins picked Erlang", install("26", "26.2.5")))
    }

    /** Gives [module] [picked], as the chooser does. */
    private fun pick(module: Module) = writePick(project, listOf(module), picked, optIns = null)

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

    /** Pins of the Elixir install, and of the Erlang at [erlangHome] unless it is null. */
    private fun pins(erlangHome: String?): ToolManagerVersions =
        versions(elixir = ToolEntry("1.18.4", elixirHome, true), erlang = erlangHome?.let { ToolEntry("pinned", it, true) })

    private fun sdkOf(module: Module): Sdk? = ReadAction.computeBlocking<Sdk?, Throwable> { ElixirSdkLookup.ownSdk(module)?.sdk }
}
