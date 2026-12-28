package org.elixir_lang.sdk

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.registerOrReplaceServiceInstance
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.beam.BeamBytes
import org.elixir_lang.mix.sync.MixSyncTestHelpers.runSuspendOnPooledThread
import org.elixir_lang.sdk.SdkFixtures.elixirHome
import org.elixir_lang.sdk.SdkFixtures.erlangHome
import org.elixir_lang.sdk.SdkFixtures.erlangPrefixHome
import org.elixir_lang.sdk.SdkFixtures.otpVersionFile
import org.elixir_lang.sdk.SdkFixtures.otpVersionOnDisk
import org.elixir_lang.sdk.elixir.OtpMajor
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.WslCompatService
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType

class SdkVersionWatchServiceTest : PlatformTestCase() {
    override fun tearDown() {
        try {
            SdkVersionWatchService.beforeWatchRebuiltForTests = null
            ModuleRootModificationUtil.setModuleSdk(module, null)
            SdkVersionsStore.getInstance().clearForTests()
        } finally {
            super.tearDown()
        }
    }

    fun testEveryHeldHomeTheStoreHoldsIsWatched() {
        val erlang = erlangHome("27", "27.3.4")
        val elixir = elixirHome("1.20.5")
        hold(erlang, elixir)
        runSuspendOnPooledThread {
            SdkVersionsFiller.fill(erlang)
            SdkVersionsFiller.fill(elixir)
        }

        val expected = setOfNotNull(installationKey(erlang), installationKey(elixir))

        assertEquals(expected, SdkVersionWatchService.homesToWatch())
    }

    @RequiresEdt
    fun testRemovingTheOnlySdkOnAHomeForgetsIt() {
        SdkFixtures.installWatch(testRootDisposable)
        val home = erlangHome("27", "27.3.4")
        val erlangSdk = pointModuleAtPair("Removed", home)
        SdkFixtures.waitUntil("precondition: the module's SDK reads its Erlang home") {
            SdkVersionsStore.getInstance().otpVersion(home) != null
        }

        WriteAction.run<Throwable> { ProjectJdkTable.getInstance().removeJdk(erlangSdk) }

        SdkFixtures.waitUntil("an installation no SDK points at must stop being held, and so watched") {
            SdkVersionsStore.getInstance().otpVersion(home) == null
        }
    }

    @RequiresEdt
    fun testRemovingOneOfTwoSdksOnAHomeKeepsIt() {
        SdkFixtures.installWatch(testRootDisposable)
        val home = elixirHome("1.20.5")
        val removed = SdkFixtures.register(
            SdkFixtures.elixirSdk("Removed Elixir", home),
            testRootDisposable,
        )
        val kept = SdkFixtures.register(SdkFixtures.elixirSdk("Kept Elixir", home), testRootDisposable)
        ModuleRootModificationUtil.setModuleSdk(module, kept)
        SdkFixtures.waitUntil("precondition: the module's SDK reads its home") {
            SdkVersionsStore.getInstance().elixirVersions(home) != null
        }

        WriteAction.run<Throwable> { ProjectJdkTable.getInstance().removeJdk(removed) }
        SdkFixtures.watchSettles("the removal's re-ask finishes")

        assertNotNull(
            "two Elixir SDKs pairing one build with different Erlang SDKs share a home",
            SdkVersionsStore.getInstance().elixirVersions(home),
        )
    }

    fun testWatchingRefusesToRunUnderAReadAction() {
        val home = erlangHome("27", "27.3.4")

        val refusal: Throwable? = runSuspendOnPooledThread {
            runCatching {
                ReadAction.runBlocking<Throwable> {
                    SdkVersionFileWatcher.watch(setOf(home), testRootDisposable) {}
                }
            }.exceptionOrNull()
        }

        assertNotNull("a synchronous VFS refresh must not be invoked while holding a read action", refusal)
    }

    fun testTheVersionFilesOfAHomeAreTheOnesWatched() {
        assertTheVersionFileIsWatched(erlangHome("27", "27.3.4"), "releases")
    }

    fun testTheVersionFilesOfAnInstallPrefixHomeAreTheOnesWatched() {
        assertTheVersionFileIsWatched(erlangPrefixHome("27", "27.3.4"), "lib/erlang/releases")
    }

    private fun assertTheVersionFileIsWatched(home: String, releasesDir: String) {
        val watched = runSuspendOnPooledThread {
            SdkVersionFileWatcher.watch(setOf(home), testRootDisposable) {}
        }

        assertTrue(
            "the OTP_VERSION the version was read from must be among the watched paths; got $watched",
            watched.any { it.endsWith("/$releasesDir/27/OTP_VERSION") },
        )
    }

    @RequiresEdt
    fun testAnSdkAddedAfterInstallIsWatchedOffTheWriteAction() {
        val home = erlangHome("27", "27.3.4")
        val erlangSdk = SdkFixtures.erlangSdk("Watched After Add", home)
        val elixirSdk = SdkFixtures.register(
            SdkFixtures.elixirSdk("Watching Elixir", elixirHome("1.20.5")),
            testRootDisposable,
        )
        SdkFixtures.commitPairing(elixirSdk, erlangSdk)
        ModuleRootModificationUtil.setModuleSdk(module, elixirSdk)
        SdkFixtures.installWatch(testRootDisposable)

        // The table publishes its add inside its own write action. Watching there trips the refusal inside
        // SdkVersionFileWatcher.watch on the publishing thread, which surfaces as a logged error, not an exception.
        val (_, errors) = captureLoggedErrors { SdkFixtures.register(erlangSdk, testRootDisposable) }

        assertEmpty("adding an SDK must not watch inside the table's write action; got $errors", errors)
        val otpVersionFile = otpVersionFile(home)
        // Rewritten on each pass: the add hands the watch to a coroutine there is nothing here to await.
        SdkFixtures.waitUntil("an SDK added after install must end up watched") {
            WriteAction.run<Throwable> { VfsUtil.saveText(otpVersionFile, "27.3.5\n") }
            SdkVersionsStore.getInstance().otpVersion(home) == "27.3.5"
        }
    }

