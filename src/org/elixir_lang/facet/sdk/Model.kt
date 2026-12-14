package org.elixir_lang.facet.sdk

import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.platform.eel.provider.getEelDescriptor
import com.intellij.ui.CollectionListModel
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.elixir_lang.facet.SdksService
import org.elixir_lang.sdk.SdkEnvironment
import org.elixir_lang.sdk.condition.addInOrder
import org.elixir_lang.sdk.condition.byName
import org.elixir_lang.sdk.elixir.Type
import javax.swing.ComboBoxModel

class Model private constructor(
    private val subscribedSdksModel: ProjectSdksModel?,
    private val listed: (Sdk) -> Boolean,
) : CollectionListModel<Sdk?>(
    rows(subscribedSdksModel, listed),
    false
),
    ComboBoxModel<Sdk?> {
    @Suppress("UnstableApiUsage") // Project.getEelDescriptor is experimental.
    constructor(project: Project) : this(
        SdksService.getInstance()?.modelFor(project),
        SdkEnvironment.visibleFor(project.getEelDescriptor()).let { visible ->
            { sdk: Sdk -> sdk.sdkType is Type && visible(sdk) }
        },
    )

    private val listener = object : SdkModel.Listener {
        override fun beforeSdkRemove(sdk: Sdk) {
            // ProjectSdksModel.removeSdk fires this with the table SDK once its copy, which this model lists and which
            // may carry another name, has left the model's map.
            val copies = subscribedSdksModel?.projectSdks?.values ?: return
            for (index in internalList.indices.reversed()) {
                val item = internalList[index]
                if (item != null && copies.none { it === item }) {
                    remove(index)
                }
            }
        }

        override fun sdkAdded(sdk: Sdk) {
            if (listed(sdk)) {
                // The null row stays first.
                addInOrder(sdk, nullsFirst(byName { it.name }))
            }
        }
    }

    /** An SDK's home, and so its machine, can be edited on another page, and [listener] gets no event for it. */
    private val reread: () -> Unit = { replaceAll(rows(subscribedSdksModel, listed)) }

    init {
        subscribedSdksModel?.addListener(listener)
        SdksService.getInstance()?.addModelListener(reread)
    }

    /**
     * Unsubscribes [listener] from the shared [ProjectSdksModel], and [reread] from [SdksService]. Must be called when
     * the owning UI is disposed (e.g. from a Configurable's `disposeUIResources`) - the shared model is an
     * application-lifetime singleton, so an un-removed listener accumulates on every Settings
     * open and pins this model (and its Swing combo box) forever.
     */
    @RequiresEdt
    fun detach() {
        subscribedSdksModel?.removeListener(listener)
        SdksService.getInstance()?.removeModelListener(reread)
    }

    private var _selectedItem: Sdk? = items[0]

    override fun getSelectedItem(): Any? {
        return _selectedItem
    }

    override fun setSelectedItem(item: Any?) {
        if (_selectedItem !== item) {
            _selectedItem = item as Sdk?
            update()
        }
    }

    private fun update() {
        fireContentsChanged(this, -1, -1)
    }
}

private fun rows(model: ProjectSdksModel?, listed: (Sdk) -> Boolean): MutableList<Sdk?> =
    mutableListOf<Sdk?>(null).apply { addAll(model?.sdks.orEmpty().filter(listed).sortedWith(byName { it.name })) }
