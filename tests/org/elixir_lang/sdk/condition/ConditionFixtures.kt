package org.elixir_lang.sdk.condition

import com.intellij.notification.Notification
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.PlatformCoreDataKeys
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.ui.popup.Balloon
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.UsefulTestCase
import com.intellij.testFramework.registerOrReplaceServiceInstance
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import com.intellij.util.messages.MessageBus
import junit.framework.TestCase.assertEquals
import junit.framework.TestCase.assertNotNull
import junit.framework.TestCase.assertNull
import junit.framework.TestCase.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.elixir.ElixirVersions
import org.elixir_lang.sdk.elixir.OtpMajor
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.WslCompatService
import org.elixir_lang.settings.ElixirExperimentalSettings
import org.elixir_lang.settings.ToggledSetting
import org.elixir_lang.tool_manager.ToolManagerVersions
import java.io.File
import java.lang.ref.Reference
import javax.swing.JLabel
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType
import org.intellij.erlang.sdk.ErlangSdkType as IntellijErlangSdkType

internal const val DISTRIBUTION = "Ubuntu-22.04"
internal const val WSL_ELIXIR_HOME = "//wsl.localhost/$DISTRIBUTION/usr/lib/elixir"
internal const val WSL_ERLANG_HOME = "//wsl.localhost/$DISTRIBUTION/usr/lib/erlang"

/**
 * Scans [project] again, and returns once its answer is held, its notices posted, those a deletion holds too unless a
 * modal dialog is open, and its banners updated.
 */
internal fun HeavyTestCase.rescan(project: Project = this.project) {
    MixSyncTestHelpers.runSuspendOnPooledThread { project.service<ProjectSdkConditions>().rescan() }
    PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
}

/** Deletes [sdk] from the SDK table, as Apply on a removal does. */
internal fun delete(sdk: Sdk) = WriteAction.runAndWait<Throwable> { ProjectJdkTable.getInstance().removeJdk(sdk) }

/** Waits, with no [rescan], until [project]'s latest answer meets [condition]; a failure says what the latest is. */
internal fun awaitAnswer(project: Project, message: String, condition: (ProjectSdkAnswer) -> Boolean) {
    val latest = project.service<ProjectSdkConditions>().latest
    SdkFixtures.waitUntil(message, state = { ", latest ${latest.value}" }) { latest.value?.let(condition) == true }
}

/**
 * The "Can't run" notices [bus] posts until [disposable] goes, each as its text and its links' labels, as they stand
 * when called.
 */
internal fun cantRunNotices(bus: MessageBus, disposable: Disposable): () -> List<Pair<String, List<String>>> {
    val notices = notifiedOn(bus, disposable) { notification ->
        StringUtil.unescapeXmlEntities(notification.content) to notification.actions.map { it.templateText.orEmpty() }
    }

    return { synchronized(notices) { notices.filter { (text, _) -> text.startsWith("Can't run") } } }
}

/**
 * Puts [notification]'s balloon on screen, as showing it does; hiding the balloon closes it. A notice replaced with no
 * balloon counts as closed by the user.
 */
internal fun onScreen(notification: Notification): Balloon = runInEdtAndGet {
    JBPopupFactory.getInstance().createBalloonBuilder(JLabel(notification.title)).createBalloon().also(notification::setBalloon)
}

/** Clicks [notification]'s link [link] in [project], none for an import's, from a component, as a balloon's link is. */
internal fun click(notification: Notification, link: String, project: Project?) = runInEdtAndWait {
    val action = notification.actions.single { it.templateText == link }
    val label = JLabel(link)
    val context = SimpleDataContext.builder()
        .add(CommonDataKeys.PROJECT, project)
        .add(Notification.KEY, notification)
        .add(PlatformCoreDataKeys.CONTEXT_COMPONENT, label)
        .build()
    ActionUtil.performAction(action, TestActionEvent.createTestEvent(action, context))
    // The context holds its component weakly, and a link clicked from none does nothing.
    Reference.reachabilityFence(label)
}

/** Sets [module]'s own SDK to [sdk]. */
internal fun on(module: Module, sdk: Sdk) = ModuleRootModificationUtil.setModuleSdk(module, sdk)