    @RequiresEdt
    fun testAVersionFileThatChangesIsReadAgain() {
        assertAChangedVersionFileIsReadAgain(erlangHome("27", "27.3.4"), "releases")
    }

    @RequiresEdt
    fun testAVersionFileOfAnInstallPrefixHomeThatChangesIsReadAgain() {
        assertAChangedVersionFileIsReadAgain(erlangPrefixHome("27", "27.3.4"), "lib/erlang/releases")
    }

    @RequiresEdt
    private fun assertAChangedVersionFileIsReadAgain(home: String, releasesDir: String) {
        pointModuleAtPair("Watched For Changes", home)
        SdkFixtures.installWatch(testRootDisposable)
        SdkFixtures.waitUntil("precondition: the module holds its Erlang home") {
            SdkFixtures.isWatched(home)
        }
        // Driven rather than awaited: `install` starts the first watch on a coroutine, and a file rewritten before
        // that registration lands is a change nothing was watching for.
        runSuspendOnPooledThread {
            SdkVersionsFiller.fill(home)
            SdkVersionWatchService.rewatch()
        }

        val otpVersionFile = otpVersionFile(home, releasesDir)
        // Through the VFS, because that is what publishes the change; a write behind its back is only noticed by a
        // refresh nothing in production would perform.
        WriteAction.run<Throwable> { VfsUtil.saveText(otpVersionFile, "27.3.5\n") }

        SdkFixtures.waitUntil("a version file under $releasesDir that changed must be read again") {
            SdkVersionsStore.getInstance().otpVersion(home) == "27.3.5"
        }
    }

    /** `/usr` beside the `/usr/lib/erlang` nested in it, as an intellij-erlang SDK beside a scanned one. */
    @RequiresEdt
    fun testAVersionFileSharedByAPrefixAndItsNestedHomeIsReadAgainForBoth() {
        val prefix = erlangPrefixHome("27", "27.3.4")
        val nested = File(prefix, "lib/erlang").path
        SdkFixtures.installWatch(testRootDisposable)
        hold(prefix, nested)
        runSuspendOnPooledThread {
            SdkVersionsFiller.fill(prefix)
            SdkVersionsFiller.fill(nested)
            SdkVersionWatchService.rewatch()
        }

        val otpVersionFile = otpVersionFile(prefix, "lib/erlang/releases")
        WriteAction.run<Throwable> { VfsUtil.saveText(otpVersionFile, "27.3.5\n") }

        SdkFixtures.waitUntil("a version file two homes share must be read again for both") {
            SdkVersionsStore.getInstance().otpVersion(prefix) == "27.3.5" &&
                SdkVersionsStore.getInstance().otpVersion(nested) == "27.3.5"
        }
    }

    @RequiresEdt
    fun testAVersionFileChangedWhileTheWatchIsRebuiltIsReadAgain() {
        val home = erlangHome("27", "27.3.4")
        val second = elixirHome("1.20.5")
        SdkFixtures.installWatch(testRootDisposable)
        hold(home, second)
        runSuspendOnPooledThread {
            SdkVersionsFiller.fill(home)
            SdkVersionWatchService.rewatch()
        }
        SdkFixtures.watchSettles("precondition: the watch on the first home is settled")
        val otpVersionFile = otpVersionFile(home)
        SdkVersionWatchService.beforeWatchRebuiltForTests = {
            SdkVersionWatchService.beforeWatchRebuiltForTests = null
            WriteAction.runAndWait<Throwable> { VfsUtil.saveText(otpVersionFile, "27.3.5\n") }
        }

        // A second home makes the watch rebuild, and the hook changes the first home's file as it does.
        runSuspendOnPooledThread {
            SdkVersionsFiller.fill(second)
            SdkVersionWatchService.rewatch()
        }

        SdkFixtures.waitUntil("a version file changed while the watch was rebuilt must be read again") {
            SdkVersionsStore.getInstance().otpVersion(home) == "27.3.5"
        }
    }

    @RequiresEdt
    fun testAnInstallationStillWatchesAfterAnEarlierInstallIsDisposed() {
        val home = erlangHome("27", "27.3.4")
        val first = Disposer.newDisposable(testRootDisposable, "first install")
        SdkVersionWatchService.install(first)
        SdkFixtures.installWatch(testRootDisposable)
        hold(home)

        Disposer.dispose(first)
        // Read only now, so only the installation still live can build the watch on it.
        runSuspendOnPooledThread {
            SdkVersionsFiller.fill(home)
            SdkVersionWatchService.rewatch()
        }

        val otpVersionFile = otpVersionFile(home)
        // A value no sibling test writes, so a fill one of them left running cannot satisfy the wait.
        assertFalse(
            "precondition: the asserted version is not already held",
            SdkVersionsStore.getInstance().otpVersion(home) == "27.3.6",
        )
        WriteAction.run<Throwable> { VfsUtil.saveText(otpVersionFile, "27.3.6\n") }

        SdkFixtures.waitUntil("the installation that is still live must go on reading version files") {
            SdkVersionsStore.getInstance().otpVersion(home) == "27.3.6"
        }
    }

    /**
     * The installation is replaced after it was read but before it was watched. The file is already in the VFS, so the
     * load the watch performs finds a cached entry - and `findChild` compares neither timestamp nor length.
     */
    @RequiresEdt
    fun testAnInstallationReplacedWhileNothingWatchedIsReadAgain() {
        val home = erlangHome("27", "27.3.4")
        // Loaded first, as reading it earlier would have left it.
        val loaded = otpVersionFile(home)
        val otpVersionFile = otpVersionOnDisk(home)

        // Written behind the VFS's back: through the VFS would publish the change this test is asking the watch
        // to discover for itself.
        otpVersionFile.writeText("27.3.9\n")
        // Same length and within one timestamp tick, a refresh would see it unchanged.
        assertTrue(
            "precondition: the rewrite moved the timestamp",
            otpVersionFile.setLastModified(loaded.timeStamp + 2_000),
        )

        val revalidated = CopyOnWriteArrayList<String>()
        runSuspendOnPooledThread {
            SdkVersionFileWatcher.watch(setOf(home), testRootDisposable) { revalidated.add(it) }
        }

        SdkFixtures.waitUntil("a home replaced while nothing watched it must be read again once it is watched") {
            revalidated.isNotEmpty()
        }
    }

