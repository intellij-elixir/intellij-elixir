package org.elixir_lang.tool_manager

import com.intellij.notification.Notification
import com.intellij.notification.Notifications
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PsiTestUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.FakeToolManager
import org.elixir_lang.sdk.choice.dispatchForAWhile
import org.elixir_lang.status_bar_widget.ElixirEditorBasedSdkWidget
import org.elixir_lang.trust.untrusted
import java.util.Collections

/** Trusting the project shows the SDK notice again only when what the chosen tool manager found changes it. */
class ToolManagerNoticeTest : HeavyTestCase() {
    private val mise = FakeToolManager()
    private val notices: MutableList<Notification> = Collections.synchronizedList(mutableListOf())
    private val shown: List<String> get() = synchronized(notices) { notices.map { it.content } }
    private lateinit var scope: CoroutineScope

    override fun setUp() {
        super.setUp()
        scope = CoroutineScope(SupervisorJob())
        mise.install(testRootDisposable)
        mise.answer = { ToolManagerResult.Error(mise.name, MISE_ERROR) }
        PsiTestUtil.addContentRoot(elixirModule("app"), tempDir.createVirtualDir())
        ToolManagerSettings.adopt(project, ToolManagerOptIns(mise.name, environment = false))
        project.messageBus.connect(testRootDisposable).subscribe(
            Notifications.TOPIC,
            object : Notifications {
                override fun notify(notification: Notification) {
                    notices.add(notification)
                }
            },
        )
    }

    override fun tearDown() {
        try {
            scope.cancel("test tearDown")
        } finally {
            super.tearDown()
        }
    }

    fun testTrustingTheProjectShowsWhatTheChosenToolManagerFound() {
        untrusted(project) {
            showTheUntrustedNotice()
            assertFalse("precondition: no tool manager runs untrusted", shown.any { MISE_ERROR in it })
        }

        SdkFixtures.waitUntil("the SDK notice says what mise found") { shown.any { MISE_ERROR in it } }
    }

    fun testTrustingTheProjectBringsBackNoClearedNoticeWhenTheChosenToolManagerFindsNothing() {
        mise.answer = { null }
        untrusted(project) {
            showTheUntrustedNotice()
            // The user clears it, as Clear All does; while it is live, the widget never shows an identical one beside it.
            synchronized(notices) { notices.toList() }.forEach(Notification::expire)
        }
        val untrustedNotices = shown

        // A scan that finds nothing publishes no analysis, so the widget looks again only on a later change, such as a module.
        val another = tempDir.createVirtualDir()
        PsiTestUtil.addContentRoot(elixirModule("other"), another)
        SdkFixtures.waitUntil("mise is asked about the new module") { synchronized(mise.asked) { another.toNioPath() in mise.asked } }
        // Past the widget's notice debounce, so a second notice would have been shown.
        dispatchForAWhile(millis = 2_000)

        assertEquals(untrustedNotices, shown)
    }

    private fun showTheUntrustedNotice() {
        // The analyser hears every scan only once it exists; tests run no startup activity, which starts the service.
        ToolManagerSdkAnalyser.getInstance(project)
        Disposer.register(testRootDisposable, ElixirEditorBasedSdkWidget(project, scope))
        ToolManagerSdkCheckerService.getInstance(project)

        SdkFixtures.waitUntil("the untrusted project's SDK notice") { shown.isNotEmpty() }
    }

    private companion object {
        const val MISE_ERROR = "mise's config here is not trusted"
    }
}
