package org.elixir_lang.credo

import com.intellij.ide.actions.ShowSettingsUtilImpl
import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.Project
import org.elixir_lang.settings.SettingsPageId

/**
 * Created by zyuyou on 15/7/8.
 * https://github.com/ignatov/intellij-erlang/blob/master/src/org/intellij/erlang/utils/ErlangExternalToolsNotificationListener.java
 */
// Credo is the tool's name.
@Suppress("DialogTitleCapitalization")
class Action(private val project: Project) : NotificationAction("Configure Credo...") {
    override fun actionPerformed(e: AnActionEvent, notification: Notification) {
        if (project.isDisposed) return

        // By id: a lookup by class builds every page ahead of it, some of which do slow work when built.
        ShowSettingsUtilImpl.showSettingsDialog(project, SettingsPageId.CREDO.id, null)
    }
}
