package org.elixir_lang.sdk.condition

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.psi.PsiManager
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import com.intellij.testFramework.registerOrReplaceServiceInstance
import junit.framework.TestCase.assertNull
import junit.framework.TestCase.assertTrue
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.facet.SmallIdeFacetHeavyTestCase
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.logs.expectReadAccessErrorOffLock
import org.elixir_lang.junit.read
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.condition.NoErlangSdk.Reason.FilesGone
import org.elixir_lang.sdk.condition.NoErlangSdk.Reason.NotFound
import org.elixir_lang.sdk.condition.NoErlangSdk.Reason.Unpaired
import org.elixir_lang.sdk.condition.SdkCondition.Refused
import org.elixir_lang.sdk.condition.SdkCondition.Runs
import org.elixir_lang.sdk.elixir.ElixirSdkMutation
import org.elixir_lang.sdk.elixir.ElixirVersions
import org.elixir_lang.sdk.elixir.OtpMajor
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.WslCompatService
import java.io.File
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType

private const val DISTRIBUTION = "Ubuntu-22.04"
private const val WSL_ELIXIR_HOME = "//wsl.localhost/$DISTRIBUTION/usr/lib/elixir"
private const val WSL_ERLANG_HOME = "//wsl.localhost/$DISTRIBUTION/usr/lib/erlang"

/** A WSL distribution that isn't installed, so a home in it can't be reached. */
private fun HeavyTestCase.removeTheDistribution() {
    val mock = MockWslCompatService()
    val wsl = object : WslCompatService by mock {
        override fun isReachable(path: String): Boolean = !isWslUncPath(path)
        override fun getDistributionByWindowsUncPath(path: String?) = mock.getDistributionByWindowsUncPath(path)
    }
    ApplicationManager.getApplication().registerOrReplaceServiceInstance(WslCompatService::class.java, wsl, testRootDisposable)
}

/** Deletes [home] on disk and refreshes its folder, as an uninstall seen by the IDE. */
internal fun deleteOnDisk(home: String) {
    val parent = LocalFileSystem.getInstance().refreshAndFindFileByPath(File(home).parent)!!
    assertTrue("deleted $home", FileUtil.delete(File(home)))
    VfsUtil.markDirtyAndRefresh(false, false, true, parent)
    assertNull("the VFS no longer has $home", LocalFileSystem.getInstance().findFileByPath(home))
}

/** An Elixir SDK [name] on a home on disk, paired with an Erlang SDK on a home on disk. */
private fun HeavyTestCase.paired(name: String): Pair<Sdk, Sdk> =
    SdkFixtures.registerPaired(name, SdkFixtures.erlangHome("27", "27.3.4"), SdkFixtures.elixirHome("1.18.4"), testRootDisposable)

/** An Elixir SDK on a home on disk, paired by [pair], which is given the Elixir SDK. */
private fun HeavyTestCase.elixirPairedBy(name: String, pair: (Sdk) -> Unit): Sdk =
    SdkFixtures.register(SdkFixtures.elixirSdk(name, SdkFixtures.elixirHome("1.18.4")), testRootDisposable).also(pair)

private fun HeavyTestCase.erlang(name: String, home: String?): Sdk =
    SdkFixtures.register(
        if (home == null) ProjectJdkImpl(name, ErlangSdkType.instance) else SdkFixtures.erlangSdk(name, home),
        testRootDisposable,
    )

private fun of(module: Module): SdkCondition = read { SdkConditions.of(module) }

private fun of(sdk: Sdk): SdkCondition = read { SdkConditions.of(sdk) }

private fun covers(module: Module): Boolean = read { SdkConditions.covers(module) }

/** IntelliJ IDEA: a module reads its own Elixir entry, else the project SDK. */
class SdkConditionsTest : HeavyTestCase() {
    private fun setModuleSdk(module: Module, sdk: Sdk) = ModuleRootModificationUtil.setModuleSdk(module, sdk)

    /** An Elixir 1.20.4 built for OTP 29, paired with Erlang 28.3. */
    private fun otpMismatched(): Pair<Sdk, Sdk> {
        val erlangHome = SdkFixtures.erlangHome("28", "28.3")
        val elixirHome = SdkFixtures.elixirHome("1.20.4")
        val pair = SdkFixtures.registerPaired("Mismatched", erlangHome, elixirHome, testRootDisposable)
        // The registration's own read of the homes would overwrite the versions set below.
        SdkFixtures.waitForRegistrationFills()
        SdkVersionsStore.getInstance().setElixirVersions(elixirHome, ElixirVersions("1.20.4", OtpMajor.Known("29")))
        SdkVersionsStore.getInstance().setOtpVersion(erlangHome, "28.3")
        return pair
    }

    fun testNoSdkGivesNoElixirSdk() {
        val hub = elixirModule("hub")

        assertEquals(Refused(NoElixirSdk("hub")), of(hub))
    }

