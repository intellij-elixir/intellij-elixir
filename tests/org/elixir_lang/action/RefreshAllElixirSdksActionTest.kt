package org.elixir_lang.action

import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.common.runAll
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.junit.asShown
import org.elixir_lang.junit.capturedNotifications
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.condition.assertSetUpFromItsLib
import org.elixir_lang.sdk.condition.elixirOn
import org.elixir_lang.sdk.condition.erlang
import org.elixir_lang.sdk.condition.intellijErlang
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import java.util.concurrent.CancellationException

class RefreshAllElixirSdksActionTest : PlatformTestCase() {
    override fun tearDown() = runAll(
        { SdkVersionsStore.getInstance().clearForTests() },
        { super.tearDown() },
    )

    fun testTheOtpMismatchWarningNamesItsElixirSdksByName() {
        val erlang = erlang("Refresh Erlang", install("25", "25.3"))
        elixirOn("Refresh Elixir C", elixirInstall("1.16.3", "27"), erlang)
        elixirOn("refresh elixir b", elixirInstall("1.16.3", "27"), erlang)

        val notices = capturedNotifications(project) { refreshAll() }

        assertEquals(
            listOf(
                "'refresh elixir b': Elixir 1.16.3 was built for Erlang/OTP 27, but its Erlang SDK is Erlang/OTP 25.3.",
                "'Refresh Elixir C': Elixir 1.16.3 was built for Erlang/OTP 27, but its Erlang SDK is Erlang/OTP 25.3.",
            ),
            asShown(notices.single { it.content.startsWith("OTP version mismatches") }.content).lines()
                .filter { it.startsWith("  • ") }.map { it.removePrefix("  • ") },
        )
    }

    /** Its Erlang SDK's home is gone, its versions still read: the SDK can't run, so it has no mismatch to warn of. */
    fun testAnElixirSdkWhoseErlangHomeIsGoneIsWarnedOfNoMismatch() {
        val erlangHome = fakeHome("erlang/25.3")
        val erlang = erlang("Gone Erlang", erlangHome)
        SdkVersionsStore.getInstance().setOtpVersion(erlangHome, "25.3")
        elixirOn("Gone Erlang's Elixir", elixirInstall("1.16.3", "27"), erlang)

        val notices = capturedNotifications(project) { refreshAll() }

        assertEquals(
            "no mismatch warning",
            emptyList<String>(),
            notices.map { it.content }.filter { it.startsWith("OTP version mismatches") },
        )
    }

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
            thrown = runCatching { refreshAll() }.exceptionOrNull()
        }
        cancelling = false

        assertEquals("a cancelled refresh tells nothing", emptyList<String>(), notices.map { "${it.title}: ${it.content}" })
        assertInstanceOf(thrown, CancellationException::class.java)
    }

    /** intellij-erlang's Erlang SDK, paired with an Elixir SDK, is set up again as the plugin's own is. */
    fun testAnIntellijErlangSdkIsSetUpAgain() {
        val erlang = intellijErlang("Refresh all intellij-erlang")
        elixirOn("Refresh all intellij-erlang's Elixir", SdkFixtures.elixirHome("1.18.4"), erlang)

        capturedNotifications(project) { refreshAll() }

        assertSetUpFromItsLib(erlang)
    }

    /** An Erlang SDK no Elixir SDK pairs with yet is one of the IDE's Erlang SDKs all the same, whichever plugin's type it is. */
    fun testAnUnpairedIntellijErlangSdkIsSetUpAgain() {
        val erlang = intellijErlang("Refresh all unpaired intellij-erlang")

        val notices = capturedNotifications(project) { refreshAll() }

        assertSetUpFromItsLib(erlang)
        assertEquals(
            "no warning that none is configured",
            emptyList<String>(),
            notices.map { it.content }.filter { it.startsWith("No Elixir or Erlang SDKs") },
        )
    }

    private fun refreshAll() =
        RefreshAllElixirSdksAction().actionPerformed(TestActionEvent.createTestEvent(SimpleDataContext.getProjectContext(project)))
}
