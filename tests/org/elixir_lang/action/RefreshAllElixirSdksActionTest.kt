package org.elixir_lang.action

import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.common.runAll
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.junit.capturedNotifications
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.elixir.ElixirVersions
import org.elixir_lang.sdk.elixir.OtpMajor
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import java.util.concurrent.CancellationException
import org.elixir_lang.sdk.erlang_dependent.SdkAdditionalData

class RefreshAllElixirSdksActionTest : PlatformTestCase() {
    override fun tearDown() = runAll(
        { SdkVersionsStore.getInstance().clearForTests() },
        { super.tearDown() },
    )

    fun testTheOtpMismatchWarningNamesItsElixirSdksByName() {
        val erlangHome = fakeHome("erlang/25.3")
        val erlang = SdkFixtures.register(SdkFixtures.erlangSdk("Refresh Erlang", erlangHome), testRootDisposable)
        SdkVersionsStore.getInstance().setOtpVersion(erlangHome, "25.3")
        builtForOtp27("Refresh Elixir C", erlang)
        builtForOtp27("refresh elixir b", erlang)

        val notices = capturedNotifications(project) { refreshAll() }

        assertEquals(
            listOf(
                "'refresh elixir b' compiled for OTP 27 but paired with OTP 25",
                "'Refresh Elixir C' compiled for OTP 27 but paired with OTP 25",
            ),
            notices.single { it.content.startsWith("OTP version mismatches") }.content.lines()
                .filter { it.startsWith("  • ") }.map { it.removePrefix("  • ") },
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

    private fun refreshAll() =
        RefreshAllElixirSdksAction().actionPerformed(TestActionEvent.createTestEvent(SimpleDataContext.getProjectContext(project)))

    /** An Elixir SDK [name], built for OTP 27, paired with [erlang]. */
    private fun builtForOtp27(name: String, erlang: Sdk) {
        val home = fakeHome("elixir/$name")
        val sdk = SdkFixtures.register(SdkFixtures.elixirSdk(name, home), testRootDisposable)
        SdkFixtures.commit(sdk, SdkAdditionalData(erlang, sdk))
        SdkVersionsStore.getInstance().setElixirVersions(home, ElixirVersions("1.16.3", OtpMajor.Known("27")))
    }
}
