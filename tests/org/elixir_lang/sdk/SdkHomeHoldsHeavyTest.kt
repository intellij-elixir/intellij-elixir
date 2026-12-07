package org.elixir_lang.sdk

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ex.ProjectManagerEx
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.PlatformTestUtil
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.read
import org.elixir_lang.mix.sync.MixSyncTestHelpers.runSuspendOnPooledThread
import org.elixir_lang.sdk.SdkFixtures.elixirHome
import org.elixir_lang.sdk.SdkFixtures.erlangHome
import java.io.File

/** Which homes stay read and watched as real projects open, change their SDKs and close. */
class SdkHomeHoldsHeavyTest : HeavyTestCase() {
    override fun setUp() {
        super.setUp()
        SdkFixtures.installWatch(testRootDisposable)
    }

    fun testClosingTheLastProjectThatUsesAHomeStopsReadingAndWatchingIt() {
        val (elixir, erlang) = paired("Closed")
        val opened = openProjectUsing(elixir, "closed")
        awaitWatched(elixir.homePath!!, erlang.homePath!!)

        close(opened)

        awaitForgotten(elixir.homePath!!, erlang.homePath!!)
        val otpVersionFile = SdkFixtures.otpVersionFile(erlang.homePath!!)
        WriteAction.run<Throwable> { VfsUtil.saveText(otpVersionFile, "27.3.5\n") }
        SdkFixtures.watchSettles("the change's handling settles")
        assertNull(
            "a version file of a home no open project uses must not be read",
            SdkVersionsStore.getInstance().otpVersion(erlang.homePath),
        )
    }

    fun testClosingOneOfTwoProjectsThatUseAHomeKeepsWatchingIt() {
        val (elixir, erlang) = paired("Shared")
        ModuleRootModificationUtil.setModuleSdk(elixirModule("kept"), elixir)
        val opened = openProjectUsing(elixir, "closed")
        awaitWatched(elixir.homePath!!, erlang.homePath!!)

        close(opened)
        SdkFixtures.watchSettles("the close's sweep settles")

        SdkFixtures.assertWatched("a home a project still open uses must stay watched", elixir.homePath!!, erlang.homePath!!)
        assertEquals("27.3.4", SdkVersionsStore.getInstance().otpVersion(erlang.homePath))
    }

    fun testChangingAnSdksHomeReleasesTheOldHome() {
        val (elixir, _) = paired("Rehomed")

        assertRehomingReleasesTheOldHome(elixir, elixir, elixirHome("1.20.5"))
    }

    fun testChangingAPairedErlangSdksHomeReleasesTheOldHome() {
        val (elixir, erlang) = paired("Rehomed Erlang")

        assertRehomingReleasesTheOldHome(elixir, erlang, erlangHome("27", "27.3.6"))
    }

    fun testPointingAModuleAtAnotherSdkReleasesTheOldSdksHomes() {
        val (first, firstErlang) = paired("First")
        val (second, secondErlang) = paired("Second")
        val module = elixirModule("repointed")
        ModuleRootModificationUtil.setModuleSdk(module, first)
        awaitWatched(first.homePath!!, firstErlang.homePath!!)

        ModuleRootModificationUtil.setModuleSdk(module, second)

        awaitWatched(second.homePath!!, secondErlang.homePath!!)
        awaitForgotten(first.homePath!!, firstErlang.homePath!!)
    }

    /** A file in no module resolves to the project SDK, so the project uses it even when every module has its own. */
    fun testTheProjectSdkStaysReadAndWatchedWhileNoModuleUsesIt() {
        val (projectSdk, projectErlang) = paired("Project")
        val (first, firstErlang) = paired("First")
        val (second, _) = paired("Second")
        SdkFixtures.makeProjectSdk(project, projectSdk)
        assertEquals("precondition: the project's only module", listOf(module), ModuleManager.getInstance(project).modules.toList())
        ModuleRootModificationUtil.setModuleSdk(module, first)
        awaitWatched(first.homePath!!, firstErlang.homePath!!)

        ModuleRootModificationUtil.setModuleSdk(module, second)

        awaitForgotten(first.homePath!!, firstErlang.homePath!!)
        SdkFixtures.assertWatched(
            "the project SDK no module uses must stay watched",
            projectSdk.homePath!!,
            projectErlang.homePath!!,
        )
        assertEquals("27.3.4", SdkVersionsStore.getInstance().otpVersion(projectErlang.homePath))
    }

