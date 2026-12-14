package org.elixir_lang.sdk.erlang_dependent

import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.roots.ui.configuration.SdkComboBox
import com.intellij.openapi.roots.ui.configuration.SdkComboBoxModel
import com.intellij.openapi.roots.ui.configuration.SdkListItem
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.CollectionComboBoxModel
import com.intellij.ui.SimpleListCellRenderer
import org.elixir_lang.sdk.condition.addInOrder
import org.elixir_lang.sdk.condition.byName
import java.awt.event.ItemEvent
import javax.swing.JComponent
import javax.swing.JList

/** The field on an Elixir SDK's page that says which Erlang SDK it is paired with. Its SDKs are the dialog's copies. */
internal interface ErlangSdkField {
    val component: JComponent
    val selectedSdk: Sdk?

    /** Calls [listener] with each SDK the selection enters or leaves, and the `ItemEvent` state change. */
    fun addSelectionListener(listener: (stateChange: Int, erlangSdk: Sdk) -> Unit)

    /** Lists the Erlang SDKs the model holds now. */
    fun reload()

    /** Lists [erlangSdk], just added to the model. */
    fun added(erlangSdk: Sdk)

    /** Stops listing every SDK the model no longer holds, and selects nothing if the selected one is among them, answering that one. */
    fun dropGone(): Sdk?

    /** Shows [erlangSdk], what a stored pairing resolves to, which the model may not hold. */
    fun show(erlangSdk: Sdk?)

    /** The field's Erlang SDK rows that the model holds, in the field's order: no Detected or action row. */
    fun sdkRows(): List<Sdk>
}

/** The platform's SDK field, with its Detected and Add rows, over the Project Structure model [sdksModel]. */
internal class PlatformErlangSdkField(project: Project, private val sdksModel: ProjectSdksModel) : ErlangSdkField {
    override val component: JComponent
        field = SdkComboBox(
            SdkComboBoxModel.createSdkComboBoxModel(
                project,
                sdksModel,
                sdkTypeFilter = { Type.staticIsValidDependency(it) })
        )

    /**
     * What the project row stands for since it was chosen. A pairing names an SDK, while the row follows the project's, which
     * can change or go. When the row names none, the selection's SDK stays as it was: no row of this field clears a pairing.
     */
    private var projectRowSdk: Sdk? = null

    /** The row's own SDK, the copy: `SdkComboBox.getSelectedSdk` answers the model's key for it. */
    override val selectedSdk: Sdk? get() = sdkOf(component.selectedItem)

    private fun sdkOf(item: Any?): Sdk? =
        when (item) {
            is SdkListItem.SdkItem -> item.sdk
            is SdkListItem.ProjectSdkItem -> projectRowSdk
            else -> null
        }

    override fun addSelectionListener(listener: (stateChange: Int, erlangSdk: Sdk) -> Unit) =
        component.addItemListener { event ->
            // The old row's event comes first, with the selection already moved.
            if (event.stateChange == ItemEvent.DESELECTED && component.selectedItem is SdkListItem.ProjectSdkItem) {
                projectRowSdk = sdksModel.projectSdk ?: sdkOf(event.item)
            }
            sdkOf(event.item)?.let { listener(event.stateChange, it) }
        }

    override fun reload() = component.reloadModel()

    override fun added(erlangSdk: Sdk) = reload()

    override fun dropGone(): Sdk? {
        reload()
        val dropped = selectedSdk?.takeIf { selected -> sdksModel.sdks.none { it === selected } } ?: return null
        component.selectedItem = null
        return dropped
    }

    override fun show(erlangSdk: Sdk?) {
        component.selectedItem = component.model.listModel.findSdkItem(erlangSdk)
    }

    override fun sdkRows(): List<Sdk> {
        val held = sdksModel.sdks
        return component.model.listModel.items.filterIsInstance<SdkListItem.SdkItem>().map { it.sdk }.filter { row -> held.any { it === row } }
    }
}

/** A plain combo of the Erlang SDKs in [sdkModel]. */
internal class ComboErlangSdkField(private val sdkModel: SdkModel) : ErlangSdkField {
    /** Selects only what is picked or shown: no row added or removed moves the selection, which would show a pairing nobody picked. */
    private val comboBoxModel = CollectionComboBoxModel<Sdk>()
    private val order = byName<Sdk> { it.name }
    override val component: JComponent
        field = ComboBox(comboBoxModel).apply {
            setRenderer(
                object : SimpleListCellRenderer<Sdk>() {
                    override fun customize(
                        list: JList<out Sdk>,
                        value: Sdk?,
                        index: Int,
                        selected: Boolean,
                        hasFocus: Boolean
                    ) {
                        text = value?.name
                    }
                },
            )
        }
    override val selectedSdk: Sdk? get() = component.selectedItem as? Sdk

    override fun addSelectionListener(listener: (stateChange: Int, erlangSdk: Sdk) -> Unit) =
        component.addItemListener { listener(it.stateChange, it.item as Sdk) }

    override fun reload() {
        comboBoxModel.selectedItem = null
        comboBoxModel.replaceAll(sdkModel.sdks.filter { Type.staticIsValidDependency(it) }.sortedWith(order))
    }

    override fun added(erlangSdk: Sdk) = comboBoxModel.addInOrder(erlangSdk, order)

    override fun dropGone(): Sdk? {
        val held = sdkModel.sdks
        val selected = selectedSdk
        for (index in (0 until comboBoxModel.size).reversed()) {
            val listed = comboBoxModel.getElementAt(index)
            if (held.none { it === listed }) {
                if (selected === listed) comboBoxModel.selectedItem = null
                comboBoxModel.remove(index)
            }
        }
        return selected.takeIf { selectedSdk !== it }
    }

    override fun show(erlangSdk: Sdk?) {
        sdkRows().firstOrNull { it.name == erlangSdk?.name }?.let { component.selectedItem = it }
    }

    override fun sdkRows(): List<Sdk> = comboBoxModel.items.toList()
}
