package org.elixir_lang.facet.sdks

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.options.ex.ConfigurableCardPanel
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.projectRoots.SdkType
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.ui.Splitter
import com.intellij.openapi.util.ActionCallback
import com.intellij.openapi.util.Disposer
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.ToolbarDecorator
import com.intellij.ui.navigation.History
import com.intellij.ui.navigation.Place
import com.intellij.util.ui.JBUI
import org.elixir_lang.facet.SdksService
import org.elixir_lang.facet.sdk.Editor
import org.elixir_lang.help.HelpTopic
import org.elixir_lang.sdk.condition.byName
import javax.swing.JComponent
import javax.swing.JPanel

private val LOG = logger<Configurable>()

abstract class Configurable: SearchableConfigurable, com.intellij.openapi.options.Configurable.NoScroll {
    private val sdksService by lazy { SdksService.getInstance()!! }
    private val projectSdksModel by lazy { sdksService.getModel() }
    private lateinit var rootSplitter: Splitter
    private val editorByProjectJdkImpl: MutableMap<ProjectJdkImpl, Editor> = mutableMapOf()

    /** Copies this page removed, hidden here and left in the shared model until its Apply. */
    private val removedCopies = mutableSetOf<ProjectJdkImpl>()

    /** Copies this page added, taken out of the shared model again by Cancel unless an Apply has put them in the table. */
    private val addedCopies = mutableSetOf<ProjectJdkImpl>()

    /** Erlang SDKs the Erlang SDK fields of editors this page has closed made, read before each editor went. */
    private val erlangsMadeByClosedEditors = mutableSetOf<Sdk>()
    private lateinit var sdkPanel: ConfigurableCardPanel
    private lateinit var sdkList: List
    private lateinit var sdkListPanel: JPanel
    private var history : History? = History(object : Place.Navigator {
        override fun setHistory(history: History?) {
            this@Configurable.history = history
        }

        override fun navigateTo(place: Place?, requestFocus: Boolean): ActionCallback? = null

        override fun queryPlace(place: Place) {
        }
    })

    override fun apply() {
        // Taken once the pending pass has run, which refreshes the editors.
        val edited by lazy { editedEditors() }
        sdksService.apply(page, removedCopies, ::nameOf, ::homeOf) {
            edited.values.forEach(Editor::apply)
        }
        edited.values.forEach(Editor::applied)
        addedCopies.clear()
    }

    private fun editedEditors(): Map<ProjectJdkImpl, Editor> = editorByProjectJdkImpl.filterValues(Editor::isModified)

    override fun createComponent(): JComponent? {
        sdkList = List(this)

        val decorator = ToolbarDecorator
                .createDecorator(sdkList)
                .disableUpDownActions()
                .setAddAction { addSdk() }
                .setEditAction(null)
                .setRemoveAction { removeSdk() }

        sdkListPanel = decorator.createPanel()
        sdkList.refresh()
        addListeners()
        // TODO show normal SDK configuration
        sdkPanel = ConfigurableCardPanel()
        rootSplitter = OnePixelSplitter(false).apply {
            border = JBUI.Borders.empty()
            firstComponent = sdkListPanel
            secondComponent = sdkPanel
            isShowDividerControls = false
            setHonorComponentsMinimumSize(true)
        }

        return rootSplitter
    }

    override fun getHelpTopic(): String = helpTopic().id

    override fun isModified(): Boolean =
        removedCopies.isNotEmpty() || unappliedAdds().isNotEmpty() || editorByProjectJdkImpl.values.any(Editor::isModified)

    /**
     * This page's adds, and the Erlang SDKs its editors' fields made, that the model still holds and the table does not
     * yet: another page's Apply may have put them there.
     */
    private fun unappliedAdds(): kotlin.collections.List<Sdk> {
        // Read once: `isModified` asks on every Settings poll.
        val table = sdksService.tableSdks()
        return buildList {
            addAll(addedCopies)
            addAll(erlangsMadeByClosedEditors)
            editorByProjectJdkImpl.values.forEach { addAll(it.erlangsMade()) }
        }.filter { add -> projectSdksModel.findSdk(add)?.let { !sdksService.inTable(it, table) } == true }
    }

    /** The shared model's SDKs of this page's type, but those this page removed, by the name each row shows. */
    internal fun listedSdks(): kotlin.collections.List<ProjectJdkImpl> =
        sdksService.projectJdkImplList(sdkType().javaClass).filter { it !in removedCopies }.sortedWith(byName(::nameOf))

    override fun reset() {
        // The shared model is populated once (SdksService.getModel); do NOT reset it here - re-cloning
        // would invalidate the SDK objects held by other open SDK views (and break removeSdk, whose
        // findSdk matches by identity).
        sdkList.refresh()
    }