    fun testRemovingAnSdkAnOpenProjectUsesReleasesItsHome() {
        val elixir = SdkFixtures.register(SdkFixtures.elixirSdk("Removed", elixirHome("1.20.5")), testRootDisposable)
        ModuleRootModificationUtil.setModuleSdk(elixirModule("removing"), elixir)
        awaitWatched(elixir.homePath!!)

        WriteAction.run<Throwable> { ProjectJdkTable.getInstance().removeJdk(elixir) }

        awaitForgotten(elixir.homePath!!)
    }

    /** The platform does not wait for a project's background coroutines before disposing it. */
    fun testAFillInFlightAtCloseLeavesItsHomesUnwatched() {
        val (elixir, erlang) = paired("In Flight")
        val opened = openProjectUsing(elixir, "in_flight")
        awaitWatched(elixir.homePath!!, erlang.homePath!!)
        val homes = read { SdkVersionsFiller.homePathsUsedBy(opened) }

        close(opened)
        runSuspendOnPooledThread { homes.forEach { SdkVersionsFiller.fillIfUnread(it) } }
        runSuspendOnPooledThread { SdkVersionWatchService.rewatch() }

        SdkFixtures.assertUnwatched(
            "a fill finishing after its project closed must not leave its homes watched",
            *homes.toTypedArray(),
        )
    }

    fun testAFillForAProjectAlreadyClosedHoldsNothing() {
        val (elixir, erlang) = paired("Already Closed")
        val opened = openProjectUsing(elixir, "already_closed")
        awaitWatched(elixir.homePath!!, erlang.homePath!!)
        close(opened)
        SdkFixtures.watchSettles("precondition: the close's sweep settles")
        SdkVersionsStore.getInstance().clearForTests()

        runSuspendOnPooledThread { SdkVersionsFiller.fillUsedBy(opened) }

        assertEmpty("a closed project must hold nothing", SdkHomeHolds.getInstance().wantedHomes().held)
        assertNull("a closed project's homes must not be read", SdkVersionsStore.getInstance().otpVersion(erlang.homePath))
        assertNull("a closed project's homes must not be read", SdkVersionsStore.getInstance().elixirVersions(elixir.homePath))
    }

    /** Points a module at [moduleSdk], then moves [rehomed] to [newHome]: the new home is watched, the old one forgotten. */
    private fun assertRehomingReleasesTheOldHome(moduleSdk: Sdk, rehomed: Sdk, newHome: String) {
        ModuleRootModificationUtil.setModuleSdk(elixirModule("rehomed"), moduleSdk)
        val oldHome = rehomed.homePath!!
        awaitWatched(oldHome)

        SdkFixtures.commit(rehomed) { homePath = newHome }

        awaitWatched(newHome)
        awaitForgotten(oldHome)
    }

    /** An Elixir SDK paired with an Erlang SDK, each on a home of its own; the Erlang SDK registered first. */
    private fun paired(name: String): Pair<Sdk, Sdk> =
        SdkFixtures.registerPaired(name, erlangHome("27", "27.3.4"), elixirHome("1.20.5"), testRootDisposable)

    /** A second project, open until the test ends, with one Elixir module on [sdk]. */
    private fun openProjectUsing(sdk: Sdk, name: String): Project {
        val root = createTempDir(name)
        VfsRootAccess.allowRootAccess(testRootDisposable, root.path)
        val opened = PlatformTestUtil.loadAndOpenProject(root.toPath(), testRootDisposable)
        val module = WriteAction.computeAndWait<Module, Throwable> {
            ModuleManager.getInstance(opened).newModule(File(root, "$name.iml").toPath(), ELIXIR_MODULE_TYPE_ID)
        }
        ModuleRootModificationUtil.setModuleSdk(module, sdk)
        return opened
    }

    private fun close(project: Project) {
        assertTrue("precondition: the project closes", ProjectManagerEx.getInstanceEx().forceCloseProject(project, false))
    }

    private fun awaitWatched(vararg homes: String) = SdkFixtures.awaitWatched("precondition: read and watched", *homes)

    private fun awaitForgotten(vararg homes: String) {
        SdkFixtures.waitUntil("a home no open project uses must stop being read: ${homes.toList()}") {
            homes.none { installationKey(it) in SdkVersionsStore.getInstance().homes() }
        }
        SdkFixtures.awaitUnwatched("a home no open project uses must stop being watched", *homes)
    }
}