/** Runs [click], and asserts that it puts [modules] on the SDK [pins] make, [then] what else is so while the SDK is there. */
internal fun assertPutsOn(modules: List<Module>, pins: ToolManagerVersions, click: () -> Unit, then: () -> Unit = {}) {
    // The SDKs the click registers.
    val table = SdkFixtures.TableSnapshot()

    try {
        click()

        val pinned = FileUtil.toSystemIndependentName(pins.elixir!!.installPath)
        SdkFixtures.waitUntil("${modules.map(Module::getName)} use the pinned SDK") {
            modules.all { ModuleRootManager.getInstance(it).sdk?.homePath == pinned }
        }
        then()
    } finally {
        runInEdtAndWait { table.restore() }
    }
}

/** Has [module] name the Elixir SDK [name], which the table doesn't hold. */
internal fun namingMissing(module: Module, name: String) =
    ModuleRootModificationUtil.updateModel(module) { it.setInvalidSdk(name, ElixirSdkType.instance.name) }

/** A WSL distribution that isn't installed, so a home in it can't be reached. */
internal fun UsefulTestCase.removeTheDistribution() {
    val wsl = object : WslCompatService by MockWslCompatService() {
        override fun isReachable(path: String): Boolean = !isWslUncPath(path)
    }
    ApplicationManager.getApplication().registerOrReplaceServiceInstance(WslCompatService::class.java, wsl, testRootDisposable)
}

/** Deletes [home] on disk and refreshes its folder, as an uninstall seen by the IDE. */
internal fun deleteOnDisk(home: String) {
    // An index scan or the SDK watch still reading the home when it goes logs an error, though its retry succeeds.
    IndexingTestUtil.waitUntilIndexesAreReadyInAllOpenedProjects()
    SdkFixtures.watchSettles("the SDK watch is done with $home before it is deleted")
    val parent = LocalFileSystem.getInstance().refreshAndFindFileByPath(File(home).parent)!!
    assertTrue("deleted $home", FileUtil.delete(File(home)))
    VfsUtil.markDirtyAndRefresh(false, false, true, parent)
    assertNull("the VFS no longer has $home", LocalFileSystem.getInstance().findFileByPath(home))
}

/** Puts back a home [deleteOnDisk] removed, with what [write] writes in it, and refreshes its folder. */
internal fun restoreOnDisk(home: String, write: (File) -> Unit) {
    write(File(home))
    writtenFolder(File(home).parentFile)
    assertNotNull("the VFS has $home again", LocalFileSystem.getInstance().findFileByPath(home))
}

/** Makes [root] the Mix project [name], its `mix.exs` beside the folders [folders], none marked, and finds it in the VFS. */
internal fun mixProject(root: File, name: String, vararg folders: String): VirtualFile {
    writeMixProject(root, name, *folders)
    return writtenFolder(root)
}

/** Makes [root] the Mix project [name] on disk, as [mixProject] does, without the VFS learning of it. */
internal fun writeMixProject(root: File, name: String, vararg folders: String) {
    File(root, "mix.exs").also { it.parentFile.mkdirs() }
        .writeText("defmodule ${name.replaceFirstChar(Char::uppercase)}.MixProject do\nend\n")
    for (folder in folders) File(root, folder).mkdirs()
}

/**
 * A working Elixir SDK "[name] Elixir" on [elixirHome], paired with the Erlang SDK "[name] Erlang" on [erlangHome],
 * each with its class roots, so no condition stands for it.
 */
internal fun UsefulTestCase.paired(
    name: String,
    erlangHome: String = SdkFixtures.erlangHomeWithEbin("27", "27.3.4"),
    elixirHome: String = SdkFixtures.elixirHome("1.18.4"),
): Pair<Sdk, Sdk> {
    val (erlang, elixir) = SdkFixtures.pairedInTable(
        "$name Elixir",
        erlangHome,
        "$name Erlang",
        add = { SdkFixtures.register(it, testRootDisposable) },
        elixirHomePath = elixirHome,
    )
    return elixir to erlang
}

/** Turns the SDK status widget's setting [on] or off until the test ends. */
internal fun UsefulTestCase.widgetSetting(on: Boolean) {
    val setting = ToggledSetting(ElixirExperimentalSettings.State::enableStatusBarWidget)
    Disposer.register(testRootDisposable) { setting.restore() }
    ElixirExperimentalSettings.instance.state.enableStatusBarWidget = on
}

/** A scope for a widget, which outlives it as the project's does, cancelled when the test ends. */
internal fun UsefulTestCase.widgetScope(): CoroutineScope =
    CoroutineScope(SupervisorJob()).also { scope -> Disposer.register(testRootDisposable) { scope.cancel() } }

