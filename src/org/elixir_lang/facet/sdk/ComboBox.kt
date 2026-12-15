package org.elixir_lang.facet.sdk

import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import javax.swing.JComboBox

class ComboBox(project: Project): JComboBox<Sdk?>(Model(project)) {
    init {
        renderer = Name()
    }
}