    /** An in-place upgrade adds `releases/28` beside `releases/27` and rewrites nothing that was watched. */
    @RequiresEdt
    fun testAReleaseAddedBesideTheWatchedOneIsReadAgain() {
        assertAnAddedReleaseIsReadAgain(erlangHome("27", "27.3.4"), "releases")
    }

    @RequiresEdt
    fun testAReleaseAddedToAnInstallPrefixHomeIsReadAgain() {
        assertAnAddedReleaseIsReadAgain(erlangPrefixHome("27", "27.3.4"), "lib/erlang/releases")
    }

    @RequiresEdt
    private fun assertAnAddedReleaseIsReadAgain(home: String, releasesDir: String) {
        val revalidated = CopyOnWriteArrayList<String>()
        runSuspendOnPooledThread {
            SdkVersionFileWatcher.watch(setOf(home), testRootDisposable) { revalidated.add(it) }
        }
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
        revalidated.clear()

        File(home, "$releasesDir/28").mkdirs()
        File(home, "$releasesDir/28/OTP_VERSION").writeText("28.1\n")
        // What the file watcher does with a created path the VFS does not have: marks the nearest parent it has dirty.
        val releases = LocalFileSystem.getInstance()
            .findFileByPathIfCached("${FileUtil.toSystemIndependentName(home)}/$releasesDir")
        assertNotNull("precondition: watching loaded the directory holding the releases", releases)
        VfsUtil.markDirtyAndRefresh(false, false, false, releases)

        SdkFixtures.waitUntil("a release added under $releasesDir must read its home again") {
            revalidated.isNotEmpty()
        }
    }

    /** A version file read while it is being written is blank; the write that completes it must still be read. */
    @RequiresEdt
    fun testAHomeReadWhileItsVersionFileWasBlankIsReadOnceItIsWritten() {
        val home = blankHome().path
        SdkFixtures.installWatch(testRootDisposable)
        hold(home)
        runSuspendOnPooledThread {
            SdkVersionsFiller.fill(home)
            SdkVersionWatchService.rewatch()
        }
        assertNull("precondition: a blank version file reports nothing", SdkVersionsStore.getInstance().otpVersion(home))

        val otpVersionFile = otpVersionFile(home)
        WriteAction.run<Throwable> { VfsUtil.saveText(otpVersionFile, "27.3.7\n") }

        SdkFixtures.waitUntil("a home whose version file read blank must be read again once the file is written") {
            SdkVersionsStore.getInstance().otpVersion(home) == "27.3.7"
        }
    }

    /** The write that completes a blank version file can land before the watch loads it, which then fires no event. */
    @RequiresEdt
    fun testAHomeWhoseBlankVersionFileWasWrittenBeforeItWasWatchedIsRead() {
        val home = blankHome().path
        val otpVersionFile = otpVersionOnDisk(home)
        SdkFixtures.installWatch(testRootDisposable)
        // Behind the VFS's back, so the watch loads the complete file as though nothing had changed.
        SdkVersionWatchService.beforeWatchRebuiltForTests = { otpVersionFile.writeText("27.3.7\n") }

        // Only this home is held and read, so the read that starts the watch is its blank one.
        hold(home)
        runSuspendOnPooledThread { SdkVersionsFiller.fill(home) }

        SdkFixtures.waitUntil("a home read blank must be read once its watch starts, in case the write came first") {
            SdkVersionsStore.getInstance().otpVersion(home) == "27.3.7"
        }
    }

    @RequiresEdt
    fun testAHomeThatReadBlankIsNotWatchedOnceNothingHoldsIt() {
        val home = blankHome()

        assertReleasingABlankHomeUnwatchesIt(home.path, home.path)
    }

    /**
     * A home configured through a path that is not its canonical one, such as a symlink, is watched by its canonical
     * path while it reads blank, and must stop being watched when its hold goes, which names the configured path.
     */
    @RequiresEdt
    fun testAHomeThatReadBlankIsForgottenByItsConfiguredPath() {
        val home = blankHome()

        assertReleasingABlankHomeUnwatchesIt(throughAnotherPath(home), home.path)
    }

    /** Holds [configured], fills it blank and releases it: [home], its canonical path, must stop being watched. */
    @RequiresEdt
    private fun assertReleasingABlankHomeUnwatchesIt(configured: String, home: String) {
        val holder = Disposer.newDisposable(testRootDisposable, "blank home's holder")
        holdBlank(configured, home, holder)

        Disposer.dispose(holder)

        SdkFixtures.awaitUnwatched("a home nothing holds any more must not stay watched", home)
    }

    /**
     * A holder asks the store with the path it holds, so the write that completes a blank version file must answer that
     * path too, or the home is neither found through it nor wanted by it once it stops being unanswered.
     */
    @RequiresEdt
    fun testAHomeHeldThroughAnotherPathThatReadBlankAnswersThroughItOnceWritten() {
        val home = blankHome()
        val configured = throughAnotherPath(home)
        holdBlank(configured, home.path)

        WriteAction.run<Throwable> { VfsUtil.saveText(otpVersionFile(home.path), "27.3.7\n") }

        SdkFixtures.waitUntil("the held path must answer once its blank version file is written") {
            SdkVersionsStore.getInstance().otpVersion(configured) == "27.3.7"
        }
        SdkFixtures.watchSettles("the rewatch the answer requested settles")
        assertTrue("a held home must stay in the built watch once it answers", SdkFixtures.isInBuiltWatch(home.path))
    }

