package org.elixir_lang.mise

import com.google.gson.FieldNamingPolicy
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.execution.process.ProcessOutput
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.runBlockingMaybeCancellable
import com.intellij.util.SystemProperties
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import org.elixir_lang.jps.shared.tool_manager.mise.MiseEnvironment
import org.elixir_lang.mix.stripColor
import org.elixir_lang.sdk.wsl.wslCompat
import org.elixir_lang.tool_manager.UnreadableConfig
import org.elixir_lang.tool_manager.UntrustedConfig
import org.elixir_lang.tool_manager.isOnPath
import org.elixir_lang.util.checkNoReadLock
import org.jetbrains.annotations.VisibleForTesting
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.Paths

private val LOG = logger<Mise>()

/**
 * A single tool entry from `mise ls --json`.
 */
data class MiseToolEntry(
    val version: String,
    val requestedVersion: String,
    val installPath: String,
    val sourceType: String?,
    val sourcePath: String?,
    val installed: Boolean,
    val active: Boolean,
)

/**
 * Resolved mise tool versions for the current project directory.
 */
data class MiseVersions(
    val elixir: MiseToolEntry?,
    val erlang: MiseToolEntry?,
)

/**
 * The result of a [Mise.resolveVersions] call.
 *
 * `null` from [Mise.resolveVersions] means mise is not on PATH.
 * A non-null result is one of:
 * - [Success]          - mise ran successfully and returned version data.
 * - [UntrustedConfig]  - mise exited non-zero because a config file in the project directory has
 *   not been trusted yet.  The user must run `mise trust` in the directory to fix this.
 * - [UnreadableConfig] - mise can't read a config file past a mistake in it, for the reason mise gives, at the line,
 *   from 1, where mise names one.
 * - [Failed]           - mise gave no answer, and named no config file to mend: it timed out, say.
 */
sealed interface MiseResult {
    data class Success(val versions: MiseVersions) : MiseResult
    data class UntrustedConfig(val configFilePath: String) : MiseResult
    data class UnreadableConfig(val configFilePath: String, val line: Int?, val reason: String) : MiseResult
    data object Failed : MiseResult
}

/**
 * Raw Gson model matching the snake_case JSON output of `mise ls --json`.
 * Converted to [MiseToolEntry] after parsing.
 */
private data class RawMiseEntry(
    val version: String?,
    val requestedVersion: String?,
    val installPath: String?,
    val source: RawMiseSource?,
    val installed: Boolean?,
    val active: Boolean?,
)

private data class RawMiseSource(
    val type: String?,
    val path: String?,
)

/** Raw Gson model for one entry from `mise config ls --json`. */
private data class RawMiseConfigEntry(
    val path: String?,
)

/** Raw Gson models for `mise doctor --json`. */
private data class RawMiseDoctorDirs(val state: String?)
private data class RawMiseDoctor(val dirs: RawMiseDoctorDirs?)

/**
 * Integrates with [mise](https://mise.jdx.dev/) to resolve tool versions for the current project.
 *
 * Shells out to `mise ls --current --json` using the module content root as the working directory,
 * which causes mise to apply its normal walk-up resolution rules (.tool-versions, mise.toml, etc.)
 * for that directory.
 *
 * No failure throws: [resolveVersions] says which it was.
 */
object Mise {
    private const val TIMEOUT_MS = 10_000

    /**
     * Invokes `mise ls --current --json` in [workDir] and parses the result.
     *
     * Returns `null` if mise is not on PATH, else what its answer means: see [MiseResult].
     *
     * **Threading**: Must not be called on the EDT or under a read lock. This method spawns
     * a subprocess and blocks for up to [Mise.TIMEOUT_MS]ms. Callers must ensure they are running
     * on a background thread outside of any read lock (e.g. inside `withContext(Dispatchers.IO)`
     * after releasing any read lock).
     */
    @RequiresBackgroundThread
    fun resolveVersions(workDir: Path): MiseResult? {
        // `assertBackgroundThread()` only checks EDT, NOT holdsReadLock - both guards are needed.
        ThreadingAssertions.assertBackgroundThread()
        checkNoReadLock("Mise.resolveVersions()")
        LOG.trace("resolveVersions: invoked for workDir=$workDir")
        val run = try {
            val commandLine = GeneralCommandLine("mise", "ls", "--current", "--json")
                .withWorkDirectory(workDir.toFile())
            LOG.trace("resolveVersions: running '${commandLine.commandLineString}' in $workDir")
            Result.success(CapturingProcessHandler(commandLine).runProcess(TIMEOUT_MS))
        } catch (e: Exception) {
            Result.failure(e)
        }
        run.onSuccess { LOG.trace("resolveVersions: exit=${it.exitCode}, stdout=${it.stdout.take(500)}, stderr.length=${it.stderr.length}") }

        val result = resultOf(run, workDir) { isInstalledFor(workDir) }
        when (result) {
            is MiseResult.Success -> Unit
            is MiseResult.UntrustedConfig -> LOG.warn(
                "mise config not trusted in $workDir: '${result.configFilePath}'. " +
                        "Run `mise trust` in the project directory to allow mise to read it."
            )
            null, is MiseResult.UnreadableConfig, MiseResult.Failed -> LOG.debug(
                "mise ls --current --json failed in $workDir: " +
                        run.fold({ "exit ${it.exitCode}, timed out ${it.isTimeout}, ${it.stderr.take(200)}" }, Throwable::toString)
            )
        }
        LOG.trace("resolveVersions: result=$result")
        return result
    }

