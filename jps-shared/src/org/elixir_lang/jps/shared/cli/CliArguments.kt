package org.elixir_lang.jps.shared.cli

import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.diagnostic.trace
import com.intellij.util.system.OS
import kotlin.io.path.Path
import kotlin.io.path.absolutePathString
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.relativeTo
import org.elixir_lang.language_level.ElixirLanguageFeature.ANSI_ENABLED_AFTER_START
import org.elixir_lang.language_level.ElixirLanguageFeature.ANSI_ENABLED_FLAG
import org.elixir_lang.language_level.ElixirLanguageFeature.CLI_STARTED_BY_MODE
import org.elixir_lang.language_level.ElixirLanguageFeature.ELIXIR_ROOT_BOOT
import org.elixir_lang.language_level.ElixirLanguageFeature.IEX_STARTED_AS_USER_ALONE
import org.elixir_lang.language_level.ElixirLanguageFeature.IEX_STARTED_BY_START_IEX_EVAL
import org.elixir_lang.language_level.ElixirLanguageLevel

// This probably could have been a Pair, but using a data class allows for future expansion with minimal refactoring.
data class CliArgs(val exePath: String, val arguments: List<String>)

/**
 * Base function which is called directly by JPS-Builder and by the
 * main plugin. Do not use this directly from the main plugin, use the wrapper [org.elixir_lang.cli.CliArguments]
 * which has a more compact API.
 */
object CliArguments {
    private val logger = Logger.getInstance(CliArguments::class.java)
    private val iexLegacy = listOf(
        "-user", "Elixir.IEx.CLI",
        "-extra", "--no-halt"
    )
    private val iexUser = listOf(
        "-user", "elixir",
        "-extra", "--no-halt"
    )

    @JvmStatic
    fun args(
        elixirSdkHomePath: String?,
        elixirVersion: String?,
        erlangSdkHomePath: String?,
        tool: CliTool,
        extraElixirArguments: List<String> = emptyList(),
        extraErlangArguments: List<String> = emptyList(),
        os: OS = OS.CURRENT,
        ansiEnabled: Boolean = true
    ): CliArgs? {
        val elixirHomePath = elixirSdkHomePath ?: return null
        val erlangHomePath = erlangSdkHomePath ?: return null
        val level = ElixirLanguageLevel.of(elixirVersion)
        logger.trace {
            "Calculating CliArguments (elixirHomePath=$elixirHomePath, level=$level, erlangHomePath=$erlangHomePath)"
        }
        val erlCommonArgs = erlCommonArguments(level, elixirHomePath, ansiEnabled)
        val toolArgs = when (tool) {
            CliTool.IEX -> buildList {
                addAll(iexArguments(level, ansiEnabled))
                add("+iex")
                addAll(extraElixirArguments)
            }
            CliTool.ELIXIR -> elixirCommonArguments(level, ansiEnabled) + extraElixirArguments
            CliTool.ELIXIRC -> buildList {
                addAll(elixirCommonArguments(level, ansiEnabled))
                add("+elixirc")
                addAll(extraElixirArguments)
            }
            CliTool.MIX -> buildList {
                addAll(elixirCommonArguments(level, ansiEnabled))
                addAll(extraElixirArguments)
                add(Path(elixirHomePath, "bin", "mix").absolutePathString())
            }

            else -> throw RuntimeException("$tool is not implemented in CliArgs")
        }

        val erlExePath = CliTool.ERL.getExecutableFilepath(erlangHomePath, os)
        val args = erlCommonArgs + extraErlangArguments + toolArgs
        return CliArgs(erlExePath, args)
    }

    private fun erlCommonArguments(level: ElixirLanguageLevel, homePath: String, ansiEnabled: Boolean): List<String> =
        buildList {
            if (ELIXIR_ROOT_BOOT.isSufficient(level)) {
                add("-noshell")
                addAll(elixirRootArgs(homePath))
                addAll(bootAnsiArg(level, ansiEnabled))
            } else {
                addAll(legacyPaArgs(homePath))
                addAll(bootAnsiArg(level, ansiEnabled))
                add("-noshell")
            }
        }

    private fun elixirCommonArguments(level: ElixirLanguageLevel, ansiEnabled: Boolean): List<String> = buildList {
        addAll(listOf("-s", "elixir", "start_cli"))
        addAll(startAnsiArg(level, ansiEnabled))
        add("-extra")
    }

    private fun bootAnsiArg(level: ElixirLanguageLevel, ansiEnabled: Boolean): List<String> =
        if (ANSI_ENABLED_AFTER_START.isSufficient(level)) emptyList() else ansiArg(level, ansiEnabled)

    private fun startAnsiArg(level: ElixirLanguageLevel, ansiEnabled: Boolean): List<String> =
        if (ANSI_ENABLED_AFTER_START.isSufficient(level)) ansiArg(level, ansiEnabled) else emptyList()

    /**
     * Callers that capture output (the formatter reads stderr) pass `ansiEnabled = false` to turn off what `bin/elixir`
     * turns on for a TTY. Outside [ANSI_ENABLED_FLAG] no argument is needed: the plugin's process is piped, never a
     * TTY, so ANSI is already off.
     */
    private fun ansiArg(level: ElixirLanguageLevel, ansiEnabled: Boolean) =
        if (ANSI_ENABLED_FLAG.isSufficient(level)) {
            listOf("-elixir", "ansi_enabled", if (ansiEnabled) "true" else "false")
        } else {
            emptyList()
        }

    private fun iexArguments(level: ElixirLanguageLevel, ansiEnabled: Boolean): List<String> = when {
        !ELIXIR_ROOT_BOOT.isSufficient(level) -> iexLegacy
        IEX_STARTED_AS_USER_ALONE.isSufficient(level) -> iexUser
        else -> buildList {
            addAll(listOf("-s", "elixir", if (CLI_STARTED_BY_MODE.isSufficient(level)) "start_iex" else "start_cli"))
            addAll(startAnsiArg(level, ansiEnabled))
            addAll(iexUser)
            if (IEX_STARTED_BY_START_IEX_EVAL.isSufficient(level)) addAll(listOf("-e", ":elixir.start_iex()"))
        }
    }

    private fun elixirRootArgs(homePath: String): List<String> = listOf(
        "-elixir_root",
        localRelativePathString(homePath, "lib"),
        "-pa",
        localRelativePathString(homePath, "lib", "elixir", "ebin")
    )

    private fun legacyPaArgs(homePath: String): List<String> = listOf("-pa") + legacyLibs(homePath)

    private fun legacyLibs(homePath: String): List<String> =
        Path(homePath, "lib").listDirectoryEntries().sorted().filter { it.isDirectory() }
            .map { localRelativePathString(homePath, "lib", it.name, "ebin") }

    /**
     * All library paths generated by the `elixir` script are relative to bin (i.e. {sdkHome}/bin/../lib). If we remove the relative segments, compilation can
     * fail. Specific error seen with 1.15.7 & OTP 25 during `mix deps.compile`:
     * ==> benchfella
     * Compiling 9 files (.ex)
     * error: module EEx is not loaded and could not be found
     *   lib/mix/tasks/bench_graph.ex:89: Mix.Tasks.Bench.Graph (module)
     */
    private fun localRelativePathString(homePath: String, vararg subPaths: String): String {
        val binPath = Path(homePath, "bin")
        val targetPathRelative = Path(homePath, *subPaths).relativeTo(binPath)
        return binPath.resolve(targetPathRelative).toString()
    }
}
