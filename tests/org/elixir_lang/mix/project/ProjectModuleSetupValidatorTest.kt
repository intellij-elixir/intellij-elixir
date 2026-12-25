package org.elixir_lang.mix.project

import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.facet.FacetManager
import com.intellij.facet.FacetType
import com.intellij.facet.impl.FacetUtil
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.SystemInfoRt
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import org.elixir_lang.Facet
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.facet.Type
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.readOnPooledThread
import org.elixir_lang.mix.project.ProjectModuleSetupValidator.detectFolderMarkIssues
import org.jetbrains.jps.model.java.JavaResourceRootType

private val NO_MARKS = ProjectModuleSetupValidator.FolderMarks(emptyMap())

class ProjectModuleSetupValidatorTest : PlatformTestCase() {

    override fun setUp() {
        super.setUp()

        // The validator uses mixContentRoots() which requires isElixirModule() == true.
        // Light test fixtures default to JAVA_MODULE, so we add the Elixir Facet explicitly.
        val facetManager = FacetManager.getInstance(module)
        if (facetManager.getFacetByType(Facet.ID) == null) {
            FacetUtil.addFacet(module, FacetType.findInstance(Type::class.java))
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /**
     * Creates a Mix project directory under the fixture temp dir with a `mix.exs` marker, then
     * adds a content entry for it to the test module and calls [block] to configure source/exclude
     * folders before committing.  Returns the root [com.intellij.openapi.vfs.VirtualFile].
     */
    private fun addMixContentEntry(
        dirName: String,
        mixExs: String = "",
        block: (
            content: com.intellij.openapi.roots.ContentEntry,
            rootUrl: String
        ) -> Unit = { _, _ -> }
    ): com.intellij.openapi.vfs.VirtualFile {
        val appRoot = myFixture.tempDirFixture.findOrCreateDir(dirName)
        myFixture.tempDirFixture.createFile("$dirName/mix.exs", mixExs)

        ModuleRootModificationUtil.updateModel(module) { model ->
            val content = model.addContentEntry(appRoot)
            block(content, appRoot.url)
        }

        return appRoot
    }

    private fun detectFolderMarkIssuesOnBackgroundThread(): List<ProjectModuleSetupValidator.FolderMarkIssue> {
        return readOnPooledThread { detectFolderMarkIssues(project) }
    }

    // -------------------------------------------------------------------------
    // Tests
    // -------------------------------------------------------------------------

    /**
     * A module whose content root contains no `mix.exs` must be silently skipped - it is not an
     * Elixir Mix app and the validator must not report any issue for it.
     */
    fun testNonMixModuleIsSkipped() {
        // The light test module's default content entry has no mix.exs child - skip it.
        val nonMixRoot = myFixture.tempDirFixture.findOrCreateDir("non_mix_app")
        // Deliberately do NOT create mix.exs here.

        ModuleRootModificationUtil.updateModel(module) { model ->
            model.addContentEntry(nonMixRoot)
        }

        val issues = detectFolderMarkIssuesOnBackgroundThread()

        // Only non-Mix content entries have been set up, so no issues should be reported.
        val nonMixIssues = issues.filter { it.moduleName == module.name }
        assertTrue(
            "Non-Mix module (no mix.exs) must produce no folder mark issues",
            nonMixIssues.isEmpty()
        )
    }

    /**
     * A fully-configured Mix module - one where all canonical folders have the correct marks - must
     * produce an empty issue list.
     */
    fun testFullyConfiguredModuleProducesNoIssues() {
        addMixContentEntry("fully_configured_app") { content, rootUrl ->
            content.addSourceFolder("$rootUrl/lib", false)
            content.addSourceFolder("$rootUrl/web", false)
            content.addSourceFolder("$rootUrl/spec", true)
            content.addSourceFolder("$rootUrl/test", true)
            content.addExcludeFolder("$rootUrl/.elixir_ls")
            content.addExcludeFolder("$rootUrl/assets/node_modules/phoenix")
            content.addExcludeFolder("$rootUrl/assets/node_modules/phoenix_html")
            content.addExcludeFolder("$rootUrl/cover")
            content.addExcludeFolder("$rootUrl/deps")
            content.addExcludeFolder("$rootUrl/doc")
            content.addExcludeFolder("$rootUrl/logs")
        }

        // Create all canonical directories on disk so the validator actually checks each mark
        // (not just skips them as absent).  This exercises the positive-match path where the
        // directory exists and the mark is correct.
        myFixture.tempDirFixture.findOrCreateDir("fully_configured_app/lib")
        myFixture.tempDirFixture.findOrCreateDir("fully_configured_app/test")
        myFixture.tempDirFixture.findOrCreateDir("fully_configured_app/.elixir_ls")
        myFixture.tempDirFixture.findOrCreateDir("fully_configured_app/assets/node_modules/phoenix")
        myFixture.tempDirFixture.findOrCreateDir("fully_configured_app/assets/node_modules/phoenix_html")
        myFixture.tempDirFixture.findOrCreateDir("fully_configured_app/cover")
        myFixture.tempDirFixture.findOrCreateDir("fully_configured_app/deps")
        myFixture.tempDirFixture.findOrCreateDir("fully_configured_app/doc")
        myFixture.tempDirFixture.findOrCreateDir("fully_configured_app/logs")

        val issues = detectFolderMarkIssuesOnBackgroundThread()

        val appIssues = issues.filter { it.moduleName == module.name }
        assertTrue(
            "Fully configured module must have no folder mark issues, but got: $appIssues",
            appIssues.isEmpty()
        )
    }

    /**
     * When `test/` exists on disk but is not marked as Test Sources, the validator must report a
     * single issue for that directory with [FolderMark.TEST_SOURCES].
     */
    fun testMissingTestSourceMarkReportsIssue() {
        myFixture.tempDirFixture.findOrCreateDir("missing_test_mark_app/lib")
        myFixture.tempDirFixture.findOrCreateDir("missing_test_mark_app/test")

        addMixContentEntry("missing_test_mark_app") { content, rootUrl ->
            // lib/ is correctly marked as Sources.
            content.addSourceFolder("$rootUrl/lib", false)
            content.addSourceFolder("$rootUrl/web", false)
            content.addSourceFolder("$rootUrl/spec", true)
            // test/ is intentionally NOT added - simulates an unconfigured module.
            content.addExcludeFolder("$rootUrl/.elixir_ls")
            content.addExcludeFolder("$rootUrl/assets/node_modules/phoenix")
            content.addExcludeFolder("$rootUrl/assets/node_modules/phoenix_html")
            content.addExcludeFolder("$rootUrl/cover")
            content.addExcludeFolder("$rootUrl/deps")
            content.addExcludeFolder("$rootUrl/doc")
            content.addExcludeFolder("$rootUrl/logs")
        }

        val issues = detectFolderMarkIssuesOnBackgroundThread()

        val testIssues = issues.filter {
            it.moduleName == module.name && it.folderRelativePath == "test"
        }
        assertEquals("Expected exactly one issue for test/", 1, testIssues.size)

        val issue = testIssues.single()
        assertEquals(FolderMark.TEST_SOURCES, issue.folderMark)
        assertEquals("test", issue.folderRelativePath)
        assertEquals("unmarked", issue.currentState)
    }

    /**
     * When `lib/` exists on disk but is marked as Test Sources instead of Sources, the validator
     * must report an issue with [FolderMark.SOURCES] and a `currentState` of `"test sources"`.
     */
    fun testLibMarkedAsTestSourcesReportsIssue() {
        myFixture.tempDirFixture.findOrCreateDir("wrong_lib_mark_app/lib")
        myFixture.tempDirFixture.findOrCreateDir("wrong_lib_mark_app/test")

        addMixContentEntry("wrong_lib_mark_app") { content, rootUrl ->
            // lib/ incorrectly marked as Test Sources.
            content.addSourceFolder("$rootUrl/lib", true)
            content.addSourceFolder("$rootUrl/web", false)
            content.addSourceFolder("$rootUrl/spec", true)
            content.addSourceFolder("$rootUrl/test", true)
            content.addExcludeFolder("$rootUrl/deps")
            content.addExcludeFolder("$rootUrl/.elixir_ls")
            content.addExcludeFolder("$rootUrl/assets/node_modules/phoenix")
            content.addExcludeFolder("$rootUrl/assets/node_modules/phoenix_html")
            content.addExcludeFolder("$rootUrl/cover")
            content.addExcludeFolder("$rootUrl/doc")
            content.addExcludeFolder("$rootUrl/logs")
        }

        val issues = detectFolderMarkIssuesOnBackgroundThread()

        val libIssues = issues.filter {
            it.moduleName == module.name && it.folderRelativePath == "lib"
        }
        assertEquals("Expected exactly one issue for lib/", 1, libIssues.size)

        val issue = libIssues.single()
        assertEquals(FolderMark.SOURCES, issue.folderMark)
        assertEquals("test sources", issue.currentState)
    }

    /**
     * Canonical exclusions are NOT reported when the directory does not exist on disk.
     * The reconfigure action still applies marks by URL (so they're ready when the dir appears),
     * but the validator should not warn about non-existent folders.
     */
    fun testMissingDepsExclusionNotReportedWithoutDirOnDisk() {
        myFixture.tempDirFixture.findOrCreateDir("missing_deps_app/lib")

        addMixContentEntry("missing_deps_app") { content, rootUrl ->
            content.addSourceFolder("$rootUrl/lib", false)
            content.addSourceFolder("$rootUrl/web", false)
            content.addSourceFolder("$rootUrl/spec", true)
            content.addSourceFolder("$rootUrl/test", true)
            // deps/ exclusion intentionally omitted.
            content.addExcludeFolder("$rootUrl/.elixir_ls")
            content.addExcludeFolder("$rootUrl/assets/node_modules/phoenix")
            content.addExcludeFolder("$rootUrl/assets/node_modules/phoenix_html")
            content.addExcludeFolder("$rootUrl/cover")
            content.addExcludeFolder("$rootUrl/doc")
            content.addExcludeFolder("$rootUrl/logs")
        }

        val issues = detectFolderMarkIssuesOnBackgroundThread()

        val depsIssues = issues.filter {
            it.moduleName == module.name && it.folderRelativePath == "deps"
        }
        assertEquals("deps/ exclusion must NOT be reported when absent on disk", 0, depsIssues.size)
    }

    /**
     * When `deps/` exists on disk but is not marked as Excluded, the validator must report
     * an issue with [FolderMark.EXCLUDED].
     */
    fun testMissingDepsExclusionReportedWhenDirExistsOnDisk() {
        myFixture.tempDirFixture.findOrCreateDir("deps_exists_app/lib")
        myFixture.tempDirFixture.findOrCreateDir("deps_exists_app/deps")

        addMixContentEntry("deps_exists_app") { content, rootUrl ->
            content.addSourceFolder("$rootUrl/lib", false)
            content.addSourceFolder("$rootUrl/web", false)
            content.addSourceFolder("$rootUrl/spec", true)
            content.addSourceFolder("$rootUrl/test", true)
            // deps/ exclusion intentionally omitted, but deps/ dir DOES exist on disk.
            content.addExcludeFolder("$rootUrl/.elixir_ls")
            content.addExcludeFolder("$rootUrl/assets/node_modules/phoenix")
            content.addExcludeFolder("$rootUrl/assets/node_modules/phoenix_html")
            content.addExcludeFolder("$rootUrl/cover")
            content.addExcludeFolder("$rootUrl/doc")
            content.addExcludeFolder("$rootUrl/logs")
        }

        val issues = detectFolderMarkIssuesOnBackgroundThread()

        val depsIssues = issues.filter {
            it.moduleName == module.name && it.folderRelativePath == "deps"
        }
        assertEquals(
            "deps/ exclusion must be reported when the directory exists on disk",
            1,
            depsIssues.size
        )

        val issue = depsIssues.single()
        assertEquals(FolderMark.EXCLUDED, issue.folderMark)
        assertEquals("unmarked", issue.currentState)
    }

    /**
     * Canonical source folders are NOT reported when the corresponding directory is not present
     * on disk.  The reconfigure action applies marks by URL regardless, but the validator only
     * warns about folders that actually exist.
     */
    fun testWebFolderNotReportedWhenAbsent() {
        myFixture.tempDirFixture.findOrCreateDir("no_web_app/lib")
        myFixture.tempDirFixture.findOrCreateDir("no_web_app/test")

        addMixContentEntry("no_web_app") { content, rootUrl ->
            content.addSourceFolder("$rootUrl/lib", false)
            content.addSourceFolder("$rootUrl/spec", true)
            content.addSourceFolder("$rootUrl/test", true)
            // All canonical exclusions present; web/ is intentionally missing.
            content.addExcludeFolder("$rootUrl/.elixir_ls")
            content.addExcludeFolder("$rootUrl/assets/node_modules/phoenix")
            content.addExcludeFolder("$rootUrl/assets/node_modules/phoenix_html")
            content.addExcludeFolder("$rootUrl/cover")
            content.addExcludeFolder("$rootUrl/deps")
            content.addExcludeFolder("$rootUrl/doc")
            content.addExcludeFolder("$rootUrl/logs")
        }

        val issues = detectFolderMarkIssuesOnBackgroundThread()

        val webIssues = issues.filter {
            it.moduleName == module.name && it.folderRelativePath == "web"
        }
        assertEquals("web/ must NOT be reported when absent on disk", 0, webIssues.size)
    }

    /**
     * When `web/` exists on disk (pre-Phoenix 1.3 project) but is not marked as Sources, the
     * validator must report an issue with [FolderMark.SOURCES].
     */
    fun testConditionalWebFolderReportedWhenPresentButUnmarked() {
        myFixture.tempDirFixture.findOrCreateDir("legacy_web_app/lib")
        myFixture.tempDirFixture.findOrCreateDir("legacy_web_app/web")

        addMixContentEntry("legacy_web_app") { content, rootUrl ->
            content.addSourceFolder("$rootUrl/lib", false)
            content.addSourceFolder("$rootUrl/spec", true)
            content.addSourceFolder("$rootUrl/test", true)
            // web/ exists on disk but is intentionally NOT marked.
            content.addExcludeFolder("$rootUrl/deps")
            content.addExcludeFolder("$rootUrl/.elixir_ls")
            content.addExcludeFolder("$rootUrl/assets/node_modules/phoenix")
            content.addExcludeFolder("$rootUrl/assets/node_modules/phoenix_html")
            content.addExcludeFolder("$rootUrl/cover")
            content.addExcludeFolder("$rootUrl/doc")
            content.addExcludeFolder("$rootUrl/logs")
        }

        val issues = detectFolderMarkIssuesOnBackgroundThread()

        val webIssues = issues.filter {
            it.moduleName == module.name && it.folderRelativePath == "web"
        }
        assertEquals("Expected exactly one issue for web/", 1, webIssues.size)
        assertEquals(FolderMark.SOURCES, webIssues.single().folderMark)
    }

    /** Mix compiles `dev`, so code in it resolves only where it is marked Sources. */
    fun testAnUnmarkedFolderElixircPathsNamesIsReported() {
        myFixture.tempDirFixture.findOrCreateDir("dev_app/lib")
        myFixture.tempDirFixture.findOrCreateDir("dev_app/dev")

        addMixContentEntry("dev_app", mixExsReturning("[app: :dev_app, elixirc_paths: [\"lib\", \"dev\"]]")) { content, rootUrl ->
            content.addSourceFolder("$rootUrl/lib", false)
        }

        val devIssues = detectFolderMarkIssuesOnBackgroundThread().filter { it.folderRelativePath == "dev" }
        assertEquals(1, devIssues.size)
        assertEquals(FolderMark.SOURCES, devIssues.single().folderMark)
        assertEquals("unmarked", devIssues.single().currentState)
    }

    /** Mix compiles only `lib` here, so `web` is a folder like any other. */
    fun testAnUnmarkedWebIsNotReportedWhenPathsAreKnown() {
        myFixture.tempDirFixture.findOrCreateDir("known_web_app/lib")
        myFixture.tempDirFixture.findOrCreateDir("known_web_app/web")

        addMixContentEntry("known_web_app", mixExsReturning("[app: :known_web_app]")) { content, rootUrl ->
            content.addSourceFolder("$rootUrl/lib", false)
        }

        assertEmpty(detectFolderMarkIssuesOnBackgroundThread().filter { it.folderRelativePath == "web" })
    }

    fun testTestSupportInAMarkedTestIsNotReported() {
        myFixture.tempDirFixture.findOrCreateDir("phoenix_app/lib")
        myFixture.tempDirFixture.findOrCreateDir("phoenix_app/test/support")

        addMixContentEntry("phoenix_app", phoenixMixExs()) { content, rootUrl ->
            content.addSourceFolder("$rootUrl/lib", false)
            content.addSourceFolder("$rootUrl/test", true)
        }

        assertEmpty(detectFolderMarkIssuesOnBackgroundThread())
    }

    fun testTestSupportMarkedTestSourcesInAMarkedTestIsNotReported() {
        myFixture.tempDirFixture.findOrCreateDir("phoenix_app/lib")
        myFixture.tempDirFixture.findOrCreateDir("phoenix_app/test/support")

        addMixContentEntry("phoenix_app", phoenixMixExs()) { content, rootUrl ->
            content.addSourceFolder("$rootUrl/lib", false)
            content.addSourceFolder("$rootUrl/test", true)
            content.addSourceFolder("$rootUrl/test/support", true)
        }

        assertEmpty(detectFolderMarkIssuesOnBackgroundThread())
    }

    fun testTestSupportMarkedSourcesInAMarkedTestIsReported() {
        myFixture.tempDirFixture.findOrCreateDir("phoenix_app/lib")
        myFixture.tempDirFixture.findOrCreateDir("phoenix_app/test/support")

        addMixContentEntry("phoenix_app", phoenixMixExs()) { content, rootUrl ->
            content.addSourceFolder("$rootUrl/lib", false)
            content.addSourceFolder("$rootUrl/test", true)
            content.addSourceFolder("$rootUrl/test/support", false)
        }

        val issue = detectFolderMarkIssuesOnBackgroundThread().single()
        assertEquals("test/support", issue.folderRelativePath)
        assertEquals(FolderMark.TEST_SOURCES, issue.folderMark)
        assertEquals("sources", issue.currentState)
    }

    fun testAnUnmarkedSourceFolderBelowOneTheUserMarkedTestSourcesIsReported() =
        assertEquals(listOf("lib/parser/gen"), foldersReportedWithParserMarked(asTests = true))

    fun testAnUnmarkedSourceFolderBelowOneTheUserMarkedSourcesIsNotReported() =
        assertEquals(emptyList<String>(), foldersReportedWithParserMarked(asTests = false))

    /** The folders reported of a project that compiles `lib` and `lib/parser/gen`, with `lib` and `lib/parser` marked. */
    private fun foldersReportedWithParserMarked(asTests: Boolean): List<String> {
        myFixture.tempDirFixture.findOrCreateDir("parsing/lib/parser/gen")
        addMixContentEntry("parsing", mixExsReturning("[app: :parsing, elixirc_paths: [\"lib\", \"lib/parser/gen\"]]")) { content, rootUrl ->
            content.addSourceFolder("$rootUrl/lib", false)
            content.addSourceFolder("$rootUrl/lib/parser", asTests)
        }

        return detectFolderMarkIssuesOnBackgroundThread().map { it.folderRelativePath }
    }

    fun testAnUnmarkedSourceFolderBelowOneTheUserMarkedResourcesIsReported() {
        myFixture.tempDirFixture.findOrCreateDir("generating/lib")
        myFixture.tempDirFixture.findOrCreateDir("generating/priv/gen")
        addMixContentEntry("generating", mixExsReturning("[app: :generating, elixirc_paths: [\"lib\", \"priv/gen\"]]")) { content, rootUrl ->
            content.addSourceFolder("$rootUrl/lib", false)
            content.addSourceFolder("$rootUrl/priv", JavaResourceRootType.RESOURCE)
        }

        assertEquals(listOf("priv/gen"), detectFolderMarkIssuesOnBackgroundThread().map { it.folderRelativePath })
    }

    fun testAnUnmarkedTestSupportInATestMarkedTestResourcesIsReported() {
        myFixture.tempDirFixture.findOrCreateDir("phoenix_app/lib")
        myFixture.tempDirFixture.findOrCreateDir("phoenix_app/test/support")
        addMixContentEntry("phoenix_app", phoenixMixExs()) { content, rootUrl ->
            content.addSourceFolder("$rootUrl/lib", false)
            content.addSourceFolder("$rootUrl/test", JavaResourceRootType.TEST_RESOURCE)
        }

        assertEquals(listOf("test/support"), detectFolderMarkIssuesOnBackgroundThread().map { it.folderRelativePath })
    }

    fun testAnUmbrellaSubAppsUnmarkedFolderItsMixExsNamesIsReported() {
        myFixture.tempDirFixture.findOrCreateDir("umbrella_dev/apps/a/lib")
        myFixture.tempDirFixture.findOrCreateDir("umbrella_dev/apps/a/dev")
        myFixture.tempDirFixture.createFile(
            "umbrella_dev/apps/a/mix.exs",
            mixExsReturning("[app: :a, elixirc_paths: [\"lib\", \"dev\"]]"),
        )

        addMixContentEntry("umbrella_dev", UMBRELLA_MIX_EXS)

        val devIssues = detectFolderMarkIssuesOnBackgroundThread().filter { it.folderRelativePath == "apps/a/dev" }
        assertEquals(1, devIssues.size)
        assertEquals(FolderMark.SOURCES, devIssues.single().folderMark)
    }

    /**
     * Umbrella projects have multiple content entries in the same module (or one module per
     * sub-app).  The validator must independently validate each content entry that contains a
     * `mix.exs`.  A correctly-configured sub-app must not affect the reporting for a
     * misconfigured sibling.
     */
    fun testUmbrellaMultipleContentEntriesValidatedIndependently() {
        // Sub-app A: fully configured - should produce no issues.
        myFixture.tempDirFixture.findOrCreateDir("umbrella/apps/app_a/lib")
        myFixture.tempDirFixture.findOrCreateDir("umbrella/apps/app_a/test")
        myFixture.tempDirFixture.createFile("umbrella/apps/app_a/mix.exs", "")

        // Sub-app B: misconfigured (missing test/ source mark and deps/ exclusion).
        myFixture.tempDirFixture.findOrCreateDir("umbrella/apps/app_b/lib")
        myFixture.tempDirFixture.findOrCreateDir("umbrella/apps/app_b/test")
        myFixture.tempDirFixture.findOrCreateDir("umbrella/apps/app_b/deps")
        myFixture.tempDirFixture.createFile("umbrella/apps/app_b/mix.exs", "")

        val appARoot = myFixture.tempDirFixture.findOrCreateDir("umbrella/apps/app_a")
        val appBRoot = myFixture.tempDirFixture.findOrCreateDir("umbrella/apps/app_b")

        ModuleRootModificationUtil.updateModel(module) { model ->
            // Sub-app A - correctly configured.
            val contentA = model.addContentEntry(appARoot)
            contentA.addSourceFolder("${appARoot.url}/lib", false)
            contentA.addSourceFolder("${appARoot.url}/web", false)
            contentA.addSourceFolder("${appARoot.url}/spec", true)
            contentA.addSourceFolder("${appARoot.url}/test", true)
            contentA.addExcludeFolder("${appARoot.url}/.elixir_ls")
            contentA.addExcludeFolder("${appARoot.url}/assets/node_modules/phoenix")
            contentA.addExcludeFolder("${appARoot.url}/assets/node_modules/phoenix_html")
            contentA.addExcludeFolder("${appARoot.url}/cover")
            contentA.addExcludeFolder("${appARoot.url}/deps")
            contentA.addExcludeFolder("${appARoot.url}/doc")
            contentA.addExcludeFolder("${appARoot.url}/logs")

            // Sub-app B - missing test/ mark and deps/ exclusion.
            val contentB = model.addContentEntry(appBRoot)
            contentB.addSourceFolder("${appBRoot.url}/lib", false)
            contentB.addSourceFolder("${appBRoot.url}/web", false)
            contentB.addSourceFolder("${appBRoot.url}/spec", true)
            // test/ intentionally NOT marked.
            contentB.addExcludeFolder("${appBRoot.url}/.elixir_ls")
            contentB.addExcludeFolder("${appBRoot.url}/assets/node_modules/phoenix")
            contentB.addExcludeFolder("${appBRoot.url}/assets/node_modules/phoenix_html")
            contentB.addExcludeFolder("${appBRoot.url}/cover")
            // deps/ exclusion intentionally omitted.
            contentB.addExcludeFolder("${appBRoot.url}/doc")
            contentB.addExcludeFolder("${appBRoot.url}/logs")
        }

        val issues = detectFolderMarkIssuesOnBackgroundThread()
        val moduleIssues = issues.filter { it.moduleName == module.name }

        // Sub-app A is fully configured - it must contribute zero issues.
        // Sub-app B is missing test/ mark and deps/ exclusion.
        val testIssues = moduleIssues.filter { it.folderRelativePath == "test" }
        val depsIssues = moduleIssues.filter { it.folderRelativePath == "deps" }

        // Only app_b is missing test/ mark -> exactly 1 test issue
        assertEquals(
            "Only one sub-app (app_b) should report a test/ issue",
            1,
            testIssues.size
        )
        assertEquals(FolderMark.TEST_SOURCES, testIssues.single().folderMark)

        // Only app_b is missing deps/ exclusion -> exactly 1 deps issue
        assertEquals(
            "Only one sub-app (app_b) should report a deps/ issue",
            1,
            depsIssues.size
        )
        assertEquals(FolderMark.EXCLUDED, depsIssues.single().folderMark)
    }

    /**
     * When an umbrella project is imported as a single module (one content entry at the umbrella
     * root), sub-apps under `apps/` that have no folder marks on the content entry must produce
     * [ProjectModuleSetupValidator.FolderMarkIssue]s for each missing mark.
     */
    fun testUmbrellaSubAppsNotConfiguredReportsFolderMarkIssues() {
        // Set up umbrella root with mix.exs and a single sub-app (app_a) with lib/ and test/.
        myFixture.tempDirFixture.findOrCreateDir("umbrella_single/apps/app_a/lib")
        myFixture.tempDirFixture.findOrCreateDir("umbrella_single/apps/app_a/test")
        myFixture.tempDirFixture.createFile("umbrella_single/apps/app_a/mix.exs", "")

        addMixContentEntry("umbrella_single", UMBRELLA_MIX_EXS) { _, _ ->
            // No sub-app folder marks added - simulates an unconfigured single-module umbrella.
        }

        val issues = detectFolderMarkIssuesOnBackgroundThread()
        val moduleIssues = issues.filter { it.moduleName == module.name }

        val libIssues = moduleIssues.filter { it.folderRelativePath == "apps/app_a/lib" }
        val testIssues = moduleIssues.filter { it.folderRelativePath == "apps/app_a/test" }

        assertEquals(
            "Expected exactly one issue for apps/app_a/lib (unmarked Sources)",
            1,
            libIssues.size,
        )
        assertEquals(FolderMark.SOURCES, libIssues.single().folderMark)
        assertEquals("unmarked", libIssues.single().currentState)

        assertEquals(
            "Expected exactly one issue for apps/app_a/test (unmarked Test Sources)",
            1,
            testIssues.size,
        )
        assertEquals(FolderMark.TEST_SOURCES, testIssues.single().folderMark)
        assertEquals("unmarked", testIssues.single().currentState)
    }

    /**
     * When one sub-app (`app_a`) already has its own content entry (e.g., from the import wizard),
     * the umbrella scan must skip it and only report issues for sub-apps (`app_b`) that do NOT
     * have their own content entry.
     */
    fun testUmbrellaSubAppAlreadyCoveredByContentEntryIsSkipped() {
        // Umbrella root with mix.exs.
        // app_a: has its own content entry -> umbrella scan must skip it.
        // app_b: only a plain directory under apps/ -> umbrella scan must report it.
        myFixture.tempDirFixture.findOrCreateDir("umbrella_mixed/apps/app_a/lib")
        myFixture.tempDirFixture.findOrCreateDir("umbrella_mixed/apps/app_a/test")
        myFixture.tempDirFixture.createFile("umbrella_mixed/apps/app_a/mix.exs", "")

        myFixture.tempDirFixture.findOrCreateDir("umbrella_mixed/apps/app_b/lib")
        myFixture.tempDirFixture.findOrCreateDir("umbrella_mixed/apps/app_b/test")
        myFixture.tempDirFixture.createFile("umbrella_mixed/apps/app_b/mix.exs", "")

        // Umbrella root content entry (no sub-app marks).
        addMixContentEntry("umbrella_mixed", UMBRELLA_MIX_EXS) { _, _ -> }

        // app_a gets its own content entry, fully configured - the per-entry loop handles it.
        val appARoot = myFixture.tempDirFixture.findOrCreateDir("umbrella_mixed/apps/app_a")
        ModuleRootModificationUtil.updateModel(module) { model ->
            val contentA = model.addContentEntry(appARoot)
            contentA.addSourceFolder("${appARoot.url}/lib", false)
            contentA.addSourceFolder("${appARoot.url}/test", true)
        }

        val issues = detectFolderMarkIssuesOnBackgroundThread()
        val moduleIssues = issues.filter { it.moduleName == module.name }

        // app_a is covered by its own content entry and fully configured -> no umbrella issues.
        val appAIssues = moduleIssues.filter { it.folderRelativePath.startsWith("apps/app_a/") }
        assertTrue(
            "app_a is covered by its own content entry and must produce no umbrella issues, got: $appAIssues",
            appAIssues.isEmpty(),
        )

        // app_b has no content entry -> umbrella scan must report lib/ and test/.
        val appBLibIssues = moduleIssues.filter { it.folderRelativePath == "apps/app_b/lib" }
        val appBTestIssues = moduleIssues.filter { it.folderRelativePath == "apps/app_b/test" }

        assertEquals("Expected one issue for apps/app_b/lib", 1, appBLibIssues.size)
        assertEquals(FolderMark.SOURCES, appBLibIssues.single().folderMark)

        assertEquals("Expected one issue for apps/app_b/test", 1, appBTestIssues.size)
        assertEquals(FolderMark.TEST_SOURCES, appBTestIssues.single().folderMark)
    }

    override fun getTestDataPath(): String = "testData/org/elixir_lang/mix/project"
}

/** Folders under a Mix root that another module holds as, or inside, its own content root. */
class ProjectModuleSetupValidatorHeavyTest : HeavyTestCase() {
    fun testAFolderThatIsAnotherModulesContentRootIsNotReported() {
        val root = mixRoot("lib", "web")
        PsiTestUtil.addContentRoot(createModule("web"), root.findChild("web")!!)

        assertEquals(listOf("lib"), reported())
    }

    fun testAFolderInsideAnotherModulesContentRootIsNotReported() {
        val root = mixRoot("deps", "assets/node_modules/phoenix")
        PsiTestUtil.addContentRoot(createModule("assets"), root.findChild("assets")!!)

        assertEquals(listOf("deps"), reported())
    }

    fun testAnUmbrellaAppThatIsAnotherModulesContentRootIsNotReported() {
        val root = mixRoot("apps/alpha/lib", "apps/beta/lib", project = """[apps_path: "apps"]""")
        VfsTestUtil.createFile(root, "apps/alpha/mix.exs", "")
        VfsTestUtil.createFile(root, "apps/beta/mix.exs", "")
        PsiTestUtil.addContentRoot(createModule("alpha"), root.findFileByRelativePath("apps/alpha")!!)

        assertEquals(listOf("apps/beta/lib"), reported())
    }

    fun testAnUmbrellaAppExcludedInTheUmbrellasEntryIsNotReported() {
        val root = mixRoot("apps/alpha/lib", "apps/beta/lib", project = """[apps_path: "apps"]""")
        VfsTestUtil.createFile(root, "apps/alpha/mix.exs", "")
        VfsTestUtil.createFile(root, "apps/beta/mix.exs", "")
        val hub = ModuleManager.getInstance(project).findModuleByName("hub")!!
        PsiTestUtil.addExcludedRoot(hub, root.findFileByRelativePath("apps/beta")!!)

        assertEquals(listOf("apps/alpha/lib"), reported())
    }

    fun testTheAppsUnderAnUmbrellasAppsPathAreReported() {
        val root = mixRoot("packages/alpha/lib", project = """[apps_path: "packages"]""")
        VfsTestUtil.createFile(root, "packages/alpha/mix.exs", "")

        assertEquals(listOf("packages/alpha/lib"), reported())
    }

    fun testTheAppsOfAnUmbrellaThatIsAnAppAreReported() {
        // Written before `hub` is a content root, so no reader builds their PSI before their text is in.
        val base = getOrCreateProjectBaseDir()
        VfsTestUtil.createFile(base, "hub/apps/inner/mix.exs", mixExsReturning("""[app: :inner, apps_path: "apps"]"""))
        VfsTestUtil.createFile(base, "hub/apps/inner/apps/web/mix.exs", "")
        mixRoot("apps/inner/apps/web/lib", project = """[apps_path: "apps"]""")

        assertEquals(listOf("apps/inner/apps/web/lib"), reported())
    }

    fun testOnlyTheAppsAnUmbrellaListsAreReported() {
        val root = mixRoot("apps/alpha/lib", "apps/beta/lib", project = """[apps_path: "apps", apps: [:alpha]]""")
        VfsTestUtil.createFile(root, "apps/alpha/mix.exs", "")
        VfsTestUtil.createFile(root, "apps/beta/mix.exs", "")

        assertEquals(listOf("apps/alpha/lib"), reported())
    }

    fun testADepsPathIsReported() {
        mixRoot("vendor", project = """[app: :hub, deps_path: "vendor"]""")

        assertEquals(listOf("vendor"), reported())
    }

    fun testALeftoverDepsBesideADepsPathIsReported() {
        mixRoot("deps", "vendor", project = """[app: :hub, deps_path: "vendor"]""")

        assertEquals(listOf("deps", "vendor"), reported())
    }

    /** A deps path excluded in another case than the disk's is excluded where the file system folds case. */
    fun testADepsPathExcludedInAnotherCaseIsMarkedWhereCaseFolds() {
        val root = mixRoot("Vendor", project = """[app: :hub, deps_path: "Vendor"]""")
        ModuleRootModificationUtil.updateModel(ModuleManager.getInstance(project).findModuleByName("hub")!!) { model ->
            model.contentEntries.single().addExcludeFolder("${root.url}/vendor")
        }

        assertEquals(if (SystemInfoRt.isFileSystemCaseSensitive) listOf("Vendor") else emptyList(), reported())
    }

    /** A deps path naming a canonical source folder, which the project's own sources or tests moved off, is excluded. */
    fun testADepsPathNamingACanonicalSourceFolderIsExcluded() {
        val root = mixRoot("test", project = """[app: :hub, deps_path: "test", test_paths: ["checks"]]""")

        val marked = readOnPooledThread { ProjectModuleSetupValidator.foldersToMark(project, root, listOf(root.url), NO_MARKS) }

        assertEquals(listOf(FolderMark.EXCLUDED), marked.filter { it.relativePath == "test" }.map { it.folderMark })
    }

    /** A deps path naming a canonical folder in another case is one folder to mark where the file system folds case. */
    fun testADepsPathNamingACanonicalFolderInAnotherCaseIsOneFolderToMarkWhereCaseFolds() {
        val root = mixRoot("Logs", project = """[app: :hub, deps_path: "Logs"]""")

        val marked = readOnPooledThread { ProjectModuleSetupValidator.foldersToMark(project, root, listOf(root.url), NO_MARKS) }

        assertEquals(
            if (SystemInfoRt.isFileSystemCaseSensitive) listOf("logs", "Logs") else listOf("logs"),
            marked.map { it.relativePath }.filter { it.equals("logs", ignoreCase = true) },
        )
    }

    /**
     * A deps path in `i`, beside the project in `İ`, which NTFS keeps apart, is no folder of the project's to mark. It is not
     * made: where case folds, the VFS holds `i` and `İ` as one name, which NTFS does not.
     */
    fun testADepsPathBesideTheProjectInDottedCapitalIIsNoFolderToMark() {
        val base = getOrCreateProjectBaseDir()
        VfsTestUtil.createFile(base, "\u0130/mix.exs", mixExsReturning("""[app: :hub, deps_path: "../i/vendor"]"""))
        val root = base.findChild("\u0130")!!.also { PsiTestUtil.addContentRoot(elixirModule("hub"), it) }

        val marked = readOnPooledThread { ProjectModuleSetupValidator.foldersToMark(project, root, listOf(root.url), NO_MARKS) }

        assertEmpty(marked.map { it.relativePath }.filter { it.endsWith("vendor") })
    }

    fun testAnUmbrellaAppImportedAsItsOwnModuleMarksNothingOutsideItsEntry() {
        val base = getOrCreateProjectBaseDir()
        VfsTestUtil.createFile(base, "umbrella/mix.exs", UMBRELLA_MIX_EXS)
        VfsTestUtil.createDir(base, "umbrella/deps")
        VfsTestUtil.createFile(base, "umbrella/apps/x/mix.exs", mixExsReturning("[app: :x]"))
        val x = base.findFileByRelativePath("umbrella/apps/x")!!
        PsiTestUtil.addContentRoot(elixirModule("x"), x)

        val marked = readOnPooledThread {
            ProjectModuleSetupValidator.foldersToMark(project, x, ProjectRootManager.getInstance(project).contentRootUrls, NO_MARKS)
        }

        val outside = marked.map { FileUtil.toCanonicalPath(VfsUtilCore.urlToPath(it.url)) }.filterNot { FileUtil.isAncestor(x.path, it, false) }
        assertEquals(emptyList<String>(), outside)
        assertTrue("x's leftover deps/ is marked: $marked", marked.any { it.relativePath == "deps" })
    }

    fun testAMixProjectThatIsNotAnUmbrellaHasNoAppsReported() {
        val root = mixRoot("apps/alpha/lib", project = "[app: :hub]")
        VfsTestUtil.createFile(root, "apps/alpha/mix.exs", "")

        assertEquals(emptyList<String>(), reported())
    }

    /**
     * The content root of a new Elixir module `hub`, a Mix project whose `project/0` returns [project], holding the
     * folders [folders], none marked.
     */
    private fun mixRoot(vararg folders: String, project: String = "[app: :hub]") =
        getOrCreateProjectBaseDir().let { base ->
            VfsTestUtil.createFile(base, "hub/mix.exs", mixExsReturning(project))
            for (folder in folders) VfsTestUtil.createDir(base, "hub/$folder")
            base.findChild("hub")!!.also { PsiTestUtil.addContentRoot(elixirModule("hub"), it) }
        }

    /** The folders [detectFolderMarkIssues] reports for `hub`, by their paths. */
    private fun reported(): List<String> =
        readOnPooledThread { detectFolderMarkIssues(project) }.filter { it.moduleName == "hub" }.map { it.folderRelativePath }.sorted()
}
