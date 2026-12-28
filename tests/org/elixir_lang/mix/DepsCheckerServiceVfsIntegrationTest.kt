package org.elixir_lang.mix

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.mix.sync.MixTestFixtures
import org.elixir_lang.notification.setup_sdk.Notifier
import org.elixir_lang.package_manager.*
import org.elixir_lang.sdk.condition.NoticeCause
import org.elixir_lang.sdk.condition.SdkNotices

/**
 * End-to-end integration tests for [DepsCheckerService] that exercise the real VFS event path:
 *
 * `VFS_CHANGES` publish -> `BulkFileListener.after` -> `pendingRoots` update +
 * `checkFlow.tryEmit` -> debounce(1500 ms) -> `runCheck` -> `rootStatusCache` update + `Notifier` call.
 *
 * Assertions are outcome-based: `pendingRootUrls`, cached status, notification state.
 * No assertion couples to internal coroutine scheduling order or exact timing.
 *
 * The real 1500 ms debounce fires in wall time; [waitUntil] (from [DepsCheckerServiceTestBase])
 * absorbs any CI jitter with a 10 s deadline while continuously pumping the IDE event queue.
 *
 * Shared infrastructure (fake package manager, [runSuspendOnPooledThread], [waitUntil],
 * [withMixDepsCheckEnabled], etc.) lives in [DepsCheckerServiceTestBase].
 */
class DepsCheckerServiceVfsIntegrationTest : DepsCheckerServiceTestBase() {

    // ── Tests ─────────────────────────────────────────────────────────────────

    /**
     * Publishes a real `VFS_CHANGES` event under `rootA/deps/`, drives the full debounced
     * `checkFlow` pipeline, and asserts externally visible outcomes:
     * - `rootStatusCache` reflects OUTDATED for `rootA` and still-OK for `rootB` (sibling root),
     * - `Notifier` shows an active outdated notification,
     * - `rootB` was **not** re-queried (its cached status was reused).
     */
    fun testVfsDepsChange_drivesDebouncedCheck_updatesVerdictNotificationAndCache() {
        // ── Arrange: two roots, both initially OK ─────────────────────────────
        val rootA = MixTestFixtures.createMixRoot(myFixture, "project_a")
        val rootB = MixTestFixtures.createMixRoot(myFixture, "project_b")
        statusByRootUrl[rootA.url] = depsStatus(DepState.OK)
        statusByRootUrl[rootB.url] = depsStatus(DepState.OK)

        val service = project.service<DepsCheckerService>()
        rescan()

        // Prime both roots into the cache so rootB has a cached entry.
        runSuspendOnPooledThread { service.checkDepsStatus("prime") }
        resetDepsStatusCallCounts()

        // Flip rootA to OUTDATED before the VFS event arrives.
        statusByRootUrl[rootA.url] = depsStatus(DepState.OUTDATED)

        withMixDepsCheckEnabled {
            // ── Act: fire a real VFS event under rootA/deps/ ──────────────────
            // Create a file under rootA/deps/ - the VFS write action fires VFS_CHANGES
            // synchronously, which BulkFileListener.after processes while still under
            // the write lock (which subsumes the read lock, satisfying @RequiresReadLock).
            fireVfsDepsEvent("project_a", "deps/phoenix/lib/x.ex")

            // ── Assert 1: debounce pipeline fires and produces an outdated notification ──
            waitUntil("debounced checkFlow should produce a NonOk verdict and fire the outdated notification") {
                Notifier.hasActiveMixDepsOutdatedNotification(project)
            }

            // ── Assert 2: post-run state is consistent ────────────────────────
            assertTrue(
                "pendingRootUrls should be empty after checkDepsStatus drains the pending set",
                service.pendingRootUrls.isEmpty(),
            )
            assertEquals(
                "rootA should be cached as NonOk after the debounced check",
                CachedRootStatus.NonOk,
                service.cachedStatusForUrl(rootA.url),
            )
            assertEquals(
                "rootB should still be cached as Ok (not re-queried by a rootA-only event)",
                CachedRootStatus.Ok,
                service.cachedStatusForUrl(rootB.url),
            )
            assertEquals(
                "rootB must not be re-queried when only rootA is in pendingRoots",
                0,
                depsStatusCallCountByRootUrl[rootB.url] ?: 0,
            )
        }
    }

