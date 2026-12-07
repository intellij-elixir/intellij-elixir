package org.elixir_lang.sdk.elixir

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.projectRoots.impl.SdkConfigurationUtil
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import org.elixir_lang.mix.sync.MixSyncTestHelpers.runSuspendOnPooledThread
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType

/**
 * A project opened on an Elixir SDK's old name, as one closed through its renames is: its module SDK and project SDK
 * are pointed at the name the record follows the old one to. Each rename is made in the table as Settings makes it, so
 * the record hears it; each reference is set after the renames, so no open project follows it.
 */
class SdkRenamesRepairHeavyTest : SdkRenamesHeavyTestCase() {
    fun testANameNeverRenamedStaysDangling() {
        elixir("V")
        openedOn("W")

        repair()

        assertReferences("W", resolved = false)
    }

    fun testAnOldNameTakenByANewSdkIsLeftAlone() {
        elixir("X")
        rename("X", "Y")
        val newX = elixir("X")
        openedOn("X")

        repair()

        assertReferences("X", resolved = true)
        assertSame("the reference is the new SDK named X", newX, ModuleRootManager.getInstance(two).sdk)
    }

    fun testAChainIsRepairedToItsLastName() {
        elixir("X")
        rename("X", "Y")
        rename("Y", "Z")
        openedOn("X")

        repair()

        assertReferences("Z", resolved = true)
    }

    fun testANewSdkTakingADeletedSdksNameIsNotWhatItsOldNameFollowsTo() {
        elixir("X")
        val y = rename("X", "Y")
        SdkConfigurationUtil.removeSdk(y)
        elixir("Y")
        openedOn("X")

        repair()

        assertReferences("X", resolved = false)
    }

    fun testACycleLeavesTheReference() {
        val x = elixir("X")
        rename("X", "Y")
        rename("Y", "X")
        SdkConfigurationUtil.removeSdk(x)
        openedOn("X")

        repair()

        assertReferences("X", resolved = false)
    }

    fun testANameRenamedAwayAndBackIsRepairedToTheNameItWentBackTo() {
        elixir("X")
        rename("X", "Y")
        rename("Y", "X")
        openedOn("Y")

        repair()

        assertReferences("X", resolved = true)
    }

    fun testAMiddleNameARenameTakesAgainIsRepairedToTheLastName() {
        elixir("X")
        rename("X", "Y")
        rename("Y", "Z")
        elixir("W")
        rename("W", "Y")
        openedOn("X")

        repair()

        assertReferences("Z", resolved = true)
    }

    fun testAMiddleNameTakenAgainIsRepairedToTheLastName() {
        elixir("X")
        rename("X", "Y")
        rename("Y", "Z")
        elixir("Y")
        openedOn("X")

        repair()

        assertReferences("Z", resolved = true)
    }

    fun testADeletedLastNameLeavesTheReference() {
        val x = elixir("X")
        rename("X", "Y")
        SdkConfigurationUtil.removeSdk(x)
        openedOn("X")

        repair()

        assertReferences("X", resolved = false)
    }

    /** The table finds an SDK by name first, whatever its type. */
    fun testALastNameTakenByAnErlangSdkLeavesTheReference() {
        val x = elixir("X")
        rename("X", "Y")
        SdkConfigurationUtil.removeSdk(x)
        SdkFixtures.register(SdkFixtures.erlangSdk("Y", SdkFixtures.fakeHome("renames/erlang-Y")), testRootDisposable)
        openedOn("X")

        repair()

        assertReferences("X", resolved = false)
    }

    private fun rename(old: String, new: String) = SdkFixtures.renameInTable(old, new)

    private fun repair() = runSuspendOnPooledThread { SdkRenamesRepair.repair(project) }

    /** `two`'s module SDK and the project SDK set to [name], whether the table has it or not. */
    private fun openedOn(name: String) {
        ModuleRootModificationUtil.updateModel(two) { it.setInvalidSdk(name, ElixirSdkType.instance.name) }
        WriteAction.run<Throwable> { ProjectRootManager.getInstance(project).setProjectSdkName(name, ElixirSdkType.instance.name) }
    }

    private fun assertReferences(name: String, resolved: Boolean) {
        val module = ModuleRootManager.getInstance(two)
        assertEquals("two's module SDK name", name, moduleSdkName())
        assertEquals("two's module SDK resolves", resolved, module.sdk != null)
        val roots = ProjectRootManager.getInstance(project)
        assertEquals("the project SDK name", name, roots.projectSdkName)
        assertEquals("the project SDK resolves", resolved, roots.projectSdk != null)
    }
}
