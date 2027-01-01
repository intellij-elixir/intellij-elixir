package org.elixir_lang.sdk.elixir

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.module.Module
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.projectRoots.ui.ProjectJdksEditor
import com.intellij.openapi.roots.ModuleRootModel
import com.intellij.openapi.roots.ui.configuration.ProjectJdksConfigurable
import com.intellij.openapi.roots.ui.configuration.ProjectStructureConfigurable
import com.intellij.openapi.roots.ui.configuration.projectRoot.JdkConfigurable
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.ui.MasterDetailsComponent
import com.intellij.openapi.ui.Splitter
import com.intellij.ui.navigation.History
import com.intellij.ui.navigation.Place
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.tree.TreeUtil
import org.elixir_lang.facet.SdksService
import org.elixir_lang.sdk.ProcessOutput.isSmallIde
import org.elixir_lang.sdk.SdkEnvironment
import org.elixir_lang.sdk.choice.addTableSdksOn
import org.elixir_lang.sdk.choice.takenInFor
import org.jetbrains.annotations.VisibleForTesting
import java.awt.Component
import javax.swing.JComponent
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreeNode
import org.elixir_lang.facet.sdks.elixir.Configurable as ElixirSdksConfigurable

/** What an open Project Structure holds, applied or not. */
interface OpenProjectStructure {
    val modules: List<Module>

    /** Its SDKs, and the one picked as the Project SDK. */
    val sdks: ProjectSdksModel

    /** [module]'s roots. */
    fun rootModel(module: Module): ModuleRootModel

    /** Whether [module] is an Elixir one, by the facets held there: its OK gives only such an umbrella's SDK to its apps. */
    fun isElixirModule(module: Module): Boolean
}

/** What an Elixir SDK's page needs from IntelliJ IDEA's Project Structure, which the small IDEs don't have. */
interface SdkPageInDialog {
    /** The project whose Project Structure, its UI up, is over [sdkModel]; null under any other host of the page. */
    fun projectOf(sdkModel: SdkModel): Project?

    /** [project]'s Project Structure while its UI is up; null where it isn't, or there is none. */
    @RequiresEdt
    fun projectStructureOf(project: Project): OpenProjectStructure? = null

    /**
     * Opens [sdk]'s page in the SDK dialog over [parent], counting it as new there when [made]; whether its OK saved it.
     * A [made] SDK is taken in for the dialog and, when its OK doesn't save it, taken out again. False, opening nothing,
     * where there is no such dialog.
     */
    fun editInSdkDialog(project: Project, sdk: Sdk, parent: Component, made: Boolean): Boolean

    /** Once [sdk], whose paths are being set up over [sdkModel], is added there, opens its page where the add left the user. */
    fun openOnItsPageWhenAdded(sdk: Sdk, sdkModel: SdkModel) {}

    /**
     * The SDK list of the dialog showing [page], [sdk]'s page: Project Structure's, that of an SDK dialog over it, or Settings'
     * SDKs page. Null when no list holds the page.
     *
     * A dialog shows its list in a splitter's first half and the selected page in the second, as `MasterDetailsComponent` does.
     */
    fun listOf(page: JComponent, sdk: Sdk): SdkList? =
        generateSequence<Component>(page) { it.parent }
            .filterIsInstance<Splitter>()
            .firstNotNullOfOrNull { splitter -> splitter.firstComponent?.let { sdkListIn(it, sdk) } }

    /**
     * The tree of the dialog over [sdkModel] whose nodes hold an editor for each of its SDKs, shown or not: Project
     * Structure's while its UI is up over [sdkModel], or the SDK dialog's own for its model. Null on Settings.
     */
    fun treeOf(sdkModel: SdkModel): Tree?

    /** Whether Apply over [sdkModel] applies every SDK's page at once: a dialog's does, Settings' each SDK type's on its own. */
    fun appliesEveryPage(sdkModel: SdkModel): Boolean = treeOf(sdkModel) != null

    /**
     * The list holding [sdk]'s page [page] over [sdkModel]: the one showing it, else, while it isn't shown, the tree [treeOf]
     * gives. A dialog over Project Structure's model, such as a facet's SDK dialog, shows its pages in a tree of its own.
     */
    fun sdkListOf(sdkModel: SdkModel, page: JComponent?, sdk: Sdk): SdkList? =
        page?.let { listOf(it, sdk) } ?: treeOf(sdkModel)?.let { sdkListIn(it, sdk) }

