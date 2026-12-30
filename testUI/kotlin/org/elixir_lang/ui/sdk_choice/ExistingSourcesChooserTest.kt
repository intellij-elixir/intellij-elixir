package org.elixir_lang.ui.sdk_choice

import org.elixir_lang.ui.sdk_proof.ExpectedSdk
import org.elixir_lang.ui.sdk_proof.proveSdk
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.appears
import org.elixir_lang.ui.sdk_settings.failedRow
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

/**
 * IntelliJ IDEA's File > New > Project from Existing Sources, "Create project from existing sources", over a folder of
 * Elixir sources: the step the plugin's project structure detector adds has a Project SDK row, opening on the Elixir SDK,
 * and a row for the module found, inheriting it, and Finish gives the project and the module that SDK.
 */
class ExistingSourcesChooserTest {
    @Test
    fun `Create project from existing sources asks with a row for the module it found`() {
        val rows = Rows()
        launchIdea("ExistingSourcesChooserTest") { homes ->
            val (erlang, elixir) = addSdksOnWelcomeScreen(homes.erlang.a, homes.elixir.a)
            val sources = stageSources(DETECTED, mapOf("lib/$DETECTED.ex" to "defmodule Detected do\nend"))
            runCatching {
                fromExistingSources("ImportProject", sources, IMPORT_PROJECT, "from existing sources")
                walkWizard(rows, ROW, IMPORT_PROJECT, DETECTED) { checkOpensInheriting(rows, ROW, DETECTED, elixir) }
                waitForProject(sources)
                val set = appears("the project SDK", 30.seconds) { projectSdk() == elixir }
                rows.check(ROW, "the project SDK '${projectSdk()}' is '$elixir'", set)
                rows.check(ROW, "the module inherits it: '${moduleSdk()}'", moduleInheritsSdk() && moduleSdk() == elixir)
                proveSdk(rows, ROW, DETECTED, "", ExpectedSdk(elixir, homes.elixir.a), ExpectedSdk(erlang, homes.erlang.a))
            }.onFailure { failure -> failedRow(rows, ROW, failure) { cancelDialogs(IMPORT_PROJECT) } }
        }
        rows.assertAllHeld()
    }

    private companion object {
        const val ROW = "existing sources"
        const val DETECTED = "detected"
        const val IMPORT_PROJECT = "Import Project"
    }
}
