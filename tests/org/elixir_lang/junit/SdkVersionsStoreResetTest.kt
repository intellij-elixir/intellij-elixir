package org.elixir_lang.junit

import org.elixir_lang.annotator.VersionedSyntaxTest
import org.elixir_lang.sdk.SdkVersionsStore
import org.junit.platform.engine.TestDescriptor
import org.junit.platform.engine.UniqueId
import org.junit.platform.engine.support.descriptor.AbstractTestDescriptor
import org.junit.platform.engine.support.descriptor.MethodSource
import org.junit.platform.launcher.TestIdentifier

class SdkVersionsStoreResetTest : LightTestCase() {
    // `VersionedSyntaxTest`'s own test methods run after its shared cases, each on its own set-up, with no host live.
    fun testAHostClassesOwnTestMethodsEachStartWithAnEmptyStore() {
        val reset = SdkVersionsStoreReset()
        val store = SdkVersionsStore.getInstance()

        reset.executionStarted(started(VersionedSyntaxTest::class.java, "testPowerOperatorBefore1_13"))
        store.record("/sdk/elixir", "/sdk/elixir", null, null)
        reset.executionStarted(started(VersionedSyntaxTest::class.java, "testStepBefore1_12"))

        assertEmpty(store.homes())
    }

    private fun started(testClass: Class<*>, method: String): TestIdentifier =
        TestIdentifier.from(
            object : AbstractTestDescriptor(
                UniqueId.forEngine("test").append("method", method),
                method,
                MethodSource.from(testClass.name, method),
            ) {
                override fun getType(): TestDescriptor.Type = TestDescriptor.Type.TEST
            }
        )
}