    fun testAnOwnEntryNamingAMissingSdkGivesElixirSdkNotFound() {
        val hub = elixirModule("hub")
        ModuleRootModificationUtil.updateModel(hub) { it.setInvalidSdk("Elixir 1.19.5", ElixirSdkType.instance.name) }

        assertEquals(Refused(ElixirSdkNotFound("hub", "Elixir 1.19.5")), of(hub))
    }

    fun testADanglingElixirProjectSdkNameGivesElixirSdkNotFoundForAModuleWithNoOwnEntry() {
        val hub = elixirModule("hub")
        WriteAction.run<Throwable> {
            ProjectRootManager.getInstance(project).setProjectSdkName("Elixir 1.19.5", ElixirSdkType.instance.name)
        }

        assertEquals(Refused(ElixirSdkNotFound("hub", "Elixir 1.19.5")), of(hub))
    }

    fun testAWorkingPairingRuns() {
        val hub = elixirModule("hub")
        val (elixir, erlang) = paired("Working")
        setModuleSdk(hub, elixir)

        assertEquals(Runs(elixir, erlang, emptyList()), of(hub))
    }

    fun testAnOtp29ElixirOnErlang28RunsWithAnOtpMismatchWarning() {
        val (elixir, erlang) = otpMismatched()

        val condition = of(elixir)

        assertEquals(Runs(elixir, erlang, listOf(OtpMismatch(elixir.name, "1.20.4", "29", "28.3"))), condition)
        assertEquals(
            "Elixir 1.20.4 was built for OTP 29 but runs on Erlang 28.3.",
            (condition as Runs).warnings.single().sentence,
        )
    }

    fun testASuppressedOtpMismatchRunsWithNoWarning() {
        val (elixir, erlang) = otpMismatched()
        WriteAction.run<Throwable> { ElixirSdkMutation.setOtpMismatchWarningSuppressed(elixir, true) }

        assertEquals(Runs(elixir, erlang, emptyList()), of(elixir))
    }

    fun testAHomeDeletedOnDiskGivesElixirSdkHomeGoneWithItsPath() {
        val hub = elixirModule("hub")
        val (elixir, _) = paired("Gone")
        setModuleSdk(hub, elixir)
        val home = elixir.homePath!!

        deleteOnDisk(home)

        assertEquals(Refused(ElixirSdkHomeGone("hub", elixir.name, home, null)), of(hub))
    }

    fun testANullHomeGivesElixirSdkHomeGoneWithNoPath() {
        val hub = elixirModule("hub")
        val (_, erlang) = paired("Erlang for null")
        val elixir = SdkFixtures.register(ProjectJdkImpl("No home", ElixirSdkType.instance), testRootDisposable)
        SdkFixtures.commitPairing(elixir, erlang)
        setModuleSdk(hub, elixir)

        assertEquals(Refused(ElixirSdkHomeGone("hub", "No home", null, null)), of(hub))
    }

    fun testAHomeInAWslDistributionThatIsNotInstalledGivesItsName() {
        val hub = elixirModule("hub")
        val (_, erlang) = paired("Erlang for WSL")
        removeTheDistribution()
        val elixir = SdkFixtures.register(SdkFixtures.elixirSdk("WSL Elixir", WSL_ELIXIR_HOME), testRootDisposable)
        SdkFixtures.commitPairing(elixir, erlang)
        setModuleSdk(hub, elixir)

        assertEquals(Refused(ElixirSdkHomeGone("hub", "WSL Elixir", WSL_ELIXIR_HOME, DISTRIBUTION)), of(hub))
    }

    fun testNoPairingIsUnpaired() {
        val elixir = SdkFixtures.register(SdkFixtures.elixirSdk("Unpaired", SdkFixtures.elixirHome("1.18.4")), testRootDisposable)

        assertEquals(Refused(NoErlangSdk("Unpaired", Unpaired)), of(elixir))
    }

    fun testAPairingWithANonErlangSdkIsUnpaired() {
        val jdk = SdkFixtures.jdk("A JDK", testRootDisposable)
        val elixir = elixirPairedBy("Paired with a JDK") { SdkFixtures.commitPairing(it, jdk.name) }

        assertEquals(Refused(NoErlangSdk("Paired with a JDK", Unpaired)), of(elixir))
    }

    fun testAPairingWithAHomelessErlangSdkIsUnpaired() {
        val erlang = erlang("Homeless Erlang", null)
        val elixir = elixirPairedBy("Paired homeless") { SdkFixtures.commitPairing(it, erlang) }

        assertEquals(Refused(NoErlangSdk("Paired homeless", Unpaired)), of(elixir))
    }

    fun testAPairingWithADeletedErlangSdkIsNotFoundWithItsName() {
        val elixir = elixirPairedBy("Paired deleted") { SdkFixtures.commitPairing(it, "Erlang 29.0.6") }

        assertEquals(Refused(NoErlangSdk("Paired deleted", NotFound("Erlang 29.0.6"))), of(elixir))
    }

