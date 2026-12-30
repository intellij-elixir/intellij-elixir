package org.elixir_lang.sdk.choice

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.CheckedDisposable
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.replaceService
import com.intellij.util.ui.EDT
import junit.framework.TestCase.assertEquals
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironmentResolver
import org.elixir_lang.jps.shared.tool_manager.ToolManagerSettingsState
import org.elixir_lang.junit.hold
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.mise.MiseResult
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.tool_manager.BuiltInToolManagers
import org.elixir_lang.tool_manager.ElixirToolManager
import org.elixir_lang.tool_manager.ToolEntry
import org.elixir_lang.tool_manager.ToolManagerAnalysisListener
import org.elixir_lang.tool_manager.ToolManagerAnalysisResult
import org.elixir_lang.tool_manager.ToolManagerEnvironments
import org.elixir_lang.tool_manager.ToolManagerRefreshTrigger
import org.elixir_lang.tool_manager.ToolManagerResult
import org.elixir_lang.tool_manager.ToolManagerScan
import org.elixir_lang.tool_manager.ToolManagerScanListener
import org.elixir_lang.tool_manager.ToolManagerSdkAnalyser
import org.elixir_lang.tool_manager.ToolManagerSdkCheckerService
import org.elixir_lang.tool_manager.ToolManagerSettings
import org.elixir_lang.tool_manager.ToolManagerVersions
import org.elixir_lang.tool_manager.UntrustedConfig
import org.elixir_lang.tool_manager.mise.MiseToolManager
import org.elixir_lang.tool_manager.versions
import java.nio.file.Path
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** A tool manager whose answer per folder is [answer], recording what it was asked and where from. */
internal class FakeToolManager(
    override val name: String = MiseToolManager.NAME,
    override val displayName: String = "mise",
) : ElixirToolManager {

    @Volatile
    var answer: (Path) -> ToolManagerResult? = { null }

    /** Whether `isInstalled` finds [executable]: the running JVM's own, or a name on no `PATH`. */
    @Volatile
    var installed: Boolean = true

    override val executable: String get() = if (installed) FOUND else MISSING
    val asked: MutableList<Path> = Collections.synchronizedList(mutableListOf())
    private val badThreads = mutableListOf<String>()

    override fun resolveVersions(contentRoot: Path): ToolManagerResult? {
        noteThread()
        asked.add(contentRoot)
        return answer(contentRoot)
    }

    /** Each config [trust] was run on, with the folder it ran in. */
    val trusted: MutableList<Pair<Path, String>> = Collections.synchronizedList(mutableListOf())

    /** Why [trust] fails, if it does. */
    @Volatile
    var trustFailure: String? = null

    override fun trust(contentRoot: Path, configFile: String): String? {
        noteThread()
        if (trustFailure == null) trusted.add(contentRoot to configFile)
        return trustFailure
    }

    private fun noteThread() {
        if (EDT.isCurrentThreadEdt() || ApplicationManager.getApplication().holdsReadLock()) {
            synchronized(badThreads) { badThreads.add(Thread.currentThread().name) }
        }
    }

    /** Its refresh trigger's installs and disposals, as [INSTALL] and [DISPOSE], in order. */
    val triggers: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** The cycle its refresh trigger was last installed in. */
    @Volatile
    var cycle: CheckedDisposable? = null

    /** Tells that something its refresh trigger, last installed, watches has changed: it watches nothing itself. */
    @Volatile
    var changed: () -> Unit = {}

    override fun createRefreshTrigger(): ToolManagerRefreshTrigger = ToolManagerRefreshTrigger { _, _, _, cycle, onChangeDetected ->
        this.cycle = cycle
        changed = onChangeDetected
        triggers.add(INSTALL)
        Disposable { triggers.add(DISPOSE) }
    }

    /** Answers that this manager pins the Elixir at [elixirHome], and the Erlang at [erlangHome] unless it is null, in every folder; returns those pins. */
    fun pins(elixirHome: String, erlangHome: String?): ToolManagerVersions {
        val answer = success(elixirHome, erlangHome)
        this.answer = { answer }
        return answer.versions
    }

    /** The pins [ENTRY] names, at installs made for them. */
    fun offeredPins(): ToolManagerResult.Success = success(elixirInstall("1.18.4", "27"), install("27", "27.3.4"))

    /** Answers [offeredPins] in every folder, or only in [onlyIn] when given; returns those pins. */
    fun pinsTheOffer(onlyIn: Path? = null): ToolManagerVersions {
        val offer = offeredPins()
        answer = { offer }
        onlyIn?.let(::answersOnlyIn)
        return offer.versions
    }

    /** Keeps what it answers in [folder], and answers nothing elsewhere. */
    fun answersOnlyIn(folder: Path) {
        val there = answer
        answer = { if (it == folder) there(it) else null }
    }

    /** Answers pins of an installed Elixir and of an Erlang 27.3 that isn't installed; returns those pins. */
    fun pinsAnUninstalledErlang(): ToolManagerVersions {
        val pins = success(ToolEntry("1.18.4-otp-27", elixirInstall("1.18.4", "27"), true), ToolEntry("27.3", fakeHome("erlang/27.3"), false))
        answer = { pins }
        return pins.versions
    }

    /** Answers pins of which no Elixir is installed. */
    fun pinsAnUninstalledElixir() {
        val pins = success(ToolEntry("1.20.4-rc.0-otp-29", fakeHome("elixir/1.20.4-rc.0"), false), ToolEntry("27.3.4", install("27", "27.3.4"), true))
        answer = { pins }
    }

    /** Answers pins of an Elixir and an Erlang, neither of them installed. */
    fun pinsNeitherInstalled() {
        val pins = success(ToolEntry("1.20.4", fakeHome("elixir/1.20.4"), false), ToolEntry("29.0.6", fakeHome("erlang/29.0.6"), false))
        answer = { pins }
    }

    /** Answers pins whose Erlang registers nothing, so they make no SDK; returns their Elixir install. */
    fun pinsWhoseErlangIsGone(): String = elixirInstall("1.18.4", "27").also { pins(it, fakeHome("erlang/gone")) }

    /** Answers [offeredPins] in every folder once the latch this returns is released. */
    fun holdsTheOffer(): CountDownLatch {
        val answer = offeredPins()
        val release = CountDownLatch(1)
        this.answer = {
            release.hold()
            answer
        }
        return release
    }

    /** Answers [pins]' pins everywhere but [folder], which pins another Elixir, as [FOLDER_ENTRY] names it. */
    fun pinsAnotherIn(folder: Path) {
        val erlang = install("27", "27.3.4")
        val there = success(ToolEntry("1.17.3-otp-27", elixirInstall("1.17.3", "27"), true), ToolEntry("27.3.4", erlang, true))
        val elsewhere = success(elixirInstall("1.18.4", "27"), erlang)
        answer = { if (it == folder) there else elsewhere }
    }

    /** Pins of the Elixir at [elixirHome] as [ENTRY] names it, and of the Erlang at [erlangHome] unless it is null. */
    fun success(elixirHome: String, erlangHome: String?): ToolManagerResult.Success =
        success(ToolEntry("1.18.4-otp-27", elixirHome, true), erlangHome?.let { ToolEntry("27.3.4", it, true) })

    fun success(elixir: ToolEntry?, erlang: ToolEntry?): ToolManagerResult.Success =
        ToolManagerResult.Success(versions(toolManagerName = name, elixir = elixir, erlang = erlang))

    /** The error of [config], which mise won't read until it is trusted. */
    fun untrustedConfig(config: Path = Path.of("/project/mise.toml")): ToolManagerResult.Error =
        ToolManagerResult.Error(name, MiseToolManager.untrustedConfigDescription("$config"), UntrustedConfig("$config", config))

    /** The error of [config], found for [folder], which mise can't read past [reason] at [line]. */
    fun unreadableConfig(
        config: Path,
        line: Int? = 2,
        reason: String = "invalid basic string, expected `\"`",
        folder: Path = config.parent,
    ): ToolManagerResult.Error =
        onPooledThread { MiseToolManager.unreadableConfigError(MiseResult.UnreadableConfig("$config", line, reason), folder) }
            .copy(toolManagerName = name)

    /** Answers every folder with a failure that says nothing the user can act on, as a timeout. */
    fun fails() {
        answer = { ToolManagerResult.Failed(name) }
    }

    /** In each folder, refuses its `mise.toml` until it is trusted, then answers [offeredPins]. */
    fun refusesUntilTrusted() {
        val pins = offeredPins()
        answer = { folder ->
            val config = folder.resolve("mise.toml")
            if (trusted.any { it.second == "$config" }) pins else untrustedConfig(config)
        }
    }

    /** Until [disposable] goes, the only built-in tool manager. */
    fun install(disposable: Disposable): FakeToolManager = also { install(disposable, it) }

    fun assertNeverOnTheEdtOrUnderAReadLock() = assertEquals(emptyList<String>(), badThreads)

    companion object {
        /** Until [disposable] goes, the built-in tool managers, in the order given. */
        fun install(disposable: Disposable, vararg managers: ElixirToolManager) {
            ApplicationManager.getApplication()
                .replaceService(BuiltInToolManagers::class.java, BuiltInToolManagers(managers.toList()), disposable)
        }
    }
}

