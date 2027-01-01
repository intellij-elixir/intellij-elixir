package org.elixir_lang.mix.project.found

import com.intellij.facet.FacetManager
import com.intellij.facet.impl.FacetUtil
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.testFramework.runInEdtAndWait
import org.elixir_lang.Facet
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.asShown
import org.elixir_lang.junit.read
import org.elixir_lang.junit.settleSdkNotices
import org.elixir_lang.mix.project.mixProject
import org.elixir_lang.sdk.choice.RecordedChooser
import org.elixir_lang.sdk.condition.SdkNoticesTest.Companion.ELIXIR_SDK_NOT_VALID
import org.elixir_lang.sdk.condition.onScreen
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.util.inSentence
import java.nio.file.Path
import kotlin.io.path.readText

/** What an open on IntelliJ IDEA does with the Mix projects that have no module in a project opened before, which was never asked about them. */
class MixProjectsWithoutModulesHeavyTest : HeavyTestCase() {
    /** An open dispatches to `Dispatchers.EDT`, which a `runBlocking` on the EDT would never reach. */
    override fun runInDispatchThread(): Boolean = false

    fun testAnUnseenMixExsAtAModulesRootGivesItTheFacetAndIsNotListed() {
        val folder = javaModules("java")
        folder.write(*mixProject("java"), *mixProject("java/backend"))

        folder.opened { project ->
            assertEquals(mapOf("java" to listOf("java")), folder.modules(project))
            assertTrue("java has the facet", hasFacet(project, "java"))
            assertIsAnElixirModuleWithItsMixFoldersMarked(moduleNamed(project, "java"))
            assertTrue("java's file has the facet", "<facet type=\"Elixir\"" in folder.path.resolve("java/java.iml").readText())
            assertEquals(listOf("1 Mix project in this project has no module:", "java/backend"), offered(project))
        }
    }

    fun testWithOnlyModulesRootsToGiveTheFacetALaterMixProjectIsNew() {
        val folder = javaModules("java")
        folder.write(*mixProject("java"))
        folder.modulesOnceOpened()

        folder.write(*mixProject("java/backend"))

        assertEquals(mapOf("java" to listOf("java"), "backend" to listOf("java/backend")), folder.modulesOnceOpened())
    }

    fun testAFacetRemovedByHandStaysRemoved() {
        val folder = javaModules("java", "tools")
        folder.write(*mixProject("java"), *mixProject("java/backend"))
        folder.opened { project -> FacetUtil.deleteFacet(read { FacetManager.getInstance(moduleNamed(project, "java")).getFacetByType(Facet.ID) }) }

        folder.write(*mixProject("tools"))

        folder.opened { project ->
            assertTrue("tools has the facet", hasFacet(project, "tools"))
            assertFalse("java has the facet again", hasFacet(project, "java"))
        }
    }

    fun testAModuleUntickedAtImportGetsNoFacet() {
        val folder = javaModules("java", "tools")
        folder.write(*mixProject("java/backend"))
        folder.opened { project ->
            folder.write(*mixProject("java"))
            importTicked(project, folder.inIde(""), "backend")
        }

        folder.write(*mixProject("tools"), *mixProject("java/extra"))

        folder.opened { project ->
            assertTrue("tools has the facet", hasFacet(project, "tools"))
            assertFalse("java has the facet", hasFacet(project, "java"))
        }
    }

    fun testAddModulesMakesEachAModuleAndTakesTheFacetOff() {
        val chooser = RecordedChooser(testRootDisposable)
        val folder = webWithTwoMixProjects(tempPath())

        folder.opened { project ->
            assertEquals(listOf("2 Mix projects in this project have no module:", "web/admin and web/elixir"), offered(project))
            assertEquals("before the answer", listOf("web has no Elixir SDK."), withoutSdk(project))

            val readme = folder.inIde("web/admin/README.md")
            changeInIde { readme.delete(this) }
            settle(project)
            settleSdkNotices(project)
            assertEquals("without its README", listOf("2 Mix projects in this project have no module:", "web/admin and web/elixir"), offered(project))
            answerOffer(project, ADD_MODULES)

            assertEquals(WEBS_MODULES, folder.modules(project))
            assertFalse("web has the facet", hasFacet(project, "web"))
            assertIsAnElixirModuleWithItsMixFoldersMarked(moduleNamed(project, "admin"))
            assertNull("the notice", offered(project))
            assertEquals("after the answer", listOf("admin and web_elixir have no Elixir SDK."), withoutSdk(project))
            assertEquals("choosers opened", emptyList<List<Module>>(), chooser.chooserAsked)
        }
        folder.opened { project ->
            assertEquals("once reopened", WEBS_MODULES, folder.modules(project))
            assertNull("the notice at the reopen", offered(project))
        }
    }

