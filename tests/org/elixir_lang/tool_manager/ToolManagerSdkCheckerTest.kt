package org.elixir_lang.tool_manager

import com.intellij.openapi.application.ApplicationManager
import com.intellij.testFramework.registerOrReplaceServiceInstance
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.jps.shared.tool_manager.ToolManagerSettingsState
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.sdk.SdkHomeHolds
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.keepToolManagerSettings
import org.elixir_lang.sdk.installationKey
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.WslCompatService
import org.elixir_lang.trust.untrustUntil
import org.elixir_lang.trust.untrusted
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.CopyOnWriteArrayList

/** Unit tests for [ToolManagerSdkChecker]. */
class ToolManagerSdkCheckerTest : PlatformTestCase() {

    private lateinit var checker: ToolManagerSdkChecker

    override fun setUp() {
        super.setUp()
        keepToolManagerSettings(project, testRootDisposable)
        checker = ToolManagerSdkChecker(project)
    }

    fun testDriftIsCheckedOnlyAgainstTheChosenToolManager() {
        val b = FakeToolManager("b")
        val a = FakeToolManager("a")
        FakeToolManager.install(testRootDisposable, b, a)
        val contentRoot = Paths.get("/project")
        a.answer = { a.success(elixirEntry("1.18.4", "/a/installs/elixir/1.18.4"), null) }
        b.answer = { b.success(elixirEntry("1.17.3", "/b/installs/elixir/1.17.3"), null) }
        ToolManagerSettings.adopt(project, ToolManagerOptIns(b.name, environment = false))
        ToolManagerSettings.adopt(project, ToolManagerOptIns(a.name, environment = false))

        val results = checker.resolveVersions(listOf(contentRoot)).chosenAnswers
        val (issues, _) = detect(
            moduleData("app", elixirHome = "/a/installs/elixir/1.18.4", elixirVersion = "1.18.4", contentRoot = contentRoot),
            results = results,
        )

        assertEquals(emptyList<Path>(), b.asked)
        assertTrue(contentRoot in a.asked)
        assertEquals(emptyList<ModuleSdkIssue>(), issues)
    }

    fun testAnUntrustedProjectIsNotScanned() {
        val a = FakeToolManager("a").install(testRootDisposable)
        a.pins("/a/installs/elixir/1.18.4", null)
        ToolManagerSettings.adopt(project, ToolManagerOptIns(a.name, environment = false))

        val root = Paths.get("/project")

        val scan = untrusted(project) { checker.resolveVersions(listOf(root)) }

        assertEquals(emptyList<Path>(), a.asked)
        assertEquals(ToolManagerScan(ToolManagerUse.Untrusted, mapOf(root to emptyList())), scan)
    }

    fun testUntrustingTheProjectDuringAScanAsksNothingAboutTheNextRoot() {
        val a = FakeToolManager("a").install(testRootDisposable)
        ToolManagerSettings.adopt(project, ToolManagerOptIns(a.name, environment = false))
        val first = Paths.get("/first")
        a.answer = { root -> null.also { if (root == first) untrustUntil(project, testRootDisposable) } }

        checker.resolveVersions(listOf(first, Paths.get("/second")))

        assertEquals(listOf(first), a.asked)
    }

    fun testAnUndecidedScanAsksEachToolManagerAndConfiguresNothing() {
        val a = FakeToolManager("a")
        val b = FakeToolManager("b")
        FakeToolManager.install(testRootDisposable, a, b)
        val pinsOfA = a.success(elixirEntry("1.18.4", "/a/installs/elixir/1.18.4"), null)
        val pinsOfB = b.success(elixirEntry("1.17.3", "/b/installs/elixir/1.17.3"), null)
        a.answer = { pinsOfA }
        b.answer = { pinsOfB }
        ToolManagerSettings.getInstance(project).loadState(ToolManagerSettingsState())
        val root = Paths.get("/project")

        val scan = checker.resolveVersions(listOf(root))

        assertEquals(ToolManagerScan(ToolManagerUse.Undecided, mapOf(root to listOf(pinsOfA, pinsOfB))), scan)
        assertEquals(emptyMap<Path, ToolManagerResult?>(), scan.chosenAnswers)
    }

