package org.elixir_lang.sdk

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.application.impl.LaterInvocator
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.JavaSdk
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkAdditionalData
import com.intellij.openapi.projectRoots.SdkModificator
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.projectRoots.impl.SdkConfigurationUtil
import com.intellij.openapi.projectRoots.ui.SdkEditor
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.ui.configuration.SdkDetector
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.diagnostic.ThreadDumper
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.common.runAll
import com.intellij.testFramework.replaceService
import com.intellij.ui.navigation.History
import com.intellij.ui.navigation.Place
import com.intellij.openapi.ui.MasterDetailsComponent
import com.intellij.openapi.ui.NamedConfigurable
import com.intellij.ui.treeStructure.Tree
import javax.swing.JComponent
import com.intellij.ui.ComponentUtil
import com.intellij.ui.tabs.impl.JBTabsImpl
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.update.UiNotifyConnector
import java.awt.Component
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import com.intellij.util.concurrency.annotations.RequiresEdt
import junit.framework.TestCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.jdom.Element
import java.io.File
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.junit.HANG_LIMIT
import org.elixir_lang.junit.hold
import org.elixir_lang.sdk.elixir.ElixirSdkPathConfigurator
import org.elixir_lang.sdk.elixir.ElixirSdkPathFlow
import org.elixir_lang.sdk.elixir.ElixirSdkValidation
import org.elixir_lang.sdk.elixir.NoProjectStructureSdkPage
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import org.elixir_lang.sdk.elixir.SdkRenames
import org.elixir_lang.sdk.wsl.WslCompatService
import org.elixir_lang.sdk.wsl.wslCompat
import java.util.concurrent.CountDownLatch
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType
import org.elixir_lang.sdk.erlang_dependent.SdkAdditionalData as ElixirSdkAdditionalData
import org.elixir_lang.util.ElixirCoroutineService

internal object SdkFixtures {
    /** Writes [home]'s `elixir.app`, giving [vsn]. */
    fun writeElixirApp(home: File, vsn: String) {
        val app = File(home, "lib/elixir/ebin/elixir.app")
        check(app.parentFile.isDirectory || app.parentFile.mkdirs()) { "Failed to create ${app.parentFile}" }
        app.writeText("{application,elixir,\n [{description,\"elixir\"},\n  {vsn,\"$vsn\"}]}.\n")
    }

    fun elixirHome(vsn: String): String =
        FileUtil.createTempDirectory("elixir_home", null, true).also { writeElixirApp(it, vsn) }.path

    /** An install prefix, as `make install PREFIX=<prefix>` lays one out: its `OTP_VERSION` is under `lib/erlang/releases`. */
    fun erlangPrefixHome(major: String, otpVersion: String): String =
        erlangHome(major, otpVersion, "lib/erlang/releases")

    /** Whether [elixirSdk]'s class roots hold one under [erlangSdk]'s home. */
    fun hasErlangClasspath(elixirSdk: Sdk, erlangSdk: Sdk): Boolean =
        ElixirSdkValidation.hasErlangClasspathInRoots(elixirSdk.rootProvider.getFiles(OrderRootType.CLASSES), erlangSdk)

    /** Writes [home]'s `OTP_VERSION` for [major] under [releasesDir], giving [otpVersion]. */
    fun writeOtpVersion(home: File, major: String, otpVersion: String, releasesDir: String = "releases") {
        val release = File(home, "$releasesDir/$major")
        check(release.mkdirs()) { "Failed to create $release" }
        File(release, "OTP_VERSION").writeText("$otpVersion\n")
    }

    /** An Erlang install, in a directory named [name] when given. */
    fun erlangHome(major: String, otpVersion: String, releasesDir: String = "releases", name: String? = null): String {
        val home = FileUtil.createTempDirectory("erlang_home", null, true).let { if (name == null) it else File(it, name) }
        writeOtpVersion(home, major, otpVersion, releasesDir)
        return home.path
    }

