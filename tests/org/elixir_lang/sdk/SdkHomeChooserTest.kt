package org.elixir_lang.sdk

import com.intellij.execution.wsl.WSLDistribution
import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.runBlockingCancellable
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.PsiTestUtil
import com.intellij.util.concurrency.AppExecutorUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.sdk.erlang_dependent.Asked
import org.elixir_lang.sdk.erlang_dependent.ScriptedFileChooserFactory
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType
import org.elixir_lang.sdk.wsl.RecordedReads
import org.elixir_lang.sdk.wsl.WslCompatServiceImpl
import org.mockito.Mockito
import java.util.concurrent.TimeUnit
import javax.swing.JLabel
import javax.swing.JPanel

class SdkHomeChooserTest : HeavyTestCase() {
    fun testTheErlangSdkTypeCreatesThroughItsOwnDialog() {
        assertTrue(
            "the platform's fallback checks the environment against user.home and rejects every WSL home",
            ErlangSdkType.instance.supportsCustomCreateUI(),
        )
    }

    fun testTheStartFolderWaitsForASlowScan() {
        val home = createTempDirectory().toPath()

        val folder = SdkHomeChooser.startFolder("Erlang SDK", null, createTempDirectory().toPath(), { Thread.sleep(500); listOf(home.toString()) }, emptyList())

        assertEquals("a scan through a WSL distro takes longer than the old 200 ms", path(home.toString()), folder?.path)
    }

    /** A scan through an unresponsive WSL distro may never return; Cancel must still end the wait. */
    fun testWaitingForTheScanEndsWhenCancelled() {
        val neverDone = java.util.concurrent.CompletableFuture<String?>()
        val indicator = com.intellij.openapi.progress.EmptyProgressIndicator()

        // Cancelled once running: runProcess starts the indicator, which clears an earlier cancel.
        assertThrows(com.intellij.openapi.progress.ProcessCanceledException::class.java) {
            ProgressManager.getInstance().runProcess(
                {
                    indicator.cancel()
                    SdkHomeChooser.awaitCancellably(neverDone)
                },
                indicator,
            )
        }
    }

    fun testTheWslHomeIsReadInsideTheScansModalProgress() {
        val distribution = Mockito.mock(WSLDistribution::class.java)
        Mockito.`when`(distribution.userHome).thenAnswer { runBlockingCancellable { "/home/tester" } }
        var home: String? = null

        val finished = SdkHomeChooser.scanUnderProgress("t", { WslCompatServiceImpl().getWslUserHome(distribution) }) { await ->
            val indicator = ProgressManager.getInstance().progressIndicator
            AppExecutorUtil.getAppScheduledExecutorService().schedule({ indicator.cancel() }, 20, TimeUnit.SECONDS)
            home = await()
        }

        assertTrue("the home's read never finished behind the scan's progress", finished)
        assertEquals("/home/tester", home)
    }

    fun testTheStartFolderFallsBackToTheBasePath() {
        val base = createTempDirectory().toPath()

        val folder = SdkHomeChooser.startFolder("Erlang SDK", null, base, { emptyList() }, emptyList())

        assertEquals(path(base.toString()), folder?.path)
    }

    fun testTheNewestHomeNotAlreadyAnSdkIsChosen() {
        val homes = listOf(
            "\\\\wsl.localhost\\IntellijElixirWSLDistribution\\home\\u\\.local\\share\\mise\\installs\\erlang\\29.0",
            "\\\\wsl.localhost\\IntellijElixirWSLDistribution\\home\\u\\.local\\share\\mise\\installs\\erlang\\28.1.1",
            "\\\\wsl.localhost\\IntellijElixirWSLDistribution\\home\\u\\.local\\share\\mise\\installs\\erlang\\28.1",
        )

        val registered = listOf("//wsl.localhost/IntellijElixirWSLDistribution/home/u/.local/share/mise/installs/erlang/29.0")

        val chosen = SdkHomeChooser.firstUnregistered(homes, registered)

        assertEquals(
            "29.0 is registered, spelled as the SDK table stores it",
            "\\\\wsl.localhost\\IntellijElixirWSLDistribution\\home\\u\\.local\\share\\mise\\installs\\erlang\\28.1.1",
            chosen,
        )
    }