    fun testAStoredCanonicalHomeIsNotReadFromDiskAgain() {
        val stored = "/mise/installs/elixir/1.18.4"
        val unread = "/mise/installs/elixir/1.20.5"
        val canonicalized = canonicalizing { it }
        store(stored, stored)
        val contentRoot = Paths.get("/project")

        val paths = onPooledThread {
            checker.canonicalPaths(
                listOf(moduleData("app", elixirHome = stored, contentRoot = contentRoot)),
                mapOf(contentRoot to success(versions(elixir = elixirEntry("1.20.5", unread)))),
            )
        }

        assertEquals(listOf(unread), canonicalized)
        assertEquals(mapOf(stored to installationKey(stored), unread to unread), paths)
    }

    fun testAnInstallPathThatIsASymlinkMovedSinceItWasReadIsAMismatch() {
        val paths = symlinkMovedFrom1183To1184()

        assertEquals(listOf("app"), mismatched(sdkHome = paths.old, installPath = paths.symlink))
    }

    fun testAnSdkHomeThatIsASymlinkMovedSinceItWasReadIsNoMismatch() {
        val paths = symlinkMovedFrom1183To1184()
        SdkHomeHolds.getInstance().hold(testRootDisposable, listOf(paths.symlink))

        assertEquals(emptyList<String>(), mismatched(sdkHome = paths.symlink, installPath = paths.new))
    }

    private class MovedSymlink(val symlink: String, val old: String, val new: String)

    /** A symlink the store read as Elixir 1.18.3's install, and that leads to 1.18.4's now. */
    private fun symlinkMovedFrom1183To1184(): MovedSymlink {
        val paths = MovedSymlink("/mise/installs/elixir/1.18", "/mise/installs/elixir/1.18.3", "/mise/installs/elixir/1.18.4")
        canonicalizing { if (it == paths.symlink) paths.new else it }
        store(paths.symlink, paths.old)
        return paths
    }

    /** The modules told their SDK, at [sdkHome], is not the tool manager's, at [installPath]. */
    private fun mismatched(sdkHome: String, installPath: String): List<String> {
        val contentRoot = Paths.get("/project")
        val module = moduleData("app", elixirHome = sdkHome, elixirVersion = "1.18.4", contentRoot = contentRoot)
        val results = mapOf(contentRoot to success(versions(elixir = elixirEntry("1.18.4", installPath))))
        val paths = onPooledThread { checker.canonicalPaths(listOf(module), results) }
        return checker.detectMismatchIssues(listOf(module), results, paths).first.map { it.moduleName }
    }

    /** Resolves each path as [canonical] says. @return the paths resolved. */
    private fun canonicalizing(canonical: (String) -> String): List<String> {
        val canonicalized = CopyOnWriteArrayList<String>()
        ApplicationManager.getApplication().registerOrReplaceServiceInstance(
            WslCompatService::class.java,
            object : WslCompatService by MockWslCompatService() {
                override fun canonicalizePath(path: String): String = canonical(path).also { canonicalized += path }
            },
            testRootDisposable,
        )
        return canonicalized
    }

    /** Stores that [configured] was read as [canonical]. */
    private fun store(configured: String, canonical: String) =
        SdkVersionsStore.getInstance().record(canonical, configured, null, null)

    // -------------------------------------------------------------------------
    // Test-local helpers
    // -------------------------------------------------------------------------

    private fun elixirEntry(
        version: String,
        installPath: String,
        installed: Boolean = true,
    ) = ToolEntry(version, installPath, installed)

    private fun erlangEntry(
        version: String,
        installPath: String = "/mise/installs/erlang/$version",
        installed: Boolean = true,
    ) = ToolEntry(version, installPath, installed)