    /** Whether mise, which didn't start in [workDir], is there to start. */
    private fun isInstalledFor(workDir: Path): Boolean =
        try {
            runBlockingMaybeCancellable { isOnPath("mise", workDir.toString()) }
        } catch (_: IOException) {
            // The folder's environment can't be asked, as when its WSL distribution doesn't start: nothing says mise is gone.
            true
        }

    /** What [run], of `mise ls --current --json` in [workDir], means; [isInstalled] is asked when mise didn't start. */
    @VisibleForTesting
    internal fun resultOf(run: Result<ProcessOutput>, workDir: Path, isInstalled: () -> Boolean): MiseResult? {
        val output = run.getOrElse { return if (isInstalled()) MiseResult.Failed else null }
        return when {
            output.isTimeout -> MiseResult.Failed
            output.exitCode != 0 -> parseTrustError(output.stderr) ?: parseConfigError(output.stderr) ?: MiseResult.Failed
            else -> parseOutput(output.stdout, workDir)?.let(MiseResult::Success) ?: MiseResult.Failed
        }
    }

    /** The config [result] is of, given for [workDir]; one under a home that isn't known has no file, and its path as printed. */
    @RequiresBackgroundThread
    internal fun unreadableConfig(result: MiseResult.UnreadableConfig, workDir: Path): UnreadableConfig {
        val path = expandHome(result.configFilePath, workDir)
        return UnreadableConfig(path ?: result.configFilePath, path?.let { fileAt(it, workDir) }, result.line, result.reason)
    }

    /** The config mise, run in [workDir], refused as [printed]; null when that is under a home that isn't known. */
    @RequiresBackgroundThread
    internal fun untrustedConfig(printed: String, workDir: Path): UntrustedConfig? =
        expandHome(printed, workDir)?.let { UntrustedConfig(it, fileAt(it, workDir)) }

    /** The path mise, run in [workDir], prints as [printed], with the home as `~`; null when that home isn't known. */
    @RequiresBackgroundThread
    private fun expandHome(printed: String, workDir: Path): String? {
        val underHome = printed.startsWith("~/") || printed.startsWith("~\\")
        return if (underHome) homeOn(workDir)?.plus(printed.substring(1)) else printed
    }

    /** The file this machine opens for the config at [path] on the one mise runs on for [workDir]; null when there is none. */
    @RequiresBackgroundThread
    private fun fileAt(path: String, workDir: Path): Path? =
        try {
            val config = Path.of(wslCompat.maybeConvertLinuxPathToWindowsUncFromContext(workDir.toString(), path))
            if (Files.isDirectory(config)) config.resolve("mise.toml").takeIf { Files.exists(it) } else config
        } catch (_: InvalidPathException) {
            null
        }

    /**
     * Runs `mise trust` on [configFile], an [UntrustedConfig.path], in [workDir], whose mise refused it. Gives why that
     * failed, or null once the config is trusted.
     */
    @RequiresBackgroundThread
    fun trust(workDir: Path, configFile: String): String? {
        ThreadingAssertions.assertBackgroundThread()
        checkNoReadLock("Mise.trust()")
        val failure = try {
            trustFailure(CapturingProcessHandler(trustCommand(workDir, configFile)).runProcess(TIMEOUT_MS))
        } catch (e: ExecutionException) {
            e.message ?: "mise couldn't start."
        }
        failure?.let { LOG.warn("mise trust failed in $workDir: $it") }
        return failure
    }

