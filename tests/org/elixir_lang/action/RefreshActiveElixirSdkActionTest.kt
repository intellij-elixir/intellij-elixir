package org.elixir_lang.action

import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.junit.capturedNotifications
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import java.util.concurrent.CancellationException

class RefreshActiveElixirSdkActionTest : PlatformTestCase() {
    private val sdks: List<Sdk> get() = listOf("A", "B").map { ProjectJdkImpl(it, ElixirSdkType.instance) }

    fun testOneSdkFailingLeavesTheOthersToRefresh() {
        val tried = mutableListOf<String>()

        val count = setUpPathsAgain(sdks) {
            tried += it.name
            if (it.name == "A") error("A's home can't be read")
        }

        assertEquals(listOf("A", "B"), tried)
        assertEquals(1, count)
    }

    fun testACancelledRefreshStopsAtOnce() {
        val tried = mutableListOf<String>()

        assertThrows(ProcessCanceledException::class.java) {
            setUpPathsAgain(sdks) {
                tried += it.name
                throw ProcessCanceledException()
            }
        }
        assertEquals("no SDK is set up once the refresh is cancelled", listOf("A"), tried)
    }

    fun testACancelledRefreshTellsNoFailure() {
        // Reading its home is the refresh's first step, so the refresh is cancelled there.
        val cancelledWhileRead = object : ProjectJdkImpl("A", ElixirSdkType.instance) {
            override fun getHomePath(): String = throw ProcessCanceledException()
        }
        var thrown: Throwable? = null

        val notices = capturedNotifications(project) {
            thrown = runCatching { refreshElixirSdks(project, setOf(cancelledWhileRead)) }.exceptionOrNull()
        }

        assertEquals("a cancelled refresh tells nothing", emptyList<String>(), notices.map { "${it.title}: ${it.content}" })
        assertInstanceOf(thrown, CancellationException::class.java)
    }
}