    /**
     * [erlangHome] with a stdlib ebin: without one, root checks pass vacuously and `SdkEbinPaths` reports the missing
     * `lib` as an error.
     */
    fun erlangHomeWithEbin(major: String, otpVersion: String): String =
        erlangHome(major, otpVersion).also { home ->
            val ebin = File(home, "lib/stdlib-$otpVersion/ebin")
            check(ebin.mkdirs()) { "Failed to create $ebin" }
        }

    /** A home that does not exist, absolute on every OS as a real home is: a Unix `/fake` path is relative on Windows. */
    fun fakeHome(path: String): String = File(FileUtil.getTempDirectory(), "fake/$path").path

    /** [home] as the SDK table stores a home, with `/` on every OS, so it compares equal to what the plugin reads back. */
    fun asStored(home: String): String = FileUtil.toSystemIndependentName(home)

    fun elixirSdk(name: String, homePath: String): Sdk = ProjectJdkImpl(name, ElixirSdkType.instance, homePath, "")

    fun erlangSdk(name: String, homePath: String, type: SdkType = ErlangSdkType.instance): Sdk =
        ProjectJdkImpl(name, type, homePath, "")

    /** [erlang]'s one code path, its [erlangHomeWithEbin]'s stdlib ebin. */
    fun codePaths(erlang: Sdk): List<String> = listOf(erlang.rootProvider.getFiles(OrderRootType.CLASSES).single().path)

    fun codePathsUnder(sdk: Sdk, home: String): List<String> = pathsUnder(sdk.rootProvider.getFiles(OrderRootType.CLASSES), home)

    /** [elixir]'s code paths include [erlang]'s, at its home, and none under [oldHome]. */
    fun assertCodePathsFollowed(elixir: Sdk, erlang: Sdk, oldHome: String) {
        TestCase.assertEquals("the new home's code paths", codePaths(erlang), codePathsUnder(elixir, erlang.homePath!!))
        TestCase.assertEquals("the old home's code paths", emptyList<String>(), codePathsUnder(elixir, oldHome))
    }

    /** The paths of [roots]. */
    fun paths(roots: Array<out VirtualFile>): List<String> = roots.map { it.path }

    /** The paths of [roots] under [home]. */
    fun pathsUnder(roots: Array<out VirtualFile>, home: String): List<String> =
        paths(roots).filter { FileUtil.isAncestor(FileUtil.toSystemIndependentName(home), it, false) }

    @RequiresEdt
    fun register(sdk: Sdk, parentDisposable: Disposable): Sdk {
        loadHome(sdk)
        WriteAction.run<Throwable> { ProjectJdkTable.getInstance().addJdk(sdk, parentDisposable) }
        waitForRegistrationFills()
        return sdk
    }

    /** Adds [sdk] to the table for a test that removes it itself, as [TableSnapshot.restore] does. */
    @RequiresEdt
    fun register(sdk: Sdk): Sdk {
        loadHome(sdk)
        SdkConfigurationUtil.addSdk(sdk)
        waitForRegistrationFills()
        return sdk
    }

    /** Loads [sdk]'s home into the VFS, as the file chooser that picked it does. */
    fun loadHome(sdk: Sdk) {
        sdk.homePath?.let(LocalFileSystem.getInstance()::refreshAndFindFileByPath)
    }

    @RequiresEdt
    fun jdk(name: String, parentDisposable: Disposable): Sdk =
        register(ProjectJdkImpl(name, JavaSdk.getInstance()), parentDisposable)

    @RequiresEdt
    fun projectJdk(project: Project, name: String, parentDisposable: Disposable): Sdk =
        makeProjectSdk(project, jdk(name, parentDisposable))

    fun makeProjectSdk(project: Project, sdk: Sdk): Sdk = sdk.also { setProjectSdk(project, it) }

    fun setProjectSdk(project: Project, sdk: Sdk?) =
        WriteAction.runAndWait<Throwable> { ProjectRootManager.getInstance(project).projectSdk = sdk }

    fun inheritingFacetModule(module: Module): Module = module.also {
        ModuleRootModificationUtil.setSdkInherited(it)
        FacetModelFixtures.facet(it)
    }

