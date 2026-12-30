package org.elixir_lang.mise

import com.intellij.execution.process.ProcessOutput
import com.intellij.execution.wsl.WSLDistribution
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.replaceService
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.junit.logs.expectWarnings
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.WslCompatService
import org.elixir_lang.tool_manager.UntrustedConfig
import java.nio.file.Files
import java.nio.file.Path

/**
 * Tests for how [Mise] reads what mise prints, and trusts a config.
 */
class MiseTest : PlatformTestCase() {
    private val workDir: Path = Path.of(".")

    /** [Mise] runs off the EDT. */
    override fun runInDispatchThread(): Boolean = false

    // -------------------------------------------------------------------------
    // parseOutput
    // -------------------------------------------------------------------------

    fun testParseOutput_bothTools_returnsElixirAndErlang() {
        val json = """
            {
              "elixir": [{"version":"1.13.4-otp-24","requested_version":"1.13.4","install_path":"/home/user/.local/share/mise/installs/elixir/1.13.4-otp-24","source":{"type":"file","path":"/project/.tool-versions"},"installed":true,"active":true}],
              "erlang": [{"version":"24.3.4.6","requested_version":"24.3","install_path":"/home/user/.local/share/mise/installs/erlang/24.3.4.6","source":{"type":"file","path":"/project/.tool-versions"},"installed":true,"active":true}]
            }
        """.trimIndent()

        val result = Mise.parseOutput(json, workDir)

        assertNotNull(result)
        assertNotNull(result!!.elixir)
        assertEquals("1.13.4-otp-24", result.elixir!!.version)
        assertEquals("/home/user/.local/share/mise/installs/elixir/1.13.4-otp-24", result.elixir.installPath)
        assertNotNull(result.erlang)
        assertEquals("24.3.4.6", result.erlang!!.version)
    }

    fun testParseOutput_onlyElixir_erlangIsNull() {
        val json = """
            {
              "elixir": [{"version":"1.15.7","requested_version":"1.15.7","install_path":"/installs/elixir/1.15.7","installed":true,"active":true}]
            }
        """.trimIndent()

        val result = Mise.parseOutput(json, workDir)

        assertNotNull(result)
        assertNotNull(result!!.elixir)
        assertNull(result.erlang)
    }

    fun testParseOutput_onlyErlang_elixirIsNull() {
        val json = """
            {
              "erlang": [{"version":"26.2.5","requested_version":"26","install_path":"/installs/erlang/26.2.5","installed":true,"active":true}]
            }
        """.trimIndent()

        val result = Mise.parseOutput(json, workDir)

        assertNotNull(result)
        assertNull(result!!.elixir)
        assertNotNull(result.erlang)
        assertEquals("26.2.5", result.erlang!!.version)
    }

    fun testParseOutput_emptyObject_returnsBothNull() {
        val result = Mise.parseOutput("{}", workDir)

        assertNotNull(result)
        assertNull(result!!.elixir)
        assertNull(result.erlang)
    }

    fun testParseOutput_firstActiveInstalledEntryWins() {
        // First entry: not active. Second entry: active and installed.
        val json = """
            {
              "elixir": [
                {"version":"1.12.0","requested_version":"1.12.0","install_path":"/installs/elixir/1.12.0","installed":true,"active":false},
                {"version":"1.13.4","requested_version":"~>1.13","install_path":"/installs/elixir/1.13.4","installed":true,"active":true}
              ]
            }
        """.trimIndent()

        val result = Mise.parseOutput(json, workDir)

        assertNotNull(result)
        assertEquals("1.13.4", result!!.elixir!!.version)
    }

    fun testParseOutput_notInstalledEntryKept() {
        // What mise prints for a pinned version it has not installed: neither installed nor active.
        val json = """
            {
              "elixir": [{"version":"1.15.7","requested_version":"1.15.7","install_path":"/installs/elixir/1.15.7","installed":false,"active":false}]
            }
        """.trimIndent()

        val result = Mise.parseOutput(json, workDir)

        assertNotNull(result)
        assertNotNull("a pinned version that is not installed is what the user must be told about", result!!.elixir)
        assertEquals("1.15.7", result.elixir!!.version)
        assertFalse(result.elixir.installed)
    }

    fun testParseOutput_installedActiveEntryPreferredOverUninstalled() {
        val json = """
            {
              "elixir": [
                {"version":"1.15.7","requested_version":"1.15","install_path":"/installs/elixir/1.15.7","installed":false,"active":false},
                {"version":"1.15.8","requested_version":"1.15","install_path":"/installs/elixir/1.15.8","installed":true,"active":true}
              ]
            }
        """.trimIndent()

        val result = Mise.parseOutput(json, workDir)

        assertEquals(
            "an installed build answers for the pin before one that is only requested",
            "1.15.8",
            result!!.elixir!!.version,
        )
    }