    /** Why the `mise trust` that gave [output] failed, or null if it didn't. */
    @VisibleForTesting
    internal fun trustFailure(output: ProcessOutput): String? {
        if (output.isTimeout) return "mise didn't answer in time."
        if (output.exitCode == 0) return null
        val lines = output.stderr.stripColor().lines()
        return errorsIn(lines).firstOrNull()
            ?: lines.map(String::trim).firstOrNull { it.isNotEmpty() && !it.startsWith("mise WARN ") }
            ?: "mise exited with code ${output.exitCode}."
    }

    @VisibleForTesting
    internal fun trustCommand(workDir: Path, configFile: String): GeneralCommandLine =
        GeneralCommandLine("mise", "trust", configFile).withWorkDirectory(workDir.toFile())

    /** The user's home on the machine mise runs on for [workDir], as that machine names it; null when it isn't known. */
    @RequiresBackgroundThread
    private fun homeOn(workDir: Path): String? {
        if (!wslCompat.isWslUncPath(workDir.toString())) return SystemProperties.getUserHome()
        return wslCompat.getDistributionByWindowsUncPath(workDir.toString())?.let(wslCompat::getWslUserHome)
    }

    /**
     * Invokes `mise config ls --json` in [workDir] and returns the list of config file paths
     * that mise considers active for that directory.
     *
     * These are the files that, when modified, should trigger a re-scan.  The list typically
     * includes both project-local files (`mise.toml`, `.tool-versions`) and user-global files
     * (`~/.config/mise/config.toml`, `~/.tool-versions`).
     *
     * Returns `null` if mise is unavailable, times out, or the command fails.
     *
     * **Threading**: Must not be called on the EDT or under a read lock.
     */
    @RequiresBackgroundThread
    fun configFiles(workDir: Path): List<Path>? {
        ThreadingAssertions.assertBackgroundThread()
        checkNoReadLock("Mise.configFiles()")
        LOG.trace("configFiles: invoked for workDir=$workDir")
        return try {
            val commandLine = GeneralCommandLine("mise", "config", "ls", "--json")
                .withWorkDirectory(workDir.toFile())
            val handler = CapturingProcessHandler(commandLine)
            val output = handler.runProcess(TIMEOUT_MS)
            if (output.exitCode != 0) {
                LOG.debug("mise config ls --json exited with ${output.exitCode} in $workDir")
                return null
            }
            val gson = GsonBuilder().create()
            val type = object : TypeToken<List<RawMiseConfigEntry>>() {}.type
            @Suppress("UNCHECKED_CAST")
            val entries = gson.fromJson(output.stdout, type) as? List<RawMiseConfigEntry>
                ?: return null
            val workDirString = workDir.toString()
            entries.mapNotNull { entry ->
                entry.path?.let { p ->
                    // mise outputs Linux absolute paths (e.g. /home/user/.config/mise/config.toml)
                    // when running inside WSL.  Convert to a Windows UNC path using the workDir as
                    // context before handing the result to Paths.get(), because Paths.get("/...")
                    // on Windows produces a drive-relative WindowsPath, not a Linux path.
                    // maybeConvertLinuxPathToWindowsUncFromContext is a no-op on native Linux /
                    // plain Windows, so this is safe everywhere.
                    Paths.get(wslCompat.maybeConvertLinuxPathToWindowsUncFromContext(workDirString, p))
                }
            }
                .also { LOG.trace("configFiles: found ${it.size} config file(s) for $workDir") }
        } catch (e: Exception) {
            LOG.debug("mise config ls --json failed in $workDir: ${e.message}")
            null
        }
    }

    /**
     * Invokes `mise doctor --json` in [workDir] and returns the mise state directory path.
     *
     * The state directory contains the `trusted-configs` subdirectory, where mise records
     * which config files have been trusted by the user (`mise trust`).  Watching this
     * directory lets the plugin re-scan automatically when the user trusts a config.
     *
     * Returns `null` if mise is unavailable, times out, or the command fails.
     *
     * **Threading**: Must not be called on the EDT or under a read lock.
     */
    @RequiresBackgroundThread
    fun stateDir(workDir: Path): Path? {
        ThreadingAssertions.assertBackgroundThread()
        ThreadingAssertions.assertNoReadAccess()
        LOG.trace("stateDir: invoked for workDir=$workDir")
        return try {
            val commandLine = GeneralCommandLine("mise", "doctor", "--json")
                .withWorkDirectory(workDir.toFile())
            val handler = CapturingProcessHandler(commandLine)
            stateDirFrom(handler.runProcess(TIMEOUT_MS), workDir.toString())
                .also { LOG.trace("stateDir: resolved to $it") }
        } catch (e: Exception) {
            LOG.debug("mise doctor --json failed in $workDir: ${e.message}")
            null
        }
    }