    /**
     * After `root` becomes OUTDATED via a real VFS event and the notification fires,
     * a second VFS event under `root/deps/` (after the fake status reverts to OK)
     * drives the debounced pipeline again and clears the notification.
     */
    fun testVfsDepsChange_recoveryClearsOutdatedNotification() {
        val root = MixTestFixtures.createMixRoot(myFixture, "project_recover")
        statusByRootUrl[root.url] = depsStatus(DepState.OK)

        val service = project.service<DepsCheckerService>()
        rescan()

        runSuspendOnPooledThread { service.checkDepsStatus("prime") }
        resetDepsStatusCallCounts()

        withMixDepsCheckEnabled {
            // ── Phase 1: drive the root to OUTDATED via VFS event ────────────
            statusByRootUrl[root.url] = depsStatus(DepState.OUTDATED)
            fireVfsDepsEvent("project_recover", "deps/ecto/lib/ecto.ex")

            waitUntil("outdated notification should be active after first VFS event reaches debounce") {
                Notifier.hasActiveMixDepsOutdatedNotification(project)
            }

            // ── Phase 2: recover - flip to OK, fire another VFS event ────────
            statusByRootUrl[root.url] = depsStatus(DepState.OK)
            fireVfsDepsEvent("project_recover", "deps/ecto/lib/ecto.ex")

            waitUntil("outdated notification should be cleared after second VFS event + debounce") {
                !Notifier.hasActiveMixDepsOutdatedNotification(project)
            }

            assertEquals(
                "root should be cached as Ok after the recovery debounced check",
                CachedRootStatus.Ok,
                service.cachedStatusForUrl(root.url),
            )
        }
    }

    fun testAProjectNestedInAnotherIsCheckedOnItsOwnMixLockChange() {
        val outer = MixTestFixtures.createMixRoot(myFixture, "outer")
        val nested = MixTestFixtures.createMixRoot(myFixture, "outer/tools")
        statusByRootUrl[outer.url] = depsStatus(DepState.OK)
        statusByRootUrl[nested.url] = depsStatus(DepState.OK)
        val service = project.service<DepsCheckerService>()
        rescan()
        runSuspendOnPooledThread { service.checkDepsStatus("prime") }
        statusByRootUrl[nested.url] = depsStatus(DepState.OUTDATED)

        withMixDepsCheckEnabled {
            fireVfsDepsEvent("outer/tools", "mix.lock")

            waitUntil("the nested project's own mix.lock change is checked") {
                Notifier.hasActiveMixDepsOutdatedNotification(project)
            }
            assertEquals(CachedRootStatus.NonOk, service.cachedStatusForUrl(nested.url))
        }
    }

    fun testAnUmbrellaThatStopsHoldingItsAppIsCheckedAsTheAppOnceItsMixExsChanges() {
        // The umbrella is no module's content root: only its app is, so the app's deps are the umbrella's.
        val umbrellaMixExs = myFixture.tempDirFixture.createFile("hub/mix.exs", MixTestFixtures.umbrellaMixExs("Hub"))
        val web = MixTestFixtures.createMixRoot(myFixture, "hub/apps/web")
        statusByRootUrl[umbrellaMixExs.parent.url] = depsStatus(DepState.OUTDATED)
        statusByRootUrl[web.url] = depsStatus(DepState.OK)
        rescan()

        withMixDepsCheckEnabled {
            runSuspendOnPooledThread { project.service<DepsCheckerService>().runCheck("prime") }
            assertTrue("the umbrella's deps are outdated", Notifier.hasActiveMixDepsOutdatedNotification(project))

            ApplicationManager.getApplication().runWriteAction {
                umbrellaMixExs.setBinaryContent(NO_APPS_MIX_EXS.toByteArray())
            }

            waitUntil("the app, now a project of its own, is checked in place of the umbrella") {
                !Notifier.hasActiveMixDepsOutdatedNotification(project)
            }
        }
    }

