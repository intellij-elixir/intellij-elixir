package org.elixir_lang.tool_manager

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.vfs.toNioPathOrNull
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.isElixirModule
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.ElixirSdkValidation
import org.elixir_lang.sdk.elixir.OtpMatch
import org.elixir_lang.sdk.elixir.knownOrNull
import org.elixir_lang.sdk.elixir.sdk
import org.elixir_lang.sdk.erlang_dependent.elixirAdditionalData
import org.elixir_lang.sdk.installationKey
import org.elixir_lang.sdk.wsl.wslCompat
import java.nio.file.Path

private val LOG = logger<ToolManagerSdkChecker>()

/**
 * Handles the tool-manager side of the SDK notification scan:
 * collecting module data, resolving versions from the project's tool managers, and detecting
 * SDKs that are not the tool manager's installs.
 *
 * @param project       The project this checker operates on.
 */
internal class ToolManagerSdkChecker(private val project: Project) {

    // -------------------------------------------------------------------------
    // Public data types
    // -------------------------------------------------------------------------

    /**
     * Per-module snapshot of the SDKs to compare against the tool manager's installs.  Collected inside a read
     * action.
     */
    data class ModuleCheckData(
        val moduleName: String,
        val elixirSdkHomePath: String?,
        /** The recorded Elixir version, compared with and shown beside the tool manager's; null until it has been recorded. */
        val elixirSdkVersion: String?,
        /** Home of the Internal Erlang SDK paired with the module's Elixir SDK (if any). */
        val erlangSdkHomePath: String?,
        /** The recorded OTP version, compared with and shown beside the tool manager's; null until it has been recorded. */
        val erlangSdkVersion: String?,
        /** Whether the Elixir SDK is known to be built for the OTP release of the paired Erlang SDK. */
        val otpMatches: Boolean,
        /** First content root of the module; used as the working directory for tool-manager queries. */
        val contentRoot: Path?,
    )

    // -------------------------------------------------------------------------
    // Phase 1 - model data (call inside readAction)
    // -------------------------------------------------------------------------

    /**
     * Collects the first content root path for every Elixir module in the project.
     *
     * Lighter than [collectModuleCheckData] - only returns paths, no SDK lookups.
     * Used by [ToolManagerSdkCheckerService] to determine which roots to pass to tool managers.
     * Must be called inside a `readAction { }` block.
     */
    @RequiresReadLock
    fun collectContentRoots(): List<Path> =
        ModuleManager.getInstance(project).modules
            .filter { it.isElixirModule() }
            .mapNotNull { it.toolManagerFolder }
            .distinct()

    /**
     * Collects per-module data needed by the tool-manager scan.
     * Must be called inside a `readAction { }` block.
     */
    @RequiresReadLock
    fun collectModuleCheckData(): List<ModuleCheckData> {
        val store = SdkVersionsStore.getInstance()

        return ModuleManager.getInstance(project).modules
            .filter { it.isElixirModule() }
            .map { module ->
                val elixirSdk = ElixirSdkLookup.resolve(module).sdk
                val elixirData = elixirSdk?.elixirAdditionalData
                val erlangSdk = elixirData?.getErlangSdk()
                val elixirHome = elixirSdk?.homePath
                val erlangHome = erlangSdk?.homePath
                val contentRoot = module.toolManagerFolder
                LOG.trace("collectModuleCheckData: module='${module.name}' elixirSdk='${elixirSdk?.name}' contentRoot=$contentRoot")
                ModuleCheckData(
                    moduleName = module.name,
                    elixirSdkHomePath = elixirHome,
                    elixirSdkVersion = store.elixirVersions(elixirHome)
                        ?.let { versions -> versions.elixirOtpMajor.knownOrNull?.let { "${versions.elixirVersion}-otp-$it" } ?: versions.elixirVersion },
                    erlangSdkHomePath = erlangHome,
                    erlangSdkVersion = store.otpVersion(erlangHome),
                    otpMatches = elixirHome != null && erlangHome != null &&
                        ElixirSdkValidation.otpMatch(elixirHome, erlangHome) == OtpMatch.Match,
                    contentRoot = contentRoot,
                )
            }
    }

    // -------------------------------------------------------------------------
    // Phase 2 - IO (call inside Dispatchers.IO, outside read lock)
    // -------------------------------------------------------------------------

    /**
     * Queries the project's tool managers for each path in [contentRoots]: the chosen one, or, before a choice, each.
     *
     * A [ToolManagerResult.Error] result is returned as-is (not skipped) so that
     * callers can surface the error to the user rather than silently treating the manager
     * as absent.
     *
     * Must NOT be called on the EDT or under a read lock - tool managers may spawn subprocesses.
     */
    fun resolveVersions(contentRoots: List<Path>): ToolManagerScan {
        val use = ToolManagerUse.of(project)
        return ToolManagerScan(use, resolveEach({ ToolManagerUse.of(project).pinReaders }, contentRoots))
    }

    /**
     * Resolves symlinks in the module SDK homes and the install paths the results name: an SDK home picked through a
     * symlink, such as mise's `installs/elixir/1.18`, is still the install it points at. A home the store read
     * as no symlink isn't resolved again; a symlink may lead elsewhere since it was read.
     *
     * Must be called on a background thread outside any read lock.
     */
    @RequiresBackgroundThread
    fun canonicalPaths(
        moduleCheckData: List<ModuleCheckData>,
        toolManagerResultsByRoot: Map<Path, ToolManagerResult?>,
    ): Map<String, String> {
        ThreadingAssertions.assertBackgroundThread()
        val sdkHomes = moduleCheckData.flatMap { listOfNotNull(it.elixirSdkHomePath, it.erlangSdkHomePath) }
        val installPaths = toolManagerResultsByRoot.values
            .filterIsInstance<ToolManagerResult.Success>()
            .flatMap { listOfNotNull(it.versions.elixir?.installPath, it.versions.erlang?.installPath) }
        val store = SdkVersionsStore.getInstance()
        return (sdkHomes + installPaths).distinct().associateWith { home ->
            store.storedCanonicalHome(home)?.takeIf { it == installationKey(home) } ?: wslCompat.canonicalizePath(home)
        }
    }