    @VisibleForTesting
    internal fun stateDirFrom(output: ProcessOutput, workDirString: String): Path? {
        // `mise doctor` exits non-zero whenever it finds a problem, such as a pinned tool not installed.
        if (output.exitCode != 0) LOG.debug("mise doctor --json exited with ${output.exitCode} in $workDirString")
        return parseDoctorStateDir(output.stdout, workDirString)
    }

    /**
     * Parses the JSON output of `mise doctor --json` and returns the `dirs.state` path.
     *
     * WSL Linux paths are converted to Windows UNC paths using [workDirString] as context
     * (a no-op on native Linux / plain Windows).
     *
     * `internal` for testing - use [Mise.stateDir] in production code.
     */
    @VisibleForTesting
    internal fun parseDoctorStateDir(json: String, workDirString: String): Path? {
        return try {
            val gson = GsonBuilder().create()
            val parsed = gson.fromJson(json, RawMiseDoctor::class.java) ?: return null
            val state = parsed.dirs?.state ?: return null
            Paths.get(wslCompat.maybeConvertLinuxPathToWindowsUncFromContext(workDirString, state))
        } catch (e: Exception) {
            LOG.debug("parseDoctorStateDir: failed to parse: ${e.message}")
            null
        }
    }

    /**
     * Detects a `mise trust` error in [stderr].
     *
     * When mise encounters an untrusted config it prints two lines to stderr:
     * ```
     * mise ERROR error parsing config file: <path>
     * mise ERROR Config files in <path> are not trusted.
     * ```
     *
     * We match the second line to extract the untrusted config path.
     */
    @VisibleForTesting
    internal fun parseTrustError(stderr: String): MiseResult.UntrustedConfig? =
        MiseEnvironment.untrustedConfigPath(stderr)?.let { MiseResult.UntrustedConfig(it) }

    /** The config file [stderr] says mise can't read past a mistake, or null when it names none. */
    private fun parseConfigError(stderr: String): MiseResult.UnreadableConfig? {
        val lines = stderr.stripColor().lines()
        return parseErrorBlock(lines) ?: parseErrorList(lines)
    }

    /**
     * The config of the block mise draws for a file that doesn't parse:
     * ```
     * mise WARN  Error loading settings file ~/hub/mise.toml: TOML parse error at line 2, column 17
     *   |
     * 2 | elixir = "1.20.4
     *   |                 ^
     * invalid basic string, expected `"`
     *
     * mise::config::parse_error
     *
     *   × Invalid TOML in config file
     *    ╭─[~/hub/mise.toml:2:17]
     *  1 │ [tools]
     *  2 │ elixir = "1.20.4
     *    ·                 ▲
     *    ·                 ╰── invalid basic string, expected `"`
     *    ╰────
     * ```
     * The warning, which isn't always there, is right where the block isn't: for a mistake at the end of the file, the block
     * has no label, and can point at the empty line after the last.
     */
    private fun parseErrorBlock(lines: List<String>): MiseResult.UnreadableConfig? {
        val block = lines.dropWhile { it.trim() != "mise::config::parse_error" }.drop(1).takeWhile { !BLOCK_END.matches(it) }
        val (path, blockLine) = block.firstNotNullOfOrNull(BLOCK_POSITION::find)?.destructured ?: return null

        val warning = "Error loading settings file $path: TOML parse error at line "
        val warned = lines.dropWhile { warning !in it }
        val warnedReason = warned.dropWhile { !WARNING_POINTER.matches(it) }.drop(1).firstOrNull()
        if (warnedReason != null) {
            val warnedLine = warned.first().substringAfter(warning).takeWhile(Char::isDigit)
            return MiseResult.UnreadableConfig(path, warnedLine.toIntOrNull(), warnedReason)
        }

        val reason = block.firstNotNullOfOrNull(BLOCK_LABEL::find) ?: block.firstNotNullOfOrNull(BLOCK_TITLE::find) ?: return null
        return MiseResult.UnreadableConfig(path, blockLine.toIntOrNull(), reason.groupValues[1])
    }