    fun testAnUmbrellaInsideAnotherThatStopsHoldingItsAppIsCheckedAsTheAppOnceItsMixExsChanges() {
        // Only the inner umbrella's app is a module's content root, so the app's deps are the outer umbrella's.
        val hub = myFixture.tempDirFixture.createFile("hub/mix.exs", MixTestFixtures.umbrellaMixExs("Hub")).parent
        val innerMixExs = myFixture.tempDirFixture.createFile("hub/apps/inner/mix.exs", INNER_MIX_EXS)
        val web = MixTestFixtures.createMixRoot(myFixture, "hub/apps/inner/apps/web")
        statusByRootUrl[hub.url] = depsStatus(DepState.OUTDATED)
        statusByRootUrl[web.url] = depsStatus(DepState.OK)
        rescan()

        withMixDepsCheckEnabled {
            runSuspendOnPooledThread { project.service<DepsCheckerService>().runCheck("prime") }
            assertTrue("the outer umbrella's deps are outdated", Notifier.hasActiveMixDepsOutdatedNotification(project))

            ApplicationManager.getApplication().runWriteAction {
                innerMixExs.setBinaryContent(INNER_NO_APPS_MIX_EXS.toByteArray())
            }

            waitUntil("the app, now a project of its own, is checked in place of the outer umbrella") {
                !Notifier.hasActiveMixDepsOutdatedNotification(project)
            }
        }
    }

    fun testAnOuterUmbrellaWhoseInnerUmbrellaStopsHoldingOneOfItsAppsIsCheckedAgainOnceItsMixExsChanges() {
        // Both of the inner umbrella's apps are modules' content roots, so both take the outer umbrella's deps.
        val hub = myFixture.tempDirFixture.createFile("hub/mix.exs", MixTestFixtures.umbrellaMixExs("Hub")).parent
        val innerMixExs = myFixture.tempDirFixture.createFile("hub/apps/inner/mix.exs", INNER_MIX_EXS)
        MixTestFixtures.createMixRoot(myFixture, "hub/apps/inner/apps/web")
        val api = MixTestFixtures.createMixRoot(myFixture, "hub/apps/inner/apps/api")
        statusByRootUrl[hub.url] = depsStatus(DepState.OUTDATED)
        rescan()

        withMixDepsCheckEnabled {
            runSuspendOnPooledThread { project.service<DepsCheckerService>().runCheck("prime") }
            assertTrue("the outer umbrella's deps are outdated", Notifier.hasActiveMixDepsOutdatedNotification(project))

            // The outdated dep was the app's that leaves.
            statusByRootUrl[hub.url] = depsStatus(DepState.OK)
            statusByRootUrl[api.url] = depsStatus(DepState.OK)
            ApplicationManager.getApplication().runWriteAction {
                innerMixExs.setBinaryContent(
                    "defmodule Inner.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :inner, apps_path: \"apps\", apps: [:web]]\nend\n"
                        .toByteArray()
                )
            }

            waitUntil("the outer umbrella, which still holds the other app, is checked again") {
                !Notifier.hasActiveMixDepsOutdatedNotification(project)
            }
        }
    }