    fun testParseOutput_notActiveEntrySkipped() {
        val json = """
            {
              "elixir": [{"version":"1.15.7","requested_version":"1.15.7","install_path":"/installs/elixir/1.15.7","installed":true,"active":false}]
            }
        """.trimIndent()

        val result = Mise.parseOutput(json, workDir)

        assertNotNull(result)
        assertNull(result!!.elixir)
    }

    fun testParseOutput_extraToolsIgnored() {
        val json = """
            {
              "node": [{"version":"20.0.0","requested_version":"20","install_path":"/installs/node/20.0.0","installed":true,"active":true}],
              "elixir": [{"version":"1.15.7","requested_version":"1.15.7","install_path":"/installs/elixir/1.15.7","installed":true,"active":true}]
            }
        """.trimIndent()

        val result = Mise.parseOutput(json, workDir)

        assertNotNull(result)
        assertNotNull(result!!.elixir)
        assertNull(result.erlang)
    }

    fun testParseOutput_missingVersion_entrySkipped() {
        // version field is null - toMiseToolEntry() returns null, filtered out
        val json = """
            {
              "elixir": [{"requested_version":"1.15.7","install_path":"/installs/elixir/1.15.7","installed":true,"active":true}]
            }
        """.trimIndent()

        val result = Mise.parseOutput(json, workDir)

        assertNotNull(result)
        assertNull(result!!.elixir)
    }

    fun testParseOutput_missingInstallPath_entrySkipped() {
        val json = """
            {
              "elixir": [{"version":"1.15.7","requested_version":"1.15.7","installed":true,"active":true}]
            }
        """.trimIndent()

        val result = Mise.parseOutput(json, workDir)

        assertNotNull(result)
        assertNull(result!!.elixir)
    }

    fun testParseOutput_emptyString_returnsNull() {
        assertNull(Mise.parseOutput("", workDir))
    }

    fun testParseOutput_malformedJson_returnsNull() {
        assertNull(Mise.parseOutput("not json at all {{{", workDir))
    }

    fun testParseOutput_sourceFieldPresent_populatedCorrectly() {
        val json = """
            {
              "elixir": [{"version":"1.15.7","requested_version":"1.15.7","install_path":"/installs/elixir/1.15.7","source":{"type":"file","path":"/project/.tool-versions"},"installed":true,"active":true}]
            }
        """.trimIndent()

        val result = Mise.parseOutput(json, workDir)

        assertNotNull(result)
        assertEquals("file", result!!.elixir!!.sourceType)
        assertEquals("/project/.tool-versions", result.elixir.sourcePath)
    }

    fun testParseOutput_sourceFieldAbsent_nullSourceFields() {
        val json = """
            {
              "elixir": [{"version":"1.15.7","requested_version":"1.15.7","install_path":"/installs/elixir/1.15.7","installed":true,"active":true}]
            }
        """.trimIndent()

        val result = Mise.parseOutput(json, workDir)

        assertNotNull(result)
        assertNull(result!!.elixir!!.sourceType)
        assertNull(result.elixir.sourcePath)
    }

    // -------------------------------------------------------------------------
    // parseTrustError
    // -------------------------------------------------------------------------

    fun testParseTrustError_documentedTwoLineStderr_extractsPath() {
        // Mirrors the exact two-line output produced by mise when a config file is untrusted.
        val stderr = """
            mise ERROR error parsing config file: /home/user/proj/mise.toml
            mise ERROR Config files in /home/user/proj/mise.toml are not trusted.
        """.trimIndent()
        val result = Mise.parseTrustError(stderr)
        assertNotNull(result)
        assertEquals("/home/user/proj/mise.toml", result!!.configFilePath)
    }

    fun testParseTrustError_singleMatchingLine_extractsPath() {
        val stderr = "mise ERROR Config files in /my/project are not trusted."
        val result = Mise.parseTrustError(stderr)
        assertNotNull(result)
        assertEquals("/my/project", result!!.configFilePath)
    }

    fun testParseTrustError_unrelatedStderr_returnsNull() {
        assertNull(Mise.parseTrustError("mise ERROR command not found: elixir"))
    }

    fun testParseTrustError_emptyString_returnsNull() {
        assertNull(Mise.parseTrustError(""))
    }

