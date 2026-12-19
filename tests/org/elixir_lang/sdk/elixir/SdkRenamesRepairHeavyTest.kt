package org.elixir_lang.sdk.elixir

import com.intellij.notification.Notification
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.projectRoots.impl.SdkConfigurationUtil
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.text.StringUtil
import com.intellij.testFramework.PlatformTestUtil
import kotlinx.coroutines.job
import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.mix.sync.MixSyncTestHelpers.runSuspendOnPooledThread
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.condition.namingMissing
import org.elixir_lang.util.ElixirCoroutineService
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

    fun testARepairAtOpenTellsOnceNamingEachHolderAndBothNames() {
        // Before the references are set, as when the project was closed: a repair reading them later would take them.
        waitingOutTheWorkStartedBy {
            elixir("X")
            rename("X", "Y")
            elixir("V")
            rename("V", "W")
        }
        val namedAsTheProject = elixirModule(project.name)
        namingMissing(two, "V")
        namingMissing(namedAsTheProject, "X")
        WriteAction.run<Throwable> { ProjectRootManager.getInstance(project).setProjectSdkName("X", ElixirSdkType.instance.name) }
        val renamed = renamedNotices()

        runSuspendOnPooledThread { SdkRenamesRepairAtOpen().execute(project) }
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

        val notice = renamed().single()
        assertEquals(
            listOf(
                "two's Elixir SDK 'V' was renamed to 'W'; updated.",
                "${project.name}'s Elixir SDK 'X' was renamed to 'Y'; updated.",
            ),
            StringUtil.unescapeXmlEntities(notice.content).split("<br>"),
        )
        assertEquals(NotificationType.INFORMATION, notice.type)
        assertEquals("no links", emptyList<AnAction>(), notice.actions)
        assertNotNull("its group is registered", NotificationGroupManager.getInstance().getNotificationGroup(RENAMED))
    }

    /** Renamed with the project open, unlike this class's other rows: the open project follows the rename itself. */
    fun testARenameInAnOpenProjectTellsNothing() {
        val x = elixir("X")
        ModuleRootModificationUtil.setModuleSdk(two, x)
        WriteAction.run<Throwable> { ProjectRootManager.getInstance(project).projectSdk = x }
        val renamed = renamedNotices()

        waitingOutTheWorkStartedBy { withThePlatformsRenameErrors { rename("X", "Y") } }
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()

        assertEquals("two's module SDK name", "Y", moduleSdkName())
        assertEquals("the project SDK name", "Y", ProjectRootManager.getInstance(project).projectSdkName)
        assertEquals(emptyList<Notification>(), renamed())
    }

    private fun rename(old: String, new: String) = SdkFixtures.renameInTable(old, new)

    /** Runs [block], then waits until the work it started in the open project, such as a rename's repair, is done. */
    private fun waitingOutTheWorkStartedBy(block: () -> Unit) {
        val jobs = project.service<ElixirCoroutineService>().scope.coroutineContext.job
        val before = jobs.children.toSet()
        block()
        SdkFixtures.waitUntil("the work it started done") { jobs.children.none { it !in before } }
    }

    /** The "Elixir SDK renamed" notices the project's bus publishes from now on, as they stand when called. */
    private fun renamedNotices(): () -> List<Notification> {
        val notified = notifiedOn(project.messageBus, testRootDisposable) { it }
        return { synchronized(notified) { notified.filter { it.groupId == RENAMED } } }
    }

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

    private companion object {
        const val RENAMED = "Elixir SDK renamed"
    }
}
