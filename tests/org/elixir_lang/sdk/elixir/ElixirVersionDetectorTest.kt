package org.elixir_lang.sdk.elixir

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.testFramework.registerOrReplaceServiceInstance
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.junit.onPooledThread
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.wsl.MockWslCompatService
import org.elixir_lang.sdk.wsl.WslCompatService
import java.nio.file.Files

/**
 * Tests for [ElixirVersionDetector]'s read of a home's `elixir.app`; [ElixirAppVersionTest] covers its parse.
 *
 * Each test creates a temporary directory tree so no real Elixir installation is required.
 */
class ElixirVersionDetectorTest : PlatformTestCase() {

    override fun setUp() {
        super.setUp()
        // MockWslCompatService returns paths unchanged (identity transform)
        ApplicationManager.getApplication().registerOrReplaceServiceInstance(
            WslCompatService::class.java,
            MockWslCompatService(),
            testRootDisposable,
        )
    }

    fun testElixirVersion_simpleVersion() {
        val sdkHome = SdkFixtures.elixirHome("1.15.7")
        VfsRootAccess.allowRootAccess(testRootDisposable, sdkHome)

        val version = read(sdkHome)
        assertEquals("1.15.7", version)
    }

    // ---------------------------------------------------------------
    // Graceful failure paths
    // ---------------------------------------------------------------

    fun testElixirVersion_missingAppFile_returnsNull() {
        // SDK home exists but has no elixir.app
        val sdkHome = Files.createTempDirectory("elixir-sdk-test-").toString()
        VfsRootAccess.allowRootAccess(testRootDisposable, sdkHome)

        val version = read(sdkHome)
        assertNull("Should return null when elixir.app is absent", version)
    }

    fun testElixirVersion_nonExistentSdkHome_returnsNull() {
        val version = read("/path/that/does/not/exist/at/all")
        assertNull("Should return null for a completely missing SDK home", version)
    }

    // ---------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------

    private fun read(sdkHome: String): String? =
        onPooledThread { ElixirVersionDetector.readElixirAppVersion(sdkHome) }
}