    /** Once a home has answered through the path its holder holds, a change to its version file must answer there too. */
    @RequiresEdt
    fun testAHomeHeldThroughAnotherPathAnswersThroughItWhenItsVersionFileChanges() {
        val home = File(erlangHome("27", "27.3.4"))
        val configured = throughAnotherPath(home)
        SdkFixtures.installWatch(testRootDisposable)
        hold(configured)
        runSuspendOnPooledThread { SdkVersionsFiller.fill(configured) }
        rewatch()
        assertEquals("precondition: the held path answers", "27.3.4", SdkVersionsStore.getInstance().otpVersion(configured))

        WriteAction.run<Throwable> { VfsUtil.saveText(otpVersionFile(home.path), "27.3.5\n") }

        SdkFixtures.waitUntil("the held path must answer with the changed version") {
            SdkVersionsStore.getInstance().otpVersion(configured) == "27.3.5"
        }
    }

    /**
     * An answer stored through the canonical path, as a platform hook's read records one, answers that path only, so
     * the path held through another spelling stays watched until a change to its version file answers it too.
     */
    @RequiresEdt
    fun testAHomeHeldThroughAnotherPathThatReadBlankAnswersThroughItOnceItsCanonicalPathWasReadFirst() {
        val home = blankHome()
        val configured = throughAnotherPath(home)
        holdBlank(configured, home.path)
        // Stored without writing the file, so no refresh of a changed file answers the held path first.
        SdkVersionsStore.getInstance().setOtpVersion(home.path, "27.3.4")
        SdkFixtures.watchSettles("the rewatch the canonical answer requested settles")
        assertNull("precondition: only the canonical path answers", SdkVersionsStore.getInstance().otpVersion(configured))

        WriteAction.run<Throwable> { VfsUtil.saveText(otpVersionFile(home.path), "27.3.5\n") }

        SdkFixtures.waitUntil("the held path must answer once its version file changes") {
            SdkVersionsStore.getInstance().otpVersion(configured) == "27.3.5"
        }
    }

    /**
     * Once the holder of a symlinked spelling goes, the installation another holder still holds is watched by its own
     * path: watched through the symlink, a symlink retargeted later would watch an install nothing holds.
     */
    @RequiresEdt
    fun testASymlinkNothingHoldsAnyMoreIsNotWatchedThroughOnceRetargeted() {
        val (home, other) = symlinkRetargetedAfterItsRelease()

        rewatch()

        val realOther = other.toRealPath()
        assertTrue(
            "an install nothing holds must not be watched through a symlink nothing holds: " +
                SdkVersionWatchService.watchedForTests(),
            SdkVersionWatchService.watchedForTests().none { Path.of(it).toRealPath() == realOther },
        )
        assertTrue("the installation still held must stay watched", SdkFixtures.isInBuiltWatch(home.toString()))
    }

    /**
     * A symlinked spelling released while another holder keeps its installation is watched by nobody, so once it is
     * held again it is read again: it may lead elsewhere now.
     */
    @RequiresEdt
    fun testASymlinkHeldAgainAfterItsReleaseIsReadThroughItsNewTarget() {
        val (_, _, link) = symlinkRetargetedAfterItsRelease()

        hold(link.toString())
        runSuspendOnPooledThread { SdkVersionsFiller.fillIfUnread(link.toString()) }

        assertEquals(
            "a symlink held again must be read through its new target",
            "28.0.1",
            SdkVersionsStore.getInstance().otpVersion(link.toString()),
        )
    }

    /** `mise install` of a newer patch moves `installs/erlang/27` to it and leaves the older install on disk. */
    @RequiresEdt
    fun testAHeldSymlinkMovedToAnotherInstallIsReadAtItsNewTarget() {
        val link = symlinkTo(erlangInstall("27", "27.3.4"))

        assertReadAtItsNewTarget(link, moved = link, erlangInstall("28", "28.0.1"))
    }

    @RequiresEdt
    fun testAHeldHomeUnderASymlinkThatMovesIsReadAtItsNewTarget() {
        val link = symlinkTo(erlangInstall("27", "27.3.4").parent)

        assertReadAtItsNewTarget(link.resolve("erlang"), moved = link, erlangInstall("28", "28.0.1").parent)
    }

    @RequiresEdt
    fun testAHeldSymlinkThroughAnotherThatMovesIsReadAtItsNewTarget() {
        val moved = symlinkTo(erlangInstall("27", "27.3.4"))

        assertReadAtItsNewTarget(symlinkTo(moved), moved, erlangInstall("28", "28.0.1"))
    }

    /** As once an install interrupted while its version file was blank is run again at another patch. */
    @RequiresEdt
    fun testAHeldSymlinkToAnInstallThatReadBlankIsReadAtItsNewTargetOnceItMoves() {
        val blank = blankHome().toPath().toRealPath()
        val link = symlinkTo(blank)
        holdBlank(link.toString(), blank.toString())

        retarget(link, erlangInstall("28", "28.0.1"))
        reportAsTheFileWatcherWould(link)

        SdkFixtures.waitUntil("a held home must be read once the symlink it is moves") {
            SdkVersionsStore.getInstance().otpVersion(link.toString()) == "28.0.1"
        }
    }

