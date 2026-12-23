package org.elixir_lang.tool_manager

import com.intellij.facet.FacetManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.text.StringUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.common.runAll
import junit.framework.TestCase.assertTrue
import org.elixir_lang.Facet
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.capturedNotifications
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.SdkFixtures.storedErlangHome
import org.elixir_lang.sdk.SdkRegistrar
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.choice.RecordedChooser
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.sdk.condition.deleteOnDisk
import org.elixir_lang.sdk.condition.otpMismatch
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.sdk.wsl.wslCompat

/** The table's Elixir SDKs at [home]. */
internal fun elixirSdksAt(home: String): List<Sdk> = ProjectJdkTable.getInstance().allJdks.filter { SdkRegistrar.onInstall(it, home) }

/** Asserts that [sdk] is paired with the Erlang SDK at [erlangHome]. */
internal fun assertPairedWithErlangAt(sdk: Sdk, erlangHome: String) =
    assertTrue("paired with the Erlang at $erlangHome: ${storedErlangHome(sdk)}", wslCompat.pathsEqualWslAware(storedErlangHome(sdk), erlangHome))

/** An Erlang SDK named [name] at [home], in the table. */
internal fun registeredErlang(name: String, home: String): Sdk = SdkFixtures.register(SdkFixtures.erlangSdk(name, home))

/** An Elixir SDK named [name] at [elixirHome], in the table, paired with [erlang]. */
internal fun pairedElixir(name: String, elixirHome: String, erlang: Sdk): Sdk =
    SdkFixtures.commitPairing(SdkFixtures.register(SdkFixtures.elixirSdk(name, elixirHome)), erlang)

/** Two Elixir SDKs at [elixirHome], named from [prefix], each paired with an Erlang SDK of its own. */
internal fun twoSdksOnTheInstall(elixirHome: String, prefix: String): List<Sdk> =
    listOf(install("27", "27.3.4"), install("26", "26.2.5")).mapIndexed { index, erlangHome ->
        pairedElixir("$prefix Elixir $index", elixirHome, registeredErlang("$prefix Erlang $index", erlangHome))
    }

