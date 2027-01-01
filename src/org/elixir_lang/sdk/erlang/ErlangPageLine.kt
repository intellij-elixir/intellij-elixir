package org.elixir_lang.sdk.erlang

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.service
import com.intellij.openapi.projectRoots.AdditionalDataConfigurable
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.projectRoots.SdkModificator
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.util.Condition
import com.intellij.openapi.util.Disposer
import com.intellij.ui.components.JBLabel
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.ui.update.Activatable
import com.intellij.util.ui.update.UiNotifyConnector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.condition.byName
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import org.elixir_lang.sdk.erlang.PairingRepairs.Pairing
import org.elixir_lang.sdk.erlang_dependent.afterVersionsRead
import org.elixir_lang.sdk.erlang_dependent.listenToHomeFieldBeside
import org.elixir_lang.util.ElixirAppCoroutineService
import java.awt.BorderLayout
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * The plugin's Erlang SDK page's line: while the page's home field holds another home than the saved one, it names the
 * Elixir SDKs Apply would also rename, as [ErlangMoveRenames] names them, from the other pages' edits as they are each
 * time the page shows. Its Apply also sets a moved home's paths and version up ([HomeSetUp]).
 */
internal class ErlangPageLine(
    private val sdkModel: SdkModel,
    sdkModificator: SdkModificator,
) : AdditionalDataConfigurable {
    private val model = sdkModel as? ProjectSdksModel

    /** So the rename at Apply reaches this model's copies when no Elixir SDK's page was built. */
    private var opened: ProjectSdksModel? = model?.also(PairingRepairs.getInstance()::open)

    private val label = JBLabel().apply { isVisible = false }
    private val panel = JPanel(BorderLayout()).apply { add(label, BorderLayout.CENTER) }

    /** Also holds the homes the line reads until the page is disposed. */
    private val disposable = Disposer.newCheckedDisposable("Erlang SDK page's line")
    private val homeSetUp = HomeSetUp(sdkModificator, disposable)
    private val browseListener = object : SdkModel.Listener {
        override fun sdkHomeSelected(sdk: Sdk, newSdkHome: String) {
            homeSetUp.browsed(sdk, newSdkHome)
        }
    }
    private val scope = service<ElixirAppCoroutineService>().supervisedChildScope("ErlangPageLine")
    private var erlangSdk: Sdk? = null
    private var homeField: TextFieldWithBrowseButton? = null
    private var naming: Job? = null

    private val edits = object : SdkPageEdits {
        override val model: SdkModel get() = sdkModel
        override val copy: Sdk get() = erlangSdk!!
        override val nameShown: String get() = SdkPageInDialog.getInstance().sdkListOf(sdkModel, panel, copy)?.nameOf(copy) ?: copy.name

        /** The page never names its row. */
        override fun typed(name: String): Boolean = name != copy.name
        override val unapplied: Boolean get() = nameShown != copy.name || homeSetUp.unapplied
    }

    init {
        sdkModel.addListener(browseListener)
    }

    override fun setSdk(sdk: Sdk) {
        if (erlangSdk == null) SdkPageEdits.register(edits)
        erlangSdk = sdk
        homeSetUp.stored(sdk)
    }

    override fun createComponent(): JComponent {
        val connector = UiNotifyConnector.installOn(panel, object : Activatable {
            override fun showNotify() = shown()
        })
        Disposer.register(disposable, connector)
        return panel
    }

    /**
     * Another page's Name or pick fires nothing this page hears, and only one page shows at a time, so the line is read
     * again each time it shows. The home field is the SDK editor's, beside this page: IntelliJ IDEA's browse fires no
     * `sdkHomeSelected`.
     */
    private fun shown() {
        if (homeField == null) {
            homeField = listenToHomeFieldBeside(panel, disposable) { recompute() }
        }
        recompute()
    }

    private fun recomputeLater() =
        ApplicationManager.getApplication().invokeLater(::recompute, ModalityState.any(), Condition<Any?> { disposable.isDisposed })

    @RequiresEdt
    private fun recompute() {
        naming?.cancel()
        val model = model ?: return hide()
        val copy = erlangSdk ?: return hide()
        val fieldHome = homeField?.text?.trim() ?: return hide()
        val was = Pairing(model.findSdk(copy) ?: return hide())
        val home = fieldHome.takeIf { ErlangMoveChoice.isMove(was, it) } ?: return hide()

        val copies = copiesInTableOrder(model)
        val chosen = ErlangMoveChoice.chosen(copies, copy, was, home, listOf(model)).ifEmpty { return hide() }
        val taken = ErlangMoveChoice.taken(copies, chosen, listOf(model), panel)
        val pagesApplyLater = !SdkPageInDialog.getInstance().appliesEveryPage(model)
        val homes = ErlangMoveChoice.homes(chosen, home)
        // The names shown may be for another home: until each home they read is read, the line names none.
        if (homes.any { !SdkVersionsFiller.isRead(it, touches = false) }) hide()
        naming = scope.afterVersionsRead(disposable, Dispatchers.IO, homes, read = {}) {
            show(ErlangMoveChoice.renames(chosen, was, home, taken, pagesApplyLater).map { it.second }.sortedWith(byName { it }))
        }
    }

    private fun show(names: List<String>) {
        if (names.isEmpty()) return hide()
        val sdks = if (names.size == 1) "SDK" else "SDKs"
        label.text = "Apply also renames ${names.size} Elixir $sdks named for this Erlang: ${names.joinToString(", ")}"
        label.isVisible = true
    }

    private fun hide() {
        label.isVisible = false
    }

    override fun isModified(): Boolean = false

    /** The table takes the home once the model applies, after this. */
    override fun apply() {
        homeSetUp.followHome { (it.sdkType as SdkType).setupSdkPaths(it) }
        reset()
    }

    override fun reset() {
        homeSetUp.stored(erlangSdk)
        recomputeLater()
    }

    override fun disposeUIResources() {
        sdkModel.removeListener(browseListener)
        SdkPageEdits.unregister(edits)
        scope.cancel()
        Disposer.dispose(disposable)
        opened?.let(PairingRepairs.getInstance()::release)
        opened = null
    }

    private companion object {
        /** [model]'s copies, in the table's order of the SDKs they copy, as Apply writes them. */
        fun copiesInTableOrder(model: ProjectSdksModel): List<Sdk> {
            val order = ProjectJdkTable.getInstance().allJdks.withIndex().associate { (index, sdk) -> sdk to index }
            return model.projectSdks.entries.sortedBy { (saved, _) -> order[saved] ?: Int.MAX_VALUE }.map { it.value }
        }
    }
}