/** An executable that is always there: the JVM running the tests. */
private val FOUND: String = Path.of(System.getProperty("java.home"), "bin", "java").toString()
private const val MISSING = "elixir-plugin-test-tool-manager-on-no-path"

/** What [FakeToolManager.triggers] records. */
internal const val INSTALL = "install"
internal const val DISPOSE = "dispose"

/** The chooser's environment box, for a [FakeToolManager] named mise. */
internal const val ENVIRONMENT = "Use mise's environment for Mix and the build"

/** Until [disposable] goes, the environment of each tool manager that applies one, by name. */
internal fun replaceToolManagerEnvironments(disposable: Disposable, resolvers: Map<String, ToolManagerEnvironmentResolver>) {
    ApplicationManager.getApplication().replaceService(ToolManagerEnvironments::class.java, ToolManagerEnvironments(resolvers), disposable)
}

/** Whether the choice is made, the tool manager chosen, and whether its environment applies. */
internal fun ToolManagerSettingsState.choice(): List<Any?> = listOf(decided, toolManager, environment)

/** [project]'s saved tool manager settings. */
internal fun toolManagerState(project: Project): ToolManagerSettingsState = ToolManagerSettings.getInstance(project).state

/** [project]'s tool manager settings as they are now, which they return to once [disposable] goes. */
internal fun keepToolManagerSettings(project: Project, disposable: Disposable): ToolManagerSettingsState {
    val settings = ToolManagerSettings.getInstance(project)
    val saved = settings.state.copy()
    Disposer.register(disposable) { settings.loadState(saved) }
    return saved
}