    private fun moduleData(
        moduleName: String,
        elixirHome: String? = null,
        elixirVersion: String? = null,
        erlangHome: String? = null,
        erlangVersion: String? = null,
        contentRoot: Path? = Paths.get("/project"),
    ) = ToolManagerSdkChecker.ModuleCheckData(
        moduleName = moduleName,
        elixirSdkHomePath = elixirHome,
        elixirSdkVersion = elixirVersion,
        erlangSdkHomePath = erlangHome,
        erlangSdkVersion = erlangVersion,
        contentRoot = contentRoot,
    )

    fun testAnSdkWithNoRecordedVersionStillNamesBothPaths() {
        val contentRoot = Paths.get("/project")
        val data = moduleData(
            moduleName = "app",
            elixirHome = "/home/user/.elixir/1.20.5",
            // Not recorded yet.
            elixirVersion = null,
            contentRoot = contentRoot,
        )

        val (issues, tables) = checker.detectMismatchIssues(
            listOf(data),
            mapOf(contentRoot to success(versions(elixir = elixirEntry("1.20.5", "/mise/installs/elixir/1.20.5-otp-28")))),
            emptyMap(),
        )

        assertEquals(1, issues.size)
        assertTrue(
            "the issue must name both paths; got '${issues.single().issue}'",
            issues.single().issue.contains("/home/user/.elixir/1.20.5") &&
                issues.single().issue.contains("/mise/installs/elixir/1.20.5-otp-28"),
        )
        assertNull("the table shows no version it hasn't read", tables.values.single().rows.single().configuredVersion)
    }

    private fun success(versions: ToolManagerVersions): ToolManagerResult.Success =
        ToolManagerResult.Success(versions)

    private fun error(
        description: String = "an error",
        toolManagerName: String = "mise",
    ): ToolManagerResult.Error = ToolManagerResult.Error(toolManagerName, description)

    private fun detect(
        vararg moduleCheckData: ToolManagerSdkChecker.ModuleCheckData,
        results: Map<Path, ToolManagerResult?>,
        canonicalPathByPath: Map<String, String> = emptyMap(),
    ) = checker.detectMismatchIssues(moduleCheckData.toList(), results, canonicalPathByPath)

    // -------------------------------------------------------------------------
    // collectErrors
    // -------------------------------------------------------------------------

    fun testCollectErrors_emptyInput_returnsEmpty() {
        assertTrue(checker.collectErrors(emptyMap()).isEmpty())
    }

    fun testCollectErrors_onlySuccessAndNull_returnsEmpty() {
        val roots = mapOf<Path, ToolManagerResult?>(
            Paths.get("/a") to success(versions()),
            Paths.get("/b") to null,
        )
        assertTrue(checker.collectErrors(roots).isEmpty())
    }

    fun testCollectErrors_mixedResults_returnsOnlyErrors() {
        val roots = mapOf<Path, ToolManagerResult?>(
            Paths.get("/a") to error("err1"),
            Paths.get("/b") to success(versions()),
            Paths.get("/c") to null,
            Paths.get("/d") to error("err2"),
        )
        val errors = checker.collectErrors(roots)
        assertEquals(2, errors.size)
        assertTrue(errors.any { it.description == "err1" })
        assertTrue(errors.any { it.description == "err2" })
    }

    fun testCollectErrors_deduplicatesByDescription() {
        val roots = mapOf<Path, ToolManagerResult?>(
            Paths.get("/a") to error("same error"),
            Paths.get("/b") to error("same error"),  // duplicate
            Paths.get("/c") to error("different error"),
        )
        val errors = checker.collectErrors(roots)
        assertEquals(2, errors.size)
        assertEquals(1, errors.count { it.description == "same error" })
        assertEquals(1, errors.count { it.description == "different error" })
    }

    // -------------------------------------------------------------------------
    // buildAssignments
    // -------------------------------------------------------------------------

    fun testBuildAssignments_elixirInstalled_included() {
        val path = Paths.get("/project")
        val v = versions(elixir = elixirEntry("1.17.3", "/elixir-1.17", installed = true))
        val assignments = checker.buildAssignments(
            listOf(moduleData("mod", contentRoot = path)),
            mapOf(path to success(v)),
        )
        assertEquals(1, assignments.size)
        assertNotNull(assignments["mod"])
    }

