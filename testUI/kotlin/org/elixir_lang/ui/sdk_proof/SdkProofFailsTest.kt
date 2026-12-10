package org.elixir_lang.ui.sdk_proof

import com.intellij.driver.client.Driver
import com.intellij.driver.sdk.invokeAction
import org.elixir_lang.ui.framework.core.openProjectFile
import org.elixir_lang.ui.sdk_choice.HUB
import org.elixir_lang.ui.sdk_choice.ModuleSdkEntry
import org.elixir_lang.ui.sdk_choice.RowsTable
import org.elixir_lang.ui.sdk_choice.StagedModule
import org.elixir_lang.ui.sdk_choice.hubModules
import org.elixir_lang.ui.sdk_choice.moduleIml
import org.elixir_lang.ui.sdk_choice.openStaged
import org.elixir_lang.ui.sdk_choice.stageModules
import org.elixir_lang.ui.sdk_settings.Rows
import org.elixir_lang.ui.sdk_settings.launchIdea
import org.junit.jupiter.api.Test

/**
 * IntelliJ IDEA, one launch, on a table of Elixir SDK Models and `hub`'s three modules, each on one of them while every
 * module expects [RowsTable.NEW] and [RowsTable.ERLANG]: each of the proof's checks fails where it should, with its own
 * row, and a module that works passes every one.
 */
class SdkProofFailsTest {
    @Test
    fun `each check of the SDK proof fails where it should, and a module that works passes every one`() {
        val rows = Rows()
        launchIdea("SdkProofFailsTest", configure = { RowsTable.seed(it) }) { _ ->
            openStaged(stageModules(HUB, hubModules(*MODULES.toTypedArray())))
            wrongSdkModel(rows)
            unpaired(rows)
            covered(rows)
            proveSdk(rows, PASSES, HUB, "", expectedElixir, expectedErlang)
        }
        rows.assertAllHeld()
    }

    /** `alpha` is on another Elixir SDK Model: Go to Declaration on `Enum.map` opens files under that one's home. */
    private fun Driver.wrongSdkModel(rows: Rows) {
        val seen = Rows()
        val alpha = Proof(this, seen, ALPHA, ALPHA, "apps/alpha/", expectedElixir, expectedErlang)
        rows.check(WRONG, "alpha's steps 1 to 3 hold: ${seen.failuresOf(ALPHA)}", alpha.writtenAndOpened() && alpha.settled() && alpha.showingWithoutBanner())
        rows.check(WRONG, "alpha's step 4 fails", !alpha.enumMapInElixirHome())
        val failures = seen.failuresOf(ALPHA)
        rows.check(WRONG, "it names alpha, the call and the expected home, and where Go to Declaration went, '${RowsTable.oldHome}': $failures", failures.singleOrNull()?.let {
            ALPHA in it && "Enum.map" in it && RowsTable.newHome in it && RowsTable.oldHome in it
        } == true)
    }

    /** `beta`'s Elixir SDK Model names an Erlang SDK Model there is none of: `:lists.reverse` has nothing to open. */
    private fun Driver.unpaired(rows: Rows) {
        val seen = Rows()
        val beta = Proof(this, seen, BETA, BETA, "apps/beta/", expectedElixir, expectedErlang)
        rows.check(UNPAIRED, "beta's steps 1, 2 and 4 hold: ${seen.failuresOf(BETA)}", beta.writtenAndOpened() && beta.settled() && beta.enumMapInElixirHome())
        rows.check(UNPAIRED, "beta's step 5 fails", !beta.listsReverseInErlangHome())
        val failures = seen.failuresOf(BETA)
        rows.check(UNPAIRED, "it names beta, the call and the expected home: $failures", failures.singleOrNull()?.let {
            BETA in it && ":lists.reverse" in it && RowsTable.erlangHome in it
        } == true)
    }

    /** Another file's tab over `hub`'s proof file: its editor is the selected one, so step 3 fails before it looks at the banner. */
    private fun Driver.covered(rows: Rows) {
        val seen = Rows()
        val hub = Proof(this, seen, HUB, HUB, "", expectedElixir, expectedErlang)
        rows.check(COVERED, "hub's proof file is written and opened: ${seen.failuresOf(HUB)}", hub.writtenAndOpened())
        openProjectFile(COVER, analyse = false)
        rows.check(COVERED, "step 3 fails", !hub.showingWithoutBanner())
        val failures = seen.failuresOf(HUB)
        rows.check(COVERED, "it names $COVER and not the banner: $failures", failures.singleOrNull()?.let { COVER in it && "banner" !in it.substringAfter(COVER) } == true)
        invokeAction("CloseContent", now = false)
    }

    /** [name]'s proof, recorded in [seen], expecting [RowsTable.NEW] and [RowsTable.ERLANG] as every module does. */
    private fun Driver.proof(seen: Rows, name: String) =
        Proof(this, seen, name, name, MODULES.single { it.name == name }.folder, expectedElixir, RowsTable.expectedErlang)

    private val expectedElixir get() = ExpectedSdk(RowsTable.NEW, RowsTable.newHome)
    private val expectedErlang get() = ExpectedSdk(RowsTable.ERLANG, RowsTable.erlangHome)

    private companion object {
        const val WRONG = "the wrong SDK Model"
        const val UNPAIRED = "an unpaired SDK Model"
        const val COVERED = "a covered editor"
        const val PASSES = "a module that works"
        const val ALPHA = "alpha"
        const val BETA = "beta"
        const val COVER = "lib/hub.ex"

        /** `hub`'s modules, each on its own Elixir SDK Model. */
        val MODULES = listOf(own(HUB, "", RowsTable.NEW), own(ALPHA, "apps/alpha", RowsTable.OLD), own(BETA, "apps/beta", RowsTable.BROKEN))

        fun own(module: String, dir: String, sdk: String) = StagedModule(module, dir, moduleIml("ELIXIR_MODULE", sdk = ModuleSdkEntry.Own(sdk)))
    }
}
