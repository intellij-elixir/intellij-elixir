package org.elixir_lang.notification.setup_sdk

import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project

/**
 * "Don't ask again" on a notification, by the id Settings > Notifications lists it by: the platform's own flag, which its
 * "Don't show again" sets too.
 */
@Suppress("UnstableApiUsage") // `Notification.isDoNotAskFor` and `setDoNotAskFor` are `@Experimental`
internal object DontAskAgain {
    const val LABEL = "Don't ask again"

    /** Whether the user asked not to be told what [id] names, in [project] or in any. */
    fun isAsked(project: Project, id: String): Boolean = Notification.isDoNotAskFor(project, id)

    /** Silences what [id] names in [project] for this user. */
    fun ask(project: Project, id: String) {
        // A notification writes the flag under its own id, which only showing it would otherwise set.
        Notification("Elixir", "", NotificationType.WARNING).apply { configureDoNotAskOption(id, id) }.setDoNotAskFor(project)
    }
}