    fun testBuildAssignments_elixirNotInstalled_excluded() {
        val path = Paths.get("/project")
        val v = versions(elixir = elixirEntry("1.17.3", "/elixir-1.17", installed = false))
        assertTrue(
            checker.buildAssignments(
                listOf(moduleData("mod", contentRoot = path)),
                mapOf(path to success(v)),
            ).isEmpty()
        )
    }

    fun testBuildAssignments_pinnedErlangNotInstalled_excluded() {
        val path = Paths.get("/project")
        val v = versions(
            elixir = elixirEntry("1.19.5-otp-28", "/elixir-1.19.5-otp-28"),
            erlang = erlangEntry("28.1.2", installed = false),
        )
        assertTrue(
            "configuring now would register the Elixir SDK with no Erlang; mise install comes first",
            checker.buildAssignments(listOf(moduleData("mod", contentRoot = path)), mapOf(path to success(v))).isEmpty(),
        )
    }

    fun testBuildAssignments_pinnedErlangInstalled_included() {
        val path = Paths.get("/project")
        val v = versions(
            elixir = elixirEntry("1.19.5-otp-28", "/elixir-1.19.5-otp-28"),
            erlang = erlangEntry("28.1.2"),
        )
        assertEquals(
            setOf("mod"),
            checker.buildAssignments(listOf(moduleData("mod", contentRoot = path)), mapOf(path to success(v))).keys,
        )
    }

    fun testBuildAssignments_noElixirEntry_excluded() {
        val path = Paths.get("/project")
        val v = versions(elixir = null, erlang = erlangEntry("27.3"))
        assertTrue(
            checker.buildAssignments(
                listOf(moduleData("mod", contentRoot = path)),
                mapOf(path to success(v)),
            ).isEmpty()
        )
    }

    fun testBuildAssignments_errorResult_excluded() {
        val path = Paths.get("/project")
        assertTrue(
            checker.buildAssignments(
                listOf(moduleData("mod", contentRoot = path)),
                mapOf(path to error()),
            ).isEmpty()
        )
    }

    fun testBuildAssignments_nullResult_excluded() {
        val path = Paths.get("/project")
        assertTrue(
            checker.buildAssignments(
                listOf(moduleData("mod", contentRoot = path)),
                mapOf(path to null),
            ).isEmpty()
        )
    }

    fun testBuildAssignments_nullContentRoot_excluded() {
        assertTrue(
            checker.buildAssignments(
                listOf(moduleData("mod", contentRoot = null)),
                emptyMap(),
            ).isEmpty()
        )
    }

    fun testBuildAssignments_preservesInsertionOrder() {
        val pathA = Paths.get("/a")
        val pathB = Paths.get("/b")
        val pathC = Paths.get("/c")
        val installed = { versions(elixir = elixirEntry("1.17", "/elixir", installed = true)) }
        val assignments = checker.buildAssignments(
            listOf(
                moduleData("alpha", contentRoot = pathA),
                moduleData("beta",  contentRoot = pathB),
                moduleData("gamma", contentRoot = pathC),
            ),
            mapOf(
                pathA to success(installed()),
                pathB to success(installed()),
                pathC to success(installed()),
            ),
        )
        assertEquals(listOf("alpha", "beta", "gamma"), assignments.keys.toList())
    }

    // -------------------------------------------------------------------------
    // detectMismatchIssues - Elixir, matched by install path
    // -------------------------------------------------------------------------

    fun testDetectMismatch_sameElixirVersionBuiltForAnotherOtp_isAMismatch() {
        val path = Paths.get("/project")
        val (issues, tables) = detect(
            moduleData(
                "myModule",
                elixirHome = "/mise/installs/elixir/1.20.5-otp-27",
                elixirVersion = "1.20.5-otp-27",
                contentRoot = path,
            ),
            results = mapOf(
                path to success(versions(elixir = elixirEntry("1.20.5-otp-28", "/mise/installs/elixir/1.20.5-otp-28")))
            ),
        )

        assertEquals(1, issues.size)
        assertEquals("myModule", issues[0].moduleName)
        val row = tables["myModule"]!!.rows.single()
        assertEquals("Elixir", row.label)
        assertTrue("Row marked as mismatch", row.isMismatch)
        assertEquals("1.20.5-otp-27", row.configuredVersion)
        assertEquals("1.20.5-otp-28", row.toolManagerVersion)
    }