    fun testAModuleThatGetsItsOwnMixExsKeepsTheFacet() {
        val folder = webWithTwoMixProjects(tempPath())
        folder.opened { project ->
            folder.write(*mixProject("web"))
            folder.refreshed()
            settle(project)
            settleSdkNotices(project)

            answerOffer(project, ADD_MODULES)

            assertEquals(WEBS_MODULES, folder.modules(project))
            assertTrue("web has the facet", hasFacet(project, "web"))
        }
    }

    fun testAModuleWithAListedFolderExcludedSinceKeepsTheFacet() {
        val folder = webWithTwoMixProjects(tempPath())
        folder.opened { project ->
            val admin = folder.inIde("web/admin")
            runInEdtAndWait { ModuleRootModificationUtil.updateExcludedFolders(moduleNamed(project, "web"), admin.parent, emptyList(), listOf(admin.url)) }
            settle(project)
            settleSdkNotices(project)

            answerOffer(project, ADD_MODULES)

            assertEquals(WEB_ALONE + ("web_elixir" to listOf("web/elixir")), folder.modules(project))
            assertTrue("web has the facet", hasFacet(project, "web"))
        }
    }

    fun testLeaveAsTheyAreMakesNothingAndIsNotAskedAgain() {
        val folder = webWithTwoMixProjects(tempPath())

        folder.opened { project ->
            answerOffer(project, LEAVE_AS_THEY_ARE)

            assertEquals(WEB_ALONE, folder.modules(project))
            assertTrue("web has the facet", hasFacet(project, "web"))
            assertNull("the notice", offered(project))
        }
        folder.write(*mixProject("web/extra"))
        folder.opened { project ->
            assertEquals("a later one is new", WEB_ALONE + ("extra" to listOf("web/extra")), folder.modules(project))
            assertNull("the notice at the reopen", offered(project))
        }
    }

    fun testClosedUnansweredItIsAskedAgain() {
        val folder = webWithTwoMixProjects(tempPath())

        repeat(2) {
            folder.opened { project ->
                assertEquals(listOf("2 Mix projects in this project have no module:", "web/admin and web/elixir"), offered(project))
                assertEquals(WEB_ALONE, folder.modules(project))
            }
        }
    }

    fun testAModuleWithoutItsFileIsMadeUnasked() {
        val folder = webAndExtraWithoutItsFile()

        repeat(2) {
            folder.opened { project ->
                assertEquals(WEB_AND_EXTRA, folder.modules(project))
                assertNull("the notice", offered(project))
            }
        }
    }

    fun testAModuleWithoutItsFileIsMadeBesideAnOfferedMixProject() {
        val folder = webAndExtraWithoutItsFile()
        folder.write(*mixProject("web/admin"))

        folder.opened { project ->
            assertEquals(WEB_AND_EXTRA, folder.modules(project))
            assertEquals(listOf("1 Mix project in this project has no module:", "web/admin"), offered(project))

            answerOffer(project, LEAVE_AS_THEY_ARE)
        }
        folder.opened { project ->
            assertEquals("at the reopen", WEB_AND_EXTRA, folder.modules(project))
            assertNull("the notice at the reopen", offered(project))
        }
    }

    fun testAModuleMadeForItsMissingFileThenRemovedStaysRemoved() {
        val folder = webAndExtraWithoutItsFile()
        folder.write(*mixProject("web/admin"))
        folder.opened { project ->
            assertEquals(WEB_AND_EXTRA, folder.modules(project))
            removeModule(project, "extra")
        }

        folder.opened { project ->
            assertEquals(WEB_ALONE, folder.modules(project))
            assertEquals(listOf("1 Mix project in this project has no module:", "web/admin"), offered(project))
        }
    }