    /**
     * The errors in [lines], without colours, of what mise prints as it fails: each as `mise ERROR ...`, its own version after
     * them, or, as it debugs, numbered under `Error:`.
     */
    private fun errorsIn(lines: List<String>): List<String> =
        lines.dropWhile { it.trim() != "Error:" }.takeWhile { it.trim() != "Location:" }
            .mapNotNull { NUMBERED_ERROR.matchEntire(it)?.groupValues?.get(1) }
            .ifEmpty {
                lines.filter { it.startsWith(ERROR_PREFIX) }.map { it.removePrefix(ERROR_PREFIX) }.takeWhile { !it.startsWith("Version: ") }
            }

    /** The config the errors in [lines] name, and the last of them, which says why. */
    private fun parseErrorList(lines: List<String>): MiseResult.UnreadableConfig? {
        val errors = errorsIn(lines)
        val naming = errors.indexOfFirst(NAMES_A_CONFIG::matches)
        val reason = errors.drop(naming + 1).lastOrNull()?.takeIf { naming >= 0 } ?: return null
        return MiseResult.UnreadableConfig(NAMES_A_CONFIG.matchEntire(errors[naming])!!.groupValues[1], null, reason)
    }

    private val BLOCK_POSITION = Regex("""╭─\[(.+):(\d+):\d+]""")
    private val BLOCK_LABEL = Regex("""^\s*·.*╰─+\s+(\S.*)$""")
    private val BLOCK_TITLE = Regex("""^\s*×\s+(.+)$""")
    private val BLOCK_END = Regex("""\s*╰─+\s*""")
    private val WARNING_POINTER = Regex("""\s*\|\s*\^+\s*""")
    private const val ERROR_PREFIX = "mise ERROR "
    private val NUMBERED_ERROR = Regex("""\s+\d+: (.*)""")

    /** An absolute path ends each, which a template before it, or the path itself, can hold the word `in` of. */
    private val NAMES_A_CONFIG = Regex(
        """(?:error parsing config file:|failed to parse template .* in|invalid version for .*? in) ((?:~?[/\\]|[A-Za-z]:[/\\]).*)"""
    )

    /**
     * Parses the JSON output of `mise ls --current --json` into a [MiseVersions] result.
     *
     * Takes the first entry for each tool key where `installed == true && active == true`.
     *
     * `internal` for testing - use [Mise.resolveVersions] in production code.
     */
    @VisibleForTesting
    internal fun parseOutput(json: String, workDir: Path): MiseVersions? {
        return try {
            val gson = GsonBuilder()
                .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
                .create()
            val type = object : TypeToken<Map<String, List<RawMiseEntry>>>() {}.type
            // fromJson returns a platform type (T!) which can be null for empty/invalid JSON.
            @Suppress("UNCHECKED_CAST")
            val allTools = gson.fromJson(json, type) as? Map<String, List<RawMiseEntry>>
                ?: return null

            val elixir = allTools["elixir"]?.activeEntry()?.toMiseToolEntry(workDir)

            val erlang = allTools["erlang"]?.activeEntry()?.toMiseToolEntry(workDir)

            MiseVersions(elixir, erlang)
        } catch (e: Exception) {
            LOG.debug("Failed to parse mise ls output: ${e.message}")
            null
        }
    }

    /**
     * The installed, active build; failing that, one not installed, which mise also reports as inactive. `system` is
     * neither: mise calls it installed, at a path that doesn't exist, for whatever the `PATH` has.
     */
    private fun List<RawMiseEntry>.activeEntry(): RawMiseEntry? {
        val versions = filterNot { it.version == "system" }
        return versions.firstOrNull { it.installed == true && it.active == true } ?: versions.firstOrNull { it.installed == false }
    }

    private fun RawMiseEntry.toMiseToolEntry(workDir: Path): MiseToolEntry? {
        val v = version ?: return null
        val workDirString = workDir.toString()
        val ip = installPath?.let {
            wslCompat.maybeConvertLinuxPathToWindowsUncFromContext(workDirString, it)
        } ?: return null
        return MiseToolEntry(
            version = v,
            requestedVersion = requestedVersion ?: v,
            installPath = ip,
            sourceType = source?.type,
            sourcePath = source?.path?.let {
                wslCompat.maybeConvertLinuxPathToWindowsUncFromContext(workDirString, it)
            },
            installed = installed ?: false,
            active = active ?: false,
        )
    }
}
