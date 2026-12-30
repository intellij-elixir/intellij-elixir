package org.elixir_lang.tool_manager.mise

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.junit.reportedByTheFileWatcher
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.tool_manager.ToolEntry
import org.elixir_lang.tool_manager.ToolManagerResult
import org.elixir_lang.tool_manager.versions
import org.elixir_lang.tool_manager.watchAndLoad
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The VFS turns what the file watcher reports into events only for files it has loaded, so these run a real refresh
 * over real directories rather than handing [MiseRefreshTrigger.shouldTrigger] an event.
 */
class MiseWatchTest : HeavyTestCase() {
    private val lfs get() = LocalFileSystem.getInstance()
    private val watchRequests: MutableSet<LocalFileSystem.WatchRequest> = ConcurrentHashMap.newKeySet()
    private lateinit var root: Path
    private lateinit var installs: Path

    override fun setUp() {
        super.setUp()
        root = createTempDirectory().toPath()
        installs = Files.createDirectories(root.resolve("installs"))
    }

    override fun tearDown() {
        try {
            lfs.removeWatchedRoots(watchRequests)
        } finally {
            super.tearDown()
        }
    }

    fun testAVersionDirectoryCreatedInAWatchedToolDirStartsAnInstall() {
        val elixir = Files.createDirectories(installs.resolve("elixir"))
        Files.createDirectories(elixir.resolve("1.20.5-otp-27"))
        lfs.watchAndLoad(path(elixir), watchRequests)

        val events = events { Files.createDirectories(elixir.resolve("1.20.5-otp-28/bin")) }

        assertTrue(events.toString(), events.any { MiseRefreshTrigger.startsAnInstall(it, setOf(path(elixir))) })
    }

    fun testAVersionDirectoryRenamedInAWatchedToolDirStartsAnInstall() {
        val elixir = Files.createDirectories(installs.resolve("elixir"))
        val aside = Files.createDirectories(elixir.resolve("aside"))
        lfs.watchAndLoad(path(elixir), watchRequests)

        val events = events { rename(aside, "1.20.5-otp-28") }

        assertTrue(events.toString(), events.any { MiseRefreshTrigger.startsAnInstall(it, setOf(path(elixir))) })
    }

    fun testAVersionDirectoryMovedOutOfAWatchedToolDirStartsNoInstall() {
        val elixir = Files.createDirectories(installs.resolve("elixir"))
        val version = lfs.refreshAndFindFileByNioFile(Files.createDirectories(elixir.resolve("1.20.5-otp-28")))!!
        val elsewhere = lfs.refreshAndFindFileByNioFile(root)!!

        val events = events { WriteAction.runAndWait<Throwable> { version.move(this, elsewhere) } }

        assertTrue("precondition: $events", events.any { it is VFileMoveEvent })
        assertFalse(events.toString(), events.any { MiseRefreshTrigger.startsAnInstall(it, setOf(path(elixir))) })
    }

    fun testDeletingAnInstallPathIsReported() {
        val elixir = Files.createDirectories(installs.resolve("elixir"))
        val version = Files.createDirectories(elixir.resolve("1.20.5-otp-28"))
        Files.writeString(version.resolve("VERSION"), "1.20.5")
        lfs.watchAndLoad(path(elixir), watchRequests)

        val events = events { version.toFile().deleteRecursively() }

        assertTrue(events.toString(), events.any { MiseRefreshTrigger.uninstalls(it, setOf(path(version))) })
    }

    fun testDeletingAToolDirIsReported() {
        val elixir = Files.createDirectories(installs.resolve("elixir"))
        val version = Files.createDirectories(elixir.resolve("1.20.5-otp-28"))
        lfs.watchAndLoad(path(elixir), watchRequests)

        val events = events { elixir.toFile().deleteRecursively() }

        assertTrue(events.toString(), events.any { MiseRefreshTrigger.uninstalls(it, setOf(path(version))) })
    }

    fun testAVersionDirectoryCreatedInAToolDirThatAppearedLaterIsReported() {
        lfs.watchAndLoad(path(installs), watchRequests)
        val elixir = installs.resolve("elixir")
        lfs.watchAndLoad(path(elixir), watchRequests)
        val created = events { Files.createDirectories(elixir) }
        assertTrue("precondition: $created", created.any { it is VFileCreateEvent && it.path == path(elixir) })
        lfs.watchAndLoad(path(elixir), watchRequests)

        val events = events { Files.createDirectories(elixir.resolve("1.20.5-otp-28")) }

        assertTrue(events.toString(), events.any { MiseRefreshTrigger.startsAnInstall(it, setOf(path(elixir))) })
    }

    fun testAFileCreatedInTrustedConfigsIsReported() {
        val trustedConfigs = Files.createDirectories(root.resolve("state/trusted-configs"))
        Files.writeString(trustedConfigs.resolve("project-a"), "")
        MiseRefreshTrigger.watchPaths(lfs, listOf(path(trustedConfigs)), watchRequests)

        val events = events { Files.writeString(trustedConfigs.resolve("project-b"), "") }

        assertTrue(events.toString(), events.any { it is VFileCreateEvent && it.path == path(trustedConfigs.resolve("project-b")) })
    }

