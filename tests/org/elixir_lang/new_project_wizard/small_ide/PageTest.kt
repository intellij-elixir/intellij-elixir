package org.elixir_lang.new_project_wizard.small_ide

import com.intellij.openapi.application.impl.TestOnlyThreading
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.testFramework.LeakHunter
import com.intellij.testFramework.common.runAll
import com.intellij.util.SystemProperties
import com.intellij.util.ui.UIUtil
import org.elixir_lang.jps.shared.tool_manager.ToolManagerEnvironmentResolver
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.hold
import org.elixir_lang.mix.project.MIX_EXS
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.choice.ENTRY
import org.elixir_lang.sdk.choice.ENVIRONMENT
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.SdkRows
import org.elixir_lang.sdk.choice.dispatchForAWhile
import org.elixir_lang.sdk.choice.pick
import org.elixir_lang.sdk.choice.replaceToolManagerEnvironments
import org.elixir_lang.sdk.choice.shown
import org.elixir_lang.sdk.choice.waitFor
import org.elixir_lang.sdk.choice.working
import org.elixir_lang.sdk.condition.OTP_MISMATCH
import org.elixir_lang.sdk.condition.otpMismatched
import org.elixir_lang.sdk.condition.readOtpMismatch
import org.elixir_lang.sdk.elixir.ElixirVersions
import org.elixir_lang.sdk.elixir.OtpMajor
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.tool_manager.elixirSdksAt
import java.awt.Dimension
import java.awt.image.BufferedImage
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/** The page of "Elixir" in a small IDE's New Project. */
class PageTest : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    private lateinit var notices: MixNewNotices
    private val toolManager = FakeToolManager()

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        SdkFixtures.asSmallIde(testRootDisposable)
        SdkFixtures.detectsElixir(null, testRootDisposable)
        toolManager.install(testRootDisposable)
        notices = MixNewNotices(project, testRootDisposable)
    }

    override fun tearDown() = runAll({ table.restore() }, { super.tearDown() })

    fun testThePageIsLaidOutWithNoElixirSdk() {
        val page = page()
        page.waitForRefusal(NO_SDK)

        page.panel.size = Dimension(700, 600)
        UIUtil.layoutRecursively(page.panel)
        val image = BufferedImage(700, 600, BufferedImage.TYPE_INT_ARGB)
        page.panel.paint(image.createGraphics())

        assertTrue("the SDK field has no size", page.row.combo.width > 0)
        assertNotNull("the label", page.panel.shown { it == "Elixir SDK:" })
    }

    fun testAPinIsOfferedAndPicked() {
        working("Page newest")
        toolManager.pinsTheOffer()

        val page = page()

        waitForThePin(page)
        page.panel.waitFor(ENVIRONMENT)
        page.waitForCreateOn()
    }

    fun testCreateIsRefusedWithTheReason() {
        val page = page()
        page.waitForRefusal(NO_SDK)

        unpaired()
        page.row.pick("Page unpaired")
        page.waitForRefusal(UNPAIRED)

        working("Page working")
        page.row.pick("Page working")
        page.waitForCreateOn()

        page.step.setLocation(mixProject().toString())
        page.waitForRefusal("already has a Mix project")

        page.step.setLocation(folder().resolve("My App").toString())
        page.create()
        page.waitForRefusal(APP_NAME_RULE)
        assertFalse(page.step.creating)

        page.option("--app").text = "my_app"
        page.waitForCreateOn()
        assertEmpty(page.settings.validateAll().map { it.message })
    }

    fun testALocationPastedWithASpaceBeforeItIsStillInTheHomeFolder() {
        val page = page()

        UIUtil.findComponentsOfType(page.panel, TextFieldWithBrowseButton::class.java).first().text = " ~/my_app"

        assertEquals(Path.of(SystemProperties.getUserHome(), "my_app"), page.step.folder)
    }

    fun testEachChangeOfTheRowChecksThePage() {
        working("Page working")
        unpaired()
        val page = page()
        page.waitForCreateOn()

        page.row.pick("Page unpaired")
        page.waitForRefusal(UNPAIRED)

        page.row.pick("Page working")
        page.waitForCreateOn()
        assertFalse("says ${page.said}", page.says(UNPAIRED))
    }

    fun testAWarningStaysAfterTheNextCheck() {
        val (mismatched) = otpMismatched("Page mismatched")
        val page = page()
        page.row.pick(mismatched.name)
        SdkFixtures.waitUntil("the page warns") { page.says(OTP_MISMATCH) }

        assertTrue(page.step.checkValid())

        assertTrue("says ${page.said}", page.says(OTP_MISMATCH))
        assertTrue(page.createIsOn)
    }

    fun testAWarningComesOnceTheVersionsItIsOfAreRead() {
        val (mismatched, erlang) = otpMismatched("Page mismatched")
        SdkVersionsStore.getInstance().setElixirVersions(mismatched.homePath!!, ElixirVersions("1.20.4", OtpMajor.Known("28")))
        val page = page()
        assertEquals(mismatched.name, page.row.shown)
        page.waitForCreateOn()
        assertFalse("says ${page.said}", page.says(OTP_MISMATCH))

        readOtpMismatch(erlang.homePath!!, mismatched.homePath!!)

        SdkFixtures.waitUntil("the page warns") { page.says(OTP_MISMATCH) }
        assertTrue(page.createIsOn)
    }

    fun testALateErrorGoesOnceItsCauseIsFixed() {
        working("Page working")
        val page = page()
        page.option("--app").text = "Wrong"
        page.create()
        page.waitForRefusal(APP_NAME_RULE)

        page.option("--app").text = "right"
        page.waitForCreateOn()
        assertFalse("says ${page.said}", page.says(APP_NAME_RULE))

        page.option("--app").text = ""
        page.step.setLocation(folder().resolve("Wrong").toString())
        page.create()
        page.waitForRefusal(APP_NAME_RULE)

        page.step.setLocation(folder().resolve("right").toString())
        page.waitForCreateOn()
        assertFalse(page.step.creating)
    }

    fun testAHiddenPageChecksNothingAndIsNotHeld() {
        val page = page()
        page.waitForRefusal(NO_SDK)

        page.hide()
        working("Page late")
        dispatchForAWhile()

        assertFalse("Create is on", page.createIsOn)
        LeakHunter.checkLeak(LeakHunter.allRoots(), SdkRows::class.java)
    }

    fun testAPageShownAgainKeepsItsPick() {
        working("Page older", "1.17.3")
        working("Page newest")
        val location = folder().resolve("app")
        val page = page(location)
        assertEquals("Page newest", page.row.shown)
        page.row.pick("Page older")

        page.hide()
        page.show()

        assertEquals("Page older", page.row.shown)
        assertEquals(location, Path.of(page.step.projectLocation))
        page.waitForCreateOn()
    }

    fun testAPageShownAgainKeepsItsEntryAndEnvironmentBox() {
        working("Page newest")
        toolManager.pinsTheOffer()
        val page = page()
        waitForThePin(page)
        page.panel.waitFor(ENVIRONMENT).doClick()

        page.hide()
        page.show()

        waitForThePin(page)
        assertTrue("the environment box", page.panel.waitFor(ENVIRONMENT).isSelected)
    }

    fun testCreateMakesThePinsSdksOnceAndOnlyAfterItsChecks() {
        val home = toolManager.pinsTheOffer().elixir!!.installPath
        val page = page()
        waitForThePin(page)
        page.waitForCreateOn()

        repeat(3) {
            assertTrue(page.step.checkValid())
            assertEmpty(page.settings.validateAll().map { it.message })
        }
        assertEmpty(elixirSdksAt(home))

        page.settings.apply()

        assertSize(1, elixirSdksAt(home))
    }

    fun testASecondCreateWhileOneRunsStartsNothing() {
        toolManager.pinsTheOffer()
        val runs = HeldRuns()
        val page = page()
        waitForThePin(page)
        page.panel.waitFor(ENVIRONMENT).doClick()

        page.create()
        runs.waitFor(1)
        page.waitForRefusal(BEING_CREATED)
        page.step.setLocation(folder().resolve("another").toString())
        page.waitForRefusal(BEING_CREATED)
        page.step.actionButton.doClick()
        dispatchForAWhile()
        assertEquals("the runs of mix new", 1, runs.count)

        runs.release()
        page.waitForEnd()
        page.waitForCreateOn()
        assertTrue("${notices.said}", notices.said.single().startsWith("mix new failed "))

        runs.hold()
        page.create()
        runs.waitFor(2)
        cancelMixNew(checkNotNull(runs.progress))
        runs.release()
        page.waitForEnd()
        page.waitForCreateOn()
        assertSize(1, notices.said)
    }

    fun testCreateIsOnAgainAfterAPinThatGaveNoSdk() {
        working("Page newest")
        toolManager.pinsWhoseErlangIsGone()
        val page = page()
        waitForThePin(page)

        page.createAndWait()

        page.waitForCreateOn()
        assertEquals("Page newest", page.row.shown)
        assertSaysThePinGaveNoSdk(notices)
    }

    /** The welcome window with no project open shows the page in itself, not in a dialog, so nothing holds the lock there. */
    fun testThePageAndCreateWorkOnAThreadThatHoldsNoLock() {
        toolManager.pinsTheOffer()
        HeldRuns().release()
        val location = folder().resolve("app")

        @Suppress("UnstableApiUsage")
        TestOnlyThreading.releaseTheAcquiredWriteIntentLockThenExecuteActionAndTakeWriteIntentLockBack {
            val page = page(location)
            waitForThePin(page)
            page.panel.waitFor(ENVIRONMENT).doClick()
            page.createAndWait()
            page.waitForCreateOn()
        }

        assertTrue("${notices.said}", notices.said.single().startsWith("mix new failed "))
    }

    /** Runs of `mix new` that wait, as their process starts, for mise's environment, which then fails. */
    private inner class HeldRuns {
        private val started = AtomicInteger()

        @Volatile
        private var latch = CountDownLatch(1)

        @Volatile
        var progress: ProgressIndicator? = null
            private set

        init {
            replaceToolManagerEnvironments(
                testRootDisposable,
                mapOf(
                    toolManager.name to ToolManagerEnvironmentResolver { _, _ ->
                        progress = ProgressManager.getInstance().progressIndicator
                        started.incrementAndGet()
                        latch.hold()
                        throw IOException("no environment")
                    },
                ),
            )
        }

        val count: Int get() = started.get()

        fun waitFor(runs: Int) = SdkFixtures.waitUntil("run $runs of mix new has started") { count == runs }

        fun hold() {
            latch = CountDownLatch(1)
        }

        fun release() = latch.countDown()
    }

    private fun page(location: Path = folder().resolve("app")): ShownPage = ShownPage(location, testRootDisposable)

    private fun waitForThePin(page: ShownPage) = SdkFixtures.waitUntil("mise's entry is picked") { page.row.shown == ENTRY }

    private fun folder(): Path = tempDir.createVirtualDir().toNioPath()

    private fun mixProject(): Path = folder().resolve("app").createDirectories().also { it.resolve("mix.exs").writeText(MIX_EXS) }

    private fun unpaired(): Sdk = SdkFixtures.register(SdkFixtures.elixirSdk("Page unpaired", elixirInstall("1.18.4", "27")))

    private companion object {
        const val UNPAIRED = "Internal Erlang SDK is not configured. Set it before picking this Elixir SDK."
        const val APP_NAME_RULE = "Application name must start with a lowercase ASCII letter"
        const val BEING_CREATED = "The project is being created."
    }
}
