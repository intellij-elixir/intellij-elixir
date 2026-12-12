package org.elixir_lang.action

import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.testFramework.UsefulTestCase
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.junit.capturedNotifications
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.StubSdkType
import org.elixir_lang.sdk.condition.assertSetUpFromItsLib
import org.elixir_lang.sdk.condition.elixirOn
import org.elixir_lang.sdk.condition.intellijErlang
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import java.util.concurrent.CancellationException

class RefreshActiveElixirSdkActionTest : PlatformTestCase() {
    fun testOneSdkFailingLeavesTheOthersToRefresh() {
        val tried = mutableListOf<String>()

        val count = setUpPathsAgain(
            sdks {
                tried += it.name
                if (it.name == "A") error("A's home can't be read")
            },
        )

        assertEquals(listOf("A", "B"), tried)
        assertEquals(1, count)
    }

    fun testACancelledRefreshStopsAtOnce() {
        val tried = mutableListOf<String>()

        assertThrows(ProcessCanceledException::class.java) {
            setUpPathsAgain(
                sdks {
                    tried += it.name
                    throw ProcessCanceledException()
                },
            )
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

    /** intellij-erlang's Erlang SDK, paired with an Elixir SDK, is set up again as the plugin's own is. */
    fun testAnIntellijErlangSdkIsSetUpAgain() {
        val erlang = intellijErlang("Refresh intellij-erlang")
        val elixir = elixirOn("Refresh intellij-erlang's Elixir", SdkFixtures.elixirHome("1.18.4"), erlang)

        capturedNotifications(project) { refreshElixirSdks(project, setOf(elixir)) }

        assertSetUpFromItsLib(erlang)
    }
}

/** SDKs "A" and "B" of a type whose setup is [setUp], registered for the test, as an SDK finds its type by name. */
private fun UsefulTestCase.sdks(setUp: (Sdk) -> Unit): List<Sdk> {
    val type = object : StubSdkType("Set up by the test") {
        override fun setupSdkPaths(sdk: Sdk) = setUp(sdk)
    }
    SdkType.EP_NAME.point.registerExtension(type, testRootDisposable)
    return listOf("A", "B").map { ProjectJdkImpl(it, type) }
}
