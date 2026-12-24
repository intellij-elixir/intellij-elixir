package org.elixir_lang.sdk.condition

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.psi.PsiManager
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.facet.SmallIdeFacetHeavyTestCase
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.logs.expectReadAccessErrorOffLock
import org.elixir_lang.junit.read
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.mix.project.found.stageUmbrella
import org.elixir_lang.notification.setup_sdk.Provider
import org.elixir_lang.sdk.PushedVersions
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.condition.NoErlangSdk.Reason.FilesGone
import org.elixir_lang.sdk.condition.NoErlangSdk.Reason.NotFound
import org.elixir_lang.sdk.condition.NoErlangSdk.Reason.Unpaired
import org.elixir_lang.sdk.condition.SdkCondition.Refused
import org.elixir_lang.sdk.condition.SdkCondition.Runs
import org.elixir_lang.sdk.elixir.ElixirSdkMutation
import org.elixir_lang.sdk.elixir.SdkRenames
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType

private fun of(module: Module): SdkCondition = read { SdkConditions.of(module) }

private fun of(sdk: Sdk): SdkCondition = read { SdkConditions.of(sdk) }

private fun covers(module: Module): Boolean = read { SdkConditions.covers(module) }

private fun onlyWorkingElixirSdk(project: Project): String? = read { SdkConditions.onlyWorkingElixirSdk(project) }

/** IntelliJ IDEA: a module reads its own Elixir entry, else the project SDK. */
class SdkConditionsTest : HeavyTestCase() {
    fun testNoSdkGivesNoElixirSdk() {
        val hub = elixirModule("hub")

        assertEquals(Refused(NoElixirSdk("hub")), of(hub))
    }

    fun testAnUmbrellaAppsFileNamesItsUmbrella() {
        val alpha = elixirModule("alpha")
        val folder = tempDir.createVirtualDir()
        stageUmbrella(folder, elixirModule("hub"), listOf(alpha))
        val file = VfsTestUtil.createFile(folder, "apps/alpha/lib/alpha.ex", "")

        assertEquals(Refused(NoElixirSdk("hub")), read { SdkConditions.of(PsiManager.getInstance(project).findFile(file)!!) })
    }

    fun testAnOwnEntryNamingAMissingSdkGivesElixirSdkNotFound() {
        val hub = elixirModule("hub")
        namingMissing(hub, "Elixir 1.19.5")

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
        on(hub, elixir)

        assertEquals(Runs(elixir, erlang, emptyList()), of(hub))
    }

    fun testAnOtp29ElixirOnErlang28RunsWithAnOtpMismatchWarning() {
        val (elixir, erlang) = otpMismatched()

        val condition = of(elixir)

        assertEquals(Runs(elixir, erlang, listOf(OtpMismatch(elixir.name, "1.20.4", "29", "28.3"))), condition)
        assertEquals(OTP_MISMATCH, (condition as Runs).warnings.single().sentence)
    }

    fun testASuppressedOtpMismatchRunsWithNoWarning() {
        val (elixir, erlang) = otpMismatched()
        WriteAction.run<Throwable> { ElixirSdkMutation.setOtpMismatchWarningSuppressed(elixir, true) }

        assertEquals(Runs(elixir, erlang, emptyList()), of(elixir))
    }

    fun testAHomeDeletedOnDiskGivesElixirSdkHomeGoneWithItsPath() {
        val hub = elixirModule("hub")
        val (elixir, _) = paired("Gone")
        on(hub, elixir)
        val home = elixir.homePath!!

        deleteOnDisk(home)

        assertEquals(Refused(ElixirSdkHomeGone("hub", elixir.name, home, null)), of(hub))
    }

    fun testANullHomeGivesElixirSdkHomeGoneWithNoPath() {
        val hub = elixirModule("hub")
        val (_, erlang) = paired("Erlang for null")
        val elixir = elixirOn("No home", null, erlang)
        on(hub, elixir)

        assertEquals(Refused(ElixirSdkHomeGone("hub", "No home", null, null)), of(hub))
    }

    fun testAHomeInAWslDistributionThatIsNotInstalledGivesItsName() {
        val hub = elixirModule("hub")
        val (_, erlang) = paired("Erlang for WSL")
        removeTheDistribution()
        val elixir = elixirOn("WSL Elixir", WSL_ELIXIR_HOME, erlang)
        on(hub, elixir)

        assertEquals(Refused(ElixirSdkHomeGone("hub", "WSL Elixir", WSL_ELIXIR_HOME, DISTRIBUTION)), of(hub))
    }

