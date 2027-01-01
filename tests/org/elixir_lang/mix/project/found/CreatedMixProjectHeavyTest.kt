package org.elixir_lang.mix.project.found

import com.intellij.facet.FacetManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.VfsTestUtil
import com.intellij.testFramework.replaceService
import com.intellij.testFramework.runInEdtAndWait
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.elixir_lang.Facet
import org.elixir_lang.isElixirModule
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.HANG_LIMIT
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.junit.read
import org.elixir_lang.junit.settleSdkNotices
import org.elixir_lang.mix.project.MIX_EXS
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS
import org.elixir_lang.mix.project._import.mixProjectIn
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.mix.project.mixProject
import org.elixir_lang.mix.sync.MixSyncTestHelpers.runSuspendOnPooledThread
import org.elixir_lang.sdk.SdkFixtures.inADialog
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.moveTo
import kotlin.io.path.readText
import kotlin.time.Duration.Companion.seconds

/** Which Mix projects created, copied, moved, renamed or attached in an open project get modules on IntelliJ IDEA. */
class CreatedMixProjectHeavyTest : HeavyTestCase() {
    override fun runInDispatchThread(): Boolean = false

    fun testOnlyAProjectTheScanRuleLetsThroughGetsAModule() = assertOnlyAProjectTheScanRuleLetsThroughGetsAModule(tempPath())

    fun testAnAttachedUmbrellasAppsGetTheirModules() = assertAnAttachedUmbrellasAppsGetTheirModules(tempPath())

    fun testAnUmbrellaAttachedDuringTheScanAtOpenIsScanned() {
        val folder = seeded()
        folder.opened { project ->
            folder.write(
                "../hub/.idea/hub.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
                "../hub/mix.exs" to UMBRELLA_MIX_EXS,
                "../hub/apps/alpha/mix.exs" to mixExs("alpha"),
            )
            folder.inIde("../hub")
            val scope = CoroutineScope(SupervisorJob())
            val untilClosed = Disposer.newDisposable()
            try {
                val created = CreatedMixProjects(project, scope)
                project.replaceService(CreatedMixProjects::class.java, created, untilClosed)

                runBlocking {
                    created.startAfter {
                        attachModule(project, folder.path.resolve("../hub/.idea/hub.iml").normalize())
                        emptyList()
                    }
                }

                assertEquals(
                    mapOf("test_app" to listOf("."), "hub" to listOf("../hub"), "alpha" to listOf("../hub/apps/alpha")),
                    folder.settledModules(project),
                )
            } finally {
                runBlocking { scope.coroutineContext.job.cancelAndJoin() }
                Disposer.dispose(untilClosed)
            }
        }
    }

    fun testAModuleFilePulledWithItsMixProjectIsKept() = assertPulledIsKept("extra/extra.iml", "extra")

    fun testAModuleFileOfAnotherNamePulledWithItsMixProjectIsKept() = assertPulledIsKept("extra/web.iml", "web")

    fun testAModuleFileInTheIdeaFolderPulledWithItsMixProjectIsKept() = assertPulledIsKept(".idea/extra.iml", "extra", contentRoot = "/extra")

    fun testAModuleFilePulledBesideAMixProjectWithNoneIsKept() =
        assertPulledIsKept("extra/extra.iml", "extra", beside = listOf("plain"))

    fun testACopiedModuleFileModulesXmlDoesNotListStopsNothing() {
        val folder = seeded(*mixProject("extra"))
        folder.opened { project ->
            folder.write("copy/extra.iml" to moduleFile("JAVA_MODULE"), *mixProject("copy", "extra"))
            folder.refreshed()

            assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra"), "extra-copy" to listOf("copy")), folder.settledModules(project))
        }
    }

    fun testAModuleRemovedByHandHoldsUpNothing() {
        val folder = seeded(*mixProject("tools/a"))
        folder.opened { project ->
            removeModule(project, "a")
            assertExtraGetsItsModule(folder, project)
        }
    }

    fun testAnUnloadedModuleHoldsUpNothing() {
        val folder = seeded(*mixProject("tools/a"))
        folder.opened { project ->
            @Suppress("UnstableApiUsage") runBlocking { ModuleManager.getInstance(project).setUnloadedModules(listOf("a")) }
        }
        folder.opened { project -> assertExtraGetsItsModule(folder, project) }
    }