    abstract fun sdkType(): SdkType

    protected abstract fun helpTopic(): HelpTopic

    /** Selects [copy], a copy in the shared model, counted as this page's add when [made], so Cancel takes it out again. */
    internal fun open(copy: Sdk, made: Boolean) {
        if (made) addedCopies += copy as ProjectJdkImpl
        sdkList.apply {
            refresh()
            setSelectedValue(copy, true)
        }
    }

    private fun addCreatedSdk(sdk: Sdk?) {
        if (sdk?.sdkType == sdkType()) open(sdk, made = true)
    }

    /**
     * The listener added to the shared, application-lifetime [ProjectSdksModel][com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel]
     * in [addListeners]; kept so [disposeUIResources] can remove it. Without removal, one listener
     * (pinning this Configurable and its Swing tree) accumulates on every Settings open.
     */
    private var sdkModelListener: SdkModel.Listener? = null

    private val page = object : SdksService.Page {
        override fun editedCopies(): Collection<Sdk> = editedEditors().keys

        override fun unappliedAdds(): Collection<Sdk> = this@Configurable.unappliedAdds()

        override fun close(copy: Sdk) {
            removedCopies.removeIf { it === copy }
            closeEditor(copy)
        }

        override fun replaced(copy: Sdk, clone: Sdk) {
            if (removedCopies.removeIf { it === copy }) removedCopies += clone as ProjectJdkImpl
            closeEditor(copy)
        }

        override fun modelChanged() {
            editorByProjectJdkImpl.values.forEach(Editor::refresh)
            sdkList.refresh()
        }
    }

    private fun addListeners() {
        val listener = object : SdkModel.Listener {
            override fun sdkAdded(sdk: Sdk) {
                LOG.debug("sdkAdded(sdk.name='${sdk.name}')")
                sdkList.refresh()
            }
        }
        projectSdksModel.addListener(listener)
        sdkModelListener = listener
        sdksService.addPage(page)
        sdkList.selectionModel.addListSelectionListener { event ->
            if (!event.valueIsAdjusting) {
                updateSdkPanel(sdkList.selectedValue)
            }
        }
    }

    override fun disposeUIResources() {
        sdkModelListener?.let { projectSdksModel.removeListener(it) }
        sdkModelListener = null
        sdksService.removePage(page, isModified)
        sdksService.takeOut(unappliedAdds())
        addedCopies.clear()
        erlangsMadeByClosedEditors.clear()
        removedCopies.clear()
        // Disposes each editor it built, which stop following the shared model.
        if (::sdkPanel.isInitialized) Disposer.dispose(sdkPanel)
        editorByProjectJdkImpl.clear()
    }

    private fun addSdk() {
        projectSdksModel.doAdd(sdkListPanel, sdkType()) { sdk -> addCreatedSdk(sdk) }
    }

    private fun removeSdk() {
        val selected = sdkList.selectedValue ?: return
        removeSelectedSdk(selected)
    }

    /**
     * Removes [selected] (the editable model clone shown in the list) from this page; its Apply takes it out of the
     * table. Extracted for testing.
     */
    internal fun removeSelectedSdk(selected: ProjectJdkImpl) {
        removedCopies += selected
        closeEditor(selected)
        sdkList.refresh()
    }

    /** The editor this page built for [copy], once it has shown it. */
    internal fun editorOf(copy: Sdk): Editor? = editorByProjectJdkImpl[copy as? ProjectJdkImpl]

    /** The name [copy] goes by until Apply: its editor's Name field, as a typed name is, else its own. */
    internal fun nameOf(copy: Sdk): String = editorOf(copy)?.name ?: copy.name

    /** The home [copy] goes by until Apply: its editor's home field, else its own. */
    internal fun homeOf(copy: Sdk): String = editorOf(copy)?.home ?: copy.homePath.orEmpty()

    private fun closeEditor(copy: Sdk) {
        editorByProjectJdkImpl.remove(copy)?.let { editor ->
            erlangsMadeByClosedEditors += editor.erlangsMade()
            sdkPanel.getValue(editor, false)?.let(sdkPanel::remove)
        }
    }

    private fun updateSdkPanel(selectedValue: ProjectJdkImpl?) {
        val selectedEditor = selectedValue?.let { sdk ->
            editorByProjectJdkImpl.computeIfAbsent(sdk) {
                // The row draws the Name field's name.
                Editor(projectSdksModel, history!!, sdk).apply { whenNameChanged(sdkList::repaint) }
            }
        }

        sdkPanel.select(selectedEditor, true)
    }
}