    fun testAConfigMiseListsAsksForAScanWhenItChangesAndWhenItsFolderGoes() {
        val config = Files.writeString(Files.createDirectories(root.resolve("config/mise")).resolve("config.toml"), "")
        val scans = scansAsked(listOf(config))

        events {
            Files.writeString(config, "[tools]\nelixir = \"1.20.5-otp-28\"")
            Files.setLastModifiedTime(config, FileTime.fromMillis(System.currentTimeMillis() + 5_000))
        }
        assertEquals("the config changes", 1, scans.get())

        events { config.parent.toFile().deleteRecursively() }
        assertEquals("its folder goes", 2, scans.get())
    }

    /** As when another folder's config keeps mise failing, and so the trigger installed. */
    fun testAConfigCreatedInAContentRootAsksForAScanWhenItChangesToo() {
        val scans = scansAsked(emptyList())
        val config = hub().resolve("mise.toml")

        events { Files.writeString(config, "") }
        assertEquals("the config is created", 1, scans.get())

        events {
            Files.writeString(config, "[tools]\nelixir = \"1.20.5-otp-28\"")
            Files.setLastModifiedTime(config, FileTime.fromMillis(System.currentTimeMillis() + 5_000))
        }
        assertEquals("it changes", 2, scans.get())
    }

    fun testAFileRenamedToAConfigsNameInAContentRootAsksForAScan() {
        val backup = Files.writeString(hub().resolve("mise.toml.bak"), "")
        val scans = scansAsked(emptyList())

        rename(backup, "mise.toml")

        assertEquals(1, scans.get())
    }

    /** Beside a pin still to be installed, whose folder is watched too. */
    fun testRenamingAnInstalledPinsFolderAsksForAScan() {
        val installed = Files.createDirectories(installs.resolve("elixir/1.20.5-otp-28"))
        val pending = installed.resolveSibling("1.21.0-otp-28")
        val scans = scansAsked(
            emptyList(),
            mapOf(
                hub() to pin(installed, installed = true),
                root.resolve("web") to pin(pending, installed = false),
            ),
        )

        rename(installed, "aside")

        assertEquals(1, scans.get())
    }

    fun testATrustedConfigsDirectoryRenamedIntoPlaceIsLoaded() {
        val aside = Files.createDirectories(root.resolve("state/aside"))
        Files.writeString(aside.resolve("project-a"), "")
        val scans = scansAsked(emptyList(), stateDir = aside.parent)

        rename(aside, "trusted-configs")

        SdkFixtures.waitUntil("a scan is asked for, as the directory holds a trusted config") { scans.get() == 1 }
    }

    private fun pin(install: Path, installed: Boolean): ToolManagerResult =
        ToolManagerResult.Success(versions(elixir = ToolEntry("${install.fileName}", "$install", installed)))

    /** Renames the file or directory at [path] to [name] in the IDE. */
    private fun rename(path: Path, name: String) {
        val file = lfs.refreshAndFindFileByNioFile(path)!!
        WriteAction.runAndWait<Throwable> { file.rename(this, name) }
    }

    private fun hub(): Path = Files.createDirectories(root.resolve("hub"))

    /** How many scans mise's trigger asks for from now on, over [hub], for which mise lists [configs], after [results]. */
    private fun scansAsked(
        configs: List<Path>,
        results: Map<Path, ToolManagerResult> = emptyMap(),
        stateDir: Path? = null,
    ): AtomicInteger {
        val scans = AtomicInteger()
        val hub = hub()
        val trigger = onPooledThread {
            MiseRefreshTrigger.install(
                project,
                listOf(hub),
                results,
                Disposer.newCheckedDisposable(testRootDisposable, "cycle"),
                onChangeDetected = { scans.incrementAndGet() },
                configFiles = { configs },
                stateDir = { stateDir },
                resolveVersions = { null },
            )
        }
        Disposer.register(testRootDisposable, trigger)

        return scans
    }

    fun testATrustedConfigsDirectoryCreatedByTheFirstTrustIsFollowed() {
        val state = Files.createDirectories(root.resolve("state"))
        MiseRefreshTrigger.watchPaths(lfs, listOf(path(state), path(state.resolve("trusted-configs"))), watchRequests)
        val trustedConfigs = state.resolve("trusted-configs")
        val created = events { Files.writeString(Files.createDirectories(trustedConfigs).resolve("project-a"), "") }
        assertTrue("precondition: $created", created.any { it is VFileCreateEvent && it.path == path(trustedConfigs) })

        assertTrue(
            "the trust that created the directory wrote its file before the directory was loaded",
            MiseRefreshTrigger.directoryCreated(lfs, path(trustedConfigs), watchRequests),
        )
        val events = events { Files.writeString(trustedConfigs.resolve("project-b"), "") }

        assertTrue(events.toString(), events.any { it is VFileCreateEvent && it.path == path(trustedConfigs.resolve("project-b")) })
    }

    private fun path(path: Path): String = FileUtil.toSystemIndependentName(path.toString())

    /** The events under [root] once the file watcher has reported what [change] did there. */
    private fun events(change: () -> Unit): List<VFileEvent> {
        val events = mutableListOf<VFileEvent>()
        project.messageBus.connect(testRootDisposable).subscribe(
            VirtualFileManager.VFS_CHANGES,
            object : BulkFileListener {
                override fun after(batch: List<VFileEvent>) {
                    events += batch.filter { it.path.startsWith(path(root)) }
                }
            },
        )
        val before = Files.walk(root).use { paths -> paths.toList().toSet() }
        change()
        val after = Files.walk(root).use { paths -> paths.toList().toSet() }
        val changed = after.filter { it !in before || Files.isRegularFile(it) } + (before - after)
        changed.forEach(::reportedByTheFileWatcher)
        return events
    }
}
