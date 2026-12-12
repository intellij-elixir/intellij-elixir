package org.elixir_lang.tool_manager

import com.intellij.notification.Notification
import com.intellij.openapi.components.service
import com.intellij.testFramework.PsiTestUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.notifiedOn
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.condition.ProjectSdkConditions
import org.elixir_lang.sdk.condition.rescan
import org.elixir_lang.sdk.condition.widgetSetting
import org.elixir_lang.trust.untrusted
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

/** Trusting the project shows the SDK notice again only when what the chosen tool manager found changes it. */
class ToolManagerNoticeTest : HeavyTestCase() {
    private val mise = FakeToolManager()
    private lateinit var notices: List<Notification>
    // The SDK conditions' notices: the tool manager's and the one saying a module's Elixir SDK isn't valid.
    private val shown: List<String>
        get() = synchronized(notices) { notices.filter { it.groupId in SDK_NOTICES }.map { it.content } }
    // How many tool manager analyses have completed.
    private val analyses = AtomicInteger()

    override fun setUp() {
        super.setUp()
        // The tool manager's notice is told only while the widget's setting is on.
        widgetSetting(on = true)
        mise.install(testRootDisposable)
        mise.answer = { ToolManagerResult.Error(mise.name, MISE_ERROR) }
        PsiTestUtil.addContentRoot(elixirModule("app"), tempDir.createVirtualDir())
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        notices = notifiedOn(project.messageBus, testRootDisposable) { it }
        project.messageBus.connect(testRootDisposable)
            .subscribe(ToolManagerSdkAnalyser.ANALYSIS_TOPIC, ToolManagerAnalysisListener { analyses.incrementAndGet() })
    }

    fun testTrustingTheProjectShowsWhatTheChosenToolManagerFound() {
        untrusted(project) {
            showTheUntrustedNotice()
            assertFalse("precondition: no tool manager runs untrusted", shown.any { MISE_ERROR in it })
        }

        SdkFixtures.waitUntil("the SDK notice says what mise found") { shown.any { MISE_ERROR in it } }
    }

    fun testTrustingTheProjectBringsBackNoClearedNoticeWhenTheChosenToolManagerFindsNothing() {
        // How many analyses had completed when mise was first asked, once trusted.
        val analysedWhenAsked = AtomicInteger(-1)
        mise.answer = {
            analysedWhenAsked.compareAndSet(-1, analyses.get())
            null
        }
        untrusted(project) {
            showTheUntrustedNotice()
            // The user clears it, as Clear All does.
            synchronized(notices) { notices.toList() }.forEach(Notification::expire)
        }
        val untrustedNotices = shown

        SdkFixtures.waitUntil("the analysis of mise's trusted answer") {
            analysedWhenAsked.get() >= 0 && analyses.get() > analysedWhenAsked.get()
        }
        rescan()

        assertEquals(untrustedNotices, shown)
    }

    private fun showTheUntrustedNotice() {
        // The analyser hears every scan only once it exists; tests run no startup activity, which starts the service.
        ToolManagerSdkAnalyser.getInstance(project)
        project.service<ProjectSdkConditions>()
        ToolManagerSdkCheckerService.getInstance(project)

        // The untrusted scan's analysis, not the SDK notice the conditions post without one.
        SdkFixtures.waitUntil("the untrusted project's tool manager analysis") { analyses.get() > 0 }
        rescan()
        assertTrue("the untrusted project's SDK notice", shown.isNotEmpty())
        assertEquals("no tool manager runs untrusted", emptyList<Path>(), mise.asked.toList())
    }

    private companion object {
        const val MISE_ERROR = "mise's config here is not trusted"
        val SDK_NOTICES = setOf("Elixir SDK tool manager", "Elixir SDK not valid")
    }
}
