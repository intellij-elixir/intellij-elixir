package org.elixir_lang.facet

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.registerOrReplaceServiceInstance
import com.intellij.testFramework.runInEdtAndWait
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.facet.sdks.SdksPage
import org.elixir_lang.sdk.ProcessOutput
import org.elixir_lang.sdk.RecordedCommits
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.codePaths
import org.elixir_lang.sdk.SdkFixtures.codePathsUnder
import org.elixir_lang.sdk.elixir.ElixirSdkMutation
import org.elixir_lang.sdk.elixir.ElixirSdkPathFlow
import org.elixir_lang.sdk.erlang_dependent.SdkAdditionalData
import org.elixir_lang.sdk.erlang_dependent.Type.Companion.ERLANG_SDK_KEY
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.RecordedReads
import org.elixir_lang.sdk.wsl.WslCompatService
import org.elixir_lang.util.WriteActions
import java.util.concurrent.Callable
import org.elixir_lang.facet.sdks.elixir.Configurable as ElixirSdksConfigurable

class SdksServiceApplyTest : PlatformTestCase() {
    private val pages = mutableListOf<SdksPage>()

    override fun runInDispatchThread(): Boolean = false

    override fun setUp() {
        super.setUp()
        ProcessOutput.isSmallIdeOverride = true
        ApplicationManager.getApplication().registerOrReplaceServiceInstance(
            WslCompatService::class.java,
            MockWslCompatService(),
            testRootDisposable,
        )
        SdksService.getInstance()!!.resetForTests()
    }

    override fun tearDown() {
        try {
            runInEdtAndWait { pages.toList().forEach(SdksPage::cancel) }
            ProcessOutput.isSmallIdeOverride = null
            SdksService.getInstance()!!.resetForTests()
        } finally {
            super.tearDown()
        }
    }

    /** A Settings tab's Save Changes applies on the EDT holding no lock, where the modal dialog's Apply holds write-intent. */
    fun testSavingFromASettingsTabKeepsThePairing() {
        val e1Home = SdkFixtures.erlangHomeWithEbin("26", "26.2.5")
        val e2Home = SdkFixtures.erlangHomeWithEbin("27", "27.3.4")
        val xHome = SdkFixtures.elixirHome("1.18.4")
        runInEdtAndWait {
            val e1 = register(SdkFixtures.erlangSdk(E1, e1Home))
            register(SdkFixtures.erlangSdk(E2, e2Home))
            val x = register(SdkFixtures.elixirSdk(X, xHome))
            SdkFixtures.commitPairing(x, e1)
            SdksService.getInstance()!!.resetForTests()
            SdksService.getInstance()!!.getModel().let { model ->
                // As the SDKs page's Erlang combo applies a new pairing to the model's copy.
                WriteActions.runWriteAction {
                    ElixirSdkMutation.applyDependencySelection(
                        elixirSdk = model.findSdk(X)!!,
                        erlangSdk = model.findSdk(E2),
                        suppressOtpMismatchWarning = false,
                    )
                }
            }
        }

        runInEdtAndWait(writeIntent = false) {
            assertFalse("a Settings tab's click holds no lock", ApplicationManager.getApplication().isReadAccessAllowed)
            SdksService.getInstance()!!.apply()
        }

        val stored = ReadAction.nonBlocking(Callable {
            SdkFixtures.persistedElixirData(ProjectJdkTable.getInstance().findJdk(X)!!)?.getErlangSdkName()
        }).executeSynchronously()
        assertEquals(E2, stored)
    }

    /**
     * A Settings tab closes on the EDT holding no lock, where the modal dialog's Cancel holds write-intent: closed after its
     * Apply was refused, it refreshes from the table the edit that Apply left in the shared copy.
     */
    fun testClosingASettingsTabRefreshesWhatItsRefusedApplyLeft() {
        val xHome = elixirInstall("1.18.4", "27")
        lateinit var x: Sdk
        lateinit var page: SdksPage
        runInEdtAndWait {
            x = register(SdkFixtures.elixirSdk(X, xHome)).also { SdkFixtures.commit(it, SdkAdditionalData(it)) }
            SdksService.getInstance()!!.resetForTests()
            page = SdksPage(ElixirSdksConfigurable(), pages)
            page.rename(x, RENAMED)
            assertThrows(ConfigurationException::class.java) { page.apply() }
        }

        runInEdtAndWait(writeIntent = false) {
            assertFalse("a Settings tab's close holds no lock", ApplicationManager.getApplication().isReadAccessAllowed)
            page.cancel()
        }

        runInEdtAndWait { assertEquals(X, SdksPage.copy(x).name) }
    }

    /** Another project's Settings tab may have the shared model's SDKs open too. */
    fun testClosingASettingsTabAfterARefusedApplyRefreshesAnotherOpenPage() {
        val xHome = elixirInstall("1.18.4", "27")
        lateinit var other: SdksPage
        lateinit var page: SdksPage
        runInEdtAndWait {
            val (_, paired) = SdkFixtures.pairedInTable(PAIRED, add = ::register)
            val x = register(SdkFixtures.elixirSdk(X, xHome)).also { SdkFixtures.commit(it, SdkAdditionalData(it)) }
            SdksService.getInstance()!!.resetForTests()
            other = SdksPage(ElixirSdksConfigurable(), pages).also { it.select(paired) }
            page = SdksPage(ElixirSdksConfigurable(), pages)
            page.rename(x, RENAMED)
            assertThrows(ConfigurationException::class.java) { page.apply() }
            assertContainsElements(other.listed(), RENAMED)
        }

        runInEdtAndWait(writeIntent = false) { page.cancel() }

        runInEdtAndWait { assertSameElements(other.listed(), PAIRED, X) }
    }