    fun testTheNewestHomeIsChosenWhenEveryHomeIsAnSdk() {
        val homes = listOf("/erlang/29.0", "/erlang/28.1")

        val chosen = SdkHomeChooser.firstUnregistered(homes, homes)

        assertEquals("/erlang/29.0", chosen)
    }

    fun testElixirBuildsForTheChosenErlangsOtpComeFirst() {
        val homes = listOf(
            "/elixir/1.20.4-otp-29",
            "/elixir/1.20.4-otp-28",
            "/elixir/1.20.4-otp-27",
            "/elixir/1.20.4",
            "/elixir/1.19.5-otp-28",
        )

        val preferred = SdkHomeChooser.preferringOtp(homes, 28)

        assertEquals(
            "that OTP's builds, newest first, then older OTPs a newer one runs, then unknown, then newer OTPs",
            listOf(
                "/elixir/1.20.4-otp-28",
                "/elixir/1.19.5-otp-28",
                "/elixir/1.20.4-otp-27",
                "/elixir/1.20.4",
                "/elixir/1.20.4-otp-29",
            ),
            preferred,
        )
    }

    fun testWithNoErlangChosenTheOrderIsNewestFirst() {
        val homes = listOf("/elixir/1.20.4-otp-29", "/elixir/1.20.4-otp-28")

        assertEquals(homes, SdkHomeChooser.preferringOtp(homes, null))
    }

    fun testTheSdkHomeChooserIsAlwaysIntelliJs() {
        assertTrue(
            "the native Windows and macOS dialogs may ignore the start folder",
            SdkHomeChooser.chooserDescriptor(ErlangSdkType.instance).isForcedToUseIdeaFileChooser,
        )
        assertFalse(ErlangSdkType.instance.homeChooserDescriptor.isForcedToUseIdeaFileChooser)
    }

    fun testTheChooserValidatesAHomeOffTheEdt() {
        val home = install("27", "27.3.4")
        val folder = LocalFileSystem.getInstance().refreshAndFindFileByPath(home)!!
        val reads = RecordedReads().install(testRootDisposable)

        ErlangSdkType.instance.homeChooserDescriptor.validateSelectedFiles(arrayOf(folder))

        assertEquals(RecordedReads.IN_THE_BACKGROUND, reads.of(home))
    }

    /** `validateSelectedFiles` refuses a folder by throwing, with the message the chooser shows. */
    fun testTheChooserRefusesAFolderThatIsNoHome() {
        val folder = tempDir.createVirtualDir()

        val refusal = runCatching { ErlangSdkType.instance.homeChooserDescriptor.validateSelectedFiles(arrayOf(folder)) }

        assertEquals(
            "The selected directory is not a valid home for ${ErlangSdkType.instance.presentableName}",
            refusal.exceptionOrNull()?.message,
        )
    }

    fun testCancellingTheHomeCheckChoosesNothing() {
        val home = createTempDirectory().path
        ScriptedFileChooserFactory(Asked(), home).install(testRootDisposable)
        val chosen = mutableListOf<String>()

        SdkHomeChooser.chooseSdkHome(CancellingHomeCheck(), null) { chosen += it }

        assertEmpty(chosen)
    }

    /** With nothing found and no folder of its own, the chooser opens at the project of the window it is opened from. */
    fun testTheBasePathIsTheOpenProject() {
        HeadlessDataManager.fallbackToProductionDataManager(testRootDisposable)
        val root = tempDir.createVirtualDir()
        PsiTestUtil.addContentRoot(module, root)
        val window = object : JPanel(), UiDataProvider {
            override fun uiDataSnapshot(sink: DataSink) {
                sink[CommonDataKeys.PROJECT] = project
            }
        }
        val parent = JLabel().also(window::add)

        val folder = SdkHomeChooser.startFolder("Erlang SDK", parent, null, { emptyList() }, emptyList())

        assertEquals(path(project.guessProjectDir()!!.path), folder?.path)
    }

    private fun path(path: String): String = FileUtil.toSystemIndependentName(path)

    /** Cancels the "Checking SDK home" progress from inside its check, as its Cancel button does. */
    private class CancellingHomeCheck : StubSdkType("Cancelling home check") {
        override fun isValidSdkHome(path: String): Boolean {
            ProgressManager.getInstance().progressIndicator.cancel()
            ProgressManager.checkCanceled()
            return true
        }
    }
}
