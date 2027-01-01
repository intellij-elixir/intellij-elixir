package org.elixir_lang.mix.project.found

import com.intellij.facet.FacetManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.ModuleType
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ex.ProjectManagerEx
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.NewVirtualFile
import com.intellij.platform.PlatformProjectOpenProcessor.Companion.runDirectoryProjectConfigurators
import com.intellij.testFramework.createTestOpenProjectOptions
import com.intellij.testFramework.runInEdtAndWait
import kotlinx.coroutines.runBlocking
import org.elixir_lang.Facet
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.read
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.project.FolderMark
import org.elixir_lang.mix.project.MIX_EXS
import org.elixir_lang.mix.project.UMBRELLA_MIX_EXS
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.mix.project.mixExsReturning
import org.elixir_lang.mix.project.mixProject
import org.elixir_lang.mix.project.phoenixMixExs
import org.elixir_lang.mix.sync.MixSyncTestHelpers.heardVfsEvents
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.jetbrains.jps.model.java.JavaResourceRootType
import java.nio.file.Files
import java.nio.file.Path

/** Which Mix projects an open gives modules, in a project opened before on IntelliJ IDEA. */
class OpenScanHeavyTest : HeavyTestCase() {
    /** The open dispatches to `Dispatchers.EDT`, which a [runBlocking] on the EDT would never reach. */
    override fun runInDispatchThread(): Boolean = false

    fun testAMixProjectAddedWhileClosedGetsItsModule() = assertAMixProjectAddedWhileClosedGetsItsModule(tempPath())

    fun testAMixProjectAddedBesideAnEmptyModuleOfATestFixtureGetsItsModule() {
        val testMark = $$"""<sourceFolder url="file://$MODULE_DIR$/test" isTestSource="true" />"""
        val folder = openedOnceWith(
            ".idea/modules.xml" to modulesXml("test_app.iml", "test/fixtures/x/x.iml"),
            "test_app.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID, marks = testMark),
            *mixProject("test/fixtures/x"),
        )

        folder.write(*mixProject("extra"))

        assertEquals(
            mapOf("test_app" to listOf("."), "x" to emptyList(), "extra" to listOf("extra")),
            folder.modulesOnceOpened(),
        )
    }

