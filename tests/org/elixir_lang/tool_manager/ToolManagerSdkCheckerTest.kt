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

    fun testTheMainFolderIsAskedAboutToSayWhereToInstallAVersion() {
        val mise = FakeToolManager().install(testRootDisposable)
        val installed = mise.success(ToolEntry("1.18.4", "/mise/installs/elixir/1.18.4", true), null)
        val missing = mise.success(ToolEntry("1.20.4", "/mise/installs/elixir/1.20.4", false), null)
        val main = Paths.get(project.basePath!!)
        val hub = main.resolve("hub")
        val web = main.resolve("web")
        fun scan(vararg roots: Path): ToolManagerScan {
            mise.asked.clear()
            return checker.resolveVersions(roots.toList())
        }
        ToolManagerSettings.getInstance(project).loadState(ToolManagerSettingsState())

        mise.answer = { missing }
        assertEquals(ToolManagerScan(ToolManagerUse.Undecided, mapOf(hub to listOf(missing), web to listOf(missing)), listOf(missing)), scan(hub, web))
        assertEquals(listOf(hub, web, main), mise.asked)

        assertEquals("with a module on it", listOf(missing), scan(main, web).mainFolder)
        assertEquals("with a module on it", listOf(main, web), mise.asked)

        mise.answer = { root -> missing.takeIf { root != main } }
        assertEquals("no answer for it", emptyList<ToolManagerResult>(), scan(hub).mainFolder)

        mise.answer = { installed }
        assertEquals(emptyList<ToolManagerResult>(), scan(hub, web).mainFolder)
        assertEquals("every version is installed", listOf(hub, web), mise.asked)

        mise.answer = { missing }
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        assertEquals(emptyList<ToolManagerResult>(), scan(hub).mainFolder)
        assertEquals("nothing is offered once mise is chosen", listOf(hub), mise.asked)
    }

    fun testUntrustingTheProjectDuringAScanAsksNothingAboutTheMainFolder() {
        val mise = FakeToolManager().install(testRootDisposable)
        ToolManagerSettings.getInstance(project).loadState(ToolManagerSettingsState())
        val missing = mise.success(ToolEntry("1.20.4", "/mise/installs/elixir/1.20.4", false), null)
        val hub = Paths.get(project.basePath!!, "hub")
        mise.answer = { missing.also { untrustUntil(project, testRootDisposable) } }

        checker.resolveVersions(listOf(hub))

        assertEquals(listOf(hub), mise.asked)
    }

    private val hub = Paths.get("/project/hub")

    /** The answers of a scan of [hub], after [previous]. */
    private fun answersAfter(previous: ToolManagerScan?) = checker.resolveVersions(listOf(hub), previous).answers.getValue(hub)

    /** Mise, chosen or not. */
    private fun mise(chosen: Boolean): FakeToolManager = FakeToolManager().install(testRootDisposable).also { choose(it.takeIf { chosen }) }

    private fun choose(manager: FakeToolManager?) =
        if (manager == null) ToolManagerSettings.getInstance(project).loadState(ToolManagerSettingsState())
        else ToolManagerSettings.adopt(project, ToolManagerOptIns(manager.name, environment = false))

    fun testAFailureKeepsTheFoldersLastAnswer() {
        for (chosen in listOf(true, false)) {
            val mise = mise(chosen)
            for (last in listOf(mise.success(elixirEntry("1.20.4", "/mise/installs/elixir/1.20.4"), null), mise.unreadableConfig(hub.resolve("mise.toml")))) {
                mise.answer = { last }
                val scan = checker.resolveVersions(listOf(hub))
                mise.fails()

                val failed = checker.resolveVersions(listOf(hub), scan)
                assertEquals(listOf(last), failed.answers.getValue(hub))
                assertEquals("a second failure", listOf(last), answersAfter(failed))
            }
        }
    }

    fun testAFailureBeforeAnyAnswerGivesNone() {
        val mise = mise(chosen = true)
        mise.fails()

        val failed = checker.resolveVersions(listOf(hub))
        assertEquals(emptyList<ToolManagerResult>(), failed.answers.getValue(hub))
        assertEquals("nor of another folder", emptyList<ToolManagerResult>(), answersAfter(ToolManagerScan(failed.use, mapOf(root to listOf(mise.offeredPins())))))
    }

    /** Only a tool manager that is asked and fails keeps an answer. */
    fun testNoAnswerIsKeptOfAToolManagerNoLongerAskedOrGone() {
        val mise = FakeToolManager()
        val asdf = FakeToolManager("asdf")
        FakeToolManager.install(testRootDisposable, mise, asdf)
        choose(mise)
        val pins = mise.offeredPins()
        mise.answer = { pins }
        val scan = checker.resolveVersions(listOf(hub))
        assertEquals(listOf(pins), scan.answers.getValue(hub))

        mise.answer = { null }
        assertEquals("mise uninstalled", emptyList<ToolManagerResult>(), answersAfter(scan))

        mise.fails()
        asdf.fails()
        assertEquals("untrusted", emptyList<ToolManagerResult>(), untrusted(project) { answersAfter(scan) })

        choose(asdf)
        assertEquals("another tool manager chosen", emptyList<ToolManagerResult>(), answersAfter(scan))

        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false, enabled = false))
        assertEquals("none chosen", emptyList<ToolManagerResult>(), answersAfter(scan))
    }

    fun testBeforeAChoiceAFailureKeepsThatToolManagersAnswerAlone() {
        val mise = FakeToolManager()
        val asdf = FakeToolManager("asdf")
        FakeToolManager.install(testRootDisposable, mise, asdf)
        choose(null)
        val (mises, asdfs) = listOf(mise, asdf).map { manager -> manager.offeredPins().also { pins -> manager.answer = { pins } } }
        val scan = checker.resolveVersions(listOf(hub))
        assertEquals(listOf(mises, asdfs), scan.answers.getValue(hub))

        mise.fails()
        assertEquals(listOf(mises, asdfs), answersAfter(scan))

        val changed = asdf.success(elixirEntry("1.19.5", "/asdf/installs/elixir/1.19.5"), null)
        asdf.answer = { changed }
        assertEquals(listOf(mises, changed), answersAfter(scan))
    }

    /** "Use mise" configures from the answer it was clicked on, and the scan after it can fail. */
    fun testAFailureOnceChosenKeepsTheAnswerTheChoiceWasMadeOn() {
        val mise = mise(chosen = false)
        val pins = mise.offeredPins()
        mise.answer = { pins }
        val scan = checker.resolveVersions(listOf(hub))

        choose(mise)
        mise.fails()

        assertEquals(mapOf(hub to pins), checker.resolveVersions(listOf(hub), scan).chosenAnswers)
    }

    /** Every version is missing, so the main folder is asked about; it keeps an answer of its own. */
    fun testAFailureKeepsTheMainFoldersAnswer() {
        val mise = mise(chosen = false)
        val missing = mise.success(ToolEntry("1.20.4", "/mise/installs/elixir/1.20.4", false), null)
        mise.answer = { missing }
        val hub = Paths.get(project.basePath!!, "hub")
        val scan = checker.resolveVersions(listOf(hub))
        assertEquals(listOf(missing), scan.mainFolder)
        mise.fails()

        assertEquals(listOf(missing), checker.resolveVersions(listOf(hub), scan).mainFolder)
    }

    /** What the chooser and the wizards ask, which have no answer from before. */
    fun testResolveFirstPassesOverAFailure() {
        val mise = FakeToolManager()
        val asdf = FakeToolManager("asdf")
        val pins = asdf.offeredPins()
        mise.fails()
        asdf.answer = { pins }

        assertEquals(mapOf(hub to pins), resolveFirst({ listOf(mise, asdf) }, listOf(hub)))
        assertEquals(mapOf(hub to null), resolveFirst({ listOf(mise) }, listOf(hub)))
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

    private fun elixirEntry(version: String, installPath: String) = ToolEntry(version, installPath, installed = true)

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

    private fun detect(
        vararg moduleCheckData: ToolManagerSdkChecker.ModuleCheckData,
        results: Map<Path, ToolManagerResult?>,
        canonicalPathByPath: Map<String, String> = emptyMap(),
    ) = checker.detectDrift(moduleCheckData.toList(), results, canonicalPathByPath)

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
        assertEquals("an error", none, detect(app, results = mapOf(root to ToolManagerResult.Error("mise", "config not trusted"))))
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