    fun testAnErlangHomeDeletedOnDiskIsFilesGoneWithItsHome() {
        val (elixir, erlang) = paired("Erlang gone")
        val home = erlang.homePath!!

        deleteOnDisk(home)

        assertEquals(Refused(NoErlangSdk(elixir.name, FilesGone(erlang.name, home, null))), of(elixir))
    }

    fun testAnErlangHomeInAWslDistributionThatIsNotInstalledIsFilesGoneWithItsName() {
        removeTheDistribution()
        val erlang = erlang("WSL Erlang", WSL_ERLANG_HOME)
        val elixir = elixirPairedBy("Paired WSL") { SdkFixtures.commitPairing(it, erlang) }

        assertEquals(
            Refused(NoErlangSdk("Paired WSL", FilesGone("WSL Erlang", WSL_ERLANG_HOME, DISTRIBUTION))),
            of(elixir),
        )
    }

    fun testAnSdkWhoseErlangAndOwnHomeAreBothBrokenGivesNoErlangSdk() {
        val (elixir, erlang) = paired("Both gone")

        deleteOnDisk(erlang.homePath!!)
        deleteOnDisk(elixir.homePath!!)

        assertEquals(Refused(NoErlangSdk(elixir.name, FilesGone(erlang.name, erlang.homePath, null))), of(elixir))
    }

    fun testCoversAnElixirModuleAndAFacetedModuleButNotAPlainOne() {
        val hub = elixirModule("hub")
        val faceted = createModule("faceted").also(FacetModelFixtures::facet)

        assertTrue("an ELIXIR_MODULE", covers(hub))
        assertTrue("a faceted module", covers(faceted))
        assertFalse("a plain module", covers(module))
    }

    fun testAPlainModuleWithNoSdkGivesNoElixirSdk() {
        assertEquals(Refused(NoElixirSdk(module.name)), of(module))
    }

    fun testAPlainModuleRunsOnAWorkingElixirProjectSdk() {
        val (elixir, erlang) = paired("Project")
        SdkFixtures.makeProjectSdk(project, elixir)

        assertEquals(Runs(elixir, erlang, emptyList()), of(module))
    }

    fun testAFileReadsItsModule() {
        val hub = elixirModule("hub")
        val root = tempDir.createVirtualDir()
        PsiTestUtil.addContentRoot(hub, root)
        val file = VfsTestUtil.createFile(root, "hub.ex", "")
        val psiFile = read { PsiManager.getInstance(project).findFile(file)!! }

        assertEquals(Refused(NoElixirSdk("hub")), read { SdkConditions.of(psiFile) })
    }

    // The `of` overloads' callees, `ElixirSdkLookup.resolve` and the Erlang SDK resolver, check the same lock, so a test
    // on them would pin those.
    fun testCoversAssertsItsReadLock() {
        val hub = elixirModule("hub")

        expectReadAccessErrorOffLock { SdkConditions.covers(hub) }
    }
}

/** A small IDE: a module reads its facet's SDK alone. */
class SdkConditionsSmallIdeTest : SmallIdeFacetHeavyTestCase() {
    fun testAFacetWithNoSdkGivesNoElixirSdk() {
        FacetModelFixtures.facet(module)

        assertEquals(Refused(NoElixirSdk(module.name)), of(module))
    }

    fun testAFacetNamingAMissingSdkGivesElixirSdkNotFound() {
        FacetModelFixtures.nameFacet(module, "Elixir 1.19.5")

        assertEquals(Refused(ElixirSdkNotFound(module.name, "Elixir 1.19.5")), of(module))
    }

    fun testAFacetOnAWorkingPairingRuns() {
        val (elixir, erlang) = paired("Facet")
        FacetModelFixtures.assign(module, elixir)

        assertEquals(Runs(elixir, erlang, emptyList()), of(module))
    }

    fun testAFacetsSdkHomeDeletedOnDiskGivesElixirSdkHomeGone() {
        val (elixir, _) = paired("Facet gone")
        FacetModelFixtures.assign(module, elixir)
        val home = elixir.homePath!!

        deleteOnDisk(home)

        assertEquals(Refused(ElixirSdkHomeGone(module.name, elixir.name, home, null)), of(module))
    }

    fun testAFacetsSdkWithNoErlangGivesNoErlangSdk() {
        val elixir = elixirPairedBy("Facet unpaired") {}
        FacetModelFixtures.assign(module, elixir)

        assertEquals(Refused(NoErlangSdk("Facet unpaired", Unpaired)), of(module))
    }

    fun testCoversAFacetedModuleButNotAPlainOne() {
        assertFalse("a plain module", covers(module))

        FacetModelFixtures.facet(module)

        assertTrue("a faceted module", covers(module))
    }
}
