package org.elixir_lang.cli

import com.intellij.execution.CantRunException
import com.intellij.openapi.util.io.FileUtil
import com.intellij.util.system.OS
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.jps.shared.cli.CliTool
import org.elixir_lang.junit.logs.UnexpectedLogsRule
import org.elixir_lang.sdk.erlang_dependent.ElixirSdkSnapshot
import org.elixir_lang.sdk.erlang_dependent.ErlangSdkResult
import org.elixir_lang.sdk.erlang_dependent.MissingErlangSdkReason
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.absolutePathString

@RunWith(Parameterized::class)
class CliArgumentsTest(private val targetOS: OS) : PlatformTestCase() {
    @get:Rule
    val unexpectedLogs = UnexpectedLogsRule()

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "targetOS={0}")
        fun data(): List<Array<Any>> = listOf(
            arrayOf(OS.Linux),
            arrayOf(OS.Windows),
        )
    }

    private val createdPaths: MutableList<Path> = mutableListOf()
    private lateinit var erlangHome: Path
    private lateinit var erlangExec: String
    private val elixirLibs = listOf("eex", "elixir", "mix")

    override fun setUp() {
        super.setUp()

        erlangHome = createErlangHome()
        erlangExec = expectedErlExecPath(erlangHome, targetOS)
    }

    override fun tearDown() {
        try {
            cleanup(*createdPaths.toTypedArray())
            createdPaths.clear()
        } finally {
            super.tearDown()
        }
    }

    @Test
    fun testMixLegacyArguments() {
        val elixirHome = createElixirHome("eex", "elixir", "mix")
        val args = CliArguments.argsOrThrow(
            snapshot = snapshot("1.14.5", elixirHome),
            tool = CliTool.MIX,
            os = targetOS
        )
        val tokens = normalize(args.arguments)
        assertEquals(args.exePath, erlangExec)
        assertTrue(tokens.contains("-pa"))
        assertFalse(tokens.contains("-elixir_root"))
        assertContainsSequence(tokens, listOf("-s", "elixir", "start_cli"))

        val expectedEbins = listOf("eex", "elixir", "mix").map { lib ->
            normalize(elixirHome.resolve("bin/../lib").resolve(lib).resolve("ebin").toString())
        }
        expectedEbins.forEach { ebin -> assertTrue("Missing legacy ebin path $ebin", tokens.contains(ebin)) }

        val mixPath = normalize(elixirHome.resolve("bin").resolve("mix").toString())
        val extraIndex = tokens.indexOf("-extra")
        assertTrue(extraIndex >= 0 && extraIndex + 1 < tokens.size)
        assertEquals(mixPath, tokens[extraIndex + 1])
    }

    @Test
    fun testMixModernArguments() {
        val elixirHome = createElixirHome("elixir")
        val args = CliArguments.argsOrThrow(
            snapshot = snapshot("1.18.4-otp-27", elixirHome),
            tool = CliTool.MIX,
            os = targetOS
        )
        val tokens = normalize(args.arguments)
        assertEquals(args.exePath, erlangExec)

        val libPath = normalize(elixirHome.resolve("bin/../lib").toString())
        val elixirEbinPath = normalize(elixirHome.resolve("bin/../lib").resolve("elixir").resolve("ebin").toString())
        assertContainsSequence(tokens, listOf("-elixir_root", libPath))
        assertContainsSequence(tokens, listOf("-pa", elixirEbinPath))
        assertContainsSequence(tokens, listOf("-s", "elixir", "start_cli"))

        val mixPath = normalize(elixirHome.resolve("bin").resolve("mix").toString())
        val extraIndex = tokens.indexOf("-extra")
        assertTrue(extraIndex >= 0 && extraIndex + 1 < tokens.size)
        assertEquals(mixPath, tokens[extraIndex + 1])
    }

    @Test
    fun testArgumentsFollowTheReleasesOwnScripts() {
        val elixirHome = createElixirHome(*elixirLibs.toTypedArray())
        val mismatches = listOf(true, false).flatMap { ansiEnabled ->
            releaseArguments(elixirHome, ansiEnabled).flatMap { (version, byTool) ->
                byTool.mapNotNull { (tool, expected) ->
                    val actual = arguments(version, tool, elixirHome, ansiEnabled)
                    "$version $tool ansiEnabled=$ansiEnabled:\n  expected ${expected.joinToString(" ")}\n  actual   ${actual.joinToString(" ")}"
                        .takeIf { actual != expected }
                }
            }
        }

        assertEquals("", mismatches.joinToString("\n"))
    }

    @Test
    fun testAnUnreadableVersionGetsTheNewestReleasesArguments() {
        val elixirHome = createElixirHome(*elixirLibs.toTypedArray())
        val newest = releaseArguments(elixirHome, ansiEnabled = true).values.last()

        for ((tool, expected) in newest) {
            assertEquals("$tool", expected, arguments("Unknown", tool, elixirHome))
        }
    }

    private fun arguments(
        version: String,
        tool: CliTool,
        elixirHome: Path,
        ansiEnabled: Boolean = true,
    ): List<String> {
        val args = CliArguments.argsOrThrow(
            snapshot = snapshot(version, elixirHome),
            tool = tool,
            os = targetOS,
            ansiEnabled = ansiEnabled,
        )
        assertEquals(erlangExec, args.exePath)

        return normalize(args.arguments)
    }

    /**
     * What `bin/iex`, `bin/mix` and `bin/elixir` pass `erl` at each tag when stdout and stderr are a TTY, oldest first,
     * with `-extra`, `+iex` and the `mix` script where the plugin puts them, and the plugin's [ansiEnabled] in place of
     * the TTY's `true`.
     */
    private fun releaseArguments(elixirHome: Path, ansiEnabled: Boolean): Map<String, Map<CliTool, List<String>>> {
        val lib = normalize(elixirHome.resolve("bin/../lib").toString())
        val mix = normalize(elixirHome.resolve("bin").resolve("mix").toString())
        val ansi = listOf("-elixir", "ansi_enabled", "$ansiEnabled")
        val startCli = listOf("-s", "elixir", "start_cli")
        val elixirUser = listOf("-user", "elixir", "-extra", "--no-halt")
        val startIexEval = listOf("-e", ":elixir.start_iex()")

        val legacyPath = buildList {
            add("-pa")
            elixirLibs.mapTo(this) { "$lib/$it/ebin" }
            addAll(ansi)
            add("-noshell")
        }
        val legacy = mapOf(
            CliTool.IEX to legacyPath + listOf("-user", "Elixir.IEx.CLI", "-extra", "--no-halt", "+iex"),
            CliTool.MIX to legacyPath + startCli + "-extra" + mix,
            CliTool.ELIXIR to legacyPath + startCli + "-extra",
        )

        val elixirRoot = listOf("-noshell", "-elixir_root", lib, "-pa", "$lib/elixir/ebin")
        fun startedBy(iexStart: String, iexEval: List<String>) = mapOf(
            CliTool.IEX to elixirRoot + listOf("-s", "elixir", iexStart) + ansi + elixirUser + iexEval + "+iex",
            CliTool.MIX to elixirRoot + startCli + ansi + "-extra" + mix,
            CliTool.ELIXIR to elixirRoot + startCli + ansi + "-extra",
        )
        fun userAlone(bootAnsi: List<String>) = mapOf(
            CliTool.IEX to elixirRoot + bootAnsi + elixirUser + "+iex",
            CliTool.MIX to elixirRoot + bootAnsi + startCli + "-extra" + mix,
            CliTool.ELIXIR to elixirRoot + bootAnsi + startCli + "-extra",
        )

        return mapOf(
            "1.14.5" to legacy,
            "1.15.0-rc.0" to startedBy("start_cli", emptyList()),
            "1.15.0-rc.1" to startedBy("start_cli", startIexEval),
            "1.15.0" to startedBy("start_cli", startIexEval),
            "1.15.1" to startedBy("start_iex", emptyList()),
            "1.16.3" to startedBy("start_iex", emptyList()),
            "1.17.0-rc.0" to userAlone(ansi),
            "1.18.4" to userAlone(ansi),
            "1.19.0-rc.0" to userAlone(emptyList()),
        )
    }

    @Test
    fun testArgsOrThrowMissingErlangSdkThrows() {
        val elixirHome = createElixirHome("elixir")
        val missing = ErlangSdkResult.Missing("1.18.4", MissingErlangSdkReason.NOT_FOUND, "Erlang SDK")

        assertThrows(CantRunException.CustomProcessedCantRunException::class.java) {
            CliArguments.argsOrThrow(
                snapshot = ElixirSdkSnapshot("1.18.4", elixirHome.toString(), "1.18.4", null, missing),
                tool = CliTool.MIX,
                os = targetOS,
                project = null,
            )
        }
    }

    private fun expectedErlExecPath(erlangHome: Path, os: OS): String {
        val exeName = if (os == OS.Windows) "erl.exe" else "erl"
        return erlangHome.resolve("bin").resolve(exeName).absolutePathString()
    }

    private fun createElixirHome(vararg libs: String): Path {
        val home = trackPath(Files.createTempDirectory("elixir-home"))
        Files.createDirectories(home.resolve("bin"))
        val libDir = home.resolve("bin/../lib")
        libs.forEach { lib -> Files.createDirectories(libDir.resolve(lib).resolve("ebin")) }
        return home
    }

    private fun createErlangHome(): Path {
        val home = trackPath(Files.createTempDirectory("erlang-home"))
        val bin = Files.createDirectories(home.resolve("bin"))
        Files.createFile(bin.resolve("erl"))
        val lib = Files.createDirectories(home.resolve("bin/../lib"))
        listOf("asn1-5.0.18.1",
            "common_test-1.22.1",
            "compiler-8.1.1.1",
            "crypto-5.0.6.3",
            "debugger-5.2.1",
            "dialyzer-4.4.4.1",
            "diameter-2.2.5",
            "edoc-1.1",
            "eldap-1.2.10",
            "erl_docgen-1.2.1",
            "erl_interface-5.2.2",
            "erts-12.3.2.6",
            "et-1.6.5",
            "eunit-2.7",
            "ftp-1.1.1",
            "inets-7.5.3.1",
            "kernel-8.3.2.2",
            "megaco-4.3",
            "mnesia-4.20.4.1",
            "observer-2.11.1",
            "odbc-2.13.5",
            "os_mon-2.7.1",
            "parsetools-2.3.2",
            "public_key-1.12.0.1",
            "reltool-0.9",
            "runtime_tools-1.18",
            "sasl-4.1.2",
            "snmp-5.12",
            "ssh-4.13.2.1",
            "ssl-10.7.3.5",
            "stdlib-3.17.2.1",
            "syntax_tools-2.6",
            "tftp-1.0.3",
            "tools-3.5.2",
            "wx-2.1.4",
            "xmerl-1.3.28").forEach {
            Files.createDirectories(lib.resolve(it))
        }
        return home
    }

    private fun cleanup(vararg paths: Path) {
        paths.forEach { path -> FileUtil.delete(path.toFile()) }
    }

    private fun normalize(values: List<String>): List<String> = values.map { normalize(it) }
    private fun normalize(value: String): String = FileUtil.toSystemIndependentName(value)

    private fun assertContainsSequence(tokens: List<String>, sequence: List<String>) {
        assertTrue(
            "Expected sequence ${sequence.joinToString(" ")} in ${tokens.joinToString(" ")}",
            containsSequence(tokens, sequence),
        )
    }

    private fun containsSequence(tokens: List<String>, sequence: List<String>): Boolean {
        if (sequence.isEmpty() || sequence.size > tokens.size) {
            return false
        }
        for (index in 0..(tokens.size - sequence.size)) {
            if (tokens.subList(index, index + sequence.size) == sequence) {
                return true
            }
        }
        return false
    }

    private fun snapshot(version: String, elixirHome: Path) =
        ElixirSdkSnapshot(version, elixirHome.toString(), version, erlangHome.toString())

    private fun trackPath(path: Path): Path {
        createdPaths.add(path)
        return path
    }

}