    fun testDetectMismatch_sameVersionStringAtAnotherPath_issueNamesBothPaths() {
        val path = Paths.get("/project")
        val (issues, _) = detect(
            moduleData(
                "mod",
                elixirHome = "/usr/local/elixir",
                elixirVersion = "1.20.5-otp-28",
                erlangHome = "/usr/local/erlang",
                erlangVersion = "28.0",
                contentRoot = path,
            ),
            results = mapOf(
                path to success(versions(
                    elixir = elixirEntry("1.20.5-otp-28", "/mise/installs/elixir/1.20.5-otp-28"),
                    erlang = erlangEntry("28.0"),
                ))
            ),
        )

        assertEquals(2, issues.size)
        for ((issue, paths) in issues.zip(listOf(
            listOf("/usr/local/elixir", "/mise/installs/elixir/1.20.5-otp-28"),
            listOf("/usr/local/erlang", "/mise/installs/erlang/28.0"),
        ))) {
            paths.forEach { assertTrue("'${issue.issue}' must name $it", issue.issue.contains(it)) }
        }
    }

    fun testDetectMismatch_versionNotInstalled_issueSaysSo() {
        val path = Paths.get("/project")
        val (issues, _) = detect(
            moduleData(
                "mod",
                elixirHome = "/usr/local/elixir",
                elixirVersion = "1.20.5",
                erlangHome = "/usr/local/erlang",
                erlangVersion = "28.0",
                contentRoot = path,
            ),
            results = mapOf(
                path to success(versions(
                    elixir = elixirEntry("1.21.0", "/mise/installs/elixir/1.21.0", installed = false),
                    erlang = ToolEntry("29.0", "/mise/installs/erlang/29.0", installed = false),
                ))
            ),
        )

        assertEquals(2, issues.size)
        issues.forEach { assertTrue("'${it.issue}' must say the version is not installed", it.issue.contains("not installed")) }
    }

    fun testDetectMismatch_versionNotInstalled_issueTellsTheUserToInstallItInTheContentRoot() {
        val path = Paths.get("/project")
        val (issues, _) = detect(
            moduleData(
                "mod",
                elixirHome = "/usr/local/elixir",
                elixirVersion = "1.20.5",
                contentRoot = path,
            ),
            results = mapOf(
                path to success(versions(
                    elixir = elixirEntry("1.21.0", "/mise/installs/elixir/1.21.0", installed = false),
                ))
            ),
        )

        val issue = issues.single().issue
        assertTrue("'$issue' must name the command that fixes it", issue.contains("mise install"))
        assertTrue("'$issue' must name the directory to run it in", issue.contains("/project"))
    }

    fun testDetectMismatch_versionNotInstalled_rowSaysSoSoTheTableCanShowIt() {
        val path = Paths.get("/project")
        val (_, tables) = detect(
            moduleData(
                "mod",
                elixirHome = "/usr/local/elixir",
                elixirVersion = "1.20.5",
                contentRoot = path,
            ),
            results = mapOf(
                path to success(versions(
                    elixir = elixirEntry("1.21.0", "/mise/installs/elixir/1.21.0", installed = false),
                ))
            ),
        )

        assertFalse(
            "a single module renders the table and never the issue text, so the row carries the state",
            tables["mod"]!!.rows.single().isInstalled,
        )
    }

    fun testDetectMismatch_installedVersionAtAnotherPath_rowIsStillInstalled() {
        val path = Paths.get("/project")
        val (_, tables) = detect(
            moduleData(
                "mod",
                elixirHome = "/usr/local/elixir",
                elixirVersion = "1.20.5",
                contentRoot = path,
            ),
            results = mapOf(
                path to success(versions(
                    elixir = elixirEntry("1.21.0", "/mise/installs/elixir/1.21.0", installed = true),
                ))
            ),
        )

        assertTrue(
            "a mismatch at a different path is not a missing installation",
            tables["mod"]!!.rows.single().isInstalled,
        )
    }

