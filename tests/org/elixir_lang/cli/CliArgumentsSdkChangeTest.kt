package org.elixir_lang.cli

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.registerOrReplaceServiceInstance
import org.elixir_lang.Mix
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.jps.shared.cli.CliTool
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.erlang_dependent.ElixirSdkSnapshot
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.effectiveOS
import org.elixir_lang.sdk.wsl.WslCompatService
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import org.elixir_lang.jps.shared.cli.CliArguments as SharedCliArguments

/** An Elixir SDK changed while its command line is being built gives a command line of one installation, not of both. */
class CliArgumentsSdkChangeTest : PlatformTestCase() {
    private lateinit var erlangSdk: Sdk
    private lateinit var elixirSdk: Sdk

    override fun setUp() {
        super.setUp()
        // A version before 1.15 lists the home's libraries, so the old home has one for arguments mixing it with the new version.
        SdkFixtures.writeElixirApp(File(OLD_HOME), "1.18.4")
        SdkFixtures.writeElixirApp(File(NEW_HOME), "1.14.5")
        val (erlang, elixir) = SdkFixtures.pairedInTable("Changing Elixir", add = { SdkFixtures.register(it, testRootDisposable) })
        erlangSdk = erlang
        elixirSdk = elixir
        SdkFixtures.commit(elixirSdk) { homePath = OLD_HOME }
    }

    fun testArguments() {
        val expected = SharedCliArguments.args(
            OLD_HOME, "1.18.4", erlangSdk.homePath!!, CliTool.MIX, emptyList(), emptyList(), effectiveOS(elixirSdk.homePath), true,
        )

        val snapshot = ElixirSdkSnapshot.of(elixirSdk)
        changeTheSdk()

        assertEquals(expected, onPooledThread { CliArguments.argsOrThrow(snapshot, CliTool.MIX) })
    }

    fun testTheArgumentsAreOfTheHomesVersion() {
        // As saved before the home was upgraded in place.
        SdkFixtures.commit(elixirSdk) { versionString = "1.14.5" }
        val expected = SharedCliArguments.args(
            OLD_HOME, "1.18.4", erlangSdk.homePath!!, CliTool.MIX, emptyList(), emptyList(), effectiveOS(elixirSdk.homePath), true,
        )

        assertEquals(expected, onPooledThread { CliArguments.argsOrThrow(ElixirSdkSnapshot.of(elixirSdk), CliTool.MIX) })
    }

    fun testTheVersionIsOfTheHomeTheSdkMovedToWhileTheOldOneWasRead() {
        val changed = AtomicBoolean()
        ApplicationManager.getApplication().registerOrReplaceServiceInstance(
            WslCompatService::class.java,
            object : WslCompatService by MockWslCompatService() {
                override fun canonicalizePath(path: String): String {
                    if (File(path) == File(OLD_HOME) && changed.compareAndSet(false, true)) changeTheSdk()
                    return path
                }
            },
            testRootDisposable,
        )

        val snapshot = onPooledThread { ElixirSdkSnapshot.of(elixirSdk) }

        assertTrue("the SDK was not changed while its old home was read", changed.get())
        assertEquals(File(NEW_HOME) to "1.14.5", File(snapshot.elixirHomeOrThrow()) to snapshot.elixirVersion)
    }

    fun testMix() = assertOfTheOldHome(
        whileTheSdkChangesAsTheWorkingDirectoryIsProbed { workingDirectory ->
            Mix.commandLine(emptyMap(), workingDirectory, elixirSdk, project = project)
        },
    )

    fun testIExMix() = assertOfTheOldHome(
        whileTheSdkChangesAsTheWorkingDirectoryIsProbed { workingDirectory ->
            org.elixir_lang.iex.Mix.commandLine(emptyMap(), workingDirectory, elixirSdk, emptyList(), emptyList(), project)
        },
    )

    private fun assertOfTheOldHome(commandLine: GeneralCommandLine) {
        val environment = commandLine.effectiveEnvironment
        assertEquals(File(OLD_HOME, ".mix").absolutePath, environment["MIX_HOME"])
        val strings = buildList {
            add(commandLine.exePath)
            addAll(commandLine.parametersList.list)
            addAll(environment.values)
        }
        assertEmpty(strings.filter { NEW_HOME in it })
    }

    /** Gives the Elixir SDK the new home, of another version. */
    private fun changeTheSdk() = ApplicationManager.getApplication().invokeAndWait {
        SdkFixtures.commit(elixirSdk) { homePath = NEW_HOME }
    }

    /** Builds a command line in a working directory, changing the SDK as that directory is probed, after the SDK is read. */
    private fun <T> whileTheSdkChangesAsTheWorkingDirectoryIsProbed(build: (workingDirectory: String) -> T): T {
        val workingDirectory = FileUtil.createTempDirectory("sdk-change", null, true).path
        val changed = AtomicBoolean()
        ApplicationManager.getApplication().registerOrReplaceServiceInstance(
            WslCompatService::class.java,
            object : WslCompatService by MockWslCompatService() {
                override fun requireReachable(path: String, what: String) {
                    if (path == workingDirectory && changed.compareAndSet(false, true)) {
                        // A commit waits for a read lock held here, so it would hang rather than fail.
                        assertFalse("the working directory was probed under a read lock", ApplicationManager.getApplication().isReadAccessAllowed)
                        changeTheSdk()
                    }
                }
            },
            testRootDisposable,
        )

        val built = onPooledThread { runCatching { build(workingDirectory) } }.getOrThrow()

        assertTrue("the SDK was not changed while its command line was built", changed.get())
        return built
    }

    private companion object {
        val OLD_HOME: String = SdkFixtures.fakeHome(".asdf/installs/elixir/1.18.4")
        val NEW_HOME: String = SdkFixtures.fakeHome(".asdf/installs/elixir/1.14.5")
    }
}
