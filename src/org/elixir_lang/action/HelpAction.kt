package org.elixir_lang.action

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.help.HelpManager
import org.elixir_lang.help.HelpTopic

class HelpAction : AnAction() {
    override fun actionPerformed(e: AnActionEvent) {
        HelpManager.getInstance().invokeHelp(HelpTopic.README.id)
    }

    override fun isDumbAware(): Boolean = true
}
