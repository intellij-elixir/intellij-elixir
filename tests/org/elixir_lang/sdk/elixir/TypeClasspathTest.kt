package org.elixir_lang.sdk.elixir

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.common.runAll
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.sdk.SdkFixtures
import java.io.File
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType

/**
 * Tests for [ElixirSdkValidation.hasErlangClasspathInRoots] over an Elixir SDK's class roots.
 *
 * This tests the validation logic that checks whether Erlang SDK classpath
 * entries are properly added to an Elixir SDK's classpath.
 */
class TypeClasspathTest : PlatformTestCase() {

    private var elixirSdk: Sdk? = null
    private var erlangSdk: Sdk? = null

    override fun tearDown() = runAll(
        {
            WriteAction.run<Throwable> {
                elixirSdk?.let { ProjectJdkTable.getInstance().removeJdk(it) }
                erlangSdk?.let { ProjectJdkTable.getInstance().removeJdk(it) }
            }
        },
        {
            elixirSdk = null
            erlangSdk = null
        },
        { super.tearDown() },
    )

    fun testHasErlangClasspathInElixirSdk_returnsFalseWhenErlangHomePathIsNull() {
        // Create mock SDKs without home paths
        val elixirSdkType = Type.instance
        val erlangSdkType = ErlangSdkType()

        elixirSdk = ProjectJdkImpl("Test Elixir SDK", elixirSdkType)
        erlangSdk = ProjectJdkImpl("Test Erlang SDK", erlangSdkType)

        // Erlang SDK has no home path set, should return false
        val result = SdkFixtures.hasErlangClasspath(elixirSdk!!, erlangSdk!!)
        assertFalse("Should return false when Erlang SDK has no home path", result)
    }

    fun testHasErlangClasspathInElixirSdk_returnsFalseWhenNoErlangPathsInClasspath() {
        // Create SDKs with home paths but no classpath entries
        val elixirSdkType = Type.instance
        val erlangSdkType = ErlangSdkType()

        elixirSdk = ProjectJdkImpl("Test Elixir SDK", elixirSdkType).apply {
            WriteAction.run<Throwable> {
                sdkModificator.apply {
                    homePath = "/fake/elixir/path"
                    commitChanges()
                }
            }
        }

        erlangSdk = ProjectJdkImpl("Test Erlang SDK", erlangSdkType).apply {
            WriteAction.run<Throwable> {
                sdkModificator.apply {
                    homePath = "/fake/erlang/path"
                    commitChanges()
                }
            }
        }

        // Elixir SDK has no classpath entries from Erlang
        val result = SdkFixtures.hasErlangClasspath(elixirSdk!!, erlangSdk!!)
        assertFalse("Should return false when Elixir SDK has no Erlang classpath entries", result)
    }

    fun testHasErlangClasspathInElixirSdk_returnsFalseWhenRootIsNotUnderErlangHome() {
        // Create SDKs where Elixir SDK contains paths from Erlang SDK home
        val elixirSdkType = Type.instance
        val erlangSdkType = ErlangSdkType()

        val erlangHomePath = "/fake/erlang/28.0"

        erlangSdk = ProjectJdkImpl("Test Erlang SDK", erlangSdkType).apply {
            WriteAction.run<Throwable> {
                sdkModificator.apply {
                    homePath = erlangHomePath
                    commitChanges()
                }
            }
        }

        // Create a temp directory to use as a classpath root
        val ebinDir = myFixture.tempDirFixture.findOrCreateDir("erlang_lib/stdlib/ebin")

        elixirSdk = ProjectJdkImpl("Test Elixir SDK", elixirSdkType).apply {
            WriteAction.run<Throwable> {
                sdkModificator.apply {
                    homePath = "/fake/elixir/1.15"
                    // Add a classpath entry that starts with erlang home path
                    // We need to simulate this with a real VirtualFile
                    addRoot(ebinDir, OrderRootType.CLASSES)
                    commitChanges()
                }
            }
        }

        // The temp dir path won't start with erlangHomePath, so this should be false
        // This tests the negative case with real VirtualFiles
        val result = SdkFixtures.hasErlangClasspath(elixirSdk!!, erlangSdk!!)
        assertFalse("Temp directory path doesn't start with fake erlang home", result)
    }

    fun testHasErlangClasspathInElixirSdk_returnsTrueWhenRootIsUnderErlangHome() {
        val erlangHome = FileUtil.createTempDirectory("erlang-home", null, true)
        val ebinDir = File(erlangHome, "lib/stdlib-6.0/ebin").apply { assertTrue(mkdirs()) }
        val ebinVf = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(ebinDir)!!

        erlangSdk = ProjectJdkImpl("Test Erlang SDK", ErlangSdkType()).apply {
            WriteAction.run<Throwable> {
                sdkModificator.apply {
                    homePath = erlangHome.path
                    commitChanges()
                }
            }
        }
        elixirSdk = ProjectJdkImpl("Test Elixir SDK", Type.instance).apply {
            WriteAction.run<Throwable> {
                sdkModificator.apply {
                    homePath = "/fake/elixir/1.15"
                    addRoot(ebinVf, OrderRootType.CLASSES)
                    commitChanges()
                }
            }
        }

        assertTrue(
            "an ebin under the Erlang home is its classpath",
            SdkFixtures.hasErlangClasspath(elixirSdk!!, erlangSdk!!),
        )
    }
}
