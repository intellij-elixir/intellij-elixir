package org.elixir_lang.sdk.erlang

import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.ui.SdkEditor
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.common.runAll
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.facet.SdksService
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.inADialog
import org.elixir_lang.sdk.SdkFixtures.register
import org.elixir_lang.sdk.SdkFixtures.settle
import org.elixir_lang.sdk.elixir.ElixirSdkPathConfigurator
import org.elixir_lang.sdk.erlang_dependent.ProjectStructureFake
import org.elixir_lang.sdk.erlang_dependent.elixirInstall
import org.elixir_lang.sdk.erlang_dependent.install
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType

/**
 * An Erlang SDK's home moved to another version, then applied, in Project Structure with an `SdkEditor` open on each copy
 * as `JdkListConfigurable.loadTree` builds them: the Elixir SDKs paired with it keep their code paths on the new home.
 */
class ErlangMoveRenameTest : PlatformTestCase() {
    private val dialog = Disposer.newDisposable("Project Structure")
    private lateinit var projectStructure: SdkFixtures.ProjectStructureEditors
    private lateinit var table: SdkFixtures.TableSnapshot

    private lateinit var elixirHome: String
    private lateinit var erlangA: String

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        SdksService.getInstance()!!.resetForTests()
        elixirHome = elixirInstall("1.18.4", "27")
        erlangA = install("27", "27.3.4")
    }

    override fun tearDown() = runAll(
        { Disposer.dispose(dialog) },
        { table.restore() },
        { SdksService.getInstance()!!.resetForTests() },
        { super.tearDown() },
    )

    /**
     * (c)'s roots: after a Name typed on P's and U's pages, the second Apply, as Project Structure's applies the editors that
     * read modified and then the model, leaves the code paths of P and U on E's new home, in the table and in the copy.
     */
    fun testASecondApplyKeepsTheNewRoots() {
        val staged = stage()
        val newHome = install("26", "26.2.5")

        inADialog {
            moveAndApply(staged.e, newHome)
            for ((label, sdk) in listOf("P" to staged.p, "U" to staged.u)) {
                assertTrue("precondition: $label's code paths followed the move", rootsUnder(copyOf(sdk), newHome) > 0)
            }
            editorOf(staged.p).setNewSdkName(MINE)

            applyAgainAfterTyping(staged.u)

            for ((label, sdk) in listOf("P" to staged.p, "U" to staged.u)) {
                for ((which, held) in listOf("table" to sdk, "copy" to copyOf(sdk))) {
                    assertEquals("$label's $which roots under Erlang A after the second Apply", 0, rootsUnder(held, erlangA))
                    assertTrue("$label's $which roots under the new home after the second Apply", rootsUnder(held, newHome) > 0)
                }
            }
        }
    }

    private fun rootsUnder(sdk: Sdk, home: String): Int = SdkFixtures.codePathsUnder(sdk, home).size

    private fun copyOf(sdk: Sdk): Sdk = projectStructure.copyOf(sdk)

    private fun editorOf(sdk: Sdk): SdkEditor = projectStructure.editorOf(sdk)

    /** [erlang]'s copy moved to [newHome], as its editor's Apply writes a browse, then applied as Project Structure's Apply does. */
    private fun moveAndApply(erlang: Sdk, newHome: String) {
        SdkFixtures.moveHome(copyOf(erlang), newHome)
        projectStructure.apply()
    }

    /** [U_TYPED] typed on [u]'s page, then applied as Project Structure's Apply does. */
    private fun applyAgainAfterTyping(u: Sdk) {
        editorOf(u).setNewSdkName(U_TYPED)
        projectStructure.apply()
    }

    private class Staged(val e: Sdk, val p: Sdk, val u: Sdk)

    /**
     * E at Erlang A with its code paths; on one Elixir home, P paired with E under the plugin's name and carrying its
     * marker, and U paired with E as `work`, each set up for its pairing. Then Project Structure open over a model reset
     * to hold them, an editor on each copy in its tree.
     */
    private fun stage(): Staged {
        val fake = ProjectStructureFake.install(project, testRootDisposable)
        val e = SdkFixtures.withCodePaths(register(SdkFixtures.erlangSdk("E", erlangA, ErlangSdkType.instance)))
        fun elixir(name: String, marked: Boolean): Sdk =
            SdkFixtures.commitPairing(register(SdkFixtures.elixirSdk(name, elixirHome)), e, namedByPlugin = marked)
                .also(ElixirSdkPathConfigurator::configure)
        val p = elixir(ElixirSdkType.suggestSdkNameFromStore(elixirHome, erlangA), marked = true)
        val u = elixir(WORK, marked = false)
        SdkFixtures.waitForRegistrationFills()
        settle()
        SdkFixtures.clearRenames()
        projectStructure = SdkFixtures.projectStructureEditors(project, dialog)
        fake.tree = SdkFixtures.editorTree(projectStructure.editors)
        return Staged(e, p, u)
    }

    private companion object {
        const val WORK = "work"
        const val MINE = "mine"
        const val U_TYPED = "work2"
    }
}