    fun testAModuleRemovedWhileTheNoticeIsUpStaysRemoved() {
        val folder = webWithTheFacet(tempPath())
        folder.write(
            ".idea/modules.xml" to modulesXml("web/web.iml", "extra/extra.iml"),
            "extra/extra.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            *mixProject("extra"), *mixProject("web/admin"), *mixProject("web/tools"),
        )
        folder.opened { project ->
            assertEquals(WEB_AND_EXTRA, folder.modules(project))
            onScreen(offer(project))
            addModule(project, folder.inIde("web/tools"))
            settle(project)
            removeModule(project, "tools")
            removeModule(project, "extra")
            settle(project)
            settleSdkNotices(project)
            assertEquals(listOf("1 Mix project in this project has no module:", "web/admin"), offered(project))

            answerOffer(project, ADD_MODULES)

            assertEquals(WEB_ALONE + ("admin" to listOf("web/admin")), folder.modules(project))
        }
    }

    fun testANewAppKeptAsAFolderIsAskedOfAtTheNextOpen() {
        val folder = unseededUmbrellaKeptAsOneModule(tempPath())
        folder.opened { project ->
            folder.write(*mixProject("apps/beta"))
            folder.refreshed()
            settle(project)
            assertEquals("a folder", mapOf("hub" to listOf(".")), folder.modules(project))
            settleSdkNotices(project)
            assertNames(project, listOf("alpha"), without = listOf("beta"))
        }

        folder.opened { project -> assertNames(project, listOf("alpha", "beta")) }
    }

    fun testConfiguredAppsTakeTheirUmbrellasSdk() {
        val sdk = umbrellaElixirSdk(testRootDisposable)
        val folder = unseededUmbrellaKeptAsOneModule(tempPath())

        folder.opened { project ->
            runInEdtAndWait { WriteAction.run<Throwable> { ElixirSdkAssignment.assign(moduleNamed(project, "hub"), sdk) } }

            answerOffer(project, CONFIGURE_CHILD_APP_MODULES)

            assertEquals(mapOf("hub" to listOf("."), "alpha" to listOf("apps/alpha")), folder.modules(project))
            assertEquals(ElixirSdkAssignment.Entry.Named(sdk.name), read { ElixirSdkAssignment.entry(moduleNamed(project, "alpha")) })
        }
    }

    fun testAModuleMadeByHandLeavesTheNotice() {
        val folder = webWithTwoMixProjects(tempPath())
        folder.opened { project ->
            onScreen(offer(project))

            addModule(project, folder.inIde("web/elixir"))
            settleSdkNotices(project)
            assertEquals(listOf("1 Mix project in this project has no module:", "web/admin"), offered(project))

            addModule(project, folder.inIde("web/admin"))
            settleSdkNotices(project)
            assertNull("the notice", offered(project))
        }

        assertEquals("at the reopen", setOf("web", "elixir", "admin"), folder.modulesOnceOpened().keys)
        folder.write(*mixProject("web/extra"))
        folder.opened { project ->
            assertEquals("a later one is new", setOf("web", "elixir", "admin", "extra"), folder.modules(project).keys)
            assertNull("the notice", offered(project))
        }
    }

    fun testAListedFolderDeletedOrMovedUpdatesTheNotice() {
        val folder = javaModules("java")
        folder.write(*mixProject("java/a"), *mixProject("java/tools/b"), *mixProject("java/c"))
        folder.opened { project ->
            fun assertTold(vararg paths: String) {
                awaitOffered(project, *paths)
                settleSdkNotices(project)
                assertEquals(paths.toList().inSentence(), offered(project)?.last())
                onScreen(offer(project))
            }
            assertTold("java/a", "java/c", "java/tools/b")

            val (a, tools) = listOf("java/a", "java/tools").map(folder::inIde)
            changeInIde { a.delete(this) }
            assertTold("java/c", "java/tools/b")
            changeInIde { tools.rename(this, "things") }
            assertTold("java/c", "java/things/b")
            val mixExs = folder.inIde("java/c/mix.exs")
            changeInIde { mixExs.delete(this) }
            assertTold("java/things/b")
        }
    }