    companion object {
        fun getInstance(): SdkPageInDialog =
            ApplicationManager.getApplication().getService(SdkPageInDialog::class.java)

        /**
         * Whether a new Elixir SDK's page over [sdkModel] pairs it with an Erlang SDK, and refuses it until it has one: in
         * Project Structure and the SDK dialog, and on a small IDE in Settings, whose pages share [SdksService]'s model.
         */
        fun pairsOnItsPage(sdkModel: SdkModel): Boolean =
            getInstance().projectOf(sdkModel) != null || isSmallIde && SdksService.getInstance()?.holds(sdkModel) == true

        /**
         * Whether [sdk], the table SDK behind one of [sdkModel]'s copies, was saved before the dialog over [sdkModel] opened:
         * the table holds it, and it isn't the one the SDK dialog was opened on as new.
         */
        fun savedBefore(sdkModel: SdkModel, sdk: Sdk): Boolean =
            (sdkModel as? SdkDialogModel)?.made !== sdk && service<SdksService>().inTable(sdk)
    }
}

/** A dialog's SDK list, whose editors hold each SDK's Name until the dialog applies. */
interface SdkList {
    /** The name [sdk]'s editor holds. */
    fun nameOf(sdk: Sdk): String?

    /** Renames [sdk]'s editor, its Name field and its row, as the user's typing would. */
    fun rename(sdk: Sdk, name: String)

    /** Moves the list to [sdk]. */
    fun select(sdk: Sdk)

    /**
     * [sdk]'s editor takes what the plugin wrote to [sdk], its copy, that `SdkEditor.reset` reads: until then it holds what
     * it last read, and its next Apply would write that back. A list whose page resets its editors itself does nothing.
     */
    fun resetEditor(sdk: Sdk) {}
}

/** A list of SDKs that isn't a tree of `MasterDetailsComponent` nodes. */
interface ListsSdks {
    /** This list, when it lists [sdk]. */
    fun sdkListFor(sdk: Sdk): SdkList?
}

private fun sdkListIn(half: JComponent, sdk: Sdk): SdkList? =
    UIUtil.uiTraverser(half).firstNotNullOfOrNull { component ->
        when (component) {
            is Tree -> sdkListIn(component, sdk)
            is ListsSdks -> component.sdkListFor(sdk)
            else -> null
        }
    }

internal fun node(tree: Tree, sdk: Sdk): MasterDetailsComponent.MyNode? =
    MasterDetailsComponent.findNodeByObject(tree.model.root as TreeNode, sdk)

/** [tree] as [sdk]'s list, when one of its nodes holds [sdk]. */
internal fun sdkListIn(tree: Tree, sdk: Sdk): SdkList? = tree.takeIf { node(it, sdk) != null }?.let(::TreeSdkList)

private class TreeSdkList(private val tree: Tree) : SdkList {
    override fun nameOf(sdk: Sdk): String? = node(tree, sdk)?.configurable?.displayName

    override fun rename(sdk: Sdk, name: String) {
        val node = node(tree, sdk) ?: return
        val configurable = node.configurable ?: return
        configurable.displayName = name
        configurable.updateName()
        (tree.model as? DefaultTreeModel)?.nodeChanged(node)
    }

    override fun select(sdk: Sdk) {
        val node = node(tree, sdk) ?: return
        TreeUtil.selectInTree(node, true, tree, true)
    }

    override fun resetEditor(sdk: Sdk) {
        node(tree, sdk)?.configurable?.reset()
    }
}

internal class NoProjectStructureSdkPage : SdkPageInDialog {
    override fun projectOf(sdkModel: SdkModel): Project? = null

    override fun treeOf(sdkModel: SdkModel): Tree? = null

    /**
     * Settings' Elixir SDKs page at [sdk], over the model the SDK pages share. That takes a [made] SDK in first, unless a
     * field over it has: a second add would replace the copy the field shows.
     */
    override fun editInSdkDialog(project: Project, sdk: Sdk, parent: Component, made: Boolean): Boolean {
        val service = SdksService.getInstance() ?: return false
        val shared = service.modelHolding(sdk)
        if (made && sdk !in shared.projectSdks) shared.addSdk(sdk)
        val copy = shared.projectSdks[sdk] ?: return false
        val page = ElixirSdksConfigurable()
        return ShowSettingsUtil.getInstance().editConfigurable(parent, page) { page.open(copy, made) } && service.inTable(sdk)
    }
}

/** The SDK dialog's own model, over [project], opened on [opened], and [made], the table SDK it was opened on as new. */
internal class SdkDialogModel(val project: Project, val made: Sdk?, private val opened: Sdk? = made) : ProjectSdksModel() {
    /** The dialog's list, once the dialog is built. */
    var tree: Tree? = null

    // The dialog's OK always applies: the page's edits to a copy never make the model read modified.
    override fun isModified(): Boolean = true

    /** Also takes in [opened]'s machine's SDKs, which a `reset` over the default project leaves out. */
    override fun reset(project: Project?) {
        super.reset(project)
        opened?.let(SdkEnvironment::machineOf)?.let(::addTableSdksOn)
    }
}