    /**
     * Installs [SdkVersionWatchService] for a test until [parentDisposable] goes, then puts the app's own installation
     * back: a later test in this JVM still has a registered SDK read, and its home loaded into the VFS.
     */
    fun installWatch(parentDisposable: Disposable) =
        inPlaceOfTheAppsWatch(parentDisposable) { SdkVersionWatchService.install(parentDisposable) }

    /**
     * Leaves no [SdkVersionWatchService] installation live until a test's [installWatch], so no watch reads a home
     * before the test's own starts, then puts the app's own installation back when [parentDisposable] goes.
     */
    fun uninstallWatch(parentDisposable: Disposable) = inPlaceOfTheAppsWatch(parentDisposable) {
        val installation = Disposer.newDisposable(parentDisposable, "a watch installation disposed at once")
        SdkVersionWatchService.install(installation)
        Disposer.dispose(installation)
    }

    private inline fun inPlaceOfTheAppsWatch(parentDisposable: Disposable, install: () -> Unit) {
        // Made first: a hold makes it, and its install would replace the test's.
        service<SdkVersionWatchLifetime>()
        install()
        Disposer.register(parentDisposable) { SdkVersionWatchService.install(service<SdkVersionWatchLifetime>()) }
    }

    /** Whether the watch service would watch [home]'s installation. */
    fun isWatched(home: String): Boolean = installationKey(home) in SdkVersionWatchService.homesToWatch()

    /** Whether the watch's last rebuild watched [home]'s installation. */
    fun isInBuiltWatch(home: String): Boolean = installationKey(home) in SdkVersionWatchService.watchedForTests()

    /** After the watch has settled: [homes] are wanted, and the watch built since watches them. */
    fun assertWatched(message: String, vararg homes: String) {
        for (home in homes) {
            TestCase.assertTrue("$message: $home", isWatched(home))
            TestCase.assertTrue("$message, in the built watch: $home", isInBuiltWatch(home))
        }
    }

    /** After the watch has settled: nothing wants [homes], and the watch built since left them out. */
    fun assertUnwatched(message: String, vararg homes: String) {
        for (home in homes) {
            TestCase.assertFalse("$message: $home", isWatched(home))
            TestCase.assertFalse("$message, in the built watch: $home", isInBuiltWatch(home))
        }
    }

    /** Waits until [homes] are wanted and the watch built since watches them. */
    @RequiresEdt
    fun awaitWatched(message: String, vararg homes: String) =
        waitUntil("$message: ${homes.toList()}") { homes.all { isWatched(it) && isInBuiltWatch(it) } }

    /** Waits until nothing wants [homes] watched, then, once the watch settles, asserts its last rebuild left them. */
    @RequiresEdt
    fun awaitUnwatched(message: String, vararg homes: String) {
        waitUntil("$message: ${homes.toList()}") { homes.none(::isWatched) }
        watchSettles("the rewatch settles")
        assertUnwatched(message, *homes)
    }

    /** [home]'s `OTP_VERSION` on disk, for a write behind the VFS's back. */
    fun otpVersionOnDisk(home: String, releasesDir: String = "releases"): File =
        File(home, "$releasesDir/27/OTP_VERSION")

    /** The `OTP_VERSION` of the Erlang at [home], loaded into the VFS. */
    fun otpVersionFile(home: String, releasesDir: String = "releases"): VirtualFile =
        LocalFileSystem.getInstance()
            .refreshAndFindFileByIoFile(otpVersionOnDisk(home, releasesDir))
            .also { TestCase.assertNotNull("precondition: the version file is in the VFS", it) }!!

    /** An Elixir SDK on [elixirHome] paired with an Erlang SDK on [erlangHome], the Erlang SDK registered first. */
    @RequiresEdt
    fun registerPaired(
        name: String,
        erlangHome: String,
        elixirHome: String,
        parentDisposable: Disposable,
    ): Pair<Sdk, Sdk> {
        val erlang = register(erlangSdk("$name Erlang", erlangHome), parentDisposable)
        val elixir = register(elixirSdk("$name Elixir", elixirHome), parentDisposable)
        commitPairing(elixir, erlang)
        return elixir to erlang
    }

