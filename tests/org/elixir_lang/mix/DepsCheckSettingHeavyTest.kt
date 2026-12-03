package org.elixir_lang.mix

import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.StartupActivityTestUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import org.elixir_lang.package_manager.DepState
import org.elixir_lang.settings.ElixirExperimentalSettings
import org.elixir_lang.settings.Through
import org.elixir_lang.settings.ToggledSetting
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/** A project of its own: the light fixture's project already has a [DepsCheckerService]. */
class DepsCheckSettingHeavyTest : HeavyTestCase() {
    private val queriedRootUrls = ConcurrentHashMap.newKeySet<String>()

    override fun setUp() {
        super.setUp()
        disableMixDepsCheck(testRootDisposable)
        maskMixPackageManager(testRootDisposable) { rootUrl ->
            queriedRootUrls.add(rootUrl)
            depsStatus(DepState.OK)
        }
    }

    fun testTurningItOnStartsTheCheckInAProjectOpenedWithItOff() {
        val directory = mixProject()
        VfsUtil.markDirtyAndRefresh(false, true, true, directory.toFile())
        val opened = PlatformTestUtil.loadAndOpenProject(directory, testRootDisposable)
        // The startup activity, which creates the service when the setting is on, has seen it off.
        @Suppress("DEPRECATION")
        StartupActivityTestUtil.waitForProjectActivitiesToComplete(opened)
        assertNull(opened.serviceIfCreated<DepsCheckerService>())
        val rootUrl = LocalFileSystem.getInstance().findFileByNioFile(directory)!!.url

        val mixDepsCheck = ToggledSetting(ElixirExperimentalSettings.State::enableMixDepsCheck)
        try {
            mixDepsCheck.toggle(true, Through.PAGE)

            PlatformTestUtil.waitWithEventsDispatching(
                { "$rootUrl was not queried: $queriedRootUrls" },
                { rootUrl in queriedRootUrls },
                30,
            )
        } finally {
            mixDepsCheck.restore()
        }
    }

    private fun mixProject(): Path {
        val directory = createTempDir("mix_deps_off").toPath()
        directory.resolve("mix.exs").writeText("defmodule App.MixProject do\n  use Mix.Project\nend\n")
        directory.resolve(".idea").createDirectories().resolve("modules.xml").writeText(
            $$"""
            <?xml version="1.0" encoding="UTF-8"?>
            <project version="4">
              <component name="ProjectModuleManager">
                <modules>
                  <module fileurl="file://$PROJECT_DIR$/app.iml"
                          filepath="$PROJECT_DIR$/app.iml" />
                </modules>
              </component>
            </project>
            """.trimIndent()
        )
        directory.resolve("app.iml").writeText(
            $$"""
            <?xml version="1.0" encoding="UTF-8"?>
            <module type="EMPTY_MODULE" version="4">
              <component name="NewModuleRootManager">
                <content url="file://$MODULE_DIR$" />
                <orderEntry type="sourceFolder" forTests="false" />
              </component>
            </module>
            """.trimIndent()
        )
        return directory
    }
}