    fun testNoPairingIsUnpaired() {
        val elixir = unpaired("Unpaired")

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

    fun testADanglingNameTheRenameRecordFollowsRunsOnTheSdkItFollowsTo() {
        val hub = elixirModule("hub")
        val (followed, erlang) = paired("Followed")
        namingMissing(hub, "Old Elixir")

        renamedTo("Old Elixir", followed) {
            assertEquals(Runs(followed, erlang, emptyList()), of(hub))
        }
    }

    fun testADanglingProjectSdkNameTheRenameRecordFollowsRunsOnTheSdkItFollowsTo() {
        val hub = elixirModule("hub")
        val (followed, erlang) = paired("Followed")
        WriteAction.run<Throwable> {
            ProjectRootManager.getInstance(project).setProjectSdkName("Old Elixir", ElixirSdkType.instance.name)
        }

        renamedTo("Old Elixir", followed) {
            assertEquals(Runs(followed, erlang, emptyList()), of(hub))
        }
    }

    fun testAFollowedNameRunsForEveryReaderBeforeTheRepair() {
        val hub = elixirModule("hub")
        val (followed, _) = paired("Followed")
        namingMissing(hub, "Old Elixir")
        val root = tempDir.createVirtualDir()
        PsiTestUtil.addContentRoot(hub, root)
        val file = VfsTestUtil.createFile(root, "hub.ex", "")
        val psiFile = read { PsiManager.getInstance(project).findFile(file)!! }
        val cantRun = cantRunNotices(project.messageBus, testRootDisposable)

        renamedTo("Old Elixir", followed) {
            assertNull("no banner", read { Provider().collectNotificationData(project, file) })
            assertEquals(mapOf(hub to followed), SdkRefusals.elixirSdksOrReport(project, "Credo") { listOf(hub) })
            assertEquals("nothing reported", emptyList<Pair<String, List<String>>>(), cantRun())
            // The formatter's read.
            assertEquals(followed, (read { SdkConditions.of(psiFile) } as? Runs)?.elixir)
        }
    }

    /** The name is renamed before the module names it, as a project closed through the rename opens. */
    fun testAFollowedNameParsesAtTheLanguageLevelOfTheSdkItFollowsTo() {
        val hub = elixirModule("hub")
        val (followed, erlang) = paired("Followed")
        SdkVersionsFiller.fillIfUnreadBlocking(listOf(followed.homePath!!, erlang.homePath!!), heldBy = testRootDisposable)
        val level = PushedVersions.languageLevel(followed)
        assertNotNull("precondition: the followed SDK's versions read", level)
        assertFalse("precondition: the followed SDK's level is not the fallback", level == ElixirLanguageLevel.FALLBACK)

        renamedTo("Old Elixir", followed) {
            namingMissing(hub, "Old Elixir")
            val root = tempDir.createVirtualDir()
            PsiTestUtil.addContentRoot(hub, root)
            val file = VfsTestUtil.createFile(root, "hub.ex", "")
            val psiFile = read { PsiManager.getInstance(project).findFile(file)!! }

            assertEquals(level, read { ElixirLanguageLevelResolver.languageLevelFor(psiFile) })
        }
    }

    /** Runs [block] while the rename record follows [old] to [sdk]'s name. */
    private fun renamedTo(old: String, sdk: Sdk, block: () -> Unit) {
        SdkRenames.getInstance().record(old, sdk.name)
        try {
            block()
        } finally {
            SdkFixtures.clearRenames()
        }
    }

    fun testOnlyWorkingElixirSdkNamesTheOneSdkThatWorks() {
        val (elixir, _) = paired("Working")

        assertEquals(elixir.name, onlyWorkingElixirSdk(project))
    }

    fun testOnlyWorkingElixirSdkCountsAnOtpMismatchedSdkAsWorking() {
        val (elixir, _) = otpMismatched()

        assertEquals(elixir.name, onlyWorkingElixirSdk(project))
    }

    fun testOnlyWorkingElixirSdkIsNullWithNone() {
        assertNull(onlyWorkingElixirSdk(project))
    }

    fun testOnlyWorkingElixirSdkIsNullWithTwo() {
        paired("A")
        paired("B")

        assertNull(onlyWorkingElixirSdk(project))
    }

    fun testOnlyWorkingElixirSdkIsNullWithOneWithNoErlangSdk() {
        unpaired("Unpaired")

        assertNull(onlyWorkingElixirSdk(project))
    }

    fun testOnlyWorkingElixirSdkIsNullWithOneWhoseHomeIsDeleted() {
        val (elixir, _) = paired("Gone")

        deleteOnDisk(elixir.homePath!!)

        assertNull(onlyWorkingElixirSdk(project))
    }

    fun testOnlyWorkingElixirSdkLeavesTheWorkingOneBesideARefusedOne() {
        unpaired("Refused")
        val (working, _) = paired("Working")

        assertEquals(working.name, onlyWorkingElixirSdk(project))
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
        val elixir = unpaired("Facet unpaired")
        FacetModelFixtures.assign(module, elixir)

        assertEquals(Refused(NoErlangSdk("Facet unpaired", Unpaired)), of(module))
    }

    fun testOnlyWorkingElixirSdkNamesTheOneSdkThatWorksBesideARefusedOne() {
        unpaired("Facet refused")
        val (working, _) = paired("Facet working")

        assertEquals(working.name, onlyWorkingElixirSdk(project))
    }

    fun testCoversAFacetedModuleButNotAPlainOne() {
        assertFalse("a plain module", covers(module))

        FacetModelFixtures.facet(module)

        assertTrue("a faceted module", covers(module))
    }
}