    /**
     * Waits for the re-ask of the open projects that registering an SDK starts once a project's startup has installed
     * the SDK table listeners, so none of its reads lands between a test's own store writes and its assertion.
     */
    @RequiresEdt
    fun waitForRegistrationFills() = watchSettles("the registration fill finishes")

    /**
     * Waits until the read of [home] a test's last step started, such as setting a module's SDK, has recorded its
     * versions. Versions the test sets while a read is between looking up the stored ones and writing are lost.
     */
    @RequiresEdt
    fun awaitRead(home: String) {
        waitUntil("$home is read") { SdkVersionsFiller.isRead(home, touches = false) }
        watchSettles("the watch settles once $home is read")
    }

    /** Waits until the watch service has no fill, sweep, re-ask or rewatch left to run. */
    @RequiresEdt
    fun watchSettles(message: String) = waitUntil(message) { SdkVersionWatchService.isIdleForTests() }

    /** Waits out this session's own requests and pushes, so a flag set afterwards stands only for an earlier session. */
    @RequiresEdt
    fun pushesSettle(project: Project) {
        val pushes = project.service<ElixirLanguageLevelPushes>()
        val properties = PropertiesComponent.getInstance(project)
        waitUntil("precondition: the requests and pushes above finish and clear the flag") {
            pushes.isIdle && !properties.getBoolean(ElixirLanguageLevelPushes.PUSH_PENDING)
        }
    }

    /** No Elixir SDK rename recorded. */
    fun clearRenames() = SdkRenames.getInstance().loadState(SdkRenames.State())

    /**
     * The SDK table as a test found it. [restore] puts it back: the registration fills finish, the SDKs added since
     * are removed, the events their removal queued run, and the versions store and the rename record are cleared.
     */
    class TableSnapshot {
        private val before: Set<Sdk> = ProjectJdkTable.getInstance().allJdks.toSet()

        @RequiresEdt
        fun restore() = runAll(
            { waitForRegistrationFills() },
            {
                WriteAction.run<Throwable> {
                    val table = ProjectJdkTable.getInstance()
                    table.allJdks.filterNot(before::contains).forEach(table::removeJdk)
                }
            },
            { settle() },
            { SdkVersionsStore.getInstance().clearForTests() },
            { clearRenames() },
        )
    }

    /**
     * A clone of the table's SDK [name], renamed [newName]. Returns the table's SDK [newName].
     */
    fun renameInTable(name: String, newName: String): Sdk {
        val sdk = ProjectJdkTable.getInstance().findJdk(name)!!
        val clone = sdk.clone()

        WriteAction.run<Throwable> {
            clone.sdkModificator.apply {
                this.name = newName
                commitChanges()
            }
            ProjectJdkTable.getInstance().updateJdk(sdk, clone)
        }
        return ProjectJdkTable.getInstance().findJdk(newName)!!
    }

    /** Runs [block], then waits until the work it started in the open [project], such as a rename's repair, is done. */
    @RequiresEdt
    fun <T> waitingOutTheWorkStartedBy(project: Project, block: () -> T): T {
        val jobs = project.service<ElixirCoroutineService>().scope.coroutineContext.job
        val before = jobs.children.toSet()
        return block().also { waitUntil("the work it started done") { jobs.children.none { it !in before } } }
    }

    /** Commits [elixirSdk]'s pairing with [erlangSdk], as picking it does, the name the plugin's when [namedByPlugin]. */
    @RequiresEdt
    fun commitPairing(elixirSdk: Sdk, erlangSdk: Sdk, namedByPlugin: Boolean = false): Sdk =
        elixirSdk.also { commit(it, ElixirSdkAdditionalData(erlangSdk, it).apply { setNamedByPlugin(namedByPlugin) }) }

    /** A new directory, for a root the user adds to a path list. */
    fun addedRoot(): VirtualFile =
        LocalFileSystem.getInstance().refreshAndFindFileByIoFile(FileUtil.createTempDirectory("added_root", null, true))!!

