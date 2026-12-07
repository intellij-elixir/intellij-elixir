package org.elixir_lang.sdk.elixir

import com.intellij.openapi.module.Module
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.JdkOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.testFramework.common.runAll
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.sdk.SdkFixtures

/** A project with an Elixir module `two`, the SDK table restored and the rename record cleared around each test. */
abstract class SdkRenamesHeavyTestCase : HeavyTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot
    protected lateinit var two: Module

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        SdkFixtures.clearRenames()
        two = elixirModule("two")
    }

    override fun tearDown() = runAll(
        { table.restore() },
        { super.tearDown() },
    )

    protected fun elixir(name: String): Sdk =
        SdkFixtures.register(SdkFixtures.elixirSdk(name, SdkFixtures.fakeHome("renames/$name")), testRootDisposable)

    protected fun moduleSdkName(): String? =
        ModuleRootManager.getInstance(two).orderEntries.filterIsInstance<JdkOrderEntry>().single().jdkName
}