    /**
     * Holds and reads [home], an Erlang 27 home through the symlink [moved], then points [moved] at [target], which
     * makes [home] an Erlang 28.0.1 one: it must answer that, and then a change to the new install's version file.
     */
    @RequiresEdt
    private fun assertReadAtItsNewTarget(home: Path, moved: Path, target: Path) {
        SdkFixtures.installWatch(testRootDisposable)
        hold(home.toString())
        runSuspendOnPooledThread { SdkVersionsFiller.fill(home.toString()) }
        SdkFixtures.watchSettles("the rewatch the read requested settles")
        val versions = SdkVersionsStore.getInstance()
        assertEquals("precondition: the held home answers", "27.3.4", versions.otpVersion(home.toString()))

        retarget(moved, target)
        reportAsTheFileWatcherWould(moved)

        SdkFixtures.waitUntil("a held home must be read again once a symlink on its path moves") {
            versions.otpVersion(home.toString()) == "28.0.1"
        }
        SdkFixtures.watchSettles("the rewatch the new install requested settles")
        val otpVersionFile = LocalFileSystem.getInstance()
            .refreshAndFindFileByNioFile(home.toRealPath().resolve("releases/28/OTP_VERSION"))!!
        WriteAction.run<Throwable> { VfsUtil.saveText(otpVersionFile, "28.0.2\n") }
        SdkFixtures.waitUntil("a version file of the install the symlink moved to must be read again") {
            versions.otpVersion(home.toString()) == "28.0.2"
        }
    }

    @RequiresEdt
    fun testNoPathIsWatchedOnceNoHomeIsHeld() {
        val home = erlangHome("27", "27.3.4")
        val holder = Disposer.newDisposable(testRootDisposable)
        hold(home, holder = holder)
        SdkVersionsStore.getInstance().setOtpVersion(home, "27.3.4")
        SdkFixtures.installWatch(testRootDisposable)
        rewatch()
        assertFalse("precondition: its paths are watched", SdkVersionWatchService.watchedPathsForTests().isEmpty())

        Disposer.dispose(holder)
        rewatch()

        assertTrue("a path is still watched", SdkVersionWatchService.watchedPathsForTests().isEmpty())
    }

    /** The platform's watcher reports a change in a folder it was asked to watch, and nothing else. */
    private fun reportAsTheFileWatcherWould(changed: Path) {
        if (installationKey(changed.parent.toString()) !in SdkVersionWatchService.watchedPathsForTests()) return
        val file = LocalFileSystem.getInstance().findFileByPathIfCached(FileUtil.toSystemIndependentName(changed.toString()))
        assertNotNull("precondition: watching loaded the symlink", file)
        VfsUtil.markDirtyAndRefresh(false, false, false, file)
    }

    /**
     * A module pointed from an SDK on another spelling of an install to one on its own path still wants the install,
     * but nothing holds the spelling any more: watched through it, a spelling retargeted later would watch elsewhere.
     */
    @RequiresEdt
    fun testASpellingAModuleStopsUsingIsNotWatchedThoughItsInstallStaysInUse() {
        val home = File(erlangHome("27", "27.3.4"))
        val alias = throughAnotherPath(home)
        val elixirHome = elixirHome("1.20.5")
        SdkFixtures.installWatch(testRootDisposable)
        val (throughAlias, _) = SdkFixtures.registerPaired("Through Alias", alias, elixirHome, testRootDisposable)
        val (direct, _) = SdkFixtures.registerPaired("Direct", home.path, elixirHome, testRootDisposable)
        ModuleRootModificationUtil.setModuleSdk(module, throughAlias)
        SdkFixtures.awaitWatched("precondition: the module's spelling is watched", alias)

        ModuleRootModificationUtil.setModuleSdk(module, direct)
        SdkFixtures.waitUntil("precondition: the module holds the install's own path") {
            installationKey(home.path) in SdkHomeHolds.getInstance().wantedHomes().held
        }
        SdkFixtures.watchSettles("the rewatch settles")

        SdkFixtures.assertUnwatched("a spelling nothing holds any more must not stay watched", alias)
    }

    /**
     * The SDK is registered before the watch is installed and assigned to the module after, so the table reports
     * nothing and only the module roots say its installation is now in use.
     */
    @RequiresEdt
    fun testAnAlreadyRegisteredSdkAssignedToAModuleIsWatched() {
        val home = erlangHome("27", "27.3.4")
        // Where the watch and the store stood after each step, for a failure that is otherwise only its end state.
        val timeline = mutableListOf(snapshot("start", home))
        val erlangSdk = SdkFixtures.register(
            SdkFixtures.erlangSdk("Assigned Later Erlang", home),
            testRootDisposable,
        )
        timeline += snapshot("Erlang SDK registered", home)
        val elixirSdk = SdkFixtures.register(
            SdkFixtures.elixirSdk("Assigned Later Elixir", elixirHome("1.20.5")),
            testRootDisposable,
        )
        timeline += snapshot("Elixir SDK registered", home)
        SdkFixtures.commitPairing(elixirSdk, erlangSdk)
        SdkFixtures.installWatch(testRootDisposable)
        SdkFixtures.watchSettles("precondition: the installation's first watch settles")
        assertFalse(
            "precondition: nothing watches the home before a module uses it",
            SdkFixtures.isWatched(home),
        )
        assertNull(
            "precondition: nothing has read the home before a module uses it",
            SdkVersionsStore.getInstance().otpVersion(home),
        )
        timeline += snapshot("watch installed", home)

        ModuleRootModificationUtil.setModuleSdk(module, elixirSdk)
        timeline += snapshot("module SDK set", home)
        SdkFixtures.waitUntil("assigning a registered SDK to a module must read its installation") {
            SdkVersionsStore.getInstance().otpVersion(home) == "27.3.4"
        }

        val otpVersionFile = otpVersionFile(home)
        assertFalse(
            "precondition: the asserted version is not already held",
            SdkVersionsStore.getInstance().otpVersion(home) == "27.4.1",
        )
        timeline += snapshot("version file found", home)
        // Rewritten on each pass: the assignment hands the rewatch to a coroutine there is nothing here to await.
        SdkFixtures.waitUntil(
            "assigning a registered SDK to a module must put its installation under watch\n  " +
                timeline.joinToString("\n  ") + "\nat the deadline"
        ) {
            WriteAction.run<Throwable> { VfsUtil.saveText(otpVersionFile, "27.4.1\n") }
            SdkVersionsStore.getInstance().otpVersion(home) == "27.4.1"
        }
    }