    fun testParseTrustError_pathWithSpaces_trimmedCorrectly() {
        // Surrounding whitespace inside the captured group is trimmed via .trim().
        val stderr = "mise ERROR Config files in   /home/user/my project/mise.toml   are not trusted."
        val result = Mise.parseTrustError(stderr)
        assertNotNull(result)
        assertEquals("/home/user/my project/mise.toml", result!!.configFilePath)
    }

    fun testParseTrustError_patternEmbeddedInLongerStderr_stillMatched() {
        // .find() scans the whole string; warnings/noise before and after must not prevent matching.
        val stderr = """
            mise WARN  some other warning
            mise ERROR Config files in /proj/.mise.toml are not trusted.
            mise INFO  continuing...
        """.trimIndent()
        val result = Mise.parseTrustError(stderr)
        assertNotNull(result)
        assertEquals("/proj/.mise.toml", result!!.configFilePath)
    }

    // -------------------------------------------------------------------------
    // system
    // -------------------------------------------------------------------------

    /** What mise prints for `system`: installed and active, at a path that doesn't exist. */
    private fun system(tool: String) = entry(tool, "system")

    private fun entry(tool: String, version: String) =
        """{"version":"$version","requested_version":"$version","install_path":"/installs/$tool/$version","installed":true,"active":true}"""

    fun testParseOutput_systemIsNoVersion() {
        val versions = Mise.parseOutput("""{"elixir":[${system("elixir")}],"erlang":[${system("erlang")}]}""", workDir)

        assertEquals(MiseVersions(null, null), versions)
    }

    fun testParseOutput_theVersionBesideSystemIsTaken() {
        for (tool in listOf("elixir", "erlang")) {
            for (entries in listOf(listOf(system(tool), entry(tool, "1.20.4")), listOf(entry(tool, "1.20.4"), system(tool)))) {
                val versions = Mise.parseOutput("""{"$tool":$entries}""", workDir)!!

                assertEquals("$tool: $entries", "1.20.4", (versions.elixir ?: versions.erlang)?.version)
            }
        }
    }

    // -------------------------------------------------------------------------
    // parseDoctorStateDir
    // -------------------------------------------------------------------------

    fun testStateDirFrom_aFailingExitStillPrintsTheDirectories() {
        // `mise doctor` exits 1 while any tool is missing, and still reports its directories.
        val json = """{"dirs":{"state":"/home/user/.local/state/mise"}}"""

        val result = Mise.stateDirFrom(ProcessOutput(json, "", 1, false, false), "/home/user/project")

        assertEquals(
            "/home/user/.local/state/mise",
            FileUtil.toSystemIndependentName(result!!.toString()),
        )
    }

    fun testStateDirFrom_outputThatIsNotJson_returnsNull() {
        assertNull(Mise.stateDirFrom(ProcessOutput("mise: command failed", "", 1, false, false), "/home/user/project"))
    }

    fun testParseDoctorStateDir_typicalJson_extractsStatePath() {
        val json = """{"dirs":{"state":"/home/user/.local/state/mise","data":"/home/user/.local/share/mise"}}"""
        val result = Mise.parseDoctorStateDir(json, "/home/user/project")
        assertNotNull(result)
        // Normalise to forward slashes so the assertion holds on both Windows and Linux.
        assertEquals("/home/user/.local/state/mise", FileUtil.toSystemIndependentName(result!!.toString()))
    }

    fun testParseDoctorStateDir_missingDirs_returnsNull() {
        assertNull(Mise.parseDoctorStateDir("""{"tools":{}}""", "/home/user/project"))
    }

    fun testParseDoctorStateDir_missingState_returnsNull() {
        assertNull(Mise.parseDoctorStateDir("""{"dirs":{}}""", "/home/user/project"))
    }

    fun testParseDoctorStateDir_emptyObject_returnsNull() {
        assertNull(Mise.parseDoctorStateDir("{}", "/home/user/project"))
    }

    fun testParseDoctorStateDir_malformedJson_returnsNull() {
        assertNull(Mise.parseDoctorStateDir("not json at all {{{", "/home/user/project"))
    }

    // -------------------------------------------------------------------------
    // untrustedConfig, trust
    // -------------------------------------------------------------------------

    /** The user's home, holding the project's folder `dev/umbrella/hub`. */
    private lateinit var home: Path
    private val hub: Path get() = home.resolve("dev/umbrella/hub")

    private fun withHome(test: () -> Unit) {
        home = FileUtil.createTempDirectory("home", null).toPath().toRealPath()
        Files.createDirectories(hub)
        PlatformTestUtil.withSystemProperty<Throwable>("user.home", home.toString()) { test() }
    }