    /** The Mix project `extra`, made now, gets its module beside `test_app`'s, though `modules.xml` lists `a`'s too. */
    private fun assertExtraGetsItsModule(folder: ReopenedFolder, project: Project) {
        assertTrue("a's file is listed", folder.moduleFiles().any { it.endsWith("/a.iml") })
        folder.write(*mixProject("extra"))
        folder.refreshed()

        assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.settledModules(project))
    }

    /**
     * An Update Project that brings the Mix project `extra` with the file [moduleFile] of its module [name] gives the
     * module what it lacks. One in each of [beside], which brings no file, gets its own.
     */
    private fun assertPulledIsKept(moduleFile: String, name: String, contentRoot: String = "", beside: List<String> = emptyList()) {
        val folder = seeded()
        val pulled = moduleFile("JAVA_MODULE", $$"""<excludeFolder url="file://$MODULE_DIR$/notes" />""")
            .replace($$"$MODULE_DIR$", $$"$MODULE_DIR$$$contentRoot")
        folder.opened { project ->
            folder.write(
                ".idea/modules.xml" to modulesXml(*listed(folder), moduleFile),
                moduleFile to pulled,
                *mixProject("extra"),
                "extra/notes/a.txt" to "a",
                *beside.flatMap { mixProject(it).asIterable() }.toTypedArray(),
            )

            holdingSettingsReads(project) {
                folder.refreshed()
                settle(project)
                assertEquals("$moduleFile while it is unread", pulled, folder.path.resolve(moduleFile).readText())
            }
            readSettingsFoundChanged(project)

            val expected = mapOf("test_app" to listOf("."), name to listOf("extra")) + beside.associateWith(::listOf)
            assertEquals(moduleFile, expected, folder.settledModules(project))
            assertTrue("$name is an Elixir module", read { moduleNamed(project, name).isElixirModule() })
            val extra = folder.inIde("extra")
            assertEquals("seen", setOf(extra), project.service<SeenMixProjects>().heldAmong(listOf(extra)))
        }
        assertTrue("the mark in $moduleFile", "/notes\"" in folder.path.resolve(moduleFile).readText())
    }

    fun testAMixProjectPulledBesideAListedModuleWithNoFileKeepsItsModule() =
        assertAMixProjectPulledBesideKeepsItsModule("extra", *mixProject("extra"))

    fun testAMixProjectPulledBesideAModuleForAFolderAlreadyThereKeepsItsModule() =
        assertAMixProjectPulledBesideKeepsItsModule("tools", "tools/tools.iml" to moduleFile("JAVA_MODULE"))

    /** `plain`, pulled with no module file, keeps the module made for it when [files] come too and `modules.xml` lists [name]'s module. */
    private fun assertAMixProjectPulledBesideKeepsItsModule(name: String, vararg files: Pair<String, String>) {
        val folder = seeded("tools/a.txt" to "a")
        folder.opened { project -> assertPlainKeepsItsModule(folder, project, name, modulesXml(*listed(folder), "$name/$name.iml"), *files) }
    }

    fun testAMixProjectPulledAsABranchIsSwitchedBackToKeepsItsModule() {
        val folder = seeded(*mixProject("extra"))
        folder.opened { project ->
            val files = (mixProject("extra").map { it.first } + "extra/extra.iml").map { it to folder.path.resolve(it).readText() }
            val bothListed = folder.path.resolve(".idea/modules.xml").readText()
            folder.path.resolve("extra").toFile().deleteRecursively()
            folder.write(".idea/modules.xml" to modulesXml(*listed(folder).filter { "extra" !in it }.toTypedArray()))
            folder.refreshed()
            readSettingsFoundChanged(project)
            assertEquals("on the other branch", mapOf("test_app" to listOf(".")), folder.settledModules(project))

            assertPlainKeepsItsModule(folder, project, "extra", bothListed, *files.toTypedArray())
        }
    }

    private fun assertPlainKeepsItsModule(folder: ReopenedFolder, project: Project, name: String, modulesXml: String, vararg files: Pair<String, String>) {
        folder.write(".idea/modules.xml" to modulesXml, *mixProject("plain"), *files)
        holdingSettingsReads(project) {
            folder.refreshed()
            settle(project)
        }
        readSettingsFoundChanged(project)

        assertEquals(mapOf("test_app" to listOf("."), name to listOf(name), "plain" to listOf("plain")), folder.settledModules(project))
    }

    /** The module files that [folder]'s `modules.xml` lists, by their paths in it. */
    private fun listed(folder: ReopenedFolder): Array<String> = folder.moduleFiles().map { it.removePrefix($$"$PROJECT_DIR$/") }.toTypedArray()

    fun testAFolderMovedCopiedOrRenamedInGetsItsModule() {
        val folder = seeded(*mixProject("tools/a"), *mixProject("extra"))
        folder.opened { project ->
            for (leftOut in listOf("a", "extra")) removeModule(project, leftOut)
            folder.write(*mixProject("../outside/moved"))
            val (outside, extra, a, root) = listOf("../outside/moved", "extra", "tools/a", "").map(folder::inIde)

            changeInIde { outside.move(this, root) }
            changeInIde { a.copy(this, root, "copied") }
            changeInIde { extra.rename(this, "renamed") }

            assertEquals(
                mapOf("test_app" to listOf("."), "moved" to listOf("moved"), "a" to listOf("copied"), "extra" to listOf("renamed")),
                folder.settledModules(project),
            )
        }
    }

    fun testALeftOutUmbrellaRenamedAboveAnAppsModuleGetsItsModule() {
        val folder = seeded(*mixProject("hub", mixExs = UMBRELLA_MIX_EXS), "hub/apps/alpha/mix.exs" to mixExs("alpha"), "hub/apps/beta/mix.exs" to mixExs("beta"))
        folder.opened { project ->
            for (leftOut in listOf("hub", "beta")) removeModule(project, leftOut)
            val hub = folder.inIde("hub")

            changeInIde { hub.rename(this, "centre") }

            assertEquals(
                mapOf("test_app" to listOf("."), "centre" to listOf("centre"), "alpha" to listOf("centre/apps/alpha")),
                folder.settledModules(project),
            )
        }
    }

    fun testInAnUnseededProjectARenamedUmbrellaAloneGetsItsModule() {
        val folder = unseeded(*mixProject("hub", mixExs = UMBRELLA_MIX_EXS), "hub/apps/alpha/mix.exs" to mixExs("alpha"))
        folder.opened { project ->
            val hub = folder.inIde("hub")

            changeInIde { hub.rename(this, "centre") }

            assertEquals(mapOf("test_app" to listOf("."), "centre" to listOf("centre")), folder.settledModules(project))
        }
    }

    fun testInAnUnseededProjectAFolderMovedInFromOutsideGivesEachOfItsProjectsAModule() {
        val folder = unseeded()
        folder.opened { project ->
            folder.write(*mixProject("../outside/libs/a"), *mixProject("../outside/libs/b"))
            val (libs, root) = listOf("../outside/libs", "").map(folder::inIde)

            changeInIde { libs.move(this, root) }

            assertEquals(
                mapOf("test_app" to listOf("."), "a" to listOf("libs/a"), "b" to listOf("libs/b")),
                folder.settledModules(project),
            )
        }
    }

    fun testAFileRenamedToMixExsMakesItsFolderAModule() {
        val folder = seeded(*mixProject("extra"))
        folder.path.resolve("extra/mix.exs").moveTo(folder.path.resolve("extra/project.exs"))
        folder.opened { project ->
            val file = folder.inIde("extra/project.exs")

            changeInIde { file.rename(this, "mix.exs") }

            assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.settledModules(project))
        }
    }

    fun testInAnUnseededProjectAMixExsAtAJavaModulesRootGivesItAloneTheFacet() {
        val folder = ReopenedFolder(tempPath())
        folder.write(
            ".idea/modules.xml" to modulesXml("java/java.iml"),
            "java/java.iml" to moduleFile("JAVA_MODULE"),
            *mixProject("java/inner"),
        )
        folder.opened { project ->
            folder.write("java/mix.exs" to mixExs("java"))
            folder.refreshed()

            assertEquals(mapOf("java" to listOf("java")), folder.settledModules(project))
            assertNotNull("java's Elixir facet", read { FacetManager.getInstance(moduleNamed(project, "java")).getFacetByType(Facet.ID) })
        }
    }

    fun testTwoAppsAddedTogetherToAnUmbrellaWithNoneGetTheirModules() {
        val folder = ReopenedFolder(tempPath(), "hub")
        folder.write("mix.exs" to UMBRELLA_MIX_EXS)
        folder.opened { project ->
            folder.write("apps/alpha/mix.exs" to mixExs("alpha"), "apps/beta/mix.exs" to mixExs("beta"))
            folder.refreshed()

            assertEquals(
                mapOf("hub" to listOf("."), "alpha" to listOf("apps/alpha"), "beta" to listOf("apps/beta")),
                folder.settledModules(project),
            )
        }
    }

    fun testAProjectGetsItsModuleOnceItHasItsFiles() {
        val folder = seeded()
        folder.opened { project ->
            folder.write(
                "a/mix.exs" to mixExs("a"), "a/lib/a.ex" to "",
                "b/mix.exs" to mixExs("b"), "b/lib/b.ex" to "",
                "c/mix.exs" to mixExs("c"), "c/README.md" to "",
                "hub/mix.exs" to UMBRELLA_MIX_EXS, "hub/README.md" to "",
                "portal/README.md" to "", "portal/apps/gate/mix.exs" to mixExs("gate"),
                "shop/mix.exs" to UMBRELLA_MIX_EXS, "shop/apps/cart/mix.exs" to mixExs("cart"),
            )
            folder.refreshed()
            val modules = mutableMapOf("test_app" to listOf("."))
            assertEquals("without them", modules, folder.settledModules(project))

            fun assertMadeBy(file: Pair<String, String>, vararg made: Pair<String, String>) {
                folder.write(file)
                folder.refreshed()
                modules += made.associate { (name, root) -> name to listOf(root) }
                assertEquals("with ${file.first}", modules, folder.settledModules(project))
            }
            assertMadeBy("a/.formatter.exs" to "", "a" to "a")
            assertMadeBy("b/mix.lock" to "", "b" to "b")
            assertMadeBy("c/lib/c.ex" to "", "c" to "c")
            assertMadeBy("hub/apps/alpha/mix.exs" to mixExs("alpha"), "hub" to "hub", "alpha" to "hub/apps/alpha")
            assertMadeBy("portal/mix.exs" to UMBRELLA_MIX_EXS, "portal" to "portal", "gate" to "portal/apps/gate")
            assertMadeBy("shop/.gitignore" to "", "shop" to "shop", "cart" to "shop/apps/cart")
        }
    }

    fun testAFileAddedToAnOfferedProjectMakesNothing() {
        val folder = unseeded(
            *mixProject("hub", mixExs = UMBRELLA_MIX_EXS), "hub/apps/alpha/mix.exs" to mixExs("alpha"),
            "portal/README.md" to "", *mixProject("portal/apps/gate"),
        )
        folder.opened { project ->
            val told = listOf("4 Mix projects in this project have no module:", "backend, hub, hub/apps/alpha and portal/apps/gate")
            assertEquals(told, offered(project))

            folder.write("backend/mix.lock" to "", "hub/mix.lock" to "", *mixProject("extra"))
            folder.refreshed()
            val modules = mapOf("test_app" to listOf("."), "extra" to listOf("extra"))
            assertEquals(modules, folder.settledModules(project))
            settleSdkNotices(project)
            assertEquals(told, offered(project))

            folder.write("portal/mix.exs" to UMBRELLA_MIX_EXS)
            folder.refreshed()
            assertEquals("gate's umbrella alone", modules + ("portal" to listOf("portal")), folder.settledModules(project))
        }
    }

    fun testWhatMixNewWritesGetsAModule() {
        val folder = seeded()
        folder.opened { project ->
            fun write(vararg files: Pair<String, String>) {
                for (file in files) {
                    folder.write(file)
                    folder.refreshed()
                }
                settle(project)
            }
            write("one/README.md" to "", "one/.formatter.exs" to "", "one/.gitignore" to "", "one/mix.exs" to mixExs("one"))
            write("one/lib/one.ex" to "", "one/test/test_helper.exs" to "", "one/test/one_test.exs" to "")
            write("hub/README.md" to "", "hub/.formatter.exs" to "", "hub/.gitignore" to "", "hub/mix.exs" to UMBRELLA_MIX_EXS)
            folder.path.resolve("hub/apps").createDirectories()
            write("hub/config/config.exs" to "")
            val modules = mapOf("test_app" to listOf("."), "one" to listOf("one"), "hub" to listOf("hub"))
            assertEquals(modules, folder.modules(project))

            write("hub/apps/alpha/mix.exs" to mixExs("alpha"))

            assertEquals(modules + ("alpha" to listOf("hub/apps/alpha")), folder.modules(project))
        }
    }

    fun testInAnUnseededProjectOnlyTheCreatedOneIsMade() {
        val folder = unseeded()
        folder.opened { project ->
            folder.write(*mixProject("extra"))
            folder.refreshed()

            assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.settledModules(project))
        }
    }

    fun testInAnUnseededProjectAnImportsUntickedAppStaysOut() {
        val folder = unseeded()
        folder.opened { project ->
            folder.write(
                "../hub/mix.exs" to UMBRELLA_MIX_EXS,
                "../hub/apps/alpha/mix.exs" to mixExs("alpha"),
                "../hub/apps/beta/mix.exs" to mixExs("beta"),
            )
            importTicked(project, folder.inIde("../hub"), "hub", "alpha")
            folder.write(*mixProject("extra"))
            folder.refreshed()

            assertEquals(
                mapOf("test_app" to listOf("."), "hub" to listOf("../hub"), "alpha" to listOf("../hub/apps/alpha"), "extra" to listOf("extra")),
                folder.settledModules(project),
            )
        }
    }

    fun testInAnUnseededProjectANewAppOfAnUmbrellaKeptAsOneModuleStaysAnUnlistedFolder() {
        val folder = unseededUmbrellaKeptAsOneModule(tempPath())
        folder.opened { project ->
            folder.write("apps/gamma/mix.exs" to mixExs("gamma"), *mixProject("extra"))
            folder.refreshed()

            assertEquals(mapOf("hub" to listOf("."), "extra" to listOf("extra")), folder.settledModules(project))
            assertEquals("the listed ones", listOf("", "extra"), listed(project, folder))
        }
    }

    fun testANewAppOfAnUmbrellaWhoseOtherModulesCameWithoutTheirFilesGetsItsModule() {
        val folder = unseededUmbrellaKeptAsOneModule(tempPath())
        folder.write("apps/beta/mix.exs" to mixExs("beta"))
        folder.opened { project ->
            settleSdkNotices(project)
            answerOffer(project, LEAVE_AS_THEY_ARE)
            // The IDE hears of a change only to a file it knows.
            folder.inIde(".idea/modules.xml")
            folder.write(".idea/modules.xml" to modulesXml("hub.iml", "apps/alpha/alpha.iml", "apps/beta/beta.iml"))
            folder.refreshed()
            readSettingsFoundChanged(project)
            val asPulled = mapOf("hub" to listOf("."), "alpha" to emptyList(), "beta" to emptyList())
            assertEquals("as pulled", asPulled, folder.settledModules(project))

            folder.write("apps/gamma/mix.exs" to mixExs("gamma"))
            folder.refreshed()

            assertEquals(asPulled + ("gamma" to listOf("apps/gamma")), folder.settledModules(project))
        }

        val atTheNextOpen = mapOf("hub" to listOf("."), "alpha" to listOf("apps/alpha"), "beta" to listOf("apps/beta"), "gamma" to listOf("apps/gamma"))
        assertEquals("at the next open", atTheNextOpen, folder.modulesOnceOpened())
    }

    fun testAModuleAddedByHandThenRemovedStaysRemoved() {
        val folder = seeded()
        folder.opened { project ->
            val root = folder.inIde("")
            runInEdtAndWait {
                // As New Module does, whose dialog is open until the module is there.
                inADialog { addModule(project, createInIde(root, "backend")) }
            }
            settle(project)
            removeModule(project, "backend")
            folder.write(*mixProject("extra"))
            folder.refreshed()

            assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.settledModules(project))
        }

        assertEquals("at the next open", mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.modulesOnceOpened())
    }

    fun testAProjectWithAModuleRenamedThenItsModuleRemovedStaysWithoutOne() {
        val folder = seeded(*mixProject("backend"))
        folder.opened { project ->
            val backend = folder.inIde("backend")
            changeInIde { backend.rename(this, "server") }
            assertEquals(mapOf("test_app" to listOf("."), "backend" to listOf("server")), folder.settledModules(project))

            removeModule(project, "backend")
        }

        assertEquals(mapOf("test_app" to listOf(".")), folder.modulesOnceOpened())
    }

    fun testALinkedProjectStaysSeenWhenTheFolderAboveItMoves() = assertALinkedProjectStaysSeenWhenTheFolderAboveItMoves(kept = true)

    fun testALinkedProjectAloneInAFolderStaysSeenWhenTheFolderMoves() = assertALinkedProjectStaysSeenWhenTheFolderAboveItMoves(kept = false)

    /** `libs/shared`, whose module was rooted at a link to it and removed, gets none once `libs`, holding a [kept] project's module or not, is renamed. */
    private fun assertALinkedProjectStaysSeenWhenTheFolderAboveItMoves(kept: Boolean) {
        val folder = ReopenedFolder(tempPath())
        val keptFiles = if (kept) arrayOf("libs/kept/kept.iml") else emptyArray()
        folder.write(
            ".idea/modules.xml" to modulesXml("test_app.iml", "files/shared.iml", *keptFiles),
            "test_app.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "mix.exs" to MIX_EXS,
            "files/shared.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID).replace($$"$MODULE_DIR$", $$"$MODULE_DIR$/../links/shared"),
            *mixProject("libs/shared"),
        )
        if (kept) folder.write("libs/kept/kept.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID), "libs/kept/mix.exs" to mixExs("kept"))
        folder.link("links/shared", "../libs/shared")
        val left = mapOf("test_app" to listOf(".")) + if (kept) mapOf("kept" to listOf("packages/kept")) else emptyMap()

        folder.opened { project ->
            removeModule(project, "shared")
            val libs = folder.inIde("libs")
            changeInIde { libs.rename(this, "packages") }

            assertEquals(left, folder.settledModules(project))
        }

        assertEquals("at the next open", left, folder.modulesOnceOpened())
    }

    fun testANewUmbrellaAppHasItsUmbrellasSdkAndNoNotice() {
        val sdk = umbrellaElixirSdk(testRootDisposable)
        val folder = umbrellaFolder(tempPath())
        folder.opened { project ->
            runInEdtAndWait {
                WriteAction.run<Throwable> { for (name in listOf("hub", "alpha")) ElixirSdkAssignment.assign(moduleNamed(project, name), sdk) }
            }
            settleSdkNotices(project)
            val told = notifiedOn(project.messageBus, testRootDisposable) { it.content }

            folder.write("apps/beta/mix.exs" to mixExs("beta"))
            folder.refreshed()
            settle(project)
            settleSdkNotices(project)

            assertEquals(ElixirSdkAssignment.Entry.Named(sdk.name), read { ElixirSdkAssignment.entry(moduleNamed(project, "beta")) })
            assertEquals("notices naming beta", emptyList<String>(), synchronized(told) { told.filter { "beta" in it } })
        }
    }

    fun testAFetchedDependencyGetsNoModule() {
        val folder = seeded()
        folder.opened { project ->
            folder.write(*mixProject("deps/phoenix"), *mixProject("extra"))
            folder.refreshed()

            assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.settledModules(project))
        }
    }

    fun testAMixExsOutsideEveryContentRootIsLeftAlone() {
        val folder = ReopenedFolder(tempPath())
        folder.write(
            ".idea/modules.xml" to modulesXml("web/web.iml"),
            "web/web.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "web/mix.exs" to mixExs("web"),
        )
        folder.opened { project ->
            folder.write(*mixProject("other"), *mixProject("web/extra"))
            folder.refreshed()

            assertEquals(mapOf("web" to listOf("web"), "extra" to listOf("web/extra")), folder.settledModules(project))
        }
    }

    fun testNothingIsMadeWhileADialogIsOpen() {
        val folder = seeded()
        folder.opened { project ->
            val root = folder.inIde("")
            whileADialogHoldsExtra(root) {
                assertEquals("while the dialog is open", mapOf("test_app" to listOf(".")), folder.modules(project))
            }

            assertEquals("once it is closed", mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.settledModules(project))
        }
    }

    fun testNothingIsMadeUntilTheLastOfThoseHoldingHasEnded() {
        val folder = seeded()
        folder.opened { project ->
            val scan = project.service<CreatedMixProjects>()
            val extra = folder.path.resolve("extra")
            runBlocking {
                scan.holding(extra) {
                    scan.holding(extra) { }
                    folder.write(*mixProject("extra"))
                    folder.refreshed()
                    settle(project)
                    assertEquals("while one still holds", mapOf("test_app" to listOf(".")), folder.modules(project))
                }
            }

            assertEquals("once it ended", mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.settledModules(project))
        }
    }

    fun testAnAnswerGivenWhileAnotherProjectIsMadeIsDoneAtOnce() {
        val folder = unseeded(*mixProject("tools/cli"))
        folder.opened { project ->
            settleSdkNotices(project)
            val answered = mapOf("test_app" to listOf("."), "backend" to listOf("backend"), "cli" to listOf("tools/cli"))
            runBlocking {
                project.service<CreatedMixProjects>().holding(folder.path.resolve("tools")) {
                    folder.write(*mixProject("tools"), *mixProject("extra"))
                    folder.refreshed()
                    assertEquals("before the answer", mapOf("test_app" to listOf(".")), folder.settledModules(project))

                    answerOffer(project, ADD_MODULES)

                    assertEquals("the two offered", answered, folder.modules(project))
                }
            }

            assertEquals("once it is made", answered + mapOf("tools" to listOf("tools"), "extra" to listOf("extra")), folder.settledModules(project))
        }
    }

    fun testAProjectDeletedBeforeItsModuleIsMadeStopsNothing() {
        val folder = seeded()
        folder.opened { project ->
            val root = folder.inIde("")
            whileADialogHoldsExtra(root) { extra -> WriteAction.run<Throwable> { extra.delete(this) } }
            assertEquals("extra is gone", mapOf("test_app" to listOf(".")), folder.settledModules(project))

            changeInIde { createInIde(root, "other") }

            assertEquals(mapOf("test_app" to listOf("."), "other" to listOf("other")), folder.settledModules(project))
        }
    }

    fun testAFolderThatLosesItsMixExsBeforeItsModuleIsMadeGetsNone() {
        val folder = seeded()
        folder.opened { project ->
            whileADialogHoldsExtra(folder.inIde("")) { extra -> WriteAction.run<Throwable> { extra.findChild("mix.exs")!!.delete(this) } }

            assertEquals(mapOf("test_app" to listOf(".")), folder.settledModules(project))
        }
    }

    fun testAProjectMovedBeforeItsModuleIsMadeGetsOneOnlyWhereAScanFindsIt() {
        val folder = seeded("priv/README" to "", "tools/README" to "")
        folder.opened { project ->
            val (root, priv, tools) = listOf("", "priv", "tools").map(folder::inIde)
            whileADialogHoldsExtra(root) { extra -> WriteAction.run<Throwable> { extra.move(this, priv) } }
            assertEquals("in priv", mapOf("test_app" to listOf(".")), folder.settledModules(project))

            whileADialogHoldsExtra(root) { extra -> WriteAction.run<Throwable> { extra.move(this, tools) } }
            assertEquals("in tools", mapOf("test_app" to listOf("."), "extra" to listOf("tools/extra")), folder.settledModules(project))
        }
    }

    fun testAProjectMarkedExcludedBeforeItsModuleIsMadeGetsNone() {
        val folder = seeded()
        folder.opened { project ->
            whileADialogHoldsExtra(folder.inIde("")) { extra ->
                ModuleRootModificationUtil.updateExcludedFolders(moduleNamed(project, "test_app"), extra.parent, emptyList(), listOf(extra.url))
            }

            assertEquals(mapOf("test_app" to listOf(".")), folder.settledModules(project))
        }
    }

    fun testAContentRootRemovedWhileTheScanAtOpenWaitsForADialogHoldsNoNewModule() {
        val folder = seeded(
            ".idea/modules.xml" to modulesXml("test_app.iml", "../tools/tools.iml"),
            "test_app.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "../tools/tools.iml" to moduleFile("JAVA_MODULE"),
        )
        folder.opened { project ->
            val scan = CompletableFuture<List<VirtualFile>>()
            whileADialogHoldsExtra(folder.inIde("../tools"), { scan.completeAsync { runBlocking { FoundProjects(project).makeAtOpen() } } }) {
                removeModule(project, "tools")
            }
            scan.get(HANG_LIMIT.inWholeSeconds, TimeUnit.SECONDS)

            assertEquals(mapOf("test_app" to listOf(".")), folder.settledModules(project))
        }
    }

    /** With a dialog open, creates the Mix project `extra` in [root], runs [scan], and [body] on it once only its module is left to make. */
    private fun whileADialogHoldsExtra(root: VirtualFile, scan: () -> Unit = {}, body: (VirtualFile) -> Unit) = runInEdtAndWait {
        inADialog {
            val extra = createInIde(root, "extra")
            scan()
            runSuspendOnPooledThread { delay(2.seconds) }
            body(extra)
        }
    }

    fun testRenamingAFolderWithAModuleMakesNothing() {
        val folder = seeded(
            ".idea/modules.xml" to modulesXml("test_app.iml", "backend/api.iml"),
            "test_app.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "backend/api.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "backend/mix.exs" to mixExs("backend"),
        )
        folder.opened { project ->
            val backend = folder.inIde("backend")
            changeInIde { backend.rename(this, "server") }

            assertEquals(mapOf("test_app" to listOf("."), "api" to listOf("server")), folder.settledModules(project))
        }
    }

    fun testRenamingAnUmbrellaKeptAsOneModuleMakesNothing() {
        val folder = seeded(*mixProject("hub", mixExs = UMBRELLA_MIX_EXS), "hub/apps/alpha/mix.exs" to mixExs("alpha"))
        folder.opened { project ->
            removeModule(project, "alpha")
            val hub = folder.inIde("hub")
            changeInIde { hub.rename(this, "centre") }

            assertEquals(mapOf("test_app" to listOf("."), "hub" to listOf("centre")), folder.settledModules(project))
        }
    }

    fun testInAnUnseededProjectRenamingTheAppsFolderOfAnUmbrellaKeptAsOneModuleMakesNothing() {
        val folder = unseededUmbrellaKeptAsOneModule(tempPath())
        folder.opened { project ->
            val apps = folder.inIde("apps")
            changeInIde { apps.rename(this, "applications") }

            assertEquals(mapOf("hub" to listOf(".")), folder.settledModules(project))
        }
    }

    /** `beside`, holding the umbrella, is in no module's content root. */
    fun testInAnUnseededProjectMovingAnUmbrellaKeptAsOneModuleIntoTheModuleBesideItMakesNothing() {
        val folder = ReopenedFolder(tempPath())
        folder.write(
            ".idea/modules.xml" to modulesXml("web/web.iml", "beside/hub/hub.iml"),
            "web/web.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "web/mix.exs" to mixExs("web"),
            "web/libs/a.txt" to "",
            "beside/hub/hub.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "beside/hub/mix.exs" to UMBRELLA_MIX_EXS,
            "beside/hub/apps/alpha/mix.exs" to mixExs("alpha"),
            "beside/hub/apps/beta/mix.exs" to mixExs("beta"),
        )
        folder.opened { project ->
            val (hub, libs) = listOf("beside/hub", "web/libs").map(folder::inIde)
            changeInIde { hub.move(this, libs) }

            assertEquals(mapOf("web" to listOf("web"), "hub" to listOf("web/libs/hub")), folder.settledModules(project))
        }
    }

    /** As the Move dialog makes the folder it moves into. */
    fun testInAnUnseededProjectAFolderMovedIntoOneMadeForItMakesNothing() {
        val folder = unseeded(*mixProject("libs/a"))
        folder.opened { project ->
            val (libs, root) = listOf("libs", "").map(folder::inIde)
            changeInIde { libs.move(this, root.createChildDirectory(this, "packages")) }

            assertEquals(mapOf("test_app" to listOf(".")), folder.settledModules(project))
        }
    }

    fun testMarkingAFolderInAnUnseededProjectMakesNothing() {
        val folder = unseeded()
        folder.opened { project ->
            runInEdtAndWait {
                ModuleRootModificationUtil.updateModel(moduleNamed(project, "test_app")) { model ->
                    model.contentEntries.single().run { addSourceFolder("$url/sources", false) }
                }
            }

            assertEquals(mapOf("test_app" to listOf(".")), folder.settledModules(project))
        }
    }

    /** A project whose scan at open lists all it holds: `:test_app` at its root, and [files]. */
    private fun seeded(vararg files: Pair<String, String>): ReopenedFolder =
        ReopenedFolder(tempPath()).apply { write("mix.exs" to MIX_EXS, *files) }

    /** A project whose scan at open lists nothing, as `backend` has no module and nothing says whether it was left out. */
    private fun unseeded(vararg files: Pair<String, String>): ReopenedFolder = seeded(
        ".idea/modules.xml" to modulesXml("test_app.iml"),
        "test_app.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
        *mixProject("backend"),
        *files,
    )

    /** Which of the umbrella [folder]'s Mix projects [project] has seen, with `extra` beside its apps. */
    private fun listed(project: Project, folder: ReopenedFolder): List<String> =
        listOf("", "extra", "apps/alpha", "apps/gamma").associateBy(folder::inIde).let { byFile -> project.service<SeenMixProjects>().heldAmong(byFile.keys).map(byFile::getValue).sorted() }

    /** Makes the Mix project [name] in [parent] in the IDE, in one write action. */
    private fun createInIde(parent: VirtualFile, name: String): VirtualFile =
        WriteAction.compute<VirtualFile, Throwable> { mixProjectIn(VfsTestUtil.createDir(parent, name), name) }

    private fun tempPath(): Path = createTempDir("created").toPath()
}