    private fun snapshot(step: String, erlangHome: String): String =
        "$step: Erlang home's OTP version ${SdkVersionsStore.getInstance().otpVersion(erlangHome)}; " +
            "fills idle: ${SdkVersionWatchService.isIdleForTests()}; watch: ${SdkVersionWatchService.describeForTests()}"

    /**
     * A value re-read changes the store without changing which homes it holds, and each rebuild lists `releases/` and
     * refreshes the VFS per home, so an unchanged set must cost nothing.
     */
    @RequiresEdt
    fun testRewatchingAnUnchangedSetDoesNotRebuildTheWatch() {
        val home = elixirHome("1.20.5")
        hold(home)
        runSuspendOnPooledThread { SdkVersionsFiller.fill(home) }
        SdkFixtures.installWatch(testRootDisposable)

        // Settles `install`'s own first watch, which runs on a coroutine and could otherwise be the one that builds it.
        rewatch()

        assertFalse("a rewatch for a set already watched must not rebuild it", rewatch())
    }

    /**
     * A home skipped because its distribution is not installed is tried again once the distribution is, and not on every
     * rewatch before then: each rebuild does I/O for every home.
     */
    @RequiresEdt
    fun testAHomeThatCouldNotBeWatchedIsTriedAgainOnceItCanBe() {
        // A local home standing in for one in a distribution, so watching it once "installed" reads nothing remote.
        val home = erlangHome("27", "27.3.4")
        var installed = false
        val mock = MockWslCompatService()
        val wsl = object : WslCompatService by mock {
            override fun isReachable(path: String): Boolean =
                if (installationKey(path) == installationKey(home)) installed else mock.isReachable(path)
        }
        ApplicationManager.getApplication()
            .registerOrReplaceServiceInstance(WslCompatService::class.java, wsl, testRootDisposable)
        hold(home)
        SdkVersionsStore.getInstance().setOtpVersion(home, "27.3.4")
        SdkFixtures.installWatch(testRootDisposable)
        rewatch()

        assertFalse("nothing changed, so nothing is rebuilt", rewatch())

        installed = true
        assertTrue("a home the last rewatch could not watch is watched once it can be", rewatch())
    }

    /** What the platform's add-SDK flows and `SdkDetector`'s candidates do: ask a home's version with nothing holding it. */
    @RequiresEdt
    fun testAHomeReadWithNoHolderIsRecordedAndNeverWatched() {
        val home = erlangHome("27", "27.3.4")
        SdkFixtures.installWatch(testRootDisposable)

        runSuspendOnPooledThread { ErlangSdkType.instance.getVersionString(home) }
        rewatch()

        assertEquals("a home read with no holder is recorded", "27.3.4", SdkVersionsStore.getInstance().otpVersion(home))
        SdkFixtures.assertUnwatched("a home read with no holder must not be watched", home)
    }

    @RequiresEdt
    fun testAHomeReadWithNoHolderSurvivesTheSweepThatFollowsIt() {
        val unheld = readWithNoHolderThenSweep()

        assertEquals(
            "a home read with no holder must survive the sweep that follows it, so its reader finds it",
            "27.3.4",
            SdkVersionsStore.getInstance().otpVersion(unheld),
        )
    }

    @RequiresEdt
    fun testAHomeReadWithNoHolderIsForgottenAtTheSecondSweepAfterIt() {
        val unheld = readWithNoHolderThenSweep()
        assertNotNull(
            "precondition: the first sweep keeps the home",
            SdkVersionsStore.getInstance().otpVersion(unheld),
        )

        pointModuleAtANewElixirSdk("C")

        assertNull(
            "a home read with no holder must be forgotten once a whole sweep interval passes without a read",
            SdkVersionsStore.getInstance().otpVersion(unheld),
        )
    }

    /** An Erlang home read while the module holds Elixir SDK A's home, then one sweep, by pointing the module at B. */
    @RequiresEdt
    private fun readWithNoHolderThenSweep(): String {
        val unheld = erlangHome("27", "27.3.4")
        SdkFixtures.installWatch(testRootDisposable)
        pointModuleAtANewElixirSdk("A")
        runSuspendOnPooledThread { SdkVersionsFiller.fillIfUnread(unheld) }
        pointModuleAtANewElixirSdk("B")
        return unheld
    }

    /**
     * Points the module at a new Elixir SDK on a home of its own, then waits for the module's hold to land and for the
     * sweep releasing its previous SDK's home to finish, so two calls are two sweeps.
     */
    @RequiresEdt
    private fun pointModuleAtANewElixirSdk(name: String) {
        val home = elixirHome("1.20.5")
        val sdk = SdkFixtures.register(SdkFixtures.elixirSdk("Swept Elixir $name", home), testRootDisposable)
        ModuleRootModificationUtil.setModuleSdk(module, sdk)
        SdkFixtures.waitUntil("precondition: the module holds Elixir SDK $name's home") {
            SdkFixtures.isWatched(home)
        }
        SdkFixtures.watchSettles("precondition: the sweep settles")
    }

    @RequiresEdt
    fun testAHomeReadWithNoHolderIsReadAgainOnceHeld() {
        val erlangHome = erlangHome("27", "27.3.4")
        val elixirHome = elixirHome("1.20.5")
        SdkFixtures.installWatch(testRootDisposable)
        runSuspendOnPooledThread {
            SdkVersionsFiller.fillIfUnread(erlangHome)
            SdkVersionsFiller.fillIfUnread(elixirHome)
        }
        SdkFixtures.watchSettles("precondition: the watch settles")
        assertEquals("precondition: the home was read", "27.3.4", SdkVersionsStore.getInstance().otpVersion(erlangHome))
        // Behind the VFS's back: nothing watched the home, so nothing would have seen the change.
        otpVersionOnDisk(erlangHome).writeText("27.3.8\n")

        pointModuleAtPair("Taken Up", erlangHome, elixirHome)

        SdkFixtures.waitUntil("a home taken up after it was read with no holder must be read again") {
            SdkVersionsStore.getInstance().otpVersion(erlangHome) == "27.3.8"
        }
    }