    fun testDetectMismatch_elixirHomeIsTheInstallPath_noIssueNoTable() {
        val path = Paths.get("/project")
        val installPath = "/mise/installs/elixir/1.17.3-otp-27"
        val (issues, tables) = detect(
            moduleData("mod", elixirHome = installPath, elixirVersion = "1.17.3-otp-27", contentRoot = path),
            results = mapOf(path to success(versions(elixir = elixirEntry("1.17.3-otp-27", installPath)))),
        )

        assertTrue("No issues when the SDK home is the install path", issues.isEmpty())
        assertTrue("No table when the SDK home is the install path", tables.isEmpty())
    }

    fun testDetectMismatch_pathsDifferingOnlyInSeparators_match() {
        val path = Paths.get("/project")
        val (issues, tables) = detect(
            moduleData("mod", elixirHome = "C:\\mise\\installs\\elixir\\1.17.3", contentRoot = path),
            results = mapOf(path to success(versions(elixir = elixirEntry("1.17.3", "C:/mise/installs/elixir/1.17.3")))),
        )

        assertTrue(issues.isEmpty())
        assertTrue(tables.isEmpty())
    }

    fun testDetectMismatch_canonicalInstallPathMatchingTheHome_noIssue() {
        val path = Paths.get("/project")
        val (issues, _) = detect(
            moduleData("mod", elixirHome = "/real/elixir/1.17.3-otp-27", contentRoot = path),
            results = mapOf(path to success(versions(elixir = elixirEntry("1.17.3-otp-27", "/link/elixir/1.17.3-otp-27")))),
            canonicalPathByPath = mapOf("/link/elixir/1.17.3-otp-27" to "/real/elixir/1.17.3-otp-27"),
        )

        assertTrue(issues.isEmpty())
    }

    fun testDetectMismatch_canonicalSdkHomeMatchingTheInstallPath_noIssue() {
        // An SDK whose home was picked through a symlink, such as mise's installs/elixir/1.18.
        val path = Paths.get("/project")
        val (issues, _) = detect(
            moduleData("mod", elixirHome = "/link/elixir/1.18", contentRoot = path),
            results = mapOf(path to success(versions(elixir = elixirEntry("1.18.4-otp-27", "/real/elixir/1.18.4-otp-27")))),
            canonicalPathByPath = mapOf("/link/elixir/1.18" to "/real/elixir/1.18.4-otp-27"),
        )

        assertTrue("issues: $issues", issues.isEmpty())
    }

    fun testDetectMismatch_noConfiguredElixirSdk_noIssue() {
        val path = Paths.get("/project")
        val (issues, tables) = detect(
            moduleData("mod", elixirHome = null, contentRoot = path),
            results = mapOf(path to success(versions(elixir = elixirEntry("1.17.3", "/mise/installs/elixir/1.17.3")))),
        )

        assertTrue("No issue when no SDK is configured and the pinned version is installed", issues.isEmpty())
        assertTrue("No table when no issue", tables.isEmpty())
    }

    fun testDetectMismatch_noConfiguredElixirSdkAndThePinnedVersionIsNotInstalled_saysToInstallIt() {
        val path = Paths.get("/project")
        val (issues, tables) = detect(
            moduleData("mod", elixirHome = null, contentRoot = path),
            results = mapOf(
                path to success(versions(
                    elixir = elixirEntry("1.21.0", "/mise/installs/elixir/1.21.0", installed = false),
                ))
            ),
        )

        val issue = issues.single().issue
        assertTrue("'$issue' must name the version that is not installed", issue.contains("1.21.0"))
        assertTrue("'$issue' must name the command that fixes it", issue.contains("mise install"))
        assertFalse("'$issue' must not describe an SDK that is not configured", issue.contains("null"))
        assertTrue("a row compares against a configured version, and there is none", tables.isEmpty())
    }