    @RequiresEdt
    fun commit(sdk: Sdk, data: SdkAdditionalData?) = commit(sdk) { sdkAdditionalData = data }

    /** Commits [change] to [sdk] itself, as a writer outside any model does. */
    @RequiresEdt
    fun commit(sdk: Sdk, change: SdkModificator.() -> Unit) {
        WriteAction.run<Throwable> {
            sdk.sdkModificator.apply {
                change()
                commitChanges()
            }
        }
    }

    /** Moves [sdk] to [home], found through the file system first, as the file chooser does for a home the user picks. */
    @RequiresEdt
    fun commitHome(sdk: Sdk, home: String) {
        LocalFileSystem.getInstance().refreshAndFindFileByPath(home)
        commit(sdk) { homePath = home }
    }

    /** What the SDK entity's XML holds: a fresh modificator reloads the additional data from it. */
    fun persistedElixirData(sdk: Sdk): ElixirSdkAdditionalData? =
        sdk.sdkModificator.sdkAdditionalData as? ElixirSdkAdditionalData

    /** The Erlang SDK name [persistedElixirData] holds. */
    fun storedErlangName(sdk: Sdk): String? = persistedElixirData(sdk)?.getErlangSdkName()

    /** The Erlang SDK home [persistedElixirData] holds. */
    fun storedErlangHome(sdk: Sdk): String? = persistedElixirData(sdk)?.getErlangSdkHomePath()

    /** [erlangSdk] with the code paths its type sets up: for the plugin's own type, its home's stdlib ebin. */
    @RequiresEdt
    fun withCodePaths(erlangSdk: Sdk): Sdk = erlangSdk.also { (it.sdkType as SdkType).setupSdkPaths(it) }

    /** [erlangSdk] moved to [newHome], with that home's code paths in place of the old ones, as `SdkEditor` takes them. */
    @RequiresEdt
    fun moveHome(erlangSdk: Sdk, newHome: String) {
        commit(erlangSdk) {
            homePath = newHome
            removeAllRoots()
        }
        withCodePaths(erlangSdk)
    }

    /**
     * An Erlang SDK [erlangName] of [erlangType] at [erlangHomePath] with its code paths, then an Elixir SDK [name] at
     * [elixirHomePath] paired with it and set up, both added to the table with [add].
     */
    @RequiresEdt
    fun pairedInTable(
        name: String,
        erlangHomePath: String = erlangHomeWithEbin("27", "27.3.4"),
        erlangName: String = "$name's Erlang",
        add: (Sdk) -> Sdk = ::register,
        erlangType: SdkType = ErlangSdkType.instance,
        elixirHomePath: String = elixirHome("1.18.4"),
    ): Pair<Sdk, Sdk> {
        val erlang = withCodePaths(add(erlangSdk(erlangName, erlangHomePath, erlangType)))
        val elixir = commitPairing(add(elixirSdk(name, elixirHomePath)), erlang)
        ElixirSdkPathConfigurator.configure(elixir)
        return erlang to elixir
    }

    /** [elixirSdk]'s pairing as its XML stores it: [erlangName], and [erlangHome] when given; nothing resolved. */
    fun storedPairing(elixirSdk: Sdk, erlangName: String, erlangHome: String? = null): ElixirSdkAdditionalData =
        ElixirSdkAdditionalData(elixirSdk).apply {
            readExternal(
                Element("additional").apply {
                    setAttribute("erlang-sdk-name", erlangName)
                    if (erlangHome != null) setAttribute("erlang-sdk-home-path", erlangHome)
                },
            )
        }

    /** Commits [storedPairing] to [elixirSdk]. */
    @RequiresEdt
    fun commitPairing(elixirSdk: Sdk, erlangName: String, erlangHome: String? = null): Sdk =
        elixirSdk.also { commit(it, storedPairing(it, erlangName, erlangHome)) }

