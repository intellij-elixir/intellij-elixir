package org.elixir_lang.sdk.elixir

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.testFramework.LoggedErrorProcessor
import com.intellij.testFramework.PlatformTestUtil
import org.elixir_lang.junit.logs.GuardedLoggedErrorProcessor
import org.elixir_lang.sdk.SdkFixtures

/** An Elixir SDK renamed as Settings renames it, while a project naming it is open. */
class OpenProjectRenameHeavyTest : SdkRenamesHeavyTestCase() {
    /** The platform leaves the module on the old name, and logs two errors, when it is also the project SDK (IJPL-263294). */
    fun testAModuleAndProjectSdkOnOneRenamedSdkBothFollow() {
        val s = elixir("Open project S")
        ModuleRootModificationUtil.setModuleSdk(two, s)
        WriteAction.run<Throwable> { ProjectRootManager.getInstance(project).projectSdk = s }

        withThePlatformsRenameErrors { SdkFixtures.renameInTable("Open project S", "Open project T") }

        PlatformTestUtil.waitWithEventsDispatching(
            { "the module's SDK name stayed ${moduleSdkName()}" },
            { moduleSdkName() == "Open project T" },
            10,
        )
        assertEquals("the project SDK name", "Open project T", ProjectRootManager.getInstance(project).projectSdkName)
    }

    fun testAModuleSdkAloneFollowsARename() {
        ModuleRootModificationUtil.setModuleSdk(two, elixir("Open project alone"))

        SdkFixtures.renameInTable("Open project alone", "Open project alone renamed")

        assertEquals("the module's SDK name", "Open project alone renamed", moduleSdkName())
    }

    /** Runs [block], letting through only the two errors IJPL-263294 logs. */
    private fun withThePlatformsRenameErrors(block: () -> Unit) {
        val processor = object : GuardedLoggedErrorProcessor() {
            override fun processError(category: String, message: String, details: Array<out String>, t: Throwable?): Set<Action> =
                if (PLATFORM_RENAME_ERRORS.any { it in message }) Action.NONE else super.processError(category, message, details, t)
        }
        LoggedErrorProcessor.executeWith(processor).use { block() }
    }

    private companion object {
        val PLATFORM_RENAME_ERRORS = listOf(
            "Trying to update project model twice from the same version",
            "Do not use API that changes roots from roots events",
        )
    }
}