/** IntelliJ IDEA's SDK pages. */
internal class ProjectStructureSdkPage : SdkPageInDialog {
    /** The SDK dialog's project, else Project Structure's. */
    override fun projectOf(sdkModel: SdkModel): Project? {
        if (sdkModel is SdkDialogModel) return sdkModel.project
        return projectStructureOver(sdkModel)?.project
    }

    override fun treeOf(sdkModel: SdkModel): Tree? {
        if (sdkModel is SdkDialogModel) return sdkModel.tree
        return projectStructureOver(sdkModel)?.jdkConfig?.tree
    }

    /**
     * The Project Structure whose UI is up over [sdkModel]: `isUiInitialized` tells it from `ProjectJdksConfigurable`, whose
     * one-argument constructor creates the same service and takes its model.
     */
    private fun projectStructureOver(sdkModel: SdkModel): ProjectStructureConfigurable? {
        val manager = ProjectManager.getInstance()
        return (manager.openProjects.asSequence() + manager.defaultProject)
            .mapNotNull(::openIn)
            .firstOrNull { it.projectJdksModel === sdkModel }
    }

    private fun openIn(project: Project): ProjectStructureConfigurable? =
        project.serviceIfCreated<ProjectStructureConfigurable>()?.takeIf { it.isUiInitialized }

    override fun projectStructureOf(project: Project): OpenProjectStructure? = openIn(project)?.let { structure ->
        object : OpenProjectStructure {
            private val configurator = structure.context.modulesConfigurator

            override val modules: List<Module> = configurator.modules.toList()

            override val sdks: ProjectSdksModel = structure.projectJdksModel

            override fun rootModel(module: Module): ModuleRootModel = configurator.getRootModel(module)

            override fun isElixirModule(module: Module): Boolean = configurator.isElixirModule(module)
        }
    }

    /** Project Structure moves to its page when it was added in the Project page's or a module's SDK field. */
    override fun openOnItsPageWhenAdded(sdk: Sdk, sdkModel: SdkModel) {
        val structure = projectStructureOver(sdkModel) ?: return
        ProjectStructureJump.getInstance(structure.project).arm(structure, sdk)
    }

    /** The dialog's model resets from the table, so a [made] SDK goes into it first, unpaired. */
    override fun editInSdkDialog(project: Project, sdk: Sdk, parent: Component, made: Boolean): Boolean =
        takenInFor(sdk, made) {
            // Not `showAndGet`, which refuses the modeless peer a headless test shows a dialog in.
            SdkDialog(sdk, parent, SdkDialogModel(project, sdk.takeIf { made }, sdk)).run { show(); isOK }
        } && service<SdksService>().inTable(sdk)

    /**
     * `ProjectJdksEditor` at [sdk], over [model], a model of its own. Its OK applies [model] and, when that is refused, shows
     * why and stays open.
     */
    @VisibleForTesting
    internal class SdkDialog private constructor(
        sdk: Sdk,
        parent: Component,
        private val list: ProjectJdksConfigurable,
        model: SdkDialogModel,
    ) : ProjectJdksEditor(sdk, parent, list) {
        constructor(sdk: Sdk, parent: Component, model: SdkDialogModel) :
            this(sdk, parent, ProjectJdksConfigurable(model.project, model), model)

        init {
            model.tree = list.tree
            // The list's OK takes out every SDK of the model it has no node for, as one its delete removed, and only its own
            // Add gives one: an SDK a page's field makes, such as an Erlang SDK from a Detected item, gets one here.
            model.addListener(object : SdkModel.Listener {
                override fun sdkAdded(sdk: Sdk) {
                    if (node(list.tree, sdk) != null) return
                    val tree = list.tree.model as DefaultTreeModel
                    val root = tree.root as MasterDetailsComponent.MyNode
                    val page = JdkConfigurable(sdk, model, list.tree::repaint, History(object : Place.Navigator {}), model.project)
                    tree.insertNodeInto(MasterDetailsComponent.MyNode(page), root, root.childCount)
                }
            }, disposable)
        }

        @VisibleForTesting
        internal fun clickOk() = doOKAction()

        /** The dialog's list of SDKs. */
        @get:VisibleForTesting
        internal val tree: Tree get() = list.tree

        /** The SDK whose page the dialog shows, its model's copy. */
        @get:VisibleForTesting
        internal val shown: Sdk? get() = list.selectedJdk

        /** The names of the SDKs the dialog lists. */
        @get:VisibleForTesting
        internal val listed: List<String>
            get() = (list.tree.model.root as TreeNode).children().toList().map { (it as MasterDetailsComponent.MyNode).displayName }
    }
}
