package org.elixir_lang.new_project_wizard.small_ide

import com.intellij.ide.util.projectWizard.SettingsStep
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.platform.ProjectGeneratorPeer
import com.intellij.ui.dsl.builder.panel
import javax.swing.JComponent

/** What the page answers. */
internal class NewProjectAnswer

/** The page's own part: the Elixir SDK row and the `mix new` options. */
internal class Peer : ProjectGeneratorPeer<NewProjectAnswer> {
    override fun getComponent(location: TextFieldWithBrowseButton, checkValid: Runnable): JComponent = panel {}

    override fun validate(): ValidationInfo? = null
    override fun getSettings(): NewProjectAnswer = NewProjectAnswer()
    override fun buildUI(settingsStep: SettingsStep) = Unit
    override fun isBackgroundJobRunning(): Boolean = false
}