    // -------------------------------------------------------------------------
    // detectMismatchIssues - Erlang, matched by install path
    // -------------------------------------------------------------------------

    fun testDetectMismatch_pairedErlangHomeIsNotTheInstallPath_isAMismatch() {
        val path = Paths.get("/project")
        val elixirInstall = "/mise/installs/elixir/1.18.4-otp-28"
        val (issues, tables) = detect(
            moduleData(
                "myModule",
                elixirHome = elixirInstall,
                erlangHome = "/mise/installs/erlang/27.3.4",
                erlangVersion = "27.3.4",
                contentRoot = path,
            ),
            results = mapOf(
                path to success(versions(elixir = elixirEntry("1.18.4-otp-28", elixirInstall), erlang = erlangEntry("28.0")))
            ),
        )

        assertEquals(1, issues.size)
        val row = tables["myModule"]!!.rows.single { it.isMismatch }
        assertEquals("Erlang", row.label)
        assertEquals("27.3.4", row.configuredVersion)
        assertEquals("28.0", row.toolManagerVersion)
    }

    fun testDetectMismatch_erlangOfTheSameMajorAtAnotherPath_isAMismatch() {
        val path = Paths.get("/project")
        val (issues, _) = detect(
            moduleData("mod", erlangHome = "/mise/installs/erlang/28.0", erlangVersion = "28.0", contentRoot = path),
            results = mapOf(path to success(versions(erlang = erlangEntry("28.1")))),
        )

        assertEquals(1, issues.size)
    }

    fun testDetectMismatch_pairedErlangHomeIsTheInstallPath_noIssue() {
        val path = Paths.get("/project")
        val (issues, tables) = detect(
            moduleData("mod", erlangHome = "/mise/installs/erlang/27.3.4", contentRoot = path),
            results = mapOf(path to success(versions(erlang = erlangEntry("27.3.4")))),
        )

        assertTrue(issues.isEmpty())
        assertTrue(tables.isEmpty())
    }

    fun testDetectMismatch_noErlangInToolManager_noErlangRow() {
        val path = Paths.get("/project")
        val (_, tables) = detect(
            moduleData(
                "mod",
                elixirHome = "/mise/installs/elixir/1.20.5-otp-27",
                erlangHome = "/mise/installs/erlang/27.3.4",
                contentRoot = path,
            ),
            results = mapOf(
                path to success(versions(elixir = elixirEntry("1.20.5-otp-28", "/mise/installs/elixir/1.20.5-otp-28")))
            ),
        )

        assertEquals(listOf("Elixir"), tables["mod"]!!.rows.map { it.label })
    }

    fun testDetectMismatch_noPairedErlangSdk_noErlangRow() {
        val path = Paths.get("/project")
        val (issues, tables) = detect(
            moduleData("mod", erlangHome = null, contentRoot = path),
            results = mapOf(path to success(versions(erlang = erlangEntry("28.0")))),
        )

        assertTrue(issues.isEmpty())
        assertTrue(tables.isEmpty())
    }

    fun testDetectMismatch_noPairedErlangSdkAndThePinnedVersionIsNotInstalled_saysToInstallIt() {
        val path = Paths.get("/project")
        val (issues, tables) = detect(
            moduleData("mod", erlangHome = null, contentRoot = path),
            results = mapOf(
                path to success(versions(
                    erlang = ToolEntry("29.0", "/mise/installs/erlang/29.0", installed = false),
                ))
            ),
        )

        val issue = issues.single().issue
        assertTrue("'$issue' must name the version that is not installed", issue.contains("29.0"))
        assertTrue("'$issue' must name the command that fixes it", issue.contains("mise install"))
        assertFalse("'$issue' must not describe an SDK that is not configured", issue.contains("null"))
        assertTrue("a row compares against a configured version, and there is none", tables.isEmpty())
    }

    // -------------------------------------------------------------------------
    // detectMismatchIssues - combined and edge cases
    // -------------------------------------------------------------------------

