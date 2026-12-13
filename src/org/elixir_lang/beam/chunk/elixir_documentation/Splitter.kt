package org.elixir_lang.beam.chunk.elixir_documentation

import com.intellij.openapi.project.Project
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.TabbedPaneWrapper
import com.intellij.ui.components.JBScrollPane
import org.elixir_lang.beam.chunk.ElixirDocumentation
import javax.swing.event.ChangeEvent
import javax.swing.event.ChangeListener

class Splitter(
        private val elixirDocumentation: ElixirDocumentation,
        private val project: Project,
        private val moduleName: String?,
        private val tabbedPane: TabbedPaneWrapper
): OnePixelSplitter(false), ChangeListener {
    init {
        tabbedPane.addChangeListener(this)
    }

    override fun stateChanged(changeEvent: ChangeEvent) {
        if (tabbedPane.selectedComponent === this) {
            ensureChildrenAdded()
        }
    }

    private var childrenAdded = false

    private fun addChildren() {
        val tree = Tree(moduleName, Model(elixirDocumentation))

        firstComponent = JBScrollPane(tree)
        secondComponent = Panel(tree, project, moduleName)
    }

    private fun ensureChildrenAdded() {
        if (!childrenAdded) {
            addChildren()
            childrenAdded = true
        }
    }
}