    /** Runs as a small IDE, whose SDK pages have no Project Structure, until [disposable] is disposed. */
    fun asSmallIde(disposable: Disposable) {
        ProcessOutput.isSmallIdeOverride = true
        Disposer.register(disposable) { ProcessOutput.isSmallIdeOverride = null }
        ApplicationManager.getApplication().replaceService(SdkPageInDialog::class.java, NoProjectStructureSdkPage(), disposable)
    }

    /**
     * Runs the events queued on the EDT, as a closed dialog's `invokeLater`, and waits for the set-ups of Elixir SDKs'
     * paths, save those an open dialog holds back.
     */
    @RequiresEdt
    fun settle() {
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
        waitUntil("the Elixir SDKs' paths are set up") {
            service<ElixirSdkPathFlow>().jobs().none { ModalityState.current().accepts(modalityOf(it)) }
        }
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
    }

    /** Read off the EDT, where the default modality is the coroutine's rather than the open dialog's. */
    private fun modalityOf(job: Job): ModalityState {
        val context = (job as CoroutineScope).coroutineContext.minusKey(Job) + Dispatchers.Default
        return runBlocking(context) { ModalityState.defaultModalityState() }
    }

    /**
     * As a dialog shows [page], a turn after building it. Its `JBTabs` are left unnotified: their `showNotify` needs a glass
     * pane a headless page has none of.
     */
    fun showBesideTabs(page: JComponent) {
        fun show(component: Component) {
            if (component !is JComponent) return
            ComponentUtil.forceMarkAsShowing(component, true)
            if (UIUtil.uiTraverser(component).filter(JBTabsImpl::class.java).isEmpty) {
                UiNotifyConnector.forceNotifyIsShown(component)
            } else {
                component.components.forEach(::show)
            }
        }
        show(page)
        settle()
    }

    /** [block] with a modal dialog open, as Settings and Project Structure are. */
    // The platform has no public way to enter a modality without showing a window.
    @Suppress("JetBrainsInternalApiUsage")
    @RequiresEdt
    fun inADialog(block: () -> Unit) {
        val dialog = Any()
        LaterInvocator.enterModal(dialog)
        try {
            block()
        } finally {
            LaterInvocator.leaveModal(dialog)
        }
    }

    /**
     * Holds the version read of [home] off the EDT, so whatever waits for it waits, until the returned function is called
     * or [disposable] is disposed.
     */
    fun holdReadOf(home: String, disposable: Disposable): () -> Unit {
        val real = wslCompat
        val released = CountDownLatch(1)
        val held = object : WslCompatService by real {
            override fun canonicalizePath(path: String): String {
                if (path == home && !ApplicationManager.getApplication().isDispatchThread) released.hold()
                return real.canonicalizePath(path)
            }
        }
        Disposer.register(disposable, released::countDown)
        ApplicationManager.getApplication().replaceService(WslCompatService::class.java, held, disposable)
        return released::countDown
    }