    fun testDetectMismatch_bothElixirAndErlangMismatch_twoIssuesTwoRowTable() {
        val path = Paths.get("/project")
        val (issues, tables) = detect(
            moduleData(
                "myModule",
                elixirHome = "/mise/installs/elixir/1.17.3-otp-26",
                erlangHome = "/mise/installs/erlang/26.2.5",
                contentRoot = path,
            ),
            results = mapOf(
                path to success(versions(
                    elixir = elixirEntry("1.18.0-otp-27", "/mise/installs/elixir/1.18.0-otp-27"),
                    erlang = erlangEntry("27.3.4"),
                ))
            ),
        )

        assertEquals("Two issues for two mismatches", 2, issues.size)
        val rows = tables["myModule"]!!.rows
        assertEquals("Two rows in table (one per tool)", 2, rows.size)
        assertTrue("All rows are mismatches", rows.all { it.isMismatch })
    }

    fun testDetectMismatch_nullContentRoot_moduleSkipped() {
        val (issues, tables) = detect(
            moduleData("mod", elixirHome = "/mise/installs/elixir/1.17.3", contentRoot = null),
            results = emptyMap(),
        )

        assertTrue("Module skipped when contentRoot is null", issues.isEmpty())
        assertTrue(tables.isEmpty())
    }

    fun testDetectMismatch_errorResult_moduleSkipped() {
        val path = Paths.get("/project")
        val (issues, tables) = detect(
            moduleData("mod", elixirHome = "/mise/installs/elixir/1.17.3", contentRoot = path),
            results = mapOf(path to error("config not trusted")),
        )

        assertTrue("Module skipped when result is Error", issues.isEmpty())
        assertTrue(tables.isEmpty())
    }

    fun testDetectMismatch_nullResult_moduleSkipped() {
        val path = Paths.get("/project")
        val (issues, tables) = detect(
            moduleData("mod", elixirHome = "/mise/installs/elixir/1.17.3", contentRoot = path),
            results = mapOf(path to null),
        )

        assertTrue("Module skipped when result is null", issues.isEmpty())
        assertTrue(tables.isEmpty())
    }

    fun testDetectMismatch_tableNameMatchesToolManagerName() {
        val path = Paths.get("/project")
        val (_, tables) = detect(
            moduleData("mod", elixirHome = "/asdf/installs/elixir/1.17.3", contentRoot = path),
            results = mapOf(
                path to success(versions(toolManagerName = "asdf", elixir = elixirEntry("1.18.0", "/asdf/installs/elixir/1.18.0")))
            ),
        )

        assertEquals("asdf", tables["mod"]?.toolManagerName)
    }

    fun testDetectMismatch_multipleModules_independentlyEvaluated() {
        val pathA = Paths.get("/a")
        val pathB = Paths.get("/b")
        val (issues, tables) = detect(
            moduleData("modA", elixirHome = "/mise/installs/elixir/1.17.3", contentRoot = pathA),
            moduleData("modB", elixirHome = "/mise/installs/elixir/1.17.3", contentRoot = pathB),
            results = mapOf(
                pathA to success(versions(elixir = elixirEntry("1.18.0", "/mise/installs/elixir/1.18.0"))),
                pathB to success(versions(elixir = elixirEntry("1.17.3", "/mise/installs/elixir/1.17.3"))),
            ),
        )

        assertEquals("Only module A has a mismatch issue", 1, issues.size)
        assertEquals("modA", issues[0].moduleName)
        assertNotNull("Table for mismatching module A", tables["modA"])
        assertFalse("No table for matching module B", tables.containsKey("modB"))
    }
}

/** Minimal [ToolManagerVersions] backed by plain values (no platform needed). */
internal fun versions(
    toolManagerName: String = "mise",
    elixir: ToolEntry? = null,
    erlang: ToolEntry? = null,
): ToolManagerVersions = PlainVersions(toolManagerName, elixir, erlang)

private data class PlainVersions(
    override val toolManagerName: String,
    override val elixir: ToolEntry?,
    override val erlang: ToolEntry?,
) : ToolManagerVersions