    /**
     * Extracts all [ToolManagerResult.Error] entries from [toolManagerResultsByRoot].
     */
    fun collectErrors(
        toolManagerResultsByRoot: Map<Path, ToolManagerResult?>,
    ): List<ToolManagerResult.Error> =
        toolManagerResultsByRoot.values
            .filterIsInstance<ToolManagerResult.Error>()
            .distinctBy { it.description }

    // -------------------------------------------------------------------------
    // Phase 3 - pure analysis (no I/O)
    // -------------------------------------------------------------------------

    /**
     * The modules whose SDKs are not the tool manager's installs, or whose pins aren't installed, by name.
     *
     * Compares install paths: two builds of one Elixir version for different OTP releases share an
     * `elixir.app` version but not an install path.
     *
     * Only [ToolManagerResult.Success] entries in [toolManagerResultsByRoot] are examined;
     * [ToolManagerResult.Error] entries are skipped (they carry no install paths).
     *
     * @param moduleCheckData                    Collected in Phase 1.
     * @param toolManagerResultsByRoot           Collected in Phase 2.
     * @param canonicalPathByPath                From [canonicalPaths]; an absent path is compared as is.
     */
    fun detectDrift(
        moduleCheckData: List<ModuleCheckData>,
        toolManagerResultsByRoot: Map<Path, ToolManagerResult?>,
        canonicalPathByPath: Map<String, String>,
    ): Map<String, PinDrift> {
        fun isInstalledAt(sdkHomePath: String, entry: ToolEntry): Boolean =
            wslCompat.pathsEqualWslAware(
                canonicalPathByPath[sdkHomePath] ?: sdkHomePath,
                canonicalPathByPath[entry.installPath] ?: entry.installPath,
            )

        fun moduleSdk(home: String?, version: String?, pin: ToolEntry?): ModuleSdk? =
            home?.let { ModuleSdk(it, version, isPinned = pin == null || isInstalledAt(it, pin)) }

        return moduleCheckData.mapNotNull { data ->
            val folder = data.contentRoot ?: return@mapNotNull null
            val pins = (toolManagerResultsByRoot[folder] as? ToolManagerResult.Success)?.versions ?: return@mapNotNull null
            val drift = PinDrift(
                data.moduleName,
                pins,
                folder,
                moduleSdk(data.elixirSdkHomePath, data.elixirSdkVersion, pins.elixir),
                moduleSdk(data.erlangSdkHomePath, data.erlangSdkVersion, pins.erlang),
                data.otpMatches,
            )
            drift.takeIf { pins.notInstalled != null || it.elixir?.isPinned == false || it.erlang?.isPinned == false }
                ?.also { LOG.info("'${it.module}' isn't on what its tool manager pins: $it") }
        }.associateBy(PinDrift::module)
    }

    /**
     * Builds the map of module name -> [ToolManagerVersions] for every Elixir module whose
     * content root has an *installed* tool-manager Elixir version, and its Erlang installed too if one is pinned.
     *
     * Only [ToolManagerResult.Success] entries are considered; [ToolManagerResult.Error] entries
     * are ignored here.
     *
     * Used to populate the "Configure from <tool manager>" action in notifications.
     */
    fun buildAssignments(
        moduleCheckData: List<ModuleCheckData>,
        toolManagerResultsByRoot: Map<Path, ToolManagerResult?>,
    ): Map<String, ToolManagerVersions> {
        val result = LinkedHashMap<String, ToolManagerVersions>()
        for (data in moduleCheckData) {
            val contentRoot = data.contentRoot ?: continue
            val versions = (toolManagerResultsByRoot[contentRoot] as? ToolManagerResult.Success)?.versions ?: continue
            if (versions.isConfigurable) {
                result[data.moduleName] = versions
            }
        }
        return result
    }
}

/** The folder the tool managers are asked about for this module: its first content root. */
internal val Module.toolManagerFolder: Path?
    @RequiresReadLock get() = ModuleRootManager.getInstance(this).contentRoots.firstOrNull()?.toNioPathOrNull()

/**
 * The first non-null answer of the tool managers [toolManagers] gives, in their order, for each of [contentRoots].
 * [toolManagers] is asked before each root, so a project untrusted partway runs no tool manager for the roots left.
 *
 * Must NOT be called on the EDT or under a read lock - tool managers may spawn subprocesses.
 */
internal fun resolveFirst(toolManagers: () -> List<ElixirToolManager>, contentRoots: List<Path>): Map<Path, ToolManagerResult?> =
    contentRoots.associateWith { contentRoot -> toolManagers().firstNotNullOfOrNull { it.pinsOf(contentRoot) } }

/** As [resolveFirst], but every non-null answer: a root with none has an empty list. */
internal fun resolveEach(toolManagers: () -> List<ElixirToolManager>, contentRoots: List<Path>): Map<Path, List<ToolManagerResult>> =
    contentRoots.associateWith { contentRoot -> toolManagers().mapNotNull { it.pinsOf(contentRoot) } }

private fun ElixirToolManager.pinsOf(contentRoot: Path): ToolManagerResult? {
    LOG.trace("resolveVersions: trying '$name' for $contentRoot")
    return resolveVersions(contentRoot).also { LOG.trace("resolveVersions: '$name' returned $it for $contentRoot") }
}