/** Empties [sdk]'s class roots, as a classpath lost from the SDK table. */
internal fun breakClasspath(sdk: Sdk) = SdkFixtures.commit(sdk) { removeRoots(OrderRootType.CLASSES) }

/** The Elixir SDK of [paired] [name], its home at 1.18.4 and read, with its class roots emptied. */
internal fun UsefulTestCase.pairedWithABrokenClasspath(name: String): Sdk =
    paired(name).first.also {
        SdkVersionsFiller.fillIfUnreadBlocking(it.homePath!!, heldBy = testRootDisposable)
        breakClasspath(it)
    }

/** An Elixir SDK on a home on disk, paired by [pair], which is given the Elixir SDK. */
internal fun UsefulTestCase.elixirPairedBy(name: String, pair: (Sdk) -> Unit): Sdk =
    SdkFixtures.register(SdkFixtures.elixirSdk(name, SdkFixtures.elixirHome("1.18.4")), testRootDisposable).also(pair)

/** An Elixir SDK [name] on a home on disk, paired with no Erlang SDK. */
internal fun UsefulTestCase.unpaired(name: String): Sdk = elixirPairedBy(name) {}

/** An Elixir SDK [name] on [home], with none when null, paired with [erlang]. */
internal fun UsefulTestCase.elixirOn(name: String, home: String?, erlang: Sdk): Sdk =
    SdkFixtures.commitPairing(
        SdkFixtures.register(
            if (home == null) ProjectJdkImpl(name, ElixirSdkType.instance) else SdkFixtures.elixirSdk(name, home),
            testRootDisposable,
        ),
        erlang,
    )

internal fun UsefulTestCase.erlang(name: String, home: String?): Sdk =
    SdkFixtures.register(
        if (home == null) ProjectJdkImpl(name, ErlangSdkType.instance) else SdkFixtures.erlangSdk(name, home),
        testRootDisposable,
    )

/** An Erlang SDK [name] of intellij-erlang's type on [home], by default one with a `lib`, with the type registered for the test. */
internal fun UsefulTestCase.intellijErlang(name: String, home: String = SdkFixtures.erlangHomeWithEbin("27", "27.0")): Sdk {
    val type = IntellijErlangSdkType()
    SdkType.EP_NAME.point.registerExtension(type, testRootDisposable)
    return SdkFixtures.register(SdkFixtures.erlangSdk(name, home, type), testRootDisposable)
}

/** Asserts [erlang]'s one class root is its home's `lib`, as intellij-erlang's type sets it up. */
internal fun assertSetUpFromItsLib(erlang: Sdk) =
    assertEquals(
        "its home's lib",
        listOf(FileUtil.toSystemIndependentName("${erlang.homePath}/lib")),
        SdkFixtures.paths(erlang.rootProvider.getFiles(OrderRootType.CLASSES)),
    )

/**
 * An Elixir 1.20.4 built for OTP 29, paired with Erlang 28.3, as the Elixir SDK "[name] Elixir", on [erlangHome] and
 * [elixirHome], each with its class roots.
 */
internal fun UsefulTestCase.otpMismatched(
    name: String = "Mismatched",
    erlangHome: String = SdkFixtures.erlangHomeWithEbin("28", "28.3"),
    elixirHome: String = SdkFixtures.elixirHome("1.20.4"),
): Pair<Sdk, Sdk> =
    paired(name, erlangHome, elixirHome).also {
        // The registration's own read of the homes would overwrite the versions set below.
        SdkFixtures.waitForRegistrationFills()
        readOtpMismatch(erlangHome, elixirHome)
    }

/** What an Elixir SDK's condition warns of with [otpMismatched]'s versions. */
internal const val OTP_MISMATCH = "Elixir 1.20.4 was built for Erlang/OTP 29, but its Erlang SDK is Erlang/OTP 28.3."

/** [otpMismatched]'s versions, as read from [erlangHome] and [elixirHome]: Erlang 28.3, and Elixir 1.20.4 built for OTP 29. */
internal fun readOtpMismatch(erlangHome: String, elixirHome: String) {
    SdkVersionsStore.getInstance().setElixirVersions(elixirHome, ElixirVersions("1.20.4", OtpMajor.Known("29")))
    SdkVersionsStore.getInstance().setOtpVersion(erlangHome, "28.3")
}