    /** No shell expands the `~` mise prints, and `mise trust '~/...'` finds nothing. */
    fun testUntrustedConfig_printedUnderTheHome() = withHome {
        val config = hub.resolve("mise.toml")
        val printed = config.toString().replace(home.toString(), "~")

        assertEquals(UntrustedConfig(config.toString(), config), Mise.untrustedConfig(printed, hub))
    }

    fun testUntrustedConfig_printedAbsolute() = withHome {
        val config = hub.resolve(".mise.toml")

        assertEquals(UntrustedConfig(config.toString(), config), Mise.untrustedConfig(config.toString(), hub))
    }

    fun testUntrustedConfig_aFolderOpensItsMiseTomlIfAny() = withHome {
        assertEquals(UntrustedConfig(hub.toString(), null), Mise.untrustedConfig(hub.toString(), hub))

        val config = Files.createFile(hub.resolve("mise.toml"))
        assertEquals(UntrustedConfig(hub.toString(), config), Mise.untrustedConfig(hub.toString(), hub))
    }

    /** mise there gets its own path, the IDE the one it opens. The mock distribution's home is `/home/testuser`. */
    fun testUntrustedConfig_underWsl() {
        installWsl()
        val hub = Path.of("""\\wsl.localhost\Ubuntu\home\testuser\dev\hub""")
        val config = UntrustedConfig("/home/testuser/dev/hub/mise.toml", Path.of("""\\wsl.localhost\Ubuntu\home\testuser\dev\hub\mise.toml"""))

        assertEquals(config, Mise.untrustedConfig("~/dev/hub/mise.toml", hub))
        assertEquals(config, Mise.untrustedConfig("/home/testuser/dev/hub/mise.toml", hub))
    }

    fun testUntrustedConfig_underAWslHomeThatIsNotKnown() {
        installWsl(object : WslCompatService by MockWslCompatService() {
            override fun getWslUserHome(distribution: WSLDistribution): String? = null
        })
        val hub = Path.of("""\\wsl.localhost\Ubuntu\srv\hub""")

        assertNull(Mise.untrustedConfig("~/dev/hub/mise.toml", hub))
        assertEquals("/srv/hub/mise.toml", Mise.untrustedConfig("/srv/hub/mise.toml", hub)?.path)
    }

    /** The folder picks the machine whose mise runs, as it does for the refusal. */
    fun testTrustCommand_runsInTheFolderWhoseConfigWasRefused() = withHome {
        val command = Mise.trustCommand(hub, "/srv/umbrella/mise.toml")

        assertEquals("mise trust /srv/umbrella/mise.toml", command.commandLineString)
        assertEquals(hub, command.workDirectory.toPath())
    }

    /** Before its error, mise can warn, as it does of a new version; after it, it says which mise this is. */
    fun testTrustFailure_isMisesErrorAlone() {
        val stderr = """
            mise WARN  mise version 2026.12.17 available
            mise ERROR Path does not exist: /srv/hub/mise.toml
            mise resolves this to a trust root before recording anything.
            mise ERROR Version: 2026.10.22 linux-x64 (2026-10-28)
        """.trimIndent()

        assertEquals("Path does not exist: /srv/hub/mise.toml", Mise.trustFailure(ProcessOutput("", stderr, 1, false, false)))
        assertEquals(
            "no line says it is the error",
            "error: unrecognized subcommand 'trust'",
            Mise.trustFailure(ProcessOutput("", "mise WARN  old\nerror: unrecognized subcommand 'trust'\n", 2, false, false)),
        )
        assertEquals("mise says nothing", "mise exited with code 3.", Mise.trustFailure(ProcessOutput("", "", 3, false, false)))
    }

    fun testTrustFailure_aMiseThatDoesNotAnswer() {
        assertEquals("mise didn't answer in time.", Mise.trustFailure(ProcessOutput("", "", -1, true, false)))
    }

    fun testTrustFailure_noneOnceTrustedWhateverMiseWarnsOf() {
        assertNull(Mise.trustFailure(ProcessOutput("", "mise WARN  mise version 2026.12.17 available\n", 0, false, false)))
    }

    /** The IDE says why it can't start mise: here, its folder is gone. */
    fun testTrust_aMiseThatCannotStart() = withHome {
        val gone = hub.resolve("gone")

        expectWarnings(Mise::class.java, Regex("mise trust failed in .*")) {
            val failure = Mise.trust(gone, "/srv/umbrella/mise.toml")

            assertTrue("$failure", failure.orEmpty().contains("$gone"))
        }
    }

    private fun installWsl(service: WslCompatService = MockWslCompatService()) =
        ApplicationManager.getApplication().replaceService(WslCompatService::class.java, service, testRootDisposable)
}
