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
        val drift = detect(
            moduleData("app", elixirHome = "/a/installs/elixir/1.18.4", elixirVersion = "1.18.4", contentRoot = contentRoot),
            results = results,
        )

        assertEquals(emptyList<Path>(), b.asked)
        assertTrue(contentRoot in a.asked)
        assertEquals(emptyMap<String, PinDrift>(), drift)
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
        return checker.detectDrift(listOf(module), results, paths).keys.toList()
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
        otpMatches: Boolean = false,
    ) = ToolManagerSdkChecker.ModuleCheckData(
        moduleName = moduleName,
        elixirSdkHomePath = elixirHome,
        elixirSdkVersion = elixirVersion,
        erlangSdkHomePath = erlangHome,
        erlangSdkVersion = erlangVersion,
        otpMatches = otpMatches,
        contentRoot = contentRoot,
    )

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
    ) = checker.detectDrift(moduleCheckData.toList(), results, canonicalPathByPath)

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
    // detectDrift, matched by install path
    // -------------------------------------------------------------------------

    private val root = Paths.get("/project")
    private val elixir120 = elixirEntry("1.20.5-otp-28", "/mise/installs/elixir/1.20.5-otp-28")

    private fun drift(module: ToolManagerSdkChecker.ModuleCheckData, elixir: ToolEntry? = null, erlang: ToolEntry? = null) =
        detect(module, results = mapOf(root to success(versions(elixir = elixir, erlang = erlang))))

    fun testDriftHoldsBothSides() {
        val erlang28 = erlangEntry("28.0")
        val other = "/mise/installs/elixir/1.20.5-otp-27"

        assertEquals(
            mapOf(
                "app" to PinDrift(
                    "app",
                    versions(elixir = elixir120, erlang = erlang28),
                    root,
                    ModuleSdk(other, "1.20.5-otp-27", isPinned = false),
                    ModuleSdk("/usr/lib/erlang", "27.3.4", isPinned = false),
                    otpMatches = true,
                ),
            ),
            drift(
                moduleData("app", other, "1.20.5-otp-27", "/usr/lib/erlang", "27.3.4", otpMatches = true),
                elixir120,
                erlang28,
            ),
        )
    }

    fun testTheSameVersionAtAnotherPathDrifts() {
        assertEquals(setOf("app"), drift(moduleData("app", "/usr/local/elixir", "1.20.5-otp-28"), elixir120).keys)
        assertEquals("not read yet", setOf("app"), drift(moduleData("app", "/usr/local/elixir"), elixir120).keys)
    }

    fun testTheErlangSdkAloneCanDrift() {
        val drift = drift(moduleData("app", elixir120.installPath, "1.20.5-otp-28", "/usr/lib/erlang", "28.0"), elixir120, erlangEntry("28.1"))

        assertEquals(true, drift.getValue("app").elixir?.isPinned)
        assertEquals(false, drift.getValue("app").erlang?.isPinned)
    }

    fun testTheInstallsPinnedDoNotDrift() {
        val none = emptyMap<String, PinDrift>()
        val app = moduleData("app", elixir120.installPath, "1.20.5-otp-28", "/mise/installs/erlang/28.0", "28.0")

        assertEquals(none, drift(app, elixir120, erlangEntry("28.0")))
        assertEquals("no Erlang pinned", none, drift(app, elixir120))
        assertEquals("nothing pinned", none, drift(app))
    }

    fun testPathsDifferingOnlyInSeparatorsDoNotDrift() {
        assertEquals(
            emptyMap<String, PinDrift>(),
            drift(moduleData("app", "C:\\mise\\installs\\elixir\\1.17.3"), elixirEntry("1.17.3", "C:/mise/installs/elixir/1.17.3")),
        )
    }

    /** Either side can be a symlink, such as mise's `installs/elixir/1.18`. */
    fun testTheCanonicalPathsAreCompared() {
        val link = "/link/elixir/1.20"

        for ((home, installPath) in listOf(link to elixir120.installPath, elixir120.installPath to link)) {
            assertEquals(
                emptyMap<String, PinDrift>(),
                detect(
                    moduleData("app", home),
                    results = mapOf(root to success(versions(elixir = elixirEntry("1.20.5-otp-28", installPath)))),
                    canonicalPathByPath = mapOf(link to elixir120.installPath),
                ),
            )
        }
    }

    fun testAPinNotInstalledIsDriftWithOrWithoutAnSdk() {
        val missing = elixir120.copy(installed = false)
        val missingErlang = erlangEntry("29.0", installed = false)

        assertEquals(setOf("app"), drift(moduleData("app", "/usr/local/elixir"), missing).keys)
        assertEquals(setOf("app"), drift(moduleData("app", elixir120.installPath), elixir120, missingErlang).keys)
        val withNoSdk = drift(moduleData("app"), missing).getValue("app")
        assertNull(withNoSdk.elixir)
        assertNull(withNoSdk.erlang)
    }

    fun testAModuleWithNoSdkWhosePinsAreInstalledDoesNotDrift() {
        assertEquals(emptyMap<String, PinDrift>(), drift(moduleData("app"), elixir120, erlangEntry("28.0")))
    }

    fun testOnlyAModuleWhoseFolderAnsweredPinsIsCompared() {
        val none = emptyMap<String, PinDrift>()
        val app = moduleData("app", "/usr/local/elixir")

        assertEquals("no folder", none, detect(app.copy(contentRoot = null), results = emptyMap()))
        assertEquals("an error", none, detect(app, results = mapOf(root to error("config not trusted"))))
        assertEquals("no answer", none, detect(app, results = mapOf(root to null)))
    }

    fun testEachModuleIsComparedWithItsOwnFoldersPins() {
        val other = Paths.get("/other")
        val drift = detect(
            moduleData("app", "/mise/installs/elixir/1.17.3"),
            moduleData("other", "/mise/installs/elixir/1.17.3", contentRoot = other),
            results = mapOf(
                root to success(versions(elixir = elixir120)),
                other to success(versions(elixir = elixirEntry("1.17.3", "/mise/installs/elixir/1.17.3"))),
            ),
        )

        assertEquals(setOf("app"), drift.keys)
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
