package org.elixir_lang.ui.sdk_settings

import com.intellij.driver.sdk.ui.ui
import org.elixir_lang.jps.shared.ElixirSdkTypeId.ELIXIR_SDK_TYPE_ID
import org.elixir_lang.ui.framework.core.clickButtonText
import org.elixir_lang.ui.framework.core.clickJdkFieldRow
import org.elixir_lang.ui.framework.core.isSdk
import org.elixir_lang.ui.framework.core.jdkFieldText
import org.elixir_lang.ui.framework.core.openDependencies
import org.elixir_lang.ui.framework.core.projectStructure
import org.elixir_lang.ui.sdk_choice.HUB
import org.elixir_lang.ui.sdk_choice.RowsTable
import org.elixir_lang.ui.sdk_choice.RowsTable.NEW
import org.elixir_lang.ui.sdk_choice.RowsTable.OLD
import org.elixir_lang.ui.sdk_choice.StagedModule
import org.elixir_lang.ui.sdk_choice.hasOwnSdk
import org.elixir_lang.ui.sdk_choice.inProjectStructureModule
import org.elixir_lang.ui.sdk_choice.mixExs
import org.elixir_lang.ui.sdk_choice.moduleInheritsSdk
import org.elixir_lang.ui.sdk_choice.open
import org.elixir_lang.ui.sdk_choice.proveOnRows
import org.elixir_lang.ui.sdk_choice.stageModules
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

/**
 * On IntelliJ IDEA's Project Structure > Modules, an Elixir SDK picked in the Module SDK field of `web`, beside the
 * umbrella `hub` and its app `alpha`, is saved by OK and works in `web`'s editor; `hub` and `alpha` keep the project SDK.
 */
class ModuleSdkFieldTest {
    @Test
    fun `an Elixir SDK picked in the Module SDK field works in the module's editor`() {
        val rows = Rows()
        val web = StagedModule(WEB, "")
        val alpha = StagedModule("alpha", "$HUB/apps/alpha")
        val umbrella = "$HUB/mix.exs" to mixExs(HUB, "[apps_path: \"apps\", version: \"0.1.0\"]")
        launchIdea("ModuleSdkFieldTest", configure = { RowsTable.seed(it) }) { _ ->
            val modules = listOf(web, StagedModule(HUB, HUB), alpha)
            open(stageModules(WEB, modules, projectSdk = NEW to ELIXIR_SDK_TYPE_ID, files = mapOf(umbrella)))
            runCatching {
                inProjectStructureModule(WEB) {
                    openDependencies()
                    clickJdkFieldRow(isSdk(OLD))
                    rows.check(ROW, "the field shows '$OLD'", appears("the pick", 10.seconds) { isSdk(OLD)(jdkFieldText()) })
                    clickButtonText("OK")
                }
                rows.check(ROW, "OK closes Project Structure", appears("the close", 30.seconds) { !ui.projectStructure().present() })
                rows.check(ROW, "'$OLD' is web's own SDK", hasOwnSdk(WEB, OLD))
                for (module in listOf(HUB, alpha.name)) rows.check(ROW, "$module still inherits", moduleInheritsSdk(module))
                proveOnRows(rows, ROW, web, OLD)
            }.onFailure { failure -> failedRow(rows, ROW, failure) { closeProjectStructure() } }
            checkNoIdeErrors(rows)
        }
        rows.assertAllHeld()
    }

    private companion object {
        const val WEB = "web"
        const val ROW = "the Module SDK field"
    }
}
