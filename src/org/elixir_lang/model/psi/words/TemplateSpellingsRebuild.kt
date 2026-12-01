package org.elixir_lang.model.psi.words

import com.intellij.util.indexing.FileBasedIndex
import org.elixir_lang.settings.ElixirExperimentalSettings
import org.elixir_lang.settings.ElixirExperimentalSettingsListener

/** Rebuilds [TemplateSpellingsIndex] when HTML injection is turned on or off, as its keys depend on it. */
internal class TemplateSpellingsRebuild : ElixirExperimentalSettingsListener {
    override fun settingsChanged(oldState: ElixirExperimentalSettings.State, newState: ElixirExperimentalSettings.State) {
        if (oldState.enableHtmlInjection != newState.enableHtmlInjection) {
            FileBasedIndex.getInstance().requestRebuild(TemplateSpellingsIndex.NAME)
        }
    }
}