    fun testAnUmbrellaImportedAsOneModuleIsCheckedAgainOnceAnAppsMixExsChanges() {
        // Only the umbrella is a module's content root; Mix reads its apps' `mix.exs` for its deps.
        val hub = myFixture.tempDirFixture.createFile("hub/mix.exs", MixTestFixtures.umbrellaMixExs("Hub")).parent
        PsiTestUtil.addContentRoot(myFixture.module, hub)
        val webMixExs = myFixture.tempDirFixture.createFile("hub/apps/web/mix.exs", "defmodule Web.MixProject do\n  use Mix.Project\nend\n")
        statusByRootUrl[hub.url] = depsStatus(DepState.OUTDATED)
        rescan()

        withMixDepsCheckEnabled {
            runSuspendOnPooledThread { project.service<DepsCheckerService>().runCheck("prime") }
            assertTrue("the umbrella's deps are outdated", Notifier.hasActiveMixDepsOutdatedNotification(project))

            // The outdated dep was the one the app drops.
            statusByRootUrl[hub.url] = depsStatus(DepState.OK)
            ApplicationManager.getApplication().runWriteAction {
                webMixExs.setBinaryContent("defmodule Web.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :web]\nend\n".toByteArray())
            }

            waitUntil("the umbrella is checked again") { !Notifier.hasActiveMixDepsOutdatedNotification(project) }
        }
    }

    fun testAnUmbrellaInsideAnotherThatStartsHoldingAnAppIsCheckedAsTheOuterUmbrellaOnceItsMixExsChanges() {
        val hub = myFixture.tempDirFixture.createFile("hub/mix.exs", MixTestFixtures.umbrellaMixExs("Hub")).parent
        val innerMixExs = myFixture.tempDirFixture.createFile("hub/apps/inner/mix.exs", INNER_NO_APPS_MIX_EXS)
        val web = MixTestFixtures.createMixRoot(myFixture, "hub/apps/inner/apps/web")
        statusByRootUrl[hub.url] = depsStatus(DepState.OUTDATED)
        statusByRootUrl[web.url] = depsStatus(DepState.OK)
        rescan()

        withMixDepsCheckEnabled {
            runSuspendOnPooledThread { project.service<DepsCheckerService>().runCheck("prime") }
            assertFalse("precondition: the app is a project of its own", Notifier.hasActiveMixDepsOutdatedNotification(project))

            ApplicationManager.getApplication().runWriteAction {
                innerMixExs.setBinaryContent(INNER_MIX_EXS.toByteArray())
            }

            waitUntil("the outer umbrella, the app's deps project now, is checked") {
                Notifier.hasActiveMixDepsOutdatedNotification(project)
            }
        }
    }

    fun testAChangeInADeclaredDepsPathIsChecked() {
        val root = myFixture.tempDirFixture.createFile("vendored/mix.exs", VENDORED_MIX_EXS).parent
        PsiTestUtil.addContentRoot(myFixture.module, root)
        statusByRootUrl[root.url] = depsStatus(DepState.OK)
        val service = project.service<DepsCheckerService>()
        rescan()
        runSuspendOnPooledThread { service.checkDepsStatus("prime") }
        statusByRootUrl[root.url] = depsStatus(DepState.OUTDATED)

        withMixDepsCheckEnabled {
            fireVfsDepsEvent("vendored", "vendor/phoenix/lib/x.ex")

            waitUntil("the change in the declared deps path is checked") { Notifier.hasActiveMixDepsOutdatedNotification(project) }
        }
    }

    fun testAnUmbrellaIsCheckedAgainOnceAnAppIsAddedWhileFolderMarksAreNotAsked() {
        // Only the umbrella is a module's content root; Mix reads its apps' `mix.exs` for its deps.
        val hub = myFixture.tempDirFixture.createFile("hub/mix.exs", MixTestFixtures.umbrellaMixExs("Hub")).parent
        PsiTestUtil.addContentRoot(myFixture.module, hub)
        myFixture.tempDirFixture.createFile("hub/apps/web/mix.exs", "defmodule Web.MixProject do\n  use Mix.Project\nend\n")
        statusByRootUrl[hub.url] = depsStatus(DepState.OK)
        foldersNotAsked()
        rescan()

        withMixDepsCheckEnabled {
            runSuspendOnPooledThread { project.service<DepsCheckerService>().runCheck("prime") }
            assertFalse("precondition: the umbrella's deps are fetched", Notifier.hasActiveMixDepsOutdatedNotification(project))

            // The new app declares a dep not fetched; only a scan publishes it as one of the umbrella's.
            statusByRootUrl[hub.url] = depsStatus(DepState.OUTDATED)
            myFixture.tempDirFixture.createFile("hub/apps/api/mix.exs", "defmodule Api.MixProject do\n  use Mix.Project\nend\n")

            waitUntil("the umbrella is checked again") { Notifier.hasActiveMixDepsOutdatedNotification(project) }
        }
    }