    @RequiresEdt
    fun testAHomeTakenUpWhileItsVersionFileIsBlankIsReadAgainUntilItAnswers() {
        val home = erlangHome("27", "27.3.4")
        val versionFile = otpVersionOnDisk(home)
        SdkFixtures.installWatch(testRootDisposable)
        runSuspendOnPooledThread { SdkVersionsFiller.fillIfUnread(home) }
        SdkFixtures.watchSettles("precondition: the watch settles")
        takeUpWhileBlank(home)
        versionFile.writeText("27.3.8\n")

        runSuspendOnPooledThread { SdkVersionsFiller.fillIfUnread(home) }

        assertEquals(
            "a home taken up while its version file was blank must be read again until it answers",
            "27.3.8",
            SdkVersionsStore.getInstance().otpVersion(home),
        )
    }

    @RequiresEdt
    fun testAHomeTakenUpWhileItsVersionFileIsBlankIsReadOnceItsWatchStarts() {
        val home = erlangHome("27", "27.3.4")
        val versionFile = otpVersionOnDisk(home)
        runSuspendOnPooledThread { SdkVersionsFiller.fillIfUnread(home) }
        takeUpWhileBlank(home)
        // The install's write completes after the blank read and before the watch loads the file, so no event fires.
        SdkVersionWatchService.beforeWatchRebuiltForTests = { versionFile.writeText("27.3.8\n") }

        SdkFixtures.installWatch(testRootDisposable)

        SdkFixtures.waitUntil("a home taken up while its version file was blank must be read once its watch starts") {
            SdkVersionsStore.getInstance().otpVersion(home) == "27.3.8"
        }
    }

    /**
     * Taken up through another spelling, the blank read keeps what an unheld read stored under the canonical path, so
     * neither path reads as stale until it answers.
     */
    @RequiresEdt
    fun testAHomeTakenUpThroughAnotherPathWhileBlankIsReadOnceItsWatchStarts() {
        val home = File(erlangHome("27", "27.3.4"))
        val alias = throughAnotherPath(home)
        val versionFile = otpVersionOnDisk(home.path)
        runSuspendOnPooledThread { SdkVersionsFiller.fillIfUnread(home.path) }
        takeUpWhileBlank(home.path, held = alias)
        SdkVersionWatchService.beforeWatchRebuiltForTests = { versionFile.writeText("27.3.8\n") }

        SdkFixtures.installWatch(testRootDisposable)

        SdkFixtures.waitUntil("a home taken up through another path while blank must be read once its watch starts") {
            SdkVersionsStore.getInstance().otpVersion(alias) == "27.3.8"
        }
    }

    /**
     * A held spelling that read blank waits on its install, and an unheld read of the install before the watch starts
     * answers the install's own path only, so the held spelling is read through it once the watch starts.
     */
    @RequiresEdt
    fun testAHeldSpellingThatReadBlankIsReadOnceItsWatchStartsThoughItsInstallWasReadMeanwhile() {
        assertAHeldSpellingThatReadBlankIsReadOnceItsWatchStarts()
    }

    /** As above, with a sweep between the install's read and the watch's start. */
    @RequiresEdt
    fun testAHeldSpellingThatReadBlankIsReadOnceItsWatchStartsThoughASweepRanMeanwhile() {
        assertAHeldSpellingThatReadBlankIsReadOnceItsWatchStarts { SdkHomeHolds.getInstance().sweep {} }
    }

    /**
     * Holds a spelling of a blank install and reads it blank, then completes the install's version file and reads the
     * install with no holder. After [meanwhile], the watch starts and must read the spelling.
     */
    @RequiresEdt
    private fun assertAHeldSpellingThatReadBlankIsReadOnceItsWatchStarts(meanwhile: () -> Unit = {}) {
        SdkFixtures.uninstallWatch(testRootDisposable)
        val home = blankHome()
        val alias = throughAnotherPath(home)
        // A watch live before this test's own would rebuild only after the write and settle before the preconditions,
        // so one fails them on every run, not only on a slow runner.
        val written = CountDownLatch(1)
        SdkVersionWatchService.beforeWatchRebuiltForTests = { written.await(10, TimeUnit.SECONDS) }
        hold(alias)
        runSuspendOnPooledThread { SdkVersionsFiller.fillIfUnread(alias) }
        otpVersionOnDisk(home.path).writeText("27.3.5\n")
        written.countDown()
        SdkFixtures.watchSettles("a watch live before this test's own settles")
        SdkVersionWatchService.beforeWatchRebuiltForTests = null
        runSuspendOnPooledThread { SdkVersionsFiller.fillIfUnread(home.path) }
        assertEquals(
            "precondition: the install's own path answers",
            "27.3.5",
            SdkVersionsStore.getInstance().otpVersion(home.path),
        )
        assertNull("precondition: the held spelling has no answer", SdkVersionsStore.getInstance().otpVersion(alias))
        meanwhile()

        SdkFixtures.installWatch(testRootDisposable)

        SdkFixtures.waitUntil("a held spelling that read blank must be read once its watch starts") {
            SdkVersionsStore.getInstance().otpVersion(alias) == "27.3.5"
        }
    }