/**
 * Starts [project]'s scan service and answers a function, usable until [disposable] goes, that runs an action and waits
 * for the scan after it.
 */
internal fun scanAfter(project: Project, disposable: Disposable): (action: () -> Unit) -> Unit {
    val scans = AtomicInteger()
    project.messageBus.connect(disposable)
        .subscribe(ToolManagerSdkCheckerService.SCAN_TOPIC, ToolManagerScanListener { scans.incrementAndGet() })
    // Tests run no startup activity, which is what starts the service.
    ToolManagerSdkCheckerService.getInstance(project)
    return { action ->
        val before = scans.get()
        action()
        SdkFixtures.waitUntil("a scan") { scans.get() > before }
    }
}

/** Starts [project]'s scan and analysis: tests run no startup activity, which is what starts them. */
internal fun startScanning(project: Project) {
    ToolManagerSdkAnalyser.getInstance(project)
    ToolManagerSdkCheckerService.getInstance(project)
}

/** [project]'s analysis of a scan run now. */
internal fun analysed(project: Project): ToolManagerAnalysisResult {
    val connection = Disposer.newDisposable()
    try {
        val scan = AtomicReference<ToolManagerScan>()
        val analysis = AtomicReference<ToolManagerAnalysisResult>()
        startScanning(project)
        project.messageBus.connect(connection).apply {
            subscribe(ToolManagerSdkCheckerService.SCAN_TOPIC, ToolManagerScanListener { scan.set(it) })
            subscribe(ToolManagerSdkAnalyser.ANALYSIS_TOPIC, ToolManagerAnalysisListener { if (it.isOf(scan.get())) analysis.set(it) })
        }
        ToolManagerSdkCheckerService.getInstance(project).requestScan()
        SdkFixtures.waitUntil("an analysis of a new scan") { analysis.get() != null }
        return analysis.get()
    } finally {
        Disposer.dispose(connection)
    }
}

/** Whether this is [scan]'s analysis: one an older scan began can end after [scan]. */
private fun ToolManagerAnalysisResult.isOf(scan: ToolManagerScan?): Boolean =
    scan != null && use == scan.use && mainFolder == scan.mainFolder && pins.values.flatten().toSet() == scan.answers.values.flatten().toSet()

/** The variables a test's tool manager environment sets, and the line `env` prints for them. */
internal val TOOL_MANAGER_PROBE = mapOf("TOOL_MANAGER_PROBE" to "from-tool-manager")
internal const val TOOL_MANAGER_PROBE_LINE = "TOOL_MANAGER_PROBE=from-tool-manager"