    /** An app folder made before its `mix.exs`, as New Directory then New File make it. */
    fun testAnUmbrellaIsCheckedAgainOnceAnAppFolderGetsItsMixExsWhileFolderMarksAreNotAsked() {
        val hub = myFixture.tempDirFixture.createFile("hub/mix.exs", MixTestFixtures.umbrellaMixExs("Hub")).parent
        PsiTestUtil.addContentRoot(myFixture.module, hub)
        myFixture.tempDirFixture.createFile("hub/apps/web/mix.exs", "defmodule Web.MixProject do\n  use Mix.Project\nend\n")
        myFixture.tempDirFixture.findOrCreateDir("hub/apps/api")
        statusByRootUrl[hub.url] = depsStatus(DepState.OK)
        foldersNotAsked()
        rescan()

        withMixDepsCheckEnabled {
            runSuspendOnPooledThread { project.service<DepsCheckerService>().runCheck("prime") }
            assertFalse("precondition: the umbrella's deps are fetched", Notifier.hasActiveMixDepsOutdatedNotification(project))

            statusByRootUrl[hub.url] = depsStatus(DepState.OUTDATED)
            myFixture.tempDirFixture.createFile("hub/apps/api/mix.exs", "defmodule Api.MixProject do\n  use Mix.Project\nend\n")

            waitUntil("the umbrella is checked again") { Notifier.hasActiveMixDepsOutdatedNotification(project) }
        }
    }

    fun testAnOuterUmbrellaIsCheckedAgainOnceAnAppItsInnerUmbrellaStartsHoldingChangesBeforeTheScan() {
        val hub = myFixture.tempDirFixture.createFile("hub/mix.exs", MixTestFixtures.umbrellaMixExs("Hub")).parent
        val innerMixExs = myFixture.tempDirFixture.createFile("hub/apps/inner/mix.exs", innerHolding("[:web]"))
        MixTestFixtures.createMixRoot(myFixture, "hub/apps/inner/apps/web")
        val newMixExs = myFixture.tempDirFixture.createFile("hub/apps/inner/apps/new/mix.exs", "defmodule New.MixProject do\n  use Mix.Project\nend\n")
        statusByRootUrl[hub.url] = depsStatus(DepState.OK)
        val service = project.service<DepsCheckerService>()
        rescan()

        withMixDepsCheckEnabled {
            runSuspendOnPooledThread { service.runCheck("prime") }
            assertFalse("precondition: the outer umbrella's deps are fetched", Notifier.hasActiveMixDepsOutdatedNotification(project))

            ApplicationManager.getApplication().runWriteAction { innerMixExs.setBinaryContent(innerHolding("[:web, :new]").toByteArray()) }
            // The re-check that edit queues, run now so its debounce can't wait for the next edit.
            runSuspendOnPooledThread { service.checkDepsStatus("apps") }
            // `new` declares a dep not fetched, before the scan the `apps:` edit asked for publishes `new` as the outer
            // umbrella's.
            statusByRootUrl[hub.url] = depsStatus(DepState.OUTDATED)
            ApplicationManager.getApplication().runWriteAction { newMixExs.setBinaryContent(NEW_WITH_A_DEP_MIX_EXS.toByteArray()) }

            waitUntil("the outer umbrella is checked again") { Notifier.hasActiveMixDepsOutdatedNotification(project) }
        }
    }