    fun testAMixProjectCreatedBeforeAnOpenReadsTheSettingsGetsItsModule() {
        val folder = openedOnceWith()
        beforeTheNextOpenReadsSettings(testRootDisposable) {
            folder.write(*mixProject("extra"))
            folder.refreshed()
        }

        assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.modulesOnceOpened())
    }

    fun testARemovedModuleStaysRemovedWhenAFolderAboveItIsRenamedBeforeAnOpenReadsTheSettings() {
        val folder = ReopenedFolder(tempPath())
        folder.write("mix.exs" to MIX_EXS, *mixProject("group/backend"))
        folder.opened { project -> removeModule(project, "backend") }
        val group = folder.inIde("group")
        val renamed = heardVfsEvents(testRootDisposable) {
            runInEdtAndWait { WriteAction.run<Throwable> { group.rename(this, "team") } }
        }
        beforeTheNextOpenReadsSettings(testRootDisposable) { project ->
            // Told directly, as the Java plugin's own listener for artifacts throws at a rename this early.
            runInEdtAndWait { WriteAction.run<Throwable> { CreatedMixProjectsListener(project).after(renamed.toMutableList()) } }
        }

        folder.write(*mixProject("extra"))

        assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.modulesOnceOpened())
    }

    fun testARemovedModuleStaysRemoved() {
        val folder = ReopenedFolder(tempPath())
        folder.write("mix.exs" to MIX_EXS, *mixProject("backend"))
        folder.opened { project -> removeModule(project, "backend") }

        folder.write(*mixProject("extra"))

        assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.modulesOnceOpened())
    }

    fun testARemovedModuleStaysRemovedOnceTheProjectsFolderHasMoved() {
        val parent = tempPath()
        val folder = ReopenedFolder(parent)
        folder.write("mix.exs" to MIX_EXS, *mixProject("backend"))
        folder.opened { project -> removeModule(project, "backend") }

        Files.move(folder.path, parent.resolve("moved"))
        val moved = ReopenedFolder(parent, "moved")
        moved.write(*mixProject("extra"))

        assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), moved.modulesOnceOpened())
    }

    fun testARemovedModuleRootedAtALinkStaysRemoved() {
        val folder = ReopenedFolder(tempPath())
        folder.write(
            ".idea/modules.xml" to modulesXml("test_app.iml", "files/shared.iml"),
            "test_app.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "mix.exs" to MIX_EXS,
            "files/shared.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID).replace($$"$MODULE_DIR$", $$"$MODULE_DIR$/../links/shared"),
            *mixProject("shared"),
        )
        folder.link("links/shared", "../shared")
        folder.opened { project ->
            assertEquals(mapOf("test_app" to listOf("."), "shared" to listOf("links/shared")), folder.modules(project))
            removeModule(project, "shared")
        }

        folder.write(*mixProject("extra"))

        assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.modulesOnceOpened())
    }

    fun testARemovedModuleStaysRemovedOnceTheLinkItWasRootedAtIsDeleted() {
        val folder = openedOnceWith(*mixProject("../shared"))
        folder.link("links/a", "../../shared")
        folder.link("links/b", "../../shared")
        folder.opened { project ->
            assertEquals(mapOf("test_app" to listOf("."), "shared" to listOf("links/a")), folder.modules(project))
            removeModule(project, "shared")
        }

        folder.delete("links/a")
        folder.write(*mixProject("extra"))

        assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.modulesOnceOpened())
    }

    fun testAnUntickedAppStaysOut() {
        val folder = ReopenedFolder(tempPath())
        folder.write("mix.exs" to MIX_EXS, *mixProject("backend"))
        import(folder, "test_app")
        assertEquals("on the first open", mapOf("test_app" to listOf(".")), folder.modulesOnceOpened())

        folder.write(*mixProject("extra"))

        assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.modulesOnceOpened())
    }

    fun testTheWizardsSkippedAppsGetTheirModules() {
        val folder = umbrellaFolder(tempPath())
        createdByTheWizard(folder)

        assertEquals(mapOf("hub" to listOf("."), "alpha" to listOf("apps/alpha")), folder.modulesOnceOpened())
    }

    fun testTheWizardsSkippedAppsBelowAPlainFolderGetTheirModules() {
        val folder = ReopenedFolder(tempPath())
        folder.write(*mixProject("hub", mixExs = UMBRELLA_MIX_EXS), "hub/apps/alpha/mix.exs" to mixExs("alpha"))
        createdByTheWizard(folder)

        assertEquals(
            mapOf("work" to listOf("."), "hub" to listOf("hub"), "alpha" to listOf("hub/apps/alpha")),
            folder.modulesOnceOpened(),
        )
    }

    fun testANewUmbrellaAppTakesItsUmbrellasSdk() {
        val sdk = umbrellaElixirSdk(testRootDisposable)

        assertANewUmbrellaAppTakes(
            tempPath(),
            { modules -> modules.forEach { ElixirSdkAssignment.assign(it, sdk) } },
        ) { beta -> assertEquals(ElixirSdkAssignment.Entry.Named(sdk.name), read { ElixirSdkAssignment.entry(beta) }) }
    }

    fun testANewUmbrellaAppInheritsTheProjectSdkItsUmbrellaInherits() {
        val sdk = umbrellaElixirSdk(testRootDisposable)

        assertANewUmbrellaAppTakes(
            tempPath(),
            { modules ->
                ElixirSdkAssignment.assignProjectSdk(modules.first().project, sdk)
                modules.forEach(ElixirSdkAssignment::inherit)
            },
        ) { beta -> assertTrue("beta inherits the project SDK", read { ModuleRootManager.getInstance(beta).isSdkInherited }) }
    }

    fun testANewAppOfAnUmbrellaKeptAsOneModuleStaysAFolder() {
        val folder = umbrellaFolder(tempPath())
        folder.opened { project -> removeModule(project, "alpha") }

        folder.write("apps/beta/mix.exs" to mixExs("beta"), *mixProject("extra"))

        assertEquals(mapOf("hub" to listOf("."), "extra" to listOf("extra")), folder.modulesOnceOpened())
    }

    fun testALeftOutAppLeavesItsUmbrellasNewAppsTheirModules() {
        val folder = umbrellaFolder(tempPath())
        folder.write("apps/beta/mix.exs" to mixExs("beta"))
        folder.opened { project -> removeModule(project, "beta") }

        folder.write("apps/gamma/mix.exs" to mixExs("gamma"))

        assertEquals(
            mapOf("hub" to listOf("."), "alpha" to listOf("apps/alpha"), "gamma" to listOf("apps/gamma")),
            folder.modulesOnceOpened(),
        )
    }

    fun testAFolderTheUserMarkedHoldsNoNewProject() {
        val folder = ReopenedFolder(tempPath())
        folder.write("mix.exs" to MIX_EXS)
        folder.opened { project ->
            runInEdtAndWait {
                ModuleRootModificationUtil.updateModel(moduleNamed(project, "test_app")) { model ->
                    val entry = model.contentEntries.single()
                    entry.addSourceFolder("${entry.url}/sources", false)
                    entry.addSourceFolder("${entry.url}/tests_of_mine", true)
                    entry.addSourceFolder("${entry.url}/resources", JavaResourceRootType.RESOURCE)
                    entry.addExcludeFolder("${entry.url}/excluded")
                }
            }
        }

        for (marked in listOf("sources", "tests_of_mine", "resources", "excluded")) folder.write(*mixProject("$marked/x", "in_$marked"))
        folder.write(*mixProject("extra"))

        assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.modulesOnceOpened())
    }

    /** As npm installs `"phoenix": "file:deps/phoenix"`. */
    fun testAFetchedDependencyLinkedFromNodeModulesGetsNoModule() {
        val folder = openedOnceWith()

        folder.write(*mixProject("deps/phoenix"), *mixProject("extra"))
        folder.link("node_modules/phoenix", "../deps/phoenix")

        assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.modulesOnceOpened())
    }

    fun testAMixProjectLinkedFromAnotherFolderGetsOneModule() {
        val folder = openedOnceWith()

        folder.write(*mixProject("extra"))
        folder.link("links/another", "../extra")

        assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.modulesOnceOpened())
    }

    /** `web` and `api` are content roots of their own, so the scan of `web` doesn't reach `api`. */
    fun testAMixProjectLinkedFromAnotherModuleGetsOneModule() {
        val folder = ReopenedFolder(tempPath())
        folder.write(
            ".idea/modules.xml" to modulesXml("web/web.iml", "api/api.iml"),
            "web/web.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "web/mix.exs" to mixExs("web"),
            "api/api.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "api/mix.exs" to mixExs("api"),
        )
        val opened = mapOf("web" to listOf("web"), "api" to listOf("api"))
        assertEquals("on the first open", opened, folder.modulesOnceOpened())

        folder.link("web/links/api", "../../api")
        folder.write(*mixProject("web/extra"))

        assertEquals(opened + ("extra" to listOf("web/extra")), folder.modulesOnceOpened())
    }

    fun testAMixProjectLinkedFromOutsideTheProjectGetsItsModule() {
        val folder = openedOnceWith()

        folder.write(*mixProject("../shared"))
        folder.link("links/shared", "../../shared")
        folder.link("../shared/itself", "../shared")

        val linked = mapOf("test_app" to listOf("."), "shared" to listOf("links/shared"))
        assertEquals(linked, folder.modulesOnceOpened())
        assertEquals("on the next open", linked, folder.modulesOnceOpened())
    }

    /** The link's target holds `api`, so no content root holds the target. */
    fun testAMixProjectBelowALinkedFolderGetsOneModule() {
        val folder = ReopenedFolder(tempPath())
        folder.write(
            ".idea/modules.xml" to modulesXml("web/web.iml", "apis/api/api.iml"),
            "web/web.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "web/mix.exs" to mixExs("web"),
            "apis/api/api.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "apis/api/mix.exs" to mixExs("api"),
        )
        val opened = mapOf("web" to listOf("web"), "api" to listOf("apis/api"))
        assertEquals("on the first open", opened, folder.modulesOnceOpened())

        folder.link("web/links/apis", "../../apis")
        folder.write(*mixProject("web/extra"))

        assertEquals(opened + ("extra" to listOf("web/extra")), folder.modulesOnceOpened())
    }

    fun testAMixProjectOutsideTheProjectLinkedTwiceGetsOneModule() {
        val folder = openedOnceWith()

        folder.write(*mixProject("../shared"))
        folder.link("links/a", "../../shared")
        folder.link("links/b", "../../shared")

        val linked = mapOf("test_app" to listOf("."), "shared" to listOf("links/a"))
        assertEquals(linked, folder.modulesOnceOpened())
        assertEquals("on the next open", linked, folder.modulesOnceOpened())
    }

    fun testAFetchedDependencyBelowALinkedFolderGetsNoModule() {
        val folder = ReopenedFolder(tempPath())
        folder.write(
            ".idea/modules.xml" to modulesXml("web/web.iml", "apis/api/api.iml"),
            "web/web.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "web/mix.exs" to mixExs("web"),
            "apis/api/api.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "apis/api/mix.exs" to mixExsReturning("[app: :api, deps_path: \"libs\"]"),
        )
        val opened = mapOf("web" to listOf("web"), "api" to listOf("apis/api"))
        assertEquals("on the first open", opened, folder.modulesOnceOpened())

        folder.write(*mixProject("apis/api/libs/phoenix"), *mixProject("web/extra"))
        folder.link("web/links/apis", "../../apis")

        assertEquals(opened + ("extra" to listOf("web/extra")), folder.modulesOnceOpened())
    }

    fun testInAProjectOpenedThroughALinkAMixProjectBelowALinkedFolderGetsOneModule() {
        val parent = tempPath()
        Files.createSymbolicLink(parent.resolve("work"), Files.createDirectory(parent.resolve("real")))
        val folder = ReopenedFolder(parent, "work")
        folder.write(
            ".idea/modules.xml" to modulesXml("web/web.iml", "apis/api/api.iml"),
            "web/web.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "web/mix.exs" to mixExs("web"),
            "apis/api/api.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "apis/api/mix.exs" to mixExs("api"),
        )
        val opened = mapOf("web" to listOf("web"), "api" to listOf("apis/api"))
        assertEquals("on the first open", opened, folder.modulesOnceOpened())

        folder.link("web/links/apis", "../../apis")
        folder.write(*mixProject("web/extra"))

        assertEquals(opened + ("extra" to listOf("web/extra")), folder.modulesOnceOpened())
    }

    fun testAFetchedDependencyLinkedInAProjectLinkedFromOutsideGetsNoModule() {
        val folder = openedOnceWith()

        folder.write(*mixProject("../app"), *mixProject("../app/deps/phoenix"))
        folder.link("../app/node_modules/phoenix", "../deps/phoenix")
        folder.link("links/app", "../../app")

        assertEquals(mapOf("test_app" to listOf("."), "app" to listOf("links/app")), folder.modulesOnceOpened())
    }

    /** No deps folder holds a fixture, so only what the scan covers stops these links. */
    fun testAFixtureLinkedFromOutsideItsTestFolderGetsNoModule() {
        val folder = openedOnceWith()

        folder.write(
            *mixProject("test/fixtures/x"),
            *mixProject("../app"),
            *mixProject("../app/test/fixtures/y"),
        )
        folder.link("fixtures", "test/fixtures")
        folder.link("../app/fixtures", "test/fixtures")
        folder.link("links/app", "../../app")

        assertEquals(mapOf("test_app" to listOf("."), "app" to listOf("links/app")), folder.modulesOnceOpened())
    }

    /** As npm installs `"phoenix": "file:../api/deps/phoenix"`. */
    fun testADependencyFetchedByAProjectOutsideTheProjectGetsNoModule() {
        val folder = openedOnceWith()

        folder.write(
            *mixProject("../api"),
            *mixProject("../api/deps/phoenix"),
            *mixProject("../web", mixExs = mixExsReturning("[app: :web, deps_path: \"libs\"]")),
            *mixProject("../web/libs/plug"),
            *mixProject("extra"),
        )
        folder.link("node_modules/phoenix", "../../api/deps/phoenix")
        folder.link("node_modules/plug", "../../web/libs/plug")

        assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.modulesOnceOpened())
    }

    /** The IDE listed `api`'s deps folder before `phoenix` was fetched. */
    fun testADependencyFetchedSinceItsFolderWasListedGetsNoModule() {
        val folder = openedOnceWith()
        folder.write(*mixProject("../api"), *mixProject("../api/deps/plug"))
        val deps = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(folder.path.resolveSibling("api/deps"))!!
        assertEquals(listOf("plug"), deps.children.map { it.name })

        folder.write(*mixProject("../api/deps/phoenix"), *mixProject("extra"))
        folder.link("node_modules/phoenix", "../../api/deps/phoenix")

        assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.modulesOnceOpened())
    }

    fun testAFetchedDependencyLinkedBesideTheProjectThatFetchedItGetsNoModule() {
        val folder = openedOnceWith()

        folder.write(*mixProject("../app"), *mixProject("../app/deps/phoenix"))
        folder.link("links/app", "../../app")
        folder.link("node_modules/phoenix", "../../app/deps/phoenix")

        assertEquals(mapOf("test_app" to listOf("."), "app" to listOf("links/app")), folder.modulesOnceOpened())
    }

    fun testInAProjectOpenedThroughALinkAFetchedDependencyLinkedFromNodeModulesGetsNoModule() {
        val parent = tempPath()
        Files.createSymbolicLink(parent.resolve("work"), Files.createDirectory(parent.resolve("real")))
        val folder = ReopenedFolder(parent, "work")
        folder.write("mix.exs" to MIX_EXS)
        assertEquals("on the first open", mapOf("test_app" to listOf(".")), folder.modulesOnceOpened())

        folder.write(*mixProject("deps/phoenix"), *mixProject("extra"))
        folder.link("node_modules/phoenix", "../deps/phoenix")

        assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("extra")), folder.modulesOnceOpened())
    }

    /** Its module's file doesn't exclude the deps folder, as one the plugin makes does. */
    fun testAProjectInWhatWasTheDepsFolderGetsItsModule() {
        val folder = openedOnceWith(
            "mix.exs" to mixExsReturning("[app: :test_app, deps_path: \"libs\"]"),
            ".idea/modules.xml" to modulesXml("test_app.iml"),
            "test_app.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
        )

        folder.write("mix.exs" to MIX_EXS, *mixProject("libs/extra"))

        assertEquals(mapOf("test_app" to listOf("."), "extra" to listOf("libs/extra")), folder.modulesOnceOpened())
    }

    fun testAMixExsAtAJavaModulesRootGivesItTheFacet() {
        val folder = ReopenedFolder(tempPath())
        folder.write(".idea/modules.xml" to modulesXml("java/java.iml"), "java/java.iml" to moduleFile("JAVA_MODULE"))
        folder.modulesOnceOpened()

        folder.write("java/mix.exs" to mixExs("java"), *mixProject("java/test/fixtures/x"))

        folder.opened { project ->
            assertEquals(mapOf("java" to listOf("java")), folder.modules(project))
            val java = moduleNamed(project, "java")
            assertNotNull("java's Elixir facet", read { FacetManager.getInstance(java).getFacetByType(Facet.ID) })
            val entry = read { ModuleRootManager.getInstance(java).contentEntries.single() }
            assertContainsElements(entry.sourceFolders.map { it.url.removePrefix("${entry.url}/") }, "lib", "test")
        }
    }

    fun testAMixExsAtAJavaModulesRootLeavesAFolderItMarksSourcesAsItIs() =
        assertOnlyMarkOnceMixExsIsAdded("test", FolderMark.SOURCES, $$"""<sourceFolder url="file://$MODULE_DIR$/test" isTestSource="false" />""")

    fun testAMixExsAtAJavaModulesRootLeavesAFolderItExcludesAsItIs() =
        assertOnlyMarkOnceMixExsIsAdded("lib", FolderMark.EXCLUDED, $$"""<excludeFolder url="file://$MODULE_DIR$/lib" />""")

    fun testAMixExsAtAJavaModulesRootMarksASourceFolderBelowOneItMarksTestSources() =
        assertSourceMarksOnceMixExsIsAdded(
            mixExsReturning("[app: :java, elixirc_paths: [\"lib\", \"lib/parser/gen\"]]"),
            $$"""<sourceFolder url="file://$MODULE_DIR$/lib/parser" isTestSource="true" />""",
            mapOf("lib" to false, "lib/parser" to true, "lib/parser/gen" to false, "test" to true),
        )

    fun testAMixExsAtAJavaModulesRootMarksTestSupportInATestItMarksSources() =
        assertSourceMarksOnceMixExsIsAdded(
            phoenixMixExs(),
            $$"""<sourceFolder url="file://$MODULE_DIR$/test" isTestSource="false" />""",
            mapOf("lib" to false, "test" to false, "test/support" to true),
        )

    /** A Java module with the one mark [xml] gives it has the source folders [expected], to whether each is a test one, once it gains [mixExs]. */
    private fun assertSourceMarksOnceMixExsIsAdded(mixExs: String, xml: String, expected: Map<String, Boolean>) {
        val folder = ReopenedFolder(tempPath())
        folder.write(".idea/modules.xml" to modulesXml("java/java.iml"), "java/java.iml" to moduleFile("JAVA_MODULE", xml))
        folder.modulesOnceOpened()

        folder.write("java/mix.exs" to mixExs)

        folder.opened { project ->
            val entry = read { ModuleRootManager.getInstance(moduleNamed(project, "java")).contentEntries.single() }
            assertEquals(expected, entry.sourceFolders.associate { it.url.removePrefix("${entry.url}/") to it.isTestSource }.toSortedMap())
        }
    }

    /** A Java module's [relativePath], with the one mark [xml] gives it, keeps only [mark] once the module gets the facet. */
    private fun assertOnlyMarkOnceMixExsIsAdded(relativePath: String, mark: FolderMark, xml: String) {
        val folder = ReopenedFolder(tempPath())
        folder.write(".idea/modules.xml" to modulesXml("java/java.iml"), "java/java.iml" to moduleFile("JAVA_MODULE", xml))
        folder.modulesOnceOpened()

        folder.write("java/mix.exs" to mixExs("java"))

        folder.opened { project ->
            val java = moduleNamed(project, "java")
            assertNotNull("java's Elixir facet", read { FacetManager.getInstance(java).getFacetByType(Facet.ID) })
            val entry = read { ModuleRootManager.getInstance(java).contentEntries.single() }
            val url = "${entry.url}/$relativePath"
            val marks = entry.sourceFolders.filter { it.url == url }.map { if (it.isTestSource) FolderMark.TEST_SOURCES else FolderMark.SOURCES } +
                entry.excludeFolderUrls.filter { it == url }.map { FolderMark.EXCLUDED }
            assertEquals("$relativePath's marks", listOf(mark), marks)
        }
    }

    fun testAMixExsAtEachRootOfAJavaModuleMarksBothProjects() {
        val folder = ReopenedFolder(tempPath())
        val twoRoots = moduleFile("JAVA_MODULE").replace("</content>", $$"</content>\n    <content url=\"file://$MODULE_DIR$/../tools\" />")
        folder.write(".idea/modules.xml" to modulesXml("java/java.iml"), "java/java.iml" to twoRoots, "tools/a.txt" to "")
        folder.modulesOnceOpened()

        folder.write("java/mix.exs" to mixExs("java"), "tools/mix.exs" to mixExs("tools"))

        folder.opened { project ->
            assertEquals(mapOf("java" to listOf("java", "tools")), folder.modules(project))
            val entries = read { ModuleRootManager.getInstance(moduleNamed(project, "java")).contentEntries }
            for (entry in entries) {
                assertContainsElements(entry.sourceFolders.map { it.url.removePrefix("${entry.url}/") }, "lib", "test")
            }
        }
    }

    fun testAMixExsAtAJavaModulesLinkedRootGivesItTheFacet() {
        val folder = ReopenedFolder(tempPath())
        folder.write(
            ".idea/modules.xml" to modulesXml("test_app.iml", "java/java.iml"),
            "test_app.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "mix.exs" to MIX_EXS,
            "java/java.iml" to moduleFile("JAVA_MODULE").replace($$"$MODULE_DIR$", $$"$MODULE_DIR$/../links/extra"),
            "extra/a.txt" to "",
        )
        folder.link("links/extra", "../extra")
        val opened = mapOf("test_app" to listOf("."), "java" to listOf("links/extra"))
        assertEquals("on the first open", opened, folder.modulesOnceOpened())

        folder.write("extra/mix.exs" to mixExs("extra"))

        folder.opened { project ->
            assertEquals(opened, folder.modules(project))
            val java = moduleNamed(project, "java")
            assertNotNull("java's Elixir facet", read { FacetManager.getInstance(java).getFacetByType(Facet.ID) })
        }
    }

    fun testAProjectWhoseModuleFilesWereNotCommittedGetsItsModules() =
        assertUncommittedModuleFilesAreMadeAgain(tempPath()) { made ->
            assertEquals("${made.name}'s module type", ELIXIR_MODULE_TYPE_ID, ModuleType.get(made).id)
        }

    fun testInASeededProjectWhoseModuleFilesAreGoneAnUntickedAppStaysOut() {
        val folder = umbrellaFolder(tempPath())
        folder.write("apps/beta/mix.exs" to mixExs("beta"))
        import(folder, "hub", "alpha")
        val imported = mapOf("hub" to listOf("."), "alpha" to listOf("apps/alpha"))
        assertEquals("on the first open", imported, folder.modulesOnceOpened())

        folder.delete("hub.iml", "apps/alpha/alpha.iml")

        assertEquals(imported, folder.modulesOnceOpened())
    }

    fun testAnEmptyModuleBesideRootedOnesIsReplaced() {
        val folder = umbrellaFolder(tempPath())
        folder.write("apps/gamma/mix.exs" to mixExs("gamma"))
        folder.modulesOnceOpened()
        val files = folder.moduleFiles()

        folder.delete("apps/gamma/gamma.iml")

        assertEquals(
            mapOf("hub" to listOf("."), "alpha" to listOf("apps/alpha"), "gamma" to listOf("apps/gamma")),
            folder.modulesOnceOpened(),
        )
        assertEquals("the module files modules.xml names", files, folder.moduleFiles())
    }

    /** `web` is the only content root, so the scan passes `backend` only on its way to the empty module. */
    fun testAnEmptyModuleOfAFetchedDependencyIsNotReplaced() {
        val folder = ReopenedFolder(tempPath())
        folder.write(
            ".idea/modules.xml" to modulesXml("web/web.iml"),
            "web/web.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "web/mix.exs" to mixExs("web"),
            *mixProject("backend", mixExs = mixExsReturning("[app: :backend, deps_path: \"vendor\"]")),
            *mixProject("backend/vendor/pkg"),
        )
        folder.modulesOnceOpened()

        folder.write(".idea/modules.xml" to modulesXml("web/web.iml", "backend/vendor/pkg/pkg.iml"))

        assertEquals(mapOf("web" to listOf("web"), "pkg" to emptyList()), folder.modulesOnceOpened())
    }

    fun testAnEmptyModuleOfADependencyFetchedOutsideTheProjectIsNotReplaced() {
        val folder = openedOnceWith(
            ".idea/modules.xml" to modulesXml("test_app.iml"),
            "test_app.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            *mixProject("../api"),
            *mixProject("../api/deps/pkg"),
        )

        folder.write(".idea/modules.xml" to modulesXml("test_app.iml", "../api/deps/pkg/pkg.iml"))

        assertEquals(mapOf("test_app" to listOf("."), "pkg" to emptyList()), folder.modulesOnceOpened())
    }

    fun testTheEmptyModuleOfAnOpenedDependencyIsReplaced() {
        val folder = ReopenedFolder(tempPath().resolve("deps"), "test_app")
        folder.write(
            "../../mix.exs" to mixExs("holder"),
            ".idea/modules.xml" to modulesXml("test_app.iml", "web/web.iml"),
            "test_app.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "mix.exs" to MIX_EXS,
            "web/web.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            "web/mix.exs" to mixExs("web"),
        )
        val opened = mapOf("test_app" to listOf("."), "web" to listOf("web"))
        assertEquals("on the first open", opened, folder.modulesOnceOpened())

        folder.delete("test_app.iml")

        assertEquals(opened, folder.modulesOnceOpened())
    }

    fun testAnEmptyModuleOfAProjectNotSeenBeforeIsReplaced() {
        val folder = umbrellaFolder(tempPath())
        folder.modulesOnceOpened()

        folder.write(
            "apps/gamma/mix.exs" to mixExs("gamma"),
            ".idea/modules.xml" to modulesXml("hub.iml", "apps/alpha/alpha.iml", "apps/gamma/renamed.iml"),
        )

        assertEquals(
            mapOf("hub" to listOf("."), "alpha" to listOf("apps/alpha"), "renamed" to listOf("apps/gamma")),
            folder.modulesOnceOpened(),
        )
    }

    fun testAnUnseededProjectLackingAModuleIsLeftAlone() {
        val folder = openedOnceWith(
            ".idea/modules.xml" to modulesXml("test_app.iml"),
            "test_app.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            *mixProject("backend"),
        )

        folder.write(*mixProject("extra"))

        assertEquals(mapOf("test_app" to listOf(".")), folder.modulesOnceOpened())
    }

    fun testANestedMixExsAndLibGetNoModuleOrNotice() {
        val unseeded = arrayOf(".idea/modules.xml" to modulesXml("test_app.iml"), "test_app.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID))
        val fixtures = arrayOf(
            "fixtures/no_file/mix.exs" to mixExs("no_file"), "fixtures/no_file/lib/a.ex" to "",
            "fixtures/no_folder/mix.exs" to mixExs("no_folder"), "fixtures/no_folder/README.md" to "",
        )

        fun assertOpened(folder: ReopenedFolder, modules: Map<String, List<String>>, told: List<String>?) = folder.opened { project ->
            assertEquals(modules, folder.modules(project))
            assertEquals("the notice", told, offered(project))
            val found = listOf("fixtures/no_file", "fixtures/no_folder").map(folder::inIde)
            assertEquals("recorded", emptySet<VirtualFile>(), project.service<SeenMixProjects>().heldAmong(found))
        }

        val seeded = openedOnceWith()
        seeded.write(*fixtures, *mixProject("extra"))
        assertOpened(seeded, mapOf("test_app" to listOf("."), "extra" to listOf("extra")), told = null)

        val asked = ReopenedFolder(tempPath())
        asked.write("mix.exs" to MIX_EXS, *unseeded, *fixtures, *mixProject("extra"))
        assertOpened(asked, mapOf("test_app" to listOf(".")), told = listOf("1 Mix project in this project has no module:", "extra"))

        val fixturesAlone = ReopenedFolder(tempPath())
        fixturesAlone.write("mix.exs" to MIX_EXS, *unseeded, *fixtures)
        assertOpened(fixturesAlone, mapOf("test_app" to listOf(".")), told = null)
    }

    fun testAnUnseededProjectsModuleWithoutItsFileOutsideTheRootedOneIsMade() {
        val folder = openedOnceWith(
            ".idea/modules.xml" to modulesXml("test_app.iml", "../outside/outside.iml"),
            "test_app.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            *mixProject("../outside"),
        )

        folder.write(*mixProject("extra"))

        assertEquals(
            mapOf("test_app" to listOf("."), "outside" to listOf("../outside"), "extra" to listOf("extra")),
            folder.modulesOnceOpened(),
        )
    }

    fun testACloneWithOneModuleFileCommittedGetsItsOtherModules() {
        val folder = ReopenedFolder(tempPath())
        folder.write(
            ".idea/modules.xml" to modulesXml("holder.iml", "backend/backend.iml"),
            "holder.iml" to moduleFile("JAVA_MODULE").lines().filterNot { "<content" in it }.joinToString("\n"),
            "backend/mix.exs" to mixExs("backend"),
        )

        assertEquals(mapOf("holder" to emptyList(), "backend" to listOf("backend")), folder.modulesOnceOpened())
    }

    fun testAnOpenThatFindsNoModuleMakesAndSeedsNothing() {
        val folder = ReopenedFolder(tempPath())
        folder.write(".idea/misc.xml" to "<project version=\"4\" />\n", "mix.exs" to MIX_EXS, *mixProject("backend"))
        assertEquals("with no module", emptyMap<String, List<String>>(), folder.opened(::openAsItIs, folder::modules))

        folder.write(
            ".idea/modules.xml" to modulesXml("test_app.iml"),
            "test_app.iml" to moduleFile(ELIXIR_MODULE_TYPE_ID),
            *mixProject("extra"),
        )

        assertEquals("unseeded, lacking backend", mapOf("test_app" to listOf(".")), folder.modulesOnceOpened())
    }

    fun testAFirstOpenMakesOneModuleForEachProject() {
        val folder = ReopenedFolder(tempPath())
        folder.write("mix.exs" to MIX_EXS, *mixProject("backend"))

        assertEquals(mapOf("test_app" to listOf("."), "backend" to listOf("backend")), folder.modulesOnceOpened())
    }

    fun testNothingUnderASkippedFolderIsRefreshed() {
        val skipped = listOf("_build", "assets", "priv", "test/fixtures")
        val folder = openedOnceWith(*skipped.map { "$it/early/a.txt" to "" }.toTypedArray())

        for (each in skipped) folder.write("$each/late/a.txt" to "")
        folder.write(*mixProject("extra"))

        folder.opened {
            assertEquals(
                "the folders the VFS holds, which extra's was read from disk into",
                skipped.associateWith { listOf("early") } + ("extra" to listOf("README.md", "lib", "mix.exs")),
                (skipped + "extra").associateWith { each ->
                    val file = VfsUtil.findFile(folder.path.resolve(each), false) as NewVirtualFile?
                    file?.cachedChildren.orEmpty().map { it.name }.sorted() - "extra.iml"
                },
            )
        }
    }

    private fun tempPath(): Path = createTempDir("open_scan").toPath()

    /** A folder holding `:test_app`'s `mix.exs` and [files], opened once. */
    private fun openedOnceWith(vararg files: Pair<String, String>): ReopenedFolder = ReopenedFolder(tempPath()).apply {
        write("mix.exs" to MIX_EXS, *files)
        modulesOnceOpened()
    }

    /** As File > Open on a project with its `.idea` ends where nothing configures it. */
    private fun openAsItIs(dir: Path): Project = runBlocking {
        ProjectManagerEx.getInstanceEx().openProjectAsync(dir, createTestOpenProjectOptions())
    } ?: error("$dir opened no project")

    /** Imports [folder] with only the apps [ticked], as New Project from Existing Sources does before it opens the project. */
    private fun import(folder: ReopenedFolder, vararg ticked: String) = made(folder) { project ->
        importTicked(project, writtenFolder(folder.path.toFile()), *ticked)
    }

    /** Makes [folder] a project as a small IDE's New Project wizard does over a folder with sources. */
    private fun createdByTheWizard(folder: ReopenedFolder) = made(folder) { project ->
        runBlocking { runDirectoryProjectConfigurators(folder.path, project, newProject = true) }
    }

    private fun made(folder: ReopenedFolder, make: (Project) -> Unit) {
        val project = ProjectManagerEx.getInstanceEx().newProject(folder.path, createTestOpenProjectOptions())!!
        try {
            make(project)
        } finally {
            closeSaved(project)
        }
    }
}