    fun testAnAnswerWaitsForAModuleFileStillToLoad() {
        val folder = webWithTwoMixProjects(tempPath())
        folder.opened { project ->
            // The IDE hears of a change only to a file it knows.
            folder.inIde(".idea/modules.xml")
            folder.write(".idea/modules.xml" to modulesXml("web/web.iml", "pulled/pulled.iml"), "pulled/pulled.iml" to moduleFile(JAVA_MODULE))
            holdingSettingsReads(project) {
                folder.refreshed()
                answerOffer(project, ADD_MODULES)
                assertEquals("while it is unread", WEB_ALONE, folder.modules(project))
                assertNotNull("the notice while it is unread", offered(project))
            }
            readSettingsFoundChanged(project)
            settle(project)
            settleSdkNotices(project)

            assertEquals(WEBS_MODULES + ("pulled" to listOf("pulled")), folder.modules(project))
            assertNull("the notice", offered(project))
        }
    }

    fun testAnOfferedAppIsMadeBesideALeftOutOne() {
        val folder = unseededUmbrellaKeptAsOneModule(tempPath())
        leaveOut(folder)
        folder.write(*mixProject("apps/beta"))

        folder.opened { project ->
            assertNames(project, listOf("beta"), without = listOf("alpha"))

            answerOffer(project, CONFIGURE_CHILD_APP_MODULES)

            assertEquals(mapOf("hub" to listOf("."), "beta" to listOf("apps/beta")), folder.modules(project))
        }
    }

    fun testALeftOutProjectIsNotListedAndKeepsItsModulesFacet() {
        val folder = webWithTheFacet(tempPath())
        folder.write(*mixProject("web/admin"))
        leaveOut(folder)
        folder.write(*mixProject("web/elixir", "web_elixir"))

        folder.opened { project ->
            assertEquals(listOf("1 Mix project in this project has no module:", "web/elixir"), offered(project))

            answerOffer(project, ADD_MODULES)

            assertEquals(WEB_ALONE + ("web_elixir" to listOf("web/elixir")), folder.modules(project))
            assertTrue("web has the facet", hasFacet(project, "web"))
        }
    }

    /** Has the user untick every Mix project [folder] holds with no module, in an import into it. */
    private fun leaveOut(folder: ReopenedFolder) = folder.opened { project -> importTicked(project, folder.inIde("")) }

    /** The Java module `web`, and the Mix project `extra`, whose module `modules.xml` names and whose `.iml` is missing. */
    private fun webAndExtraWithoutItsFile(): ReopenedFolder = webWithTheFacet(tempPath()).apply {
        write(".idea/modules.xml" to modulesXml("web/web.iml", "extra/extra.iml"), *mixProject("extra"))
    }

    /** Asserts that [project]'s notice names [apps], and none of [without]. */
    private fun assertNames(project: Project, apps: List<String>, without: List<String> = emptyList()) {
        val text = offered(project)?.joinToString("\n") ?: throw AssertionError("no notice")
        assertEquals(text, apps, (apps + without).filter { it in text })
    }

    /** What [project]'s "Elixir SDK not valid" notice says. */
    private fun withoutSdk(project: Project): List<String> = liveNotices(project, ELIXIR_SDK_NOT_VALID).map { asShown(it.content) }

    private fun tempPath(): Path = createTempDir("without_modules").toPath()

    /** A folder cloned with its `.idea`, holding the Java modules [names], each in the folder of its name. */
    private fun javaModules(vararg names: String): ReopenedFolder = ReopenedFolder(tempPath()).apply {
        write(
            ".idea/modules.xml" to modulesXml(*names.map { "$it/$it.iml" }.toTypedArray()),
            *names.map { "$it/$it.iml" to moduleFile(JAVA_MODULE) }.toTypedArray(),
        )
    }

    private companion object {
        val WEB_ALONE = mapOf("web" to listOf("web"))
        val WEB_AND_EXTRA = WEB_ALONE + ("extra" to listOf("extra"))
        val WEBS_MODULES = WEB_ALONE + mapOf("admin" to listOf("web/admin"), "web_elixir" to listOf("web/elixir"))
    }
}