    fun testClosingASettingsTabTakesTheErlangSdkItAddedOffAnotherOpenPage() {
        lateinit var paired: Pair<Sdk, Sdk>
        lateinit var other: SdksPage
        lateinit var page: SdksPage
        runInEdtAndWait {
            paired = SdkFixtures.pairedInTable(PAIRED, add = ::register)
            SdksService.getInstance()!!.resetForTests()
            val copy = SdksPage.copy(paired.second)
            page = SdksPage(ElixirSdksConfigurable(), pages)
            other = SdksPage(ElixirSdksConfigurable(), pages)
            other.pickErlang(copy, page.addErlangInField(copy, E2, SdkFixtures.erlangHomeWithEbin("26", "26.2.5")))
            assertEquals(E2, other.shownErlang(copy)?.name)
        }

        runInEdtAndWait(writeIntent = false) { page.cancel() }

        runInEdtAndWait { assertShowsStoredPairing(other, paired) }
    }

    fun testClosingASettingsTabTakesAnErlangSdkTheTableLostOffAnotherOpenPage() {
        lateinit var paired: Pair<Sdk, Sdk>
        lateinit var picked: Sdk
        lateinit var other: SdksPage
        lateinit var page: SdksPage
        runInEdtAndWait {
            paired = SdkFixtures.pairedInTable(PAIRED, add = ::register)
            picked = register(SdkFixtures.erlangSdk(E2, SdkFixtures.erlangHomeWithEbin("26", "26.2.5")))
            val x = register(SdkFixtures.elixirSdk(X, elixirInstall("1.18.4", "27")))
            SdksService.getInstance()!!.resetForTests()
            page = SdksPage(ElixirSdksConfigurable(), pages)
            other = SdksPage(ElixirSdksConfigurable(), pages)
            page.rename(x, RENAMED)
            other.pickErlang(paired.second, picked)
        }

        runInEdtAndWait(writeIntent = false) {
            WriteAction.run<Throwable> { ProjectJdkTable.getInstance().removeJdk(picked) }
            page.cancel()
        }

        runInEdtAndWait { assertShowsStoredPairing(other, paired) }
    }

    private fun assertShowsStoredPairing(page: SdksPage, paired: Pair<Sdk, Sdk>) {
        val (erlangSdk, elixirSdk) = paired
        assertSame(SdksPage.copy(erlangSdk), page.shownErlang(SdksPage.copy(elixirSdk)))
    }

    /** The service's own pass is queued ahead of the repair's, so it is the one that sets the paths up. */
    fun testAQueuedPassReadsThePlanOffTheEdt() {
        val reads = RecordedReads().install(testRootDisposable)
        val newHome = SdkFixtures.erlangHomeWithEbin("28", "28.3.1")
        runInEdtAndWait {
            val (erlang, elixir) = SdkFixtures.pairedInTable(X, add = ::register)
            SdksService.getInstance()!!.resetForTests()
            val copy = SdksPage.copy(elixir)
            SdkFixtures.settle()
            val oldHome = erlang.homePath!!
            reads.clear()

            SdkFixtures.commit(elixir) { versionString = "touched" }
            SdkFixtures.moveHome(erlang, newHome)
            SdkFixtures.waitUntil("the copy follows") { codePathsUnder(copy, newHome) == codePaths(erlang) }

            SdkFixtures.assertCodePathsFollowed(elixir, erlang, oldHome)
            assertEquals(RecordedReads.IN_THE_BACKGROUND, reads.of(elixir.homePath!!))
            assertNull("left set, it wins over the stored pairing at the next set-up", elixir.getUserData(ERLANG_SDK_KEY))
        }
    }

    /** A Settings tab is not modal, so its Save Changes can land between a queued pass's read and its commit. */
    fun testASaveDuringAHeldPassKeepsTheAddedPath() {
        val reads = RecordedReads().install(testRootDisposable)
        val newHome = SdkFixtures.erlangHomeWithEbin("28", "28.3.1")
        lateinit var erlang: Sdk
        lateinit var elixir: Sdk
        lateinit var oldHome: String
        lateinit var added: VirtualFile
        lateinit var page: SdksPage
        lateinit var held: RecordedReads.Held
        runInEdtAndWait {
            SdkFixtures.pairedInTable(X, add = ::register).let { (first, second) ->
                erlang = first
                elixir = second
            }
            SdksService.getInstance()!!.resetForTests()
            page = SdksPage(ElixirSdksConfigurable(), pages)
            added = SdkFixtures.addedRoot()
            SdkFixtures.settle()
            oldHome = erlang.homePath!!

            // The repair's own pass and the service's.
            held = reads.hold(elixir.homePath!!, 2)
            SdkFixtures.moveHome(erlang, newHome)
            SdkFixtures.waitUntil("each pass is reading") {
                held.arrived > 0 && held.arrived == service<ElixirSdkPathFlow>().jobs().size
            }
            page.addClassPath(elixir, added)
        }

        runInEdtAndWait(writeIntent = false) { page.apply() }

        runInEdtAndWait {
            val commits = RecordedCommits(listOf(elixir), testRootDisposable)
            held.release()
            SdkFixtures.settle()

            assertEquals("the added path", listOf(added.path), codePathsUnder(elixir, added.path))
            SdkFixtures.assertCodePathsFollowed(elixir, erlang, oldHome)
            assertEquals("commits after the save", emptyList<Int>(), commits.writeActions)
        }
    }

    private fun register(sdk: Sdk): Sdk = SdkFixtures.register(sdk, testRootDisposable)

    private companion object {
        const val E1 = "Tab Save Erlang 1"
        const val E2 = "Tab Save Erlang 2"
        const val X = "Tab Save Elixir"
        const val PAIRED = "Tab Save Paired"
        const val RENAMED = "Tab Save Renamed"
    }
}
