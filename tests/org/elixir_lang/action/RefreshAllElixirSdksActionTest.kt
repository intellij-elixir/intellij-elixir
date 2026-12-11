package org.elixir_lang.action

import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.testFramework.TestActionEvent
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.junit.capturedNotifications
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import java.util.concurrent.CancellationException

class RefreshAllElixirSdksActionTest : PlatformTestCase() {
    fun testACancelledRefreshTellsNoFailure() {
        // Reading its home is the refresh's first step, so the refresh is cancelled there once the SDK is in the table.
        var cancelling = false
        val cancelledWhileRead = object : ProjectJdkImpl("A", ElixirSdkType.instance) {
            override fun getHomePath(): String? = if (cancelling) throw ProcessCanceledException() else super.getHomePath()
        }
        SdkFixtures.register(cancelledWhileRead, testRootDisposable)
        cancelling = true
        var thrown: Throwable? = null

        val notices = capturedNotifications(project) {
            thrown = runCatching {
                RefreshAllElixirSdksAction().actionPerformed(TestActionEvent.createTestEvent(SimpleDataContext.getProjectContext(project)))
            }.exceptionOrNull()
        }
        cancelling = false

        assertEquals("a cancelled refresh tells nothing", emptyList<String>(), notices.map { "${it.title}: ${it.content}" })
        assertInstanceOf(thrown, CancellationException::class.java)
    }
}