    /** A held Elixir home read while its `Elixir.System.beam` was half written must be read once its watch starts. */
    @RequiresEdt
    fun testAnElixirHomeReadWhileItsSystemBeamWasHalfWrittenIsReadOnceItsWatchStarts() {
        val home = elixirHome("1.20.5")
        val beam = File(home, "lib/elixir/ebin/Elixir.System.beam").apply { writeText("not a beam yet") }
        SdkFixtures.installWatch(testRootDisposable)
        var majorBeforeTheWatch: OtpMajor? = null
        // The beam's write completes after the read and before the first watch of the home loads it, so no event fires.
        SdkVersionWatchService.beforeWatchRebuiltForTests = {
            SdkVersionWatchService.beforeWatchRebuiltForTests = null
            majorBeforeTheWatch = SdkVersionsStore.getInstance().elixirVersions(home)?.elixirOtpMajor
            beam.writeBytes(BeamBytes.elixirSystemBeam())
        }

        hold(home)
        runSuspendOnPooledThread { SdkVersionsFiller.fillIfUnread(home) }

        SdkFixtures.waitUntil("an Elixir home whose beam was half written must be read once its watch starts") {
            SdkVersionsStore.getInstance().elixirVersions(home)?.elixirOtpMajor is OtpMajor.Known
        }
        assertEquals("precondition: the half-written beam read as unread", OtpMajor.Unread, majorBeforeTheWatch)
    }

    @RequiresEdt
    fun testAnSdkAddedThatNoProjectUsesIsNotRead() {
        val home = erlangHome("27", "27.3.4")
        SdkFixtures.installWatch(testRootDisposable)

        SdkFixtures.register(SdkFixtures.erlangSdk("Unused Erlang", home), testRootDisposable)

        assertNull(
            "an SDK no open project uses must not be read when it is added",
            SdkVersionsStore.getInstance().otpVersion(home),
        )
    }

    /**
     * Points the module at an Elixir SDK on [elixirHome] paired with an Erlang SDK on [erlangHome], and returns the
     * Erlang SDK.
     */
    @RequiresEdt
    private fun pointModuleAtPair(
        name: String,
        erlangHome: String,
        elixirHome: String = elixirHome("1.20.5"),
    ): Sdk {
        val (elixirSdk, erlangSdk) = SdkFixtures.registerPaired(name, erlangHome, elixirHome, testRootDisposable)
        ModuleRootModificationUtil.setModuleSdk(module, elixirSdk)
        return erlangSdk
    }

    /** Holds [homes] until [holder] is disposed, as a settings surface would. */
    private fun hold(vararg homes: String, holder: Disposable = testRootDisposable) =
        SdkHomeHolds.getInstance().hold(holder, homes.toList())

    /** An Erlang home whose `OTP_VERSION` is blank, as while an install is still writing it. */
    private fun blankHome(): File =
        File(erlangHome("27", "27.3.4")).also { otpVersionOnDisk(it.path).writeText("") }

    /**
     * Blanks [home]'s `OTP_VERSION` behind the VFS's back, as an install rewriting it leaves it while nothing watches
     * the home, then holds it through [held] and reads it blank, which keeps the version recorded.
     */
    @RequiresEdt
    private fun takeUpWhileBlank(home: String, held: String = home) {
        otpVersionOnDisk(home).writeText("")
        hold(held)
        runSuspendOnPooledThread { SdkVersionsFiller.fillIfUnread(held) }
        assertEquals(
            "precondition: a blank re-read keeps the version recorded",
            "27.3.4",
            SdkVersionsStore.getInstance().otpVersion(held),
        )
    }

    /** [home] spelled through a sibling folder, so its configured path is not its canonical one. */
    private fun throughAnotherPath(home: File): String {
        File(home.parentFile, "elsewhere").mkdirs()
        return "${home.parentFile.path}/elsewhere/../${home.name}"
    }

    /**
     * Holds a symlink to an Erlang 27 home and that home, reads through the symlink, releases the symlink's hold and
     * points the symlink at an Erlang 28 home. @return the 27 home, the 28 home and the symlink.
     */
    @RequiresEdt
    private fun symlinkRetargetedAfterItsRelease(): Triple<Path, Path, Path> {
        val home = File(erlangHome("27", "27.3.4")).toPath()
        val other = File(erlangHome("28", "28.0.1")).toPath()
        val link = symlinkTo(home)
        SdkFixtures.installWatch(testRootDisposable)
        val linkHolder = Disposer.newDisposable(testRootDisposable, "the symlink's holder")
        hold(link.toString(), holder = linkHolder)
        hold(home.toString())
        runSuspendOnPooledThread { SdkVersionsFiller.fill(link.toString()) }
        SdkFixtures.watchSettles("the rewatch the read requested settles")
        assertTrue("precondition: the installation is watched", SdkFixtures.isInBuiltWatch(home.toString()))
        assertEquals("precondition: the symlink answers", "27.3.4", SdkVersionsStore.getInstance().otpVersion(link.toString()))

        Disposer.dispose(linkHolder)
        SdkFixtures.watchSettles("the sweep and rewatch the release requested settle")
        retarget(link, other)
        return Triple(home, other, link)
    }

    private fun erlangInstall(major: String, otpVersion: String): Path =
        Path.of(erlangHome(major, otpVersion, name = "erlang")).toRealPath()

    private fun symlinkTo(target: Path): Path {
        val folder = FileUtil.createTempDirectory("sdk_link", null, true).toPath().toRealPath()
        return Files.createSymbolicLink(folder.resolve("current"), target)
    }

    private fun retarget(link: Path, target: Path) {
        Files.delete(link)
        Files.createSymbolicLink(link, target)
    }

    /** Installs the watch, holds [configured] by [holder] and fills it blank: [home], its canonical path, is watched. */
    @RequiresEdt
    private fun holdBlank(configured: String, home: String, holder: Disposable = testRootDisposable) {
        SdkFixtures.installWatch(testRootDisposable)
        hold(configured, holder = holder)
        runSuspendOnPooledThread { SdkVersionsFiller.fill(configured) }
        rewatch()
        // The rewatch's catch-up reads the home blank, and must not record that read after a row's next step.
        SdkFixtures.watchSettles("the reads the rewatch started settle")
        assertTrue(
            "precondition: the home is in the built watch while it reads blank",
            SdkFixtures.isInBuiltWatch(home),
        )
    }

    private fun rewatch(): Boolean = runSuspendOnPooledThread { SdkVersionWatchService.rewatch() }

}