    /** Waits until [condition] holds; a failure says [message], then [state] as it is by then. */
    @RequiresEdt
    fun waitUntil(
        message: String,
        timeoutMillis: Long = HANG_LIMIT.inWholeMilliseconds,
        state: () -> String = { "" },
        condition: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) {
                // Lands in the JUnit XML's system-err, beside the failure.
                System.err.println(ThreadDumper.dumpThreadsToString())
                throw AssertionError(
                    "$message${state()} (watch: ${SdkVersionWatchService.describeForTests()}; " +
                        "${SdkVersionsFiller.describeForTests()})"
                )
            }
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
            Thread.sleep(10)
        }
    }

    /**
     * Project Structure open over [model]: an `SdkEditor` for each copy, as `JdkListConfigurable.loadTree` builds one per
     * SDK, each disposed with [parent]. Returns them by copy.
     */
    @RequiresEdt
    fun openEditors(project: Project, model: ProjectSdksModel, parent: Disposable): Map<Sdk, SdkEditor> =
        model.projectSdks.values.associateWith { copy ->
            openEditor(project, model, copy).also { Disposer.register(parent, it::disposeUIResources) }
        }

    /** An `SdkEditor` on [copy], [model]'s, as `JdkListConfigurable.loadTree` builds one; its caller disposes it. */
    @RequiresEdt
    fun openEditor(project: Project, model: ProjectSdksModel, copy: Sdk): SdkEditor =
        SdkEditor(project, model, History(object : Place.Navigator {}), copy)

    /** A tree of [editors], each in a node as `JdkListConfigurable.loadTree` puts its `JdkConfigurable`, by its copy. */
    fun editorTree(editors: Map<Sdk, SdkEditor>): Tree {
        // A bare root, as `findNodeByObject` reads only `MyNode`s.
        val root = DefaultMutableTreeNode()
        for ((copy, editor) in editors) root.add(MasterDetailsComponent.MyNode(EditorInTree(copy, editor)))
        return Tree(DefaultTreeModel(root))
    }

    /** [editor] in a tree, its Name its display name, as `JdkConfigurable` holds it. */
    private class EditorInTree(private val copy: Sdk, private val editor: SdkEditor) : NamedConfigurable<Sdk>() {
        override fun getDisplayName(): String = editor.actualSdkName

        override fun setDisplayName(name: String) {
            editor.setNewSdkName(name)
        }

        override fun getEditableObject(): Sdk = copy

        // The slogan repeats the SDK's name.
        @Suppress("DialogTitleCapitalization")
        override fun getBannerSlogan(): String = displayName

        override fun createOptionsPanel(): JComponent = editor.createComponent()!!

        override fun isModified(): Boolean = editor.isModified

        override fun apply() {
            editor.apply()
        }

        override fun reset() {
            editor.reset()
        }
    }

    /**
     * A Project Structure dialog's model, as IntelliJ IDEA's holds it, reset from the table, with [openEditors] open over
     * it; all disposed with [parent], the editors first.
     */
    @RequiresEdt
    fun projectStructure(project: Project, parent: Disposable): ProjectSdksModel = projectStructureEditors(project, parent).model

    /** [projectStructure], with its editors. */
    @RequiresEdt
    fun projectStructureEditors(project: Project, parent: Disposable): ProjectStructureEditors {
        val model = ProjectSdksModel().apply { reset(project) }
        // Registered first, so disposed after the editors.
        Disposer.register(parent, model::disposeUIResources)
        return ProjectStructureEditors(model, openEditors(project, model, parent))
    }

    /** [model] with an `SdkEditor` open on each of its copies, by copy, as Project Structure holds them. */
    class ProjectStructureEditors(val model: ProjectSdksModel, val editors: Map<Sdk, SdkEditor>) {
        /** [sdk]'s copy in [model]. */
        fun copyOf(sdk: Sdk): Sdk = model.projectSdks.getValue(sdk)

        fun editorOf(sdk: Sdk): SdkEditor = editors.getValue(copyOf(sdk))

        /** [sdk]'s page: its editor's component. */
        fun pageOf(sdk: Sdk): JComponent = editorOf(sdk).createComponent()!!

        /** The editors that read modified applied, then the model, as Project Structure's Apply does, and its pass run. */
        fun apply() {
            editors.values.filter(SdkEditor::isModified).forEach(SdkEditor::apply)
            applyTheModel()
        }

        fun applyTheModel() {
            model.apply()
            settle()
        }
    }

    /** Each SDK field's popup finds the Elixir install at [home] on disk, or none when null, until [disposable] is disposed. */
    fun detectsElixir(home: String?, disposable: Disposable) {
        ApplicationManager.getApplication().replaceService(SdkDetector::class.java, DetectingElixir(home), disposable)
    }
}

/** Finds the Elixir install at [home], or none when null, as each field's popup opens. */
private class DetectingElixir(private val home: String?) : SdkDetector() {
    override fun getDetectedSdksWithUpdate(project: Project?, lifetime: Disposable, callbackModality: ModalityState, listener: DetectedSdkListener) {
        listener.onSearchStarted()
        // Gotcha: the three-argument `onSdkDetected` reaches the field's list with its home and version swapped.
        home?.let { listener.onSdkDetected(ElixirSdkType.instance as SdkType, SdkType.SdkEntry(it, "1.18.4")) }
        listener.onSearchCompleted()
    }
}
