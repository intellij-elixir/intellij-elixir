package org.elixir_lang.facet.sdk
import com.intellij.openapi.projectRoots.Sdk
import java.awt.Component
import javax.swing.DefaultListCellRenderer
import javax.swing.JList

/** Draws an SDK by [nameOf], its own name unless given. */
class Name(private val nameOf: (Sdk) -> String = Sdk::getName) : DefaultListCellRenderer() {
    override fun getListCellRendererComponent(list: JList<*>?, value: Any?, index: Int, isSelected: Boolean, cellHasFocus: Boolean): Component {
        return super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus).apply {
            value?.let {
                text = nameOf(it as Sdk)
            }
        }
    }
}