    // ── Helpers unique to this subclass ───────────────────────────────────────

    /**
     * Creates or modifies a file at `<rootRelPath>/<fileRelPath>` under the fixture temp dir
     * via the VFS, which fires `VFS_CHANGES` and causes `BulkFileListener.after` to run.
     *
     * - If the file does not yet exist it is created (fires `VFileCreateEvent`).
     * - If the file already exists its content is updated (fires `VFileContentChangeEvent`).
     *
     * Both event types carry the file path and are matched by `MixEventClassifier.isDepsPathForRoot`,
     * so either reliably enqueues the affected root into `pendingRoots`.
     *
     * Parent directories are created as needed first. After the VFS write the EDT event queue
     * is drained once so any synchronously-posted invocations are processed before the caller
     * inspects state.
     */
    private fun fireVfsDepsEvent(rootRelPath: String, fileRelPath: String) {
        val slashIdx = fileRelPath.lastIndexOf('/')
        val parentRelPath = if (slashIdx > 0) "$rootRelPath/${fileRelPath.substring(0, slashIdx)}" else rootRelPath
        val parentDir = myFixture.tempDirFixture.findOrCreateDir(parentRelPath)
        val fileName = if (slashIdx > 0) fileRelPath.substring(slashIdx + 1) else fileRelPath
        val existingFile = parentDir.findChild(fileName)
        if (existingFile != null) {
            // Modify the existing file so a VFileContentChangeEvent is emitted, which also
            // satisfies isDepsPathForRoot and triggers the BulkFileListener.
            ApplicationManager.getApplication().runWriteAction {
                existingFile.setBinaryContent("# modified ${System.nanoTime()}".toByteArray())
            }
        } else {
            myFixture.tempDirFixture.createFile("$rootRelPath/$fileRelPath", "# generated by test")
        }
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
    }

    /** Holds the folders not marked as Mix marks them back, as "Don't ask again" does, until the test ends. */
    private fun foldersNotAsked() {
        SdkNotices(project).dontAskAgain(NoticeCause.ProjectStructureSuboptimal)
        Disposer.register(testRootDisposable) {
            val title = NoticeCause.ProjectStructureSuboptimal.doNotAskId
            PropertiesComponent.getInstance(project).apply {
                unsetValue("Notification.DoNotAsk-$title")
                unsetValue("Notification.DisplayName-DoNotAsk-$title")
            }
        }
    }
}

/** A project keeping its deps in `vendor`. */
private const val VENDORED_MIX_EXS =
    "defmodule Vendored.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :vendored, deps_path: \"vendor\"]\nend\n"

/** The `mix.exs` of `inner`, an umbrella that is an app of another, holding [apps]. */
private fun innerHolding(apps: String) =
    "defmodule Inner.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :inner, apps_path: \"apps\", apps: $apps]\nend\n"

/** The `mix.exs` of `new` declaring a dep. */
private const val NEW_WITH_A_DEP_MIX_EXS =
    "defmodule New.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :new, deps: [{:jason, \">= 0.0.0\"}]]\nend\n"

/** An umbrella's `mix.exs` that lists none of the folders under its `apps`. */
private const val NO_APPS_MIX_EXS =
    "defmodule NoApps.MixProject do\n  use Mix.Project\n\n  def project, do: [apps_path: \"apps\", apps: []]\nend\n"

/** The `mix.exs` of `inner`, an umbrella that is an app of another, whose `app:` Mix requires to match its folder. */
private const val INNER_MIX_EXS =
    "defmodule Inner.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :inner, apps_path: \"apps\"]\nend\n"

/** [INNER_MIX_EXS] listing none of the folders under its `apps`. */
private const val INNER_NO_APPS_MIX_EXS =
    "defmodule Inner.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :inner, apps_path: \"apps\", apps: []]\nend\n"