class ToolManagerSdkAssignmentTest : HeavyTestCase() {
    private val checker get() = ToolManagerSdkChecker(project)
    private lateinit var table: SdkFixtures.TableSnapshot

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        // As a module IntelliJ IDEA creates; a test module has no SDK entry.
        ModuleRootModificationUtil.setSdkInherited(module)
    }

    override fun tearDown() = runAll({ table.restore() }, { super.tearDown() })

    private fun sdk(name: String) = SdkFixtures.register(SdkFixtures.elixirSdk(name, fakeHome("elixir/$name")), testRootDisposable)

    private fun assign(sdk: Sdk) = WriteAction.runAndWait<Throwable> { ElixirSdkAssignment.assign(module, sdk) }

    /** This module is no `ELIXIR_MODULE`, so the pick is the project SDK, which the module inherits. */
    private fun assertProjectSdkInherited(sdk: Sdk) {
        assertEquals(sdk, ProjectRootManager.getInstance(project).projectSdk)
        assertTrue(ModuleRootManager.getInstance(module).isSdkInherited)
    }

    /** IntelliJ IDEA never reads a facet a small IDE left, so the facet is not touched. */
    fun testAnElixirFacetTheModuleAlreadyHasIsLeftAlone() {
        val facet = FacetModelFixtures.facet(module)
        val before = sdk("before")
        val after = sdk("after")
        FacetModelFixtures.assign(module, before)

        assign(after)

        assertProjectSdkInherited(after)
        assertEquals(before, facet.sdk)
    }

    fun testAModuleWithoutAnElixirFacetIsGivenNone() {
        val after = sdk("after")

        assign(after)

        assertProjectSdkInherited(after)
        assertNull(FacetManager.getInstance(module).getFacetByType(Facet.ID))
    }

    private fun projectJdk(): Sdk = SdkFixtures.projectJdk(project, "Tool manager JDK", testRootDisposable)

    private fun inheritingModule(name: String): Module = createModule(name).also { ModuleRootModificationUtil.setSdkInherited(it) }

    fun testAModuleInheritingAProjectJdkKeepsIt() {
        val jdk = projectJdk()
        val java = inheritingModule("Tool manager Java module")
        val pick = sdk("pick")

        assign(pick)

        assertEquals(pick, ProjectRootManager.getInstance(project).projectSdk)
        assertSame(jdk, ModuleRootManager.getInstance(module).sdk)
        assertSame(jdk, ModuleRootManager.getInstance(java).sdk)
    }

    fun testAFacetModuleInheritingAProjectJdkKeepsIt() {
        val jdk = projectJdk()
        val facetModule = SdkFixtures.inheritingFacetModule(createModule("Tool manager facet module"))

        assign(sdk("pick"))

        assertFalse(ModuleRootManager.getInstance(facetModule).isSdkInherited)
        assertSame(jdk, ModuleRootManager.getInstance(facetModule).sdk)
    }

    fun testWithNoProjectSdkNoOtherModuleIsGivenAnEntry() {
        val other = inheritingModule("Tool manager other module")
        val pick = sdk("pick")

        assign(pick)

        assertProjectSdkInherited(pick)
        assertTrue(ModuleRootManager.getInstance(other).isSdkInherited)
    }

    /** Two modules that read the one project SDK, pinned to different installs: which is meant can't be told. */
    fun testModulesPinnedToDifferentInstallsAskTheChooserOnce() {
        val other = createModule("Tool manager picked pin")
        val (homes, pins) = pinnedToTwoInstalls(other)
        val recorded = RecordedChooser(testRootDisposable) { state -> state.entries.single { SdkRegistrar.onInstall(it.sdk, homes[1]) } }

        configureAndWait(project, pins)

        assertEquals(listOf(listOf(module, other)), recorded.chooserAsked)
        assertProjectSdkInherited(elixirSdksAt(homes[1]).single())
    }

    fun testModulesPinnedToDifferentInstallsLeaveTheProjectSdkWhenTheChooserIsCancelled() {
        RecordedChooser(testRootDisposable)
        val (homes, pins) = pinnedToTwoInstalls(createModule("Tool manager other pin"))

        configureAndWait(project, pins)

        assertNull(ProjectRootManager.getInstance(project).projectSdk)
        homes.forEach { home -> assertEquals(home, 1, elixirSdksAt(home).size) }
    }

    fun testModulesPinnedToOneInstallSetTheProjectSdk() {
        val recorded = RecordedChooser(testRootDisposable)
        val other = createModule("Tool manager same pin")
        val home = elixirInstall("1.18.4", "27")
        val pin = pin(home, install("27", "27.3.4"))

        configureAndWait(project, linkedMapOf(module to pin, other to pin))

        assertProjectSdkInherited(elixirSdksAt(home).single())
        assertEmpty(recorded.chooserAsked)
    }

    /** Modules sharing the project SDK pinned apart, and a module of its own pinned to an install with several SDKs. */
    fun testUndecidedGroupsAskTheChooserOnce() {
        val recorded = RecordedChooser(testRootDisposable)
        val other = createModule("Tool manager other pin")
        val (_, pins) = pinnedToTwoInstalls(other)
        val elixirModule = elixirModule("Tool manager several")
        val severalHome = elixirInstall("1.16.3", "26")
        twoSdksOnTheInstall(severalHome, "Tool manager several")

        configureAndWait(project, pins + (elixirModule to versions(elixir = ToolEntry("pinned", severalHome, true))))

        assertEquals(listOf(listOf(module, other, elixirModule)), recorded.chooserAsked)
    }

    fun testAnUnpairedSdkOnThePinnedInstallIsNotAssigned() {
        val home = unpairedInstall()

        assertNotAssigned(home, "Elixir SDK 'Tool manager unpaired' has no Erlang SDK.")
    }

    fun testAnSdkWhoseErlangSdkIsGoneFromTheTableIsNotAssigned() {
        val home = elixirInstall("1.18.4", "27")
        val orphan = SdkFixtures.register(SdkFixtures.elixirSdk("Tool manager orphan", home))
        SdkFixtures.commitPairing(orphan, "Tool manager removed Erlang")

        assertNotAssigned(home, "Elixir SDK 'Tool manager orphan' has no Erlang SDK.")
    }

    fun testAnSdkWhoseErlangHomeIsGoneIsNotAssigned() {
        val home = elixirInstall("1.18.4", "27")
        val erlangHome = install("27", "27.3.4")
        pairedElixir("Tool manager stale", home, registeredErlang("Tool manager deleted Erlang", erlangHome))
        deleteOnDisk(erlangHome)

        assertNotAssigned(
            home,
            "Elixir SDK 'Tool manager stale': its Erlang SDK 'Tool manager deleted Erlang' has no files.",
        )
    }

    fun testARefusedInstallLeavesTheOtherInstallAssigned() {
        val refused = elixirModule("Tool manager refused pin")
        val working = elixirModule("Tool manager working pin")
        val before = sdk("before")
        ModuleRootModificationUtil.setModuleSdk(refused, before)
        val refusedHome = unpairedInstall()
        val (workingHome, pick) = pairedInstall()

        val told = cantRunWhenConfiguring(refused to elixirPin(refusedHome), working to elixirPin(workingHome))

        assertSame(before, ModuleRootManager.getInstance(refused).sdk)
        assertSame(pick, ModuleRootManager.getInstance(working).sdk)
        assertEquals(listOf(cantRun("Elixir SDK 'Tool manager unpaired' has no Erlang SDK.")), told)
    }

    /** A mismatch warns and never refuses. */
    fun testAnSdkWithAnOtpMismatchIsAssigned() {
        val home = elixirInstall("1.18.4", "27")
        val erlang = registeredErlang("Tool manager OTP 26", install("26", "26.2.5"))
        val mismatched = pairedElixir("Tool manager mismatched", home, erlang)
        assertNotNull(ReadAction.computeBlocking<Any?, Throwable> { SdkConditions.of(mismatched).otpMismatch })

        val told = cantRunWhenConfiguring(module to elixirPin(home))

        assertProjectSdkInherited(mismatched)
        assertEmpty(told)
    }

    /** The refused install still counts towards the pins disagreeing. */
    fun testModulesSharingTheProjectSdkPinnedApartStillAskWhenOneInstallIsRefused() {
        val recorded = RecordedChooser(testRootDisposable)
        val other = createModule("Tool manager other pin")
        val refusedHome = unpairedInstall()
        val (workingHome, _) = pairedInstall()

        configureAndWait(project, linkedMapOf(module to elixirPin(refusedHome), other to elixirPin(workingHome)))

        assertEquals(listOf(listOf(module, other)), recorded.chooserAsked)
        assertNull(ProjectRootManager.getInstance(project).projectSdk)
    }

    /** A new install with the Elixir SDK "Tool manager unpaired" on it, paired with no Erlang SDK. */
    private fun unpairedInstall(): String =
        elixirInstall("1.18.4", "27").also { SdkFixtures.register(SdkFixtures.elixirSdk("Tool manager unpaired", it)) }

    /** A new install, and the working Elixir SDK on it. */
    private fun pairedInstall(): Pair<String, Sdk> {
        val home = elixirInstall("1.17.3", "26")
        val erlang = registeredErlang("Tool manager Erlang", install("26", "26.2.5"))

        return home to pairedElixir("Tool manager paired", home, erlang)
    }

    /** Each row shows the version its mismatch was decided on, not the one the SDK was saved with. */
    fun testARowShowsTheVersionItsDecisionRead() {
        val erlangHome = install("27", "27.3.4")
        val elixirHome = elixirInstall("1.18.4", "27")
        val erlang = registeredErlang("Tool manager upgraded Erlang", erlangHome)
        val elixir = pairedElixir("Tool manager upgraded Elixir", elixirHome, erlang)
        SdkVersionsFiller.fillIfUnreadBlocking(listOf(elixirHome, erlangHome), heldBy = testRootDisposable)
        // As saved before each home was upgraded in place.
        SdkFixtures.commit(elixir) { versionString = "mise Elixir 1.14.5 (OTP 26)" }
        SdkFixtures.commit(erlang) { versionString = "mise Erlang 26.2.5" }
        val upgraded = elixirModule("Tool manager upgraded")
        PsiTestUtil.addContentRoot(upgraded, tempDir.createVirtualDir())
        ModuleRootModificationUtil.setModuleSdk(upgraded, elixir)
        val data = ReadAction.computeBlocking<List<ToolManagerSdkChecker.ModuleCheckData>, Throwable> { checker.collectModuleCheckData() }.single { it.moduleName == upgraded.name }
        val pins = versions(elixir = ToolEntry("1.19.0", fakeHome("mise/elixir/1.19.0"), true), erlang = ToolEntry("28.0", fakeHome("mise/erlang/28.0"), true))

        val (_, tables) = checker.detectMismatchIssues(listOf(data), mapOf(data.contentRoot!! to ToolManagerResult.Success(pins)), emptyMap())

        assertEquals(listOf("1.18.4-otp-27", "27.3.4"), tables.getValue(upgraded.name).rows.map { it.configuredVersion })
    }

    /** A pin of the Elixir install at [home] alone, so the SDK already on it is the one configured. */
    private fun elixirPin(home: String): ToolManagerVersions = versions(elixir = ToolEntry("pinned", home, true))

    private fun cantRun(why: String) = NotificationType.ERROR to "Can't run 'Configure from mise': $why"

    /** Configures from [pins], and gives each "Can't run" notice it posts, as its type and text. */
    private fun cantRunWhenConfiguring(vararg pins: Pair<Module, ToolManagerVersions>): List<Pair<NotificationType, String>> =
        capturedNotifications(project) { configureAndWait(project, linkedMapOf(*pins)) }
            .map { it.type to StringUtil.unescapeXmlEntities(it.content) }
            .filter { (_, text) -> text.startsWith("Can't run") }

    /** Configures [module] from a pin of the install at [home], and asserts it keeps its SDK and is told [why]. */
    private fun assertNotAssigned(home: String, why: String) {
        val before = sdk("before")
        assign(before)

        val told = cantRunWhenConfiguring(module to elixirPin(home))

        assertProjectSdkInherited(before)
        assertEquals(listOf(cantRun(why)), told)
    }

    /** Two installs' homes, and [module] and [other] each pinned to one of them. */
    private fun pinnedToTwoInstalls(other: Module): Pair<List<String>, Map<Module, ToolManagerVersions>> {
        val homes = listOf(elixirInstall("1.18.4", "27"), elixirInstall("1.17.3", "26"))
        return homes to linkedMapOf(module to pin(homes[0], install("27", "27.3.4")), other to pin(homes[1], install("26", "26.2.5")))
    }

    private fun pin(elixirHome: String, erlangHome: String): ToolManagerVersions =
        versions(elixir = ToolEntry("pinned", elixirHome, true), erlang = ToolEntry("pinned", erlangHome, true))
}
